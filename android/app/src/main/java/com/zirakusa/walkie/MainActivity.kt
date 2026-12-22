package com.zirakusa.walkie

import android.content.Context
import android.content.Intent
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
import com.zirakusa.walkie.net.Radio
import com.zirakusa.walkie.net.RadioService
import com.zirakusa.walkie.ui.LanguageScreen
import com.zirakusa.walkie.ui.MainScreen
import com.zirakusa.walkie.ui.PermissionScreen
import com.zirakusa.walkie.ui.WalkieTheme
import java.util.Locale

/** Language (first start), then permissions, then the radio: chat, push-to-talk, notes, images and calls. */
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
        Radio.init(this)
        answer(intent)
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

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); answer(intent) }

    /**
     * «Aceptar» in the ringing notification: the app is now on screen, so the microphone may open. This activity is
     * exported (launcher), so it accepts only with the call's one-time token from the app's own PendingIntent; an
     * intent from anywhere else is ignored. It handles no other action.
     */
    private fun answer(intent: Intent?) {
        if (intent?.action != RadioService.ACCEPT) return
        val token = runCatching { intent.getStringExtra(RadioService.TOKEN) }.getOrNull()
        intent.removeExtra(RadioService.TOKEN)
        if (missing(listOf(Needs.MIC)).isEmpty()) Radio.acceptWith(token)
    }

    private fun missing(perms: List<String>) =
        perms.filter { ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }
}
