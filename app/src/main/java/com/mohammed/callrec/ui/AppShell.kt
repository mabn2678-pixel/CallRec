// app/src/main/java/com/mohammed/callrec/ui/AppShell.kt
package com.mohammed.callrec.ui

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mohammed.callrec.R
import com.mohammed.callrec.data.RecordingRepository
import com.mohammed.callrec.security.AppLock
import com.mohammed.callrec.settings.AppSettings
import com.mohammed.callrec.status.StatusRepository
import kotlinx.coroutines.launch

enum class ShellTab(
    val route: String,
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector
) {
    HOME("tab_home", "الرئيسية", Icons.Filled.Home, Icons.Outlined.Home),
    RECORDINGS("tab_recordings", "التسجيلات", Icons.Filled.GraphicEq, Icons.Outlined.GraphicEq),
    SETTINGS("tab_settings", "الإعدادات", Icons.Filled.Settings, Icons.Outlined.Settings)
}

enum class ShellRoute {
    HOME,
    RECORDINGS,
    SETTINGS,
    ADB,
    DIAGNOSTICS,
    PERMISSIONS,
    CALL_EVENTS,
    LOGS
}

private const val EXIT_CONFIRM_WINDOW_MS = 2_000L

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppShell(
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val activity = remember(context) { context.findFragmentActivity() }
    val coroutineScope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(context) {
        AppSettings.init(context)
        StatusRepository.init(context)
    }

    var appLockEnabled by remember { mutableStateOf(AppSettings.appLockEnabled) }
    val unlocked by AppLock.unlocked.collectAsStateWithLifecycle()

    // تغليف التطبيق بشاشة القفل إذا كان القفل مفعّلاً وحالة AppLock.unlocked == false (في الذاكرة فقط)
    if (appLockEnabled && !unlocked) {
        LockScreen(
            onUnlocked = {
                StatusRepository.refresh(context)
            },
            modifier = modifier
        )
        return
    }

    val repository = remember(context) { RecordingRepository.getInstance(context) }
    val allRecordings by repository.observeAll().collectAsStateWithLifecycle(initialValue = emptyList())
    val totalSizeBytes by repository.totalSizeBytes().collectAsStateWithLifecycle(initialValue = 0L)

    // حفظ سجل الشاشات والتسجيل المفتوح عبر rememberSaveable للحفاظ على المشغّل عند العودة من CreateDocument
    var backStackNames by rememberSaveable { mutableStateOf(listOf(ShellRoute.HOME.name)) }
    var selectedRecordingId by rememberSaveable { mutableStateOf<Long?>(null) }
    var lastBackPressMs by remember { mutableLongStateOf(0L) }

    val backStack = remember(backStackNames) {
        backStackNames.mapNotNull { name ->
            runCatching { ShellRoute.valueOf(name) }.getOrNull()
        }.ifEmpty { listOf(ShellRoute.HOME) }
    }
    val currentRoute = backStack.last()

    fun pushRoute(route: ShellRoute) {
        if (backStack.lastOrNull() == route) return
        backStackNames = (backStack + route).map { it.name }
    }

    fun selectTab(tab: ShellTab) {
        val targetRoute = when (tab) {
            ShellTab.HOME -> ShellRoute.HOME
            ShellTab.RECORDINGS -> ShellRoute.RECORDINGS
            ShellTab.SETTINGS -> ShellRoute.SETTINGS
        }
        backStackNames = if (targetRoute == ShellRoute.HOME) {
            listOf(ShellRoute.HOME.name)
        } else {
            listOf(ShellRoute.HOME.name, targetRoute.name)
        }
    }

    fun popBack() {
        if (backStack.size > 1) {
            backStackNames = backStack.dropLast(1).map { it.name }
            StatusRepository.refresh(context)
            return
        }
        if (currentRoute != ShellRoute.HOME) {
            backStackNames = listOf(ShellRoute.HOME.name)
            return
        }

        // في الرئيسية: أول ضغطة تعرض Toast "اضغط مرة أخرى للخروج"، والثانية خلال ثانيتين تغلق التطبيق
        val now = System.currentTimeMillis()
        if (now - lastBackPressMs <= EXIT_CONFIRM_WINDOW_MS) {
            activity?.finish()
        } else {
            lastBackPressMs = now
            Toast.makeText(context, "اضغط مرة أخرى للخروج", Toast.LENGTH_SHORT).show()
        }
    }

    BackHandler(enabled = selectedRecordingId == null) {
        popBack()
    }

    when (currentRoute) {
        ShellRoute.ADB -> {
            AdbScreen(
                onBack = { popBack() },
                modifier = modifier
            )
        }

        ShellRoute.DIAGNOSTICS -> {
            DiagnosticsScreen(
                onBack = { popBack() },
                onOpenPermissions = { pushRoute(ShellRoute.PERMISSIONS) },
                onOpenAdb = { pushRoute(ShellRoute.ADB) },
                modifier = modifier
            )
        }

        ShellRoute.PERMISSIONS -> {
            PermissionsScreen(
                onBack = { popBack() },
                modifier = modifier
            )
        }

        ShellRoute.CALL_EVENTS -> {
            CallEventsScreen(
                onBack = { popBack() },
                modifier = modifier
            )
        }

        ShellRoute.LOGS -> {
            LogScreen(
                onBack = { popBack() },
                modifier = modifier
            )
        }

        ShellRoute.HOME,
        ShellRoute.RECORDINGS,
        ShellRoute.SETTINGS -> {
            val activeTab = when (currentRoute) {
                ShellRoute.RECORDINGS -> ShellTab.RECORDINGS
                ShellRoute.SETTINGS -> ShellTab.SETTINGS
                else -> ShellTab.HOME
            }
            val topBarTitle = when (activeTab) {
                ShellTab.HOME -> stringResource(R.string.app_name)
                ShellTab.RECORDINGS -> "التسجيلات"
                ShellTab.SETTINGS -> "الإعدادات"
            }

            Scaffold(
                modifier = modifier.fillMaxSize(),
                containerColor = MaterialTheme.colorScheme.background,
                contentWindowInsets = WindowInsets.safeDrawing,
                topBar = {
                    Column {
                        TopAppBar(
                            title = {
                                Text(
                                    text = topBarTitle,
                                    style = MaterialTheme.typography.titleLarge,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            },
                            colors = TopAppBarDefaults.topAppBarColors(
                                containerColor = MaterialTheme.colorScheme.surface,
                                titleContentColor = MaterialTheme.colorScheme.onSurface
                            )
                        )
                        HorizontalDivider(
                            thickness = 1.dp,
                            color = MaterialTheme.colorScheme.outlineVariant
                        )
                    }
                },
                snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
                bottomBar = {
                    Column {
                        HorizontalDivider(
                            thickness = 1.dp,
                            color = MaterialTheme.colorScheme.outlineVariant
                        )
                        NavigationBar(
                            containerColor = MaterialTheme.colorScheme.surface,
                            windowInsets = WindowInsets.navigationBars
                        ) {
                            ShellTab.entries.forEach { tab ->
                                val selected = activeTab == tab
                                NavigationBarItem(
                                    selected = selected,
                                    onClick = { selectTab(tab) },
                                    modifier = Modifier.testTag("nav_${tab.route}"),
                                    icon = {
                                        Icon(
                                            imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                            contentDescription = tab.label
                                        )
                                    },
                                    label = {
                                        Text(
                                            text = tab.label,
                                            style = MaterialTheme.typography.labelMedium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    },
                                    colors = NavigationBarItemDefaults.colors(
                                        selectedIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                        selectedTextColor = MaterialTheme.colorScheme.primary,
                                        indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                                        unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                        unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                )
                            }
                        }
                    }
                }
            ) { innerPadding ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                ) {
                    when (activeTab) {
                        ShellTab.HOME -> {
                            HomeTab(
                                latestRecordings = allRecordings.take(5),
                                totalRecordingsCount = allRecordings.size,
                                totalStorageBytes = totalSizeBytes ?: 0L,
                                onOpenPermissions = { pushRoute(ShellRoute.PERMISSIONS) },
                                onOpenAdb = { pushRoute(ShellRoute.ADB) },
                                onOpenAllRecordings = { selectTab(ShellTab.RECORDINGS) },
                                onSelectRecording = { recording ->
                                    selectedRecordingId = recording.id
                                },
                                onToggleStar = { recording ->
                                    coroutineScope.launch {
                                        repository.toggleStar(recording.id)
                                    }
                                }
                            )
                        }

                        ShellTab.RECORDINGS -> {
                            RecordingsScreen(
                                recordings = allRecordings,
                                onSelectRecording = { recording ->
                                    selectedRecordingId = recording.id
                                },
                                onToggleStar = { recording ->
                                    coroutineScope.launch {
                                        repository.toggleStar(recording.id)
                                    }
                                },
                                onDeleteSelected = { ids ->
                                    coroutineScope.launch {
                                        val deleted = repository.deleteByIds(ids)
                                        if (selectedRecordingId in ids) {
                                            selectedRecordingId = null
                                        }
                                        snackbarHostState.showSnackbar("تم حذف $deleted تسجيل(ات) نهائياً")
                                    }
                                }
                            )
                        }

                        ShellTab.SETTINGS -> {
                            SettingsScreen(
                                appLockEnabled = appLockEnabled,
                                onAppLockChanged = { enabled ->
                                    AppSettings.appLockEnabled = enabled
                                    appLockEnabled = enabled
                                    if (enabled) {
                                        AppLock.markUnlocked()
                                    }
                                    coroutineScope.launch {
                                        snackbarHostState.showSnackbar(
                                            if (enabled) "تم تفعيل قفل التطبيق بالبصمة" else "تم إيقاف قفل التطبيق"
                                        )
                                    }
                                },
                                onPurgeOldNow = { days ->
                                    coroutineScope.launch {
                                        val deleted = repository.purgeOlderThan(context, days)
                                        val msg = if (deleted > 0) {
                                            "تم حذف $deleted تسجيل(ات) قديمة غير مفضلة"
                                        } else {
                                            "لا توجد تسجيلات غير مفضلة أقدم من $days يوماً"
                                        }
                                        snackbarHostState.showSnackbar(msg)
                                    }
                                },
                                onOpenAdb = { pushRoute(ShellRoute.ADB) },
                                onOpenDiagnostics = { pushRoute(ShellRoute.DIAGNOSTICS) },
                                onOpenPermissions = { pushRoute(ShellRoute.PERMISSIONS) },
                                onOpenCallEvents = { pushRoute(ShellRoute.CALL_EVENTS) },
                                onOpenLogs = { pushRoute(ShellRoute.LOGS) }
                            )
                        }
                    }
                }
            }
        }
    }

    val openRecording = remember(selectedRecordingId, allRecordings) {
        selectedRecordingId?.let { id -> allRecordings.firstOrNull { it.id == id } }
    }

    if (openRecording != null) {
        PlayerBottomSheet(
            recording = openRecording,
            onToggleStar = { target ->
                coroutineScope.launch {
                    repository.toggleStar(target.id)
                }
            },
            onDelete = { target ->
                coroutineScope.launch {
                    repository.deleteByIds(listOf(target.id))
                    selectedRecordingId = null
                    snackbarHostState.showSnackbar("تم حذف التسجيل نهائياً")
                }
            },
            onDismiss = {
                selectedRecordingId = null
            }
        )
    }
}
