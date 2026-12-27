package com.mijiadirect.coui

import com.mijiadirect.coui.core.model.MijiaDevice
import com.mijiadirect.coui.core.model.HomeAutoConfig
import com.mijiadirect.coui.core.model.HomeAutoRuntime
import com.mijiadirect.coui.core.model.HomeTimeRule
import org.junit.Assert.assertEquals
import com.mijiadirect.coui.engine.homeauto.HomeAutomationEngine
import com.mijiadirect.coui.engine.safety.SafetyLockManager
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SafetyLockAndFuseTest {
    @Test fun idleAutomationAndUpcomingBoundaries() {
        val now = java.util.Calendar.getInstance().apply { set(2026, 0, 10, 18, 59, 58) }.timeInMillis
        val rule = HomeTimeRule("rule", "device", "test", startMin = 1140, endMin = 300)
        val config = HomeAutoConfig(enabled = true, rules = listOf(rule))
        fun wake(cfg: HomeAutoConfig) = HomeAutomationEngine.computeNextWakeDelayMs(cfg, HomeAutoRuntime(), now)
        assertEquals(0L, wake(config.copy(enabled = false)))
        assertEquals(0L, wake(config.copy(rules = emptyList())))
        assertEquals(0L, wake(config.copy(rules = listOf(rule.copy(endMin = rule.startMin)))))
        assertEquals(5000L, wake(config))
    }


    @Test
    fun smartLockAndCriticalOutletsProtectedWhileLightsExcluded() {
        val lock = MijiaDevice(did = "1", name = "大门指纹锁", category = "lock")
        val routerPlug = MijiaDevice(did = "2", name = "软路由插座", category = "outlet")
        val nasPlug = MijiaDevice(did = "3", name = "书房NAS电源", category = "outlet")
        val fishTank = MijiaDevice(did = "4", name = "客厅鱼缸过滤桶", category = "outlet")
        val fishLight = MijiaDevice(did = "5", name = "鱼缸灯", category = "light")
        val ceilingLight = MijiaDevice(did = "6", name = "客厅吸顶灯", category = "light")

        assertTrue(SafetyLockManager.isSmartLockDevice(lock))
        assertTrue(SafetyLockManager.isAutoProtectedDevice(lock))
        assertTrue(SafetyLockManager.isAutoProtectedDevice(routerPlug))
        assertTrue(SafetyLockManager.isAutoProtectedDevice(nasPlug))
        assertTrue(SafetyLockManager.isAutoProtectedDevice(fishTank))
        assertFalse(SafetyLockManager.isAutoProtectedDevice(fishLight))
        assertFalse(SafetyLockManager.isAutoProtectedDevice(ceilingLight))
        val customPlug = routerPlug.copy(name = "Studio 插座")
        assertFalse(SafetyLockManager.isAutoProtectedDevice(customPlug, listOf(" ")))
        assertTrue(SafetyLockManager.isAutoProtectedDevice(customPlug, listOf("studio")))
        assertFalse(SafetyLockManager.isAutoProtectedDevice(ceilingLight, listOf(ceilingLight.name)))
    }

    @Test
    fun voiceBlockingPolicyForLocksVsOutlets() {
        // Smart lock blocks ON, OFF, and toggle
        assertTrue(SafetyLockManager.shouldBlockVoicePowerAction(protected = true, isSmartLock = true, targetOn = true))
        assertTrue(SafetyLockManager.shouldBlockVoicePowerAction(protected = true, isSmartLock = true, targetOn = false))
        assertTrue(SafetyLockManager.shouldBlockVoicePowerAction(protected = true, isSmartLock = true, targetOn = null))

        // Protected outlet allows explicit ON, blocks OFF and toggle
        assertFalse(SafetyLockManager.shouldBlockVoicePowerAction(protected = true, isSmartLock = false, targetOn = true))
        assertTrue(SafetyLockManager.shouldBlockVoicePowerAction(protected = true, isSmartLock = false, targetOn = false))
        assertTrue(SafetyLockManager.shouldBlockVoicePowerAction(protected = true, isSmartLock = false, targetOn = null))
    }

    @Test
    fun homeAutoCrossMidnightWindowAndHaversine() {
        // 19:00 (1140) .. 05:00 (300)
        assertTrue(HomeAutomationEngine.isMinuteInWindow(23 * 60, 19 * 60, 5 * 60))
        assertTrue(HomeAutomationEngine.isMinuteInWindow(2 * 60, 19 * 60, 5 * 60))
        assertFalse(HomeAutomationEngine.isMinuteInWindow(12 * 60, 19 * 60, 5 * 60))
        // 24h full day
        assertTrue(HomeAutomationEngine.isMinuteInWindow(14 * 60, 0, 0))
        // Normal window 18:00..23:30
        assertTrue(HomeAutomationEngine.isMinuteInWindow(20 * 60, 18 * 60, 23 * 60 + 30))
        assertFalse(HomeAutomationEngine.isMinuteInWindow(17 * 60, 18 * 60, 23 * 60 + 30))

        val dist = HomeAutomationEngine.haversineMeters(31.2304, 121.4737, 31.2314, 121.4737)
        assertTrue("Expected ~111m, got $dist", dist in 100.0..125.0)
    }
}
