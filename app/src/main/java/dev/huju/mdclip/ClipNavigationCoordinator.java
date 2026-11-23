package dev.huju.mdclip;

/**
 * Owns the asynchronous readiness state for one top-level clipping navigation.
 *
 * <p>Gecko callbacks and extension actions can arrive after a newer page has
 * started. Every callback is therefore correlated with a monotonically
 * increasing generation. The coordinator also owns the delayed auto-open task
 * so it can never leak from one shared page into the next.</p>
 */
final class ClipNavigationCoordinator {
    interface Scheduler {
        void postDelayed(Runnable runnable, long delayMillis);

        void removeCallbacks(Runnable runnable);
    }

    private final Scheduler scheduler;
    private final long settleDelayMillis;
    private final long repaintTimeoutMillis;

    private long generation;
    private String currentUrl;
    private boolean autoClipRequested;
    private boolean autoClipScheduled;
    private boolean pageLoaded;
    private boolean firstContentfulPaint;
    private boolean pageActionReady;
    private boolean recoveryNeeded;
    private boolean hostStarted;
    private boolean everPaintedThisDocument;
    private boolean repaintPending;
    private Runnable pendingAutoOpen;
    private Runnable pendingRepaintRecovery;

    ClipNavigationCoordinator(Scheduler scheduler, long settleDelayMillis) {
        this(scheduler, settleDelayMillis, 2_500);
    }

    ClipNavigationCoordinator(
            Scheduler scheduler,
            long settleDelayMillis,
            long repaintTimeoutMillis
    ) {
        this.scheduler = scheduler;
        this.settleDelayMillis = settleDelayMillis;
        this.repaintTimeoutMillis = repaintTimeoutMillis;
    }

    long beginNavigation(String url, boolean requestAutoClip) {
        cancelPendingAutoOpen();
        cancelPendingRepaintRecovery();
        generation++;
        currentUrl = url;
        autoClipRequested = requestAutoClip;
        autoClipScheduled = false;
        pageLoaded = false;
        firstContentfulPaint = false;
        pageActionReady = false;
        recoveryNeeded = false;
        everPaintedThisDocument = false;
        repaintPending = false;
        return generation;
    }

    long beginRecovery() {
        boolean resumeAutoClip = autoClipRequested;
        return beginNavigation(currentUrl, resumeAutoClip);
    }

    long currentGeneration() {
        return generation;
    }

    String currentUrl() {
        return currentUrl;
    }

    void updateCurrentUrl(long callbackGeneration, String url) {
        if (isCurrent(callbackGeneration) && url != null && !url.isBlank()) {
            currentUrl = url;
        }
    }

    boolean isCurrent(long callbackGeneration) {
        return callbackGeneration == generation;
    }

    void onPageLoaded(long callbackGeneration, boolean success) {
        if (!isCurrent(callbackGeneration)) {
            return;
        }
        pageLoaded = success;
        if (!success) {
            firstContentfulPaint = false;
            repaintPending = false;
            cancelPendingRepaintRecovery();
        }
    }

    void onPageStarted(long callbackGeneration) {
        if (!isCurrent(callbackGeneration)) {
            return;
        }
        cancelPendingAutoOpen();
        pageLoaded = false;
        firstContentfulPaint = false;
        pageActionReady = false;
        everPaintedThisDocument = false;
        repaintPending = false;
        cancelPendingRepaintRecovery();
    }

    void onFirstContentfulPaint(long callbackGeneration) {
        if (isCurrent(callbackGeneration)) {
            firstContentfulPaint = true;
            everPaintedThisDocument = true;
            repaintPending = false;
            cancelPendingRepaintRecovery();
        }
    }

    void onPaintStatusReset(long callbackGeneration) {
        if (!isCurrent(callbackGeneration)) {
            return;
        }
        cancelPendingAutoOpen();
        firstContentfulPaint = false;
        repaintPending = everPaintedThisDocument;
        cancelPendingRepaintRecovery();
    }

    void onPageActionReady(long callbackGeneration) {
        if (isCurrent(callbackGeneration)) {
            pageActionReady = true;
        }
    }

