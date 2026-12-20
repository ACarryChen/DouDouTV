package com.chen.doudoutv.player.cast

import android.content.Context
import android.net.wifi.WifiManager
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.xml.sax.InputSource
import java.io.IOException
import java.io.StringReader
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.net.URI
import java.util.concurrent.TimeUnit
import javax.xml.parsers.DocumentBuilderFactory

data class DlnaDevice(
    val udn: String,
    val name: String,
    val location: String,
    val controlUrl: String,
    val serviceType: String,
)

/**
 * 轻量 DLNA/UPnP 投屏客户端：
 * SSDP 组播发现局域网 MediaRenderer，读取设备描述找到 AVTransport 控制地址，
 * 再用 SOAP 的 SetAVTransportURI / Seek / Play / Stop 遥控播放。
 */
object DlnaClient {

    private const val TAG = "DlnaCast"
    private const val SSDP_HOST = "239.255.255.250"
    private const val SSDP_PORT = 1900
    private const val SSDP_ST = "urn:schemas-upnp-org:device:MediaRenderer:1"

    private val http: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .writeTimeout(8, TimeUnit.SECONDS)
            .build()
    }

    suspend fun discover(context: Context, timeoutMs: Long = 3200L): List<DlnaDevice> =
        withContext(Dispatchers.IO) {
            val wifi = context.applicationContext
                .getSystemService(Context.WIFI_SERVICE) as? WifiManager
            val multicastLock = runCatching {
                wifi?.createMulticastLock("doudoutv-cast")?.apply {
                    setReferenceCounted(false)
                    acquire()
                }
            }.getOrNull()
            try {
                val locations = LinkedHashMap<String, String>()
                DatagramSocket().use { socket ->
                    socket.soTimeout = 450
                    val message = buildString {
                        append("M-SEARCH * HTTP/1.1\r\n")
                        append("HOST: $SSDP_HOST:$SSDP_PORT\r\n")
                        append("MAN: \"ssdp:discover\"\r\n")
                        append("MX: 2\r\n")
                        append("ST: $SSDP_ST\r\n\r\n")
                    }.toByteArray(Charsets.UTF_8)
                    val target = InetAddress.getByName(SSDP_HOST)
                    val deadline = System.currentTimeMillis() + timeoutMs
                    var sends = 0
                    var nextSendAt = 0L
                    while (System.currentTimeMillis() < deadline) {
                        val now = System.currentTimeMillis()
                        if (sends < 3 && now >= nextSendAt) {
                            runCatching {
                                socket.send(DatagramPacket(message, message.size, target, SSDP_PORT))
                            }.onFailure {
                                Log.w(TAG, "SSDP 发送失败：${it.message}")
                            }
                            sends++
                            nextSendAt = now + 900L
                        }
                        try {
                            val buf = ByteArray(4096)
                            val packet = DatagramPacket(buf, buf.size)
                            socket.receive(packet)
                            val text = String(packet.data, 0, packet.length, Charsets.UTF_8)
                            val headers = parseSsdpResponse(text)
                            val location = headers["location"].orEmpty().trim()
                            if (location.startsWith("http://", true) || location.startsWith("https://", true)) {
                                val key = headers["usn"]?.substringBefore("::")?.trim()
                                    ?.takeIf { it.isNotBlank() } ?: location
                                locations.putIfAbsent(key, location)
                            }
                        } catch (_: SocketTimeoutException) {
                        } catch (e: Exception) {
                            if (e !is java.net.SocketException) {
                                Log.w(TAG, "SSDP 接收失败：${e.message}")
                            }
                        }
                    }
                }
                val devices = ArrayList<DlnaDevice>(locations.size)
                for (location in locations.values) {
                    val device = runCatching { fetchDevice(location) }.getOrNull()
                    if (device != null) devices += device
                }
                devices
                    .distinctBy { it.udn.ifBlank { it.controlUrl } }
                    .sortedBy { it.name.lowercase() }
            } finally {
                runCatching { multicastLock?.release() }
            }
        }

    suspend fun play(
        device: DlnaDevice,
        url: String,
        title: String,
        startMs: Long = 0L,
        mimeType: String = inferCastMime(url),
    ) = withContext(Dispatchers.IO) {
        val metadata = buildDidlMetadata(url, title, mimeType)
        soapPost(
            controlUrl = device.controlUrl,
            serviceType = device.serviceType,
            action = "SetAVTransportURI",
            bodyArgs = "<InstanceID>0</InstanceID>" +
                "<CurrentURI>${xmlEscape(url)}</CurrentURI>" +
                "<CurrentURIMetaData>${xmlEscape(metadata)}</CurrentURIMetaData>",
        )
        soapPost(
            controlUrl = device.controlUrl,
            serviceType = device.serviceType,
            action = "Play",
            bodyArgs = "<InstanceID>0</InstanceID><Speed>1</Speed>",
        )
        // 部分电视在 STOPPED 状态下直接 Seek 会报错并中断起播，等 Play 稳定后再续播
        if (startMs >= 2_000L) {
            kotlinx.coroutines.delay(450)
            runCatching {
                soapPost(
                    controlUrl = device.controlUrl,
                    serviceType = device.serviceType,
                    action = "Seek",
                    bodyArgs = "<InstanceID>0</InstanceID><Unit>REL_TIME</Unit>" +
                        "<Target>${dlnaTime(startMs)}</Target>",
                )
            }
        }
    }

    suspend fun stop(device: DlnaDevice) = withContext(Dispatchers.IO) {
        soapPost(
            controlUrl = device.controlUrl,
            serviceType = device.serviceType,
            action = "Stop",
            bodyArgs = "<InstanceID>0</InstanceID>",
        )
    }

    private fun fetchDevice(location: String): DlnaDevice? {
        val request = Request.Builder()
            .url(location)
            .header("Accept", "text/xml, application/xml, */*")
            .get()
            .build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return null
            val xml = response.body?.string() ?: return null
            return parseDeviceDescription(xml, location)
        }
    }

    private fun soapPost(
        controlUrl: String,
        serviceType: String,
        action: String,
        bodyArgs: String,
    ) {
        val envelope = buildSoapEnvelope(serviceType, action, bodyArgs)
        val request = Request.Builder()
            .url(controlUrl)
            .header("SOAPACTION", "\"$serviceType#$action\"")
            .post(envelope.toRequestBody("text/xml; charset=utf-8".toMediaType()))
            .build()
        http.newCall(request).execute().use { response ->
            if (response.isSuccessful) return
            val text = runCatching { response.body?.string().orEmpty() }.getOrDefault("")
            val code = Regex("<errorCode>(.*?)</errorCode>").find(text)?.groupValues?.getOrNull(1)
            val desc = Regex("<errorDescription>(.*?)</errorDescription>").find(text)?.groupValues?.getOrNull(1)
            val detail = listOfNotNull(
                code?.let { "[$it]" },
                desc,
            ).joinToString(" ").ifBlank { "HTTP ${response.code}" }
            throw IOException("DLNA $action 失败：$detail")
        }
    }
}

