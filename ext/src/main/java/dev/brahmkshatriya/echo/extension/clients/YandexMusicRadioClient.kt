package dev.brahmkshatriya.echo.extension.clients

import dev.brahmkshatriya.echo.extension.api.EXTENSION_DIAGNOSTICS_ENABLED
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
import kotlinx.serialization.json.JsonPrimitive

internal class YandexMusicRadioClient(
    private val api: YandexMusicRadioApi,
    private val session: YandexMusicSession,
) : RadioClient {
    override suspend fun radio(item: EchoMediaItem, context: EchoMediaItem?): Radio {
        if (item is Radio) return item
        // Echo supplies the originating radio as context when it auto-starts a continuation. Keep
        // that station even if track extras (including our resume cursor) were stripped.
        if (context is Radio) {
            val saved = (item as? Track)?.extras?.get(RESUME)?.let { decodeResume(it) }
            if (saved != null && saved.seeds == radioSeeds(context) && saved.accountEpoch == session.accountEpoch) {
                return context.copy(extras = context.extras + (RESUME to Json.encodeToString(saved)))
            }
            return context
        }
        val seed = requireNotNull(mediaRadioSeed(item)) { "This item does not support starting a station" }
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
        if (EXTENSION_DIAGNOSTICS_ENABLED) println("YandexRotor: loadTracks created type=${if (radio.id == WAVE) "wave" else "station"} resumed=${resume != null}")
        return PagedData.Continuous<Track> { continuation ->
            check(session.accountEpoch == accountEpoch) { "Restart the station after changing accounts" }
            val cursor = continuation?.let { cursorJson.decodeFromString<RadioCursor>(it) } ?: resume?.cursor
            val pageNumber = if (continuation == null) 1 else checkNotNull(cursor).pageNumber + 1
            var sessionId = cursor?.sessionId
            var restored = false
            val collected = mutableListOf<LoadedRadioTrack>()
            fun requireSameAccount() {
                check(session.accountEpoch == accountEpoch) { "Restart the station after changing accounts" }
            }
            if (EXTENSION_DIAGNOSTICS_ENABLED) println("YandexRotor: page requested continuation=${continuation != null} cursor=${cursor != null} page=$pageNumber")
            var attempts = 0
            while (attempts < MAX_BATCHES_PER_PAGE &&
                (collected.isEmpty() || (cursor != null && collected.size < PREFETCH_TRACKS))) {
                requireSameAccount()
                val played = session.playedRadioTracks(accountEpoch, seeds)
                val requestKind = if (sessionId == null) "start" else "next"
                if (EXTENSION_DIAGNOSTICS_ENABLED) println("YandexRotor: request=$requestKind attempt=${attempts + 1} playedCount=${played.size}")
                var result = sessionId?.let { api.next(token, it, played) } ?: api.start(token, seeds)
                requireSameAccount()
                if (result["unknownSession"] == JsonPrimitive(true)) {
                    if (EXTENSION_DIAGNOSTICS_ENABLED) println("YandexRotor: response unknownSession=true")
                    if (restored || sessionId == null) break
                    restored = true
                    sessionId = null
                    if (EXTENSION_DIAGNOSTICS_ENABLED) println("YandexRotor: restoring expired session")
                    result = api.start(token, seeds, played)
                    requireSameAccount()
                    if (result["unknownSession"] == JsonPrimitive(true)) break
                }
                val batchSessionId = sessionId ?: result.text("radioSessionId")?.takeIf { it.isNotBlank() }
                    ?: error("Yandex Music returned no radio session")
                sessionId = batchSessionId

                val batch = result.radioTracks(session.canLikeTracks)
                val tracks = batch.filterNot { it.id.substringBefore(':') == seedTrack }
                collected += tracks.map { LoadedRadioTrack(it, result.text("batchId")) }
                if (EXTENSION_DIAGNOSTICS_ENABLED) println("YandexRotor: batch tracks=${batch.size} accepted=${tracks.size} collected=${collected.size}")
                attempts++
            }
            if (collected.isEmpty()) {
                if (EXTENSION_DIAGNOSTICS_ENABLED) println("YandexRotor: page empty attempts=$attempts")
                return@Continuous Page(emptyList(), null)
            }
            val ordered = if (radio.id == WAVE && cursor == null) {
                val recent = session.playedRadioTracks(accountEpoch, seeds).toSet()
                val first = collected.indexOfFirst { it.track.id.substringBefore(':') !in recent }
                if (first > 0) listOf(collected[first]) + collected.take(first) + collected.drop(first + 1) else collected
            } else collected
            val next = RadioCursor(checkNotNull(sessionId), pageNumber)
            val resumeKey = Json.encodeToString(RadioResume(seeds, accountEpoch, next))
            // Echo asks for the next page only when its current media queue is exhausted.
            // On resumed pages, gather several small Rotor batches to leave playback headroom.
            val hasContinuation = radio.id != WAVE && pageNumber < MAX_PAGES
            if (EXTENSION_DIAGNOSTICS_ENABLED) println("YandexRotor: page delivered=${ordered.size} continuation=$hasContinuation")
            return@Continuous Page(
                ordered.map { loaded ->
                    val feedbackKey = Json.encodeToString(
                        RotorPlaybackRef(checkNotNull(sessionId), accountEpoch, loaded.batchId),
                    )
                    loaded.track.copy(extras = loaded.track.extras + (RESUME to resumeKey) + (ROTOR_PLAYBACK_REF to feedbackKey))
                },
                Json.encodeToString(next).takeIf { hasContinuation },
            )
        }.toFeed(Feed.Buttons.EMPTY)
    }

    private fun decodeResume(value: String): RadioResume? = try {
        cursorJson.decodeFromString<RadioResume>(value)
    } catch (_: kotlinx.serialization.SerializationException) {
        null
    }

    private data class LoadedRadioTrack(val track: Track, val batchId: String?)

    @Serializable
    private data class RadioCursor(
        val sessionId: String,
        val pageNumber: Int,
    )

    @Serializable
    private data class RadioResume(val seeds: List<String>, val accountEpoch: String, val cursor: RadioCursor)

    private companion object {
        // Older queue entries may still carry the removed loadedTrackIds field.
        val cursorJson = Json { ignoreUnknownKeys = true }
        const val RESUME = "yandex.radio.resume"
        const val MAX_PAGES = 3
        const val MAX_BATCHES_PER_PAGE = 5
        const val PREFETCH_TRACKS = 12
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
