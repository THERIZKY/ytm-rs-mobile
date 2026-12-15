package com.ytm.mobile.ui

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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.automirrored.rounded.PlaylistPlay
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.outlined.ThumbUp
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.BedtimeOff
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.ThumbUp
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ytm.mobile.data.LocalPlaylist
import com.ytm.mobile.ffi.FfiTrack
import com.ytm.mobile.playback.SleepTimerState
import com.ytm.mobile.ui.theme.YtmColors
import kotlinx.coroutines.flow.StateFlow

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrackActionBottomSheet(
    track: FfiTrack,
    isLiked: Boolean,
    isDownloaded: Boolean,
    downloadProgress: Float?,
    canRemoveFromPlaylist: Boolean,
    onDismiss: () -> Unit,
    onPlayNext: () -> Unit,
    onAddToQueue: () -> Unit,
    onToggleLike: () -> Unit,
    onDownloadClick: () -> Unit,
    onCancelDownloadClick: () -> Unit,
    onRemoveDownloadClick: () -> Unit,
    onSaveToPlaylist: () -> Unit,
    onGoToArtist: () -> Unit,
    onOpenSleepTimer: (() -> Unit)? = null,
    onRemoveFromPlaylist: (() -> Unit)? = null,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Color(0xFF1A1A1A),
        contentColor = YtmColors.White,
        dragHandle = null,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(bottom = 16.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                YtmArtworkBox(
                    imageUrl = track.thumbnailUrl,
                    contentDescription = track.title,
                    size = 48.dp,
                    cornerRadius = 6.dp,
                )
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = track.title,
                        color = YtmColors.White,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = track.artistLine.ifBlank { tr("mobile-unknown-artist") },
                        color = YtmColors.TextSecondary,
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            HorizontalDivider(thickness = 0.5.dp, color = YtmColors.Divider)
            Spacer(modifier = Modifier.height(6.dp))

            TrackMenuActionRow(
                icon = Icons.AutoMirrored.Rounded.PlaylistPlay,
                label = tr("player-play-next"),
                onClick = {
                    onPlayNext()
                    onDismiss()
                },
            )
            TrackMenuActionRow(
                icon = Icons.AutoMirrored.Rounded.QueueMusic,
                label = tr("ui-add-queue"),
                onClick = {
                    onAddToQueue()
                    onDismiss()
                },
            )
            TrackMenuActionRow(
                icon = if (isLiked) Icons.Rounded.ThumbUp else Icons.Outlined.ThumbUp,
                label = tr(if (isLiked) "ui-unlike" else "ui-like-song"),
                onClick = {
                    onToggleLike()
                    onDismiss()
                },
            )
            TrackMenuActionRow(
                icon = Icons.AutoMirrored.Rounded.PlaylistAdd,
                label = tr("ui-add-playlist"),
                onClick = {
                    onDismiss()
                    onSaveToPlaylist()
                },
            )
            when {
                downloadProgress != null -> {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp)
                            .clickable {
                                onCancelDownloadClick()
                                onDismiss()
                            }
                            .padding(horizontal = 20.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CircularProgressIndicator(
                            progress = { downloadProgress.coerceIn(0.05f, 1f) },
                            color = YtmColors.White,
                            trackColor = Color(0x33FFFFFF),
                            strokeWidth = 2.2.dp,
                            modifier = Modifier.size(22.dp),
                        )
                        Spacer(modifier = Modifier.width(18.dp))
                        Text(
                            text = "${tr("ui-cancel-download")} (${(downloadProgress * 100).toInt()}%)",
                            color = YtmColors.White,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }

                isDownloaded -> {
                    TrackMenuActionRow(
                        icon = Icons.Rounded.DownloadDone,
                        label = tr("mobile-remove-download"),
                        onClick = {
                            onRemoveDownloadClick()
                            onDismiss()
                        },
                    )
                }

                else -> {
                    TrackMenuActionRow(
                        icon = Icons.Rounded.Download,
                        label = tr("settings-download"),
                        onClick = {
                            onDownloadClick()
                            onDismiss()
                        },
                    )
                }
            }
            if (onOpenSleepTimer != null) {
                TrackMenuActionRow(
                    icon = Icons.Rounded.Bedtime,
                    label = tr("player-sleep-timer"),
                    onClick = {
                        onDismiss()
                        onOpenSleepTimer()
                    },
                )
            }
            if (track.artistLine.isNotBlank() || !track.artistBrowseId.isNullOrBlank()) {
                TrackMenuActionRow(
                    icon = Icons.Rounded.Person,
                    label = tr("player-go-to-artist"),
                    onClick = {
                        onDismiss()
                        onGoToArtist()
                    },
                )
            }
            if (canRemoveFromPlaylist && onRemoveFromPlaylist != null) {
                TrackMenuActionRow(
                    icon = Icons.Rounded.DeleteOutline,
                    label = tr("ui-remove-playlist"),
                    tint = Color(0xFFFF8A8A),
                    onClick = {
                        onRemoveFromPlaylist()
                        onDismiss()
                    },
                )
            }
        }
    }
}

