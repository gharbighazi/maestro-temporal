package dev.maestro.adapters.temporal

/*
 * Payloads exchanged with Temporal (workflow input/output, signals, queries, activities).
 * They are serialized in the workflow history: plain data, stable names, no domain types.
 */

const val TASK_QUEUE = "maestro-orders"

data class PartnerCallRequest(
    val workflowId: String,
    val nodeId: String,
    val partner: String,
    val operation: String,
    val asynchronous: Boolean,
    val inputs: Map<String, String>,
    /** Attempt number decided by the domain (its retry policy); 0 = use Temporal's. */
    val attempt: Int = 0,
)

data class CompensationRequest(
    val workflowId: String,
    val nodeId: String,
    val partner: String,
    val operation: String,
    val inputs: Map<String, String>,
    val outputs: Map<String, String>,
    val attempt: Int = 0,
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
