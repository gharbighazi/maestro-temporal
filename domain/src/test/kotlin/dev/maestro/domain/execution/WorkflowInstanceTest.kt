package dev.maestro.domain.execution

import dev.maestro.domain.definition.CallMode
import dev.maestro.domain.definition.NodeId
import dev.maestro.domain.definition.ParameterName
import dev.maestro.domain.definition.PartnerStatus
import dev.maestro.domain.definition.WorkflowDefinition
import dev.maestro.domain.fixtures.Fixtures
import dev.maestro.domain.fixtures.Fixtures.CANCELLED
import dev.maestro.domain.fixtures.Fixtures.DELIVERY
import dev.maestro.domain.fixtures.Fixtures.EQUIPMENT_RESERVED
import dev.maestro.domain.fixtures.Fixtures.INSURANCE
import dev.maestro.domain.fixtures.Fixtures.INSURED
import dev.maestro.domain.fixtures.Fixtures.IN_ANOMALY
import dev.maestro.domain.fixtures.Fixtures.IN_STUDY
import dev.maestro.domain.fixtures.Fixtures.LEGALLY_REFUSED
import dev.maestro.domain.fixtures.Fixtures.LEGALLY_VALIDATED
import dev.maestro.domain.fixtures.Fixtures.REFUSED
import dev.maestro.domain.fixtures.Fixtures.RESERVATION
import dev.maestro.domain.fixtures.Fixtures.RESERVED
import dev.maestro.domain.fixtures.Fixtures.STUDY
import dev.maestro.domain.fixtures.Fixtures.T0
import dev.maestro.domain.fixtures.Fixtures.THREE_DAYS
import dev.maestro.domain.fixtures.Fixtures.VALID
import dev.maestro.domain.fixtures.Fixtures.anOrder
import dev.maestro.domain.fixtures.Fixtures.studentThenUber
import dev.maestro.domain.fixtures.Fixtures.withParallelBranches
import dev.maestro.domain.order.Order
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.Instant

/** Scenarios of docs/chapitres/11-prototype.adoc, at the aggregate level. */
class WorkflowInstanceTest {
    private fun start(
        definition: WorkflowDefinition = studentThenUber(),
        order: Order = anOrder(),
    ) = WorkflowInstance.start(WorkflowInstanceId.random(), definition, order, T0)

    private fun WorkflowInstance.state(node: NodeId) = run(node).state

    /** Records a response to the call currently in flight for [node]. */
    private fun WorkflowInstance.answer(
        node: NodeId,
        response: PartnerResponse,
        at: Instant = T0,
    ) {
        val calling = state(node) as NodeState.Calling
        recordCallResponse(node, calling.attempt, response, at)
    }

    private fun WorkflowInstance.answerCompensation(
        node: NodeId,
        response: PartnerResponse,
        at: Instant = T0,
    ) {
        val compensating = state(node) as NodeState.Compensating
        recordCompensationResponse(node, compensating.attempt, response, at)
    }

    /** student acknowledged, then validated. Actions produced before are discarded. */
    private fun WorkflowInstance.studyValidated(at: Instant = T0) {
        pullPendingActions()
        answer(STUDY, PartnerResponse.Accepted(mapOf("etudeId" to "E-42")), at)
        recordCallback(STUDY, VALID, emptyMap(), at)
    }

