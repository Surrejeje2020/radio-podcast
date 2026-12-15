package com.rossradio.app.playback

import android.media.audiofx.AudioEffect
import android.media.audiofx.DynamicsProcessing
import android.media.audiofx.LoudnessEnhancer
import android.os.Build

/**
 * "Even volume" for spoken podcasts: a compressor that lifts quiet voices and a
 * limiter that keeps loud parts from clipping. It is an approximation, not a
 * studio normalisation. Before Android 9 only a fixed gain is available.
 */
class VoiceBoost {
    private var effect: AudioEffect? = null
    private var sessionId = 0

    /** Turns the effect on or off for the player's audio session. */
    fun apply(audioSessionId: Int, enabled: Boolean) {
        if (audioSessionId != sessionId) {
            release()
            sessionId = audioSessionId
        }
        if (audioSessionId == 0) return
        if (effect == null && enabled) effect = runCatching { create(audioSessionId) }.getOrNull()
        runCatching { effect?.enabled = enabled }
    }

    fun release() {
        runCatching { effect?.release() }
        effect = null
    }

    private fun create(session: Int): AudioEffect {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            return LoudnessEnhancer(session).apply { setTargetGain(600) } // +6 dB
        }
        val config = DynamicsProcessing.Config.Builder(
            DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION,
            2,
            /* preEqInUse = */ false, 0,
            /* mbcInUse = */ true, 1,
            /* postEqInUse = */ false, 0,
            /* limiterInUse = */ true,
        ).build()
        return DynamicsProcessing(0, session, config).apply {
            val mbc = DynamicsProcessing.Mbc(true, true, 1)
            mbc.setBand(
                0,
                DynamicsProcessing.MbcBand(
                    /* enabled = */ true,
                    /* cutoffFrequency = */ 20_000f,
                    /* attackTime = */ 5f,
                    /* releaseTime = */ 120f,
                    /* ratio = */ 3f,
                    /* threshold = */ -30f,
                    /* kneeWidth = */ 6f,
                    /* noiseGateThreshold = */ -90f,
                    /* expanderRatio = */ 1f,
                    /* preGain = */ 0f,
                    /* postGain = */ 10f,
                ),
            )
            setMbcAllChannelsTo(mbc)
            setLimiterAllChannelsTo(
                DynamicsProcessing.Limiter(
                    /* inUse = */ true,
                    /* enabled = */ true,
                    /* linkGroup = */ 0,
                    /* attackTime = */ 1f,
                    /* releaseTime = */ 60f,
                    /* ratio = */ 10f,
                    /* threshold = */ -2f,
                    /* postGain = */ 0f,
                ),
            )
        }
    }
}
