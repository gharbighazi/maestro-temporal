package dev.partnersim

import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.http.MediaType
import org.springframework.web.client.RestClient

/** Imported by the application only when the simulators are enabled (demo, tests). */
@Configuration(proxyBeanMethods = false)
class SimulatorConfiguration {
    @Bean
    fun partnerSimulator(restClientBuilder: RestClient.Builder): PartnerSimulator {
        val client = restClientBuilder.build()
        return PartnerSimulator(
            callbackSender = { url, status, outputs ->
                client.post().uri(url).contentType(MediaType.APPLICATION_JSON)
                    .body(mapOf("status" to status, "outputs" to outputs))
                    .retrieve().toBodilessEntity()
            },
        )
    }

    @Bean
    fun simulatorController(simulator: PartnerSimulator) = SimulatorController(simulator)
}
