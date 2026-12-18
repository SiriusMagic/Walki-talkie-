package com.zirakusa.walkie.ui

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.zirakusa.walkie.R
import com.zirakusa.walkie.Settings
import com.zirakusa.walkie.ipc.Sent
import com.zirakusa.walkie.net.Radio
import com.zirakusa.walkie.net.RadioService

/** The radio: on/off and channel on top, the chat in the middle, the text box and the push-to-talk button below. */
@Composable
fun MainScreen(settings: Settings, canRadio: () -> Boolean, canTalk: () -> Boolean, askPermissions: () -> Unit,
    changeLanguage: (String) -> Unit) = Surface(Modifier.fillMaxSize()) {
    val context = LocalContext.current
    val state by Radio.state.collectAsState()
    var showSettings by remember { mutableStateOf(false) }
    var pickChannel by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf("") }
    val say = { id: Int -> Toast.makeText(context, id, Toast.LENGTH_SHORT).show() }
    LaunchedEffect(Unit) { if (!Radio.on) Radio.moveTo(settings.channel) }
    LaunchedEffect(state.channel) { settings.channel = state.channel } // Arka may move it too
    val turnOn = {
        if (!canRadio()) askPermissions() else { Radio.start(context, settings.name, state.channel); RadioService.start(context) }
    }
    Column(Modifier.safeDrawingPadding().imePadding().padding(horizontal = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.app_name), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            AssistChip({ pickChannel = true }, { Text(stringResource(R.string.channel, state.channel)) })
            IconButton({ showSettings = true }) { Icon(Icons.Filled.Settings, stringResource(R.string.settings)) }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Switch(state.on, { on -> if (on) turnOn() else { Radio.stop(); RadioService.stop(context) } })
            Text(stringResource(if (state.on) R.string.radio_on else R.string.radio_is_off), Modifier.padding(start = 8.dp))
        }
        Text(when {
            !state.on -> stringResource(R.string.off_first)
            state.peers.isEmpty() -> stringResource(R.string.peers_none)
            else -> stringResource(R.string.peers, state.peers.values.sorted().joinToString())
        }, style = MaterialTheme.typography.bodySmall)
        state.error?.let { Text(stringResource(R.string.radio_error, it), color = MaterialTheme.colorScheme.error) }
        Chat(state.lines, Modifier.weight(1f))
        state.hearing?.let { Text(stringResource(R.string.hearing, it), color = Talk, style = MaterialTheme.typography.titleMedium) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(draft, { draft = it.take(1000) }, Modifier.weight(1f), placeholder = { Text(stringResource(R.string.message_hint)) })
            IconButton({
                when (Radio.send(draft)) { Sent.OK -> draft = ""; Sent.OFF -> say(R.string.off_first); Sent.ALONE -> say(R.string.nobody); Sent.EMPTY -> Unit }
            }) { Icon(Icons.AutoMirrored.Filled.Send, stringResource(R.string.send)) }
        }
        Talk(state.talking, Modifier.align(Alignment.CenterHorizontally)) {
            when {
                !state.on -> { say(R.string.off_first); false }
                !canTalk() -> { say(R.string.mic_needed); askPermissions(); false }
                !Radio.talk() -> { say(R.string.nobody); false }
                else -> true
            }
        }
    }
    if (pickChannel) ChannelDialog(state.channel, { pickChannel = false }) { Radio.moveTo(it); pickChannel = false }
    if (showSettings) SettingsDialog(settings, changeLanguage) { showSettings = false; if (state.on && settings.name != state.name) Radio.start(context, settings.name, state.channel) }
}

/** The push-to-talk button: talks while held ([press] says whether talking started). */
@Composable
private fun Talk(talking: Boolean, modifier: Modifier, press: () -> Boolean) = Column(modifier.padding(8.dp),
    horizontalAlignment = Alignment.CenterHorizontally) {
    Box(Modifier.size(96.dp).clip(CircleShape).background(if (talking) Talk else Accent)
        .pointerInput(Unit) { detectTapGestures(onPress = { if (press()) { tryAwaitRelease(); Radio.release() } }) },
        contentAlignment = Alignment.Center) {
        Icon(Icons.Filled.Mic, stringResource(R.string.hold_to_talk), Modifier.size(48.dp), tint = MaterialTheme.colorScheme.onPrimary)
    }
    Text(stringResource(if (talking) R.string.talking else R.string.hold_to_talk), style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun Chat(lines: List<com.zirakusa.walkie.net.ChatLine>, modifier: Modifier) {
    val list = rememberLazyListState()
    LaunchedEffect(lines.size) { if (lines.isNotEmpty()) list.animateScrollToItem(lines.size - 1) }
    if (lines.isEmpty()) Box(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Text(stringResource(R.string.empty_chat), style = MaterialTheme.typography.bodyMedium)
    } else LazyColumn(modifier.fillMaxWidth(), list, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        items(lines) { line ->
            Box(Modifier.fillMaxWidth(), contentAlignment = if (line.mine) Alignment.CenterEnd else Alignment.CenterStart) {
                Column(Modifier.clip(MaterialTheme.shapes.medium)
                    .background(if (line.mine) Accent.copy(alpha = 0.25f) else MaterialTheme.colorScheme.surfaceVariant).padding(10.dp)) {
                    Text(if (line.mine) stringResource(R.string.you) else line.from, style = MaterialTheme.typography.labelMedium, color = Accent)
                    Text(if (line.voiceSeconds > 0) stringResource(R.string.voice_line, line.voiceSeconds) else line.text)
                }
            }
        }
    }
}
