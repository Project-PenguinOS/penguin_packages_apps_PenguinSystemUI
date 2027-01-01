/*
 * Copyright (C) 2026 The PenguinOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.systemui.statusbar.quickactions.ring

import android.graphics.Matrix
import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.platform.AbstractComposeView
import com.android.systemui.res.R
import com.android.systemui.statusbar.StatusIconDisplayable
import kotlin.math.PI
import com.android.systemui.statusbar.StatusBarIconView
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Draws the clock and every icon on its own way into the ring, the nearest one first. It only
 * uses the animation matrix and the transition alpha, which the icons' own layout leaves alone.
 */
internal class TuckedPieces(private val statusBar: ViewGroup) {
    private class Piece(
        val view: View,
        val x: Float,
        val y: Float,
        val ringX: Float,
        val ringY: Float,
        val part: BarPart,
        val barX: Float,
        val outward: Float,
    ) {
        val distance = hypot(x - ringX, y - ringY)
    }

    /** Packages whose notification icons can stay while the others go. */
    var important = emptySet<String>()

    private val moved = mutableSetOf<View>()
    private val unclipped = mutableMapOf<ViewGroup, Pair<Boolean, Boolean>>()
    private val matrix = Matrix()

    /** [shown] is 0 with everything in the ring and 1 with the bar in place; a spring overshoots. */
    fun place(
        shown: Float,
        anchor: RingAnchor,
        stays: Set<BarPart>,
        ring: ClosedFloatingPointRange<Float>,
    ) {
        val pieces = collectAll(anchor)
        val current = pieces.mapTo(mutableSetOf()) { it.view }
        moved.filterNot { it in current }.forEach(::restore)
        moved.retainAll(current)

        val farthest = pieces.maxOfOrNull { it.distance }?.coerceAtLeast(1f) ?: return
        for (piece in pieces) {
            if (piece.part in stays) {
                keep(piece, pieces, stays, ring, (1f - shown).coerceIn(0f, 1f))
                continue
            }
            val lead = (1f - piece.distance / farthest) * STAGGER
            val linear = ((shown - lead) / (1f - STAGGER)).coerceIn(0f, 1f)
            val eased = linear * linear * (3f - 2f * linear)
            val out = if (shown > 1f) shown else eased
            val stretch = sin(eased * PI.toFloat()) * STRETCH
            val scale = MIN_SCALE + (1f - MIN_SCALE) * eased
            matrix.setTranslate(-piece.x, -piece.y)
            matrix.postScale(scale * (1f + stretch), scale * (1f - stretch))
            matrix.postTranslate(
                piece.x + (piece.ringX - piece.x) * (1f - out),
                piece.y + (piece.ringY - piece.y) * (1f - out),
            )
            piece.view.setAnimationMatrix(matrix)
            piece.view.transitionAlpha = (eased / FADE).coerceIn(0f, 1f)
            moved += piece.view
        }
    }

    /** How far the innermost icon that stays moves outwards once the others are in the ring. */
    fun freedWidth(anchor: RingAnchor, stays: Set<BarPart>, outward: Float): Float {
        val pieces = collectAll(anchor)
        return pieces
            .filter {
                it.part in stays && it.outward == outward && it.view.visibility == View.VISIBLE
            }
            .maxOfOrNull { goneWidth(it, pieces, stays) } ?: 0f
    }

    private fun collectAll(anchor: RingAnchor): List<Piece> {
        val pieces = mutableListOf<Piece>()
        for (id in SIDES) {
            val side = statusBar.findViewById<View>(id) ?: continue
            val middle = side.offsetInBar { it.left.toFloat() } + side.width / 2f
            val outward = if (middle < statusBar.width / 2f) -1f else 1f
            collect(side, anchor, BarPart.Icons, outward, pieces)
        }
        return pieces
    }

