/*
 * Copyright (C) 2026 The PenguinOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.systemui.statusbar.quickactions.ring

import android.app.Notification
import android.app.NotificationManager
import android.app.StatusBarManager
import android.content.Context
import android.content.Intent
import android.os.BatteryManager
import android.provider.Settings
import com.android.app.displaylib.PerDisplayRepository
import com.android.systemui.dagger.SysUISingleton
import com.android.systemui.dagger.qualifiers.Application
import com.android.systemui.dagger.qualifiers.Background
import com.android.systemui.display.dagger.ReferenceSysUIDisplaySubcomponent
import com.android.systemui.keyguard.domain.interactor.KeyguardInteractor
import com.android.systemui.people.NotificationHelper
import com.android.systemui.plugins.ActivityStarter
import com.android.systemui.shade.domain.interactor.ShadeInteractor
import com.android.systemui.statusbar.NotificationLockscreenUserManager
import com.android.systemui.statusbar.notification.collection.NotifPipeline
import com.android.systemui.statusbar.notification.collection.NotificationEntry
import com.android.systemui.statusbar.notification.domain.interactor.ActiveNotificationsInteractor
import com.android.systemui.statusbar.notification.interruption.VisualInterruptionDecisionProvider
import com.android.systemui.statusbar.notification.shared.ActiveNotificationModel
import com.android.systemui.statusbar.pipeline.battery.domain.interactor.BatteryInteractor
import com.android.systemui.statusbar.pipeline.mobile.domain.interactor.MobileIconsInteractor
import com.android.systemui.statusbar.pipeline.mobile.domain.model.SignalIconModel
import com.android.systemui.statusbar.pipeline.wifi.domain.interactor.WifiInteractor
import com.android.systemui.statusbar.pipeline.wifi.shared.model.WifiNetworkModel
import com.android.systemui.statusbar.policy.domain.interactor.ZenModeInteractor
import com.android.systemui.statusbar.quickactions.lens.LensAodView
import com.android.systemui.statusbar.quickactions.lens.LensPrivacy
import com.android.systemui.statusbar.quickactions.lens.LensPrivacySource
import javax.inject.Inject
import javax.inject.Provider
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.withContext

/** What the ring shows when nothing is running. Everything here is pushed, never polled. */
@OptIn(ExperimentalCoroutinesApi::class)
@SysUISingleton
class CameraRingSource
@Inject
constructor(
    @Application private val context: Context,
    @Background private val background: CoroutineDispatcher,
    battery: BatteryInteractor,
    mobileIcons: MobileIconsInteractor,
    wifi: WifiInteractor,
    private val notifications: ActiveNotificationsInteractor,
    private val displays: PerDisplayRepository<ReferenceSysUIDisplaySubcomponent>,
    private val pipeline: Provider<NotifPipeline>,
    private val interruptions: Provider<VisualInterruptionDecisionProvider>,
    private val users: NotificationLockscreenUserManager,
    zen: ZenModeInteractor,
    shade: ShadeInteractor,
    keyguard: KeyguardInteractor,
    private val privacy: LensPrivacySource,
    private val activityStarter: ActivityStarter,
) {
    internal fun barsHidden(displayId: Int): Flow<Boolean> {
        val mode = displays[displayId]?.statusBarModeRepo ?: return flowOf(false)
        return combine(mode.isInFullscreenMode, mode.isTransientShown) { fullscreen, transient ->
            fullscreen && !transient
        }
    }

    internal val allowPeek =
        combine(keyguard.isKeyguardShowing, zen.isZenModeEnabled) { locked, quiet ->
            !locked && !quiet
        }

    internal fun peeks(important: Set<String>): Flow<RingPeek?> = flow<NotificationEntry?> {
        val since = System.currentTimeMillis()
        var previous: Set<String>? = null
        var showing: NotificationEntry? = null
        notifications.allRepresentativeNotifications.collect { active ->
            val old = previous
            previous = active.keys
            if (old == null) return@collect
            val next =
                active.values
                    .filter {
                        it.key !in old && it.packageName in important && it.isAlerting() &&
                            !it.isGroupSummary && !it.isLastMessageFromReply
                    }
                    .mapNotNull { pipeline.get().getEntry(it.key) }
                    .filter { it.sbn.postTime >= since && !it.hasInterrupted() && it.canPeek() }
                    .maxByOrNull { it.sbn.postTime }
            val current = showing
            // Grouping takes an entry off the list for a moment, so ask the pipeline if it is gone.
            if (next != null || current != null &&
                (pipeline.get().getEntry(current.key) !== current || !current.mayShow())) {
                showing = next
                emit(next)
            }
        }
    }.transformLatest { entry ->
        if (entry != null) {
            val peek = loadPeek(entry)
            if (peek != null && !entry.hasInterrupted() && entry.canPeek()) {
                // Ranking changes must not turn this alert into a second interruption.
                entry.setInterruption()
                emit(peek)
                delay(4_000)
            }
        }
        emit(null)
    }

    private fun NotificationEntry.mayShow(): Boolean =
        users.isCurrentProfile(sbn.user.identifier) &&
            !users.isLockscreenPublicMode(sbn.user.identifier) &&
            !isSensitive.value && !isRowDismissed && !ranking.isSuspended &&
            sbn.notification.visibility != Notification.VISIBILITY_SECRET && !isHeadsUpEntry

    private fun NotificationEntry.canPeek(): Boolean {
        val n = sbn.notification
        return mayShow() &&
            importance >= NotificationManager.IMPORTANCE_DEFAULT && !n.isSilent &&
            n.fullScreenIntent == null &&
            !n.suppressAlertingDueToGrouping() && !shouldSuppressPeek() &&
            !interruptions.get().makeUnloggedHeadsUpDecision(this).shouldInterrupt
    }

    private suspend fun loadPeek(entry: NotificationEntry): RingPeek? {
        val sbn = entry.sbn
        return withContext(background) {
            runCatching {
                val n = sbn.notification
                val message = NotificationHelper.getMessagingStyleMessages(n)?.firstOrNull()
                fun CharSequence?.line() =
                    this?.toString()?.take(256)?.substringBefore('\n')?.trim()?.ifBlank { null }
                val pm = context.packageManager
                val app = pm.getApplicationInfoAsUser(sbn.packageName, 0, sbn.user.identifier)
                val sender = message?.senderPerson?.name.line()
                    ?: n.extras.getCharSequence(Notification.EXTRA_TITLE).line()
                    ?: app.loadLabel(pm).toString()
                val text = message?.text.line()
                    ?: n.extras.getCharSequence(Notification.EXTRA_TEXT).line()
                    ?: n.extras.getCharSequence(Notification.EXTRA_BIG_TEXT).line()
                RingPeek(entry, app.loadIcon(pm), sender, text.orEmpty())
            }.getOrNull()
        }
    }

    internal fun openPeek(peek: RingPeek) {
        val entry = pipeline.get().getEntry(peek.entry.key) ?: return
        if (entry !== peek.entry || !entry.mayShow()) return
        if (entry.row?.performClick() != true) {
            context.getSystemService(StatusBarManager::class.java)?.expandNotificationsPanel()
        }
    }

    val batteryLevel: Flow<Int?> = battery.level

    val isCharging: Flow<Boolean> = battery.isCharging

    /** Wi-Fi strength out of 4, or null without a connection. */
    val wifiLevel: Flow<Int?> =
        wifi.wifiNetwork
            .map { (it as? WifiNetworkModel.Active)?.level?.coerceIn(0, MARKS) }
            .distinctUntilChanged()

    /** Mobile signal out of 4, or null without a SIM. */
    val mobileLevel: Flow<Int?> =
        mobileIcons.activeDataIconInteractor
            .flatMapLatest { sim ->
                if (sim == null) {
                    flowOf(null)
                } else {
                    combine(sim.signalLevelIcon, sim.isInService) { icon, inService ->
                        if (inService) icon.marks() else 0
                    }
                }
            }
            .distinctUntilChanged()

    /** Mobile signal out of 4; Wi-Fi's on devices without a SIM, null with neither. */
    val signal: Flow<Int?> =
        combine(mobileLevel, wifiLevel) { mobile, wifi -> mobile ?: wifi }.distinctUntilChanged()

    private val iconColors = mutableMapOf<String, Int>()
    private var seen = emptySet<String>()

    /** The colour of the newest notification that came in since the shade was last open. */
    val notificationColor: Flow<Int?> =
        combine(
                notifications.topLevelRepresentativeNotifications,
                shade.isAnyExpanded,
                keyguard.isKeyguardShowing,
            ) { list, expanded, locked ->
                val alerting =
                    list.filter { it.isAlerting() }.associateBy { "${it.key}/${it.whenTime}" }
                if (expanded && !locked) seen = alerting.keys
                alerting.filterKeys { it !in seen }.values.maxByOrNull { it.whenTime }?.packageName
            }
            .distinctUntilChanged()
            .map { it?.let(::colorFor) }
            .flowOn(background)

    /** Everything the shade lists that is not just running along. */
    val notificationCount: Flow<Int> =
        notifications.topLevelRepresentativeNotifications
            .map { list -> list.count { !it.isAmbient && !it.isRowDismissed && !it.isForegroundService } }
            .distinctUntilChanged()

    val isCameraInUse: Boolean
        get() = privacy.current == LensPrivacy.Camera

    /** Minutes until full, or null when the battery does not know. */
    suspend fun minutesToFull(): Int? =
        withContext(background) {
            context
                .getSystemService(BatteryManager::class.java)
                ?.computeChargeTimeRemaining()
                ?.takeIf { it > 0 }
                ?.let { ((it + 59_999) / 60_000).toInt() }
        }

    fun openBattery() = open(Intent(Intent.ACTION_POWER_USAGE_SUMMARY))

    fun openWifi() = open(Intent(Settings.ACTION_WIFI_SETTINGS))

    private fun open(intent: Intent) =
        activityStarter.postStartActivityDismissingKeyguard(
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            0,
        )

    private fun ActiveNotificationModel.isAlerting() =
        !isAmbient &&
            !isSilent &&
            !isSuppressedFromStatusBar &&
            !isRowDismissed &&
            !isForegroundService &&
            !isOngoingEvent

    private fun SignalIconModel.marks(): Int {
        val levels =
            (this as? SignalIconModel.CellularTypeIconModel)?.numberOfLevels ?: (MARKS + 1)
        return (level * MARKS / (levels - 1).coerceAtLeast(1).toFloat())
            .roundToInt()
            .coerceIn(0, MARKS)
    }

    private fun colorFor(packageName: String): Int? =
        iconColors[packageName]
            ?: runCatching {
                    LensAodView.colorOf(context.packageManager.getApplicationIcon(packageName))
                }
                .getOrNull()
                ?.also { iconColors[packageName] = it }

    companion object {
        const val MARKS = 4
    }
}
