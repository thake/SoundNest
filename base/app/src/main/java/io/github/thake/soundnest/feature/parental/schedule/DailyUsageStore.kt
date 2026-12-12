/* SPDX-License-Identifier: GPL-3.0-only */
package io.github.thake.soundnest.feature.parental.schedule

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class DailyUsageSnapshot(
    val epochDay: Long = 0L,
    val totalPlayedMs: Long = 0L,
    val playedByTypeMs: Map<ContentUsageType, Long> = emptyMap(),
) {
    fun usedMsFor(type: ContentUsageType): Long = playedByTypeMs[type] ?: 0L
}

/**
 * Tamper-resistant daily listening usage store backed by `SharedPreferences`.
 *
 * - Accumulates active playback milliseconds per local calendar day (`LocalDate.toEpochDay()`).
 * - Automatically resets counters when the calendar date advances past midnight.
 * - Anti-rewind protection: if the system clock is manually set backwards to an earlier date,
 *   accumulated counters are preserved rather than reset.
 */
object DailyUsageStore {
    internal const val PREF_NAME = "parental_daily_usage"
    private const val KEY_SNAPSHOT_JSON = "daily_usage_json"

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    @Volatile
    private var cached: DailyUsageSnapshot? = null

    @Synchronized
    fun snapshot(context: Context, todayEpochDay: Long): DailyUsageSnapshot {
        val current = loadOrInit(context, todayEpochDay)
        if (todayEpochDay > current.epochDay) {
            val fresh = DailyUsageSnapshot(epochDay = todayEpochDay)
            cached = fresh
            persist(context, fresh)
            return fresh
        }
        return current
    }

    @Synchronized
    fun addPlaybackMs(
        context: Context,
        todayEpochDay: Long,
        type: ContentUsageType,
        deltaMs: Long,
        flush: Boolean = true,
    ): DailyUsageSnapshot {
        val base = snapshot(context, todayEpochDay)
        if (deltaMs <= 0L) return base
        val updatedByType = base.playedByTypeMs.toMutableMap()
        updatedByType[type] = (updatedByType[type] ?: 0L) + deltaMs
        val updated = base.copy(
            totalPlayedMs = base.totalPlayedMs + deltaMs,
            playedByTypeMs = updatedByType,
        )
        cached = updated
        if (flush) persist(context, updated)
        return updated
    }

    @Synchronized
    fun flush(context: Context) {
        cached?.let { persist(context, it) }
    }

    @Synchronized
    fun resetToday(context: Context, todayEpochDay: Long): DailyUsageSnapshot {
        val fresh = DailyUsageSnapshot(epochDay = maxOf(todayEpochDay, cached?.epochDay ?: todayEpochDay))
        cached = fresh
        persist(context, fresh)
        return fresh
    }

    @Synchronized
    internal fun resetForTests(context: Context? = null) {
        cached = null
        context?.applicationContext?.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)?.edit()?.clear()?.apply()
    }

    private fun loadOrInit(context: Context, todayEpochDay: Long): DailyUsageSnapshot {
        cached?.let { return it }
        val prefs = context.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_SNAPSHOT_JSON, null)
        val parsed = raw?.let {
            runCatching { json.decodeFromString(DailyUsageSnapshot.serializer(), it) }.getOrNull()
        }
        val resolved = when {
            parsed == null || parsed.epochDay <= 0L -> DailyUsageSnapshot(epochDay = todayEpochDay)
            todayEpochDay > parsed.epochDay -> DailyUsageSnapshot(epochDay = todayEpochDay)
            else -> parsed // todayEpochDay <= parsed.epochDay: keep counters (anti-rewind)
        }
        cached = resolved
        if (parsed == null || parsed.epochDay != resolved.epochDay) {
            persist(context, resolved)
        }
        return resolved
    }

    private fun persist(context: Context, snapshot: DailyUsageSnapshot) {
        context.applicationContext
            .getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_SNAPSHOT_JSON, json.encodeToString(snapshot))
            .apply()
    }
}
