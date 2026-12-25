package com.grapedjuice.ytmrs

import android.content.Context
import androidx.compose.runtime.Immutable
import uniffi.ytm_android_bindings.AudioPreferenceValue
import uniffi.ytm_android_bindings.ClientSettingsInput
import kotlin.math.pow

enum class DownloadAudioFormat(val key: String, val label: String, val shortLabel: String) {
    FLAC_OR_AAC("flac_or_aac", "FLAC if available, else AAC (.m4a)", "FLAC / AAC"),
    AAC("aac", "AAC (.m4a)", "AAC"),
    OPUS("opus", "Opus (.opus)", "Opus"),
}

enum class AppThemeMode(val label: String) {
    DARK("Dark"),
    LIGHT("Light"),
    SYSTEM("System"),
}

enum class LyricsSizeOption(val label: String, val activeSp: Float, val inactiveSp: Float) {
    COMPACT("Compact", 23f, 22f),
    STANDARD("Standard", 28f, 27f),
    LARGE("Large", 32f, 30f),
}

enum class AmbilightIntensity(
    val label: String,
    val alpha: Float,
    val scale: Float,
    val blurDp: Float,
) {
    SUBTLE("Subtle", 0.42f, 1.18f, 44f),
    MEDIUM("Medium", 0.68f, 1.28f, 64f),
    VIVID("Vivid", 0.90f, 1.38f, 82f),
}

@Immutable
data class AppSettings(
    val privateMode: Boolean = false,
    val externalLyrics: Boolean = true,
    val audioPreference: AudioPreferenceValue = AudioPreferenceValue.AUTO,
    val includeVideos: Boolean = false,
    val soundCheckEnabled: Boolean = true,
    val skipSilenceEnabled: Boolean = false,
    val playbackSpeed: Float = 1.0f,
    val lyricsBlurEnabled: Boolean = true,
    val karaokeWordSyncEnabled: Boolean = true,
    val lyricsTranslationEnabled: Boolean = true,
    val lyricsRomanizationEnabled: Boolean = true,
    val lyricsSize: LyricsSizeOption = LyricsSizeOption.STANDARD,
    val ambilightEnabled: Boolean = true,
    val ambilightIntensity: AmbilightIntensity = AmbilightIntensity.MEDIUM,
    val amoledBlack: Boolean = false,
    val themeMode: AppThemeMode = AppThemeMode.DARK,
    val dynamicColorEnabled: Boolean = false,
    val homeRecommendationsFeed: Boolean = false,
    val restoreLastTrackOnLaunch: Boolean = false,
    val downloadTreeUri: String? = null,
    val downloadFolderLabel: String = "App Music / ytm-rs",
    val downloadFormat: DownloadAudioFormat = DownloadAudioFormat.FLAC_OR_AAC,
    val downloadWifiOnly: Boolean = false,
    val listenBrainzEnabled: Boolean = false,
) {
    fun toClientSettingsInput(): ClientSettingsInput = ClientSettingsInput(
        privateMode = privateMode,
        externalLyrics = externalLyrics,
        audioPreference = audioPreference,
        includeVideos = includeVideos,
    )
}

internal object PlaybackSettingsBus {
    @Volatile
    var soundCheckEnabled: Boolean = true

    @Volatile
    var skipSilenceEnabled: Boolean = false

    @Volatile
    var playbackSpeed: Float = 1.0f

    @Volatile
    var audioPreference: AudioPreferenceValue = AudioPreferenceValue.AUTO

    @Volatile
    var onAudioSettingsChanged: (() -> Unit)? = null

    fun publish(settings: AppSettings) {
        soundCheckEnabled = settings.soundCheckEnabled
        skipSilenceEnabled = settings.skipSilenceEnabled
        playbackSpeed = settings.playbackSpeed
        audioPreference = settings.audioPreference
        onAudioSettingsChanged?.invoke()
    }

    fun computeSoundCheckVolume(loudnessDb: Float?): Float {
        if (!soundCheckEnabled || loudnessDb == null) return 1.0f
        return 10.0.pow((-loudnessDb / 20.0).toDouble()).toFloat().coerceIn(0.25f, 1.0f)
    }
}

