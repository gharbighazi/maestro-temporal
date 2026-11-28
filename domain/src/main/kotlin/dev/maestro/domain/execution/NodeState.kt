package dev.maestro.domain.execution

import java.time.Instant

/** Execution state of one node of a workflow instance. */
sealed interface NodeState {
    /** Waiting for its predecessors. */
    data object NotStarted : NodeState

    /** A call to the partner is in flight. */
    data class Calling(val attempt: Int, val since: Instant) : NodeState

    /** The previous attempt hit a technical error; a new one is scheduled. */
    data class WaitingRetry(val nextAttempt: Int, val retryAt: Instant) : NodeState

    /** Asynchronous partner acknowledged the request; its callback is expected before the deadline. */
    data class AwaitingCallback(val attempt: Int, val deadline: Instant) : NodeState

    data class Succeeded(val at: Instant, val tacit: Boolean) : NodeState

    /** Not executed: condition not met, predecessor skipped, or workflow stopped/failed before it. */
    data class Skipped(val reason: String) : NodeState

    data class Failed(val reason: String) : NodeState

    /** Was running when the workflow failed and has nothing to compensate: its result is no longer awaited. */
    data object Abandoned : NodeState

    data class Compensating(val attempt: Int, val since: Instant) : NodeState

    data class WaitingCompensationRetry(val nextAttempt: Int, val retryAt: Instant) : NodeState

    data object Compensated : NodeState

    data class CompensationFailed(val reason: String) : NodeState
}

/** True while the node still has something to do (call, wait, retry, compensation). */
val NodeState.isActive: Boolean
    get() =
        when (this) {
            NodeState.NotStarted,
            is NodeState.Calling,
            is NodeState.WaitingRetry,
            is NodeState.AwaitingCallback,
            is NodeState.Compensating,
            is NodeState.WaitingCompensationRetry,
            -> true
            is NodeState.Succeeded,
            is NodeState.Skipped,
            is NodeState.Failed,
            NodeState.Abandoned,
            NodeState.Compensated,
            is NodeState.CompensationFailed,
            -> false
        }
