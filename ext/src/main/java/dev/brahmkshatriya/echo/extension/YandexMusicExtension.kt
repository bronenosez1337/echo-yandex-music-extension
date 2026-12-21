package dev.brahmkshatriya.echo.extension

import dev.brahmkshatriya.echo.extension.i18n.TextKey
import dev.brahmkshatriya.echo.extension.i18n.MenuLocalization.text
import dev.brahmkshatriya.echo.extension.playback.FckCensor
import dev.brahmkshatriya.echo.extension.playback.YandexMusicPlayback
import dev.brahmkshatriya.echo.extension.playback.YandexMusicClipPlayback
import dev.brahmkshatriya.echo.extension.playback.YandexMusicVideoShot

import dev.brahmkshatriya.echo.common.clients.AlbumClient
import dev.brahmkshatriya.echo.common.clients.ArtistClient
import dev.brahmkshatriya.echo.common.clients.ExtensionClient
import dev.brahmkshatriya.echo.common.clients.HomeFeedClient
import dev.brahmkshatriya.echo.common.clients.LibraryFeedClient
import dev.brahmkshatriya.echo.common.clients.LikeClient
import dev.brahmkshatriya.echo.common.clients.SaveClient
import dev.brahmkshatriya.echo.common.clients.FollowClient
import dev.brahmkshatriya.echo.common.clients.LyricsClient
import dev.brahmkshatriya.echo.common.models.User
import dev.brahmkshatriya.echo.common.clients.LoginClient
import dev.brahmkshatriya.echo.common.clients.PlaylistClient
import dev.brahmkshatriya.echo.common.clients.QuickSearchClient
import dev.brahmkshatriya.echo.common.clients.RadioClient
import dev.brahmkshatriya.echo.common.clients.TrackClient
import dev.brahmkshatriya.echo.common.clients.TrackerClient
import dev.brahmkshatriya.echo.common.models.Feed
import dev.brahmkshatriya.echo.common.models.TrackDetails
import dev.brahmkshatriya.echo.common.settings.Setting
import dev.brahmkshatriya.echo.common.settings.SettingCategory
import dev.brahmkshatriya.echo.common.settings.SettingSwitch
import dev.brahmkshatriya.echo.common.settings.Settings
import dev.brahmkshatriya.echo.extension.api.YandexMusicApi
import dev.brahmkshatriya.echo.extension.clients.YandexMusicAlbumClient
import dev.brahmkshatriya.echo.extension.clients.YandexMusicArtistClient
import dev.brahmkshatriya.echo.extension.clients.YandexMusicHomeClient
import dev.brahmkshatriya.echo.extension.clients.YandexMusicLibraryClient
import dev.brahmkshatriya.echo.extension.clients.YandexMusicLikeClient
import dev.brahmkshatriya.echo.extension.clients.YandexMusicSaveClient
import dev.brahmkshatriya.echo.extension.clients.YandexMusicLyricsClient
import dev.brahmkshatriya.echo.extension.clients.YandexMusicLoginClient
import dev.brahmkshatriya.echo.extension.clients.YandexMusicPlaylistClient
import dev.brahmkshatriya.echo.extension.clients.YandexMusicRadioClient
import dev.brahmkshatriya.echo.extension.radio.YandexMusicRadioFeedbackClient
import dev.brahmkshatriya.echo.extension.clients.YandexMusicSearchClient
import dev.brahmkshatriya.echo.extension.session.YandexMusicSession
import dev.brahmkshatriya.echo.extension.clients.YandexMusicTrackClient
import dev.brahmkshatriya.echo.extension.radio.YandexMusicWaveScreen
import dev.brahmkshatriya.echo.common.clients.ShareClient
import dev.brahmkshatriya.echo.extension.clients.YandexMusicShareClient
import dev.brahmkshatriya.echo.extension.ui.ShelfLayout
import okhttp3.OkHttpClient

