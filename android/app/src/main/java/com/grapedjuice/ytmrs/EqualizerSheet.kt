package com.grapedjuice.ytmrs

import android.content.Context
import android.media.audiofx.BassBoost
import android.media.audiofx.Equalizer
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

enum class EqPreset(val label: String, val offsetsRatio: List<Float>) {
    FLAT("Flat", listOf(0f, 0f, 0f, 0f, 0f)),
    BASS("Bass Boost", listOf(0.55f, 0.35f, 0f, -0.05f, 0.05f)),
    VOCAL("Vocal", listOf(-0.15f, 0.1f, 0.45f, 0.3f, -0.05f)),
    POP("Pop", listOf(-0.1f, 0.25f, 0.35f, 0.2f, -0.1f)),
    ROCK("Rock", listOf(0.4f, 0.15f, -0.1f, 0.2f, 0.45f)),
    CUSTOM("Custom", emptyList()),
}

data class EqBandUi(
    val index: Short,
    val centerFreqHz: Int,
    val levelMb: Short,
)

data class EqUiState(
    val enabled: Boolean = false,
    val preset: EqPreset = EqPreset.FLAT,
    val minMb: Short = -1500,
    val maxMb: Short = 1500,
    val bands: List<EqBandUi> = emptyList(),
    val bassStrength: Short = 0, // 0..1000
    val available: Boolean = true,
)

/**
 * Process-wide controller around Android's built-in Equalizer + BassBoost effects
 * bound to ExoPlayer's audio session ID (zero external dependencies).
 */
internal object PlaybackAudioFx {
    private const val PREFS_NAME = "ytm_eq"
    private const val KEY_ENABLED = "eq_enabled"
    private const val KEY_PRESET = "eq_preset"
    private const val KEY_BASS = "eq_bass"
    private const val KEY_BAND_PREFIX = "eq_band_"

    private val lock = Any()
    private var attachedSessionId: Int = 0
    private var equalizer: Equalizer? = null
    private var bassBoost: BassBoost? = null

    fun attach(context: Context, audioSessionId: Int) {
        if (audioSessionId <= 0) return
        val app = context.applicationContext
        synchronized(lock) {
            if (attachedSessionId == audioSessionId && equalizer != null) return
            releaseLocked()
            attachedSessionId = audioSessionId
            runCatching {
                val eq = Equalizer(0, audioSessionId)
                val bb = runCatching { BassBoost(0, audioSessionId) }.getOrNull()
                equalizer = eq
                bassBoost = bb
                applySavedLocked(app, eq, bb)
            }.onFailure {
                android.util.Log.w("ytm-rs", "Equalizer unavailable on session $audioSessionId: ${it.message}")
                releaseLocked()
            }
        }
    }

    fun release() {
        synchronized(lock) { releaseLocked() }
    }

    private fun releaseLocked() {
        runCatching { equalizer?.release() }
        runCatching { bassBoost?.release() }
        equalizer = null
        bassBoost = null
        attachedSessionId = 0
    }

