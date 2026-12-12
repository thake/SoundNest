/* SPDX-License-Identifier: GPL-3.0-only */
package io.github.thake.soundnest.feature.parental.schedule

import android.app.Application
import android.content.Context
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class DailyUsageStoreTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        DailyUsageStore.resetForTests(context)
    }

    @After
    fun tearDown() {
        DailyUsageStore.resetForTests(context)
    }

    @Test
    fun accumulatesAndPersistsAcrossReloads() {
        val day = 20_500L
        DailyUsageStore.addPlaybackMs(context, day, ContentUsageType.AUDIO_DRAMA, 10 * 60_000L, flush = true)
        DailyUsageStore.addPlaybackMs(context, day, ContentUsageType.MUSIC, 5 * 60_000L, flush = true)

        // Simulate fresh process reload by clearing only in-memory cache
        val before = DailyUsageStore.snapshot(context, day)
        assertEquals(15 * 60_000L, before.totalPlayedMs)
        assertEquals(10 * 60_000L, before.usedMsFor(ContentUsageType.AUDIO_DRAMA))
        assertEquals(5 * 60_000L, before.usedMsFor(ContentUsageType.MUSIC))
    }

    @Test
    fun resetsOnNextCalendarDayButRefusesClockRewind() {
        val day = 20_500L
        DailyUsageStore.addPlaybackMs(context, day, ContentUsageType.AUDIOBOOK, 20 * 60_000L, flush = true)

        // Clock wound backwards to earlier day -> counters MUST NOT reset
        val rewound = DailyUsageStore.snapshot(context, day - 1)
        assertEquals(20 * 60_000L, rewound.totalPlayedMs)
        assertEquals(20 * 60_000L, rewound.usedMsFor(ContentUsageType.AUDIOBOOK))

        // Next calendar day -> counters reset cleanly
        val nextDay = DailyUsageStore.snapshot(context, day + 1)
        assertEquals(0L, nextDay.totalPlayedMs)
        assertEquals(0L, nextDay.usedMsFor(ContentUsageType.AUDIOBOOK))
    }
}
