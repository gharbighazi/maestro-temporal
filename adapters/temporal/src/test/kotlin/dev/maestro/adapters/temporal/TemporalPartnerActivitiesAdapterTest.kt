package dev.maestro.adapters.temporal

import dev.maestro.application.port.outbound.PartnerGateway
import dev.maestro.domain.definition.CallMode
import dev.maestro.domain.definition.PartnerStatus
import dev.maestro.domain.execution.Action
import dev.maestro.domain.execution.PartnerResponse
import io.temporal.activity.ActivityOptions
import io.temporal.client.WorkflowClientOptions
import io.temporal.common.RetryOptions
import io.temporal.failure.ActivityFailure
import io.temporal.failure.ApplicationFailure
import io.temporal.testing.TestActivityEnvironment
import io.temporal.testing.TestEnvironmentOptions
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.catchThrowableOfType
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import java.time.Duration

class TemporalPartnerActivitiesAdapterTest {
    private val received = mutableListOf<Action>()
    private var answer: PartnerResponse = PartnerResponse.Completed(PartnerStatus("materiel_reserve"))

    private val gateway =
        object : PartnerGateway {
            override fun call(action: Action.CallPartner): PartnerResponse = answer.also { received += action }

            override fun compensate(action: Action.Compensate): PartnerResponse = answer.also { received += action }
        }

    private val environment =
        TestActivityEnvironment.newInstance(
            TestEnvironmentOptions.newBuilder()
                .setWorkflowClientOptions(WorkflowClientOptions.newBuilder().setDataConverter(TemporalSerialization.dataConverter).build())
                .build(),
        )

    init {
        environment.registerActivitiesImplementations(TemporalPartnerActivitiesAdapter(gateway))
    }

    @AfterEach
    fun close() = environment.close()

    private val activities: PartnerActivities =
        environment.newActivityStub(
            PartnerActivities::class.java,
            ActivityOptions.newBuilder()
                .setStartToCloseTimeout(Duration.ofSeconds(5))
                .setRetryOptions(RetryOptions.newBuilder().setMaximumAttempts(1).build())
                .build(),
        )

    private val workflowId = "00000000-0000-0000-0000-000000000042"
    private val reservation = PartnerCallRequest(workflowId, "reservation-materiel", "uber", "reservation-materiel", false, mapOf("quantite" to "4"))

    @Test
    fun `should call the partner through the gateway, with the same idempotency key as before`() {
        val result = activities.call(reservation)

        assertThat(result).isEqualTo(PartnerCallResult(status = "materiel_reserve"))
        val action = received.single() as Action.CallPartner
        assertThat(action.mode).isEqualTo(CallMode.SYNCHRONOUS)
        // The attempt number comes from Temporal (starts at 1 on a real server; TestActivityEnvironment leaves it at 0).
        assertThat(action.idempotencyKey).isEqualTo("$workflowId:reservation-materiel:call")
        assertThat(action.inputs.mapKeys { it.key.value }).isEqualTo(mapOf("quantite" to "4"))
    }

    @Test
    fun `should report an acknowledgement of an asynchronous partner`() {
        answer = PartnerResponse.Accepted(mapOf("etudeId" to "E-1"))

        val result = activities.call(reservation.copy(asynchronous = true))

        assertThat(result).isEqualTo(PartnerCallResult(acknowledged = true, outputs = mapOf("etudeId" to "E-1")))
        assertThat((received.single() as Action.CallPartner).mode).isEqualTo(CallMode.ASYNCHRONOUS)
    }

    @Test
    fun `should turn a refusal into a non retryable failure and a technical error into a retryable one`() {
        answer = PartnerResponse.Rejected("matériel indisponible")
        val refusal = catchThrowableOfType(ActivityFailure::class.java) { activities.call(reservation) }.cause as ApplicationFailure

        answer = PartnerResponse.Unavailable("HTTP 503")
        val outage = catchThrowableOfType(ActivityFailure::class.java) { activities.call(reservation) }.cause as ApplicationFailure

        assertThat(refusal.type).isEqualTo(PartnerFailures.REJECTED)
        assertThat(refusal.isNonRetryable).isTrue()
        assertThat(outage.type).isEqualTo(PartnerFailures.UNAVAILABLE)
        assertThat(outage.isNonRetryable).isFalse()
    }

    @Test
    fun `should send the inputs and outputs of the node to the compensation`() {
        answer = PartnerResponse.Completed(PartnerStatus("reservation_annulee"))

        activities.compensate(CompensationRequest(workflowId, "reservation-materiel", "uber", "annuler-reservation", mapOf("quantite" to "4"), mapOf("reservationId" to "R-7")))

        val action = received.single() as Action.Compensate
        assertThat(action.operation.name).isEqualTo("annuler-reservation")
        assertThat(action.outputs).containsEntry("reservationId", "R-7")
        assertThat(action.idempotencyKey).isEqualTo("$workflowId:reservation-materiel:compensation")
    }
}
