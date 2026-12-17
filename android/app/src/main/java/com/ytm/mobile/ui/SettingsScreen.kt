package com.ytm.mobile.ui

import android.content.Intent
import android.media.AudioManager
import android.media.audiofx.AudioEffect
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.BluetoothAudio
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Equalizer
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.HighQuality
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ytm.mobile.data.AppLanguageOption
import com.ytm.mobile.data.AudioQualityPref
import com.ytm.mobile.data.LocalStorage
import com.ytm.mobile.playback.EqualizerState
import com.ytm.mobile.ui.theme.YtmColors
import java.util.Locale

private val StreamCacheLimitOptionsMb = listOf(256, 512, 1024, 2048)

private data class EqPreset(
    val id: String,
    val localeKey: String,
    val normalizedLevels: List<Float>,
    val bassBoost: Int,
)

private val BuiltInEqPresets = listOf(
    EqPreset("flat", "settings-eq-flat", listOf(0f, 0f, 0f, 0f, 0f), 0),
    EqPreset("bass", "settings-eq-bass-boost", listOf(0.65f, 0.35f, 0f, 0.05f, 0.1f), 550),
    EqPreset("vocal", "settings-eq-vocal", listOf(-0.15f, 0.1f, 0.55f, 0.4f, 0.1f), 100),
    EqPreset("pop", "settings-eq-pop", listOf(0.2f, 0.35f, 0.15f, 0.25f, 0.35f), 250),
    EqPreset("rock", "settings-eq-rock", listOf(0.45f, 0.15f, -0.1f, 0.3f, 0.45f), 350),
    EqPreset("treble", "settings-eq-treble-boost", listOf(-0.1f, 0f, 0.15f, 0.45f, 0.65f), 0),
)

