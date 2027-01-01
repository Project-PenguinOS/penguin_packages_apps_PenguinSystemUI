/*
 * Copyright (C) 2026 The PenguinOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.systemui.statusbar.quickactions.ring

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.os.SystemClock
import android.os.UserHandle
import android.text.format.DateFormat
import android.view.Display
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.WindowManager
import android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCompositionContext
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toComposeRect
import androidx.compose.ui.input.pointer.pointerInteropFilter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import androidx.compose.ui.window.PopupPositionProvider
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.findViewTreeLifecycleOwner
import androidx.lifecycle.findViewTreeViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.findViewTreeSavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.android.internal.policy.SystemBarUtils
import com.android.systemui.common.shared.model.Icon
import com.android.systemui.common.ui.compose.Icon as IconImage
import com.android.systemui.statusbar.quickactions.lens.rememberChipRing
import com.android.systemui.statusbar.quickactions.liveactivity.shared.model.LiveActivityTime
import com.android.systemui.statusbar.quickactions.popups.shared.model.PopupActionModel
import com.android.systemui.statusbar.quickactions.popups.ui.compose.EqualizerBars
import com.android.systemui.statusbar.quickactions.popups.ui.compose.FluidCardCloseMillis
import com.android.systemui.statusbar.quickactions.popups.ui.compose.StatusBarPopup
import com.android.systemui.statusbar.quickactions.popups.ui.compose.rememberVoicePrintTint
import com.android.systemui.statusbar.quickactions.popups.ui.model.ChipIcon
import com.android.systemui.statusbar.quickactions.popups.ui.model.PopupChipId
import com.android.systemui.statusbar.quickactions.popups.ui.model.PopupChipModel
import com.android.systemui.statusbar.quickactions.popups.ui.model.PopupContentModel
import com.android.systemui.statusbar.quickactions.popups.ui.model.SystemEventKind
import com.android.systemui.statusbar.quickactions.ring.CameraRingSettings.isOn
import com.android.systemui.statusbar.policy.NetworkSpeedController
import com.android.systemui.statusbar.quickactions.screenrecord.shared.model.ScreenRecordPopupModel
import com.penguin.systemui.R as PenguinR
import java.util.Date
import java.util.Locale
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.delay

private val Low = Color(0xFFFF7A68)
private val Charging = Color(0xFF7DDC9A)
private val Arrows = Color(0xFFFFB13D)
private val Timer = Color(0xFF8EC5FF)
private val Camera = Color(0xFF52E07C)
private const val LOW_LEVEL = 20

// Angles run clockwise from three o'clock; the signal marks fill the gap at the top.
private const val ARC_START = -35f
private const val ARC_SWEEP = 250f
private const val FIRST_MARK = 243f
private const val MARK_STEP = 18f
private const val MARK_SWEEP = 12f

// In ring units, see RingAnchor.
private const val RADIUS = 14.4f
private const val STROKE = 2.3f
private const val NUMBER_RADIUS = 16f
private const val NUMBER_STROKE = 3f
private const val BOLT_GAP = 27f
private const val REACH = 130f
// Both sides are as wide as each other, which keeps the camera in the middle of the pill.
private const val SIDE_REACH = 25f

// What a running activity adds past the symbols: its icon at one end, bars or a time at the other.
private const val ICON_REACH = 19f
private const val TIME_REACH = 25f
private const val ICON_SIZE = 15f
private const val END_INSET = 12f
private const val OPEN_REACH = 25f

// A new song's title, for a moment.
private const val TITLE_MAX = 54f
private const val TITLE_ROOM = 26.5f
private const val INTRO_MILLIS = 3_000L
private const val PEEK_REACH = 92f

private const val BUBBLE_GAP = 6f

private const val SWELL = 0.12f
private const val SWELL_UNTIL = 0.6f
private const val COLUMN_SCALE = 0.4f

private const val LEAVE_MILLIS = 280
private const val RETURN_MILLIS = 320
private const val PILL_BACK_DELAY = 190
private const val PILL_BACK_MILLIS = 140
/** How long paused music stays in the pill. */
private const val PAUSED_MILLIS = 5 * 60_000L

/** How long the dim ring stays in full screen, and how long it takes to go. */
private const val DIM_MILLIS = 2_000L
private const val DIM_FADE_MILLIS = 600

private val ColumnWidth = 52.dp
private val SideTouchHeight = 220.dp
private val ColumnEndPadding = 28.dp
private val CardGap = 8.dp
private val ThumbGap = 54.dp

