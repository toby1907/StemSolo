package com.stemsolo.app.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * Curated studio vocal mixing presets that transform dry phone-mic recordings into polished,
 * mix-ready vocals matching mastered instrumentals.
 */
enum class VocalFxPreset(
    val label: String,
    val subtitle: String,
    val defaultReverb: Float,
    val defaultClarity: Float,
    val defaultCompression: Float,
    val roomSize: Float,
    val damping: Float,
    val preDelayMs: Float,
    val warmLowDb: Float,
    val mudCutDb: Float,
    val presenceDb: Float,
    val airDb: Float,
    val compRatio: Float,
    val compThresholdDb: Float
) {
    STUDIO_POP(
        label = "Studio Pop",
        subtitle = "Crisp presence, smooth compression & silky plate reverb",
        defaultReverb = 0.24f,
        defaultClarity = 0.72f,
        defaultCompression = 0.70f,
        roomSize = 0.62f,
        damping = 0.45f,
        preDelayMs = 24f,
        warmLowDb = 0.5f,
        mudCutDb = -2.8f,
        presenceDb = 3.4f,
        airDb = 2.6f,
        compRatio = 3.8f,
        compThresholdDb = -18f
    ),
    WARM_RNB(
        label = "Warm R&B",
        subtitle = "Velvety warmth, lush hall space & glued dynamics",
        defaultReverb = 0.34f,
        defaultClarity = 0.58f,
        defaultCompression = 0.78f,
        roomSize = 0.74f,
        damping = 0.36f,
        preDelayMs = 30f,
        warmLowDb = 2.0f,
        mudCutDb = -2.2f,
        presenceDb = 2.2f,
        airDb = 2.8f,
        compRatio = 4.2f,
        compThresholdDb = -19f
    ),
    ARENA_LIVE(
        label = "Arena Hall",
        subtitle = "Wide stadium tail with bright vocal sheen",
        defaultReverb = 0.44f,
        defaultClarity = 0.78f,
        defaultCompression = 0.72f,
        roomSize = 0.84f,
        damping = 0.28f,
        preDelayMs = 38f,
        warmLowDb = 0.8f,
        mudCutDb = -2.6f,
        presenceDb = 3.6f,
        airDb = 3.2f,
        compRatio = 3.6f,
        compThresholdDb = -18f
    ),
    CRISP_TIGHT(
        label = "Tight Booth",
        subtitle = "Punchy, forward vocal with tight studio room",
        defaultReverb = 0.10f,
        defaultClarity = 0.82f,
        defaultCompression = 0.84f,
        roomSize = 0.34f,
        damping = 0.65f,
        preDelayMs = 12f,
        warmLowDb = 1.0f,
        mudCutDb = -3.2f,
        presenceDb = 3.8f,
        airDb = 2.0f,
        compRatio = 4.8f,
        compThresholdDb = -20f
    ),
    RAW(
        label = "Dry / Off",
        subtitle = "Unprocessed raw microphone audio (A/B compare)",
        defaultReverb = 0f,
        defaultClarity = 0f,
        defaultCompression = 0f,
        roomSize = 0f,
        damping = 0.5f,
        preDelayMs = 0f,
        warmLowDb = 0f,
        mudCutDb = 0f,
        presenceDb = 0f,
        airDb = 0f,
        compRatio = 1f,
        compThresholdDb = 0f
    )
}

/**
 * Live parameters for [VocalFxProcessor], shared between real-time playback and cover export.
 */
data class VocalFxSettings(
    val preset: VocalFxPreset = VocalFxPreset.STUDIO_POP,
    val reverbMix: Float = VocalFxPreset.STUDIO_POP.defaultReverb,
    val clarity: Float = VocalFxPreset.STUDIO_POP.defaultClarity,
    val compression: Float = VocalFxPreset.STUDIO_POP.defaultCompression,
    val mixGlueEnabled: Boolean = true
) {
    val isBypassed: Boolean
        get() = preset == VocalFxPreset.RAW

    companion object {
        fun fromPreset(preset: VocalFxPreset, mixGlueEnabled: Boolean = preset != VocalFxPreset.RAW): VocalFxSettings {
            return VocalFxSettings(
                preset = preset,
                reverbMix = preset.defaultReverb,
                clarity = preset.defaultClarity,
                compression = preset.defaultCompression,
                mixGlueEnabled = mixGlueEnabled
            )
        }
    }
}

