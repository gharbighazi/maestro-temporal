package dev.maestro.adapters.definitions

import dev.maestro.domain.definition.CallMode
import dev.maestro.domain.definition.Condition
import dev.maestro.domain.definition.Decision
import dev.maestro.domain.definition.NodeId
import dev.maestro.domain.definition.OutcomeTrigger
import dev.maestro.domain.definition.ValueSource
import dev.maestro.domain.definition.WorkflowDefinitionId
import dev.maestro.domain.order.OrderStatus
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration

/** Reads the real workflow files shipped with the application. */
class YamlWorkflowDefinitionsAdapterTest {
    private val directory = Path.of("../../bootstrap/src/main/resources/workflows")
    private val catalogue = Files.readString(directory.resolve("catalogue.yaml"))
    private val workflows =
        listOf("commande-standard-v1.yaml", "commande-livree-v1.yaml").map { Files.readString(directory.resolve(it)) }

    @Test
    fun `should load the student then uber workflow`() {
        val definitions = YamlWorkflowDefinitionsAdapter(catalogue, workflows)

        val definition = definitions.latest("commande-standard")!!
        assertThat(definition.id).isEqualTo(WorkflowDefinitionId("commande-standard", 1))
        val study = definition.node(NodeId("etude-financiere"))
        assertThat(study.canonical.mode).isEqualTo(CallMode.ASYNCHRONOUS)
        assertThat(study.canonical.callbackTimeout).isEqualTo(Duration.ofDays(3))
        assertThat(study.canonical.retryPolicy.maxAttempts).isEqualTo(3)
        assertThat(study.canonical.compensation.toString()).isEqualTo("student.annuler-etude")
        assertThat(study.outcomeFor(OutcomeTrigger.TimedOut)?.decision).isEqualTo(Decision.CONTINUE)
        val reservation = definition.node(NodeId("reservation-materiel"))
        assertThat(reservation.condition).isEqualTo(Condition(ValueSource.OrderStatusValue, "VALIDEE_JURIDIQUEMENT"))
        assertThat(definition.orderStatusOnFailure).isEqualTo(OrderStatus("ANNULEE"))
    }

    @Test
    fun `should list the latest version of every workflow`() {
        val definitions = YamlWorkflowDefinitionsAdapter(catalogue, workflows)

        assertThat(definitions.allLatest().map { it.id.code }).containsExactlyInAnyOrder("commande-standard", "commande-livree")
    }

    @Test
    fun `should cap callback timeouts when asked, for demonstrations`() {
        val definitions = YamlWorkflowDefinitionsAdapter(catalogue, workflows, maxCallbackTimeout = Duration.ofSeconds(30))

        val study = definitions.latest("commande-standard")!!.node(NodeId("etude-financiere"))
        assertThat(study.canonical.callbackTimeout).isEqualTo(Duration.ofSeconds(30))
    }

    @Test
    fun `should keep every version and return the latest`() {
        val v2 = workflows[0].replace("version: 1", "version: 2")

        val definitions = YamlWorkflowDefinitionsAdapter(catalogue, workflows + v2)

        assertThat(definitions.latest("commande-standard")!!.id.version).isEqualTo(2)
        assertThat(definitions.get(WorkflowDefinitionId("commande-standard", 1))).isNotNull
    }

    @Test
    fun `should reject a node using an unknown canonical node`() {
        val broken = workflows[0].replace("canonical: uber.reservation-materiel", "canonical: uber.inconnu")

        assertThatThrownBy { YamlWorkflowDefinitionsAdapter(catalogue, listOf(broken)) }
            .hasMessageContaining("unknown canonical node 'uber.inconnu'")
    }
}

class YamlWorkflowParsingTest {
    private val directory = Path.of("../../bootstrap/src/main/resources/workflows")
    private val catalogue = Files.readString(directory.resolve("catalogue.yaml"))
    private val standard = Files.readString(directory.resolve("commande-standard-v1.yaml"))
    private val adapter = YamlWorkflowDefinitionsAdapter(catalogue, listOf(standard))

    private fun errorsOf(source: String) = (adapter.parse(source) as dev.maestro.application.port.outbound.ParseWorkflowResult.Invalid).errors

    @Test
    fun `should expose the catalogue`() {
        assertThat(adapter.catalogue().map { it.code.value })
            .containsExactlyInAnyOrder("student.etude-financiere", "uber.reservation-materiel", "assureur.assurance", "transporteur.livraison")
    }

    @Test
    fun `should parse a valid workflow, in YAML or in JSON`() {
        val yaml = adapter.parse(standard.replace("version: 1", "version: 2"))
        val json =
            adapter.parse(
                """{"code":"mini","version":1,"order-status-on-failure":"KO","order-status-on-anomaly":"ANOMALIE",
                   "nodes":[{"id":"assurance","canonical":"assureur.assurance","inputs":{"prix":"order.prix"},
                             "outcomes":[{"on-status":"assure","decision":"CONTINUE"}]}]}""",
            )

        assertThat(yaml).isInstanceOf(dev.maestro.application.port.outbound.ParseWorkflowResult.Parsed::class.java)
        assertThat(json).isInstanceOf(dev.maestro.application.port.outbound.ParseWorkflowResult.Parsed::class.java)
    }

    @Test
    fun `should explain a domain rule violation`() {
        assertThat(errorsOf(standard.replace("after: [etude-financiere]", "after: [inconnu]")).single())
            .contains("depends on unknown node inconnu")
    }

    @Test
    fun `should locate a missing field`() {
        assertThat(errorsOf(standard.replace("    canonical: uber.reservation-materiel\n", "")).single())
            .contains("line").contains("canonical")
    }

    @Test
    fun `should report a malformed document and an empty one`() {
        assertThat(errorsOf("code: [unclosed").single()).contains("line")
        assertThat(errorsOf("  ")).containsExactly("The workflow is empty")
    }
}
