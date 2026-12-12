/* SPDX-License-Identifier: GPL-3.0-only */
package io.github.thake.soundnest.feature.parental.schedule

import android.content.Context
import android.os.SystemClock
import io.github.thake.soundnest.R
import io.github.thake.soundnest.core.playback.PlaybackAlertBus
import io.github.thake.soundnest.core.playback.SongPlayer
import io.github.thake.soundnest.core.ui.look.UserTouch
import io.github.thake.soundnest.feature.parental.remote.settings.DeviceRole
import io.github.thake.soundnest.feature.parental.remote.settings.DeviceRoleStore
import io.github.thake.soundnest.feature.parental.remote.settings.RemotePolicySession
import io.github.thake.soundnest.feature.parental.security.ParentSecurityManager
import io.github.thake.soundnest.feature.parental.settings.ParentalPolicyStore
import io.github.thake.soundnest.feature.player.sleeptimer.playback.SleepTimerController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.time.ZonedDateTime

data class ActivePlaybackSample(
    val isPlaying: Boolean,
    val isAd: Boolean = false,
    val contentType: ContentUsageType = ContentUsageType.MUSIC,
)

sealed class PlaybackLimitBlock {
    data object OutsideUsageHours : PlaybackLimitBlock()
    data object OverallDailyLimit : PlaybackLimitBlock()
    data class TypeDailyLimit(val type: ContentUsageType) : PlaybackLimitBlock()
}

data class ScheduleRuntimeState(
    val isLockedByUsageHours: Boolean = false,
    val isLockedByDailyOverallLimit: Boolean = false,
    val isUsageHoursAllowedToday: Boolean = false,
    val nextAllowedWindow: NextAllowedWindow? = null,
    val temporaryExtensionUntilMs: Long = 0L,
    val bedtimeInactivityActive: Boolean = false,
    val bedtimeRemainingMs: Long? = null,
    val dailyTotalUsedMs: Long = 0L,
    val dailyOverallLimitMs: Long? = null,
    val dailyBonusOverallMinutes: Int = 0,
    val dailyUsedByTypeMs: Map<ContentUsageType, Long> = emptyMap(),
    val dailyLimitsByTypeMs: Map<ContentUsageType, Long> = emptyMap(),
    val dailyBonusByTypeMinutes: Map<ContentUsageType, Int> = emptyMap(),
    val blockedContentTypes: Set<ContentUsageType> = emptySet(),
    val activeContentType: ContentUsageType? = null,
) {
    val isAnyFullLockActive: Boolean
        get() = isLockedByUsageHours || isLockedByDailyOverallLimit
}

/**
 * Runtime coordinator enforcing:
 * 1. **Allowed Listening Hours** — pauses playback and shows `UsageHoursLockOverlay` outside
 *    parent-configured Weekday/Weekend windows (unless Parent Mode is unlocked, a temporary
 *    parent extension is active, or "Allow for today" is enabled).
 * 2. **Daily Usage Time Limits** — tracks active non-ad playback per local calendar day (overall
 *    and per [ContentUsageType]), pauses & locks the app when the overall cap is reached, or
 *    pauses & alerts only the exhausted content type when a per-type cap is reached.
 * 3. **Bedtime Inactivity Sleep Timer** — after the configured evening hour, smoothly fades out
 *    and pauses playback when there has been no touch/app activity for `X` minutes while playing.
 */
object ParentalScheduleController {
    private const val TICK_INTERVAL_MS = 5_000L
    private const val MAX_TICK_DELTA_MS = 15_000L
    private const val FLUSH_EVERY_TICKS = 3
    internal const val FADE_LEAD_MS = 15_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val _state = MutableStateFlow(ScheduleRuntimeState())
    val state: StateFlow<ScheduleRuntimeState> = _state.asStateFlow()

    @Volatile
    internal var nowZonedProvider: () -> ZonedDateTime = { ZonedDateTime.now() }

    @Volatile
    internal var wallClockMs: () -> Long = { System.currentTimeMillis() }

    @Volatile
    internal var monoClockMs: () -> Long = { SystemClock.elapsedRealtime() }

    @Volatile
    internal var isPlayingProvider: () -> Boolean = { runCatching { SongPlayer.isPlaying() }.getOrDefault(false) }

    @Volatile
    internal var activeContentProvider: (() -> ActivePlaybackSample)? = null

