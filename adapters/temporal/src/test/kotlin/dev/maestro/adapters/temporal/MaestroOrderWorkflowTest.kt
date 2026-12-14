package dev.maestro.adapters.temporal

import dev.maestro.adapters.temporal.FakePartnerActivities.Companion.acknowledge
import dev.maestro.adapters.temporal.FakePartnerActivities.Companion.reject
import dev.maestro.adapters.temporal.FakePartnerActivities.Companion.respond
import dev.maestro.adapters.temporal.FakePartnerActivities.Companion.unavailable
import dev.maestro.domain.definition.NodeId
import dev.maestro.domain.definition.PartnerStatus
import dev.maestro.domain.definition.WorkflowDefinition
import dev.maestro.domain.execution.WorkflowInstance
import dev.maestro.domain.execution.WorkflowInstanceId
import dev.maestro.domain.fixtures.Fixtures
import dev.maestro.domain.fixtures.Fixtures.T0
import io.temporal.client.WorkflowClientOptions
import io.temporal.client.WorkflowStub
import io.temporal.testing.TestEnvironmentOptions
import io.temporal.testing.TestWorkflowEnvironment
import io.temporal.testing.WorkflowReplayer
import org.assertj.core.api.Assertions.assertThat
import org.awaitility.kotlin.atMost
import org.awaitility.kotlin.await
import org.awaitility.kotlin.untilAsserted
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList

/**
 * The generic interpreter on Temporal's in-memory test server, with the workflows of the specification.
 * Time is skipped: deadlines of days pass in milliseconds.
 */
class MaestroOrderWorkflowTest {
    private fun options() =
        TestEnvironmentOptions.newBuilder()
            .setWorkflowClientOptions(WorkflowClientOptions.newBuilder().setDataConverter(TemporalSerialization.dataConverter).build())
            .build()

    private val environment = TestWorkflowEnvironment.newInstance(options())
    private val partners = FakePartnerActivities()
    private val published = CopyOnWriteArrayList<InstanceSnapshot>()
    private val engine = TemporalOrchestrationEngineAdapter(environment.workflowClient)

    init {
        val worker = environment.newWorker(TASK_QUEUE)
        worker.registerWorkflowImplementationTypes(MaestroOrderWorkflowImpl::class.java)
        worker.registerActivitiesImplementations(partners, object : ProgressActivities {
            override fun publish(snapshot: InstanceSnapshot) {
                published += snapshot
            }
        })
        environment.start()
    }

    @AfterEach
    fun close() = environment.close()

    // operations, as "partner/operation"
    private val study = "student/etude-financiere"
    private val cancelStudy = "student/annuler-etude"
    private val reservation = "uber/reservation-materiel"
    private val cancelReservation = "uber/annuler-reservation"
    private val insurance = "assureur/assurance"
    private val cancelInsurance = "assureur/resilier"
    private val delivery = "transporteur/livraison"

    private fun start(definition: WorkflowDefinition): WorkflowInstanceId {
        val instance = WorkflowInstance.start(WorkflowInstanceId.random(), definition, Fixtures.anOrder(), T0)
        engine.start(instance)
        return instance.id
    }

    private fun workflow(id: WorkflowInstanceId) = environment.workflowClient.newWorkflowStub(MaestroOrderWorkflow::class.java, id.toString())

    private fun finalStatus(id: WorkflowInstanceId): String = WorkflowStub.fromTyped(workflow(id)).getResult(String::class.java)

    private fun finalSnapshot(id: WorkflowInstanceId): InstanceSnapshot {
        finalStatus(id)
        return published.last { it.instanceId == id.toString() }
    }

    private fun InstanceSnapshot.node(id: NodeId) = nodes.single { it.nodeId == id.value }

    /** Waits in real time (workflow time does not move) until [node] awaits its callback. */
    private fun awaitCallbackExpected(
        id: WorkflowInstanceId,
        node: NodeId,
    ) = await atMost Duration.ofSeconds(10) untilAsserted { assertThat(workflow(id).progress()?.node(node)?.state).isEqualTo("AWAITING_CALLBACK") }

    private fun callback(
        id: WorkflowInstanceId,
        node: NodeId,
        status: PartnerStatus,
    ) = assertThat(engine.deliverCallback(id, node, status, emptyMap())).isTrue()