internal fun parseSsdpResponse(text: String): Map<String, String> {
    val headers = LinkedHashMap<String, String>()
    text.lineSequence().drop(1).forEach { line ->
        val idx = line.indexOf(':')
        if (idx > 0) {
            headers[line.substring(0, idx).trim().lowercase()] = line.substring(idx + 1).trim()
        }
    }
    return headers
}

internal fun parseDeviceDescription(xml: String, location: String): DlnaDevice? {
    val doc = parseXmlDocument(xml) ?: return null
    val services = doc.getElementsByTagName("service")
    var avTransport: Element? = null
    for (i in 0 until services.length) {
        val service = services.item(i) as? Element ?: continue
        val type = childText(service, "serviceType").orEmpty()
        if (type.contains("AVTransport", ignoreCase = true)) {
            avTransport = service
            break
        }
    }
    val service = avTransport ?: return null
    val controlUrl = childText(service, "controlURL").orEmpty()
    val serviceType = childText(service, "serviceType").orEmpty()
    if (controlUrl.isBlank() || serviceType.isBlank()) return null
    val name = firstTagText(doc, "friendlyName")
        ?: firstTagText(doc, "modelName")
        ?: "DLNA 设备"
    val udn = firstTagText(doc, "UDN").orEmpty()
    return DlnaDevice(
        udn = udn,
        name = name,
        location = location,
        controlUrl = resolveUrl(location, controlUrl),
        serviceType = serviceType,
    )
}

