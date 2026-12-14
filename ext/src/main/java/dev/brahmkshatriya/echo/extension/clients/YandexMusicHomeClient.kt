package dev.brahmkshatriya.echo.extension.clients

import dev.brahmkshatriya.echo.extension.i18n.TextKey
import dev.brahmkshatriya.echo.extension.i18n.MenuLocalization.text
import dev.brahmkshatriya.echo.common.clients.HomeFeedClient
import dev.brahmkshatriya.echo.common.helpers.Page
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
        listOf(
            Tab("for-you", text(TextKey.FOR_YOU)),
            Tab("chart", text(TextKey.CHART)),
        ),
    ) { tab ->
        if (tab?.id == "chart") {
            Feed.Data(PagedData.Single<Shelf> {
                homeResult("landing3/chart").obj("chart")
                    ?.homeTracks(session.canLikeTracks).orEmpty().map { Shelf.Item(it) }
            }, queueButtons)
        } else {
            Feed.Data(forYouPages(), Feed.Buttons.EMPTY)
        }
    }

    internal fun forYouPages(): PagedData<Shelf> = PagedData.Continuous { continuation ->
        when (continuation) {
            null -> Page(
                listOf(Shelf.Category("my-wave-header", text(TextKey.MY_WAVE))) + wave.homeCards(),
                "playlists",
            )
            "playlists" -> {
                val playlists = homeResult("feed").objects("generatedPlaylists").mapNotNull { row ->
                    row.obj("data")?.toSearchPlaylist(session.user?.id)
                        ?.let { it.copy(extras = it.extras + ("generated" to "true"), isShareable = false) }
                }.distinctBy { it.id }
                val title = text(TextKey.SMART_PLAYLISTS)
                Page(if (playlists.isEmpty()) emptyList() else
                    listOf(Shelf.Lists.Items("browse-smart", title, playlists)), null)
            }
            else -> Page(emptyList(), null)
        }
    }

    suspend fun homeResult(path: String): JsonObject {
        val token = session.token
            ?: error("Sign in to Yandex Music to load the home feed")
        return api.home(token, path)
    }
}
