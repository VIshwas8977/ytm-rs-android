package com.grapedjuice.ytmrs.cast

import android.content.Context
import android.net.Uri
import android.util.Log
import com.grapedjuice.ytmrs.AppBridge
import com.grapedjuice.ytmrs.DownloadsStore
import com.grapedjuice.ytmrs.ResolvedStreamCache
import com.grapedjuice.ytmrs.StreamFileCache
import com.grapedjuice.ytmrs.StreamHeaderRegistry
import com.grapedjuice.ytmrs.YtmApplication
import okhttp3.Request
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.UUID
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Lightweight embedded HTTP/1.1 server bound on the phone's local LAN IP so Chromecast and
 * DLNA/UPnP TVs can stream YouTube Music tracks reliably with full byte-range seeking support.
 *
 * Serving through the phone avoids TV-side 403 errors from IP-bound / header-sensitive
 * googlevideo.com URLs and works seamlessly for offline downloaded tracks.
 */
internal class LocalCastMediaServer(private val context: Context) {
    private val running = AtomicBoolean(false)
    private var serverSocket: ServerSocket? = null
    private var acceptExecutor: ExecutorService? = null
    private var clientExecutor: ExecutorService? = null
    private val sessionToken: String = UUID.randomUUID().toString().replace("-", "").take(16)

    @Volatile
    var port: Int = -1
        private set

    fun start(): Int {
        if (running.get() && port > 0) return port
        synchronized(this) {
            if (running.get() && port > 0) return port
            val ss = ServerSocket(0, 16, InetAddress.getByName("0.0.0.0"))
            serverSocket = ss
            port = ss.localPort
            running.set(true)
            acceptExecutor = Executors.newSingleThreadExecutor { r ->
                Thread(r, "ytmrs-cast-http-accept").apply { isDaemon = true }
            }
            clientExecutor = Executors.newCachedThreadPool { r ->
                Thread(r, "ytmrs-cast-http-client").apply { isDaemon = true }
            }
            acceptExecutor?.execute { acceptLoop(ss) }
            Log.i(TAG, "LocalCastMediaServer started on port $port")
            return port
        }
    }

    fun stop() {
        if (!running.getAndSet(false)) return
        synchronized(this) {
            runCatching { serverSocket?.close() }
            serverSocket = null
            port = -1
            acceptExecutor?.shutdownNow()
            clientExecutor?.shutdownNow()
            acceptExecutor = null
            clientExecutor = null
            Log.i(TAG, "LocalCastMediaServer stopped")
        }
    }

    fun buildTrackUrl(videoId: String): String? {
        val lanIp = CastNetworkUtils.getLocalLanIpv4(context) ?: return null
        val p = start()
        if (p <= 0) return null
        val encoded = URLEncoder.encode(videoId, StandardCharsets.UTF_8.name())
        return "http://$lanIp:$p/stream/$sessionToken/$encoded"
    }

    /**
     * Pre-resolves / fetches the audio file and returns its detected MIME type so Chromecast
     * and DLNA receivers get an accurate Content-Type upfront.
     */
    fun resolveMimeType(videoId: String): String {
        val localFile = findLocalFile(videoId)
        if (localFile != null) return detectMimeType(localFile)
        val cached = runCatching { StreamFileCache.downloadOrGet(context, videoId) }.getOrNull()
        if (cached != null && cached.isFile && cached.length() > 0L) {
            return detectMimeType(cached)
        }
        return "audio/mp4"
    }

    private fun acceptLoop(ss: ServerSocket) {
        while (running.get() && !ss.isClosed) {
            try {
                val client = ss.accept()
                client.soTimeout = 30_000
                clientExecutor?.execute { handleClient(client) }
            } catch (_: IOException) {
                if (!running.get()) break
            }
        }
    }

