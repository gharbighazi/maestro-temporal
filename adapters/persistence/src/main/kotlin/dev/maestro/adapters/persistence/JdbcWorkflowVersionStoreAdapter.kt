package dev.maestro.adapters.persistence

import dev.maestro.application.port.outbound.WorkflowVersionStore
import dev.maestro.domain.definition.VersionOrigin
import dev.maestro.domain.definition.VersionStatus
import dev.maestro.domain.definition.WorkflowDefinitionId
import dev.maestro.domain.definition.WorkflowSource
import dev.maestro.domain.definition.WorkflowVersion
import org.springframework.jdbc.core.simple.JdbcClient
import java.sql.ResultSet
import java.sql.Timestamp
import java.time.Instant

class JdbcWorkflowVersionStoreAdapter(
    private val jdbc: JdbcClient,
) : WorkflowVersionStore {
    override fun findByCode(code: String): List<WorkflowVersion> =
        jdbc.sql("select * from workflow_version where code = :code order by version")
            .param("code", code)
            .query { rs, _ -> rs.toVersion() }
            .list()

    override fun findAll(): List<WorkflowVersion> =
        jdbc.sql("select * from workflow_version order by code, version").query { rs, _ -> rs.toVersion() }.list()

    override fun save(version: WorkflowVersion) {
        val updated =
            jdbc.sql(
                """
                update workflow_version
                   set source = :source, comment = :comment, status = :status, updated_at = :updatedAt, published_at = :publishedAt
                 where code = :code and version = :version
                """.trimIndent(),
            ).bind(version).update()
        if (updated == 0) {
            jdbc.sql(
                """
                insert into workflow_version (code, version, source, comment, status, origin, created_at, updated_at, published_at)
                values (:code, :version, :source, :comment, :status, :origin, :createdAt, :updatedAt, :publishedAt)
                """.trimIndent(),
            ).bind(version).update()
        }
    }

    override fun delete(id: WorkflowDefinitionId) {
        jdbc.sql("delete from workflow_version where code = :code and version = :version")
            .param("code", id.code)
            .param("version", id.version)
            .update()
    }

    private fun JdbcClient.StatementSpec.bind(version: WorkflowVersion) =
        param("code", version.id.code)
            .param("version", version.id.version)
            .param("source", version.source.text)
            .param("comment", version.comment)
            .param("status", version.status.name)
            .param("origin", version.origin.name)
            .param("createdAt", version.createdAt?.let(Timestamp::from))
            .param("updatedAt", version.updatedAt?.let(Timestamp::from))
            .param("publishedAt", version.publishedAt?.let(Timestamp::from))

    private fun ResultSet.toVersion() =
        WorkflowVersion.restore(
            id = WorkflowDefinitionId(getString("code"), getInt("version")),
            source = WorkflowSource(getString("source")),
            comment = getString("comment"),
            status = VersionStatus.valueOf(getString("status")),
            origin = VersionOrigin.valueOf(getString("origin")),
            createdAt = instant("created_at"),
            updatedAt = instant("updated_at"),
            publishedAt = instant("published_at"),
        )

    private fun ResultSet.instant(column: String): Instant? = getTimestamp(column)?.toInstant()
}
