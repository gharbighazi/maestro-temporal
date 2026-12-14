package dev.maestro.adapters.temporal

import dev.maestro.domain.definition.CallMode
import dev.maestro.domain.definition.CanonicalNode
import dev.maestro.domain.definition.CanonicalNodeCode
import dev.maestro.domain.definition.Condition
import dev.maestro.domain.definition.Decision
import dev.maestro.domain.definition.NodeDefinition
import dev.maestro.domain.definition.NodeId
import dev.maestro.domain.definition.OutcomeRule
import dev.maestro.domain.definition.OutcomeTrigger
import dev.maestro.domain.definition.ParameterName
import dev.maestro.domain.definition.PartnerCode
import dev.maestro.domain.definition.PartnerOperation
import dev.maestro.domain.definition.PartnerStatus
import dev.maestro.domain.definition.RetryPolicy
import dev.maestro.domain.definition.ValueSource
import dev.maestro.domain.definition.WorkflowDefinition
import dev.maestro.domain.definition.WorkflowDefinitionId
import dev.maestro.domain.execution.InstanceStatus
import dev.maestro.domain.execution.JournalEntry
import dev.maestro.domain.execution.JournalKind
import dev.maestro.domain.execution.NodeRun
import dev.maestro.domain.execution.NodeState
import dev.maestro.domain.execution.WorkflowInstance
import dev.maestro.domain.execution.WorkflowInstanceId
import dev.maestro.domain.order.AttributeName
import dev.maestro.domain.order.Order
import dev.maestro.domain.order.OrderId
import dev.maestro.domain.order.OrderStatus
import java.time.Duration
import java.time.Instant

/*
 * Plain copies of the domain objects, stored in the Temporal history. The workflow input carries the
 * complete definition, so an instance keeps its version whatever is published afterwards.
 */

data class DefinitionSnapshot(
    val code: String,
    val version: Int,
    val orderStatusOnFailure: String,
    val orderStatusOnAnomaly: String,
    val nodes: List<NodeSnapshot>,
)

data class NodeSnapshot(
    val id: String,
    val canonical: CanonicalSnapshot,
    val after: List<String> = emptyList(),
    val conditionSource: String? = null,
    val conditionExpected: String? = null,
    val inputs: Map<String, String> = emptyMap(),
    val outcomes: List<OutcomeSnapshot> = emptyList(),
    val orderStatusOnStart: String? = null,
)

data class CanonicalSnapshot(
    val code: String,
    val partner: String,
    val operation: String,
    val mode: String,
    val parameters: List<String>,
    val callbackTimeout: String? = null,
    val maxAttempts: Int = 1,
    val initialBackoff: String = "PT0S",
    val backoffMultiplier: Double = 2.0,
    val compensation: String? = null,
)

data class OutcomeSnapshot(
    val onStatus: String? = null,
    val onTimeout: Boolean = false,
    val decision: String,
    val orderStatus: String? = null,
)

data class OrderSnapshot(val id: String, val status: String, val attributes: Map<String, String>)

data class OrderWorkflowInput(
    val instanceId: String,
    val definition: DefinitionSnapshot,
    val order: OrderSnapshot,
)

data class InstanceSnapshot(
    val instanceId: String,
    val workflowCode: String,
    val workflowVersion: Int,
    val order: OrderSnapshot,
    val status: String,
    val startedAt: String,
    val nodes: List<NodeRunSnapshot>,
    val journal: List<JournalSnapshot>,
)

data class NodeRunSnapshot(
    val nodeId: String,
    val state: String,
    val attempt: Int? = null,
    val at: String? = null,
    val tacit: Boolean = false,
    val reason: String? = null,
    val inputs: Map<String, String> = emptyMap(),
    val outputs: Map<String, String> = emptyMap(),
    val lastError: String? = null,
)

data class JournalSnapshot(val at: String, val kind: String, val node: String? = null, val detail: String = "")

// ----------------------------------------------------------------------------------- definition

