package dev.maestro.adapters.temporal

import io.temporal.activity.ActivityOptions
import io.temporal.common.RetryOptions
import io.temporal.failure.ActivityFailure
import io.temporal.failure.ApplicationFailure
import io.temporal.workflow.QueryMethod
import io.temporal.workflow.SignalMethod
import io.temporal.workflow.Workflow
import io.temporal.workflow.WorkflowInterface
import io.temporal.workflow.WorkflowMethod
import java.time.Duration
import java.time.Instant

/**
 * First Temporal workflow (step 1 of the exploration): equipment reservation (uber, synchronous),
 * then financial study (student, asynchronous, tacit validation after the deadline).
 * If the study fails or is refused, the reservation is cancelled.
 *
 * Step 2 will replace this hand-written flow with an interpreter of the YAML workflow definitions.
 */
@WorkflowInterface
interface ReservationThenStudyWorkflow {
    @WorkflowMethod
    fun run(order: OrderInput): WorkflowProgress

    /** Callback of an asynchronous partner (student). Late or duplicated callbacks are recorded and ignored. */
    @SignalMethod
    fun partnerCallback(callback: PartnerCallback)

    /** Progress, for the progress screen: node states, order status, journal. */
    @QueryMethod
    fun progress(): WorkflowProgress
}

/** Business vocabulary of this workflow (same names as the YAML catalogue of the prototype). */
object ReservationThenStudy {
    const val RESERVATION = "reservation-materiel"
    const val STUDY = "etude-financiere"

    const val RESERVED = "materiel_reserve"
    const val VALID = "commande_valide_juridique"
    const val REFUSED = "commande_refusee_juridique"

    const val EQUIPMENT_RESERVED = "MATERIEL_RESERVE"
    const val IN_STUDY = "EN_ETUDE"
    const val LEGALLY_VALIDATED = "VALIDEE_JURIDIQUEMENT"
    const val LEGALLY_REFUSED = "REFUSEE_JURIDIQUEMENT"
    const val CANCELLED = "ANNULEE"
    const val IN_ANOMALY = "EN_ANOMALIE"
}

class ReservationThenStudyWorkflowImpl : ReservationThenStudyWorkflow {
    private val partners: PartnerActivities = Workflow.newActivityStub(PartnerActivities::class.java, PARTNER_CALLS)

    private var status = "RUNNING"
    private var orderStatus = "CREEE"
    private val nodes = linkedMapOf(
        ReservationThenStudy.RESERVATION to NodeProgress(ReservationThenStudy.RESERVATION),
        ReservationThenStudy.STUDY to NodeProgress(ReservationThenStudy.STUDY),
    )
    private val journal = mutableListOf<JournalLine>()
    private var studyCallback: PartnerCallback? = null

    override fun run(order: OrderInput): WorkflowProgress {
        record("INSTANCE_STARTED", detail = "order ${order.orderId}")

        // 1. Equipment reservation (synchronous). Nothing to compensate if it fails.
        val reservationInputs = mapOf(
            "quantite" to order.attribute("quantiteMateriel"),
            "adresseLivraison" to order.attribute("adresseLivraison"),
        )
        val reservation = call(ReservationThenStudy.RESERVATION, "uber", "reservation-materiel", asynchronous = false, reservationInputs)
        if (reservation?.status != ReservationThenStudy.RESERVED) {
            if (reservation != null) fail(ReservationThenStudy.RESERVATION, "unexpected status ${reservation.status}")
            return finish("FAILED", ReservationThenStudy.CANCELLED)
        }
        succeed(ReservationThenStudy.RESERVATION, reservation.outputs)
        changeOrderStatus(ReservationThenStudy.EQUIPMENT_RESERVED)

        // 2. Financial study (asynchronous): acknowledged now, result by callback before the deadline.
        changeOrderStatus(ReservationThenStudy.IN_STUDY)
        val studyInputs = mapOf(
            "prix" to order.attribute("prix"),
            "dateCommande" to order.attribute("date"),
            "adresseLivraison" to order.attribute("adresseLivraison"),
        )
        val acknowledgement = call(ReservationThenStudy.STUDY, "student", "etude-financiere", asynchronous = true, studyInputs)
            ?: return cancelReservation(afterRefusal = false)
        val studyStatus = acknowledgement.status ?: awaitStudyResult(Duration.parse(order.studyCallbackTimeout), acknowledgement.outputs)

        return when (studyStatus) {
            ReservationThenStudy.VALID, TACIT -> {
                changeOrderStatus(ReservationThenStudy.LEGALLY_VALIDATED)
                finish("COMPLETED", orderStatus)
            }
            ReservationThenStudy.REFUSED -> {
                changeOrderStatus(ReservationThenStudy.LEGALLY_REFUSED)
                cancelReservation(afterRefusal = true)
            }
            else -> {
                fail(ReservationThenStudy.STUDY, "unexpected status $studyStatus")
                cancelReservation(afterRefusal = false)
            }
        }
    }

