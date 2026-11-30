package dev.huju.mdclip.browser

import kotlin.math.abs
import kotlin.math.max

/**
 * Decides whether the current Gecko touch gesture may be intercepted for pull-to-refresh.
 *
 * The Gecko input result arrives asynchronously, so every result is paired with the gesture
 * generation that requested it. The gate deliberately fails closed until both Gecko's result and
 * the initial gesture direction are known.
 */
internal class GeckoPullRefreshGate(private val directionSlop: Float) {
    enum class Handling {
        UNHANDLED,
        BROWSER,
        CONTENT,
        IGNORED,
    }

    private enum class InitialDirection {
        UNDECIDED,
        PULL_DOWN,
        PUSH_UP,
        HORIZONTAL,
        BLOCKED,
    }

    private var generation = 0L
    private var active = false
    private var downX = 0f
    private var downY = 0f
    private var direction = InitialDirection.BLOCKED
    private var geckoResultAllowsPull = false

    init {
        require(directionSlop >= 0f) { "directionSlop must not be negative" }
    }

    fun beginGesture(x: Float, y: Float): Long {
        generation++
        active = true
        downX = x
        downY = y
        direction = InitialDirection.UNDECIDED
        geckoResultAllowsPull = false
        return generation
    }

    fun onMove(x: Float, y: Float) {
        if (!active || direction != InitialDirection.UNDECIDED) {
            return
        }

        val deltaX = x - downX
        val deltaY = y - downY
        val absoluteX = abs(deltaX)
        val absoluteY = abs(deltaY)
        if (max(absoluteX, absoluteY) <= directionSlop) {
            return
        }

        direction = when {
            absoluteY <= absoluteX -> InitialDirection.HORIZONTAL
            deltaY > 0f -> InitialDirection.PULL_DOWN
            else -> InitialDirection.PUSH_UP
        }
    }

    fun blockCurrentGesture() {
        if (active) {
            direction = InitialDirection.BLOCKED
        }
    }

    fun endGesture() {
        active = false
        direction = InitialDirection.BLOCKED
        geckoResultAllowsPull = false
    }

    /**
     * Applies Gecko's result if it still belongs to the active gesture.
     *
     * @param canScrollTowardTop whether Gecko's hit scroll container can still scroll upward
     * @param canOverscrollVertically whether that container permits vertical overscroll
     * @return true when the result was current and was applied
     */
    fun acceptGeckoResult(
        resultGeneration: Long,
        handling: Handling?,
        canScrollTowardTop: Boolean,
        canOverscrollVertically: Boolean,
    ): Boolean {
        if (!active || resultGeneration != generation) {
            return false
        }
        geckoResultAllowsPull = when (handling) {
            Handling.UNHANDLED -> true
            Handling.BROWSER -> !canScrollTowardTop && canOverscrollVertically
            Handling.CONTENT, Handling.IGNORED, null -> false
        }
        return true
    }

    fun canParentPullToRefresh(): Boolean = active && direction == InitialDirection.PULL_DOWN && geckoResultAllowsPull

    /**
     * Keeps an active gesture with Gecko until it is explicitly safe for the parent.
     * An inactive gate must not block: SwipeRefreshLayout needs to observe ACTION_DOWN
     * before the child can classify the gesture.
     */
    fun shouldBlockParentInterception(): Boolean = active && !canParentPullToRefresh()
}