    @Nested
    inner class `Nominal case` {
        @Test
        fun `should call student with the price, the date and the delivery address`() {
            val instance = start()

            val call = instance.pullPendingActions().single() as Action.CallPartner
            assertThat(call.nodeId).isEqualTo(STUDY)
            assertThat(call.inputs).isEqualTo(
                mapOf(
                    ParameterName("prix") to "1200.00",
                    ParameterName("dateCommande") to "2026-11-28",
                    ParameterName("adresseLivraison") to "12 rue des Lilas",
                ),
            )
            assertThat(instance.order.status).isEqualTo(IN_STUDY)
            assertThat(instance.state(RESERVATION)).isEqualTo(NodeState.NotStarted)
        }

        @Test
        fun `should wait for the callback once student acknowledged`() {
            val instance = start()

            instance.answer(STUDY, PartnerResponse.Accepted(mapOf("etudeId" to "E-42")))

            assertThat(instance.state(STUDY)).isEqualTo(NodeState.AwaitingCallback(1, T0 + THREE_DAYS))
            assertThat(instance.run(STUDY).outputs).containsEntry("etudeId", "E-42")
            assertThat(instance.nextWakeUp()).isEqualTo(T0 + THREE_DAYS)
        }

        @Test
        fun `should validate the order and call uber when student validates`() {
            val instance = start()
            instance.pullPendingActions()

            instance.studyValidated()

            assertThat(instance.order.status).isEqualTo(LEGALLY_VALIDATED)
            val call = instance.pullPendingActions().single() as Action.CallPartner
            assertThat(call.nodeId).isEqualTo(RESERVATION)
            assertThat(call.inputs).isEqualTo(
                mapOf(ParameterName("quantite") to "4", ParameterName("adresseLivraison") to "12 rue des Lilas"),
            )
        }

        @Test
        fun `should complete when uber reserves the equipment`() {
            val instance = start()
            instance.studyValidated()

            instance.answer(RESERVATION, PartnerResponse.Completed(RESERVED))

            assertThat(instance.order.status).isEqualTo(EQUIPMENT_RESERVED)
            assertThat(instance.status).isEqualTo(InstanceStatus.COMPLETED)
            assertThat(instance.nextWakeUp()).isNull()
            assertThat(instance.journal.map { it.kind }).endsWith(JournalKind.INSTANCE_COMPLETED)
        }
    }

    @Nested
    inner class `Tacit validation` {
        @Test
        fun `should consider the order validated when student does not answer within 3 days`() {
            val instance = start()
            instance.answer(STUDY, PartnerResponse.Accepted())
            instance.pullPendingActions()

            instance.wakeUp(T0 + THREE_DAYS)

            assertThat(instance.state(STUDY)).isEqualTo(NodeState.Succeeded(T0 + THREE_DAYS, tacit = true))
            assertThat(instance.order.status).isEqualTo(LEGALLY_VALIDATED)
            assertThat((instance.pullPendingActions().single() as Action.CallPartner).nodeId).isEqualTo(RESERVATION)
        }

        @Test
        fun `should do nothing before the deadline`() {
            val instance = start()
            instance.answer(STUDY, PartnerResponse.Accepted())

            instance.wakeUp(T0 + THREE_DAYS - Duration.ofSeconds(1))

            assertThat(instance.state(STUDY)).isInstanceOf(NodeState.AwaitingCallback::class.java)
        }

        @Test
        fun `should ignore a callback received after the deadline`() {
            val instance = start()
            instance.answer(STUDY, PartnerResponse.Accepted())
            instance.wakeUp(T0 + THREE_DAYS)

            instance.recordCallback(STUDY, REFUSED, emptyMap(), T0 + THREE_DAYS + Duration.ofHours(1))

            assertThat(instance.order.status).isEqualTo(LEGALLY_VALIDATED)
            assertThat(instance.journal.last().kind).isEqualTo(JournalKind.CALLBACK_IGNORED)
        }
    }

    @Nested
    inner class `Legal refusal` {
        @Test
        fun `should stop the workflow without calling uber nor compensating`() {
            val instance = start()
            instance.answer(STUDY, PartnerResponse.Accepted())
            instance.pullPendingActions()

            instance.recordCallback(STUDY, REFUSED, emptyMap(), T0)

            assertThat(instance.order.status).isEqualTo(LEGALLY_REFUSED)
            assertThat(instance.state(RESERVATION)).isInstanceOf(NodeState.Skipped::class.java)
            assertThat(instance.status).isEqualTo(InstanceStatus.STOPPED)
            assertThat(instance.pullPendingActions()).isEmpty()
        }
    }

    @Nested
    inner class `Duplicated callback` {
        @Test
        fun `should acknowledge a duplicated callback without any effect`() {
            val instance = start()
            instance.studyValidated()
            val runBefore = instance.run(STUDY)

            instance.recordCallback(STUDY, VALID, emptyMap(), T0)

            assertThat(instance.run(STUDY)).isEqualTo(runBefore)
            assertThat(instance.journal.last().kind).isEqualTo(JournalKind.CALLBACK_IGNORED)
        }
    }

