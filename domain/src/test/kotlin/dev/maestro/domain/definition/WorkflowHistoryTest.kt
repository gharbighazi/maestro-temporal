package dev.maestro.domain.definition

import dev.maestro.domain.fixtures.Fixtures.T0
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.Duration

class WorkflowHistoryTest {
    private val code = "commande-standard"
    private val later = T0 + Duration.ofHours(1)

    private fun id(version: Int) = WorkflowDefinitionId(code, version)

    private fun source(text: String = "code: $code") = WorkflowSource(text)

    private fun historyWithFileV1() = WorkflowHistory(code, listOf(WorkflowVersion.repositoryFile(id(1), source())))

    @Test
    fun `should expose the version in service and the next free version number`() {
        val history = historyWithFileV1()

        assertThat(history.current?.id).isEqualTo(id(1))
        assertThat(history.nextVersion).isEqualTo(2)
    }

    @Test
    fun `should create a draft, then replace it while it is a draft`() {
        val history = historyWithFileV1()

        val draft = history.saveDraft(id(2), source("v2"), "première idée", T0)
        val updated = WorkflowHistory(code, history.versions + draft).saveDraft(id(2), source("v2 bis"), "corrigé", later)

        assertThat(updated.status).isEqualTo(VersionStatus.DRAFT)
        assertThat(updated.origin).isEqualTo(VersionOrigin.EDITOR)
        assertThat(updated.source).isEqualTo(source("v2 bis"))
        assertThat(updated.comment).isEqualTo("corrigé")
        assertThat(updated.createdAt).isEqualTo(T0)
        assertThat(updated.updatedAt).isEqualTo(later)
    }

    @Test
    fun `should never change a published version`() {
        assertThatThrownBy { historyWithFileV1().saveDraft(id(1), source("autre"), "", T0) }
            .isInstanceOf(VersionAlreadyPublished::class.java)
            .hasMessageContaining("use version 2 or more")
    }

    @Test
    fun `should publish a draft, which becomes the version in service`() {
        val draft = historyWithFileV1().saveDraft(id(2), source(), "", T0)
        val history = WorkflowHistory(code, historyWithFileV1().versions + draft)

        val published = history.publish(2, later, "délai de student réduit")

        assertThat(published.isPublished).isTrue()
        assertThat(published.publishedAt).isEqualTo(later)
        assertThat(published.comment).isEqualTo("délai de student réduit")
        assertThat(history.current?.id).isEqualTo(id(2))
    }

    @Test
    fun `should not publish a version older than the version in service`() {
        val v3 = WorkflowVersion.restore(id(3), source(), "", VersionStatus.PUBLISHED, VersionOrigin.EDITOR, T0, T0, T0)
        val v2 = WorkflowVersion.draft(id(2), source(), "", T0)
        val history = WorkflowHistory(code, listOf(v2, v3))

        assertThatThrownBy { history.publish(2, later) }.isInstanceOf(VersionNotAfterLatest::class.java)
        assertThatThrownBy { history.publish(3, later) }.isInstanceOf(VersionAlreadyPublished::class.java)
        assertThatThrownBy { history.publish(9, later) }.isInstanceOf(UnknownWorkflowVersion::class.java)
    }

    @Test
    fun `should only delete drafts`() {
        val draft = WorkflowVersion.draft(id(2), source(), "", T0)
        val history = WorkflowHistory(code, historyWithFileV1().versions + draft)

        assertThat(history.draftToDelete(2)).isSameAs(draft)
        assertThatThrownBy { history.draftToDelete(1) }.isInstanceOf(VersionAlreadyPublished::class.java)
    }

    @Test
    fun `should reject a version of another workflow`() {
        assertThatThrownBy { historyWithFileV1().saveDraft(WorkflowDefinitionId("autre", 2), source(), "", T0) }
            .hasMessageContaining("does not belong")
    }
}
