package app.somna

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.os.Bundle
import android.os.Build
import android.view.View
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import app.somna.security.privatePreferences
import androidx.core.os.LocaleListCompat

enum class ThemeMode(val mode: Int) {
    SYSTEM(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM),
    LIGHT(AppCompatDelegate.MODE_NIGHT_NO),
    DARK(AppCompatDelegate.MODE_NIGHT_YES);

    companion object {
        fun fromName(saved: String?) = entries.firstOrNull { it.name == saved } ?: SYSTEM
    }
}

object Appearance {
    private const val PREFS = "somna.appearance"
    private const val THEME = "theme"

    fun theme(context: Context): ThemeMode =
        ThemeMode.fromName(privatePreferences(context, PREFS).getString(THEME, null))

    fun setTheme(context: Context, theme: ThemeMode): Boolean {
        if (!privatePreferences(context, PREFS).edit().putString(THEME, theme.name).commit()) return false
        AppCompatDelegate.setDefaultNightMode(theme.mode)
        return true
    }

    fun language() = Language.fromTag(AppCompatDelegate.getApplicationLocales()[0]?.language)

    fun setLanguage(language: Language) {
        AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(language.tag))
    }
}

// Both the main screen and the standalone Health Connect disclosure use the same overrides.
abstract class SomnaActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        if (Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(false)
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 31) window.setHideOverlayWindows(true)
        window.decorView.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        if (Build.VERSION.SDK_INT >= 30) {
            window.decorView.importantForContentCapture = View.IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS
        }
        val night = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        val bars = if (night) SystemBarStyle.dark(Color.TRANSPARENT)
            else SystemBarStyle.light(Color.TRANSPARENT, Color.DKGRAY)
        enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
    }
}
