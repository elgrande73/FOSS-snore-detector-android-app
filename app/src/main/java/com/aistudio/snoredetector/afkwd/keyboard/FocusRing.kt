package com.aistudio.snoredetector.afkwd.keyboard

import android.graphics.Rect
import android.view.ViewTreeObserver
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp

/**
 * Draws a clear outline around whatever has the keyboard focus inside [content]. Material only
 * tints a focused control slightly, and gives a focused slider no mark at all.
 *
 * The outline appears only while a keyboard is used, and disappears with the first touch.
 */
@Composable
fun FocusRing(content: @Composable BoxScope.() -> Unit) {
    val view = LocalView.current
    val inputMode = LocalInputModeManager.current
    var target by remember { mutableStateOf<Rect?>(null) }

    // Called before each frame that draws something, so it follows scrolling and costs nothing at rest
    DisposableEffect(view) {
        val focused = Rect()
        val listener = ViewTreeObserver.OnPreDrawListener {
            view.getFocusedRect(focused)
            // Without a focused control the view reports itself as a whole
            val isWholeView = focused.width() >= view.width && focused.height() >= view.height
            val next = focused.takeIf { view.hasFocus() && !it.isEmpty && !isWholeView && inputMode.inputMode == InputMode.Keyboard }
            if (next != target) target = next?.let(::Rect)
            true
        }
        val observer = view.viewTreeObserver
        observer.addOnPreDrawListener(listener)
        onDispose { view.viewTreeObserver.removeOnPreDrawListener(listener) }
    }

    val outer = MaterialTheme.colorScheme.onBackground
    val inner = MaterialTheme.colorScheme.background
    Box(modifier = Modifier.fillMaxSize()) {
        content()
        Canvas(modifier = Modifier.matchParentSize()) {
            val rect = target ?: return@Canvas
            val gap = 2.dp.toPx()
            val topLeft = Offset(rect.left - gap, rect.top - gap)
            val size = Size(rect.width() + 2 * gap, rect.height() + 2 * gap)
            val corner = CornerRadius(10.dp.toPx())
            // Two tones, so that the ring shows on any background
            drawRoundRect(inner, topLeft, size, corner, style = Stroke(6.dp.toPx()))
            drawRoundRect(outer, topLeft, size, corner, style = Stroke(3.dp.toPx()))
        }
    }
}