/** The ring around the camera, the card it opens and the column beside a camera on a side edge. */
@Composable
internal fun CameraRing(
    controller: CameraRingController,
    source: CameraRingSource,
    chips: List<PopupChipModel.Shown>,
    unlocked: Boolean,
    shadeVisible: Boolean,
) {
    val view = LocalView.current
    val bars = remember(source, view) { source.barsHidden(view.context.displayId) }
    val hidden by bars.collectAsState(false)
    val visible = unlocked && !shadeVisible && !hidden
    SideEffect { controller.update(unlocked, visible) }

    val battery by source.batteryLevel.collectAsState(null)
    val charging by source.isCharging.collectAsState(false)
    val wifi by source.wifiLevel.collectAsState(null)
    // The pill goes into the camera and comes back out of it, whatever way the bar itself moves.
    val presence =
        animateFloatAsState(
            if (hidden) 0f else 1f,
            tween(if (hidden) LEAVE_MILLIS else RETURN_MILLIS),
            label = "ringPresence",
        )
    val gone by remember { derivedStateOf { presence.value == 0f } }
    if (hidden) {
        val popup = chips.firstOrNull { it.isPopupShown }
        LaunchedEffect(popup) { popup?.hidePopup?.invoke() }
        // Out here, so that a look at the shade doesn't start it over.
        val dim = remember { Animatable(1f) }
        LaunchedEffect(Unit) {
            delay(DIM_MILLIS)
            dim.animateTo(0f, tween(DIM_FADE_MILLIS))
        }
        val timedOut by remember { derivedStateOf { dim.value == 0f } }
        if (unlocked && !shadeVisible && controller.dimRing && !timedOut) {
            DimRing(controller.anchor, battery) { dim.value * (1f - presence.value) }
        }
        if (gone) return
    }

    KeepPausedMusic(controller, chips)
    val live = rememberLive(chips, controller.musicStays)
    val main = live.firstOrNull()
    val second = live.getOrNull(1)

    var quietCard by remember { mutableStateOf(false) }
    var atThumb by remember { mutableStateOf(false) }
    LaunchedEffect(visible) { if (!visible) quietCard = false }

    fun showCard(thumb: Boolean) {
        if (!visible) return
        controller.settle(0f)
        atThumb = thumb
        val chip =
            main?.chip
                // The card never opens with music the pill doesn't show.
                ?: chips.firstOrNull {
                    it.popupContent != PopupContentModel.None &&
                        it.popupContent !is PopupContentModel.Media
                }
        if (chip != null) {
            chip.showPopup()
        } else {
            quietCard = true
        }
    }
    // Composed whether it shows or not: when it only was without another card, closing a card built
    // everything after this anew, and the card was gone before it could shrink into the pill.
    val quiet =
        rememberQuietCard(source, battery, charging, wifi, shown = quietCard) { quietCard = false }
    val card = chips.firstOrNull { it.isPopupShown } ?: quiet.takeIf { quietCard }
    val peek =
        rememberPeek(
            controller,
            source,
            listening =
                visible && card == null && view.context.displayId == Display.DEFAULT_DISPLAY,
        )
    var opened by remember(peek) { mutableStateOf(false) }
    val shownPeek = peek?.takeUnless { opened }
    SideEffect {
        controller.showCard = {
            if (shownPeek == null) showCard(false)
            else {
                opened = true
                source.openPeek(shownPeek)
            }
        }
        controller.showBubble = {
            controller.settle(0f)
            atThumb = false
            second?.chip?.showPopup()
        }
    }

    RingCard(controller, card, atThumb) { atThumb = false }
    BarCover(controller, covered = card != null && !atThumb && !controller.anchor.onSide)
    LaunchedEffect(card == null) { if (card == null) controller.rest() }

    if (view.context.displayId == Display.DEFAULT_DISPLAY) {
        HomePillHold {
            if (visible && view.context.isOn(CameraRingSettings.PILL, default = true)) {
                view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                showCard(true)
            }
        }
    }

    if (!unlocked || shadeVisible) return
    val fade by 
        animateFloatAsState(
            // The pill turns into its own card; one at the thumb leaves it where it is.
            if (card == null) 1f else if (atThumb || controller.anchor.virtual) 0.35f else 0f,
            // On the way back the card has to have shrunk into the pill's place first.
            if (card == null) tween(PILL_BACK_MILLIS, delayMillis = PILL_BACK_DELAY)
            else tween(120),
            label = "ringFade",
        )
    val inCorner = controller.anchor.inCorner(LocalContext.current.screenSize())
    val signal by source.signal.collectAsState(null)
    val mobile by source.mobileLevel.collectAsState(null)
    val dot by source.notificationColor.collectAsState(null)
    val open by
        remember(controller) {
            derivedStateOf { controller.openness > CameraRingController.OPEN_AT }
        }
    val sideText = rememberSideText(controller, source, battery, charging)
    val state = shownPeek?.let { "${it.sender}, ${it.message}" }
        ?: ringState(source, main?.chip, battery, charging, signal, dot != null, open)
    SideEffect { controller.describe(state) }
    if (controller.anchor.onSide) {
        SideColumn(controller, battery, wifi, state, open, shownPeek != null, visible) {
            presence.value
        }
    }
    // Windows stack in the order they are added: the ring's has to come after the column's.
    key(controller.anchor.onSide) {
        Ring(
            controller,
            arc = ringArcOf(source, live, battery, charging),
            signal = signal.takeUnless { controller.symbolsOn },
            dot = dot?.let { Color(it) },
            charging = charging,
            symbols =
                if (!controller.symbolsOn || controller.plainBar) RingSymbols()
                else {
                    // What stays in the bar needs no symbol, but beside a camera there is no bar.
                    fun <T> T.unlessKept(part: BarPart) =
                        takeUnless { part in controller.kept && !controller.anchor.onSide }
                    RingSymbols(
                        wifi = wifi.unlessKept(BarPart.Wifi),
                        mobile = mobile.unlessKept(BarPart.Mobile),
                        side =
                            sideText
                                .takeUnless {
                                    controller.side == RingSide.Battery &&
                                        BarPart.Battery in controller.kept &&
                                        !controller.anchor.onSide
                                }
                                .takeUnless { inCorner },
                    )
                },
            number = sideText?.takeIf { controller.anchor.virtual }?.text,
            main = main,
            second = second,
            peek = shownPeek,
            open = open,
            fade = fade,
            presence = { presence.value },
        )
    }
}

/** What is left of the ring for a moment once an app has hidden the status bar. */
@Composable
private fun DimRing(anchor: RingAnchor, battery: Int?, alpha: () -> Float) {
    if (anchor.unit <= 0f) return
    val context = LocalContext.current
    val level by rememberUpdatedState(battery)
    val ring = remember(context, anchor) {
        val window = context.createWindowContext(WindowManager.LayoutParams.TYPE_NAVIGATION_BAR_PANEL, null)
        object : View(window) {
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = anchor.unit
                color = 0x45ffffff
            }

            override fun onDraw(canvas: android.graphics.Canvas) {
                val r = anchor.unit * RADIUS
                val center = width / 2f
                canvas.drawArc(center - r, center - r, center + r, center + r,
                    -90f, (level ?: 100).coerceIn(1, 100) * 3.6f, false, paint)
            }
        }.apply { setAlpha(0f) }
    }
    DisposableEffect(ring) {
        val wm = ring.context.getSystemService(WindowManager::class.java)!!
        val size = (2 * anchor.outerRadius).roundToInt()
        val params = WindowManager.LayoutParams(
            size, size, WindowManager.LayoutParams.TYPE_NAVIGATION_BAR_PANEL,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            title = "CameraRingDim"
            gravity = Gravity.TOP or Gravity.LEFT
            x = (anchor.x - size / 2f).roundToInt()
            y = (anchor.y - size / 2f).roundToInt()
            layoutInDisplayCutoutMode = LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            setFitInsetsTypes(0)
            setTrustedOverlay()
        }
        wm.addView(ring, params)
        onDispose { wm.removeViewImmediate(ring) }
    }
    SideEffect { ring.invalidate() }
    LaunchedEffect(ring) { snapshotFlow(alpha).collect { ring.alpha = it } }
}

@Composable
private fun ringState(
    source: CameraRingSource,
    live: PopupChipModel.Shown?,
    battery: Int?,
    charging: Boolean,
    signal: Int?,
    hasNotification: Boolean,
    open: Boolean,
): String {
    val states = mutableListOf<String>()
    if (source.isCameraInUse) states += stringResource(PenguinR.string.camera_ring_camera_in_use)
    live?.let { chip ->
        (chip.contentDescription ?: chip.title())?.let { states += it }
    }
    if (battery != null) {
        states +=
            stringResource(
                if (charging) PenguinR.string.camera_ring_state_charging
                else PenguinR.string.camera_ring_state_battery,
                battery,
            )
    }
    if (signal != null) {
        states +=
            stringResource(
                PenguinR.string.camera_ring_state_signal,
                signal,
                CameraRingSource.MARKS,
            )
    }
    if (hasNotification) {
        states += stringResource(PenguinR.string.camera_ring_state_notification)
    }
    if (open) states += stringResource(PenguinR.string.camera_ring_state_open)
    return states.joinToString()
}

private fun PopupChipModel.Shown.title(): String? =
    when (val content = popupContent) {
        is PopupContentModel.Media -> content.model.songName?.toString()
        is PopupContentModel.SystemEvent -> content.title
        else -> null
    }

private data class RingArc(val fraction: Float, val color: Color, val end: Color = color)

private fun ringArcOf(
    source: CameraRingSource,
    live: List<RingLive>,
    battery: Int?,
    charging: Boolean,
): RingArc {
    if (source.isCameraInUse) return RingArc(1f, Camera)
    live.firstOrNull { it.progress != null }?.let {
        return RingArc(it.progress ?: 0f, it.colors.first, it.colors.second)
    }
    val level = battery ?: return RingArc(0f, Color.White)
    val color = if (charging) Charging else if (level < LOW_LEVEL) Low else Color.White
    return RingArc(level / 100f, color)
}

/** Something that goes on right now, as the ends of the pill and the bubble show it. */
private class RingLive(
    val chip: PopupChipModel.Shown,
    val rank: Int,
    val colors: Pair<Color, Color>,
    val progress: Float?,
    val art: ImageBitmap?,
    val icon: ChipIcon?,
    /** A time that keeps counting. */
    val time: String?,
    /** The song, when this is one. */
    val title: String?,
    val playing: Boolean,
) {
    val isMusic
        get() = title != null
}