    @Volatile
    internal var sleepTrigger: (fade: Boolean) -> Unit = { fade ->
        runCatching { SleepTimerController.triggerParentalSleep(fade) }
    }

    @Volatile
    internal var fadeCanceller: () -> Unit = {
        runCatching { SleepTimerController.cancelParentalFadeIfActive() }
    }

    @Volatile
    internal var typeLimitAlertEmitter: (ContentUsageType) -> Unit = { type ->
        alertTypeLimitBlocked(type)
    }

    @Volatile
    private var started = false

    private val activeJobs = mutableListOf<Job>()

    @Volatile
    private var lastActivityMonoMs: Long = 0L

    @Volatile
    private var lastTickMonoMs: Long = 0L

    @Volatile
    private var ticksSinceFlush: Int = 0

    @Volatile
    private var wasPlaying: Boolean = false

    @Volatile
    private var bedtimeFadeTriggered: Boolean = false

    @Volatile
    private var extensionUntilMonoMs: Long = 0L

    @Volatile
    private var lastPolicyExtensionWallMs: Long = 0L

    @Volatile
    private var lastAlertedBlockedType: ContentUsageType? = null

    private fun canMutateParentSchedule(context: Context): Boolean =
        RemotePolicySession.isActive || ParentSecurityManager.isAdminUnlocked(context.applicationContext)

    @Synchronized
    fun start(context: Context) {
        if (started) return
        val app = context.applicationContext
        started = true
        val nowMono = monoClockMs()
        lastActivityMonoMs = maxOf(UserTouch.lastAt.value, nowMono)
        lastTickMonoMs = nowMono

        activeJobs += scope.launch {
            UserTouch.lastAt.collect { touchAt ->
                if (touchAt > lastActivityMonoMs) {
                    lastActivityMonoMs = touchAt
                    if (bedtimeFadeTriggered) {
                        bedtimeFadeTriggered = false
                        fadeCanceller()
                    }
                    evaluateNow(app)
                }
            }
        }
        activeJobs += scope.launch {
            ParentalPolicyStore.policyFlow.collect { evaluateNow(app) }
        }
        activeJobs += scope.launch {
            ParentSecurityManager.sessionTick.collect { evaluateNow(app) }
        }
        activeJobs += scope.launch {
            while (isActive) {
                evaluateNow(app)
                delay(TICK_INTERVAL_MS)
            }
        }
    }

    /** Records explicit user/control activity, resetting the bedtime inactivity countdown. */
    fun recordActivity(context: Context? = null) {
        lastActivityMonoMs = monoClockMs()
        if (bedtimeFadeTriggered) {
            bedtimeFadeTriggered = false
            fadeCanceller()
        }
        if (context != null) evaluateNow(context)
    }

    /**
     * Grants a temporary listening-hours override (e.g. +30 or +60 minutes).
     * Persisted in [ScheduleParentalPolicy.usageHoursExtensionUntilEpochMs] so it works both
     * locally (behind Parent PIN) and remotely from a Parent Controller device.
     */
    fun grantTemporaryExtension(context: Context, minutes: Int): Boolean {
        val app = context.applicationContext
        if (!canMutateParentSchedule(app) || minutes <= 0) return false
        val deadlineWall = wallClockMs() + minutes * 60_000L
        if (!RemotePolicySession.isActive) {
            extensionUntilMonoMs = monoClockMs() + minutes * 60_000L
            lastPolicyExtensionWallMs = deadlineWall
        }
        ParentalPolicyStore.update(app) { policy ->
            policy.copy(
                schedule = policy.schedule.copy(
                    usageHoursExtensionUntilEpochMs = deadlineWall,
                ).clamped(),
            )
        }
        if (!RemotePolicySession.isActive) evaluateNow(app)
        return true
    }

    fun clearTemporaryExtension(context: Context) {
        val app = context.applicationContext
        if (!canMutateParentSchedule(app)) return
        if (!RemotePolicySession.isActive) {
            extensionUntilMonoMs = 0L
            lastPolicyExtensionWallMs = 0L
        }
        ParentalPolicyStore.update(app) { policy ->
            policy.copy(
                schedule = policy.schedule.copy(
                    usageHoursExtensionUntilEpochMs = 0L,
                ).clamped(),
            )
        }
        if (!RemotePolicySession.isActive) evaluateNow(app)
    }

