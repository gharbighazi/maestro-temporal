package dev.maestro.adapters.temporal

import dev.maestro.adapters.temporal.FakePartnerActivities.Companion.acknowledge
import dev.maestro.adapters.temporal.FakePartnerActivities.Companion.reject
import dev.maestro.adapters.temporal.FakePartnerActivities.Companion.respond
import dev.maestro.adapters.temporal.FakePartnerActivities.Companion.unavailable
import dev.maestro.adapters.temporal.ReservationThenStudy.RESERVATION
import dev.maestro.adapters.temporal.ReservationThenStudy.STUDY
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
import java.time.Duration
import java.time.Instant
import java.util.UUID

/**
 * Scenarios of the "reservation then study" example, on Temporal's in-memory test server.
 * Time is skipped: the 3-day deadline passes in milliseconds.
 */
class ReservationThenStudyWorkflowTest {
    private val environment =
        TestWorkflowEnvironment.newInstance(
            TestEnvironmentOptions.newBuilder()
                .setWorkflowClientOptions(WorkflowClientOptions.newBuilder().setDataConverter(TemporalSerialization.dataConverter).build())
                .build(),
        )
    private val partners = FakePartnerActivities()

    init {
        val worker = environment.newWorker(TASK_QUEUE)
        worker.registerWorkflowImplementationTypes(ReservationThenStudyWorkflowImpl::class.java)
        worker.registerActivitiesImplementations(partners)
        environment.start()
    }

    @AfterEach
    fun close() = environment.close()

    private val order =
        OrderInput(
            orderId = "cmd-1",
            attributes = mapOf("prix" to "1200.00", "date" to "2026-12-14", "adresseLivraison" to "12 rue des Lilas", "quantiteMateriel" to "4"),
        )

    private val reservation = "uber/reservation-materiel"
    private val cancelReservation = "uber/annuler-reservation"
    private val study = "student/etude-financiere"

    private fun start(): ReservationThenStudyWorkflow {
        val workflow =
            environment.workflowClient.newWorkflowStub(
                ReservationThenStudyWorkflow::class.java,
                WorkflowOptions.newBuilder().setTaskQueue(TASK_QUEUE).setWorkflowId(UUID.randomUUID().toString()).build(),
            )
        WorkflowClient.start(workflow::run, order)
        return workflow
    }

    private fun ReservationThenStudyWorkflow.result(): WorkflowProgress = WorkflowStub.fromTyped(this).getResult(WorkflowProgress::class.java)

    private fun WorkflowProgress.node(id: String) = nodes.single { it.id == id }

    /** Waits (in real time, without skipping workflow time) until the study awaits its callback. */
    private fun ReservationThenStudyWorkflow.awaitingStudy() =
        await atMost Duration.ofSeconds(10) untilAsserted { assertThat(progress().node(STUDY).state).isEqualTo("AWAITING_CALLBACK") }

    private fun reservationSucceeds() = partners.whenCalled(reservation, respond("materiel_reserve", mapOf("reservationId" to "R-7")))

    @Test
    fun `nominal case - reservation, then student validates`() {
        reservationSucceeds()
        partners.whenCalled(study, acknowledge(mapOf("etudeId" to "E-1")))
        val workflow = start()
        workflow.awaitingStudy()

        workflow.partnerCallback(PartnerCallback(STUDY, "commande_valide_juridique"))
        val result = workflow.result()

        assertThat(result.status).isEqualTo("COMPLETED")
        assertThat(result.orderStatus).isEqualTo("VALIDEE_JURIDIQUEMENT")
        assertThat(result.node(RESERVATION).outputs).containsEntry("reservationId", "R-7")
        assertThat(result.node(STUDY).outputs).containsEntry("etudeId", "E-1")
        val reservationCall = partners.callsTo(reservation).single() as PartnerCallRequest
        assertThat(reservationCall.inputs).isEqualTo(mapOf("quantite" to "4", "adresseLivraison" to "12 rue des Lilas"))
        val studyCall = partners.callsTo(study).single() as PartnerCallRequest
        assertThat(studyCall.asynchronous).isTrue()
        assertThat(studyCall.inputs).containsEntry("prix", "1200.00").containsEntry("dateCommande", "2026-12-14")
    }

    @Test
    fun `progress shows the study awaiting its callback, with the deadline`() {
        reservationSucceeds()
        partners.whenCalled(study, acknowledge())
        val workflow = start()
        workflow.awaitingStudy()

        val progress = workflow.progress()

        assertThat(progress.status).isEqualTo("RUNNING")
        assertThat(progress.orderStatus).isEqualTo("EN_ETUDE")
        assertThat(progress.node(RESERVATION).state).isEqualTo("SUCCEEDED")
        // The 3 days count from student's acknowledgement (hypothesis Q-03).
        val acknowledged = Instant.parse(progress.journal.single { it.kind == "CALL_ACCEPTED" }.at)
        assertThat(Instant.parse(progress.node(STUDY).at)).isEqualTo(acknowledged + Duration.ofDays(3))
    }

