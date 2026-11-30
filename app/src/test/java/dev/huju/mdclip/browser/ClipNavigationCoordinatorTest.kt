package dev.huju.mdclip.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ClipNavigationCoordinatorTest {
    private val scheduler = FakeScheduler()

    @Test
    fun staleAutoOpenCannotCrossIntoNextShare() {
        val coordinator = ClipNavigationCoordinator(scheduler, 700)
        coordinator.onHostStarted()
        var opens = 0

        val first = coordinator.beginNavigation("https://example.com/first", true)
        coordinator.onPageLoaded(first, true)
        coordinator.onFirstContentfulPaint(first)
        coordinator.onPageActionReady(first)
        coordinator.maybeScheduleAutoOpen { opens++ }

        val second = coordinator.beginNavigation("https://example.com/second", true)
        scheduler.runEverythingIncludingCancelled()

        assertTrue(second > first)
        assertEquals(0, opens)
        assertFalse(coordinator.canClipManually())
    }

    @Test
    fun autoOpenWaitsForCurrentPagePaintAndSessionAction() {
        val coordinator = ClipNavigationCoordinator(scheduler, 700)
        coordinator.onHostStarted()
        var opens = 0

        val generation = coordinator.beginNavigation("https://example.com/current", true)
        coordinator.onPageLoaded(generation, true)
        coordinator.maybeScheduleAutoOpen { opens++ }
        assertEquals(0, scheduler.pendingCount())

        coordinator.onFirstContentfulPaint(generation)
        coordinator.maybeScheduleAutoOpen { opens++ }
        assertEquals(0, scheduler.pendingCount())

        coordinator.onPageActionReady(generation)
        coordinator.maybeScheduleAutoOpen { opens++ }

        assertEquals(1, scheduler.pendingCount())
        assertEquals(700L, scheduler.lastDelayMillis)
        scheduler.runPending()
        assertEquals(1, opens)
    }

    @Test
    fun killedSessionKeepsUrlButInvalidatesClipReadiness() {
        val coordinator = ClipNavigationCoordinator(scheduler, 700)
        coordinator.onHostStarted()
        val generation = coordinator.beginNavigation("https://example.com/article", true)
        coordinator.onPageLoaded(generation, true)
        coordinator.onFirstContentfulPaint(generation)
        coordinator.onPageActionReady(generation)

        coordinator.onSessionUnavailable(generation)

        assertEquals("https://example.com/article", coordinator.currentUrl())
        assertFalse(coordinator.canClipManually())
        assertTrue(coordinator.needsRecovery())
    }

    @Test
    fun successfulHandoffCancelsAutomaticReopen() {
        val coordinator = ClipNavigationCoordinator(scheduler, 700)
        coordinator.onHostStarted()
        var opens = 0
        val generation = coordinator.beginNavigation("https://example.com/article", true)
        coordinator.onPageLoaded(generation, true)
        coordinator.onFirstContentfulPaint(generation)
        coordinator.onPageActionReady(generation)
        coordinator.maybeScheduleAutoOpen { opens++ }

        coordinator.onSaveHandoff()
        scheduler.runEverythingIncludingCancelled()

        assertEquals(0, opens)
        assertFalse(coordinator.canAutoOpen())
    }

    @Test
    fun successfulHandoffRequiresFreshPageSurfaceOnReturn() {
        val coordinator = readyCoordinator(requestAutoClip = false)
        val previousGeneration = coordinator.currentGeneration()

        coordinator.onSaveHandoff()

        assertTrue(coordinator.needsRecovery())
        assertFalse(coordinator.canClipManually())

        val recoveredGeneration = coordinator.beginRecovery()
        assertTrue(recoveredGeneration > previousGeneration)
        assertFalse(coordinator.needsRecovery())
        assertEquals("https://example.com/article", coordinator.currentUrl())
    }

    @Test
    fun manualOpenConsumesScheduledAutoOpen() {
        val coordinator = readyCoordinator(requestAutoClip = true)
        var opens = 0
        coordinator.maybeScheduleAutoOpen { opens++ }

        coordinator.onClipperOpened()
        scheduler.runEverythingIncludingCancelled()

        assertEquals(0, opens)
        assertFalse(coordinator.canAutoOpen())
    }

    @Test
    fun hostStopPausesAutoOpenUntilForegroundCanRescheduleIt() {
        val coordinator = readyCoordinator(requestAutoClip = true)
        var opens = 0
        coordinator.maybeScheduleAutoOpen { opens++ }

        coordinator.onHostStopped()
        scheduler.runEverythingIncludingCancelled()
        assertEquals(0, opens)

        coordinator.onHostStarted()
        coordinator.maybeScheduleAutoOpen { opens++ }
        scheduler.runPending()
        assertEquals(1, opens)
    }

    @Test
    fun paintResetDisablesClippingUntilTheNewFirstPaint() {
        val coordinator = readyCoordinator(requestAutoClip = true)
        val generation = coordinator.currentGeneration()

        coordinator.onPaintStatusReset(generation)

        assertFalse(coordinator.canClipManually())
        coordinator.onFirstContentfulPaint(generation)
        assertTrue(coordinator.canClipManually())
    }

    @Test
    fun missingForegroundRepaintRecoversTheSurfaceOnce() {
        val coordinator = ClipNavigationCoordinator(scheduler, 700, 2_500)
        makeReady(coordinator, requestAutoClip = false)
        val generation = coordinator.currentGeneration()
        var recoveries = 0

        coordinator.onHostStopped()
        coordinator.onPaintStatusReset(generation)
        coordinator.onHostStarted()
        coordinator.maybeScheduleRepaintRecovery { recoveries++ }

        assertTrue(coordinator.isRepaintPending())
        assertEquals(1, scheduler.pendingCount())
        assertEquals(2_500L, scheduler.lastDelayMillis)

        scheduler.runPending()
        coordinator.maybeScheduleRepaintRecovery { recoveries++ }

        assertEquals(1, recoveries)
        assertTrue(coordinator.needsRecovery())
        assertEquals(0, scheduler.pendingCount())
    }

    @Test
    fun successfulForegroundRepaintCancelsRecoveryWatchdog() {
        val coordinator = readyCoordinator(requestAutoClip = false)
        val generation = coordinator.currentGeneration()
        var recoveries = 0

        coordinator.onPaintStatusReset(generation)
        coordinator.maybeScheduleRepaintRecovery { recoveries++ }
        coordinator.onFirstContentfulPaint(generation)
        scheduler.runEverythingIncludingCancelled()

        assertEquals(0, recoveries)
        assertFalse(coordinator.isRepaintPending())
        assertFalse(coordinator.needsRecovery())
        assertTrue(coordinator.canClipManually())
    }

    @Test
    fun repaintWatchdogCannotRecoverANewerGeneration() {
        val coordinator = readyCoordinator(requestAutoClip = false)
        val oldGeneration = coordinator.currentGeneration()
        var recoveries = 0

        coordinator.onPaintStatusReset(oldGeneration)
        coordinator.maybeScheduleRepaintRecovery { recoveries++ }
        coordinator.beginNavigation("https://example.com/new", false)
        scheduler.runEverythingIncludingCancelled()

        assertEquals(0, recoveries)
        assertFalse(coordinator.needsRecovery())
    }

    @Test
    fun secondHostStopCancelsRepaintWatchdog() {
        val coordinator = readyCoordinator(requestAutoClip = false)
        var recoveries = 0

        coordinator.onPaintStatusReset(coordinator.currentGeneration())
        coordinator.maybeScheduleRepaintRecovery { recoveries++ }
        coordinator.onHostStopped()
        scheduler.runEverythingIncludingCancelled()

        assertEquals(0, recoveries)
        assertFalse(coordinator.needsRecovery())
    }

    @Test
    fun slowInitialPaintDoesNotArmRepaintWatchdog() {
        val coordinator = ClipNavigationCoordinator(scheduler, 700, 2_500)
        coordinator.onHostStarted()
        val generation = coordinator.beginNavigation("https://example.com/slow", false)
        var recoveries = 0

        coordinator.onPaintStatusReset(generation)
        coordinator.maybeScheduleRepaintRecovery { recoveries++ }
        scheduler.runPending()

        assertEquals(0, recoveries)
        assertEquals(0, scheduler.pendingCount())
        assertFalse(coordinator.needsRecovery())
    }

    @Test
    fun recoveryPreservesPendingAutoClipRequest() {
        val coordinator = ClipNavigationCoordinator(scheduler, 700)
        coordinator.onHostStarted()
        val killedGeneration = coordinator.beginNavigation("https://example.com/shared", true)
        coordinator.onSessionUnavailable(killedGeneration)

        val recoveryGeneration = coordinator.beginRecovery()
        coordinator.onPageLoaded(recoveryGeneration, true)
        coordinator.onFirstContentfulPaint(recoveryGeneration)
        coordinator.onPageActionReady(recoveryGeneration)

        assertTrue(coordinator.canAutoOpen())
    }

    @Test
    fun welcomeDocumentIsNeverClipEligible() {
        val coordinator = ClipNavigationCoordinator(scheduler, 700)
        coordinator.onHostStarted()
        val generation = coordinator.beginNavigation("data:text/html,Welcome", false)
        coordinator.onPageLoaded(generation, true)
        coordinator.onFirstContentfulPaint(generation)
        coordinator.onPageActionReady(generation)

        assertFalse(coordinator.canClipManually())
    }

    private fun readyCoordinator(requestAutoClip: Boolean): ClipNavigationCoordinator =
        ClipNavigationCoordinator(scheduler, 700).also { makeReady(it, requestAutoClip) }

    private fun makeReady(coordinator: ClipNavigationCoordinator, requestAutoClip: Boolean) {
        coordinator.onHostStarted()
        val generation = coordinator.beginNavigation("https://example.com/article", requestAutoClip)
        coordinator.onPageLoaded(generation, true)
        coordinator.onFirstContentfulPaint(generation)
        coordinator.onPageActionReady(generation)
    }

    private class FakeScheduler : ClipNavigationCoordinator.Scheduler {
        private class Scheduled(val runnable: Runnable) {
            var cancelled = false
        }

        private val scheduled = ArrayList<Scheduled>()
        var lastDelayMillis = 0L
            private set

        override fun postDelayed(runnable: Runnable, delayMillis: Long) {
            lastDelayMillis = delayMillis
            scheduled.add(Scheduled(runnable))
        }

        override fun removeCallbacks(runnable: Runnable) {
            scheduled.filter { it.runnable === runnable }.forEach { it.cancelled = true }
        }

        fun pendingCount(): Int = scheduled.count { !it.cancelled }

        fun runPending() {
            scheduled.toList().forEach { if (!it.cancelled) it.runnable.run() }
            scheduled.clear()
        }

        fun runEverythingIncludingCancelled() {
            scheduled.toList().forEach { it.runnable.run() }
            scheduled.clear()
        }
    }
}
