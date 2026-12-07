package com.aiverse.feature.agent.domain.subagent

import com.aiverse.feature.settings.data.repository.GeneralSettingsRepository
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 活跃子代理集合的维护语义：并发槽位靠它计数，只要有一条路径忘了交回槽位，
 * 用户就会在没有任何子代理运行时被告知「已达上限」，直到进程重启。
 */
class SubAgentEventBusTest {

    /** 构造一个并发上限为 [limit] 的事件总线（上限来自偏好设置流，默认 20）。 */
    private fun makeBus(limit: Int = GeneralSettingsRepository.DEFAULT_MAX_SUBAGENT_RUNNING): SubAgentEventBus {
        val repository = mockk<GeneralSettingsRepository> {
            every { maxSubagentRunningFlow } returns flowOf(limit)
        }
        val bus = SubAgentEventBus(repository)
        // 上限是构造后在 IO 线程上 collect 偏好设置流写入的，构造返回时可能还是默认值 20；
        // 用小上限的用例（2 / 6）必须等它落地，否则会拿默认值跑出错误结论。
        val deadline = System.nanoTime() + 5_000_000_000L
        while (bus.maxRunning != limit && System.nanoTime() < deadline) Thread.sleep(5)
        assertEquals("并发上限应取偏好设置流下发的值", limit, bus.maxRunning)
        return bus
    }

    /** 测试里统一的父会话 id；并发名额按它计算。 */
    private val parent = "parent"

    private fun spawn(bus: SubAgentEventBus, id: String, owner: String = parent) = bus.emit(
        SubAgentEvent(subSessionId = id, parentSessionId = owner, type = SubAgentEventType.SPAWNED)
    )

    @Test
    fun spawn_marksActive() {
        val bus = makeBus()
        spawn(bus, "sub-1")

        assertEquals(setOf("sub-1"), bus.activeSubSessionIds.value)
        assertEquals(1, bus.activeCountFor(parent))
        assertFalse(bus.isFull(parent))
    }

    @Test
    fun terminalEvents_freeSlot() {
        listOf(
            SubAgentEventType.COMPLETED,
            SubAgentEventType.FAILED,
            SubAgentEventType.STOPPED
        ).forEach { type ->
            val bus = makeBus()
            spawn(bus, "sub-1")
            bus.emit(SubAgentEvent(subSessionId = "sub-1", parentSessionId = "parent", type = type))

            assertEquals("$type 应交回槽位", emptySet<String>(), bus.activeSubSessionIds.value)
        }
    }

    @Test
    fun isFull_atMaxRunning() {
        val bus = makeBus()
        val limit = bus.maxRunning
        repeat(limit) { spawn(bus, "sub-$it") }

        assertTrue(bus.isFull(parent))

        bus.emit(SubAgentEvent(subSessionId = "sub-0", parentSessionId = "parent", type = SubAgentEventType.COMPLETED))
        assertFalse("腾出一个后应能再派发", bus.isFull(parent))
    }

    /** 用户手动停止走 release：必须真的交回槽位，否则上限被永久占用。 */
    @Test
    fun release_freesSlotAndReportsWhetherItWasActive() {
        val bus = makeBus()
        spawn(bus, "sub-1")

        assertTrue(bus.release("sub-1"))
        assertEquals(emptySet<String>(), bus.activeSubSessionIds.value)
    }

    /**
     * 幂等且如实回报：TaskTool 的 stop 已经 emit 过 STOPPED 时，ViewModel 随后的 release
     * 必须返回 false，否则会给父代理重复投递一条「已被终止」通知。
     */
    @Test
    fun release_isIdempotentForUnknownId() {
        val bus = makeBus()
        spawn(bus, "sub-1")
        bus.release("sub-1")

        assertFalse(bus.release("sub-1"))
        assertFalse(bus.release("never-existed"))
    }

