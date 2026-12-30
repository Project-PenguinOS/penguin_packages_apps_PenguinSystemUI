/*
 * Copyright (C) 2026 The PenguinOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.systemui.volume

import android.content.Context
import android.util.AttributeSet
import android.view.View
import android.view.View.MeasureSpec
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.view.children
import androidx.core.view.isGone
import androidx.core.view.marginBottom
import androidx.core.view.marginEnd
import androidx.core.view.marginLeft
import androidx.core.view.marginRight
import androidx.core.view.marginStart
import androidx.core.view.marginTop
import com.android.systemui.res.R as SysR

/** Root of the One UI card. */
class VolumeCardConstraintLayout(context: Context, attrs: AttributeSet?) :
    ConstraintLayout(context, attrs) {

    private val fit by lazy { VolumeCardFit(this) }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        fit.fit(heightMeasureSpec) { super.onMeasure(widthMeasureSpec, it) }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }
}

/** Root of the MyUI card and the captions button under it. */
class VolumeCardLinearLayout(context: Context, attrs: AttributeSet?) :
    LinearLayout(context, attrs) {

    private val fit by lazy { VolumeCardFit(this) }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        fit.fit(heightMeasureSpec) { super.onMeasure(widthMeasureSpec, it) }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }
}

/** Shrinks the sliders of a card as far as the rest of it needs to fit on the screen. */
private class VolumeCardFit(private val root: ViewGroup) {

    private val slider: View = root.requireViewById(SysR.id.volume_dialog_main_slider_container)
    private val floating: LinearLayout =
        root.requireViewById(SysR.id.volume_dialog_floating_sliders_container)
    private val fullWidth = slider.layoutParams.width
    private val fullHeight = slider.layoutParams.height

    fun fit(heightMeasureSpec: Int, measure: (Int) -> Unit) {
        val width = fitWidth()
        var changed = slider.resize(width = width)
        for (child in floating.children) {
            changed = child.resize(width = width) or changed
        }
        if (changed) root.requestLayout()
        if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.UNSPECIFIED) return

        measure(MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
        val rest = root.measuredHeight - slider.measuredHeight - hiddenHeight()
        val height =
            (MeasureSpec.getSize(heightMeasureSpec) - rest).coerceIn(0, fullHeight)
        changed = slider.resize(height = height)
        changed = floating.resize(height = height) or changed
        if (changed) root.requestLayout()
    }

    private fun fitWidth(): Int {
        val count = floating.childCount + 1
        val spacers = (count - 2).coerceAtLeast(0) * (floating.dividerDrawable?.intrinsicWidth ?: 0)
        val room =
            root.resources.displayMetrics.widthPixels -
                root.marginLeft -
                root.marginRight -
                root.paddingLeft -
                root.paddingRight -
                floating.marginStart -
                slider.marginStart -
                slider.marginEnd -
                spacers
        return (room / count).coerceIn(0, fullWidth)
    }

    /** The captions button is only faded out while expanded, and may leave the screen then. */
    private fun hiddenHeight(): Int =
        root.children
            .filter { it.id == SysR.id.odi_captions_icon && !it.isGone && it.alpha == 0f }
            .sumOf { it.measuredHeight + it.marginTop + it.marginBottom }

    private fun View.resize(
        width: Int = layoutParams.width,
        height: Int = layoutParams.height,
    ): Boolean {
        val params = layoutParams
        if (params.width == width && params.height == height) return false
        params.width = width
        params.height = height
        layoutParams = params
        return true
    }
}
