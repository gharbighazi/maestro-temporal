package dev.maestro.domain.definition

import dev.maestro.domain.fixtures.Fixtures
import dev.maestro.domain.fixtures.Fixtures.CANCELLED
import dev.maestro.domain.fixtures.Fixtures.IN_ANOMALY
import dev.maestro.domain.fixtures.Fixtures.INSURANCE
import dev.maestro.domain.fixtures.Fixtures.RESERVATION
import dev.maestro.domain.fixtures.Fixtures.STUDY
import dev.maestro.domain.fixtures.Fixtures.reservationNode
import dev.maestro.domain.fixtures.Fixtures.studyNode
import dev.maestro.domain.order.AttributeName
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource as Values
import java.time.Duration

class WorkflowDefinitionTest {
    private fun definitionOf(vararg nodes: NodeDefinition) =
        WorkflowDefinition(WorkflowDefinitionId("test", 1), nodes.toList(), CANCELLED, IN_ANOMALY)

    @Test
    fun `should order nodes so that every node comes after its predecessors`() {
        val definition = definitionOf(reservationNode(), studyNode())

        assertThat(definition.nodes.map { it.id }).containsExactly(STUDY, RESERVATION)
    }

    @Test
    fun `should reject a dependency on an unknown node`() {
        assertThatThrownBy { definitionOf(reservationNode(after = setOf(NodeId("inconnu")))) }
            .hasMessageContaining("unknown node inconnu")
    }

    @Test
    fun `should reject a cycle`() {
        val study = studyNode().copy(after = setOf(RESERVATION))

        assertThatThrownBy { definitionOf(study, reservationNode()) }.hasMessageContaining("cycle")
    }

    @Test
    fun `should reject an input reading the output of a node that is not an ancestor`() {
        val parallel = Fixtures.withParallelBranches().nodes
        val insurance = parallel.first { it.id == INSURANCE }
        val readsReservation =
            insurance.copy(inputs = mapOf(ParameterName("prix") to ValueSource.parse("nodes.reservation-materiel.id")))

        assertThatThrownBy { definitionOf(studyNode(), reservationNode(), readsReservation) }
            .hasMessageContaining("not one of its ancestors")
    }

    @Test
    fun `should reject a node that does not map exactly the parameters of its canonical node`() {
        assertThatThrownBy { studyNode().copy(inputs = emptyMap()) }.hasMessageContaining("must map exactly the parameters")
    }

    @Test
    fun `should reject a timeout outcome on a synchronous node`() {
        val timeoutRule = OutcomeRule(OutcomeTrigger.TimedOut, Decision.CONTINUE)

        assertThatThrownBy { reservationNode().copy(outcomes = listOf(timeoutRule)) }.hasMessageContaining("synchronous")
    }

    @Test
    fun `should require a callback timeout for an asynchronous canonical node`() {
        assertThatThrownBy { Fixtures.student.copy(callbackTimeout = null) }.hasMessageContaining("positive callback timeout")
    }

    @Test
    fun `should parse value sources`() {
        assertThat(ValueSource.parse("order.status")).isEqualTo(ValueSource.OrderStatusValue)
        assertThat(ValueSource.parse("order.prix")).isEqualTo(ValueSource.OrderAttribute(AttributeName("prix")))
        assertThat(ValueSource.parse("nodes.reservation-materiel.reservationId"))
            .isEqualTo(ValueSource.NodeOutput(RESERVATION, "reservationId"))
    }

    @ParameterizedTest
    @Values(strings = ["prix", "nodes.x", "nodes.x.", "commande.prix"])
    fun `should reject invalid value sources`(expression: String) {
        assertThatThrownBy { ValueSource.parse(expression) }.isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `should compute an exponential backoff`() {
        val policy = RetryPolicy(maxAttempts = 3, initialBackoff = Duration.ofSeconds(10))

        assertThat(policy.backoffAfter(1)).isEqualTo(Duration.ofSeconds(10))
        assertThat(policy.backoffAfter(2)).isEqualTo(Duration.ofSeconds(20))
        assertThat(policy.allowsAnotherAttemptAfter(2)).isTrue()
        assertThat(policy.allowsAnotherAttemptAfter(3)).isFalse()
    }
}
