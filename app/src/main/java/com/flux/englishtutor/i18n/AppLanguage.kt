/*
 * WHAT: The interface language: the phone's language by default, or the one chosen in Settings.
 * HOW: The list of languages is built at compile time from the translation folders
 * (res/values-xx/strings.xml), so adding a translation file adds a language here. The choice is
 * kept in ordinary preferences because it is needed before any screen exists. Android 13+ can also
 * set an app's language in system settings; a choice made here wins over that one.
 */
package com.flux.englishtutor.i18n

import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.os.Build
import android.os.LocaleList
import com.flux.englishtutor.BuildConfig
import java.util.Locale

object AppLanguage {
    /** The value of "same as the phone". */
    const val SYSTEM = ""

    private const val PREFS = "interface"
    private const val KEY = "language"

    /** Language tags that have a translation; English, the default, comes first. */
    val available: List<String> = BuildConfig.UI_LANGUAGES.split(',').filter { it.isNotBlank() }

    /** The saved choice: a tag from [available], or [SYSTEM]. */
    fun chosen(context: Context): String {
        val saved = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, SYSTEM).orEmpty()
        return if (saved in available) saved else SYSTEM
    }

    /** Saves the choice and switches [Texts] to it; true when it changed (screens must be recreated). */
    fun choose(context: Context, tag: String): Boolean {
        val app = context.applicationContext
        if (tag == chosen(app)) return false
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, tag).apply()
        Texts.use(wrap(app, tag))
        return true
    }

    /** [base] with its texts switched to the chosen language; [base] itself for "same as the phone". */
    fun wrap(base: Context, tag: String = chosen(base)): Context {
        if (tag == SYSTEM) {
            // After "same as the phone" is chosen again, dates and numbers follow the phone again too.
            Locale.setDefault(base.resources.configuration.locales[0])
            return base
        }
        val locale = Locale.forLanguageTag(tag)
        Locale.setDefault(locale)
        // Only the language is overridden; everything else (night mode, size) stays the phone's.
        val override = Configuration().apply { setLocales(LocaleList(locale)) }
        return base.createConfigurationContext(override)
    }

    /** The language's own name, capitalised: "English", "Русский". */
    fun displayName(tag: String): String {
        val locale = Locale.forLanguageTag(tag)
        return locale.getDisplayName(locale).replaceFirstChar { it.titlecase(locale) }
    }

    /**
     * The phone's language, whatever is chosen for this app. From Android 13 the system can set a
     * language for this app alone, and then only LocaleManager knows the phone's own language.
     */
    fun systemLocale(context: Context): Locale {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val phone = context.getSystemService(LocaleManager::class.java)?.systemLocales
            if (phone != null && !phone.isEmpty) return phone[0]
        }
        return Resources.getSystem().configuration.locales[0]
    }
}
