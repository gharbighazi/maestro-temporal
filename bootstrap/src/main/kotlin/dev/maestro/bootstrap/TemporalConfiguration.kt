package dev.maestro.bootstrap

import dev.maestro.adapters.temporal.MaestroOrderWorkflowImpl
import dev.maestro.adapters.temporal.TASK_QUEUE
import dev.maestro.adapters.temporal.TemporalOrchestrationEngineAdapter
import dev.maestro.adapters.temporal.TemporalPartnerActivitiesAdapter
import dev.maestro.adapters.temporal.TemporalProgressActivitiesAdapter
import dev.maestro.adapters.temporal.TemporalSerialization
import dev.maestro.application.port.inbound.RecordInstanceProgress
import dev.maestro.application.port.outbound.PartnerGateway
import dev.maestro.application.port.outbound.WorkflowDefinitions
import io.temporal.client.WorkflowClient
import io.temporal.client.WorkflowClientOptions
import io.temporal.serviceclient.WorkflowServiceStubs
import io.temporal.serviceclient.WorkflowServiceStubsOptions
import io.temporal.testing.TestEnvironmentOptions
import io.temporal.testing.TestWorkflowEnvironment
import io.temporal.worker.Worker
import io.temporal.worker.WorkerFactory
import io.temporal.worker.WorkerFactoryOptions
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.context.SmartLifecycle
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import java.util.concurrent.TimeUnit

enum class TemporalMode {
    /** Temporal's in-memory server inside the application: development and demonstrations, nothing to install. */
    EMBEDDED,

    /** A real Temporal server (self-hosted, `temporal server start-dev`, or Temporal Cloud). */
    SERVER,
}

@ConfigurationProperties("maestro.temporal")
data class TemporalProperties(
    val mode: TemporalMode = TemporalMode.EMBEDDED,
    /** host:port of the Temporal frontend, in SERVER mode. */
    val target: String = "localhost:7233",
    val namespace: String = "default",
    val taskQueue: String = TASK_QUEUE,
    /**
     * Workflows kept in memory by the workers (Temporal's "sticky" cache). Empty: SDK default. 0 disables
     * stickiness: each workflow task replays the history, on any worker. Only needed with servers that do
     * not hand the tasks of a vanished worker back to the others (Temporal's Java test server).
     */
    val workflowCacheSize: Int? = null,
)

/**
 * Connection to Temporal and workers of this application. The workers run the generic interpreter
 * (MaestroOrderWorkflowImpl) and the activities: partner calls and progress reporting.
 */
@Configuration(proxyBeanMethods = false)
class TemporalConfiguration {
    @Bean
    fun temporalConnection(properties: TemporalProperties): TemporalConnection = TemporalConnection.open(properties)

    @Bean
    fun workflowClient(connection: TemporalConnection): WorkflowClient = connection.client

    @Bean
    fun orchestrationEngine(
        client: WorkflowClient,
        properties: TemporalProperties,
    ) = TemporalOrchestrationEngineAdapter(client, properties.taskQueue)

    @Bean
    fun temporalWorkers(
        connection: TemporalConnection,
        properties: TemporalProperties,
        partnerGateway: PartnerGateway,
        recordProgress: RecordInstanceProgress,
        definitions: WorkflowDefinitions,
    ) = TemporalWorkers(connection, properties.taskQueue) { worker ->
        worker.registerWorkflowImplementationTypes(MaestroOrderWorkflowImpl::class.java)
        worker.registerActivitiesImplementations(
            TemporalPartnerActivitiesAdapter(partnerGateway),
            TemporalProgressActivitiesAdapter(recordProgress, definitions),
        )
    }
}

/** Either the embedded in-memory server, or a connection to a real server. */
class TemporalConnection private constructor(
    val client: WorkflowClient,
    private val embedded: TestWorkflowEnvironment?,
    private val stubs: WorkflowServiceStubs?,
) : AutoCloseable {
    private var factoryOptions: WorkerFactoryOptions = WorkerFactoryOptions.getDefaultInstance()
    private val factory: WorkerFactory? by lazy { if (embedded == null) WorkerFactory.newInstance(client, factoryOptions) else null }

    fun newWorker(taskQueue: String): Worker = embedded?.newWorker(taskQueue) ?: checkNotNull(factory).newWorker(taskQueue)

    fun startWorkers() = embedded?.start() ?: checkNotNull(factory).start()

    fun stopWorkers() {
        factory?.shutdown()
        factory?.awaitTermination(10, TimeUnit.SECONDS)
    }

    override fun close() {
        embedded?.close()
        stubs?.shutdown()
    }

    companion object {
        private val clientOptions = WorkflowClientOptions.newBuilder().setDataConverter(TemporalSerialization.dataConverter)

        fun open(properties: TemporalProperties): TemporalConnection =
            when (properties.mode) {
                TemporalMode.EMBEDDED -> {
                    val environment =
                        TestWorkflowEnvironment.newInstance(
                            TestEnvironmentOptions.newBuilder()
                                .setUseTimeskipping(false) // real time: a 3-day deadline lasts 3 days
                                .setWorkflowClientOptions(clientOptions.setNamespace(properties.namespace).build())
                                .build(),
                        )
                    TemporalConnection(environment.workflowClient, environment, null)
                }
                TemporalMode.SERVER -> {
                    val stubs = WorkflowServiceStubs.newServiceStubs(WorkflowServiceStubsOptions.newBuilder().setTarget(properties.target).build())
                    TemporalConnection(WorkflowClient.newInstance(stubs, clientOptions.setNamespace(properties.namespace).build()), null, stubs).apply {
                        properties.workflowCacheSize?.let { factoryOptions = WorkerFactoryOptions.newBuilder().setWorkflowCacheSize(it).build() }
                    }
                }
            }
    }
}

/** Starts the workers once the application is ready, stops them before the application closes. */
class TemporalWorkers(
    private val connection: TemporalConnection,
    private val taskQueue: String,
    private val register: (Worker) -> Unit,
) : SmartLifecycle {
    @Volatile
    private var running = false

    override fun start() {
        register(connection.newWorker(taskQueue))
        connection.startWorkers()
        running = true
    }

    override fun stop() {
        connection.stopWorkers()
        running = false
    }

    override fun isRunning() = running
}
