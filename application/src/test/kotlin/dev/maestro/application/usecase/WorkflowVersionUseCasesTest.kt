package dev.maestro.application.usecase

import dev.maestro.application.InvalidWorkflowDefinition
import dev.maestro.application.fakes.FakeDefinitionFiles
import dev.maestro.application.fakes.InMemoryWorkflowInstances
import dev.maestro.application.fakes.InMemoryWorkflowVersionStore
import dev.maestro.application.fakes.MapParser
import dev.maestro.application.fakes.MutableClock
import dev.maestro.application.port.inbound.PublishWorkflowVersionCommand
import dev.maestro.application.port.inbound.SaveWorkflowDraftCommand
import dev.maestro.domain.definition.VersionAlreadyPublished
import dev.maestro.domain.definition.VersionStatus
import dev.maestro.domain.definition.WorkflowDefinition
import dev.maestro.domain.definition.WorkflowDefinitionId
import dev.maestro.domain.definition.WorkflowSource
import dev.maestro.domain.definition.WorkflowVersion
import dev.maestro.domain.execution.WorkflowInstance
import dev.maestro.domain.execution.WorkflowInstanceId
import dev.maestro.domain.fixtures.Fixtures
import dev.maestro.domain.fixtures.Fixtures.T0
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.Duration

class WorkflowVersionUseCasesTest {
    private val v1 = Fixtures.studentThenUber()
    private val v2 = withVersion(2)
    private val v3 = withVersion(3)
    private val sources = mapOf("V1" to v1, "V2" to v2, "V2-bis" to v2, "V3" to v3)

    private fun withVersion(version: Int) =
        WorkflowDefinition(WorkflowDefinitionId("commande-standard", version), v1.nodes, v1.orderStatusOnFailure, v1.orderStatusOnAnomaly)

    private val clock = MutableClock(T0)
    private val files = FakeDefinitionFiles(listOf(WorkflowVersion.repositoryFile(v1.id, WorkflowSource("V1"))))
    private val store = InMemoryWorkflowVersionStore()
    private val parser = MapParser(sources)
    private val instances = InMemoryWorkflowInstances()
    private val histories = WorkflowHistories(files, store)
    private val registry = WorkflowRegistry(files, store, parser)

    private val saveDraft = SaveWorkflowDraftUseCase(parser, histories, store, clock)
    private val publish = PublishWorkflowVersionUseCase(parser, histories, store, clock)
    private val deleteDraft = DeleteWorkflowDraftUseCase(histories, store)
    private val listHistories = ListWorkflowHistoriesUseCase(histories, instances)
    private val getVersion = GetWorkflowVersionUseCase(histories, parser)

    private fun save(source: String, comment: String = "") = saveDraft.saveDraft(SaveWorkflowDraftCommand(WorkflowSource(source), comment))

    @Test
    fun `a draft is stored but not used by the engine`() {
        save("V2", "nouvelle étape")

        assertThat(store.findAll().single().status).isEqualTo(VersionStatus.DRAFT)
        assertThat(registry.latest("commande-standard")?.id?.version).isEqualTo(1)
        assertThat(registry.get(v2.id)).isNull()
    }

    @Test
    fun `a published version is used for new orders, older versions stay available for running ones`() {
        save("V2")
        clock.advanceBy(Duration.ofMinutes(5))

        val published = publish.publish(PublishWorkflowVersionCommand(v2.id, "mise en service"))

        assertThat(published.publishedAt).isEqualTo(T0 + Duration.ofMinutes(5))
        assertThat(registry.latest("commande-standard")?.id).isEqualTo(v2.id)
        assertThat(registry.get(v1.id)).isNotNull
        assertThat(registry.allLatest().map { it.id }).containsExactly(v2.id)
    }

    @Test
    fun `saving the same draft again replaces it`() {
        save("V2", "première")
        save("V2-bis", "seconde")

        val stored = store.findAll().single()
        assertThat(stored.source).isEqualTo(WorkflowSource("V2-bis"))
        assertThat(stored.comment).isEqualTo("seconde")
    }

    @Test
    fun `an invalid workflow cannot be saved`() {
        assertThatThrownBy { save("n'importe quoi") }
            .isInstanceOf(InvalidWorkflowDefinition::class.java)
            .extracting { (it as InvalidWorkflowDefinition).errors }
            .isEqualTo(listOf("line 1: cannot parse 'n'importe quoi'"))
    }

    @Test
    fun `a published version of the repository cannot be overwritten`() {
        assertThatThrownBy { save("V1") }.isInstanceOf(VersionAlreadyPublished::class.java)
    }

    @Test
    fun `only drafts can be deleted`() {
        save("V2")

        deleteDraft.deleteDraft(v2.id)

        assertThat(store.findAll()).isEmpty()
        assertThatThrownBy { deleteDraft.deleteDraft(v1.id) }.isInstanceOf(VersionAlreadyPublished::class.java)
    }

    @Test
    fun `the history lists every version and the orders started with each`() {
        save("V2")
        publish.publish(PublishWorkflowVersionCommand(v2.id, null))
        save("V3", "brouillon")
        instances.saveProgress(WorkflowInstance.start(WorkflowInstanceId.random(), v1, Fixtures.anOrder(), T0))
        instances.saveProgress(WorkflowInstance.start(WorkflowInstanceId.random(), v2, Fixtures.anOrder("cmd-2"), T0))
        instances.saveProgress(WorkflowInstance.start(WorkflowInstanceId.random(), v2, Fixtures.anOrder("cmd-3"), T0))

        val entry = listHistories.listHistories().single()

        assertThat(entry.history.versions.map { it.id.version to it.status })
            .containsExactly(1 to VersionStatus.PUBLISHED, 2 to VersionStatus.PUBLISHED, 3 to VersionStatus.DRAFT)
        assertThat(entry.history.current?.id).isEqualTo(v2.id)
        assertThat(entry.history.nextVersion).isEqualTo(4)
        assertThat(entry.instancesByVersion).isEqualTo(mapOf(1 to 1, 2 to 2))
    }

    @Test
    fun `a version is returned with its source and its parsed definition`() {
        save("V2")

        val details = getVersion.getVersion(v2.id)

        assertThat(details.version.source).isEqualTo(WorkflowSource("V2"))
        assertThat(details.definition).isSameAs(v2)
        assertThat(details.errors).isEmpty()
    }
}
