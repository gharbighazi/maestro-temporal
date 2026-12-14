package dev.maestro.adapters.temporal

import io.temporal.activity.ActivityInterface
import io.temporal.activity.ActivityMethod

/** Failure types raised by the activities, used by the workflow's retry options. */
object PartnerFailures {
    /** Functional refusal (HTTP 4xx): never retried. */
    const val REJECTED = "PartnerRejected"

    /** Technical failure (timeout, 5xx, network): retried by Temporal. */
    const val UNAVAILABLE = "PartnerUnavailable"
}

/**
 * Calls to the partners. Temporal retries them according to the workflow's options; a call is
 * recorded once it completed, so a worker restart never repeats a finished call.
 */
@ActivityInterface
interface PartnerActivities {
    @ActivityMethod
    fun call(request: PartnerCallRequest): PartnerCallResult

    @ActivityMethod
    fun compensate(request: CompensationRequest): PartnerCallResult
}
