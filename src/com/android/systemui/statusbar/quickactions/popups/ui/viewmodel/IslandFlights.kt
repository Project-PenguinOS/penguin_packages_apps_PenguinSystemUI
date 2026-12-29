/*
 * Copyright (C) 2026 The PenguinOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.systemui.statusbar.quickactions.popups.ui.viewmodel

import android.graphics.Rect
import android.os.Bundle
import android.os.Handler
import android.os.RemoteException
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.android.systemui.LauncherProxyService
import com.android.systemui.dagger.SysUISingleton
import com.android.systemui.dagger.qualifiers.Main
import javax.inject.Inject

/**
 * Apps closing into the island. The launcher flies the window here and says when it has landed;
 * this tells it which apps the island has something to show for, and where.
 */
@SysUISingleton
class IslandFlights
@Inject
constructor(
    private val launcherProxy: LauncherProxyService,
    @Main private val handler: Handler,
) {
    /** The app on its way here. Its chip waits for it, empty. */
    var arriving by mutableStateOf<String?>(null)
        private set

    /** The app that has just landed, which may still be named as the open one. */
    var landed by mutableStateOf<String?>(null)
        private set

    /** Whether the engine that draws the island can take a flight. */
    var enabled = true
        set(value) {
            field = value
            publish()
        }

    private var packages = emptyList<String>()
    private var bounds = Rect()
    private val giveUp = Runnable { arriving = null }
    private val forgetLanded = Runnable { landed = null }

    init {
        launcherProxy.addCallback(
            object : LauncherProxyService.LauncherProxyListener {
                override fun onConnectionChanged(isConnected: Boolean) {
                    if (isConnected) publish()
                }

                override fun onIslandFlight(packageName: String, hasLanded: Boolean) {
                    if (hasLanded) land(packageName) else expect(packageName, FLIGHT_TIMEOUT_MS)
                }
            }
        )
    }

    /** The app has given way to home under the finger; its window may be about to fly here. */
    fun onAppLeft(packageName: String) = expect(packageName, SWIPE_TIMEOUT_MS)

    fun setPackages(value: List<String>) {
        if (packages == value) return
        packages = value
        publish()
    }

    /** Where the island is, or would be, on screen. */
    fun setBounds(value: Rect) {
        if (bounds == value) return
        bounds = value
        publish()
    }

    private fun expect(packageName: String, timeoutMs: Long) {
        if (!enabled || packageName !in packages) return
        handler.removeCallbacks(giveUp)
        arriving = packageName
        handler.postDelayed(giveUp, timeoutMs)
    }

    private fun land(packageName: String) {
        handler.removeCallbacks(giveUp)
        handler.removeCallbacks(forgetLanded)
        landed = packageName
        arriving = null
        handler.postDelayed(forgetLanded, LANDED_MS)
    }

    private fun publish() {
        val targets =
            Bundle().apply {
                putStringArrayList(KEY_PACKAGES, ArrayList(if (enabled) packages else emptyList()))
                putParcelable(KEY_BOUNDS, bounds)
            }
        try {
            launcherProxy.proxy?.onIslandTargetsChanged(targets)
        } catch (e: RemoteException) {
            Log.w(TAG, "Launcher did not take the island targets", e)
        }
    }

    private companion object {
        const val TAG = "IslandFlights"
        const val KEY_PACKAGES = "packages"
        const val KEY_BOUNDS = "bounds"

        /** Longer than a swipe home takes, short enough for a chip nothing flies to. */
        const val SWIPE_TIMEOUT_MS = 500L
        const val FLIGHT_TIMEOUT_MS = 1500L
        const val LANDED_MS = 1000L
    }
}
