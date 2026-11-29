package dev.maestro.adapters.definitions

import dev.maestro.application.port.outbound.ParseWorkflowResult
import dev.maestro.application.port.outbound.WorkflowDefinitionParser
import dev.maestro.application.port.outbound.WorkflowDefinitions
import dev.maestro.domain.definition.CallMode
import dev.maestro.domain.definition.CanonicalNode
import dev.maestro.domain.definition.CanonicalNodeCode
import dev.maestro.domain.definition.Condition
import dev.maestro.domain.definition.Decision
import dev.maestro.domain.definition.NodeDefinition
import dev.maestro.domain.definition.NodeId
import dev.maestro.domain.definition.OutcomeRule
import dev.maestro.domain.definition.OutcomeTrigger
import dev.maestro.domain.definition.ParameterName
import dev.maestro.domain.definition.PartnerCode
import dev.maestro.domain.definition.PartnerOperation
import dev.maestro.domain.definition.PartnerStatus
import dev.maestro.domain.definition.RetryPolicy
import dev.maestro.domain.definition.ValueSource
import dev.maestro.domain.definition.WorkflowDefinition
import dev.maestro.domain.definition.WorkflowDefinitionId
import dev.maestro.domain.order.OrderStatus
import tools.jackson.core.JacksonException
import tools.jackson.databind.PropertyNamingStrategies
import tools.jackson.dataformat.yaml.YAMLMapper
import tools.jackson.module.kotlin.KotlinModule
import tools.jackson.module.kotlin.readValue
import java.time.Duration

/**
 * Workflow definitions written in YAML by developers (Q-12): one catalogue of canonical nodes,
 * and one file per workflow version. Every version stays available, so that a running instance
 * keeps the version it started with.
 *
 * @param maxCallbackTimeout optional ceiling applied to callback timeouts, to demonstrate a
 *   3-day deadline in a few seconds. Never set it in production.
 */
