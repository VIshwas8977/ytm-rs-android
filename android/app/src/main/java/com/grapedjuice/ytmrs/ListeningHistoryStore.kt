package com.grapedjuice.ytmrs

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import uniffi.ytm_android_bindings.TrackItem
import java.io.File
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

data class HistoryPlayEvent(
    val trackId: String,
    val title: String,
    val artists: String,
    val artistId: String?,
    val album: String?,
    val albumId: String?,
    val durationSecs: Long?,
    val thumbnailUrl: String?,
    val playedAtMs: Long,
) {
    fun toTrackItem(): TrackItem = TrackItem(
        id = trackId,
        title = title,
        artists = artists,
        artistId = artistId,
        album = album,
        albumId = albumId,
        durationSecs = durationSecs?.toUInt(),
        plays = null,
        thumbnailUrl = thumbnailUrl,
        isExplicit = false,
        isVideo = false,
    )
}

data class TopSongStat(
    val track: TrackItem,
    val playCount: Int,
    val lastPlayedMs: Long,
)

data class TopArtistStat(
    val artistName: String,
    val artistId: String?,
    val thumbnailUrl: String?,
    val playCount: Int,
    val uniqueSongs: Int,
)

data class MonthlyRecap(
    val yearMonth: String, // e.g. "2026-12"
    val label: String,     // e.g. "December 2026"
    val totalPlays: Int,
    val totalMinutes: Long,
    val uniqueTracks: Int,
    val uniqueArtists: Int,
    val topSong: TopSongStat?,
    val topArtist: TopArtistStat?,
)

object HistoryAggregator {
    private val MONTH_LABEL_FMT = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.getDefault())

    fun recentlyPlayed(events: List<HistoryPlayEvent>, limit: Int = 50): List<HistoryPlayEvent> {
        if (events.isEmpty()) return emptyList()
        val seen = HashSet<String>()
        val out = ArrayList<HistoryPlayEvent>(minOf(limit, events.size))
        for (ev in events.asReversed()) {
            if (seen.add(ev.trackId)) {
                out.add(ev)
                if (out.size >= limit) break
            }
        }
        return out
    }

    fun topSongs(events: List<HistoryPlayEvent>, limit: Int = 20): List<TopSongStat> {
        if (events.isEmpty()) return emptyList()
        return events.groupBy { it.trackId }
            .values
            .map { group ->
                val latest = group.maxBy { it.playedAtMs }
                TopSongStat(
                    track = latest.toTrackItem(),
                    playCount = group.size,
                    lastPlayedMs = latest.playedAtMs,
                )
            }
            .sortedWith(
                compareByDescending<TopSongStat> { it.playCount }
                    .thenByDescending { it.lastPlayedMs }
            )
            .take(limit)
    }

    fun topArtists(events: List<HistoryPlayEvent>, limit: Int = 20): List<TopArtistStat> {
        if (events.isEmpty()) return emptyList()
        return events
            .filter { it.artists.isNotBlank() }
            .groupBy { it.artists.trim().lowercase() }
            .values
            .map { group ->
                val latest = group.maxBy { it.playedAtMs }
                TopArtistStat(
                    artistName = latest.artists.trim(),
                    artistId = group.firstNotNullOfOrNull { it.artistId },
                    thumbnailUrl = latest.thumbnailUrl,
                    playCount = group.size,
                    uniqueSongs = group.map { it.trackId }.toSet().size,
                )
            }
            .sortedByDescending { it.playCount }
            .take(limit)
    }

    fun availableMonths(
        events: List<HistoryPlayEvent>,
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): List<YearMonth> {
        return events
            .map { Instant.ofEpochMilli(it.playedAtMs).atZone(zoneId).toLocalDate() }
            .map { YearMonth.of(it.year, it.month) }
            .distinct()
            .sortedDescending()
    }

    fun monthlyRecap(
        events: List<HistoryPlayEvent>,
        targetMonth: YearMonth,
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): MonthlyRecap {
        val monthEvents = events.filter { ev ->
            val d = Instant.ofEpochMilli(ev.playedAtMs).atZone(zoneId).toLocalDate()
            d.year == targetMonth.year && d.monthValue == targetMonth.monthValue
        }
        val totalSeconds = monthEvents.sumOf { (it.durationSecs ?: 180L).coerceIn(30L, 1800L) }
        return MonthlyRecap(
            yearMonth = targetMonth.toString(),
            label = targetMonth.atDay(1).format(MONTH_LABEL_FMT),
            totalPlays = monthEvents.size,
            totalMinutes = totalSeconds / 60L,
            uniqueTracks = monthEvents.map { it.trackId }.toSet().size,
            uniqueArtists = monthEvents.map { it.artists.trim().lowercase() }.filter { it.isNotBlank() }.toSet().size,
            topSong = topSongs(monthEvents, limit = 1).firstOrNull(),
            topArtist = topArtists(monthEvents, limit = 1).firstOrNull(),
        )
    }
}