/**
 * Real-time, zero-allocation Studio Vocal FX & Mix Glue DSP chain.
 *
 * Processing stages:
 * 1. **95 Hz 2nd-order High-Pass Filter** — eliminates phone handling rumble & breath pops.
 * 2. **4-Band Studio Vocal EQ** — warm low shelf (190 Hz), boxy mud cut (280 Hz),
 *    condenser-style presence peak (3.5 kHz), and silky air shelf (9.5 kHz).
 * 3. **Soft-Knee Noise Gate** — gently tames bedroom hiss between vocal lines without harsh chopping.
 * 4. **Optical-Style Vocal Compressor + Auto Makeup** — evens out whisper-to-belt dynamics so the
 *    voice sits steadily inside a mastered beat.
 * 5. **True-Stereo Algorithmic Plate/Hall Reverb with Pre-Delay & Return HPF** — places the dry
 *    mono voice into a lush stereo space that blends seamlessly with stereo instrumentals.
 * 6. **Sidechain Mix Glue Envelope** — outputs a smooth `[0..1]` vocal-presence signal so the
 *    mixer can gently carve ~1.8 dB of pocket in the backing track while the singer is active,
 *    plus warm tanh master bus soft-clipping.
 */
class VocalFxProcessor(private val sampleRate: Int) {

    private var currentSettings: VocalFxSettings = VocalFxSettings()

    // Biquad EQ filters (mono vocal path before stereo reverb)
    private val hpf = BiquadFilter()
    private val warmBand = BiquadFilter()
    private val mudBand = BiquadFilter()
    private val presenceBand = BiquadFilter()
    private val airShelf = BiquadFilter()

    // Reverb return high-pass filters so reverb tail never muddies the low end
    private val revHpfL = BiquadFilter()
    private val revHpfR = BiquadFilter()

    // Envelope states for noise gate, compressor, and sidechain mix-glue ducking
    private var gateEnv = 0f
    private var gateGain = 1f
    private var compEnv = 0f
    private var duckEnv = 0f

    private val gateAttackCoeff = timeToCoeff(0.004f, sampleRate)
    private val gateReleaseCoeff = timeToCoeff(0.110f, sampleRate)
    private val gateSmoothCoeff = timeToCoeff(0.025f, sampleRate)
    private val compAttackCoeff = timeToCoeff(0.008f, sampleRate)
    private val compReleaseCoeff = timeToCoeff(0.120f, sampleRate)
    private val duckAttackCoeff = timeToCoeff(0.015f, sampleRate)
    private val duckReleaseCoeff = timeToCoeff(0.240f, sampleRate)

    // Pre-delay line (up to 60 ms)
    private val maxPreDelaySamples = ((sampleRate * 0.065f).toInt()).coerceAtLeast(64)
    private val preDelayBuf = FloatArray(maxPreDelaySamples)
    private var preDelayPos = 0
    private var preDelaySamples = 0

    // True-stereo Schroeder / Freeverb-inspired parallel damped combs + series allpass diffusers
    // Prime-ish lengths scaled from 44.1 kHz, offset by +23 samples on Right for wide stereo image
    private val combsL = Array(4) { i -> CombFilter(scaleDelay(COMB_DELAYS_44K[i], sampleRate)) }
    private val combsR = Array(4) { i -> CombFilter(scaleDelay(COMB_DELAYS_44K[i] + STEREO_SPREAD, sampleRate)) }
    private val allpassesL = Array(2) { i -> AllpassFilter(scaleDelay(ALLPASS_DELAYS_44K[i], sampleRate)) }
    private val allpassesR = Array(2) { i -> AllpassFilter(scaleDelay(ALLPASS_DELAYS_44K[i] + STEREO_SPREAD, sampleRate)) }

    // Tiny Haas-free stereo sheen micro-delay (11 ms) blended lightly with wet path for studio polish
    private val microWidthDelay = FloatArray(scaleDelay(480, sampleRate))
    private var microWidthPos = 0

