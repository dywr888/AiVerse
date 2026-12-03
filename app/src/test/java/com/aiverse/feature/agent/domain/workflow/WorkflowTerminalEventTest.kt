package com.aiverse.feature.agent.domain.workflow

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkflowTerminalEventTest {

    @Test
    fun terminalEvents_error_returnsOnlyFailedWithReasonPreserved() {
        val events = terminalEvents("网络中断", "refusal")

        assertEquals(1, events.size)
        val failed = events.single() as AgentEvent.Failed
        assertEquals("网络中断", failed.error)
        assertEquals("refusal", failed.reasonCode)
        assertTrue(events.none { it is AgentEvent.Completed })
    }

    @Test
    fun terminalEvents_noError_returnsOnlyCompletedSingleton() {
        val events = terminalEvents(null, null)

        assertEquals(1, events.size)
        assertTrue(events.single() === AgentEvent.Completed)
    }

    @Test
    fun terminalEvents_errorWithoutCode_stillReturnsOnlyFailed() {
        val events = terminalEvents("未知错误", null)

        assertEquals(1, events.size)
        val failed = events.single() as AgentEvent.Failed
        assertEquals("未知错误", failed.error)
        assertNull(failed.reasonCode)
        assertTrue(events.none { it is AgentEvent.Completed })
    }

    @Test
    fun terminalEvents_alwaysExactlyOneTerminalEvent() {
        val inputs = listOf(
            null to null,
            null to "ignoredCode",
            "err" to null,
            "err" to "code",
            "" to "",
            "多行\n错误" to "model_context_window_exceeded"
        )

        for ((error, code) in inputs) {
            val events = terminalEvents(error, code)
            val terminalCount = events.count { it is AgentEvent.Failed || it is AgentEvent.Completed }
            assertEquals("输入 error=$error code=$code 应恰好一个终态事件", 1, terminalCount)
        }
    }
}
