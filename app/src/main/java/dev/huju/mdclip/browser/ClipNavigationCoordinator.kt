package dev.huju.mdclip.browser

/**
 * Owns the asynchronous readiness state for one top-level clipping navigation.
 *
 * Gecko callbacks and extension actions can arrive after a newer page has
 * started. Every callback is therefore correlated with a monotonically
 * increasing generation. The coordinator also owns the delayed auto-open task
 * so it can never leak from one shared page into the next.
 */
internal class ClipNavigationCoordinator @JvmOverloads constructor(
    private val scheduler: Scheduler,
    private val settleDelayMillis: Long,
    private val repaintTimeoutMillis: Long = 2_500,
) {
    interface Scheduler {
        fun postDelayed(runnable: Runnable, delayMillis: Long)

        fun removeCallbacks(runnable: Runnable)
    }

    private var generation = 0L
    private var url: String? = null
    private var autoClipRequested = false
    private var autoClipScheduled = false
    private var pageLoaded = false
    private var firstContentfulPaint = false
    private var pageActionReady = false
    private var recoveryNeeded = false
    private var hostStarted = false
    private var everPaintedThisDocument = false
    private var repaintPending = false
    private var pendingAutoOpen: Runnable? = null
    private var pendingRepaintRecovery: Runnable? = null

    fun beginNavigation(url: String?, requestAutoClip: Boolean): Long {
        cancelPendingAutoOpen()
        cancelPendingRepaintRecovery()
        generation++
        this.url = url
        autoClipRequested = requestAutoClip
        autoClipScheduled = false
        pageLoaded = false
        firstContentfulPaint = false
        pageActionReady = false
        recoveryNeeded = false
        everPaintedThisDocument = false
        repaintPending = false
        return generation
    }

    fun beginRecovery(): Long = beginNavigation(url, autoClipRequested)

    fun currentGeneration(): Long = generation

    fun currentUrl(): String? = url

    fun updateCurrentUrl(callbackGeneration: Long, url: String?) {
        if (isCurrent(callbackGeneration) && !url.isNullOrBlank()) {
            this.url = url
        }
    }

    fun isCurrent(callbackGeneration: Long): Boolean = callbackGeneration == generation

    fun onPageLoaded(callbackGeneration: Long, success: Boolean) {
        if (!isCurrent(callbackGeneration)) {
            return
        }
        pageLoaded = success
        if (!success) {
            firstContentfulPaint = false
            repaintPending = false
            cancelPendingRepaintRecovery()
        }
    }

    fun onPageStarted(callbackGeneration: Long) {
        if (!isCurrent(callbackGeneration)) {
            return
        }
        cancelPendingAutoOpen()
        pageLoaded = false
        firstContentfulPaint = false
        pageActionReady = false
        everPaintedThisDocument = false
        repaintPending = false
        cancelPendingRepaintRecovery()
    }

    fun onFirstContentfulPaint(callbackGeneration: Long) {
        if (isCurrent(callbackGeneration)) {
            firstContentfulPaint = true
            everPaintedThisDocument = true
            repaintPending = false
            cancelPendingRepaintRecovery()
        }
    }

    fun onPaintStatusReset(callbackGeneration: Long) {
        if (!isCurrent(callbackGeneration)) {
            return
        }
        cancelPendingAutoOpen()
        firstContentfulPaint = false
        repaintPending = everPaintedThisDocument
        cancelPendingRepaintRecovery()
    }

    fun onPageActionReady(callbackGeneration: Long) {
        if (isCurrent(callbackGeneration)) {
            pageActionReady = true
        }
    }

    fun maybeScheduleAutoOpen(openClipper: Runnable) {
        if (!canAutoOpen() || autoClipScheduled) {
            return
        }

        autoClipScheduled = true
        val scheduledGeneration = generation
        val task = Runnable {
            pendingAutoOpen = null
            autoClipScheduled = false
            if (scheduledGeneration != generation ||
                !autoClipRequested ||
                !pageLoaded ||
                !firstContentfulPaint ||
                !pageActionReady ||
                !hostStarted
            ) {
                return@Runnable
            }
            openClipper.run()
        }
        pendingAutoOpen = task
        scheduler.postDelayed(task, settleDelayMillis)
    }

    fun canAutoOpen(): Boolean = autoClipRequested && canClipManually()

    /** Why auto-open is or isn't possible right now, for the log. */
    fun describeAutoOpenState(): String = "gen=$generation" +
        " requested=$autoClipRequested" +
        " scheduled=$autoClipScheduled" +
        " eligibleUrl=${hasClipEligibleUrl()}" +
        " loaded=$pageLoaded" +
        " painted=$firstContentfulPaint" +
        " actionReady=$pageActionReady" +
        " hostStarted=$hostStarted" +
        " recovery=$recoveryNeeded"

    fun canClipManually(): Boolean = hasClipEligibleUrl() &&
        pageLoaded &&
        firstContentfulPaint &&
        pageActionReady &&
        hostStarted &&
        !recoveryNeeded

    fun onSessionUnavailable(callbackGeneration: Long) {
        if (!isCurrent(callbackGeneration)) {
            return
        }
        cancelPendingAutoOpen()
        pageLoaded = false
        firstContentfulPaint = false
        pageActionReady = false
        recoveryNeeded = true
        repaintPending = false
        cancelPendingRepaintRecovery()
    }

    fun needsRecovery(): Boolean = recoveryNeeded

    fun onSaveHandoff() {
        autoClipRequested = false
        cancelPendingAutoOpen()
        requireFreshPageSurface()
    }

    fun onExternalActivityLaunched() {
        autoClipRequested = false
        cancelPendingAutoOpen()
        requireFreshPageSurface()
    }

    fun onClipperOpened() {
        autoClipRequested = false
        cancelPendingAutoOpen()
    }

    fun onHostStopped() {
        hostStarted = false
        cancelPendingAutoOpen()
        cancelPendingRepaintRecovery()
    }

    fun onHostStarted() {
        hostStarted = true
    }

    fun cancel() {
        cancelPendingAutoOpen()
        cancelPendingRepaintRecovery()
        autoClipRequested = false
        autoClipScheduled = false
    }

    fun isRepaintPending(): Boolean = repaintPending

    fun maybeScheduleRepaintRecovery(recoverPageSurface: Runnable) {
        if (!hostStarted ||
            !repaintPending ||
            firstContentfulPaint ||
            recoveryNeeded ||
            pendingRepaintRecovery != null
        ) {
            return
        }

        val scheduledGeneration = generation
        val task = Runnable {
            pendingRepaintRecovery = null
            if (scheduledGeneration != generation ||
                !hostStarted ||
                !repaintPending ||
                firstContentfulPaint ||
                recoveryNeeded
            ) {
                return@Runnable
            }
            pageLoaded = false
            pageActionReady = false
            repaintPending = false
            recoveryNeeded = true
            recoverPageSurface.run()
        }
        pendingRepaintRecovery = task
        scheduler.postDelayed(task, repaintTimeoutMillis)
    }

    private fun cancelPendingAutoOpen() {
        pendingAutoOpen?.let {
            scheduler.removeCallbacks(it)
            pendingAutoOpen = null
        }
        autoClipScheduled = false
    }

    private fun cancelPendingRepaintRecovery() {
        pendingRepaintRecovery?.let {
            scheduler.removeCallbacks(it)
            pendingRepaintRecovery = null
        }
    }

    private fun requireFreshPageSurface() {
        cancelPendingRepaintRecovery()
        pageLoaded = false
        firstContentfulPaint = false
        pageActionReady = false
        everPaintedThisDocument = false
        repaintPending = false
        recoveryNeeded = true
    }

    private fun hasClipEligibleUrl(): Boolean {
        val current = url ?: return false
        return current.startsWith("http://", ignoreCase = true) || current.startsWith("https://", ignoreCase = true)
    }
}
