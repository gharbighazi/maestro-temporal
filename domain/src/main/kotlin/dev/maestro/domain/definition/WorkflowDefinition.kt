package dev.maestro.domain.definition

import dev.maestro.domain.order.OrderStatus

data class WorkflowDefinitionId(val code: String, val version: Int) {
    init {
        require(code.matches(IDENTIFIER)) { "Invalid workflow code '$code'" }
        require(version >= 1) { "A workflow version starts at 1, was $version" }
    }

    override fun toString() = "$code v$version"
}

/**
 * A workflow: a directed acyclic graph of nodes. An edge A → B means "B starts once A has succeeded";
 * nodes without dependency between them run in parallel.
 */
class WorkflowDefinition(
    val id: WorkflowDefinitionId,
    nodes: List<NodeDefinition>,
    val orderStatusOnFailure: OrderStatus,
    val orderStatusOnAnomaly: OrderStatus,
) {
    /** Nodes in a topological order: every node comes after all its predecessors. */
    val nodes: List<NodeDefinition>

    private val byId: Map<NodeId, NodeDefinition>

    init {
        require(nodes.isNotEmpty()) { "Workflow $id has no node" }
        byId = nodes.associateBy { it.id }
        require(byId.size == nodes.size) { "Workflow $id has duplicated node ids" }
        nodes.forEach { node ->
            node.after.forEach { predecessor ->
                require(predecessor in byId) { "Node ${node.id} depends on unknown node $predecessor" }
            }
        }
        this.nodes = topologicalOrder(nodes)
        this.nodes.forEach { node ->
            val ancestors = ancestorsOf(node.id)
            node.referencedNodes.forEach { referenced ->
                require(referenced in ancestors) {
                    "Node ${node.id} reads an output of $referenced, which is not one of its ancestors"
                }
            }
        }
    }

    fun node(id: NodeId): NodeDefinition = byId[id] ?: throw IllegalArgumentException("Unknown node $id in workflow ${this.id}")

    fun contains(id: NodeId): Boolean = id in byId

    fun ancestorsOf(id: NodeId): Set<NodeId> {
        val direct = node(id).after
        return direct + direct.flatMap { ancestorsOf(it) }
    }

    private fun topologicalOrder(nodes: List<NodeDefinition>): List<NodeDefinition> {
        val ordered = mutableListOf<NodeDefinition>()
        val placed = mutableSetOf<NodeId>()
        var remaining = nodes
        while (remaining.isNotEmpty()) {
            val ready = remaining.filter { placed.containsAll(it.after) }
            require(ready.isNotEmpty()) { "Workflow $id contains a cycle between ${remaining.map { it.id }}" }
            ordered += ready
            placed += ready.map { it.id }
            remaining = remaining - ready.toSet()
        }
        return ordered
    }

    override fun toString() = "WorkflowDefinition($id)"
}