/** Starts the wait for paused music to leave the pill, and carries it on after a look at the shade. */
@Composable
private fun KeepPausedMusic(controller: CameraRingController, chips: List<PopupChipModel.Shown>) {
    val playing =
        chips.firstNotNullOfOrNull { (it.popupContent as? PopupContentModel.Media)?.model?.isPlaying }
    LaunchedEffect(controller, playing) {
        when (playing) {
            true -> {
                controller.pausedAt = 0L
                controller.musicStays = true
            }
            false -> {
                val now = SystemClock.elapsedRealtime()
                if (controller.pausedAt == 0L) controller.pausedAt = now
                delay(controller.pausedAt + PAUSED_MILLIS - now)
                controller.musicStays = false
            }
            null -> {}
        }
    }
}

/** Calls first, then playing music, then the rest in the island's order and paused music. */
@Composable
private fun rememberLive(
    chips: List<PopupChipModel.Shown>,
    musicStays: Boolean,
): List<RingLive> {
    val live = mutableListOf<RingLive>()
    for (chip in chips) {
        if (!chip.isLive(musicStays)) continue
        key(chip.chipId) {
            val ring = rememberChipRing(chip)
            val content = chip.popupContent
            val media = (content as? PopupContentModel.Media)?.model
            val drawable = (media?.artworkIcon as? Icon.Loaded)?.drawable
            val tint = rememberVoicePrintTint(drawable)
            val art =
                remember(drawable) { drawable?.toBitmap(ART_PIXELS, ART_PIXELS)?.asImageBitmap() }
            // A timer that ran out has nothing left to show and gives the ring back.
            if (!(chip.isCountdown() && ring.progress <= 0f)) {
                val color = if (chip.isCountdown()) Timer else ring.color
                live +=
                    RingLive(
                        chip,
                        rank =
                            when {
                                (content as? PopupContentModel.SystemEvent)?.kind ==
                                    SystemEventKind.Call -> 0
                                media?.isPlaying == true -> 1
                                media == null -> 2
                                else -> 3
                            },
                        colors = if (media != null) tint else color to color,
                        progress = ring.progress.takeIf { chip.hasProgress() },
                        art = art,
                        icon = chip.icons.firstOrNull(),
                        time =
                            ring.label?.takeIf { label ->
                                media == null && label.length <= TIME_CHARS && ':' in label
                            },
                        title = media?.let { it.songName?.toString().orEmpty() },
                        playing = media?.isPlaying == true,
                    )
            }
        }
    }
    return live.sortedBy { it.rank }
}

private const val ART_PIXELS = 128
private const val TIME_CHARS = 7

private fun PopupChipModel.Shown.isLive(musicStays: Boolean): Boolean =
    when (val content = popupContent) {
        is PopupContentModel.Media -> content.model.isPlaying || musicStays
        is PopupContentModel.Stopwatch -> content.model.isRunning
        is PopupContentModel.ScreenRecord -> content.model is ScreenRecordPopupModel.Recording
        is PopupContentModel.LiveActivity ->
            hasProgress() || content.model.time is LiveActivityTime.Chronometer
        is PopupContentModel.SystemEvent ->
            hasProgress() ||
                content.kind == SystemEventKind.Call ||
                content.kind == SystemEventKind.Recording
        else -> false
    }

private fun PopupChipModel.Shown.hasProgress(): Boolean =
    when (val content = popupContent) {
        is PopupContentModel.Media -> content.model.durationMs > 0
        is PopupContentModel.LiveActivity -> content.model.progress != null || isCountdown()
        is PopupContentModel.SystemEvent ->
            content.kind == SystemEventKind.Timer ||
                content.kind != SystemEventKind.Charging && content.progress != null
        else -> false
    }

private fun PopupChipModel.Shown.isCountdown(): Boolean =
    when (val content = popupContent) {
        is PopupContentModel.LiveActivity ->
            (content.model.time as? LiveActivityTime.Chronometer)?.isCountDown == true
        is PopupContentModel.SystemEvent -> content.kind == SystemEventKind.Timer
        else -> false
    }

/** What stands across from the signal: a short text with a smaller unit behind it. */
private data class RingText(
    val text: String,
    val unit: String = "",
    val color: Color = Color.White,
    /** The unit goes under the text, as in the status bar's own network speed. */
    val stacked: Boolean = false,
)

@Composable
private fun rememberSideText(
    controller: CameraRingController,
    source: CameraRingSource,
    battery: Int?,
    charging: Boolean,
): RingText? =
    when (controller.side) {
        RingSide.Battery ->
            battery?.let {
                val color = if (charging) Charging else if (it < LOW_LEVEL) Low else Color.White
                RingText(it.toString(), if (it < 100) "%" else "", color)
            }
        RingSide.Date -> RingText(DateFormat.format("d", rememberNow()).toString())
        RingSide.Notifications -> {
            val count by source.notificationCount.collectAsState(0)
            if (count > 0) RingText(count.coerceAtMost(99).toString()) else null
        }
        RingSide.Speed -> rememberSpeed()
        RingSide.Nothing -> null
    }

/** The status bar's own network speed, written the same way. */
@Composable
private fun rememberSpeed(): RingText {
    val context = LocalContext.current
    val traffic = remember(context) { NetworkSpeedController.init(context).traffic }
    val rate by traffic.collectAsState(0L)
    var amount = rate / 1024.0
    var unit = 0
    while (unit < SPEED_UNITS.lastIndex && amount >= 999.995) {
        amount /= 1024.0
        unit++
    }
    // Three digits: 0.18, 1.23, 12.3, 123.
    val number = String.format(Locale.ROOT, "%.2f", amount).take(if (amount >= 100) 3 else 4)
    return RingText(number, SPEED_UNITS[unit], stacked = true)
}

private val SPEED_UNITS = listOf("KB/S", "MB/S", "GB/S")

