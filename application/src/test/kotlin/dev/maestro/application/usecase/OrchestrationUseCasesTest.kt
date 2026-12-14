package dev.maestro.application.usecase

import dev.maestro.application.UnknownNode
import dev.maestro.application.UnknownWorkflow
import dev.maestro.application.UnknownWorkflowInstance
import dev.maestro.application.fakes.FakeOrchestrationEngine
import dev.maestro.application.fakes.InMemoryWorkflowDefinitions
import dev.maestro.application.fakes.InMemoryWorkflowInstances
import dev.maestro.application.fakes.MutableClock
import dev.maestro.application.port.inbound.ReceiveCallbackCommand
import dev.maestro.application.port.inbound.StartWorkflowCommand
import dev.maestro.domain.definition.NodeId
import dev.maestro.domain.execution.JournalKind
import dev.maestro.domain.execution.NodeState
import dev.maestro.domain.execution.PartnerResponse
import dev.maestro.domain.execution.WorkflowInstanceId
import dev.maestro.domain.fixtures.Fixtures
import dev.maestro.domain.fixtures.Fixtures.STUDY
import dev.maestro.domain.fixtures.Fixtures.T0
import dev.maestro.domain.fixtures.Fixtures.VALID
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

/** Use cases around the orchestration engine (Temporal), tested with a fake engine. */
class OrchestrationUseCasesTest {
    private val clock = MutableClock(T0)
    private val instances = InMemoryWorkflowInstances()
    private val engine = FakeOrchestrationEngine()
    private val feed = InstanceChangeFeed()
    private val changes = mutableListOf<WorkflowInstanceId>().also { list -> feed.subscribe { list += it } }

    private val startWorkflow = StartWorkflowUseCase(InMemoryWorkflowDefinitions(Fixtures.studentThenUber()), instances, engine, feed, clock)
    private val receiveCallback = ReceiveCallbackUseCase(instances, engine, feed, clock)
    private val recordProgress = RecordInstanceProgressUseCase(instances, feed)

    private fun startOrder() = startWorkflow.start(StartWorkflowCommand("commande-standard", Fixtures.anOrder().id, Fixtures.anOrder().attributes))

    @Test
    fun `starting an order shows it at once and hands it to the engine`() {
        val id = startOrder()

        assertThat(engine.started.single().id).isEqualTo(id)
        assertThat(instances.findById(id)?.run(STUDY)?.state).isInstanceOf(NodeState.Calling::class.java)
        assertThat(changes).containsExactly(id)
    }

    @Test
    fun `an unknown workflow cannot be started`() {
        assertThatThrownBy { startWorkflow.start(StartWorkflowCommand("inconnu", Fixtures.anOrder().id, emptyMap())) }
            .isInstanceOf(UnknownWorkflow::class.java)
        assertThat(engine.started).isEmpty()
    }

    @Test
    fun `a callback is delivered to the engine`() {
        val id = startOrder()

        receiveCallback.receive(ReceiveCallbackCommand(id, STUDY, VALID, emptyMap()))

        assertThat(engine.callbacks.single()).isEqualTo(Triple(id, STUDY, VALID))
    }

    @Test
    fun `a callback for a finished execution is recorded as ignored`() {
        val id = startOrder()
        val instance = instances.findById(id)!!
        instance.recordCallResponse(STUDY, 1, PartnerResponse.Rejected("adresse invalide"), T0)
        recordProgress.record(instance)
        engine.finished += id

        receiveCallback.receive(ReceiveCallbackCommand(id, STUDY, VALID, emptyMap()))

        assertThat(instances.findById(id)!!.journal.last().kind).isEqualTo(JournalKind.CALLBACK_IGNORED)
        assertThat(engine.callbacks).isEmpty()
    }

    @Test
    fun `a callback for an unknown instance or node is refused`() {
        val id = startOrder()

        assertThatThrownBy { receiveCallback.receive(ReceiveCallbackCommand(WorkflowInstanceId.random(), STUDY, VALID, emptyMap())) }
            .isInstanceOf(UnknownWorkflowInstance::class.java)
        assertThatThrownBy { receiveCallback.receive(ReceiveCallbackCommand(id, NodeId("inconnu"), VALID, emptyMap())) }
            .isInstanceOf(UnknownNode::class.java)
    }

    @Test
    fun `progress reported by the engine is stored and announced`() {
        val id = startOrder()
        val instance = instances.findById(id)!!
        instance.recordCallResponse(STUDY, 1, PartnerResponse.Accepted(), T0)

        recordProgress.record(instance)

        assertThat(instances.findById(id)!!.run(STUDY).state).isInstanceOf(NodeState.AwaitingCallback::class.java)
        assertThat(changes).containsExactly(id, id)
    }
}