    private fun applySavedLocked(context: Context, eq: Equalizer, bb: BassBoost?) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val enabled = prefs.getBoolean(KEY_ENABLED, false)
        val bass = prefs.getInt(KEY_BASS, 0).coerceIn(0, 1000).toShort()
        val range = eq.bandLevelRange
        val minMb = range.getOrElse(0) { -1500 }
        val maxMb = range.getOrElse(1) { 1500 }
        val count = eq.numberOfBands.toInt()
        for (i in 0 until count) {
            val saved = prefs.getInt("$KEY_BAND_PREFIX$i", 0).coerceIn(minMb.toInt(), maxMb.toInt()).toShort()
            runCatching { eq.setBandLevel(i.toShort(), saved) }
        }
        runCatching { eq.enabled = enabled }
        runCatching {
            bb?.setStrength(bass)
            bb?.enabled = enabled && bass > 0
        }
    }

    fun readState(context: Context): EqUiState {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val presetName = prefs.getString(KEY_PRESET, EqPreset.FLAT.name)
        val preset = EqPreset.entries.firstOrNull { it.name == presetName } ?: EqPreset.FLAT
        val enabled = prefs.getBoolean(KEY_ENABLED, false)
        val bass = prefs.getInt(KEY_BASS, 0).coerceIn(0, 1000).toShort()

        synchronized(lock) {
            val eq = equalizer
            if (eq == null) {
                val fallbackBands = listOf(60, 230, 910, 3600, 14000).mapIndexed { i, hz ->
                    EqBandUi(
                        index = i.toShort(),
                        centerFreqHz = hz,
                        levelMb = prefs.getInt("$KEY_BAND_PREFIX$i", 0).coerceIn(-1500, 1500).toShort(),
                    )
                }
                return EqUiState(
                    enabled = enabled,
                    preset = preset,
                    bands = fallbackBands,
                    bassStrength = bass,
                    available = false,
                )
            }
            val range = eq.bandLevelRange
            val minMb = range.getOrElse(0) { -1500 }
            val maxMb = range.getOrElse(1) { 1500 }
            val bands = (0 until eq.numberOfBands.toInt()).map { idx ->
                val s = idx.toShort()
                val freqHz = (eq.getCenterFreq(s) / 1000)
                val lvl = runCatching { eq.getBandLevel(s) }.getOrDefault(0)
                EqBandUi(index = s, centerFreqHz = freqHz, levelMb = lvl)
            }
            return EqUiState(
                enabled = enabled,
                preset = preset,
                minMb = minMb,
                maxMb = maxMb,
                bands = bands,
                bassStrength = bass,
                available = true,
            )
        }
    }

    fun setEnabled(context: Context, enabled: Boolean) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(KEY_ENABLED, enabled).apply()
        synchronized(lock) {
            runCatching { equalizer?.enabled = enabled }
            val bass = prefs.getInt(KEY_BASS, 0)
            runCatching { bassBoost?.enabled = enabled && bass > 0 }
        }
    }

    fun setBandLevel(context: Context, index: Short, levelMb: Short) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putInt("$KEY_BAND_PREFIX$index", levelMb.toInt())
            .putString(KEY_PRESET, EqPreset.CUSTOM.name)
            .apply()
        synchronized(lock) {
            runCatching { equalizer?.setBandLevel(index, levelMb) }
        }
    }

    fun applyPreset(context: Context, preset: EqPreset) {
        if (preset == EqPreset.CUSTOM) return
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val editor = prefs.edit().putString(KEY_PRESET, preset.name)
        synchronized(lock) {
            val eq = equalizer
            val minMb = eq?.bandLevelRange?.getOrElse(0) { -1500 }?.toInt() ?: -1500
            val maxMb = eq?.bandLevelRange?.getOrElse(1) { 1500 }?.toInt() ?: 1500
            val count = eq?.numberOfBands?.toInt() ?: 5
            for (i in 0 until count) {
                val ratio = preset.offsetsRatio.getOrElse(i) { 0f }
                val targetMb = if (ratio >= 0f) (ratio * maxMb).roundToInt() else (-ratio * minMb).roundToInt()
                val clamped = targetMb.coerceIn(minMb, maxMb).toShort()
                editor.putInt("$KEY_BAND_PREFIX$i", clamped.toInt())
                runCatching { eq?.setBandLevel(i.toShort(), clamped) }
            }
            if (preset == EqPreset.BASS) {
                editor.putInt(KEY_BASS, 500)
                runCatching {
                    bassBoost?.setStrength(500)
                    bassBoost?.enabled = prefs.getBoolean(KEY_ENABLED, false)
                }
            }
        }
        editor.apply()
    }

    fun setBassStrength(context: Context, strength: Short) {
        val clamped = strength.toInt().coerceIn(0, 1000).toShort()
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putInt(KEY_BASS, clamped.toInt()).apply()
        synchronized(lock) {
            runCatching {
                bassBoost?.setStrength(clamped)
                bassBoost?.enabled = prefs.getBoolean(KEY_ENABLED, false) && clamped > 0
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EqualizerSheet(
    onDismiss: () -> Unit,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var eqState by remember { mutableStateOf(PlaybackAudioFx.readState(context)) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF121417),
        contentColor = YtmPalette.TextPrimary,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 18.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column {
                    Text(
                        text = "Equalizer",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = if (eqState.available) {
                            "Built-in Android audio EQ"
                        } else {
                            "Start playing a song to activate hardware EQ"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = YtmPalette.TextSecondary,
                    )
                }
                Switch(
                    checked = eqState.enabled,
                    onCheckedChange = { on ->
                        PlaybackAudioFx.setEnabled(context, on)
                        eqState = PlaybackAudioFx.readState(context)
                    },
                )
            }

            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                EqPreset.entries.filter { it != EqPreset.CUSTOM }.forEach { preset ->
                    GlassFilterChip(
                        text = preset.label,
                        selected = eqState.preset == preset,
                        onClick = {
                            PlaybackAudioFx.applyPreset(context, preset)
                            eqState = PlaybackAudioFx.readState(context)
                        },
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                eqState.bands.forEach { band ->
                    val labelHz = if (band.centerFreqHz >= 1000) {
                        val k = band.centerFreqHz / 1000f
                        if (k == k.toInt().toFloat()) "${k.toInt()} kHz" else String.format("%.1f kHz", k)
                    } else {
                        "${band.centerFreqHz} Hz"
                    }
                    val db = band.levelMb / 100f
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = labelHz,
                            style = MaterialTheme.typography.bodySmall,
                            color = YtmPalette.TextSecondary,
                            modifier = Modifier.width(62.dp),
                        )
                        Slider(
                            value = band.levelMb.toFloat(),
                            onValueChange = { v ->
                                val mb = v.roundToInt().toShort()
                                PlaybackAudioFx.setBandLevel(context, band.index, mb)
                                eqState = eqState.copy(
                                    preset = EqPreset.CUSTOM,
                                    bands = eqState.bands.map {
                                        if (it.index == band.index) it.copy(levelMb = mb) else it
                                    },
                                )
                            },
                            valueRange = eqState.minMb.toFloat()..eqState.maxMb.toFloat(),
                            enabled = eqState.enabled,
                            modifier = Modifier.weight(1f),
                            colors = SliderDefaults.colors(
                                thumbColor = Color.White,
                                activeTrackColor = Color.White,
                                inactiveTrackColor = YtmPalette.GlassChip,
                            ),
                        )
                        Text(
                            text = String.format("%+.0f dB", db),
                            style = MaterialTheme.typography.bodySmall,
                            color = YtmPalette.TextPrimary,
                            modifier = Modifier.width(48.dp),
                        )
                    }
                }
            }

            HorizontalDivider(color = YtmPalette.Hairline)

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Bass",
                    style = MaterialTheme.typography.bodySmall,
                    color = YtmPalette.TextSecondary,
                    modifier = Modifier.width(62.dp),
                )
                Slider(
                    value = eqState.bassStrength.toFloat(),
                    onValueChange = { v ->
                        val str = v.roundToInt().toShort()
                        PlaybackAudioFx.setBassStrength(context, str)
                        eqState = eqState.copy(bassStrength = str)
                    },
                    valueRange = 0f..1000f,
                    enabled = eqState.enabled,
                    modifier = Modifier.weight(1f),
                    colors = SliderDefaults.colors(
                        thumbColor = Color.White,
                        activeTrackColor = Color.White,
                        inactiveTrackColor = YtmPalette.GlassChip,
                    ),
                )
                Text(
                    text = "${eqState.bassStrength / 10}%",
                    style = MaterialTheme.typography.bodySmall,
                    color = YtmPalette.TextPrimary,
                    modifier = Modifier.width(48.dp),
                )
            }

            Spacer(Modifier.height(6.dp))
        }
    }
}
