package dev.maestro.adapters.persistence

import dev.maestro.domain.definition.VersionOrigin
import dev.maestro.domain.definition.VersionStatus
import dev.maestro.domain.definition.WorkflowDefinitionId
import dev.maestro.domain.definition.WorkflowHistory
import dev.maestro.domain.definition.WorkflowSource
import dev.maestro.domain.fixtures.Fixtures.T0
import org.assertj.core.api.Assertions.assertThat
import org.flywaydb.core.Flyway
import org.h2.jdbcx.JdbcDataSource
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.simple.JdbcClient
import java.time.Duration
import java.util.UUID

class JdbcWorkflowVersionStoreAdapterTest {
    private val dataSource = JdbcDataSource().apply { setURL("jdbc:h2:mem:${UUID.randomUUID()};DB_CLOSE_DELAY=-1") }

    init {
        Flyway.configure().dataSource(dataSource).load().migrate()
    }

    private val store = JdbcWorkflowVersionStoreAdapter(JdbcClient.create(dataSource))
    private val v2 = WorkflowDefinitionId("commande-standard", 2)

    @Test
    fun `should store a draft, then its publication`() {
        val draft = WorkflowHistory("commande-standard", emptyList()).saveDraft(v2, WorkflowSource("code: commande-standard\nversion: 2"), "étape ajoutée", T0)
        store.save(draft)

        val history = WorkflowHistory("commande-standard", store.findByCode("commande-standard"))
        store.save(history.publish(2, T0 + Duration.ofMinutes(1), "en service"))

        val stored = store.findAll().single()
        assertThat(stored.id).isEqualTo(v2)
        assertThat(stored.source.text).isEqualTo("code: commande-standard\nversion: 2")
        assertThat(stored.status).isEqualTo(VersionStatus.PUBLISHED)
        assertThat(stored.origin).isEqualTo(VersionOrigin.EDITOR)
        assertThat(stored.comment).isEqualTo("en service")
        assertThat(stored.createdAt).isEqualTo(T0)
        assertThat(stored.publishedAt).isEqualTo(T0 + Duration.ofMinutes(1))
    }

    @Test
    fun `should delete a version`() {
        store.save(WorkflowHistory("commande-standard", emptyList()).saveDraft(v2, WorkflowSource("x"), "", T0))

        store.delete(v2)

        assertThat(store.findByCode("commande-standard")).isEmpty()
    }
}
