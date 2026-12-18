package com.localflow.android.common

/**
 * Typed error categories exposed by the engine and data layers.
 * Commands never throw raw exceptions to the UI; they return [EngineResult.Failure] with one of these.
 */
sealed class LocalFlowError {
    abstract val userMessage: String
    open val debugDetail: String? = null

    data class Validation(
        override val userMessage: String,
        val field: String? = null,
        override val debugDetail: String? = null,
    ) : LocalFlowError()

    data class NotFound(override val userMessage: String) : LocalFlowError() {
        override val debugDetail: String? = null
    }

    data class Conflict(override val userMessage: String) : LocalFlowError() {
        override val debugDetail: String? = null
    }

    data class PlatformUnsupported(override val userMessage: String) : LocalFlowError() {
        override val debugDetail: String? = null
    }

    data class Permission(override val userMessage: String) : LocalFlowError() {
        override val debugDetail: String? = null
    }

    data class Storage(
        override val userMessage: String,
        override val debugDetail: String? = null,
    ) : LocalFlowError()

    data class Network(
        override val userMessage: String,
        override val debugDetail: String? = null,
    ) : LocalFlowError()

    data class Probe(
        override val userMessage: String,
        override val debugDetail: String? = null,
    ) : LocalFlowError()

    data class Unexpected(
        override val userMessage: String = "An unexpected LocalFlow error occurred.",
        override val debugDetail: String? = null,
    ) : LocalFlowError()
}

/** Result type used by all engine commands. */
sealed interface EngineResult<out T> {
    data class Success<T>(val value: T) : EngineResult<T>
    data class Failure(val error: LocalFlowError) : EngineResult<Nothing>
}

fun <T> EngineResult<T>.getOrNull(): T? = (this as? EngineResult.Success)?.value
fun EngineResult<*>.errorOrNull(): LocalFlowError? = (this as? EngineResult.Failure)?.error
fun <T> EngineResult<T>.isSuccess(): Boolean = this is EngineResult.Success

inline fun <T, R> EngineResult<T>.mapValue(transform: (T) -> R): EngineResult<R> = when (this) {
    is EngineResult.Success -> EngineResult.Success(transform(value))
    is EngineResult.Failure -> this
}

inline fun <T> EngineResult<T>.onSuccess(action: (T) -> Unit): EngineResult<T> {
    if (this is EngineResult.Success) action(value)
    return this
}

inline fun <T> EngineResult<T>.onFailure(action: (LocalFlowError) -> Unit): EngineResult<T> {
    if (this is EngineResult.Failure) action(error)
    return this
}
