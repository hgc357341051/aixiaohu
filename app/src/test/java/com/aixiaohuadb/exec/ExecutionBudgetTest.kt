package com.aixiaohuadb.exec

import com.aixiaohuadb.adb.AdbInputExecutor
import com.aixiaohuadb.adb.CommandResult
import com.aixiaohuadb.adb.InputCommand
import com.aixiaohuadb.adb.InputCommandExecutor
import com.aixiaohuadb.config.BaseSize
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ExecutionBudgetTest {

    @Test
    fun `多步合法延迟按求和加slack而不再硬顶60秒`() {
        // 9 步 × 10s = 90s + 5s slack = 95s，须能跑完（验收：约 90s 宏不被 60s 杀掉）
        val steps = List(9) { ExecStep.Tap(0, 0, delayAfterMs = 10_000L) }
        assertEquals(95_000L, executionBudgetMs(steps))
    }

    @Test
    fun `24步各10000毫秒预算按求和并可覆盖上限`() {
        val steps = List(24) { ExecStep.Tap(0, 0, delayAfterMs = 10_000L) }
        // 24×10s + 5s = 245s，默认 10 分钟上限内
        assertEquals(245_000L, executionBudgetMs(steps))
        // 调用方可收紧上限（产品覆盖）
        assertEquals(60_000L, executionBudgetMs(steps, maxBudgetMs = 60_000L))
        // 也可放宽到更大值
        assertEquals(245_000L, executionBudgetMs(steps, maxBudgetMs = 1_000_000L))
    }

    @Test
    fun `空步骤与短步骤都有10秒保底`() {
        assertEquals(MIN_EXECUTION_BUDGET_MS, executionBudgetMs(emptyList()))
        assertEquals(MIN_EXECUTION_BUDGET_MS, executionBudgetMs(listOf(ExecStep.Tap(0, 0, delayAfterMs = 100L))))
    }

    @Test
    fun `逐项夹紧后求和不会溢出且受默认上限约束`() {
        val steps = List(10) { ExecStep.Tap(0, 0, delayAfterMs = Long.MAX_VALUE) }
        // 10×60s + 5s = 605s，默认 cap 600s
        assertEquals(DEFAULT_EXECUTION_BUDGET_CAP_MS, executionBudgetMs(steps))
        assertEquals(MAX_DELAY_MS, Long.MAX_VALUE.clampDelayMs())
        assertEquals(0L, (-1L).clampDelayMs())
    }

    @Test
    fun `delayAfterMs按虚拟时间真实等待`() = runTest {
        val client = object : InputCommandExecutor {
            override suspend fun execute(command: InputCommand): CommandResult =
                CommandResult(true, "ok", attempted = true)
        }
        val executor = AdbInputExecutor(
            client,
            CoordinateMapper(BaseSize(1080, 2340)),
            { 1080 to 2340 },
        )
        val action = CommandAction(
            commandId = 0,
            name = "虚拟延迟",
            steps = listOf(ExecStep.Tap(540, 1170, delayAfterMs = 5_000L)),
        )

        val execution = async { executor.execute(action) }
        runCurrent()
        assertFalse(execution.isCompleted)
        advanceTimeBy(4_999L)
        runCurrent()
        assertFalse(execution.isCompleted)
        advanceTimeBy(1L)
        runCurrent()
        assertTrue(execution.await().success)
    }
}
