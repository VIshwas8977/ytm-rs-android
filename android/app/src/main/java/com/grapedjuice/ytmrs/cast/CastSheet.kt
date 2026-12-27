package com.grapedjuice.ytmrs.cast

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.CastConnected
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Speaker
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.grapedjuice.ytmrs.YtmPalette

@Composable
fun CastIconButton(
    isCasting: Boolean,
    isConnecting: Boolean = false,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    IconButton(onClick = onClick, modifier = modifier) {
        if (isConnecting) {
            CircularProgressIndicator(
                color = YtmPalette.TextPrimary,
                strokeWidth = 2.dp,
                modifier = Modifier.size(20.dp),
            )
        } else {
            Icon(
                imageVector = if (isCasting) Icons.Rounded.CastConnected else Icons.Rounded.Cast,
                contentDescription = if (isCasting) "Connected to TV" else "Cast to TV",
                tint = if (isCasting) YtmPalette.RedAccent else YtmPalette.TextPrimary,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CastBottomSheet(
    state: CastState,
    onDismiss: () -> Unit,
    onRefresh: () -> Unit,
    onSelectDevice: (CastDevice) -> Unit,
    onDisconnect: () -> Unit,
    onVolumeChange: (Float) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = YtmPalette.SurfaceElevated,
        contentColor = YtmPalette.TextPrimary,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 20.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = if (state.isCasting) Icons.Rounded.CastConnected else Icons.Rounded.Cast,
                        contentDescription = null,
                        tint = if (state.isCasting) YtmPalette.RedAccent else YtmPalette.TextPrimary,
                        modifier = Modifier.size(24.dp),
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = if (state.isCasting) "Casting to TV" else "Cast to a device",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = YtmPalette.TextPrimary,
                    )
                }
                if (state.isScanning) {
                    CircularProgressIndicator(
                        color = YtmPalette.TextSecondary,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(20.dp),
                    )
                } else {
                    IconButton(onClick = onRefresh) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = "Scan again",
                            tint = YtmPalette.TextSecondary,
                        )
                    }
                }
            }

            Spacer(Modifier.height(12.dp))

            // Active connected device card with volume & disconnect.
            state.connectedDevice?.let { active ->
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = YtmPalette.RedAccent.copy(alpha = 0.14f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(
                            1.dp,
                            YtmPalette.RedAccent.copy(alpha = 0.4f),
                            RoundedCornerShape(16.dp),
                        ),
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(CircleShape)
                                    .background(YtmPalette.RedAccent.copy(alpha = 0.2f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Tv,
                                    contentDescription = null,
                                    tint = YtmPalette.RedAccent,
                                )
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = active.name,
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = YtmPalette.TextPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = buildString {
                                        append(active.protocol.label)
                                        if (state.isRemoteBuffering) append(" • Connecting…")
                                        else if (state.isRemotePlaying) append(" • Playing")
                                        else append(" • Paused")
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = YtmPalette.TextSecondary,
                                )
                            }
                            Button(
                                onClick = onDisconnect,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = YtmPalette.GlassChip,
                                    contentColor = YtmPalette.TextPrimary,
                                ),
                                shape = RoundedCornerShape(10.dp),
                            ) {
                                Text("Disconnect", style = MaterialTheme.typography.labelMedium)
                            }
                        }

                        Spacer(Modifier.height(10.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.VolumeUp,
                                contentDescription = "TV volume",
                                tint = YtmPalette.TextSecondary,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(8.dp))
                            Slider(
                                value = state.volume,
                                onValueChange = onVolumeChange,
                                valueRange = 0f..1f,
                                colors = SliderDefaults.colors(
                                    thumbColor = Color.White,
                                    activeTrackColor = YtmPalette.RedAccent,
                                    inactiveTrackColor = Color.White.copy(alpha = 0.2f),
                                ),
                                modifier = Modifier.weight(1f),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = "${(state.volume * 100).toInt()}%",
                                style = MaterialTheme.typography.labelSmall,
                                color = YtmPalette.TextSecondary,
                                modifier = Modifier.width(36.dp),
                            )
                        }
                    }
                }
                Spacer(Modifier.height(14.dp))
            }

            state.error?.takeIf { it.isNotBlank() }?.let { err ->
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = Color(0x33FF5252),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = err,
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFFFF8A80),
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    )
                }
                Spacer(Modifier.height(12.dp))
            }

            if (state.devices.isEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Tv,
                        contentDescription = null,
                        tint = YtmPalette.TextSecondary.copy(alpha = 0.6f),
                        modifier = Modifier.size(40.dp),
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = if (state.isScanning) {
                            "Searching for TVs & speakers…"
                        } else {
                            "No devices found on this Wi-Fi"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = YtmPalette.TextPrimary,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "Supports Chromecast, Google TV, Android TV, and DLNA smart TVs. Make sure your phone and TV are on the same Wi-Fi network.",
                        style = MaterialTheme.typography.labelSmall,
                        color = YtmPalette.TextSecondary,
                    )
                }
            } else {
                Text(
                    text = "AVAILABLE DEVICES",
                    style = MaterialTheme.typography.labelSmall,
                    color = YtmPalette.TextSecondary,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    items(state.devices, key = { it.id }) { device ->
                        val isSelected = state.connectedDevice?.id == device.id
                        val isSpeaker = device.model?.contains("speaker", ignoreCase = true) == true ||
                            device.model?.contains("nest mini", ignoreCase = true) == true ||
                            device.model?.contains("home mini", ignoreCase = true) == true
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(
                                    if (isSelected) YtmPalette.GlassChip else YtmPalette.CanvasBase.copy(alpha = 0.45f)
                                )
                                .border(
                                    1.dp,
                                    if (isSelected) YtmPalette.RedAccent.copy(alpha = 0.5f) else YtmPalette.Hairline,
                                    RoundedCornerShape(14.dp),
                                )
                                .clickable(enabled = !state.isConnecting) {
                                    onSelectDevice(device)
                                }
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = if (isSpeaker) Icons.Rounded.Speaker else Icons.Rounded.Tv,
                                contentDescription = null,
                                tint = if (isSelected) YtmPalette.RedAccent else YtmPalette.TextPrimary,
                                modifier = Modifier.size(22.dp),
                            )
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = device.name,
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = FontWeight.Medium,
                                    color = YtmPalette.TextPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                val subtitle = buildString {
                                    append(device.protocol.label)
                                    device.model?.takeIf { it.isNotBlank() }?.let {
                                        append(" • ").append(it)
                                    }
                                }
                                Text(
                                    text = subtitle,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = YtmPalette.TextSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (state.isConnecting && isSelected) {
                                CircularProgressIndicator(
                                    color = YtmPalette.RedAccent,
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
