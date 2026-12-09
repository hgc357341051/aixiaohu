package com.aixiaohuadb.playback

enum class PlaybackPolicy {
    Auto,
    AccessibilityOnly,
    PrivilegedOnly,
}

/** 执行器在尚未向系统派发输入前失败时抛出，便于路由层区分是否允许降级。 */
class NotDispatchedException(message: String) : Exception(message)

data class PlaybackStepResult(
    val result: Result<Unit>,
    val attempted: Boolean,
)

interface StepExecutor {
    suspend fun tap(nx: Float, ny: Float): Result<Unit>
    suspend fun swipe(
        x1: Float,
        y1: Float,
        x2: Float,
        y2: Float,
        durationMs: Int,
    ): Result<Unit>
}

class PlaybackRouter(
    private val a11y: StepExecutor,
    private val privileged: StepExecutor?,
    private val policy: () -> PlaybackPolicy,
    private val privilegedAvailable: () -> Boolean,
) {
    suspend fun tap(nx: Float, ny: Float): PlaybackStepResult = route { executor ->
        executor.tap(nx, ny)
    }

    suspend fun swipe(
        x1: Float,
        y1: Float,
        x2: Float,
        y2: Float,
        durationMs: Int,
    ): PlaybackStepResult = route { executor ->
        executor.swipe(x1, y1, x2, y2, durationMs)
    }

    private suspend fun route(
        block: suspend (StepExecutor) -> Result<Unit>,
    ): PlaybackStepResult {
        val executors = orderedExecutors()
        if (executors.isEmpty()) {
            return PlaybackStepResult(
                result = Result.failure(IllegalStateException("无可用执行器")),
                attempted = false,
            )
        }
        val messages = mutableListOf<String>()
        for (executor in executors) {
            val result = block(executor)
            if (result.isSuccess) {
                return PlaybackStepResult(result, attempted = true)
            }
            val attempted = result.exceptionOrNull() !is NotDispatchedException
            messages += result.exceptionOrNull()?.message.orEmpty()
            if (attempted) {
                return PlaybackStepResult(result, attempted = true)
            }
        }
        return PlaybackStepResult(
            result = Result.failure(IllegalStateException(messages.joinToString("；"))),
            attempted = false,
        )
    }

    private fun orderedExecutors(): List<StepExecutor> = when (policy()) {
        PlaybackPolicy.AccessibilityOnly -> listOf(a11y)
        PlaybackPolicy.PrivilegedOnly ->
            if (privilegedAvailable() && privileged != null) listOf(privileged) else emptyList()
        PlaybackPolicy.Auto -> buildList {
            if (privilegedAvailable() && privileged != null) add(privileged)
            add(a11y)
        }
    }
}