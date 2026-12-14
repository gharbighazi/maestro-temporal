package dev.maestro.application.port.outbound

import dev.maestro.domain.definition.CanonicalNode
import dev.maestro.domain.definition.NodeId
import dev.maestro.domain.definition.PartnerStatus
import dev.maestro.domain.definition.WorkflowDefinition
import dev.maestro.domain.definition.WorkflowDefinitionId
import dev.maestro.domain.definition.WorkflowVersion
import dev.maestro.domain.execution.Action
import dev.maestro.domain.execution.PartnerResponse
import dev.maestro.domain.execution.WorkflowInstance
import dev.maestro.domain.execution.WorkflowInstanceId

/**
 * Progress of the instances, as last reported by the orchestration engine: what the screens show.
 * The engine (Temporal) is the source of truth of the execution; this is its read model.
 */
interface WorkflowInstances {
    /** Inserts or replaces the progress of an instance. */
    fun saveProgress(instance: WorkflowInstance)

    fun findById(id: WorkflowInstanceId): WorkflowInstance?

    fun findAll(): List<WorkflowInstance>

    /** Number of instances (whatever their status) started with each workflow version. */
    fun countByDefinition(): Map<WorkflowDefinitionId, Int>
}

/**
 * Durable execution of the instances (Temporal). It runs the rules of the domain aggregate, calls the
 * partners, waits for callbacks and deadlines, and reports progress through RecordInstanceProgress.
 */
interface OrchestrationEngine {
    /** Starts the execution of an instance created in its initial state. */
    fun start(instance: WorkflowInstance)

    /** @return false when the execution is already finished: the callback is too late. */
    fun deliverCallback(
        instanceId: WorkflowInstanceId,
        nodeId: NodeId,
        status: PartnerStatus,
        outputs: Map<String, String>,
    ): Boolean
}

/** Workflows and canonical nodes delivered with the application (files of the code repository, read-only). */
interface DefinitionFiles {
    fun canonicalNodes(): List<CanonicalNode>

    fun workflows(): List<WorkflowVersion>
}

/** Versions written with the visual editor (drafts and published versions). */
interface WorkflowVersionStore {
    fun findByCode(code: String): List<WorkflowVersion>

    fun findAll(): List<WorkflowVersion>

    fun save(version: WorkflowVersion)

    fun delete(id: WorkflowDefinitionId)
}

interface WorkflowDefinitions {
    fun latest(code: String): WorkflowDefinition?

    fun get(id: WorkflowDefinitionId): WorkflowDefinition?

    fun allLatest(): List<WorkflowDefinition>

    /** Canonical nodes available to build workflows. */
    fun catalogue(): List<CanonicalNode>
}

/** Reads a workflow written in the definition language (YAML, or JSON which is a subset of YAML). */
fun interface WorkflowDefinitionParser {
    fun parse(source: String): ParseWorkflowResult
}

sealed interface ParseWorkflowResult {
    data class Parsed(val definition: WorkflowDefinition) : ParseWorkflowResult

    /** Every problem found, each one understandable without reading the code. */
    data class Invalid(val errors: List<String>) : ParseWorkflowResult
}

/**
 * Calls the partners. Technical failures must be returned as [PartnerResponse.Unavailable],
 * functional refusals as [PartnerResponse.Rejected].
 */
interface PartnerGateway {
    fun call(action: Action.CallPartner): PartnerResponse

    fun compensate(action: Action.Compensate): PartnerResponse
}
