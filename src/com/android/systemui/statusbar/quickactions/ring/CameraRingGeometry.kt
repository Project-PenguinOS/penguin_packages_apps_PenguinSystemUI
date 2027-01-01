/*
 * Copyright (C) 2026 The PenguinOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.systemui.statusbar.quickactions.ring

import android.content.Context
import android.graphics.Rect
import android.view.View
import com.android.systemui.statusbar.quickactions.popups.shared.DynamicIslandFeatureSettings.readDynamicIslandInt
import com.android.systemui.statusbar.quickactions.popups.ui.compose.topBoundingRectOrNull

object CameraRingSettings {
    /** The ring around the camera in place of the island and the status bar (0, default). */
    const val ENABLED = "status_bar_camera_ring"

    /** Swiping away from the camera opens the bar (1, default). */
    const val SWIPE = "status_bar_camera_ring_swipe"

    /** A short pull on the status bar opens the bar before the shade (1, default). */
    const val PULL = "status_bar_camera_ring_pull"

    const val TIMEOUT = "status_bar_camera_ring_timeout"
    const val FULLSCREEN = "status_bar_camera_ring_fullscreen"
    const val PEEK = "status_bar_camera_ring_peek"

    /** Holding the home pill brings the card down; Launcher reads this too (1, default). */
    const val PILL = "status_bar_camera_ring_pill"

    /** Wi-Fi, signal and battery symbols on both sides of the ring (1, default). */
    const val SYMBOLS = "status_bar_camera_ring_symbols"

    /** What stands across from the signal, see [RingSide]; the number of notifications by default. */
    const val SIDE = "status_bar_camera_ring_side"

    /** With the camera on a side edge: 0 gives the top to apps (default), 1 keeps a normal bar there. */
    const val LANDSCAPE = "status_bar_camera_ring_landscape"

    /** Sent by Launcher when the home pill is held. */
    const val ACTION_SHOW_CARD = "com.penguin.systemui.action.SHOW_CAMERA_RING_CARD"

    fun isEnabled(context: Context) = context.isOn(ENABLED, default = false)

    internal fun Context.isOn(key: String, default: Boolean): Boolean =
        contentResolver.readDynamicIslandInt(key, if (default) 1 else 0) != 0
}

/** A part of the status bar that can stay out while the rest is in the ring. */
internal enum class BarPart(val key: String, val staysByDefault: Boolean = false) {
    Clock("status_bar_camera_ring_keep_clock", staysByDefault = true),
    Notifications("status_bar_camera_ring_keep_notifications"),
    Important("status_bar_camera_ring_keep_important"),
    Wifi("status_bar_camera_ring_keep_wifi"),
    Mobile("status_bar_camera_ring_keep_mobile"),
    Battery("status_bar_camera_ring_keep_battery"),
    Icons("status_bar_camera_ring_keep_icons"),
}

/** In the order of the setting's values. */
internal enum class RingSide {
    Battery,
    Date,
    Notifications,
    Speed,
    Nothing,
}

internal enum class RingEdge {
    Top,
    Left,
    Right,
}

/**
 * Where the ring sits. [unit] is an 11th of the camera hole's radius, which every size in the ring
 * is a multiple of. A [virtual] ring has no hole to circle and sits in the bar's end corner.
 */
internal data class RingAnchor(
    val x: Float,
    val y: Float,
    val unit: Float,
    val edge: RingEdge,
    val virtual: Boolean,
) {
    val outerRadius
        get() = unit * if (virtual) DISC else SLIM_DISC

    val onSide
        get() = edge != RingEdge.Top

    companion object {
        const val DISC = 20f

        /** Around a real camera the black hugs the hole, as if it were all one cutout. */
        const val SLIM_DISC = 18f
        const val HOLE = 11f
    }
}

internal fun View.ringAnchor(): RingAnchor {
    val cutout = display?.cutout
    cutout?.topBoundingRectOrNull()?.toAnchor(RingEdge.Top)?.let { return it }
    cutout?.boundingRectLeft?.toAnchor(RingEdge.Left)?.let { return it }
    cutout?.boundingRectRight?.toAnchor(RingEdge.Right)?.let { return it }

    val density = resources.displayMetrics.density
    val middle = height / 2f
    val inset = VIRTUAL_INSET_DP * density
    return RingAnchor(
        x = if (layoutDirection == View.LAYOUT_DIRECTION_RTL) inset else width - inset,
        y = middle,
        unit = minOf(density, middle / RingAnchor.DISC),
        edge = RingEdge.Top,
        virtual = true,
    )
}

/** Null for a notch, which has nothing to draw a ring around. */
private fun Rect.toAnchor(edge: RingEdge): RingAnchor? {
    if (isEmpty) return null
    val along = if (edge == RingEdge.Top) width() else height()
    val across = if (edge == RingEdge.Top) height() else width()
    if (along >= across * 2) return null
    return RingAnchor(
        exactCenterX(),
        exactCenterY(),
        minOf(width(), height()) / 2f / RingAnchor.HOLE,
        edge,
        virtual = false,
    )
}

private const val VIRTUAL_INSET_DP = 32
