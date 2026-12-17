package com.ytm.mobile.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ExitToApp
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PrivacyTip
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ytm.mobile.data.AppStrings
import com.ytm.mobile.playback.SyncConnectionStatus
import com.ytm.mobile.playback.SyncFeedbackMessage
import com.ytm.mobile.playback.SyncMemberUi
import com.ytm.mobile.playback.SyncPlayManager
import com.ytm.mobile.playback.SyncPlayMetrics
import com.ytm.mobile.playback.SyncPlayUiState
import com.ytm.mobile.ui.theme.YtmColors
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.abs

private val SyncGreen = Color(0xFF34D399)
private val SyncAmber = Color(0xFFFBBF24)
private val SyncRedBg = Color(0x2EFF5252)
private val SyncRedText = Color(0xFFFF7A7A)
private val SyncCardColor = Color(0xFF1A1A1A)
private val SyncSheetColor = Color(0xFF101010)

fun resolveSyncFeedback(strings: AppStrings, feedback: SyncFeedbackMessage): String {
    if (feedback.localeKey.isNotBlank()) {
        val pairs = feedback.args.entries.map { it.key to it.value }.toTypedArray()
        val resolved = strings.get(feedback.localeKey, *pairs)
        if (resolved != feedback.localeKey) return resolved
    }
    return feedback.rawFallback ?: feedback.localeKey
}

private fun formatServerHost(url: String): String {
    val clean = url.trim().ifEmpty { SyncPlayManager.defaultRelayServerUrl() }
    return clean
        .removePrefix("wss://")
        .removePrefix("ws://")
        .removePrefix("https://")
        .removePrefix("http://")
        .trimEnd('/')
}

/**
 * Isolated leaf indicator badge shown on MiniPlayerBar and NowPlayingScreen.
 * Collects [syncStateFlow] strictly inside this small composable so parent screens never recompose.
 */
@Composable
fun SyncPlayStatusPill(
    syncStateFlow: StateFlow<SyncPlayUiState>,
    onClick: () -> Unit,
    compact: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val syncState by syncStateFlow.collectAsStateWithLifecycle()
    if (!syncState.isActive) return

    val dotColor = when (syncState.status) {
        SyncConnectionStatus.CONNECTED -> SyncGreen
        SyncConnectionStatus.CONNECTING, SyncConnectionStatus.RECONNECTING -> SyncAmber
        else -> YtmColors.TextSecondary
    }
    val label = when {
        syncState.roomCode.isNotBlank() -> tr("mobile-sync-pill-label", "code" to syncState.roomCode)
        syncState.status == SyncConnectionStatus.RECONNECTING -> tr("mobile-sync-reconnecting-badge")
        else -> tr("mobile-sync-connecting-badge")
    }

    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(50),
        color = Color(0x36000000),
        border = BorderStroke(0.75.dp, dotColor.copy(alpha = 0.55f)),
        modifier = modifier,
    ) {
        Row(
            modifier = Modifier.padding(
                horizontal = if (compact) 8.dp else 12.dp,
                vertical = if (compact) 3.dp else 5.dp,
            ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(if (compact) 6.dp else 7.dp)
                    .clip(CircleShape)
                    .background(dotColor),
            )
            Spacer(modifier = Modifier.width(if (compact) 5.dp else 6.dp))
            Text(
                text = label,
                color = YtmColors.White,
                fontSize = if (compact) 10.sp else 12.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * Isolated top-bar icon button with live green/amber indicator dot for [HomeScreen].
 */
@Composable
fun SyncPlayTopBarIcon(
    syncStateFlow: StateFlow<SyncPlayUiState>,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val syncState by syncStateFlow.collectAsStateWithLifecycle()
    val dotColor = when (syncState.status) {
        SyncConnectionStatus.CONNECTED -> SyncGreen
        SyncConnectionStatus.CONNECTING, SyncConnectionStatus.RECONNECTING -> SyncAmber
        else -> null
    }

    Box(
        modifier = modifier
            .size(44.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = Icons.Rounded.Groups,
            contentDescription = tr("nav-listen-together"),
            tint = if (dotColor != null) dotColor else YtmColors.White,
            modifier = Modifier.size(23.dp),
        )
        if (dotColor != null) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 8.dp, end = 8.dp)
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(dotColor),
            )
        }
    }
}

/**
 * Isolated Sync Play action pill for [NowPlayingScreen]'s horizontal action bar.
 */
