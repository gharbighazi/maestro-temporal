package dev.maestro.adapters.rest

import dev.maestro.application.ApplicationException
import dev.maestro.application.UnknownNode
import dev.maestro.application.UnknownWorkflow
import dev.maestro.application.UnknownWorkflowInstance
import org.springframework.http.HttpStatus
import org.springframework.http.ProblemDetail
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice
import java.net.URI

/** Translates application errors into RFC 9457 problem details with a stable type. */
@RestControllerAdvice
class RestExceptionHandler {
    @ExceptionHandler(ApplicationException::class)
    fun applicationError(error: ApplicationException): ProblemDetail {
        val type =
            when (error) {
                is UnknownWorkflow -> "unknown-workflow"
                is UnknownWorkflowInstance -> "unknown-instance"
                is UnknownNode -> "unknown-node"
            }
        return problem(HttpStatus.NOT_FOUND, type, error.message)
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
