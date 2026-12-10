// app/src/main/java/com/mohammed/callrec/ui/PermissionsScreen.kt
package com.mohammed.callrec.ui

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Contacts
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.PhoneInTalk
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.mohammed.callrec.R
import com.mohammed.callrec.log.AppLogger
import com.mohammed.callrec.permissions.AppPermission
import com.mohammed.callrec.permissions.getMissingPermissions
import com.mohammed.callrec.permissions.isBatteryOptimizationIgnored
import com.mohammed.callrec.permissions.openAppSettings
import com.mohammed.callrec.permissions.requestIgnoreBatteryOptimization
import com.mohammed.callrec.ui.theme.CallRecTheme
import kotlinx.coroutines.launch

private const val PERMISSIONS_UI_TAG = "PermissionsScreen"

@Composable
fun PermissionsScreen(
    onBack: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()

    if (onBack != null) {
        BackHandler(onBack = onBack)
    }

    var grantedMap by remember {
        mutableStateOf(AppPermission.entries.associateWith { it.isGranted(context) })
    }
    var batteryIgnored by remember {
        mutableStateOf(isBatteryOptimizationIgnored(context))
    }
    var pendingSinglePermission by remember { mutableStateOf<AppPermission?>(null) }
    var awaitingBatteryReturn by remember { mutableStateOf(false) }

    fun refreshStates(logBatteryReturn: Boolean = false) {
        grantedMap = AppPermission.entries.associateWith { it.isGranted(context) }
        val newBatteryState = isBatteryOptimizationIgnored(context)
        if (logBatteryReturn && awaitingBatteryReturn) {
            awaitingBatteryReturn = false
            AppLogger.i(
                tag = PERMISSIONS_UI_TAG,
                msg = "نتيجة استثناء توفير البطارية بعد العودة: ${if (newBatteryState) "مستثنى (GRANTED)" else "لا يزال مقيّداً (DENIED)"}"
            )
        }
        batteryIgnored = newBatteryState
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                refreshStates(logBatteryReturn = true)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val allAlreadyGrantedMsg = stringResource(R.string.permissions_all_already_granted)

    val singlePermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        val requested = pendingSinglePermission
        pendingSinglePermission = null
        refreshStates()

        if (requested != null) {
            if (isGranted) {
                AppLogger.i(
                    tag = PERMISSIONS_UI_TAG,
                    msg = "نتيجة طلب الصلاحية [${requested.name} - ${requested.label}]: ممنوحة (GRANTED)"
                )
            } else {
                AppLogger.w(
                    tag = PERMISSIONS_UI_TAG,
                    msg = "نتيجة طلب الصلاحية [${requested.name} - ${requested.label}]: مرفوضة (DENIED)"
                )
            }
            val msg = if (isGranted) {
                context.getString(R.string.permissions_snackbar_granted, requested.label)
            } else {
                context.getString(R.string.permissions_snackbar_denied, requested.label)
            }
            coroutineScope.launch { snackbarHostState.showSnackbar(msg) }
        }
    }

    val multiplePermissionsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        refreshStates()
        var grantedCount = 0
        var deniedCount = 0
        results.forEach { (manifestPerm, granted) ->
            val matched = AppPermission.entries.firstOrNull { it.manifestPermission == manifestPerm }
            val displayName = matched?.let { "${it.name} - ${it.label}" } ?: manifestPerm
            if (granted) {
                grantedCount++
                AppLogger.i(PERMISSIONS_UI_TAG, "نتيجة الطلب الجماعي [$displayName]: ممنوحة (GRANTED)")
            } else {
                deniedCount++
                AppLogger.w(PERMISSIONS_UI_TAG, "نتيجة الطلب الجماعي [$displayName]: مرفوضة (DENIED)")
            }
        }
        val msg = context.getString(
            R.string.permissions_snackbar_batch_result,
            grantedCount,
            deniedCount
        )
        coroutineScope.launch { snackbarHostState.showSnackbar(msg) }
    }

    val requiredPermissions = remember { AppPermission.entries.filter { it.isRequired() } }
    val grantedRequiredCount = requiredPermissions.count { grantedMap[it] == true }
    val missingCount = requiredPermissions.size - grantedRequiredCount
    val statusColors = CallRecTheme.statusColors

    ScreenScaffold(
        title = stringResource(R.string.nav_permissions_title),
        modifier = modifier,
        onBack = onBack,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) }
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
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item(key = "permissions_summary") {
                    PermissionsSummaryBanner(
                        grantedCount = grantedRequiredCount,
                        totalCount = requiredPermissions.size,
                        allReady = missingCount == 0 && batteryIgnored
                    )
                }

                item(key = "permissions_top_actions") {
                    PermissionsTopActionsCard(
                        missingCount = missingCount,
                        batteryIgnored = batteryIgnored,
                        onRequestAllMissing = {
                            val missing = getMissingPermissions(context)
                            if (missing.isEmpty()) {
                                AppLogger.i(
                                    PERMISSIONS_UI_TAG,
                                    "طلب كل الناقص: جميع الصلاحيات المطلوبة ممنوحة بالفعل"
                                )
                                coroutineScope.launch {
                                    snackbarHostState.showSnackbar(allAlreadyGrantedMsg)
                                }
                            } else {
                                val names = missing.joinToString(", ") { it.name }
                                AppLogger.i(
                                    PERMISSIONS_UI_TAG,
                                    "بدء طلب الصلاحيات الناقصة (${missing.size}): $names"
                                )
                                multiplePermissionsLauncher.launch(
                                    missing.map { it.manifestPermission }.toTypedArray()
                                )
                            }
                        },
                        onRequestBatteryExemption = {
                            awaitingBatteryReturn = true
                            requestIgnoreBatteryOptimization(context)
                        },
                        onOpenSettings = {
                            openAppSettings(context)
                        }
                    )
                }

                item(key = "battery_status_card") {
                    BatteryOptimizationCard(
                        isIgnored = batteryIgnored,
                        onRequestExemption = {
                            awaitingBatteryReturn = true
                            requestIgnoreBatteryOptimization(context)
                        }
                    )
                }

                items(
                    items = AppPermission.entries,
                    key = { it.name }
                ) { permission ->
                    val isRequired = permission.isRequired()
                    val isGranted = grantedMap[permission] == true
                    PermissionItemCard(
                        permission = permission,
                        icon = iconForPermission(permission),
                        isRequired = isRequired,
                        isGranted = isGranted,
                        onGrantClick = {
                            pendingSinglePermission = permission
                            AppLogger.i(
                                tag = PERMISSIONS_UI_TAG,
                                msg = "بدء طلب صلاحية فردية [${permission.name} - ${permission.label}]"
                            )
                            singlePermissionLauncher.launch(permission.manifestPermission)
                        }
                    )
                }

                item(key = "bottom_pad") {
                    Spacer(modifier = Modifier.height(16.dp))
                }
            }
        }
    }
}

