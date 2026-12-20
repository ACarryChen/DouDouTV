package com.chen.doudoutv.player.cast

import android.util.Log
import com.chen.doudoutv.data.pair.localIpAddress
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * 投屏用本机中继：电视访问不到 127.0.0.1 代理、或上游链接需要 Referer/UA 等请求头时，
 * 在手机局域网 IP 上起一个临时 HTTP 端口，把请求连同请求头转发给上游；
 * HLS 播放列表里的分片地址会改写成同一个中继地址，播放器按需再回来取。
 */
internal class LocalCastProxy private constructor(
    private val server: ServerSocket,
    private val host: String
) {

    private data class Target(val url: String, val headers: Map<String, String>)

    private val targets = ConcurrentHashMap<String, Target>()
    private val seq = AtomicLong(0L)
    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()
    private val pool = Executors.newCachedThreadPool { r ->
        Thread(r, "doudoutv-cast-proxy").apply { isDaemon = true }
    }

    @Volatile
    private var closed = false

    init {
        pool.execute { acceptLoop() }
    }

    fun urlFor(upstreamUrl: String, headers: Map<String, String>): String {
        val token = java.lang.Long.toString(seq.incrementAndGet(), 36)
        targets[token] = Target(upstreamUrl, headers)
        val name = castFileName(upstreamUrl)
        return "http://$host:${server.localPort}/cast/$token/$name"
    }

    fun stop() {
        if (closed) return
        closed = true
        runCatching { server.close() }
        targets.clear()
        pool.shutdownNow()
    }

    private fun acceptLoop() {
        while (!closed) {
            val socket = runCatching { server.accept() }.getOrNull() ?: break
            if (!pool.isShutdown) {
                pool.execute { handle(socket) }
            } else {
                runCatching { socket.close() }
            }
        }
    }

    private fun handle(socket: Socket) {
        try {
            socket.soTimeout = 20_000
            val input = BufferedInputStream(socket.getInputStream())
            val head = readHead(input) ?: return
            val requestLine = head.lineSequence().firstOrNull().orEmpty()
            val parts = requestLine.split(' ')
            if (parts.size < 2) {
                respondText(socket, 400, "Bad Request", "Bad Request")
                return
            }
            val method = parts[0].uppercase()
            if (method != "GET" && method != "HEAD") {
                respondText(socket, 405, "Method Not Allowed", "Method Not Allowed")
                return
            }
            val path = parts[1].substringBefore('?')
            if (!path.startsWith("/cast/")) {
                respondText(socket, 404, "Not Found", "Not Found")
                return
            }
            val token = path.removePrefix("/cast/").substringBefore('/').trim()
            val target = targets[token]
            if (target == null) {
                respondText(socket, 404, "Not Found", "Not Found")
                return
            }
            val requestHeaders = parseRequestHeaders(head)
            val range = requestHeaders["range"]
            val builder = Request.Builder().url(target.url)
            for ((key, value) in target.headers) {
                if (key.isBlank() || key.equals("host", true) ||
                    key.equals("range", true) || key.equals("content-length", true)
                ) {
                    continue
                }
                runCatching { builder.header(key, value) }
            }
            if (!range.isNullOrBlank()) builder.header("Range", range)
            if (method == "HEAD") builder.head() else builder.get()

            client.newCall(builder.build()).execute().use { response ->
                val contentType = response.header("Content-Type").orEmpty()
                val finalUrl = response.request.url.toString()
                val isPlaylist = contentType.contains("mpegurl", true) ||
                    finalUrl.substringBefore('?').endsWith(".m3u8", true)
                if (method != "HEAD" && response.isSuccessful && isPlaylist) {
                    val body = response.body?.string().orEmpty()
                    val rewritten = rewritePlaylist(body, finalUrl) { absoluteUrl ->
                        urlFor(absoluteUrl, target.headers)
                    }
                    val bytes = rewritten.toByteArray(Charsets.UTF_8)
                    val out = socket.getOutputStream()
                    val header = "HTTP/1.1 200 OK\r\n" +
                        "Content-Type: application/vnd.apple.mpegurl\r\n" +
                        "Content-Length: ${bytes.size}\r\n" +
                        "Connection: close\r\n\r\n"
                    out.write(header.toByteArray(Charsets.UTF_8))
                    out.write(bytes)
                    out.flush()
                    return
                }
                streamResponse(socket, response, method)
            }
        } catch (e: Exception) {
            Log.w(TAG, "中继请求失败：${e.javaClass.simpleName}: ${e.message}")
        } finally {
            runCatching { socket.close() }
        }
    }

    private fun streamResponse(socket: Socket, response: okhttp3.Response, method: String) {
        val out = socket.getOutputStream()
        val header = StringBuilder()
        header.append("HTTP/1.1 ").append(response.code).append(' ')
            .append(response.message.ifBlank { "OK" }).append("\r\n")
        for (name in PASS_HEADERS) {
            response.header(name)?.let { header.append(name).append(": ").append(it).append("\r\n") }
        }
        header.append("Connection: close\r\n\r\n")
        out.write(header.toString().toByteArray(Charsets.UTF_8))
        if (method != "HEAD") {
            response.body?.byteStream()?.use { input ->
                input.copyTo(out, 16 * 1024)
            }
        }
        out.flush()
    }

    private fun respondText(socket: Socket, code: Int, reason: String, text: String) {
        val bytes = text.toByteArray(Charsets.UTF_8)
        val header = "HTTP/1.1 $code $reason\r\n" +
            "Content-Type: text/plain; charset=utf-8\r\n" +
            "Content-Length: ${bytes.size}\r\n" +
            "Connection: close\r\n\r\n"
        socket.getOutputStream().let { out ->
            out.write(header.toByteArray(Charsets.UTF_8))
            out.write(bytes)
            out.flush()
        }
    }

    companion object {
        private const val TAG = "CastProxy"
        private val PASS_HEADERS = listOf(
            "Content-Type",
            "Content-Length",
            "Content-Range",
            "Accept-Ranges",
            "Last-Modified",
            "ETag",
        )

        fun start(): LocalCastProxy? {
            val host = localIpAddress() ?: return null
            return runCatching {
                val socket = ServerSocket().apply {
                    reuseAddress = true
                    bind(InetSocketAddress("0.0.0.0", 0), 32)
                }
                LocalCastProxy(socket, host)
            }.onFailure {
                Log.w(TAG, "启动投屏中继失败：${it.message}")
            }.getOrNull()
        }
    }
}

