package dev.mediasearch.bilibili

import android.content.Context
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.TextView
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.ui.DefaultTimeBar
import androidx.media3.ui.PlayerView
import dev.mediasearch.R
import kotlin.math.abs

/** Phone video-surface gestures. Visible buttons and the time bar keep their own touch handling. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class BilibiliPlayerView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null, defStyleAttr: Int = 0,
) : PlayerView(context, attrs, defStyleAttr) {
    private data class SeekStart(val player: Player, val durations: List<Long>, val positionMs: Long, val totalMs: Long)
    private enum class Drag { NONE, HORIZONTAL, VERTICAL }
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var drag = Drag.NONE
    private var controlsTouch = false
    private var cancelled = false
    private var seekStart: SeekStart? = null
    private var seekTarget: Long? = null
    private var shortVideoMode = false
    private var biliControls = false
    private val audio by lazy { context.getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    private var volumeStart: Int? = null
    private var volumeMaximum = 0
    private var adjustingVolume = true
    private var brightnessStart: Float? = null
    private var readBrightness: (() -> Float)? = null
    private var writeBrightness: ((Float) -> Unit)? = null
    private var danmakuView: BilibiliDanmakuView? = null
    var onVerticalSwipe: ((Int) -> Unit)? = null
    private val hideFeedback = Runnable { feedback.visibility = View.GONE }
    private val feedback = TextView(context).apply {
        id = R.id.bili_gesture_feedback
        gravity = Gravity.CENTER
        setTextColor(Color.WHITE)
        textSize = 16f
        setPadding(dp(16), dp(10), dp(16), dp(10))
        background = GradientDrawable().apply { setColor(0xdd141414.toInt()); cornerRadius = dp(16).toFloat() }
        isClickable = false
        isFocusable = false
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        visibility = View.GONE
    }
    private val detector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true
        override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
            if (!shortVideoMode) performClick()
            return true
        }
        override fun onSingleTapUp(e: MotionEvent): Boolean {
            if (shortVideoMode && !cancelled && drag == Drag.NONE) togglePlayback()
            return shortVideoMode
        }
        override fun onDoubleTap(e: MotionEvent) = true
        override fun onDoubleTapEvent(e: MotionEvent): Boolean {
            if (!shortVideoMode && e.actionMasked == MotionEvent.ACTION_UP && !cancelled && drag == Drag.NONE) togglePlayback()
            return true
        }
    }).apply { setIsLongpressEnabled(false) }

    init {
        // Controls are confined to the bottom so a single surface tap never hits a central play button.
        setControllerHideOnTouch(false)
        setControllerShowTimeoutMs(3_000)
        setControllerAnimationEnabled(false)
        overlayFrameLayout?.addView(feedback, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER))
    }

    fun setAccentColor(color: Int) {
        findViewById<DefaultTimeBar>(androidx.media3.ui.R.id.exo_progress)?.apply {
            setPlayedColor(color)
            setScrubberColor(color)
        }
    }

    fun enableBilibiliControls(readBrightness: () -> Float, writeBrightness: (Float) -> Unit, onOption: (String) -> Unit) {
        biliControls = true
        this.readBrightness = readBrightness
        this.writeBrightness = writeBrightness
        listOf(R.id.bili_speed to "speed", R.id.bili_quality to "quality", R.id.bili_danmaku to "danmaku").forEach { (id, action) ->
            findViewById<View>(id)?.setOnClickListener { onOption(action) }
        }
        if (danmakuView == null) {
            danmakuView = BilibiliDanmakuView(context, { snapshot()?.positionMs ?: player?.currentPosition ?: 0L }, { player?.isPlaying == true })
            overlayFrameLayout?.addView(danmakuView, 0, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        }
    }
    fun setDanmaku(values: List<BilibiliDanmaku>, enabled: Boolean) { danmakuView?.update(values, enabled) }
    fun refreshDanmaku() { danmakuView?.refresh() }

    /** Opt-in only: existing Bilibili instances retain their original gestures. */
    fun setShortVideoMode(enabled: Boolean) {
        resetGestures()
        shortVideoMode = enabled
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            controlsTouch = touchesControls(event)
            cancelled = false
            drag = Drag.NONE
            downX = event.x
            downY = event.y
            seekStart = snapshot()
            seekTarget = null
            // Lock the side at touch-down so crossing the middle never changes the adjustment.
            adjustingVolume = downX >= width / 2f
            brightnessStart = if (biliControls && !adjustingVolume) readBrightness?.invoke() else null
            volumeStart = if (biliControls && !audio.isVolumeFixed) audio.getStreamVolume(AudioManager.STREAM_MUSIC) else null
            volumeMaximum = if (biliControls) audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC) else 0
        }
        if (controlsTouch) return super.dispatchTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_POINTER_DOWN -> {
                cancelDetector(event)
                cancelled = true
                seekTarget = null
                hideFeedback.run()
            }
            MotionEvent.ACTION_MOVE -> if (!cancelled) {
                val dx = event.x - downX
                val dy = event.y - downY
                if (drag == Drag.NONE && maxOf(abs(dx), abs(dy)) > slop) {
                    drag = if (abs(dx) > abs(dy) * 1.2f) Drag.HORIZONTAL else Drag.VERTICAL
                    // Clear any pending single/double tap before handling a drag.
                    cancelDetector(event)
                    if (drag == Drag.HORIZONTAL && seekStart != null) {
                        parent?.requestDisallowInterceptTouchEvent(true)
                        hideController()
                    }
                    if (drag == Drag.VERTICAL && biliControls) {
                        parent?.requestDisallowInterceptTouchEvent(true)
                        hideController()
                    }
                }
                if (drag == Drag.HORIZONTAL) {
                    seekStart?.let { start ->
                        seekTarget = BilibiliSeekGesture.target(start.positionMs, start.totalMs, dx, width.toFloat())
                        seekTarget?.let { showSeekFeedback(start, it) }
                    }
                }
                if (drag == Drag.VERTICAL && biliControls && adjustingVolume) {
                    val value = volumeStart?.let { BilibiliVolumeGesture.target(it, volumeMaximum, dy, height.toFloat()) }
                    if (value != null) {
                        try {
                            if (audio.getStreamVolume(AudioManager.STREAM_MUSIC) != value) audio.setStreamVolume(AudioManager.STREAM_MUSIC, value, 0)
                            showFeedback("音量 ${(audio.getStreamVolume(AudioManager.STREAM_MUSIC) * 100 / volumeMaximum)}%")
                        } catch (_: SecurityException) { showFeedback("请使用系统音量键调整") }
                    } else showFeedback("系统音量已固定")
                }
                if (drag == Drag.VERTICAL && biliControls && !adjustingVolume) {
                    val value = brightnessStart?.let { BilibiliBrightnessGesture.target(it, dy, height.toFloat()) }
                    if (value != null) {
                        writeBrightness?.invoke(value)
                        showFeedback("亮度 ${(value * 100).toInt()}%")
                    }
                }
            }
            MotionEvent.ACTION_UP -> {
                if (!cancelled && drag == Drag.HORIZONTAL) commitSeek()
                if (drag == Drag.VERTICAL && biliControls) postDelayed(hideFeedback, 800)
                if (!cancelled && shortVideoMode && drag == Drag.VERTICAL &&
                    abs(event.y - downY) >= dp(64) && abs(event.y - downY) > abs(event.x - downX) * 1.2f) {
                    onVerticalSwipe?.invoke(if (event.y < downY) 1 else -1)
                }
                parent?.requestDisallowInterceptTouchEvent(false)
            }
            MotionEvent.ACTION_CANCEL -> {
                cancelled = true
                cancelDetector(event)
                seekTarget = null
                hideFeedback.run()
                parent?.requestDisallowInterceptTouchEvent(false)
            }
        }
        if (!cancelled && drag == Drag.NONE) detector.onTouchEvent(event)
        return true
    }

    private fun touchesControls(event: MotionEvent): Boolean {
        val bar = findViewById<View>(androidx.media3.ui.R.id.exo_bottom_bar) ?: return false
        // Flutter can render this view through a transformed/virtual display. Raw screen coordinates
        // and getGlobalVisibleRect can be clipped to the former portrait window after rotation.
        val bounds = Rect(0, 0, bar.width, bar.height)
        offsetDescendantRectToMyCoords(bar, bounds)
        return bar.isShown && bounds.contains(event.x.toInt(), event.y.toInt())
    }

    private fun snapshot(): SeekStart? {
        val current = player ?: return null
        if (!current.isCommandAvailable(Player.COMMAND_GET_TIMELINE) ||
            !current.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM) || current.isPlayingAd) return null
        val timeline = current.currentTimeline
        if (timeline.isEmpty || (timeline.windowCount > 1 && !current.isCommandAvailable(Player.COMMAND_SEEK_TO_MEDIA_ITEM))) return null
        val window = Timeline.Window()
        val durations = (0 until timeline.windowCount).map { index ->
            timeline.getWindow(index, window)
            if (!window.isSeekable || window.isLive) return null
            window.durationMs
        }
        val total = BilibiliSeekGesture.totalDuration(durations) ?: return null
        val position = BilibiliSeekGesture.globalPosition(durations, current.currentMediaItemIndex, current.currentPosition) ?: return null
        return SeekStart(current, durations, position, total)
    }

    private fun commitSeek() {
        val start = seekStart ?: return
        val target = seekTarget ?: return
        // A part/video change, error or loss of seek permission cancels the pending seek.
        if (player !== start.player || snapshot()?.durations != start.durations) return
        val destination = BilibiliSeekGesture.destination(start.durations, target) ?: return
        start.player.seekTo(destination.index, destination.positionMs)
        // Seeking never calls play/pause: preserve the user's current playback state.
        showController()
        showSeekFeedback(start, target)
        postDelayed(hideFeedback, 800)
    }

    private fun togglePlayback() {
        val current = player ?: return
        if (current.mediaItemCount == 0 || !current.isCommandAvailable(Player.COMMAND_PLAY_PAUSE)) return
        val pausing = current.playWhenReady
        if (pausing) current.pause() else {
            if (current.playbackState == Player.STATE_ENDED) current.seekToDefaultPosition()
            current.play()
        }
        showController()
        showFeedback(context.getString(if (pausing) R.string.bili_gesture_paused else R.string.bili_gesture_playing))
        postDelayed(hideFeedback, 600)
    }

    private fun showSeekFeedback(start: SeekStart, target: Long) {
        val delta = target - start.positionMs
        val direction = context.getString(if (delta < 0) R.string.bili_gesture_rewind else R.string.bili_gesture_forward)
        showFeedback("${clock(target)} / ${clock(start.totalMs)}\n$direction ${clock(abs(delta))}")
    }

    private fun showFeedback(message: String) {
        removeCallbacks(hideFeedback)
        feedback.text = message
        feedback.visibility = View.VISIBLE
    }

    fun resetGestures() {
        val cancel = MotionEvent.obtain(0, 0, MotionEvent.ACTION_CANCEL, 0f, 0f, 0)
        detector.onTouchEvent(cancel)
        cancel.recycle()
        cancelled = true
        seekStart = null
        seekTarget = null
        removeCallbacks(hideFeedback)
        hideFeedback.run()
        parent?.requestDisallowInterceptTouchEvent(false)
    }

    private fun cancelDetector(event: MotionEvent) {
        val cancel = MotionEvent.obtain(event)
        cancel.action = MotionEvent.ACTION_CANCEL
        detector.onTouchEvent(cancel)
        cancel.recycle()
    }

    override fun onDetachedFromWindow() {
        resetGestures()
        super.onDetachedFromWindow()
    }

    private fun dp(value: Int) = (resources.displayMetrics.density * value).toInt()
    private fun clock(ms: Long): String {
        val seconds = ms.coerceAtLeast(0) / 1000
        val minutes = seconds / 60
        val tail = (seconds % 60).toString().padStart(2, '0')
        return if (minutes >= 60) "${minutes / 60}:${(minutes % 60).toString().padStart(2, '0')}:$tail"
            else "${minutes.toString().padStart(2, '0')}:$tail"
    }
}
