package dev.brahmkshatriya.echo.extension

import dev.brahmkshatriya.echo.common.models.User
import dev.brahmkshatriya.echo.extension.session.YandexMusicSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class YandexMusicSessionTest {
    @Test fun keepsCapturedCredentialsAndEpochTogether() {
        val session = YandexMusicSession()
        fun setAccount(id: String, token: String, name: String) {
            session.user = User(id, name, extras = mapOf(YandexMusicSession.TOKEN to token))
        }
        setAccount("1", "fixture-a", "First")
        val captured = session.snapshot
        setAccount("1", "fixture-a", "Renamed")
        assertEquals(captured.epoch, session.snapshot.epoch)
        setAccount("1", "fixture-b", "Renamed")
        val refreshed = session.snapshot
        assertNotEquals(captured.epoch, refreshed.epoch)
        setAccount("2", "fixture-c", "Second")
        assertNotEquals(refreshed.epoch, session.snapshot.epoch)
        assertEquals("1", captured.user?.id)
        assertEquals("fixture-a", captured.token)
        assertEquals("2", session.snapshot.user?.id)
        assertEquals("fixture-c", session.snapshot.token)
        val signedInEpoch = session.snapshot.epoch
        session.user = null
        assertNull(session.snapshot.token)
        assertNotEquals(signedInEpoch, session.snapshot.epoch)
    }
}
