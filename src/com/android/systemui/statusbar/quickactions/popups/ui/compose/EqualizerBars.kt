/*
 * Copyright (C) 2026 Project PenguinOS
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.android.systemui.statusbar.quickactions.popups.ui.compose

import android.app.AppGlobals
import android.hardware.display.DisplayManager
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.media.audiofx.Visualizer
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.util.Log
import android.view.Display
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import com.android.systemui.media.controls.ui.view.AmbientRedraw
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

private const val TAG = "EqualizerBars"
private val MusicUsages =
    setOf(AudioAttributes.USAGE_MEDIA, AudioAttributes.USAGE_GAME, AudioAttributes.USAGE_UNKNOWN)
private const val BARS = 6

/** Every step redraws the window the bars sit in, so they move at 30 fps, not at the panel's rate. */
private const val STEP_MS = AmbientRedraw.FRAME_MS
private val Rise = 1f - exp(-STEP_MS / 80f)
private val Fall = 1f - exp(-STEP_MS / 50f)
private const val SETTLED = 0.004f

// Sizes as a share of the width.
private const val HEIGHT = 20f / 25.67f
private const val BAR = 2.67f / 25.67f
private const val PITCH = 4.6f / 25.67f

/** A bar shows gain * power^0.2 - rest of its band, measured from the iOS now playing bars. */
private class Band(val fromHz: Float, val toHz: Float, val gain: Float, val rest: Float)

private val Bands =
    arrayOf(
        Band(40f, 120f, 1.1f, 0.22f),
        Band(120f, 220f, 1.45f, 0.24f),
        Band(200f, 600f, 1.76f, 0.18f),
        Band(600f, 1_500f, 2.51f, 0.37f),
        Band(1_500f, 6_000f, 2.74f, 0.31f),
        Band(5_500f, 12_000f, 3.34f, 0.34f),
    )

/** Six bars, bass first, that shrink to dots in silence. */
@Composable
internal fun EqualizerBars(
    playing: Boolean,
    width: Dp,
    colors: Pair<Color, Color>,
    modifier: Modifier = Modifier,
    source: EqualizerSource = MusicLevels,
) {
    val displayOn by displayOn()
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val live = playing && displayOn && lifecycle.isAtLeast(Lifecycle.State.STARTED)
    DisposableEffect(source, live) {
        if (live) source.acquire()
        onDispose { if (live) source.release() }
    }
    val open by animateFloatAsState(if (playing) 1f else 0f, tween(200), label = "equalizer")
    Spacer(
        modifier.size(width = width, height = width * HEIGHT).drawWithCache {
            val brush =
                Brush.linearGradient(
                    listOf(colors.first, colors.second),
                    start = Offset.Zero,
                    end = Offset(size.width, size.height),
                )
            val bar = size.width * BAR
            onDrawBehind {
                val levels = source.levels
                for (i in 0 until BARS) {
                    val height = bar + (size.height - bar) * levels[i] * open
                    drawRoundRect(
                        brush = brush,
                        topLeft = Offset(i * size.width * PITCH, (size.height - height) / 2f),
                        size = Size(bar, height),
                        cornerRadius = CornerRadius(bar / 2f),
                    )
                }
            }
        }
    )
}

@Composable
private fun displayOn(): State<Boolean> {
    val context = LocalContext.current
    val view = LocalView.current
    return produceState(true, view) {
        val manager = context.getSystemService(DisplayManager::class.java)
        val update = { value = (view.display?.state ?: Display.STATE_ON) == Display.STATE_ON }
        val listener =
            object : DisplayManager.DisplayListener {
                override fun onDisplayAdded(displayId: Int) = Unit

                override fun onDisplayRemoved(displayId: Int) = Unit

                override fun onDisplayChanged(displayId: Int) = update()
            }
        manager.registerDisplayListener(listener, Handler(Looper.getMainLooper()))
        update()
        awaitDispose { manager.unregisterDisplayListener(listener) }
    }
}

/** Levels (0..1) shared by all bars on screen. Main thread only. */
internal abstract class EqualizerSource {
    protected val handler = Handler(Looper.getMainLooper())
    protected val targets = FloatArray(BARS)
    private var clients = 0
    private var stepping = false

    var levels by mutableStateOf(FloatArray(BARS))
        private set

