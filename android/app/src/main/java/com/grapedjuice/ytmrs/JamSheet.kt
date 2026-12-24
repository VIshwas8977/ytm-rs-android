package com.grapedjuice.ytmrs

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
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
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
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
        containerColor = Color(0xFF0E1115),
        contentColor = YtmPalette.TextPrimary,
        dragHandle = {
            Box(
                modifier = Modifier
                    .padding(top = 10.dp, bottom = 6.dp)
                    .width(36.dp)
                    .height(4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(Color.White.copy(alpha = 0.22f))
            )
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 16.dp)
                .padding(bottom = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // Compact polished header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(
                            if (state.isActive) YtmPalette.RedAccent.copy(alpha = 0.18f) else YtmPalette.GlassChip
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Default.Group,
                        contentDescription = null,
                        tint = if (state.isActive) YtmPalette.RedAccent else Color.White,
                        modifier = Modifier.size(18.dp),
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = if (state.isActive) "Jam · ${state.code.orEmpty()}" else "Listen together",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                        )
                        if (state.status == JamConnectionStatus.CONNECTED) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(Color(0xFF4ADE80))
                            )
                        }
                    }
                    val subtitle = when (state.status) {
                        JamConnectionStatus.IDLE -> "Sync songs & chat privately with friends."
                        JamConnectionStatus.CONNECTING -> "Connecting…"
                        JamConnectionStatus.RECONNECTING -> "Reconnecting…"
                        JamConnectionStatus.CONNECTED -> {
                            val role = if (state.isHost) "Host" else "Following host"
                            "$role · ${state.members.size.coerceAtLeast(1)} listening"
                        }
                    }
                    Text(
                        text = subtitle,
                        fontSize = 12.sp,
                        color = YtmPalette.TextSecondary,
                    )
                }
                IconButton(onClick = onDismiss, modifier = Modifier.size(32.dp)) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Close",
                        tint = YtmPalette.TextSecondary,
                        modifier = Modifier.size(18.dp),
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
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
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
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                )

                Surface(
                    color = Color(0xFF171B20),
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
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("Start a jam", fontWeight = FontWeight.SemiBold)
                        }
                    }
                }

                Surface(
                    color = Color(0xFF171B20),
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
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        FilledTonalButton(
                            onClick = {
                                onUpdateDisplayName(nameInput)
                                onJoinJam(joinCodeInput)
                            },
                            enabled = joinCodeInput.isNotBlank(),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("Join jam", fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            } else {
                // Sleek compact Room | Chat switcher
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0xFF191E24))
                        .padding(3.dp),
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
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
        shape = RoundedCornerShape(8.dp),
        modifier = modifier,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 6.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                fontSize = 13.sp,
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
            color = Color(0xFF171B20),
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
                        shape = RoundedCornerShape(10.dp),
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
                        shape = RoundedCornerShape(10.dp),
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
                color = Color(0xFF171B20),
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
                modifier = Modifier.padding(horizontal = 2.dp),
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
                            .background(Color(0xFF171B20))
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
                                color = if (isMemberHost) Color.White else YtmPalette.CanvasBase,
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
                            Surface(
                                color = YtmPalette.RedAccent.copy(alpha = 0.16f),
                                shape = RoundedCornerShape(999.dp),
                            ) {
                                Text(
                                    text = "Host",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = YtmPalette.RedAccent,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                )
                            }
                        }
                    }
                }
            }
        }

        OutlinedButton(
            onClick = onLeaveOrEnd,
            border = BorderStroke(1.dp, YtmPalette.CoralAccent.copy(alpha = 0.55f)),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = YtmPalette.CoralAccent),
            shape = RoundedCornerShape(10.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                text = if (state.isHost) "End jam" else "Leave jam",
                fontWeight = FontWeight.SemiBold,
            )
        }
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
    val scope = rememberCoroutineScope()
    val myChatId = state.chatClientId.ifEmpty { state.youId.orEmpty() }

    val isAtBottom by remember {
        derivedStateOf {
            val total = listState.layoutInfo.totalItemsCount
            val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            total == 0 || lastVisible >= total - 2
        }
    }

    LaunchedEffect(state.chatMessages.size) {
        if (state.chatMessages.isNotEmpty()) {
            listState.animateScrollToItem(state.chatMessages.lastIndex)
        }
    }

    val myBubbleBrush = remember {
        Brush.linearGradient(
            listOf(Color(0xFF4D1A29), Color(0xFF36121D))
        )
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .fillMaxHeight(0.68f),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        // Subtle ephemeral privacy pill
        Row(
            modifier = Modifier
                .align(Alignment.CenterHorizontally)
                .clip(RoundedCornerShape(999.dp))
                .background(Color(0xFF171C22))
                .padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Icon(
                imageVector = Icons.Default.Lock,
                contentDescription = null,
                tint = Color(0xFF4ADE80),
                modifier = Modifier.size(11.dp),
            )
            Text(
                text = "E2E encrypted · RAM only · Clears after 1h",
                fontSize = 10.5.sp,
                color = YtmPalette.TextSecondary,
            )
        }

        // Messages container with subtle scroll-to-bottom button
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            if (state.chatMessages.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = "Say hi to your jam room 👋",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = YtmPalette.TextPrimary,
                        )
                        Text(
                            text = "Messages auto-delete after 1 hour\nand are never stored on your phone.",
                            style = MaterialTheme.typography.bodySmall,
                            color = YtmPalette.TextSecondary,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(top = 4.dp, bottom = 6.dp),
                ) {
                    itemsIndexed(
                        state.chatMessages,
                        key = { _, msg -> msg.id },
                    ) { idx, msg ->
                        val isMine = msg.isMine ||
                            (myChatId.isNotEmpty() && msg.senderId == myChatId) ||
                            (!state.youId.isNullOrEmpty() && msg.senderId == state.youId)
                        val prev = state.chatMessages.getOrNull(idx - 1)
                        val next = state.chatMessages.getOrNull(idx + 1)
                        val prevSameSender = prev != null &&
                            ((prev.isMine || prev.senderId == myChatId) == isMine) &&
                            prev.senderId == msg.senderId
                        val nextSameSender = next != null &&
                            ((next.isMine || next.senderId == myChatId) == isMine) &&
                            next.senderId == msg.senderId
                        val showActions = actionMsgId == msg.id

                        val bubbleShape = RoundedCornerShape(
                            topStart = if (!isMine && prevSameSender) 6.dp else 16.dp,
                            topEnd = if (isMine && prevSameSender) 6.dp else 16.dp,
                            bottomStart = if (!isMine && !nextSameSender) 4.dp else 16.dp,
                            bottomEnd = if (isMine && !nextSameSender) 4.dp else 16.dp,
                        )

                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = if (prevSameSender) 2.dp else 8.dp),
                            horizontalAlignment = if (isMine) Alignment.End else Alignment.Start,
                        ) {
                            Row(
                                verticalAlignment = Alignment.Bottom,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                if (!isMine) {
                                    if (!nextSameSender) {
                                        Box(
                                            modifier = Modifier
                                                .size(26.dp)
                                                .clip(CircleShape)
                                                .background(senderAccentColor(msg.senderId)),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Text(
                                                text = msg.senderName.firstOrNull()?.uppercaseChar()?.toString() ?: "?",
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = YtmPalette.CanvasBase,
                                            )
                                        }
                                    } else {
                                        Spacer(Modifier.width(26.dp))
                                    }
                                }

                                Box(
                                    modifier = Modifier
                                        .widthIn(min = 68.dp, max = 278.dp)
                                        .clip(bubbleShape)
                                        .then(
                                            if (isMine) Modifier.background(myBubbleBrush)
                                            else Modifier.background(Color(0xFF1D232A))
                                        )
                                        .combinedClickable(
                                            onClick = { actionMsgId = if (showActions) null else msg.id },
                                            onLongClick = {
                                                replyingTo = msg
                                                actionMsgId = null
                                            },
                                        )
                                        .padding(horizontal = 11.dp, vertical = 7.dp),
                                ) {
                                    Column(
                                        modifier = Modifier.width(IntrinsicSize.Max),
                                        verticalArrangement = Arrangement.spacedBy(2.dp),
                                    ) {
                                        if (!isMine && !prevSameSender) {
                                            Text(
                                                text = msg.senderName,
                                                fontSize = 11.sp,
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
                                                    .padding(bottom = 2.dp)
                                                    .clip(RoundedCornerShape(6.dp))
                                                    .background(Color.Black.copy(alpha = 0.28f))
                                                    .padding(horizontal = 7.dp, vertical = 4.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                Box(
                                                    modifier = Modifier
                                                        .width(2.5.dp)
                                                        .height(22.dp)
                                                        .clip(RoundedCornerShape(2.dp))
                                                        .background(YtmPalette.RedAccent)
                                                )
                                                Spacer(Modifier.width(6.dp))
                                                Column {
                                                    Text(
                                                        text = msg.replyToSender ?: "Message",
                                                        fontSize = 10.sp,
                                                        fontWeight = FontWeight.SemiBold,
                                                        color = Color.White.copy(alpha = 0.9f),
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
                                            fontSize = 14.5.sp,
                                            lineHeight = 19.sp,
                                            color = Color.White,
                                        )
                                        Row(
                                            modifier = Modifier.align(Alignment.End),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(3.dp),
                                        ) {
                                            Text(
                                                text = formatMsgTime(msg.sentAtMs),
                                                fontSize = 9.5.sp,
                                                color = Color.White.copy(alpha = 0.55f),
                                            )
                                            if (isMine) {
                                                Icon(
                                                    imageVector = Icons.Default.DoneAll,
                                                    contentDescription = null,
                                                    tint = Color(0xFF7DD3FC),
                                                    modifier = Modifier.size(12.dp),
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            // Reaction pills
                            if (msg.reactions.isNotEmpty()) {
                                val grouped = msg.reactions.values.groupingBy { it }.eachCount()
                                Row(
                                    modifier = Modifier.padding(
                                        top = 2.dp,
                                        start = if (isMine) 0.dp else 36.dp,
                                        end = if (isMine) 4.dp else 0.dp,
                                    ),
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    grouped.forEach { (emoji, count) ->
                                        val mineReacted = msg.reactions[myChatId] == emoji
                                        Surface(
                                            onClick = { onReact(msg.id, if (mineReacted) null else emoji) },
                                            color = if (mineReacted) YtmPalette.RedAccent.copy(alpha = 0.25f) else Color(0xFF1F252C),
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

                            // Quick reaction + reply toolbar on tap
                            if (showActions) {
                                Surface(
                                    color = Color(0xFF222830),
                                    shape = RoundedCornerShape(999.dp),
                                    border = BorderStroke(1.dp, YtmPalette.GlassChipBorder),
                                    modifier = Modifier.padding(
                                        top = 4.dp,
                                        start = if (isMine) 0.dp else 34.dp,
                                    ),
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                                    ) {
                                        QUICK_REACTIONS.forEach { emoji ->
                                            val mineReacted = msg.reactions[myChatId] == emoji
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

                    if (state.typingUsers.isNotEmpty()) {
                        item(key = "typing_indicator") {
                            TypingBubbleRow(names = state.typingUsers)
                        }
                    }
                }
            }

            // Floating jump-to-bottom button when scrolled up
            androidx.compose.animation.AnimatedVisibility(
                visible = !isAtBottom && state.chatMessages.isNotEmpty(),
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 6.dp, bottom = 6.dp),
            ) {
                Surface(
                    onClick = {
                        scope.launch {
                            listState.animateScrollToItem(state.chatMessages.lastIndex)
                        }
                    },
                    shape = CircleShape,
                    color = Color(0xFF232A32),
                    border = BorderStroke(1.dp, YtmPalette.Hairline),
                    modifier = Modifier.size(34.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Default.KeyboardArrowDown,
                            contentDescription = "Scroll to latest",
                            tint = Color.White,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
        }

        // Reply preview bar
        replyingTo?.let { target ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0xFF191F26))
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .width(3.dp)
                        .height(26.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(YtmPalette.RedAccent)
                )
                Spacer(Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (target.isMine) "Replying to yourself" else "Replying to ${target.senderName}",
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

        // Sleek WhatsApp-style composer
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 2.dp),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            TextField(
                value = draft,
                onValueChange = {
                    draft = it.take(1000)
                    if (draft.isNotBlank()) onTyping()
                },
                placeholder = {
                    Text(
                        text = "Message",
                        color = YtmPalette.TextSecondary,
                        fontSize = 15.sp,
                    )
                },
                maxLines = 4,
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
                    focusedContainerColor = Color(0xFF1B2128),
                    unfocusedContainerColor = Color(0xFF1B2128),
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                    focusedTextColor = Color.White,
                    unfocusedTextColor = Color.White,
                    cursorColor = Color.White,
                ),
                modifier = Modifier.weight(1f),
            )
            Box(
                modifier = Modifier
                    .padding(bottom = 4.dp)
                    .size(46.dp)
                    .clip(CircleShape)
                    .background(if (draft.isNotBlank()) Color.White else Color(0xFF232930))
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

@Composable
private fun TypingBubbleRow(names: List<String>) {
    val label = if (names.size == 1) names[0] else "${names.size} people"
    val transition = rememberInfiniteTransition(label = "jam_typing")
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Spacer(Modifier.width(26.dp))
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(16.dp))
                .background(Color(0xFF1D232A))
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            repeat(3) { idx ->
                val alpha by transition.animateFloat(
                    initialValue = 0.25f,
                    targetValue = 1.0f,
                    animationSpec = infiniteRepeatable(
                        animation = tween(durationMillis = 550, delayMillis = idx * 140),
                        repeatMode = RepeatMode.Reverse,
                    ),
                    label = "typing_dot_$idx",
                )
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = alpha))
                )
            }
            Spacer(Modifier.width(4.dp))
            Text(
                text = label,
                fontSize = 11.sp,
                color = YtmPalette.TextSecondary,
            )
        }
    }
}
