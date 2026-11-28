package dev.maestro.domain.definition

import dev.maestro.domain.order.AttributeName
import dev.maestro.domain.order.OrderStatus

@JvmInline
value class NodeId(val value: String) {
    init {
        require(value.matches(IDENTIFIER)) { "Invalid node id '$value' (expected lowercase, digits and dashes)" }
    }

    override fun toString() = value
}

/** Where a node input (or a condition) takes its value from. */
sealed interface ValueSource {
    data object OrderStatusValue : ValueSource {
        override fun toString() = "order.status"
    }

    data class OrderAttribute(val name: AttributeName) : ValueSource {
        override fun toString() = "order.$name"
    }

    data class NodeOutput(val node: NodeId, val output: String) : ValueSource {
        override fun toString() = "nodes.$node.$output"
    }

    companion object {
        private const val ORDER_PREFIX = "order."
        private const val NODES_PREFIX = "nodes."

        /** Parses `order.status`, `order.<attribute>` or `nodes.<node>.<output>`. */
        fun parse(expression: String): ValueSource {
            val trimmed = expression.trim()
            return when {
                trimmed == "order.status" -> OrderStatusValue
                trimmed.startsWith(ORDER_PREFIX) -> OrderAttribute(AttributeName(trimmed.removePrefix(ORDER_PREFIX)))
                trimmed.startsWith(NODES_PREFIX) -> {
                    val parts = trimmed.removePrefix(NODES_PREFIX).split('.', limit = 2)
                    require(parts.size == 2 && parts[1].isNotBlank()) { "Invalid node output reference '$expression'" }
                    NodeOutput(NodeId(parts[0]), parts[1])
                }
                else -> throw IllegalArgumentException(
                    "Invalid value source '$expression' (expected order.status, order.<attribute> or nodes.<node>.<output>)",
                )
            }
        }
    }
}

data class Condition(val source: ValueSource, val expected: String)

@JvmInline
value class PartnerStatus(val value: String) {
    override fun toString() = value
}

sealed interface OutcomeTrigger {
    data class StatusReceived(val status: PartnerStatus) : OutcomeTrigger {
        override fun toString() = "status '$status'"
    }

    data object TimedOut : OutcomeTrigger {
        override fun toString() = "timeout"
    }
}

enum class Decision {
    /** The node succeeded, the workflow goes on. */
    CONTINUE,

    /** The node succeeded but the workflow stops here, without compensation (e.g. legal refusal). */
    STOP,

    /** The node failed: already succeeded nodes are compensated. */
    FAIL,
}

data class OutcomeRule(
    val trigger: OutcomeTrigger,
    val decision: Decision,
    val orderStatus: OrderStatus? = null,
)

/**
 * The use of a canonical node inside a given workflow.
 */
data class NodeDefinition(
    val id: NodeId,
    val canonical: CanonicalNode,
    val after: Set<NodeId> = emptySet(),
    val condition: Condition? = null,
    val inputs: Map<ParameterName, ValueSource>,
    val outcomes: List<OutcomeRule>,
    val orderStatusOnStart: OrderStatus? = null,
) {
    init {
        require(id !in after) { "Node $id cannot depend on itself" }
        require(inputs.keys == canonical.parameters) {
            "Node $id must map exactly the parameters ${canonical.parameters} of ${canonical.code}, got ${inputs.keys}"
        }
        require(outcomes.map { it.trigger }.toSet().size == outcomes.size) { "Node $id has duplicated outcome triggers" }
        require(canonical.mode == CallMode.ASYNCHRONOUS || outcomes.none { it.trigger == OutcomeTrigger.TimedOut }) {
            "Node $id is synchronous and cannot have a timeout outcome"
        }
    }

    fun outcomeFor(trigger: OutcomeTrigger): OutcomeRule? = outcomes.firstOrNull { it.trigger == trigger }

    val referencedNodes: Set<NodeId>
        get() =
            (inputs.values + listOfNotNull(condition?.source))
                .filterIsInstance<ValueSource.NodeOutput>()
                .map { it.node }
                .toSet()
}
