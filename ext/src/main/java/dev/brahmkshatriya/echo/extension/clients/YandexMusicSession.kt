package dev.brahmkshatriya.echo.extension.clients

import dev.brahmkshatriya.echo.common.models.User
import java.util.UUID

internal class YandexMusicSession {
    private val waveHistory = linkedSetOf<PlayedWaveTrack>()

    @Synchronized
    fun rememberWaveTrack(epoch: String, seeds: List<String>, trackId: String) {
        if (epoch != accountEpoch) return
        val entry = PlayedWaveTrack(epoch, seeds, trackId.substringBefore(':'))
        waveHistory.remove(entry)
        waveHistory.add(entry)
        if (waveHistory.size > 20) waveHistory.remove(waveHistory.first())
    }

    @Synchronized
    fun recentWaveTracks(epoch: String, seeds: List<String>): Set<String> = waveHistory
        .filter { it.epoch == epoch && it.seeds == seeds }.mapTo(mutableSetOf()) { it.id }

    private data class PlayedWaveTrack(val epoch: String, val seeds: List<String>, val id: String)

    @Volatile
    var accountEpoch: String = UUID.randomUUID().toString()
        private set
    var user: User? = null
        set(value) {
            if (field?.id != value?.id || field?.extras?.get(TOKEN) != value?.extras?.get(TOKEN)) {
                accountEpoch = UUID.randomUUID().toString()
            }
            field = value
        }
    val token: String? get() = user?.extras?.get(TOKEN)?.takeIf { it.isNotBlank() }
    val canLikeTracks: Boolean get() = token != null

    fun requireAccount(errorMessage: String): Pair<String, String> {
        val account = user ?: error(errorMessage)
        val token = account.extras[TOKEN]?.takeIf { it.isNotBlank() } ?: error(errorMessage)
        return account.id to token
    }

    fun playbackToken(): String = token ?: error("Sign in to Yandex Music to play tracks")

    companion object {
        const val TOKEN = "token"
    }
}
