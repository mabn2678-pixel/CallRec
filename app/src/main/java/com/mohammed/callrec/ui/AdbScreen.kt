// app/src/main/java/com/mohammed/callrec/ui/AdbScreen.kt
package com.mohammed.callrec.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mohammed.callrec.adb.AdbController
import com.mohammed.callrec.adb.PairingNotifier
import com.mohammed.callrec.settings.AppSettings
import com.mohammed.callrec.status.StatusRepository
import com.mohammed.callrec.ui.theme.CallRecTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AdbScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    BackHandler(onBack = onBack)

    val context = LocalContext.current
    val appContext = remember(context) { context.applicationContext }
    val clipboardManager = LocalClipboardManager.current
    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()
    val statusColors = CallRecTheme.statusColors

    val appStatus by StatusRepository.state.collectAsStateWithLifecycle()
    val lastError by AdbController.lastError.collectAsStateWithLifecycle()
    val recentAttempts by AdbController.recentAttempts.collectAsStateWithLifecycle()

    var manualPortInput by rememberSaveable { mutableStateOf("") }
    var manualPortLoaded by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        if (!manualPortLoaded) {
            val savedPort = withContext(Dispatchers.IO) {
                AppSettings.init(appContext)
                AppSettings.adbManualPort
            }
            if (savedPort in 1..65535 && manualPortInput.isEmpty()) {
                manualPortInput = savedPort.toString()
            }
            manualPortLoaded = true
        }
    }

    val (statusTitle, statusDesc, statusBg, statusFg, statusAccent, statusIcon) = when {
        appStatus.shellAlive -> AdbStatusStyle(
            title = "متصل وجاهز",
            description = "خدمة الشيل (UID 2000) تعمل باستقلالية — يمكنك إيقاف الواي فاي وتصحيح الأخطاء اللاسلكي الآن.",
            container = statusColors.readyContainer,
            content = statusColors.onReadyContainer,
            accent = statusColors.ready,
            icon = Icons.Filled.CheckCircle
        )
        appStatus.connecting -> AdbStatusStyle(
            title = "جاري الربط...",
            description = appStatus.adbDetail.ifBlank { "جاري الاتصال بخدمة Wireless Debugging المحلية." },
            container = statusColors.warningContainer,
            content = statusColors.onWarningContainer,
            accent = statusColors.warning,
            icon = Icons.Filled.Sync
        )
        !appStatus.adbPaired -> AdbStatusStyle(
            title = "محتاج اقتران",
            description = "اقترن مرة واحدة عبر كود تصحيح الأخطاء اللاسلكي (6 أرقام) لتشغيل خدمة الشيل.",
            container = statusColors.problemContainer,
            content = statusColors.onProblemContainer,
            accent = statusColors.problem,
            icon = Icons.Filled.Key
        )
        else -> AdbStatusStyle(
            title = "محتاج تشغيل",
            description = "الجهاز مقترن بالفعل — فعّل Wireless Debugging مؤقتاً واضغط «اتصل دلوقتي» لتشغيل خدمة الشيل.",
            container = statusColors.warningContainer,
            content = statusColors.onWarningContainer,
            accent = statusColors.warning,
            icon = Icons.Filled.ErrorOutline
        )
    }

    ScreenScaffold(
        title = "إعداد خدمة الشيل والـ ADB",
        onBack = onBack,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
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
                // 1) كارت حالة خدمة الشيل والاقتران
                item(key = "adb_status_card") {
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("adb_status_card"),
                        shape = MaterialTheme.shapes.large,
                        colors = CardDefaults.cardColors(containerColor = statusBg),
                        border = BorderStroke(1.dp, statusAccent.copy(alpha = 0.35f))
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(44.dp)
                                        .clip(CircleShape)
                                        .background(statusAccent.copy(alpha = 0.16f)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = statusIcon,
                                        contentDescription = statusTitle,
                                        tint = statusAccent,
                                        modifier = Modifier.size(24.dp)
                                    )
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = statusTitle,
                                        style = MaterialTheme.typography.titleMedium,
                                        color = statusFg
                                    )
                                    Text(
                                        text = statusDesc,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = statusFg.copy(alpha = 0.9f)
                                    )
                                }
                            }

                            if (lastError.isNotBlank() && !appStatus.shellAlive) {
                                Text(
                                    text = "آخر ملاحظة: $lastError",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = statusFg
                                )
                            }
                        }
                    }
                }

                // 2) أزرار الاقتران والاتصال الفوري ونسخ التشخيص
                item(key = "adb_primary_actions") {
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
                            FlowRow(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Button(
                                    onClick = {
                                        coroutineScope.launch {
                                            withContext(Dispatchers.IO) {
                                                PairingNotifier.show(appContext)
                                            }
                                            snackbarHostState.showSnackbar(
                                                "تم إرسال إشعار الاقتران — اسحب شريط الإشعارات وأدخل كود الـ 6 أرقام"
                                            )
                                        }
                                    },
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("adb_pair_code_button"),
                                    shape = MaterialTheme.shapes.small
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Key,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(text = "اقتران بكود")
                                }

                                FilledTonalButton(
                                    onClick = {
                                        AdbController.requestReconnect(appContext)
                                        coroutineScope.launch {
                                            snackbarHostState.showSnackbar("بدأ الاتصال المحلي وتشغيل خدمة الشيل...")
                                        }
                                    },
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("adb_connect_now_button"),
                                    shape = MaterialTheme.shapes.small
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Link,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(text = "اتصل دلوقتي")
                                }

                                OutlinedButton(
                                    onClick = {
                                        coroutineScope.launch {
                                            val report = withContext(Dispatchers.IO) {
                                                AdbController.diagnostics(appContext)
                                            }
                                            clipboardManager.setText(AnnotatedString(report))
                                            snackbarHostState.showSnackbar("تم نسخ تقرير التشخيص (بدون مفاتيح أو أكواد)")
                                        }
                                    },
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("adb_copy_diagnostics_button"),
                                    shape = MaterialTheme.shapes.small
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.ContentCopy,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(text = "نسخ التشخيص")
                                }
                            }
                        }
                    }
                }

                // 3) خطوات Wireless Debugging بالعربي
                item(key = "adb_steps_card") {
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
                                    imageVector = Icons.Filled.Terminal,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary
                                )
                                Text(
                                    text = "خطوات تفعيل Wireless Debugging (مرة واحدة)",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                            StepLine("1", "اتصل بشبكة الواي فاي وافتح خيارات المطوّر ← تصحيح الأخطاء اللاسلكي (Wireless debugging).")
                            StepLine("2", "اضغط زر «اقتران بكود» بالأعلى ليظهر إشعار CallRec في شريط الإشعارات.")
                            StepLine("3", "افتح «إقران الجهاز برمز إقران» من شاشة النظام، ثم اكتب كود الـ 6 أرقام داخل إشعار CallRec.")
                            StepLine("4", "بعد نجاح التشغيل ورسالة «متصل وجاهز»، يمكنك إيقاف الواي فاي وتصحيح الأخطاء اللاسلكي تماماً.")
                        }
                    }
                }

                // 4) خانة منفذ الاتصال اليدوي مع تطبيقه ومسحه
                item(key = "adb_manual_port_card") {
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
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                text = "منفذ الاتصال اليدوي (اختياري)",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "إذا لم يُكتشف المنفذ تلقائياً، اكتب رقم المنفذ الظاهر أسفل «عنوان IP والمنفذ» في شاشة Wireless debugging.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            OutlinedTextField(
                                value = manualPortInput,
                                onValueChange = { input ->
                                    manualPortInput = input.filter { it.isDigit() }.take(5)
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("adb_manual_port_input"),
                                label = { Text(text = "منفذ الاتصال اليدوي (مثل 39481)") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                shape = MaterialTheme.shapes.small
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Button(
                                    onClick = {
                                        val parsed = manualPortInput.toIntOrNull()
                                        if (parsed == null || parsed !in 1..65535) {
                                            coroutineScope.launch {
                                                snackbarHostState.showSnackbar("أدخل رقم منفذ صحيح بين 1 و 65535")
                                            }
                                        } else {
                                            AdbController.useManualPort(appContext, parsed)
                                            coroutineScope.launch {
                                                snackbarHostState.showSnackbar("تم تطبيق المنفذ $parsed وجاري الاتصال...")
                                            }
                                        }
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .minimumInteractiveComponentSize()
                                        .testTag("adb_apply_port_button"),
                                    shape = MaterialTheme.shapes.small
                                ) {
                                    Text(text = "تطبيق")
                                }

                                OutlinedButton(
                                    onClick = {
                                        manualPortInput = ""
                                        AdbController.clearManualPort(appContext)
                                        coroutineScope.launch {
                                            snackbarHostState.showSnackbar("تم مسح المنفذ اليدوي")
                                        }
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .minimumInteractiveComponentSize()
                                        .testTag("adb_clear_port_button"),
                                    shape = MaterialTheme.shapes.small
                                ) {
                                    Text(text = "مسح")
                                }
                            }
                        }
                    }
                }

                // 5) قائمة آخر المحاولات
                item(key = "adb_attempts_header") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "آخر المحاولات",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        FilledTonalButton(
                            onClick = { StatusRepository.refresh(appContext) },
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("adb_refresh_status_button"),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Refresh,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(text = "تحديث")
                        }
                    }
                }

                if (recentAttempts.isEmpty()) {
                    item(key = "adb_no_attempts") {
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = MaterialTheme.shapes.medium,
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.surfaceContainer
                            ),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                        ) {
                            Text(
                                text = "لا توجد محاولات اتصال مسجّلة في هذه الجلسة بعد.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(16.dp)
                            )
                        }
                    }
                } else {
                    items(recentAttempts) { attempt ->
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = MaterialTheme.shapes.small,
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.surfaceContainer
                            ),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                        ) {
                            Text(
                                text = attempt,
                                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                            )
                        }
                    }
                }

                item(key = "adb_bottom_spacer") {
                    Spacer(modifier = Modifier.height(14.dp))
                }
            }
        }
    }
}

@Composable
private fun StepLine(number: String, text: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.Top
    ) {
        Box(
            modifier = Modifier
                .size(24.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = number,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onPrimaryContainer
            )
        }
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f)
        )
    }
}

private data class AdbStatusStyle(
    val title: String,
    val description: String,
    val container: androidx.compose.ui.graphics.Color,
    val content: androidx.compose.ui.graphics.Color,
    val accent: androidx.compose.ui.graphics.Color,
    val icon: androidx.compose.ui.graphics.vector.ImageVector
)
