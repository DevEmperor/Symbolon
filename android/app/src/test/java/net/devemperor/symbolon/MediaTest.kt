package net.devemperor.symbolon

import net.devemperor.symbolon.features.Media
import net.devemperor.symbolon.features.Player
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaTest {
    @Test
    fun `the volume keys go in steps of five`() {
        assertEquals(85, Media.stepped(80, true))
        assertEquals(75, Media.stepped(80, false))
        assertEquals(100, Media.stepped(95, true))
        assertEquals(0, Media.stepped(5, false))
    }

    @Test
    fun `from anywhere else, the next full step comes first`() {
        assertEquals(85, Media.stepped(84, true))
        assertEquals(80, Media.stepped(84, false))
        assertEquals(5, Media.stepped(1, true))
        assertEquals(0, Media.stepped(1, false))
        assertEquals(100, Media.stepped(98, true))
    }

    @Test
    fun `it ends at both ends`() {
        assertEquals(100, Media.stepped(100, true))
        assertEquals(0, Media.stepped(0, false))
        // some speakers are set louder than 100 %
        assertEquals(130, Media.stepped(130, true))
        assertEquals(100, Media.stepped(130, false))
    }

    private fun player(minutes: Int, tracks: Boolean = true, seek: Boolean = true) =
        Player("vlc", "VLC", "Title", "", "", true, minutes * 60_000L, 0, 0, tracks, tracks, seek, true, null, "")

    @Test
    fun `the button follows the finger until the player has settled`() {
        val plays = player(4).copy(position = 1000, since = 500)
        val paused = Media.wished(plays, Media.Wish(false, 5000), 1500)
        assertFalse(paused.playing)
        assertEquals(2000, paused.at(9000))
        // what it says itself counts again afterwards, or if nobody has asked for anything
        assertTrue(Media.wished(plays, Media.Wish(false, 5000), 5000).playing)
        assertTrue(Media.wished(plays, null, 1500).playing)
        val stands = plays.copy(playing = false)
        val goes = Media.wished(stands, Media.Wish(true, 5000), 1500)
        assertTrue(goes.playing)
        assertEquals(1500, goes.at(2000))
        assertEquals(plays, Media.wished(plays, Media.Wish(true, 5000), 1500))
    }

    @Test
    fun `a film that is still loading stands still`() {
        val waits = player(90).copy(position = 1000, since = 0, waiting = true)
        assertTrue(waits.playing)
        assertEquals(1000, waits.at(4000))
        assertEquals(5000, waits.copy(waiting = false).at(4000))
    }

    @Test
    fun `films have buttons for ten seconds where songs have previous and next`() {
        assertFalse(player(4).lengthy)
        assertTrue(player(90).lengthy)
        // there is no other piece to go to
        assertTrue(player(4, tracks = false).lengthy)
        assertTrue(player(0, tracks = false).lengthy)
        // a broadcast stands nowhere
        assertFalse(player(90, seek = false).lengthy)
    }
}
