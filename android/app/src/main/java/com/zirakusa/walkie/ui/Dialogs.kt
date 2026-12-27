package com.zirakusa.walkie.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.zirakusa.walkie.R
import com.zirakusa.walkie.Settings
import com.zirakusa.walkie.ipc.HubIpc
import com.zirakusa.walkie.net.CallPolicy
import com.zirakusa.walkie.net.Channels
import com.zirakusa.walkie.net.Cleaner
import com.zirakusa.walkie.net.History
import com.zirakusa.walkie.net.Opus
import com.zirakusa.walkie.net.Radio
import com.zirakusa.walkie.net.RadioState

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

/**
 * The name others see, the language, who may call, the history (how long it lasts, delete per channel or all), the
 * voice codec, who cleans the voice of calls, the licences and Arka's switch (off until the person turns it on).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsDialog(settings: Settings, state: RadioState, changeLanguage: (String) -> Unit, dismiss: () -> Unit) {
    var name by remember { mutableStateOf(settings.name) }
    var deleteAll by remember { mutableStateOf(false) }
    var licenses by remember { mutableStateOf(false) }
    val arka by HubIpc.on.collectAsState()
    val saved = remember(state.saved) { Radio.conversations }
    AlertDialog({ settings.name = name; dismiss() },
        confirmButton = { TextButton({ settings.name = name; dismiss() }) { Text(stringResource(R.string.done)) } },
        title = { Text(stringResource(R.string.settings)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(name, { name = it.take(24) }, label = { Text(stringResource(R.string.name)) }, singleLine = true)
                Text(stringResource(R.string.language), style = MaterialTheme.typography.titleSmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    LANGUAGE_NAMES.forEach { (code, label) ->
                        FilterChip(code == settings.language, { settings.name = name; changeLanguage(code) }, { Text(label) })
                    }
                }
                Text(stringResource(R.string.calls_from), style = MaterialTheme.typography.titleSmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CallPolicy.entries.forEach { p ->
                        FilterChip(p == state.callsFrom, { Radio.chooseCallsFrom(p) }, { Text(stringResource(when (p) {
                            CallPolicy.EVERYONE -> R.string.calls_everyone; CallPolicy.FAVORITES -> R.string.calls_favorites
                            CallPolicy.NOBODY -> R.string.calls_nobody })) })
                    }
                }
                Text(stringResource(R.string.favorites_note), style = MaterialTheme.typography.bodySmall)
                Text(stringResource(R.string.history), style = MaterialTheme.typography.titleSmall)
                Text(stringResource(R.string.history_why), style = MaterialTheme.typography.bodySmall)
                Text(stringResource(R.string.expiry), style = MaterialTheme.typography.bodyMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    History.EXPIRY_CHOICES.forEach { d ->
                        FilterChip(d == state.expiryDays, { Radio.setExpiry(d) }, { Text(stringResource(when (d) {
                            1 -> R.string.expiry_1; 7 -> R.string.expiry_7; 30 -> R.string.expiry_30; else -> R.string.expiry_365 })) })
                    }
                }
                if (saved.isEmpty()) Text(stringResource(R.string.history_empty), style = MaterialTheme.typography.bodySmall)
                saved.forEach { c ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(R.string.history_channel, c.channel))
                            Text(pluralStringResource(R.plurals.history_messages, c.messages, c.messages), style = MaterialTheme.typography.bodySmall)
                        }
                        TextButton({ Radio.forget(c.channel) }) { Text(stringResource(R.string.delete)) }
                    }
                }
                if (saved.isNotEmpty()) OutlinedButton({ deleteAll = true }) { Text(stringResource(R.string.delete_all)) }
                Text(stringResource(if (Opus.canEncode) R.string.codec_opus else R.string.codec_pcm), style = MaterialTheme.typography.bodySmall)
                if (Cleaner.available) Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(end = 8.dp)) {
                        Text(stringResource(R.string.cleaning), style = MaterialTheme.typography.titleSmall)
                        Text(stringResource(R.string.cleaning_why), style = MaterialTheme.typography.bodySmall)
                    }
                    Switch(state.ownCleaning, Radio::setOwnCleaning)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(end = 8.dp)) {
                        Text(stringResource(R.string.arka), style = MaterialTheme.typography.titleSmall)
                        Text(stringResource(R.string.arka_why), style = MaterialTheme.typography.bodySmall)
                    }
                    Switch(arka, HubIpc::enable)
                }
                TextButton({ licenses = true }) { Text(stringResource(R.string.licenses)) }
            }
        })
    if (licenses) {
        val context = LocalContext.current
        val text = remember { context.assets.open("licenses.txt").bufferedReader().use { it.readText() } }
        AlertDialog({ licenses = false }, confirmButton = { TextButton({ licenses = false }) { Text(stringResource(R.string.done)) } },
            title = { Text(stringResource(R.string.licenses)) },
            text = { Text(text, Modifier.verticalScroll(rememberScrollState()), style = MaterialTheme.typography.bodySmall) })
    }
    if (deleteAll) AlertDialog({ deleteAll = false },
        confirmButton = { TextButton({ Radio.forgetAll(); deleteAll = false }) { Text(stringResource(R.string.delete)) } },
        dismissButton = { TextButton({ deleteAll = false }) { Text(stringResource(R.string.no)) } },
        text = { Text(stringResource(R.string.confirm_forget_all)) })
}
