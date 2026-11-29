package dev.maestro.adapters.rest

import dev.maestro.application.UnknownWorkflow
import dev.maestro.application.port.inbound.ReceiveCallbackCommand
import dev.maestro.application.port.inbound.StartWorkflowCommand
import dev.maestro.application.port.inbound.WorkflowValidationResult
import dev.maestro.domain.definition.NodeId
import dev.maestro.domain.definition.PartnerStatus
import dev.maestro.domain.execution.PartnerResponse
import dev.maestro.domain.execution.WorkflowInstance
import dev.maestro.domain.execution.WorkflowInstanceId
import dev.maestro.domain.fixtures.Fixtures
import dev.maestro.domain.fixtures.Fixtures.STUDY
import dev.maestro.domain.fixtures.Fixtures.T0
import dev.maestro.domain.order.AttributeName
import dev.maestro.domain.order.OrderId
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import java.util.UUID

/** Controllers tested with fake inbound ports (no Spring context). */
class RestAdapterTest {
    private val instance =
        WorkflowInstance.start(WorkflowInstanceId(UUID.fromString("00000000-0000-0000-0000-000000000007")), Fixtures.studentThenUber(), Fixtures.anOrder(), T0)
            .also { it.recordCallResponse(STUDY, 1, PartnerResponse.Accepted(mapOf("etudeId" to "E-1")), T0) }

    private val started = mutableListOf<StartWorkflowCommand>()
    private val callbacks = mutableListOf<ReceiveCallbackCommand>()

    private val mockMvc: MockMvc =
        MockMvcBuilders.standaloneSetup(
            WorkflowController(
                listDefinitions = { listOf(Fixtures.studentThenUber()) },
                startWorkflow = { command ->
                    if (command.workflowCode != "commande-standard") throw UnknownWorkflow(command.workflowCode)
                    started += command
                    instance.id
                },
                validateDefinition = { source ->
                    if (source.contains("broken")) {
                        WorkflowValidationResult.Invalid(listOf("line 1: broken"))
                    } else {
                        WorkflowValidationResult.Valid(Fixtures.studentThenUber(), listOf("Version 1 of commande-standard already exists"))
                    }
                },
            ),
            CatalogueController(listCanonicalNodes = { listOf(Fixtures.student) }),
            InstanceController(listInstances = { listOf(instance) }, getInstance = { instance }),
            CallbackController(receiveCallback = { callbacks += it }),
        ).setControllerAdvice(RestExceptionHandler()).build()

    @Test
    fun `should start a workflow for an order`() {
        mockMvc.perform(
            post("/api/workflows/commande-standard/instances")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"orderId":"cmd-1","attributes":{"prix":"1200.00"}}"""),
        )
            .andExpect(status().isCreated)
            .andExpect(header().string("Location", "http://localhost/api/instances/${instance.id}"))
            .andExpect(jsonPath("$.instanceId").value(instance.id.toString()))

        assertThat(started.single()).isEqualTo(
            StartWorkflowCommand("commande-standard", OrderId("cmd-1"), mapOf(AttributeName("prix") to "1200.00")),
        )
    }

    @Test
    fun `should answer 404 with a problem detail for an unknown workflow`() {
        mockMvc.perform(
            post("/api/workflows/inconnu/instances").contentType(MediaType.APPLICATION_JSON).content("""{"orderId":"cmd-1"}"""),
        )
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.type").value("https://maestro.dev/problems/unknown-workflow"))
    }

    @Test
    fun `should reject a start request without order id`() {
        mockMvc.perform(
            post("/api/workflows/commande-standard/instances").contentType(MediaType.APPLICATION_JSON).content("""{"orderId":""}"""),
        ).andExpect(status().isBadRequest)
    }

    @Test
    fun `should expose the progress of an instance`() {
        mockMvc.perform(get("/api/instances/${instance.id}"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("RUNNING"))
            .andExpect(jsonPath("$.order.status").value("EN_ETUDE"))
            .andExpect(jsonPath("$.workflow.nodes[0].id").value("etude-financiere"))
            .andExpect(jsonPath("$.workflow.nodes[1].after[0]").value("etude-financiere"))
            .andExpect(jsonPath("$.nodes[0].state").value("AWAITING_CALLBACK"))
            .andExpect(jsonPath("$.nodes[0].at").value("2026-12-01T10:00:00Z"))
            .andExpect(jsonPath("$.nodes[0].outputs.etudeId").value("E-1"))
            .andExpect(jsonPath("$.nodes[1].state").value("NOT_STARTED"))
            .andExpect(jsonPath("$.journal[0].kind").value("INSTANCE_STARTED"))
    }

    @Test
    fun `should list instances`() {
        mockMvc.perform(get("/api/instances"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$[0].orderId").value("cmd-1"))
            .andExpect(jsonPath("$[0].nextWakeUp").value("2026-12-01T10:00:00Z"))
    }

    @Test
    fun `should accept a partner callback`() {
        mockMvc.perform(
            post("/api/callbacks/${instance.id}/etude-financiere")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"status":"commande_valide_juridique","outputs":{"score":"A"}}"""),
        ).andExpect(status().isAccepted)

        assertThat(callbacks.single()).isEqualTo(
            ReceiveCallbackCommand(instance.id, NodeId("etude-financiere"), PartnerStatus("commande_valide_juridique"), mapOf("score" to "A")),
        )
    }

    @Test
    fun `should answer 400 for a malformed instance id`() {
        mockMvc.perform(get("/api/instances/pas-un-uuid")).andExpect(status().isBadRequest)
    }

    @Test
    fun `should describe every node completely, so that the editor can open a workflow`() {
        mockMvc.perform(get("/api/workflows"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$[0].orderStatusOnFailure").value("ANNULEE"))
            .andExpect(jsonPath("$[0].nodes[0].canonical").value("student.etude-financiere"))
            .andExpect(jsonPath("$[0].nodes[0].inputs.prix").value("order.prix"))
            .andExpect(jsonPath("$[0].nodes[0].orderStatusOnStart").value("EN_ETUDE"))
            .andExpect(jsonPath("$[0].nodes[0].outcomes[2].onTimeout").value(true))
            .andExpect(jsonPath("$[0].nodes[0].outcomes[2].decision").value("CONTINUE"))
            .andExpect(jsonPath("$[0].nodes[1].conditionValue").value("order.status"))
            .andExpect(jsonPath("$[0].nodes[1].conditionEquals").value("VALIDEE_JURIDIQUEMENT"))
    }

    @Test
    fun `should expose the catalogue of canonical nodes`() {
        mockMvc.perform(get("/api/catalogue"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$[0].code").value("student.etude-financiere"))
            .andExpect(jsonPath("$[0].mode").value("ASYNCHRONOUS"))
            .andExpect(jsonPath("$[0].parameters[0]").value("adresseLivraison"))
            .andExpect(jsonPath("$[0].compensation").value("annuler-etude"))
    }

    @Test
    fun `should validate a workflow written in YAML`() {
        mockMvc.perform(post("/api/workflows/validate").contentType("application/yaml").content("code: commande-standard"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.valid").value(true))
            .andExpect(jsonPath("$.warnings[0]").value("Version 1 of commande-standard already exists"))
            .andExpect(jsonPath("$.workflow.code").value("commande-standard"))

        mockMvc.perform(post("/api/workflows/validate").contentType(MediaType.TEXT_PLAIN).content("broken"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.valid").value(false))
            .andExpect(jsonPath("$.errors[0]").value("line 1: broken"))
    }
}
