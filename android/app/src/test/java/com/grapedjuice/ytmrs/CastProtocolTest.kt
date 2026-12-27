package com.grapedjuice.ytmrs

import com.grapedjuice.ytmrs.cast.CastNetworkUtils
import com.grapedjuice.ytmrs.cast.CastV2Client
import com.grapedjuice.ytmrs.cast.DlnaClient
import com.grapedjuice.ytmrs.cast.LocalCastMediaServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class CastProtocolTest {

    @Test
    fun castV2MessageRoundTrip() {
        val payload = """{"type":"LOAD","title":"Café del Mar 🎵","requestId":42}"""
        val encoded = CastV2Client.encodeCastMessage(
            sourceId = "sender-0",
            destinationId = "receiver-0",
            namespace = "urn:x-cast:com.google.cast.media",
            payloadUtf8 = payload,
        )
        val decoded = CastV2Client.decodeCastMessage(encoded)
        assertNotNull(decoded)
        assertEquals("sender-0", decoded!!.sourceId)
        assertEquals("receiver-0", decoded.destinationId)
        assertEquals("urn:x-cast:com.google.cast.media", decoded.namespace)
        assertEquals(payload, decoded.payloadUtf8)
    }

    @Test
    fun parseRangeHeaderCases() {
        assertEquals(0L..10L, LocalCastMediaServer.parseRangeHeader("bytes=0-10", 1000L))
        assertEquals(500L..999L, LocalCastMediaServer.parseRangeHeader("bytes=500-", 1000L))
        assertEquals(900L..999L, LocalCastMediaServer.parseRangeHeader("bytes=-100", 1000L))
        assertEquals(0L..999L, LocalCastMediaServer.parseRangeHeader("bytes=0-5000", 1000L))
        assertNull(LocalCastMediaServer.parseRangeHeader("bytes=1500-2000", 1000L))
        assertNull(LocalCastMediaServer.parseRangeHeader(null, 1000L))
    }

    @Test
    fun dlnaTimeFormattingAndParsing() {
        assertEquals("00:00:00", CastNetworkUtils.formatDlnaTime(0L))
        assertEquals("00:03:45", CastNetworkUtils.formatDlnaTime(225_000L))
        assertEquals("01:02:03", CastNetworkUtils.formatDlnaTime(3_723_000L))
        assertEquals(225_000L, CastNetworkUtils.parseDlnaTimeMs("00:03:45"))
        assertEquals(3_723_000L, CastNetworkUtils.parseDlnaTimeMs("01:02:03.500"))
        assertEquals(0L, CastNetworkUtils.parseDlnaTimeMs("NOT_IMPLEMENTED"))
    }

    @Test
    fun dlnaXmlParsing() {
        val sample = """
            <root>
              <device>
                <friendlyName>Living Room TV</friendlyName>
                <serviceList>
                  <service>
                    <serviceType>urn:schemas-upnp-org:service:RenderingControl:1</serviceType>
                    <controlURL>/upnp/control/rendercontrol1</controlURL>
                  </service>
                  <service>
                    <serviceType>urn:schemas-upnp-org:service:AVTransport:1</serviceType>
                    <controlURL>/upnp/control/avtransport1</controlURL>
                  </service>
                </serviceList>
              </device>
            </root>
        """.trimIndent()

        assertEquals("Living Room TV", DlnaClient.extractXmlTag(sample, "friendlyName"))
        assertEquals("/upnp/control/avtransport1", DlnaClient.findServiceControlUrl(sample, "AVTransport"))
        assertEquals("/upnp/control/rendercontrol1", DlnaClient.findServiceControlUrl(sample, "RenderingControl"))
        assertEquals("A &amp; B &lt;C&gt;", CastNetworkUtils.escapeXml("A & B <C>"))
    }
}
