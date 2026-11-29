package dev.maestro.application.port.inbound

import dev.maestro.domain.definition.CanonicalNode
import dev.maestro.domain.definition.NodeId
import dev.maestro.domain.definition.PartnerStatus
import dev.maestro.domain.definition.WorkflowDefinition
import dev.maestro.domain.definition.WorkflowDefinitionId
import dev.maestro.domain.definition.WorkflowHistory
import dev.maestro.domain.definition.WorkflowSource
import dev.maestro.domain.definition.WorkflowVersion
import dev.maestro.domain.execution.WorkflowInstance
import dev.maestro.domain.execution.WorkflowInstanceId
import dev.maestro.domain.order.AttributeName
import dev.maestro.domain.order.OrderId

data class StartWorkflowCommand(
    val workflowCode: String,
    val orderId: OrderId,
    val orderAttributes: Map<AttributeName, String>,
)

/** Starts the latest version of a workflow for an order. */
fun interface StartWorkflow {
    fun start(command: StartWorkflowCommand): WorkflowInstanceId
}

data class ReceiveCallbackCommand(
    val instanceId: WorkflowInstanceId,
    val nodeId: NodeId,
    val status: PartnerStatus,
    val outputs: Map<String, String>,
)

/** Result sent by an asynchronous partner. Duplicated or late callbacks are accepted and ignored. */
fun interface ReceiveCallback {
    fun receive(command: ReceiveCallbackCommand)
}

/** Handles every reached deadline: callback timeouts, scheduled retries, lost calls. */
fun interface WakeUpDueInstances {
    /** @return the number of instances woken up */
    fun wakeUpDueInstances(): Int
}

fun interface ListWorkflowInstances {
    /** Most recently started first. */
    fun listInstances(): List<WorkflowInstance>
}

fun interface GetWorkflowInstance {
    fun getInstance(id: WorkflowInstanceId): WorkflowInstance
}

fun interface ListWorkflowDefinitions {
    /** Latest version of every workflow. */
    fun listDefinitions(): List<WorkflowDefinition>
}

fun interface Subscription {
    fun cancel()
}

/** Notifies, in real time, that an instance changed (used by the progress visualisation). */
fun interface WatchWorkflowInstances {
    fun subscribe(onChange: (WorkflowInstanceId) -> Unit): Subscription
}

fun interface ListCanonicalNodes {
    fun listCanonicalNodes(): List<CanonicalNode>
}

sealed interface WorkflowValidationResult {
    /** The engine accepts the workflow. [warnings] do not prevent loading it. */
    data class Valid(val definition: WorkflowDefinition, val warnings: List<String>) : WorkflowValidationResult

    data class Invalid(val errors: List<String>) : WorkflowValidationResult
}

/** Checks that a workflow written by hand or by the visual editor would be accepted by the engine. */
fun interface ValidateWorkflowDefinition {
    fun validate(source: String): WorkflowValidationResult
}

data class SaveWorkflowDraftCommand(val source: WorkflowSource, val comment: String)

/** Stores the workflow as a draft (code and version are read from the source). The engine does not use drafts. */
fun interface SaveWorkflowDraft {
    fun saveDraft(command: SaveWorkflowDraftCommand): WorkflowVersion
}

data class PublishWorkflowVersionCommand(val id: WorkflowDefinitionId, val comment: String?)

/** Publishes a draft: new orders use it from now on; running orders keep their version. */
fun interface PublishWorkflowVersion {
    fun publish(command: PublishWorkflowVersionCommand): WorkflowVersion
}

fun interface DeleteWorkflowDraft {
    fun deleteDraft(id: WorkflowDefinitionId)
}

/** Every workflow with all its versions, and how many orders used each version. */
fun interface ListWorkflowHistories {
    fun listHistories(): List<Entry>

    data class Entry(val history: WorkflowHistory, val instancesByVersion: Map<Int, Int>)
}

fun interface GetWorkflowVersion {
    fun getVersion(id: WorkflowDefinitionId): Details

    /** [definition] is null when the source is no longer valid (for instance a draft written before a catalogue change). */
    data class Details(val version: WorkflowVersion, val definition: WorkflowDefinition?, val errors: List<String>)
}
