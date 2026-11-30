package dev.huju.mdclip.browser

import dev.huju.mdclip.browser.GeckoPullRefreshGate.Handling
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GeckoPullRefreshGateTest {
    @Test
    fun inactiveGateLetsParentObserveInitialDown() {
        val gate = GeckoPullRefreshGate(SLOP)

        assertFalse(gate.shouldBlockParentInterception())

        val generation = gate.beginGesture(20f, 20f)
        assertTrue(gate.shouldBlockParentInterception())

        gate.onMove(20f, 40f)
        gate.acceptGeckoResult(generation, Handling.BROWSER, false, true)
        assertFalse(gate.shouldBlockParentInterception())

        gate.endGesture()
        assertFalse(gate.shouldBlockParentInterception())
    }

    @Test
    fun waitsForBothDownwardDirectionAndGeckoResult() {
        val gate = GeckoPullRefreshGate(SLOP)
        val generation = gate.beginGesture(20f, 20f)

        assertFalse(gate.canParentPullToRefresh())

        gate.acceptGeckoResult(generation, Handling.BROWSER, false, true)
        assertFalse(gate.canParentPullToRefresh())

        gate.onMove(20f, 40f)
        assertTrue(gate.canParentPullToRefresh())
    }

    @Test
    fun allowsResultArrivingAfterInitialDownwardMove() {
        val gate = GeckoPullRefreshGate(SLOP)
        val generation = gate.beginGesture(20f, 20f)
        gate.onMove(20f, 40f)

        assertFalse(gate.canParentPullToRefresh())

        gate.acceptGeckoResult(generation, Handling.BROWSER, false, true)
        assertTrue(gate.canParentPullToRefresh())
    }

    @Test
    fun browserHandledGestureRequiresTopAndVerticalOverscroll() {
        val gate = downwardGesture()

        gate.acceptGeckoResult(1L, Handling.BROWSER, true, true)
        assertFalse(gate.canParentPullToRefresh())

        gate.acceptGeckoResult(1L, Handling.BROWSER, false, false)
        assertFalse(gate.canParentPullToRefresh())

        gate.acceptGeckoResult(1L, Handling.BROWSER, false, true)
        assertTrue(gate.canParentPullToRefresh())
    }

    @Test
    fun contentHandledAndIgnoredGesturesStayWithGecko() {
        val gate = downwardGesture()

        gate.acceptGeckoResult(1L, Handling.CONTENT, false, true)
        assertFalse(gate.canParentPullToRefresh())

        gate.acceptGeckoResult(1L, Handling.IGNORED, false, true)
        assertFalse(gate.canParentPullToRefresh())
    }

    @Test
    fun unhandledDownwardGestureMayReachParent() {
        val gate = downwardGesture()

        gate.acceptGeckoResult(1L, Handling.UNHANDLED, true, false)

        assertTrue(gate.canParentPullToRefresh())
    }

    @Test
    fun initialUpwardGestureCannotReverseIntoRefresh() {
        val gate = GeckoPullRefreshGate(SLOP)
        val generation = gate.beginGesture(20f, 40f)
        gate.acceptGeckoResult(generation, Handling.BROWSER, false, true)

        gate.onMove(20f, 20f)
        gate.onMove(20f, 80f)

        assertFalse(gate.canParentPullToRefresh())
    }

    @Test
    fun horizontalInitialGestureCannotBecomeRefresh() {
        val gate = GeckoPullRefreshGate(SLOP)
        val generation = gate.beginGesture(20f, 20f)
        gate.acceptGeckoResult(generation, Handling.BROWSER, false, true)

        gate.onMove(40f, 24f)
        gate.onMove(40f, 80f)

        assertFalse(gate.canParentPullToRefresh())
    }

    @Test
    fun movementWithinTouchSlopDoesNotChooseDirection() {
        val gate = GeckoPullRefreshGate(SLOP)
        val generation = gate.beginGesture(20f, 20f)
        gate.acceptGeckoResult(generation, Handling.UNHANDLED, false, false)

        gate.onMove(21f, 28f)

        assertFalse(gate.canParentPullToRefresh())
    }

    @Test
    fun staleAsyncResultCannotUnlockNewGesture() {
        val gate = GeckoPullRefreshGate(SLOP)
        val oldGeneration = gate.beginGesture(20f, 20f)
        gate.endGesture()

        val currentGeneration = gate.beginGesture(20f, 20f)
        gate.onMove(20f, 40f)

        assertFalse(gate.acceptGeckoResult(oldGeneration, Handling.UNHANDLED, false, false))
        assertFalse(gate.canParentPullToRefresh())

        assertTrue(gate.acceptGeckoResult(currentGeneration, Handling.UNHANDLED, false, false))
        assertTrue(gate.canParentPullToRefresh())
    }

    @Test
    fun endedAndMultiPointerGesturesStayBlocked() {
        val gate = downwardGesture()
        gate.acceptGeckoResult(1L, Handling.UNHANDLED, false, false)
        assertTrue(gate.canParentPullToRefresh())

        gate.blockCurrentGesture()
        assertFalse(gate.canParentPullToRefresh())

        gate.endGesture()
        assertFalse(gate.canParentPullToRefresh())
        assertFalse(gate.acceptGeckoResult(1L, Handling.UNHANDLED, false, false))
    }

    private fun downwardGesture(): GeckoPullRefreshGate = GeckoPullRefreshGate(SLOP).apply {
        beginGesture(20f, 20f)
        onMove(20f, 40f)
    }

    private companion object {
        const val SLOP = 8f
    }
}
