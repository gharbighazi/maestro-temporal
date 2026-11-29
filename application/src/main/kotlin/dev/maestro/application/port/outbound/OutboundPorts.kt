package dev.maestro.application.port.outbound

import dev.maestro.domain.definition.CanonicalNode
import dev.maestro.domain.definition.WorkflowDefinition
import dev.maestro.domain.definition.WorkflowDefinitionId
import dev.maestro.domain.execution.Action
import dev.maestro.domain.execution.PartnerResponse
import dev.maestro.domain.execution.WorkflowInstance
import dev.maestro.domain.execution.WorkflowInstanceId
import java.time.Instant

interface WorkflowInstances {
    /** Inserts or updates; fails if the stored version differs from [WorkflowInstance.version]. */
    fun save(instance: WorkflowInstance)

    fun findById(id: WorkflowInstanceId): WorkflowInstance?

    fun findAll(): List<WorkflowInstance>

    /** Unfinished instances whose next wake-up is at or before [now]. */
    fun findIdsToWakeUpAt(now: Instant): List<WorkflowInstanceId>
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
