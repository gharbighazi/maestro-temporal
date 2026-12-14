package dev.maestro.domain.execution

import dev.maestro.domain.definition.CallMode
import dev.maestro.domain.definition.Decision
import dev.maestro.domain.definition.NodeDefinition
import dev.maestro.domain.definition.NodeId
import dev.maestro.domain.definition.OutcomeTrigger
import dev.maestro.domain.definition.PartnerStatus
import dev.maestro.domain.definition.ValueSource
import dev.maestro.domain.definition.WorkflowDefinition
import dev.maestro.domain.execution.NodeState.Abandoned
import dev.maestro.domain.execution.NodeState.AwaitingCallback
import dev.maestro.domain.execution.NodeState.Calling
import dev.maestro.domain.execution.NodeState.Compensated
import dev.maestro.domain.execution.NodeState.Compensating
import dev.maestro.domain.execution.NodeState.CompensationFailed
import dev.maestro.domain.execution.NodeState.Failed
import dev.maestro.domain.execution.NodeState.NotStarted
import dev.maestro.domain.execution.NodeState.Skipped
import dev.maestro.domain.execution.NodeState.Succeeded
import dev.maestro.domain.execution.NodeState.WaitingCompensationRetry
import dev.maestro.domain.execution.NodeState.WaitingRetry
import dev.maestro.domain.order.Order
import dev.maestro.domain.order.OrderStatus
import java.time.Duration
import java.time.Instant

/**
 * Execution of a workflow for one order. This aggregate holds every orchestration rule (R1–R10 of the
 * specification). It performs no I/O: it records the [Action]s to execute, and is told their results
 * through [recordCallResponse], [recordCallback], [recordCompensationResponse] and [wakeUp].
 */
