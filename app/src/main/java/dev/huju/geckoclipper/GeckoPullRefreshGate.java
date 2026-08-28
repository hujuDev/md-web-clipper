package dev.huju.geckoclipper;

/**
 * Decides whether the current Gecko touch gesture may be intercepted for pull-to-refresh.
 *
 * <p>The Gecko input result arrives asynchronously, so every result is paired with the gesture
 * generation that requested it. The gate deliberately fails closed until both Gecko's result and
 * the initial gesture direction are known.</p>
 */
final class GeckoPullRefreshGate {
    enum Handling {
        UNHANDLED,
        BROWSER,
        CONTENT,
        IGNORED
    }

    private enum InitialDirection {
        UNDECIDED,
        PULL_DOWN,
        PUSH_UP,
        HORIZONTAL,
        BLOCKED
    }

    private final float directionSlop;

    private long generation;
    private boolean active;
    private float downX;
    private float downY;
    private InitialDirection direction = InitialDirection.BLOCKED;
    private boolean geckoResultAllowsPull;

    GeckoPullRefreshGate(float directionSlop) {
        if (directionSlop < 0f) {
            throw new IllegalArgumentException("directionSlop must not be negative");
        }
        this.directionSlop = directionSlop;
    }

    long beginGesture(float x, float y) {
        generation++;
        active = true;
        downX = x;
        downY = y;
        direction = InitialDirection.UNDECIDED;
        geckoResultAllowsPull = false;
        return generation;
    }

    void onMove(float x, float y) {
        if (!active || direction != InitialDirection.UNDECIDED) {
            return;
        }

        float deltaX = x - downX;
        float deltaY = y - downY;
        float absoluteX = Math.abs(deltaX);
        float absoluteY = Math.abs(deltaY);
        if (Math.max(absoluteX, absoluteY) <= directionSlop) {
            return;
        }

        if (absoluteY <= absoluteX) {
            direction = InitialDirection.HORIZONTAL;
        } else if (deltaY > 0f) {
            direction = InitialDirection.PULL_DOWN;
        } else {
            direction = InitialDirection.PUSH_UP;
        }
    }

    void blockCurrentGesture() {
        if (active) {
            direction = InitialDirection.BLOCKED;
        }
    }

    void endGesture() {
        active = false;
        direction = InitialDirection.BLOCKED;
        geckoResultAllowsPull = false;
    }

    /**
     * Applies Gecko's result if it still belongs to the active gesture.
     *
     * @param canScrollTowardTop whether Gecko's hit scroll container can still scroll upward
     * @param canOverscrollVertically whether that container permits vertical overscroll
     * @return {@code true} when the result was current and was applied
     */
    boolean acceptGeckoResult(
            long resultGeneration,
            Handling handling,
            boolean canScrollTowardTop,
            boolean canOverscrollVertically
    ) {
        if (!active || resultGeneration != generation) {
            return false;
        }

        if (handling == null) {
            geckoResultAllowsPull = false;
            return true;
        }

        switch (handling) {
            case UNHANDLED:
                geckoResultAllowsPull = true;
                break;
            case BROWSER:
                geckoResultAllowsPull = !canScrollTowardTop && canOverscrollVertically;
                break;
            case CONTENT:
            case IGNORED:
            default:
                geckoResultAllowsPull = false;
                break;
        }
        return true;
    }

    boolean canParentPullToRefresh() {
        return active
                && direction == InitialDirection.PULL_DOWN
                && geckoResultAllowsPull;
    }

    /**
     * Keeps an active gesture with Gecko until it is explicitly safe for the parent.
     * An inactive gate must not block: SwipeRefreshLayout needs to observe ACTION_DOWN
     * before the child can classify the gesture.
     */
    boolean shouldBlockParentInterception() {
        return active && !canParentPullToRefresh();
    }
}