    @Nested
    inner class Retries {
        @Test
        fun `should retry uber after a technical error, with the same idempotency key`() {
            val instance = start()
            instance.studyValidated()
            val firstCall = instance.pullPendingActions().single()

            instance.answer(RESERVATION, PartnerResponse.Unavailable("503"))

            assertThat(instance.state(RESERVATION)).isEqualTo(NodeState.WaitingRetry(2, T0 + Duration.ofSeconds(10)))
            instance.wakeUp(T0 + Duration.ofSeconds(10))
            val retry = instance.pullPendingActions().single()
            assertThat(retry.attempt).isEqualTo(2)
            assertThat(retry.idempotencyKey).isEqualTo(firstCall.idempotencyKey)
        }

        @Test
        fun `should succeed when a retry succeeds`() {
            val instance = start()
            instance.studyValidated()
            instance.answer(RESERVATION, PartnerResponse.Unavailable("503"))
            instance.wakeUp(T0 + Duration.ofSeconds(10))

            instance.answer(RESERVATION, PartnerResponse.Completed(RESERVED))

            assertThat(instance.status).isEqualTo(InstanceStatus.COMPLETED)
        }

        @Test
        fun `should fail after the last attempt and compensate student`() {
            val instance = start()
            instance.studyValidated()
            var now = T0
            repeat(2) {
                instance.answer(RESERVATION, PartnerResponse.Unavailable("503"), now)
                now = (instance.state(RESERVATION) as NodeState.WaitingRetry).retryAt
                instance.wakeUp(now)
            }
            instance.pullPendingActions()

            instance.answer(RESERVATION, PartnerResponse.Unavailable("503"), now)

            assertThat(instance.state(RESERVATION)).isInstanceOf(NodeState.Failed::class.java)
            assertThat((instance.state(RESERVATION) as NodeState.Failed).reason).contains("after 3 attempt(s)")
            assertThat(instance.pullPendingActions().single()).isInstanceOf(Action.Compensate::class.java)
        }

        @Test
        fun `should not retry a functional rejection`() {
            val instance = start()
            instance.studyValidated()

            instance.answer(RESERVATION, PartnerResponse.Rejected("matériel indisponible"))

            assertThat(instance.state(RESERVATION)).isInstanceOf(NodeState.Failed::class.java)
            assertThat(instance.status).isEqualTo(InstanceStatus.COMPENSATING)
        }

        @Test
        fun `should consider a call without any response as lost and retry it`() {
            val instance = start()
            instance.pullPendingActions()

            instance.wakeUp(T0 + WorkflowInstance.IN_FLIGHT_TIMEOUT)

            assertThat(instance.state(STUDY)).isInstanceOf(NodeState.WaitingRetry::class.java)
        }

        @Test
        fun `should ignore a response to an attempt that is no longer in flight`() {
            val instance = start()
            instance.answer(STUDY, PartnerResponse.Unavailable("timeout"))

            instance.recordCallResponse(STUDY, 1, PartnerResponse.Accepted(), T0)

            assertThat(instance.state(STUDY)).isInstanceOf(NodeState.WaitingRetry::class.java)
            assertThat(instance.journal.last().kind).isEqualTo(JournalKind.RESPONSE_IGNORED)
        }
    }

    @Nested
    inner class Compensation {
        @Test
        fun `should cancel the study when the reservation fails, then cancel the order`() {
            val instance = start()
            instance.studyValidated()
            instance.pullPendingActions()

            instance.answer(RESERVATION, PartnerResponse.Rejected("matériel indisponible"))

            val compensation = instance.pullPendingActions().single() as Action.Compensate
            assertThat(compensation.nodeId).isEqualTo(STUDY)
            assertThat(compensation.operation.name).isEqualTo("annuler-etude")
            assertThat(compensation.outputs).containsEntry("etudeId", "E-42")

            instance.answerCompensation(STUDY, PartnerResponse.Completed(PartnerStatus("annulee")))

            assertThat(instance.state(STUDY)).isEqualTo(NodeState.Compensated)
            assertThat(instance.status).isEqualTo(InstanceStatus.FAILED)
            assertThat(instance.order.status).isEqualTo(CANCELLED)
        }

        @Test
        fun `should also cancel a study that was validated tacitly`() {
            val instance = start()
            instance.answer(STUDY, PartnerResponse.Accepted())
            instance.wakeUp(T0 + THREE_DAYS)
            instance.pullPendingActions()

            instance.answer(RESERVATION, PartnerResponse.Rejected("matériel indisponible"))

            assertThat((instance.pullPendingActions().single() as Action.Compensate).nodeId).isEqualTo(STUDY)
        }

        @Test
        fun `should put the instance in anomaly when the compensation keeps failing`() {
            val instance = start()
            instance.studyValidated()
            instance.answer(RESERVATION, PartnerResponse.Rejected("matériel indisponible"))
            var now = T0
            repeat(2) {
                instance.answerCompensation(STUDY, PartnerResponse.Unavailable("503"), now)
                now = (instance.state(STUDY) as NodeState.WaitingCompensationRetry).retryAt
                instance.wakeUp(now)
            }

            instance.answerCompensation(STUDY, PartnerResponse.Unavailable("503"), now)

            assertThat(instance.state(STUDY)).isInstanceOf(NodeState.CompensationFailed::class.java)
            assertThat(instance.status).isEqualTo(InstanceStatus.IN_ANOMALY)
            assertThat(instance.order.status).isEqualTo(IN_ANOMALY)
        }

        @Test
        fun `should fail without compensation when the first node fails`() {
            val instance = start()

            instance.answer(STUDY, PartnerResponse.Rejected("adresse invalide"))

            assertThat(instance.state(RESERVATION)).isInstanceOf(NodeState.Skipped::class.java)
            assertThat(instance.status).isEqualTo(InstanceStatus.FAILED)
            assertThat(instance.order.status).isEqualTo(CANCELLED)
        }

        @Test
        fun `should fail the node when the partner answers a status without outcome rule`() {
            val instance = start()
            instance.studyValidated()

            instance.answer(RESERVATION, PartnerResponse.Completed(PartnerStatus("inconnu")))

            assertThat((instance.state(RESERVATION) as NodeState.Failed).reason).contains("no outcome defined")
        }

        @Test
        fun `should fail a node whose inputs cannot be resolved`() {
            val instance = start(order = anOrder(attributes = mapOf("prix" to "10")))

            assertThat((instance.state(STUDY) as NodeState.Failed).reason).contains("missing input values")
            assertThat(instance.status).isEqualTo(InstanceStatus.FAILED)
        }
    }