    protected val inUse
        get() = clients > 0

    fun acquire() {
        if (clients++ == 0) start()
    }

    fun release() {
        if (--clients == 0) {
            stop()
            handler.removeCallbacks(step)
            stepping = false
        }
    }

    protected abstract fun start()

    protected abstract fun stop()

    /** Sets the next [targets]; false when they only change through [wake]. */
    protected open fun advance(): Boolean = false

    protected fun wake() {
        if (!stepping) {
            stepping = true
            handler.postDelayed(step, AmbientRedraw.untilNextFrame())
        }
    }

    private val step =
        object : Runnable {
            override fun run() {
                val more = advance()
                var moved = false
                val next = levels.copyOf()
                for (i in next.indices) {
                    val gap = targets[i] - next[i]
                    if (gap == 0f) continue
                    moved = true
                    next[i] =
                        if (abs(gap) < SETTLED) targets[i]
                        else next[i] + gap * (if (gap > 0f) Rise else Fall)
                }
                if (moved) levels = next
                stepping = more || moved
                if (stepping) handler.postDelayed(this, AmbientRedraw.untilNextFrame())
            }
        }
}

/**
 * The playing app's audio, through one Visualizer for the process. It listens to the app's session
 * and not to the output mix, which misses everything played through the spatializer.
 */
internal object MusicLevels : EqualizerSource() {
    private const val RELEASE_DELAY_MS = 2_000L
    private const val OUTPUT_MIX = 0

    // Creating and releasing the effect blocks for 15-20 ms.
    private val worker by lazy { Handler(HandlerThread(TAG).apply { start() }.looper) }
    private val audioManager by lazy {
        AppGlobals.getInitialApplication().getSystemService(AudioManager::class.java)!!
    }

    // Worker thread only.
    private var visualizer: Visualizer? = null
    private var session = OUTPUT_MIX
    private var following = false

    private val playback =
        object : AudioManager.AudioPlaybackCallback() {
            override fun onPlaybackConfigChanged(configs: List<AudioPlaybackConfiguration>) =
                follow(configs)
        }

    private val listener =
        object : Visualizer.OnDataCaptureListener {
            // The effect's own FFT has no window, which smears bass over the treble bins.
            override fun onWaveFormDataCapture(v: Visualizer?, waveform: ByteArray?, rate: Int) {
                val heights = barHeights(waveform ?: return, rate / 1000f)
                handler.post {
                    if (inUse && !heights.contentEquals(targets)) {
                        heights.copyInto(targets)
                        wake()
                    }
                }
            }

            override fun onFftDataCapture(v: Visualizer?, fft: ByteArray?, rate: Int) = Unit
        }

    private val close = Runnable {
        // Released, not disabled: another process may share the effect.
        audioManager.unregisterAudioPlaybackCallback(playback)
        following = false
        runCatching { visualizer?.release() }
        visualizer = null
    }

    override fun start() {
        worker.removeCallbacks(close)
        worker.post {
            if (!following) {
                following = true
                audioManager.registerAudioPlaybackCallback(playback, worker)
            }
            follow(audioManager.activePlaybackConfigurations)
        }
    }

    private fun follow(configs: List<AudioPlaybackConfiguration>) {
        val next = musicSession(configs)
        if (visualizer != null && (next == session || next == OUTPUT_MIX)) return
        runCatching { visualizer?.release() }
        session = next
        visualizer = open(next) ?: if (next != OUTPUT_MIX) open(OUTPUT_MIX) else null
    }

    private fun musicSession(configs: List<AudioPlaybackConfiguration>): Int =
        configs
            .filter {
                it.playerState == AudioPlaybackConfiguration.PLAYER_STATE_STARTED &&
                    it.sessionId > 0 &&
                    it.audioAttributes.usage in MusicUsages
            }
            .maxWithOrNull(
                compareBy(
                    { it.audioAttributes.usage == AudioAttributes.USAGE_MEDIA },
                    { it.playerInterfaceId },
                )
            )
            ?.sessionId ?: OUTPUT_MIX

    override fun stop() {
        targets.fill(0f)
        // The status bar and shade bars swap on every shade open and close.
        worker.postDelayed(close, RELEASE_DELAY_MS)
    }

