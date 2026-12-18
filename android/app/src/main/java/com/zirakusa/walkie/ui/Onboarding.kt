package com.zirakusa.walkie.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.SettingsInputAntenna
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.zirakusa.walkie.R

/** First start: the language, each written in itself. */
@Composable
fun LanguageScreen(choose: (String) -> Unit) = Surface(Modifier.fillMaxSize()) {
    Column(Modifier.safeDrawingPadding().padding(32.dp), verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(Icons.Filled.SettingsInputAntenna, null, Modifier.size(72.dp), tint = Accent)
        Spacer(Modifier.height(16.dp))
        Text("Walkie-Talkie", style = MaterialTheme.typography.headlineMedium)
        Text("Idioma · Language · Idioma", style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.height(32.dp))
        LANGUAGE_NAMES.forEach { (code, name) ->
            OutlinedButton({ choose(code) }, Modifier.fillMaxWidth().padding(vertical = 6.dp).height(56.dp)) {
                Text(name, style = MaterialTheme.typography.titleMedium)
            }
        }
    }
}

/** Asks for what the radio needs, saying why; [done] after the answer (granted or not). */
@Composable
fun PermissionScreen(missing: () -> List<String>, done: () -> Unit) = Surface(Modifier.fillMaxSize()) {
    val context = LocalContext.current
    var denied by remember { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (missing().none { p -> p.contains("BLUETOOTH") || p.contains("NEARBY") || p.contains("LOCATION") }) done() else denied = true
    }
    Column(Modifier.safeDrawingPadding().padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(stringResource(R.string.perm_title), style = MaterialTheme.typography.headlineMedium)
        Text(stringResource(R.string.perm_intro))
        Need(Icons.Filled.Bluetooth, R.string.perm_nearby, R.string.perm_nearby_why)
        Need(Icons.Filled.Mic, R.string.perm_mic, R.string.perm_mic_why)
        Need(Icons.Filled.Notifications, R.string.perm_notify, R.string.perm_notify_why)
        if (denied) Text(stringResource(R.string.perm_denied), color = MaterialTheme.colorScheme.error)
        Spacer(Modifier.weight(1f))
        Button({ val need = missing(); if (need.isEmpty()) done() else ask.launch(need.toTypedArray()) },
            Modifier.fillMaxWidth().height(52.dp)) { Text(stringResource(R.string.perm_allow)) }
        if (denied) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton({ context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", context.packageName, null))) }) { Text(stringResource(R.string.perm_settings)) }
            TextButton(done) { Text(stringResource(R.string.perm_later)) }
        }
    }
}

@Composable
private fun Need(icon: ImageVector, title: Int, why: Int) = Row(verticalAlignment = Alignment.CenterVertically) {
    Icon(icon, null, Modifier.size(32.dp), tint = Accent)
    Column(Modifier.padding(start = 16.dp)) {
        Text(stringResource(title), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(why), style = MaterialTheme.typography.bodyMedium)
    }
}