@Composable
fun SyncPlayActionPill(
    syncStateFlow: StateFlow<SyncPlayUiState>,
    onClick: () -> Unit,
) {
    val syncState by syncStateFlow.collectAsStateWithLifecycle()
    val active = syncState.isActive
    val dotColor = when (syncState.status) {
        SyncConnectionStatus.CONNECTED -> SyncGreen
        SyncConnectionStatus.CONNECTING, SyncConnectionStatus.RECONNECTING -> SyncAmber
        else -> null
    }
    val label = if (active && syncState.roomCode.isNotBlank()) {
        tr("mobile-sync-pill-label", "code" to syncState.roomCode)
    } else {
        tr("nav-listen-together")
    }

    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(50),
        color = if (active) Color(0x36FFFFFF) else Color(0x1EFFFFFF),
        border = if (dotColor != null) BorderStroke(0.8.dp, dotColor.copy(alpha = 0.65f)) else null,
        modifier = Modifier.height(38.dp),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 15.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (dotColor != null) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(dotColor),
                )
            } else {
                Icon(
                    imageVector = Icons.Rounded.Groups,
                    contentDescription = null,
                    tint = YtmColors.White,
                    modifier = Modifier.size(18.dp),
                )
            }
            Spacer(modifier = Modifier.width(7.dp))
            Text(
                text = label,
                color = YtmColors.White,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SyncPlayBottomSheet(
    syncStateFlow: StateFlow<SyncPlayUiState>,
    metricsFlow: StateFlow<SyncPlayMetrics>,
    savedDisplayName: String,
    configuredServerUrl: String,
    onDismiss: () -> Unit,
    onCreateRoom: (displayName: String, allowGuestControl: Boolean, allowGuestQueue: Boolean) -> Unit,
    onJoinRoom: (codeOrLink: String, displayName: String) -> Unit,
    onLeaveRoom: (endRoom: Boolean) -> Unit,
    onUpdatePermissions: (allowGuestControl: Boolean, allowGuestQueue: Boolean) -> Unit,
    onForceResync: () -> Unit,
    onClearError: () -> Unit,
    onOpenSettings: () -> Unit,
    onShowToast: (String) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val syncState by syncStateFlow.collectAsStateWithLifecycle()

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = SyncSheetColor,
        contentColor = YtmColors.White,
        dragHandle = null,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp, vertical = 16.dp),
        ) {
            // Drag handle pill
            Box(
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .width(36.dp)
                    .height(4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(Color(0x44FFFFFF)),
            )
            Spacer(modifier = Modifier.height(14.dp))

            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(Color(0x1EFFFFFF)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Groups,
                        contentDescription = null,
                        tint = YtmColors.White,
                        modifier = Modifier.size(21.dp),
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = tr("nav-listen-together"),
                        color = YtmColors.White,
                        fontSize = 19.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = tr("mobile-sync-play"),
                        color = YtmColors.TextSecondary,
                        fontSize = 12.sp,
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            if (syncState.isActive) {
                SyncActiveRoomContent(
                    syncState = syncState,
                    metricsFlow = metricsFlow,
                    onUpdatePermissions = onUpdatePermissions,
                    onForceResync = onForceResync,
                    onLeaveRoom = onLeaveRoom,
                    onShowToast = onShowToast,
                )
            } else {
                SyncLobbyContent(
                    syncState = syncState,
                    savedDisplayName = savedDisplayName,
                    configuredServerUrl = configuredServerUrl,
                    onCreateRoom = onCreateRoom,
                    onJoinRoom = onJoinRoom,
                    onClearError = onClearError,
                    onOpenSettings = {
                        onDismiss()
                        onOpenSettings()
                    },
                )
            }

            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}

@Composable
private fun SyncLobbyContent(
    syncState: SyncPlayUiState,
    savedDisplayName: String,
    configuredServerUrl: String,
    onCreateRoom: (String, Boolean, Boolean) -> Unit,
    onJoinRoom: (String, String) -> Unit,
    onClearError: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val strings = appStrings()
    var displayName by rememberSaveable(savedDisplayName) { mutableStateOf(savedDisplayName) }
    var roomCodeInput by rememberSaveable { mutableStateOf("") }
    // Default ON for bidirectional sync out of the box (host can toggle before or during room)
    var allowGuestControl by rememberSaveable { mutableStateOf(true) }
    var allowGuestQueue by rememberSaveable { mutableStateOf(true) }

    Text(
        text = tr("jam-intro"),
        color = YtmColors.TextSecondary,
        fontSize = 13.sp,
        lineHeight = 18.sp,
    )

    Spacer(modifier = Modifier.height(14.dp))

    // Display Name Card
    SyncCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = Icons.Rounded.Person,
                contentDescription = null,
                tint = YtmColors.White,
                modifier = Modifier.size(18.dp),
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = tr("jam-name"),
                color = YtmColors.White,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = tr("jam-name-desc"),
            color = YtmColors.TextSecondary,
            fontSize = 12.sp,
        )
        Spacer(modifier = Modifier.height(10.dp))
        OutlinedTextField(
            value = displayName,
            onValueChange = { if (it.length <= 32) displayName = it },
            placeholder = {
                Text(text = tr("jam-guest"), color = YtmColors.TextMuted)
            },
            singleLine = true,
            colors = syncTextFieldColors(),
            shape = RoundedCornerShape(10.dp),
            modifier = Modifier.fillMaxWidth(),
        )
    }

    Spacer(modifier = Modifier.height(12.dp))

    // Create Room / Host Card
    SyncCard {
        Text(
            text = tr("jam-host-session"),
            color = YtmColors.White,
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold,
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = tr("jam-host-desc"),
            color = YtmColors.TextSecondary,
            fontSize = 12.sp,
            lineHeight = 17.sp,
        )
        Spacer(modifier = Modifier.height(12.dp))

        SyncPermissionToggleRow(
            title = tr("jam-allow-control"),
            subtitle = tr("jam-allow-control-desc"),
            checked = allowGuestControl,
            onCheckedChange = { allowGuestControl = it },
        )
        HorizontalDivider(
            thickness = 0.5.dp,
            color = YtmColors.Divider,
            modifier = Modifier.padding(vertical = 8.dp),
        )
        SyncPermissionToggleRow(
            title = tr("jam-allow-add"),
            subtitle = tr("jam-allow-add-desc"),
            checked = allowGuestQueue,
            onCheckedChange = { allowGuestQueue = it },
        )

        Spacer(modifier = Modifier.height(14.dp))

        Surface(
            onClick = { onCreateRoom(displayName, allowGuestControl, allowGuestQueue) },
            shape = RoundedCornerShape(50),
            color = YtmColors.White,
            modifier = Modifier
                .fillMaxWidth()
                .height(44.dp),
        ) {
            Row(
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Groups,
                    contentDescription = null,
                    tint = YtmColors.Black,
                    modifier = Modifier.size(19.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = tr("jam-start"),
                    color = YtmColors.Black,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }

    Spacer(modifier = Modifier.height(12.dp))

    // Join Room Card
    SyncCard {
        Text(
            text = tr("jam-join-session"),
            color = YtmColors.White,
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold,
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = tr("jam-join-desc"),
            color = YtmColors.TextSecondary,
            fontSize = 12.sp,
            lineHeight = 17.sp,
        )
        Spacer(modifier = Modifier.height(12.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = roomCodeInput,
                onValueChange = {
                    roomCodeInput = it
                    if (syncState.errorFeedback != null) onClearError()
                },
                placeholder = {
                    Text(
                        text = tr("mobile-sync-code-placeholder"),
                        color = YtmColors.TextMuted,
                        fontSize = 13.sp,
                    )
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Characters,
                    imeAction = ImeAction.Go,
                ),
                keyboardActions = KeyboardActions(
                    onGo = {
                        if (roomCodeInput.isNotBlank()) {
                            onJoinRoom(roomCodeInput, displayName)
                        }
                    },
                ),
                colors = syncTextFieldColors(),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.weight(1f),
            )
            Spacer(modifier = Modifier.width(10.dp))
            Surface(
                onClick = { onJoinRoom(roomCodeInput, displayName) },
                enabled = roomCodeInput.isNotBlank(),
                shape = RoundedCornerShape(50),
                color = if (roomCodeInput.isNotBlank()) YtmColors.White else Color(0x33FFFFFF),
                modifier = Modifier.height(52.dp),
            ) {
                Box(
                    modifier = Modifier.padding(horizontal = 20.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = tr("jam-join-button"),
                        color = if (roomCodeInput.isNotBlank()) YtmColors.Black else Color(0x77FFFFFF),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }

        val err = syncState.errorFeedback
        if (err != null) {
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = resolveSyncFeedback(strings, err),
                color = SyncRedText,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
            )
        }
    }

    Spacer(modifier = Modifier.height(12.dp))

    // Privacy & Relay Server Transparency Notice (PRIVACY.md)
    SyncPrivacyFooterCard(
        serverHost = formatServerHost(configuredServerUrl),
        onChangeServer = onOpenSettings,
    )
}

@Composable
private fun SyncActiveRoomContent(
    syncState: SyncPlayUiState,
    metricsFlow: StateFlow<SyncPlayMetrics>,
    onUpdatePermissions: (Boolean, Boolean) -> Unit,
    onForceResync: () -> Unit,
    onLeaveRoom: (Boolean) -> Unit,
    onShowToast: (String) -> Unit,
) {
    val context = LocalContext.current
    val strings = appStrings()

    val copyCode: () -> Unit = {
        val cm = context.getSystemService(ClipboardManager::class.java)
        cm?.setPrimaryClip(ClipData.newPlainText("Sync Play Code", syncState.roomCode))
        onShowToast(strings.get("jam-code-copied"))
    }

    val copyLink: () -> Unit = {
        val cm = context.getSystemService(ClipboardManager::class.java)
        cm?.setPrimaryClip(ClipData.newPlainText("Sync Play Link", syncState.shareUrl))
        onShowToast(strings.get("status-link-copied"))
    }

    val shareRoom: () -> Unit = {
        val text = strings.get(
            "mobile-sync-share-text",
            "code" to syncState.roomCode,
            "link" to syncState.shareUrl,
        )
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
        runCatching {
            context.startActivity(Intent.createChooser(sendIntent, strings.get("nav-listen-together")))
        }
    }

    // Room Code & Live Sync Accuracy Hero Card
    SyncCard {
        Text(
            text = tr(if (syncState.isHost) "jam-share-code" else "jam-you-joined"),
            color = YtmColors.TextSecondary,
            fontSize = 12.sp,
        )
        Spacer(modifier = Modifier.height(8.dp))

        val spacedCode = remember(syncState.roomCode) {
            syncState.roomCode.toCharArray().joinToString(" ")
        }
        Text(
            text = spacedCode.ifBlank { "— — — — — —" },
            color = YtmColors.White,
            fontSize = 32.sp,
            fontWeight = FontWeight.ExtraBold,
            fontFamily = FontFamily.Monospace,
            letterSpacing = 2.sp,
        )

        Spacer(modifier = Modifier.height(10.dp))

        // Isolated leaf composable for live connection dot + RTT / drift readout
        SyncLiveMetricsRow(
            status = syncState.status,
            isHost = syncState.isHost,
            metricsFlow = metricsFlow,
        )

        Spacer(modifier = Modifier.height(14.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Surface(
                onClick = copyCode,
                shape = RoundedCornerShape(50),
                color = YtmColors.White,
                modifier = Modifier
                    .weight(1f)
                    .height(40.dp),
            ) {
                Row(
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ContentCopy,
                        contentDescription = null,
                        tint = YtmColors.Black,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = tr("jam-copy-code"),
                        color = YtmColors.Black,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }

            Surface(
                onClick = shareRoom,
                shape = RoundedCornerShape(50),
                color = Color(0x26FFFFFF),
                modifier = Modifier
                    .weight(1f)
                    .height(40.dp),
            ) {
                Row(
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Share,
                        contentDescription = null,
                        tint = YtmColors.White,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = tr("mobile-sync-share-button"),
                        color = YtmColors.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }

            Surface(
                onClick = copyLink,
                shape = CircleShape,
                color = Color(0x1EFFFFFF),
                modifier = Modifier.size(40.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.Link,
                        contentDescription = tr("ui-copy-link"),
                        tint = YtmColors.White,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }

    Spacer(modifier = Modifier.height(12.dp))

    // Permissions Card
    SyncCard {
        Text(
            text = tr("mobile-sync-permissions"),
            color = YtmColors.White,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
        )
        Spacer(modifier = Modifier.height(10.dp))

        if (syncState.isHost) {
            SyncPermissionToggleRow(
                title = tr("jam-allow-control"),
                subtitle = tr("jam-allow-control-desc"),
                checked = syncState.allowGuestControl,
                onCheckedChange = { onUpdatePermissions(it, syncState.allowGuestQueue) },
            )
            HorizontalDivider(
                thickness = 0.5.dp,
                color = YtmColors.Divider,
                modifier = Modifier.padding(vertical = 8.dp),
            )
            SyncPermissionToggleRow(
                title = tr("jam-allow-add"),
                subtitle = tr("jam-allow-add-desc"),
                checked = syncState.allowGuestQueue,
                onCheckedChange = { onUpdatePermissions(syncState.allowGuestControl, it) },
            )
        } else {
            val permDesc = when {
                syncState.allowGuestQueue && syncState.allowGuestControl -> tr("jam-guest-can-do-both")
                syncState.allowGuestQueue -> tr("jam-guest-can-add")
                syncState.allowGuestControl -> tr("jam-guest-can-control")
                else -> tr("jam-host-controls")
            }
            Text(
                text = tr("jam-follow-host"),
                color = YtmColors.White,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(modifier = Modifier.height(3.dp))
            Text(
                text = permDesc,
                color = YtmColors.TextSecondary,
                fontSize = 12.sp,
                lineHeight = 17.sp,
            )
        }
    }

    Spacer(modifier = Modifier.height(12.dp))

    // Active Participants Card
    SyncCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = tr("jam-people"),
                color = YtmColors.White,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = trPlural("mobile-sync-members-plural", syncState.members.size),
                color = YtmColors.TextSecondary,
                fontSize = 12.sp,
            )
        }
        Spacer(modifier = Modifier.height(10.dp))

        syncState.members.forEachIndexed { idx, member ->
            if (idx > 0) {
                HorizontalDivider(
                    thickness = 0.5.dp,
                    color = YtmColors.Divider,
                    modifier = Modifier.padding(vertical = 6.dp),
                )
            }
            SyncMemberRow(member = member)
        }
    }

    Spacer(modifier = Modifier.height(12.dp))

    // Force Resync & Leave / End Buttons
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Surface(
            onClick = onForceResync,
            shape = RoundedCornerShape(50),
            color = Color(0x22FFFFFF),
            border = BorderStroke(0.75.dp, Color(0x33FFFFFF)),
            modifier = Modifier
                .weight(1f)
                .height(44.dp),
        ) {
            Row(
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Sync,
                    contentDescription = null,
                    tint = YtmColors.White,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = tr("mobile-sync-resync"),
                    color = YtmColors.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        Surface(
            onClick = { onLeaveRoom(syncState.isHost) },
            shape = RoundedCornerShape(50),
            color = SyncRedBg,
            border = BorderStroke(0.75.dp, SyncRedText.copy(alpha = 0.45f)),
            modifier = Modifier
                .weight(1f)
                .height(44.dp),
        ) {
            Row(
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ExitToApp,
                    contentDescription = null,
                    tint = SyncRedText,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = tr(if (syncState.isHost) "jam-end-button" else "jam-leave-button"),
                    color = SyncRedText,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }

    if (syncState.isHost && syncState.members.size > 1) {
        Spacer(modifier = Modifier.height(4.dp))
        Box(
            modifier = Modifier.fillMaxWidth(),
            contentAlignment = Alignment.Center,
        ) {
            TextButton(onClick = { onLeaveRoom(false) }) {
                Text(
                    text = tr("mobile-sync-leave-transfer"),
                    color = YtmColors.TextSecondary,
                    fontSize = 12.sp,
                )
            }
        }
    }

    Spacer(modifier = Modifier.height(10.dp))

    SyncPrivacyFooterCard(
        serverHost = formatServerHost(syncState.serverUrl),
        onChangeServer = null,
    )
}

@Composable
private fun SyncLiveMetricsRow(
    status: SyncConnectionStatus,
    isHost: Boolean,
    metricsFlow: StateFlow<SyncPlayMetrics>,
) {
    val metrics by metricsFlow.collectAsStateWithLifecycle()
    val dotColor = when (status) {
        SyncConnectionStatus.CONNECTED -> SyncGreen
        SyncConnectionStatus.CONNECTING, SyncConnectionStatus.RECONNECTING -> SyncAmber
        else -> YtmColors.TextSecondary
    }
    val statusText = when (status) {
        SyncConnectionStatus.CONNECTED -> tr("mobile-sync-connected")
        SyncConnectionStatus.RECONNECTING -> tr("jam-reconnecting")
        SyncConnectionStatus.CONNECTING -> tr("jam-connecting")
        else -> ""
    }

    val accuracyText = when {
        status != SyncConnectionStatus.CONNECTED -> null
        !isHost && metrics.isSoftAdjusting && metrics.lastDriftMs != null ->
            tr("mobile-sync-adjusting", "ms" to abs(metrics.lastDriftMs!!))
        !isHost && metrics.lastDriftMs != null ->
            tr("mobile-sync-synced-drift", "ms" to abs(metrics.lastDriftMs!!))
        metrics.rttMs != null ->
            tr("mobile-sync-synced-rtt", "ms" to metrics.rttMs!!)
        else -> null
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Surface(
            shape = RoundedCornerShape(50),
            color = dotColor.copy(alpha = 0.16f),
            border = BorderStroke(0.6.dp, dotColor.copy(alpha = 0.45f)),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (status == SyncConnectionStatus.CONNECTING || status == SyncConnectionStatus.RECONNECTING) {
                    CircularProgressIndicator(
                        color = dotColor,
                        strokeWidth = 1.6.dp,
                        modifier = Modifier.size(10.dp),
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(dotColor),
                    )
                }
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = statusText,
                    color = dotColor,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }

        if (accuracyText != null) {
            Surface(
                shape = RoundedCornerShape(50),
                color = Color(0x1EFFFFFF),
            ) {
                Text(
                    text = accuracyText,
                    color = Color(0xDDFFFFFF),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                )
            }
        }
    }
}

@Composable
private fun SyncMemberRow(member: SyncMemberUi) {
    val youSuffix = if (member.isYou) " ${tr("mobile-sync-you-suffix")}" else ""
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = if (member.isHost) Icons.Rounded.Star else Icons.Rounded.Headphones,
            contentDescription = null,
            tint = if (member.isHost) SyncAmber else YtmColors.TextSecondary,
            modifier = Modifier.size(18.dp),
        )
        Spacer(modifier = Modifier.width(10.dp))
        Text(
            text = "${member.name}$youSuffix",
            color = YtmColors.White,
            fontSize = 14.sp,
            fontWeight = if (member.isYou || member.isHost) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Surface(
            shape = RoundedCornerShape(50),
            color = if (member.isHost) SyncAmber.copy(alpha = 0.16f) else Color(0x16FFFFFF),
        ) {
            Text(
                text = tr(if (member.isHost) "jam-host" else "mobile-sync-guest-role"),
                color = if (member.isHost) SyncAmber else YtmColors.TextSecondary,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
            )
        }
    }
}

@Composable
private fun SyncPermissionToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = YtmColors.White,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = subtitle,
                color = YtmColors.TextSecondary,
                fontSize = 12.sp,
                lineHeight = 16.sp,
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = YtmColors.Black,
                checkedTrackColor = YtmColors.White,
                uncheckedThumbColor = YtmColors.TextSecondary,
                uncheckedTrackColor = Color(0xFF2B2B2B),
            ),
        )
    }
}

@Composable
private fun SyncPrivacyFooterCard(
    serverHost: String,
    onChangeServer: (() -> Unit)?,
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = Color(0xFF141414),
        border = BorderStroke(0.5.dp, Color(0x18FFFFFF)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                Icon(
                    imageVector = Icons.Rounded.PrivacyTip,
                    contentDescription = null,
                    tint = YtmColors.TextSecondary,
                    modifier = Modifier
                        .padding(top = 1.dp)
                        .size(16.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = tr("mobile-sync-privacy-note", "server" to serverHost),
                    color = YtmColors.TextSecondary,
                    fontSize = 11.sp,
                    lineHeight = 16.sp,
                    modifier = Modifier.weight(1f),
                )
            }
            if (onChangeServer != null) {
                Spacer(modifier = Modifier.height(4.dp))
                TextButton(
                    onClick = onChangeServer,
                    modifier = Modifier.align(Alignment.End),
                ) {
                    Text(
                        text = tr("mobile-sync-change-server"),
                        color = YtmColors.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }
}

@Composable
private fun SyncCard(content: @Composable () -> Unit) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = SyncCardColor,
        border = BorderStroke(0.5.dp, Color(0x1CFFFFFF)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
        ) {
            content()
        }
    }
}

@Composable
private fun syncTextFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedTextColor = YtmColors.White,
    unfocusedTextColor = YtmColors.White,
    focusedBorderColor = YtmColors.White,
    unfocusedBorderColor = YtmColors.BorderSubtle,
    cursorColor = YtmColors.White,
    focusedContainerColor = Color(0xFF121212),
    unfocusedContainerColor = Color(0xFF121212),
)
