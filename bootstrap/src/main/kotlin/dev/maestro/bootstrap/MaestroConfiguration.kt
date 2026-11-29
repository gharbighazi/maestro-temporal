package dev.maestro.bootstrap

import dev.maestro.adapters.definitions.YamlWorkflowDefinitionsAdapter
import dev.maestro.adapters.partners.HttpPartnerGatewayAdapter
import dev.maestro.adapters.persistence.JdbcWorkflowInstancesAdapter
import dev.maestro.adapters.persistence.JdbcWorkflowVersionStoreAdapter
import dev.maestro.application.port.inbound.WakeUpDueInstances
import dev.maestro.application.port.outbound.DefinitionFiles
import dev.maestro.application.port.outbound.PartnerGateway
import dev.maestro.application.port.outbound.WorkflowDefinitionParser
import dev.maestro.application.port.outbound.WorkflowDefinitions
import dev.maestro.application.port.outbound.WorkflowInstances
import dev.maestro.application.port.outbound.WorkflowVersionStore
import dev.maestro.application.usecase.DeleteWorkflowDraftUseCase
import dev.maestro.application.usecase.GetWorkflowInstanceUseCase
import dev.maestro.application.usecase.GetWorkflowVersionUseCase
import dev.maestro.application.usecase.InstanceChangeFeed
import dev.maestro.application.usecase.InstanceUpdater
import dev.maestro.application.usecase.ListCanonicalNodesUseCase
import dev.maestro.application.usecase.ListWorkflowDefinitionsUseCase
import dev.maestro.application.usecase.ListWorkflowHistoriesUseCase
import dev.maestro.application.usecase.ListWorkflowInstancesUseCase
import dev.maestro.application.usecase.PublishWorkflowVersionUseCase
import dev.maestro.application.usecase.ReceiveCallbackUseCase
import dev.maestro.application.usecase.SaveWorkflowDraftUseCase
import dev.maestro.application.usecase.StartWorkflowUseCase
import dev.maestro.application.usecase.ValidateWorkflowDefinitionUseCase
import dev.maestro.application.usecase.WakeUpDueInstancesUseCase
import dev.maestro.application.usecase.WorkflowHistories
import dev.maestro.application.usecase.WorkflowRegistry
import dev.maestro.domain.definition.PartnerCode
import dev.partnersim.SimulatorConfiguration
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Import
import org.springframework.core.env.Environment
import org.springframework.core.io.support.ResourcePatternResolver
import org.springframework.http.client.JdkClientHttpRequestFactory
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import org.springframework.web.client.RestClient
import java.net.URI
import java.net.http.HttpClient
import java.time.Clock
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/** Wires the use cases. The application module stays free of any Spring annotation. */
@Configuration(proxyBeanMethods = false)
class EngineConfiguration {
    @Bean
    fun clock(): Clock = Clock.systemUTC()

    /** Partner calls run on virtual threads: a slow partner never blocks the others. */
    @Bean(destroyMethod = "close")
    fun engineExecutor(): ExecutorService = Executors.newVirtualThreadPerTaskExecutor()

    @Bean
    fun instanceChangeFeed() = InstanceChangeFeed()

    /** The workflows the engine runs: repository files plus versions published with the editor. */
    @Bean
    fun workflowRegistry(
        files: DefinitionFiles,
        store: WorkflowVersionStore,
        parser: WorkflowDefinitionParser,
    ) = WorkflowRegistry(files, store, parser)

    @Bean
    fun workflowHistories(
        files: DefinitionFiles,
        store: WorkflowVersionStore,
    ) = WorkflowHistories(files, store)

    @Bean
    fun saveWorkflowDraft(
        parser: WorkflowDefinitionParser,
        histories: WorkflowHistories,
        store: WorkflowVersionStore,
        clock: Clock,
    ) = SaveWorkflowDraftUseCase(parser, histories, store, clock)

    @Bean
    fun publishWorkflowVersion(
        parser: WorkflowDefinitionParser,
        histories: WorkflowHistories,
        store: WorkflowVersionStore,
        clock: Clock,
    ) = PublishWorkflowVersionUseCase(parser, histories, store, clock)

    @Bean
    fun deleteWorkflowDraft(
        histories: WorkflowHistories,
        store: WorkflowVersionStore,
    ) = DeleteWorkflowDraftUseCase(histories, store)

    @Bean
    fun listWorkflowHistories(
        histories: WorkflowHistories,
        instances: WorkflowInstances,
    ) = ListWorkflowHistoriesUseCase(histories, instances)

