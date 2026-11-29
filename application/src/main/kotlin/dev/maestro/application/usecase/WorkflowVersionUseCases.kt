package dev.maestro.application.usecase

import dev.maestro.application.InvalidWorkflowDefinition
import dev.maestro.application.port.inbound.DeleteWorkflowDraft
import dev.maestro.application.port.inbound.GetWorkflowVersion
import dev.maestro.application.port.inbound.ListWorkflowHistories
import dev.maestro.application.port.inbound.PublishWorkflowVersion
import dev.maestro.application.port.inbound.PublishWorkflowVersionCommand
import dev.maestro.application.port.inbound.SaveWorkflowDraft
import dev.maestro.application.port.inbound.SaveWorkflowDraftCommand
import dev.maestro.application.port.outbound.DefinitionFiles
import dev.maestro.application.port.outbound.ParseWorkflowResult
import dev.maestro.application.port.outbound.WorkflowDefinitionParser
import dev.maestro.application.port.outbound.WorkflowInstances
import dev.maestro.application.port.outbound.WorkflowVersionStore
import dev.maestro.domain.definition.UnknownWorkflowVersion
import dev.maestro.domain.definition.WorkflowDefinition
import dev.maestro.domain.definition.WorkflowDefinitionId
import dev.maestro.domain.definition.WorkflowHistory
import dev.maestro.domain.definition.WorkflowSource
import java.time.Clock

/** Loads the history of a workflow: files of the repository plus versions stored by Maestro. */
class WorkflowHistories(
    private val files: DefinitionFiles,
    private val store: WorkflowVersionStore,
) {
    fun of(code: String) = WorkflowHistory(code, files.workflows().filter { it.id.code == code } + store.findByCode(code))

    fun all(): List<WorkflowHistory> =
        (files.workflows() + store.findAll())
            .groupBy { it.id.code }
            .map { (code, versions) -> WorkflowHistory(code, versions) }
            .sortedBy { it.code }
}

private fun WorkflowDefinitionParser.parseOrThrow(source: WorkflowSource): WorkflowDefinition =
    when (val result = parse(source.text)) {
        is ParseWorkflowResult.Parsed -> result.definition
        is ParseWorkflowResult.Invalid -> throw InvalidWorkflowDefinition(result.errors)
    }

class SaveWorkflowDraftUseCase(
    private val parser: WorkflowDefinitionParser,
    private val histories: WorkflowHistories,
    private val store: WorkflowVersionStore,
    private val clock: Clock,
) : SaveWorkflowDraft {
    override fun saveDraft(command: SaveWorkflowDraftCommand) =
        parser.parseOrThrow(command.source).let { definition ->
            histories.of(definition.id.code)
                .saveDraft(definition.id, command.source, command.comment, clock.instant())
                .also(store::save)
        }
}

class PublishWorkflowVersionUseCase(
    private val parser: WorkflowDefinitionParser,
    private val histories: WorkflowHistories,
    private val store: WorkflowVersionStore,
    private val clock: Clock,
) : PublishWorkflowVersion {
    override fun publish(command: PublishWorkflowVersionCommand) =
        histories.of(command.id.code).let { history ->
            // The catalogue may have changed since the draft was saved: check it again.
            history.find(command.id.version)?.let { parser.parseOrThrow(it.source) }
            history.publish(command.id.version, clock.instant(), command.comment).also(store::save)
        }
}

class DeleteWorkflowDraftUseCase(
    private val histories: WorkflowHistories,
    private val store: WorkflowVersionStore,
) : DeleteWorkflowDraft {
    override fun deleteDraft(id: WorkflowDefinitionId) {
        val draft = histories.of(id.code).draftToDelete(id.version)
        store.delete(draft.id)
    }
}

class ListWorkflowHistoriesUseCase(
    private val histories: WorkflowHistories,
    private val instances: WorkflowInstances,
) : ListWorkflowHistories {
    override fun listHistories(): List<ListWorkflowHistories.Entry> {
        val counts = instances.countByDefinition()
        return histories.all().map { history ->
            ListWorkflowHistories.Entry(
                history = history,
                instancesByVersion = counts.filterKeys { it.code == history.code }.mapKeys { (id, _) -> id.version },
            )
        }
    }
}

class GetWorkflowVersionUseCase(
    private val histories: WorkflowHistories,
    private val parser: WorkflowDefinitionParser,
) : GetWorkflowVersion {
    override fun getVersion(id: WorkflowDefinitionId): GetWorkflowVersion.Details {
        val version = histories.of(id.code).find(id.version) ?: throw UnknownWorkflowVersion(id)
        return when (val parsed = parser.parse(version.source.text)) {
            is ParseWorkflowResult.Parsed -> GetWorkflowVersion.Details(version, parsed.definition, emptyList())
            is ParseWorkflowResult.Invalid -> GetWorkflowVersion.Details(version, null, parsed.errors)
        }
    }
}
