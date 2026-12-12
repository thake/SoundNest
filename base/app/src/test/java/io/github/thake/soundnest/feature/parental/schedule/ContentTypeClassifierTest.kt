/* SPDX-License-Identifier: GPL-3.0-only */
package io.github.thake.soundnest.feature.parental.schedule

import org.junit.Assert.assertEquals
import org.junit.Test

class ContentTypeClassifierTest {

    private val emptyPolicy = DailyUsageLimitsPolicy(enabled = true)

    @Test
    fun audibleAndSpotifyAudiobooksClassifyAsAudiobook() {
        assertEquals(
            ContentUsageType.AUDIOBOOK,
            ContentTypeClassifier.classify(emptyPolicy, uri = "audible:book:B001234567", isAudible = true),
        )
        assertEquals(
            ContentUsageType.AUDIOBOOK,
            ContentTypeClassifier.classify(emptyPolicy, uri = "spotify:episode:ep1", isAudiobook = true),
        )
    }

    @Test
    fun spotifyPodcastEpisodesClassifyAsPodcast() {
        assertEquals(
            ContentUsageType.PODCAST,
            ContentTypeClassifier.classify(emptyPolicy, uri = "spotify:episode:abc123", isEpisode = true),
        )
    }

    @Test
    fun germanHoerspielPatternsClassifyAsAudioDrama() {
        assertEquals(
            ContentUsageType.AUDIO_DRAMA,
            ContentTypeClassifier.classify(
                emptyPolicy,
                uri = "spotify:track:43HOto966ux4MJ5O2FOsHg",
                title = "Folge 12: Der Superschurke (Teil 11)",
                albumName = "Die drei ??? Kids",
            ),
        )
        assertEquals(
            ContentUsageType.AUDIO_DRAMA,
            ContentTypeClassifier.classify(
                emptyPolicy,
                uri = "spotify:track:xyz",
                title = "Kapitel 04 - Im Wald",
                albumName = "Bibi und Tina",
            ),
        )
        assertEquals(
            ContentUsageType.AUDIO_DRAMA,
            ContentTypeClassifier.classify(
                emptyPolicy,
                uri = "spotify:track:xyz2",
                title = "Abenteuer im Schloss",
                albumName = "Das große Hörspiel",
            ),
        )
    }

    @Test
    fun audiobookKeywordsOnTrackClassifyAsAudiobook() {
        assertEquals(
            ContentUsageType.AUDIOBOOK,
            ContentTypeClassifier.classify(
                emptyPolicy,
                uri = "spotify:track:hb1",
                title = "Teil 01",
                albumName = "Die unendliche Geschichte (Hörbuch, ungekürzt)",
            ),
        )
    }

    @Test
    fun regularMusicTracksClassifyAsMusic() {
        assertEquals(
            ContentUsageType.MUSIC,
            ContentTypeClassifier.classify(
                emptyPolicy,
                uri = "spotify:track:song1",
                title = "Blinding Lights",
                albumName = "After Hours",
                artistName = "The Weeknd",
            ),
        )
    }

    @Test
    fun manualArtistAndAlbumOverridesWinOverHeuristics() {
        val policy = DailyUsageLimitsPolicy(
            enabled = true,
            artistTypeOverrides = mapOf("artist123" to ContentUsageType.AUDIO_DRAMA),
            albumTypeOverrides = mapOf("album456" to ContentUsageType.MUSIC),
        )
        // Artist override forces plain music title into AUDIO_DRAMA
        assertEquals(
            ContentUsageType.AUDIO_DRAMA,
            ContentTypeClassifier.classify(
                policy,
                uri = "spotify:track:t1",
                title = "Intro",
                artistIds = listOf("spotify:artist:artist123"),
            ),
        )
        // Album override takes highest priority over both artist override and Hörspiel title heuristic
        assertEquals(
            ContentUsageType.MUSIC,
            ContentTypeClassifier.classify(
                policy,
                uri = "spotify:track:t2",
                title = "Folge 12: Titelsong (Teil 1)",
                contextUri = "spotify:album:album456",
                artistIds = listOf("spotify:artist:artist123"),
            ),
        )
    }
}
