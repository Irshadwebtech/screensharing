package com.activityshare.remote.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.activityshare.remote.model.GlobalNavAction
import com.activityshare.remote.network.ViewerSessionUiState
import kotlin.math.hypot

@Composable
fun ViewerCanvasScreen(
    state: ViewerSessionUiState,
    onTap: (Float, Float) -> Unit,
    onSwipe: (Float, Float, Float, Float, Long) -> Unit,
    onNavAction: (GlobalNavAction) -> Unit,
    onDisconnect: () -> Unit
) {
    var boxSize by remember { mutableStateOf(IntSize.Zero) }

    val frame = state.currentFrame
    val imageWidth = (frame?.width ?: state.remoteWidth).coerceAtLeast(1)
    val imageHeight = (frame?.height ?: state.remoteHeight).coerceAtLeast(1)

    val imageBounds = remember(boxSize, imageWidth, imageHeight) {
        computeFitBounds(
            containerW = boxSize.width.toFloat(),
            containerH = boxSize.height.toFloat(),
            contentW = imageWidth.toFloat(),
            contentH = imageHeight.toFloat()
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .onSizeChanged { boxSize = it }
                .pointerInput(imageBounds, state.remoteTouchEnabled) {
                    if (!state.remoteTouchEnabled || imageBounds.isEmpty) return@pointerInput
                    val touchSlop = viewConfiguration.touchSlop
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val startTime = System.currentTimeMillis()
                        val startPos = down.position
                        var lastPos = startPos
                        var isDrag = false

                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) {
                                val endPos = change.position
                                val dist = hypot(endPos.x - startPos.x, endPos.y - startPos.y)
                                val elapsed = (System.currentTimeMillis() - startTime).coerceIn(60L, 1200L)
                                if (isDrag || dist > touchSlop) {
                                    val sNorm = mapToNormalized(startPos, imageBounds)
                                    val eNorm = mapToNormalized(endPos, imageBounds)
                                    if (sNorm != null && eNorm != null) {
                                        onSwipe(sNorm.first, sNorm.second, eNorm.first, eNorm.second, elapsed)
                                    }
                                } else {
                                    val tapNorm = mapToNormalized(startPos, imageBounds)
                                    if (tapNorm != null) {
                                        onTap(tapNorm.first, tapNorm.second)
                                    }
                                }
                                break
                            } else {
                                lastPos = change.position
                                if (!isDrag && hypot(lastPos.x - startPos.x, lastPos.y - startPos.y) > touchSlop) {
                                    isDrag = true
                                }
                                change.consume()
                            }
                        }
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            if (frame != null) {
                Image(
                    bitmap = frame.asImageBitmap(),
                    contentDescription = "Remote phone screen",
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Fit
                )
            } else {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    CircularProgressIndicator(color = Color(0xFF38BDF8))
                    Text(
                        text = "Loading ${state.connectedHostName} screen...",
                        color = Color.White,
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }
        }

        // Top compact status bar
        Surface(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = 8.dp, start = 12.dp, end = 12.dp),
            shape = RoundedCornerShape(20.dp),
            color = Color(0xCC0F172A)
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = buildString {
                        append(state.connectedHostName.ifBlank { "Remote Phone" })
                        append(if (state.isInternetMode) " · Internet" else " · Wi-Fi")
                    },
                    color = Color.White,
                    style = MaterialTheme.typography.labelLarge
                )
                if (!state.remoteTouchEnabled) {
                    Icon(
                        imageVector = Icons.Default.Visibility,
                        contentDescription = null,
                        tint = Color(0xFFFBBF24),
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = "View-Only",
                        color = Color(0xFFFBBF24),
                        style = MaterialTheme.typography.labelSmall
                    )
                }
            }
        }

        // Bottom remote navigation dock
        Surface(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 14.dp),
            shape = RoundedCornerShape(28.dp),
            color = Color(0xD90F172A),
            tonalElevation = 6.dp
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                FilledTonalIconButton(
                    onClick = { onNavAction(GlobalNavAction.BACK) },
                    enabled = state.remoteTouchEnabled
                ) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                }
                FilledTonalIconButton(
                    onClick = { onNavAction(GlobalNavAction.HOME) },
                    enabled = state.remoteTouchEnabled
                ) {
                    Icon(Icons.Default.Home, contentDescription = "Home")
                }
                FilledTonalIconButton(
                    onClick = { onNavAction(GlobalNavAction.RECENTS) },
                    enabled = state.remoteTouchEnabled
                ) {
                    Icon(Icons.Default.Layers, contentDescription = "Recent Apps")
                }
                Spacer(modifier = Modifier.width(4.dp))
                FilledTonalIconButton(
                    onClick = onDisconnect,
                    colors = IconButtonDefaults.filledTonalIconButtonColors(
                        containerColor = Color(0xFFDC2626),
                        contentColor = Color.White
                    )
                ) {
                    Icon(Icons.Default.Close, contentDescription = "Disconnect")
                }
            }
        }
    }
}

private fun computeFitBounds(
    containerW: Float,
    containerH: Float,
    contentW: Float,
    contentH: Float
): Rect {
    if (containerW <= 0f || containerH <= 0f || contentW <= 0f || contentH <= 0f) {
        return Rect.Zero
    }
    val scale = minOf(containerW / contentW, containerH / contentH)
    val drawnW = contentW * scale
    val drawnH = contentH * scale
    val left = (containerW - drawnW) / 2f
    val top = (containerH - drawnH) / 2f
    return Rect(left, top, left + drawnW, top + drawnH)
}

private fun mapToNormalized(pos: Offset, bounds: Rect): Pair<Float, Float>? {
    if (!bounds.contains(pos) || bounds.width <= 0f || bounds.height <= 0f) {
        return null
    }
    val xNorm = ((pos.x - bounds.left) / bounds.width).coerceIn(0f, 1f)
    val yNorm = ((pos.y - bounds.top) / bounds.height).coerceIn(0f, 1f)
    return xNorm to yNorm
}
