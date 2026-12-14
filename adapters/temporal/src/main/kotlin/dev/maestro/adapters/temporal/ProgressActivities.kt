package dev.maestro.adapters.temporal

import dev.maestro.application.port.inbound.RecordInstanceProgress
import dev.maestro.application.port.outbound.WorkflowDefinitions
import dev.maestro.domain.definition.WorkflowDefinitionId
import io.temporal.activity.ActivityInterface
import io.temporal.activity.ActivityMethod

/** Reports the progress of an instance to the application (read model of the screens, real-time feed). */
@ActivityInterface
interface ProgressActivities {
    @ActivityMethod
    fun publish(snapshot: InstanceSnapshot)
}

class TemporalProgressActivitiesAdapter(
    private val recordProgress: RecordInstanceProgress,
    private val definitions: WorkflowDefinitions,
) : ProgressActivities {
    override fun publish(snapshot: InstanceSnapshot) {
        val id = WorkflowDefinitionId(snapshot.workflowCode, snapshot.workflowVersion)
        val definition = checkNotNull(definitions.get(id)) { "Workflow $id is not in the catalogue" }
        recordProgress.record(snapshot.toDomain(definition))
    }
}