@Composable
private fun Ring(
    controller: CameraRingController,
    arc: RingArc,
    signal: Int?,
    dot: Color?,
    charging: Boolean,
    symbols: RingSymbols,
    number: String?,
    main: RingLive?,
    second: RingLive?,
    peek: RingPeek?,
    open: Boolean,
    fade: Float,
    presence: () -> Float,
) {
    val anchor = controller.anchor
    val screen = LocalContext.current.screenSize()
    val hasSignal = symbols.wifi != null || symbols.mobile != null
    val signalReach by reach(if (hasSignal) SIDE_REACH else 0f, "signalReach")
    val sideReach by reach(if (symbols.side != null) SIDE_REACH else 0f, "sideReach")
    // In a corner there is only one side, for the signal and the bars or the time.
    val cornered = anchor.inCorner(screen)
    val flipped = (cornered || peek != null) && anchor.along() < anchor.length(screen) / 2
    val hasIcon = main != null && !cornered && (main.art != null || main.icon != null)
    val tail =
        when {
            main == null -> 0f
            main.isMusic -> ICON_REACH
            main.time != null -> TIME_REACH
            else -> 0f
        }
    val iconReach by reach(if (hasIcon) ICON_REACH else 0f, "iconReach")
    val tailReach by reach(tail, "tailReach")
    val openIcon by reach(if (hasIcon) OPEN_REACH else 0f, "openIcon")
    val openTail by reach(if (tail > 0f) OPEN_REACH else 0f, "openTail")
    // Both stay through the way out.
    val shownMain = rememberLast(main)
    val shownSecond = rememberLast(second)

    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val title =
        shownMain?.title?.takeIf { it.isNotBlank() }?.let { song ->
            remember(song, anchor.unit, density) {
                measurer.measure(
                    song,
                    TextStyle(
                        color = Color.White,
                        fontSize = with(density) { (anchor.unit * 8.2f).toSp() },
                        fontWeight = FontWeight.SemiBold,
                    ),
                    overflow = TextOverflow.Ellipsis,
                    maxLines = 1,
                    constraints = Constraints(maxWidth = (TITLE_MAX * anchor.unit).roundToInt()),
                )
            }
        }
    var introducing by remember { mutableStateOf(false) }
    LaunchedEffect(main?.title, cornered, anchor.onSide) {
        val song = main?.title
        introducing = false
        if (song == null) {
            controller.introduced = null
        } else if (song.isNotBlank() && song != controller.introduced) {
            controller.introduced = song
            if (!cornered && !anchor.onSide) {
                introducing = true
                delay(INTRO_MILLIS)
                introducing = false
            }
        }
    }
    val intro by
        animateFloatAsState(
            if (introducing && title != null && !open) 1f else 0f,
            spring(dampingRatio = 0.82f, stiffness = 260f),
            label = "intro",
        )
    val bubble by
        animateFloatAsState(
            if (second != null && !introducing) 1f else 0f,
            spring(dampingRatio = 0.75f, stiffness = 300f),
            label = "bubble",
        )

    val signalRoom = signalReach + if (cornered) tailReach else iconReach
    val sideRoom = if (cornered) 0f else sideReach + tailReach
    val titleReach = (title?.size?.width ?: 0) / anchor.unit + TITLE_ROOM
    val bubbleRoom = if (second != null) BUBBLE_GAP + RingAnchor.SLIM_DISC * 2 else 0f
    val disc = anchor.outerRadius / anchor.unit
    val available = if (flipped) anchor.length(screen) - anchor.along() else anchor.along()
    val peekRoom = (available / anchor.unit - disc - 4f).coerceIn(0f, PEEK_REACH)
    val expand by animateFloatAsState(if (peek != null) 1f else 0f, tween(210), label = "peek")
    val signalEnds =
        lerp(lerp(signalRoom, titleReach, intro), peekRoom, expand) to
            lerp(if (cornered) openTail else openIcon, peekRoom, expand)
    val sideEnds =
        lerp(lerp(sideRoom, OPEN_REACH, intro), sideReach, expand) to
            lerp(if (cornered) 0f else openTail, sideReach, expand)
    val signalSide = if (flipped) 1f else -1f
    if (peek != null && !anchor.onSide && expand > 0.8f) {
        DisposableEffect(controller, anchor, signalSide, peekRoom) {
            controller.setPeekArea(signalSide * (disc + peekRoom) * anchor.unit)
            onDispose { controller.setPeekArea(null) }
        }
    }
    val bubbleSide = if (cornered) signalSide else -signalSide
    val bubbleFrom = if (cornered) signalRoom else sideRoom
    SideEffect {
        val signalSpace = signalRoom + if (cornered) bubbleRoom else 0f
        val sideSpace = sideRoom + if (cornered) 0f else bubbleRoom
        val signalOpen = if (cornered) openTail else openIcon
        val sideOpen = if (cornered) 0f else openTail
        controller.setReach(
            if (flipped) {
                RingReach(
                    sideEnds.first,
                    signalEnds.first,
                    sideEnds.second,
                    signalEnds.second,
                    sideSpace,
                    signalSpace,
                    sideOpen,
                    signalOpen,
                )
            } else {
                RingReach(
                    signalEnds.first,
                    sideEnds.first,
                    signalEnds.second,
                    sideEnds.second,
                    signalSpace,
                    sideSpace,
                    signalOpen,
                    sideOpen,
                )
            }
        )
        val near = (disc + bubbleFrom) * anchor.unit
        val far = near + (BUBBLE_GAP + disc * 2) * anchor.unit
        controller.bubble =
            when {
                second == null || peek != null -> null
                bubbleSide > 0 -> near..far
                else -> -far..-near
            }
    }
    val bolt = painterResource(PenguinR.drawable.dynamic_island_charging)
    // Music or a timer takes the arc over, and the bolt with it.
    val showBolt = charging && signal == null && arc.color == Charging
    val fraction by animateFloatAsState(arc.fraction.coerceIn(0f, 1f), tween(400), label = "ringArc")
    val color by animateColorAsState(arc.color, tween(400), label = "ringColor")
    val endColor by animateColorAsState(arc.end, tween(400), label = "ringEndColor")
    val arrows by animateFloatAsState(if (controller.nudging) 1f else 0f, tween(200), label = "arrows")
    val half = anchor.unit * REACH
    RingWindow(
        x = (anchor.x - half).roundToInt(),
        y = (anchor.y - half).roundToInt(),
        size = IntSize((half * 2).roundToInt(), (half * 2).roundToInt()),
        touchable = false,
    ) {
        Box(
            Modifier.size(with(density) { (half * 2).toDp() }).graphicsLayer {
                // The symbols go in first, then the ring.
                alpha = fade * (presence() * 3f).coerceAtMost(1f)
                // Swells while the bar's pieces go in or come out.
                val swell = (controller.openness / SWELL_UNTIL).coerceIn(0f, 1f)
                scaleX = 1f + SWELL * sin(swell * PI.toFloat())
                scaleY = scaleX
            },
            contentAlignment = Alignment.Center,
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val unit = anchor.unit
                val tucked = (1f - controller.openness).coerceIn(0f, 1f)
                val here = presence()
                val hereAlpha = late(here)
                val signalEnd = lerp(signalEnds.second, signalEnds.first, tucked) * here
                val sideEnd = lerp(sideEnds.second, sideEnds.first, tucked) * here
                val symbolAlpha = late(tucked) * hereAlpha
                if (expand == 0f && bubble > 0f && shownSecond != null) {
                    drawBubble(
                        shownSecond,
                        measurer,
                        unit,
                        disc,
                        along =
                            bubbleSide *
                                lerp(bubbleFrom, bubbleFrom + BUBBLE_GAP + disc * 2, bubble) *
                                here,
                        vertical = anchor.onSide,
                        alpha = symbolAlpha * bubble.coerceIn(0f, 1f),
                    )
                }
                drawSymbols(
                    if (expand > 0f) RingSymbols(side = symbols.side) else symbols,
                    measurer,
                    unit,
                    disc = disc,
                    vertical = anchor.onSide,
                    flipped = flipped,
                    signalReach = signalReach * tucked * here,
                    sideReach = sideReach * maxOf(tucked, expand) * here,
                    signalEnd = signalEnd,
                    sideEnd = sideEnd,
                    // Only once the title has made way, or the bars would cross the number.
                    alpha =
                        if (expand > 0f) expand * hereAlpha
                        else symbolAlpha * (1f - intro * 5f).coerceIn(0f, 1f),
                )
                if (expand == 0f && title != null && intro > 0.5f) {
                    drawText(
                        title,
                        topLeft =
                            Offset(
                                center.x - (disc + signalEnd - END_INSET - ICON_SIZE / 2 - 3f) * unit,
                                center.y - title.size.height / 2f,
                            ),
                        alpha = ((intro - 0.5f) * 2f).coerceIn(0f, 1f) * symbolAlpha,
                    )
                }
                if (expand == 0f) shownMain?.time?.let { time ->
                    drawTime(
                        time,
                        measurer,
                        unit,
                        at =
                            alongEdge(
                                (if (cornered) signalSide else -signalSide) *
                                    (disc + (if (cornered) signalEnd else sideEnd) - TIME_REACH / 2 - 2f),
                                unit,
                                anchor.onSide,
                            ),
                        room = TIME_REACH - 3f,
                        color = shownMain.colors.first,
                        alpha = (tailReach / TIME_REACH).coerceIn(0f, 1f) * hereAlpha,
                    )
                }
                val gauge = if (anchor.virtual) NUMBER_RADIUS else RADIUS
                val width = if (anchor.virtual) NUMBER_STROKE else STROKE
                val gap = if (showBolt) BOLT_GAP else 0f
                val start = if (signal != null) ARC_START else -90f + gap
                val sweep = if (signal != null) ARC_SWEEP else 360f - 2 * gap
                val brush =
                    if (color == endColor) SolidColor(color)
                    else Brush.sweepGradient(listOf(color, endColor, color), center)
                ringArc(unit, gauge, width, start, sweep, brush, alpha = 0.22f)
                if (fraction > 0.005f) ringArc(unit, gauge, width, start, sweep * fraction, brush)
                if (showBolt) {
                    val size = 9f * unit
                    translate(center.x - size / 2, center.y - gauge * unit - size / 2 + 0.4f * unit) {
                        with(bolt) { draw(Size(size, size), 1f, ColorFilter.tint(color)) }
                    }
                }
                if (signal != null) {
                    repeat(CameraRingSource.MARKS) { mark ->
                        ringArc(
                            unit,
                            gauge,
                            width,
                            FIRST_MARK + mark * MARK_STEP - MARK_SWEEP / 2,
                            MARK_SWEEP,
                            Color.White.copy(alpha = if (mark < signal) 1f else 0.28f),
                        )
                    }
                }
                if (dot != null && peek == null) {
                    // Clear of the bolt, and of the top where the arc begins.
                    val away = gauge * unit * sin(PI.toFloat() / 4)
                    val at = Offset(center.x + away, center.y + away)
                    drawCircle(Color.Black, 4.8f * unit, at)
                    drawCircle(dot, 3.1f * unit, at)
                }
                if (arrows > 0f) {
                    val from =
                        RingAnchor.DISC +
                            maxOf(SIDE_REACH, signalEnd, sideEnd + if (second != null) bubbleRoom else 0f)
                    drawArrows(unit, from, anchor.onSide, arrows)
                }
            }
            fun Modifier.atEnd(side: Float, isSignal: Boolean, shown: Float) = graphicsLayer {
                val tucked = (1f - controller.openness).coerceIn(0f, 1f)
                val ends = if (isSignal) signalEnds else sideEnds
                val end = lerp(ends.second, ends.first, tucked) * presence()
                val away = side * (disc + end - END_INSET) * anchor.unit
                if (anchor.onSide) translationY = away else translationX = away
                alpha = shown.coerceIn(0f, 1f) * late(presence())
                scaleX = alpha
                scaleY = alpha
            }
            val size = with(density) { (anchor.unit * ICON_SIZE).toDp() }
            if (peek != null && expand > 0.8f && peekRoom > 9f) {
                PeekText(
                    peek,
                    anchor,
                    signalSide * (disc + peekRoom / 2),
                    peekRoom - 9f,
                    (expand - 0.8f) * 5f * late(presence()),
                )
            }
            if (expand == 0f && shownMain != null && iconReach > 0f) {
                LiveIcon(
                    shownMain,
                    Modifier.atEnd(signalSide, true, iconReach / ICON_REACH).size(size),
                )
            }
            if (expand == 0f && shownMain?.isMusic == true && tailReach > 0f) {
                EqualizerBars(
                    playing = main?.playing == true,
                    width = size,
                    colors = shownMain.colors,
                    modifier =
                        Modifier.atEnd(
                            if (cornered) signalSide else -signalSide,
                            cornered,
                            tailReach / ICON_REACH,
                        ),
                )
            }
            if (expand == 0f && shownSecond != null && bubble > 0f && shownSecond.time == null) {
                LiveIcon(
                    shownSecond,
                    Modifier.graphicsLayer {
                            val away =
                                bubbleSide *
                                    lerp(bubbleFrom, bubbleFrom + BUBBLE_GAP + disc * 2, bubble) *
                                    presence() *
                                    anchor.unit
                            if (anchor.onSide) translationY = away else translationX = away
                            val tucked = (1f - controller.openness).coerceIn(0f, 1f)
                            alpha = bubble.coerceIn(0f, 1f) * late(tucked) * late(presence())
                        }
                        .size(size),
                )
            }
            if (number != null) {
                Text(
                    number,
                    color = Color.White,
                    style =
                        TextStyle(
                            // The number has to fit the ring, whatever the font scale.
                            fontSize =
                                with(density) {
                                    (anchor.unit * minOf(12f, 36f / number.length)).toSp()
                                },
                            fontWeight = FontWeight.Bold,
                            fontFeatureSettings = "tnum",
                        ),
                )
            }
        }
    }
}