class YamlWorkflowDefinitionsAdapter(
    catalogueYaml: String,
    workflowYamls: List<String>,
    maxCallbackTimeout: Duration? = null,
) : WorkflowDefinitions, WorkflowDefinitionParser {
    private val catalogue: Map<CanonicalNodeCode, CanonicalNode> = parseCatalogue(catalogueYaml, maxCallbackTimeout)
    private val definitions: Map<WorkflowDefinitionId, WorkflowDefinition>

    init {
        definitions =
            workflowYamls
                .map { parseWorkflow(it, catalogue) }
                .associateBy { it.id }
        require(definitions.size == workflowYamls.size) { "Two workflow files declare the same code and version" }
    }

    override fun latest(code: String): WorkflowDefinition? =
        definitions.values.filter { it.id.code == code }.maxByOrNull { it.id.version }

    override fun get(id: WorkflowDefinitionId): WorkflowDefinition? = definitions[id]

    override fun allLatest(): List<WorkflowDefinition> = definitions.keys.map { it.code }.distinct().mapNotNull(::latest)

    override fun catalogue(): List<CanonicalNode> = catalogue.values.toList()

    /** Same parsing and checks as the workflows of the catalogue: what passes here can be deployed as is. */
    override fun parse(source: String): ParseWorkflowResult {
        if (source.isBlank()) return ParseWorkflowResult.Invalid(listOf("The workflow is empty"))
        return try {
            ParseWorkflowResult.Parsed(parseWorkflow(source, catalogue))
        } catch (e: JacksonException) {
            ParseWorkflowResult.Invalid(listOf(describe(e)))
        } catch (e: IllegalArgumentException) {
            ParseWorkflowResult.Invalid(listOf(e.message ?: "Invalid workflow"))
        }
    }

    private fun describe(e: JacksonException): String {
        val path =
            e.path.joinToString("") { reference ->
                reference.propertyName?.let { ".$it" } ?: "[${reference.index}]"
            }.removePrefix(".")
        val line = e.location?.lineNr?.takeIf { it > 0 }
        val where = listOfNotNull(line?.let { "line $it" }, path.takeIf { it.isNotEmpty() }?.let { "at $it" }).joinToString(", ")
        val message = e.originalMessage.substringBefore("\n").substringBefore(" (for ")
        return if (where.isEmpty()) message else "$where: $message"
    }

    private companion object {
        val yaml: YAMLMapper =
            YAMLMapper.builder()
                .addModule(KotlinModule.Builder().build())
                .propertyNamingStrategy(PropertyNamingStrategies.KEBAB_CASE)
                .build()

        fun parseCatalogue(
            content: String,
            maxCallbackTimeout: Duration?,
        ): Map<CanonicalNodeCode, CanonicalNode> =
            yaml.readValue<CatalogueYaml>(content).canonicalNodes.map { (code, node) ->
                val operation = PartnerOperation(PartnerCode(node.partner), node.operation)
                val timeout = node.callbackTimeout?.let(Duration::parse)
                CanonicalNode(
                    code = CanonicalNodeCode(code),
                    operation = operation,
                    mode = node.mode,
                    parameters = node.parameters.map(::ParameterName).toSet(),
                    callbackTimeout = timeout?.let { capped(it, maxCallbackTimeout) },
                    retryPolicy =
                        node.retry?.let {
                            RetryPolicy(it.maxAttempts, Duration.parse(it.initialBackoff), it.multiplier)
                        } ?: RetryPolicy.NO_RETRY,
                    compensation = node.compensation?.let { PartnerOperation(operation.partner, it) },
                )
            }.associateBy { it.code }

        fun capped(
            timeout: Duration,
            max: Duration?,
        ) = if (max != null && timeout > max) max else timeout

        fun parseWorkflow(
            content: String,
            catalogue: Map<CanonicalNodeCode, CanonicalNode>,
        ): WorkflowDefinition {
            val workflow = yaml.readValue<WorkflowYaml>(content)
            val id = WorkflowDefinitionId(workflow.code, workflow.version)
            return WorkflowDefinition(
                id = id,
                nodes = workflow.nodes.map { it.toDomain(id, catalogue) },
                orderStatusOnFailure = OrderStatus(workflow.orderStatusOnFailure),
                orderStatusOnAnomaly = OrderStatus(workflow.orderStatusOnAnomaly),
            )
        }

        fun NodeYaml.toDomain(
            workflow: WorkflowDefinitionId,
            catalogue: Map<CanonicalNodeCode, CanonicalNode>,
        ) = NodeDefinition(
            id = NodeId(id),
            canonical =
                catalogue[CanonicalNodeCode(canonical)]
                    ?: throw IllegalArgumentException("Workflow $workflow, node $id: unknown canonical node '$canonical'"),
            after = after.map(::NodeId).toSet(),
            condition = condition?.let { Condition(ValueSource.parse(it.value), it.equals) },
            inputs = inputs.map { (name, source) -> ParameterName(name) to ValueSource.parse(source) }.toMap(),
            outcomes = outcomes.map { it.toDomain(workflow, id) },
            orderStatusOnStart = orderStatusOnStart?.let(::OrderStatus),
        )

        fun OutcomeYaml.toDomain(
            workflow: WorkflowDefinitionId,
            node: String,
        ): OutcomeRule {
            require((onStatus != null) xor onTimeout) {
                "Workflow $workflow, node $node: an outcome needs either on-status or on-timeout"
            }
            val trigger = onStatus?.let { OutcomeTrigger.StatusReceived(PartnerStatus(it)) } ?: OutcomeTrigger.TimedOut
            return OutcomeRule(trigger, decision, orderStatus?.let(::OrderStatus))
        }
    }
}

private data class CatalogueYaml(val canonicalNodes: Map<String, CanonicalNodeYaml>)

private data class CanonicalNodeYaml(
    val partner: String,
    val operation: String,
    val mode: CallMode,
    val parameters: List<String> = emptyList(),
    val callbackTimeout: String? = null,
    val retry: RetryYaml? = null,
    val compensation: String? = null,
)

private data class RetryYaml(val maxAttempts: Int, val initialBackoff: String, val multiplier: Double = 2.0)

private data class WorkflowYaml(
    val code: String,
    val version: Int,
    val orderStatusOnFailure: String,
    val orderStatusOnAnomaly: String,
    val nodes: List<NodeYaml>,
)

private data class NodeYaml(
    val id: String,
    val canonical: String,
    val after: List<String> = emptyList(),
    val condition: ConditionYaml? = null,
    val inputs: Map<String, String> = emptyMap(),
    val outcomes: List<OutcomeYaml> = emptyList(),
    val orderStatusOnStart: String? = null,
)

private data class ConditionYaml(val value: String, val equals: String)

private data class OutcomeYaml(
    val onStatus: String? = null,
    val onTimeout: Boolean = false,
    val decision: Decision,
    val orderStatus: String? = null,
)
