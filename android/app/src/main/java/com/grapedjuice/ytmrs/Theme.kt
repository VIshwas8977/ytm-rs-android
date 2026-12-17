package com.grapedjuice.ytmrs

import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

internal object YtmPalette {
    val CanvasTopTeal = Color(0xFF102A30)
    val CanvasBase = Color(0xFF040608)
    val Surface = Color(0xFF0F1316)
    val SurfaceElevated = Color(0xFF192024)
    val NavBar = Color(0xFF06080A)
    val MiniPlayer = Color(0xFF111519)
    val RedAccent = Color(0xFFFF0033)
    val CoralAccent = Color(0xFFFF3B3B)
    val TextPrimary = Color(0xFFF5F7F8)
    val TextSecondary = Color(0xFF9BA3AA)
    val Hairline = Color(0x18FFFFFF)
    val GlassChip = Color(0x16FFFFFF)
    val GlassChipBorder = Color(0x22FFFFFF)

    val AtmosphericBackground: Brush = Brush.verticalGradient(
        0.0f to CanvasTopTeal,
        0.34f to Color(0xFF081014),
        0.65f to CanvasBase,
        1.0f to CanvasBase,
    )

    val NowPlayingBackground: Brush = Brush.verticalGradient(
        0.0f to Color(0xFF16353B),
        0.48f to Color(0xFF0B1418),
        1.0f to CanvasBase,
    )
}

internal val YtmDarkColorScheme = darkColorScheme(
    primary = YtmPalette.RedAccent,
    onPrimary = Color.White,
    background = YtmPalette.CanvasBase,
    surface = YtmPalette.Surface,
    surfaceVariant = YtmPalette.SurfaceElevated,
    onBackground = YtmPalette.TextPrimary,
    onSurface = YtmPalette.TextPrimary,
    onSurfaceVariant = YtmPalette.TextSecondary,
)

internal fun formatPlayCount(plays: ULong?): String? {
    val count = plays?.toDouble() ?: return null
    val label = when {
        count >= 1_000_000_000.0 -> {
            val v = count / 1_000_000_000.0
            if (v >= 10.0) "%.0fB".format(v) else "%.1fB".format(v).removeSuffix(".0B") + "B"
        }
        count >= 1_000_000.0 -> {
            val v = count / 1_000_000.0
            if (v >= 10.0) "%.0fM".format(v) else "%.1fM".format(v)
        }
        count >= 1_000.0 -> "%.0fK".format(count / 1_000.0)
        else -> plays.toString()
    }
    return "$label plays"
}

internal fun formatTrackSecs(totalSecs: Long): String {
    val s = totalSecs.coerceAtLeast(0L)
    val m = s / 60L
    val rem = s % 60L
    return "%d:%02d".format(m, rem)
}