    @Test
    fun release_doesNotTouchOtherSubAgents() {
        val bus = makeBus()
        spawn(bus, "sub-1")
        spawn(bus, "sub-2")

        bus.release("sub-1")

        assertEquals(setOf("sub-2"), bus.activeSubSessionIds.value)
    }

    // ── 预留槽位：task(create) 的「检查+占位」必须原子，否则同一批并行工具会超额创建 ──

    @Test
    fun reserve_countsAgainstLimitUntilSpawned() {
        val bus = makeBus()
        val limit = bus.maxRunning
        val firstBatch = limit - 2
        assertTrue(bus.tryReserveSlots(parent, firstBatch))

        // 预留未落地时 active 集合还是空，但计数必须把预留算进去，否则并行的创建会双双通过检查
        assertEquals(0, bus.activeSubSessionIds.value.size)
        assertEquals(firstBatch, bus.activeCountFor(parent))
        assertFalse("再要 3 个就超出上限，应拒绝", bus.tryReserveSlots(parent, 3))
        assertTrue("恰好补满上限应允许", bus.tryReserveSlots(parent, limit - firstBatch))
    }

    @Test
    fun spawned_consumesOneReservation() {
        val bus = makeBus()
        bus.tryReserveSlots(parent, 2)

        spawn(bus, "sub-1")

        // 1 个已落地 + 1 个尚未落地的预留，都算在占用里
        assertEquals(2, bus.activeCountFor(parent))
        spawn(bus, "sub-2")
        assertEquals(2, bus.activeCountFor(parent))
        // 无预留时 SPAWNED 不应把计数减到负数
        spawn(bus, "sub-3")
        assertEquals(3, bus.activeCountFor(parent))
    }

    @Test
    fun releaseSlots_returnsUnusedReservations() {
        val bus = makeBus()
        bus.tryReserveSlots(parent, 3)
        spawn(bus, "sub-1")

        bus.releaseSlots(parent, 2)

        assertEquals(1, bus.activeCountFor(parent))
        // 归还多余的不应减到负
        bus.releaseSlots(parent, 10)
        assertEquals(1, bus.activeCountFor(parent))
    }

    @Test
    fun reserve_beyondMaxIsRejected() {
        val bus = makeBus()
        val limit = bus.maxRunning
        assertFalse(bus.tryReserveSlots(parent, limit + 1))
        assertTrue(bus.tryReserveSlots(parent, limit))
    }

    /**
     * 名额按会话独立：一个会话开满上限，不应该挡住另一个会话派发。
     */
    @Test
    fun quota_isPerParentSession() {
        val bus = makeBus(limit = 2)
        spawn(bus, "a-1", owner = "session-a")
        spawn(bus, "a-2", owner = "session-a")

        assertTrue(bus.isFull("session-a"))
        assertFalse("另一个会话的名额不受影响", bus.isFull("session-b"))
        assertTrue(bus.tryReserveSlots("session-b", 2))

        assertEquals(4, bus.activeCount)
        assertEquals(2, bus.activeCountFor("session-a"))
        assertEquals(2, bus.activeCountFor("session-b"))
    }

    /** 并发 reserve 总占位不会超过上限：串行循环里每次读到的都是最新计数。 */
    @Test
    fun reserve_concurrentRequestsDoNotOversubscribe() {
        val bus = makeBus(limit = 6)
        val limit = bus.maxRunning
        val acquired = java.util.concurrent.atomic.AtomicInteger()
        val threads = (1..20).map {
            Thread {
                // 每个线程反复抢 1 个名额再立即归还，与其它线程交错执行
                repeat(50) {
                    if (bus.tryReserveSlots(parent, 1)) bus.releaseSlots(parent, 1)
                }
                // 最后真实占住：全部线程占完后总数不得超过上限
                if (bus.tryReserveSlots(parent, 1)) acquired.incrementAndGet()
            }
        }
        threads.forEach { it.start() }
        threads.forEach { it.join() }

        assertEquals("并发下恰好只有 $limit 个线程能占住名额", limit, acquired.get())
        assertEquals(limit, bus.activeCountFor(parent))
    }
}
