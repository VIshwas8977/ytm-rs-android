package com.grapedjuice.ytmrs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class JamProtocolTest {
    @Test
    fun normalizesValidSixCharCodeAndBuildsShareLink() {
        assertEquals("26VAUK", JamProtocol.normalizeCode("26vauk"))
        assertNull(JamProtocol.normalizeCode("BAD1"))
        assertEquals("ytmrs://jam?c=26VAUK", JamProtocol.shareLink("26VAUK"))
    }

    @Test
    fun roundTripsMoveAndRemoveCommands() {
        val moveJson = JamProtocol.cmdToJson(JamCmd.Move(3, 1))
        val parsedMove = JamProtocol.jsonToCmd(moveJson)
        assertEquals(JamCmd.Move(3, 1), parsedMove)

        val removeJson = JamProtocol.cmdToJson(JamCmd.Remove(2))
        val parsedRemove = JamProtocol.jsonToCmd(removeJson)
        assertEquals(JamCmd.Remove(2), parsedRemove)
    }

    @Test
    fun extractsInviteCodeFromUrls() {
        assertEquals("26VAUK", JamProtocol.normalizeCode("ytmrs://jam?c=26VAUK"))
        assertEquals("26VAUK", JamProtocol.normalizeCode("https://aerimusic.app/jam?c=26VAUK"))
    }
}
