package dev.huju.geckoclipper;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

public final class ClipNavigationCoordinatorTest {
    @Test
    public void staleAutoOpenCannotCrossIntoNextShare() {
        FakeScheduler scheduler = new FakeScheduler();
        ClipNavigationCoordinator coordinator =
                new ClipNavigationCoordinator(scheduler, 700);
        coordinator.onHostStarted();
        int[] opens = {0};

        long first = coordinator.beginNavigation("https://example.com/first", true);
        coordinator.onPageLoaded(first, true);
        coordinator.onFirstContentfulPaint(first);
        coordinator.onPageActionReady(first);
        coordinator.maybeScheduleAutoOpen(() -> opens[0]++);

        long second = coordinator.beginNavigation("https://example.com/second", true);
        scheduler.runEverythingIncludingCancelled();

        assertTrue(second > first);
        assertEquals(0, opens[0]);
        assertFalse(coordinator.canClipManually());
    }

    @Test
    public void autoOpenWaitsForCurrentPagePaintAndSessionAction() {
        FakeScheduler scheduler = new FakeScheduler();
        ClipNavigationCoordinator coordinator =
                new ClipNavigationCoordinator(scheduler, 700);
        coordinator.onHostStarted();
        int[] opens = {0};

        long generation = coordinator.beginNavigation(
                "https://example.com/current",
                true
        );
        coordinator.onPageLoaded(generation, true);
        coordinator.maybeScheduleAutoOpen(() -> opens[0]++);
        assertEquals(0, scheduler.pendingCount());

        coordinator.onFirstContentfulPaint(generation);
        coordinator.maybeScheduleAutoOpen(() -> opens[0]++);
        assertEquals(0, scheduler.pendingCount());

        coordinator.onPageActionReady(generation);
        coordinator.maybeScheduleAutoOpen(() -> opens[0]++);

        assertEquals(1, scheduler.pendingCount());
        assertEquals(700, scheduler.lastDelayMillis);
        scheduler.runPending();
        assertEquals(1, opens[0]);
    }

    @Test
    public void killedSessionKeepsUrlButInvalidatesClipReadiness() {
        FakeScheduler scheduler = new FakeScheduler();
        ClipNavigationCoordinator coordinator =
                new ClipNavigationCoordinator(scheduler, 700);
        coordinator.onHostStarted();
        long generation = coordinator.beginNavigation(
                "https://example.com/article",
                true
        );
        coordinator.onPageLoaded(generation, true);
        coordinator.onFirstContentfulPaint(generation);
        coordinator.onPageActionReady(generation);

        coordinator.onSessionUnavailable(generation);

        assertEquals("https://example.com/article", coordinator.currentUrl());
        assertFalse(coordinator.canClipManually());
        assertTrue(coordinator.needsRecovery());
    }

    @Test
    public void successfulHandoffCancelsAutomaticReopen() {
        FakeScheduler scheduler = new FakeScheduler();
        ClipNavigationCoordinator coordinator =
                new ClipNavigationCoordinator(scheduler, 700);
        coordinator.onHostStarted();
        int[] opens = {0};
        long generation = coordinator.beginNavigation(
                "https://example.com/article",
                true
        );
        coordinator.onPageLoaded(generation, true);
        coordinator.onFirstContentfulPaint(generation);
        coordinator.onPageActionReady(generation);
        coordinator.maybeScheduleAutoOpen(() -> opens[0]++);

        coordinator.onSaveHandoff();
        scheduler.runEverythingIncludingCancelled();

        assertEquals(0, opens[0]);
        assertFalse(coordinator.canAutoOpen());
    }

    @Test
    public void manualOpenConsumesScheduledAutoOpen() {
        FakeScheduler scheduler = new FakeScheduler();
        ClipNavigationCoordinator coordinator = readyCoordinator(scheduler, true);
        int[] opens = {0};
        coordinator.maybeScheduleAutoOpen(() -> opens[0]++);

        coordinator.onClipperOpened();
        scheduler.runEverythingIncludingCancelled();

        assertEquals(0, opens[0]);
        assertFalse(coordinator.canAutoOpen());
    }

