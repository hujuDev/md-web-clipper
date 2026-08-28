package dev.huju.geckoclipper;

import android.annotation.SuppressLint;
import android.content.Context;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.ViewConfiguration;
import android.view.ViewParent;

import org.mozilla.geckoview.PanZoomController;
import org.mozilla.geckoview.PanZoomController.InputResultDetail;
import org.mozilla.geckoview.GeckoView;

/**
 * A GeckoView that safely coordinates touch ownership with a pull-to-refresh parent.
 *
 * <p>This follows Mozilla's NestedGeckoView approach: the down event is sent exactly once via
 * {@link #onTouchEventForDetailResult(MotionEvent)}, and the parent is prevented from intercepting
 * until Gecko's asynchronous result and the gesture's initial direction both permit it.</p>
 */
public final class PullRefreshGeckoView extends GeckoView {
    private final GeckoPullRefreshGate pullRefreshGate;

    public PullRefreshGeckoView(Context context) {
        this(context, null);
    }

    public PullRefreshGeckoView(Context context, AttributeSet attributes) {
        super(context, attributes);
        pullRefreshGate = new GeckoPullRefreshGate(
                ViewConfiguration.get(context).getScaledTouchSlop()
        );
    }

    /**
     * Callback value for {@code SwipeRefreshLayout.OnChildScrollUpCallback}.
     *
     * <p>Return this value directly from {@code canChildScrollUp}. It is false before ACTION_DOWN
     * so SwipeRefreshLayout can initialize its pointer, then fails closed until the active gesture
     * is downward-first and Gecko-approved.</p>
     */
    public boolean shouldBlockSwipeRefresh() {
        return pullRefreshGate.shouldBlockParentInterception();
    }

    @SuppressLint("ClickableViewAccessibility")
    @Override
    public boolean onTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            return handleGestureStart(event);
        }

        if (action == MotionEvent.ACTION_POINTER_DOWN) {
            pullRefreshGate.blockCurrentGesture();
            updateParentInterception();
        } else if (action == MotionEvent.ACTION_MOVE) {
            pullRefreshGate.onMove(event.getX(), event.getY());
            updateParentInterception();
        }

        boolean handled = super.onTouchEvent(event);
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            pullRefreshGate.endGesture();
            requestParentDisallowIntercept(false);
        }
        return handled;
    }

    private boolean handleGestureStart(MotionEvent event) {
        long generation = pullRefreshGate.beginGesture(event.getX(), event.getY());
        requestParentDisallowIntercept(true);

        if (event.getPointerCount() != 1
                || event.getToolType(0) != MotionEvent.TOOL_TYPE_FINGER) {
            pullRefreshGate.blockCurrentGesture();
        }

        onTouchEventForDetailResult(event).accept(
                detail -> applyGeckoResult(generation, detail),
                error -> {
                    // Fail closed for this gesture. A later gesture gets a fresh generation.
                    if (pullRefreshGate.acceptGeckoResult(
                            generation,
                            GeckoPullRefreshGate.Handling.IGNORED,
                            false,
                            false
                    )) {
                        updateParentInterception();
                    }
                }
        );

        // onTouchEventForDetailResult already dispatched ACTION_DOWN to Gecko. Calling super here
        // would send the same event twice and corrupt Gecko's gesture sequence.
        return true;
    }

    private void applyGeckoResult(long generation, InputResultDetail detail) {
        if (detail == null) {
            boolean applied = pullRefreshGate.acceptGeckoResult(
                    generation,
                    GeckoPullRefreshGate.Handling.IGNORED,
                    false,
                    false
            );
            if (applied) {
                updateParentInterception();
            }
            return;
        }

        boolean canScrollTowardTop = (
                detail.scrollableDirections() & PanZoomController.SCROLLABLE_FLAG_TOP
        ) != 0;
        boolean canOverscrollVertically = (
                detail.overscrollDirections() & PanZoomController.OVERSCROLL_FLAG_VERTICAL
        ) != 0;

        boolean applied = pullRefreshGate.acceptGeckoResult(
                generation,
                toHandling(detail.handledResult()),
                canScrollTowardTop,
                canOverscrollVertically
        );
        if (applied) {
            updateParentInterception();
        }
    }

    private static GeckoPullRefreshGate.Handling toHandling(int result) {
        switch (result) {
            case PanZoomController.INPUT_RESULT_UNHANDLED:
                return GeckoPullRefreshGate.Handling.UNHANDLED;
            case PanZoomController.INPUT_RESULT_HANDLED:
                return GeckoPullRefreshGate.Handling.BROWSER;
            case PanZoomController.INPUT_RESULT_HANDLED_CONTENT:
                return GeckoPullRefreshGate.Handling.CONTENT;
            case PanZoomController.INPUT_RESULT_IGNORED:
            default:
                return GeckoPullRefreshGate.Handling.IGNORED;
        }
    }

    private void updateParentInterception() {
        requestParentDisallowIntercept(shouldBlockSwipeRefresh());
    }

    private void requestParentDisallowIntercept(boolean disallow) {
        ViewParent parent = getParent();
        if (parent != null) {
            parent.requestDisallowInterceptTouchEvent(disallow);
        }
    }

    @Override
    public void onDetachedFromWindow() {
        pullRefreshGate.endGesture();
        super.onDetachedFromWindow();
    }
}
