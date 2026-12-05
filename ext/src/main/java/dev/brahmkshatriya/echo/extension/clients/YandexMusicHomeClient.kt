package dev.brahmkshatriya.echo.extension.clients

import dev.brahmkshatriya.echo.common.clients.HomeFeedClient
import dev.brahmkshatriya.echo.common.helpers.PagedData
import dev.brahmkshatriya.echo.common.models.Feed
import dev.brahmkshatriya.echo.common.models.Shelf
import dev.brahmkshatriya.echo.common.models.Tab
import dev.brahmkshatriya.echo.extension.api.YandexMusicApi
import dev.brahmkshatriya.echo.extension.mapping.homeTracks
import dev.brahmkshatriya.echo.extension.mapping.objects
import dev.brahmkshatriya.echo.extension.mapping.obj
import dev.brahmkshatriya.echo.extension.mapping.toSearchPlaylist
import kotlinx.serialization.json.JsonObject

internal class YandexMusicHomeClient(
    private val api: YandexMusicApi,
    private val session: YandexMusicSession,
    private val queueButtons: Feed.Buttons,
    private val wave: YandexMusicWaveScreen,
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
                val playlists = result.objects("generatedPlaylists").mapNotNull { row ->
                    row.obj("data")?.toSearchPlaylist(session.user?.id)
                        ?.let { it.copy(extras = it.extras + ("generated" to "true"), isShareable = false) }
                }.distinctBy { it.id }
                buildList {
                    add(Shelf.Category("my-wave-header", "Моя Волна"))
                    addAll(wave.homeCards())
                    if (playlists.isNotEmpty()) {
                        add(Shelf.Lists.Items("browse-smart", "Умные плейлисты", playlists))
                    }
                }
            }
        }, if (tab?.id == "chart") queueButtons else Feed.Buttons.EMPTY)
    }

    suspend fun homeResult(path: String): JsonObject {
        val token = session.token
            ?: error("Sign in to Yandex Music to load the home feed")
        return api.home(token, path)
    }
}
