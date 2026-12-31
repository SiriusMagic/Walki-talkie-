package com.zirakusa.walkie.ui

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.AssistChip
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.zirakusa.walkie.R
import com.zirakusa.walkie.Settings
import com.zirakusa.walkie.ipc.Sent
import com.zirakusa.walkie.net.CallEnd
import com.zirakusa.walkie.net.CallPhase
import com.zirakusa.walkie.net.ChatLine
import com.zirakusa.walkie.net.Delivery
import com.zirakusa.walkie.net.Images
import com.zirakusa.walkie.net.Kind
import com.zirakusa.walkie.net.Link
import com.zirakusa.walkie.net.MediaPacket
import com.zirakusa.walkie.net.Notes
import com.zirakusa.walkie.net.Off
import com.zirakusa.walkie.net.Radio
import com.zirakusa.walkie.net.RadioService
import com.zirakusa.walkie.net.Reach
import com.zirakusa.walkie.net.Shot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The radio: on/off and channel on top, the people connected (tap one to call, set an alias or a favourite), the call
 * bar, the chat in the middle, the text box with the photo button, and the microphone: live push-to-talk or a voice note.
 */
@Composable
fun MainScreen(settings: Settings, canRadio: () -> Boolean, canTalk: () -> Boolean, askPermissions: () -> Unit,
    changeLanguage: (String) -> Unit) = Surface(Modifier.fillMaxSize()) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by Radio.state.collectAsState()
    var showSettings by remember { mutableStateOf(false) }
    var pickChannel by remember { mutableStateOf(false) }
    var person by remember { mutableStateOf<String?>(null) }
    var noteMode by remember { mutableStateOf(false) }
    var viewing by remember { mutableStateOf<String?>(null) }
    var draft by remember { mutableStateOf("") }
    val say = { id: Int -> Toast.makeText(context, id, Toast.LENGTH_SHORT).show() }
    val notes = remember { Notes(context.applicationContext) }
    LaunchedEffect(Unit) {
        if (!Radio.on) Radio.moveTo(settings.channel)
        Radio.state.collect { settings.channel = it.channel } // Arka may move it too
    }
    val turnOn = {
        if (!canRadio()) askPermissions() else { Radio.start(context, settings.name, state.channel); RadioService.start(context) }
    }
    val sent = { r: Sent -> when (r) { Sent.OFF -> say(R.string.off_first); Sent.ALONE -> say(R.string.nobody_new); else -> Unit } }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch { sendPhoto(context, uri, say, sent) }
    }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { taken ->
        scope.launch {
            if (taken) sendPhoto(context, Shot.uri(context), say, sent)
            withContext(Dispatchers.IO) { Shot.delete(context) }
        }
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
        when {
            !state.on -> Text(stringResource(R.string.off_first), style = MaterialTheme.typography.bodySmall)
            state.peers.isEmpty() && state.turnedOff != null -> Text(stringResource(when (state.turnedOff) {
                Off.LOCATION -> R.string.location_off; else -> R.string.bluetooth_off
            }), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
            state.peers.isEmpty() -> Text(stringResource(R.string.peers_none), style = MaterialTheme.typography.bodySmall)
            else -> Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                state.peers.entries.sortedBy { Radio.display(it.key) }.forEach { (id, p) ->
                    AssistChip({ person = id }, { Text("${Radio.display(id)} · ${reach(Link.reach(p.link))}") },
                        leadingIcon = if (state.contacts.favorite(p.key)) {
                            { Icon(Icons.Filled.Star, stringResource(R.string.person_favorite), Modifier.size(16.dp)) }
                        } else null)
                }
            }
        }
        state.error?.let { Text(stringResource(R.string.radio_error, it), color = MaterialTheme.colorScheme.error) }
        CallBar(state, canTalk, askPermissions)
        Chat(state.lines, Modifier.weight(1f)) { viewing = it }
        state.hearing?.let { Text(stringResource(R.string.hearing, it), color = Talk, style = MaterialTheme.typography.titleMedium) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton({
                if (!state.on) say(R.string.off_first)
                else runCatching { camera.launch(Shot.uri(context)) }.onFailure { say(R.string.no_camera) }
            }) { Icon(Icons.Filled.PhotoCamera, stringResource(R.string.take_photo)) }
            IconButton({
                if (!state.on) say(R.string.off_first)
                else pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            }) { Icon(Icons.Filled.Image, stringResource(R.string.attach)) }
            OutlinedTextField(draft, { draft = it.take(1000) }, Modifier.weight(1f), placeholder = { Text(stringResource(R.string.message_hint)) })
            IconButton({
                when (Radio.send(draft)) { Sent.OK -> draft = ""; Sent.OFF -> say(R.string.off_first); Sent.ALONE -> say(R.string.nobody); Sent.EMPTY -> Unit }
            }) { Icon(Icons.AutoMirrored.Filled.Send, stringResource(R.string.send)) }
        }
        Row(Modifier.align(Alignment.CenterHorizontally), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(!noteMode, { noteMode = false }, { Text(stringResource(R.string.mode_live)) })
            FilterChip(noteMode, { noteMode = true }, { Text(stringResource(R.string.mode_note)) })
        }
        val busy = state.call.phase != CallPhase.IDLE
        if (noteMode) NoteButton(Modifier.align(Alignment.CenterHorizontally), level = notes::level,
            start = {
                when {
                    !state.on -> { say(R.string.off_first); false }
                    busy -> false
                    !canTalk() -> { say(R.string.mic_needed); askPermissions(); false }
                    !notes.start { scope.launch { finish(notes, cancel = false, say, sent) } } -> { say(R.string.mic_busy); false }
                    else -> true
                }
            },
            stop = { cancel -> scope.launch { finish(notes, cancel, say, sent) } })
        else Talk(state.talking, Modifier.align(Alignment.CenterHorizontally)) {
            when {
                !state.on -> { say(R.string.off_first); false }
                busy -> false
                !canTalk() -> { say(R.string.mic_needed); askPermissions(); false }
                !Radio.talk() -> { say(R.string.nobody); false }
                else -> true
            }
        }
    }
    if (pickChannel) ChannelDialog(state.channel, { pickChannel = false }) { Radio.moveTo(it); pickChannel = false }
    if (showSettings) SettingsDialog(settings, state, changeLanguage) { showSettings = false; if (state.on && settings.name != state.name) Radio.start(context, settings.name, state.channel) }
    person?.let { id -> PersonDialog(id, state, { person = null }) { if (!canTalk()) { say(R.string.mic_needed); askPermissions() } else Radio.dial(id); person = null } }
    viewing?.let { id -> ImageDialog(id) { viewing = null } }
    ConfirmDialog(state.confirm, canTalk, askPermissions)
}