fun WorkflowDefinition.toSnapshot() =
    DefinitionSnapshot(
        code = id.code,
        version = id.version,
        orderStatusOnFailure = orderStatusOnFailure.value,
        orderStatusOnAnomaly = orderStatusOnAnomaly.value,
        nodes = nodes.map { it.toSnapshot() },
    )

private fun NodeDefinition.toSnapshot() =
    NodeSnapshot(
        id = id.value,
        canonical = canonical.toSnapshot(),
        after = after.map { it.value }.sorted(),
        conditionSource = condition?.source?.toString(),
        conditionExpected = condition?.expected,
        inputs = inputs.map { (name, source) -> name.value to source.toString() }.toMap(),
        outcomes =
            outcomes.map { rule ->
                OutcomeSnapshot(
                    onStatus = (rule.trigger as? OutcomeTrigger.StatusReceived)?.status?.value,
                    onTimeout = rule.trigger == OutcomeTrigger.TimedOut,
                    decision = rule.decision.name,
                    orderStatus = rule.orderStatus?.value,
                )
            },
        orderStatusOnStart = orderStatusOnStart?.value,
    )

private fun CanonicalNode.toSnapshot() =
    CanonicalSnapshot(
        code = code.value,
        partner = operation.partner.value,
        operation = operation.name,
        mode = mode.name,
        parameters = parameters.map { it.value }.sorted(),
        callbackTimeout = callbackTimeout?.toString(),
        maxAttempts = retryPolicy.maxAttempts,
        initialBackoff = retryPolicy.initialBackoff.toString(),
        backoffMultiplier = retryPolicy.multiplier,
        compensation = compensation?.name,
    )

fun DefinitionSnapshot.toDomain() =
    WorkflowDefinition(
        id = WorkflowDefinitionId(code, version),
        nodes = nodes.map { it.toDomain() },
        orderStatusOnFailure = OrderStatus(orderStatusOnFailure),
        orderStatusOnAnomaly = OrderStatus(orderStatusOnAnomaly),
    )

private fun NodeSnapshot.toDomain(): NodeDefinition {
    val partner = PartnerCode(canonical.partner)
    return NodeDefinition(
        id = NodeId(id),
        canonical =
            CanonicalNode(
                code = CanonicalNodeCode(canonical.code),
                operation = PartnerOperation(partner, canonical.operation),
                mode = CallMode.valueOf(canonical.mode),
                parameters = canonical.parameters.map(::ParameterName).toSet(),
                callbackTimeout = canonical.callbackTimeout?.let(Duration::parse),
                retryPolicy = RetryPolicy(canonical.maxAttempts, Duration.parse(canonical.initialBackoff), canonical.backoffMultiplier),
                compensation = canonical.compensation?.let { PartnerOperation(partner, it) },
            ),
        after = after.map(::NodeId).toSet(),
        condition = conditionSource?.let { Condition(ValueSource.parse(it), conditionExpected.orEmpty()) },
        inputs = inputs.map { (name, source) -> ParameterName(name) to ValueSource.parse(source) }.toMap(),
        outcomes =
            outcomes.map { outcome ->
                OutcomeRule(
                    trigger = if (outcome.onTimeout) OutcomeTrigger.TimedOut else OutcomeTrigger.StatusReceived(PartnerStatus(outcome.onStatus.orEmpty())),
                    decision = Decision.valueOf(outcome.decision),
                    orderStatus = outcome.orderStatus?.let(::OrderStatus),
                )
            },
        orderStatusOnStart = orderStatusOnStart?.let(::OrderStatus),
    )
}

// ----------------------------------------------------------------------------------- order and instance

fun Order.toSnapshot() = OrderSnapshot(id.value, status.value, attributes.mapKeys { (name, _) -> name.value })

fun OrderSnapshot.toDomain() = Order(OrderId(id), OrderStatus(status), attributes.mapKeys { (name, _) -> AttributeName(name) })

