package dev.brahmkshatriya.echo.extension.clients

import dev.brahmkshatriya.echo.extension.i18n.TextKey
import dev.brahmkshatriya.echo.extension.i18n.MenuLocalization.text
import dev.brahmkshatriya.echo.common.clients.RadioClient
import dev.brahmkshatriya.echo.common.helpers.Page
import dev.brahmkshatriya.echo.common.helpers.PagedData
import dev.brahmkshatriya.echo.common.models.Album
import dev.brahmkshatriya.echo.common.models.Artist
import dev.brahmkshatriya.echo.common.models.Playlist
import dev.brahmkshatriya.echo.common.models.EchoMediaItem
import dev.brahmkshatriya.echo.common.models.Feed
import dev.brahmkshatriya.echo.common.models.Feed.Companion.toFeed
import dev.brahmkshatriya.echo.common.models.Radio
import dev.brahmkshatriya.echo.common.models.Track
import dev.brahmkshatriya.echo.extension.api.YandexMusicRadioApi
import dev.brahmkshatriya.echo.extension.mapping.radioTracks
import dev.brahmkshatriya.echo.extension.mapping.text
import dev.brahmkshatriya.echo.extension.radio.ROTOR_PLAYBACK_REF
import dev.brahmkshatriya.echo.extension.radio.RotorPlaybackRef
import dev.brahmkshatriya.echo.extension.radio.WAVE
import dev.brahmkshatriya.echo.extension.radio.radioSeeds
import dev.brahmkshatriya.echo.extension.session.YandexMusicSession
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

internal class YandexMusicRadioClient(
    private val api: YandexMusicRadioApi,
    private val session: YandexMusicSession,
) : RadioClient {
    override suspend fun radio(item: EchoMediaItem, context: EchoMediaItem?): Radio {
        if (item is Radio) return item
        val seed = requireNotNull(mediaRadioSeed(item)) { "This item does not support starting a station" }
        // Echo restarts auto-radio at the end of the loaded queue. Resume only our own station.
        val saved = (item as? Track)?.extras?.get(RESUME)?.let { decodeResume(it) }
        if (context is Radio && saved != null && saved.seeds == radioSeeds(context) &&
            saved.accountEpoch == session.accountEpoch) {
            return context.copy(extras = context.extras + (RESUME to Json.encodeToString(saved)))
        }
        return Radio(
            id = seed, title = text(TextKey.RADIO_TITLE, item.title), cover = item.cover,
            isShareable = false,
        )
    }

    override suspend fun loadRadio(radio: Radio): Radio = radio

    override suspend fun loadTracks(radio: Radio): Feed<Track> {
        val account = session.snapshot
        val token = account.requireToken()
        val seeds = radioSeeds(radio)
        val accountEpoch = account.epoch
        val resume = radio.extras[RESUME]?.let { decodeResume(it) }
            ?.takeIf { it.seeds == seeds && it.accountEpoch == accountEpoch }
        val seedTrack = radio.id.takeIf { it.startsWith("track:") }?.substringAfter(':')?.substringBefore(':')
        return PagedData.Continuous<Track> { continuation ->
            check(session.accountEpoch == accountEpoch) { "Restart the station after changing accounts" }
            val cursor = continuation?.let { Json.decodeFromString<RadioCursor>(it) } ?: resume?.cursor
            val pageNumber = if (continuation == null) 1 else checkNotNull(cursor).pageNumber + 1
            var queue = cursor?.queue.orEmpty()
            var result = if (cursor == null) api.start(token, seeds) else api.next(token, cursor.sessionId, queue)
            val sessionId = cursor?.sessionId ?: result.text("radioSessionId")?.takeIf { it.isNotBlank() }
                ?: error("Yandex Music returned no radio session")
            // Some batches contain only the seed, duplicates or unavailable tracks.
            repeat(3) { attempt ->
                val seen = queue.mapTo(mutableSetOf()) { it.substringBefore(':') }
                seedTrack?.let { seen.add(it) }
                val batch = result.radioTracks(session.canLikeTracks)
                val tracks = batch.filter { seen.add(it.id.substringBefore(':')) }
                // Rotor accepts track IDs in queue, not batch IDs. Bound the history kept in a cursor.
                queue = (queue + batch.map { it.id }).distinct().takeLast(100)
                if (tracks.isNotEmpty()) {
                    val ordered = if (radio.id == WAVE && cursor == null) {
                        val recent = session.recentWaveTracks(accountEpoch, seeds)
                        val first = tracks.indexOfFirst { it.id.substringBefore(':') !in recent }
                        if (first > 0) listOf(tracks[first]) + tracks.take(first) + tracks.drop(first + 1) else tracks
                    } else tracks
                    val next = RadioCursor(sessionId, queue, pageNumber)
                    val resumeKey = Json.encodeToString(RadioResume(seeds, accountEpoch, next))
                    val feedbackKey = Json.encodeToString(RotorPlaybackRef(sessionId, accountEpoch, result.text("batchId")))
                    // Echo calls loadAll() in the background when a radio card is tapped.
                    // Expose a finite window; its auto-radio callback can resume the same session.
                    return@Continuous Page(
                        ordered.map { it.copy(extras = it.extras + (RESUME to resumeKey) + (ROTOR_PLAYBACK_REF to feedbackKey)) },
                        Json.encodeToString(next).takeIf { radio.id != WAVE && pageNumber < MAX_PAGES },
                    )
                }
                if (attempt < 2) result = api.next(token, sessionId, queue)
            }
            Page(emptyList(), null)
        }.toFeed(Feed.Buttons.EMPTY)
    }

    private fun decodeResume(value: String): RadioResume? = try {
        Json.decodeFromString<RadioResume>(value)
    } catch (_: kotlinx.serialization.SerializationException) {
        null
    }

    @Serializable
    private data class RadioCursor(val sessionId: String, val queue: List<String>, val pageNumber: Int)

    @Serializable
    private data class RadioResume(val seeds: List<String>, val accountEpoch: String, val cursor: RadioCursor)

    private companion object {
        const val RESUME = "yandex.radio.resume"
        const val MAX_PAGES = 3
    }
}

internal fun mediaRadioSeed(item: EchoMediaItem): String? = when (item) {
    is Track -> YandexMusicShareClient.numericId(item.id.substringBefore(':'))?.let { "track:$it" }
    is Artist -> YandexMusicShareClient.numericId(item.id)?.let { "artist:$it" }
    is Album -> YandexMusicShareClient.numericId(item.id)?.let { "album:$it" }
    is Playlist -> item.extras["playlistUuid"]?.let { "playlist:$it" }
        ?: YandexMusicShareClient.playlistParts(item.id)?.let { (owner, kind) -> "playlist:${owner}_$kind" }
    else -> null
}
