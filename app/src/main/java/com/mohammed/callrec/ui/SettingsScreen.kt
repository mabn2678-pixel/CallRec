// app/src/main/java/com/mohammed/callrec/ui/SettingsScreen.kt
package com.mohammed.callrec.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.HealthAndSafety
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.PhoneInTalk
import androidx.compose.material.icons.filled.Screenshot
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.mohammed.callrec.security.AppLock
import com.mohammed.callrec.settings.AppSettings

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    appLockEnabled: Boolean,
    onAppLockChanged: (Boolean) -> Unit,
    onPurgeOldNow: (Int) -> Unit,
    onOpenAdb: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    onOpenPermissions: () -> Unit,
    onOpenCallEvents: () -> Unit,
    onOpenLogs: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val activity = remember(context) { context.findFragmentActivity() }

    var autoRecord by remember { mutableStateOf(AppSettings.autoRecord) }
    var sampleRate by remember { mutableIntStateOf(AppSettings.sampleRate) }
    var retentionDays by remember { mutableIntStateOf(AppSettings.retentionDays) }
    var allowScreenshots by remember { mutableStateOf(AppSettings.allowScreenshots) }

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
            // 1) قسم التسجيل
            item(key = "settings_section_recording") {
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
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Text(
                            text = "التسجيل",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.primary
                        )

                        SettingsSwitchItem(
                            icon = Icons.Filled.PhoneInTalk,
                            title = "التسجيل التلقائي للمكالمات",
                            subtitle = "بدء وإيقاف التسجيل تلقائياً مع كل مكالمة واردة أو صادرة",
                            checked = autoRecord,
                            tag = "settings_auto_record_switch",
                            onCheckedChange = { enabled ->
                                autoRecord = enabled
                                AppSettings.autoRecord = enabled
                            }
                        )

                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = "جودة الصوت",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            FlowRow(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                AppSettings.SAMPLE_RATE_OPTIONS.forEach { rate ->
                                    val label = when (rate) {
                                        8000 -> "8kHz"
                                        16000 -> "16kHz"
                                        else -> "44.1kHz"
                                    }
                                    FilterChip(
                                        selected = sampleRate == rate,
                                        onClick = {
                                            sampleRate = rate
                                            AppSettings.sampleRate = rate
                                        },
                                        modifier = Modifier.testTag("settings_sample_rate_$rate"),
                                        label = { Text(text = label) },
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                            selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                                        )
                                    )
                                }
                            }
                        }

                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = "الحذف التلقائي (لا يحذف التسجيلات المميزة بنجمة)",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            FlowRow(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                AppSettings.RETENTION_DAYS_OPTIONS.forEach { days ->
                                    val label = when (days) {
                                        0 -> "بدون"
                                        7 -> "7 أيام"
                                        30 -> "30 يوماً"
                                        else -> "90 يوماً"
                                    }
                                    FilterChip(
                                        selected = retentionDays == days,
                                        onClick = {
                                            retentionDays = days
                                            AppSettings.retentionDays = days
                                        },
                                        modifier = Modifier.testTag("settings_retention_$days"),
                                        label = { Text(text = label) },
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                            selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                                        )
                                    )
                                }
                            }

                            if (retentionDays > 0) {
                                FilledTonalButton(
                                    onClick = { onPurgeOldNow(retentionDays) },
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("settings_purge_now_button"),
                                    shape = MaterialTheme.shapes.small
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.CleaningServices,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(text = "تنظيف التسجيلات القديمة الآن")
                                }
                            }
                        }
                    }
                }
            }

            // 2) قسم الخصوصية والأمان
            item(key = "settings_section_privacy") {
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
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Text(
                            text = "الخصوصية والأمان",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.primary
                        )

                        SettingsSwitchItem(
                            icon = Icons.Filled.Fingerprint,
                            title = "قفل التطبيق بالبصمة",
                            subtitle = "يتطلب التحقق بالبصمة أو قفل الجهاز عند فتح التطبيق",
                            checked = appLockEnabled,
                            tag = "settings_app_lock_switch",
                            onCheckedChange = onAppLockChanged
                        )

                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                        SettingsSwitchItem(
                            icon = Icons.Filled.Screenshot,
                            title = "السماح بلقطات الشاشة",
                            subtitle = "مقفول افتراضياً لتفعيل FLAG_SECURE وحماية الخصوصية",
                            checked = allowScreenshots,
                            tag = "settings_allow_screenshots_switch",
                            onCheckedChange = { enabled ->
                                allowScreenshots = enabled
                                AppSettings.allowScreenshots = enabled
                                if (activity != null) {
                                    AppLock.applyWindowSecurity(activity)
                                }
                            }
                        )
                    }
                }
            }

            // 3) قسم متقدم (عناصر قائمة تفتح الشاشات الفرعية الخمس)
            item(key = "settings_section_advanced") {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.large,
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainer
                    ),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = "متقدم",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 6.dp)
                        )

                        AdvancedMenuRow(
                            icon = Icons.Filled.Terminal,
                            title = "إعداد خدمة الشيل والـ ADB",
                            subtitle = "الاقتران المحلي، المنفذ اليدوي، وتشغيل خدمة UID 2000",
                            tag = "settings_nav_adb",
                            onClick = onOpenAdb
                        )
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                        AdvancedMenuRow(
                            icon = Icons.Filled.HealthAndSafety,
                            title = "التشخيص",
                            subtitle = "حالة الصلاحيات، Shell Binder، البطارية، واختبار 10 ثوانٍ",
                            tag = "settings_nav_diagnostics",
                            onClick = onOpenDiagnostics
                        )
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                        AdvancedMenuRow(
                            icon = Icons.Filled.Security,
                            title = "الصلاحيات",
                            subtitle = "منح صلاحيات المكالمات والميكروفون واستثناء البطارية",
                            tag = "settings_nav_permissions",
                            onClick = onOpenPermissions
                        )
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                        AdvancedMenuRow(
                            icon = Icons.Filled.History,
                            title = "أحداث المكالمات",
                            subtitle = "سجل حالات PHONE_STATE والبدء والتوقف الأخير",
                            tag = "settings_nav_call_events",
                            onClick = onOpenCallEvents
                        )
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                        AdvancedMenuRow(
                            icon = Icons.Filled.Description,
                            title = "سجل التطبيق",
                            subtitle = "عرض ونسخ ومسح ملف app.log الداخلي",
                            tag = "settings_nav_logs",
                            onClick = onOpenLogs
                        )
                    }
                }
            }

            item(key = "settings_bottom_spacer") {
                Spacer(modifier = Modifier.height(14.dp))
            }
        }
    }
}

@Composable
private fun SettingsSwitchItem(
    icon: ImageVector,
    title: String,
    subtitle: String,
    checked: Boolean,
    tag: String,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(22.dp)
            )
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(tag)
        )
    }
}

@Composable
private fun AdvancedMenuRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    tag: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp)
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(22.dp)
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Icon(
            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
