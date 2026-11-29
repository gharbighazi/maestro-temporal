package dev.maestro.adapters.definitions

import dev.maestro.application.port.outbound.ParseWorkflowResult
import dev.maestro.domain.definition.CallMode
import dev.maestro.domain.definition.Condition
import dev.maestro.domain.definition.Decision
import dev.maestro.domain.definition.NodeId
import dev.maestro.domain.definition.OutcomeTrigger
import dev.maestro.domain.definition.ValueSource
import dev.maestro.domain.definition.VersionOrigin
import dev.maestro.domain.definition.WorkflowDefinition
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
    private val standard = Files.readString(directory.resolve("commande-standard-v1.yaml"))
    private val delivered = Files.readString(directory.resolve("commande-livree-v1.yaml"))
    private val adapter = YamlWorkflowDefinitionsAdapter(catalogue, listOf(standard, delivered))

    private fun parsed(source: String): WorkflowDefinition = (adapter.parse(source) as ParseWorkflowResult.Parsed).definition

    private fun errorsOf(source: String) = (adapter.parse(source) as ParseWorkflowResult.Invalid).errors

    @Test
    fun `should expose the workflow files of the repository as published versions`() {
        val files = adapter.workflows()

        assertThat(files.map { it.id })
            .containsExactlyInAnyOrder(WorkflowDefinitionId("commande-standard", 1), WorkflowDefinitionId("commande-livree", 1))
        assertThat(files).allSatisfy {
            assertThat(it.isPublished).isTrue()
            assertThat(it.origin).isEqualTo(VersionOrigin.REPOSITORY_FILE)
        }
        assertThat(files.first { it.id.code == "commande-standard" }.source.text).isEqualTo(standard)
    }

    @Test
    fun `should expose the catalogue`() {
        assertThat(adapter.canonicalNodes().map { it.code.value })
            .containsExactlyInAnyOrder("student.etude-financiere", "uber.reservation-materiel", "assureur.assurance", "transporteur.livraison")
    }

    @Test
    fun `should read the student then uber workflow`() {
        val definition = parsed(standard)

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
    fun `should read JSON too`() {
        val json =
            """{"code":"mini","version":1,"order-status-on-failure":"KO","order-status-on-anomaly":"ANOMALIE",
               "nodes":[{"id":"assurance","canonical":"assureur.assurance","inputs":{"prix":"order.prix"},
                         "outcomes":[{"on-status":"assure","decision":"CONTINUE"}]}]}"""

        assertThat(parsed(json).id).isEqualTo(WorkflowDefinitionId("mini", 1))
    }

    @Test
    fun `should cap callback timeouts when asked, for demonstrations`() {
        val demo = YamlWorkflowDefinitionsAdapter(catalogue, listOf(standard), maxCallbackTimeout = Duration.ofSeconds(30))

        val study = (demo.parse(standard) as ParseWorkflowResult.Parsed).definition.node(NodeId("etude-financiere"))
        assertThat(study.canonical.callbackTimeout).isEqualTo(Duration.ofSeconds(30))
    }

    @Test
    fun `should refuse to start with an invalid or duplicated workflow file`() {
        val broken = standard.replace("canonical: uber.reservation-materiel", "canonical: uber.inconnu")

        assertThatThrownBy { YamlWorkflowDefinitionsAdapter(catalogue, listOf(broken)) }
            .hasMessageContaining("unknown canonical node 'uber.inconnu'")
        assertThatThrownBy { YamlWorkflowDefinitionsAdapter(catalogue, listOf(standard, standard)) }
            .hasMessageContaining("same code and version")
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
