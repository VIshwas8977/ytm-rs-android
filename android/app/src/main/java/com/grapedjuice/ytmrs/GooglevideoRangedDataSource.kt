package com.grapedjuice.ytmrs

import android.net.Uri
import android.util.LruCache
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.okhttp.OkHttpDataSource
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.min

/**
 * Splits YouTube `googlevideo.com/videoplayback` streams into ranged `&range=a-b` chunks
 * (a fast 128 KB initial block for low latency + 512 KB lookahead blocks prefetched concurrently)
 * with automatic `secondHost` edge-cluster failover to avoid single-stream throttling.
 * Non-googlevideo or HLS URLs fall back straight to OkHttpDataSource.
 */
@OptIn(UnstableApi::class)
internal class GooglevideoRangedDataSource(
    private val okHttpClient: OkHttpClient,
    private val fallbackFactory: OkHttpDataSource.Factory,
) : BaseDataSource(/* isNetwork = */ true) {

    private var activeFallback: DataSource? = null
    private var currentDataSpec: DataSpec? = null
    private var currentUrl: String = ""
    private var baseCacheKey: String = ""
    private var headers: Map<String, String> = emptyMap()
    private var totalLength: Long = C.LENGTH_UNSET.toLong()
    private var readPosition: Long = 0L
    private var bytesRemaining: Long = 0L
    private var openedChunkMode: Boolean = false

    class Factory(
        private val okHttpClient: OkHttpClient,
    ) : DataSource.Factory {
        private val fallbackFactory = OkHttpDataSource.Factory(okHttpClient)

        override fun createDataSource(): DataSource {
            return GooglevideoRangedDataSource(okHttpClient, fallbackFactory)
        }
    }

    override fun open(dataSpec: DataSpec): Long {
        val uri = dataSpec.uri
        val host = uri.host.orEmpty()
        val path = uri.path.orEmpty()
        val clen = uri.getQueryParameter("clen")?.toLongOrNull() ?: C.LENGTH_UNSET.toLong()
        val useRanged = host.endsWith(".googlevideo.com") &&
            path.contains("videoplayback") &&
            clen > 0L &&
            uri.getQueryParameter("range") == null &&
            !path.contains("hls", ignoreCase = true)

        if (!useRanged) {
            val fb = fallbackFactory.createDataSource()
            activeFallback = fb
            return fb.open(dataSpec)
        }

        currentDataSpec = dataSpec
        transferInitializing(dataSpec)
        currentUrl = uri.toString()
        baseCacheKey = buildCacheKey(uri)
        headers = mergeHeaders(dataSpec.httpRequestHeaders)
        totalLength = clen

        if (dataSpec.position >= totalLength) {
            openedChunkMode = true
            bytesRemaining = 0L
            readPosition = dataSpec.position
            transferStarted(dataSpec)
            return 0L
        }

        readPosition = dataSpec.position
        val availableFromPos = totalLength - readPosition
        bytesRemaining = if (dataSpec.length != C.LENGTH_UNSET.toLong()) {
            min(dataSpec.length, availableFromPos)
        } else {
            availableFromPos
        }

        // Kick off chunk at readPosition plus immediate lookahead before first read returns.
        val startIdx = blockIndexFor(readPosition)
        prefetchRange(startIdx, totalLength, LOOKAHEAD_BLOCKS)

        openedChunkMode = true
        transferStarted(dataSpec)
        return bytesRemaining
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        activeFallback?.let { return it.read(buffer, offset, length) }
        if (length == 0) return 0
        if (bytesRemaining == 0L) return C.RESULT_END_OF_INPUT

        val blockIdx = blockIndexFor(readPosition)
        prefetchRange(blockIdx + 1, totalLength, LOOKAHEAD_BLOCKS)

        val blockData = fetchBlockBlocking(blockIdx)
        val blockStartPos = blockStart(blockIdx)
        val offsetInBlock = (readPosition - blockStartPos).toInt()
        if (offsetInBlock < 0 || offsetInBlock >= blockData.size) {
            return C.RESULT_END_OF_INPUT
        }

        val availInBlock = blockData.size - offsetInBlock
        val toRead = min(min(length, availInBlock), bytesRemaining.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
        if (toRead <= 0) return C.RESULT_END_OF_INPUT

        System.arraycopy(blockData, offsetInBlock, buffer, offset, toRead)
        readPosition += toRead
        bytesRemaining -= toRead
        bytesTransferred(toRead)
        return toRead
    }

    override fun getUri(): Uri? {
        return activeFallback?.uri ?: currentDataSpec?.uri
    }

    override fun getResponseHeaders(): Map<String, List<String>> {
        return activeFallback?.responseHeaders ?: emptyMap()
    }

    override fun close() {
        activeFallback?.let { fb ->
            try {
                fb.close()
            } finally {
                activeFallback = null
            }
            return
        }
        currentDataSpec = null
        if (openedChunkMode) {
            openedChunkMode = false
            transferEnded()
        }
    }

    private fun mergeHeaders(specHeaders: Map<String, String>): Map<String, String> {
        val out = LinkedHashMap<String, String>(specHeaders)
        StreamHeaderRegistry.get(currentUrl)?.let { reg ->
            if (reg.userAgent.isNotBlank() && !out.containsKey("User-Agent")) {
                out["User-Agent"] = reg.userAgent
            }
            for ((k, v) in reg.headers) {
                out.putIfAbsent(k, v)
            }
        }
        return out
    }

    private fun prefetchRange(fromIdx: Int, total: Long, count: Int) {
        for (i in fromIdx until (fromIdx + count)) {
            val start = blockStart(i)
            if (start >= total) break
            getOrStartBlockFuture(i, total)
        }
    }

    private fun fetchBlockBlocking(blockIdx: Int): ByteArray {
        val future = getOrStartBlockFuture(blockIdx, totalLength)
        return try {
            future.get(30, TimeUnit.SECONDS)
        } catch (t: Throwable) {
            val cause = (t as? java.util.concurrent.ExecutionException)?.cause ?: t
            if (cause is IOException) throw cause
            throw IOException("Failed loading audio chunk $blockIdx: ${cause.message}", cause)
        }
    }

    private fun getOrStartBlockFuture(blockIdx: Int, total: Long): CompletableFuture<ByteArray> {
        val key = "$baseCacheKey#$blockIdx"
        ChunkCache.get(key)?.let { cached ->
            return CompletableFuture.completedFuture(cached)
        }
        inFlight[key]?.let { existing ->
            return existing
        }

        val created = CompletableFuture<ByteArray>()
        val race = inFlight.putIfAbsent(key, created)
        if (race != null) return race

        val urlSnapshot = currentUrl
        val headersSnapshot = headers
        val start = blockStart(blockIdx)
        val end = blockEndInclusive(blockIdx, total)

        executor.execute {
            try {
                val bytes = downloadRangeWithFallback(urlSnapshot, headersSnapshot, start, end)
                ChunkCache.put(key, bytes)
                created.complete(bytes)
            } catch (t: Throwable) {
                created.completeExceptionally(t)
            } finally {
                inFlight.remove(key, created)
            }
        }
        return created
    }

    private class HttpRefusedException(val statusCode: Int) : IOException("HTTP $statusCode")

    private fun downloadRangeWithFallback(
        url: String,
        reqHeaders: Map<String, String>,
        start: Long,
        end: Long,
    ): ByteArray {
        val expected = (end - start + 1L).toInt()
        val urlsToTry = buildList {
            add(url)
            secondHostUrl(url)?.let { add(it) }
        }
        var lastErr: Throwable? = null
        var sawRefused = false
        for (candidate in urlsToTry) {
            val host = runCatching { Uri.parse(candidate).host.orEmpty() }.getOrDefault("googlevideo")
            // Try &range= query param first (fastest on googlevideo), then Range: header fallback.
            val modes = if (sawRefused) listOf(true) else listOf(true, false)
            for (useRangeParam in modes) {
                try {
                    val reqUrl = if (useRangeParam) "$candidate&range=$start-$end" else candidate
                    val builder = Request.Builder().url(reqUrl)
                    for ((k, v) in reqHeaders) {
                        if (!k.equals("Range", ignoreCase = true)) {
                            builder.header(k, v)
                        }
                    }
                    if (!useRangeParam) {
                        builder.header("Range", "bytes=$start-$end")
                    }
                    okHttpClient.newCall(builder.build()).execute().use { resp ->
                        if (resp.code == 403 || resp.code == 410) {
                            sawRefused = true
                            android.util.Log.w("ytm-rs", "Chunk $start-$end refused (HTTP ${resp.code}) from $host")
                            throw HttpRefusedException(resp.code)
                        }
                        if (!resp.isSuccessful) {
                            android.util.Log.w("ytm-rs", "Chunk $start-$end HTTP ${resp.code} from $host (param=$useRangeParam)")
                            throw IOException("HTTP ${resp.code}")
                        }
                        if (!useRangeParam && resp.code != 206) {
                            throw IOException("Server ignored Range header (HTTP ${resp.code})")
                        }
                        val bytes = resp.body?.bytes() ?: throw IOException("Empty chunk body")
                        if (bytes.size != expected) {
                            android.util.Log.w("ytm-rs", "Short chunk $start-$end: ${bytes.size}/$expected bytes from $host")
                            throw IOException("Short chunk: ${bytes.size}/$expected bytes")
                        }
                        return bytes
                    }
                } catch (t: Throwable) {
                    lastErr = t
                    if (t !is HttpRefusedException) {
                        Thread.sleep(100)
                    }
                }
            }
        }
        throw (lastErr as? IOException) ?: IOException(lastErr?.message ?: "Chunk request failed", lastErr)
    }

    companion object {
        private const val FIRST_BLOCK = 128 * 1024L
        private const val NEXT_BLOCK = 512 * 1024L
        private const val LOOKAHEAD_BLOCKS = 2

        private val executor: ExecutorService = Executors.newFixedThreadPool(6)
        private val inFlight = ConcurrentHashMap<String, CompletableFuture<ByteArray>>()

        // 24 MB in-memory LRU block cache for instant seeks & pre-warmed next-track starts.
        private object ChunkCache : LruCache<String, ByteArray>(24 * 1024 * 1024) {
            override fun sizeOf(key: String, value: ByteArray): Int = value.size
        }

        private fun blockStart(idx: Int): Long {
            return if (idx == 0) 0L else FIRST_BLOCK + (idx - 1).toLong() * NEXT_BLOCK
        }

        private fun blockIndexFor(pos: Long): Int {
            return if (pos < FIRST_BLOCK) 0 else 1 + ((pos - FIRST_BLOCK) / NEXT_BLOCK).toInt()
        }

        private fun blockEndInclusive(idx: Int, totalLength: Long): Long {
            return (blockStart(idx + 1) - 1L).coerceAtMost(totalLength - 1L)
        }

        private fun buildCacheKey(uri: Uri): String {
            val id = uri.getQueryParameter("id")
            val itag = uri.getQueryParameter("itag")
            val lmt = uri.getQueryParameter("lmt")
            return if (!id.isNullOrBlank() && !itag.isNullOrBlank()) {
                "gv:$id:$itag:${lmt.orEmpty()}"
            } else {
                "url:${uri.toString().hashCode()}"
            }
        }

        private fun secondHostUrl(rawUrl: String): String? {
            val uri = runCatching { Uri.parse(rawUrl) }.getOrNull() ?: return null
            val host = uri.host ?: return null
            if (!host.endsWith(".googlevideo.com")) return null
            val mn = uri.getQueryParameter("mn")?.replace("%2C", ",")?.replace("%2c", ",") ?: return null
            val cluster = mn.split(',').getOrNull(1) ?: return null
            val fvip = uri.getQueryParameter("fvip") ?: return null
            if (!cluster.startsWith("sn-")) return null
            val nextHost = "rr$fvip---$cluster.googlevideo.com"
            if (nextHost == host) return null
            return rawUrl.replaceFirst("//$host", "//$nextHost")
        }

        fun evictTrack(rawUrl: String) {
            val uri = runCatching { Uri.parse(rawUrl) }.getOrNull() ?: return
            val prefix = "${buildCacheKey(uri)}#"
            val snapshot = ChunkCache.snapshot()
            snapshot.keys.filter { it.startsWith(prefix) }.forEach { ChunkCache.remove(it) }
        }

        fun warmFirstBlockAsync(
            okHttpClient: OkHttpClient,
            url: String,
            userAgent: String,
            headers: Map<String, String>,
            totalLength: Long?,
        ) {
            val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return
            val host = uri.host.orEmpty()
            val path = uri.path.orEmpty()
            val clen = totalLength ?: uri.getQueryParameter("clen")?.toLongOrNull() ?: return
            if (!host.endsWith(".googlevideo.com") || !path.contains("videoplayback") || clen <= 0L) return

            val key = "${buildCacheKey(uri)}#0"
            if (ChunkCache.get(key) != null || inFlight.containsKey(key)) return

            val end = blockEndInclusive(0, clen)
            val future = CompletableFuture<ByteArray>()
            if (inFlight.putIfAbsent(key, future) != null) return

            val merged = LinkedHashMap<String, String>(headers)
            if (userAgent.isNotBlank() && !merged.containsKey("User-Agent")) {
                merged["User-Agent"] = userAgent
            }

            executor.execute {
                try {
                    val rangedUrl = "$url&range=0-$end"
                    val builder = Request.Builder().url(rangedUrl)
                    for ((k, v) in merged) {
                        if (!k.equals("Range", ignoreCase = true)) {
                            builder.header(k, v)
                        }
                    }
                    okHttpClient.newCall(builder.build()).execute().use { resp ->
                        if (resp.isSuccessful) {
                            val bytes = resp.body?.bytes()
                            if (bytes != null && bytes.isNotEmpty()) {
                                ChunkCache.put(key, bytes)
                                future.complete(bytes)
                                return@execute
                            }
                        }
                        future.completeExceptionally(IOException("Prefetch failed (${resp.code})"))
                    }
                } catch (t: Throwable) {
                    future.completeExceptionally(t)
                } finally {
                    inFlight.remove(key, future)
                }
            }
        }
    }
}
