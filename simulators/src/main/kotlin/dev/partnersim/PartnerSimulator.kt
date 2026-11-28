package dev.partnersim

import java.net.URI
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedDeque
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Stand-in for the real partners, for demonstrations and end-to-end tests only.
 * Each operation of each partner behaves as configured: answer, acknowledge then call back,
 * acknowledge and wait for a manual callback, refuse, or be down.
 */
class PartnerSimulator(
    private val callbackSender: CallbackSender,
    private val clock: Clock = Clock.systemUTC(),
    private val scheduler: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor(),
) {
    private val behaviours = ConcurrentHashMap<OperationKey, Behaviour>(DEFAULT_BEHAVIOURS)
    private val pending = ConcurrentHashMap<String, PendingRequest>()
    private val received = ConcurrentLinkedDeque<ReceivedRequest>()
    private val sequence = AtomicInteger()

    fun behaviours(): Map<OperationKey, Behaviour> = behaviours.toSortedMap(compareBy({ it.partner }, { it.operation }))

    fun configure(
        key: OperationKey,
        behaviour: Behaviour,
    ) {
        behaviours[key] = behaviour
    }

    fun pendingRequests(): List<PendingRequest> = pending.values.sortedBy { it.receivedAt }

    fun receivedRequests(): List<ReceivedRequest> = received.toList()

    /** Handles a call from Maestro and returns what the partner answers. */
    fun handle(
        key: OperationKey,
        body: Map<String, Any?>,
        idempotencyKey: String?,
        callbackUrl: String?,
    ): SimulatedAnswer {
        val requestId = "${key.partner.take(2).uppercase()}-${sequence.incrementAndGet()}"
        received.addFirst(ReceivedRequest(requestId, key, idempotencyKey, body, Instant.now(clock)))
        while (received.size > MAX_RECEIVED) received.removeLast()

        val behaviour = behaviours[key] ?: Behaviour(BehaviourKind.REJECT, reason = "unknown operation $key")
        val outputs = behaviour.outputs.mapValues { (_, value) -> value.replace("{id}", requestId) }
        return when (behaviour.kind) {
            BehaviourKind.RESPOND -> SimulatedAnswer.Respond(behaviour.status, outputs)
            BehaviourKind.REJECT -> SimulatedAnswer.Reject(behaviour.reason)
            BehaviourKind.FAIL -> SimulatedAnswer.Fail
            BehaviourKind.ACCEPT_THEN_CALLBACK, BehaviourKind.ACCEPT_AND_WAIT -> {
                val url = callbackUrl ?: return SimulatedAnswer.Reject("missing X-Callback-Url header")
                val request = PendingRequest(requestId, key, URI.create(url), body, Instant.now(clock))
                pending[requestId] = request
                if (behaviour.kind == BehaviourKind.ACCEPT_THEN_CALLBACK) {
                    scheduler.schedule(
                        { sendCallback(requestId, behaviour.status, outputs) },
                        behaviour.callbackDelay.toMillis(),
                        TimeUnit.MILLISECONDS,
                    )
                }
                SimulatedAnswer.Accept(outputs)
            }
        }
    }

    /**
     * Sends the callback of a pending request. The request stays listed, so that a duplicated or a
     * late callback can be demonstrated; [forget] removes it.
     */
    fun sendCallback(
        requestId: String,
        status: String,
        outputs: Map<String, String> = emptyMap(),
    ) {
        val request = pending[requestId] ?: throw NoSuchElementException("No pending request $requestId")
        pending[requestId] = request.copy(callbacksSent = request.callbacksSent + 1, lastStatus = status)
        callbackSender.send(request.callbackUrl, status, outputs)
    }

    fun forget(requestId: String) {
        pending.remove(requestId)
    }

    companion object {
        private const val MAX_RECEIVED = 100

        val DEFAULT_BEHAVIOURS: Map<OperationKey, Behaviour> =
            mapOf(
                OperationKey("student", "etude-financiere") to
                    Behaviour(
                        BehaviourKind.ACCEPT_AND_WAIT,
                        status = "commande_valide_juridique",
                        outputs = mapOf("etudeId" to "{id}"),
                        callbackDelay = Duration.ofSeconds(5),
                    ),
                OperationKey("student", "annuler-etude") to Behaviour(BehaviourKind.RESPOND, status = "etude_annulee"),
                OperationKey("uber", "reservation-materiel") to
                    Behaviour(BehaviourKind.RESPOND, status = "materiel_reserve", outputs = mapOf("reservationId" to "{id}")),
                OperationKey("uber", "annuler-reservation") to Behaviour(BehaviourKind.RESPOND, status = "reservation_annulee"),
                OperationKey("assureur", "assurance") to Behaviour(BehaviourKind.RESPOND, status = "assure"),
                OperationKey("assureur", "resilier") to Behaviour(BehaviourKind.RESPOND, status = "resilie"),
                OperationKey("transporteur", "livraison") to
                    Behaviour(BehaviourKind.ACCEPT_THEN_CALLBACK, status = "livre", callbackDelay = Duration.ofSeconds(8)),
            )
    }
}

data class OperationKey(val partner: String, val operation: String) {
    override fun toString() = "$partner/$operation"
}

enum class BehaviourKind {
    /** 200 with the configured status (synchronous answer). */
    RESPOND,

    /** 202, then a callback with the configured status after the configured delay. */
    ACCEPT_THEN_CALLBACK,

    /** 202, then nothing: the callback is sent by hand (or never, to demonstrate a timeout). */
    ACCEPT_AND_WAIT,

    /** 422: functional refusal. */
    REJECT,

    /** 503: partner down. */
    FAIL,
}

data class Behaviour(
    val kind: BehaviourKind,
    val status: String = "ok",
    val outputs: Map<String, String> = emptyMap(),
    val callbackDelay: Duration = Duration.ofSeconds(3),
    val reason: String = "refusé par le simulateur",
)

sealed interface SimulatedAnswer {
    data class Respond(val status: String, val outputs: Map<String, String>) : SimulatedAnswer

    data class Accept(val outputs: Map<String, String>) : SimulatedAnswer

    data class Reject(val reason: String) : SimulatedAnswer

    data object Fail : SimulatedAnswer
}

data class PendingRequest(
    val id: String,
    val key: OperationKey,
    val callbackUrl: URI,
    val body: Map<String, Any?>,
    val receivedAt: Instant,
    val callbacksSent: Int = 0,
    val lastStatus: String? = null,
)

data class ReceivedRequest(
    val id: String,
    val key: OperationKey,
    val idempotencyKey: String?,
    val body: Map<String, Any?>,
    val at: Instant,
)

fun interface CallbackSender {
    fun send(
        url: URI,
        status: String,
        outputs: Map<String, String>,
    )
}