    private fun open(session: Int): Visualizer? =
        runCatching {
                Visualizer(session).apply {
                    if (!enabled) {
                        captureSize = Visualizer.getCaptureSizeRange()[1].coerceAtMost(1024)
                    }
                    setDataCaptureListener(
                        listener,
                        Visualizer.getMaxCaptureRate(),
                        /* waveform = */ true,
                        /* fft = */ false,
                    )
                    // Called on the worker. The effect stays dead once the audio server has gone.
                    setServerDiedListener {
                        runCatching { release() }
                        if (visualizer === this) visualizer = if (inUse) open(session) else null
                    }
                    enabled = true
                }
            }
            .onFailure { Log.w(TAG, "No visualizer for session $session", it) }
            .getOrNull()
}

/** The call's audio can't be captured, so its bars follow made up speech: syllables and pauses. */
internal object VoiceLevels : EqualizerSource() {
    private val vowel = floatArrayOf(0.03f, 0.18f, 0.55f, 1f, 0.85f, 0.35f)
    private val consonant = floatArrayOf(0f, 0f, 0.08f, 0.25f, 0.55f, 0.5f)
    private var stepsLeft = 0
    private var syllablesLeft = 0
    private var sounding = false

    override fun start() = wake()

    override fun stop() {
        targets.fill(0f)
        stepsLeft = 0
    }

    override fun advance(): Boolean {
        if (stepsLeft-- > 0) return true
        if (sounding) {
            sounding = false
            if (--syllablesLeft > 0) {
                for (i in targets.indices) targets[i] *= 0.3f
                stepsLeft = 1
            } else {
                targets.fill(0f)
                stepsLeft = Random.nextInt(12, 45)
            }
            return true
        }
        sounding = true
        if (syllablesLeft <= 0) syllablesLeft = Random.nextInt(3, 12)
        val shape = if (Random.nextFloat() < 0.25f) consonant else vowel
        val loudness = 0.4f + 0.6f * Random.nextFloat()
        for (i in targets.indices) {
            targets[i] = shape[i] * loudness * (0.85f + 0.3f * Random.nextFloat()).coerceAtMost(1f)
        }
        stepsLeft = Random.nextInt(3, 7)
        return true
    }
}

private fun barHeights(waveform: ByteArray, sampleRate: Float): FloatArray {
    val heights = FloatArray(BARS)
    val size = Integer.highestOneBit(waveform.size)
    if (size < 64 || waveform.all { it == waveform[0] }) return heights
    val power = powerSpectrum(waveform, size)
    for (b in 0 until BARS) {
        val band = Bands[b]
        val first = (band.fromHz * size / sampleRate).roundToInt().coerceAtLeast(1)
        val end = (band.toHz * size / sampleRate).roundToInt().coerceIn(first + 1, power.size)
        var sum = 0f
        for (k in first until end) sum += power[k]
        heights[b] = (band.gain * sum.pow(0.2f) - band.rest).coerceIn(0f, 1f)
    }
    return heights
}

/** Power of each bin, 1 for a full scale tone. */
private fun powerSpectrum(waveform: ByteArray, size: Int): FloatArray {
    val re = FloatArray(size) { ((waveform[it].toInt() and 0xFF) - 128) / 128f }
    val mean = re.average().toFloat()
    for (i in 0 until size) re[i] = (re[i] - mean) * (0.5f - 0.5f * cos(2 * PI * i / size).toFloat())
    val im = FloatArray(size)

    var j = 0
    for (i in 1 until size) {
        var bit = size shr 1
        while (j and bit != 0) {
            j = j xor bit
            bit = bit shr 1
        }
        j = j or bit
        if (i < j) re[i] = re[j].also { re[j] = re[i] }
    }
    var span = 2
    while (span <= size) {
        val half = span / 2
        for (k in 0 until half) {
            val angle = -2 * PI * k / span
            val wr = cos(angle).toFloat()
            val wi = sin(angle).toFloat()
            for (a in k until size step span) {
                val b = a + half
                val tr = re[b] * wr - im[b] * wi
                val ti = re[b] * wi + im[b] * wr
                re[b] = re[a] - tr
                im[b] = im[a] - ti
                re[a] += tr
                im[a] += ti
            }
        }
        span *= 2
    }
    val scale = 4f / size / size
    return FloatArray(size / 2) { (re[it] * re[it] + im[it] * im[it]) * scale }
}
