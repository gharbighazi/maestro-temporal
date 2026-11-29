package dev.maestro.adapters.rest

import dev.maestro.application.ApplicationException
import dev.maestro.application.InvalidWorkflowDefinition
import dev.maestro.application.UnknownNode
import dev.maestro.application.UnknownWorkflow
import dev.maestro.application.UnknownWorkflowInstance
import dev.maestro.domain.definition.UnknownWorkflowVersion
import dev.maestro.domain.definition.VersionAlreadyPublished
import dev.maestro.domain.definition.VersionNotAfterLatest
import dev.maestro.domain.definition.WorkflowVersionException
import org.springframework.http.HttpStatus
import org.springframework.http.ProblemDetail
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice
import java.net.URI

/** Translates application and domain errors into RFC 9457 problem details with a stable type. */
@RestControllerAdvice
class RestExceptionHandler {
    @ExceptionHandler(ApplicationException::class)
    fun applicationError(error: ApplicationException): ProblemDetail =
        when (error) {
            is UnknownWorkflow -> problem(HttpStatus.NOT_FOUND, "unknown-workflow", error.message)
            is UnknownWorkflowInstance -> problem(HttpStatus.NOT_FOUND, "unknown-instance", error.message)
            is UnknownNode -> problem(HttpStatus.NOT_FOUND, "unknown-node", error.message)
            is InvalidWorkflowDefinition ->
                problem(HttpStatus.UNPROCESSABLE_CONTENT, "invalid-workflow", error.message).apply { setProperty("errors", error.errors) }
        }

    @ExceptionHandler(WorkflowVersionException::class)
    fun versionError(error: WorkflowVersionException): ProblemDetail =
        when (error) {
            is UnknownWorkflowVersion -> problem(HttpStatus.NOT_FOUND, "unknown-version", error.message)
            is VersionAlreadyPublished -> problem(HttpStatus.CONFLICT, "version-already-published", error.message)
            is VersionNotAfterLatest -> problem(HttpStatus.CONFLICT, "version-not-after-latest", error.message)
        }

    /** Invalid identifiers or values rejected by the domain value objects. */
    @ExceptionHandler(IllegalArgumentException::class)
    fun invalidInput(error: IllegalArgumentException): ProblemDetail = problem(HttpStatus.BAD_REQUEST, "invalid-input", error.message)

    private fun problem(
        status: HttpStatus,
        type: String,
        detail: String?,
    ) = ProblemDetail.forStatusAndDetail(status, detail ?: status.reasonPhrase).apply {
        this.type = URI.create("https://maestro.dev/problems/$type")
    }
}