    @Nested
    inner class `Student then uber` {
        @Test
        fun `nominal case, with the inputs resolved from the order`() {
            partners.whenCalled(study, acknowledge(mapOf("etudeId" to "E-1")))
            partners.whenCalled(reservation, respond("materiel_reserve"))
            val id = start(Fixtures.studentThenUber())
            awaitCallbackExpected(id, Fixtures.STUDY)

            callback(id, Fixtures.STUDY, Fixtures.VALID)
            val result = finalSnapshot(id)

            assertThat(result.status).isEqualTo("COMPLETED")
            assertThat(result.order.status).isEqualTo("MATERIEL_RESERVE")
            val uberCall = partners.callsTo(reservation).single() as PartnerCallRequest
            assertThat(uberCall.inputs).isEqualTo(mapOf("quantite" to "4", "adresseLivraison" to "12 rue des Lilas"))
            assertThat(uberCall.attempt).isEqualTo(1)
        }

        @Test
        fun `progress is published to the read model while waiting`() {
            partners.whenCalled(study, acknowledge())
            val id = start(Fixtures.studentThenUber())
            awaitCallbackExpected(id, Fixtures.STUDY)

            val waiting = published.last { it.instanceId == id.toString() }

            assertThat(waiting.status).isEqualTo("RUNNING")
            assertThat(waiting.order.status).isEqualTo("EN_ETUDE")
            assertThat(waiting.node(Fixtures.STUDY).state).isEqualTo("AWAITING_CALLBACK")
        }

        @Test
        fun `tacit validation after 3 days without answer`() {
            partners.whenCalled(study, acknowledge())
            partners.whenCalled(reservation, respond("materiel_reserve"))

            val result = finalSnapshot(start(Fixtures.studentThenUber()))

            assertThat(result.status).isEqualTo("COMPLETED")
            assertThat(result.node(Fixtures.STUDY).tacit).isTrue()
            val accepted = Instant.parse(result.journal.single { it.kind == "CALL_ACCEPTED" }.at)
            val timedOut = Instant.parse(result.journal.single { it.kind == "TIMED_OUT" }.at)
            assertThat(Duration.between(accepted, timedOut)).isBetween(Duration.ofDays(3), Duration.ofDays(3).plusSeconds(1))
        }

        @Test
        fun `uber is retried by the domain policy, with the same idempotency key`() {
            partners.whenCalled(study, acknowledge())
            partners.whenCalled(reservation, unavailable(), unavailable(), respond("materiel_reserve"))
            val id = start(Fixtures.studentThenUber())
            awaitCallbackExpected(id, Fixtures.STUDY)

            callback(id, Fixtures.STUDY, Fixtures.VALID)
            val result = finalSnapshot(id)

            assertThat(result.status).isEqualTo("COMPLETED")
            assertThat(partners.callsTo(reservation).map { (it as PartnerCallRequest).attempt }).containsExactly(1, 2, 3)
            assertThat(result.journal.count { it.kind == "RETRY_SCHEDULED" }).isEqualTo(2)
        }

        @Test
        fun `a failing reservation cancels the study`() {
            partners.whenCalled(study, acknowledge(mapOf("etudeId" to "E-1")))
            partners.whenCalled(reservation, reject("matériel indisponible"))
            partners.whenCalled(cancelStudy, respond("etude_annulee"))
            val id = start(Fixtures.studentThenUber())
            awaitCallbackExpected(id, Fixtures.STUDY)

            callback(id, Fixtures.STUDY, Fixtures.VALID)
            val result = finalSnapshot(id)

            assertThat(result.status).isEqualTo("FAILED")
            assertThat(result.order.status).isEqualTo("ANNULEE")
            assertThat((partners.callsTo(cancelStudy).single() as CompensationRequest).outputs).containsEntry("etudeId", "E-1")
        }

        @Test
        fun `a callback after the end of the execution is not delivered`() {
            partners.whenCalled(study, acknowledge())
            partners.whenCalled(reservation, respond("materiel_reserve"))
            val id = start(Fixtures.studentThenUber())
            finalStatus(id)

            assertThat(engine.deliverCallback(id, Fixtures.STUDY, Fixtures.REFUSED, emptyMap())).isFalse()
        }
    }

