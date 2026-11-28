package dev.maestro.application.usecase

import dev.maestro.application.port.inbound.Subscription
import dev.maestro.application.port.inbound.WatchWorkflowInstances
import dev.maestro.domain.execution.WorkflowInstanceId
import java.util.concurrent.CopyOnWriteArrayList

/** In-process publish/subscribe of instance changes. */
class InstanceChangeFeed : WatchWorkflowInstances {
    private val listeners = CopyOnWriteArrayList<(WorkflowInstanceId) -> Unit>()

    override fun subscribe(onChange: (WorkflowInstanceId) -> Unit): Subscription {
        listeners += onChange
        return Subscription { listeners -= onChange }
    }

    fun publish(id: WorkflowInstanceId) {
        listeners.forEach { listener ->
            try {
                listener(id)
            } catch (e: RuntimeException) {
                // A broken watcher (e.g. a closed browser connection) must never break the engine.
                logger.log(System.Logger.Level.DEBUG, "Watcher failed, unsubscribing it", e)
                listeners -= listener
            }
        }
    }

    private companion object {
        val logger: System.Logger = System.getLogger(InstanceChangeFeed::class.java.name)
    }
}