/** Only starts once [progress] is well on its way. */
private fun late(progress: Float) = ((progress - 0.4f) / 0.6f).coerceIn(0f, 1f)

@Composable
private fun reach(target: Float, label: String) =
    animateFloatAsState(target, spring(dampingRatio = 0.85f, stiffness = 320f), label = label)

/** The last [value] there was. */
@Composable
private fun <T : Any> rememberLast(value: T?): T? {
    var last by remember { mutableStateOf(value) }
    SideEffect { if (value != null) last = value }
    return value ?: last
}

@Composable
private fun LiveIcon(live: RingLive, modifier: Modifier) {
    val art = live.art
    if (art != null) {
        Image(
            art,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = modifier.clip(CircleShape),
        )
        return
    }
    val icon = live.icon ?: return
    val drawable = (icon.icon as? Icon.Loaded)?.drawable
    if (drawable == null) {
        IconImage(icon.icon, modifier, live.colors.first)
        return
    }
    val bitmap = remember(drawable) { drawable.toBitmap(ART_PIXELS, ART_PIXELS).asImageBitmap() }
    Image(
        bitmap,
        contentDescription = null,
        modifier = modifier,
        colorFilter = if (icon.tint) ColorFilter.tint(live.colors.first) else null,
    )
}

private fun DrawScope.alongEdge(along: Float, unit: Float, vertical: Boolean) =
    if (vertical) Offset(center.x, center.y + along * unit)
    else Offset(center.x + along * unit, center.y)

/** A time that shrinks to fit its [room]. */
private fun DrawScope.drawTime(
    time: String,
    measurer: TextMeasurer,
    unit: Float,
    at: Offset,
    room: Float,
    color: Color,
    alpha: Float,
) {
    if (alpha == 0f) return
    val text =
        measurer.measure(
            time,
            TextStyle(
                color = color,
                fontSize = (unit * minOf(8.4f, room / (time.length * 0.54f))).toSp(),
                fontWeight = FontWeight.SemiBold,
                fontFeatureSettings = "tnum",
            ),
            maxLines = 1,
            softWrap = false,
        )
    drawText(
        text,
        topLeft = Offset(at.x - text.size.width / 2f, at.y - text.size.height / 2f),
        alpha = alpha,
    )
}

/** A second activity, in a ring of its own beside the pill. */
private fun DrawScope.drawBubble(
    live: RingLive,
    measurer: TextMeasurer,
    unit: Float,
    disc: Float,
    along: Float,
    vertical: Boolean,
    alpha: Float,
) {
    if (alpha == 0f) return
    val at = alongEdge(along, unit, vertical)
    drawCircle(Color.Black, disc * unit, at, alpha = alpha)
    live.progress?.let { progress ->
        val brush = SolidColor(live.colors.first)
        ringArc(unit, RADIUS, STROKE, -90f, 360f, brush, at, alpha = 0.22f * alpha)
        if (progress > 0.005f) {
            ringArc(unit, RADIUS, STROKE, -90f, 360f * progress, brush, at, alpha = alpha)
        }
    }
    live.time?.let { drawTime(it, measurer, unit, at, 21f, live.colors.first, alpha) }
}

