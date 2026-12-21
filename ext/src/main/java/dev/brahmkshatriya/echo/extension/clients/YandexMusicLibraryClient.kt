package dev.brahmkshatriya.echo.extension.clients

import dev.brahmkshatriya.echo.extension.i18n.TextKey
import dev.brahmkshatriya.echo.extension.i18n.MenuLocalization.text
import dev.brahmkshatriya.echo.common.clients.LibraryFeedClient
import dev.brahmkshatriya.echo.common.helpers.PagedData
import dev.brahmkshatriya.echo.common.models.Feed
import dev.brahmkshatriya.echo.common.models.Shelf
import dev.brahmkshatriya.echo.common.models.Tab
import dev.brahmkshatriya.echo.common.models.Track
import dev.brahmkshatriya.echo.extension.api.YandexMusicApi
import dev.brahmkshatriya.echo.extension.library.LikedTracksPlaylist
import dev.brahmkshatriya.echo.extension.mapping.image
import dev.brahmkshatriya.echo.extension.mapping.likedClip
import dev.brahmkshatriya.echo.extension.mapping.likedClipId
import dev.brahmkshatriya.echo.extension.mapping.obj
import dev.brahmkshatriya.echo.extension.mapping.text
import dev.brahmkshatriya.echo.extension.mapping.toSearchClip
import dev.brahmkshatriya.echo.extension.mapping.toSearchAlbum
import dev.brahmkshatriya.echo.extension.mapping.toSearchArtist
import dev.brahmkshatriya.echo.extension.mapping.toSearchPlaylist
import dev.brahmkshatriya.echo.extension.mapping.toSearchTrack
import dev.brahmkshatriya.echo.extension.session.YandexMusicSession
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

