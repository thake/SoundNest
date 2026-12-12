/* SPDX-License-Identifier: GPL-3.0-only */
package io.github.thake.soundnest.feature.parental.schedule

import io.github.thake.soundnest.feature.parental.settings.ParentalPolicyStore

/**
 * Pure, deterministic content-type classifier for daily usage limits.
 *
 * Priority order:
 * 1. Explicit parent album override ([DailyUsageLimitsPolicy.albumTypeOverrides])
 * 2. Explicit parent artist override ([DailyUsageLimitsPolicy.artistTypeOverrides])
 * 3. Audible / Spotify Audiobook markers -> [ContentUsageType.AUDIOBOOK]
 * 4. Spotify Podcast episodes -> [ContentUsageType.PODCAST]
 * 5. Local files / Live radio -> [ContentUsageType.MUSIC]
 * 6. Automatic German/English audiobook & audio-drama (*Hörspiel*) heuristics on track/album/artist titles
 * 7. Default -> [ContentUsageType.MUSIC]
 */
object ContentTypeClassifier {
    private val AUDIOBOOK_REGEX = Regex(
        pattern = """\b(h[öo]rbuch|h[öo]rb[üu]cher|audiobook|ungek[üu]rzt\w*|gelesen\s+von|lesung)\b""",
        option = RegexOption.IGNORE_CASE,
    )

    private val AUDIO_DRAMA_REGEX = Regex(
        pattern = """\b(h[öo]rspiel\w*|audio\s*drama|folge\s*\d+|teil\s*\d+|kapitel\s*\d+|episode\s*\d+|cd\s*\d+|kassette\s*\d+)\b""",
        option = RegexOption.IGNORE_CASE,
    )

    fun classify(
        policy: DailyUsageLimitsPolicy,
        uri: String = "",
        contextUri: String? = null,
        title: String = "",
        albumName: String = "",
        artistName: String = "",
        artistIds: Collection<String> = emptyList(),
        albumId: String? = null,
        isAudible: Boolean = false,
        isAudiobook: Boolean = false,
        isEpisode: Boolean = false,
        isLocalOrRadio: Boolean = false,
    ): ContentUsageType {
        // 1. Explicit parent album override (highest priority)
        val resolvedAlbumId = albumId
            ?.takeIf { it.isNotBlank() }
            ?.let(ParentalPolicyStore::normalizeSpotifyId)
            ?: contextUri
                ?.takeIf { it.startsWith("spotify:album:") }
                ?.let(ParentalPolicyStore::normalizeSpotifyId)
        if (!resolvedAlbumId.isNullOrBlank()) {
            policy.albumTypeOverrides[resolvedAlbumId]?.let { return it }
        }

        // 2. Explicit parent artist override
        for (rawArtistId in artistIds) {
            val normalized = ParentalPolicyStore.normalizeSpotifyId(rawArtistId)
            if (normalized.isNotBlank()) {
                policy.artistTypeOverrides[normalized]?.let { return it }
            }
        }

        // 3. Audible & Spotify Audiobooks
        if (isAudible || isAudiobook || uri.startsWith("audible:", ignoreCase = true)) {
            return ContentUsageType.AUDIOBOOK
        }

        // 4. Spotify Podcasts
        if (isEpisode || uri.startsWith("spotify:episode:", ignoreCase = true) || contextUri?.startsWith("spotify:show:", ignoreCase = true) == true) {
            return ContentUsageType.PODCAST
        }

        // 5. Local files & Radio
        if (isLocalOrRadio) {
            return ContentUsageType.MUSIC
        }

        // 6. Combined German/English audiobook & Hörspiel heuristics on Spotify track/album metadata
        val combined = "$title $albumName $artistName"
        if (combined.isNotBlank()) {
            if (AUDIOBOOK_REGEX.containsMatchIn(combined)) return ContentUsageType.AUDIOBOOK
            if (AUDIO_DRAMA_REGEX.containsMatchIn(combined)) return ContentUsageType.AUDIO_DRAMA
        }

        // 7. Default
        return ContentUsageType.MUSIC
    }
}
