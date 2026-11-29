package dev.maestro.adapters.rest

import dev.maestro.application.port.inbound.WorkflowValidationResult
import dev.maestro.domain.definition.CanonicalNode
import dev.maestro.domain.definition.NodeDefinition
import dev.maestro.domain.definition.OutcomeTrigger
import dev.maestro.domain.definition.WorkflowDefinition
import dev.maestro.domain.execution.JournalEntry
import dev.maestro.domain.execution.NodeRun
import dev.maestro.domain.execution.NodeState
import dev.maestro.domain.execution.WorkflowInstance
import jakarta.validation.constraints.NotBlank
import java.time.Duration
import java.time.Instant

data class StartWorkflowRequest(
    @field:NotBlank val orderId: String,
    val attributes: Map<String, String> = emptyMap(),
)

data class StartWorkflowResponse(val instanceId: String)

data class CallbackRequest(
    @field:NotBlank val status: String,
    val outputs: Map<String, String> = emptyMap(),
)

data class WorkflowDefinitionResponse(
    val code: String,
    val version: Int,
    val orderStatusOnFailure: String,
    val orderStatusOnAnomaly: String,
    val nodes: List<NodeDefinitionResponse>,
)

data class NodeDefinitionResponse(
    val id: String,
    val partner: String,
    val operation: String,
    val mode: String,
    val after: List<String>,
    val callbackTimeout: Duration?,
    val maxAttempts: Int,
    val compensation: String?,
    /** Human-readable condition, e.g. `order.status == VALIDEE_JURIDIQUEMENT`. */
    val condition: String?,
    val canonical: String,
    val conditionValue: String?,
    val conditionEquals: String?,
    /** Parameter → value source (`order.<attribute>`, `order.status`, `nodes.<node>.<output>`). */
    val inputs: Map<String, String>,
    val outcomes: List<OutcomeResponse>,
    val orderStatusOnStart: String?,
)

data class OutcomeResponse(val onStatus: String?, val onTimeout: Boolean, val decision: String, val orderStatus: String?)

data class CanonicalNodeResponse(
    val code: String,
    val partner: String,
    val operation: String,
    val mode: String,
    val parameters: List<String>,
    val callbackTimeout: Duration?,
    val maxAttempts: Int,
    val compensation: String?,
)

data class WorkflowValidationResponse(
    val valid: Boolean,
    val errors: List<String>,
    val warnings: List<String>,
    val workflow: WorkflowDefinitionResponse?,
)

data class InstanceSummaryResponse(
    val id: String,
    val workflow: String,
    val version: Int,
    val orderId: String,
    val orderStatus: String,
    val status: String,
    val startedAt: Instant,
    val nextWakeUp: Instant?,
)

data class InstanceDetailResponse(
    val id: String,
    val workflow: WorkflowDefinitionResponse,
    val order: OrderResponse,
    val status: String,
    val startedAt: Instant,
    val nextWakeUp: Instant?,
    val nodes: List<NodeRunResponse>,
    val journal: List<JournalEntryResponse>,
)

data class OrderResponse(val id: String, val status: String, val attributes: Map<String, String>)

data class NodeRunResponse(
    val id: String,
    /** Stable code of the state, used by the UI for labels and colours. */
    val state: String,
    val attempt: Int?,
    /** Deadline of a callback, date of a retry, or date of success, depending on the state. */
    val at: Instant?,
    val tacit: Boolean,
    val reason: String?,
    val inputs: Map<String, String>,
    val outputs: Map<String, String>,
    val lastError: String?,
)

data class JournalEntryResponse(val at: Instant, val kind: String, val node: String?, val detail: String)

fun WorkflowDefinition.toResponse() =
    WorkflowDefinitionResponse(id.code, id.version, orderStatusOnFailure.value, orderStatusOnAnomaly.value, nodes.map { it.toResponse() })

fun CanonicalNode.toResponse() =
    CanonicalNodeResponse(
        code = code.value,
        partner = operation.partner.value,
        operation = operation.name,
        mode = mode.name,
        parameters = parameters.map { it.value }.sorted(),
        callbackTimeout = callbackTimeout,
        maxAttempts = retryPolicy.maxAttempts,
        compensation = compensation?.name,
    )

