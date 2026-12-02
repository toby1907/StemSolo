package com.stemsolo.app.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Curated speaker & headphone tone-shaping presets for the 3-band Master EQ.
 */
enum class MasterEqPreset(
    val label: String,
    val bassDb: Float,
    val midDb: Float,
    val trebleDb: Float
) {
    FLAT("Flat", 0f, 0f, 0f),
    BASS_BOOST("Bass Boost", 5.0f, -1.0f, 1.5f),
    BRIGHT_POP("Bright Pop", 2.0f, 0.5f, 4.5f),
    WARM_ACOUSTIC("Warm Acoustic", 3.0f, 1.5f, -1.5f),
    CLUB_V("Club V", 4.5f, -2.5f, 3.5f)
}

/**
 * Live 3-band Master EQ state shared between [StemAudioPlayer] and [AudioExporter] / [WavFileWriter].
 */
data class MasterEqSettings(
    val bassDb: Float = 0f,
    val midDb: Float = 0f,
    val trebleDb: Float = 0f,
    val preset: MasterEqPreset? = MasterEqPreset.FLAT
) {
    val isFlat: Boolean
        get() = abs(bassDb) < 0.05f && abs(midDb) < 0.05f && abs(trebleDb) < 0.05f

    val hasBoost: Boolean
        get() = bassDb > 0.05f || midDb > 0.05f || trebleDb > 0.05f

    val summaryLabel: String
        get() = preset?.label ?: "Custom"

    companion object {
        const val MIN_DB = -9f
        const val MAX_DB = 9f

        fun clampDb(db: Float): Float = db.coerceIn(MIN_DB, MAX_DB)

        fun fromPreset(preset: MasterEqPreset): MasterEqSettings = MasterEqSettings(
            bassDb = preset.bassDb,
            midDb = preset.midDb,
            trebleDb = preset.trebleDb,
            preset = preset
        )

        fun formatDb(db: Float): String {
            val clamped = clampDb(db)
            return when {
                clamped > 0.05f -> String.format("+%.1f dB", clamped)
                clamped < -0.05f -> String.format("%.1f dB", clamped)
                else -> "0.0 dB"
            }
        }
    }
}

/**
 * Zero-allocation stereo 3-band Master EQ (120 Hz Low Shelf • 1 kHz Mid Peak • 7.5 kHz High Shelf).
 *
 * When [MasterEqSettings.isFlat] is true, acts as a zero-overhead pass-through.
 */
class MasterEqProcessor(private val sampleRate: Int) {

    private var settings: MasterEqSettings = MasterEqSettings()

    private val lowL = StereoBiquad()
    private val lowR = StereoBiquad()
    private val midL = StereoBiquad()
    private val midR = StereoBiquad()
    private val highL = StereoBiquad()
    private val highR = StereoBiquad()

    var outL: Float = 0f
        private set
    var outR: Float = 0f
        private set

    init {
        configure(settings)
    }

    fun configure(newSettings: MasterEqSettings) {
        settings = newSettings
        val sr = sampleRate.toFloat().coerceAtLeast(8000f)
        lowL.setLowShelf(sr, freq = 120f, gainDb = MasterEqSettings.clampDb(newSettings.bassDb))
        lowR.copyCoeffsFrom(lowL)
        midL.setPeaking(sr, freq = 1000f, q = 0.85f, gainDb = MasterEqSettings.clampDb(newSettings.midDb))
        midR.copyCoeffsFrom(midL)
        highL.setHighShelf(sr, freq = 7500f, gainDb = MasterEqSettings.clampDb(newSettings.trebleDb))
        highR.copyCoeffsFrom(highL)
    }

    fun reset() {
        lowL.reset(); lowR.reset()
        midL.reset(); midR.reset()
        highL.reset(); highR.reset()
        outL = 0f
        outR = 0f
    }

    /**
     * Processes one normalized stereo sample (`[-1f..1f]`) into [outL] and [outR].
     */
    fun processSample(inL: Float, inR: Float) {
        if (settings.isFlat) {
            outL = inL
            outR = inR
            return
        }
        var l = lowL.process(inL)
        var r = lowR.process(inR)
        l = midL.process(l)
        r = midR.process(r)
        l = highL.process(l)
        r = highR.process(r)

        if (settings.hasBoost) {
            l = VocalFxProcessor.softClip(l)
            r = VocalFxProcessor.softClip(r)
        }
        outL = l
        outR = r
    }