class WorkflowInstance private constructor(
    val id: WorkflowInstanceId,
    val definition: WorkflowDefinition,
    order: Order,
    runs: Map<NodeId, NodeRun>,
    status: InstanceStatus,
    val startedAt: Instant,
    journal: List<JournalEntry>,
    val version: Long,
) {
    var order: Order = order
        private set

    var status: InstanceStatus = status
        private set

    private val runs: MutableMap<NodeId, NodeRun> = LinkedHashMap(runs)
    private val entries: MutableList<JournalEntry> = journal.toMutableList()
    private val pendingActions: MutableList<Action> = mutableListOf()

    /** Order status of a failure decided by an outcome rule (e.g. legal refusal): kept once compensated. */
    private var failureOrderStatus: OrderStatus? = null

    init {
        require(runs.keys == definition.nodes.map { it.id }.toSet()) { "Instance $id must have one run per node" }
    }

    /** Node runs, in the topological order of the definition. */
    val nodeRuns: List<NodeRun> get() = definition.nodes.map { run(it.id) }

    val journal: List<JournalEntry> get() = entries.toList()

    fun run(nodeId: NodeId): NodeRun = runs[nodeId] ?: throw IllegalArgumentException("Unknown node $nodeId in instance $id")

    /** Actions produced since the last call; the caller is responsible for performing them. */
    fun pullPendingActions(): List<Action> = pendingActions.toList().also { pendingActions.clear() }

    /** Earliest instant at which [wakeUp] has something to do, or null. */
    fun nextWakeUp(): Instant? =
        runs.values.mapNotNull { run ->
            when (val state = run.state) {
                is AwaitingCallback -> state.deadline
                is WaitingRetry -> state.retryAt
                is WaitingCompensationRetry -> state.retryAt
                is Calling -> state.since + IN_FLIGHT_TIMEOUT
                is Compensating -> state.since + IN_FLIGHT_TIMEOUT
                else -> null
            }
        }.minOrNull()

    // ---------------------------------------------------------------- events coming from the outside

    fun recordCallResponse(
        nodeId: NodeId,
        attempt: Int,
        response: PartnerResponse,
        now: Instant,
    ) {
        val state = run(nodeId).state
        if (state !is Calling || state.attempt != attempt) {
            journal(now, JournalKind.RESPONSE_IGNORED, nodeId, "attempt $attempt, node is ${state.label()}")
            return
        }
        val node = definition.node(nodeId)
        when (response) {
            is PartnerResponse.Completed -> {
                journal(now, JournalKind.RESPONSE_RECEIVED, nodeId, "status ${response.status}")
                addOutputs(nodeId, response.outputs)
                applyOutcome(node, OutcomeTrigger.StatusReceived(response.status), now)
            }
            is PartnerResponse.Accepted -> acceptAsynchronousCall(node, attempt, response, now)
            is PartnerResponse.Rejected -> fail(nodeId, "rejected by partner: ${response.reason}", now)
            is PartnerResponse.Unavailable -> retryCallOrFail(node, attempt, response.reason, now)
        }
        advance(now)
    }

    fun recordCallback(
        nodeId: NodeId,
        status: PartnerStatus,
        outputs: Map<String, String>,
        now: Instant,
    ) {
        val state = run(nodeId).state
        if (state !is AwaitingCallback) {
            journal(now, JournalKind.CALLBACK_IGNORED, nodeId, "status $status, node is ${state.label()}")
            return
        }
        journal(now, JournalKind.CALLBACK_RECEIVED, nodeId, "status $status")
        addOutputs(nodeId, outputs)
        applyOutcome(definition.node(nodeId), OutcomeTrigger.StatusReceived(status), now)
        advance(now)
    }

    fun recordCompensationResponse(
        nodeId: NodeId,
        attempt: Int,
        response: PartnerResponse,
        now: Instant,
    ) {
        val state = run(nodeId).state
        if (state !is Compensating || state.attempt != attempt) {
            journal(now, JournalKind.RESPONSE_IGNORED, nodeId, "compensation attempt $attempt, node is ${state.label()}")
            return
        }
        when (response) {
            is PartnerResponse.Completed, is PartnerResponse.Accepted -> {
                update(nodeId) { it.copy(state = Compensated) }
                journal(now, JournalKind.NODE_COMPENSATED, nodeId)
            }
            is PartnerResponse.Rejected -> compensationFailed(nodeId, "rejected by partner: ${response.reason}", now)
            is PartnerResponse.Unavailable -> retryCompensationOrFail(definition.node(nodeId), attempt, response.reason, now)
        }
        advance(now)
    }

    /** Handles every deadline reached at [now]: callback timeouts, scheduled retries, calls lost in flight. */
    fun wakeUp(now: Instant) {
        definition.nodes.forEach { node ->
            when (val state = run(node.id).state) {
                is AwaitingCallback ->
                    if (!now.isBefore(state.deadline)) {
                        journal(now, JournalKind.TIMED_OUT, node.id, "no callback before ${state.deadline}")
                        applyOutcome(node, OutcomeTrigger.TimedOut, now)
                    }
                is WaitingRetry -> if (!now.isBefore(state.retryAt)) call(node, state.nextAttempt, now)
                is WaitingCompensationRetry -> if (!now.isBefore(state.retryAt)) compensate(node, state.nextAttempt, now)
                is Calling ->
                    if (!now.isBefore(state.since + IN_FLIGHT_TIMEOUT)) {
                        retryCallOrFail(node, state.attempt, "no response received", now)
                    }
                is Compensating ->
                    if (!now.isBefore(state.since + IN_FLIGHT_TIMEOUT)) {
                        retryCompensationOrFail(node, state.attempt, "no response received", now)
                    }
                else -> Unit
            }
        }
        advance(now)
    }

    // ---------------------------------------------------------------- orchestration rules

    /** Starts every node that became ready, drives compensation, and closes the instance when nothing is left. */
    private fun advance(now: Instant) {
        if (status == InstanceStatus.RUNNING) startReadyNodes(now)
        if (status == InstanceStatus.COMPENSATING) compensateNext(now)
        closeIfDone(now)
    }

    /** R1, R2, R3: a node starts when all its predecessors succeeded and its condition holds. */
    private fun startReadyNodes(now: Instant) {
        for (node in definition.nodes) {
            if (status != InstanceStatus.RUNNING) return
            if (run(node.id).state != NotStarted) continue
            val predecessorStates = node.after.map { run(it).state }
            when {
                predecessorStates.any { it is Skipped } -> skip(node.id, "a predecessor was skipped", now)
                predecessorStates.all { it is Succeeded } ->
                    if (node.conditionHolds()) start(node, now) else skip(node.id, "condition not met", now)
                else -> Unit
            }
        }
    }

    private fun start(
        node: NodeDefinition,
        now: Instant,
    ) {
        val resolved = node.inputs.mapValues { (_, source) -> resolve(source) }
        val missing = resolved.filterValues { it == null }.keys
        if (missing.isNotEmpty()) {
            fail(node.id, "missing input values for $missing", now)
            return
        }
        update(node.id) { it.copy(inputs = resolved.mapValues { (_, value) -> requireNotNull(value) }) }
        journal(now, JournalKind.NODE_STARTED, node.id, node.canonical.operation.toString())
        node.orderStatusOnStart?.let { changeOrderStatus(it, now) }
        call(node, attempt = 1, now)
    }

    private fun call(
        node: NodeDefinition,
        attempt: Int,
        now: Instant,
    ) {
        update(node.id) { it.copy(state = Calling(attempt, now)) }
        pendingActions +=
            Action.CallPartner(id, node.id, attempt, node.canonical.operation, node.canonical.mode, run(node.id).inputs)
    }

    private fun acceptAsynchronousCall(
        node: NodeDefinition,
        attempt: Int,
        response: PartnerResponse.Accepted,
        now: Instant,
    ) {
        val timeout = node.canonical.callbackTimeout
        if (node.canonical.mode != CallMode.ASYNCHRONOUS || timeout == null) {
            fail(node.id, "synchronous partner acknowledged without answering", now)
            return
        }
        addOutputs(node.id, response.outputs)
        val deadline = now + timeout
        update(node.id) { it.copy(state = AwaitingCallback(attempt, deadline)) }
        journal(now, JournalKind.CALL_ACCEPTED, node.id, "callback expected before $deadline")
    }

    private fun retryCallOrFail(
        node: NodeDefinition,
        attempt: Int,
        reason: String,
        now: Instant,
    ) {
        update(node.id) { it.copy(lastError = reason) }
        val policy = node.canonical.retryPolicy
        if (status == InstanceStatus.COMPENSATING) {
            // The workflow already failed: the call never succeeded, so there is nothing to retry nor to compensate.
            abandon(node.id, now)
        } else if (policy.allowsAnotherAttemptAfter(attempt)) {
            val retryAt = now + policy.backoffAfter(attempt)
            update(node.id) { it.copy(state = WaitingRetry(attempt + 1, retryAt)) }
            journal(now, JournalKind.RETRY_SCHEDULED, node.id, "attempt $attempt failed ($reason), next at $retryAt")
        } else {
            fail(node.id, "partner unavailable after $attempt attempt(s): $reason", now)
        }
    }

    /** R5: the outcome rules of the node decide what a status, or a timeout, means. */
    private fun applyOutcome(
        node: NodeDefinition,
        trigger: OutcomeTrigger,
        now: Instant,
    ) {
        val rule = node.outcomeFor(trigger)
        if (rule == null) {
            fail(node.id, "no outcome defined for $trigger", now)
            return
        }
        when (rule.decision) {
            Decision.CONTINUE, Decision.STOP -> {
                val tacit = trigger == OutcomeTrigger.TimedOut
                update(node.id) { it.copy(state = Succeeded(now, tacit)) }
                journal(now, JournalKind.NODE_SUCCEEDED, node.id, if (tacit) "tacit success" else "on $trigger")
                if (status == InstanceStatus.RUNNING) rule.orderStatus?.let { changeOrderStatus(it, now) }
                if (rule.decision == Decision.STOP && status == InstanceStatus.RUNNING) stop(node.id, now)
            }
            Decision.FAIL -> {
                if (status == InstanceStatus.RUNNING) {
                    rule.orderStatus?.let { changeOrderStatus(it, now) }
                    failureOrderStatus = rule.orderStatus
                }
                fail(node.id, "failure decided on $trigger", now)
            }
        }
    }

    private fun stop(
        by: NodeId,
        now: Instant,
    ) {
        status = InstanceStatus.STOPPING
        journal(now, JournalKind.WORKFLOW_STOPPING, by)
        skipNotStartedNodes("workflow stopped", now)
    }

    /** R7: a failure stops the workflow and triggers the compensation of what already succeeded. */
    private fun fail(
        nodeId: NodeId,
        reason: String,
        now: Instant,
    ) {
        update(nodeId) { it.copy(state = Failed(reason), lastError = reason) }
        journal(now, JournalKind.NODE_FAILED, nodeId, reason)
        if (status == InstanceStatus.RUNNING || status == InstanceStatus.STOPPING) beginCompensation(now)
    }

    private fun beginCompensation(now: Instant) {
        status = InstanceStatus.COMPENSATING
        journal(now, JournalKind.COMPENSATION_STARTED)
        skipNotStartedNodes("workflow failed", now)
        definition.nodes.forEach { node ->
            when (run(node.id).state) {
                is WaitingRetry -> abandon(node.id, now)
                // Q-13: a branch still waiting for a callback is compensated right away when it can be.
                is AwaitingCallback -> if (!node.canonical.isCompensable) abandon(node.id, now)
                else -> Unit
            }
        }
    }

    /** Compensates one node at a time, the most recently succeeded first (reverse order). */
    private fun compensateNext(now: Instant) {
        val compensationInProgress =
            runs.values.any { it.state is Compensating || it.state is WaitingCompensationRetry }
        if (compensationInProgress) return
        val next =
            definition.nodes
                .filter { it.canonical.isCompensable }
                .map { it to run(it.id).state }
                .filter { (_, state) -> state is Succeeded || state is AwaitingCallback }
                .maxByOrNull { (_, state) -> if (state is Succeeded) state.at else Instant.MAX }
                ?.first
        if (next != null) {
            journal(now, JournalKind.NODE_COMPENSATING, next.id)
            compensate(next, attempt = 1, now)
        }
    }

    private fun compensate(
        node: NodeDefinition,
        attempt: Int,
        now: Instant,
    ) {
        val operation = requireNotNull(node.canonical.compensation) { "Node ${node.id} has no compensation" }
        update(node.id) { it.copy(state = Compensating(attempt, now)) }
        val nodeRun = run(node.id)
        pendingActions += Action.Compensate(id, node.id, attempt, operation, nodeRun.inputs, nodeRun.outputs)
    }

    private fun retryCompensationOrFail(
        node: NodeDefinition,
        attempt: Int,
        reason: String,
        now: Instant,
    ) {
        update(node.id) { it.copy(lastError = reason) }
        val policy = node.canonical.retryPolicy
        if (policy.allowsAnotherAttemptAfter(attempt)) {
            val retryAt = now + policy.backoffAfter(attempt)
            update(node.id) { it.copy(state = WaitingCompensationRetry(attempt + 1, retryAt)) }
            journal(now, JournalKind.RETRY_SCHEDULED, node.id, "compensation attempt $attempt failed ($reason), next at $retryAt")
        } else {
            compensationFailed(node.id, "compensation impossible after $attempt attempt(s): $reason", now)
        }
    }

    /** R8: a failed compensation puts the instance in anomaly (once every other compensation is done). */
    private fun compensationFailed(
        nodeId: NodeId,
        reason: String,
        now: Instant,
    ) {
        update(nodeId) { it.copy(state = CompensationFailed(reason), lastError = reason) }
        journal(now, JournalKind.NODE_COMPENSATION_FAILED, nodeId, reason)
    }

    private fun closeIfDone(now: Instant) {
        if (runs.values.any { it.state.isActive }) return
        when (status) {
            InstanceStatus.RUNNING -> close(InstanceStatus.COMPLETED, JournalKind.INSTANCE_COMPLETED, now)
            InstanceStatus.STOPPING -> close(InstanceStatus.STOPPED, JournalKind.INSTANCE_STOPPED, now)
            InstanceStatus.COMPENSATING ->
                if (runs.values.any { it.state is CompensationFailed }) {
                    changeOrderStatus(definition.orderStatusOnAnomaly, now)
                    close(InstanceStatus.IN_ANOMALY, JournalKind.INSTANCE_IN_ANOMALY, now)
                } else {
                    changeOrderStatus(failureOrderStatus ?: definition.orderStatusOnFailure, now)
                    close(InstanceStatus.FAILED, JournalKind.INSTANCE_FAILED, now)
                }
            InstanceStatus.COMPLETED, InstanceStatus.STOPPED, InstanceStatus.FAILED, InstanceStatus.IN_ANOMALY -> Unit
        }
    }

    private fun close(
        finalStatus: InstanceStatus,
        kind: JournalKind,
        now: Instant,
    ) {
        status = finalStatus
        journal(now, kind)
    }

    // ---------------------------------------------------------------- helpers

    private fun NodeDefinition.conditionHolds(): Boolean = condition?.let { resolve(it.source) == it.expected } ?: true

    private fun resolve(source: ValueSource): String? =
        when (source) {
            ValueSource.OrderStatusValue -> order.status.value
            is ValueSource.OrderAttribute -> order.attribute(source.name)
            is ValueSource.NodeOutput -> run(source.node).outputs[source.output]
        }

    private fun skipNotStartedNodes(
        reason: String,
        now: Instant,
    ) {
        definition.nodes
            .filter { run(it.id).state == NotStarted }
            .forEach { skip(it.id, reason, now) }
    }

    private fun skip(
        nodeId: NodeId,
        reason: String,
        now: Instant,
    ) {
        update(nodeId) { it.copy(state = Skipped(reason)) }
        journal(now, JournalKind.NODE_SKIPPED, nodeId, reason)
    }

    private fun abandon(
        nodeId: NodeId,
        now: Instant,
    ) {
        update(nodeId) { it.copy(state = Abandoned) }
        journal(now, JournalKind.NODE_ABANDONED, nodeId)
    }

    private fun changeOrderStatus(
        newStatus: OrderStatus,
        now: Instant,
    ) {
        if (order.status == newStatus) return
        journal(now, JournalKind.ORDER_STATUS_CHANGED, detail = "${order.status} → $newStatus")
        order = order.withStatus(newStatus)
    }

    private fun addOutputs(
        nodeId: NodeId,
        outputs: Map<String, String>,
    ) {
        if (outputs.isNotEmpty()) update(nodeId) { it.copy(outputs = it.outputs + outputs) }
    }

    private fun update(
        nodeId: NodeId,
        change: (NodeRun) -> NodeRun,
    ) {
        runs[nodeId] = change(run(nodeId))
    }

    private fun journal(
        at: Instant,
        kind: JournalKind,
        node: NodeId? = null,
        detail: String = "",
    ) {
        entries += JournalEntry(at, kind, node, detail)
    }

    private fun NodeState.label(): String = this::class.simpleName ?: "unknown"

    companion object {
        /** A call without any answer after this delay is considered lost (crash, network) and retried. */
        val IN_FLIGHT_TIMEOUT: Duration = Duration.ofMinutes(2)

        fun start(
            id: WorkflowInstanceId,
            definition: WorkflowDefinition,
            order: Order,
            now: Instant,
        ): WorkflowInstance {
            val instance =
                WorkflowInstance(
                    id = id,
                    definition = definition,
                    order = order,
                    runs = definition.nodes.associate { it.id to NodeRun(it.id, NotStarted) },
                    status = InstanceStatus.RUNNING,
                    startedAt = now,
                    journal = emptyList(),
                    version = 0,
                )
            instance.journal(now, JournalKind.INSTANCE_STARTED, detail = "${definition.id} for order ${order.id}")
            instance.advance(now)
            return instance
        }

        /** Rebuilds an instance from storage. No rule is applied. */
        fun restore(
            id: WorkflowInstanceId,
            definition: WorkflowDefinition,
            order: Order,
            runs: List<NodeRun>,
            status: InstanceStatus,
            startedAt: Instant,
            journal: List<JournalEntry>,
            version: Long,
        ) = WorkflowInstance(id, definition, order, runs.associateBy { it.nodeId }, status, startedAt, journal, version)
    }
}