    // Output registers (zero-alloc return per sample)
    var outL: Float = 0f
        private set
    var outR: Float = 0f
        private set

    /**
     * Smooth `[0f..1f]` gain multiplier to apply to the backing track for subtle sidechain pocket.
     * `1.0f` when silent or when Mix Glue is off; gently ducks down to ~`0.82f` (-1.7 dB) while singing.
     */
    var backingDuckGain: Float = 1f
        private set

    init {
        configure(currentSettings)
    }

    fun configure(settings: VocalFxSettings) {
        currentSettings = settings
        val p = settings.preset
        val sr = sampleRate.toFloat().coerceAtLeast(8000f)

        // 1. Sub-rumble HPF at 95 Hz
        hpf.setHighPass(sr, freq = 95f, q = 0.707f)

        // 2. Studio 4-band vocal EQ scaled by clarity
        val clarityScale = settings.clarity.coerceIn(0f, 1.25f)
        warmBand.setPeaking(sr, freq = 190f, q = 1.0f, gainDb = p.warmLowDb * (0.4f + 0.6f * clarityScale))
        mudBand.setPeaking(sr, freq = 285f, q = 1.25f, gainDb = p.mudCutDb * clarityScale)
        presenceBand.setPeaking(sr, freq = 3500f, q = 1.05f, gainDb = p.presenceDb * clarityScale)
        airShelf.setHighShelf(sr, freq = 9500f, gainDb = p.airDb * clarityScale)

        // 3. Reverb return HPF at 240 Hz (keeps reverb tail airy and out of bass/kick)
        revHpfL.setHighPass(sr, freq = 240f, q = 0.707f)
        revHpfR.setHighPass(sr, freq = 240f, q = 0.707f)

        // 4. Reverb room feedback & high-frequency damping
        val feedback = (0.72f + p.roomSize.coerceIn(0f, 1f) * 0.21f).coerceIn(0.65f, 0.94f)
        val damp = p.damping.coerceIn(0.1f, 0.85f)
        for (i in 0 until 4) {
            combsL[i].feedback = feedback
            combsL[i].damp = damp
            combsR[i].feedback = feedback
            combsR[i].damp = damp
        }
        preDelaySamples = ((p.preDelayMs * sr) / 1000f).toInt().coerceIn(0, maxPreDelaySamples - 1)
    }

    fun reset() {
        hpf.reset()
        warmBand.reset()
        mudBand.reset()
        presenceBand.reset()
        airShelf.reset()
        revHpfL.reset()
        revHpfR.reset()
        gateEnv = 0f
        gateGain = 1f
        compEnv = 0f
        duckEnv = 0f
        preDelayBuf.fill(0f)
        preDelayPos = 0
        microWidthDelay.fill(0f)
        microWidthPos = 0
        combsL.forEach { it.reset() }
        combsR.forEach { it.reset() }
        allpassesL.forEach { it.reset() }
        allpassesR.forEach { it.reset() }
        outL = 0f
        outR = 0f
        backingDuckGain = 1f
    }