    override fun partnerCallback(callback: PartnerCallback) {
        val state = nodes[callback.nodeId]?.state
        // Accepted while the study is in progress (a fast partner may answer before the acknowledgement is recorded).
        if (callback.nodeId == ReservationThenStudy.STUDY && studyCallback == null && (state == "CALLING" || state == "AWAITING_CALLBACK")) {
            studyCallback = callback
            record("CALLBACK_RECEIVED", callback.nodeId, "status ${callback.status}")
        } else {
            record("CALLBACK_IGNORED", callback.nodeId, "status ${callback.status}, node is $state")
        }
    }

    override fun progress() = WorkflowProgress(status, orderStatus, nodes.values.toList(), journal.toList())

    // ------------------------------------------------------------------------------------------ steps

    /** @return the partner's answer, or null when the call failed (after Temporal's retries). */
    private fun call(
        nodeId: String,
        partner: String,
        operation: String,
        asynchronous: Boolean,
        inputs: Map<String, String>,
    ): PartnerCallResult? {
        update(nodeId) { it.copy(state = "CALLING", inputs = inputs) }
        record("NODE_STARTED", nodeId, "$partner.$operation")
        return try {
            partners.call(PartnerCallRequest(Workflow.getInfo().workflowId, nodeId, partner, operation, asynchronous, inputs))
                .also { record("RESPONSE_RECEIVED", nodeId, it.status?.let { s -> "status $s" } ?: "acknowledged") }
        } catch (e: ActivityFailure) {
            fail(nodeId, describe(e))
            null
        }
    }

    private fun awaitStudyResult(
        timeout: Duration,
        acknowledgementOutputs: Map<String, String>,
    ): String {
        val deadline = Instant.ofEpochMilli(Workflow.currentTimeMillis()) + timeout
        update(ReservationThenStudy.STUDY) { it.copy(state = "AWAITING_CALLBACK", at = deadline.toString(), outputs = it.outputs + acknowledgementOutputs) }
        record("CALL_ACCEPTED", ReservationThenStudy.STUDY, "callback expected before $deadline")

        val answered = Workflow.await(timeout) { studyCallback != null }
        val callback = studyCallback
        if (!answered || callback == null) {
            record("TIMED_OUT", ReservationThenStudy.STUDY, "no callback before $deadline")
            succeed(ReservationThenStudy.STUDY, emptyMap(), tacit = true)
            return TACIT
        }
        if (callback.status == ReservationThenStudy.VALID || callback.status == ReservationThenStudy.REFUSED) {
            succeed(ReservationThenStudy.STUDY, callback.outputs)
        }
        return callback.status
    }

