/*
 * Copyright (C) 2026 The PenguinOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.systemui.statusbar.quickactions.ring

import android.animation.ValueAnimator
import android.database.ContentObserver
import android.graphics.PorterDuff
import android.graphics.Rect
import android.graphics.RectF
import android.hardware.input.InputManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.UserHandle
import android.provider.Settings
import android.view.DisplayInfo
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.FrameLayout
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.util.lerp
import androidx.dynamicanimation.animation.FloatValueHolder
import androidx.dynamicanimation.animation.SpringAnimation
import androidx.dynamicanimation.animation.SpringForce
import com.android.systemui.res.R
import com.android.systemui.statusbar.notification.icon.domain.interactor.StatusBarIconChoices
import com.android.systemui.statusbar.phone.PhoneStatusBarView
import com.android.systemui.statusbar.quickactions.popups.shared.DynamicIslandFeatureSettings.readDynamicIslandInt
import com.android.systemui.statusbar.quickactions.ring.CameraRingSettings.isOn
import com.android.systemui.statusbar.window.StatusBarWindowView
import com.penguin.systemui.R as PenguinR
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * How far the pill reaches past the ring on both sides, in ring units: tucked away, with the bar
 * open, and the room that icons have to leave in both cases, which sits out short visits.
 */
internal data class RingReach(
    val start: Float = 0f,
    val end: Float = 0f,
    val openStart: Float = 0f,
    val openEnd: Float = 0f,
    val roomStart: Float = 0f,
    val roomEnd: Float = 0f,
    val openRoomStart: Float = 0f,
    val openRoomEnd: Float = 0f,
) {
    fun start(openness: Float) = lerp(start, openStart, openness.coerceIn(0f, 1f))

    fun end(openness: Float) = lerp(end, openEnd, openness.coerceIn(0f, 1f))
}

/**
 * Tucks the status bar into the ring and out of it, and takes the touches beside the camera. The
 * shade still gets every gesture that is not the ring's, replayed from where it began.
 */
