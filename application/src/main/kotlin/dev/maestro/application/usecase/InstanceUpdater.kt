package dev.maestro.application.usecase

import dev.maestro.application.UnknownWorkflowInstance
import dev.maestro.application.port.outbound.PartnerGateway
import dev.maestro.application.port.outbound.WorkflowInstances
import dev.maestro.domain.execution.Action
import dev.maestro.domain.execution.PartnerResponse
import dev.maestro.domain.execution.WorkflowInstance
import dev.maestro.domain.execution.WorkflowInstanceId
import java.time.Clock
import java.time.Instant
import java.util.concurrent.Executor
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlin.math.absoluteValue

/**
 * The engine loop shared by the use cases: load an instance, apply a change, save it, notify the
 * watchers, then perform the actions it produced (in background) and feed their results back.
 *
 * Changes to one instance are serialized by a lock; different instances progress in parallel.
 * The lock is local to the JVM: a single node runs the prototype (see the ADR to write for a cluster).
 */
class InstanceUpdater(
    private val instances: WorkflowInstances,
    private val partners: PartnerGateway,
    private val clock: Clock,
    private val executor: Executor,
    private val changeFeed: InstanceChangeFeed,
) {
    private val locks = Array(LOCK_STRIPES) { ReentrantLock() }

    fun create(instance: WorkflowInstance) {
        val actions = lockFor(instance.id).withLock { instance.pullPendingActions().also { instances.save(instance) } }
        afterChange(instance.id, actions)
    }

    fun update(
        id: WorkflowInstanceId,
        change: (WorkflowInstance, Instant) -> Unit,
    ) {
        val actions =
            lockFor(id).withLock {
                val instance = instances.findById(id) ?: throw UnknownWorkflowInstance(id)
                change(instance, clock.instant())
                instance.pullPendingActions().also { instances.save(instance) }
            }
        afterChange(id, actions)
    }

    private fun afterChange(
        id: WorkflowInstanceId,
        actions: List<Action>,
    ) {
        changeFeed.publish(id)
        actions.forEach { action -> executor.execute { perform(action) } }
    }

    private fun perform(action: Action) {
        val response = callPartner(action)
        update(action.instanceId) { instance, now ->
            when (action) {
                is Action.CallPartner -> instance.recordCallResponse(action.nodeId, action.attempt, response, now)
                is Action.Compensate -> instance.recordCompensationResponse(action.nodeId, action.attempt, response, now)
            }
        }
    }

    /** Any unexpected exception of the gateway is a technical failure: the retry policy will handle it. */
    private fun callPartner(action: Action): PartnerResponse =
        try {
            when (action) {
                is Action.CallPartner -> partners.call(action)
                is Action.Compensate -> partners.compensate(action)
            }
        } catch (e: RuntimeException) {
            logger.log(System.Logger.Level.WARNING, "Call ${action.idempotencyKey} (attempt ${action.attempt}) failed", e)
            PartnerResponse.Unavailable(e.message ?: e.javaClass.simpleName)
        }

    private fun lockFor(id: WorkflowInstanceId) = locks[id.hashCode().absoluteValue % LOCK_STRIPES]

    private companion object {
        const val LOCK_STRIPES = 64
        val logger: System.Logger = System.getLogger(InstanceUpdater::class.java.name)
    }
}
