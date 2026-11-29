package dev.maestro.adapters.rest

import dev.maestro.application.port.inbound.DeleteWorkflowDraft
import dev.maestro.application.port.inbound.GetWorkflowVersion
import dev.maestro.application.port.inbound.ListWorkflowHistories
import dev.maestro.application.port.inbound.PublishWorkflowVersion
import dev.maestro.application.port.inbound.PublishWorkflowVersionCommand
import dev.maestro.application.port.inbound.SaveWorkflowDraft
import dev.maestro.application.port.inbound.SaveWorkflowDraftCommand
import dev.maestro.domain.definition.WorkflowDefinitionId
import dev.maestro.domain.definition.WorkflowHistory
import dev.maestro.domain.definition.WorkflowSource
import dev.maestro.domain.definition.WorkflowVersion
import jakarta.validation.Valid
import jakarta.validation.constraints.NotBlank
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.time.Instant

data class SaveDraftRequest(
    @field:NotBlank val source: String,
    val comment: String = "",
)

data class PublishRequest(val comment: String? = null)

data class WorkflowHistoryResponse(
    val code: String,
    /** Version used for new orders. */
    val current: Int?,
    val nextVersion: Int,
    val versions: List<VersionSummaryResponse>,
)

data class VersionSummaryResponse(
    val code: String,
    val version: Int,
    val status: String,
    val origin: String,
    val comment: String,
    val createdAt: Instant?,
    val updatedAt: Instant?,
    val publishedAt: Instant?,
    val current: Boolean,
    val instances: Int,
)

data class VersionDetailsResponse(
    val summary: VersionSummaryResponse,
    val source: String,
    val workflow: WorkflowDefinitionResponse?,
    val errors: List<String>,
)

private fun WorkflowVersion.toSummary(
    current: Boolean,
    instances: Int,
) = VersionSummaryResponse(
    code = id.code,
    version = id.version,
    status = status.name,
    origin = origin.name,
    comment = comment,
    createdAt = createdAt,
    updatedAt = updatedAt,
    publishedAt = publishedAt,
    current = current,
    instances = instances,
)

private fun WorkflowHistory.toResponse(instancesByVersion: Map<Int, Int>) =
    WorkflowHistoryResponse(
        code = code,
        current = current?.id?.version,
        nextVersion = nextVersion,
        versions = versions.map { it.toSummary(it === current, instancesByVersion[it.id.version] ?: 0) },
    )

/** Lifecycle of workflow versions: draft → published. Published versions never change. */
@RestController
class WorkflowVersionController(
    private val listHistories: ListWorkflowHistories,
    private val getVersion: GetWorkflowVersion,
    private val saveDraft: SaveWorkflowDraft,
    private val publishVersion: PublishWorkflowVersion,
    private val deleteDraft: DeleteWorkflowDraft,
) {
    @GetMapping("/api/workflow-histories")
    fun histories(): List<WorkflowHistoryResponse> = listHistories.listHistories().map { it.history.toResponse(it.instancesByVersion) }

    @GetMapping("/api/workflows/{code}/versions/{version}")
    fun version(
        @PathVariable code: String,
        @PathVariable version: Int,
    ): VersionDetailsResponse {
        val details = getVersion.getVersion(WorkflowDefinitionId(code, version))
        val entry = listHistories.listHistories().firstOrNull { it.history.code == code }
        val current = entry?.history?.current?.id?.version == version
        return VersionDetailsResponse(
            summary = details.version.toSummary(current, entry?.instancesByVersion?.get(version) ?: 0),
            source = details.version.source.text,
            workflow = details.definition?.toResponse(),
            errors = details.errors,
        )
    }

    /** Code and version are read from the source. Saving a draft again replaces it. */
    @PostMapping("/api/workflows/drafts")
    fun saveDraft(
        @Valid @RequestBody request: SaveDraftRequest,
    ): VersionSummaryResponse =
        saveDraft.saveDraft(SaveWorkflowDraftCommand(WorkflowSource(request.source), request.comment.trim())).toSummary(current = false, instances = 0)

    @PostMapping("/api/workflows/{code}/versions/{version}/publish")
    fun publish(
        @PathVariable code: String,
        @PathVariable version: Int,
        @RequestBody(required = false) request: PublishRequest?,
    ): VersionSummaryResponse =
        publishVersion.publish(PublishWorkflowVersionCommand(WorkflowDefinitionId(code, version), request?.comment?.trim()))
            .toSummary(current = true, instances = 0)

    @DeleteMapping("/api/workflows/{code}/versions/{version}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun delete(
        @PathVariable code: String,
        @PathVariable version: Int,
    ) = deleteDraft.deleteDraft(WorkflowDefinitionId(code, version))
}
