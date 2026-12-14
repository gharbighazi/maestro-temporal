package dev.maestro.adapters.temporal

import dev.maestro.domain.definition.NodeId
import dev.maestro.domain.definition.PartnerStatus
import dev.maestro.domain.execution.Action
import dev.maestro.domain.execution.PartnerResponse
import dev.maestro.domain.execution.WorkflowInstance
import dev.maestro.domain.execution.WorkflowInstanceId
import io.temporal.activity.ActivityOptions
import io.temporal.activity.LocalActivityOptions
import io.temporal.common.RetryOptions
import io.temporal.failure.ActivityFailure
import io.temporal.failure.ApplicationFailure
import io.temporal.workflow.Async
import io.temporal.workflow.QueryMethod
import io.temporal.workflow.SignalMethod
import io.temporal.workflow.Workflow
import io.temporal.workflow.WorkflowInterface
import io.temporal.workflow.WorkflowMethod
import java.time.Duration
import java.time.Instant

/**
 * Generic interpreter: runs any workflow of the YAML catalogue on Temporal.
 *
 * The orchestration rules (R1–R10: sequence, parallel branches, conditions, retries, deadlines,
 * compensation) are those of the domain aggregate [WorkflowInstance], hosted here unchanged. Temporal
 * brings what the aggregate cannot do alone: durable state (the history is replayed after a crash),
 * durable timers, partner calls as activities, callbacks as signals, and several workers.
 */
@WorkflowInterface
interface MaestroOrderWorkflow {
    /** @return the final status of the instance */
    @WorkflowMethod
    fun run(input: OrderWorkflowInput): String

    @SignalMethod
    fun partnerCallback(callback: PartnerCallback)

    @QueryMethod
    fun progress(): InstanceSnapshot?
}

class MaestroOrderWorkflowImpl : MaestroOrderWorkflow {
    private val partners: PartnerActivities = Workflow.newActivityStub(PartnerActivities::class.java, PARTNER_CALLS)
    private val progressReporter: ProgressActivities = Workflow.newLocalActivityStub(ProgressActivities::class.java, PROGRESS)

    private var instance: WorkflowInstance? = null

    /** Results of activities and signals, applied to the aggregate in the order they arrive. */
    private val events = ArrayDeque<(WorkflowInstance, Instant) -> Unit>()
    private var callsInFlight = 0
    private var lastPublished: InstanceSnapshot? = null

    override fun run(input: OrderWorkflowInput): String {
        val definition = input.definition.toDomain()
        val current = WorkflowInstance.start(WorkflowInstanceId.parse(input.instanceId), definition, input.order.toDomain(), now())
        instance = current
        publish(current)

        while (true) {
            current.pullPendingActions().forEach(::perform)
            if (current.status.isFinal && callsInFlight == 0) break

            val wakeUp = current.nextWakeUp()
            if (wakeUp == null) {
                Workflow.await { events.isNotEmpty() }
            } else {
                val untilWakeUp = Duration.between(now(), wakeUp)
                if (!untilWakeUp.isNegative && !untilWakeUp.isZero) Workflow.await(untilWakeUp) { events.isNotEmpty() }
            }

            while (events.isNotEmpty()) events.removeFirst()(current, now())
            if (wakeUp != null && !now().isBefore(wakeUp)) current.wakeUp(now())
            publish(current)
        }
        publish(current)
        return current.status.name
    }

    override fun partnerCallback(callback: PartnerCallback) {
        events.addLast { current, now ->
            val nodeId = runCatching { NodeId(callback.nodeId) }.getOrNull()
            if (nodeId != null && current.definition.contains(nodeId)) {
                current.recordCallback(nodeId, PartnerStatus(callback.status), callback.outputs, now)
            }
        }
    }

    override fun progress(): InstanceSnapshot? = instance?.toSnapshot()

    /** Each action of the aggregate becomes an activity; independent actions run in parallel. */
    private fun perform(action: Action) {
        callsInFlight++
        val workflowId = Workflow.getInfo().workflowId
        val call =
            when (action) {
                is Action.CallPartner ->
                    Async.function(
                        partners::call,
                        PartnerCallRequest(
                            workflowId = workflowId,
                            nodeId = action.nodeId.value,
                            partner = action.operation.partner.value,
                            operation = action.operation.name,
                            asynchronous = action.mode == dev.maestro.domain.definition.CallMode.ASYNCHRONOUS,
                            inputs = action.inputs.mapKeys { (name, _) -> name.value },
                            attempt = action.attempt,
                        ),
                    )
                is Action.Compensate ->
                    Async.function(
                        partners::compensate,
                        CompensationRequest(
                            workflowId = workflowId,
                            nodeId = action.nodeId.value,
                            partner = action.operation.partner.value,
                            operation = action.operation.name,
                            inputs = action.inputs.mapKeys { (name, _) -> name.value },
                            outputs = action.outputs,
                            attempt = action.attempt,
                        ),
                    )
            }
        call.handle { result, failure ->
            callsInFlight--
            val response = if (failure != null) failure.toPartnerResponse() else result.toPartnerResponse()
            events.addLast { current, now ->
                when (action) {
                    is Action.CallPartner -> current.recordCallResponse(action.nodeId, action.attempt, response, now)
                    is Action.Compensate -> current.recordCompensationResponse(action.nodeId, action.attempt, response, now)
                }
            }
        }
    }

    private fun publish(current: WorkflowInstance) {
        val snapshot = current.toSnapshot()
        if (snapshot != lastPublished) {
            progressReporter.publish(snapshot)
            lastPublished = snapshot
        }
    }

    /** Workflow time: deterministic, identical when the history is replayed. */
    private fun now(): Instant = Instant.ofEpochMilli(Workflow.currentTimeMillis())

    private fun PartnerCallResult.toPartnerResponse(): PartnerResponse =
        status?.let { PartnerResponse.Completed(PartnerStatus(it), outputs) } ?: PartnerResponse.Accepted(outputs)

    private fun Exception.toPartnerResponse(): PartnerResponse {
        val cause = (this as? ActivityFailure)?.cause
        val reason = (cause as? ApplicationFailure)?.originalMessage ?: cause?.message ?: message.orEmpty()
        return if ((cause as? ApplicationFailure)?.type == PartnerFailures.REJECTED) {
            PartnerResponse.Rejected(reason)
        } else {
            PartnerResponse.Unavailable(reason)
        }
    }

    private companion object {
        /** One attempt per activity: retries, backoff and lost calls are ruled by the domain (catalogue policy). */
        val PARTNER_CALLS: ActivityOptions =
            ActivityOptions.newBuilder()
                .setStartToCloseTimeout(Duration.ofSeconds(60))
                .setRetryOptions(RetryOptions.newBuilder().setMaximumAttempts(1).build())
                .build()

        /** Publishing progress is retried until the database answers. */
        val PROGRESS: LocalActivityOptions =
            LocalActivityOptions.newBuilder()
                .setStartToCloseTimeout(Duration.ofSeconds(10))
                .build()
    }
}
