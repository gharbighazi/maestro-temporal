package dev.maestro.adapters.rest

import dev.maestro.application.port.inbound.Subscription
import dev.maestro.application.port.inbound.WatchWorkflowInstances
import org.springframework.http.MediaType
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter
import java.io.IOException

/**
 * Server-Sent Events: one `instance-changed` event (data = instance id) each time an instance changes.
 * The browser then reloads what it displays.
 */
@RestController
class InstanceEventsController(
    private val watchInstances: WatchWorkflowInstances,
) {
    @GetMapping("/api/events", produces = [MediaType.TEXT_EVENT_STREAM_VALUE])
    fun events(): SseEmitter {
        val emitter = SseEmitter(NO_TIMEOUT)
        lateinit var subscription: Subscription
        subscription =
            watchInstances.subscribe { id ->
                try {
                    emitter.send(SseEmitter.event().name("instance-changed").data(id.toString()))
                } catch (e: IOException) {
                    subscription.cancel()
                    emitter.completeWithError(e)
                }
            }
        emitter.onCompletion { subscription.cancel() }
        emitter.onTimeout { subscription.cancel() }
        emitter.onError { subscription.cancel() }
        emitter.send(SseEmitter.event().name("connected").data("ok"))
        return emitter
    }

    private companion object {
        const val NO_TIMEOUT = 0L
    }
}
