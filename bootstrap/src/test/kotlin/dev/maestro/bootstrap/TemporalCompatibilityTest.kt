package dev.maestro.bootstrap

import dev.maestro.adapters.temporal.OrderInput
import dev.maestro.adapters.temporal.PartnerCallback
import dev.maestro.adapters.temporal.ReservationThenStudyWorkflow
import dev.maestro.adapters.temporal.ReservationThenStudyWorkflowImpl
import dev.maestro.adapters.temporal.TASK_QUEUE
import dev.maestro.adapters.temporal.TemporalPartnerActivitiesAdapter
import dev.maestro.adapters.temporal.TemporalSerialization
import dev.maestro.adapters.temporal.WorkflowProgress
import dev.maestro.application.port.outbound.PartnerGateway
import dev.partnersim.OperationKey
import dev.partnersim.PartnerSimulator
import io.temporal.client.WorkflowClient
import io.temporal.client.WorkflowClientOptions
import io.temporal.client.WorkflowOptions
import io.temporal.client.WorkflowStub
import io.temporal.testing.TestEnvironmentOptions
import io.temporal.testing.TestWorkflowEnvironment
import org.assertj.core.api.Assertions.assertThat
import org.awaitility.kotlin.atMost
import org.awaitility.kotlin.await
import org.awaitility.kotlin.untilAsserted
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import java.time.Duration
import java.util.UUID

/**
 * Step 1 of the Temporal exploration: the Temporal SDK runs inside the real Spring Boot 4 application
 * (same classpath: gRPC, protobuf, Jackson 2 and 3) and its activities reach the partners through the
 * existing HTTP gateway and the embedded simulators.
 */
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = ["spring.datasource.url=jdbc:h2:mem:temporal-compat;DB_CLOSE_DELAY=-1"],
)
class TemporalCompatibilityTest {
    @Autowired
    private lateinit var partnerGateway: PartnerGateway

    @Autowired
    private lateinit var simulator: PartnerSimulator

    private val environment =
        TestWorkflowEnvironment.newInstance(
            TestEnvironmentOptions.newBuilder()
                .setWorkflowClientOptions(WorkflowClientOptions.newBuilder().setDataConverter(TemporalSerialization.dataConverter).build())
                .build(),
        )

    @AfterEach
    fun close() = environment.close()

    @Test
    fun `reservation then study, through the real HTTP gateway and the simulators`() {
        PartnerSimulator.DEFAULT_BEHAVIOURS.forEach(simulator::configure)
        val worker = environment.newWorker(TASK_QUEUE)
        worker.registerWorkflowImplementationTypes(ReservationThenStudyWorkflowImpl::class.java)
        worker.registerActivitiesImplementations(TemporalPartnerActivitiesAdapter(partnerGateway))
        environment.start()

        val workflowId = UUID.randomUUID().toString()
        val workflow =
            environment.workflowClient.newWorkflowStub(
                ReservationThenStudyWorkflow::class.java,
                WorkflowOptions.newBuilder().setTaskQueue(TASK_QUEUE).setWorkflowId(workflowId).build(),
            )
        WorkflowClient.start(
            workflow::run,
            OrderInput("cmd-temporal-1", mapOf("prix" to "1200.00", "date" to "2026-12-14", "adresseLivraison" to "12 rue des Lilas", "quantiteMateriel" to "4")),
        )

        // student acknowledged through HTTP and waits for a manual callback (simulator default)
        await atMost Duration.ofSeconds(15) untilAsserted {
            assertThat(simulator.pendingRequests().any { it.callbackUrl.path.contains(workflowId) }).isTrue()
        }
        val pending = simulator.pendingRequests().single { it.callbackUrl.path.contains(workflowId) }
        assertThat(pending.callbackUrl.path).isEqualTo("/api/callbacks/$workflowId/etude-financiere")
        await atMost Duration.ofSeconds(10) untilAsserted { assertThat(workflow.progress().nodes.last().state).isEqualTo("AWAITING_CALLBACK") }

        workflow.partnerCallback(PartnerCallback("etude-financiere", "commande_valide_juridique"))
        val result = WorkflowStub.fromTyped(workflow).getResult(WorkflowProgress::class.java)

        assertThat(result.status).isEqualTo("COMPLETED")
        assertThat(result.orderStatus).isEqualTo("VALIDEE_JURIDIQUEMENT")
        assertThat(result.nodes.first().outputs["reservationId"]).startsWith("UB-")
        assertThat(result.nodes.last().outputs["etudeId"]).isEqualTo(pending.id)
        val uberCall = simulator.receivedRequests().first { it.key == OperationKey("uber", "reservation-materiel") && it.idempotencyKey?.startsWith(workflowId) == true }
        assertThat(uberCall.idempotencyKey).isEqualTo("$workflowId:reservation-materiel:call")
        assertThat(uberCall.body).isEqualTo(mapOf("quantite" to "4", "adresseLivraison" to "12 rue des Lilas"))
    }
}
