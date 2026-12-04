package com.opentune.desktop.mx

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp

/**
 * A slim slider: a thin track filled from the left and a small round handle that shows while it is
 * pointed at or dragged. [onChange] runs while dragging, [onFinish] when the pointer lets go (or taps).
 */
@Composable
internal fun ThinSlider(
    value: Float,
    onChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onFinish: () -> Unit = {},
) {
    val on = MaterialTheme.colorScheme.onSurface
    val change by rememberUpdatedState(onChange)
    val finish by rememberUpdatedState(onFinish)
    var dragging by remember { mutableStateOf(false) }
    var width by remember { mutableStateOf(1f) }
    Box(
        modifier.fillMaxWidth().height(24.dp)
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                detectTapGestures { offset -> change((offset.x / width).coerceIn(0f, 1f)); finish() }
            }
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                detectDragGestures(
                    onDragStart = { offset -> dragging = true; change((offset.x / width).coerceIn(0f, 1f)) },
                    onDragEnd = { dragging = false; finish() },
                    onDragCancel = { dragging = false; finish() },
                ) { pointer, _ -> change((pointer.position.x / width).coerceIn(0f, 1f)) }
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        Canvas(Modifier.fillMaxWidth().height(24.dp)) {
            width = size.width
            val track = 4.dp.toPx()
            val y = (size.height - track) / 2
            val radius = CornerRadius(track / 2)
            drawRoundRect(on.copy(alpha = if (enabled) 0.22f else 0.12f), Offset(0f, y), Size(size.width, track), radius)
            val x = size.width * value.coerceIn(0f, 1f)
            drawRoundRect(on.copy(alpha = if (enabled) 1f else 0.3f), Offset(0f, y), Size(x, track), radius)
            if (enabled) drawCircle(on, radius = if (dragging) 7.dp.toPx() else 5.dp.toPx(), center = Offset(x.coerceIn(5.dp.toPx(), size.width - 5.dp.toPx()), size.height / 2))
        }
    }
}
