package dev.maestro.adapters.persistence

import dev.maestro.application.port.outbound.WorkflowDefinitions
import dev.maestro.domain.definition.WorkflowDefinition
import dev.maestro.domain.definition.WorkflowDefinitionId
import dev.maestro.domain.execution.InstanceStatus
import dev.maestro.domain.execution.NodeState
import dev.maestro.domain.execution.PartnerResponse
import dev.maestro.domain.execution.WorkflowInstance
import dev.maestro.domain.execution.WorkflowInstanceId
import dev.maestro.domain.fixtures.Fixtures
import dev.maestro.domain.fixtures.Fixtures.STUDY
import dev.maestro.domain.fixtures.Fixtures.T0
import org.assertj.core.api.Assertions.assertThat
import org.flywaydb.core.Flyway
import org.h2.jdbcx.JdbcDataSource
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.simple.JdbcClient
import java.util.UUID

/** Runs against a real (in-memory H2) database migrated by the real Flyway scripts. */
class JdbcWorkflowInstancesAdapterTest {
    private val dataSource =
        JdbcDataSource().apply { setURL("jdbc:h2:mem:${UUID.randomUUID()};DB_CLOSE_DELAY=-1") }

    init {
        Flyway.configure().dataSource(dataSource).load().migrate()
    }

    private val definitions =
        object : WorkflowDefinitions {
            private val definition = Fixtures.studentThenUber()

            override fun latest(code: String) = definition

            override fun get(id: WorkflowDefinitionId): WorkflowDefinition? = definition.takeIf { it.id == id }

            override fun allLatest() = listOf(definition)

            override fun catalogue() = definition.nodes.map { it.canonical }
        }

    private val adapter = JdbcWorkflowInstancesAdapter(JdbcClient.create(dataSource), definitions)

    private fun aStartedInstance() =
        WorkflowInstance.start(WorkflowInstanceId.random(), Fixtures.studentThenUber(), Fixtures.anOrder(), T0)

    @Test
    fun `should store and reload an instance identically`() {
        val instance = aStartedInstance()
        instance.recordCallResponse(STUDY, 1, PartnerResponse.Accepted(mapOf("etudeId" to "E-1")), T0)

        adapter.saveProgress(instance)
        val reloaded = adapter.findById(instance.id)!!

        assertThat(reloaded.order).isEqualTo(instance.order)
        assertThat(reloaded.nodeRuns).isEqualTo(instance.nodeRuns)
        assertThat(reloaded.journal).isEqualTo(instance.journal)
        assertThat(reloaded.status).isEqualTo(instance.status)
        assertThat(reloaded.version).isEqualTo(1)
    }

    @Test
    fun `should replace the progress of an instance`() {
        val instance = aStartedInstance()
        adapter.saveProgress(instance)

        instance.recordCallResponse(STUDY, 1, PartnerResponse.Rejected("adresse invalide"), T0)
        adapter.saveProgress(instance)

        assertThat(adapter.findById(instance.id)!!.status).isEqualTo(InstanceStatus.FAILED)
        assertThat(adapter.findAll()).hasSize(1)
    }

    @Test
    fun `should count the instances of each workflow version`() {
        adapter.saveProgress(aStartedInstance())
        adapter.saveProgress(aStartedInstance())

        assertThat(adapter.countByDefinition()).isEqualTo(mapOf(Fixtures.studentThenUber().id to 2))
    }

    @Test
    fun `should restore every kind of node state`() {
        val instance = aStartedInstance()
        instance.recordCallResponse(STUDY, 1, PartnerResponse.Unavailable("503"), T0)
        adapter.saveProgress(instance)

        assertThat(adapter.findById(instance.id)!!.run(STUDY).state).isInstanceOf(NodeState.WaitingRetry::class.java)
        assertThat(adapter.findAll()).hasSize(1)
    }
}