private fun RingAnchor.along() = if (onSide) y else x

private fun RingAnchor.length(screen: IntSize) = if (onSide) screen.height else screen.width

/** Whether the pill would run off the screen with symbols on both sides. */
private fun RingAnchor.inCorner(screen: IntSize): Boolean {
    val half = outerRadius + SIDE_REACH * unit
    return virtual || along() < half || along() > length(screen) - half
}

/** What the symbols beside the ring show; null leaves one out. */
private data class RingSymbols(
    val wifi: Int? = null,
    val mobile: Int? = null,
    val side: RingText? = null,
)

/**
 * The black around the camera, stretched to hold the Wi-Fi symbol over the four signal dots on one
 * side and the battery's percentage, or what stands in for it, on the other. They slide back into the ring as the bar comes out.
 */
private fun DrawScope.drawSymbols(
    symbols: RingSymbols,
    measurer: TextMeasurer,
    unit: Float,
    disc: Float,
    vertical: Boolean,
    flipped: Boolean,
    signalReach: Float,
    sideReach: Float,
    signalEnd: Float,
    sideEnd: Float,
    alpha: Float,
) {
    val before = (disc + if (flipped) sideEnd else signalEnd) * unit
    val after = (disc + if (flipped) signalEnd else sideEnd) * unit
    val across = disc * unit
    drawRoundRect(
        Color.Black,
        topLeft =
            if (vertical) Offset(center.x - across, center.y - before)
            else Offset(center.x - before, center.y - across),
        size =
            if (vertical) Size(across * 2, before + after) else Size(before + after, across * 2),
        cornerRadius = CornerRadius(across),
    )
    if (alpha == 0f) return
    fun at(along: Float) =
        if (vertical) Offset(center.x, center.y + along * unit)
        else Offset(center.x + along * unit, center.y)

    val signalSide = if (flipped) 1f else -1f
    val signalAt = at(signalSide * (disc + signalReach / 2 - 1.5f))
    val both = symbols.wifi != null && symbols.mobile != null
    symbols.wifi?.let { level ->
        drawWifi(Offset(signalAt.x, signalAt.y + (if (both) 2.2f else 5f) * unit), level, unit, alpha)
    }
    symbols.mobile?.let { level ->
        // The dots are as wide as the Wi-Fi symbol above them.
        val y = signalAt.y + if (both) 6.9f * unit else 0f
        val spacing = if (both) 4.3f else 5f
        repeat(CameraRingSource.MARKS) { mark ->
            drawCircle(
                Color.White,
                radius = (if (both) 1.45f else 1.9f) * unit,
                center = Offset(signalAt.x + (mark - 1.5f) * spacing * unit, y),
                alpha = alpha * if (mark < level) 1f else 0.3f,
            )
        }
    }
    symbols.side?.let { side ->
        // Like the ring, the number follows the camera and not the font scale.
        val text =
            measurer.measure(
                buildAnnotatedString {
                    append(side.text)
                    if (side.unit.isNotEmpty() && !side.stacked) {
                        withStyle(
                            SpanStyle(
                                fontSize = (unit * 6.6f).toSp(),
                                color = side.color.copy(alpha = 0.65f),
                            )
                        ) {
                            append(side.unit)
                        }
                    }
                },
                TextStyle(
                    color = side.color,
                    fontSize = (unit * if (side.stacked) 8.8f else 10.4f).toSp(),
                    fontWeight = FontWeight.SemiBold,
                    // Its point would get the width of a digit.
                    fontFeatureSettings = if (side.stacked) null else "tnum",
                ),
                maxLines = 1,
                softWrap = false,
            )
        val sideAt = at((if (flipped) -1f else 1f) * (disc + sideReach / 2 - 1.5f))
        fun draw(line: TextLayoutResult, y: Float) =
            drawText(
                line,
                topLeft = Offset(sideAt.x - line.size.width / 2f, y - line.size.height / 2f),
                alpha = alpha,
            )
        draw(text, sideAt.y - if (side.stacked) 3.4f * unit else 0f)
        if (side.stacked) {
            val below =
                measurer.measure(
                    side.unit,
                    TextStyle(
                        color = side.color,
                        fontSize = (unit * 5.6f).toSp(),
                        fontWeight = FontWeight.SemiBold,
                    ),
                    maxLines = 1,
                    softWrap = false,
                )
            draw(below, sideAt.y + 4.6f * unit)
        }
    }
}

/** Three parts that light up from the bottom, with their common point [at]. */
private fun DrawScope.drawWifi(at: Offset, level: Int, unit: Float, alpha: Float) {
    val lit = (level * 3 + CameraRingSource.MARKS - 1) / CameraRingSource.MARKS
    fun color(part: Int) = Color.White.copy(alpha = alpha * if (part < lit) 1f else 0.3f)
    val r = 3.4f * unit
    drawArc(
        color(0),
        startAngle = -135f,
        sweepAngle = 90f,
        useCenter = true,
        topLeft = Offset(at.x - r, at.y - r),
        size = Size(r * 2, r * 2),
    )
    ringArc(unit, 6.1f, 2.1f, -135f, 90f, color(1), at, StrokeCap.Butt)
    ringArc(unit, 9.7f, 2.1f, -135f, 90f, color(2), at, StrokeCap.Butt)
}

private fun DrawScope.ringArc(
    unit: Float,
    radius: Float,
    width: Float,
    start: Float,
    sweep: Float,
    color: Color,
    at: Offset = center,
    cap: StrokeCap = StrokeCap.Round,
) = ringArc(unit, radius, width, start, sweep, SolidColor(color), at, cap)

private fun DrawScope.ringArc(
    unit: Float,
    radius: Float,
    width: Float,
    start: Float,
    sweep: Float,
    brush: Brush,
    at: Offset = center,
    cap: StrokeCap = StrokeCap.Round,
    alpha: Float = 1f,
) {
    val r = radius * unit
    drawArc(
        brush,
        start,
        sweep,
        useCenter = false,
        topLeft = Offset(at.x - r, at.y - r),
        size = Size(r * 2, r * 2),
        alpha = alpha,
        style = Stroke(width * unit, cap = cap),
    )
}

