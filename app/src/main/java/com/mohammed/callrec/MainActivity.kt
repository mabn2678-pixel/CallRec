// app/src/main/java/com/mohammed/callrec/MainActivity.kt
package com.mohammed.callrec

import android.content.Context
import android.graphics.Color
import android.os.Bundle
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mohammed.callrec.security.AppLock
import com.mohammed.callrec.settings.AppSettings
import com.mohammed.callrec.settings.LocaleHelper
import com.mohammed.callrec.settings.ThemeMode
import com.mohammed.callrec.status.StatusRepository
import com.mohammed.callrec.ui.AppShell
import com.mohammed.callrec.ui.theme.CallRecTheme

/**
 * Main entry point extending [FragmentActivity] to guarantee full [androidx.biometric.BiometricPrompt]
 * compatibility, bilingual locale wrapping, reactive edge-to-edge theming, and `ON_STOP` auto-lock.
 */
class MainActivity : FragmentActivity() {

    private val autoLockObserver = LifecycleEventObserver { _, event ->
        when (event) {
            Lifecycle.Event.ON_STOP -> {
                if (!isChangingConfigurations) {
                    AppLock.onAppBackgrounded()
                }
            }
            Lifecycle.Event.ON_START -> {
                AppLock.onAppForegrounded()
            }
            else -> Unit
        }
    }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LocaleHelper.wrapContext(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppSettings.init(this)
        AppLock.applyWindowSecurity(this)
        lifecycle.addObserver(autoLockObserver)
        enableEdgeToEdge()

        setContent {
            val themeMode by AppSettings.themeModeFlow.collectAsStateWithLifecycle()
            val accentColor by AppSettings.accentColorFlow.collectAsStateWithLifecycle()
            val systemDark = isSystemInDarkTheme()
            val useDark = when (themeMode) {
                ThemeMode.DARK -> true
                ThemeMode.LIGHT -> false
                ThemeMode.SYSTEM -> systemDark
            }

            LaunchedEffect(useDark) {
                val barStyle = if (useDark) {
                    SystemBarStyle.dark(Color.TRANSPARENT)
                } else {
                    SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                }
                enableEdgeToEdge(statusBarStyle = barStyle, navigationBarStyle = barStyle)
            }

            CallRecTheme(
                themeMode = themeMode,
                accentColor = accentColor
            ) {
                AppShell()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        AppLock.applyWindowSecurity(this)
        StatusRepository.refresh(this)
    }

    override fun onDestroy() {
        lifecycle.removeObserver(autoLockObserver)
        super.onDestroy()
    }
}
