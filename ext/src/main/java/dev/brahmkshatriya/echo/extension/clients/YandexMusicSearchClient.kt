package dev.brahmkshatriya.echo.extension.clients

import dev.brahmkshatriya.echo.extension.i18n.TextKey
import dev.brahmkshatriya.echo.extension.i18n.MenuLocalization.text
import dev.brahmkshatriya.echo.common.clients.QuickSearchClient
import dev.brahmkshatriya.echo.common.helpers.Page
import dev.brahmkshatriya.echo.common.helpers.PagedData
import dev.brahmkshatriya.echo.common.models.Feed
import dev.brahmkshatriya.echo.common.models.QuickSearchItem
import dev.brahmkshatriya.echo.common.models.Shelf
import dev.brahmkshatriya.echo.common.models.Tab
import dev.brahmkshatriya.echo.extension.api.YandexMusicApi
import dev.brahmkshatriya.echo.extension.mapping.obj
import dev.brahmkshatriya.echo.extension.mapping.text
import dev.brahmkshatriya.echo.extension.mapping.toQuickSearchItems
import dev.brahmkshatriya.echo.extension.mapping.toSearchClip
import dev.brahmkshatriya.echo.extension.mapping.toSearchAlbum
import dev.brahmkshatriya.echo.extension.mapping.toSearchArtist
import dev.brahmkshatriya.echo.extension.mapping.toSearchPlaylist
import dev.brahmkshatriya.echo.extension.mapping.toSearchTrack
import dev.brahmkshatriya.echo.extension.search.YandexMusicSearchBrowse
import dev.brahmkshatriya.echo.extension.session.YandexMusicSession
import dev.brahmkshatriya.echo.extension.ui.ShelfLayout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

internal class YandexMusicSearchClient(
    private val api: YandexMusicApi,
    private val session: YandexMusicSession,
    private val queueButtons: Feed.Buttons,
    shelfLayout: () -> ShelfLayout = { ShelfLayout.DEFAULT },
) : QuickSearchClient {
    private val browse = YandexMusicSearchBrowse(api, session, queueButtons, shelfLayout)

    override suspend fun quickSearch(query: String): List<QuickSearchItem> {
        val part = query.trim()
        if (part.isEmpty()) return emptyList()
        val token = session.token ?: return emptyList()
        return try {
            api.suggestions(token, part).toQuickSearchItems()
        } catch (_: java.io.IOException) {
            emptyList()
        } catch (_: kotlinx.serialization.SerializationException) {
            emptyList()
        }
    }

    override suspend fun deleteQuickSearch(item: QuickSearchItem) = Unit

    override suspend fun loadSearchFeed(query: String): Feed<Shelf> {
        val text = query.trim()
        if (text.isEmpty()) return browse.feed()

        return Feed(SearchType.entries.map { Tab(it.apiType, it.label) }) { tab ->
            val type = SearchType.entries.firstOrNull { it.apiType == tab?.id } ?: SearchType.TRACK
            Feed.Data(searchPages(text, type), if (type == SearchType.TRACK) queueButtons else Feed.Buttons.EMPTY)
        }
    }

    private fun searchPages(text: String, type: SearchType) =
        PagedData.Continuous<Shelf> { continuation ->
            val page = continuation?.toInt() ?: 0
            val token = session.token
                ?: error("Sign in to Yandex Music to search")
            val result = api.search(token, text, type.apiType, page)
            val section = result.obj(type.section)
            val rows = (section?.get("results") as? JsonArray).orEmpty()
            val items = rows.mapNotNull { row ->
                val item = row as? JsonObject ?: return@mapNotNull null
                val media = when (type) {
                    SearchType.TRACK -> item.toSearchTrack(session.canLikeTracks)
                    SearchType.ARTIST -> item.toSearchArtist()
                    SearchType.ALBUM -> item.toSearchAlbum()
                    SearchType.PLAYLIST -> item.toSearchPlaylist()
                    SearchType.CLIP -> item.toSearchClip()
                }
                media?.let { Shelf.Item(it) }
            }
            val pager = section?.obj("pager")
            val total = section?.text("total")?.toLongOrNull() ?: pager?.text("total")?.toLongOrNull() ?: 0
            val perPage = (section?.text("perPage")?.toLongOrNull()
                ?: pager?.text("perPage")?.toLongOrNull()
                ?: result.text("perPage")?.toLongOrNull())?.takeIf { it > 0 } ?: rows.size.toLong()
            val next = if (rows.isNotEmpty() && (page + 1L) * perPage < total) {
                (page + 1).toString()
            } else null
            Page(items, next)
        }

    private enum class SearchType(
        val apiType: String,
        val section: String,
        private val labelKey: TextKey,
    ) {
        TRACK("track", "tracks", TextKey.TRACKS),
        ARTIST("artist", "artists", TextKey.ARTISTS),
        ALBUM("album", "albums", TextKey.ALBUMS),
        PLAYLIST("playlist", "playlists", TextKey.PLAYLISTS),
        CLIP("clip", "clips", TextKey.CLIPS);

        val label: String get() = text(labelKey)
    }
}
