/*
 * Copyright (C) 2026 The PenguinOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.systemui.statusbar.quickactions.popups.ui.compose

import android.graphics.drawable.Drawable
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.core.graphics.drawable.toBitmap
import androidx.palette.graphics.Palette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun Modifier.cosAlbumShake(track: Any?): Modifier {
    val angle = remember { Animatable(0f) }
    var shown by remember { mutableStateOf(track) }
    LaunchedEffect(track) {
        if (shown == track) return@LaunchedEffect
        shown = track
        angle.animateTo(0f, spring(dampingRatio = 0.5f, stiffness = 93.4f), initialVelocity = -3140f)
    }
    return graphicsLayer { rotationZ = angle.value }
}

@Composable
internal fun CosCapsuleArtwork(artwork: Drawable, track: Any?, size: Dp) {
    val bitmap = remember(artwork) { artwork.toBitmap(96, 96).asImageBitmap() }
    Image(
        bitmap = bitmap,
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = Modifier.size(size).clip(CircleShape).cosAlbumShake(track),
    )
}

@Composable
internal fun rememberCosArtTint(artwork: Drawable?): Color {
    var tint by remember { mutableStateOf(Color.Transparent) }
    val ios = islandIosStyle()
    LaunchedEffect(artwork, ios) {
        if (artwork == null || ios) {
            tint = Color.Transparent
            return@LaunchedEffect
        }
        tint =
            withContext(Dispatchers.Default) {
                runCatching {
                        val palette = Palette.from(artwork.toBitmap(64, 64)).generate()
                        val rgb = palette.dominantSwatch?.rgb ?: return@runCatching Color.Transparent
                        val hsv = FloatArray(3)
                        android.graphics.Color.colorToHSV(rgb, hsv)
                        hsv[1] = maxOf(hsv[1], 0.6f)
                        hsv[2] = 0.8f
                        Color(android.graphics.Color.HSVToColor(26, hsv))
                    }
                    .getOrDefault(Color.Transparent)
            }
    }
    return animateColorAsState(tint, tween(450), label = "cos_art_tint").value
}

/** How close two colors are when they read as the same one. */
private const val ONE_TONE = 0.05f

private fun distance(pair: Pair<Color, Color>): Float {
    val red = pair.first.red - pair.second.red
    val green = pair.first.green - pair.second.green
    val blue = pair.first.blue - pair.second.blue
    return red * red + green * green + blue * blue
}

/** The two that differ most once they are lifted to pastels; one color makes both ends. */
private fun mostDistinct(swatches: List<Palette.Swatch>): Pair<Color, Color>? {
    val colors =
        swatches
            .map { swatch ->
                val hsv = FloatArray(3)
                android.graphics.Color.colorToHSV(swatch.rgb, hsv)
                hsv[1] = hsv[1].coerceIn(0.25f, 0.55f)
                hsv[2] = hsv[2].coerceIn(0.85f, 0.95f)
                Color(android.graphics.Color.HSVToColor(hsv))
            }
            .distinct()
    return colors
        .flatMapIndexed { i, first -> colors.drop(i + 1).map { first to it } }
        .maxByOrNull(::distance) ?: colors.firstOrNull()?.let { it to it }
}

/** Lift two distinct artwork colors so the waveform stays pastel and legible on black. */
@Composable
internal fun rememberVoicePrintTint(artwork: Drawable?): Pair<Color, Color> {
    val fallback = Color.White to Color(0xFFD9D9D9)
    var colors by remember { mutableStateOf(fallback) }
    LaunchedEffect(artwork) {
        colors =
            if (artwork == null) fallback
            else withContext(Dispatchers.Default) {
                runCatching {
                    val palette = Palette.from(artwork.toBitmap(64, 64)).generate()
                    val bright =
                        listOfNotNull(
                            palette.lightVibrantSwatch,
                            palette.vibrantSwatch,
                            palette.dominantSwatch,
                            palette.lightMutedSwatch,
                            palette.mutedSwatch,
                        )
                    var pair = mostDistinct(bright) ?: fallback
                    // A cover's second color is often a dark one.
                    if (distance(pair) < ONE_TONE) {
                        val dark = listOfNotNull(palette.darkVibrantSwatch, palette.darkMutedSwatch)
                        pair = mostDistinct(bright + dark) ?: fallback
                    }
                    if (pair.first.blue - pair.first.red < pair.second.blue - pair.second.red) {
                        pair.second to pair.first
                    } else {
                        pair
                    }
                }.getOrDefault(fallback)
            }
    }
    val start by animateColorAsState(colors.first, tween(450), label = "cos_waveform_start")
    val end by animateColorAsState(colors.second, tween(450), label = "cos_waveform_end")
    return start to end
}