    /** Compensation: cancels the reservation, the only step done before the study. */
    private fun cancelReservation(afterRefusal: Boolean): WorkflowProgress {
        record("COMPENSATION_STARTED")
        val reservation = nodes.getValue(ReservationThenStudy.RESERVATION)
        update(ReservationThenStudy.RESERVATION) { it.copy(state = "COMPENSATING") }
        return try {
            partners.compensate(
                CompensationRequest(
                    Workflow.getInfo().workflowId,
                    ReservationThenStudy.RESERVATION,
                    "uber",
                    "annuler-reservation",
                    reservation.inputs,
                    reservation.outputs,
                ),
            )
            update(ReservationThenStudy.RESERVATION) { it.copy(state = "COMPENSATED") }
            record("NODE_COMPENSATED", ReservationThenStudy.RESERVATION)
            if (afterRefusal) finish("STOPPED", ReservationThenStudy.LEGALLY_REFUSED) else finish("FAILED", ReservationThenStudy.CANCELLED)
        } catch (e: ActivityFailure) {
            val reason = describe(e)
            update(ReservationThenStudy.RESERVATION) { it.copy(state = "COMPENSATION_FAILED", lastError = reason) }
            record("NODE_COMPENSATION_FAILED", ReservationThenStudy.RESERVATION, reason)
            finish("IN_ANOMALY", ReservationThenStudy.IN_ANOMALY)
        }
    }

    // ------------------------------------------------------------------------------------------ helpers

    private fun succeed(
        nodeId: String,
        outputs: Map<String, String>,
        tacit: Boolean = false,
    ) {
        update(nodeId) { it.copy(state = "SUCCEEDED", at = now(), tacit = tacit, outputs = it.outputs + outputs) }
        record("NODE_SUCCEEDED", nodeId, if (tacit) "tacit success" else "")
    }

    private fun fail(
        nodeId: String,
        reason: String,
    ) {
        update(nodeId) { it.copy(state = "FAILED", lastError = reason) }
        record("NODE_FAILED", nodeId, reason)
    }

    private fun finish(
        finalStatus: String,
        finalOrderStatus: String,
    ): WorkflowProgress {
        changeOrderStatus(finalOrderStatus)
        nodes.filterValues { it.state == "NOT_STARTED" }.keys.forEach { id -> update(id) { it.copy(state = "SKIPPED") } }
        status = finalStatus
        record("INSTANCE_$finalStatus")
        return progress()
    }

    private fun changeOrderStatus(newStatus: String) {
        if (newStatus == orderStatus) return
        record("ORDER_STATUS_CHANGED", detail = "$orderStatus → $newStatus")
        orderStatus = newStatus
    }

    private fun update(
        nodeId: String,
        change: (NodeProgress) -> NodeProgress,
    ) {
        nodes[nodeId] = change(nodes.getValue(nodeId))
    }

    private fun record(
        kind: String,
        node: String? = null,
        detail: String = "",
    ) {
        journal += JournalLine(now(), kind, node, detail)
    }

    /** Workflow time: deterministic, replayed identically. */
    private fun now(): String = Instant.ofEpochMilli(Workflow.currentTimeMillis()).toString()

    private fun describe(failure: ActivityFailure): String =
        (failure.cause as? ApplicationFailure)?.let { "${it.type}: ${it.originalMessage}" } ?: (failure.cause?.message ?: failure.message.orEmpty())

    private fun OrderInput.attribute(name: String): String =
        attributes[name] ?: throw ApplicationFailure.newNonRetryableFailure("Order $orderId has no attribute '$name'", "InvalidOrder")

    private companion object {
        const val TACIT = "<tacit>"

        /** Same retry policy as the YAML catalogue: 3 attempts, 5 s then doubled; refusals never retried. */
        val PARTNER_CALLS: ActivityOptions =
            ActivityOptions.newBuilder()
                .setStartToCloseTimeout(Duration.ofSeconds(30))
                .setRetryOptions(
                    RetryOptions.newBuilder()
                        .setMaximumAttempts(3)
                        .setInitialInterval(Duration.ofSeconds(5))
                        .setBackoffCoefficient(2.0)
                        .setDoNotRetry(PartnerFailures.REJECTED)
                        .build(),
                ).build()
    }
}