/** Compressed and without its metadata, to everyone on the channel. */
private suspend fun sendPhoto(context: Context, uri: Uri, say: (Int) -> Unit, sent: (Sent) -> Unit) {
    say(R.string.image_sending)
    val jpeg = withContext(Dispatchers.IO) { Images.compress(context, uri) }
    if (jpeg == null) say(R.string.image_failed)
    else sent(withContext(Dispatchers.IO) { Radio.sendMedia(MediaPacket(note = false, mime = "image/jpeg", seconds = 0, data = jpeg)) })
}

private suspend fun finish(notes: Notes, cancel: Boolean, say: (Int) -> Unit, sent: (Sent) -> Unit) {
    if (!notes.recording) return
    val note = withContext(Dispatchers.IO) { notes.stop(cancel) }
    when {
        note != null -> sent(withContext(Dispatchers.IO) { Radio.sendMedia(note) })
        !cancel -> say(R.string.note_short)
    }
}

@Composable
fun reach(r: Reach) = stringResource(when (r) {
    Reach.NEAR -> R.string.reach_near; Reach.MEDIUM -> R.string.reach_medium; Reach.FAR -> R.string.reach_far
    Reach.UNKNOWN -> R.string.reach_unknown
})

/** mm:ss */
fun clock(seconds: Int) = "%d:%02d".format(seconds / 60, seconds % 60)

/** The push-to-talk button: talks while held ([press] says whether talking started). */
@Composable
private fun Talk(talking: Boolean, modifier: Modifier, press: () -> Boolean) = Column(modifier.padding(8.dp),
    horizontalAlignment = Alignment.CenterHorizontally) {
    Box(Modifier.size(88.dp).clip(CircleShape).background(if (talking) Talk else Accent)
        .pointerInput(Unit) { detectTapGestures(onPress = { if (press()) { tryAwaitRelease(); Radio.release() } }) },
        contentAlignment = Alignment.Center) {
        Icon(Icons.Filled.Mic, stringResource(R.string.hold_to_talk), Modifier.size(44.dp), tint = MaterialTheme.colorScheme.onPrimary)
    }
    Text(stringResource(if (talking) R.string.talking else R.string.hold_to_talk), style = MaterialTheme.typography.bodySmall)
}

