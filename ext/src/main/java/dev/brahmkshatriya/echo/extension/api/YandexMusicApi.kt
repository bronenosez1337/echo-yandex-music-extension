package dev.brahmkshatriya.echo.extension.api

import dev.brahmkshatriya.echo.common.helpers.ContinuationCallback.Companion.await
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonElement
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import dev.brahmkshatriya.echo.extension.mapping.text
import dev.brahmkshatriya.echo.extension.mapping.obj
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.time.Duration.Companion.milliseconds

internal class YandexMusicApi(private val http: OkHttpClient) {
    private val transport = YandexMusicTransport(http)
    val profile = YandexIdApi(transport)
    val rotor = YandexMusicRadioApi(transport)
    val clipPlayer = YandexMusicClipApi(http)

    private fun endpoint(vararg segments: String) = transport.endpoint(*segments)

    private fun request(token: String, url: HttpUrl) = YandexMusicRequests.request(token, url)

    private suspend fun optionalResult(request: Request, operation: String): JsonElement? = try {
        transport.result(request, operation)
    } catch (_: YandexMusicHttpFailure) {
        null
    }

    private suspend fun getObject(
        token: String, url: HttpUrl, operation: String, missing: String = "$operation result",
    ): JsonObject = transport.result(request(token, url).build(), operation) as? JsonObject
        ?: error("Yandex Music returned no $missing")

    suspend fun clips(token: String, id: String): JsonArray = clips(token, listOf(id))

    suspend fun clips(token: String, ids: List<String>): JsonArray = transport.result(
        request(token, endpoint("clips").addQueryParameter("clipIds", ids.joinToString(",")).build()).build(),
        "clip details",
    ) as? JsonArray ?: error("Invalid clip details response")

    suspend fun recommendedClips(token: String, page: Int, pageSize: Int): JsonObject {
        val url = endpoint("clips", "will", "like")
            .addQueryParameter("page", page.toString())
            .addQueryParameter("pageSize", pageSize.toString()).build()
        val request = request(token, url)
            .build()
        return transport.result(request, "recommended clips") as? JsonObject
            ?: error("Yandex Music returned no clip recommendations")
    }

    suspend fun albums(token: String, ids: List<String>): JsonArray = transport.result(
        request(token, endpoint("albums").build())
            .post(FormBody.Builder().add("album-ids", ids.joinToString(",")).build()).build(),
        "album details",
    ) as? JsonArray ?: error("Invalid album details response")

    suspend fun artist(token: String, id: String) =
        getObject(token, endpoint("artists", id, "brief-info").build(), "artist")

    suspend fun artistClips(token: String, id: String): JsonObject {
        val request = request(token, endpoint("artists", id, "blocks", "artist-clips").build())
            .build()
        val body = transport.json(request, "artist clips") as? JsonObject
            ?: error("Yandex Music returned invalid artist clips data")
        // Web requests may omit the standard API envelope and return {items, pager} directly.
        return (body.obj("result") ?: body).takeIf { it["items"] is JsonArray }
            ?: error("Yandex Music returned no artist clips list")
    }

    suspend fun artistPage(token: String, id: String, albums: Boolean, page: Int, size: Int): JsonObject {
        val section = if (albums) "direct-albums" else "tracks"
        val url = endpoint("artists", id, section)
            .addQueryParameter("page", page.toString())
            .addQueryParameter("page-size", size.toString()).build()
        return getObject(token, url, "artist $section")
    }

    suspend fun album(token: String, id: String) =
        getObject(token, endpoint("albums", id, "with-tracks").build(), "album", "album")

    suspend fun playlist(token: String, uid: String, kind: String) =
        getObject(token, endpoint("users", uid, "playlists", kind).build(), "playlist", "playlist")

    suspend fun likedTracksCoverUri(token: String, uid: String): String? = withTimeoutOrNull(2_000.milliseconds) {
        // The stock client's collection identifies the favorites playlist by kind 3.
        val url = endpoint("users", uid, "playlists", "3")
            .addQueryParameter("rich-tracks", "false").build()
        try {
            getObject(token, url, "liked tracks cover").obj("cover")?.text("uri")
        } catch (e: CancellationException) {
            throw e
        } catch (_: IOException) {
            null
        } catch (_: IllegalStateException) {
            null
        }
    }

    suspend fun genres(token: String): JsonArray = transport.result(
        request(token, endpoint("genres").build()).build(), "genres",
    ) as? JsonArray ?: error("Invalid genres response")

    suspend fun metatagPage(token: String, id: String, section: String, offset: Int, limit: Int) =
        getObject(token, endpoint("metatags", id, section).apply {
            // The artists endpoint requires period despite the OpenAPI annotation.
            if (section == "artists") addQueryParameter("period", "week")
        }
            .addQueryParameter("offset", offset.toString())
            .addQueryParameter("limit", limit.toString())
            .build(), "metatag $section")

    suspend fun tags(token: String, id: String) =
        getObject(token, endpoint("tags", id, "playlist-ids").build(), "tag playlists")

    suspend fun playlists(token: String, ids: List<String>): JsonArray = transport.result(
        request(token, endpoint("playlists", "list").build())
            .post(FormBody.Builder().add("playlist-ids", ids.joinToString(",")).build()).build(),
        "playlist details",
    ) as? JsonArray ?: error("Invalid playlist details response")

    suspend fun home(token: String, path: String) =
        getObject(token, endpoint().addPathSegments(path).build(), "home feed")

    suspend fun search(token: String, text: String, type: String, page: Int) = getObject(
        token, endpoint("search").addQueryParameter("text", text).addQueryParameter("type", type)
            .addQueryParameter("page", page.toString()).build(), "search",
    )

