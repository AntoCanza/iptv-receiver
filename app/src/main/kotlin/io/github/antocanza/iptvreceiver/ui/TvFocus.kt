package io.github.antocanza.iptvreceiver.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle

internal val LocalTv = staticCompositionLocalOf { false }

/** Mark the actual D-pad target, including on selected tabs and bright artwork. */
@Composable
internal fun Modifier.tvFocus(): Modifier {
    if (!LocalTv.current) return this
    var focused by remember { mutableStateOf(false) }
    return onFocusChanged { focused = it.isFocused }.drawWithContent {
        drawContent()
        if (focused && size.minDimension > 6.dp.toPx()) {
            val inset = 2.5.dp.toPx()
            val extent = Size(size.width - 2 * inset, size.height - 2 * inset)
            val corner = CornerRadius(minOf(13.dp.toPx(), extent.minDimension / 2))
            val position = Offset(inset, inset)
            drawRoundRect(Color(0xFF031021), position, extent, corner, style = Stroke(5.dp.toPx()))
            drawRoundRect(Color(0xFF73FFE2), position, extent, corner, style = Stroke(3.dp.toPx()))
        }
    }
}

/** Wait for navigation transitions. A departing screen must never take focus from its successor. */
@Composable
internal fun Modifier.tvInitialFocus(active: Boolean = true): Modifier {
    if (!LocalTv.current || !active) return this
    val owner = LocalLifecycleOwner.current
    val inputMode = LocalInputModeManager.current
    val requester = remember { FocusRequester() }
    LaunchedEffect(owner, requester) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            // Mouse/phone remotes can leave a TV in touch mode. The very first D-pad
            // press must act on the nominated control, not jump to the first icon.
            if (inputMode.inputMode == InputMode.Touch) inputMode.requestInputMode(InputMode.Keyboard)
            withFrameNanos { }
            requester.requestFocus()
        }
    }
    return focusRequester(requester)
}
