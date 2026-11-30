package dev.huju.mdclip.browser

import android.annotation.SuppressLint
import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.ViewConfiguration
import org.mozilla.geckoview.GeckoView
import org.mozilla.geckoview.PanZoomController
import org.mozilla.geckoview.PanZoomController.InputResultDetail

/**
 * A GeckoView that safely coordinates touch ownership with a pull-to-refresh parent.
 *
 * This follows Mozilla's NestedGeckoView approach: the down event is sent exactly once via
 * [onTouchEventForDetailResult], and the parent is prevented from intercepting until Gecko's
 * asynchronous result and the gesture's initial direction both permit it.
 */
class PullRefreshGeckoView @JvmOverloads constructor(context: Context, attributes: AttributeSet? = null) :
    GeckoView(context, attributes) {
    private val pullRefreshGate = GeckoPullRefreshGate(ViewConfiguration.get(context).scaledTouchSlop.toFloat())

    /**
     * Callback value for `SwipeRefreshLayout.OnChildScrollUpCallback`.
     *
     * Return this value directly from `canChildScrollUp`. It is false before ACTION_DOWN so
     * SwipeRefreshLayout can initialize its pointer, then fails closed until the active gesture
     * is downward-first and Gecko-approved.
     */
    fun shouldBlockSwipeRefresh(): Boolean = pullRefreshGate.shouldBlockParentInterception()

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val action = event.actionMasked
        if (action == MotionEvent.ACTION_DOWN) {
            return handleGestureStart(event)
        }

        if (action == MotionEvent.ACTION_POINTER_DOWN) {
            pullRefreshGate.blockCurrentGesture()
            updateParentInterception()
        } else if (action == MotionEvent.ACTION_MOVE) {
            pullRefreshGate.onMove(event.x, event.y)
            updateParentInterception()
        }

        val handled = super.onTouchEvent(event)
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            pullRefreshGate.endGesture()
            requestParentDisallowIntercept(false)
        }
        return handled
    }

    private fun handleGestureStart(event: MotionEvent): Boolean {
        val generation = pullRefreshGate.beginGesture(event.x, event.y)
        requestParentDisallowIntercept(true)

        if (event.pointerCount != 1 || event.getToolType(0) != MotionEvent.TOOL_TYPE_FINGER) {
            pullRefreshGate.blockCurrentGesture()
        }

        onTouchEventForDetailResult(event).accept(
            { detail -> applyGeckoResult(generation, detail) },
            {
                // Fail closed for this gesture. A later gesture gets a fresh generation.
                applyHandling(generation, GeckoPullRefreshGate.Handling.IGNORED, false, false)
            },
        )

        // onTouchEventForDetailResult already dispatched ACTION_DOWN to Gecko. Calling super here
        // would send the same event twice and corrupt Gecko's gesture sequence.
        return true
    }

    private fun applyGeckoResult(generation: Long, detail: InputResultDetail?) {
        if (detail == null) {
            applyHandling(generation, GeckoPullRefreshGate.Handling.IGNORED, false, false)
            return
        }
        applyHandling(
            generation,
            toHandling(detail.handledResult()),
            canScrollTowardTop = detail.scrollableDirections() and PanZoomController.SCROLLABLE_FLAG_TOP != 0,
            canOverscrollVertically = detail.overscrollDirections() and PanZoomController.OVERSCROLL_FLAG_VERTICAL != 0,
        )
    }

    private fun applyHandling(
        generation: Long,
        handling: GeckoPullRefreshGate.Handling,
        canScrollTowardTop: Boolean,
        canOverscrollVertically: Boolean,
    ) {
        if (pullRefreshGate.acceptGeckoResult(generation, handling, canScrollTowardTop, canOverscrollVertically)) {
            updateParentInterception()
        }
    }

    private fun updateParentInterception() {
        requestParentDisallowIntercept(shouldBlockSwipeRefresh())
    }

    private fun requestParentDisallowIntercept(disallow: Boolean) {
        parent?.requestDisallowInterceptTouchEvent(disallow)
    }

    override fun onDetachedFromWindow() {
        pullRefreshGate.endGesture()
        super.onDetachedFromWindow()
    }

    private companion object {
        fun toHandling(result: Int): GeckoPullRefreshGate.Handling = when (result) {
            PanZoomController.INPUT_RESULT_UNHANDLED -> GeckoPullRefreshGate.Handling.UNHANDLED
            PanZoomController.INPUT_RESULT_HANDLED -> GeckoPullRefreshGate.Handling.BROWSER
            PanZoomController.INPUT_RESULT_HANDLED_CONTENT -> GeckoPullRefreshGate.Handling.CONTENT
            else -> GeckoPullRefreshGate.Handling.IGNORED
        }
    }
}
