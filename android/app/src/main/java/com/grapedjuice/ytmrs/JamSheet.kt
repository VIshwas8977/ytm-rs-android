package com.grapedjuice.ytmrs

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Reply
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Done
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.Lock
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
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

private val QUICK_REACTIONS = listOf("❤️", "🔥", "😂", "👍", "😮", "🎵")

private val SENDER_COLORS = listOf(
    Color(0xFF7DD3FC),
    Color(0xFFA78BFA),
    Color(0xFFFDA4AF),
    Color(0xFF6EE7B7),
    Color(0xFFFCD34D),
    Color(0xFFFDBA74),
)

private fun senderAccentColor(senderId: String): Color {
    val idx = abs(senderId.hashCode()) % SENDER_COLORS.size
    return SENDER_COLORS[idx]
}

private fun formatMsgTime(epochMs: Long): String {
    return runCatching {
        SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(epochMs))
    }.getOrDefault("")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun JamBottomSheet(
    state: JamUiState,
    onDismiss: () -> Unit,
    onSelectTab: (Int) -> Unit,
    onUpdateDisplayName: (String) -> Unit,
    onHostJam: () -> Unit,
    onJoinJam: (String) -> Unit,
    onSetGuestControl: (Boolean) -> Unit,
    onSetGuestQueue: (Boolean) -> Unit,
    onLeaveOrEnd: () -> Unit,
    onSendChatMessage: (String, JamChatMessage?) -> Unit,
    onReactChatMessage: (String, String?) -> Unit,
    onTypingChanged: () -> Unit,
) {
    val context = LocalContext.current
    var nameInput by remember(state.displayName) { mutableStateOf(state.displayName) }
    var joinCodeInput by remember { mutableStateOf("") }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Color(0xFF101316),
        contentColor = YtmPalette.TextPrimary,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 18.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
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
                        text = if (state.isActive) "Jam room · ${state.code.orEmpty()}" else "Listen together (Jam)",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    val subtitle = when (state.status) {
                        JamConnectionStatus.IDLE -> "Real-time sync + ephemeral encrypted chat."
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
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                }
            }

            state.notice?.takeIf { it.isNotBlank() && state.activeTab == 0 }?.let { note ->
                Surface(
                    color = YtmPalette.GlassChip,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = note,
                        color = YtmPalette.TextPrimary,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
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
                            text = "Generate a 6-character code and direct app link. Friends stream directly on their own phone with zero cookies or audio shared.",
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
                // Active room tabs: Room | Chat
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(YtmPalette.SurfaceElevated)
                        .padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    JamTabPill(
                        label = "Room",
                        selected = state.activeTab == 0,
                        badgeCount = 0,
                        onClick = { onSelectTab(0) },
                        modifier = Modifier.weight(1f),
                    )
                    JamTabPill(
                        label = "Chat",
                        selected = state.activeTab == 1,
                        badgeCount = state.unreadChatCount,
                        onClick = { onSelectTab(1) },
                        modifier = Modifier.weight(1f),
                    )
                }

                if (state.activeTab == 0) {
                    JamRoomTab(
                        context = context,
                        state = state,
                        onSetGuestControl = onSetGuestControl,
                        onSetGuestQueue = onSetGuestQueue,
                        onLeaveOrEnd = onLeaveOrEnd,
                    )
                } else {
                    JamChatTab(
                        state = state,
                        onSend = onSendChatMessage,
                        onReact = onReactChatMessage,
                        onTyping = onTypingChanged,
                    )
                }
            }
        }
    }
}

@Composable
private fun JamTabPill(
    label: String,
    selected: Boolean,
    badgeCount: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onClick,
        color = if (selected) Color.White else Color.Transparent,
        shape = RoundedCornerShape(9.dp),
        modifier = modifier,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = if (selected) YtmPalette.CanvasBase else YtmPalette.TextSecondary,
            )
            if (badgeCount > 0 && !selected) {
                Spacer(Modifier.width(6.dp))
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(YtmPalette.RedAccent)
                        .padding(horizontal = 6.dp, vertical = 1.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = if (badgeCount > 99) "99+" else badgeCount.toString(),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                    )
                }
            }
        }
    }
}