    @Test
    fun `tacit validation when student does not answer within 3 days`() {
        reservationSucceeds()
        partners.whenCalled(study, acknowledge())

        val result = start().result()

        assertThat(result.status).isEqualTo("COMPLETED")
        assertThat(result.orderStatus).isEqualTo("VALIDEE_JURIDIQUEMENT")
        assertThat(result.node(STUDY).tacit).isTrue()
        val acknowledged = Instant.parse(result.journal.single { it.kind == "CALL_ACCEPTED" }.at)
        val timedOut = Instant.parse(result.journal.single { it.kind == "TIMED_OUT" }.at)
        // The durable timer fires at the deadline; the workflow then resumes within a few milliseconds.
        assertThat(Duration.between(acknowledged, timedOut)).isBetween(Duration.ofDays(3), Duration.ofDays(3).plusSeconds(1))
    }

    @Test
    fun `legal refusal cancels the reservation and stops the workflow`() {
        reservationSucceeds()
        partners.whenCalled(study, acknowledge())
        partners.whenCalled(cancelReservation, respond("reservation_annulee"))
        val workflow = start()
        workflow.awaitingStudy()

        workflow.partnerCallback(PartnerCallback(STUDY, "commande_refusee_juridique"))
        val result = workflow.result()

        assertThat(result.status).isEqualTo("STOPPED")
        assertThat(result.orderStatus).isEqualTo("REFUSEE_JURIDIQUEMENT")
        assertThat(result.node(RESERVATION).state).isEqualTo("COMPENSATED")
        val cancellation = partners.callsTo(cancelReservation).single() as CompensationRequest
        assertThat(cancellation.outputs).containsEntry("reservationId", "R-7")
    }

    @Test
    fun `a refused reservation fails the order without calling student`() {
        partners.whenCalled(reservation, reject("matériel indisponible"))

        val result = start().result()

        assertThat(result.status).isEqualTo("FAILED")
        assertThat(result.orderStatus).isEqualTo("ANNULEE")
        assertThat(result.node(RESERVATION).lastError).isEqualTo("PartnerRejected: matériel indisponible")
        assertThat(result.node(STUDY).state).isEqualTo("SKIPPED")
        assertThat(partners.callsTo(reservation)).hasSize(1)
        assertThat(partners.callsTo(study)).isEmpty()
    }

    @Test
    fun `uber is retried after technical failures`() {
        partners.whenCalled(reservation, unavailable(), unavailable(), respond("materiel_reserve"))
        partners.whenCalled(study, acknowledge())

        val result = start().result()

        assertThat(partners.callsTo(reservation)).hasSize(3)
        assertThat(result.status).isEqualTo("COMPLETED")
    }

    @Test
    fun `a failing study cancels the reservation`() {
        reservationSucceeds()
        partners.whenCalled(study, unavailable(), unavailable(), unavailable())
        partners.whenCalled(cancelReservation, respond("reservation_annulee"))

        val result = start().result()

        assertThat(result.status).isEqualTo("FAILED")
        assertThat(result.orderStatus).isEqualTo("ANNULEE")
        assertThat(result.node(STUDY).state).isEqualTo("FAILED")
        assertThat(result.node(RESERVATION).state).isEqualTo("COMPENSATED")
    }

    @Test
    fun `the order goes in anomaly when the reservation cannot be cancelled`() {
        reservationSucceeds()
        partners.whenCalled(study, reject("adresse invalide"))
        partners.whenCalled(cancelReservation, unavailable(), unavailable(), unavailable())

        val result = start().result()

        assertThat(result.status).isEqualTo("IN_ANOMALY")
        assertThat(result.orderStatus).isEqualTo("EN_ANOMALIE")
        assertThat(result.node(RESERVATION).state).isEqualTo("COMPENSATION_FAILED")
        assertThat(partners.callsTo(cancelReservation)).hasSize(3)
    }

    @Test
    fun `a duplicated callback is recorded and ignored`() {
        reservationSucceeds()
        partners.whenCalled(study, acknowledge())
        partners.whenCalled(cancelReservation, respond("reservation_annulee"))
        val workflow = start()
        workflow.awaitingStudy()

        workflow.partnerCallback(PartnerCallback(STUDY, "commande_refusee_juridique"))
        workflow.partnerCallback(PartnerCallback(STUDY, "commande_valide_juridique"))
        val result = workflow.result()

        assertThat(result.orderStatus).isEqualTo("REFUSEE_JURIDIQUEMENT")
    }
}