    private class StereoBiquad {
        var b0 = 1f; var b1 = 0f; var b2 = 0f
        var a1 = 0f; var a2 = 0f
        private var z1 = 0f
        private var z2 = 0f

        fun copyCoeffsFrom(other: StereoBiquad) {
            b0 = other.b0; b1 = other.b1; b2 = other.b2
            a1 = other.a1; a2 = other.a2
        }

        fun reset() {
            z1 = 0f
            z2 = 0f
        }

        fun process(x: Float): Float {
            val y = b0 * x + z1
            z1 = b1 * x - a1 * y + z2
            z2 = b2 * x - a2 * y
            return y
        }

        fun setLowShelf(sr: Float, freq: Float, gainDb: Float) {
            if (abs(gainDb) < 0.05f) {
                b0 = 1f; b1 = 0f; b2 = 0f; a1 = 0f; a2 = 0f
                return
            }
            val a = 10.0.pow(gainDb / 40.0)
            val w0 = 2.0 * PI * freq.coerceIn(20f, sr * 0.45f) / sr
            val cosW = cos(w0)
            val sinW = sin(w0)
            val alpha = sinW * 0.5 * sqrt((a + 1.0 / a) * (1.0 / 0.9 - 1.0) + 2.0)
            val twoSqrtAAlpha = 2.0 * sqrt(a) * alpha
            val a0 = (a + 1.0) + (a - 1.0) * cosW + twoSqrtAAlpha
            b0 = ((a * ((a + 1.0) - (a - 1.0) * cosW + twoSqrtAAlpha)) / a0).toFloat()
            b1 = ((2.0 * a * ((a - 1.0) - (a + 1.0) * cosW)) / a0).toFloat()
            b2 = ((a * ((a + 1.0) - (a - 1.0) * cosW - twoSqrtAAlpha)) / a0).toFloat()
            a1 = ((-2.0 * ((a - 1.0) + (a + 1.0) * cosW)) / a0).toFloat()
            a2 = (((a + 1.0) + (a - 1.0) * cosW - twoSqrtAAlpha) / a0).toFloat()
        }

        fun setPeaking(sr: Float, freq: Float, q: Float, gainDb: Float) {
            if (abs(gainDb) < 0.05f) {
                b0 = 1f; b1 = 0f; b2 = 0f; a1 = 0f; a2 = 0f
                return
            }
            val a = 10.0.pow(gainDb / 40.0)
            val w0 = 2.0 * PI * freq.coerceIn(20f, sr * 0.45f) / sr
            val cosW = cos(w0)
            val alpha = sin(w0) / (2.0 * q)
            val a0 = 1.0 + alpha / a
            b0 = ((1.0 + alpha * a) / a0).toFloat()
            b1 = ((-2.0 * cosW) / a0).toFloat()
            b2 = ((1.0 - alpha * a) / a0).toFloat()
            a1 = ((-2.0 * cosW) / a0).toFloat()
            a2 = ((1.0 - alpha / a) / a0).toFloat()
        }

        fun setHighShelf(sr: Float, freq: Float, gainDb: Float) {
            if (abs(gainDb) < 0.05f) {
                b0 = 1f; b1 = 0f; b2 = 0f; a1 = 0f; a2 = 0f
                return
            }
            val a = 10.0.pow(gainDb / 40.0)
            val w0 = 2.0 * PI * freq.coerceIn(20f, sr * 0.45f) / sr
            val cosW = cos(w0)
            val sinW = sin(w0)
            val alpha = sinW * 0.5 * sqrt((a + 1.0 / a) * (1.0 / 0.9 - 1.0) + 2.0)
            val twoSqrtAAlpha = 2.0 * sqrt(a) * alpha
            val a0 = (a + 1.0) - (a - 1.0) * cosW + twoSqrtAAlpha
            b0 = ((a * ((a + 1.0) + (a - 1.0) * cosW + twoSqrtAAlpha)) / a0).toFloat()
            b1 = ((-2.0 * a * ((a - 1.0) + (a + 1.0) * cosW)) / a0).toFloat()
            b2 = ((a * ((a + 1.0) + (a - 1.0) * cosW - twoSqrtAAlpha)) / a0).toFloat()
            a1 = ((2.0 * ((a - 1.0) - (a + 1.0) * cosW)) / a0).toFloat()
            a2 = (((a + 1.0) - (a - 1.0) * cosW - twoSqrtAAlpha) / a0).toFloat()
        }
    }
}
