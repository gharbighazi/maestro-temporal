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