    /** What lies further out than [piece] and doesn't stay. */
    private fun goneWidth(piece: Piece, all: List<Piece>, stays: Set<BarPart>): Float =
        all.filter {
                val apart = (it.barX - piece.barX) * piece.outward
                it.part !in stays &&
                    it.view.visibility == View.VISIBLE &&
                    it.outward == piece.outward &&
                    // Empty containers lie across the others and leave no gap.
                    apart >= (it.view.width + piece.view.width) / 2f - 1f
            }
            .sumOf { it.view.width }
            .toFloat()

    /** Closes the gaps the others leave, and steps aside where the ring needs the room. */
    private fun keep(
        piece: Piece,
        all: List<Piece>,
        stays: Set<BarPart>,
        ring: ClosedFloatingPointRange<Float>,
        tucked: Float,
    ) {
        val shift = piece.outward * tucked * goneWidth(piece, all, stays)
        val half = piece.view.width / 2f
        val at = piece.barX + shift
        val covered = at + half > ring.start && at - half < ring.endInclusive
        matrix.setTranslate(shift, 0f)
        piece.view.setAnimationMatrix(matrix)
        piece.view.transitionAlpha = if (covered) 1f - tucked else 1f
        moved += piece.view
    }

    fun reset() {
        moved.forEach(::restore)
        moved.clear()
        unclipped.forEach { (group, clips) ->
            group.clipChildren = clips.first
            group.clipToPadding = clips.second
        }
        unclipped.clear()
    }

    private fun restore(view: View) {
        view.setAnimationMatrix(null)
        view.transitionAlpha = 1f
    }

    /** Goes down to what reads as one thing: a clock, an icon, a battery. */
    private fun collect(
        view: View,
        anchor: RingAnchor,
        inside: BarPart,
        outward: Float,
        into: MutableList<Piece>,
    ) {
        if (view.visibility == View.GONE || view.width == 0 || view.height == 0) return
        val part = view.part(inside)
        if (
            view is ViewGroup &&
                view.childCount > 0 &&
                view !is StatusIconDisplayable &&
                view !is AbstractComposeView
        ) {
            if (view !in unclipped) unclipped[view] = view.clipChildren to view.clipToPadding
            view.clipChildren = false
            view.clipToPadding = false
            for (index in 0 until view.childCount) {
                collect(view.getChildAt(index), anchor, part, outward, into)
            }
            return
        }
        // In the view's own space before its translation, which is where the matrix applies.
        val x = view.width / 2f + view.translationX
        val y = view.height / 2f + view.translationY
        val left = view.offsetInBar { it.left + if (it === view) 0f else it.translationX }
        val top = view.offsetInBar { it.top + if (it === view) 0f else it.translationY }
        into += Piece(view, x, y, anchor.x - left, anchor.y - top, part, left + x, outward)
    }

    private fun View.part(inside: BarPart): BarPart =
        when {
            id == R.id.clock -> BarPart.Clock
            id == R.id.notification_icon_area -> BarPart.Notifications
            inside == BarPart.Notifications ->
                if (this is StatusBarIconView && notification?.packageName in important) {
                    BarPart.Important
                } else {
                    inside
                }
            this is StatusIconDisplayable ->
                when (slot) {
                    context.getString(com.android.internal.R.string.status_bar_wifi) ->
                        BarPart.Wifi
                    // Two SIMs share one icon in a slot of its own.
                    context.getString(com.android.internal.R.string.status_bar_stacked_mobile),
                    context.getString(com.android.internal.R.string.status_bar_mobile) ->
                        BarPart.Mobile
                    else -> BarPart.Icons
                }
            (parent as? View)?.id == R.id.system_icons && id != R.id.statusIcons ->
                BarPart.Battery
            else -> inside
        }

    private inline fun View.offsetInBar(offset: (View) -> Float): Float {
        var total = 0f
        var at: View? = this
        while (at != null && at !== statusBar) {
            total += offset(at)
            at = at.parent as? View
        }
        return total
    }

    private companion object {
        val SIDES =
            listOf(R.id.status_bar_start_side_container, R.id.status_bar_end_side_container)
        const val STAGGER = 0.35f
        const val STRETCH = 0.18f
        const val MIN_SCALE = 0.2f
        const val FADE = 0.3f
    }
}
