// app/src/main/java/com/mohammed/callrec/settings/LocaleHelper.kt
package com.mohammed.callrec.settings

import android.app.Activity
import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.os.Build
import android.os.LocaleList
import java.util.Locale

/**
 * Manages bilingual per-app locale switching (Arabic / English / System) seamlessly on
 * Android 13+ (API 33+) via platform [LocaleManager] and on Android 11–12 (API 30–32) via
 * localized [Configuration] context wrapping.
 */
object LocaleHelper {

    fun applyLanguage(context: Context, language: AppLanguage, activity: Activity? = null) {
        AppSettings.init(context)
        AppSettings.language = language

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val localeManager = context.getSystemService(LocaleManager::class.java)
            if (localeManager != null) {
                localeManager.applicationLocales = if (language.tag.isEmpty()) {
                    LocaleList.getEmptyLocaleList()
                } else {
                    LocaleList.forLanguageTags(language.tag)
                }
                return
            }
        }

        activity?.recreate()
    }

    fun wrapContext(base: Context): Context {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return base
        }
        val selected = runCatching { AppSettings.readLanguageDirectly(base) }
            .getOrDefault(AppLanguage.SYSTEM)
        if (selected == AppLanguage.SYSTEM || selected.tag.isEmpty()) {
            val systemLocales = Resources.getSystem().configuration.locales
            if (!systemLocales.isEmpty) {
                Locale.setDefault(systemLocales[0])
            }
            return base
        }
        val locale = Locale.forLanguageTag(selected.tag)
        Locale.setDefault(locale)
        val config = Configuration(base.resources.configuration)
        config.setLocale(locale)
        config.setLayoutDirection(locale)
        return base.createConfigurationContext(config)
    }

    fun isArabicLocale(context: Context): Boolean {
        val locales = context.resources.configuration.locales
        val primary = if (!locales.isEmpty) locales[0] else Locale.getDefault()
        return primary?.language.equals("ar", ignoreCase = true)
    }
}
