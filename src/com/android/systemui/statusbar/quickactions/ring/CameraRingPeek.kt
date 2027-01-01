/*
 * Copyright (C) 2026 The PenguinOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.systemui.statusbar.quickactions.ring

import android.graphics.drawable.Drawable
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.core.graphics.drawable.toBitmap
import com.android.systemui.statusbar.notification.collection.NotificationEntry
import kotlin.math.roundToInt
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

internal class RingPeek(
    val entry: NotificationEntry,
    val icon: Drawable,
    val sender: String,
    val message: String,
)

/** The message to show right now, while [listening]. */
@OptIn(ExperimentalCoroutinesApi::class)
@Composable
internal fun rememberPeek(
    controller: CameraRingController,
    source: CameraRingSource,
    listening: Boolean,
): RingPeek? {
    val apps = controller.important
    val active = listening && controller.peekEnabled && apps.isNotEmpty()
    val flow =
        remember(source, apps, active) {
            if (!active) flowOf(null)
            else
                source.allowPeek
                    .flatMapLatest { if (it) source.peeks(apps) else flowOf(null) }
                    .flatMapLatest { peek ->
                        peek?.entry?.isSensitive?.map { hide -> peek.takeUnless { hide } }
                            ?: flowOf(null)
                    }
        }
    val peek by flow.collectAsState(null)
    return peek.takeIf { active }
}

@Composable
internal fun PeekText(peek: RingPeek, anchor: RingAnchor, along: Float, room: Float, alpha: Float) {
    val density = LocalDensity.current
    val unit = anchor.unit
    val pixels = (unit * 17).roundToInt().coerceAtLeast(1)
    val icon = remember(peek, pixels) { peek.icon.toBitmap(pixels, pixels).asImageBitmap() }
    Row(
        Modifier.size(with(density) { (room * unit).toDp() }, with(density) { (30 * unit).toDp() })
            .graphicsLayer {
                if (anchor.onSide) {
                    translationY = along * unit
                    rotationZ = if (anchor.edge == RingEdge.Left) 90f else -90f
                } else {
                    translationX = along * unit
                }
                this.alpha = alpha
            },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(with(density) { (3 * unit).toDp() }),
    ) {
        Image(icon, null, Modifier.size(with(density) { pixels.toDp() }).clip(CircleShape))
        Column {
            Text(
                peek.sender,
                color = Color.White,
                fontWeight = FontWeight.SemiBold,
                fontSize = with(density) { (8 * unit).toSp() },
                lineHeight = with(density) { (10 * unit).toSp() },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (peek.message.isNotEmpty()) {
                Text(
                    peek.message,
                    color = Color(0xFFBDC6D1),
                    fontSize = with(density) { (7 * unit).toSp() },
                    lineHeight = with(density) { (9 * unit).toSp() },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
