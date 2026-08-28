package dev.huju.geckoclipper;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public final class GeckoPullRefreshGateTest {
    private static final float SLOP = 8f;

    @Test
    public void inactiveGateLetsParentObserveInitialDown() {
        GeckoPullRefreshGate gate = new GeckoPullRefreshGate(SLOP);

        assertFalse(gate.shouldBlockParentInterception());

        long generation = gate.beginGesture(20f, 20f);
        assertTrue(gate.shouldBlockParentInterception());

        gate.onMove(20f, 40f);
        gate.acceptGeckoResult(
                generation,
                GeckoPullRefreshGate.Handling.BROWSER,
                false,
                true
        );
        assertFalse(gate.shouldBlockParentInterception());

        gate.endGesture();
        assertFalse(gate.shouldBlockParentInterception());
    }

    @Test
    public void waitsForBothDownwardDirectionAndGeckoResult() {
        GeckoPullRefreshGate gate = new GeckoPullRefreshGate(SLOP);
        long generation = gate.beginGesture(20f, 20f);

        assertFalse(gate.canParentPullToRefresh());

        gate.acceptGeckoResult(
                generation,
                GeckoPullRefreshGate.Handling.BROWSER,
                false,
                true
        );
        assertFalse(gate.canParentPullToRefresh());

        gate.onMove(20f, 40f);
        assertTrue(gate.canParentPullToRefresh());
    }

    @Test
    public void allowsResultArrivingAfterInitialDownwardMove() {
        GeckoPullRefreshGate gate = new GeckoPullRefreshGate(SLOP);
        long generation = gate.beginGesture(20f, 20f);
        gate.onMove(20f, 40f);

        assertFalse(gate.canParentPullToRefresh());

        gate.acceptGeckoResult(
                generation,
                GeckoPullRefreshGate.Handling.BROWSER,
                false,
                true
        );
        assertTrue(gate.canParentPullToRefresh());
    }

    @Test
    public void browserHandledGestureRequiresTopAndVerticalOverscroll() {
        GeckoPullRefreshGate gate = downwardGesture();
        long generation = 1L;

        gate.acceptGeckoResult(
                generation,
                GeckoPullRefreshGate.Handling.BROWSER,
                true,
                true
        );
        assertFalse(gate.canParentPullToRefresh());

        gate.acceptGeckoResult(
                generation,
                GeckoPullRefreshGate.Handling.BROWSER,
                false,
                false
        );
        assertFalse(gate.canParentPullToRefresh());

        gate.acceptGeckoResult(
                generation,
                GeckoPullRefreshGate.Handling.BROWSER,
                false,
                true
        );
        assertTrue(gate.canParentPullToRefresh());
    }

    @Test
    public void contentHandledAndIgnoredGesturesStayWithGecko() {
        GeckoPullRefreshGate gate = downwardGesture();

        gate.acceptGeckoResult(
                1L,
                GeckoPullRefreshGate.Handling.CONTENT,
                false,
                true
        );
        assertFalse(gate.canParentPullToRefresh());

        gate.acceptGeckoResult(
                1L,
                GeckoPullRefreshGate.Handling.IGNORED,
                false,
                true
        );
        assertFalse(gate.canParentPullToRefresh());
    }

    @Test
    public void unhandledDownwardGestureMayReachParent() {
        GeckoPullRefreshGate gate = downwardGesture();

        gate.acceptGeckoResult(
                1L,
                GeckoPullRefreshGate.Handling.UNHANDLED,
                true,
                false
        );

        assertTrue(gate.canParentPullToRefresh());
    }

    @Test
    public void initialUpwardGestureCannotReverseIntoRefresh() {
        GeckoPullRefreshGate gate = new GeckoPullRefreshGate(SLOP);
        long generation = gate.beginGesture(20f, 40f);
        gate.acceptGeckoResult(
                generation,
                GeckoPullRefreshGate.Handling.BROWSER,
                false,
                true
        );

        gate.onMove(20f, 20f);
        gate.onMove(20f, 80f);

        assertFalse(gate.canParentPullToRefresh());
    }

    @Test
    public void horizontalInitialGestureCannotBecomeRefresh() {
        GeckoPullRefreshGate gate = new GeckoPullRefreshGate(SLOP);
        long generation = gate.beginGesture(20f, 20f);
        gate.acceptGeckoResult(
                generation,
                GeckoPullRefreshGate.Handling.BROWSER,
                false,
                true
        );

        gate.onMove(40f, 24f);
        gate.onMove(40f, 80f);

        assertFalse(gate.canParentPullToRefresh());
    }

    @Test
    public void movementWithinTouchSlopDoesNotChooseDirection() {
        GeckoPullRefreshGate gate = new GeckoPullRefreshGate(SLOP);
        long generation = gate.beginGesture(20f, 20f);
        gate.acceptGeckoResult(
                generation,
                GeckoPullRefreshGate.Handling.UNHANDLED,
                false,
                false
        );

        gate.onMove(21f, 28f);

        assertFalse(gate.canParentPullToRefresh());
    }

    @Test
    public void staleAsyncResultCannotUnlockNewGesture() {
        GeckoPullRefreshGate gate = new GeckoPullRefreshGate(SLOP);
        long oldGeneration = gate.beginGesture(20f, 20f);
        gate.endGesture();

        long currentGeneration = gate.beginGesture(20f, 20f);
        gate.onMove(20f, 40f);

        assertFalse(gate.acceptGeckoResult(
                oldGeneration,
                GeckoPullRefreshGate.Handling.UNHANDLED,
                false,
                false
        ));
        assertFalse(gate.canParentPullToRefresh());

        assertTrue(gate.acceptGeckoResult(
                currentGeneration,
                GeckoPullRefreshGate.Handling.UNHANDLED,
                false,
                false
        ));
        assertTrue(gate.canParentPullToRefresh());
    }

    @Test
    public void endedAndMultiPointerGesturesStayBlocked() {
        GeckoPullRefreshGate gate = downwardGesture();
        gate.acceptGeckoResult(
                1L,
                GeckoPullRefreshGate.Handling.UNHANDLED,
                false,
                false
        );
        assertTrue(gate.canParentPullToRefresh());

        gate.blockCurrentGesture();
        assertFalse(gate.canParentPullToRefresh());

        gate.endGesture();
        assertFalse(gate.canParentPullToRefresh());
        assertFalse(gate.acceptGeckoResult(
                1L,
                GeckoPullRefreshGate.Handling.UNHANDLED,
                false,
                false
        ));
    }

    private static GeckoPullRefreshGate downwardGesture() {
        GeckoPullRefreshGate gate = new GeckoPullRefreshGate(SLOP);
        gate.beginGesture(20f, 20f);
        gate.onMove(20f, 40f);
        return gate;
    }
}