internal class CameraRingController(
    private val statusBar: PhoneStatusBarView,
    private val onEnabledChanged: () -> Unit,
) {
    private val context = statusBar.context
    private val density
        get() = statusBar.resources.displayMetrics.density

    var enabled by mutableStateOf(CameraRingSettings.isEnabled(context))
        private set

    /** What stays in the bar while the rest is in the ring. */
    var kept by mutableStateOf(readKept())
        private set

    var symbolsOn by mutableStateOf(context.isOn(CameraRingSettings.SYMBOLS, default = true))
        private set

    var side by mutableStateOf(readSide())
        private set

    var dimRing by mutableStateOf(context.isOn(CameraRingSettings.FULLSCREEN, default = true))
        private set

    var peekEnabled by mutableStateOf(context.isOn(CameraRingSettings.PEEK, default = false))
        private set

    var important by mutableStateOf(StatusBarIconChoices.read(context).important)
        private set

    private var timeout = readTimeout()

    /** The bar is out until a swipe puts it into the ring, and stays there until another. */
    var manual by mutableStateOf(timeout == MANUAL)
        private set

    /** What the last swipe in manual mode asked for. */
    private var staysOut = true

    private val restsAt
        get() = if (manual && staysOut) 1f else 0f

    private var landscapeBar by mutableStateOf(readLandscapeBar())

    /** The camera is on a side edge, and the status bar stays along the top as if there were no ring. */
    val plainBar
        get() = landscapeBar && anchor.onSide

    val keepClock
        get() = BarPart.Clock in kept

    // How far the symbols reach past the ring towards the start and the end, in ring units.
    private var reach = RingReach()

    /** Where the second activity's bubble is, along the edge from the camera. */
    var bubble: ClosedFloatingPointRange<Float>? = null

    /** Opens the second activity's card. */
    var showBubble: () -> Unit = {}

    /** Music that was playing stays in the pill for a while after a pause. */
    var musicStays by mutableStateOf(false)

    /** When the music in the pill was paused, or 0. */
    var pausedAt = 0L

    /** The song the pill has introduced already. */
    var introduced: String? = null

    var anchor by mutableStateOf(statusBar.ringAnchor())
        private set

    /** 0 is the ring alone, 1 the whole bar. */
    var openness by mutableFloatStateOf(0f)
        private set

    /** Arrows pointing away from the camera, after a touch on it. */
    var nudging by mutableStateOf(false)
        private set

    /** Opens the card. Set by the ring, which knows what there is to show. */
    var showCard: () -> Unit = {}

    private var unlocked = false
    private var visible = false
    private var tucking = false

    private val handler = Handler(Looper.getMainLooper())
    private val tuck = Runnable { settle(0f) }
    private val endNudge = Runnable { nudging = false }
    private val reserve = Runnable(::reserveRoom)
    private val ownPadding = mutableSetOf<View>()
    private var animator: SpringAnimation? = null
    private val pieces =
        TuckedPieces(statusBar).apply { important = this@CameraRingController.important }

    /** The ring is drawn in a window without touches, so screen readers get this in its place. */
    private val label =
        View(context).apply {
            contentDescription = context.getString(PenguinR.string.camera_ring_label)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            accessibilityDelegate =
                object : View.AccessibilityDelegate() {
                    override fun onInitializeAccessibilityNodeInfo(
                        host: View,
                        info: AccessibilityNodeInfo,
                    ) {
                        super.onInitializeAccessibilityNodeInfo(host, info)
                        info.className = Button::class.java.name
                        info.isClickable = true
                        info.addAction(
                            AccessibilityNodeInfo.AccessibilityAction(
                                AccessibilityNodeInfo.ACTION_CLICK,
                                context.getString(PenguinR.string.camera_ring_open_card),
                            )
                        )
                        info.addAction(
                            AccessibilityNodeInfo.AccessibilityAction(
                                PenguinR.id.camera_ring_toggle_bar,
                                context.getString(
                                    if (openness > OPEN_AT) PenguinR.string.camera_ring_close_bar
                                    else PenguinR.string.camera_ring_open_bar
                                ),
                            )
                        )
                    }

                    override fun performAccessibilityAction(
                        host: View,
                        action: Int,
                        args: Bundle?,
                    ): Boolean {
                        when (action) {
                            AccessibilityNodeInfo.ACTION_CLICK -> showCard()
                            PenguinR.id.camera_ring_toggle_bar -> toggleBar()
                            else -> return super.performAccessibilityAction(host, action, args)
                        }
                        return true
                    }
                }
        }

    private val settingObserver =
        object : ContentObserver(handler) {
            override fun onChange(selfChange: Boolean) {
                val wasEnabled = enabled
                enabled = CameraRingSettings.isEnabled(context)
                kept = readKept()
                side = readSide()
                important = StatusBarIconChoices.read(context).important
                pieces.important = important
                dimRing = context.isOn(CameraRingSettings.FULLSCREEN, default = true)
                peekEnabled = context.isOn(CameraRingSettings.PEEK, default = false)
                landscapeBar = readLandscapeBar()
                val previous = timeout
                timeout = readTimeout()
                manual = timeout == MANUAL
                if (!enabled) {
                    update(false, false)
                } else if (manual && timeout != previous) {
                    staysOut = true
                    rest()
                } else if (
                    timeout != previous &&
                        (handler.hasCallbacks(tuck) || previous <= 0 && openness == 1f)
                ) {
                    handler.removeCallbacks(tuck)
                    scheduleTuck()
                }
                symbolsOn = context.isOn(CameraRingSettings.SYMBOLS, default = true)
                anchor = statusBar.ringAnchor()
                if (enabled && !wasEnabled && visible && !manual) tuckIn() else applyTuck()
                shareTop()
                placeLabel()
                scheduleReserve()
                if (enabled != wasEnabled) onEnabledChanged()
            }
        }

    init {
        val keys =
            listOf(
                CameraRingSettings.ENABLED,
                CameraRingSettings.SYMBOLS,
                CameraRingSettings.SIDE,
                CameraRingSettings.TIMEOUT,
                CameraRingSettings.FULLSCREEN,
                CameraRingSettings.PEEK,
                CameraRingSettings.LANDSCAPE,
                StatusBarIconChoices.IMPORTANT,
            ) +
                BarPart.entries.map { it.key }
        for (key in keys) {
            context.contentResolver.registerContentObserver(
                Settings.System.getUriFor(key),
                false,
                settingObserver,
                UserHandle.USER_ALL,
            )
        }
        statusBar.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            if (enabled) {
                anchor = statusBar.ringAnchor()
                applyTuck()
                handler.post(::shareTop)
                handler.post(::placeLabel)
                scheduleReserve()
            }
        }
        statusBar.setTouchInterceptor(::onStatusBarTouch)
    }

    fun destroy() {
        context.contentResolver.unregisterContentObserver(settingObserver)
        handler.removeCallbacksAndMessages(null)
        animator?.cancel()
        pieces.reset()
        window?.setTopGivenToApps(StatusBarWindowView.NO_ROTATION, false)
        setBarBackgroundShown(true)
    }

    private val window
        get() = statusBar.rootView as? StatusBarWindowView

    /** Touches along the top reach the app, and the shade only takes a pull. */
    private val topIsShared
        get() = topFree && visible && anchor.onSide

    private val topFree
        get() = enabled && !manual && !landscapeBar

    /** With everything beside the camera the strip along the top would be empty, so apps get it. */
    private fun shareTop() {
        val display = statusBar.display ?: return
        val info = DisplayInfo()
        if (!display.getDisplayInfo(info)) return
        val onSide =
            info.displayCutout?.run { !boundingRectLeft.isEmpty || !boundingRectRight.isEmpty }
                ?: false
        val sideways = if (onSide) info.rotation % 2 else 1 - info.rotation % 2
        window?.setTopGivenToApps(
            if (topFree && !anchor.virtual) sideways else StatusBarWindowView.NO_ROTATION,
            topIsShared,
        )
        // Hiding the bar would show its background for a moment, as a strip over the app.
        setBarBackgroundShown(!(topFree && unlocked && anchor.onSide))
    }

    private fun setBarBackgroundShown(shown: Boolean) {
        window
            ?.findViewById<View>(R.id.status_bar_container)
            ?.background
            ?.setTintMode(if (shown) PorterDuff.Mode.DST else PorterDuff.Mode.CLEAR)
    }

    /** The bar stays tucked in behind the shade, but only a [visible] ring takes touches. */
    fun update(unlocked: Boolean, visible: Boolean) {
        if (unlocked == this.unlocked && visible == this.visible) return
        val justUnlocked = unlocked && !this.unlocked
        this.unlocked = unlocked
        this.visible = visible
        if (!visible) {
            if (drag != Drag.Shade) tracking = false
            label.stateDescription = null
            showCard = {}
            showBubble = {}
            handler.removeCallbacks(tuck)
            animator?.cancel()
            openness = restsAt
        }
        if (justUnlocked && visible && enabled && restsAt == 0f) tuckIn() else applyTuck()
        shareTop()
        placeLabel()
    }

    /** Fades out what the open card lies over: the clock and the icons on both sides. */
    fun setBarAlpha(alpha: Float) {
        for (id in SIDE_CONTENTS) statusBar.findViewById<View>(id)?.transitionAlpha = alpha
    }

    /** What the ring shows, in words. */
    fun describe(state: String) {
        label.stateDescription = state
    }

    fun setReach(to: RingReach) {
        if (to == reach) return
        val relayout =
            to.roomStart != reach.roomStart ||
                to.roomEnd != reach.roomEnd ||
                to.openRoomStart != reach.openRoomStart ||
                to.openRoomEnd != reach.openRoomEnd
        reach = to
        applyTuck()
        if (relayout) scheduleReserve()
    }

    fun setPeekArea(reach: Float?) {
        if (reach == null) {
            statusBar.setCameraPeekBounds(null)
            return
        }
        val gap = if (anchor.virtual) anchor.outerRadius else NO_TOUCH_DP * density
        val edge = anchor.x + reach
        val near = anchor.x + if (reach > 0) gap else -gap
        val bounds = Rect(
            minOf(near, edge).roundToInt(),
            (anchor.y - anchor.outerRadius).roundToInt().coerceAtLeast(0),
            maxOf(near, edge).roundToInt(),
            (anchor.y + anchor.outerRadius).roundToInt().coerceAtMost(statusBar.height),
        )
        statusBar.setCameraPeekBounds(bounds)
    }

    /** The ring with its symbols, on the screen; the card grows out of it. */
    fun pillBounds(): RectF {
        val before = anchor.outerRadius + reach.start(openness) * anchor.unit
        val after = anchor.outerRadius + reach.end(openness) * anchor.unit
        val across = anchor.outerRadius
        return if (anchor.onSide) {
            RectF(anchor.x - across, anchor.y - before, anchor.x + across, anchor.y + after)
        } else {
            RectF(anchor.x - before, anchor.y - across, anchor.x + after, anchor.y + across)
        }
    }

    private fun readKept() =
        BarPart.entries
            .filterTo(mutableSetOf()) { context.isOn(it.key, it.staysByDefault) }
            .apply { if (BarPart.Notifications in this) add(BarPart.Important) }

    private fun readSide() =
        RingSide.entries.getOrElse(
            context.contentResolver.readDynamicIslandInt(
                CameraRingSettings.SIDE,
                RingSide.Notifications.ordinal,
            )
        ) {
            RingSide.Notifications
        }

    private fun readLandscapeBar() = context.isOn(CameraRingSettings.LANDSCAPE, default = false)

    fun toggleBar() {
        if (plainBar) return
        staysOut = openness <= OPEN_AT
        settle(if (staysOut) 1f else 0f)
    }

    /** Back to how manual mode was left, after something else needed the room. */
    fun rest() {
        if (!manual) return
        if (visible) settle(restsAt) else openness = restsAt
    }

    private fun placeLabel() {
        if (!enabled || !visible || anchor.onSide) {
            label.visibility = View.GONE
            return
        }
        val size = (anchor.outerRadius * 2).roundToInt()
        val params = label.layoutParams
        if (params == null) {
            statusBar.addView(
                label,
                FrameLayout.LayoutParams(size, size, Gravity.TOP or Gravity.LEFT),
            )
        } else if (params.width != size) {
            params.width = size
            params.height = size
            label.layoutParams = params
        }
        label.translationX = anchor.x - anchor.outerRadius
        label.translationY = anchor.y - anchor.outerRadius
        label.visibility = View.VISIBLE
    }

    /** The whole bar was showing; now it goes into the ring. */
    private fun tuckIn() {
        moveTo(1f)
        settle(0f)
    }

    fun settle(target: Float, velocity: Float = 0f) {
        handler.removeCallbacks(tuck)
        animator?.cancel()
        if (target == 1f) scheduleTuck()
        if (openness == target && (target == 0f || velocity == 0f)) return
        if (!ValueAnimator.areAnimatorsEnabled()) {
            moveTo(target)
            return
        }
        animator =
            SpringAnimation(FloatValueHolder(openness)).apply {
                spring =
                    SpringForce(target)
                        .setStiffness(if (target == 1f) OPEN_STIFFNESS else TUCK_STIFFNESS)
                        .setDampingRatio(if (target == 1f) OPEN_DAMPING else TUCK_DAMPING)
                minimumVisibleChange = 0.002f
                setStartVelocity(velocity)
                addUpdateListener { _, value, _ -> moveTo(value) }
                addEndListener { _, cancelled, _, _ -> if (!cancelled) moveTo(target) }
                start()
            }
    }

    private fun readTimeout() =
        when (val seconds = context.contentResolver.readDynamicIslandInt(CameraRingSettings.TIMEOUT, 5)) {
            -1 -> MANUAL
            0, 3, 10 -> seconds * 1000
            else -> 5000
        }

    private fun scheduleTuck() {
        if (timeout <= 0) return
        val recommended =
            context
                .getSystemService(AccessibilityManager::class.java)
                ?.getRecommendedTimeoutMillis(timeout, AccessibilityManager.FLAG_CONTENT_ICONS)
                ?: timeout
        handler.postDelayed(tuck, recommended.toLong())
    }

    private fun moveTo(value: Float) {
        val wasClosed = openness <= 0f
        openness = value
        applyTuck()
        if (wasClosed != value <= 0f) scheduleReserve()
    }

    private fun applyTuck() {
        val tucks = enabled && unlocked
        if (!tucks && !tucking) return
        tucking = tucks
        val shown =
            when {
                !tucks || plainBar -> 1f
                anchor.onSide && !manual -> 0f
                else -> openness
            }
        val stays = if (tucks && !anchor.onSide) kept else emptySet()
        makeRoom(tucks)
        // Hiding a whole side as well keeps an icon that turns up later from showing.
        val hidden = if (shown <= 0f) 0f else 1f
        statusBar.findViewById<View>(R.id.status_bar_start_side_container)?.transitionAlpha =
            if (START_PARTS.any { it in stays }) 1f else hidden
        statusBar.findViewById<View>(R.id.status_bar_end_side_container)?.transitionAlpha =
            if (END_PARTS.any { it in stays }) 1f else hidden
        if (shown == 1f || shown <= 0f && stays.isEmpty()) {
            pieces.reset()
        } else {
            val ring =
                anchor.x - anchor.outerRadius - reach.start(shown) * anchor.unit..
                    anchor.x + anchor.outerRadius + reach.end(shown) * anchor.unit
            pieces.place(shown, anchor, stays, ring)
        }
    }

    /** Moves the bar's contents in from under a ring that sits in one of its corners. */
    private fun makeRoom(tucks: Boolean) {
        val width = statusBar.width
        val inwards = if (anchor.x > width / 2f) reach.start(openness) else reach.end(openness)
        val gap = anchor.outerRadius + inwards * anchor.unit + RING_GAP_DP * density
        for (id in SIDES) {
            val side = statusBar.findViewById<View>(id) ?: continue
            val at = side.boundsInBar()
            val onLeft = at.exactCenterX() < width / 2f
            side.translationX =
                when {
                    !tucks || anchor.onSide -> 0f
                    onLeft && anchor.x < width / 4f -> maxOf(0f, anchor.x + gap - at.left)
                    !onLeft && anchor.x > width * 3 / 4f -> minOf(0f, anchor.x - gap - at.right)
                    else -> 0f
                }
        }
    }

    /** Once things have settled: a new width lays the bar out again. */
    private fun scheduleReserve() {
        handler.removeCallbacks(reserve)
        handler.postDelayed(reserve, RESERVE_DELAY_MILLIS)
    }

    /**
     * The bar only leaves room for the camera hole. This keeps the icons clear of the ring as well,
     * and of its symbols on a side where something stays; what doesn't fit turns into a dot.
     */
    private fun reserveRoom() {
        val ringed = enabled && !anchor.virtual && !anchor.onSide
        val gap = ICON_GAP_DP * density
        for (id in SIDES) {
            val side = statusBar.findViewById<View>(id) ?: continue
            val at = side.boundsInBar()
            val start = id == R.id.status_bar_start_side_container
            val onLeft = at.exactCenterX() < statusBar.width / 2f
            // Important ones come first, and the few that end up under the symbols fade out.
            val stays =
                if (start) BarPart.Notifications in kept else kept.any { it in END_PARTS }
            val open = if (onLeft) reach.openRoomStart else reach.openRoomEnd
            val tucked = if (onLeft) reach.roomStart else reach.roomEnd
            val half =
                anchor.outerRadius + (if (stays) maxOf(open, tucked) else open) * anchor.unit + gap
            // With the bar closed, what went into the ring leaves its place to what stays.
            val freed =
                if (ringed && !start && !plainBar && unlocked && openness <= 0f) {
                    pieces.freedWidth(anchor, kept, if (onLeft) -1f else 1f)
                } else {
                    0f
                }
            val room =
                when {
                    !ringed -> 0f
                    onLeft && anchor.x > at.left + half -> at.right - (anchor.x - half)
                    !onLeft && anchor.x < at.right - half -> anchor.x + half - at.left
                    else -> 0f
                }.let { it - freed }.coerceAtLeast(0f).roundToInt()
            if (room == 0 && side !in ownPadding) continue
            if (room == 0) ownPadding -= side else ownPadding += side
            val left = if (onLeft) 0 else room
            val right = if (onLeft) room else 0
            if (side.paddingLeft != left || side.paddingRight != right) {
                side.setPadding(left, side.paddingTop, right, side.paddingBottom)
            }
        }
    }

    private fun View.boundsInBar() =
        Rect(0, 0, width, height).also { statusBar.offsetDescendantRectToMyCoords(this, it) }

    private enum class Drag {
        Undecided,
        Sideways,
        Pull,
        Camera,
        Shade,
        /** Left to the app below. */
        App,
    }

    private var drag = Drag.Undecided
    private var tracking = false
    private var replaying = false
    private var downX = 0f
    private var downY = 0f
    private var downOpenness = 0f
    private var shadeOffset = 0f
    private var dragTime = 0L
    private var dragValue = 0f
    private var dragVelocity = 0f

    private val wasOpen
        get() = downOpenness > OPEN_AT

    private fun onStatusBarTouch(event: MotionEvent): Boolean {
        if (replaying) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                tracking = enabled && visible && !plainBar
                if (tracking) begin(event.x, event.y)
            }
            MotionEvent.ACTION_MOVE -> if (tracking) onMove(event)
            MotionEvent.ACTION_UP,
            MotionEvent.ACTION_CANCEL ->
                if (tracking) {
                    tracking = false
                    onEnd(event)
                    return true
                }
            else -> if (tracking && drag == Drag.Shade) forward(event)
        }
        return tracking
    }

    private fun begin(x: Float, y: Float) {
        handler.removeCallbacks(tuck)
        animator?.cancel()
        downX = x
        downY = y
        downOpenness = openness.coerceIn(0f, 1f)
        dragTime = 0L
        dragVelocity = 0f
        val fromCamera = if (anchor.onSide) y - anchor.y else x - anchor.x
        val onCamera = !anchor.virtual && abs(fromCamera) < NO_TOUCH_DP * density
        drag = if (onCamera) Drag.Camera else Drag.Undecided
        if (onCamera) nudge()
    }

    private fun onMove(event: MotionEvent) {
        val dx = event.x - downX
        val dy = event.y - downY
        when (drag) {
            Drag.Undecided -> {
                if (hypot(dx, dy) < ViewConfiguration.get(context).scaledTouchSlop) return
                val sideways = abs(dx) > abs(dy)
                if (topIsShared) {
                    if (sideways || dy < 0) {
                        drag = Drag.App
                    } else {
                        statusBar.viewRootImpl?.inputToken?.let {
                            context.getSystemService(InputManager::class.java)?.pilferPointers(it)
                        }
                        handOver(event, 0f)
                    }
                    return
                }
                drag =
                    when {
                        sideways &&
                            (isBeside(downX) || wasOpen && dx * awayFrom(downX) < 0) &&
                            isOn(CameraRingSettings.SWIPE) -> Drag.Sideways
                        // From an open bar the shade follows straight away.
                        !sideways &&
                            isOn(CameraRingSettings.PULL) &&
                            (downOpenness < 1f || dy < 0) -> Drag.Pull
                        else -> {
                            handOver(event, 0f)
                            return
                        }
                    }
                onMove(event)
            }
            Drag.Sideways -> {
                val travel = swipeTravel(downX - anchor.x)
                dragTo(downOpenness + dx * awayFrom(downX) / travel, event.eventTime)
            }
            Drag.Pull -> {
                dragTo(downOpenness + dy / (PULL_DP * density), event.eventTime)
                if (dy > SHADE_DP * density) handOver(event, dy)
            }
            // A long pull still reaches the shade, even when it starts on the camera.
            Drag.Camera -> if (dy > SHADE_DP * density) handOver(event, dy)
            Drag.Shade -> forward(event)
            Drag.App -> {}
        }
    }

    private fun onEnd(event: MotionEvent) {
        val cancelled = event.actionMasked == MotionEvent.ACTION_CANCEL
        when (drag) {
            Drag.Undecided -> {
                settle(if (wasOpen) 1f else 0f)
                if (cancelled || topIsShared) return
                if (isOnBubble(downX - anchor.x)) tapBubble()
                else if (isBeside(downX)) tapCard()
                else replayTap(event)
            }
            Drag.Sideways,
            Drag.Pull -> release(cancelled)
            Drag.Camera,
            Drag.App -> settle(if (wasOpen) 1f else 0f)
            Drag.Shade -> {
                forward(event)
                settle(if (openness > OPEN_AT) 1f else 0f)
            }
        }
    }

    /** Touches on the strip beside the camera while it sits on a side edge, in screen space. */
    fun onSideTouch(event: MotionEvent) {
        if (!enabled || !visible) return
        val along = event.rawY - downY
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> begin(event.rawX, event.rawY)
            MotionEvent.ACTION_MOVE -> {
                if (
                    drag == Drag.Undecided &&
                        abs(along) >= ViewConfiguration.get(context).scaledTouchSlop &&
                        isOn(CameraRingSettings.SWIPE) &&
                        !plainBar
                ) {
                    drag = Drag.Sideways
                }
                if (drag == Drag.Sideways) {
                    val away = if (downY < anchor.y) -1 else 1
                    val travel = swipeTravel(downY - anchor.y)
                    dragTo(downOpenness + along * away / travel, event.eventTime)
                }
            }
            MotionEvent.ACTION_UP,
            MotionEvent.ACTION_CANCEL -> {
                val cancelled = event.actionMasked == MotionEvent.ACTION_CANCEL
                if (drag == Drag.Sideways) {
                    release(cancelled)
                } else {
                    settle(if (wasOpen) 1f else 0f)
                    if (drag == Drag.Undecided && !cancelled) {
                        if (isOnBubble(downY - anchor.y)) tapBubble() else tapCard()
                    }
                }
            }
        }
    }

    private fun dragTo(value: Float, time: Long) {
        if (time > dragTime) {
            if (dragTime > 0L) dragVelocity = (value - dragValue) * 1000f / (time - dragTime)
            dragTime = time
            dragValue = value
        }
        moveTo(value.coerceIn(0f, 1f))
    }

    private fun release(cancelled: Boolean) {
        val open = if (cancelled) wasOpen else openness > OPEN_AT
        staysOut = open
        if (!open || wasOpen) {
            val velocity = if (openness == 1f) 0f else dragVelocity
            settle(if (open) 1f else 0f, velocity.coerceIn(-MAX_VELOCITY, MAX_VELOCITY))
            return
        }
        statusBar.performHapticFeedback(HapticFeedbackConstants.GESTURE_THRESHOLD_ACTIVATE)
        // A swipe can pull the bar all the way out, which leaves the spring nothing but its speed.
        val fastest = MAX_VELOCITY + (MAX_BOUNCE - MAX_VELOCITY) * openness
        settle(1f, dragVelocity.coerceIn(MIN_BOUNCE, fastest))
    }

    private fun nudge() {
        nudging = true
        handler.removeCallbacks(endNudge)
        handler.postDelayed(endNudge, NUDGE_MILLIS)
    }

    private fun tapCard() {
        statusBar.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
        showCard()
    }

    private fun isOnBubble(along: Float) = !wasOpen && bubble?.contains(along) == true

    private fun tapBubble() {
        statusBar.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
        showBubble()
    }

    /** The direction along the bar that leads away from the ring at [x]. */
    private fun awayFrom(x: Float) =
        when {
            anchor.virtual -> if (anchor.x > statusBar.width / 2f) -1 else 1
            x < anchor.x -> -1
            else -> 1
        }

    /** A swipe that closes the bar heads for the camera, and has to be done before it gets there. */
    private fun swipeTravel(fromCamera: Float): Float {
        val full = SWIPE_DP * density
        if (!wasOpen || anchor.virtual) return full
        return (abs(fromCamera) - NO_TOUCH_DP * density).coerceIn(CLOSE_DP * density, full)
    }

    /** Next to the camera, or anywhere on a pill that reaches further than that. */
    private fun isBeside(x: Float): Boolean {
        if (anchor.onSide) return false
        val pill = pillBounds()
        return abs(x - anchor.x) < BESIDE_DP * density ||
            x in pill.left..pill.right ||
            isOnBubble(x - anchor.x)
    }

    private fun isOn(key: String) = context.isOn(key, default = true)

    /** Gives the rest of the gesture to the shade, as if it had begun [offset] further down. */
    private fun handOver(event: MotionEvent, offset: Float) {
        drag = Drag.Shade
        shadeOffset = offset
        val down = MotionEvent.obtain(event)
        down.action = MotionEvent.ACTION_DOWN
        down.setLocation(if (offset == 0f) downX else event.x, downY)
        replay { statusBar.dispatchTouchEvent(down) }
        down.recycle()
        forward(event)
    }

    private fun forward(event: MotionEvent) {
        val moved = MotionEvent.obtain(event)
        moved.offsetLocation(0f, -shadeOffset)
        replay { statusBar.dispatchTouchEvent(moved) }
        moved.recycle()
    }

    /** Icons that are tucked away can't be tapped, but the bar itself still can. */
    private fun replayTap(up: MotionEvent) {
        val down = MotionEvent.obtain(up)
        down.action = MotionEvent.ACTION_DOWN
        for (event in listOf(down, up)) {
            replay {
                if (wasOpen) statusBar.dispatchTouchEvent(event) else statusBar.onTouchEvent(event)
            }
        }
        down.recycle()
    }

    private inline fun replay(block: () -> Unit) {
        replaying = true
        try {
            block()
        } finally {
            replaying = false
        }
    }

    companion object {
        /** How far open counts as open. */
        const val OPEN_AT = 0.4f

        private val SIDES =
            listOf(R.id.status_bar_start_side_container, R.id.status_bar_end_side_container)
        private val SIDE_CONTENTS =
            listOf(R.id.status_bar_start_side_content, R.id.status_bar_end_side_content)
        private val START_PARTS =
            listOf(BarPart.Notifications, BarPart.Important, BarPart.Icons, BarPart.Clock)
        private val END_PARTS =
            listOf(BarPart.Wifi, BarPart.Mobile, BarPart.Battery, BarPart.Icons)
        private const val NO_TOUCH_DP = 32
        private const val BESIDE_DP = 110
        private const val SWIPE_DP = 80
        private const val CLOSE_DP = 24
        private const val PULL_DP = 60
        private const val SHADE_DP = 100
        private const val RING_GAP_DP = 8
        private const val ICON_GAP_DP = 4
        private const val RESERVE_DELAY_MILLIS = 60L
        private const val OPEN_STIFFNESS = 210f
        private const val OPEN_DAMPING = 0.72f
        private const val TUCK_STIFFNESS = 170f
        private const val TUCK_DAMPING = 1f
        private const val MAX_VELOCITY = 12f
        private const val MIN_BOUNCE = 2.5f
        private const val MAX_BOUNCE = 3.5f
        private const val NUDGE_MILLIS = 900L
        private const val MANUAL = -1
    }
}
