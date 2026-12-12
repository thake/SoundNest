/* SPDX-License-Identifier: GPL-3.0-only */
package io.github.thake.soundnest.feature.parental.schedule

import kotlinx.serialization.Serializable

/**
 * Content categories for per-type daily listening limits.
 */
@Serializable
enum class ContentUsageType {
    MUSIC,
    AUDIO_DRAMA,
    AUDIOBOOK,
    PODCAST,
}

/**
 * Policy-synced same-day bonus minutes granted by a parent (either locally behind Parent PIN or
 * remotely from a Parent Controller device). Automatically expires on the next local calendar day.
 */
@Serializable
data class DailyBonusGrant(
    /** Local calendar date (`LocalDate.toEpochDay()`) for which this bonus applies. */
    val epochDay: Long = 0L,
    /** Extra overall minutes granted for [epochDay]. */
    val overallMinutes: Int = 0,
    /** Extra per-type minutes granted for [epochDay]. */
    val typeMinutes: Map<ContentUsageType, Int> = emptyMap(),
) {
    fun activeFor(todayEpochDay: Long): DailyBonusGrant =
        if (epochDay == todayEpochDay) this else DailyBonusGrant(epochDay = todayEpochDay)

    fun hasAnyBonusFor(todayEpochDay: Long): Boolean {
        val active = activeFor(todayEpochDay)
        return active.overallMinutes > 0 || active.typeMinutes.values.any { it > 0 }
    }
}

/**
 * Parental policy configuration for daily maximum listening times (in minutes per day),
 * supporting both an overall cap and optional per-content-type caps, plus explicit parent
 * artist/album type overrides (e.g. tagging a Spotify artist/album as Hörspiel or Hörbuch).
 */
@Serializable
data class DailyUsageLimitsPolicy(
    val enabled: Boolean = false,
    /** Maximum total listening minutes per day across all content types (`null` = unlimited). */
    val overallMaxMinutes: Int? = null,
    /** Optional per-content-type maximum listening minutes per day. */
    val typeMaxMinutes: Map<ContentUsageType, Int> = emptyMap(),
    /** Explicit parent classification overrides keyed by normalized Spotify artist ID. */
    val artistTypeOverrides: Map<String, ContentUsageType> = emptyMap(),
    /** Explicit parent classification overrides keyed by normalized Spotify album ID. */
    val albumTypeOverrides: Map<String, ContentUsageType> = emptyMap(),
    /** Policy-synced same-day bonus minutes (works locally & via Parent Controller). */
    val bonusGrant: DailyBonusGrant = DailyBonusGrant(),
) {
    fun clamped(): DailyUsageLimitsPolicy = copy(
        overallMaxMinutes = overallMaxMinutes?.coerceIn(MIN_LIMIT_MINUTES, MAX_LIMIT_MINUTES),
        typeMaxMinutes = typeMaxMinutes
            .filterValues { it > 0 }
            .mapValues { (_, v) -> v.coerceIn(MIN_LIMIT_MINUTES, MAX_LIMIT_MINUTES) },
        bonusGrant = bonusGrant.copy(
            overallMinutes = bonusGrant.overallMinutes.coerceIn(0, MAX_BONUS_MINUTES),
            typeMinutes = bonusGrant.typeMinutes
                .mapValues { (_, v) -> v.coerceIn(0, MAX_BONUS_MINUTES) }
                .filterValues { it > 0 },
        ),
    )

    fun effectiveOverallLimitMinutes(todayEpochDay: Long): Int? {
        val base = overallMaxMinutes ?: return null
        val bonus = bonusGrant.activeFor(todayEpochDay).overallMinutes
        return base + bonus
    }

    fun effectiveTypeLimitMinutes(type: ContentUsageType, todayEpochDay: Long): Int? {
        val base = typeMaxMinutes[type] ?: return null
        val bonus = bonusGrant.activeFor(todayEpochDay).typeMinutes[type] ?: 0
        return base + bonus
    }

    companion object {
        const val MIN_LIMIT_MINUTES = 5
        const val MAX_LIMIT_MINUTES = 720
        const val MAX_BONUS_MINUTES = 480
        val MINUTE_PRESETS = listOf(15, 30, 45, 60, 90, 120)
        val BONUS_PRESETS = listOf(15, 30, 60)
    }
}
