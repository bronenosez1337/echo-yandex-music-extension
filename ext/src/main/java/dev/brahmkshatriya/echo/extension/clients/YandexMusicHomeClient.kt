package dev.brahmkshatriya.echo.extension.clients

import dev.brahmkshatriya.echo.common.clients.HomeFeedClient
import dev.brahmkshatriya.echo.common.helpers.PagedData
import dev.brahmkshatriya.echo.common.models.Feed
import dev.brahmkshatriya.echo.common.models.Radio
import dev.brahmkshatriya.echo.common.models.Shelf
import dev.brahmkshatriya.echo.common.models.Tab
import dev.brahmkshatriya.echo.extension.api.YandexMusicApi
import dev.brahmkshatriya.echo.extension.mapping.homeTracks
import dev.brahmkshatriya.echo.extension.mapping.obj
import dev.brahmkshatriya.echo.extension.mapping.text
import dev.brahmkshatriya.echo.extension.mapping.toSearchPlaylist
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

internal class YandexMusicHomeClient(
    private val api: YandexMusicApi,
    private val session: YandexMusicSession,
    private val queueButtons: Feed.Buttons,
    private val myWave: Radio,
) : HomeFeedClient {
    override suspend fun loadHomeFeed(): Feed<Shelf> = Feed(
        listOf(Tab("for-you", "Для вас"), Tab("chart", "Чарт")),
    ) { tab ->
        Feed.Data(PagedData.Single {
            if (tab?.id == "chart") {
                val result = homeResult("landing3/chart")
                val chart = result.obj("chart")
                val tracks = chart?.homeTracks(session.canLikeTracks).orEmpty()
                tracks.map { Shelf.Item(it) }
            } else {
                val result = homeResult("feed")
                val playlists = (result["generatedPlaylists"] as? JsonArray).orEmpty().mapNotNull { row ->
                    val playlist = (row as? JsonObject)?.obj("data") ?: return@mapNotNull null
                    val tracks = playlist.homeTracks(session.canLikeTracks)
                    val media = playlist.toSearchPlaylist(session.user?.id)
                    if (media != null) return@mapNotNull Shelf.Item(media.copy(extras = mapOf("generated" to "true")))
                    if (tracks.isEmpty()) null
                    else Shelf.Lists.Items(
                        id = playlist.text("title") ?: tracks.first().id,
                        title = playlist.text("title") ?: "Подборка",
                        list = tracks,
                    )
                }
                listOf(Shelf.Item(myWave)) + playlists
            }
        }, if (tab?.id == "chart") queueButtons else Feed.Buttons.EMPTY)
    }

    suspend fun homeResult(path: String): JsonObject {
        val token = session.token
            ?: error("Sign in to Yandex Music to load the home feed")
        return api.home(token, path)
    }
}