@Composable
fun SettingsScreen(
    settingsState: SettingsUiState,
    downloadedCount: Int,
    bottomContentPadding: Dp,
    onBack: () -> Unit,
    onSelectAppLanguage: (String) -> Unit,
    onSelectAudioQuality: (AudioQualityPref) -> Unit,
    onToggleVolumeNormalization: (Boolean) -> Unit,
    onSelectCacheLimitMb: (Int) -> Unit,
    onClearStreamCache: () -> Unit,
    onDeleteAllDownloads: () -> Unit,
    onToggleBluetoothAutoResume: (Boolean) -> Unit,
    onSyncEqualizer: () -> Unit,
    onUpdateEqualizer: (enabled: Boolean, bandLevelsMb: List<Int>, bassBoostStrength: Int) -> Unit,
    onUpdateCustomSyncServerUrl: (String) -> Result<String>,
    onShowToast: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val strings = appStrings()
    val appSettings = settingsState.settings
    val storage = settingsState.storage

    var showLanguagePicker by remember { mutableStateOf(false) }
    var showInternalEqSheet by remember { mutableStateOf(false) }
    var showSyncServerDialog by remember { mutableStateOf(false) }
    var showClearCacheDialog by remember { mutableStateOf(false) }
    var showDeleteDownloadsDialog by remember { mutableStateOf(false) }

    val openSystemOrFallbackEqualizer: () -> Unit = {
        onSyncEqualizer()
        val intent = Intent(AudioEffect.ACTION_DISPLAY_AUDIO_EFFECT_CONTROL_PANEL).apply {
            if (settingsState.audioSessionId != AudioManager.AUDIO_SESSION_ID_GENERATE && settingsState.audioSessionId != 0) {
                putExtra(AudioEffect.EXTRA_AUDIO_SESSION, settingsState.audioSessionId)
            }
            putExtra(AudioEffect.EXTRA_PACKAGE_NAME, context.packageName)
            putExtra(AudioEffect.EXTRA_CONTENT_TYPE, AudioEffect.CONTENT_TYPE_MUSIC)
        }
        val canResolve = intent.resolveActivity(context.packageManager) != null
        if (canResolve) {
            runCatching { context.startActivity(intent) }
                .onFailure { showInternalEqSheet = true }
        } else {
            showInternalEqSheet = true
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(YtmColors.Black),
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding(),
            contentPadding = PaddingValues(bottom = bottomContentPadding),
        ) {
            // Top bar
            item(key = "settings_top_bar", contentType = "top_bar") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(56.dp)
                        .padding(horizontal = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = tr("nav-back"),
                            tint = YtmColors.White,
                        )
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = tr("settings-title"),
                        color = YtmColors.White,
                        fontSize = 21.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }

            // Section 0: Language selector (instant switch, auto-discovered from /locales)
            item(key = "language_section_title", contentType = "section_header") {
                SettingsSectionHeader(text = tr("settings-general"))
            }

            item(key = "language_card", contentType = "settings_card") {
                SettingsCard {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { showLanguagePicker = true }
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Language,
                            contentDescription = null,
                            tint = YtmColors.White,
                            modifier = Modifier.size(22.dp),
                        )
                        Spacer(modifier = Modifier.width(14.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = tr("settings-language"),
                                color = YtmColors.White,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Medium,
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = strings.currentSelectionDisplayName(),
                                color = YtmColors.TextSecondary,
                                fontSize = 12.sp,
                            )
                        }
                        Icon(
                            imageVector = Icons.Rounded.ChevronRight,
                            contentDescription = null,
                            tint = YtmColors.TextSecondary,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }
            }

            // Section 1: Audio playback
            item(key = "audio_section_title", contentType = "section_header") {
                Spacer(modifier = Modifier.height(10.dp))
                SettingsSectionHeader(text = tr("mobile-audio-playback"))
            }

            item(key = "audio_card", contentType = "settings_card") {
                SettingsCard {
                    // Audio Quality Selector
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Rounded.HighQuality,
                                contentDescription = null,
                                tint = YtmColors.White,
                                modifier = Modifier.size(22.dp),
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(
                                text = tr("mobile-audio-quality"),
                                color = YtmColors.White,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                        Spacer(modifier = Modifier.height(10.dp))

                        QualityOptionRow(
                            title = tr("mobile-quality-low"),
                            subtitle = tr("mobile-quality-low-desc"),
                            selected = appSettings.audioQuality == AudioQualityPref.LOW,
                            onClick = { onSelectAudioQuality(AudioQualityPref.LOW) },
                        )
                        QualityOptionRow(
                            title = tr("mobile-quality-normal"),
                            subtitle = tr("mobile-quality-normal-desc"),
                            selected = appSettings.audioQuality == AudioQualityPref.NORMAL,
                            onClick = { onSelectAudioQuality(AudioQualityPref.NORMAL) },
                        )
                        QualityOptionRow(
                            title = tr("mobile-quality-high"),
                            subtitle = tr("mobile-quality-high-desc"),
                            selected = appSettings.audioQuality == AudioQualityPref.HIGH,
                            onClick = { onSelectAudioQuality(AudioQualityPref.HIGH) },
                        )
                    }

                    HorizontalDivider(thickness = 0.5.dp, color = YtmColors.Divider)

                    // Volume Normalization toggle
                    SettingsToggleRow(
                        icon = Icons.Rounded.GraphicEq,
                        title = tr("settings-volume-normalization"),
                        subtitle = tr("mobile-volume-normalization-desc"),
                        checked = appSettings.volumeNormalizationEnabled,
                        onCheckedChange = onToggleVolumeNormalization,
                    )

                    HorizontalDivider(thickness = 0.5.dp, color = YtmColors.Divider)

                    // Equalizer (System panel with seamless Built-in 5-band + Bass Boost fallback)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(onClick = openSystemOrFallbackEqualizer)
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Equalizer,
                            contentDescription = null,
                            tint = YtmColors.White,
                            modifier = Modifier.size(22.dp),
                        )
                        Spacer(modifier = Modifier.width(14.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = tr("mobile-open-equalizer"),
                                color = YtmColors.White,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Medium,
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = if (appSettings.equalizerEnabled) {
                                    tr("mobile-builtin-eq-active")
                                } else {
                                    tr("mobile-equalizer-subtitle")
                                },
                                color = YtmColors.TextSecondary,
                                fontSize = 12.sp,
                            )
                        }
                        Surface(
                            onClick = {
                                onSyncEqualizer()
                                showInternalEqSheet = true
                            },
                            shape = RoundedCornerShape(50),
                            color = YtmColors.SurfaceChip,
                            border = BorderStroke(0.75.dp, YtmColors.BorderSubtle),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Tune,
                                    contentDescription = null,
                                    tint = YtmColors.White,
                                    modifier = Modifier.size(14.dp),
                                )
                                Spacer(modifier = Modifier.width(5.dp))
                                Text(
                                    text = tr("mobile-5-band"),
                                    color = YtmColors.White,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                        }
                    }
                }
            }

            // Section 2: Playback behavior (Bluetooth Auto-Resume)
            item(key = "behavior_section_title", contentType = "section_header") {
                Spacer(modifier = Modifier.height(10.dp))
                SettingsSectionHeader(text = tr("mobile-playback-behavior"))
            }

            item(key = "behavior_card", contentType = "settings_card") {
                SettingsCard {
                    SettingsToggleRow(
                        icon = Icons.Rounded.BluetoothAudio,
                        title = tr("mobile-bluetooth-auto-resume"),
                        subtitle = tr("mobile-bluetooth-auto-resume-desc"),
                        checked = appSettings.bluetoothAutoResumeEnabled,
                        onCheckedChange = onToggleBluetoothAutoResume,
                    )
                }
            }

            // Section 2.5: Listen Together / Sync Play (Privacy-transparent relay server control)
            item(key = "sync_section_title", contentType = "section_header") {
                Spacer(modifier = Modifier.height(10.dp))
                SettingsSectionHeader(text = tr("nav-listen-together"))
            }

            item(key = "sync_card", contentType = "settings_card") {
                SettingsCard {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { showSyncServerDialog = true }
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Groups,
                            contentDescription = null,
                            tint = YtmColors.White,
                            modifier = Modifier.size(22.dp),
                        )
                        Spacer(modifier = Modifier.width(14.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = tr("mobile-sync-server-title"),
                                color = YtmColors.White,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Medium,
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = appSettings.customSyncServerUrl.ifBlank {
                                    tr("mobile-sync-server-default")
                                },
                                color = YtmColors.TextSecondary,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Icon(
                            imageVector = Icons.Rounded.ChevronRight,
                            contentDescription = null,
                            tint = YtmColors.TextSecondary,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }
            }

            // Section 3: Storage & Cache Manager
            item(key = "storage_section_title", contentType = "section_header") {
                Spacer(modifier = Modifier.height(10.dp))
                SettingsSectionHeader(text = tr("mobile-storage-and-cache"))
            }

            item(key = "storage_card", contentType = "settings_card") {
                SettingsCard {
                    val limitBytes = appSettings.streamCacheLimitMb.toLong() * 1024L * 1024L
                    val cacheUsageFraction = if (limitBytes > 0L) {
                        (storage.streamCacheBytes.toFloat() / limitBytes.toFloat()).coerceIn(0f, 1f)
                    } else {
                        0f
                    }
                    val limitLabel = if (appSettings.streamCacheLimitMb >= 1024) {
                        "${appSettings.streamCacheLimitMb / 1024} GB"
                    } else {
                        "${appSettings.streamCacheLimitMb} MB"
                    }

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Storage,
                                contentDescription = null,
                                tint = YtmColors.White,
                                modifier = Modifier.size(21.dp),
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(
                                text = tr("mobile-stream-cache"),
                                color = YtmColors.White,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = "${formatByteSize(storage.streamCacheBytes)} / $limitLabel",
                                color = YtmColors.TextSecondary,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                        LinearProgressIndicator(
                            progress = { cacheUsageFraction },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(4.dp)
                                .clip(RoundedCornerShape(2.dp)),
                            color = YtmColors.White,
                            trackColor = Color(0xFF2B2B2B),
                            drawStopIndicator = {},
                        )

                        Spacer(modifier = Modifier.height(14.dp))
                        Text(
                            text = tr("mobile-stream-cache-limit"),
                            color = YtmColors.TextSecondary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            StreamCacheLimitOptionsMb.forEach { limitMb ->
                                val selected = appSettings.streamCacheLimitMb == limitMb
                                val label = if (limitMb >= 1024) "${limitMb / 1024} GB" else "$limitMb MB"
                                Surface(
                                    onClick = { onSelectCacheLimitMb(limitMb) },
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(34.dp),
                                    shape = RoundedCornerShape(8.dp),
                                    color = if (selected) YtmColors.White else YtmColors.SurfaceChip,
                                    border = if (selected) null else BorderStroke(0.75.dp, Color(0x1FFFFFFF)),
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Text(
                                            text = label,
                                            color = if (selected) YtmColors.Black else YtmColors.White,
                                            fontSize = 12.sp,
                                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                        )
                                    }
                                }
                            }
                        }
                    }

                    HorizontalDivider(thickness = 0.5.dp, color = YtmColors.Divider)

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = tr("mobile-downloaded-songs"),
                                color = YtmColors.White,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Medium,
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = trPlural("mobile-saved-offline-songs", downloadedCount),
                                color = YtmColors.TextSecondary,
                                fontSize = 12.sp,
                            )
                        }
                        Text(
                            text = formatByteSize(storage.downloadsBytes),
                            color = YtmColors.White,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }

                    HorizontalDivider(thickness = 0.5.dp, color = YtmColors.Divider)

                    SettingsActionRow(
                        icon = Icons.Rounded.DeleteSweep,
                        title = tr("mobile-clear-stream-cache"),
                        subtitle = tr("mobile-clear-stream-cache-desc"),
                        tint = YtmColors.White,
                        enabled = storage.streamCacheBytes > 0L,
                        onClick = { showClearCacheDialog = true },
                    )

                    HorizontalDivider(thickness = 0.5.dp, color = YtmColors.Divider)

                    SettingsActionRow(
                        icon = Icons.Rounded.DeleteOutline,
                        title = tr("mobile-delete-all-downloads"),
                        subtitle = tr("mobile-delete-all-downloads-desc"),
                        tint = Color(0xFFFF8A8A),
                        enabled = downloadedCount > 0 || storage.downloadsBytes > 0L,
                        onClick = { showDeleteDownloadsDialog = true },
                    )
                }
            }
        }
    }

    if (showLanguagePicker) {
        LanguagePickerBottomSheet(
            selectedSettingCode = appSettings.appLanguage,
            systemResolvedNativeName = strings.nativeNameFor(strings.systemResolvedLocaleCode),
            languages = strings.availableLanguages,
            onDismiss = { showLanguagePicker = false },
            onSelect = { code ->
                onSelectAppLanguage(code)
                showLanguagePicker = false
            },
        )
    }

    if (showClearCacheDialog) {
        ConfirmActionDialog(
            title = tr("dialog-clear-cache-title"),
            message = tr("mobile-clear-stream-cache-confirm", "size" to formatByteSize(storage.streamCacheBytes)),
            confirmLabel = tr("settings-clear-cache"),
            destructive = false,
            onDismiss = { showClearCacheDialog = false },
            onConfirm = {
                showClearCacheDialog = false
                onClearStreamCache()
            },
        )
    }

    if (showDeleteDownloadsDialog) {
        ConfirmActionDialog(
            title = tr("mobile-delete-all-downloads"),
            message = tr(
                "mobile-delete-all-downloads-confirm",
                "count" to downloadedCount,
                "size" to formatByteSize(storage.downloadsBytes),
            ),
            confirmLabel = tr("ui-delete"),
            destructive = true,
            onDismiss = { showDeleteDownloadsDialog = false },
            onConfirm = {
                showDeleteDownloadsDialog = false
                onDeleteAllDownloads()
            },
        )
    }

    if (showInternalEqSheet) {
        EqualizerBottomSheet(
            eqState = settingsState.equalizer,
            savedEnabled = appSettings.equalizerEnabled,
            savedBandLevelsMb = appSettings.equalizerBandLevelsMb,
            savedBassStrength = appSettings.bassBoostStrength,
            onDismiss = { showInternalEqSheet = false },
            onApply = onUpdateEqualizer,
        )
    }

    if (showSyncServerDialog) {
        CustomSyncServerDialog(
            currentUrl = appSettings.customSyncServerUrl,
            onDismiss = { showSyncServerDialog = false },
            onSave = { rawUrl ->
                val result = onUpdateCustomSyncServerUrl(rawUrl)
                if (result.isSuccess) {
                    showSyncServerDialog = false
                    onShowToast(strings.get("mobile-sync-server-saved"))
                }
                result.isSuccess
            },
        )
    }
}

