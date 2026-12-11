// app/src/main/java/com/mohammed/callrec/ui/SettingsScreen.kt
package com.mohammed.callrec.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.HealthAndSafety
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.PhoneInTalk
import androidx.compose.material.icons.filled.Screenshot
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Timer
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mohammed.callrec.R
import com.mohammed.callrec.security.AppLock
import com.mohammed.callrec.settings.AccentColor
import com.mohammed.callrec.settings.AppLanguage
import com.mohammed.callrec.settings.AppSettings
import com.mohammed.callrec.settings.AutoLockTimeout
import com.mohammed.callrec.settings.LocaleHelper
import com.mohammed.callrec.settings.ThemeMode
import com.mohammed.callrec.ui.theme.accentSwatchColor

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

    val themeMode by AppSettings.themeModeFlow.collectAsStateWithLifecycle()
    val accentColor by AppSettings.accentColorFlow.collectAsStateWithLifecycle()
    val appLanguage by AppSettings.languageFlow.collectAsStateWithLifecycle()
    val autoLockTimeout by AppSettings.autoLockTimeoutFlow.collectAsStateWithLifecycle()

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
            // 1) Appearance & Language (AMOLED/Light/System + 4 Accent Swatches + Arabic/English)
            item(key = "settings_section_appearance") {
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
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Palette,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp)
                            )
                            Text(
                                text = stringResource(R.string.settings_section_appearance),
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }

                        // Theme Mode Selector
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = stringResource(R.string.settings_theme_mode_title),
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            FlowRow(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                ThemeMode.entries.forEach { mode ->
                                    val label = when (mode) {
                                        ThemeMode.SYSTEM -> stringResource(R.string.settings_theme_system)
                                        ThemeMode.DARK -> stringResource(R.string.settings_theme_dark)
                                        ThemeMode.LIGHT -> stringResource(R.string.settings_theme_light)
                                    }
                                    FilterChip(
                                        selected = themeMode == mode,
                                        onClick = { AppSettings.themeMode = mode },
                                        modifier = Modifier.testTag("settings_theme_${mode.name.lowercase()}"),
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

                        // Accent Color Circular Swatches
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(
                                text = stringResource(R.string.settings_accent_color_title),
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceEvenly,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                AccentColor.entries.forEach { accent ->
                                    val label = when (accent) {
                                        AccentColor.EMERALD -> stringResource(R.string.accent_emerald)
                                        AccentColor.ROYAL_BLUE -> stringResource(R.string.accent_royal_blue)
                                        AccentColor.INDIGO -> stringResource(R.string.accent_indigo)
                                        AccentColor.AMBER -> stringResource(R.string.accent_amber)
                                    }
                                    val swatch = accentSwatchColor(accent)
                                    val selected = accentColor == accent

                                    Column(
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(48.dp)
                                                .clip(CircleShape)
                                                .border(
                                                    width = if (selected) 2.5.dp else 1.dp,
                                                    color = if (selected) {
                                                        MaterialTheme.colorScheme.onSurface
                                                    } else {
                                                        MaterialTheme.colorScheme.outlineVariant
                                                    },
                                                    shape = CircleShape
                                                )
                                                .padding(4.dp)
                                                .clip(CircleShape)
                                                .background(swatch)
                                                .clickable(role = Role.RadioButton) {
                                                    AppSettings.accentColor = accent
                                                }
                                                .semantics { contentDescription = label }
                                                .testTag("settings_accent_${accent.name.lowercase()}"),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            if (selected) {
                                                Icon(
                                                    imageVector = Icons.Filled.Check,
                                                    contentDescription = null,
                                                    tint = Color.White,
                                                    modifier = Modifier.size(20.dp)
                                                )
                                            }
                                        }
                                        Text(
                                            text = label,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (selected) {
                                                MaterialTheme.colorScheme.primary
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            }
                                        )
                                    }
                                }
                            }
                        }

                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                        // Language Selector (System / Arabic / English)
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Language,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = stringResource(R.string.settings_language_title),
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                            FlowRow(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                AppLanguage.entries.forEach { lang ->
                                    val label = when (lang) {
                                        AppLanguage.SYSTEM -> stringResource(R.string.settings_lang_system)
                                        AppLanguage.ARABIC -> stringResource(R.string.settings_lang_arabic)
                                        AppLanguage.ENGLISH -> stringResource(R.string.settings_lang_english)
                                    }
                                    FilterChip(
                                        selected = appLanguage == lang,
                                        onClick = {
                                            LocaleHelper.applyLanguage(
                                                context = context,
                                                language = lang,
                                                activity = activity
                                            )
                                        },
                                        modifier = Modifier.testTag("settings_lang_${lang.name.lowercase()}"),
                                        label = { Text(text = label) },
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                            selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                                        )
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 2) Recording Section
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
                            text = stringResource(R.string.settings_section_recording),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.primary
                        )

                        SettingsSwitchItem(
                            icon = Icons.Filled.PhoneInTalk,
                            title = stringResource(R.string.settings_auto_record_title),
                            subtitle = stringResource(R.string.settings_auto_record_subtitle),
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
                                text = stringResource(R.string.settings_audio_quality),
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
                                text = stringResource(R.string.settings_auto_delete_title),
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
                                        0 -> stringResource(R.string.settings_retention_none)
                                        7 -> stringResource(R.string.settings_retention_7d)
                                        30 -> stringResource(R.string.settings_retention_30d)
                                        else -> stringResource(R.string.settings_retention_90d)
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
                                    Text(text = stringResource(R.string.settings_purge_now))
                                }
                            }
                        }
                    }
                }
            }

            // 3) Privacy & Security Section (with Auto-Lock Timeout)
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
                            text = stringResource(R.string.settings_section_privacy),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.primary
                        )

                        SettingsSwitchItem(
                            icon = Icons.Filled.Fingerprint,
                            title = stringResource(R.string.settings_app_lock_title),
                            subtitle = stringResource(R.string.settings_app_lock_subtitle),
                            checked = appLockEnabled,
                            tag = "settings_app_lock_switch",
                            onCheckedChange = onAppLockChanged
                        )

                        if (appLockEnabled) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Timer,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Text(
                                        text = stringResource(R.string.settings_auto_lock_timeout_title),
                                        style = MaterialTheme.typography.titleSmall,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                                FlowRow(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    AutoLockTimeout.entries.forEach { timeout ->
                                        val label = when (timeout) {
                                            AutoLockTimeout.IMMEDIATE ->
                                                stringResource(R.string.settings_auto_lock_immediate)
                                            AutoLockTimeout.THIRTY_SECONDS ->
                                                stringResource(R.string.settings_auto_lock_30s)
                                            AutoLockTimeout.ONE_MINUTE ->
                                                stringResource(R.string.settings_auto_lock_1m)
                                        }
                                        FilterChip(
                                            selected = autoLockTimeout == timeout,
                                            onClick = { AppSettings.autoLockTimeout = timeout },
                                            modifier = Modifier.testTag(
                                                "settings_auto_lock_${timeout.name.lowercase()}"
                                            ),
                                            label = { Text(text = label) },
                                            colors = FilterChipDefaults.filterChipColors(
                                                selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                                selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                                            )
                                        )
                                    }
                                }
                            }
                        }

                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                        SettingsSwitchItem(
                            icon = Icons.Filled.Screenshot,
                            title = stringResource(R.string.settings_allow_screenshots_title),
                            subtitle = stringResource(R.string.settings_allow_screenshots_subtitle),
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

            // 4) Advanced Section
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
                            text = stringResource(R.string.settings_section_advanced),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 6.dp)
                        )

                        AdvancedMenuRow(
                            icon = Icons.Filled.Terminal,
                            title = stringResource(R.string.settings_nav_adb_title),
                            subtitle = stringResource(R.string.settings_nav_adb_subtitle),
                            tag = "settings_nav_adb",
                            onClick = onOpenAdb
                        )
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                        AdvancedMenuRow(
                            icon = Icons.Filled.HealthAndSafety,
                            title = stringResource(R.string.settings_nav_diagnostics_title),
                            subtitle = stringResource(R.string.settings_nav_diagnostics_subtitle),
                            tag = "settings_nav_diagnostics",
                            onClick = onOpenDiagnostics
                        )
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                        AdvancedMenuRow(
                            icon = Icons.Filled.Security,
                            title = stringResource(R.string.settings_nav_permissions_title),
                            subtitle = stringResource(R.string.settings_nav_permissions_subtitle),
                            tag = "settings_nav_permissions",
                            onClick = onOpenPermissions
                        )
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                        AdvancedMenuRow(
                            icon = Icons.Filled.History,
                            title = stringResource(R.string.settings_nav_call_events_title),
                            subtitle = stringResource(R.string.settings_nav_call_events_subtitle),
                            tag = "settings_nav_call_events",
                            onClick = onOpenCallEvents
                        )
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                        AdvancedMenuRow(
                            icon = Icons.Filled.Description,
                            title = stringResource(R.string.settings_nav_logs_title),
                            subtitle = stringResource(R.string.settings_nav_logs_subtitle),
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