private fun DrawScope.drawArrows(unit: Float, start: Float, vertical: Boolean, alpha: Float) {
    val path = Path()
    for (side in listOf(-1f, 1f)) for (from in listOf(start, start + 8f)) {
        val points = listOf(from to -7f, from + 7f to 0f, from to 7f)
        points.forEachIndexed { index, (along, across) ->
            val away = side * along * unit
            val x = center.x + if (vertical) across * unit else away
            val y = center.y + if (vertical) away else across * unit
            if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
    }
    drawPath(
        path,
        Arrows,
        alpha,
        style = Stroke(STROKE * unit, cap = StrokeCap.Round, join = StrokeJoin.Round),
    )
}

/** Starts [away] from its place, small, at 0 [shown]. */
private fun GraphicsLayerScope.fromRing(shown: Float, away: Float) {
    translationY = away * (1f - shown)
    scaleX = COLUMN_SCALE + (1f - COLUMN_SCALE) * shown
    scaleY = scaleX
}

/** The bar for a camera on a side edge: the clock at one end, the icons at the other. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun SideColumn(
    controller: CameraRingController,
    battery: Int?,
    wifi: Int?,
    state: String,
    isOpen: Boolean,
    peeking: Boolean,
    touchable: Boolean,
    presence: () -> Float,
) {
    val anchor = controller.anchor
    val density = LocalDensity.current
    val screen = LocalContext.current.screenSize()
    val fromEdge = if (anchor.edge == RingEdge.Left) anchor.x else screen.width - anchor.x
    val width = maxOf(with(density) { ColumnWidth.toPx() }, fromEdge * 2)
    val left = if (anchor.edge == RingEdge.Left) 0 else (screen.width - width).roundToInt()
    val widthDp = with(density) { width.toDp() }

    // In manual mode the bar itself comes out along the top, and the column makes way for it.
    val manual = controller.manual
    val spring = if (manual || controller.plainBar) 0f else controller.openness.coerceAtLeast(0f)
    val open = spring.coerceAtMost(1f)
    val clock =
        when {
            controller.plainBar -> 0f
            !controller.keepClock -> spring
            manual -> 1f - controller.openness.coerceIn(0f, 1f)
            else -> 1f
        }
    // A hole near a corner pushes that end of the column past the ring.
    val gap = with(density) { CardGap.toPx() }
    val endPadding = with(density) { ColumnEndPadding.toPx() }
    val topPadding =
        if (anchor.y < screen.height / 4f) maxOf(endPadding, anchor.y + anchor.outerRadius + gap)
        else endPadding
    val bottomPadding =
        if (anchor.y > screen.height * 3 / 4f) {
            maxOf(endPadding, screen.height - anchor.y + anchor.outerRadius + gap)
        } else {
            endPadding
        }
    RingWindow(left, 0, IntSize(width.roundToInt(), screen.height), touchable = false) {
        Box(
            Modifier.size(widthDp, with(density) { screen.height.toDp() })
                .graphicsLayer { alpha = presence() }
        ) {
            // Grows out of the ring towards both ends.
            Canvas(Modifier.fillMaxSize()) {
                if (open == 0f) return@Canvas
                val top = (anchor.y - anchor.outerRadius) * (1f - open)
                val bottom = size.height + (anchor.y + anchor.outerRadius - size.height) * (1f - open)
                drawRoundRect(
                    Color.Black,
                    topLeft = Offset(0f, top),
                    size = Size(size.width, bottom - top),
                    cornerRadius = CornerRadius(size.width / 2 * (1f - open)),
                    alpha = (open * 4f).coerceAtMost(1f),
                )
            }
            StackedClock(
                Modifier.align(Alignment.TopCenter)
                    .padding(top = with(density) { topPadding.toDp() })
                    .graphicsLayer {
                        alpha = clock.coerceAtMost(1f)
                        fromRing(clock, anchor.y - topPadding - size.height / 2)
                    }
                    // Readable over any app, and the same black as the pill.
                    .background(Color.Black, CircleShape)
                    .widthIn(min = with(density) { (anchor.outerRadius * 2).toDp() })
                    .padding(vertical = 8.dp)
            )
            Column(
                Modifier.align(Alignment.BottomCenter)
                    .padding(bottom = with(density) { bottomPadding.toDp() })
                    .graphicsLayer {
                        alpha = open
                        fromRing(spring, anchor.y - (screen.height - bottomPadding - size.height / 2))
                    },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (wifi != null) {
                    Image(
                        painterResource(wifiIcon(wifi)),
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                        colorFilter = ColorFilter.tint(Color.White),
                    )
                }
                if (battery != null) ColumnText(battery.toString(), 13)
            }
        }
    }

    if (!touchable) return
    // The status bar keeps its strip, or a hole near the corner would take the shade's pulls.
    val reach = with(density) { SideTouchHeight.toPx() } / 2
    val extent = anchor.outerRadius + PEEK_REACH * anchor.unit
    val above = if (peeking && anchor.y >= screen.height / 2) maxOf(reach, extent) else reach
    val below = if (peeking && anchor.y < screen.height / 2) maxOf(reach, extent) else reach
    val touchTop =
        maxOf(anchor.y - above, SystemBarUtils.getStatusBarHeight(LocalContext.current).toFloat())
    val touchBottom = minOf(anchor.y + below, screen.height.toFloat())
    if (touchBottom <= touchTop) return
    val label = stringResource(PenguinR.string.camera_ring_label)
    val openCard = stringResource(PenguinR.string.camera_ring_open_card)
    val toggleBar =
        stringResource(
            if (isOpen) PenguinR.string.camera_ring_close_bar
            else PenguinR.string.camera_ring_open_bar
        )
    val touchSize = IntSize(width.roundToInt(), (touchBottom - touchTop).roundToInt())
    RingWindow(left, touchTop.roundToInt(), touchSize, touchable = true) {
        Box(
            Modifier.size(widthDp, with(density) { (touchBottom - touchTop).toDp() })
                .semantics {
                    contentDescription = label
                    stateDescription = state
                    role = Role.Button
                    onClick(openCard) {
                        controller.showCard()
                        true
                    }
                    customActions =
                        listOf(
                            CustomAccessibilityAction(toggleBar) {
                                controller.toggleBar()
                                true
                            }
                        )
                }
                .pointerInteropFilter {
                    controller.onSideTouch(it)
                    true
                }
        )
    }
}

/** Moves on with every minute. */
@Composable
private fun rememberNow(): Date {
    val context = LocalContext.current
    var now by remember { mutableStateOf(Date()) }
    DisposableEffect(context) {
        val receiver =
            object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    now = Date()
                }
            }
        val filter =
            IntentFilter().apply {
                addAction(Intent.ACTION_TIME_TICK)
                addAction(Intent.ACTION_TIME_CHANGED)
                addAction(Intent.ACTION_TIMEZONE_CHANGED)
            }
        context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        onDispose { context.unregisterReceiver(receiver) }
    }
    return now
}

@Composable
private fun StackedClock(modifier: Modifier) {
    val context = LocalContext.current
    val now = rememberNow()
    val hour = if (DateFormat.is24HourFormat(context)) "HH" else "h"
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        ColumnText(DateFormat.format(hour, now).toString(), 17)
        ColumnText(DateFormat.format("mm", now).toString(), 17)
    }
}

@Composable
private fun ColumnText(text: String, size: Int) {
    Text(
        text,
        color = Color.White,
        style =
            TextStyle(
                fontSize = size.sp,
                fontWeight = FontWeight.Bold,
                fontFeatureSettings = "tnum",
            ),
    )
}

private fun wifiIcon(level: Int): Int =
    when (level) {
        0 -> com.android.internal.R.drawable.ic_wifi_signal_0
        1 -> com.android.internal.R.drawable.ic_wifi_signal_1
        2 -> com.android.internal.R.drawable.ic_wifi_signal_2
        3 -> com.android.internal.R.drawable.ic_wifi_signal_3
        else -> com.android.internal.R.drawable.ic_wifi_signal_4
    }

/** Takes the clock and the icons away from behind an open card. */
@Composable
private fun BarCover(controller: CameraRingController, covered: Boolean) {
    val alpha =
        animateFloatAsState(
            if (covered) 0f else 1f,
            tween(if (covered) 150 else 250),
            label = "barCover",
        )
    LaunchedEffect(controller, alpha) {
        snapshotFlow { alpha.value }.collect(controller::setBarAlpha)
    }
    DisposableEffect(controller) { onDispose { controller.setBarAlpha(1f) } }
}