    /**
     * Processes one stereo input vocal frame (normalized `[-1f..1f]`) and writes stereo output
     * to [outL], [outR] plus sidechain pocket multiplier to [backingDuckGain].
     */
    fun processSample(inL: Float, inR: Float) {
        val settings = currentSettings
        if (settings.isBypassed) {
            outL = inL
            outR = inR
            backingDuckGain = 1f
            return
        }

        // Collapse mic take to clean mono center before EQ/comp, then expand into lush stereo reverb
        var x = 0.5f * (inL + inR)

        // 1. High-pass rumble filter
        x = hpf.process(x)

        // 2. Soft-knee Noise Gate (only attenuates background room noise in quiet pauses)
        val absX = abs(x)
        val gCoeff = if (absX > gateEnv) gateAttackCoeff else gateReleaseCoeff
        gateEnv = gCoeff * gateEnv + (1f - gCoeff) * absX
        val targetGate = if (gateEnv >= GATE_OPEN_THRESH) {
            1f
        } else if (gateEnv <= GATE_CLOSE_THRESH) {
            GATE_FLOOR_GAIN
        } else {
            val t = (gateEnv - GATE_CLOSE_THRESH) / (GATE_OPEN_THRESH - GATE_CLOSE_THRESH)
            GATE_FLOOR_GAIN + t * (1f - GATE_FLOOR_GAIN)
        }
        gateGain = gateSmoothCoeff * gateGain + (1f - gateSmoothCoeff) * targetGate
        x *= gateGain

        // 3. Studio 4-band Vocal EQ
        x = warmBand.process(x)
        x = mudBand.process(x)
        x = presenceBand.process(x)
        x = airShelf.process(x)

        // 4. Optical-style Vocal Compressor + Automatic Makeup Gain
        val compAmount = settings.compression.coerceIn(0f, 1f)
        if (compAmount > 0.01f) {
            val level = abs(x)
            val cCoeff = if (level > compEnv) compAttackCoeff else compReleaseCoeff
            compEnv = cCoeff * compEnv + (1f - cCoeff) * level

            val levelDb = linearToDb(compEnv)
            val threshDb = settings.preset.compThresholdDb
            val ratio = 1f + (settings.preset.compRatio - 1f) * compAmount
            val kneeDb = 6f
            val overDb = levelDb - threshDb

            val gainReductionDb = when {
                overDb <= -kneeDb * 0.5f -> 0f
                overDb >= kneeDb * 0.5f -> overDb * (1f - 1f / ratio)
                else -> {
                    val u = overDb + kneeDb * 0.5f
                    (1f - 1f / ratio) * (u * u) / (2f * kneeDb)
                }
            }
            // Smooth musical auto-makeup so vocal loudness sits right in the commercial pocket
            val makeupDb = (3.8f * compAmount)
            val compGain = dbToLinear(makeupDb - gainReductionDb)
            x *= compGain
        }

        // Gentle vocal saturation (adds subtle harmonic presence, prevents harsh mic spikes)
        val dryVocal = softClip(x * 1.05f)

        // 5. True-Stereo Pre-Delayed Algorithmic Plate/Hall Reverb
        val reverbMix = settings.reverbMix.coerceIn(0f, 0.70f)
        preDelayBuf[preDelayPos] = dryVocal
        val readPreIdx = (preDelayPos - preDelaySamples + maxPreDelaySamples) % maxPreDelaySamples
        val preDelayed = preDelayBuf[readPreIdx]
        preDelayPos = (preDelayPos + 1) % maxPreDelaySamples

        val revInput = preDelayed * 0.28f
        var wetL = 0f
        var wetR = 0f
        for (i in 0 until 4) {
            wetL += combsL[i].process(revInput)
            wetR += combsR[i].process(revInput)
        }
        for (i in 0 until 2) {
            wetL = allpassesL[i].process(wetL)
            wetR = allpassesR[i].process(wetR)
        }
        wetL = revHpfL.process(wetL)
        wetR = revHpfR.process(wetR)

        // Subtle micro stereo sheen on the wet send so vocal feels studio-wide without phasey flanging
        val delayedSide = microWidthDelay[microWidthPos]
        microWidthDelay[microWidthPos] = dryVocal
        microWidthPos = (microWidthPos + 1) % microWidthDelay.size
        val subtleSpace = reverbMix * 0.14f

        val dryMix = 1f - reverbMix * 0.25f
        val wetGain = reverbMix * 1.15f
        outL = dryVocal * dryMix + wetL * wetGain + delayedSide * subtleSpace
        outR = dryVocal * dryMix + wetR * wetGain - delayedSide * subtleSpace

        // 6. Sidechain Mix Glue envelope (smoothly carves ~1.8 dB pocket in backing while singing)
        if (settings.mixGlueEnabled) {
            val vAbs = abs(dryVocal)
            val dCoeff = if (vAbs > duckEnv) duckAttackCoeff else duckReleaseCoeff
            duckEnv = dCoeff * duckEnv + (1f - dCoeff) * vAbs
            val duckFactor = ((duckEnv - 0.03f) / 0.22f).coerceIn(0f, 1f)
            backingDuckGain = 1f - duckFactor * 0.19f
        } else {
            backingDuckGain = 1f
        }
    }

