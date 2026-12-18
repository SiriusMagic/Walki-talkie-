package com.zirakusa.walkie.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.zirakusa.walkie.R
import com.zirakusa.walkie.Settings
import com.zirakusa.walkie.ipc.HubIpc
import com.zirakusa.walkie.net.Channels

/** Channels 1–16: only phones on the same channel hear each other. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ChannelDialog(current: Int, dismiss: () -> Unit, pick: (Int) -> Unit) = AlertDialog(dismiss,
    confirmButton = { TextButton(dismiss) { Text(stringResource(R.string.done)) } },
    title = { Text(stringResource(R.string.channel_pick)) },
    text = {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            (Channels.FIRST..Channels.LAST).forEach { n -> FilterChip(n == current, { pick(n) }, { Text("$n") }) }
        }
    })

/** The name others see, the language and Arka's switch (off until the person turns it on). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsDialog(settings: Settings, changeLanguage: (String) -> Unit, dismiss: () -> Unit) {
    var name by remember { mutableStateOf(settings.name) }
    val arka by HubIpc.on.collectAsState()
    AlertDialog({ settings.name = name; dismiss() },
        confirmButton = { TextButton({ settings.name = name; dismiss() }) { Text(stringResource(R.string.done)) } },
        title = { Text(stringResource(R.string.settings)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(name, { name = it.take(24) }, label = { Text(stringResource(R.string.name)) }, singleLine = true)
                Text(stringResource(R.string.language), style = MaterialTheme.typography.titleSmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    LANGUAGE_NAMES.forEach { (code, label) ->
                        FilterChip(code == settings.language, { settings.name = name; changeLanguage(code) }, { Text(label) })
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(end = 8.dp)) {
                        Text(stringResource(R.string.arka), style = MaterialTheme.typography.titleSmall)
                        Text(stringResource(R.string.arka_why), style = MaterialTheme.typography.bodySmall)
                    }
                    Switch(arka, HubIpc::enable)
                }
            }
        })
}
