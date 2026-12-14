package dev.maestro.bootstrap

import org.springframework.boot.autoconfigure.SpringBootApplication
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.boot.runApplication

@SpringBootApplication(scanBasePackages = ["dev.maestro.bootstrap", "dev.maestro.adapters.rest"])
@EnableConfigurationProperties(MaestroProperties::class, TemporalProperties::class)
class MaestroApplication

fun main(args: Array<String>) {
    runApplication<MaestroApplication>(*args)
}
