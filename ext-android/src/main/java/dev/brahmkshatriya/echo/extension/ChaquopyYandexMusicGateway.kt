package dev.brahmkshatriya.echo.extension

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class ChaquopyYandexMusicGateway(private val extensionContext: Context) : YandexMusicGateway {
    override suspend fun trackTitle(token: String, trackId: String): String? =
        withContext(Dispatchers.IO) {
            ChaquopyRuntime.getPython(extensionContext)
                .getModule("yandex_bridge")
                .callAttr("track_title", token, trackId)
                ?.toString()
        }
}
