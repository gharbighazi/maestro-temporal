package dev.maestro.adapters.temporal

/*
 * Payloads exchanged with Temporal (workflow input/output, signals, queries, activities).
 * They are serialized in the workflow history: plain data, stable names, no domain types.
 */

const val TASK_QUEUE = "maestro-orders"

data class OrderInput(
    val orderId: String,
    val attributes: Map<String, String>,
    /** ISO-8601 duration. 3 days in production; shortened for demonstrations. */
    val studyCallbackTimeout: String = "P3D",
)

data class PartnerCallRequest(
    val workflowId: String,
    val nodeId: String,
    val partner: String,
    val operation: String,
    val asynchronous: Boolean,
    val inputs: Map<String, String>,
)

data class CompensationRequest(
    val workflowId: String,
    val nodeId: String,
    val partner: String,
    val operation: String,
    val inputs: Map<String, String>,
    val outputs: Map<String, String>,
)

/** [acknowledged]: an asynchronous partner accepted the request, its result will come by callback. */
data class PartnerCallResult(
    val status: String? = null,
    val acknowledged: Boolean = false,
    val outputs: Map<String, String> = emptyMap(),
)

/** Result sent by an asynchronous partner, delivered to the workflow as a signal. */
data class PartnerCallback(
    val nodeId: String,
    val status: String,
    val outputs: Map<String, String> = emptyMap(),
)

/** State codes are the ones of the progress screen (NOT_STARTED, CALLING, AWAITING_CALLBACK, SUCCEEDED…). */
data class NodeProgress(
    val id: String,
    val state: String = "NOT_STARTED",
    /** Deadline of a callback, or date of success (ISO-8601). */
    val at: String? = null,
    val tacit: Boolean = false,
    val inputs: Map<String, String> = emptyMap(),
    val outputs: Map<String, String> = emptyMap(),
    val lastError: String? = null,
)

data class JournalLine(
    val at: String,
    val kind: String,
    val node: String? = null,
    val detail: String = "",
)

/** Instance status codes: RUNNING, COMPLETED, STOPPED, FAILED, IN_ANOMALY. */
data class WorkflowProgress(
    val status: String,
    val orderStatus: String,
    val nodes: List<NodeProgress>,
    val journal: List<JournalLine>,
)
