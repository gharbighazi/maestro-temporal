package dev.maestro.adapters.rest

import dev.maestro.application.InvalidWorkflowDefinition
import dev.maestro.application.port.inbound.GetWorkflowVersion
import dev.maestro.application.port.inbound.ListWorkflowHistories
import dev.maestro.application.port.inbound.PublishWorkflowVersionCommand
import dev.maestro.application.port.inbound.SaveWorkflowDraftCommand
import dev.maestro.domain.definition.UnknownWorkflowVersion
import dev.maestro.domain.definition.VersionAlreadyPublished
import dev.maestro.domain.definition.WorkflowDefinitionId
import dev.maestro.domain.definition.WorkflowHistory
import dev.maestro.domain.definition.WorkflowSource
import dev.maestro.domain.definition.WorkflowVersion
import dev.maestro.domain.fixtures.Fixtures
import dev.maestro.domain.fixtures.Fixtures.T0
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.test.web.servlet.setup.MockMvcBuilders

class WorkflowVersionControllerTest {
    private val v1 = WorkflowVersion.repositoryFile(WorkflowDefinitionId("commande-standard", 1), WorkflowSource("V1"))
    private val draft = WorkflowVersion.draft(WorkflowDefinitionId("commande-standard", 2), WorkflowSource("V2"), "étape ajoutée", T0)
    private val history = WorkflowHistory("commande-standard", listOf(v1, draft))

    private val saved = mutableListOf<SaveWorkflowDraftCommand>()
    private val published = mutableListOf<PublishWorkflowVersionCommand>()
    private val deleted = mutableListOf<WorkflowDefinitionId>()

    private val mockMvc =
        MockMvcBuilders.standaloneSetup(
            WorkflowVersionController(
                listHistories = { listOf(ListWorkflowHistories.Entry(history, mapOf(1 to 3))) },
                getVersion = { id ->
                    if (id.version == 9) throw UnknownWorkflowVersion(id)
                    GetWorkflowVersion.Details(v1, Fixtures.studentThenUber(), emptyList())
                },
                saveDraft = { command ->
                    if (command.source.text == "invalide") throw InvalidWorkflowDefinition(listOf("line 1: unknown canonical node"))
                    saved += command
                    draft
                },
                publishVersion = { command ->
                    if (command.id.version == 1) throw VersionAlreadyPublished(command.id)
                    published += command
                    draft
                },
                deleteDraft = { deleted += it },
            ),
        ).setControllerAdvice(RestExceptionHandler()).build()

    @Test
    fun `should list the history of every workflow`() {
        mockMvc.perform(get("/api/workflow-histories"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$[0].code").value("commande-standard"))
            .andExpect(jsonPath("$[0].current").value(1))
            .andExpect(jsonPath("$[0].nextVersion").value(3))
            .andExpect(jsonPath("$[0].versions[0].origin").value("REPOSITORY_FILE"))
            .andExpect(jsonPath("$[0].versions[0].current").value(true))
            .andExpect(jsonPath("$[0].versions[0].instances").value(3))
            .andExpect(jsonPath("$[0].versions[1].status").value("DRAFT"))
            .andExpect(jsonPath("$[0].versions[1].comment").value("étape ajoutée"))
    }

    @Test
    fun `should return a version with its source`() {
        mockMvc.perform(get("/api/workflows/commande-standard/versions/1"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.source").value("V1"))
            .andExpect(jsonPath("$.summary.current").value(true))
            .andExpect(jsonPath("$.workflow.nodes[0].id").value("etude-financiere"))

        mockMvc.perform(get("/api/workflows/commande-standard/versions/9"))
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.type").value("https://maestro.dev/problems/unknown-version"))
    }

    @Test
    fun `should save a draft`() {
        mockMvc.perform(post("/api/workflows/drafts").contentType(MediaType.APPLICATION_JSON).content("""{"source":"V2","comment":" étape ajoutée "}"""))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("DRAFT"))

        assertThat(saved.single()).isEqualTo(SaveWorkflowDraftCommand(WorkflowSource("V2"), "étape ajoutée"))
    }

    @Test
    fun `should refuse an invalid workflow with every error`() {
        mockMvc.perform(post("/api/workflows/drafts").contentType(MediaType.APPLICATION_JSON).content("""{"source":"invalide"}"""))
            .andExpect(status().isUnprocessableContent)
            .andExpect(jsonPath("$.type").value("https://maestro.dev/problems/invalid-workflow"))
            .andExpect(jsonPath("$.errors[0]").value("line 1: unknown canonical node"))
    }

    @Test
    fun `should publish a draft, and refuse to publish it twice`() {
        mockMvc.perform(post("/api/workflows/commande-standard/versions/2/publish").contentType(MediaType.APPLICATION_JSON).content("""{"comment":"en service"}"""))
            .andExpect(status().isOk)
        mockMvc.perform(post("/api/workflows/commande-standard/versions/1/publish"))
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.type").value("https://maestro.dev/problems/version-already-published"))

        assertThat(published.single()).isEqualTo(PublishWorkflowVersionCommand(WorkflowDefinitionId("commande-standard", 2), "en service"))
    }

    @Test
    fun `should delete a draft`() {
        mockMvc.perform(delete("/api/workflows/commande-standard/versions/2")).andExpect(status().isNoContent)

        assertThat(deleted.single()).isEqualTo(WorkflowDefinitionId("commande-standard", 2))
    }
}