    @Bean
    fun getWorkflowVersion(
        histories: WorkflowHistories,
        parser: WorkflowDefinitionParser,
    ) = GetWorkflowVersionUseCase(histories, parser)

    @Bean
    fun instanceUpdater(
        instances: WorkflowInstances,
        partners: PartnerGateway,
        clock: Clock,
        engineExecutor: ExecutorService,
        feed: InstanceChangeFeed,
    ) = InstanceUpdater(instances, partners, clock, engineExecutor, feed)

    @Bean
    fun startWorkflow(
        definitions: WorkflowDefinitions,
        updater: InstanceUpdater,
        clock: Clock,
    ) = StartWorkflowUseCase(definitions, updater, clock)

    @Bean
    fun receiveCallback(updater: InstanceUpdater) = ReceiveCallbackUseCase(updater)

    @Bean
    fun wakeUpDueInstances(
        instances: WorkflowInstances,
        updater: InstanceUpdater,
        clock: Clock,
    ) = WakeUpDueInstancesUseCase(instances, updater, clock)

    @Bean
    fun listWorkflowInstances(instances: WorkflowInstances) = ListWorkflowInstancesUseCase(instances)

    @Bean
    fun getWorkflowInstance(instances: WorkflowInstances) = GetWorkflowInstanceUseCase(instances)

    @Bean
    fun listWorkflowDefinitions(definitions: WorkflowDefinitions) = ListWorkflowDefinitionsUseCase(definitions)

    @Bean
    fun listCanonicalNodes(definitions: WorkflowDefinitions) = ListCanonicalNodesUseCase(definitions)

    @Bean
    fun validateWorkflowDefinition(
        parser: WorkflowDefinitionParser,
        definitions: WorkflowDefinitions,
    ) = ValidateWorkflowDefinitionUseCase(parser, definitions)
}

@Configuration(proxyBeanMethods = false)
class AdaptersConfiguration {
    /** Catalogue and workflow files of the repository, and the parser of the definition language. */
    @Bean
    fun definitionFiles(
        resources: ResourcePatternResolver,
        properties: MaestroProperties,
    ): YamlWorkflowDefinitionsAdapter {
        val catalogue = resources.getResource("classpath:workflows/catalogue.yaml").getContentAsString(Charsets.UTF_8)
        val workflows =
            resources.getResources("classpath:workflows/*.yaml")
                .filter { it.filename != "catalogue.yaml" }
                .map { it.getContentAsString(Charsets.UTF_8) }
        return YamlWorkflowDefinitionsAdapter(catalogue, workflows, properties.maxCallbackTimeout)
    }

    @Bean
    fun workflowVersionStore(jdbc: JdbcClient) = JdbcWorkflowVersionStoreAdapter(jdbc)

    @Bean
    fun workflowInstances(
        jdbc: JdbcClient,
        definitions: WorkflowDefinitions,
    ) = JdbcWorkflowInstancesAdapter(jdbc, definitions)

    @Bean
    fun partnerGateway(
        restClientBuilder: RestClient.Builder,
        properties: MaestroProperties,
        environment: Environment,
    ): HttpPartnerGatewayAdapter {
        val httpClient = HttpClient.newBuilder().connectTimeout(properties.partnerTimeout).build()
        val requestFactory = JdkClientHttpRequestFactory(httpClient).apply { setReadTimeout(properties.partnerTimeout) }
        val withPort = { url: String -> URI.create(url.replace("{port}", environment.getProperty("local.server.port", "8080"))) }
        return HttpPartnerGatewayAdapter(
            restClient = restClientBuilder.clone().requestFactory(requestFactory).build(),
            partnerBaseUrl = { code: PartnerCode ->
                val partner = properties.partners[code.value] ?: error("No base URL configured for partner $code (maestro.partners.$code)")
                withPort(partner.baseUrl)
            },
            callbackBaseUrl = { withPort(properties.callbackBaseUrl) },
        )
    }
}

/** Embedded partner simulators: for demonstrations and tests only (maestro.simulators.enabled). */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = ["maestro.simulators.enabled"], havingValue = "true")
@Import(SimulatorConfiguration::class)
class SimulatorsConfiguration

/** Drives deadlines: callback timeouts (tacit validation), retries, lost calls. */
@Component
class WakeUpScheduler(
    private val wakeUpDueInstances: WakeUpDueInstances,
) {
    @Scheduled(fixedDelayString = "\${maestro.wake-up-interval:1s}")
    fun wakeUp() {
        wakeUpDueInstances.wakeUpDueInstances()
    }
}