    /**
     * Enables or reverts ("Für heute erlauben" / "Allow for today") bypassing Allowed Listening
     * Hours for the remainder of the current local calendar day. Works both locally and remotely
     * from a Parent Controller device. Reverting immediately re-enforces the lock and pauses
     * playback if currently outside allowed hours.
     */
    fun setAllowUsageHoursForToday(context: Context, allow: Boolean): Boolean {
        val app = context.applicationContext
        if (!canMutateParentSchedule(app)) return false
        val todayEpochDay = nowZonedProvider().toLocalDate().toEpochDay()
        ParentalPolicyStore.update(app) { policy ->
            policy.copy(
                schedule = policy.schedule.copy(
                    usageHoursAllowedEpochDay = if (allow) todayEpochDay else null,
                ).clamped(),
            )
        }
        if (!RemotePolicySession.isActive) evaluateNow(app)
        return true
    }

    /**
     * Grants same-day bonus listening minutes (overall when [type] is `null`, or for a specific
     * [ContentUsageType]). Stored in [ScheduleParentalPolicy.dailyLimits.bonusGrant] so it works
     * both locally (behind Parent PIN) and remotely from a Parent Controller device.
     */
    fun grantDailyBonus(context: Context, type: ContentUsageType?, minutes: Int): Boolean {
        val app = context.applicationContext
        if (!canMutateParentSchedule(app) || minutes <= 0) return false
        val todayEpochDay = nowZonedProvider().toLocalDate().toEpochDay()
        ParentalPolicyStore.update(app) { policy ->
            val current = policy.schedule.dailyLimits.bonusGrant.activeFor(todayEpochDay)
            val updated = if (type == null) {
                current.copy(
                    epochDay = todayEpochDay,
                    overallMinutes = (current.overallMinutes + minutes).coerceAtMost(DailyUsageLimitsPolicy.MAX_BONUS_MINUTES),
                )
            } else {
                val updatedMap = current.typeMinutes.toMutableMap()
                updatedMap[type] = ((updatedMap[type] ?: 0) + minutes).coerceAtMost(DailyUsageLimitsPolicy.MAX_BONUS_MINUTES)
                current.copy(epochDay = todayEpochDay, typeMinutes = updatedMap)
            }
            policy.copy(
                schedule = policy.schedule.copy(
                    dailyLimits = policy.schedule.dailyLimits.copy(bonusGrant = updated),
                ).clamped(),
            )
        }
        if (!RemotePolicySession.isActive) {
            lastAlertedBlockedType = null
            evaluateNow(app)
        }
        return true
    }

    /** Clears today's granted bonus minutes (all bonuses when [type] is `null`, or a single type). */
    fun clearDailyBonus(context: Context, type: ContentUsageType? = null): Boolean {
        val app = context.applicationContext
        if (!canMutateParentSchedule(app)) return false
        val todayEpochDay = nowZonedProvider().toLocalDate().toEpochDay()
        ParentalPolicyStore.update(app) { policy ->
            val updated = if (type == null) {
                DailyBonusGrant(epochDay = todayEpochDay)
            } else {
                val current = policy.schedule.dailyLimits.bonusGrant.activeFor(todayEpochDay)
                current.copy(epochDay = todayEpochDay, typeMinutes = current.typeMinutes - type)
            }
            policy.copy(
                schedule = policy.schedule.copy(
                    dailyLimits = policy.schedule.dailyLimits.copy(bonusGrant = updated),
                ).clamped(),
            )
        }
        if (!RemotePolicySession.isActive) evaluateNow(app)
        return true
    }

    /** Resets today's local usage counters on this device. Requires Parent Admin Session. */
    fun resetDailyUsageToday(context: Context): Boolean {
        val app = context.applicationContext
        if (!ParentSecurityManager.isAdminUnlocked(app)) return false
        val todayEpochDay = nowZonedProvider().toLocalDate().toEpochDay()
        DailyUsageStore.resetToday(app, todayEpochDay)
        lastAlertedBlockedType = null
        evaluateNow(app)
        return true
    }

    /**
     * Evaluates whether playback of [type] is currently allowed. Returns `null` if allowed,
     * or the specific [PlaybackLimitBlock] reason if blocked.
     */
    fun checkPlaybackAllowed(context: Context, type: ContentUsageType): PlaybackLimitBlock? {
        val st = evaluateNow(context)
        return when {
            st.isLockedByUsageHours -> PlaybackLimitBlock.OutsideUsageHours
            st.isLockedByDailyOverallLimit -> PlaybackLimitBlock.OverallDailyLimit
            type in st.blockedContentTypes -> PlaybackLimitBlock.TypeDailyLimit(type)
            else -> null
        }
    }

