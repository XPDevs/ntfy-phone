package dev.ntfyphone

import android.view.View
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

/**
 * Adds the system bars to the screen's own padding instead of replacing it.
 * Replacing the padding is what made titles and footers sit against the edges.
 */
object Insets {
    fun apply(root: View, includeIme: Boolean = false, cutout: Boolean = false) {
        val baseLeft = root.paddingLeft
        val baseTop = root.paddingTop
        val baseRight = root.paddingRight
        val baseBottom = root.paddingBottom

        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            var types = WindowInsetsCompat.Type.systemBars()
            if (includeIme) types = types or WindowInsetsCompat.Type.ime()
            if (cutout) types = types or WindowInsetsCompat.Type.displayCutout()
            val bars = insets.getInsets(types)
            view.setPadding(
                baseLeft + bars.left,
                baseTop + bars.top,
                baseRight + bars.right,
                baseBottom + bars.bottom
            )
            insets
        }
    }
}
