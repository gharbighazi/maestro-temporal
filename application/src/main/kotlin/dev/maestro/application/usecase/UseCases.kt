package dev.maestro.application.usecase

import dev.maestro.application.UnknownNode
import dev.maestro.application.UnknownWorkflow
import dev.maestro.application.UnknownWorkflowInstance
import dev.maestro.application.port.inbound.GetWorkflowInstance
import dev.maestro.application.port.inbound.ListCanonicalNodes
import dev.maestro.application.port.inbound.ListWorkflowDefinitions
import dev.maestro.application.port.inbound.ListWorkflowInstances
import dev.maestro.application.port.inbound.ReceiveCallback
import dev.maestro.application.port.inbound.ReceiveCallbackCommand
import dev.maestro.application.port.inbound.StartWorkflow
import dev.maestro.application.port.inbound.StartWorkflowCommand
import dev.maestro.application.port.inbound.ValidateWorkflowDefinition
import dev.maestro.application.port.inbound.RecordInstanceProgress
import dev.maestro.application.port.outbound.OrchestrationEngine
import dev.maestro.application.port.inbound.WorkflowValidationResult
import dev.maestro.application.port.outbound.ParseWorkflowResult
import dev.maestro.application.port.outbound.WorkflowDefinitionParser
import dev.maestro.application.port.outbound.WorkflowDefinitions
import dev.maestro.application.port.outbound.WorkflowInstances
import dev.maestro.domain.definition.CanonicalNode
import dev.maestro.domain.definition.WorkflowDefinition
import dev.maestro.domain.execution.WorkflowInstance
import dev.maestro.domain.execution.WorkflowInstanceId
import dev.maestro.domain.order.Order
import java.time.Clock

class StartWorkflowUseCase(
    private val definitions: WorkflowDefinitions,
    private val instances: WorkflowInstances,
    private val engine: OrchestrationEngine,
    private val changeFeed: InstanceChangeFeed,
    private val clock: Clock,
) : StartWorkflow {
    override fun start(command: StartWorkflowCommand): WorkflowInstanceId {
        val definition = definitions.latest(command.workflowCode) ?: throw UnknownWorkflow(command.workflowCode)
        val order = Order.create(command.orderId, command.orderAttributes)
        val instance = WorkflowInstance.start(WorkflowInstanceId.random(), definition, order, clock.instant())
        // Visible at once on the screens; the engine replaces this first state as soon as it runs.
        instances.saveProgress(instance)
        changeFeed.publish(instance.id)
        engine.start(instance)
        return instance.id
    }
}

class ReceiveCallbackUseCase(
    private val instances: WorkflowInstances,
    private val engine: OrchestrationEngine,
    private val changeFeed: InstanceChangeFeed,
    private val clock: Clock,
) : ReceiveCallback {
    override fun receive(command: ReceiveCallbackCommand) {
        val instance = instances.findById(command.instanceId) ?: throw UnknownWorkflowInstance(command.instanceId)
        if (!instance.definition.contains(command.nodeId)) throw UnknownNode(command.instanceId, command.nodeId)
        val delivered = engine.deliverCallback(command.instanceId, command.nodeId, command.status, command.outputs)
        if (!delivered) {
            // Finished execution: the domain records the callback as ignored, for the operators (Q-04).
            instance.recordCallback(command.nodeId, command.status, command.outputs, clock.instant())
            instances.saveProgress(instance)
            changeFeed.publish(instance.id)
        }
    }
}

class RecordInstanceProgressUseCase(
    private val instances: WorkflowInstances,
    private val changeFeed: InstanceChangeFeed,
) : RecordInstanceProgress {
    override fun record(instance: WorkflowInstance) {
        instances.saveProgress(instance)
        changeFeed.publish(instance.id)
    }
}

class ListWorkflowInstancesUseCase(
    private val instances: WorkflowInstances,
) : ListWorkflowInstances {
    override fun listInstances(): List<WorkflowInstance> = instances.findAll().sortedByDescending { it.startedAt }
}

class GetWorkflowInstanceUseCase(
    private val instances: WorkflowInstances,
) : GetWorkflowInstance {
    override fun getInstance(id: WorkflowInstanceId): WorkflowInstance = instances.findById(id) ?: throw UnknownWorkflowInstance(id)
}

class ListWorkflowDefinitionsUseCase(
    private val definitions: WorkflowDefinitions,
) : ListWorkflowDefinitions {
    override fun listDefinitions(): List<WorkflowDefinition> = definitions.allLatest().sortedBy { it.id.code }
}

class ListCanonicalNodesUseCase(
    private val definitions: WorkflowDefinitions,
) : ListCanonicalNodes {
    override fun listCanonicalNodes(): List<CanonicalNode> = definitions.catalogue().sortedBy { it.code.value }
}

class ValidateWorkflowDefinitionUseCase(
    private val parser: WorkflowDefinitionParser,
    private val definitions: WorkflowDefinitions,
) : ValidateWorkflowDefinition {
    override fun validate(source: String): WorkflowValidationResult =
        when (val parsed = parser.parse(source)) {
            is ParseWorkflowResult.Invalid -> WorkflowValidationResult.Invalid(parsed.errors)
            is ParseWorkflowResult.Parsed -> WorkflowValidationResult.Valid(parsed.definition, warningsFor(parsed.definition))
        }

    private fun warningsFor(definition: WorkflowDefinition): List<String> {
        val id = definition.id
        val latest = definitions.latest(id.code)
        return listOfNotNull(
            if (definitions.get(id) != null) "Version ${id.version} of ${id.code} already exists: use a new version number" else null,
            if (latest != null && latest.id.version > id.version) "A more recent version (${latest.id.version}) of ${id.code} exists" else null,
        )
    }
}
