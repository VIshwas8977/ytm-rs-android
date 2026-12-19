package com.grapedjuice.ytmrs

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun JamBottomSheet(
    state: JamUiState,
    onDismiss: () -> Unit,
    onUpdateDisplayName: (String) -> Unit,
    onHostJam: () -> Unit,
    onJoinJam: (String) -> Unit,
    onSetGuestControl: (Boolean) -> Unit,
    onSetGuestQueue: (Boolean) -> Unit,
    onLeaveOrEnd: () -> Unit,
) {
    val context = LocalContext.current
    var nameInput by remember(state.displayName) { mutableStateOf(state.displayName) }
    var joinCodeInput by remember { mutableStateOf("") }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF121417),
        contentColor = YtmPalette.TextPrimary,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(
                            if (state.isActive) YtmPalette.RedAccent.copy(alpha = 0.22f) else YtmPalette.GlassChip
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Default.Group,
                        contentDescription = null,
                        tint = if (state.isActive) YtmPalette.RedAccent else Color.White,
                        modifier = Modifier.size(19.dp),
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (state.isActive) "Jam room" else "Listen together (Jam)",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    val subtitle = when (state.status) {
                        JamConnectionStatus.IDLE -> "Real-time sync with friends via a 6-character code or link."
                        JamConnectionStatus.CONNECTING -> "Connecting…"
                        JamConnectionStatus.RECONNECTING -> "Connection lost, reconnecting…"
                        JamConnectionStatus.CONNECTED -> {
                            val role = if (state.isHost) "Host" else "Following host"
                            "$role · ${state.members.size.coerceAtLeast(1)} listening"
                        }
                    }
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = YtmPalette.TextSecondary,
                    )
                }
            }

            state.error?.takeIf { it.isNotBlank() }?.let { err ->
                Surface(
                    color = Color(0xFF3A1A1A),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = err,
                        color = Color(0xFFFFB4AB),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                    )
                }
            }

            state.notice?.takeIf { it.isNotBlank() }?.let { note ->
                Surface(
                    color = YtmPalette.GlassChip,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = note,
                        color = YtmPalette.TextPrimary,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                    )
                }
            }

            if (!state.isActive) {
                OutlinedTextField(
                    value = nameInput,
                    onValueChange = {
                        nameInput = it.take(24)
                        onUpdateDisplayName(nameInput)
                    },
                    label = { Text("Your name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                Surface(
                    color = YtmPalette.SurfaceElevated,
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, YtmPalette.Hairline),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "Host a jam",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = "Generate a 6-character code and invite link. Friends hear what you play directly on their own device (no cookies or audio leave your phone).",
                            style = MaterialTheme.typography.bodySmall,
                            color = YtmPalette.TextSecondary,
                        )
                        Button(
                            onClick = {
                                onUpdateDisplayName(nameInput)
                                onHostJam()
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color.White,
                                contentColor = YtmPalette.CanvasBase,
                            ),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("Start a jam", fontWeight = FontWeight.SemiBold)
                        }
                    }
                }

                Surface(
                    color = YtmPalette.SurfaceElevated,
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, YtmPalette.Hairline),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "Join a jam",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        OutlinedTextField(
                            value = joinCodeInput,
                            onValueChange = { joinCodeInput = it },
                            placeholder = { Text("6-character code or invite link") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        FilledTonalButton(
                            onClick = {
                                onUpdateDisplayName(nameInput)
                                onJoinJam(joinCodeInput)
                            },
                            enabled = joinCodeInput.isNotBlank(),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("Join jam", fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
            } else {
                val roomCode = state.code.orEmpty()
                val inviteUrl = JamProtocol.shareLink(roomCode)

                Surface(
                    color = YtmPalette.SurfaceElevated,
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, YtmPalette.Hairline),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            text = "Share this code or invite link",
                            style = MaterialTheme.typography.labelMedium,
                            color = YtmPalette.TextSecondary,
                        )
                        Text(
                            text = roomCode,
                            fontSize = 32.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = 6.sp,
                            color = Color.White,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedButton(
                                onClick = {
                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    cm.setPrimaryClip(ClipData.newPlainText("Jam code", roomCode))
                                    Toast.makeText(context, "Code copied: $roomCode", Toast.LENGTH_SHORT).show()
                                },
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Copy code")
                            }
                            Button(
                                onClick = {
                                    sharePlainText(
                                        context,
                                        "Join my Jam on ytm-rs (code: $roomCode)",
                                        inviteUrl,
                                    )
                                },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = Color.White,
                                    contentColor = YtmPalette.CanvasBase,
                                ),
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Share link")
                            }
                        }
                    }
                }

                if (state.isHost) {
                    Surface(
                        color = YtmPalette.SurfaceElevated,
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, YtmPalette.Hairline),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Guests can control playback", style = MaterialTheme.typography.bodyMedium)
                                    Text(
                                        "Play/pause, skip, previous, seek, and jump.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = YtmPalette.TextSecondary,
                                    )
                                }
                                Switch(
                                    checked = state.guestControl,
                                    onCheckedChange = onSetGuestControl,
                                )
                            }
                            HorizontalDivider(color = YtmPalette.Hairline)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Guests can add songs", style = MaterialTheme.typography.bodyMedium)
                                    Text(
                                        "Allow friends to queue tracks into the jam.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = YtmPalette.TextSecondary,
                                    )
                                }
                                Switch(
                                    checked = state.guestQueue,
                                    onCheckedChange = onSetGuestQueue,
                                )
                            }
                        }
                    }
                } else {
                    val guestHint = when {
                        state.guestControl && state.guestQueue -> "You can add songs and control playback."
                        state.guestQueue -> "Songs you add go into the queue. Host controls playback."
                        state.guestControl -> "You can control playback. Adding songs is off."
                        else -> "Host controls the queue and playback."
                    }
                    Text(
                        text = guestHint,
                        style = MaterialTheme.typography.bodySmall,
                        color = YtmPalette.TextSecondary,
                    )
                }

                if (state.members.isNotEmpty()) {
                    Text(
                        text = "Listening (${state.members.size})",
                        style = MaterialTheme.typography.labelLarge,
                        color = YtmPalette.TextSecondary,
                    )
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 180.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        items(state.members, key = { it.id }) { member ->
                            val isMemberHost = member.id == state.hostId
                            val isYou = member.id == state.youId
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(YtmPalette.GlassChip)
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(28.dp)
                                        .clip(CircleShape)
                                        .background(if (isMemberHost) YtmPalette.RedAccent else YtmPalette.SurfaceElevated),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = member.name.firstOrNull()?.uppercaseChar()?.toString() ?: "?",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = Color.White,
                                    )
                                }
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    text = member.name + if (isYou) " (You)" else "",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = YtmPalette.TextPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                if (isMemberHost) {
                                    Text(
                                        text = "Host",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = YtmPalette.RedAccent,
                                    )
                                }
                            }
                        }
                    }
                }

                OutlinedButton(
                    onClick = onLeaveOrEnd,
                    border = BorderStroke(1.dp, YtmPalette.CoralAccent.copy(alpha = 0.6f)),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = YtmPalette.CoralAccent),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = if (state.isHost) "End jam" else "Leave jam",
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                Spacer(Modifier.height(10.dp))
            }
        }
    }
}