fun WorkflowValidationResult.toResponse() =
    when (this) {
        is WorkflowValidationResult.Valid -> WorkflowValidationResponse(true, emptyList(), warnings, definition.toResponse())
        is WorkflowValidationResult.Invalid -> WorkflowValidationResponse(false, errors, emptyList(), null)
    }

private fun NodeDefinition.toResponse() =
    NodeDefinitionResponse(
        id = id.value,
        partner = canonical.operation.partner.value,
        operation = canonical.operation.name,
        mode = canonical.mode.name,
        after = after.map { it.value },
        callbackTimeout = canonical.callbackTimeout,
        maxAttempts = canonical.retryPolicy.maxAttempts,
        compensation = canonical.compensation?.name,
        condition = condition?.let { "${it.source} == ${it.expected}" },
        canonical = canonical.code.value,
        conditionValue = condition?.source?.toString(),
        conditionEquals = condition?.expected,
        inputs = inputs.map { (name, source) -> name.value to source.toString() }.toMap(),
        outcomes =
            outcomes.map { rule ->
                val trigger = rule.trigger
                OutcomeResponse(
                    onStatus = (trigger as? OutcomeTrigger.StatusReceived)?.status?.value,
                    onTimeout = trigger == OutcomeTrigger.TimedOut,
                    decision = rule.decision.name,
                    orderStatus = rule.orderStatus?.value,
                )
            },
        orderStatusOnStart = orderStatusOnStart?.value,
    )

fun WorkflowInstance.toSummary() =
    InstanceSummaryResponse(
        id = id.toString(),
        workflow = definition.id.code,
        version = definition.id.version,
        orderId = order.id.value,
        orderStatus = order.status.value,
        status = status.name,
        startedAt = startedAt,
        nextWakeUp = nextWakeUp(),
    )

fun WorkflowInstance.toDetail() =
    InstanceDetailResponse(
        id = id.toString(),
        workflow = definition.toResponse(),
        order = OrderResponse(order.id.value, order.status.value, order.attributes.mapKeys { (name, _) -> name.value }),
        status = status.name,
        startedAt = startedAt,
        nextWakeUp = nextWakeUp(),
        nodes = nodeRuns.map { it.toResponse() },
        journal = journal.map { it.toResponse() },
    )

private fun NodeRun.toResponse(): NodeRunResponse {
    val view = state.view()
    return NodeRunResponse(
        id = nodeId.value,
        state = view.code,
        attempt = view.attempt,
        at = view.at,
        tacit = view.tacit,
        reason = view.reason,
        inputs = inputs.mapKeys { (name, _) -> name.value },
        outputs = outputs,
        lastError = lastError,
    )
}

private data class StateView(
    val code: String,
    val attempt: Int? = null,
    val at: Instant? = null,
    val tacit: Boolean = false,
    val reason: String? = null,
)

private fun NodeState.view(): StateView =
    when (this) {
        NodeState.NotStarted -> StateView("NOT_STARTED")
        is NodeState.Calling -> StateView("CALLING", attempt = attempt, at = since)
        is NodeState.WaitingRetry -> StateView("WAITING_RETRY", attempt = nextAttempt, at = retryAt)
        is NodeState.AwaitingCallback -> StateView("AWAITING_CALLBACK", attempt = attempt, at = deadline)
        is NodeState.Succeeded -> StateView("SUCCEEDED", at = at, tacit = tacit)
        is NodeState.Skipped -> StateView("SKIPPED", reason = reason)
        is NodeState.Failed -> StateView("FAILED", reason = reason)
        NodeState.Abandoned -> StateView("ABANDONED")
        is NodeState.Compensating -> StateView("COMPENSATING", attempt = attempt, at = since)
        is NodeState.WaitingCompensationRetry -> StateView("WAITING_COMPENSATION_RETRY", attempt = nextAttempt, at = retryAt)
        NodeState.Compensated -> StateView("COMPENSATED")
        is NodeState.CompensationFailed -> StateView("COMPENSATION_FAILED", reason = reason)
    }

private fun JournalEntry.toResponse() = JournalEntryResponse(at, kind.name, node?.value, detail)
