package org.sonora.personal

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.View
import android.webkit.WebView

/**
 * The YouTube player's web view. It always reports its window as visible, so the browser engine
 * does not pause the video when Sonora is in the background, the screen is off or it is in no window.
 */
class PlayerWebView(context: Context) : WebView(context) {
    private var detachedWidth = 0

    override fun dispatchWindowVisibilityChanged(visibility: Int) {
        super.dispatchWindowVisibilityChanged(View.VISIBLE)
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(View.VISIBLE)
    }

    /** Lays the page out at a 16:9 size of this width while it is in no window, and tells it it is visible. */
    fun detachedSize(width: Int) {
        detachedWidth = width
        layoutDetached()
        super.onWindowVisibilityChanged(View.VISIBLE)
    }

    private fun layoutDetached() {
        if (detachedWidth <= 0 || isAttachedToWindow) return
        val height = Math.round(detachedWidth * 9f / 16f)
        measure(
            MeasureSpec.makeMeasureSpec(detachedWidth, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY),
        )
        layout(0, 0, detachedWidth, height)
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        // Taken out of Sonora's window, the page plays on as if still on screen.
        // A detached view's own post() waits for the next attach, so the main looper runs this instead.
        Handler(Looper.getMainLooper()).post {
            layoutDetached()
            super.onWindowVisibilityChanged(View.VISIBLE)
        }
    }
}
