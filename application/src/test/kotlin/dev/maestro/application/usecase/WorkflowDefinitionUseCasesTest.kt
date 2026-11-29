package dev.maestro.application.usecase

import dev.maestro.application.fakes.InMemoryWorkflowDefinitions
import dev.maestro.application.port.inbound.WorkflowValidationResult
import dev.maestro.application.port.outbound.ParseWorkflowResult
import dev.maestro.domain.definition.WorkflowDefinition
import dev.maestro.domain.definition.WorkflowDefinitionId
import dev.maestro.domain.fixtures.Fixtures
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class WorkflowDefinitionUseCasesTest {
    private val deployed = Fixtures.studentThenUber()
    private val definitions = InMemoryWorkflowDefinitions(deployed)

    private fun withVersion(version: Int) =
        WorkflowDefinition(WorkflowDefinitionId("commande-standard", version), deployed.nodes, deployed.orderStatusOnFailure, deployed.orderStatusOnAnomaly)

    private fun validatorReturning(result: ParseWorkflowResult) = ValidateWorkflowDefinitionUseCase({ result }, definitions)

    @Test
    fun `should list the canonical nodes of the catalogue, sorted by code`() {
        val nodes = ListCanonicalNodesUseCase(definitions).listCanonicalNodes()

        assertThat(nodes.map { it.code.value }).containsExactly("student.etude-financiere", "uber.reservation-materiel")
    }

    @Test
    fun `should accept a new version without warning`() {
        val v2 = withVersion(2)

        val result = validatorReturning(ParseWorkflowResult.Parsed(v2)).validate("...")

        assertThat(result).isEqualTo(WorkflowValidationResult.Valid(v2, emptyList()))
    }

    @Test
    fun `should warn when the version already exists`() {
        val result = validatorReturning(ParseWorkflowResult.Parsed(withVersion(1))).validate("...") as WorkflowValidationResult.Valid

        assertThat(result.warnings).containsExactly("Version 1 of commande-standard already exists: use a new version number")
    }

    @Test
    fun `should return the errors of the parser`() {
        val result = validatorReturning(ParseWorkflowResult.Invalid(listOf("line 3: unknown canonical node"))).validate("...")

        assertThat(result).isEqualTo(WorkflowValidationResult.Invalid(listOf("line 3: unknown canonical node")))
    }
}