@Composable
private fun TrackMenuActionRow(
    icon: ImageVector,
    label: String,
    tint: Color = YtmColors.White,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(52.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(23.dp),
        )
        Spacer(modifier = Modifier.width(18.dp))
        Text(
            text = label,
            color = tint,
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SaveToPlaylistBottomSheet(
    track: FfiTrack,
    playlists: List<LocalPlaylist>,
    onDismiss: () -> Unit,
    onCreateNewPlaylistClick: () -> Unit,
    onSelectPlaylist: (LocalPlaylist) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Color(0xFF1A1A1A),
        contentColor = YtmColors.White,
        dragHandle = null,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(bottom = 18.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = tr("ui-add-playlist"),
                        color = YtmColors.White,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = track.title,
                        color = YtmColors.TextSecondary,
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Surface(
                    onClick = {
                        onDismiss()
                        onCreateNewPlaylistClick()
                    },
                    shape = RoundedCornerShape(50),
                    color = YtmColors.White,
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = null,
                            tint = YtmColors.Black,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = tr("ui-new-playlist"),
                            color = YtmColors.Black,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }

            HorizontalDivider(thickness = 0.5.dp, color = YtmColors.Divider)

            if (playlists.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 32.dp, horizontal = 24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = tr("mobile-no-playlists-hint"),
                        color = YtmColors.TextSecondary,
                        fontSize = 14.sp,
                    )
                }
            } else {
                Spacer(modifier = Modifier.height(6.dp))
                playlists.forEach { playlist ->
                    val alreadyContains = playlist.tracks.any { it.id == track.id }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                onSelectPlaylist(playlist)
                                onDismiss()
                            }
                            .padding(horizontal = 20.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val coverUrl = playlist.tracks.firstOrNull()?.thumbnailUrl
                        if (coverUrl != null) {
                            YtmArtworkBox(
                                imageUrl = coverUrl,
                                contentDescription = playlist.name,
                                size = 44.dp,
                                cornerRadius = 6.dp,
                            )
                        } else {
                            Box(
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(YtmColors.SurfaceElevated),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.MusicNote,
                                    contentDescription = null,
                                    tint = YtmColors.TextSecondary,
                                    modifier = Modifier.size(22.dp),
                                )
                            }
                        }

                        Spacer(modifier = Modifier.width(12.dp))

                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = playlist.name,
                                color = YtmColors.White,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = trPlural("status-songs", playlist.tracks.size),
                                color = YtmColors.TextSecondary,
                                fontSize = 12.sp,
                            )
                        }

                        if (alreadyContains) {
                            Icon(
                                imageVector = Icons.Rounded.CheckCircle,
                                contentDescription = null,
                                tint = YtmColors.White,
                                modifier = Modifier.size(22.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun CreatePlaylistDialog(
    onDismiss: () -> Unit,
    onCreate: (String) -> Unit,
) {
    var name by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF1F1F1F),
        titleContentColor = YtmColors.White,
        textContentColor = YtmColors.White,
        title = {
            Text(
                text = tr("ui-new-playlist"),
                fontSize = 19.sp,
                fontWeight = FontWeight.Bold,
            )
        },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                singleLine = true,
                placeholder = {
                    Text(
                        text = tr("dialog-playlist-name"),
                        color = YtmColors.TextMuted,
                    )
                },
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = YtmColors.White,
                    unfocusedTextColor = YtmColors.White,
                    focusedBorderColor = YtmColors.White,
                    unfocusedBorderColor = YtmColors.BorderSubtle,
                    cursorColor = YtmColors.White,
                ),
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            Surface(
                onClick = {
                    val trimmed = name.trim()
                    if (trimmed.isNotEmpty()) {
                        onCreate(trimmed)
                        onDismiss()
                    }
                },
                shape = RoundedCornerShape(50),
                color = if (name.isNotBlank()) YtmColors.White else Color(0xFF444444),
            ) {
                Text(
                    text = tr("ui-create"),
                    color = if (name.isNotBlank()) YtmColors.Black else Color(0xFF999999),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 8.dp),
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(
                    text = tr("ui-cancel"),
                    color = YtmColors.TextSecondary,
                )
            }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SleepTimerBottomSheet(
    sleepTimerFlow: StateFlow<SleepTimerState>,
    onDismiss: () -> Unit,
    onSelectMinutes: (Int) -> Unit,
    onSelectEndOfTrack: () -> Unit,
    onTurnOff: () -> Unit,
) {
    val sleepTimerState by sleepTimerFlow.collectAsStateWithLifecycle()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var showCustomDialog by remember { mutableStateOf(false) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Color(0xFF1A1A1A),
        contentColor = YtmColors.White,
        dragHandle = null,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(bottom = 18.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Bedtime,
                    contentDescription = null,
                    tint = YtmColors.White,
                    modifier = Modifier.size(22.dp),
                )
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = tr("player-sleep-timer"),
                    color = YtmColors.White,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                val statusBadge = when (val st = sleepTimerState) {
                    is SleepTimerState.Countdown -> tr("mobile-sleep-left", "time" to formatDurationMs(st.remainingMs))
                    SleepTimerState.EndOfTrack -> tr("player-sleep-song-end")
                    SleepTimerState.Off -> null
                }
                if (statusBadge != null) {
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = Color(0x28FFFFFF),
                    ) {
                        Text(
                            text = statusBadge,
                            color = YtmColors.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                    }
                }
            }

            HorizontalDivider(thickness = 0.5.dp, color = YtmColors.Divider)
            Spacer(modifier = Modifier.height(6.dp))

            listOf(15, 30, 45, 60).forEach { minutes ->
                TrackMenuActionRow(
                    icon = Icons.Rounded.Timer,
                    label = tr("mobile-sleep-minutes-long", "minutes" to minutes),
                    onClick = {
                        onSelectMinutes(minutes)
                        onDismiss()
                    },
                )
            }

            TrackMenuActionRow(
                icon = Icons.Rounded.MusicNote,
                label = tr("player-sleep-song-end"),
                onClick = {
                    onSelectEndOfTrack()
                    onDismiss()
                },
            )

            TrackMenuActionRow(
                icon = Icons.Rounded.Add,
                label = tr("mobile-sleep-custom"),
                onClick = { showCustomDialog = true },
            )

            if (sleepTimerState != SleepTimerState.Off) {
                HorizontalDivider(
                    thickness = 0.5.dp,
                    color = YtmColors.Divider,
                    modifier = Modifier.padding(vertical = 4.dp),
                )
                TrackMenuActionRow(
                    icon = Icons.Rounded.BedtimeOff,
                    label = tr("mobile-sleep-turn-off"),
                    tint = Color(0xFFFF8A8A),
                    onClick = {
                        onTurnOff()
                        onDismiss()
                    },
                )
            }
        }
    }

    if (showCustomDialog) {
        var minutesInput by remember { mutableStateOf("20") }
        val parsed = minutesInput.trim().toIntOrNull()?.takeIf { it in 1..480 }

        AlertDialog(
            onDismissRequest = { showCustomDialog = false },
            containerColor = Color(0xFF1F1F1F),
            titleContentColor = YtmColors.White,
            textContentColor = YtmColors.White,
            title = {
                Text(
                    text = tr("player-sleep-timer"),
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                )
            },
            text = {
                OutlinedTextField(
                    value = minutesInput,
                    onValueChange = { raw ->
                        if (raw.length <= 3 && raw.all { it.isDigit() }) {
                            minutesInput = raw
                        }
                    },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    placeholder = {
                        Text(
                            text = tr("mobile-sleep-minutes-hint"),
                            color = YtmColors.TextMuted,
                        )
                    },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = YtmColors.White,
                        unfocusedTextColor = YtmColors.White,
                        focusedBorderColor = YtmColors.White,
                        unfocusedBorderColor = YtmColors.BorderSubtle,
                        cursorColor = YtmColors.White,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                Surface(
                    onClick = {
                        if (parsed != null) {
                            showCustomDialog = false
                            onSelectMinutes(parsed)
                            onDismiss()
                        }
                    },
                    shape = RoundedCornerShape(50),
                    color = if (parsed != null) YtmColors.White else Color(0xFF444444),
                ) {
                    Text(
                        text = tr("mobile-sleep-set-timer"),
                        color = if (parsed != null) YtmColors.Black else Color(0xFF999999),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showCustomDialog = false }) {
                    Text(
                        text = tr("ui-cancel"),
                        color = YtmColors.TextSecondary,
                    )
                }
            },
        )
    }
}
