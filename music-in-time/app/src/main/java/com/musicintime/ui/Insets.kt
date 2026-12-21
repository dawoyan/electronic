package com.musicintime.ui

import android.view.View
import android.view.ViewGroup
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding

/** The view's current bottom margin in px (0 if it has no margin layout params). */
val View.marginBottomPx: Int
    get() = (layoutParams as? ViewGroup.MarginLayoutParams)?.bottomMargin ?: 0

/**
 * Android 15+ forces edge-to-edge (content draws behind the status bar and
 * navigation bar). Pad [view] by the system-bar + display-cutout insets so nothing
 * sits under the clock or the nav buttons.
 */
fun View.applySystemBarInsets(top: Boolean = true, bottom: Boolean = true) {
    ViewCompat.setOnApplyWindowInsetsListener(this) { v, windowInsets ->
        val bars = windowInsets.getInsets(
            WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout(),
        )
        v.updatePadding(
            left = bars.left,
            right = bars.right,
            top = if (top) bars.top else v.paddingTop,
            bottom = if (bottom) bars.bottom else v.paddingBottom,
        )
        WindowInsetsCompat.CONSUMED
    }
}
