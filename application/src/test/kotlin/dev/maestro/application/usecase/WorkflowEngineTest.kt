package dev.maestro.application.usecase

import dev.maestro.application.UnknownNode
import dev.maestro.application.UnknownWorkflow
import dev.maestro.application.UnknownWorkflowInstance
import dev.maestro.application.fakes.InMemoryWorkflowDefinitions
import dev.maestro.application.fakes.InMemoryWorkflowInstances
import dev.maestro.application.fakes.MutableClock
import dev.maestro.application.fakes.ScriptedPartnerGateway
import dev.maestro.application.port.inbound.ReceiveCallbackCommand
import dev.maestro.application.port.inbound.StartWorkflowCommand
import dev.maestro.domain.definition.NodeId
import dev.maestro.domain.definition.PartnerStatus
import dev.maestro.domain.execution.Action
import dev.maestro.domain.execution.InstanceStatus
import dev.maestro.domain.execution.NodeState
import dev.maestro.domain.execution.PartnerResponse
import dev.maestro.domain.execution.WorkflowInstanceId
import dev.maestro.domain.fixtures.Fixtures
import dev.maestro.domain.fixtures.Fixtures.CANCELLED
import dev.maestro.domain.fixtures.Fixtures.EQUIPMENT_RESERVED
import dev.maestro.domain.fixtures.Fixtures.RESERVATION
import dev.maestro.domain.fixtures.Fixtures.RESERVED
import dev.maestro.domain.fixtures.Fixtures.STUDY
import dev.maestro.domain.fixtures.Fixtures.T0
import dev.maestro.domain.fixtures.Fixtures.THREE_DAYS
import dev.maestro.domain.fixtures.Fixtures.VALID
import dev.maestro.domain.fixtures.Fixtures.operation
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.Duration
import java.util.concurrent.Executor

/** The use cases wired together with fakes: the whole engine loop, without any framework. */
class WorkflowEngineTest {
    private val clock = MutableClock(T0)
    private val instances = InMemoryWorkflowInstances()
    private val partners = ScriptedPartnerGateway()
    private val feed = InstanceChangeFeed()
    private val directExecutor = Executor { it.run() }
    private val updater = InstanceUpdater(instances, partners, clock, directExecutor, feed)
    private val definitions = InMemoryWorkflowDefinitions(Fixtures.studentThenUber())

    private val startWorkflow = StartWorkflowUseCase(definitions, updater, clock)
    private val receiveCallback = ReceiveCallbackUseCase(updater)
    private val wakeUp = WakeUpDueInstancesUseCase(instances, updater, clock)
    private val getInstance = GetWorkflowInstanceUseCase(instances)

    private val studyOperation = operation("student", "etude-financiere")
    private val cancelStudy = operation("student", "annuler-etude")
    private val reservation = operation("uber", "reservation-materiel")

    private fun startOrder(): WorkflowInstanceId =
        startWorkflow.start(StartWorkflowCommand("commande-standard", Fixtures.anOrder().id, Fixtures.anOrder().attributes))

    private fun callback(
        id: WorkflowInstanceId,
        node: NodeId,
        status: PartnerStatus,
    ) = receiveCallback.receive(ReceiveCallbackCommand(id, node, status, emptyMap()))

    @Test
    fun `should run the nominal case end to end`() {
        partners.whenCalled(studyOperation, { PartnerResponse.Accepted(mapOf("etudeId" to "E-1")) })
        partners.whenCalled(reservation, { PartnerResponse.Completed(RESERVED) })

        val id = startOrder()
        assertThat(getInstance.getInstance(id).run(STUDY).state).isInstanceOf(NodeState.AwaitingCallback::class.java)

        callback(id, STUDY, VALID)

        val instance = getInstance.getInstance(id)
        assertThat(instance.status).isEqualTo(InstanceStatus.COMPLETED)
        assertThat(instance.order.status).isEqualTo(EQUIPMENT_RESERVED)
        val uberCall = partners.receivedFor(reservation).single() as Action.CallPartner
        assertThat(uberCall.inputs.values).containsExactlyInAnyOrder("4", "12 rue des Lilas")
    }

    @Test
    fun `should validate tacitly after 3 days when woken up`() {
        partners.whenCalled(studyOperation, { PartnerResponse.Accepted() })
        partners.whenCalled(reservation, { PartnerResponse.Completed(RESERVED) })
        val id = startOrder()

        clock.advanceBy(THREE_DAYS)
        val woken = wakeUp.wakeUpDueInstances()

        assertThat(woken).isEqualTo(1)
        assertThat(getInstance.getInstance(id).status).isEqualTo(InstanceStatus.COMPLETED)
        assertThat(wakeUp.wakeUpDueInstances()).isZero()
    }

    @Test
    fun `should cancel the study when uber fails`() {
        partners.whenCalled(studyOperation, { PartnerResponse.Accepted(mapOf("etudeId" to "E-1")) })
        partners.whenCalled(reservation, { PartnerResponse.Rejected("matériel indisponible") })
        partners.whenCalled(cancelStudy, { PartnerResponse.Completed(PartnerStatus("annulee")) })
        val id = startOrder()

        callback(id, STUDY, VALID)

        val compensation = partners.receivedFor(cancelStudy).single() as Action.Compensate
        assertThat(compensation.outputs).containsEntry("etudeId", "E-1")
        assertThat(getInstance.getInstance(id).status).isEqualTo(InstanceStatus.FAILED)
        assertThat(getInstance.getInstance(id).order.status).isEqualTo(CANCELLED)
    }

    @Test
    fun `should treat a gateway exception as a technical failure and retry`() {
        partners.whenCalled(studyOperation, { throw IllegalStateException("connection reset") }, { PartnerResponse.Accepted() })
        val id = startOrder()

        val waiting = getInstance.getInstance(id).run(STUDY)
        assertThat(waiting.state).isInstanceOf(NodeState.WaitingRetry::class.java)
        assertThat(waiting.lastError).isEqualTo("connection reset")

        clock.advanceBy(Duration.ofSeconds(10))
        wakeUp.wakeUpDueInstances()

        assertThat(getInstance.getInstance(id).run(STUDY).state).isInstanceOf(NodeState.AwaitingCallback::class.java)
        assertThat(partners.receivedFor(studyOperation).map { it.attempt }).containsExactly(1, 2)
    }

    @Test
    fun `should notify watchers on every change`() {
        partners.whenCalled(studyOperation, { PartnerResponse.Accepted() })
        val changes = mutableListOf<WorkflowInstanceId>()
        val subscription = feed.subscribe { changes += it }

        val id = startOrder()
        subscription.cancel()
        callback(id, STUDY, Fixtures.REFUSED)

        assertThat(changes).containsExactly(id, id)
    }

    @Test
    fun `should reject an unknown workflow`() {
        assertThatThrownBy { startWorkflow.start(StartWorkflowCommand("inconnu", Fixtures.anOrder().id, emptyMap())) }
            .isInstanceOf(UnknownWorkflow::class.java)
    }

    @Test
    fun `should reject a callback for an unknown instance or node`() {
        partners.whenCalled(studyOperation, { PartnerResponse.Accepted() })
        val id = startOrder()

        assertThatThrownBy { callback(WorkflowInstanceId.random(), STUDY, VALID) }.isInstanceOf(UnknownWorkflowInstance::class.java)
        assertThatThrownBy { callback(id, NodeId("inconnu"), VALID) }.isInstanceOf(UnknownNode::class.java)
        assertThat(getInstance.getInstance(id).run(RESERVATION).state).isEqualTo(NodeState.NotStarted)
    }
}
