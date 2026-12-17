package com.grapedjuice.ytmrs

import android.content.Context
import uniffi.ytm_android_bindings.ResolvedStreamInfo
import uniffi.ytm_android_bindings.YtmBridge
import java.io.File

/**
 * Single process-wide YtmBridge shared between MainViewModel and PlaybackService so
 * cookie sessions, RotateCookies keep-alive, and lazy stream resolution stay in sync.
 */
internal object AppBridge {
    @Volatile
    private var instance: YtmBridge? = null
    private val lock = Any()

    fun get(context: Context): YtmBridge {
        instance?.let { return it }
        synchronized(lock) {
            instance?.let { return it }
            val dataDir = File(context.applicationContext.filesDir, "ytm-rs").apply { mkdirs() }
            return YtmBridge(dataDir.absolutePath).also { created ->
                instance = created
            }
        }
    }
}

internal data class CachedResolvedStream(
    val info: ResolvedStreamInfo,
    val cachedAtMs: Long,
)

/**
 * Short-lived cache of resolved stream URLs keyed by videoId so queued ExoPlayer
 * DataSource opens and seeks reuse the active URL without hammering YouTube Music.
 */
internal object ResolvedStreamCache {
    private const val MAX_ENTRIES = 64
    private const val DEFAULT_TTL_MS = 2 * 60 * 60 * 1000L
    private const val EXPIRY_MARGIN_SECS = 60L

    private val lock = Any()
    private val map = object : LinkedHashMap<String, CachedResolvedStream>(MAX_ENTRIES, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CachedResolvedStream>?): Boolean {
            return size > MAX_ENTRIES
        }
    }

    fun getValid(videoId: String): ResolvedStreamInfo? {
        val nowMs = System.currentTimeMillis()
        val nowSecs = nowMs / 1000L
        synchronized(lock) {
            val entry = map[videoId] ?: return null
            val expirySecs = entry.info.expirySecs?.toLong()
            val expiredByParam = expirySecs != null && nowSecs + EXPIRY_MARGIN_SECS >= expirySecs
            val expiredByAge = nowMs - entry.cachedAtMs > DEFAULT_TTL_MS
            if (expiredByParam || expiredByAge) {
                map.remove(videoId)
                return null
            }
            return entry.info
        }
    }

    fun put(videoId: String, info: ResolvedStreamInfo) {
        synchronized(lock) {
            map[videoId] = CachedResolvedStream(info = info, cachedAtMs = System.currentTimeMillis())
        }
    }

    fun invalidate(videoId: String) {
        synchronized(lock) {
            map.remove(videoId)
        }
    }

    fun clear() {
        synchronized(lock) {
            map.clear()
        }
    }
}
