package com.rossradio.app.playback

import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.LoadControl

/**
 * Keeps reading a live station while it is paused, up to about 30 minutes, so
 * Play carries on from where it was paused instead of jumping to what is on
 * air now. Episodes buffer as usual.
 */
@androidx.annotation.OptIn(markerClass = [androidx.media3.common.util.UnstableApi::class])
class RadioLoadControl : DefaultLoadControl() {

    /** Set by the player service: true while a live station is the current item. */
    @Volatile
    var timeShift = false

    override fun shouldContinueLoading(parameters: LoadControl.Parameters): Boolean {
        if (timeShift && parameters.bufferedDurationUs < MAX_SHIFT_US && allocator.totalBytesAllocated < MAX_BYTES) return true
        return super.shouldContinueLoading(parameters)
    }

    companion object {
        const val MAX_SHIFT_MS = 30 * 60 * 1000L
        private const val MAX_SHIFT_US = MAX_SHIFT_MS * 1000
        /** About 30 minutes of a 192 kbit/s stream. */
        private const val MAX_BYTES = 48 * 1024 * 1024
    }
}
