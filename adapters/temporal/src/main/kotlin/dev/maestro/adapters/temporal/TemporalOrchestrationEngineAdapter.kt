package dev.maestro.adapters.temporal

import dev.maestro.application.port.outbound.OrchestrationEngine
import dev.maestro.domain.definition.NodeId
import dev.maestro.domain.definition.PartnerStatus
import dev.maestro.domain.execution.WorkflowInstance
import dev.maestro.domain.execution.WorkflowInstanceId
import io.temporal.api.enums.v1.WorkflowIdReusePolicy
import io.temporal.client.WorkflowClient
import io.temporal.client.WorkflowNotFoundException
import io.temporal.client.WorkflowOptions

/** One Temporal workflow per instance; its workflow id is the instance id (also used in callback URLs). */
class TemporalOrchestrationEngineAdapter(
    private val client: WorkflowClient,
    private val taskQueue: String = TASK_QUEUE,
) : OrchestrationEngine {
    override fun start(instance: WorkflowInstance) {
        val workflow =
            client.newWorkflowStub(
                MaestroOrderWorkflow::class.java,
                WorkflowOptions.newBuilder()
                    .setTaskQueue(taskQueue)
                    .setWorkflowId(instance.id.toString())
                    .setWorkflowIdReusePolicy(WorkflowIdReusePolicy.WORKFLOW_ID_REUSE_POLICY_REJECT_DUPLICATE)
                    .build(),
            )
        WorkflowClient.start(
            workflow::run,
            OrderWorkflowInput(instance.id.toString(), instance.definition.toSnapshot(), instance.order.toSnapshot()),
        )
    }

    override fun deliverCallback(
        instanceId: WorkflowInstanceId,
        nodeId: NodeId,
        status: PartnerStatus,
        outputs: Map<String, String>,
    ): Boolean =
        try {
            client.newWorkflowStub(MaestroOrderWorkflow::class.java, instanceId.toString())
                .partnerCallback(PartnerCallback(nodeId.value, status.value, outputs))
            true
        } catch (e: WorkflowNotFoundException) {
            // Finished (or unknown) execution: the callback arrived too late.
            false
        }
}
