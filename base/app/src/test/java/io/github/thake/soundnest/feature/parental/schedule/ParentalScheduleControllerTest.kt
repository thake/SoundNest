/* SPDX-License-Identifier: GPL-3.0-only */
package io.github.thake.soundnest.feature.parental.schedule

import android.app.Application
import android.content.Context
import io.github.thake.soundnest.feature.parental.remote.settings.DeviceRole
import io.github.thake.soundnest.feature.parental.remote.settings.DeviceRoleStore
import io.github.thake.soundnest.feature.parental.security.ParentSecurityManager
import io.github.thake.soundnest.feature.parental.settings.ParentalPolicyStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.ZoneId
import java.time.ZonedDateTime

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class ParentalScheduleControllerTest {

    private lateinit var context: Context
    private val zone = ZoneId.of("Europe/Berlin")
    private var playing = false
    private var wallMs = 1_000_000L
    private var monoMs = 10_000L
    private var nowZoned: ZonedDateTime = ZonedDateTime.of(2026, 11, 20, 20, 30, 0, 0, zone) // Friday 20:30
    private val sleepCalls = mutableListOf<Boolean>()
    private var fadeCancelledCount = 0

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        ParentalScheduleController.resetForTests(context)
        DeviceRoleStore.resetForTests(context)
        ParentSecurityManager.resetForTests(context)
        ParentalPolicyStore.resetForTests(context)

        playing = false
        wallMs = 1_000_000L
        monoMs = 10_000L
        nowZoned = ZonedDateTime.of(2026, 11, 20, 20, 30, 0, 0, zone)
        sleepCalls.clear()
        fadeCancelledCount = 0

        ParentalScheduleController.nowZonedProvider = { nowZoned }
        ParentalScheduleController.wallClockMs = { wallMs }
        ParentalScheduleController.monoClockMs = { monoMs }
        ParentalScheduleController.isPlayingProvider = { playing }
        ParentalScheduleController.sleepTrigger = { fade -> sleepCalls += fade }
        ParentalScheduleController.fadeCanceller = { fadeCancelledCount++ }
    }

    @After
    fun tearDown() {
        ParentalScheduleController.resetForTests(context)
    }

    @Test
    fun usageHoursLocksPausesPlaybackAndRespectsParentOverride() {
        ParentSecurityManager.setupInitialPin(context, "1234")
        ParentSecurityManager.lockNow(context)
        ParentalPolicyStore.update(context) {
            it.copy(
                schedule = ScheduleParentalPolicy(
                    usageHoursEnabled = true,
                    weekdayWindow = DailyTimeWindow(7 * 60, 20 * 60),
                    weekendWindow = DailyTimeWindow(8 * 60, 21 * 60),
                ),
            )
        }
        playing = true

        // Friday 20:30 -> locked & pauses immediately (fade = false)
        val lockedState = ParentalScheduleController.evaluateNow(context)
        assertTrue(lockedState.isLockedByUsageHours)
        assertEquals(NextAllowedWindow(isToday = false, startMinutes = 8 * 60), lockedState.nextAllowedWindow)
        assertEquals(listOf(false), sleepCalls)

        // Extension fails closed while Admin Session is locked
        assertFalse(ParentalScheduleController.grantTemporaryExtension(context, 30))

        // Unlocking Parent Admin Session lifts lock & allows granting +30 min extension
        ParentSecurityManager.verifyPin(context, "1234")
        assertFalse(ParentalScheduleController.evaluateNow(context).isLockedByUsageHours)
        assertTrue(ParentalScheduleController.grantTemporaryExtension(context, 30))

        // Even after re-locking Admin Session, +30 min extension keeps app unlocked
        ParentSecurityManager.lockNow(context)
        assertFalse(ParentalScheduleController.evaluateNow(context).isLockedByUsageHours)

        // Rewinding wall clock must not extend the monotonic temporary override
        wallMs -= 60 * 60_000L
        // After 31 monotonic minutes, extension expires and lock returns
        monoMs += 31 * 60_000L
        assertTrue(ParentalScheduleController.evaluateNow(context).isLockedByUsageHours)
    }

    @Test
    fun bedtimeInactivityTriggersFadeAfterTimeoutAndResetsOnActivity() {
        ParentalPolicyStore.update(context) {
            it.copy(
                schedule = ScheduleParentalPolicy(
                    bedtimeInactivityEnabled = true,
                    bedtimeStartMinutes = 19 * 60 + 30,
                    bedtimeEndMinutes = 6 * 60,
                    inactivityTimeoutMinutes = 20,
                ),
            )
        }

        // Before 19:30 -> does not trigger even after 30 min idle
        nowZoned = ZonedDateTime.of(2026, 11, 20, 18, 0, 0, 0, zone)
        playing = true
        ParentalScheduleController.evaluateNow(context)
        monoMs += 30 * 60_000L
        assertFalse(ParentalScheduleController.evaluateNow(context).bedtimeInactivityActive)
        assertTrue(sleepCalls.isEmpty())

        // Move into bedtime window (20:00) and start playing fresh -> full 20 min window
        playing = false
        ParentalScheduleController.evaluateNow(context)
        nowZoned = ZonedDateTime.of(2026, 11, 20, 20, 0, 0, 0, zone)
        playing = true
        val startState = ParentalScheduleController.evaluateNow(context)
        assertTrue(startState.bedtimeInactivityActive)
        assertEquals(20 * 60_000L, startState.bedtimeRemainingMs)

        // 19 min 50 sec with no activity -> within 15s fade lead -> triggers smooth fade (fade = true)
        monoMs += 19 * 60_000L + 50_000L
        ParentalScheduleController.evaluateNow(context)
        assertEquals(listOf(true), sleepCalls)

        // Child touches screen during fade -> cancels fade & resets full 20 min countdown
        ParentalScheduleController.recordActivity(context)
        assertEquals(1, fadeCancelledCount)
        assertEquals(20 * 60_000L, ParentalScheduleController.state.value.bedtimeRemainingMs)
    }

    @Test
    fun dedicatedParentControllerDeviceNeverLocksItselfOut() {
        DeviceRoleStore.setRole(context, DeviceRole.PARENT_CONTROLLER)
        ParentalPolicyStore.update(context) {
            it.copy(schedule = ScheduleParentalPolicy(usageHoursEnabled = true))
        }
        assertFalse(ParentalScheduleController.evaluateNow(context).isLockedByUsageHours)
    }

    @Test
    fun typeSpecificDailyLimitBlocksOnlyThatTypeWhileMusicRemainsAllowed() {
        val alertedTypes = mutableListOf<ContentUsageType>()
        ParentalScheduleController.typeLimitAlertEmitter = { alertedTypes += it }

        ParentalPolicyStore.update(context) {
            it.copy(
                schedule = ScheduleParentalPolicy(
                    dailyLimits = DailyUsageLimitsPolicy(
                        enabled = true,
                        overallMaxMinutes = 60,
                        typeMaxMinutes = mapOf(ContentUsageType.AUDIO_DRAMA to 5),
                    ),
                ),
            )
        }
        nowZoned = ZonedDateTime.of(2026, 11, 20, 15, 0, 0, 0, zone)

        // Playing an ad must NOT count toward usage
        ParentalScheduleController.activeContentProvider = {
            ActivePlaybackSample(isPlaying = true, isAd = true, contentType = ContentUsageType.AUDIO_DRAMA)
        }
        ParentalScheduleController.evaluateNow(context)
        monoMs += 10_000L
        assertEquals(0L, ParentalScheduleController.evaluateNow(context).dailyTotalUsedMs)

        // Simulate 5 minutes of AUDIO_DRAMA playback (30 x 10s ticks)
        ParentalScheduleController.activeContentProvider = {
            ActivePlaybackSample(isPlaying = true, isAd = false, contentType = ContentUsageType.AUDIO_DRAMA)
        }
        repeat(30) {
            monoMs += 10_000L
            ParentalScheduleController.evaluateNow(context)
        }

        val st = ParentalScheduleController.state.value
        assertFalse(st.isLockedByDailyOverallLimit)
        assertTrue(ContentUsageType.AUDIO_DRAMA in st.blockedContentTypes)
        assertFalse(ContentUsageType.MUSIC in st.blockedContentTypes)
        assertEquals(listOf(ContentUsageType.AUDIO_DRAMA), alertedTypes)
        assertTrue(sleepCalls.contains(false))

        // Playback guard blocks AUDIO_DRAMA but still allows MUSIC
        assertEquals(
            PlaybackLimitBlock.TypeDailyLimit(ContentUsageType.AUDIO_DRAMA),
            ParentalScheduleController.checkPlaybackAllowed(context, ContentUsageType.AUDIO_DRAMA),
        )
        assertEquals(null, ParentalScheduleController.checkPlaybackAllowed(context, ContentUsageType.MUSIC))

        // Granting +15 min bonus for AUDIO_DRAMA lifts the type block
        ParentSecurityManager.setupInitialPin(context, "1234")
        ParentSecurityManager.verifyPin(context, "1234")
        assertTrue(ParentalScheduleController.grantDailyBonus(context, ContentUsageType.AUDIO_DRAMA, 15))
        ParentSecurityManager.lockNow(context)
        assertEquals(null, ParentalScheduleController.checkPlaybackAllowed(context, ContentUsageType.AUDIO_DRAMA))
    }

    @Test
    fun overallDailyLimitLocksAppAndPolicySyncedBonusLiftsItForTodayOnly() {
        ParentalPolicyStore.update(context) {
            it.copy(
                schedule = ScheduleParentalPolicy(
                    dailyLimits = DailyUsageLimitsPolicy(
                        enabled = true,
                        overallMaxMinutes = 5,
                    ),
                ),
            )
        }
        nowZoned = ZonedDateTime.of(2026, 11, 20, 15, 0, 0, 0, zone)
        ParentalScheduleController.activeContentProvider = {
            ActivePlaybackSample(isPlaying = true, isAd = false, contentType = ContentUsageType.MUSIC)
        }
        ParentalScheduleController.evaluateNow(context)
        repeat(30) {
            monoMs += 10_000L
            ParentalScheduleController.evaluateNow(context)
        }

        val locked = ParentalScheduleController.state.value
        assertTrue(locked.isLockedByDailyOverallLimit)
        assertTrue(locked.isAnyFullLockActive)
        assertEquals(PlaybackLimitBlock.OverallDailyLimit, ParentalScheduleController.checkPlaybackAllowed(context, ContentUsageType.MUSIC))

        // Parent grants +15 min overall bonus -> unlocked even after Admin Session locks
        ParentSecurityManager.setupInitialPin(context, "1234")
        ParentSecurityManager.verifyPin(context, "1234")
        assertTrue(ParentalScheduleController.grantDailyBonus(context, null, 15))
        ParentSecurityManager.lockNow(context)
        val afterBonus = ParentalScheduleController.evaluateNow(context)
        assertFalse(afterBonus.isLockedByDailyOverallLimit)
        assertEquals(15, afterBonus.dailyBonusOverallMinutes)

        // Next day: usage resets and yesterday's bonus expires
        nowZoned = nowZoned.plusDays(1)
        val nextDay = ParentalScheduleController.evaluateNow(context)
        assertFalse(nextDay.isLockedByDailyOverallLimit)
        assertEquals(0L, nextDay.dailyTotalUsedMs)
        assertEquals(0, nextDay.dailyBonusOverallMinutes)
    }

    @Test
    fun allowForTodayLiftsUsageHoursLockAndCanBeRevertedImmediately() {
        ParentalPolicyStore.update(context) {
            it.copy(
                schedule = ScheduleParentalPolicy(
                    usageHoursEnabled = true,
                    weekdayWindow = DailyTimeWindow(startMinutes = 7 * 60, endMinutes = 20 * 60),
                ),
            )
        }
        // Friday 21:00 -> locked
        nowZoned = ZonedDateTime.of(2026, 11, 20, 21, 0, 0, 0, zone)
        playing = true
        assertTrue(ParentalScheduleController.evaluateNow(context).isLockedByUsageHours)

        // Fail-closed while Admin Session is locked
        assertFalse(ParentalScheduleController.setAllowUsageHoursForToday(context, true))

        // Parent enables "Allow for today" -> unlocked even after locking Admin Session
        ParentSecurityManager.setupInitialPin(context, "1234")
        ParentSecurityManager.verifyPin(context, "1234")
        assertTrue(ParentalScheduleController.setAllowUsageHoursForToday(context, true))
        ParentSecurityManager.lockNow(context)
        val allowedState = ParentalScheduleController.evaluateNow(context)
        assertFalse(allowedState.isLockedByUsageHours)
        assertTrue(allowedState.isUsageHoursAllowedToday)

        // Parent reverts "Allow for today" -> immediately re-locks and pauses playback
        sleepCalls.clear()
        ParentSecurityManager.verifyPin(context, "1234")
        assertTrue(ParentalScheduleController.setAllowUsageHoursForToday(context, false))
        ParentSecurityManager.lockNow(context)
        val revertedState = ParentalScheduleController.evaluateNow(context)
        assertTrue(revertedState.isLockedByUsageHours)
        assertFalse(revertedState.isUsageHoursAllowedToday)
        assertEquals(listOf(false), sleepCalls)
    }
}
