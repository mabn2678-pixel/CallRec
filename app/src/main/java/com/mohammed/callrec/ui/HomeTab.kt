// app/src/main/java/com/mohammed/callrec/ui/HomeTab.kt
package com.mohammed.callrec.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.PhoneInTalk
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mohammed.callrec.R
import com.mohammed.callrec.data.RecordingEntity
import com.mohammed.callrec.settings.AppSettings
import com.mohammed.callrec.status.AppStatus
import com.mohammed.callrec.status.StatusRepository
import com.mohammed.callrec.ui.theme.CallRecTheme
import java.util.Locale

@Composable
fun HomeTab(
    latestRecordings: List<RecordingEntity>,
    totalRecordingsCount: Int,
    totalStorageBytes: Long,
    onOpenPermissions: () -> Unit,
    onOpenAdb: () -> Unit,
    onOpenAllRecordings: () -> Unit,
    onSelectRecording: (RecordingEntity) -> Unit,
    onToggleStar: (RecordingEntity) -> Unit,
    modifier: Modifier = Modifier
) {
    val status by StatusRepository.state.collectAsStateWithLifecycle()
    var autoRecordEnabled by remember { mutableStateOf(AppSettings.autoRecord) }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 680.dp),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item(key = "home_status_card") {
                CompactStatusCard(
                    status = status,
                    onOpenPermissions = onOpenPermissions,
                    onOpenAdb = onOpenAdb
                )
            }

            item(key = "home_quick_stats") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        QuickStatCard(
                            icon = Icons.Filled.GraphicEq,
                            label = stringResource(R.string.home_stat_recordings_label),
                            value = totalRecordingsCount.toString(),
                            unit = stringResource(R.string.home_stat_recordings_unit),
                            modifier = Modifier.weight(1f)
                        )
                        QuickStatCard(
                            icon = Icons.Filled.Storage,
                            label = stringResource(R.string.home_stat_storage_label),
                            value = formatMegabytes(totalStorageBytes),
                            unit = stringResource(R.string.home_stat_storage_unit),
                            modifier = Modifier.weight(1f)
                        )
                    }

                    AutoRecordQuickCard(
                        enabled = autoRecordEnabled,
                        onToggle = { enabled ->
                            autoRecordEnabled = enabled
                            AppSettings.autoRecord = enabled
                        }
                    )
                }
            }

            item(key = "home_latest_header") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.home_latest_recordings),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    TextButton(
                        onClick = onOpenAllRecordings,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("home_view_all_recordings_button")
                    ) {
                        Text(text = stringResource(R.string.home_view_all))
                    }
                }
            }

            if (latestRecordings.isEmpty()) {
                item(key = "home_empty_recordings") {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.medium,
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainer
                        ),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp, vertical = 28.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(52.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.GraphicEq,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(28.dp)
                                )
                            }
                            Text(
                                text = stringResource(R.string.home_empty_title),
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = stringResource(R.string.home_empty_subtitle),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            } else {
                items(latestRecordings, key = { it.id }) { recording ->
                    RecordingItem(
                        recording = recording,
                        isSelected = false,
                        selectionMode = false,
                        onClick = { onSelectRecording(recording) },
                        onLongClick = { onSelectRecording(recording) },
                        onToggleStar = { onToggleStar(recording) }
                    )
                }
            }

            item(key = "home_bottom_spacer") {
                Spacer(modifier = Modifier.height(12.dp))
            }
        }
    }
}

@Composable
private fun CompactStatusCard(
    status: AppStatus,
    onOpenPermissions: () -> Unit,
    onOpenAdb: () -> Unit
) {
    val statusColors = CallRecTheme.statusColors

    val containerColor = when {
        status.ready -> statusColors.readyContainer
        status.connecting -> statusColors.warningContainer
        else -> statusColors.problemContainer
    }
    val contentColor = when {
        status.ready -> statusColors.onReadyContainer
        status.connecting -> statusColors.onWarningContainer
        else -> statusColors.onProblemContainer
    }
    val accentColor = when {
        status.ready -> statusColors.ready
        status.connecting -> statusColors.warning
        else -> statusColors.problem
    }
    val icon = when {
        status.ready -> Icons.Filled.CheckCircle
        status.connecting -> Icons.Filled.Sync
        else -> Icons.Filled.ErrorOutline
    }
    val headline = when {
        status.ready -> stringResource(R.string.home_status_ready_title)
        status.connecting -> stringResource(R.string.home_status_connecting_title)
        else -> stringResource(R.string.home_status_needs_action_title)
    }

    val cardBrush = Brush.linearGradient(
        colors = listOf(
            containerColor,
            accentColor.copy(alpha = 0.14f)
        )
    )

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("home_status_card"),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = Color.Transparent),
        border = BorderStroke(1.dp, accentColor.copy(alpha = 0.4f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(cardBrush)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(accentColor.copy(alpha = 0.18f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = headline,
                        tint = accentColor,
                        modifier = Modifier.size(26.dp)
                    )
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = headline,
                        style = MaterialTheme.typography.titleMedium,
                        color = contentColor
                    )
                    if (status.ready) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.WifiOff,
                                contentDescription = null,
                                tint = contentColor.copy(alpha = 0.85f),
                                modifier = Modifier.size(15.dp)
                            )
                            Text(
                                text = stringResource(R.string.home_status_ready_offline_desc),
                                style = MaterialTheme.typography.bodySmall,
                                color = contentColor.copy(alpha = 0.9f)
                            )
                        }
                    } else {
                        Text(
                            text = status.problem.ifBlank { status.adbDetail },
                            style = MaterialTheme.typography.bodySmall,
                            color = contentColor.copy(alpha = 0.9f)
                        )
                    }
                }
            }

            if (!status.ready && !status.connecting) {
                val missingPermissions = status.missingLabels.isNotEmpty()
                Button(
                    onClick = {
                        if (missingPermissions) onOpenPermissions() else onOpenAdb()
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .testTag("home_status_action_button"),
                    shape = MaterialTheme.shapes.small
                ) {
                    Text(
                        text = if (missingPermissions) {
                            stringResource(R.string.home_status_action_permissions)
                        } else {
                            stringResource(R.string.home_status_action_adb)
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun QuickStatCard(
    icon: ImageVector,
    label: String,
    value: String,
    unit: String,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier,
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.85f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(16.dp)
                    )
                }
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Row(
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = value,
                    style = MaterialTheme.typography.headlineSmall.copy(fontFamily = FontFamily.Monospace),
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = unit,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(bottom = 3.dp)
                )
            }
        }
    }
}

@Composable
private fun AutoRecordQuickCard(
    enabled: Boolean,
    onToggle: (Boolean) -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.85f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Filled.PhoneInTalk,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Column {
                    Text(
                        text = stringResource(R.string.home_auto_record_title),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = if (enabled) {
                            stringResource(R.string.home_auto_record_on)
                        } else {
                            stringResource(R.string.home_auto_record_off)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Spacer(modifier = Modifier.width(8.dp))
            Switch(
                checked = enabled,
                onCheckedChange = onToggle,
                modifier = Modifier.testTag("home_auto_record_switch")
            )
        }
    }
}

private fun formatMegabytes(bytes: Long): String {
    val mb = bytes.coerceAtLeast(0L) / (1024.0 * 1024.0)
    return String.format(Locale.US, "%.2f", mb)
}
