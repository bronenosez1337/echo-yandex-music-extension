package dev.brahmkshatriya.echo.extension.search

import dev.brahmkshatriya.echo.extension.i18n.TextKey
import dev.brahmkshatriya.echo.extension.i18n.MenuLocalization.text
import dev.brahmkshatriya.echo.common.helpers.Page
import dev.brahmkshatriya.echo.common.helpers.PagedData
import dev.brahmkshatriya.echo.common.models.Feed
import dev.brahmkshatriya.echo.common.models.Radio
import dev.brahmkshatriya.echo.common.models.Shelf
import dev.brahmkshatriya.echo.common.models.Tab
import dev.brahmkshatriya.echo.extension.api.YandexMusicApi
import dev.brahmkshatriya.echo.extension.mapping.*
import dev.brahmkshatriya.echo.extension.session.YandexMusicSession
import dev.brahmkshatriya.echo.extension.ui.ShelfLayout
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.io.IOException

internal class YandexMusicSearchBrowse(
    private val api: YandexMusicApi,
    private val session: YandexMusicSession,
    private val queueButtons: Feed.Buttons,
    private val shelfLayout: () -> ShelfLayout,
) {
    private val signInTitle get() = text(TextKey.SIGN_IN)
    private val emptyCollectionsTitle get() = text(TextKey.NO_COLLECTIONS)

    fun feed(): Feed<Shelf> = Feed(
        listOf(
            Tab("explore", text(TextKey.EXPLORE)),
            Tab("podcasts", text(TextKey.PODCASTS)),
            Tab("clips", text(TextKey.CLIPS)),
        ),
    ) { tab ->
        if (tab?.id == "clips") return@Feed clipRecommendations()
        Feed.Data(PagedData.Single {
            val token = session.token ?: return@Single listOf(Shelf.Category("browse-sign-in", signInTitle))
            val shelves = if (tab?.id == "podcasts") optional { podcasts(token) }.orEmpty() else explore(token)
            shelves.ifEmpty { listOf(Shelf.Category("browse-empty", emptyCollectionsTitle)) }
        }, Feed.Buttons.EMPTY)
    }

    private fun clipRecommendations(): Feed.Data<Shelf> {
        val account = session.snapshot
        val token = account.token ?: return Feed.Data(PagedData.Single<Shelf> {
            listOf(Shelf.Category("browse-sign-in", signInTitle))
        }, Feed.Buttons.EMPTY)
        val epoch = account.epoch
        val size = 30
        return Feed.Data(PagedData.Continuous<Shelf> { continuation ->
            check(session.accountEpoch == epoch) { "Reopen clip recommendations after changing accounts" }
            var page = continuation?.toInt() ?: 0
            while (true) {
                val result = api.recommendedClips(token, page, size)
                check(session.accountEpoch == epoch) { "Reopen clip recommendations after changing accounts" }
                val rows = result["clips"] as? JsonArray ?: error("Yandex Music returned no clip list")
                val clips = rows.mapNotNull { (it as? JsonObject)?.toSearchClip() }.distinctBy { it.id }
                val pager = result.obj("pager")
                val perPage = pager?.text("perPage")?.toIntOrNull()?.takeIf { it > 0 } ?: size
                val total = pager?.text("total")?.toLongOrNull()?.takeIf { it >= 0 }
                val more = rows.isNotEmpty() && (total?.let { (page + 1L) * perPage < it } ?: (rows.size >= perPage))
                if (clips.isNotEmpty() || !more) {
                    val shelves = if (continuation == null && clips.isEmpty()) {
                        listOf(Shelf.Category("browse-clips-empty", text(TextKey.NO_RECOMMENDED_CLIPS)))
                    } else clips.map { Shelf.Item(it) }
                    return@Continuous Page(shelves, if (more) (page + 1).toString() else null)
                }
                page++
            }
            @Suppress("UNREACHABLE_CODE")
            Page(emptyList(), null)
        }, queueButtons)
    }

    private suspend fun explore(token: String): List<Shelf> {
        val landing = optional { api.home(token, "landing3").objects("blocks") }.orEmpty()
        val tags = optional { api.home(token, "landing3/metatags").objects("trees") }.orEmpty()
        val genres = optional { genres(token) }.orEmpty()
        val releases = optional {
            val ids = releaseIds(token).take(PREVIEW_SIZE)
            if (ids.isEmpty()) emptyList() else {
                val albums = api.albums(token, ids).mapNotNull { (it as? JsonObject)?.toSearchAlbum() }.associateBy { it.id }
                ids.mapNotNull { albums[it] }
            }
        }.orEmpty()
        return buildList<Shelf> {
            val releasesFeed = newReleases()
            val releasesTitle = text(TextKey.NEW_RELEASES)
            add(if (releases.isEmpty()) Shelf.Category("browse-all-new-releases", releasesTitle, feed = releasesFeed)
            else Shelf.Lists.Items("browse-all-new-releases", releasesTitle, releases, more = releasesFeed))

            val genresFeed = discoveryPage { genres(it) }
            val genresTitle = text(TextKey.GENRE_RADIO)
            add(if (genres.isEmpty()) Shelf.Category("browse-genres", genresTitle, feed = genresFeed)
            else Shelf.Lists.Categories("browse-genres", genresTitle, genres.take(PREVIEW_SIZE), more = genresFeed))

            tags.forEachIndexed { index, tree ->
                val cards = tree.objects("leaves").mapNotNull(::tagCard).distinctBy { it.id }
                if (cards.isEmpty()) return@forEachIndexed
                val title = tree.text("title")?.takeIf { it.isNotBlank() } ?: text(TextKey.TAG_COLLECTIONS)
                add(Shelf.Lists.Categories(
                    id = "browse-tag-tree:${tree.text("navigationId") ?: index}",
                    title = title,
                    list = cards.take(PREVIEW_SIZE),
                    more = discoveryPage { cards },
                ))
            }
            landing.forEachIndexed { index, block ->
                val title = block.text("title")?.takeIf { it.isNotBlank() } ?: return@forEachIndexed
                val items = block.objects("entities").mapNotNull { entity ->
                    val data = entity.obj("data") ?: return@mapNotNull null
                    when (entity.text("type")) {
                        "playlist" -> data.toSearchPlaylist()
                        "album" -> data.toSearchAlbum()
                        "track", "chart-item" -> (data.obj("track") ?: data).toSearchTrack(session.canLikeTracks)
                        else -> null
                    }
                }.distinctBy { it::class to it.id }
                if (items.isNotEmpty()) add(Shelf.Lists.Items("browse-block:$index", title, items))
            }
        }.map(shelfLayout()::applyTo)
    }

    private fun discoveryPage(load: suspend (String) -> List<Shelf>): Feed<Shelf> = Feed(emptyList()) {
        Feed.Data(PagedData.Single {
            val token = session.token ?: error("Sign in to Yandex Music to browse")
            load(token).ifEmpty { listOf(Shelf.Category("browse-section-empty", emptyCollectionsTitle)) }
        }, Feed.Buttons.EMPTY)
    }

    private fun genreCard(genre: JsonObject): Shelf.Category? {
        val id = genre.text("id")?.takeIf { it.isNotBlank() } ?: return null
        val title = genre.text("title")?.takeIf { it.isNotBlank() } ?: return null
        val cover = image(genre.obj("radioIcon")?.text("imageUrl"))
        return Shelf.Category("browse-genre:$id", title, image = cover, feed = discoveryPage {
            val radio = Radio("genre:$id", text(TextKey.RADIO_TITLE, title), cover = cover, isShareable = false)
            listOf(Shelf.Item(radio)) + genre.objects("subGenres").mapNotNull(::genreCard)
        })
    }

    private fun tagCard(leaf: JsonObject): Shelf.Category? {
        val id = leaf.text("tag")?.takeIf { it.isNotBlank() }
        val title = leaf.text("title")?.takeIf { it.isNotBlank() } ?: id ?: return null
        val children = leaf.objects("leaves").mapNotNull(::tagCard)
        if (id == null && children.isEmpty()) return null
        return Shelf.Category("browse-tag:${id ?: title}", title,
            feed = if (id == null) discoveryPage { children } else metatag(id, children))
    }

    private fun metatag(id: String, children: List<Shelf.Category>): Feed<Shelf> {
        val sections = listOf(
            Tab("playlists", text(TextKey.PLAYLISTS)),
            Tab("albums", text(TextKey.ALBUMS)),
            Tab("artists", text(TextKey.PERFORMERS)),
        )
        val tabs = if (children.isEmpty()) sections else listOf(Tab("children", text(TextKey.SUBCATEGORIES))) + sections
        return Feed(tabs) { tab ->
            val section = tab?.id ?: tabs.first().id
            if (section == "children") return@Feed Feed.Data(PagedData.Single<Shelf> { children }, Feed.Buttons.EMPTY)

            val account = session.snapshot
            val token = account.token ?: error("Sign in to Yandex Music to browse")
            val epoch = account.epoch
            val limit = 30
            Feed.Data(PagedData.Continuous<Shelf> { continuation ->
                check(session.accountEpoch == epoch) { "Reopen the category after changing accounts" }
                var offset = continuation?.toInt() ?: 0
                while (true) {
                    val result = api.metatagPage(token, id, section, offset, limit)
                    val rows = result[section] as? JsonArray
                        ?: error("Yandex Music returned no metatag $section list")
                    val items = rows.mapNotNull { row ->
                        val data = row as? JsonObject ?: return@mapNotNull null
                        val item = when (section) {
                            "playlists" -> data.toSearchPlaylist()
                            "albums" -> data.toSearchAlbum()
                            else -> (data.obj("artist") ?: data).toSearchArtist()
                        }
                        item?.let { Shelf.Item(it) }
                    }
                    val end = offset + rows.size
                    val total = result.obj("pager")?.text("total")?.toIntOrNull()
                    val more = rows.isNotEmpty() && (total?.let { end < it } ?: (rows.size >= limit))
                    if (!more || items.isNotEmpty()) {
                        val shelves = if (offset == 0 && items.isEmpty()) {
                            listOf(Shelf.Category("browse-metatag-empty:$section", emptyCollectionsTitle))
                        } else items
                        return@Continuous Page(shelves, end.takeIf { more }?.toString())
                    }
                    offset = end
                }
                @Suppress("UNREACHABLE_CODE")
                Page(emptyList(), null)
            }, Feed.Buttons.EMPTY)
        }
    }

    private suspend fun genres(token: String): List<Shelf.Category> = api.genres(token)
        .mapNotNull { (it as? JsonObject)?.let(::genreCard) }.distinctBy { it.id }

    private suspend fun releaseIds(token: String): List<String> =
        (api.home(token, "landing3/new-releases")["newReleases"] as? JsonArray).orEmpty()
            .mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.takeIf { id -> id.toLongOrNull() != null } }
            .distinct()

    private companion object {
        const val PREVIEW_SIZE = 6
    }

    private fun newReleases(): Feed<Shelf> = Feed(emptyList()) {
        val account = session.snapshot
        val token = account.token ?: error("Sign in to Yandex Music to browse new releases")
        val epoch = account.epoch
        val ids = releaseIds(token)
        if (ids.isEmpty()) return@Feed Feed.Data(PagedData.Single {
            listOf<Shelf>(Shelf.Category("browse-new-releases-empty", text(TextKey.NO_NEW_RELEASES)))
        }, Feed.Buttons.EMPTY)

        Feed.Data(PagedData.Continuous<Shelf> { continuation ->
            check(session.accountEpoch == epoch) { "Reopen new releases after changing accounts" }
            var offset = continuation?.toInt() ?: 0
            while (offset < ids.size) {
                val batch = ids.subList(offset, (offset + 40).coerceAtMost(ids.size))
                val albums = api.albums(token, batch).mapNotNull { (it as? JsonObject)?.toSearchAlbum() }
                    .associateBy { it.id }
                val shelves = batch.mapNotNull { albums[it]?.let { album -> Shelf.Item(album) } }
                offset += batch.size
                if (shelves.isNotEmpty()) return@Continuous Page(shelves, offset.takeIf { it < ids.size }?.toString())
            }
            Page(emptyList(), null)
        }, Feed.Buttons.EMPTY)
    }

    private suspend fun podcasts(token: String): List<Shelf> {
        val result = api.home(token, "landing3/podcasts")
        val ids = (result["podcasts"] as? JsonArray).orEmpty().mapNotNull {
            (it as? JsonPrimitive)?.contentOrNull?.takeIf { id -> id.toLongOrNull() != null }
        }.distinct().take(40)
        if (ids.isEmpty()) return emptyList()
        val albums = api.albums(token, ids).mapNotNull { (it as? JsonObject)?.toSearchAlbum() }.associateBy { it.id }
        return ids.mapNotNull { albums[it]?.let { album -> Shelf.Item(album) } }
    }

    private suspend fun <T> optional(load: suspend () -> T): T? = try {
        load()
    } catch (e: CancellationException) {
        throw e
    } catch (_: IOException) {
        null
    } catch (_: SerializationException) {
        null
    } catch (_: IllegalStateException) {
        null
    }
}