@Composable
private fun JamRoomTab(
    context: Context,
    state: JamUiState,
    onSetGuestControl: (Boolean) -> Unit,
    onSetGuestQueue: (Boolean) -> Unit,
    onLeaveOrEnd: () -> Unit,
) {
    val roomCode = state.code.orEmpty()
    val inviteUrl = JamProtocol.shareLink(roomCode)

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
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
                    text = "Share code or direct app link",
                    style = MaterialTheme.typography.labelMedium,
                    color = YtmPalette.TextSecondary,
                )
                Text(
                    text = roomCode,
                    fontSize = 30.sp,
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
                        Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(5.dp))
                        Text("Copy code", maxLines = 1)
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
                        Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(5.dp))
                        Text("Share link", maxLines = 1)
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
                Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)) {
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
                        Switch(checked = state.guestControl, onCheckedChange = onSetGuestControl)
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
                        Switch(checked = state.guestQueue, onCheckedChange = onSetGuestQueue)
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
                    .heightIn(max = 170.dp),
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
                                .background(if (isMemberHost) YtmPalette.RedAccent else senderAccentColor(member.id)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = member.name.firstOrNull()?.uppercaseChar()?.toString() ?: "?",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = YtmPalette.CanvasBase,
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
        Spacer(Modifier.height(6.dp))
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun JamChatTab(
    state: JamUiState,
    onSend: (String, JamChatMessage?) -> Unit,
    onReact: (String, String?) -> Unit,
    onTyping: () -> Unit,
) {
    var draft by remember { mutableStateOf("") }
    var replyingTo by remember { mutableStateOf<JamChatMessage?>(null) }
    var actionMsgId by remember { mutableStateOf<String?>(null) }
    val listState = rememberLazyListState()
    val myId = state.youId.orEmpty()

    LaunchedEffect(state.chatMessages.size) {
        if (state.chatMessages.isNotEmpty()) {
            listState.animateScrollToItem(state.chatMessages.lastIndex)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .height(410.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        // Ephemeral privacy banner
        Surface(
            color = YtmPalette.GlassChip,
            shape = RoundedCornerShape(999.dp),
            modifier = Modifier.align(Alignment.CenterHorizontally),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Icon(
                    imageVector = Icons.Default.Lock,
                    contentDescription = null,
                    tint = Color(0xFF4ADE80),
                    modifier = Modifier.size(12.dp),
                )
                Text(
                    text = "E2E encrypted · RAM only · Auto-clears after 1h",
                    fontSize = 11.sp,
                    color = YtmPalette.TextSecondary,
                )
            }
        }

        // Messages list
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            if (state.chatMessages.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        text = "Say hi to your jam room!\nMessages vanish after 1 hour and are never saved.",
                        style = MaterialTheme.typography.bodySmall,
                        color = YtmPalette.TextSecondary,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    )
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    contentPadding = PaddingValues(vertical = 4.dp),
                ) {
                    items(state.chatMessages, key = { it.id }) { msg ->
                        val isMine = msg.senderId == myId && myId.isNotEmpty()
                        val showActions = actionMsgId == msg.id
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalAlignment = if (isMine) Alignment.End else Alignment.Start,
                        ) {
                            Surface(
                                color = if (isMine) Color(0xFF3E1823) else Color(0xFF1B2127),
                                shape = RoundedCornerShape(
                                    topStart = 14.dp,
                                    topEnd = 14.dp,
                                    bottomStart = if (isMine) 14.dp else 4.dp,
                                    bottomEnd = if (isMine) 4.dp else 14.dp,
                                ),
                                border = BorderStroke(
                                    0.5.dp,
                                    if (isMine) YtmPalette.RedAccent.copy(alpha = 0.35f) else YtmPalette.Hairline,
                                ),
                                modifier = Modifier
                                    .widthIn(max = 278.dp)
                                    .combinedClickable(
                                        onClick = {
                                            actionMsgId = if (showActions) null else msg.id
                                        },
                                        onLongClick = {
                                            replyingTo = msg
                                            actionMsgId = null
                                        },
                                    ),
                            ) {
                                Column(
                                    modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp),
                                    verticalArrangement = Arrangement.spacedBy(3.dp),
                                ) {
                                    if (!isMine) {
                                        Text(
                                            text = msg.senderName,
                                            fontSize = 11.5.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = senderAccentColor(msg.senderId),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    if (!msg.replyToText.isNullOrBlank()) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(6.dp))
                                                .background(Color.Black.copy(alpha = 0.28f))
                                                .padding(horizontal = 7.dp, vertical = 4.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .width(3.dp)
                                                    .height(24.dp)
                                                    .clip(RoundedCornerShape(2.dp))
                                                    .background(YtmPalette.RedAccent)
                                            )
                                            Spacer(Modifier.width(6.dp))
                                            Column {
                                                Text(
                                                    text = msg.replyToSender ?: "Message",
                                                    fontSize = 10.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = Color.White.copy(alpha = 0.85f),
                                                    maxLines = 1,
                                                )
                                                Text(
                                                    text = msg.replyToText,
                                                    fontSize = 11.sp,
                                                    color = YtmPalette.TextSecondary,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            }
                                        }
                                    }
                                    Text(
                                        text = msg.text,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = Color.White,
                                    )
                                    Row(
                                        modifier = Modifier.align(Alignment.End),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                                    ) {
                                        Text(
                                            text = formatMsgTime(msg.sentAtMs),
                                            fontSize = 10.sp,
                                            color = Color.White.copy(alpha = 0.55f),
                                        )
                                        if (isMine) {
                                            Icon(
                                                imageVector = Icons.Default.Done,
                                                contentDescription = null,
                                                tint = Color(0xFF7DD3FC),
                                                modifier = Modifier.size(12.dp),
                                            )
                                        }
                                    }
                                }
                            }

                            // Reaction pills
                            if (msg.reactions.isNotEmpty()) {
                                val grouped = msg.reactions.values.groupingBy { it }.eachCount()
                                Row(
                                    modifier = Modifier.padding(top = 2.dp, start = 4.dp, end = 4.dp),
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    grouped.forEach { (emoji, count) ->
                                        val mineReacted = msg.reactions[myId] == emoji
                                        Surface(
                                            onClick = {
                                                onReact(msg.id, if (mineReacted) null else emoji)
                                            },
                                            color = if (mineReacted) YtmPalette.RedAccent.copy(alpha = 0.25f) else YtmPalette.SurfaceElevated,
                                            shape = RoundedCornerShape(999.dp),
                                            border = BorderStroke(0.5.dp, YtmPalette.Hairline),
                                        ) {
                                            Text(
                                                text = if (count > 1) "$emoji $count" else emoji,
                                                fontSize = 11.sp,
                                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                            )
                                        }
                                    }
                                }
                            }

                            // Tap quick-action bar (Reply + Emoji reactions)
                            if (showActions) {
                                Surface(
                                    color = Color(0xFF20262D),
                                    shape = RoundedCornerShape(999.dp),
                                    border = BorderStroke(1.dp, YtmPalette.GlassChipBorder),
                                    modifier = Modifier.padding(top = 4.dp),
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                                    ) {
                                        QUICK_REACTIONS.forEach { emoji ->
                                            val mineReacted = msg.reactions[myId] == emoji
                                            Box(
                                                modifier = Modifier
                                                    .clip(CircleShape)
                                                    .clickable {
                                                        onReact(msg.id, if (mineReacted) null else emoji)
                                                        actionMsgId = null
                                                    }
                                                    .padding(horizontal = 6.dp, vertical = 4.dp),
                                            ) {
                                                Text(text = emoji, fontSize = 16.sp)
                                            }
                                        }
                                        IconButton(
                                            onClick = {
                                                replyingTo = msg
                                                actionMsgId = null
                                            },
                                            modifier = Modifier.size(30.dp),
                                        ) {
                                            Icon(
                                                imageVector = Icons.AutoMirrored.Filled.Reply,
                                                contentDescription = "Reply",
                                                tint = Color.White,
                                                modifier = Modifier.size(16.dp),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Typing indicator
        if (state.typingUsers.isNotEmpty()) {
            val label = when (state.typingUsers.size) {
                1 -> "${state.typingUsers[0]} is typing…"
                else -> "${state.typingUsers.joinToString(", ")} are typing…"
            }
            Text(
                text = label,
                fontSize = 11.5.sp,
                color = Color(0xFF4ADE80),
                modifier = Modifier.padding(horizontal = 6.dp),
            )
        }

        // Reply preview bar
        replyingTo?.let { target ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(YtmPalette.SurfaceElevated)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .width(3.dp)
                        .height(28.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(YtmPalette.RedAccent)
                )
                Spacer(Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Replying to ${target.senderName}",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White,
                    )
                    Text(
                        text = target.text,
                        fontSize = 12.sp,
                        color = YtmPalette.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(
                    onClick = { replyingTo = null },
                    modifier = Modifier.size(28.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Cancel reply",
                        tint = YtmPalette.TextSecondary,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }

        // Composer row
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            TextField(
                value = draft,
                onValueChange = {
                    draft = it.take(1000)
                    if (draft.isNotBlank()) onTyping()
                },
                placeholder = { Text("Message room…", color = YtmPalette.TextSecondary) },
                maxLines = 3,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(
                    onSend = {
                        if (draft.isNotBlank()) {
                            onSend(draft, replyingTo)
                            draft = ""
                            replyingTo = null
                        }
                    }
                ),
                shape = RoundedCornerShape(24.dp),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = YtmPalette.SurfaceElevated,
                    unfocusedContainerColor = YtmPalette.SurfaceElevated,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                    focusedTextColor = Color.White,
                    unfocusedTextColor = Color.White,
                ),
                modifier = Modifier
                    .weight(1f)
                    .border(1.dp, YtmPalette.Hairline, RoundedCornerShape(24.dp)),
            )
            Box(
                modifier = Modifier
                    .size(46.dp)
                    .clip(CircleShape)
                    .background(if (draft.isNotBlank()) Color.White else YtmPalette.GlassChip)
                    .clickable(enabled = draft.isNotBlank()) {
                        onSend(draft, replyingTo)
                        draft = ""
                        replyingTo = null
                    },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.Send,
                    contentDescription = "Send",
                    tint = if (draft.isNotBlank()) YtmPalette.CanvasBase else YtmPalette.TextSecondary,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}