class YandexMusicExtension private constructor(private val clients: Clients) :
    ExtensionClient,
    AlbumClient by clients.album,
    ArtistClient by clients.artist,
    HomeFeedClient by clients.home,
    LibraryFeedClient by clients.library,
    LikeClient by clients.like,
    SaveClient by clients.save,
    FollowClient by clients.save,
    LoginClient.CustomInput by clients.login,
    LoginClient.WebView by clients.login,
    LyricsClient by clients.lyrics,
    PlaylistClient by clients.playlist,
    QuickSearchClient by clients.search,
    RadioClient by clients.radio,
    TrackClient by clients.track,
    ShareClient by clients.share,
    TrackerClient {

    constructor() : this(Clients())

    override fun setLoginUser(user: User?) = clients.login.setLoginUser(user)
    override suspend fun getCurrentUser(): User? = clients.login.getCurrentUser()

    override suspend fun getSettingItems(): List<Setting> = listOf(
        SettingCategory(
            title = text(TextKey.FCK_CENSOR_CATEGORY),
            key = "fckCensorCategory",
            items = listOf(
                SettingSwitch(text(TextKey.FCK_CENSOR_SETTING), FckCensor.KEY,
                    text(TextKey.FCK_CENSOR_DESCRIPTION), false),
                SettingSwitch(text(TextKey.FCK_CENSOR_DOWNLOAD_SETTING), FckCensor.DOWNLOAD_KEY,
                    text(TextKey.FCK_CENSOR_DOWNLOAD_DESCRIPTION), false),
            ),
        ),
        SettingCategory(
            title = text(TextKey.APPEARANCE),
            key = "appearance",
            items = listOf(
                ShelfLayout.setting(clients.shelfLayout()),
                SettingSwitch(text(TextKey.DISABLE_VIDEO_SHOTS), YandexMusicVideoShot.DISABLE_KEY,
                    text(TextKey.DISABLE_VIDEO_SHOTS_DESCRIPTION), false),
            ),
        ),
    )
    override fun setSettings(settings: Settings) {
        clients.fckCensor.enabled = { settings.getBoolean(FckCensor.KEY) == true }
        clients.fckCensor.downloadEnabled = { settings.getBoolean(FckCensor.DOWNLOAD_KEY) == true }
        clients.track.videoShotsDisabled = { settings.getBoolean(YandexMusicVideoShot.DISABLE_KEY) == true }
        clients.shelfLayout = { ShelfLayout.read(settings::getString) }
    }

    override suspend fun onTrackChanged(details: TrackDetails?) = clients.radioFeedback.onTrackChanged(details)

    override suspend fun onPlayingStateChanged(details: TrackDetails?, isPlaying: Boolean) =
        clients.radioFeedback.onPlayingStateChanged(details, isPlaying)

    private class Clients {
        private val http = OkHttpClient.Builder().followRedirects(false).build()
        private val api = YandexMusicApi(http)
        private val session = YandexMusicSession()

        // Echo uses this flag to enqueue adjacent loaded tracks when a track is tapped.
        private val queueButtons = Feed.Buttons.EMPTY.copy(showPlayAndShuffle = true)

        var shelfLayout: () -> ShelfLayout = { ShelfLayout.DEFAULT }

        val radio = YandexMusicRadioClient(api.rotor, session)
        val radioFeedback = YandexMusicRadioFeedbackClient(api.rotor, session)
        private val wave = YandexMusicWaveScreen(api.rotor, session) { shelfLayout() }
        val home = YandexMusicHomeClient(api, session, queueButtons, wave) { shelfLayout() }
        val library = YandexMusicLibraryClient(api, session, queueButtons)
        val playlist = YandexMusicPlaylistClient(api, session, queueButtons, home::homeResult, library::loadLikedTracks)
        val album = YandexMusicAlbumClient(api, session, queueButtons)
        val artist = YandexMusicArtistClient(api, session, queueButtons)
        val save = YandexMusicSaveClient(api, session)
        val like = YandexMusicLikeClient(api, session)
        val login = YandexMusicLoginClient(api, session)
        val lyrics = YandexMusicLyricsClient(api, session)
        val search = YandexMusicSearchClient(api, session, queueButtons) { shelfLayout() }
        val share = YandexMusicShareClient
        val fckCensor = FckCensor()
        val track = YandexMusicTrackClient(session, YandexMusicPlayback(http), fckCensor, api, YandexMusicClipPlayback(api.clipPlayer))
    }
}
