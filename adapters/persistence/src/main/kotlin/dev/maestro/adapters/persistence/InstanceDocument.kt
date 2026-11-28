package dev.maestro.adapters.persistence

import dev.maestro.domain.definition.NodeId
import dev.maestro.domain.definition.ParameterName
import dev.maestro.domain.execution.JournalEntry
import dev.maestro.domain.execution.JournalKind
import dev.maestro.domain.execution.NodeRun
import dev.maestro.domain.execution.NodeState
import dev.maestro.domain.order.AttributeName
import dev.maestro.domain.order.Order
import dev.maestro.domain.order.OrderId
import dev.maestro.domain.order.OrderStatus
import java.time.Instant

/** Storage contract of an instance. Versioned independently of the domain model. */
internal data class InstanceDocument(
    val schemaVersion: Int = 1,
    val order: OrderDocument,
    val nodes: List<NodeRunDocument>,
    val journal: List<JournalDocument>,
)

internal data class OrderDocument(val id: String, val status: String, val attributes: Map<String, String>)

internal data class NodeRunDocument(
    val nodeId: String,
    val state: StateDocument,
    val inputs: Map<String, String>,
    val outputs: Map<String, String>,
    val lastError: String?,
)

/** Flat representation of [NodeState]: [type] tells which of the optional fields are set. */
internal data class StateDocument(
    val type: String,
    val attempt: Int? = null,
    val at: String? = null,
    val tacit: Boolean? = null,
    val reason: String? = null,
)

internal data class JournalDocument(val at: String, val kind: String, val node: String?, val detail: String)

internal fun Order.toDocument() = OrderDocument(id.value, status.value, attributes.mapKeys { (name, _) -> name.value })

internal fun OrderDocument.toDomain() = Order(OrderId(id), OrderStatus(status), attributes.mapKeys { (name, _) -> AttributeName(name) })

internal fun NodeRun.toDocument() =
    NodeRunDocument(
        nodeId = nodeId.value,
        state = state.toDocument(),
        inputs = inputs.mapKeys { (name, _) -> name.value },
        outputs = outputs,
        lastError = lastError,
    )

internal fun NodeRunDocument.toDomain() =
    NodeRun(
        nodeId = NodeId(nodeId),
        state = state.toDomain(),
        inputs = inputs.mapKeys { (name, _) -> ParameterName(name) },
        outputs = outputs,
        lastError = lastError,
    )

internal fun JournalEntry.toDocument() = JournalDocument(at.toString(), kind.name, node?.value, detail)

internal fun JournalDocument.toDomain() = JournalEntry(Instant.parse(at), JournalKind.valueOf(kind), node?.let(::NodeId), detail)

private fun NodeState.toDocument(): StateDocument =
    when (this) {
        NodeState.NotStarted -> StateDocument("NOT_STARTED")
        is NodeState.Calling -> StateDocument("CALLING", attempt = attempt, at = since.toString())
        is NodeState.WaitingRetry -> StateDocument("WAITING_RETRY", attempt = nextAttempt, at = retryAt.toString())
        is NodeState.AwaitingCallback -> StateDocument("AWAITING_CALLBACK", attempt = attempt, at = deadline.toString())
        is NodeState.Succeeded -> StateDocument("SUCCEEDED", at = at.toString(), tacit = tacit)
        is NodeState.Skipped -> StateDocument("SKIPPED", reason = reason)
        is NodeState.Failed -> StateDocument("FAILED", reason = reason)
        NodeState.Abandoned -> StateDocument("ABANDONED")
        is NodeState.Compensating -> StateDocument("COMPENSATING", attempt = attempt, at = since.toString())
        is NodeState.WaitingCompensationRetry ->
            StateDocument("WAITING_COMPENSATION_RETRY", attempt = nextAttempt, at = retryAt.toString())
        NodeState.Compensated -> StateDocument("COMPENSATED")
        is NodeState.CompensationFailed -> StateDocument("COMPENSATION_FAILED", reason = reason)
    }

private fun StateDocument.toDomain(): NodeState =
    when (type) {
        "NOT_STARTED" -> NodeState.NotStarted
        "CALLING" -> NodeState.Calling(attempt(), instant())
        "WAITING_RETRY" -> NodeState.WaitingRetry(attempt(), instant())
        "AWAITING_CALLBACK" -> NodeState.AwaitingCallback(attempt(), instant())
        "SUCCEEDED" -> NodeState.Succeeded(instant(), tacit ?: false)
        "SKIPPED" -> NodeState.Skipped(reason.orEmpty())
        "FAILED" -> NodeState.Failed(reason.orEmpty())
        "ABANDONED" -> NodeState.Abandoned
        "COMPENSATING" -> NodeState.Compensating(attempt(), instant())
        "WAITING_COMPENSATION_RETRY" -> NodeState.WaitingCompensationRetry(attempt(), instant())
        "COMPENSATED" -> NodeState.Compensated
        "COMPENSATION_FAILED" -> NodeState.CompensationFailed(reason.orEmpty())
        else -> error("Unknown node state '$type' in storage")
    }

private fun StateDocument.attempt(): Int = checkNotNull(attempt) { "State $type is stored without attempt" }

private fun StateDocument.instant(): Instant = Instant.parse(checkNotNull(at) { "State $type is stored without instant" })