fun WorkflowInstance.toSnapshot() =
    InstanceSnapshot(
        instanceId = id.toString(),
        workflowCode = definition.id.code,
        workflowVersion = definition.id.version,
        order = order.toSnapshot(),
        status = status.name,
        startedAt = startedAt.toString(),
        nodes = nodeRuns.map { it.toSnapshot() },
        journal = journal.map { JournalSnapshot(it.at.toString(), it.kind.name, it.node?.value, it.detail) },
    )

private fun NodeRun.toSnapshot(): NodeRunSnapshot {
    val base = NodeRunSnapshot(nodeId.value, "", inputs = inputs.mapKeys { (name, _) -> name.value }, outputs = outputs, lastError = lastError)
    return when (val s = state) {
        NodeState.NotStarted -> base.copy(state = "NOT_STARTED")
        is NodeState.Calling -> base.copy(state = "CALLING", attempt = s.attempt, at = s.since.toString())
        is NodeState.WaitingRetry -> base.copy(state = "WAITING_RETRY", attempt = s.nextAttempt, at = s.retryAt.toString())
        is NodeState.AwaitingCallback -> base.copy(state = "AWAITING_CALLBACK", attempt = s.attempt, at = s.deadline.toString())
        is NodeState.Succeeded -> base.copy(state = "SUCCEEDED", at = s.at.toString(), tacit = s.tacit)
        is NodeState.Skipped -> base.copy(state = "SKIPPED", reason = s.reason)
        is NodeState.Failed -> base.copy(state = "FAILED", reason = s.reason)
        NodeState.Abandoned -> base.copy(state = "ABANDONED")
        is NodeState.Compensating -> base.copy(state = "COMPENSATING", attempt = s.attempt, at = s.since.toString())
        is NodeState.WaitingCompensationRetry -> base.copy(state = "WAITING_COMPENSATION_RETRY", attempt = s.nextAttempt, at = s.retryAt.toString())
        NodeState.Compensated -> base.copy(state = "COMPENSATED")
        is NodeState.CompensationFailed -> base.copy(state = "COMPENSATION_FAILED", reason = s.reason)
    }
}

/** Rebuilds the domain instance from a snapshot, for the read model. */
fun InstanceSnapshot.toDomain(definition: WorkflowDefinition): WorkflowInstance =
    WorkflowInstance.restore(
        id = WorkflowInstanceId.parse(instanceId),
        definition = definition,
        order = order.toDomain(),
        runs = nodes.map { it.toDomain() },
        status = InstanceStatus.valueOf(status),
        startedAt = Instant.parse(startedAt),
        journal = journal.map { JournalEntry(Instant.parse(it.at), JournalKind.valueOf(it.kind), it.node?.let(::NodeId), it.detail) },
        version = 0,
    )

private fun NodeRunSnapshot.toDomain(): NodeRun {
    fun attempt() = checkNotNull(attempt) { "State $state without attempt" }

    fun instant() = Instant.parse(checkNotNull(at) { "State $state without instant" })
    val domainState =
        when (state) {
            "NOT_STARTED" -> NodeState.NotStarted
            "CALLING" -> NodeState.Calling(attempt(), instant())
            "WAITING_RETRY" -> NodeState.WaitingRetry(attempt(), instant())
            "AWAITING_CALLBACK" -> NodeState.AwaitingCallback(attempt(), instant())
            "SUCCEEDED" -> NodeState.Succeeded(instant(), tacit)
            "SKIPPED" -> NodeState.Skipped(reason.orEmpty())
            "FAILED" -> NodeState.Failed(reason.orEmpty())
            "ABANDONED" -> NodeState.Abandoned
            "COMPENSATING" -> NodeState.Compensating(attempt(), instant())
            "WAITING_COMPENSATION_RETRY" -> NodeState.WaitingCompensationRetry(attempt(), instant())
            "COMPENSATED" -> NodeState.Compensated
            "COMPENSATION_FAILED" -> NodeState.CompensationFailed(reason.orEmpty())
            else -> error("Unknown node state '$state'")
        }
    return NodeRun(NodeId(nodeId), domainState, inputs.mapKeys { (name, _) -> ParameterName(name) }, outputs, lastError)
}
