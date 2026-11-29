package dev.maestro.application

import dev.maestro.domain.definition.NodeId
import dev.maestro.domain.execution.WorkflowInstanceId

/** Expected failures of the use cases, translated by the driving adapters (e.g. into HTTP 404). */
sealed class ApplicationException(message: String) : RuntimeException(message)

class UnknownWorkflow(val code: String) : ApplicationException("Unknown workflow '$code'")

class UnknownWorkflowInstance(val id: WorkflowInstanceId) : ApplicationException("Unknown workflow instance $id")

class UnknownNode(val instanceId: WorkflowInstanceId, val nodeId: NodeId) :
    ApplicationException("Workflow instance $instanceId has no node $nodeId")

/** The workflow does not satisfy the rules of the engine. */
class InvalidWorkflowDefinition(val errors: List<String>) : ApplicationException("Invalid workflow: ${errors.joinToString("; ")}")
