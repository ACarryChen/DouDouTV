package com.chen.doudoutv.player.cast

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DlnaCastTest {

    @Test
    fun `parse ssdp response lowercases header keys`() {
        val text = "HTTP/1.1 200 OK\r\n" +
            "CACHE-CONTROL: max-age=1800\r\n" +
            "LOCATION: http://192.168.1.20:49152/desc.xml\r\n" +
            "ST: urn:schemas-upnp-org:device:MediaRenderer:1\r\n" +
            "USN: uuid:abc::urn:schemas-upnp-org:device:MediaRenderer:1\r\n\r\n"
        val headers = parseSsdpResponse(text)
        assertEquals("http://192.168.1.20:49152/desc.xml", headers["location"])
        assertEquals(
            "uuid:abc::urn:schemas-upnp-org:device:MediaRenderer:1",
            headers["usn"]
        )
    }

    @Test
    fun `parse device description resolves relative control url and picks AVTransport`() {
        val xml = """
            <root xmlns="urn:schemas-upnp-org:device-1-0">
              <device>
                <deviceType>urn:schemas-upnp-org:device:MediaRenderer:1</deviceType>
                <friendlyName>客厅电视</friendlyName>
                <UDN>uuid:test-tv</UDN>
                <serviceList>
                  <service>
                    <serviceType>urn:schemas-upnp-org:service:RenderingControl:1</serviceType>
                    <controlURL>/upnp/control/rc</controlURL>
                  </service>
                  <service>
                    <serviceType>urn:schemas-upnp-org:service:AVTransport:1</serviceType>
                    <controlURL>upnp/control/avt</controlURL>
                  </service>
                </serviceList>
              </device>
            </root>
        """.trimIndent()
        val device = parseDeviceDescription(xml, "http://192.168.1.20:49152/device/desc.xml")
        assertNotNull(device)
        assertEquals("客厅电视", device!!.name)
        assertEquals("uuid:test-tv", device.udn)
        assertEquals("urn:schemas-upnp-org:service:AVTransport:1", device.serviceType)
        assertEquals("http://192.168.1.20:49152/device/upnp/control/avt", device.controlUrl)
    }

    @Test
    fun `parse device description returns null without AVTransport`() {
        val xml = "<root><device><friendlyName>音箱</friendlyName></device></root>"
        assertNull(parseDeviceDescription(xml, "http://192.168.1.30/desc.xml"))
    }

    @Test
    fun `resolve url handles absolute and relative references`() {
        assertEquals(
            "http://a.com/x/seg.ts",
            resolveUrl("http://a.com/x/index.m3u8", "seg.ts")
        )
        assertEquals(
            "http://a.com/other/seg.ts",
            resolveUrl("http://a.com/x/index.m3u8", "/other/seg.ts")
        )
        assertEquals(
            "https://cdn.b.com/seg.ts",
            resolveUrl("http://a.com/x/index.m3u8", "https://cdn.b.com/seg.ts")
        )
    }

    @Test
    fun `dlna time formats hh mm ss`() {
        assertEquals("00:00:00", dlnaTime(0L))
        assertEquals("00:01:05", dlnaTime(65_000L))
        assertEquals("01:02:03", dlnaTime(3_723_000L))
        assertEquals("00:00:00", dlnaTime(-5L))
    }

    @Test
    fun `soap envelope escapes xml special chars in args and title`() {
        val didl = buildDidlMetadata("http://a.com/v?a=1&b=2", "A & B <剧>")
        assertTrue(didl.contains("http://a.com/v?a=1&amp;b=2"))
        assertTrue(didl.contains("A &amp; B &lt;剧&gt;"))
        val envelope = buildSoapEnvelope(
            "urn:schemas-upnp-org:service:AVTransport:1",
            "Play",
            "<InstanceID>0</InstanceID><Speed>1</Speed>"
        )
        assertTrue(envelope.contains("<u:Play xmlns:u=\"urn:schemas-upnp-org:service:AVTransport:1\">"))
    }

    @Test
    fun `rewrite playlist rewrites segment lines and uri attributes through proxy`() {
        val playlist = """
            #EXTM3U
            #EXT-X-KEY:METHOD=AES-128,URI="key.bin"
            #EXTINF:4.0,
            seg-1.ts
            #EXTINF:4.0,
            https://cdn.example.com/seg-2.ts
        """.trimIndent()
        val rewritten = rewritePlaylist(playlist, "http://up.example.com/hls/index.m3u8") { url ->
            "http://192.168.1.5:1234/cast?u=$url"
        }
        assertTrue(rewritten.contains("URI=\"http://192.168.1.5:1234/cast?u=http://up.example.com/hls/key.bin\""))
        assertTrue(rewritten.contains("http://192.168.1.5:1234/cast?u=http://up.example.com/hls/seg-1.ts"))
        assertTrue(rewritten.contains("http://192.168.1.5:1234/cast?u=https://cdn.example.com/seg-2.ts"))
        assertTrue(rewritten.contains("#EXTM3U"))
    }

    @Test
    fun `infer cast mime for common video urls`() {
        assertEquals(
            "application/vnd.apple.mpegurl",
            inferCastMime("https://cdn.example.com/live/index.m3u8?token=1")
        )
        assertEquals("video/mp4", inferCastMime("https://cdn.example.com/movie.mp4?sign=2"))
        assertEquals("video/x-matroska", inferCastMime("http://a.com/v.mkv"))
        assertEquals("video/mp4", inferCastMime("http://a.com/play?id=1"))
    }

    @Test
    fun `didl metadata uses stream mime and proxy keeps extension`() {
        val didl = buildDidlMetadata(
            "http://192.168.1.5:1234/cast/abc/index.m3u8",
            "测试",
            inferCastMime("https://cdn.example.com/live/index.m3u8")
        )
        assertTrue(didl.contains("protocolInfo=\"http-get:*:application/vnd.apple.mpegurl:*\""))
        assertEquals("index.m3u8", castFileName("https://cdn.example.com/live/index.m3u8?token=1"))
        assertEquals("stream.mp4", castFileName("https://cdn.example.com/movie.mp4"))
        assertEquals("stream", castFileName("http://a.com/play?id=1"))
    }

    @Test
    fun `parse request headers reads lowercase keys`() {
        val head = "GET /cast/abc HTTP/1.1\r\nHost: 192.168.1.5:1234\r\nRange: bytes=0-\r\n\r\n"
        val headers = parseRequestHeaders(head)
        assertEquals("bytes=0-", headers["range"])
        assertEquals("192.168.1.5:1234", headers["host"])
    }
}
