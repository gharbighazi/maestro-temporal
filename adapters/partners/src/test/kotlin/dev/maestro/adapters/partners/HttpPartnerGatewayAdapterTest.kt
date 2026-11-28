package dev.maestro.adapters.partners

import dev.maestro.domain.definition.CallMode
import dev.maestro.domain.definition.NodeId
import dev.maestro.domain.definition.ParameterName
import dev.maestro.domain.definition.PartnerCode
import dev.maestro.domain.definition.PartnerOperation
import dev.maestro.domain.definition.PartnerStatus
import dev.maestro.domain.execution.Action
import dev.maestro.domain.execution.PartnerResponse
import dev.maestro.domain.execution.WorkflowInstanceId
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.http.HttpMethod
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.test.web.client.MockRestServiceServer
import org.springframework.test.web.client.match.MockRestRequestMatchers.content
import org.springframework.test.web.client.match.MockRestRequestMatchers.header
import org.springframework.test.web.client.match.MockRestRequestMatchers.method
import org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo
import org.springframework.test.web.client.response.MockRestResponseCreators.withException
import org.springframework.test.web.client.response.MockRestResponseCreators.withStatus
import org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess
import org.springframework.web.client.RestClient
import java.io.IOException
import java.net.URI
import java.util.UUID

class HttpPartnerGatewayAdapterTest {
    private val builder = RestClient.builder()
    private val server = MockRestServiceServer.bindTo(builder).build()
    private val gateway =
        HttpPartnerGatewayAdapter(
            restClient = builder.build(),
            partnerBaseUrl = { URI.create("http://partners/$it") },
            callbackBaseUrl = { URI.create("http://maestro") },
        )

    private val instanceId = WorkflowInstanceId(UUID.fromString("00000000-0000-0000-0000-000000000001"))

    private fun studyCall() =
        Action.CallPartner(
            instanceId = instanceId,
            nodeId = NodeId("etude-financiere"),
            attempt = 2,
            operation = PartnerOperation(PartnerCode("student"), "etude-financiere"),
            mode = CallMode.ASYNCHRONOUS,
            inputs = mapOf(ParameterName("prix") to "1200.00"),
        )

    private fun reservationCall() =
        studyCall().copy(
            nodeId = NodeId("reservation-materiel"),
            operation = PartnerOperation(PartnerCode("uber"), "reservation-materiel"),
            mode = CallMode.SYNCHRONOUS,
        )

    @Test
    fun `should send the inputs, the idempotency key and the callback URL to an asynchronous partner`() {
        server.expect(requestTo("http://partners/student/etude-financiere"))
            .andExpect(method(HttpMethod.POST))
            .andExpect(header("Idempotency-Key", "$instanceId:etude-financiere:call"))
            .andExpect(header("X-Attempt", "2"))
            .andExpect(header("X-Callback-Url", "http://maestro/api/callbacks/$instanceId/etude-financiere"))
            .andExpect(content().json("""{"prix":"1200.00"}"""))
            .andRespond(withStatus(HttpStatus.ACCEPTED).contentType(MediaType.APPLICATION_JSON).body("""{"outputs":{"etudeId":"E-1"}}"""))

        val response = gateway.call(studyCall())

        assertThat(response).isEqualTo(PartnerResponse.Accepted(mapOf("etudeId" to "E-1")))
        server.verify()
    }

    @Test
    fun `should read the status of a synchronous answer`() {
        server.expect(requestTo("http://partners/uber/reservation-materiel"))
            .andRespond(withSuccess("""{"status":"materiel_reserve","outputs":{"reservationId":"R-1"}}""", MediaType.APPLICATION_JSON))

        val response = gateway.call(reservationCall())

        assertThat(response).isEqualTo(PartnerResponse.Completed(PartnerStatus("materiel_reserve"), mapOf("reservationId" to "R-1")))
    }

    @Test
    fun `should map a 4xx to a functional refusal`() {
        server.expect(requestTo("http://partners/uber/reservation-materiel"))
            .andRespond(withStatus(HttpStatus.UNPROCESSABLE_CONTENT).body("matériel indisponible"))

        assertThat(gateway.call(reservationCall())).isEqualTo(PartnerResponse.Rejected("HTTP 422 matériel indisponible"))
    }

    @Test
    fun `should map a 5xx and a network error to a technical failure`() {
        server.expect(requestTo("http://partners/uber/reservation-materiel")).andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE))
        server.expect(requestTo("http://partners/uber/reservation-materiel")).andRespond(withException(IOException("connection refused")))

        assertThat(gateway.call(reservationCall())).isEqualTo(PartnerResponse.Unavailable("HTTP 503"))
        assertThat(gateway.call(reservationCall())).isEqualTo(PartnerResponse.Unavailable("connection refused"))
    }

    @Test
    fun `should send the inputs and outputs of the node to the compensation operation`() {
        server.expect(requestTo("http://partners/student/annuler-etude"))
            .andExpect(header("Idempotency-Key", "$instanceId:etude-financiere:compensation"))
            .andExpect(content().json("""{"inputs":{"prix":"1200.00"},"outputs":{"etudeId":"E-1"}}"""))
            .andRespond(withSuccess("""{"status":"annulee"}""", MediaType.APPLICATION_JSON))

        val compensation =
            Action.Compensate(
                instanceId = instanceId,
                nodeId = NodeId("etude-financiere"),
                attempt = 1,
                operation = PartnerOperation(PartnerCode("student"), "annuler-etude"),
                inputs = mapOf(ParameterName("prix") to "1200.00"),
                outputs = mapOf("etudeId" to "E-1"),
            )

        assertThat(gateway.compensate(compensation)).isEqualTo(PartnerResponse.Completed(PartnerStatus("annulee")))
    }
}
