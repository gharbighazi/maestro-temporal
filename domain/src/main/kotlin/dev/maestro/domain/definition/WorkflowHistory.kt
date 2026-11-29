package dev.maestro.domain.definition

import java.time.Instant

enum class VersionStatus {
    /** Work in progress: not used by the engine, can still change. */
    DRAFT,

    /** Used by the engine (the most recent one for new orders); can no longer change. */
    PUBLISHED,
}

enum class VersionOrigin {
    /** A YAML file of the code repository, loaded at startup (read-only). */
    REPOSITORY_FILE,

    /** Written with the visual editor and stored by Maestro. */
    EDITOR,
}

/** Text of a workflow in the definition language (YAML, or JSON which is a subset of YAML). */
@JvmInline
value class WorkflowSource(val text: String) {
    init {
        require(text.isNotBlank()) { "A workflow source cannot be blank" }
    }
}

/** Business failures when managing workflow versions. */
sealed class WorkflowVersionException(message: String) : RuntimeException(message)

class VersionAlreadyPublished(val id: WorkflowDefinitionId) :
    WorkflowVersionException("$id is published and can no longer change: use version ${id.version + 1} or more")

class VersionNotAfterLatest(val id: WorkflowDefinitionId, val latest: Int) :
    WorkflowVersionException("Only a version after the published version $latest can be published, not ${id.version}")

class UnknownWorkflowVersion(val id: WorkflowDefinitionId) : WorkflowVersionException("Unknown workflow version $id")

/** One version of a workflow, with its lifecycle: draft, then published (immutable). */
class WorkflowVersion private constructor(
    val id: WorkflowDefinitionId,
    source: WorkflowSource,
    comment: String,
    status: VersionStatus,
    val origin: VersionOrigin,
    val createdAt: Instant?,
    updatedAt: Instant?,
    publishedAt: Instant?,
) {
    var source: WorkflowSource = source
        private set
    var comment: String = comment
        private set
    var status: VersionStatus = status
        private set
    var updatedAt: Instant? = updatedAt
        private set
    var publishedAt: Instant? = publishedAt
        private set

    val isPublished: Boolean get() = status == VersionStatus.PUBLISHED

    internal fun replaceDraft(
        newSource: WorkflowSource,
        newComment: String,
        now: Instant,
    ) {
        if (isPublished) throw VersionAlreadyPublished(id)
        source = newSource
        comment = newComment
        updatedAt = now
    }

    internal fun publish(
        now: Instant,
        publicationComment: String?,
    ) {
        if (isPublished) throw VersionAlreadyPublished(id)
        status = VersionStatus.PUBLISHED
        publishedAt = now
        if (!publicationComment.isNullOrBlank()) comment = publicationComment
    }

    companion object {
        fun draft(
            id: WorkflowDefinitionId,
            source: WorkflowSource,
            comment: String,
            now: Instant,
        ) = WorkflowVersion(id, source, comment, VersionStatus.DRAFT, VersionOrigin.EDITOR, now, now, null)

        /** A workflow file of the repository: published from the start, dates unknown. */
        fun repositoryFile(
            id: WorkflowDefinitionId,
            source: WorkflowSource,
        ) = WorkflowVersion(id, source, "Fichier du dépôt", VersionStatus.PUBLISHED, VersionOrigin.REPOSITORY_FILE, null, null, null)

        fun restore(
            id: WorkflowDefinitionId,
            source: WorkflowSource,
            comment: String,
            status: VersionStatus,
            origin: VersionOrigin,
            createdAt: Instant?,
            updatedAt: Instant?,
            publishedAt: Instant?,
        ) = WorkflowVersion(id, source, comment, status, origin, createdAt, updatedAt, publishedAt)
    }
}

/**
 * Every version of one workflow (aggregate). Guarantees that published versions never change and
 * that the version used by the engine only moves forward.
 */
class WorkflowHistory(
    val code: String,
    versions: List<WorkflowVersion>,
) {
    val versions: List<WorkflowVersion> = versions.sortedBy { it.id.version }

    init {
        require(this.versions.all { it.id.code == code }) { "Every version of the history must belong to $code" }
        require(this.versions.map { it.id.version }.distinct().size == this.versions.size) { "Duplicated version in the history of $code" }
    }

    /** The version used for new orders. */
    val current: WorkflowVersion? get() = versions.lastOrNull { it.isPublished }

    val nextVersion: Int get() = (versions.maxOfOrNull { it.id.version } ?: 0) + 1

    fun find(version: Int): WorkflowVersion? = versions.firstOrNull { it.id.version == version }

    /** Creates the draft, or replaces it if this version is still a draft. */
    fun saveDraft(
        id: WorkflowDefinitionId,
        source: WorkflowSource,
        comment: String,
        now: Instant,
    ): WorkflowVersion {
        require(id.code == code) { "Workflow ${id.code} does not belong to the history of $code" }
        val existing = find(id.version) ?: return WorkflowVersion.draft(id, source, comment, now)
        existing.replaceDraft(source, comment, now)
        return existing
    }

    fun publish(
        version: Int,
        now: Instant,
        comment: String? = null,
    ): WorkflowVersion {
        val target = find(version) ?: throw UnknownWorkflowVersion(WorkflowDefinitionId(code, version))
        if (target.isPublished) throw VersionAlreadyPublished(target.id)
        val latest = current
        if (latest != null && latest.id.version >= version) throw VersionNotAfterLatest(target.id, latest.id.version)
        target.publish(now, comment)
        return target
    }

    /** Only a draft can be deleted: a published version may be used by running orders. */
    fun draftToDelete(version: Int): WorkflowVersion {
        val target = find(version) ?: throw UnknownWorkflowVersion(WorkflowDefinitionId(code, version))
        if (target.isPublished) throw VersionAlreadyPublished(target.id)
        return target
    }
}