@Composable
private fun CustomSyncServerDialog(
    currentUrl: String,
    onDismiss: () -> Unit,
    onSave: (String) -> Boolean,
) {
    var input by remember(currentUrl) { mutableStateOf(currentUrl) }
    var isError by remember { mutableStateOf(false) }

    val submit: () -> Unit = {
        val ok = onSave(input)
        isError = !ok
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF1F1F1F),
        titleContentColor = YtmColors.White,
        textContentColor = YtmColors.TextSecondary,
        title = {
            Text(
                text = tr("mobile-sync-server-title"),
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                color = YtmColors.White,
            )
        },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = tr("mobile-sync-server-desc"),
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    color = YtmColors.TextSecondary,
                )
                Spacer(modifier = Modifier.height(12.dp))
                OutlinedTextField(
                    value = input,
                    onValueChange = { next ->
                        input = next
                        if (isError) isError = false
                    },
                    singleLine = true,
                    isError = isError,
                    placeholder = {
                        Text(
                            text = tr("mobile-sync-server-hint"),
                            color = YtmColors.TextMuted,
                            fontSize = 13.sp,
                        )
                    },
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Uri,
                        imeAction = ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(onDone = { submit() }),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = YtmColors.White,
                        unfocusedTextColor = YtmColors.White,
                        focusedBorderColor = YtmColors.White,
                        unfocusedBorderColor = Color(0x44FFFFFF),
                        errorBorderColor = Color(0xFFFF6B6B),
                        cursorColor = YtmColors.White,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (isError) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = tr("mobile-sync-server-invalid"),
                        color = Color(0xFFFF8A8A),
                        fontSize = 12.sp,
                    )
                }
                if (input.isNotBlank() || currentUrl.isNotBlank()) {
                    Spacer(modifier = Modifier.height(6.dp))
                    TextButton(
                        onClick = {
                            input = ""
                            isError = false
                            onSave("")
                        },
                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp),
                    ) {
                        Text(
                            text = tr("mobile-sync-server-reset"),
                            color = YtmColors.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            }
        },
        confirmButton = {
            Surface(
                onClick = submit,
                shape = RoundedCornerShape(50),
                color = YtmColors.White,
            ) {
                Text(
                    text = tr("settings-save"),
                    color = YtmColors.Black,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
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
private fun LanguagePickerBottomSheet(
    selectedSettingCode: String,
    systemResolvedNativeName: String,
    languages: List<AppLanguageOption>,
    onDismiss: () -> Unit,
    onSelect: (String) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Color(0xFF161616),
        contentColor = YtmColors.White,
        dragHandle = null,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(bottom = 12.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Language,
                    contentDescription = null,
                    tint = YtmColors.White,
                    modifier = Modifier.size(22.dp),
                )
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = tr("settings-language"),
                        color = YtmColors.White,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = tr("mobile-language-subtitle"),
                        color = YtmColors.TextSecondary,
                        fontSize = 12.sp,
                    )
                }
            }

            HorizontalDivider(thickness = 0.5.dp, color = YtmColors.Divider)

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp),
                contentPadding = PaddingValues(vertical = 6.dp),
            ) {
                item(key = "lang_system", contentType = "language_row") {
                    LanguageOptionRow(
                        title = tr("mobile-language-system-option", "language" to systemResolvedNativeName),
                        subtitle = null,
                        selected = selectedSettingCode == LocalStorage.SYSTEM_LANGUAGE_CODE,
                        onClick = { onSelect(LocalStorage.SYSTEM_LANGUAGE_CODE) },
                    )
                }

                items(
                    items = languages,
                    key = { lang -> "lang_${lang.code}" },
                    contentType = { "language_row" },
                ) { option ->
                    LanguageOptionRow(
                        title = option.nativeName,
                        subtitle = option.code,
                        selected = selectedSettingCode.equals(option.code, ignoreCase = true),
                        onClick = { onSelect(option.code) },
                    )
                }
            }
        }
    }
}

