// app/src/main/java/com/mohammed/callrec/ui/DiagnosticsScreen.kt
package com.mohammed.callrec.ui

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SettingsEthernet
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mohammed.callrec.R
import com.mohammed.callrec.capture.CaptureBackend
import com.mohammed.callrec.capture.SelfTestResult
import com.mohammed.callrec.log.CrashLogger
import com.mohammed.callrec.permissions.isBatteryOptimizationIgnored
import com.mohammed.callrec.permissions.requestIgnoreBatteryOptimization
import com.mohammed.callrec.shell.ShellBinderBridge
import com.mohammed.callrec.status.StatusRepository
import com.mohammed.callrec.ui.theme.CallRecTheme
import kotlinx.coroutines.launch

@Composable
fun DiagnosticsScreen(
    onBack: () -> Unit,
    onOpenPermissions: () -> Unit,
    onOpenAdb: () -> Unit,
    modifier: Modifier = Modifier
) {
    BackHandler(onBack = onBack)

    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val coroutineScope = rememberCoroutineScope()
    val statusColors = CallRecTheme.statusColors

    val appStatus by StatusRepository.state.collectAsStateWithLifecycle()
    val lastBinderEvent by ShellBinderBridge.lastEvent.collectAsStateWithLifecycle()

    var batteryIgnored by remember { mutableStateOf(isBatteryOptimizationIgnored(context)) }
    var exitReasons by remember { mutableStateOf(CrashLogger.getPreviousExitReasons(context)) }
    var shellUid by remember(appStatus.shellAlive) {
        mutableStateOf(
            if (appStatus.shellAlive) {
                runCatching { ShellBinderBridge.service()?.uid ?: -1 }.getOrDefault(-1)
            } else {
                -1
            }
        )
    }

    var selfTestRunning by remember { mutableStateOf(false) }
    var selfTestResult by remember { mutableStateOf<SelfTestResult?>(null) }

    fun refreshDiagnostics() {
        StatusRepository.refresh(context)
        batteryIgnored = isBatteryOptimizationIgnored(context)
        exitReasons = CrashLogger.getPreviousExitReasons(context)
        shellUid = if (ShellBinderBridge.isAlive()) {
            runCatching { ShellBinderBridge.service()?.uid ?: -1 }.getOrDefault(-1)
        } else {
            -1
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                refreshDiagnostics()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    ScreenScaffold(
        title = stringResource(R.string.diag_title),
        onBack = onBack,
        actions = {
            IconButton(
                onClick = { refreshDiagnostics() },
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("diagnostics_refresh_button")
            ) {
                Icon(
                    imageVector = Icons.Filled.Refresh,
                    contentDescription = stringResource(R.string.diag_cd_refresh)
                )
            }
        },
        modifier = modifier
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter
        ) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 680.dp),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                item(key = "diag_permissions_card") {
                    val allGranted = appStatus.missingLabels.isEmpty()
                    DiagnosticStatusCard(
                        icon = Icons.Filled.VerifiedUser,
                        title = stringResource(R.string.diag_permissions_title),
                        badgeText = if (allGranted) {
                            stringResource(R.string.diag_badge_complete)
                        } else {
                            stringResource(R.string.diag_badge_missing, appStatus.missingLabels.size)
                        },
                        isOk = allGranted,
                        body = if (allGranted) {
                            stringResource(R.string.diag_permissions_ok)
                        } else {
                            stringResource(
                                R.string.diag_permissions_missing,
                                appStatus.missingLabels.joinToString(", ")
                            )
                        },
                        actionLabel = stringResource(
                            if (allGranted) R.string.diag_action_review_perms
                            else R.string.diag_action_grant_perms
                        ),
                        actionTag = "diag_open_permissions_button",
                        onAction = onOpenPermissions
                    )
                }

                item(key = "diag_shell_binder_card") {
                    val alive = appStatus.shellAlive
                    val uidText = if (alive && shellUid >= 0) "UID: $shellUid" else "UID: --"
                    DiagnosticStatusCard(
                        icon = Icons.Filled.SettingsEthernet,
                        title = stringResource(R.string.diag_shell_title),
                        badgeText = stringResource(
                            if (alive) R.string.diag_badge_alive else R.string.diag_badge_stopped
                        ),
                        isOk = alive,
                        body = buildString {
                            appendLine(uidText)
                            appendLine(appStatus.shellDetail.ifBlank { ShellBinderBridge.describe() })
                            append(lastBinderEvent)
                        },
                        actionLabel = stringResource(
                            if (alive) R.string.diag_action_manage_adb else R.string.diag_action_start_adb
                        ),
                        actionTag = "diag_open_adb_button",
                        onAction = onOpenAdb
                    )
                }

                item(key = "diag_battery_card") {
                    DiagnosticStatusCard(
                        icon = Icons.Filled.BatteryChargingFull,
                        title = stringResource(R.string.diag_battery_title),
                        badgeText = stringResource(
                            if (batteryIgnored) R.string.diag_badge_exempt else R.string.diag_badge_restricted
                        ),
                        isOk = batteryIgnored,
                        body = stringResource(
                            if (batteryIgnored) R.string.diag_battery_ok else R.string.diag_battery_restricted
                        ),
                        actionLabel = if (batteryIgnored) null else stringResource(R.string.diag_action_request_battery),
                        actionTag = "diag_request_battery_button",
                        onAction = { requestIgnoreBatteryOptimization(context) }
                    )
                }

                item(key = "diag_self_test_card") {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.large,
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainer
                        ),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.GraphicEq,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary
                                )
                                Column {
                                    Text(
                                        text = stringResource(R.string.diag_self_test_title),
                                        style = MaterialTheme.typography.titleMedium,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = stringResource(R.string.diag_self_test_desc),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }

                            Button(
                                onClick = {
                                    if (selfTestRunning) return@Button
                                    selfTestRunning = true
                                    coroutineScope.launch {
                                        val res = CaptureBackend.runSelfTest(context.applicationContext)
                                        selfTestResult = res
                                        selfTestRunning = false
                                        refreshDiagnostics()
                                    }
                                },
                                enabled = !selfTestRunning,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .minimumInteractiveComponentSize()
                                    .testTag("diag_run_self_test_button"),
                                shape = MaterialTheme.shapes.small
                            ) {
                                if (selfTestRunning) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(18.dp),
                                        strokeWidth = 2.dp,
                                        color = MaterialTheme.colorScheme.onPrimary
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(text = stringResource(R.string.action_self_test_running))
                                } else {
                                    Icon(
                                        imageVector = Icons.Filled.GraphicEq,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(text = stringResource(R.string.action_run_self_test))
                                }
                            }

                            selfTestResult?.let { res ->
                                val bg = if (res.success) statusColors.readyContainer else statusColors.problemContainer
                                val fg = if (res.success) statusColors.onReadyContainer else statusColors.onProblemContainer
                                Surface(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = MaterialTheme.shapes.medium,
                                    color = bg
                                ) {
                                    Column(
                                        modifier = Modifier.padding(12.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Text(
                                            text = res.summaryArabic,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = fg
                                        )
                                        Text(
                                            text = "State=${res.state} | Bytes=${res.bytesWritten} | Peak=${res.maxPeakLevel}",
                                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                            color = fg.copy(alpha = 0.85f)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                item(key = "diag_exit_reasons_card") {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.large,
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainer
                        ),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Memory,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary
                                )
                                Text(
                                    text = stringResource(R.string.section_exit_reasons),
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                            if (exitReasons.isEmpty()) {
                                Text(
                                    text = stringResource(R.string.diag_exit_reasons_empty),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            } else {
                                exitReasons.forEach { reason ->
                                    Text(
                                        text = "• ${reason.arabicLabel} (${reason.formattedTimestamp}) — ${reason.reasonName}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (reason.isCritical) statusColors.problem else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }

                item(key = "diag_bottom_spacer") {
                    Spacer(modifier = Modifier.height(14.dp))
                }
            }
        }
    }
}

@Composable
private fun DiagnosticStatusCard(
    icon: ImageVector,
    title: String,
    badgeText: String,
    isOk: Boolean,
    body: String,
    actionLabel: String?,
    actionTag: String,
    onAction: () -> Unit
) {
    val statusColors = CallRecTheme.statusColors
    val badgeBg = if (isOk) statusColors.readyContainer else statusColors.problemContainer
    val badgeFg = if (isOk) statusColors.onReadyContainer else statusColors.onProblemContainer
    val accent = if (isOk) statusColors.ready else statusColors.problem

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(badgeBg),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                            tint = accent,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }

                Surface(
                    shape = RoundedCornerShape(50),
                    color = badgeBg
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = if (isOk) Icons.Filled.CheckCircle else Icons.Filled.ErrorOutline,
                            contentDescription = null,
                            tint = accent,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = badgeText,
                            style = MaterialTheme.typography.labelSmall,
                            color = badgeFg
                        )
                    }
                }
            }

            Text(
                text = body,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            if (actionLabel != null) {
                FilledTonalButton(
                    onClick = onAction,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag(actionTag),
                    shape = MaterialTheme.shapes.small
                ) {
                    Text(text = actionLabel)
                }
            }
        }
    }
}
