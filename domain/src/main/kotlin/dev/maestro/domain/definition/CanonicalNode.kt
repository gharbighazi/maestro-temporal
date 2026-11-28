package dev.maestro.domain.definition

import java.time.Duration

@JvmInline
value class PartnerCode(val value: String) {
    init {
        require(value.matches(IDENTIFIER)) { "Invalid partner code '$value'" }
    }

    override fun toString() = value
}

@JvmInline
value class ParameterName(val value: String) {
    init {
        require(value.isNotBlank()) { "A parameter name cannot be blank" }
    }

    override fun toString() = value
}

@JvmInline
value class CanonicalNodeCode(val value: String) {
    init {
        require(value.isNotBlank()) { "A canonical node code cannot be blank" }
    }

    override fun toString() = value
}

data class PartnerOperation(val partner: PartnerCode, val name: String) {
    init {
        require(name.matches(IDENTIFIER)) { "Invalid operation name '$name'" }
    }

    override fun toString() = "$partner.$name"
}

enum class CallMode { SYNCHRONOUS, ASYNCHRONOUS }

data class RetryPolicy(
    val maxAttempts: Int,
    val initialBackoff: Duration,
    val multiplier: Double = DEFAULT_MULTIPLIER,
) {
    init {
        require(maxAttempts >= 1) { "maxAttempts must be at least 1, was $maxAttempts" }
        require(!initialBackoff.isNegative) { "initialBackoff cannot be negative" }
        require(multiplier >= 1.0) { "multiplier must be >= 1, was $multiplier" }
    }

    fun allowsAnotherAttemptAfter(attempt: Int): Boolean = attempt < maxAttempts

    /** Exponential backoff: initialBackoff × multiplier^(attempt - 1). */
    fun backoffAfter(attempt: Int): Duration {
        val factor = Math.pow(multiplier, (attempt - 1).toDouble())
        return Duration.ofMillis((initialBackoff.toMillis() * factor).toLong())
    }

    companion object {
        private const val DEFAULT_MULTIPLIER = 2.0
        val NO_RETRY = RetryPolicy(maxAttempts = 1, initialBackoff = Duration.ZERO)
    }
}

/**
 * A reusable brick of the catalogue: one operation of one partner, described once.
 */
data class CanonicalNode(
    val code: CanonicalNodeCode,
    val operation: PartnerOperation,
    val mode: CallMode,
    val parameters: Set<ParameterName>,
    val callbackTimeout: Duration? = null,
    val retryPolicy: RetryPolicy = RetryPolicy.NO_RETRY,
    val compensation: PartnerOperation? = null,
) {
    init {
        when (mode) {
            CallMode.ASYNCHRONOUS ->
                require(callbackTimeout != null && !callbackTimeout.isNegative && !callbackTimeout.isZero) {
                    "Asynchronous node $code needs a positive callback timeout"
                }
            CallMode.SYNCHRONOUS ->
                require(callbackTimeout == null) { "Synchronous node $code cannot have a callback timeout" }
        }
    }

    val isCompensable: Boolean get() = compensation != null
}

internal val IDENTIFIER = Regex("[a-z][a-z0-9-]*")
