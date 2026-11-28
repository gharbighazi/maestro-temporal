package dev.maestro.domain.execution

import dev.maestro.domain.definition.CallMode
import dev.maestro.domain.definition.NodeId
import dev.maestro.domain.definition.ParameterName
import dev.maestro.domain.definition.PartnerOperation
import dev.maestro.domain.definition.PartnerStatus
import java.time.Instant
import java.util.UUID

@JvmInline
value class WorkflowInstanceId(val value: UUID) {
    override fun toString() = value.toString()

    companion object {
        fun random() = WorkflowInstanceId(UUID.randomUUID())

        fun parse(value: String) = WorkflowInstanceId(UUID.fromString(value))
    }
}

enum class InstanceStatus(val isFinal: Boolean) {
    RUNNING(false),

    /** A node decided to stop the workflow: running nodes finish, no new node starts. */
    STOPPING(false),
    COMPENSATING(false),
    COMPLETED(true),
    STOPPED(true),

    /** A node failed and every compensation succeeded. */
    FAILED(true),

    /** A compensation failed: a human must intervene. */
    IN_ANOMALY(true),
}

/** Everything the engine knows about one node of one instance. */
data class NodeRun(
    val nodeId: NodeId,
    val state: NodeState,
    val inputs: Map<ParameterName, String> = emptyMap(),
    val outputs: Map<String, String> = emptyMap(),
    val lastError: String? = null,
)

enum class JournalKind {
    INSTANCE_STARTED,
    NODE_STARTED,
    NODE_SKIPPED,
    CALL_ACCEPTED,
    RESPONSE_RECEIVED,
    RESPONSE_IGNORED,
    CALLBACK_RECEIVED,
    CALLBACK_IGNORED,
    TIMED_OUT,
    RETRY_SCHEDULED,
    NODE_SUCCEEDED,
    NODE_FAILED,
    NODE_ABANDONED,
    ORDER_STATUS_CHANGED,
    WORKFLOW_STOPPING,
    COMPENSATION_STARTED,
    NODE_COMPENSATING,
    NODE_COMPENSATED,
    NODE_COMPENSATION_FAILED,
    INSTANCE_COMPLETED,
    INSTANCE_STOPPED,
    INSTANCE_FAILED,
    INSTANCE_IN_ANOMALY,
}

data class JournalEntry(
    val at: Instant,
    val kind: JournalKind,
    val node: NodeId? = null,
    val detail: String = "",
)

/** What a partner answered, as seen by the domain. */
sealed interface PartnerResponse {
    /** Final answer in the response (synchronous partner, or asynchronous partner answering at once). */
    data class Completed(val status: PartnerStatus, val outputs: Map<String, String> = emptyMap()) : PartnerResponse

    /** Asynchronous partner acknowledged the request; the result will come through a callback. */
    data class Accepted(val outputs: Map<String, String> = emptyMap()) : PartnerResponse

    /** Functional refusal: never retried. */
    data class Rejected(val reason: String) : PartnerResponse

    /** Technical failure (timeout, 5xx, network): retried according to the retry policy. */
    data class Unavailable(val reason: String) : PartnerResponse
}

/** Side effect the engine must perform, produced by the aggregate. */
sealed interface Action {
    val instanceId: WorkflowInstanceId
    val nodeId: NodeId
    val attempt: Int
    val operation: PartnerOperation

    /** Same key for every attempt, so the partner can detect a replayed call. */
    val idempotencyKey: String

    data class CallPartner(
        override val instanceId: WorkflowInstanceId,
        override val nodeId: NodeId,
        override val attempt: Int,
        override val operation: PartnerOperation,
        val mode: CallMode,
        val inputs: Map<ParameterName, String>,
    ) : Action {
        override val idempotencyKey get() = "$instanceId:$nodeId:call"
    }

    data class Compensate(
        override val instanceId: WorkflowInstanceId,
        override val nodeId: NodeId,
        override val attempt: Int,
        override val operation: PartnerOperation,
        val inputs: Map<ParameterName, String>,
        val outputs: Map<String, String>,
    ) : Action {
        override val idempotencyKey get() = "$instanceId:$nodeId:compensation"
    }
}