    fun alertTypeLimitBlocked(type: ContentUsageType) {
        val resId = when (type) {
            ContentUsageType.MUSIC -> R.string.parent_daily_limit_reached_music
            ContentUsageType.AUDIO_DRAMA -> R.string.parent_daily_limit_reached_audio_drama
            ContentUsageType.AUDIOBOOK -> R.string.parent_daily_limit_reached_audiobook
            ContentUsageType.PODCAST -> R.string.parent_daily_limit_reached_podcast
        }
        PlaybackAlertBus.emitResource(resId, longDuration = true)
    }

    private fun readActivePlaybackSample(): ActivePlaybackSample {
        activeContentProvider?.let { return it() }
        val customPlaying = isPlayingProvider()
        return runCatching { SongPlayer.currentPlaybackSample(fallbackPlaying = customPlaying) }
            .getOrElse { ActivePlaybackSample(isPlaying = customPlaying) }
    }

    @Synchronized
    fun evaluateNow(context: Context): ScheduleRuntimeState {
        val app = context.applicationContext
        // Dedicated Parent Controller devices never lock themselves out.
        if (DeviceRoleStore.currentRole(app) == DeviceRole.PARENT_CONTROLLER) {
            val open = ScheduleRuntimeState()
            _state.value = open
            return open
        }

        val schedule = ParentalPolicyStore.current(app).schedule.clamped()
        val nowZoned = nowZonedProvider()
        val todayEpochDay = nowZoned.toLocalDate().toEpochDay()
        val nowWall = wallClockMs()
        val nowMono = monoClockMs()
        val sample = readActivePlaybackSample()
        val playing = sample.isPlaying

        // Starting playback from paused counts as fresh activity so a bedtime story gets the full X minutes.
        if (playing && !wasPlaying) {
            lastActivityMonoMs = nowMono
            bedtimeFadeTriggered = false
            lastAlertedBlockedType = null
        }
        if (!playing) {
            bedtimeFadeTriggered = false
        }

        // Accumulate active non-ad playback into today's monotonic usage counters.
        val deltaMs = if (lastTickMonoMs > 0L) (nowMono - lastTickMonoMs).coerceIn(0L, MAX_TICK_DELTA_MS) else 0L
        lastTickMonoMs = nowMono
        var usage = DailyUsageStore.snapshot(app, todayEpochDay)
        if (wasPlaying && playing && !sample.isAd && deltaMs > 0L) {
            ticksSinceFlush++
            val shouldFlush = ticksSinceFlush >= FLUSH_EVERY_TICKS
            if (shouldFlush) ticksSinceFlush = 0
            usage = DailyUsageStore.addPlaybackMs(app, todayEpochDay, sample.contentType, deltaMs, flush = shouldFlush)
        } else if (wasPlaying && !playing) {
            ticksSinceFlush = 0
            DailyUsageStore.flush(app)
        }
        wasPlaying = playing

        // Reconcile policy-synced listening-hours extension into monotonic clock (prevents wall-clock rewind bypass)
        val policyExtWall = schedule.usageHoursExtensionUntilEpochMs
        if (policyExtWall != lastPolicyExtensionWallMs) {
            lastPolicyExtensionWallMs = policyExtWall
            extensionUntilMonoMs = if (policyExtWall > nowWall) nowMono + (policyExtWall - nowWall) else 0L
        }
        if (extensionUntilMonoMs > 0L && nowMono >= extensionUntilMonoMs) {
            extensionUntilMonoMs = 0L
        }

        val withinHours = ScheduleEvaluator.isWithinAllowedUsageHours(schedule, nowZoned)
        val adminUnlocked = ParentSecurityManager.isAdminUnlocked(app)
        val allowedToday = schedule.usageHoursAllowedEpochDay == todayEpochDay
        val hasExtension = extensionUntilMonoMs > nowMono || allowedToday
        val extensionDisplayWallMs = if (extensionUntilMonoMs > nowMono) nowWall + (extensionUntilMonoMs - nowMono) else 0L
        val lockedByHours = schedule.usageHoursEnabled && !withinHours && !adminUnlocked && !hasExtension
        val nextAllowed = if (lockedByHours) ScheduleEvaluator.nextAllowedStart(schedule, nowZoned) else null

        // Evaluate daily usage limits (overall + per-type, including today's active bonus minutes)
        val daily = schedule.dailyLimits
        val activeBonus = daily.bonusGrant.activeFor(todayEpochDay)
        val overallLimitMs = if (daily.enabled) {
            daily.effectiveOverallLimitMinutes(todayEpochDay)?.let { it * 60_000L }
        } else {
            null
        }
        val typeLimitsMs = if (daily.enabled) {
            ContentUsageType.entries.mapNotNull { t ->
                daily.effectiveTypeLimitMinutes(t, todayEpochDay)?.let { t to it * 60_000L }
            }.toMap()
        } else {
            emptyMap()
        }

        val lockedByOverallDaily = daily.enabled &&
            overallLimitMs != null &&
            usage.totalPlayedMs >= overallLimitMs &&
            !adminUnlocked

        val blockedTypes = if (daily.enabled && !adminUnlocked) {
            typeLimitsMs.filter { (t, limitMs) -> usage.usedMsFor(t) >= limitMs }.keys
        } else {
            emptySet()
        }

        val fullLocked = lockedByHours || lockedByOverallDaily
        if (fullLocked && playing) {
            DailyUsageStore.flush(app)
            sleepTrigger(false)
        } else if (!fullLocked && playing && !sample.isAd && sample.contentType in blockedTypes) {
            DailyUsageStore.flush(app)
            sleepTrigger(false)
            if (lastAlertedBlockedType != sample.contentType) {
                lastAlertedBlockedType = sample.contentType
                typeLimitAlertEmitter(sample.contentType)
            }
        }

        val bedtimeRemaining = if (!fullLocked) {
            ScheduleEvaluator.bedtimeInactivityRemainingMs(
                policy = schedule,
                now = nowZoned,
                lastActivityMonoMs = lastActivityMonoMs,
                nowMonoMs = nowMono,
                isPlaying = playing,
            )
        } else {
            null
        }

        if (bedtimeRemaining != null && bedtimeRemaining <= FADE_LEAD_MS && !bedtimeFadeTriggered) {
            bedtimeFadeTriggered = true
            sleepTrigger(true)
        }

        val nextState = ScheduleRuntimeState(
            isLockedByUsageHours = lockedByHours,
            isLockedByDailyOverallLimit = lockedByOverallDaily,
            isUsageHoursAllowedToday = allowedToday,
            nextAllowedWindow = nextAllowed,
            temporaryExtensionUntilMs = extensionDisplayWallMs,
            bedtimeInactivityActive = bedtimeRemaining != null,
            bedtimeRemainingMs = bedtimeRemaining,
            dailyTotalUsedMs = usage.totalPlayedMs,
            dailyOverallLimitMs = overallLimitMs,
            dailyBonusOverallMinutes = activeBonus.overallMinutes,
            dailyUsedByTypeMs = usage.playedByTypeMs,
            dailyLimitsByTypeMs = typeLimitsMs,
            dailyBonusByTypeMinutes = activeBonus.typeMinutes,
            blockedContentTypes = blockedTypes,
            activeContentType = if (playing) sample.contentType else null,
        )
        _state.value = nextState
        return nextState
    }

    @Synchronized
    internal fun resetForTests(context: Context? = null) {
        activeJobs.forEach { it.cancel() }
        activeJobs.clear()
        started = false
        nowZonedProvider = { ZonedDateTime.now() }
        wallClockMs = { System.currentTimeMillis() }
        monoClockMs = { SystemClock.elapsedRealtime() }
        isPlayingProvider = { runCatching { SongPlayer.isPlaying() }.getOrDefault(false) }
        activeContentProvider = null
        sleepTrigger = { fade -> runCatching { SleepTimerController.triggerParentalSleep(fade) } }
        fadeCanceller = { runCatching { SleepTimerController.cancelParentalFadeIfActive() } }
        typeLimitAlertEmitter = { type -> alertTypeLimitBlocked(type) }
        lastActivityMonoMs = 0L
        lastTickMonoMs = 0L
        ticksSinceFlush = 0
        wasPlaying = false
        bedtimeFadeTriggered = false
        extensionUntilMonoMs = 0L
        lastPolicyExtensionWallMs = 0L
        lastAlertedBlockedType = null
        DailyUsageStore.resetForTests(context)
        _state.value = ScheduleRuntimeState()
    }
}
