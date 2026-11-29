package dev.maestro.adapters.persistence

import dev.maestro.application.port.outbound.WorkflowDefinitions
import dev.maestro.application.port.outbound.WorkflowInstances
import dev.maestro.domain.definition.WorkflowDefinitionId
import dev.maestro.domain.execution.InstanceStatus
import dev.maestro.domain.execution.WorkflowInstance
import dev.maestro.domain.execution.WorkflowInstanceId
import org.springframework.jdbc.core.simple.JdbcClient
import tools.jackson.databind.json.JsonMapper
import tools.jackson.module.kotlin.KotlinModule
import tools.jackson.module.kotlin.readValue
import java.sql.ResultSet
import java.sql.Timestamp
import java.time.Instant
import java.util.UUID

class ConcurrentInstanceModification(id: WorkflowInstanceId, version: Long) :
    RuntimeException("Instance $id was modified concurrently (expected version $version)")

/**
 * Stores each instance as a JSON document with optimistic locking. The definition is not stored:
 * the instance references its exact version, which the YAML catalogue keeps forever.
 */
class JdbcWorkflowInstancesAdapter(
    private val jdbc: JdbcClient,
    private val definitions: WorkflowDefinitions,
) : WorkflowInstances {
    private val json: JsonMapper = JsonMapper.builder().addModule(KotlinModule.Builder().build()).build()

    override fun save(instance: WorkflowInstance) {
        if (instance.version == 0L) insert(instance) else update(instance)
    }

    private fun insert(instance: WorkflowInstance) {
        jdbc.sql(
            """
            insert into workflow_instance
              (id, workflow_code, workflow_version, order_id, status, next_wake_up, started_at, document, version)
            values (:id, :code, :workflowVersion, :orderId, :status, :nextWakeUp, :startedAt, :document, 1)
            """.trimIndent(),
        )
            .param("id", instance.id.value)
            .param("code", instance.definition.id.code)
            .param("workflowVersion", instance.definition.id.version)
            .param("orderId", instance.order.id.value)
            .param("startedAt", Timestamp.from(instance.startedAt))
            .bindMutableColumns(instance)
            .update()
    }

    private fun update(instance: WorkflowInstance) {
        val updated =
            jdbc.sql(
                """
                update workflow_instance
                   set status = :status, next_wake_up = :nextWakeUp, document = :document, version = version + 1
                 where id = :id and version = :version
                """.trimIndent(),
            )
                .param("id", instance.id.value)
                .param("version", instance.version)
                .bindMutableColumns(instance)
                .update()
        if (updated == 0) throw ConcurrentInstanceModification(instance.id, instance.version)
    }

    private fun JdbcClient.StatementSpec.bindMutableColumns(instance: WorkflowInstance) =
        param("status", instance.status.name)
            .param("nextWakeUp", instance.nextWakeUp()?.let(Timestamp::from))
            .param("document", json.writeValueAsString(instance.toDocument()))

    override fun findById(id: WorkflowInstanceId): WorkflowInstance? =
        jdbc.sql("select * from workflow_instance where id = :id")
            .param("id", id.value)
            .query { rs, _ -> rs.toInstance() }
            .optional()
            .orElse(null)

    override fun findAll(): List<WorkflowInstance> =
        jdbc.sql("select * from workflow_instance order by started_at desc")
            .query { rs, _ -> rs.toInstance() }
            .list()

    override fun findIdsToWakeUpAt(now: Instant): List<WorkflowInstanceId> =
        jdbc.sql(
            "select id from workflow_instance where status in (:active) and next_wake_up <= :now order by next_wake_up",
        )
            .param("active", InstanceStatus.entries.filterNot { it.isFinal }.map { it.name })
            .param("now", Timestamp.from(now))
            .query { rs, _ -> WorkflowInstanceId(rs.getObject("id", UUID::class.java)) }
            .list()

    override fun countByDefinition(): Map<WorkflowDefinitionId, Int> =
        jdbc.sql("select workflow_code, workflow_version, count(*) as total from workflow_instance group by workflow_code, workflow_version")
            .query { rs, _ -> WorkflowDefinitionId(rs.getString("workflow_code"), rs.getInt("workflow_version")) to rs.getInt("total") }
            .list()
            .toMap()

    private fun WorkflowInstance.toDocument() =
        InstanceDocument(
            order = order.toDocument(),
            nodes = nodeRuns.map { it.toDocument() },
            journal = journal.map { it.toDocument() },
        )

    private fun ResultSet.toInstance(): WorkflowInstance {
        val definitionId = WorkflowDefinitionId(getString("workflow_code"), getInt("workflow_version"))
        val definition =
            checkNotNull(definitions.get(definitionId)) { "Workflow $definitionId is no longer in the catalogue" }
        val document = json.readValue<InstanceDocument>(getString("document"))
        return WorkflowInstance.restore(
            id = WorkflowInstanceId(getObject("id", UUID::class.java)),
            definition = definition,
            order = document.order.toDomain(),
            runs = document.nodes.map { it.toDomain() },
            status = InstanceStatus.valueOf(getString("status")),
            startedAt = getTimestamp("started_at").toInstant(),
            journal = document.journal.map { it.toDomain() },
            version = getLong("version"),
        )
    }
}
