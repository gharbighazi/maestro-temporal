package dev.maestro.adapters.rest

import dev.maestro.application.port.inbound.GetWorkflowInstance
import dev.maestro.application.port.inbound.ListWorkflowDefinitions
import dev.maestro.application.port.inbound.ListWorkflowInstances
import dev.maestro.application.port.inbound.ReceiveCallback
import dev.maestro.application.port.inbound.ReceiveCallbackCommand
import dev.maestro.application.port.inbound.StartWorkflow
import dev.maestro.application.port.inbound.StartWorkflowCommand
import dev.maestro.domain.definition.NodeId
import dev.maestro.domain.definition.PartnerStatus
import dev.maestro.domain.execution.WorkflowInstanceId
import dev.maestro.domain.order.AttributeName
import dev.maestro.domain.order.OrderId
import jakarta.validation.Valid
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.servlet.support.ServletUriComponentsBuilder

@RestController
@RequestMapping("/api/workflows")
class WorkflowController(
    private val listDefinitions: ListWorkflowDefinitions,
    private val startWorkflow: StartWorkflow,
) {
    @GetMapping
    fun definitions(): List<WorkflowDefinitionResponse> = listDefinitions.listDefinitions().map { it.toResponse() }

    @PostMapping("/{code}/instances")
    fun start(
        @PathVariable code: String,
        @Valid @RequestBody request: StartWorkflowRequest,
    ): ResponseEntity<StartWorkflowResponse> {
        val command =
            StartWorkflowCommand(
                workflowCode = code,
                orderId = OrderId(request.orderId),
                orderAttributes = request.attributes.mapKeys { (name, _) -> AttributeName(name) },
            )
        val id = startWorkflow.start(command)
        val location = ServletUriComponentsBuilder.fromCurrentContextPath().path("/api/instances/{id}").build(id.toString())
        return ResponseEntity.created(location).body(StartWorkflowResponse(id.toString()))
    }
}

@RestController
@RequestMapping("/api/instances")
class InstanceController(
    private val listInstances: ListWorkflowInstances,
    private val getInstance: GetWorkflowInstance,
) {
    @GetMapping
    fun instances(): List<InstanceSummaryResponse> = listInstances.listInstances().map { it.toSummary() }

    @GetMapping("/{id}")
    fun instance(
        @PathVariable id: String,
    ): InstanceDetailResponse = getInstance.getInstance(WorkflowInstanceId.parse(id)).toDetail()
}

/** Endpoint called by asynchronous partners (URL given in the X-Callback-Url header). */
@RestController
@RequestMapping("/api/callbacks")
class CallbackController(
    private val receiveCallback: ReceiveCallback,
) {
    @PostMapping("/{instanceId}/{nodeId}")
    @ResponseStatus(HttpStatus.ACCEPTED)
    fun callback(
        @PathVariable instanceId: String,
        @PathVariable nodeId: String,
        @Valid @RequestBody request: CallbackRequest,
    ) {
        receiveCallback.receive(
            ReceiveCallbackCommand(
                instanceId = WorkflowInstanceId.parse(instanceId),
                nodeId = NodeId(nodeId),
                status = PartnerStatus(request.status),
                outputs = request.outputs,
            ),
        )
    }
}
