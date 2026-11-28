package dev.partnersim

import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.time.Duration

@RestController
@RequestMapping("/simulators")
class SimulatorController(
    private val simulator: PartnerSimulator,
) {
    /** The partner API itself, as called by Maestro. */
    @PostMapping("/{partner}/{operation}")
    fun partnerCall(
        @PathVariable partner: String,
        @PathVariable operation: String,
        @RequestHeader("Idempotency-Key", required = false) idempotencyKey: String?,
        @RequestHeader("X-Callback-Url", required = false) callbackUrl: String?,
        @RequestBody body: Map<String, Any?>,
    ): ResponseEntity<Any> =
        when (val answer = simulator.handle(OperationKey(partner, operation), body, idempotencyKey, callbackUrl)) {
            is SimulatedAnswer.Respond -> ResponseEntity.ok(mapOf("status" to answer.status, "outputs" to answer.outputs))
            is SimulatedAnswer.Accept -> ResponseEntity.accepted().body(mapOf("outputs" to answer.outputs))
            is SimulatedAnswer.Reject -> ResponseEntity.unprocessableContent().body(answer.reason)
            SimulatedAnswer.Fail -> ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).build()
        }

    @GetMapping("/behaviours")
    fun behaviours(): List<BehaviourResource> = simulator.behaviours().map { (key, behaviour) -> BehaviourResource.of(key, behaviour) }

    @PutMapping("/behaviours/{partner}/{operation}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun configure(
        @PathVariable partner: String,
        @PathVariable operation: String,
        @RequestBody resource: BehaviourResource,
    ) = simulator.configure(OperationKey(partner, operation), resource.toBehaviour())

    @GetMapping("/pending")
    fun pending(): List<PendingRequest> = simulator.pendingRequests()

    @PostMapping("/pending/{requestId}/callback")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun callback(
        @PathVariable requestId: String,
        @RequestBody request: ManualCallback,
    ) = simulator.sendCallback(requestId, request.status, request.outputs)

    @DeleteMapping("/pending/{requestId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun forget(
        @PathVariable requestId: String,
    ) = simulator.forget(requestId)

    @GetMapping("/requests")
    fun requests(): List<ReceivedRequest> = simulator.receivedRequests()
}

data class BehaviourResource(
    val partner: String = "",
    val operation: String = "",
    val kind: BehaviourKind,
    val status: String = "ok",
    val outputs: Map<String, String> = emptyMap(),
    val callbackDelaySeconds: Long = 3,
) {
    fun toBehaviour() = Behaviour(kind, status, outputs, Duration.ofSeconds(callbackDelaySeconds))

    companion object {
        fun of(
            key: OperationKey,
            behaviour: Behaviour,
        ) = BehaviourResource(key.partner, key.operation, behaviour.kind, behaviour.status, behaviour.outputs, behaviour.callbackDelay.seconds)
    }
}

data class ManualCallback(val status: String, val outputs: Map<String, String> = emptyMap())