    private class BiquadFilter {
        private var b0 = 1f
        private var b1 = 0f
        private var b2 = 0f
        private var a1 = 0f
        private var a2 = 0f
        private var z1 = 0f
        private var z2 = 0f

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

        fun setHighPass(sr: Float, freq: Float, q: Float) {
            val w0 = (2.0 * PI * freq.coerceIn(20f, sr * 0.45f) / sr)
            val cosW = cos(w0)
            val alpha = sin(w0) / (2.0 * q)
            val a0 = 1.0 + alpha
            b0 = (((1.0 + cosW) * 0.5) / a0).toFloat()
            b1 = (-(1.0 + cosW) / a0).toFloat()
            b2 = (((1.0 + cosW) * 0.5) / a0).toFloat()
            a1 = ((-2.0 * cosW) / a0).toFloat()
            a2 = ((1.0 - alpha) / a0).toFloat()
        }

        fun setPeaking(sr: Float, freq: Float, q: Float, gainDb: Float) {
            if (abs(gainDb) < 0.05f) {
                b0 = 1f; b1 = 0f; b2 = 0f; a1 = 0f; a2 = 0f
                return
            }
            val a = 10.0.pow(gainDb / 40.0)
            val w0 = (2.0 * PI * freq.coerceIn(20f, sr * 0.45f) / sr)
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
            val w0 = (2.0 * PI * freq.coerceIn(20f, sr * 0.45f) / sr)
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

    private class CombFilter(size: Int) {
        private val buf = FloatArray(size.coerceAtLeast(16))
        private var idx = 0
        private var filterStore = 0f
        var feedback = 0.80f
        var damp = 0.40f

        fun reset() {
            buf.fill(0f)
            idx = 0
            filterStore = 0f
        }

        fun process(input: Float): Float {
            val output = buf[idx]
            filterStore = output * (1f - damp) + filterStore * damp
            buf[idx] = input + filterStore * feedback
            idx++
            if (idx >= buf.size) idx = 0
            return output
        }
    }

    private class AllpassFilter(size: Int) {
        private val buf = FloatArray(size.coerceAtLeast(16))
        private var idx = 0

        fun reset() {
            buf.fill(0f)
            idx = 0
        }

        fun process(input: Float): Float {
            val bufOut = buf[idx]
            val output = -input + bufOut
            buf[idx] = input + bufOut * 0.5f
            idx++
            if (idx >= buf.size) idx = 0
            return output
        }
    }

    companion object {
        // Tail duration (seconds) after the vocal take ends during which reverb rings out naturally
        const val REVERB_TAIL_SECONDS = 2.0f

        private val COMB_DELAYS_44K = intArrayOf(1116, 1188, 1356, 1557)
        private val ALLPASS_DELAYS_44K = intArrayOf(556, 441)
        private const val STEREO_SPREAD = 23

        // Gentle soft-knee gate thresholds (-44 dB close, -35 dB open, max -15 dB floor)
        private const val GATE_CLOSE_THRESH = 0.0063f
        private const val GATE_OPEN_THRESH = 0.0178f
        private const val GATE_FLOOR_GAIN = 0.18f

        fun scaleDelay(samples44k: Int, sampleRate: Int): Int {
            return ((samples44k.toLong() * sampleRate) / 44100L).toInt().coerceAtLeast(16)
        }

        fun timeToCoeff(seconds: Float, sampleRate: Int): Float {
            val denom = max(1f, seconds * sampleRate)
            return exp(-1.0 / denom).toFloat()
        }

        fun linearToDb(linear: Float): Float {
            return (20.0 * ln(max(linear.toDouble(), 1e-6)) / ln(10.0)).toFloat()
        }

        fun dbToLinear(db: Float): Float {
            return 10.0.pow(db / 20.0).toFloat()
        }

        /**
         * Warm analog-style soft limiter on normalized `[-1..1]` audio so combined stems + vocal
         * glue cleanly without harsh digital clipping.
         */
        fun softClip(x: Float): Float {
            return if (abs(x) <= 0.82f) {
                x
            } else {
                val sign = if (x >= 0f) 1f else -1f
                val excess = (abs(x) - 0.82f) / 0.18f
                sign * (0.82f + 0.18f * tanh(excess.toDouble()).toFloat())
            }
        }
    }
}
