package dev.brahmkshatriya.echo.extension

import dev.brahmkshatriya.echo.common.models.Feed
import dev.brahmkshatriya.echo.common.models.Shelf
import dev.brahmkshatriya.echo.common.models.User
import dev.brahmkshatriya.echo.extension.api.YandexMusicApi
import dev.brahmkshatriya.echo.extension.api.YandexMusicRequests
import dev.brahmkshatriya.echo.extension.clients.YandexMusicHomeClient
import dev.brahmkshatriya.echo.extension.clients.YandexMusicLibraryClient
import dev.brahmkshatriya.echo.extension.clients.YandexMusicSearchClient
import dev.brahmkshatriya.echo.extension.clients.YandexMusicSession
import dev.brahmkshatriya.echo.extension.clients.YandexMusicWaveScreen
import dev.brahmkshatriya.echo.extension.i18n.MenuLocalization.text
import dev.brahmkshatriya.echo.extension.i18n.TextKey
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class MenuLocalizationTest {
    @Test fun dictionaryHasBothTranslationsAndFallsBackToEnglish() {
        val russian = Locale.forLanguageTag("ru-KZ")
        val english = Locale.US
        for (key in TextKey.entries) {
            assertTrue(key.name, key.en.isNotBlank() && key.ru.isNotBlank())
            assertEquals(key.name, key.ru, text(key, locale = russian))
            assertEquals(key.name, key.en, text(key, locale = english))
            assertEquals(key.name, key.en, text(key, locale = Locale.JAPAN))
        }
    }

    @Test fun translatedTemplatesPreserveApiNamesAndFormatBitrate() {
        val apiName = "100% Рок"
        assertEquals("Радио: 100% Рок", text(TextKey.RADIO_TITLE, apiName, locale = Locale.forLanguageTag("ru-RU")))
        assertEquals("Radio: 100% Рок", text(TextKey.RADIO_TITLE, apiName, locale = Locale.US))
        assertEquals("MP3 320 kbps", text(TextKey.MP3_QUALITY, 320, locale = Locale.US))
        assertEquals("MP3 320 кбит/с", text(TextKey.MP3_QUALITY, 320, locale = Locale.forLanguageTag("ru-RU")))
    }


    @Test fun menuLabelsFollowLocaleWithoutChangingIds() = runBlocking {
        val api = YandexMusicApi(OkHttpClient.Builder().addInterceptor {
            error("Building menu tabs must not send a request")
        }.build())
        val session = YandexMusicSession()
        val search = YandexMusicSearchClient(api, session, Feed.Buttons.EMPTY)
        val library = YandexMusicLibraryClient(api, session, Feed.Buttons.EMPTY)
        val previous = Locale.getDefault()
        val previousDisplay = Locale.getDefault(Locale.Category.DISPLAY)
        val previousFormat = Locale.getDefault(Locale.Category.FORMAT)
        try {
            for ((tag, russian) in listOf("ru-RU" to true, "ru-KZ" to true, "en-US" to false, "de-DE" to false)) {
                Locale.setDefault(Locale.forLanguageTag(tag))
                val request = YandexMusicRequests.request("test-token", "https://example.com/".toHttpUrl()).build()
                assertEquals(tag, if (russian) "ru" else "en", request.header("Accept-Language"))
                assertEquals(tag, listOf("YandexMusicAndroid/24023621"), request.headers.values("X-Yandex-Music-Client"))
                val searchTabs = search.loadSearchFeed("query").tabs
                assertEquals(tag, listOf("track", "artist", "album", "playlist", "clip"), searchTabs.map { it.id })
                assertEquals(tag, if (russian) listOf("Треки", "Артисты", "Альбомы", "Плейлисты", "Клипы")
                    else listOf("Tracks", "Artists", "Albums", "Playlists", "Clips"), searchTabs.map { it.title })
                val browseTabs = search.loadSearchFeed("").tabs
                assertEquals(tag, listOf("explore", "podcasts", "clips"), browseTabs.map { it.id })
                assertEquals(tag, if (russian) listOf("Обзор", "Подкасты", "Клипы")
                    else listOf("Explore", "Podcasts", "Clips"), browseTabs.map { it.title })
                val libraryTabs = library.loadLibraryFeed().tabs
                assertEquals(tag, listOf("TRACKS", "PLAYLISTS", "CLIPS", "LIKED_PLAYLISTS", "ALBUMS", "ARTISTS"),
                    libraryTabs.map { it.id })
                assertEquals(tag, if (russian) listOf("Любимые треки", "Мои плейлисты", "Любимые клипы",
                    "Любимые плейлисты", "Альбомы", "Исполнители") else listOf("Liked tracks", "My playlists",
                    "Liked clips", "Liked playlists", "Albums", "Artists"), libraryTabs.map { it.title })
                checkExploreCategories(russian)
                checkHomeSections(russian)
            }
        } finally {
            Locale.setDefault(previous)
            Locale.setDefault(Locale.Category.DISPLAY, previousDisplay)
            Locale.setDefault(Locale.Category.FORMAT, previousFormat)
        }
    }

    private suspend fun checkExploreCategories(russian: Boolean) {
        for (withGenres in listOf(false, true)) {
            val api = YandexMusicApi(OkHttpClient.Builder().addInterceptor { chain ->
                val request = chain.request()
                assertEquals(listOf(if (russian) "ru" else "en"), request.headers.values("Accept-Language"))
                val result = when (request.url.encodedPath) {
                    "/genres" -> if (withGenres) """[{"id":"rock","title":"Рок"}]""" else "[]"
                    "/landing3/metatags" -> """{"trees":[{"leaves":[{"tag":"mood","title":"Настроение"}]}]}"""
                    "/landing3", "/landing3/new-releases", "/metatags/mood/artists" -> "{}"
                    else -> error("Unexpected route")
                }
                Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                    .body("""{"result":$result}""".toResponseBody()).build()
            }.build())
            val session = YandexMusicSession().apply {
                user = User("1", "Test", extras = mapOf(YandexMusicSession.TOKEN to "test"))
            }
            val search = YandexMusicSearchClient(api, session, Feed.Buttons.EMPTY)
            api.metatagPage("test-token", "mood", "artists", 0, 30)
            val shelves = search.loadSearchFeed("").getPagedData(null).pagedData.loadAll()
            assertEquals(listOf("browse-all-new-releases", "browse-genres", "browse-tag-tree:0"), shelves.map { it.id })
            assertEquals(
                if (russian) listOf("Новые релизы", "Радио по жанрам", "Подборки по тегам")
                else listOf("New releases", "Radio by genre", "Collections by tag"),
                shelves.map { it.title },
            )
            if (withGenres) {
                assertEquals("Рок", (shelves[1] as Shelf.Lists.Categories).list.single().title)
            }
        }
    }


    private suspend fun checkHomeSections(russian: Boolean) {
        val api = YandexMusicApi(OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val body = when (request.url.encodedPath) {
                "/wheel/new" -> """{"items":[{"type":"WAVE","data":{"wave":{"name":"Radio","seeds":["genre:rock"]}}}]}"""
                "/feed" -> """{"result":{"generatedPlaylists":[{"data":{"kind":42,"title":"Плейлист дня"}}]}}"""
                else -> error("Unexpected home endpoint")
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(body.toResponseBody()).build()
        }.build())
        val session = YandexMusicSession().apply {
            user = User("1", "Test", extras = mapOf(YandexMusicSession.TOKEN to "test"))
        }
        val client = YandexMusicHomeClient(api, session, Feed.Buttons.EMPTY, YandexMusicWaveScreen(api.rotor, session))
        val feed = client.loadHomeFeed()
        val first = feed.getPagedData(feed.tabs.first()).pagedData.loadPage(null)
        val waveTitle = if (russian) "Моя волна" else "My Wave"
        assertEquals(listOf(waveTitle, waveTitle), first.data.take(2).map { it.title })
        val settingsTab = feed.tabs.single { it.id == "wave-settings" }
        assertEquals(text(TextKey.WAVE_SETTINGS), settingsTab.title)
        val (waves, smart) = first.data.drop(2).map { it as Shelf.Lists.Items }
        assertEquals("browse-wave-suggestions", waves.id)
        assertEquals(text(TextKey.WAVE_SUGGESTIONS), waves.title)
        assertEquals("Radio", waves.list.single().title)
        assertEquals("browse-smart", smart.id)
        assertEquals(if (russian) "Умные плейлисты" else "Smart playlists", smart.title)
        assertEquals("Плейлист дня", smart.list.single().title)
    }
}