    void maybeScheduleAutoOpen(Runnable openClipper) {
        if (!canAutoOpen() || autoClipScheduled) {
            return;
        }

        autoClipScheduled = true;
        long scheduledGeneration = generation;
        pendingAutoOpen = () -> {
            pendingAutoOpen = null;
            autoClipScheduled = false;
            if (scheduledGeneration != generation
                    || !autoClipRequested
                    || !pageLoaded
                    || !firstContentfulPaint
                    || !pageActionReady
                    || !hostStarted) {
                return;
            }
            openClipper.run();
        };
        scheduler.postDelayed(pendingAutoOpen, settleDelayMillis);
    }

    boolean canAutoOpen() {
        return autoClipRequested
                && hasClipEligibleUrl()
                && pageLoaded
                && firstContentfulPaint
                && pageActionReady
                && hostStarted
                && !recoveryNeeded;
    }

    /** Why auto-open is or isn't possible right now, for the log. */
    String describeAutoOpenState() {
        return "gen=" + generation
                + " requested=" + autoClipRequested
                + " scheduled=" + autoClipScheduled
                + " eligibleUrl=" + hasClipEligibleUrl()
                + " loaded=" + pageLoaded
                + " painted=" + firstContentfulPaint
                + " actionReady=" + pageActionReady
                + " hostStarted=" + hostStarted
                + " recovery=" + recoveryNeeded;
    }

    boolean canClipManually() {
        return hasClipEligibleUrl()
                && pageLoaded
                && firstContentfulPaint
                && pageActionReady
                && hostStarted
                && !recoveryNeeded;
    }

    void onSessionUnavailable(long callbackGeneration) {
        if (!isCurrent(callbackGeneration)) {
            return;
        }
        cancelPendingAutoOpen();
        pageLoaded = false;
        firstContentfulPaint = false;
        pageActionReady = false;
        recoveryNeeded = true;
        repaintPending = false;
        cancelPendingRepaintRecovery();
    }

    boolean needsRecovery() {
        return recoveryNeeded;
    }

    void onSaveHandoff() {
        autoClipRequested = false;
        cancelPendingAutoOpen();
        requireFreshPageSurface();
    }

    void onExternalActivityLaunched() {
        autoClipRequested = false;
        cancelPendingAutoOpen();
        requireFreshPageSurface();
    }

    void onClipperOpened() {
        autoClipRequested = false;
        cancelPendingAutoOpen();
    }

    void onHostStopped() {
        hostStarted = false;
        cancelPendingAutoOpen();
        cancelPendingRepaintRecovery();
    }

    void onHostStarted() {
        hostStarted = true;
    }

    void cancel() {
        cancelPendingAutoOpen();
        cancelPendingRepaintRecovery();
        autoClipRequested = false;
        autoClipScheduled = false;
    }

    boolean isRepaintPending() {
        return repaintPending;
    }

    void maybeScheduleRepaintRecovery(Runnable recoverPageSurface) {
        if (!hostStarted
                || !repaintPending
                || firstContentfulPaint
                || recoveryNeeded
                || pendingRepaintRecovery != null) {
            return;
        }

        long scheduledGeneration = generation;
        pendingRepaintRecovery = () -> {
            pendingRepaintRecovery = null;
            if (scheduledGeneration != generation
                    || !hostStarted
                    || !repaintPending
                    || firstContentfulPaint
                    || recoveryNeeded) {
                return;
            }
            pageLoaded = false;
            pageActionReady = false;
            repaintPending = false;
            recoveryNeeded = true;
            recoverPageSurface.run();
        };
        scheduler.postDelayed(pendingRepaintRecovery, repaintTimeoutMillis);
    }

    private void cancelPendingAutoOpen() {
        if (pendingAutoOpen != null) {
            scheduler.removeCallbacks(pendingAutoOpen);
            pendingAutoOpen = null;
        }
        autoClipScheduled = false;
    }

    private void cancelPendingRepaintRecovery() {
        if (pendingRepaintRecovery != null) {
            scheduler.removeCallbacks(pendingRepaintRecovery);
            pendingRepaintRecovery = null;
        }
    }

    private void requireFreshPageSurface() {
        cancelPendingRepaintRecovery();
        pageLoaded = false;
        firstContentfulPaint = false;
        pageActionReady = false;
        everPaintedThisDocument = false;
        repaintPending = false;
        recoveryNeeded = true;
    }

    private boolean hasClipEligibleUrl() {
        return currentUrl != null
                && (currentUrl.regionMatches(true, 0, "http://", 0, 7)
                || currentUrl.regionMatches(true, 0, "https://", 0, 8));
    }
}