internal class YandexMusicLibraryClient(
    private val api: YandexMusicApi,
    private val session: YandexMusicSession,
    private val queueButtons: Feed.Buttons,
) : LibraryFeedClient {
    private data class CachedTrack(val track: Track, val loadedAt: Long)
    private val likedMetadataLock = Mutex()
    private val likedMetadata = LinkedHashMap<String, CachedTrack>(16, 0.75f, true)
    private var metadataEpoch: String? = null

    private enum class LibraryTab(private val titleKey: TextKey, val path: String) {
        TRACKS(TextKey.LIKED_TRACKS, "likes/tracks"),
        PLAYLISTS(TextKey.MY_PLAYLISTS, "playlists/list"),
        LIKED_PLAYLISTS(TextKey.LIKED_PLAYLISTS, "likes/playlists"),
        CLIPS(TextKey.LIKED_CLIPS, "likes/clips"),
        ALBUMS(TextKey.ALBUMS, "likes/albums"),
        ARTISTS(TextKey.PERFORMERS, "likes/artists");

        val title: String get() = text(titleKey)
    }

    override suspend fun loadLibraryFeed(): Feed<Shelf> = Feed(
        LibraryTab.entries.map { Tab(it.name, it.title) },
    ) { tab ->
        val type = LibraryTab.entries.firstOrNull { it.name == tab?.id } ?: LibraryTab.TRACKS
        val account = session.snapshot
        val epoch = account.epoch
        val token = account.requireToken("Sign in to Yandex Music to open the library")
        val uid = checkNotNull(account.user).id
        if (type == LibraryTab.TRACKS) {
            val tracks = loadLikedTracks(account)
            Feed.Data(PagedData.Single<Shelf> { tracks.map { Shelf.Item(it) } },
                queueButtons.copy(showSearch = true, showSort = true, customTrackList = tracks))
        } else if (type == LibraryTab.CLIPS) {
            Feed.Data(PagedData.Single<Shelf> {
                loadLikedClips(epoch, token).map { Shelf.Item(it) }
            }, Feed.Buttons.EMPTY)
        } else {
            Feed.Data(PagedData.Single<Shelf> {
                val rows = api.library(token, uid, type.path) as? JsonArray ?: error("Invalid Yandex Music library list")
                val items = rows.mapNotNull { row ->
                    val item = row as? JsonObject ?: return@mapNotNull null
                    val media = when (type) {
                        LibraryTab.PLAYLISTS -> item.toSearchPlaylist(uid)?.copy(isSaveable = false)
                        LibraryTab.LIKED_PLAYLISTS -> (item.obj("playlist") ?: item).toSearchPlaylist()?.let {
                            it.copy(isSaveable = it.isSaveable && !it.isOwnedBy(uid))
                        }
                        LibraryTab.ALBUMS -> (item.obj("album") ?: item).toSearchAlbum()
                        LibraryTab.ARTISTS -> (item.obj("artist") ?: item).toSearchArtist()
                        LibraryTab.TRACKS, LibraryTab.CLIPS -> null
                    }
                    media?.let { Shelf.Item(it) }
                }
                if (type == LibraryTab.PLAYLISTS) {
                    check(session.accountEpoch == epoch) { "Reopen playlists after changing accounts" }
                    val cover = image(api.likedTracksCoverUri(token, uid))
                    check(session.accountEpoch == epoch) { "Reopen playlists after changing accounts" }
                    listOf(Shelf.Item(LikedTracksPlaylist.create(uid, cover))) + items
                } else items
            }, Feed.Buttons.EMPTY)
        }
    }

    private suspend fun loadLikedClips(epoch: String, token: String): List<Track> {
        fun checkAccount() = check(session.accountEpoch == epoch) { "Reopen liked clips after changing accounts" }
        checkAccount()
        val entries = api.likedClips(token).mapNotNull { row ->
            val clip = (row as? JsonObject)?.likedClip() ?: return@mapNotNull null
            val id = clip.likedClipId() ?: return@mapNotNull null
            id to clip.toLibraryClip(id)
        }
        val embedded = entries.mapNotNull { (id, clip) -> clip?.let { id to it } }.toMap()
        val resolved = mutableMapOf<String, Track>()
        val missing = entries.map { it.first }.distinct().filterNot(embedded::containsKey)
        for (batch in missing.chunked(50)) {
            checkAccount()
            val expected = batch.toSet()
            for (row in api.clips(token, batch)) {
                val clip = row as? JsonObject ?: continue
                val id = clip.likedClipId()?.takeIf { it in expected } ?: continue
                clip.toLibraryClip(id)?.let { resolved[id] = it }
            }
        }
        checkAccount()
        return entries.mapNotNull { (id, _) -> embedded[id] ?: resolved[id] }.distinctBy { it.id }
    }

    private fun JsonObject.toLibraryClip(id: String): Track? =
        JsonObject(this + ("clipId" to kotlinx.serialization.json.JsonPrimitive(id))).toSearchClip()

    suspend fun loadLikedTracks(account: YandexMusicSession.AccountSnapshot): List<Track> {
        val epoch = account.epoch
        val token = account.requireToken("Sign in to Yandex Music to open liked tracks")
        val uid = checkNotNull(account.user).id
        return likedMetadataLock.withLock {
            check(session.accountEpoch == epoch) { "Reopen liked tracks after changing accounts" }
            if (metadataEpoch != epoch) {
                likedMetadata.clear()
                metadataEpoch = epoch
            }
            // Cache metadata only: every refresh gets membership and order from Yandex Music.
            val tracks = api.likedTracks(token, uid).chunked(50).flatMap { libraryTracks(it, token) }
            check(session.accountEpoch == epoch) { "Reopen liked tracks after changing accounts" }
            tracks
        }
    }

    private fun lookupId(item: JsonObject): String? {
        val id = item.text("id")?.takeIf { it.isNotBlank() }
            ?: item.obj("track")?.text("id")?.takeIf { it.isNotBlank() } ?: return null
        val albumId = item.text("albumId")?.takeIf { it.isNotBlank() }
        return if (albumId != null && ':' !in id) "$id:$albumId" else id
    }

    private suspend fun libraryTracks(rows: List<JsonElement>, token: String): List<Track> {
        val entries = rows.mapNotNull { row ->
            val item = row as? JsonObject ?: return@mapNotNull null
            val embedded = item.obj("track")?.toSearchTrack(session.canLikeTracks)
            (lookupId(item) ?: return@mapNotNull null) to embedded
        }
        val now = System.nanoTime()
        val cached = entries.mapNotNull { (id, embedded) ->
            if (embedded != null) null else likedMetadata[id]
                ?.takeIf { now - it.loadedAt < 900_000_000_000L }?.let { id to it.track }
        }.toMap()
        val missing = entries.filter { (id, embedded) -> embedded == null && id !in cached }
            .map { it.first }.distinct()
        val resolved = if (missing.isEmpty()) emptyMap() else {
            val result = api.tracks(token, missing)
            result.mapNotNull { (it as? JsonObject)?.toSearchTrack(session.canLikeTracks) }.associateBy { it.id.substringBefore(':') }
        }
        return entries.mapNotNull { (id, embedded) ->
            val fresh = embedded ?: resolved[id.substringBefore(':')]
            if (fresh != null) {
                likedMetadata[id] = CachedTrack(fresh, now)
                if (likedMetadata.size > 10_000) likedMetadata.remove(likedMetadata.keys.first())
            }
            fresh ?: cached[id]
        }
    }
}