/** The voice-note button: hold to record, release to send, slide up to cancel. */
@Composable
private fun NoteButton(modifier: Modifier, level: () -> Float, start: () -> Boolean, stop: (cancel: Boolean) -> Unit) {
    var recording by remember { mutableStateOf(false) }
    var volume by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(recording) { while (recording) { volume = level(); delay(100) }; volume = 0f }
    var cancelling by remember { mutableStateOf(false) }
    val slide = with(LocalDensity.current) { 80.dp.toPx() }
    Column(modifier.padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(88.dp).clip(CircleShape).background(if (recording) Talk else Accent)
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    if (!start()) return@awaitEachGesture
                    recording = true; cancelling = false
                    while (true) {
                        val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                        cancelling = down.position.y - change.position.y > slide
                        if (!change.pressed) break
                    }
                    recording = false
                    stop(cancelling)
                }
            }, contentAlignment = Alignment.Center) {
            Icon(Icons.Filled.Mic, stringResource(R.string.mode_note), Modifier.size(44.dp), tint = MaterialTheme.colorScheme.onPrimary)
        }
        if (recording) LinearProgressIndicator({ volume }, Modifier.widthIn(max = 160.dp).padding(top = 4.dp), color = Talk)
        Text(stringResource(when { !recording -> R.string.hold_to_record; cancelling -> R.string.recording_cancel; else -> R.string.recording }),
            style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun Chat(lines: List<ChatLine>, modifier: Modifier, view: (String) -> Unit) {
    val list = rememberLazyListState()
    val contacts = Radio.state.collectAsState().value.contacts
    LaunchedEffect(lines.size) { if (lines.isNotEmpty()) list.animateScrollToItem(lines.size - 1) }
    if (lines.isEmpty()) Box(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Text(stringResource(R.string.empty_chat), style = MaterialTheme.typography.bodyMedium)
    } else LazyColumn(modifier.fillMaxWidth(), list, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        items(lines) { line ->
            Box(Modifier.fillMaxWidth(), contentAlignment = if (line.mine) Alignment.CenterEnd else Alignment.CenterStart) {
                Column(Modifier.widthIn(max = 300.dp).clip(MaterialTheme.shapes.medium)
                    .background(if (line.mine) Accent.copy(alpha = 0.25f) else MaterialTheme.colorScheme.surfaceVariant).padding(10.dp)) {
                    val who = contacts.display(line.fromId, line.from)
                    Text(when {
                        line.kind == Kind.CALL -> if (line.mine) "${stringResource(R.string.you)} → $who" else who
                        line.mine -> stringResource(R.string.you)
                        else -> who
                    }, style = MaterialTheme.typography.labelMedium, color = Accent)
                    when (line.kind) {
                        Kind.TEXT -> Text(line.text)
                        Kind.VOICE -> Text(stringResource(R.string.voice_line, line.voiceSeconds))
                        Kind.CALL -> Text(callText(line))
                        Kind.NOTE -> Row(verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.clickable { line.file?.let { f -> Radio.attachment(f)?.let { Notes.play(it) } } }) {
                            Icon(Icons.Filled.PlayArrow, stringResource(R.string.play))
                            Text(stringResource(R.string.note_line, line.voiceSeconds))
                        }
                        Kind.IMAGE -> Thumb(line) { line.file?.let(view) }
                    }
                    if (line.mine) Delivered(line)
                }
            }
        }
    }
}

/** «Enviando… / Enviado / No se envió · Reintentar» under this phone's texts, notes and photos. */
@Composable
private fun Delivered(line: ChatLine) {
    val small = MaterialTheme.typography.labelSmall
    when (line.state) {
        Delivery.SENDING -> Text(stringResource(R.string.sending), style = small)
        Delivery.SENT -> Text(stringResource(R.string.sent), style = small)
        Delivery.FAILED -> Text(stringResource(R.string.failed_retry), style = small, color = MaterialTheme.colorScheme.error,
            modifier = Modifier.clickable { Radio.retry(line.id) })
        Delivery.NONE -> Unit
    }
}

@Composable
private fun callText(line: ChatLine): String = when (CallEnd.of(line.text)) {
    CallEnd.DONE, null -> stringResource(R.string.call_done, clock(line.voiceSeconds))
    CallEnd.MISSED -> stringResource(R.string.call_missed)
    CallEnd.DECLINED -> stringResource(R.string.call_declined)
    CallEnd.NO_ANSWER -> stringResource(R.string.call_no_answer)
    CallEnd.BUSY -> stringResource(R.string.call_busy)
    CallEnd.REFUSED -> stringResource(R.string.call_refused)
    CallEnd.BLOCKED -> stringResource(R.string.call_blocked)
    CallEnd.LOST -> stringResource(R.string.call_lost, clock(line.voiceSeconds))
    CallEnd.CANCELLED -> stringResource(R.string.call_cancelled)
}

/** An image line: a small picture decoded from the encrypted file (in memory only). */
@Composable
private fun Thumb(line: ChatLine, open: () -> Unit) {
    val bmp by produceState<Bitmap?>(null, line.file) {
        value = withContext(Dispatchers.IO) { line.file?.let(Radio::attachment)?.let { Images.decode(it, 480) } }
    }
    Column(Modifier.clickable(onClick = open)) {
        bmp?.let { Image(it.asImageBitmap(), stringResource(R.string.image_line, (line.bytes + 1023) / 1024), Modifier.widthIn(max = 240.dp)) }
            ?: Text(stringResource(R.string.image_broken))
        Text(stringResource(R.string.image_line, (line.bytes + 1023) / 1024), style = MaterialTheme.typography.bodySmall)
    }
}
