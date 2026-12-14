package dev.maestro.architecture

import com.tngtech.archunit.core.domain.JavaClasses
import com.tngtech.archunit.core.importer.ClassFileImporter
import com.tngtech.archunit.core.importer.ImportOption
import com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes
import com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses
import com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.springframework.stereotype.Repository
import org.springframework.web.bind.annotation.RestController

class HexagonalArchitectureTest {
    companion object {
        private const val BASE_PACKAGE = "dev.maestro"

        private val classes: JavaClasses =
            ClassFileImporter()
                .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                .importPackages(BASE_PACKAGE)

        private val FRAMEWORKS =
            arrayOf(
                "org.springframework..",
                "jakarta.persistence..",
                "jakarta.transaction..",
                "org.hibernate..",
                "com.fasterxml.jackson..",
                "tools.jackson..",
                "io.temporal..",
            )
    }

    @Nested
    inner class `Domain is pure` {
        @Test
        fun `domain does not depend on any framework`() {
            noClasses().that().resideInAPackage("..domain..")
                .should().dependOnClassesThat().resideInAnyPackage(*FRAMEWORKS)
                .check(classes)
        }

        @Test
        fun `domain does not depend on outer layers`() {
            noClasses().that().resideInAPackage("..domain..")
                .should().dependOnClassesThat()
                .resideInAnyPackage("..application..", "..adapters..", "..bootstrap..")
                .check(classes)
        }
    }

    @Nested
    inner class `Application depends only on the domain` {
        @Test
        fun `application does not depend on adapters or bootstrap`() {
            noClasses().that().resideInAPackage("..application..")
                .should().dependOnClassesThat().resideInAnyPackage("..adapters..", "..bootstrap..")
                .check(classes)
        }

        @Test
        fun `application does not depend on any framework`() {
            noClasses().that().resideInAPackage("..application..")
                .should().dependOnClassesThat().resideInAnyPackage(*FRAMEWORKS)
                .check(classes)
        }
    }

    @Nested
    inner class Ports {
        @Test
        fun `ports are interfaces`() {
            classes().that().resideInAPackage("..application.port..")
                .and().areTopLevelClasses()
                .and().haveSimpleNameNotEndingWith("Command")
                .and().haveSimpleNameNotEndingWith("Query")
                .and().haveSimpleNameNotEndingWith("Result")
                .should().beInterfaces()
                .check(classes)
        }

        @Test
        fun `inbound ports do not depend on outbound ports`() {
            noClasses().that().resideInAPackage("..application.port.inbound..")
                .should().dependOnClassesThat().resideInAPackage("..application.port.outbound..")
                .check(classes)
        }
    }

    @Nested
    inner class Adapters {
        @Test
        fun `adapters do not depend on each other`() {
            slices().matching("$BASE_PACKAGE.adapters.(*)..")
                .should().notDependOnEachOther()
                .check(classes)
        }

        @Test
        fun `driving adapters never use outbound ports`() {
            noClasses().that().resideInAPackage("..adapters.rest..")
                .should().dependOnClassesThat().resideInAPackage("..application.port.outbound..")
                .check(classes)
        }

        @Test
        fun `adapters do not call use case implementations directly`() {
            noClasses().that().resideInAPackage("..adapters..")
                .should().dependOnClassesThat().resideInAPackage("..application.usecase..")
                .check(classes)
        }

        @Test
        fun `rest controllers live in the rest adapter`() {
            classes().that().areAnnotatedWith(RestController::class.java)
                .should().resideInAPackage("..adapters.rest..")
                .check(classes)
        }

        @Test
        fun `spring repositories live in the persistence adapter`() {
            classes().that().areAnnotatedWith(Repository::class.java)
                .should().resideInAPackage("..adapters.persistence..")
                .allowEmptyShould(true)
                .check(classes)
        }

        @Test
        fun `outbound port implementations are named Adapter`() {
            classes().that().resideInAPackage("..adapters..")
                .and().implement(com.tngtech.archunit.base.DescribedPredicate.describe("an outbound port") { it.packageName.contains("application.port.outbound") })
                .should().haveSimpleNameEndingWith("Adapter")
                .check(classes)
        }
    }

    @Test
    fun `the maestro application never depends on the partner simulators`() {
        noClasses().that().resideInAPackage("$BASE_PACKAGE..")
            .and().resideOutsideOfPackage("$BASE_PACKAGE.bootstrap..")
            .should().dependOnClassesThat().resideInAPackage("dev.partnersim..")
            .check(classes)
    }

    @Test
    fun `no cycles between top-level packages`() {
        slices().matching("$BASE_PACKAGE.(*)..")
            .should().beFreeOfCycles()
            .check(classes)
    }
}