    private fun handleClient(socket: Socket) {
        socket.use { s ->
            val input = BufferedInputStream(s.getInputStream())
            val output = BufferedOutputStream(s.getOutputStream())
            try {
                val requestLine = readAsciiLine(input) ?: return
                val parts = requestLine.split(' ')
                if (parts.size < 2) {
                    writeSimpleResponse(output, 400, "Bad Request", "Invalid request")
                    return
                }
                val method = parts[0].uppercase()
                val rawPath = parts[1].substringBefore('?')

                val headers = HashMap<String, String>()
                while (true) {
                    val line = readAsciiLine(input) ?: break
                    if (line.isEmpty()) break
                    val colon = line.indexOf(':')
                    if (colon > 0) {
                        headers[line.substring(0, colon).trim().lowercase()] =
                            line.substring(colon + 1).trim()
                    }
                }

                if (method != "GET" && method != "HEAD") {
                    writeSimpleResponse(output, 405, "Method Not Allowed", "Only GET/HEAD supported")
                    return
                }

                val prefix = "/stream/$sessionToken/"
                if (!rawPath.startsWith(prefix)) {
                    writeSimpleResponse(output, 404, "Not Found", "Invalid stream path")
                    return
                }
                val videoId = URLDecoder.decode(rawPath.removePrefix(prefix), StandardCharsets.UTF_8.name())
                    .trim()
                if (videoId.isEmpty()) {
                    writeSimpleResponse(output, 400, "Bad Request", "Missing video id")
                    return
                }

                val rangeHeader = headers["range"]
                val isHead = method == "HEAD"

                // 1) Serve offline downloaded file or parallel-cached file (instant, full seekable ranges).
                val file = findLocalFile(videoId)
                    ?: runCatching { StreamFileCache.downloadOrGet(context, videoId) }.getOrNull()

                if (file != null && file.isFile && file.length() > 0L) {
                    serveFile(output, file, rangeHeader, isHead)
                    return
                }

                // 2) Fallback: stream directly through OkHttp with ytm-core headers.
                proxyRemoteStream(output, videoId, rangeHeader, isHead)
            } catch (t: Throwable) {
                Log.w(TAG, "Client stream handler error: ${t.message}")
            } finally {
                runCatching { output.flush() }
            }
        }
    }

    private fun findLocalFile(videoId: String): File? {
        val uri: Uri = DownloadsStore.findPlayableLocalUri(context, videoId) ?: return null
        return if (uri.scheme == "file" && uri.path != null) {
            File(uri.path!!).takeIf { it.isFile && it.length() > 0L }
        } else null
    }

    private fun serveFile(
        output: OutputStream,
        file: File,
        rangeHeader: String?,
        isHead: Boolean,
    ) {
        val total = file.length()
        val mime = detectMimeType(file)
        val range = parseRangeHeader(rangeHeader, total)
        if (range == null && rangeHeader != null) {
            val resp = "HTTP/1.1 416 Range Not Satisfiable\r\n" +
                "Content-Range: bytes */$total\r\n" +
                "Accept-Ranges: bytes\r\n" +
                "Connection: close\r\n\r\n"
            output.write(resp.toByteArray(StandardCharsets.US_ASCII))
            return
        }

        val start = range?.first ?: 0L
        val end = range?.last ?: (total - 1L)
        val length = (end - start + 1L).coerceAtLeast(0L)
        val statusLine = if (range != null) "HTTP/1.1 206 Partial Content" else "HTTP/1.1 200 OK"
        val headers = buildString {
            append(statusLine).append("\r\n")
            append("Content-Type: ").append(mime).append("\r\n")
            append("Accept-Ranges: bytes\r\n")
            append("Content-Length: ").append(length).append("\r\n")
            if (range != null) {
                append("Content-Range: bytes ").append(start).append('-').append(end).append('/').append(total).append("\r\n")
            }
            append("Access-Control-Allow-Origin: *\r\n")
            append("Cache-Control: no-store\r\n")
            append("Connection: close\r\n\r\n")
        }
        output.write(headers.toByteArray(StandardCharsets.US_ASCII))
        output.flush()
        if (isHead || length == 0L) return

        FileInputStream(file).use { fis ->
            if (start > 0L) skipFully(fis, start)
            val buf = ByteArray(64 * 1024)
            var remaining = length
            while (remaining > 0L) {
                val toRead = minOf(buf.size.toLong(), remaining).toInt()
                val read = fis.read(buf, 0, toRead)
                if (read <= 0) break
                output.write(buf, 0, read)
                remaining -= read
            }
        }
    }

    private fun proxyRemoteStream(
        output: OutputStream,
        videoId: String,
        rangeHeader: String?,
        isHead: Boolean,
    ) {
        val info = ResolvedStreamCache.getValid(videoId)
            ?: AppBridge.get(context).resolveStream(videoId).also { resolved ->
                ResolvedStreamCache.put(videoId, resolved)
                StreamHeaderRegistry.put(resolved.url, resolved.userAgent, resolved.headers)
            }
        val reqBuilder = Request.Builder().url(info.url)
        if (info.userAgent.isNotBlank()) {
            reqBuilder.header("User-Agent", info.userAgent)
        }
        info.headers.forEach { (k, v) -> reqBuilder.header(k, v) }
        if (!rangeHeader.isNullOrBlank()) {
            reqBuilder.header("Range", rangeHeader)
        }
        if (isHead) reqBuilder.head()

        YtmApplication.sharedHttpClient.newCall(reqBuilder.build()).execute().use { resp ->
            val code = resp.code
            val statusText = resp.message.ifBlank { if (code == 206) "Partial Content" else "OK" }
            val contentType = resp.header("Content-Type")?.takeIf { it.isNotBlank() } ?: "audio/mp4"
            val contentLength = resp.header("Content-Length")
            val contentRange = resp.header("Content-Range")
            val headers = buildString {
                append("HTTP/1.1 ").append(code).append(' ').append(statusText).append("\r\n")
                append("Content-Type: ").append(contentType).append("\r\n")
                append("Accept-Ranges: bytes\r\n")
                if (!contentLength.isNullOrBlank()) append("Content-Length: ").append(contentLength).append("\r\n")
                if (!contentRange.isNullOrBlank()) append("Content-Range: ").append(contentRange).append("\r\n")
                append("Access-Control-Allow-Origin: *\r\n")
                append("Cache-Control: no-store\r\n")
                append("Connection: close\r\n\r\n")
            }
            output.write(headers.toByteArray(StandardCharsets.US_ASCII))
            output.flush()
            if (isHead) return
            val body = resp.body?.byteStream() ?: return
            body.copyTo(output, bufferSize = 64 * 1024)
        }
    }