/** Shows [card] until it has closed again, out of the ring or down by the thumb. */
@Composable
private fun RingCard(
    controller: CameraRingController,
    card: PopupChipModel.Shown?,
    atThumb: Boolean,
    onClosed: () -> Unit,
) {
    val anchor = controller.anchor
    var last by remember { mutableStateOf<PopupChipModel.Shown?>(null) }
    LaunchedEffect(card) {
        if (card != null) {
            last = card
        } else if (last != null) {
            delay(FluidCardCloseMillis + 20L)
            last = null
            onClosed()
        }
    }
    val shown = card ?: last ?: return
    val screen = LocalContext.current.screenSize()
    val density = LocalDensity.current
    val placement =
        remember(anchor, atThumb, screen, density) {
            CardPlacement(
                anchor,
                screen,
                gap = with(density) { CardGap.toPx() },
                thumbGap = if (atThumb) with(density) { ThumbGap.toPx() } else null,
            )
        }
    val popup =
        @Composable {
            StatusBarPopup(
                viewModel = shown,
                isVisible = card != null,
                chipBoundsInScreen = controller.pillBounds().toComposeRect(),
                placement = placement,
            )
        }
    if (anchor.onSide) {
        // A status bar that gives the top to apps stays hidden in full screen, with its popups.
        RingWindow(0, 0, IntSize(1, 1), touchable = false) {
            Box(Modifier.size(1.dp))
            popup()
        }
    } else {
        popup()
    }
}

/** Beside or over the ring, or above the pill with a [thumbGap], and always inside the screen. */
private data class CardPlacement(
    val anchor: RingAnchor,
    val screen: IntSize,
    val gap: Float,
    val thumbGap: Float?,
) : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset {
        val width = popupContentSize.width
        val height = popupContentSize.height
        val beside = anchor.outerRadius + gap
        val x =
            when {
                thumbGap != null -> (screen.width - width) / 2f
                anchor.edge == RingEdge.Left -> anchor.x + beside
                anchor.edge == RingEdge.Right -> anchor.x - beside - width
                else -> anchor.x - width / 2f
            }
        val y =
            when {
                thumbGap != null -> screen.height - height - thumbGap
                anchor.onSide -> anchor.y - height / 2f
                else -> anchor.y - beside
            }
        return IntOffset(
            x.roundToInt().coerceIn(0, (screen.width - width).coerceAtLeast(0)),
            y.roundToInt().coerceIn(0, (screen.height - height).coerceAtLeast(0)),
        )
    }
}

/** The card for a ring with nothing running: the date, the connection and the battery. */
@Composable
private fun rememberQuietCard(
    source: CameraRingSource,
    battery: Int?,
    charging: Boolean,
    wifi: Int?,
    shown: Boolean,
    onClose: () -> Unit,
): PopupChipModel.Shown {
    val context = LocalContext.current
    val toFull by
        produceState<Int?>(null, charging, battery, shown) {
            value = if (charging && shown) source.minutesToFull() else null
        }
    val date =
        remember(shown) {
            val locale = Locale.getDefault()
            DateFormat.format(DateFormat.getBestDateTimePattern(locale, "EEEEdMMMM"), Date())
                .toString()
        }
    val wifiText =
        context.getString(
            if (wifi != null) PenguinR.string.camera_ring_wifi_on
            else PenguinR.string.camera_ring_wifi_off
        )
    val fullText = toFull?.let { context.getString(PenguinR.string.camera_ring_full_in, it) }
    val title =
        when {
            source.isCameraInUse -> context.getString(PenguinR.string.camera_ring_camera_in_use)
            charging -> context.getString(PenguinR.string.camera_ring_charging)
            else -> date
        }
    val icon =
        when {
            source.isCameraInUse -> PenguinR.drawable.camera_ring_card_camera
            charging -> PenguinR.drawable.camera_ring_card_charging
            else -> PenguinR.drawable.camera_ring_card_date
        }
    return PopupChipModel.Shown(
        chipId = PopupChipId.SystemEvent("camera_ring"),
        icons = emptyList(),
        chipText = null,
        isPopupShown = true,
        hidePopup = onClose,
        popupContent =
            PopupContentModel.SystemEvent(
                kind = SystemEventKind.Ongoing,
                title = title,
                text = fullText ?: wifiText,
                actions =
                    listOf(
                        PopupActionModel(
                            context.getString(PenguinR.string.camera_ring_action_battery),
                            onClick = {
                                onClose()
                                source.openBattery()
                            },
                        ),
                        PopupActionModel(
                            context.getString(PenguinR.string.camera_ring_action_wifi),
                            onClick = {
                                onClose()
                                source.openWifi()
                            },
                        ),
                    ),
                progress = battery?.let { it / 100f },
                icon = Icon.Resource(icon, null),
                prominentText = battery?.let { "$it%" },
            ),
    )
}

/** Launcher owns the home pill and says when it is held. */
@Composable
private fun HomePillHold(onHold: () -> Unit) {
    val context = LocalContext.current
    val currentOnHold by rememberUpdatedState(onHold)
    DisposableEffect(context) {
        val receiver =
            object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) = currentOnHold()
            }
        context.registerReceiverAsUser(
            receiver,
            UserHandle.ALL,
            IntentFilter(CameraRingSettings.ACTION_SHOW_CARD),
            android.Manifest.permission.STATUS_BAR_SERVICE,
            /* scheduler= */ null,
            Context.RECEIVER_EXPORTED,
        )
        onDispose { context.unregisterReceiver(receiver) }
    }
}

/**
 * A window at a fixed spot on the screen. One that belongs to the status bar would slide out of the
 * camera along with it. The size is fixed too: a window that wraps its content is first measured at
 * the width of a dialog, which squeezes the ring at low densities.
 */
@Composable
private fun RingWindow(
    x: Int,
    y: Int,
    size: IntSize,
    touchable: Boolean,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val bar = LocalView.current
    val composition = rememberCompositionContext()
    val shown by rememberUpdatedState(content)
    val window =
        remember(context, bar) {
            val type = WindowManager.LayoutParams.TYPE_STATUS_BAR_ADDITIONAL
            ComposeView(context.createWindowContext(type, null)).apply {
                setViewTreeLifecycleOwner(bar.findViewTreeLifecycleOwner())
                setViewTreeViewModelStoreOwner(bar.findViewTreeViewModelStoreOwner())
                setViewTreeSavedStateRegistryOwner(bar.findViewTreeSavedStateRegistryOwner())
                setParentCompositionContext(composition)
                setContent { shown() }
            }
        }
    DisposableEffect(window, x, y, size, touchable) {
        val wm = window.context.getSystemService(WindowManager::class.java)!!
        val params = ringWindowParams(x, y, size, touchable)
        if (window.isAttachedToWindow) wm.updateViewLayout(window, params)
        else wm.addView(window, params)
        onDispose {}
    }
    DisposableEffect(window) {
        onDispose {
            window.context.getSystemService(WindowManager::class.java)!!.removeViewImmediate(window)
            window.disposeComposition()
        }
    }
}

/** Trusted, so that apps under the ring keep their touches. */
private fun ringWindowParams(x: Int, y: Int, size: IntSize, touchable: Boolean) =
    WindowManager.LayoutParams(
            size.width,
            size.height,
            x,
            y,
            // Above the bar, and below the shade and its heads-up notifications.
            WindowManager.LayoutParams.TYPE_STATUS_BAR_ADDITIONAL,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED or
                if (touchable) 0 else WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT,
        )
        .apply {
            title = "CameraRing"
            gravity = Gravity.TOP or Gravity.LEFT
            layoutInDisplayCutoutMode = LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            setFitInsetsTypes(0)
            setTrustedOverlay()
        }

private fun Context.screenSize(): IntSize =
    resources.configuration.windowConfiguration.maxBounds.let { IntSize(it.width(), it.height()) }