internal fun castFileName(upstreamUrl: String): String {
    val path = runCatching { URI(upstreamUrl).path }.getOrNull().orEmpty()
    val ext = path.substringAfterLast('.', "").lowercase()
    return when (ext) {
        "m3u8" -> "index.m3u8"
        "mp4", "m4v", "mkv", "webm", "mov", "ts", "m2ts", "mts", "flv", "avi", "mp3" -> "stream.$ext"
        else -> if (upstreamUrl.contains(".m3u8", ignoreCase = true)) "index.m3u8" else "stream"
    }
}

internal fun parseRequestHeaders(head: String): Map<String, String> {
    val headers = LinkedHashMap<String, String>()
    head.lineSequence().drop(1).forEach { line ->
        if (line.isBlank()) return@forEach
        val idx = line.indexOf(':')
        if (idx > 0) {
            headers[line.substring(0, idx).trim().lowercase()] = line.substring(idx + 1).trim()
        }
    }
    return headers
}

internal fun rewritePlaylist(
    text: String,
    baseUrl: String,
    proxify: (String) -> String
): String {
    val out = StringBuilder(text.length + 256)
    val uriAttribute = Regex("URI=\"([^\"]+)\"")
    text.lineSequence().forEach { rawLine ->
        if (rawLine.isBlank()) {
            out.append('\n')
            return@forEach
        }
        if (rawLine.startsWith("#")) {
            val rewritten = uriAttribute.replace(rawLine) { match ->
                val original = match.groupValues[1]
                val absolute = resolveUrl(baseUrl, original)
                if (absolute.startsWith("http://", true) || absolute.startsWith("https://", true)) {
                    "URI=\"${proxify(absolute)}\""
                } else {
                    match.value
                }
            }
            out.append(rewritten).append('\n')
        } else {
            val absolute = resolveUrl(baseUrl, rawLine.trim())
            if (absolute.startsWith("http://", true) || absolute.startsWith("https://", true)) {
                out.append(proxify(absolute))
            } else {
                out.append(rawLine)
            }
            out.append('\n')
        }
    }
    return out.toString()
}

private fun readHead(input: InputStream): String? {
    val buf = ByteArrayOutputStream()
    var matched = 0
    while (buf.size() < 32 * 1024) {
        val b = input.read()
        if (b < 0) return null
        buf.write(b)
        matched = when {
            (matched == 0 || matched == 2) && b == '\r'.code -> matched + 1
            (matched == 1 || matched == 3) && b == '\n'.code -> matched + 1
            else -> if (b == '\r'.code) 1 else 0
        }
        if (matched == 4) return buf.toString("UTF-8")
    }
    return null
}