    @Test
    public void hostStopPausesAutoOpenUntilForegroundCanRescheduleIt() {
        FakeScheduler scheduler = new FakeScheduler();
        ClipNavigationCoordinator coordinator = readyCoordinator(scheduler, true);
        int[] opens = {0};
        coordinator.maybeScheduleAutoOpen(() -> opens[0]++);

        coordinator.onHostStopped();
        scheduler.runEverythingIncludingCancelled();
        assertEquals(0, opens[0]);

        coordinator.onHostStarted();
        coordinator.maybeScheduleAutoOpen(() -> opens[0]++);
        scheduler.runPending();
        assertEquals(1, opens[0]);
    }

    @Test
    public void paintResetDisablesClippingUntilTheNewFirstPaint() {
        FakeScheduler scheduler = new FakeScheduler();
        ClipNavigationCoordinator coordinator = readyCoordinator(scheduler, true);
        long generation = coordinator.currentGeneration();

        coordinator.onPaintStatusReset(generation);

        assertFalse(coordinator.canClipManually());
        coordinator.onFirstContentfulPaint(generation);
        assertTrue(coordinator.canClipManually());
    }

    @Test
    public void recoveryPreservesPendingAutoClipRequest() {
        FakeScheduler scheduler = new FakeScheduler();
        ClipNavigationCoordinator coordinator =
                new ClipNavigationCoordinator(scheduler, 700);
        coordinator.onHostStarted();
        long killedGeneration = coordinator.beginNavigation(
                "https://example.com/shared",
                true
        );
        coordinator.onSessionUnavailable(killedGeneration);

        long recoveryGeneration = coordinator.beginRecovery();
        coordinator.onPageLoaded(recoveryGeneration, true);
        coordinator.onFirstContentfulPaint(recoveryGeneration);
        coordinator.onPageActionReady(recoveryGeneration);

        assertTrue(coordinator.canAutoOpen());
    }

    @Test
    public void welcomeDocumentIsNeverClipEligible() {
        FakeScheduler scheduler = new FakeScheduler();
        ClipNavigationCoordinator coordinator =
                new ClipNavigationCoordinator(scheduler, 700);
        coordinator.onHostStarted();
        long generation = coordinator.beginNavigation(
                "data:text/html,Welcome",
                false
        );
        coordinator.onPageLoaded(generation, true);
        coordinator.onFirstContentfulPaint(generation);
        coordinator.onPageActionReady(generation);

        assertFalse(coordinator.canClipManually());
    }

    private static ClipNavigationCoordinator readyCoordinator(
            FakeScheduler scheduler,
            boolean requestAutoClip
    ) {
        ClipNavigationCoordinator coordinator =
                new ClipNavigationCoordinator(scheduler, 700);
        coordinator.onHostStarted();
        long generation = coordinator.beginNavigation(
                "https://example.com/article",
                requestAutoClip
        );
        coordinator.onPageLoaded(generation, true);
        coordinator.onFirstContentfulPaint(generation);
        coordinator.onPageActionReady(generation);
        return coordinator;
    }

    private static final class FakeScheduler
            implements ClipNavigationCoordinator.Scheduler {
        private final List<Scheduled> scheduled = new ArrayList<>();
        private long lastDelayMillis;

        @Override
        public void postDelayed(Runnable runnable, long delayMillis) {
            lastDelayMillis = delayMillis;
            scheduled.add(new Scheduled(runnable));
        }

        @Override
        public void removeCallbacks(Runnable runnable) {
            for (Scheduled item : scheduled) {
                if (item.runnable == runnable) {
                    item.cancelled = true;
                }
            }
        }

        int pendingCount() {
            int count = 0;
            for (Scheduled item : scheduled) {
                if (!item.cancelled) {
                    count++;
                }
            }
            return count;
        }

        void runPending() {
            for (Scheduled item : new ArrayList<>(scheduled)) {
                if (!item.cancelled) {
                    item.runnable.run();
                }
            }
            scheduled.clear();
        }

        void runEverythingIncludingCancelled() {
            for (Scheduled item : new ArrayList<>(scheduled)) {
                item.runnable.run();
            }
            scheduled.clear();
        }
    }

    private static final class Scheduled {
        private final Runnable runnable;
        private boolean cancelled;

        private Scheduled(Runnable runnable) {
            this.runnable = runnable;
        }
    }
}
