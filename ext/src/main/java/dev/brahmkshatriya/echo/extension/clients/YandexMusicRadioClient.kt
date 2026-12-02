package dev.brahmkshatriya.echo.extension.clients

import dev.brahmkshatriya.echo.common.clients.RadioClient
import dev.brahmkshatriya.echo.common.helpers.Page
import dev.brahmkshatriya.echo.common.helpers.PagedData
import dev.brahmkshatriya.echo.common.models.EchoMediaItem
import dev.brahmkshatriya.echo.common.models.Feed
import dev.brahmkshatriya.echo.common.models.Feed.Companion.toFeed
import dev.brahmkshatriya.echo.common.models.Radio
import dev.brahmkshatriya.echo.common.models.Track
import dev.brahmkshatriya.echo.extension.api.YandexMusicApi
import dev.brahmkshatriya.echo.extension.mapping.obj
import dev.brahmkshatriya.echo.extension.mapping.text
import dev.brahmkshatriya.echo.extension.mapping.toSearchTrack
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

internal class YandexMusicRadioClient(
    private val api: YandexMusicApi,
    private val session: YandexMusicSession,
) : RadioClient {
    val myWave = Radio(id = "user:onyourwave", title = "Моя волна", isShareable = false)

    override suspend fun radio(item: EchoMediaItem, context: EchoMediaItem?): Radio {
        require(item is Track) { "Only tracks support starting a station" }
        return Radio(
            id = "track:${item.id}", title = "Радио: ${item.title}", cover = item.cover,
            isShareable = false,
        )
    }

    override suspend fun loadRadio(radio: Radio): Radio = radio

    override suspend fun loadTracks(radio: Radio): Feed<Track> = PagedData.Continuous<Track> { queue ->
        val token = session.playbackToken()
        val result = api.radio(token, radio.id, queue)
        val seed = radio.id.takeIf { it.startsWith("track:") }?.removePrefix("track:")
        val tracks = (result["sequence"] as? JsonArray).orEmpty()
            .mapNotNull { (it as? JsonObject)?.obj("track") }
            .filter { it.text("available") != "false" }
            .mapNotNull { it.toSearchTrack(session.canLikeTracks) }
            .filter { it.id != seed && it.id != queue }
            .distinctBy { it.id }
        Page(tracks, tracks.lastOrNull()?.id)
    }.toFeed()
}
