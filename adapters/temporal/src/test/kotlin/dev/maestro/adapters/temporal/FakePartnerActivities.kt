package dev.maestro.adapters.temporal

import io.temporal.failure.ApplicationFailure
import java.util.concurrent.ConcurrentLinkedQueue

/** Partners whose answers are scripted per operation ("uber/reservation-materiel"); records every call. */
class FakePartnerActivities : PartnerActivities {
    private val scripts = mutableMapOf<String, ArrayDeque<() -> PartnerCallResult>>()
    val calls = ConcurrentLinkedQueue<Pair<String, Any>>()

    @Synchronized
    fun whenCalled(
        operation: String,
        vararg answers: () -> PartnerCallResult,
    ) {
        scripts.getOrPut(operation) { ArrayDeque() }.addAll(answers)
    }

    fun callsTo(operation: String) = calls.filter { it.first == operation }.map { it.second }

    override fun call(request: PartnerCallRequest) = answer("${request.partner}/${request.operation}", request)

    override fun compensate(request: CompensationRequest) = answer("${request.partner}/${request.operation}", request)

    @Synchronized
    private fun answer(
        operation: String,
        request: Any,
    ): PartnerCallResult {
        calls += operation to request
        val script = scripts[operation]?.removeFirstOrNull() ?: error("No scripted answer for $operation")
        return script()
    }

    companion object {
        fun respond(
            status: String,
            outputs: Map<String, String> = emptyMap(),
        ): () -> PartnerCallResult = { PartnerCallResult(status = status, outputs = outputs) }

        fun acknowledge(outputs: Map<String, String> = emptyMap()): () -> PartnerCallResult = { PartnerCallResult(acknowledged = true, outputs = outputs) }

        fun reject(reason: String): () -> PartnerCallResult = { throw ApplicationFailure.newNonRetryableFailure(reason, PartnerFailures.REJECTED) }

        fun unavailable(): () -> PartnerCallResult = { throw ApplicationFailure.newFailure("HTTP 503", PartnerFailures.UNAVAILABLE) }
    }
}
