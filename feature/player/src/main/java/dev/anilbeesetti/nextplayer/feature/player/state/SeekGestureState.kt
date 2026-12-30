package dev.anilbeesetti.nextplayer.feature.player.state

import androidx.annotation.OptIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import dev.anilbeesetti.nextplayer.feature.player.extensions.formatted
import dev.anilbeesetti.nextplayer.feature.player.extensions.setIsScrubbingModeEnabled
import kotlin.math.abs
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.delay

private const val SEEK_CONFIRMATION_TIMEOUT_MS = 1_500L

@UnstableApi
@Composable
fun rememberSeekGestureState(
    player: Player,
    sensitivity: Float = 0.5f,
    enableSeekGesture: Boolean,
): SeekGestureState {
    val seekGestureState = remember(
        player,
        sensitivity,
        enableSeekGesture,
    ) {
        SeekGestureState(
            player = player,
            sensitivity = sensitivity,
            enableSeekGesture = enableSeekGesture,
        )
    }
    DisposableEffect(key1 = player, key2 = seekGestureState) {
        val listener = object : Player.Listener {
            override fun onPositionDiscontinuity(
                oldPosition: Player.PositionInfo,
                newPosition: Player.PositionInfo,
                reason: Int,
            ) {
                if (reason == Player.DISCONTINUITY_REASON_SEEK ||
                    reason == Player.DISCONTINUITY_REASON_SEEK_ADJUSTMENT
                ) {
                    seekGestureState.confirmSeek()
                }
            }
        }
        player.addListener(listener)
        onDispose {
            player.removeListener(listener)
            seekGestureState.onSeekEnd()
        }
    }
    LaunchedEffect(
        seekGestureState.isAwaitingSeekConfirmation,
        seekGestureState.pendingSeekPositionMs,
    ) {
        if (seekGestureState.isAwaitingSeekConfirmation) {
            delay(SEEK_CONFIRMATION_TIMEOUT_MS)
            seekGestureState.confirmSeek()
        }
    }
    return seekGestureState
}

@Stable
class SeekGestureState(
    private val player: Player,
    private val enableSeekGesture: Boolean = true,
    private val sensitivity: Float = 0.5f,
) {
    var isSeeking: Boolean by mutableStateOf(value = false)
        private set

    var isAwaitingSeekConfirmation: Boolean by mutableStateOf(value = false)
        private set

    var pendingSeekPositionMs: Long? by mutableStateOf(value = null)
        private set

    var seekStartPosition: Long? by mutableStateOf(value = null)
        private set

    var seekAmount: Long? by mutableStateOf(value = null)
        private set

    private var seekStartX = 0f

    fun onTapSeek(value: Long) {
        val duration = player.duration
        if (!player.isCurrentMediaItemSeekable || duration <= 0 || player.currentPosition < 0) {
            reset(awaitConfirmation = false)
            return
        }
        val position = resolveSeekPosition(
            value = value,
            duration = duration,
        )
        if (isSeeking) player.setIsScrubbingModeEnabled(enabled = false)
        isSeeking = false
        pendingSeekPositionMs = position
        isAwaitingSeekConfirmation = true
        seekStartPosition = null
        seekAmount = null
        seekStartX = 0f
        player.seekTo(position)
    }

    fun onSeek(value: Long) {
        val duration = player.duration
        if (!player.isCurrentMediaItemSeekable || duration <= 0 || player.currentPosition < 0) {
            reset(awaitConfirmation = false)
            return
        }
        val position = resolveSeekPosition(
            value = value,
            duration = duration,
        )
        if (!isSeeking) {
            isSeeking = true
            isAwaitingSeekConfirmation = false
            seekStartPosition = player.currentPosition
            player.setIsScrubbingModeEnabled(enabled = true)
        }
        pendingSeekPositionMs = position
        seekAmount = position - seekStartPosition!!
        player.seekTo(position)
    }

    fun onSeekEnd() {
        reset(awaitConfirmation = isSeeking && pendingSeekPositionMs != null)
    }

    fun confirmSeek() {
        isAwaitingSeekConfirmation = false
        if (!isSeeking) {
            pendingSeekPositionMs = null
        }
    }

    fun onDragStart(offset: Offset) {
        if (!enableSeekGesture) return
        if (player.currentPosition < 0) return
        if (player.duration <= 0) return
        if (!player.isCurrentMediaItemSeekable) return

        isSeeking = true
        isAwaitingSeekConfirmation = false
        seekStartX = offset.x
        seekStartPosition = player.currentPosition

        player.setIsScrubbingModeEnabled(enabled = true)
    }

    @OptIn(UnstableApi::class)
    fun onDrag(change: PointerInputChange, dragAmount: Float) {
        if (seekStartPosition == null) return
        val duration = player.duration
        if (duration <= 0 || player.currentPosition < 0) {
            reset(awaitConfirmation = false)
            return
        }
        if (!player.isCurrentMediaItemSeekable) return
        if (player.currentPosition <= 0L && dragAmount < 0) return
        if (player.currentPosition >= duration && dragAmount > 0) return
        if (change.isConsumed) return

        val newPosition =
            seekStartPosition!! + ((change.position.x - seekStartX) * (sensitivity * 100)).toInt()
        val position = newPosition.coerceIn(
            minimumValue = 0L,
            maximumValue = duration,
        )
        pendingSeekPositionMs = position
        seekAmount = position - seekStartPosition!!
        player.seekTo(position)
    }

    fun onDragEnd() {
        reset(awaitConfirmation = isSeeking && pendingSeekPositionMs != null)
    }

    private fun resolveSeekPosition(value: Long, duration: Long): Long =
        // The slider represents its maximum as a Float, which can round down for long videos.
        if (value >= duration.toFloat().toLong()) {
            duration
        } else {
            value.coerceAtLeast(0L)
        }

    private fun reset(awaitConfirmation: Boolean) {
        if (isSeeking) player.setIsScrubbingModeEnabled(enabled = false)
        isSeeking = false
        seekStartPosition = null
        seekAmount = null
        seekStartX = 0f
        if (awaitConfirmation) {
            isAwaitingSeekConfirmation = true
        } else {
            isAwaitingSeekConfirmation = false
            pendingSeekPositionMs = null
        }
    }
}

val SeekGestureState.seekAmountFormatted: String
    get() {
        val seekAmount = seekAmount ?: return ""
        val sign = if (seekAmount < 0) "-" else "+"
        return sign + abs(n = seekAmount).milliseconds.formatted()
    }

val SeekGestureState.seekToPositionFormated: String
    get() {
        val position = seekStartPosition ?: return ""
        val seekAmount = seekAmount ?: return ""
        return (position + seekAmount).milliseconds.formatted()
    }
