package dev.brahmkshatriya.echo.extension.clients

import dev.brahmkshatriya.echo.common.clients.QuickSearchClient
import dev.brahmkshatriya.echo.common.helpers.Page
import dev.brahmkshatriya.echo.common.helpers.PagedData
import dev.brahmkshatriya.echo.common.models.Feed
import dev.brahmkshatriya.echo.common.models.QuickSearchItem
import dev.brahmkshatriya.echo.common.models.Shelf
import dev.brahmkshatriya.echo.common.models.Tab
import dev.brahmkshatriya.echo.extension.FckCensor
import dev.brahmkshatriya.echo.extension.api.YandexMusicApi
import dev.brahmkshatriya.echo.extension.mapping.obj
import dev.brahmkshatriya.echo.extension.mapping.text
import dev.brahmkshatriya.echo.extension.mapping.toQuickSearchItems
import dev.brahmkshatriya.echo.extension.mapping.toSearchAlbum
import dev.brahmkshatriya.echo.extension.mapping.toSearchArtist
import dev.brahmkshatriya.echo.extension.mapping.toSearchPlaylist
import dev.brahmkshatriya.echo.extension.mapping.toSearchTrack
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

internal class YandexMusicSearchClient(
    private val api: YandexMusicApi,
    private val session: YandexMusicSession,
    private val queueButtons: Feed.Buttons,
    private val fckCensor: FckCensor,
) : QuickSearchClient {
    private val browse = YandexMusicSearchBrowse(api, session)

    override suspend fun quickSearch(query: String): List<QuickSearchItem> {
        val part = query.trim()
        if (part.isEmpty()) return emptyList()
        val token = session.token ?: return emptyList()
        val remote = try {
            api.suggestions(token, part).toQuickSearchItems()
        } catch (_: java.io.IOException) {
            emptyList()
        } catch (_: kotlinx.serialization.SerializationException) {
            emptyList()
        }
        val catalog = fckCensor.metadata()
        val local = listOf("tracks", "albums", "artists").flatMap { type ->
            catalog.matches(type, part, 4).map { QuickSearchItem.Query(it.second, false) }
        }
        return (local + remote).distinctBy { it.title.lowercase(java.util.Locale.ROOT) }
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

    private fun searchPages(text: String, type: SearchType): PagedData<Shelf> {
        var localIds = emptySet<String>()
        return PagedData.Continuous<Shelf> { continuation ->
            val page = continuation?.toInt() ?: 0
            val token = session.token
                ?: error("Sign in to Yandex Music to search")
            val result = api.search(token, text, type.apiType, page)
            val section = result.obj(type.section)
            val rows = (section?.get("results") as? JsonArray).orEmpty()
            val catalog = fckCensor.metadata()
            val local = if (page == 0) {
                val ids = catalog.matches(type.section, text).map { it.first }
                val found = if (ids.isEmpty()) emptyList() else try {
                    when (type) {
                        SearchType.TRACK -> api.tracks(token, ids)
                        SearchType.ALBUM -> api.albums(token, ids)
                        else -> JsonArray(emptyList())
                    }.filterIsInstance<JsonObject>()
                } catch (_: java.io.IOException) {
                    emptyList()
                }
                val byId = found.associateBy { it.text("id") }
                ids.mapNotNull { id ->
                    val row = byId[id]
                    when (type) {
                        SearchType.TRACK -> {
                            val item = row?.toSearchTrack(session.canLikeTracks)
                            val alternative = fckCensor.enabled() && id in catalog.audio
                            if (item != null) catalog.track(item, alternative)
                            else if (alternative) catalog.restoredTrack(id) else null
                        }
                        SearchType.ALBUM -> row?.toSearchAlbum()?.let(catalog::album)
                            ?: if (fckCensor.enabled()) catalog.restoredAlbum(id) else null
                        SearchType.ARTIST -> catalog.patch("artists", id)?.let {
                            JsonObject(it + ("id" to kotlinx.serialization.json.JsonPrimitive(id))).toSearchArtist()
                        }?.let(catalog::artist)
                        else -> null
                    }
                }.also { localIds = it.map { item -> item.id.substringBefore(':') }.toSet() }
            } else emptyList()
            val items = local.map { Shelf.Item(it) } + rows.mapNotNull { row ->
                val item = row as? JsonObject ?: return@mapNotNull null
                val media = when (type) {
                    SearchType.TRACK -> item.toSearchTrack(session.canLikeTracks)?.let { track ->
                        catalog.track(track, fckCensor.enabled() && track.id.substringBefore(':') in catalog.audio)
                    }
                    SearchType.ARTIST -> item.toSearchArtist()?.let(catalog::artist)
                    SearchType.ALBUM -> item.toSearchAlbum()?.let(catalog::album)
                    SearchType.PLAYLIST -> item.toSearchPlaylist()
                }
                media?.takeUnless { it.id.substringBefore(':' ) in localIds }?.let { Shelf.Item(it) }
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

    }

    private enum class SearchType(val apiType: String, val section: String, val label: String) {
        TRACK("track", "tracks", "Tracks"),
        ARTIST("artist", "artists", "Artists"),
        ALBUM("album", "albums", "Albums"),
        PLAYLIST("playlist", "playlists", "Playlists"),
    }
}