@Composable
private fun PermissionsSummaryBanner(
    grantedCount: Int,
    totalCount: Int,
    allReady: Boolean
) {
    val statusColors = CallRecTheme.statusColors
    val containerColor = if (allReady) statusColors.readyContainer else statusColors.problemContainer
    val contentColor = if (allReady) statusColors.onReadyContainer else statusColors.onProblemContainer
    val accentColor = if (allReady) statusColors.ready else statusColors.problem

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = containerColor),
        border = BorderStroke(1.dp, accentColor.copy(alpha = 0.35f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(accentColor.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (allReady) Icons.Filled.VerifiedUser else Icons.Filled.Security,
                    contentDescription = null,
                    tint = accentColor,
                    modifier = Modifier.size(24.dp)
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = stringResource(R.string.permissions_count_format, grantedCount, totalCount),
                    style = MaterialTheme.typography.titleMedium,
                    color = contentColor
                )
                Text(
                    text = if (allReady) {
                        stringResource(R.string.permissions_summary_ready)
                    } else {
                        stringResource(R.string.permissions_summary_missing)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = contentColor.copy(alpha = 0.88f)
                )
            }
        }
    }
}

@Composable
private fun PermissionsTopActionsCard(
    missingCount: Int,
    batteryIgnored: Boolean,
    onRequestAllMissing: () -> Unit,
    onRequestBatteryExemption: () -> Unit,
    onOpenSettings: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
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
            Button(
                onClick = onRequestAllMissing,
                modifier = Modifier
                    .fillMaxWidth()
                    .minimumInteractiveComponentSize()
                    .testTag("request_all_missing_permissions_button"),
                shape = MaterialTheme.shapes.small
            ) {
                Icon(
                    imageVector = Icons.Filled.Security,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = if (missingCount > 0) {
                        "${stringResource(R.string.permissions_action_request_all)} ($missingCount)"
                    } else {
                        stringResource(R.string.permissions_action_request_all)
                    }
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilledTonalButton(
                    onClick = onRequestBatteryExemption,
                    modifier = Modifier
                        .weight(1f)
                        .minimumInteractiveComponentSize()
                        .testTag("request_battery_exemption_button"),
                    shape = MaterialTheme.shapes.small,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = if (batteryIgnored) {
                            CallRecTheme.statusColors.readyContainer
                        } else {
                            MaterialTheme.colorScheme.secondaryContainer
                        },
                        contentColor = if (batteryIgnored) {
                            CallRecTheme.statusColors.onReadyContainer
                        } else {
                            MaterialTheme.colorScheme.onSecondaryContainer
                        }
                    )
                ) {
                    Icon(
                        imageVector = Icons.Filled.BatteryChargingFull,
                        contentDescription = null,
                        modifier = Modifier.size(17.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = stringResource(R.string.permissions_action_battery),
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                OutlinedButton(
                    onClick = onOpenSettings,
                    modifier = Modifier
                        .weight(1f)
                        .minimumInteractiveComponentSize()
                        .testTag("open_app_settings_button"),
                    shape = MaterialTheme.shapes.small,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Settings,
                        contentDescription = null,
                        modifier = Modifier.size(17.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = stringResource(R.string.permissions_action_open_settings),
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun BatteryOptimizationCard(
    isIgnored: Boolean,
    onRequestExemption: () -> Unit
) {
    val statusColors = CallRecTheme.statusColors
    val badgeBg = if (isIgnored) statusColors.readyContainer else statusColors.warningContainer
    val badgeFg = if (isIgnored) statusColors.onReadyContainer else statusColors.onWarningContainer

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(badgeBg),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Filled.BatteryChargingFull,
                    contentDescription = null,
                    tint = badgeFg,
                    modifier = Modifier.size(22.dp)
                )
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = stringResource(R.string.permissions_battery_title),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = badgeBg
                    ) {
                        Text(
                            text = if (isIgnored) {
                                stringResource(R.string.permissions_battery_exempt)
                            } else {
                                stringResource(R.string.permissions_battery_restricted)
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = badgeFg,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                        )
                    }
                }
                Text(
                    text = stringResource(R.string.permissions_battery_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (!isIgnored) {
                FilledTonalButton(
                    onClick = onRequestExemption,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("battery_card_grant_button"),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                ) {
                    Text(text = stringResource(R.string.permissions_action_grant))
                }
            }
        }
    }
}

@Composable
private fun PermissionItemCard(
    permission: AppPermission,
    icon: ImageVector,
    isRequired: Boolean,
    isGranted: Boolean,
    onGrantClick: () -> Unit
) {
    val statusColors = CallRecTheme.statusColors
    val badgeBg = if (isGranted) statusColors.readyContainer else statusColors.problemContainer
    val badgeFg = if (isGranted) statusColors.onReadyContainer else statusColors.onProblemContainer
    val accent = if (isGranted) statusColors.ready else statusColors.problem

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("permission_card_${permission.name.lowercase()}"),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(
            width = 1.dp,
            color = if (isGranted) {
                MaterialTheme.colorScheme.outlineVariant
            } else {
                statusColors.problem.copy(alpha = 0.35f)
            }
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(badgeBg),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(22.dp)
                    )
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = permission.label,
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = badgeBg
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = if (isGranted) Icons.Filled.CheckCircle else Icons.Filled.ErrorOutline,
                                    contentDescription = null,
                                    tint = accent,
                                    modifier = Modifier.size(13.dp)
                                )
                                Text(
                                    text = when {
                                        !isRequired -> stringResource(R.string.permissions_status_not_required)
                                        isGranted -> stringResource(R.string.permissions_status_granted)
                                        else -> stringResource(R.string.permissions_status_missing)
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = badgeFg
                                )
                            }
                        }
                    }

                    Text(
                        text = permission.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                if (isRequired && !isGranted) {
                    FilledTonalButton(
                        onClick = onGrantClick,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("grant_permission_${permission.name.lowercase()}"),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                    ) {
                        Text(text = stringResource(R.string.permissions_action_grant))
                    }
                }
            }
        }
    }
}

private fun iconForPermission(permission: AppPermission): ImageVector = when (permission) {
    AppPermission.RECORD_AUDIO -> Icons.Filled.Mic
    AppPermission.READ_PHONE_STATE -> Icons.Filled.PhoneInTalk
    AppPermission.READ_CALL_LOG -> Icons.Filled.History
    AppPermission.READ_CONTACTS -> Icons.Filled.Contacts
    AppPermission.POST_NOTIFICATIONS -> Icons.Filled.Notifications
}
