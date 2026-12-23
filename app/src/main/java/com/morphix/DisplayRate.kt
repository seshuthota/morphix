package com.morphix

import android.app.Activity
import android.os.Handler
import android.os.Looper

/** One mode of the display, without the Android class so the choice can be tested. */
internal data class RateMode(val id: Int, val width: Int, val height: Int, val hz: Float)

/**
 * The mode to ask for: the fastest at the current resolution, up to [MAX_HZ]. Null when nothing is
 * faster than the usual 60, so the system's own choice stands.
 */
internal fun fastMode(current: RateMode, modes: List<RateMode>): RateMode? = modes
    .filter { it.width == current.width && it.height == current.height && it.hz in MIN_HZ..MAX_HZ }
    .maxByOrNull { it.hz }

/**
 * Asks for a fast display while the user may be scrolling. Some phones keep an app at 60 Hz unless it
 * asks. While a video plays untouched the request is dropped, because it would only use battery.
 * The phone's own refresh rate setting and battery saver still win.
 */
internal class DisplayRate(private val activity: Activity) {
    private val handler = Handler(Looper.getMainLooper())
    private val rest = Runnable {
        touched = false
        apply()
    }
    private var playing = false
    private var touched = false

    fun onPlaying(isPlaying: Boolean) {
        playing = isPlaying
        apply()
    }

    fun onTouch() {
        handler.removeCallbacks(rest)
        handler.postDelayed(rest, REST_AFTER_MS)
        if (touched) return
        touched = true
        apply()
    }

    fun stop() = handler.removeCallbacks(rest)

    private fun apply() {
        val wanted = if (playing && !touched) 0 else fastModeId()
        val attributes = activity.window.attributes
        if (attributes.preferredDisplayModeId == wanted) return
        attributes.preferredDisplayModeId = wanted
        activity.window.attributes = attributes
    }

    @Suppress("DEPRECATION")
    private fun fastModeId(): Int {
        val display = activity.windowManager.defaultDisplay ?: return 0
        val current = display.mode
        return fastMode(current.toRate(), display.supportedModes.map { it.toRate() })?.id ?: 0
    }

    private fun android.view.Display.Mode.toRate() = RateMode(modeId, physicalWidth, physicalHeight, refreshRate)

    private companion object {
        /** Long enough for a fling to come to rest. */
        const val REST_AFTER_MS = 4_000L
    }
}

private const val MIN_HZ = 61f
private const val MAX_HZ = 121f
