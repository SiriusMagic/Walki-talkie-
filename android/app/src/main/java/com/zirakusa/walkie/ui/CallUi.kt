package com.zirakusa.walkie.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.zirakusa.walkie.R
import com.zirakusa.walkie.net.CallPhase
import com.zirakusa.walkie.net.CallPolicy
import com.zirakusa.walkie.net.Confirm
import com.zirakusa.walkie.net.Images
import com.zirakusa.walkie.net.Link
import com.zirakusa.walkie.net.Radio
import com.zirakusa.walkie.net.RadioState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The call in progress: calling (cancel), ringing (accept / decline), or live (timer, signal, speaker, mute, hang up). */
@Composable
fun CallBar(state: RadioState, canTalk: () -> Boolean, askPermissions: () -> Unit) {
    val c = state.call
    if (c.phase == CallPhase.IDLE) return
    val who = Radio.display(c.peer, c.name)
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp).clip(MaterialTheme.shapes.medium)
        .background(Talk.copy(alpha = 0.2f)).padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(when (c.phase) {
            CallPhase.OUTGOING -> stringResource(R.string.call_calling, who)
            CallPhase.INCOMING -> stringResource(R.string.call_ringing, who)
            else -> stringResource(R.string.call_active, who, clock(state.callSeconds))
        }, style = MaterialTheme.typography.titleMedium)
        if (state.paused) Text(stringResource(R.string.call_paused), color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodySmall)
        if (state.micLimited) Text(stringResource(R.string.mic_limited), color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodySmall)
        if (c.phase == CallPhase.ACTIVE) Text(stringResource(if (state.weak) R.string.call_weak else R.string.call_strong),
            color = if (state.weak) MaterialTheme.colorScheme.error else Accent, style = MaterialTheme.typography.bodySmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            when (c.phase) {
                CallPhase.INCOMING -> {
                    OutlinedButton({ Radio.hangup() }) { Text(stringResource(R.string.decline)) }
                    Button({ if (canTalk()) Radio.accept() else askPermissions() }) { Text(stringResource(R.string.accept)) }
                }
                CallPhase.OUTGOING -> OutlinedButton({ Radio.hangup() }) { Text(stringResource(R.string.cancel)) }
                else -> {
                    FilterChip(state.speaker, { Radio.speaker(!state.speaker) }, { Text(stringResource(R.string.speaker)) })
                    FilterChip(state.muted, { Radio.mute(!state.muted) }, { Text(stringResource(R.string.mute)) })
                    Button({ Radio.hangup() }) { Text(stringResource(R.string.hangup)) }
                }
            }
        }
    }
}

/** A connected person: call, alias (only on this phone), favourite, and the approximate reach. */
@Composable
fun PersonDialog(endpoint: String, state: RadioState, dismiss: () -> Unit, call: () -> Unit) {
    val p = state.peers[endpoint] ?: run { LaunchedEffect(endpoint) { dismiss() }; return }
    val c = state.contacts.get(p.key)
    var alias by remember(endpoint) { mutableStateOf(c.alias) }
    val save = { Radio.setContact(p.key, alias, null); dismiss() }
    AlertDialog(save,
        confirmButton = { TextButton(save) { Text(stringResource(R.string.done)) } },
        title = { Text(Radio.display(endpoint, p.name)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val transport = when (p.link.transport) {
                    "wifi" -> stringResource(R.string.transport_wifi); "bluetooth" -> stringResource(R.string.transport_bluetooth); else -> ""
                }
                Text("${reach(Link.reach(p.link))} $transport".trim(), style = MaterialTheme.typography.titleSmall)
                Text(stringResource(R.string.reach_note), style = MaterialTheme.typography.bodySmall)
                when {
                    !p.modern -> Text(stringResource(R.string.person_old), style = MaterialTheme.typography.bodySmall)
                    p.calls == CallPolicy.NOBODY -> Text(stringResource(R.string.person_no_calls), style = MaterialTheme.typography.bodySmall)
                    else -> Button(call, enabled = state.on && state.call.phase == CallPhase.IDLE) { Text(stringResource(R.string.person_call)) }
                }
                OutlinedTextField(alias, { alias = it.take(24) }, label = { Text(stringResource(R.string.person_alias)) }, singleLine = true)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.person_favorite), Modifier.weight(1f))
                    Switch(c.favorite, { Radio.setContact(p.key, null, it) }, enabled = p.verified)
                }
                Text(stringResource(if (p.verified) R.string.person_verified else R.string.person_unverified),
                    style = MaterialTheme.typography.bodySmall)
            }
        })
}

/** What Arka asked and only the person may allow: a call or deleting history. Nothing happens without «Llamar»/«Borrar». */
@Composable
fun ConfirmDialog(confirm: Confirm?, canTalk: () -> Boolean, askPermissions: () -> Unit) {
    confirm ?: return
    val (title, yes) = when (confirm) {
        is Confirm.Call -> stringResource(R.string.confirm_call, confirm.name) to stringResource(R.string.person_call)
        is Confirm.Forget -> (confirm.channel?.let { stringResource(R.string.confirm_forget_channel, it) }
            ?: stringResource(R.string.confirm_forget_all)) to stringResource(R.string.delete)
        is Confirm.Policy -> stringResource(R.string.confirm_policy, stringResource(when (confirm.policy) {
            CallPolicy.EVERYONE -> R.string.calls_everyone; CallPolicy.FAVORITES -> R.string.calls_favorites
            CallPolicy.NOBODY -> R.string.calls_nobody })) to stringResource(R.string.allow)
        is Confirm.Favorite -> stringResource(R.string.confirm_favorite, confirm.name) to stringResource(R.string.allow)
    }
    AlertDialog({ Radio.confirmed(false) },
        confirmButton = {
            TextButton({
                if (confirm is Confirm.Call && !canTalk()) { Radio.confirmed(false); askPermissions() } else Radio.confirmed(true)
            }) { Text(yes) }
        },
        dismissButton = { TextButton({ Radio.confirmed(false) }) { Text(stringResource(R.string.no)) } },
        title = { Text(title) },
        text = { Text(stringResource(R.string.confirm_why)) })
}

/** An image, bigger. Decoded in memory from the encrypted file; never written out in plain. */
@Composable
fun ImageDialog(file: String, dismiss: () -> Unit) {
    val bmp by produceState<Bitmap?>(null, file) {
        value = withContext(Dispatchers.IO) { Radio.attachment(file)?.let { Images.decode(it, Images.MAX_SIDE) } }
    }
    AlertDialog(dismiss, confirmButton = { TextButton(dismiss) { Text(stringResource(R.string.done)) } },
        text = {
            bmp?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxWidth()) } ?: Text(stringResource(R.string.image_broken))
        })
}
