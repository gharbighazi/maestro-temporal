package dev.maestro.bootstrap

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

/**
 * URLs may contain `{port}`, replaced at call time by the port the server actually listens on
 * (useful for the embedded simulators and for tests on a random port).
 */
@ConfigurationProperties("maestro")
data class MaestroProperties(
    /** Base URL partners use to call Maestro back. */
    val callbackBaseUrl: String = "http://localhost:{port}",
    val partners: Map<String, PartnerProperties> = emptyMap(),
    /** Ceiling on callback timeouts, to demonstrate 3-day deadlines in seconds. Leave empty in production. */
    val maxCallbackTimeout: Duration? = null,
    val wakeUpInterval: Duration = Duration.ofSeconds(1),
    val partnerTimeout: Duration = Duration.ofSeconds(10),
)

data class PartnerProperties(val baseUrl: String)
