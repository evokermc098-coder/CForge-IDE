package com.cforge.ide.ui

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput

/**
 * 2-finger pinch-to-zoom modifier for font sizes.
 * Runs in PointerEventPass.Initial ONLY when >= 2 fingers are pressed,
 * leaving 1-finger scroll, tap, cursor, and text selection 100% untouched.
 */
fun Modifier.pinchToZoomFont(
    enabled: Boolean,
    getSize: () -> Int,
    minSize: Int,
    maxSize: Int,
    onSizeChange: (Int) -> Unit
): Modifier {
    if (!enabled) return this
    return this.pointerInput(enabled, minSize, maxSize) {
        awaitEachGesture {
            var acc = 1f
            var pinching = false
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val pressedCount = event.changes.count { it.pressed }
                if (pressedCount >= 2) {
                    pinching = true
                    val zoom = event.calculateZoom()
                    if (zoom.isFinite() && zoom > 0f) {
                        acc *= zoom
                        if (acc >= 1.10f) {
                            val cur = getSize()
                            val next = (cur + 1).coerceIn(minSize, maxSize)
                            if (next != cur) onSizeChange(next)
                            acc = 1f
                        } else if (acc <= 0.90f) {
                            val cur = getSize()
                            val next = (cur - 1).coerceIn(minSize, maxSize)
                            if (next != cur) onSizeChange(next)
                            acc = 1f
                        }
                    }
                    event.changes.forEach { it.consume() }
                } else if (pressedCount == 0) {
                    break
                } else if (pinching) {
                    // One finger lifted after pinch: consume remaining release to avoid accidental tap
                    event.changes.forEach { it.consume() }
                }
            }
        }
    }
}