    private fun readAsciiLine(input: InputStream): String? {
        val sb = StringBuilder()
        var foundAny = false
        while (true) {
            val b = input.read()
            if (b == -1) return if (foundAny) sb.toString() else null
            foundAny = true
            if (b == '\n'.code) break
            if (b != '\r'.code) sb.append(b.toChar())
            if (sb.length > 8192) break
        }
        return sb.toString()
    }

    private fun writeSimpleResponse(output: OutputStream, code: Int, reason: String, body: String) {
        val bytes = body.toByteArray(StandardCharsets.UTF_8)
        val resp = "HTTP/1.1 $code $reason\r\n" +
            "Content-Type: text/plain; charset=utf-8\r\n" +
            "Content-Length: ${bytes.size}\r\n" +
            "Connection: close\r\n\r\n"
        output.write(resp.toByteArray(StandardCharsets.US_ASCII))
        output.write(bytes)
    }

    companion object {
        private const val TAG = "ytm-rs-cast"

        internal fun parseRangeHeader(header: String?, totalLength: Long): LongRange? {
            if (header.isNullOrBlank() || totalLength <= 0L) return null
            val trimmed = header.trim()
            if (!trimmed.startsWith("bytes=", ignoreCase = true)) return null
            val spec = trimmed.substring(6).substringBefore(',').trim()
            val dash = spec.indexOf('-')
            if (dash < 0) return null
            val startStr = spec.substring(0, dash).trim()
            val endStr = spec.substring(dash + 1).trim()
            return if (startStr.isEmpty()) {
                val suffix = endStr.toLongOrNull() ?: return null
                if (suffix <= 0L) return null
                val start = (totalLength - suffix).coerceAtLeast(0L)
                start..(totalLength - 1L)
            } else {
                val start = startStr.toLongOrNull() ?: return null
                if (start < 0L || start >= totalLength) return null
                val end = if (endStr.isEmpty()) totalLength - 1L
                else (endStr.toLongOrNull() ?: return null).coerceAtMost(totalLength - 1L)
                if (end < start) return null
                start..end
            }
        }

        internal fun detectMimeType(file: File): String {
            return runCatching {
                val header = ByteArray(12)
                val read = FileInputStream(file).use { it.read(header) }
                if (read >= 8 && header[4] == 'f'.code.toByte() && header[5] == 't'.code.toByte() &&
                    header[6] == 'y'.code.toByte() && header[7] == 'p'.code.toByte()
                ) {
                    "audio/mp4"
                } else if (read >= 4 && header[0] == 0x1A.toByte() && header[1] == 0x45.toByte() &&
                    header[2] == 0xDF.toByte() && header[3] == 0xA3.toByte()
                ) {
                    "audio/webm"
                } else if (read >= 4 && header[0] == 'O'.code.toByte() && header[1] == 'g'.code.toByte() &&
                    header[2] == 'g'.code.toByte() && header[3] == 'S'.code.toByte()
                ) {
                    "audio/ogg"
                } else if (read >= 3 && header[0] == 'I'.code.toByte() && header[1] == 'D'.code.toByte() &&
                    header[2] == '3'.code.toByte()
                ) {
                    "audio/mpeg"
                } else if (read >= 2 && (header[0].toInt() and 0xFF) == 0xFF &&
                    (header[1].toInt() and 0xE0) == 0xE0
                ) {
                    "audio/mpeg"
                } else {
                    "audio/mp4"
                }
            }.getOrDefault("audio/mp4")
        }

        private fun skipFully(fis: FileInputStream, count: Long) {
            var remaining = count
            while (remaining > 0L) {
                val skipped = fis.skip(remaining)
                if (skipped <= 0L) {
                    if (fis.read() == -1) break
                    remaining -= 1L
                } else {
                    remaining -= skipped
                }
            }
        }
    }
}