@Composable
private fun LanguageOptionRow(
    title: String,
    subtitle: String?,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(if (selected) Color(0x1EFFFFFF) else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = YtmColors.White,
                fontSize = 15.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    color = YtmColors.TextSecondary,
                    fontSize = 11.sp,
                )
            }
        }
        if (selected) {
            Box(
                modifier = Modifier
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(YtmColors.White),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Check,
                    contentDescription = null,
                    tint = YtmColors.Black,
                    modifier = Modifier.size(15.dp),
                )
            }
        }
    }
}

@Composable
private fun SettingsSectionHeader(text: String) {
    Text(
        text = text.uppercase(),
        color = YtmColors.TextSecondary,
        fontSize = 12.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = 0.8.sp,
        modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
    )
}

@Composable
private fun SettingsCard(content: @Composable () -> Unit) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp),
        shape = RoundedCornerShape(14.dp),
        color = YtmColors.Surface,
        border = BorderStroke(0.5.dp, Color(0x18FFFFFF)),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            content()
        }
    }
}

@Composable
private fun QualityOptionRow(
    title: String,
    subtitle: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) Color(0x1EFFFFFF) else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = YtmColors.White,
                fontSize = 14.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = subtitle,
                color = YtmColors.TextSecondary,
                fontSize = 12.sp,
            )
        }
        if (selected) {
            Box(
                modifier = Modifier
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(YtmColors.White),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Check,
                    contentDescription = null,
                    tint = YtmColors.Black,
                    modifier = Modifier.size(15.dp),
                )
            }
        }
    }
}

