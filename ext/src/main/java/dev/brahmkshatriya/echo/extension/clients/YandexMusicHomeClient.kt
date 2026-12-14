package dev.brahmkshatriya.echo.extension.clients

import dev.brahmkshatriya.echo.common.clients.HomeFeedClient
import dev.brahmkshatriya.echo.common.helpers.PagedData
import dev.brahmkshatriya.echo.common.models.Feed
import dev.brahmkshatriya.echo.common.models.Playlist
import dev.brahmkshatriya.echo.common.models.Shelf
import dev.brahmkshatriya.echo.common.models.Tab
import dev.brahmkshatriya.echo.extension.api.YandexMusicApi
import dev.brahmkshatriya.echo.extension.i18n.MenuLocalization.languageCode
import dev.brahmkshatriya.echo.extension.i18n.MenuLocalization.text
import dev.brahmkshatriya.echo.extension.i18n.TextKey
import dev.brahmkshatriya.echo.extension.mapping.homeTracks
import dev.brahmkshatriya.echo.extension.mapping.obj
import dev.brahmkshatriya.echo.extension.mapping.toSearchPlaylist
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import java.io.IOException
import java.util.Locale

internal class YandexMusicHomeClient(
    private val api: YandexMusicApi,
    private val session: YandexMusicSession,
    private val queueButtons: Feed.Buttons,
    private val wave: YandexMusicWaveScreen,
) : HomeFeedClient {
    override suspend fun loadHomeFeed(): Feed<Shelf> {
        // Resolve this before Echo receives a replacement PagingSource. During this suspend,
        // Echo can continue rendering its prior cached feed instead of an empty refresh page.
        val smartPlaylists = loadSmartPlaylistShelf()
        return Feed(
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
                Feed.Data(forYouPages(smartPlaylists), Feed.Buttons.EMPTY)
            }
        }
    }

    private data class SmartPlaylistScope(val accountEpoch: String, val language: String)
    private data class SmartPlaylistCache(val scope: SmartPlaylistScope, val playlists: List<Playlist>)

    private val smartPlaylistLock = Mutex()
    private var smartPlaylistCache: SmartPlaylistCache? = null

    internal fun forYouPages(smartPlaylists: List<Shelf>): PagedData<Shelf> = PagedData.Single {
        listOf(Shelf.Category("my-wave-header", text(TextKey.MY_WAVE))) + wave.homeCards() + smartPlaylists
    }

    private suspend fun loadSmartPlaylistShelf(): List<Shelf> {
        val account = session.snapshot
        val locale = Locale.getDefault()
        val scope = SmartPlaylistScope(account.epoch, languageCode(locale))
        return smartPlaylistLock.withLock {
            fun isCurrent() = session.accountEpoch == scope.accountEpoch && languageCode() == scope.language

            if (!isCurrent()) return@withLock emptyList()
            if (smartPlaylistCache?.scope != scope) smartPlaylistCache = null
            val token = account.token ?: return@withLock emptyList()
            val fresh = try {
                val rows = api.home(token, "feed")["generatedPlaylists"] as? JsonArray
                    ?: error("Invalid smart playlists response")
                rows.mapNotNull { row ->
                    (row as? JsonObject)?.obj("data")?.toSearchPlaylist(account.user?.id)
                        ?.let { it.copy(extras = it.extras + ("generated" to "true"), isShareable = false) }
                }.distinctBy { it.id }.also {
                    check(rows.isEmpty() || it.isNotEmpty()) { "Invalid smart playlist entries" }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: IOException) {
                null
            } catch (_: IllegalStateException) {
                null
            }
            // A response started for another account or language must never update this feed.
            if (!isCurrent()) return@withLock emptyList()
            if (fresh != null) smartPlaylistCache = SmartPlaylistCache(scope, fresh)
            val playlists = smartPlaylistCache?.playlists.orEmpty()
            if (playlists.isEmpty()) emptyList() else listOf(
                Shelf.Lists.Items("browse-smart", text(TextKey.SMART_PLAYLISTS, locale = locale), playlists),
            )
        }
    }

    suspend fun homeResult(path: String): JsonObject {
        val token = session.token
            ?: error("Sign in to Yandex Music to load the home feed")
        return api.home(token, path)
    }
}
