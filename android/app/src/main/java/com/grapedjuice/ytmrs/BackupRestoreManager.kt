package com.grapedjuice.ytmrs

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import uniffi.ytm_android_bindings.AudioPreferenceValue

data class AppBackupPayload(
    val settings: AppSettings,
    val cdDeck: List<HomeCdPlaylist>,
    val history: List<HistoryPlayEvent>,
)

/**
 * Exports and imports local app settings, Home 3D CD deck, and listening history as JSON.
 * Never reads, includes, or overwrites Google cookies, SAPISID, or auth tokens.
 */
object BackupRestoreManager {
    private const val SCHEMA_VERSION = 1

    fun serializeToJson(
        settings: AppSettings,
        cdDeck: List<HomeCdPlaylist>,
        history: List<HistoryPlayEvent>,
        exportedAtMs: Long = System.currentTimeMillis(),
    ): String {
        val settingsObj = JSONObject().apply {
            put("privateMode", settings.privateMode)
            put("externalLyrics", settings.externalLyrics)
            put("audioPreference", settings.audioPreference.name)
            put("includeVideos", settings.includeVideos)
            put("soundCheckEnabled", settings.soundCheckEnabled)
            put("skipSilenceEnabled", settings.skipSilenceEnabled)
            put("playbackSpeed", settings.playbackSpeed.toDouble())
            put("lyricsBlurEnabled", settings.lyricsBlurEnabled)
            put("karaokeWordSyncEnabled", settings.karaokeWordSyncEnabled)
            put("lyricsTranslationEnabled", settings.lyricsTranslationEnabled)
            put("lyricsRomanizationEnabled", settings.lyricsRomanizationEnabled)
            put("lyricsSize", settings.lyricsSize.name)
            put("ambilightEnabled", settings.ambilightEnabled)
            put("ambilightIntensity", settings.ambilightIntensity.name)
            put("amoledBlack", settings.amoledBlack)
            put("themeMode", settings.themeMode.name)
            put("dynamicColorEnabled", settings.dynamicColorEnabled)
            put("homeRecommendationsFeed", settings.homeRecommendationsFeed)
            put("restoreLastTrackOnLaunch", settings.restoreLastTrackOnLaunch)
            put("downloadFormat", settings.downloadFormat.name)
            put("downloadWifiOnly", settings.downloadWifiOnly)
        }

        val deckArr = JSONArray()
        for (cd in cdDeck) {
            deckArr.put(
                JSONObject().apply {
                    put("id", cd.id)
                    put("title", cd.title)
                    put("subtitle", cd.subtitle)
                    cd.thumbnailUrl?.let { put("thumbnailUrl", it) }
                    put("isAlbum", cd.isAlbum)
                }
            )
        }

        val historyArr = JSONArray()
        for (ev in history) {
            historyArr.put(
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

        return JSONObject().apply {
            put("version", SCHEMA_VERSION)
            put("exportedAtMs", exportedAtMs)
            put("settings", settingsObj)
            put("cdDeck", deckArr)
            put("history", historyArr)
        }.toString(2)
    }

    fun deserializeFromJson(rawJson: String, currentSettings: AppSettings = AppSettings()): AppBackupPayload {
        val root = JSONObject(rawJson)
        val sObj = root.optJSONObject("settings")
        val settings = if (sObj == null) {
            currentSettings
        } else {
            val audioPref = AudioPreferenceValue.entries.firstOrNull {
                it.name == sObj.optString("audioPreference")
            } ?: currentSettings.audioPreference
            val lyricsSize = LyricsSizeOption.entries.firstOrNull {
                it.name == sObj.optString("lyricsSize")
            } ?: currentSettings.lyricsSize
            val ambilightIntensity = AmbilightIntensity.entries.firstOrNull {
                it.name == sObj.optString("ambilightIntensity")
            } ?: currentSettings.ambilightIntensity
            val dlFormat = DownloadAudioFormat.entries.firstOrNull {
                it.name == sObj.optString("downloadFormat")
            } ?: currentSettings.downloadFormat
            val themeMode = AppThemeMode.entries.firstOrNull {
                it.name == sObj.optString("themeMode")
            } ?: currentSettings.themeMode

            currentSettings.copy(
                privateMode = sObj.optBoolean("privateMode", currentSettings.privateMode),
                externalLyrics = sObj.optBoolean("externalLyrics", currentSettings.externalLyrics),
                audioPreference = audioPref,
                includeVideos = sObj.optBoolean("includeVideos", currentSettings.includeVideos),
                soundCheckEnabled = sObj.optBoolean("soundCheckEnabled", currentSettings.soundCheckEnabled),
                skipSilenceEnabled = sObj.optBoolean("skipSilenceEnabled", currentSettings.skipSilenceEnabled),
                playbackSpeed = sObj.optDouble("playbackSpeed", currentSettings.playbackSpeed.toDouble())
                    .toFloat().coerceIn(0.5f, 2.0f),
                lyricsBlurEnabled = sObj.optBoolean("lyricsBlurEnabled", currentSettings.lyricsBlurEnabled),
                karaokeWordSyncEnabled = sObj.optBoolean("karaokeWordSyncEnabled", currentSettings.karaokeWordSyncEnabled),
                lyricsTranslationEnabled = sObj.optBoolean("lyricsTranslationEnabled", currentSettings.lyricsTranslationEnabled),
                lyricsRomanizationEnabled = sObj.optBoolean("lyricsRomanizationEnabled", currentSettings.lyricsRomanizationEnabled),
                lyricsSize = lyricsSize,
                ambilightEnabled = sObj.optBoolean("ambilightEnabled", currentSettings.ambilightEnabled),
                ambilightIntensity = ambilightIntensity,
                amoledBlack = sObj.optBoolean("amoledBlack", currentSettings.amoledBlack),
                themeMode = themeMode,
                dynamicColorEnabled = sObj.optBoolean("dynamicColorEnabled", currentSettings.dynamicColorEnabled),
                homeRecommendationsFeed = sObj.optBoolean("homeRecommendationsFeed", currentSettings.homeRecommendationsFeed),
                restoreLastTrackOnLaunch = sObj.optBoolean("restoreLastTrackOnLaunch", currentSettings.restoreLastTrackOnLaunch),
                downloadFormat = dlFormat,
                downloadWifiOnly = sObj.optBoolean("downloadWifiOnly", currentSettings.downloadWifiOnly),
            )
        }

        val deckArr = root.optJSONArray("cdDeck") ?: JSONArray()
        val cdDeck = buildList(deckArr.length()) {
            for (i in 0 until deckArr.length()) {
                val o = deckArr.optJSONObject(i) ?: continue
                val id = o.optString("id").takeIf { it.isNotBlank() } ?: continue
                val title = o.optString("title").takeIf { it.isNotBlank() } ?: continue
                add(
                    HomeCdPlaylist(
                        id = id,
                        title = title,
                        subtitle = o.optString("subtitle"),
                        thumbnailUrl = o.optString("thumbnailUrl").takeIf { it.isNotBlank() },
                        isAlbum = o.optBoolean("isAlbum", false),
                    )
                )
            }
        }

        val historyArr = root.optJSONArray("history") ?: JSONArray()
        val history = buildList(historyArr.length()) {
            for (i in 0 until historyArr.length()) {
                val o = historyArr.optJSONObject(i) ?: continue
                val id = o.optString("id").takeIf { it.isNotBlank() } ?: continue
                val title = o.optString("title").takeIf { it.isNotBlank() } ?: continue
                add(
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

        return AppBackupPayload(settings = settings, cdDeck = cdDeck, history = history)
    }

    suspend fun writeToUri(
        context: Context,
        uri: Uri,
        settings: AppSettings,
        cdDeck: List<HomeCdPlaylist>,
    ) = withContext(Dispatchers.IO) {
        ListeningHistoryStore.ensureLoaded(context)
        val json = serializeToJson(
            settings = settings,
            cdDeck = cdDeck,
            history = ListeningHistoryStore.events.value,
        )
        context.contentResolver.openOutputStream(uri)?.use { out ->
            out.write(json.toByteArray(Charsets.UTF_8))
        } ?: error("Could not open destination file")
    }

    suspend fun readFromUri(
        context: Context,
        uri: Uri,
        currentSettings: AppSettings,
    ): AppBackupPayload = withContext(Dispatchers.IO) {
        val raw = context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use {
            it.readText()
        } ?: error("Could not read backup file")
        deserializeFromJson(raw, currentSettings)
    }
}