@Composable
private fun SettingsToggleRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = YtmColors.White,
            modifier = Modifier.size(22.dp),
        )
        Spacer(modifier = Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = YtmColors.White,
                fontSize = 15.sp,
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
                uncheckedThumbColor = Color(0xFFAAAAAA),
                uncheckedTrackColor = Color(0xFF2B2B2B),
                uncheckedBorderColor = Color(0xFF444444),
            ),
        )
    }
}

@Composable
private fun SettingsActionRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    tint: Color,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val contentAlpha = if (enabled) 1f else 0.42f
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint.copy(alpha = contentAlpha),
            modifier = Modifier.size(22.dp),
        )
        Spacer(modifier = Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = tint.copy(alpha = contentAlpha),
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = subtitle,
                color = YtmColors.TextSecondary.copy(alpha = contentAlpha),
                fontSize = 12.sp,
            )
        }
    }
}

@Composable
private fun ConfirmActionDialog(
    title: String,
    message: String,
    confirmLabel: String,
    destructive: Boolean,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF1F1F1F),
        titleContentColor = YtmColors.White,
        textContentColor = YtmColors.TextSecondary,
        title = {
            Text(
                text = title,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                color = YtmColors.White,
            )
        },
        text = {
            Text(
                text = message,
                fontSize = 14.sp,
                lineHeight = 20.sp,
            )
        },
        confirmButton = {
            Surface(
                onClick = onConfirm,
                shape = RoundedCornerShape(50),
                color = if (destructive) Color(0xFFE53935) else YtmColors.White,
            ) {
                Text(
                    text = confirmLabel,
                    color = if (destructive) YtmColors.White else YtmColors.Black,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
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
fun EqualizerBottomSheet(
    eqState: EqualizerState,
    savedEnabled: Boolean,
    savedBandLevelsMb: List<Int>,
    savedBassStrength: Int,
    onDismiss: () -> Unit,
    onApply: (enabled: Boolean, bandLevelsMb: List<Int>, bassBoostStrength: Int) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val bandFreqs = eqState.bandCenterFreqHz.ifEmpty { listOf(60, 230, 910, 3600, 14000) }
    val minMb = eqState.minBandLevelMb
    val maxMb = eqState.maxBandLevelMb

    var enabled by remember(savedEnabled) { mutableStateOf(savedEnabled) }
    var bassStrength by remember(savedBassStrength) { mutableIntStateOf(savedBassStrength) }
    val bandLevels = remember(bandFreqs.size, savedBandLevelsMb) {
        mutableStateListOf<Int>().apply {
            for (i in bandFreqs.indices) {
                val init = savedBandLevelsMb.getOrNull(i)
                    ?: eqState.bandLevelsMb.getOrNull(i)
                    ?: 0
                add(init.coerceIn(minMb, maxMb))
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Color(0xFF161616),
        contentColor = YtmColors.White,
        dragHandle = null,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 18.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Equalizer,
                    contentDescription = null,
                    tint = YtmColors.White,
                    modifier = Modifier.size(22.dp),
                )
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = tr("settings-equalizer"),
                    color = YtmColors.White,
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                Switch(
                    checked = enabled,
                    onCheckedChange = { next ->
                        enabled = next
                        onApply(next, bandLevels.toList(), bassStrength)
                    },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = YtmColors.Black,
                        checkedTrackColor = YtmColors.White,
                        uncheckedThumbColor = Color(0xFFAAAAAA),
                        uncheckedTrackColor = Color(0xFF2B2B2B),
                    ),
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(
                    items = BuiltInEqPresets,
                    key = { it.id },
                    contentType = { "eq_preset_chip" },
                ) { preset ->
                    Surface(
                        onClick = {
                            enabled = true
                            for (i in bandLevels.indices) {
                                val norm = preset.normalizedLevels.getOrElse(i) { 0f }
                                val target = if (norm >= 0f) (norm * maxMb).toInt() else (norm * (-minMb)).toInt()
                                bandLevels[i] = target.coerceIn(minMb, maxMb)
                            }
                            bassStrength = preset.bassBoost
                            onApply(true, bandLevels.toList(), bassStrength)
                        },
                        shape = RoundedCornerShape(50),
                        color = YtmColors.SurfaceChip,
                        border = BorderStroke(0.75.dp, YtmColors.BorderSubtle),
                    ) {
                        Text(
                            text = tr(preset.localeKey),
                            color = YtmColors.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            bandFreqs.forEachIndexed { idx, hz ->
                val levelMb = bandLevels.getOrElse(idx) { 0 }
                val dbText = String.format(Locale.US, "%+.1f dB", levelMb / 100f)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = formatFreqHz(hz),
                        color = if (enabled) YtmColors.White else YtmColors.TextMuted,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.width(56.dp),
                    )
                    Slider(
                        value = levelMb.toFloat(),
                        onValueChange = { next ->
                            bandLevels[idx] = next.toInt().coerceIn(minMb, maxMb)
                        },
                        onValueChangeFinished = {
                            onApply(enabled, bandLevels.toList(), bassStrength)
                        },
                        valueRange = minMb.toFloat()..maxMb.toFloat(),
                        enabled = enabled,
                        colors = SliderDefaults.colors(
                            thumbColor = YtmColors.White,
                            activeTrackColor = YtmColors.White,
                            inactiveTrackColor = Color(0xFF333333),
                            disabledThumbColor = Color(0xFF666666),
                            disabledActiveTrackColor = Color(0xFF444444),
                        ),
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = dbText,
                        color = if (enabled) YtmColors.TextSecondary else YtmColors.TextMuted,
                        fontSize = 12.sp,
                        modifier = Modifier.width(56.dp),
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
            HorizontalDivider(thickness = 0.5.dp, color = YtmColors.Divider)
            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = tr("settings-eq-bass-boost"),
                    color = if (enabled) YtmColors.White else YtmColors.TextMuted,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = "${(bassStrength / 10)}%",
                    color = if (enabled) YtmColors.White else YtmColors.TextMuted,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
            Slider(
                value = bassStrength.toFloat(),
                onValueChange = { bassStrength = it.toInt().coerceIn(0, 1000) },
                onValueChangeFinished = {
                    onApply(enabled, bandLevels.toList(), bassStrength)
                },
                valueRange = 0f..1000f,
                enabled = enabled,
                colors = SliderDefaults.colors(
                    thumbColor = YtmColors.White,
                    activeTrackColor = YtmColors.White,
                    inactiveTrackColor = Color(0xFF333333),
                    disabledThumbColor = Color(0xFF666666),
                    disabledActiveTrackColor = Color(0xFF444444),
                ),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}
