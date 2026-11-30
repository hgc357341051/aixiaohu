package com.aixiaohuadb.exec

/**
 * 执行优先级：内嵌 ADB（主）→ 无障碍（备）→ 只读提示（禁止注入 / Hook）。
 *
 * 顺序由调用方传入；当前默认 ADB 优先，因为 `input tap/swipe` 走系统输入子系统，
 * 游戏不会把它识别成无障碍注入。
 *
 * 降级只在「前一条链路尚未真正派发点击」时允许；
 * 一旦 result.attempted=true 仍失败，整条 action 重放会造成重复点击，必须停止降级。
 */
class ExecutorChain(private val executors: List<Executor>) : Executor {
    override val name: String = "执行链"

    override fun isAvailable(): Boolean = executors.any { it.isAvailable() }

    override suspend fun execute(action: CommandAction): ExecResult {
        // 只读提示是统一兜底，不参与降级循环：否则它既在 available 里被执行一次，
        // 又在循环末尾再执行一次，导致同一句「请手动操作」重复出现。
        val available = executors.filter { it.isAvailable() && it !== ReadOnlyExecutor }
        val messages = mutableListOf<String>()
        for (executor in available) {
            val result = executor.execute(action)
            if (result.success) return result
            messages += "${executor.name}: ${result.message}"
            if (result.attempted) {
                return readOnlyHint("已部分执行，为避免重复点击停止自动回退，请手动确认；", messages)
            }
        }
        return readOnlyHint("", messages)
    }

    /** 兜底只读提示只生成一次，附加上游失败原因但不重复自身文案。 */
    private suspend fun readOnlyHint(prefix: String, messages: List<String>): ExecResult {
        val base = ReadOnlyExecutor.execute(CommandAction(-1, "", emptyList()))
        val detail = listOf(prefix, messages.joinToString("；"), base.message)
            .filter { it.isNotBlank() }
            .joinToString("；")
        return base.copy(message = detail)
    }
}
