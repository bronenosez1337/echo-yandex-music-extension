package dev.brahmkshatriya.echo.extension.playback

import dev.brahmkshatriya.echo.common.models.NetworkRequest.Companion.toGetRequest
import dev.brahmkshatriya.echo.common.models.Streamable
import dev.brahmkshatriya.echo.extension.api.YandexMusicClipApi

internal class YandexMusicClipPlayback(private val api: YandexMusicClipApi) {
    suspend fun resolve(playerId: String, token: String): Streamable.Media.Server {
        val sources = api.streams(playerId, token).map { stream ->
            val type = when (stream.format) {
                "hls" -> Streamable.SourceType.HLS
                "dash" -> Streamable.SourceType.DASH
                else -> Streamable.SourceType.Progressive
            }
            Streamable.Source.Http(stream.url.toGetRequest(), type = type, isVideo = true)
        }
        check(sources.isNotEmpty()) { "Yandex video player returned no supported clip stream" }
        return Streamable.Media.Server(sources, false)
    }

    companion object {
        const val PREFIX = "clip:"
        const val PLAYER_ID = "yandexClipPlayerId"
        fun validPlayerId(id: String) = YandexMusicClipApi.validPlayerId(id)
    }
}