internal class AppSettingsStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun load(): AppSettings {
        val audioPrefName = prefs.getString(KEY_AUDIO_PREF, AudioPreferenceValue.AUTO.name)
        val audioPreference = AudioPreferenceValue.entries.firstOrNull { it.name == audioPrefName }
            ?: AudioPreferenceValue.AUTO
        val sizeName = prefs.getString(KEY_LYRICS_SIZE, LyricsSizeOption.STANDARD.name)
        val lyricsSize = LyricsSizeOption.entries.firstOrNull { it.name == sizeName }
            ?: LyricsSizeOption.STANDARD
        val dlFormatName = prefs.getString(KEY_DOWNLOAD_FORMAT, DownloadAudioFormat.FLAC_OR_AAC.name)
        val downloadFormat = DownloadAudioFormat.entries.firstOrNull { it.name == dlFormatName }
            ?: DownloadAudioFormat.FLAC_OR_AAC
        val ambilightName = prefs.getString(KEY_AMBILIGHT_INTENSITY, AmbilightIntensity.MEDIUM.name)
        val ambilightIntensity = AmbilightIntensity.entries.firstOrNull { it.name == ambilightName }
            ?: AmbilightIntensity.MEDIUM
        val themeName = prefs.getString(KEY_THEME_MODE, AppThemeMode.DARK.name)
        val themeMode = AppThemeMode.entries.firstOrNull { it.name == themeName }
            ?: AppThemeMode.DARK
        return AppSettings(
            privateMode = prefs.getBoolean(KEY_PRIVATE_MODE, false),
            externalLyrics = prefs.getBoolean(KEY_EXTERNAL_LYRICS, true),
            audioPreference = audioPreference,
            includeVideos = prefs.getBoolean(KEY_INCLUDE_VIDEOS, false),
            soundCheckEnabled = prefs.getBoolean(KEY_SOUND_CHECK, true),
            skipSilenceEnabled = prefs.getBoolean(KEY_SKIP_SILENCE, false),
            playbackSpeed = prefs.getFloat(KEY_PLAYBACK_SPEED, 1.0f).coerceIn(0.5f, 2.0f),
            lyricsBlurEnabled = prefs.getBoolean(KEY_LYRICS_BLUR, true),
            karaokeWordSyncEnabled = prefs.getBoolean(KEY_KARAOKE_WORD, true),
            lyricsTranslationEnabled = prefs.getBoolean(KEY_LYRICS_TRANSLATION, true),
            lyricsRomanizationEnabled = prefs.getBoolean(KEY_LYRICS_ROMANIZATION, true),
            lyricsSize = lyricsSize,
            ambilightEnabled = prefs.getBoolean(KEY_AMBILIGHT_ENABLED, true),
            ambilightIntensity = ambilightIntensity,
            amoledBlack = prefs.getBoolean(KEY_AMOLED_BLACK, false),
            themeMode = themeMode,
            dynamicColorEnabled = prefs.getBoolean(KEY_DYNAMIC_COLOR, false),
            homeRecommendationsFeed = prefs.getBoolean(KEY_HOME_RECOMMENDATIONS_FEED, false),
            restoreLastTrackOnLaunch = prefs.getBoolean(KEY_RESTORE_LAST_TRACK, false),
            downloadTreeUri = prefs.getString(KEY_DOWNLOAD_TREE_URI, null),
            downloadFolderLabel = prefs.getString(KEY_DOWNLOAD_FOLDER_LABEL, "App Music / ytm-rs")
                ?: "App Music / ytm-rs",
            downloadFormat = downloadFormat,
            downloadWifiOnly = prefs.getBoolean(KEY_DOWNLOAD_WIFI_ONLY, false),
            listenBrainzEnabled = prefs.getBoolean(KEY_LISTENBRAINZ_ENABLED, false),
        )
    }

    fun save(settings: AppSettings) {
        prefs.edit()
            .putBoolean(KEY_PRIVATE_MODE, settings.privateMode)
            .putBoolean(KEY_EXTERNAL_LYRICS, settings.externalLyrics)
            .putString(KEY_AUDIO_PREF, settings.audioPreference.name)
            .putBoolean(KEY_INCLUDE_VIDEOS, settings.includeVideos)
            .putBoolean(KEY_SOUND_CHECK, settings.soundCheckEnabled)
            .putBoolean(KEY_SKIP_SILENCE, settings.skipSilenceEnabled)
            .putFloat(KEY_PLAYBACK_SPEED, settings.playbackSpeed)
            .putBoolean(KEY_LYRICS_BLUR, settings.lyricsBlurEnabled)
            .putBoolean(KEY_KARAOKE_WORD, settings.karaokeWordSyncEnabled)
            .putBoolean(KEY_LYRICS_TRANSLATION, settings.lyricsTranslationEnabled)
            .putBoolean(KEY_LYRICS_ROMANIZATION, settings.lyricsRomanizationEnabled)
            .putString(KEY_LYRICS_SIZE, settings.lyricsSize.name)
            .putBoolean(KEY_AMBILIGHT_ENABLED, settings.ambilightEnabled)
            .putString(KEY_AMBILIGHT_INTENSITY, settings.ambilightIntensity.name)
            .putBoolean(KEY_AMOLED_BLACK, settings.amoledBlack)
            .putString(KEY_THEME_MODE, settings.themeMode.name)
            .putBoolean(KEY_DYNAMIC_COLOR, settings.dynamicColorEnabled)
            .putBoolean(KEY_HOME_RECOMMENDATIONS_FEED, settings.homeRecommendationsFeed)
            .putBoolean(KEY_RESTORE_LAST_TRACK, settings.restoreLastTrackOnLaunch)
            .putString(KEY_DOWNLOAD_TREE_URI, settings.downloadTreeUri)
            .putString(KEY_DOWNLOAD_FOLDER_LABEL, settings.downloadFolderLabel)
            .putString(KEY_DOWNLOAD_FORMAT, settings.downloadFormat.name)
            .putBoolean(KEY_DOWNLOAD_WIFI_ONLY, settings.downloadWifiOnly)
            .putBoolean(KEY_LISTENBRAINZ_ENABLED, settings.listenBrainzEnabled)
            .apply()
    }

    companion object {
        private const val PREFS_NAME = "ytm_settings"
        private const val KEY_PRIVATE_MODE = "private_mode"
        private const val KEY_EXTERNAL_LYRICS = "external_lyrics"
        private const val KEY_AUDIO_PREF = "audio_preference"
        private const val KEY_INCLUDE_VIDEOS = "include_videos"
        private const val KEY_SOUND_CHECK = "sound_check"
        private const val KEY_SKIP_SILENCE = "skip_silence"
        private const val KEY_PLAYBACK_SPEED = "playback_speed"
        private const val KEY_LYRICS_BLUR = "lyrics_blur"
        private const val KEY_KARAOKE_WORD = "karaoke_word"
        private const val KEY_LYRICS_TRANSLATION = "lyrics_translation"
        private const val KEY_LYRICS_ROMANIZATION = "lyrics_romanization"
        private const val KEY_LYRICS_SIZE = "lyrics_size"
        private const val KEY_AMBILIGHT_ENABLED = "ambilight_enabled"
        private const val KEY_AMBILIGHT_INTENSITY = "ambilight_intensity"
        private const val KEY_AMOLED_BLACK = "amoled_black"
        private const val KEY_THEME_MODE = "theme_mode"
        private const val KEY_DYNAMIC_COLOR = "dynamic_color"
        private const val KEY_HOME_RECOMMENDATIONS_FEED = "home_recommendations_feed"
        private const val KEY_RESTORE_LAST_TRACK = "restore_last_track_on_launch"
        private const val KEY_DOWNLOAD_TREE_URI = "download_tree_uri"
        private const val KEY_DOWNLOAD_FOLDER_LABEL = "download_folder_label"
        private const val KEY_DOWNLOAD_FORMAT = "download_format"
        private const val KEY_DOWNLOAD_WIFI_ONLY = "download_wifi_only"
        private const val KEY_LISTENBRAINZ_ENABLED = "listenbrainz_enabled"
    }
}
