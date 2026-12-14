package dev.maestro.adapters.temporal

import com.fasterxml.jackson.module.kotlin.KotlinModule
import io.temporal.common.converter.DataConverter
import io.temporal.common.converter.DefaultDataConverter
import io.temporal.common.converter.JacksonJsonPayloadConverter

/**
 * Jackson 2 with the Kotlin module: data classes with default values in workflow payloads.
 *
 * Temporal's own `KotlinObjectMapperFactory` (temporal-kotlin 1.42) is compiled against an older
 * jackson-module-kotlin and fails with the 2.21 line imposed by Spring Boot 4 (NoSuchMethodError on
 * the KotlinModule constructor): the mapper is therefore built here from Temporal's default one.
 */
object TemporalSerialization {
    val dataConverter: DataConverter =
        DefaultDataConverter.newDefaultInstance()
            .withPayloadConverterOverrides(
                JacksonJsonPayloadConverter(
                    JacksonJsonPayloadConverter.newDefaultObjectMapper().registerModule(KotlinModule.Builder().build()),
                ),
            )
}
