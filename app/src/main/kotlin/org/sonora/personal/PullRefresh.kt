package org.sonora.personal

import android.content.Context
import android.view.MotionEvent
import android.view.ViewConfiguration
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import kotlin.math.abs

/**
 * The page, pulled down to read it again. A drag that sets off sideways belongs to a row of cards and never
 * becomes a pull, however far it drifts down afterwards.
 */
class PullRefresh(context: Context) : SwipeRefreshLayout(context) {
    private val slop: Int = ViewConfiguration.get(context).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var sideways = false

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
        val action = event.actionMasked
        if (action == MotionEvent.ACTION_DOWN) {
            downX = event.x
            downY = event.y
            sideways = false
        } else if (action == MotionEvent.ACTION_MOVE && !sideways) {
            val across = abs(event.x - downX)
            val down = abs(event.y - downY)
            if (across > slop && across > down) sideways = true
        }
        return !sideways && super.onInterceptTouchEvent(event)
    }
}