object ListeningHistoryStore {
    private const val FILE_NAME = "listening_history.json"
    private const val MAX_EVENTS = 2000
    private const val DEDUPE_WINDOW_MS = 15_000L

    private val lock = Any()
    private var loaded = false
    private val eventsList = ArrayList<HistoryPlayEvent>()

    private val _events = MutableStateFlow<List<HistoryPlayEvent>>(emptyList())
    val events: StateFlow<List<HistoryPlayEvent>> = _events.asStateFlow()

    fun ensureLoaded(context: Context) {
        synchronized(lock) {
            if (loaded) return
            loaded = true
            val file = File(context.applicationContext.filesDir, FILE_NAME)
            if (file.isFile) {
                runCatching {
                    val arr = JSONArray(file.readText())
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val id = o.optString("id").takeIf { it.isNotBlank() } ?: continue
                        val title = o.optString("title").takeIf { it.isNotBlank() } ?: continue
                        eventsList.add(
                            HistoryPlayEvent(
                                trackId = id,
                                title = title,
                                artists = o.optString("artists"),
                                artistId = o.optString("artistId").takeIf { it.isNotBlank() },
                                album = o.optString("album").takeIf { it.isNotBlank() },
                                albumId = o.optString("albumId").takeIf { it.isNotBlank() },
                                durationSecs = if (o.has("durationSecs")) o.optLong("durationSecs") else null,
                                thumbnailUrl = o.optString("thumbnailUrl").takeIf { it.isNotBlank() },
                                playedAtMs = o.optLong("playedAtMs", 0L),
                            )
                        )
                    }
                }
            }
            _events.value = eventsList.toList()
        }
    }

    fun recordPlay(context: Context, track: TrackItem, nowMs: Long = System.currentTimeMillis()) {
        if (track.id.isBlank() || track.title.isBlank()) return
        ensureLoaded(context)
        val snapshot: List<HistoryPlayEvent>
        synchronized(lock) {
            val last = eventsList.lastOrNull()
            if (last != null && last.trackId == track.id && (nowMs - last.playedAtMs) < DEDUPE_WINDOW_MS) {
                return
            }
            eventsList.add(
                HistoryPlayEvent(
                    trackId = track.id,
                    title = track.title,
                    artists = track.artists,
                    artistId = track.artistId,
                    album = track.album,
                    albumId = track.albumId,
                    durationSecs = track.durationSecs?.toLong(),
                    thumbnailUrl = track.thumbnailUrl,
                    playedAtMs = nowMs,
                )
            )
            if (eventsList.size > MAX_EVENTS) {
                val trim = eventsList.size - MAX_EVENTS
                repeat(trim) { eventsList.removeAt(0) }
            }
            snapshot = eventsList.toList()
            _events.value = snapshot
            persistLocked(context, snapshot)
        }
    }

    fun clearHistory(context: Context) {
        synchronized(lock) {
            eventsList.clear()
            loaded = true
            _events.value = emptyList()
            runCatching { File(context.applicationContext.filesDir, FILE_NAME).delete() }
        }
    }

    fun replaceAll(context: Context, restored: List<HistoryPlayEvent>) {
        synchronized(lock) {
            eventsList.clear()
            eventsList.addAll(restored.takeLast(MAX_EVENTS))
            loaded = true
            val snapshot = eventsList.toList()
            _events.value = snapshot
            persistLocked(context, snapshot)
        }
    }

    private fun persistLocked(context: Context, list: List<HistoryPlayEvent>) {
        runCatching {
            val arr = JSONArray()
            for (ev in list) {
                arr.put(
                    JSONObject().apply {
                        put("id", ev.trackId)
                        put("title", ev.title)
                        put("artists", ev.artists)
                        ev.artistId?.let { put("artistId", it) }
                        ev.album?.let { put("album", it) }
                        ev.albumId?.let { put("albumId", it) }
                        ev.durationSecs?.let { put("durationSecs", it) }
                        ev.thumbnailUrl?.let { put("thumbnailUrl", it) }
                        put("playedAtMs", ev.playedAtMs)
                    }
                )
            }
            File(context.applicationContext.filesDir, FILE_NAME).writeText(arr.toString())
        }
    }
}