    @Nested
    inner class `Parallel branches` {
        @Test
        fun `should start both branches together once the study succeeded`() {
            val instance = start(withParallelBranches())
            instance.studyValidated()

            val started = instance.pullPendingActions().filterIsInstance<Action.CallPartner>().map { it.nodeId }

            assertThat(started).containsExactlyInAnyOrder(RESERVATION, INSURANCE)
        }

        @Test
        fun `should start the join node only once both branches succeeded, with outputs of a previous node`() {
            val instance = start(withParallelBranches())
            instance.studyValidated()
            instance.pullPendingActions()

            instance.answer(RESERVATION, PartnerResponse.Completed(RESERVED, mapOf("reservationId" to "R-7")))
            assertThat(instance.pullPendingActions()).isEmpty()

            instance.answer(INSURANCE, PartnerResponse.Completed(INSURED))
            val delivery = instance.pullPendingActions().single() as Action.CallPartner
            assertThat(delivery.nodeId).isEqualTo(DELIVERY)
            assertThat(delivery.inputs).containsEntry(ParameterName("reservation"), "R-7")
        }

        @Test
        fun `should compensate every succeeded node in reverse order when the delivery fails`() {
            val instance = start(withParallelBranches())
            instance.studyValidated(T0)
            instance.answer(RESERVATION, PartnerResponse.Completed(RESERVED, mapOf("reservationId" to "R-7")), T0 + Duration.ofMinutes(1))
            instance.answer(INSURANCE, PartnerResponse.Completed(INSURED), T0 + Duration.ofMinutes(2))
            instance.pullPendingActions()

            instance.answer(DELIVERY, PartnerResponse.Rejected("adresse non desservie"), T0 + Duration.ofMinutes(3))

            val compensated = mutableListOf<NodeId>()
            while (instance.status == InstanceStatus.COMPENSATING) {
                val action = instance.pullPendingActions().single() as Action.Compensate
                compensated += action.nodeId
                instance.answerCompensation(action.nodeId, PartnerResponse.Completed(PartnerStatus("ok")))
            }
            assertThat(compensated).containsExactly(INSURANCE, RESERVATION, STUDY)
            assertThat(instance.status).isEqualTo(InstanceStatus.FAILED)
        }

        @Test
        fun `should compensate the other branch first when one branch fails`() {
            val instance = start(withParallelBranches())
            instance.studyValidated(T0)
            instance.pullPendingActions()
            instance.answer(INSURANCE, PartnerResponse.Completed(INSURED), T0 + Duration.ofMinutes(1))

            instance.answer(RESERVATION, PartnerResponse.Rejected("matériel indisponible"), T0 + Duration.ofMinutes(2))

            assertThat(instance.pullPendingActions().map { it.nodeId }).containsExactly(INSURANCE)
        }

        @Test
        fun `should compensate right away a branch still waiting for a callback (Q-13)`() {
            val parallel = withParallelBranches()
            val insurance = parallel.node(INSURANCE)
            val asyncInsurance =
                insurance.copy(canonical = insurance.canonical.copy(mode = CallMode.ASYNCHRONOUS, callbackTimeout = Duration.ofDays(1)))
            val definition =
                WorkflowDefinition(
                    parallel.id,
                    listOf(parallel.node(STUDY), parallel.node(RESERVATION), asyncInsurance, parallel.node(DELIVERY)),
                    CANCELLED,
                    IN_ANOMALY,
                )
            val instance = start(definition)
            instance.studyValidated()
            instance.answer(INSURANCE, PartnerResponse.Accepted())
            instance.pullPendingActions()

            instance.answer(RESERVATION, PartnerResponse.Rejected("matériel indisponible"))

            assertThat(instance.pullPendingActions().map { it.nodeId }).containsExactly(INSURANCE)
            assertThat(instance.state(INSURANCE)).isInstanceOf(NodeState.Compensating::class.java)
        }

        @Test
        fun `should wait for an in-flight call before closing a failed instance`() {
            val instance = start(withParallelBranches())
            instance.studyValidated()
            instance.pullPendingActions()

            instance.answer(RESERVATION, PartnerResponse.Rejected("matériel indisponible"))
            // student is compensated while the insurance call is still in flight
            instance.answerCompensation(STUDY, PartnerResponse.Completed(PartnerStatus("ok")))
            assertThat(instance.status).isEqualTo(InstanceStatus.COMPENSATING)

            instance.answer(INSURANCE, PartnerResponse.Completed(INSURED))
            val compensation = instance.pullPendingActions().last() as Action.Compensate
            assertThat(compensation.nodeId).isEqualTo(INSURANCE)
            instance.answerCompensation(INSURANCE, PartnerResponse.Completed(PartnerStatus("ok")))
            assertThat(instance.status).isEqualTo(InstanceStatus.FAILED)
        }
    }

