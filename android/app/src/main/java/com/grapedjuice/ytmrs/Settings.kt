package com.grapedjuice.ytmrs

import android.content.Context
import uniffi.ytm_android_bindings.AudioPreferenceValue
import uniffi.ytm_android_bindings.ClientSettingsInput
import kotlin.math.pow

enum class LyricsSizeOption(val label: String, val activeSp: Float, val inactiveSp: Float) {
    COMPACT("Compact", 23f, 22f),
    STANDARD("Standard", 28f, 27f),
    LARGE("Large", 32f, 30f),
}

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
    val lyricsSize: LyricsSizeOption = LyricsSizeOption.STANDARD,
    val amoledBlack: Boolean = false,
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
    var onAudioSettingsChanged: (() -> Unit)? = null

    fun publish(settings: AppSettings) {
        soundCheckEnabled = settings.soundCheckEnabled
        skipSilenceEnabled = settings.skipSilenceEnabled
        playbackSpeed = settings.playbackSpeed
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
            lyricsSize = lyricsSize,
            amoledBlack = prefs.getBoolean(KEY_AMOLED_BLACK, false),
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
            .putString(KEY_LYRICS_SIZE, settings.lyricsSize.name)
            .putBoolean(KEY_AMOLED_BLACK, settings.amoledBlack)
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
        private const val KEY_LYRICS_SIZE = "lyrics_size"
        private const val KEY_AMOLED_BLACK = "amoled_black"
    }
}