    suspend fun suggestions(token: String, part: String): JsonArray {
        val url = endpoint("search", "suggest").addQueryParameter("part", part).build()
        val result = optionalResult(request(token, url).build(), "suggestions") as? JsonObject
        return result?.get("suggestions") as? JsonArray ?: JsonArray(emptyList())
    }

    suspend fun signIn(token: String): JsonObject {
        val result = transport.result(request(token, endpoint("account", "status").build()).build(), "sign-in")
        return (result as? JsonObject)?.get("account") as? JsonObject
            ?: error("Yandex Music returned no account")
    }

    suspend fun library(token: String, uid: String, path: String) = libraryResult(
        request(token, endpoint("users", uid).addPathSegments(path).apply {
            if (path == "likes/albums") addQueryParameter("rich", "true")
        }.build()).build(),
        logPath = if (path == "likes/tracks") "/users/{uid}/likes/tracks" else null,
    )

    suspend fun likedTracks(token: String, uid: String): JsonArray {
        val result = library(token, uid, "likes/tracks") as? JsonObject
            ?: error("Invalid liked tracks response")
        // The OpenAPI schema describes TracksList directly, but it can be wrapped in `library`.
        return result["tracks"] as? JsonArray
            ?: (result["library"] as? JsonObject)?.get("tracks") as? JsonArray
            ?: error("Missing liked tracks list in result.tracks or result.library.tracks")
    }

    suspend fun setLiked(token: String, uid: String, trackId: String, shouldLike: Boolean) {
        val action = if (shouldLike) "add-multiple" else "remove"
        val url = endpoint("users", uid, "likes", "tracks", action).build()
        val request = request(token, url).post(trackIds(trackId)).build()
        transport.requireSuccess(request, "update liked tracks")
    }

    suspend fun likedClips(token: String): JsonArray {
        // Request a full snapshot rather than a delta from a saved revision.
        val body = """{"likedClips":{"allValuesRequired":true}}"""
            .toRequestBody("application/json".toMediaType())
        val request = request(token, endpoint("collection", "sync").build())
            .post(body).build()
        val sync = transport.result(request, "liked clips sync", "/collection/sync") as? JsonObject
        val block = sync?.obj("values")?.obj("likedClips")
            ?: error("Missing likedClips block in collection sync response")
        check(block["error"] == null || block["error"] == kotlinx.serialization.json.JsonNull) {
            "Yandex Music could not sync liked clips"
        }
        return block.obj("values")?.get("liked") as? JsonArray
            ?: error("Missing liked clips list in collection sync response")
    }

    suspend fun setClipLiked(token: String, uid: String, clipId: String, shouldLike: Boolean) {
        val id = clipId.removePrefix("clip:").substringBefore(':')
        require(id.toLongOrNull()?.let { it > 0 } == true) { "Invalid clip id" }
        val action = if (shouldLike) "add" else "remove"
        val url = endpoint("users", uid, "likes", "clips", "actions", action).build()
        val body = """{"clips":[{"clipId":"$id"}]}""".toRequestBody("application/json".toMediaType())
        val request = request(token, url).post(body).build()
        transport.requireSuccess(request, "update liked clip")
    }
    enum class SavedKind(val path: String, val field: String, val objectKey: String) {
        ALBUM("albums", "album-ids", "album"),
        ARTIST("artists", "artist-ids", "artist"),
        PLAYLIST("playlists", "playlist-ids", "playlist"),
    }

    suspend fun setSaved(token: String, uid: String, kind: SavedKind, id: String, save: Boolean): Boolean {
        val action = if (save) "add-multiple" else "remove"
        val url = endpoint("users", uid, "likes", kind.path, action).build()
        val request = request(token, url).post(FormBody.Builder().add(kind.field, id).build()).build()
        return transport.result(request, "update saved ${kind.path}") == kotlinx.serialization.json.JsonPrimitive(true)
    }

    suspend fun tracks(token: String, ids: List<String>): JsonArray = libraryResult(
        request(token, endpoint("tracks").build()).post(trackIds(ids.joinToString(","))).build(),
        logPath = "/tracks",
    ) as? JsonArray ?: error("Invalid track details response")

    suspend fun lyrics(token: String, trackId: String, format: String): String? {
        val timestamp = System.currentTimeMillis() / 1000
        val url = endpoint("tracks", trackId, "lyrics")
            .addQueryParameter("format", format)
            .addQueryParameter("timeStamp", timestamp.toString())
            .addQueryParameter("sign", lyricsSignature(trackId, timestamp))
            .build()
        val metadata = optionalResult(request(token, url)
            .build(), "lyrics") as? JsonObject
        val downloadUrl = metadata?.text("downloadUrl")?.toHttpUrlOrNull()
            ?.takeIf { it.isHttps && it.username.isEmpty() && it.password.isEmpty() } ?: return null
        // The CDN URL is served separately; never send the account token to it.
        return http.newCall(Request.Builder().url(downloadUrl).build()).await().use { response ->
            if (response.isSuccessful) response.body.string().takeIf { it.isNotBlank() } else null
        }
    }

    private fun trackIds(ids: String) = FormBody.Builder().add("track-ids", ids).build()

    private suspend fun libraryResult(request: Request, logPath: String? = null) = transport.result(request, "library", logPath)
        ?: error("Yandex Music returned no library result")
}

// The lyrics endpoint uses the Android protocol signature (unlike get-file-info).
internal fun lyricsSignature(trackId: String, timestamp: Long): String {
    val mac = Mac.getInstance("HmacSHA256")
    mac.init(SecretKeySpec("p93jhgh689SBReK6ghtw62".toByteArray(), mac.algorithm))
    return java.util.Base64.getEncoder().encodeToString(mac.doFinal("$trackId$timestamp".toByteArray(Charsets.UTF_8)))
}
