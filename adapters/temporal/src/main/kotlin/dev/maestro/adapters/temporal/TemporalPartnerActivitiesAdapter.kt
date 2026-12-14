package dev.maestro.adapters.temporal

import dev.maestro.application.port.outbound.PartnerGateway
import dev.maestro.domain.definition.CallMode
import dev.maestro.domain.definition.NodeId
import dev.maestro.domain.definition.ParameterName
import dev.maestro.domain.definition.PartnerCode
import dev.maestro.domain.definition.PartnerOperation
import dev.maestro.domain.execution.Action
import dev.maestro.domain.execution.PartnerResponse
import dev.maestro.domain.execution.WorkflowInstanceId
import io.temporal.activity.Activity
import io.temporal.failure.ApplicationFailure

/**
 * Temporal activities backed by the existing partner gateway (HTTP, idempotency key, callback URL).
 * The workflow id is the instance id, so partners call back the same URL as before.
 */
class TemporalPartnerActivitiesAdapter(
    private val gateway: PartnerGateway,
) : PartnerActivities {
    override fun call(request: PartnerCallRequest): PartnerCallResult {
        val action =
            Action.CallPartner(
                instanceId = WorkflowInstanceId.parse(request.workflowId),
                nodeId = NodeId(request.nodeId),
                attempt = request.attempt.takeIf { it > 0 } ?: currentAttempt(),
                operation = PartnerOperation(PartnerCode(request.partner), request.operation),
                mode = if (request.asynchronous) CallMode.ASYNCHRONOUS else CallMode.SYNCHRONOUS,
                inputs = request.inputs.mapKeys { (name, _) -> ParameterName(name) },
            )
        return toResult(gateway.call(action))
    }

    override fun compensate(request: CompensationRequest): PartnerCallResult {
        val action =
            Action.Compensate(
                instanceId = WorkflowInstanceId.parse(request.workflowId),
                nodeId = NodeId(request.nodeId),
                attempt = request.attempt.takeIf { it > 0 } ?: currentAttempt(),
                operation = PartnerOperation(PartnerCode(request.partner), request.operation),
                inputs = request.inputs.mapKeys { (name, _) -> ParameterName(name) },
                outputs = request.outputs,
            )
        return toResult(gateway.compensate(action))
    }

    private fun currentAttempt(): Int = Activity.getExecutionContext().info.attempt

    private fun toResult(response: PartnerResponse): PartnerCallResult =
        when (response) {
            is PartnerResponse.Completed -> PartnerCallResult(status = response.status.value, outputs = response.outputs)
            is PartnerResponse.Accepted -> PartnerCallResult(acknowledged = true, outputs = response.outputs)
            is PartnerResponse.Rejected -> throw ApplicationFailure.newNonRetryableFailure(response.reason, PartnerFailures.REJECTED)
            is PartnerResponse.Unavailable -> throw ApplicationFailure.newFailure(response.reason, PartnerFailures.UNAVAILABLE)
        }
}