    @Nested
    inner class Condition {
        @Test
        fun `should skip a node whose condition is false, and complete`() {
            val definition = studentThenUber()
            val study = definition.node(STUDY)
            val studyKeepingOrderStatus = study.copy(outcomes = study.outcomes.map { it.copy(orderStatus = null) })
            val withoutStatusChange =
                WorkflowDefinition(definition.id, listOf(studyKeepingOrderStatus, definition.node(RESERVATION)), CANCELLED, IN_ANOMALY)
            val instance = start(withoutStatusChange)

            instance.studyValidated()

            assertThat((instance.state(RESERVATION) as NodeState.Skipped).reason).isEqualTo("condition not met")
            assertThat(instance.status).isEqualTo(InstanceStatus.COMPLETED)
        }
    }

    @Nested
    inner class `Reservation then study` {
        @Test
        fun `a legal refusal cancels the reservation and keeps the refused order status`() {
            val instance = start(Fixtures.reservationThenStudy())
            instance.answer(RESERVATION, PartnerResponse.Completed(RESERVED, mapOf("reservationId" to "R-7")))
            instance.studyValidatedOrRefused(REFUSED)

            val compensation = instance.pullPendingActions().single() as Action.Compensate
            assertThat(compensation.nodeId).isEqualTo(RESERVATION)
            instance.answerCompensation(RESERVATION, PartnerResponse.Completed(PartnerStatus("reservation_annulee")))

            assertThat(instance.status).isEqualTo(InstanceStatus.FAILED)
            assertThat(instance.order.status).isEqualTo(LEGALLY_REFUSED)
        }

        @Test
        fun `a technical failure of the study cancels the reservation and cancels the order`() {
            val instance = start(Fixtures.reservationThenStudy())
            instance.answer(RESERVATION, PartnerResponse.Completed(RESERVED))
            instance.answer(STUDY, PartnerResponse.Rejected("adresse invalide"))
            instance.answerCompensation(RESERVATION, PartnerResponse.Completed(PartnerStatus("reservation_annulee")))

            assertThat(instance.status).isEqualTo(InstanceStatus.FAILED)
            assertThat(instance.order.status).isEqualTo(CANCELLED)
        }
    }

    private fun WorkflowInstance.studyValidatedOrRefused(status: PartnerStatus) {
        pullPendingActions()
        answer(STUDY, PartnerResponse.Accepted())
        recordCallback(STUDY, status, emptyMap(), T0)
    }
}
