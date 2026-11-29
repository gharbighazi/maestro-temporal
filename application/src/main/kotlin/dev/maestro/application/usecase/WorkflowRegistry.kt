package dev.maestro.application.usecase

import dev.maestro.application.port.outbound.DefinitionFiles
import dev.maestro.application.port.outbound.ParseWorkflowResult
import dev.maestro.application.port.outbound.WorkflowDefinitionParser
import dev.maestro.application.port.outbound.WorkflowDefinitions
import dev.maestro.application.port.outbound.WorkflowVersionStore
import dev.maestro.domain.definition.CanonicalNode
import dev.maestro.domain.definition.WorkflowDefinition
import dev.maestro.domain.definition.WorkflowDefinitionId
import dev.maestro.domain.definition.WorkflowHistory
import dev.maestro.domain.definition.WorkflowVersion
import java.util.concurrent.ConcurrentHashMap

/**
 * The workflows the engine can run: files of the repository and versions published with the editor.
 * Drafts are never visible here. Published versions are immutable, so their parsed form is cached.
 */
class WorkflowRegistry(
    private val files: DefinitionFiles,
    private val store: WorkflowVersionStore,
    private val parser: WorkflowDefinitionParser,
) : WorkflowDefinitions {
    private val parsed = ConcurrentHashMap<WorkflowDefinitionId, WorkflowDefinition>()

    init {
        // Fail fast at startup if a file of the repository is invalid.
        files.workflows().forEach(::definitionOf)
    }

    override fun latest(code: String): WorkflowDefinition? = histories(code).singleOrNull()?.current?.let(::definitionOf)

    override fun get(id: WorkflowDefinitionId): WorkflowDefinition? =
        parsed[id] ?: histories(id.code).singleOrNull()?.find(id.version)?.takeIf { it.isPublished }?.let(::definitionOf)

    override fun allLatest(): List<WorkflowDefinition> = histories(null).mapNotNull { it.current }.map(::definitionOf)

    override fun catalogue(): List<CanonicalNode> = files.canonicalNodes()

    private fun histories(code: String?): List<WorkflowHistory> =
        (files.workflows() + (code?.let(store::findByCode) ?: store.findAll()))
            .filter { code == null || it.id.code == code }
            .groupBy { it.id.code }
            .map { (workflowCode, versions) -> WorkflowHistory(workflowCode, versions) }

    private fun definitionOf(version: WorkflowVersion): WorkflowDefinition =
        parsed.getOrPut(version.id) {
            when (val result = parser.parse(version.source.text)) {
                is ParseWorkflowResult.Parsed -> result.definition
                is ParseWorkflowResult.Invalid -> error("Published workflow ${version.id} is no longer valid: ${result.errors}")
            }
        }
}