    @Nested
    inner class `Reservation then study` {
        @Test
        fun `a legal refusal cancels the reservation, the order stays refused`() {
            partners.whenCalled(reservation, respond("materiel_reserve", mapOf("reservationId" to "R-7")))
            partners.whenCalled(study, acknowledge())
            partners.whenCalled(cancelReservation, respond("reservation_annulee"))
            val id = start(Fixtures.reservationThenStudy())
            awaitCallbackExpected(id, Fixtures.STUDY)

            callback(id, Fixtures.STUDY, Fixtures.REFUSED)
            val result = finalSnapshot(id)

            assertThat(result.status).isEqualTo("FAILED")
            assertThat(result.order.status).isEqualTo("REFUSEE_JURIDIQUEMENT")
            assertThat(result.node(Fixtures.RESERVATION).state).isEqualTo("COMPENSATED")
            assertThat((partners.callsTo(cancelReservation).single() as CompensationRequest).outputs).containsEntry("reservationId", "R-7")
        }

        @Test
        fun `the order goes in anomaly when the reservation cannot be cancelled`() {
            partners.whenCalled(reservation, respond("materiel_reserve"))
            partners.whenCalled(study, reject("adresse invalide"))
            partners.whenCalled(cancelReservation, unavailable(), unavailable(), unavailable())

            val result = finalSnapshot(start(Fixtures.reservationThenStudy()))

            assertThat(result.status).isEqualTo("IN_ANOMALY")
            assertThat(result.order.status).isEqualTo("EN_ANOMALIE")
            assertThat(partners.callsTo(cancelReservation)).hasSize(3)
        }
    }

    @Nested
    inner class `Parallel branches` {
        @Test
        fun `both branches run, then the join node receives an output of a previous node`() {
            partners.whenCalled(study, acknowledge())
            partners.whenCalled(reservation, respond("materiel_reserve", mapOf("reservationId" to "R-7")))
            partners.whenCalled(insurance, respond("assure"))
            partners.whenCalled(delivery, acknowledge())
            val id = start(Fixtures.withParallelBranches())
            awaitCallbackExpected(id, Fixtures.STUDY)
            callback(id, Fixtures.STUDY, Fixtures.VALID)
            awaitCallbackExpected(id, Fixtures.DELIVERY)

            callback(id, Fixtures.DELIVERY, Fixtures.DELIVERED)
            val result = finalSnapshot(id)

            assertThat(result.status).isEqualTo("COMPLETED")
            assertThat(result.order.status).isEqualTo("LIVREE")
            assertThat((partners.callsTo(delivery).single() as PartnerCallRequest).inputs).containsEntry("reservation", "R-7")
        }

        @Test
        fun `a failed delivery compensates every succeeded node, the most recent first`() {
            partners.whenCalled(study, acknowledge())
            partners.whenCalled(reservation, respond("materiel_reserve", mapOf("reservationId" to "R-7")))
            partners.whenCalled(insurance, respond("assure"))
            partners.whenCalled(delivery, reject("adresse non desservie"))
            partners.whenCalled(cancelInsurance, respond("ok"))
            partners.whenCalled(cancelReservation, respond("ok"))
            partners.whenCalled(cancelStudy, respond("ok"))
            val id = start(Fixtures.withParallelBranches())
            awaitCallbackExpected(id, Fixtures.STUDY)

            callback(id, Fixtures.STUDY, Fixtures.VALID)
            val result = finalSnapshot(id)

            assertThat(result.status).isEqualTo("FAILED")
            val compensations = partners.calls.map { it.first }.filter { it in setOf(cancelInsurance, cancelReservation, cancelStudy) }
            assertThat(compensations.last()).isEqualTo(cancelStudy)
            assertThat(compensations).containsExactlyInAnyOrder(cancelInsurance, cancelReservation, cancelStudy)
        }
    }

    /**
     * Temporal rebuilds a workflow after a crash by replaying its history: the code must take exactly the
     * same decisions. Replaying a full execution (parallel branches, callbacks, retries) proves it.
     */
    @Test
    fun `the interpreter is deterministic - a recorded execution replays identically`() {
        partners.whenCalled(study, acknowledge())
        partners.whenCalled(reservation, unavailable(), respond("materiel_reserve", mapOf("reservationId" to "R-7")))
        partners.whenCalled(insurance, respond("assure"))
        partners.whenCalled(delivery, acknowledge())
        val id = start(Fixtures.withParallelBranches())
        awaitCallbackExpected(id, Fixtures.STUDY)
        callback(id, Fixtures.STUDY, Fixtures.VALID)
        environment.sleep(Duration.ofSeconds(15)) // skips the retry delay of uber (10 s)
        awaitCallbackExpected(id, Fixtures.DELIVERY)
        callback(id, Fixtures.DELIVERY, Fixtures.DELIVERED)
        assertThat(finalStatus(id)).isEqualTo("COMPLETED")

        val history = environment.workflowClient.fetchHistory(id.toString())

        TestWorkflowEnvironment.newInstance(options()).use { replayEnvironment ->
            WorkflowReplayer.replayWorkflowExecution(history, replayEnvironment, MaestroOrderWorkflowImpl::class.java)
        }
    }
}
