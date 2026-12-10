// app/src/main/java/com/mohammed/callrec/ui/PlayerContent.kt
package com.mohammed.callrec.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.CallMade
import androidx.compose.material.icons.automirrored.filled.CallReceived
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.mohammed.callrec.crypto.RecordingCipher
import com.mohammed.callrec.crypto.RecordingExporter
import com.mohammed.callrec.data.RecordingEntity
import com.mohammed.callrec.log.AppLogger
import com.mohammed.callrec.telephony.CallDirection
import com.mohammed.callrec.ui.theme.CallRecTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val PLAYER_TAG = "PlayerContent"
private val PLAYBACK_SPEEDS = listOf(1.0f, 1.25f, 1.5f, 2.0f)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlayerBottomSheet(
    recording: RecordingEntity,
    onToggleStar: (RecordingEntity) -> Unit,
    onDelete: (RecordingEntity) -> Unit,
    onDismiss: () -> Unit,
    onExportFeedback: ((String) -> Unit)? = null
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        contentColor = MaterialTheme.colorScheme.onSurface
    ) {
        PlayerContent(
            recording = recording,
            onToggleStar = onToggleStar,
            onDelete = { target ->
                onDelete(target)
                onDismiss()
            },
            onExportFeedback = onExportFeedback
        )
    }
}

