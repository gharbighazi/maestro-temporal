package dev.maestro.application.fakes

import dev.maestro.application.port.outbound.DefinitionFiles
import dev.maestro.application.port.outbound.ParseWorkflowResult
import dev.maestro.application.port.outbound.OrchestrationEngine
import dev.maestro.application.port.outbound.WorkflowDefinitionParser
import dev.maestro.application.port.outbound.WorkflowVersionStore
import dev.maestro.application.port.outbound.WorkflowDefinitions
import dev.maestro.application.port.outbound.WorkflowInstances
import dev.maestro.domain.definition.NodeId
import dev.maestro.domain.definition.PartnerStatus
import dev.maestro.domain.definition.WorkflowDefinition
import dev.maestro.domain.definition.WorkflowDefinitionId
import dev.maestro.domain.definition.WorkflowVersion
import dev.maestro.domain.execution.WorkflowInstance
import dev.maestro.domain.execution.WorkflowInstanceId
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

class InMemoryWorkflowInstances : WorkflowInstances {
    private val store = linkedMapOf<WorkflowInstanceId, WorkflowInstance>()

    override fun saveProgress(instance: WorkflowInstance) {
        store[instance.id] = instance
    }

    override fun findById(id: WorkflowInstanceId) = store[id]

    override fun findAll() = store.values.toList()

    override fun countByDefinition() = store.values.groupingBy { it.definition.id }.eachCount()

}

class InMemoryWorkflowDefinitions(vararg definitions: WorkflowDefinition) : WorkflowDefinitions {
    private val all = definitions.toList()

    override fun catalogue() = all.flatMap { d -> d.nodes.map { it.canonical } }.distinct()

    override fun latest(code: String) = all.filter { it.id.code == code }.maxByOrNull { it.id.version }

    override fun get(id: WorkflowDefinitionId) = all.firstOrNull { it.id == id }

    override fun allLatest() = all.groupBy { it.id.code }.values.map { versions -> versions.maxBy { it.id.version } }
}

/** Engine that records what it is asked; [finished] simulates executions already completed. */
class FakeOrchestrationEngine : OrchestrationEngine {
    val started = mutableListOf<WorkflowInstance>()
    val callbacks = mutableListOf<Triple<WorkflowInstanceId, NodeId, PartnerStatus>>()
    val finished = mutableSetOf<WorkflowInstanceId>()

    override fun start(instance: WorkflowInstance) {
        started += instance
    }

    override fun deliverCallback(
        instanceId: WorkflowInstanceId,
        nodeId: NodeId,
        status: PartnerStatus,
        outputs: Map<String, String>,
    ): Boolean {
        if (instanceId in finished) return false
        callbacks += Triple(instanceId, nodeId, status)
        return true
    }
}

class MutableClock(private var now: Instant) : Clock() {
    fun advanceBy(duration: Duration) {
        now += duration
    }

    override fun instant(): Instant = now

    override fun getZone(): ZoneId = ZoneOffset.UTC

    override fun withZone(zone: ZoneId?): Clock = this
}

class InMemoryWorkflowVersionStore : WorkflowVersionStore {
    private val versions = linkedMapOf<WorkflowDefinitionId, WorkflowVersion>()

    override fun findByCode(code: String) = versions.values.filter { it.id.code == code }

    override fun findAll() = versions.values.toList()

    override fun save(version: WorkflowVersion) {
        versions[version.id] = version
    }

    override fun delete(id: WorkflowDefinitionId) {
        versions.remove(id)
    }
}

class FakeDefinitionFiles(private val workflows: List<WorkflowVersion>) : DefinitionFiles {
    override fun canonicalNodes() = emptyList<dev.maestro.domain.definition.CanonicalNode>()

    override fun workflows() = workflows
}

/** Parser knowing a fixed set of sources; any other text is invalid. */
class MapParser(private val known: Map<String, WorkflowDefinition>) : WorkflowDefinitionParser {
    override fun parse(source: String) =
        known[source]?.let { ParseWorkflowResult.Parsed(it) } ?: ParseWorkflowResult.Invalid(listOf("line 1: cannot parse '$source'"))
}
