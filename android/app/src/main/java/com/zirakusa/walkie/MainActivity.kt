package com.zirakusa.walkie

import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import com.zirakusa.walkie.net.Needs
import com.zirakusa.walkie.ui.LanguageScreen
import com.zirakusa.walkie.ui.MainScreen
import com.zirakusa.walkie.ui.PermissionScreen
import com.zirakusa.walkie.ui.WalkieTheme
import java.util.Locale

/** Language (first start), then permissions, then the radio: chat and push-to-talk. */
class MainActivity : ComponentActivity() {
    private lateinit var settings: Settings

    override fun attachBaseContext(base: Context) {
        val lang = Settings(base).language
        if (lang.isEmpty()) return super.attachBaseContext(base)
        val config = Configuration(base.resources.configuration).apply { setLocale(Locale.forLanguageTag(lang)) }
        super.attachBaseContext(base.createConfigurationContext(config))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        settings = Settings(this)
        if (settings.name.isEmpty()) settings.name = Build.MODEL.orEmpty().ifBlank { "Walkie" }
        setContent {
            WalkieTheme {
                var refresh by remember { mutableIntStateOf(0) }
                var wantPermissions by remember { mutableStateOf(false) }
                key(refresh) { when {
                    settings.language.isEmpty() -> LanguageScreen { settings.language = it; recreate() }
                    !settings.askedPermissions || wantPermissions -> PermissionScreen(missing = { missing(Needs.all(Build.VERSION.SDK_INT)) }) {
                        settings.askedPermissions = true; wantPermissions = false; refresh++
                    }
                    else -> MainScreen(settings, canRadio = { missing(Needs.radio(Build.VERSION.SDK_INT)).isEmpty() },
                        canTalk = { missing(listOf(Needs.MIC)).isEmpty() }, askPermissions = { wantPermissions = true },
                        changeLanguage = { settings.language = it; recreate() })
                } }
            }
        }
    }

    private fun missing(perms: List<String>) =
        perms.filter { ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }
}