private fun parseXmlDocument(xml: String): Document? = runCatching {
    val factory = DocumentBuilderFactory.newInstance().apply {
        runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
        runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
        runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
    }
    factory.newDocumentBuilder().parse(InputSource(StringReader(xml)))
}.getOrNull()

private fun childText(parent: Element, tag: String): String? {
    val nodes = parent.childNodes
    for (i in 0 until nodes.length) {
        val node = nodes.item(i)
        if (node is Element && node.tagName.equals(tag, ignoreCase = true)) {
            val value = node.textContent?.trim().orEmpty()
            if (value.isNotEmpty()) return value
        }
    }
    return null
}

private fun firstTagText(doc: Document, tag: String): String? {
    val nodes = doc.getElementsByTagName(tag)
    for (i in 0 until nodes.length) {
        val value = nodes.item(i)?.textContent?.trim().orEmpty()
        if (value.isNotEmpty()) return value
    }
    return null
}

internal fun resolveUrl(base: String, reference: String): String {
    val ref = reference.trim()
    if (ref.startsWith("http://", true) || ref.startsWith("https://", true)) return ref
    return runCatching { URI(base).resolve(ref).toString() }.getOrElse { ref }
}

internal fun xmlEscape(value: String): String = buildString(value.length + 16) {
    for (ch in value) {
        when (ch) {
            '&' -> append("&amp;")
            '<' -> append("&lt;")
            '>' -> append("&gt;")
            '"' -> append("&quot;")
            '\'' -> append("&apos;")
            else -> append(ch)
        }
    }
}

internal fun buildDidlMetadata(
    url: String,
    title: String,
    mimeType: String = inferCastMime(url),
): String =
    "<DIDL-Lite xmlns=\"urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/\" " +
        "xmlns:dc=\"http://purl.org/dc/elements/1.1/\" " +
        "xmlns:upnp=\"urn:schemas-upnp-org:metadata-1-0/upnp/\">" +
        "<item id=\"0\" parentID=\"-1\" restricted=\"1\">" +
        "<dc:title>${xmlEscape(title)}</dc:title>" +
        "<upnp:class>object.item.videoItem</upnp:class>" +
        "<res protocolInfo=\"http-get:*:${xmlEscape(mimeType)}:*\">${xmlEscape(url)}</res>" +
        "</item></DIDL-Lite>"

internal fun inferCastMime(url: String): String {
    val path = runCatching { URI(url).path }.getOrNull().orEmpty().lowercase()
    val candidate = if (path.substringAfterLast('.', "") in setOf("m3u8")) {
        url.substringBefore('?').lowercase()
    } else {
        path
    }
    return when {
        candidate.endsWith(".m3u8") || candidate.contains(".m3u8") -> "application/vnd.apple.mpegurl"
        candidate.endsWith(".mp4") || candidate.endsWith(".m4v") -> "video/mp4"
        candidate.endsWith(".mkv") -> "video/x-matroska"
        candidate.endsWith(".webm") -> "video/webm"
        candidate.endsWith(".mov") -> "video/quicktime"
        candidate.endsWith(".ts") || candidate.endsWith(".m2ts") || candidate.endsWith(".mts") -> "video/mp2t"
        candidate.endsWith(".flv") -> "video/x-flv"
        candidate.endsWith(".avi") -> "video/x-msvideo"
        candidate.endsWith(".mp3") -> "audio/mpeg"
        else -> "video/mp4"
    }
}

internal fun buildSoapEnvelope(serviceType: String, action: String, bodyArgs: String): String =
    "<?xml version=\"1.0\" encoding=\"utf-8\"?>" +
        "<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\" " +
        "s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\">" +
        "<s:Body><u:$action xmlns:u=\"$serviceType\">$bodyArgs</u:$action></s:Body>" +
        "</s:Envelope>"

internal fun dlnaTime(ms: Long): String {
    val total = (ms / 1000L).coerceAtLeast(0L)
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return "%02d:%02d:%02d".format(h, m, s)
}
