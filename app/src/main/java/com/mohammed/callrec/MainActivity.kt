// app/src/main/java/com/mohammed/callrec/MainActivity.kt
package com.mohammed.callrec

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.fragment.app.FragmentActivity
import com.mohammed.callrec.security.AppLock
import com.mohammed.callrec.status.StatusRepository
import com.mohammed.callrec.ui.AppShell
import com.mohammed.callrec.ui.theme.CallRecTheme

/**
 * Main entry point extending [FragmentActivity] (with explicit androidx.fragment:fragment-ktx:1.6.2)
 * to guarantee full [androidx.biometric.BiometricPrompt] compatibility.
 */
class MainActivity : FragmentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppLock.applyWindowSecurity(this)
        enableEdgeToEdge()

        setContent {
            CallRecTheme {
                AppShell()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        AppLock.applyWindowSecurity(this)
        StatusRepository.refresh(this)
    }
}
