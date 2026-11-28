package dev.maestro.adapters.partners

import dev.maestro.application.port.outbound.PartnerGateway
import dev.maestro.domain.definition.CallMode
import dev.maestro.domain.definition.PartnerCode
import dev.maestro.domain.definition.PartnerStatus
import dev.maestro.domain.execution.Action
import dev.maestro.domain.execution.PartnerResponse
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.web.client.RestClient
import org.springframework.web.client.RestClientException
import java.net.URI

/**
 * HTTP contract with the partners (see docs/chapitres/06-interactions-partenaires.adoc):
 *
 * - `POST {partner base URL}/{operation}` with the inputs as a JSON object;
 * - headers `Idempotency-Key` (identical for every attempt), `X-Attempt`, and for asynchronous
 *   partners `X-Callback-Url` where the partner posts `{"status": ..., "outputs": {...}}`;
 * - `200` with `{"status": ..., "outputs": {...}}`: final answer; `202` with optional
 *   `{"outputs": {...}}`: acknowledged, result by callback; `4xx`: functional refusal;
 *   `5xx` or network error: technical failure, retried by the engine.
 *
 * A compensation is `POST {partner base URL}/{compensation operation}` with `{"inputs": ..., "outputs": ...}`.
 */
class HttpPartnerGatewayAdapter(
    private val restClient: RestClient,
    private val partnerBaseUrl: (PartnerCode) -> URI,
    private val callbackBaseUrl: () -> URI,
) : PartnerGateway {
    override fun call(action: Action.CallPartner): PartnerResponse {
        val body = action.inputs.mapKeys { (name, _) -> name.value }
        return post(action, body) {
            if (action.mode == CallMode.ASYNCHRONOUS) {
                header(CALLBACK_URL, "${callbackBaseUrl()}/api/callbacks/${action.instanceId}/${action.nodeId}")
            }
        }
    }

    override fun compensate(action: Action.Compensate): PartnerResponse {
        val body = CompensationRequest(action.inputs.mapKeys { (name, _) -> name.value }, action.outputs)
        return post(action, body) {}
    }

    private fun post(
        action: Action,
        body: Any,
        extraHeaders: RestClient.RequestBodySpec.() -> Unit,
    ): PartnerResponse {
        val url = URI.create("${partnerBaseUrl(action.operation.partner)}/${action.operation.name}")
        return try {
            restClient.post()
                .uri(url)
                .contentType(MediaType.APPLICATION_JSON)
                .header(IDEMPOTENCY_KEY, action.idempotencyKey)
                .header(ATTEMPT, action.attempt.toString())
                .apply(extraHeaders)
                .body(body)
                .exchange { _, response ->
                    val status = response.statusCode
                    when {
                        status.isSameCodeAs(HttpStatus.ACCEPTED) ->
                            PartnerResponse.Accepted(response.bodyTo(PartnerAnswer::class.java)?.outputs.orEmpty())
                        status.is2xxSuccessful -> completed(response.bodyTo(PartnerAnswer::class.java))
                        status.is4xxClientError ->
                            PartnerResponse.Rejected("HTTP ${status.value()} ${response.body.readAllBytes().toString(Charsets.UTF_8)}".trim())
                        else -> PartnerResponse.Unavailable("HTTP ${status.value()}")
                    }
                }
                ?: PartnerResponse.Unavailable("empty response")
        } catch (e: RestClientException) {
            PartnerResponse.Unavailable(e.mostSpecificCause.message ?: e.javaClass.simpleName)
        }
    }

    private fun completed(answer: PartnerAnswer?): PartnerResponse {
        val status = answer?.status
        return if (status.isNullOrBlank()) {
            PartnerResponse.Rejected("answer without status")
        } else {
            PartnerResponse.Completed(PartnerStatus(status), answer.outputs.orEmpty())
        }
    }

    private companion object {
        const val IDEMPOTENCY_KEY = "Idempotency-Key"
        const val ATTEMPT = "X-Attempt"
        const val CALLBACK_URL = "X-Callback-Url"
    }
}

internal data class PartnerAnswer(val status: String? = null, val outputs: Map<String, String>? = null)

internal data class CompensationRequest(val inputs: Map<String, String>, val outputs: Map<String, String>)