@Composable
fun PlayerContent(
    recording: RecordingEntity,
    onToggleStar: (RecordingEntity) -> Unit,
    onDelete: (RecordingEntity) -> Unit,
    onExportFeedback: ((String) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val statusColors = CallRecTheme.statusColors

    var isPreparing by remember(recording.id) { mutableStateOf(true) }
    var loadError by remember(recording.id) { mutableStateOf<String?>(null) }
    var decryptedFile by remember(recording.id) { mutableStateOf<File?>(null) }
    var exoPlayer by remember(recording.id) { mutableStateOf<ExoPlayer?>(null) }

    var isPlaying by remember(recording.id) { mutableStateOf(false) }
    var currentPositionMs by remember(recording.id) { mutableLongStateOf(0L) }
    var totalDurationMs by remember(recording.id) { mutableLongStateOf(recording.durationSec * 1_000L) }
    var isDraggingSlider by remember(recording.id) { mutableStateOf(false) }
    var sliderDragMs by remember(recording.id) { mutableFloatStateOf(0f) }
    var playbackSpeed by remember(recording.id) { mutableFloatStateOf(1.0f) }

    var isExporting by remember(recording.id) { mutableStateOf(false) }
    var showDeleteConfirm by remember(recording.id) { mutableStateOf(false) }

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("audio/mp4")
    ) { targetUri: Uri? ->
        if (targetUri == null) return@rememberLauncherForActivityResult
        isExporting = true
        coroutineScope.launch {
            val result = RecordingExporter.exportToUri(
                context = context.applicationContext,
                encryptedFile = File(recording.filePath),
                targetUri = targetUri
            )
            isExporting = false
            val message = result.fold(
                onSuccess = { "تم التصدير بنجاح" },
                onFailure = { err -> err.message ?: "فشل تصدير التسجيل" }
            )
            snackbarHostState.showSnackbar(message)
            onExportFeedback?.invoke(message)
        }
    }

    // فك تشفير الملف عند الفتح وتجهيز ExoPlayer
    LaunchedEffect(recording.id, recording.filePath) {
        isPreparing = true
        loadError = null

        val encFile = File(recording.filePath)
        val decryptedResult = withContext(Dispatchers.IO) {
            runCatching {
                RecordingCipher.decryptToTemp(encFile, context.cacheDir)
            }
        }

        val tempFile = decryptedResult.getOrElse { error ->
            AppLogger.e(PLAYER_TAG, "فشل فك تشفير التسجيل للتشغيل: ${encFile.name}", error)
            loadError = "تعذر فك تشفير التسجيل للتشغيل (${error.message ?: "ملف غير متاح"})."
            isPreparing = false
            return@LaunchedEffect
        }

        decryptedFile = tempFile
        val player = ExoPlayer.Builder(context).build().apply {
            addListener(object : Player.Listener {
                override fun onIsPlayingChanged(playing: Boolean) {
                    isPlaying = playing
                }

                override fun onPlaybackStateChanged(state: Int) {
                    if (state == Player.STATE_READY && duration > 0L) {
                        totalDurationMs = duration
                    } else if (state == Player.STATE_ENDED) {
                        isPlaying = false
                        currentPositionMs = totalDurationMs
                    }
                }

                override fun onPlayerError(error: PlaybackException) {
                    AppLogger.e(PLAYER_TAG, "خطأ في ExoPlayer أثناء التشغيل", error)
                    loadError = "تعذر تشغيل الملف الصوتي (${error.errorCodeName})."
                }
            })
            setMediaItem(MediaItem.fromUri(Uri.fromFile(tempFile)))
            setPlaybackSpeed(playbackSpeed)
            prepare()
            playWhenReady = true
        }
        exoPlayer = player
        isPreparing = false
    }

    // تحديث موضع التشغيل كل 200ms
    LaunchedEffect(exoPlayer) {
        val player = exoPlayer ?: return@LaunchedEffect
        while (true) {
            if (!isDraggingSlider) {
                val dur = player.duration
                if (dur > 0L) totalDurationMs = dur
                currentPositionMs = player.currentPosition.coerceAtLeast(0L)
            }
            delay(200L)
        }
    }

    // عند إغلاق الـ BottomSheet: تحرير ExoPlayer ومسح الملف المؤقت المفكوك فوراً
    DisposableEffect(recording.id) {
        onDispose {
            runCatching {
                exoPlayer?.stop()
                exoPlayer?.release()
            }
            exoPlayer = null
            val temp = decryptedFile
            decryptedFile = null
            if (temp != null) {
                RecordingCipher.secureDeleteTemp(temp)
            }
        }
    }

    val titleText = recording.contactName?.takeIf { it.isNotBlank() }
        ?: recording.phoneNumber?.takeIf { it.isNotBlank() }
        ?: "مكالمة غير معروفة"
    val subtitlePhone = if (!recording.contactName.isNullOrBlank() && !recording.phoneNumber.isNullOrBlank()) {
        recording.phoneNumber
    } else {
        null
    }
    val direction = runCatching { CallDirection.valueOf(recording.direction) }
        .getOrDefault(CallDirection.UNKNOWN)

    val formattedDate = remember(recording.startedAtMs) {
        SimpleDateFormat("yyyy/MM/dd • hh:mm a", Locale("ar")).format(Date(recording.startedAtMs))
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp)
            .padding(bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // رأس المشغّل: الاسم والرقم والتاريخ وزر النجمة
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = when (direction) {
                        CallDirection.INCOMING -> Icons.AutoMirrored.Filled.CallReceived
                        CallDirection.OUTGOING -> Icons.AutoMirrored.Filled.CallMade
                        CallDirection.UNKNOWN -> Icons.Filled.Call
                    },
                    contentDescription = direction.arabicLabel,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(24.dp)
                )
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = titleText,
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (subtitlePhone != null) {
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                        Text(
                            text = subtitlePhone,
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Text(
                    text = "$formattedDate • ${direction.arabicLabel} • ${formatDurationSeconds(recording.durationSec)}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            FilledTonalIconButton(
                onClick = { onToggleStar(recording) },
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("player_star_button"),
                colors = IconButtonDefaults.filledTonalIconButtonColors(
                    containerColor = if (recording.starred) {
                        statusColors.warningContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHigh
                    },
                    contentColor = if (recording.starred) {
                        statusColors.warning
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
            ) {
                Icon(
                    imageVector = if (recording.starred) Icons.Filled.Star else Icons.Outlined.StarBorder,
                    contentDescription = if (recording.starred) "إزالة من المفضلة" else "إضافة للمفضلة"
                )
            }
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

        if (isPreparing) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 28.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                    Text(
                        text = "جاري فك تشفير التسجيل وتجهيز المشغّل...",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else if (loadError != null) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.medium,
                color = statusColors.problemContainer,
                border = BorderStroke(1.dp, statusColors.problem.copy(alpha = 0.4f))
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.ErrorOutline,
                        contentDescription = null,
                        tint = statusColors.problem
                    )
                    Text(
                        text = loadError.orEmpty(),
                        style = MaterialTheme.typography.bodyMedium,
                        color = statusColors.onProblemContainer
                    )
                }
            }
        } else {
            // شريط التقدم (LTR منطقي للتوقيت الصوتي)
            val safeDurationMs = totalDurationMs.coerceAtLeast(1_000L)
            val displayedMs = if (isDraggingSlider) sliderDragMs.toLong() else currentPositionMs

            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Slider(
                        value = displayedMs.coerceIn(0L, safeDurationMs).toFloat(),
                        onValueChange = { newVal ->
                            isDraggingSlider = true
                            sliderDragMs = newVal
                        },
                        onValueChangeFinished = {
                            val seekTarget = sliderDragMs.toLong().coerceIn(0L, safeDurationMs)
                            exoPlayer?.seekTo(seekTarget)
                            currentPositionMs = seekTarget
                            isDraggingSlider = false
                        },
                        valueRange = 0f..safeDurationMs.toFloat(),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("player_seek_slider"),
                        colors = SliderDefaults.colors(
                            thumbColor = MaterialTheme.colorScheme.primary,
                            activeTrackColor = MaterialTheme.colorScheme.primary,
                            inactiveTrackColor = MaterialTheme.colorScheme.surfaceContainerHighest
                        )
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = formatDurationMs(displayedMs),
                            style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = formatDurationMs(safeDurationMs),
                            style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            // أزرار التحكم الكبيرة (ترجيع 10ث / تشغيل-إيقاف / تقديم 10ث)
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FilledTonalIconButton(
                        onClick = {
                            val player = exoPlayer ?: return@FilledTonalIconButton
                            val target = (player.currentPosition - 10_000L).coerceAtLeast(0L)
                            player.seekTo(target)
                            currentPositionMs = target
                        },
                        modifier = Modifier
                            .size(56.dp)
                            .testTag("player_rewind_10_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Replay10,
                            contentDescription = "ترجيع 10 ثوانٍ",
                            modifier = Modifier.size(28.dp)
                        )
                    }

                    FilledIconButton(
                        onClick = {
                            val player = exoPlayer ?: return@FilledIconButton
                            if (player.playbackState == Player.STATE_ENDED) {
                                player.seekTo(0L)
                                player.play()
                            } else if (player.isPlaying) {
                                player.pause()
                            } else {
                                player.play()
                            }
                        },
                        modifier = Modifier
                            .size(68.dp)
                            .testTag("player_play_pause_button"),
                        colors = IconButtonDefaults.filledIconButtonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        )
                    ) {
                        Icon(
                            imageVector = if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                            contentDescription = if (isPlaying) "إيقاف مؤقت" else "تشغيل",
                            modifier = Modifier.size(34.dp)
                        )
                    }

                    FilledTonalIconButton(
                        onClick = {
                            val player = exoPlayer ?: return@FilledTonalIconButton
                            val maxPos = player.duration.takeIf { it > 0L } ?: totalDurationMs
                            val target = (player.currentPosition + 10_000L).coerceAtMost(maxPos)
                            player.seekTo(target)
                            currentPositionMs = target
                        },
                        modifier = Modifier
                            .size(56.dp)
                            .testTag("player_forward_10_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Forward10,
                            contentDescription = "تقديم 10 ثوانٍ",
                            modifier = Modifier.size(28.dp)
                        )
                    }
                }
            }

            // التحكم في سرعة التشغيل (1x, 1.25x, 1.5x, 2x)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically
            ) {
                PLAYBACK_SPEEDS.forEach { speed ->
                    val label = if (speed == speed.toInt().toFloat()) {
                        "${speed.toInt()}x"
                    } else {
                        "${speed}x"
                    }
                    FilterChip(
                        selected = playbackSpeed == speed,
                        onClick = {
                            playbackSpeed = speed
                            exoPlayer?.setPlaybackSpeed(speed)
                        },
                        modifier = Modifier.testTag("player_speed_${label}"),
                        label = {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace)
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    )
                }
            }
        }

        // أزرار التصدير والحذف
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            FilledTonalButton(
                onClick = {
                    val defaultName = RecordingExporter.buildSuggestedFileName(
                        contactName = recording.contactName,
                        phoneNumber = recording.phoneNumber,
                        startedAtMs = recording.startedAtMs
                    )
                    exportLauncher.launch(defaultName)
                },
                enabled = !isExporting,
                modifier = Modifier
                    .weight(1.3f)
                    .minimumInteractiveComponentSize()
                    .testTag("player_export_button"),
                shape = MaterialTheme.shapes.small,
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp)
            ) {
                if (isExporting) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp
                    )
                } else {
                    Icon(
                        imageVector = Icons.Filled.FileUpload,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Text(text = if (isExporting) "جاري التصدير..." else "تصدير التسجيل")
            }

            OutlinedButton(
                onClick = { showDeleteConfirm = true },
                modifier = Modifier
                    .weight(0.8f)
                    .minimumInteractiveComponentSize()
                    .testTag("player_delete_button"),
                shape = MaterialTheme.shapes.small,
                border = BorderStroke(1.dp, statusColors.problem.copy(alpha = 0.5f)),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = statusColors.problem),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.DeleteOutline,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(text = "حذف")
            }
        }

        SnackbarHost(hostState = snackbarHostState)
    }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            title = { Text(text = "حذف التسجيل نهائياً؟") },
            text = {
                Text(
                    text = "سيتم حذف ملف التسجيل المشفر وسجله من قاعدة البيانات ولا يمكن التراجع عن ذلك.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteConfirm = false
                        onDelete(recording)
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = statusColors.problem),
                    modifier = Modifier.testTag("player_confirm_delete_button")
                ) {
                    Text(text = "حذف")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) {
                    Text(text = "إلغاء")
                }
            }
        )
    }
}

internal fun formatDurationMs(durationMs: Long): String {
    val totalSec = (durationMs.coerceAtLeast(0L) / 1_000L).toInt()
    return formatDurationSeconds(totalSec)
}

internal fun formatDurationSeconds(totalSeconds: Int): String {
    val safe = totalSeconds.coerceAtLeast(0)
    val hours = safe / 3600
    val minutes = (safe % 3600) / 60
    val seconds = safe % 60
    return if (hours > 0) {
        String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(Locale.US, "%02d:%02d", minutes, seconds)
    }
}
