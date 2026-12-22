package com.zirakusa.walkie.net

import android.content.Context
import android.os.ParcelFileDescriptor
import com.google.android.gms.nearby.Nearby
import com.google.android.gms.nearby.connection.AdvertisingOptions
import com.google.android.gms.nearby.connection.BandwidthInfo
import com.google.android.gms.nearby.connection.ConnectionInfo
import com.google.android.gms.nearby.connection.ConnectionLifecycleCallback
import com.google.android.gms.nearby.connection.ConnectionResolution
import com.google.android.gms.nearby.connection.ConnectionsClient
import com.google.android.gms.nearby.connection.DiscoveredEndpointInfo
import com.google.android.gms.nearby.connection.DiscoveryOptions
import com.google.android.gms.nearby.connection.EndpointDiscoveryCallback
import com.google.android.gms.nearby.connection.Payload
import com.google.android.gms.nearby.connection.PayloadCallback
import com.google.android.gms.nearby.connection.PayloadTransferUpdate
import com.google.android.gms.nearby.connection.Strategy
import com.zirakusa.walkie.Settings
import com.zirakusa.walkie.ipc.CallNow
import com.zirakusa.walkie.ipc.Person
import com.zirakusa.walkie.ipc.Reply
import com.zirakusa.walkie.ipc.Sent
import com.zirakusa.walkie.ipc.WalkieControl
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** A connected phone: its announced [name], what it told in [Hello] (nothing for 0.1.0), and how the link goes. */
data class Peer(val name: String, val device: String = "", val opus: Boolean = false, val calls: CallPolicy? = null,
    val app: Int = 1, val link: LinkStats = LinkStats()) {
    val key get() = Contacts.key(device, name)
    /** Runs 1.0.0 or later: calls, images and voice notes. */
    val modern get() = app >= Packet.APP
}

/** Something Arka asked that only the person may allow, waiting for their tap on the phone. */
sealed interface Confirm {
    val at: Long
    data class Call(val endpoint: String, val name: String, override val at: Long) : Confirm
    data class Forget(val channel: Int?, override val at: Long) : Confirm
}

/** What the screen shows. */
data class RadioState(val on: Boolean = false, val channel: Int = Channels.FIRST, val name: String = "",
    val peers: Map<String, Peer> = emptyMap(), val lines: List<ChatLine> = emptyList(), val talking: Boolean = false,
    val hearing: String? = null, val error: String? = null, val call: CallState = CallState(), val callSeconds: Int = 0,
    val weak: Boolean = false, val speaker: Boolean = false, val muted: Boolean = false, val confirm: Confirm? = null,
    val contacts: Contacts = Contacts(), val callsFrom: CallPolicy = CallPolicy.EVERYONE,
    val expiryDays: Int = History.DEFAULT_EXPIRY, val saved: Int = 0)

/**
 * The radio: Nearby Connections with the P2P_CLUSTER strategy (Bluetooth, BLE, Wi-Fi Direct or the local Wi-Fi,
 * whatever works between the phones), advertising and discovering at once on the channel's service id, so every phone
 * on the same channel joins the group by itself. Nearby encrypts every connection. Nothing goes to the internet.
 * On top: the chat (saved encrypted in [History]), push-to-talk, voice notes, images, one-to-one calls ([CallBook],
 * [CallAudio]) and the link quality ([Link]).
 */
object Radio : WalkieControl {
    private val _state = MutableStateFlow(RadioState())
    val state: StateFlow<RadioState> = _state.asStateFlow()
    private var client: ConnectionsClient? = null
    private var appContext: Context? = null
    private var settings: Settings? = null
    private var history: History? = null
    private val talkingNow = AtomicBoolean(false)
    private val io = Executors.newCachedThreadPool()
    private val clock = Executors.newSingleThreadScheduledExecutor()
    private val strategy = Strategy.P2P_CLUSTER
    private val calls = CallBook { UUID.randomUUID().toString() }
    private var audio: CallAudio? = null
    private val window = SendWindow()
    private val pings = HashMap<String, Long>()

    /** Loads the settings and the history; safe to call more than once (the IPC provider may start first). */
    @Synchronized fun init(context: Context) {
        if (appContext != null) return
        val app = context.applicationContext
        appContext = app
        val s = Settings(app).also { settings = it }
        history = runCatching { History(java.io.File(app.noBackupFilesDir, "history"), Sealer.keystore()) }.getOrNull()
            ?.apply { expiryDays = s.expiryDays }
        _state.update { it.copy(contacts = s.contacts, callsFrom = s.callsFrom, expiryDays = s.expiryDays) }
        load(s.channel)
        clock.scheduleWithFixedDelay({ runCatching { tick() } }, 1, 1, TimeUnit.SECONDS)
        clock.scheduleWithFixedDelay({ runCatching { pingAll() } }, PING_S, PING_S, TimeUnit.SECONDS)
    }

    // ---- WalkieControl (Arka) ----

    override val on get() = _state.value.on
    override val channel get() = _state.value.channel
    override val name get() = _state.value.name
    override val peers get() = people.map { it.name }.sorted()
    override val lines get() = _state.value.lines.map { it.copy(from = shown(it)) }
    override val codec get() = if (Opus.canEncode) "opus" else "pcm"
    override val callsFrom get() = _state.value.callsFrom
    override val expiryDays get() = _state.value.expiryDays
    override val conversations get() = history?.conversations().orEmpty()

    override val people: List<Person> get() {
        val s = _state.value
        return s.peers.values.map { p ->
            val c = s.contacts.get(p.key)
            Person(s.contacts.display(p.key, p.name), p.name, c.alias, c.favorite, p.modern && p.calls != CallPolicy.NOBODY,
                Link.reach(p.link), p.link.rttMs, p.link.transport)
        }.sortedBy { it.name }
    }

    override val call: CallNow get() = _state.value.let { CallNow(it.call.phase, display(it.call.peer, it.call.name), it.callSeconds, it.weak) }

    /** The name shown for a line: the sender's alias if the person gave one. */
    fun shown(l: ChatLine) = if (l.mine && l.kind != Kind.CALL) l.from else _state.value.contacts.display(l.fromId, l.from)

    /** The name shown for a connected phone. */
    fun display(endpoint: String, fallback: String = "?"): String {
        val s = _state.value
        val p = s.peers[endpoint] ?: return fallback
        return s.contacts.display(p.key, p.name)
    }

    /** Turns the radio on (or moves it) on [channel] as [name]. The caller checked the permissions. */
    fun start(context: Context, name: String, channel: Int) {
        init(context)
        halt()
        val c = Nearby.getConnectionsClient(context.applicationContext).also { client = it }
        _state.update { it.copy(on = true, name = name, peers = emptyMap(), error = null) }
        load(channel)
        val service = Channels.serviceId(channel)
        c.startAdvertising(name, service, lifecycle, AdvertisingOptions.Builder().setStrategy(strategy).build())
            .addOnFailureListener(::failed)
        c.startDiscovery(service, discovery, DiscoveryOptions.Builder().setStrategy(strategy).build())
            .addOnFailureListener(::failed)
    }

    fun stop() { halt(); _state.update { it.copy(on = false, peers = emptyMap(), talking = false, hearing = null) } }

    override fun moveTo(channel: Int) {
        require(Channels.valid(channel)) { "Channel must be ${Channels.FIRST}..${Channels.LAST}" }
        val app = appContext
        if (on && app != null) start(app, name, channel) else load(channel)
    }

    override fun send(text: String): Sent {
        val ids = _state.value.peers.keys.toList()
        val clean = Packet.clean(text)
        when { !on -> return Sent.OFF; clean.isEmpty() -> return Sent.EMPTY; ids.isEmpty() -> return Sent.ALONE }
        client?.sendPayload(ids, Payload.fromBytes(Packet.message(clean)))
        add(ChatLine(now(), name, clean, mine = true))
        return Sent.OK
    }

    /** Sends an image or a voice note to the phones that can take them (1.0.0+). */
    fun sendMedia(media: MediaPacket): Sent {
        val ids = _state.value.peers.filterValues { it.modern }.keys.toList()
        when { !on -> return Sent.OFF; ids.isEmpty() -> return Sent.ALONE }
        client?.sendPayload(ids, Payload.fromBytes(media.encode()))
        add(mediaLine(media, name, "", mine = true))
        return Sent.OK
    }

    /** The plain bytes of a saved image or note, for this screen only. */
    fun attachment(id: String): ByteArray? = history?.attachment(id)

    private fun mediaLine(m: MediaPacket, from: String, fromId: String, mine: Boolean) =
        ChatLine(now(), from, "", mine, m.seconds, if (m.note) Kind.NOTE else Kind.IMAGE, fromId,
            history?.attach(m.data), m.data.size)

    /** Push-to-talk pressed: streams the microphone to everyone until [release]. False when nobody can hear. */
    fun talk(): Boolean {
        val peers = _state.value.peers
        val ids = peers.keys.toList()
        val c = client
        if (!on || c == null || ids.isEmpty() || calls.state.phase != CallPhase.IDLE || !talkingNow.compareAndSet(false, true)) return false
        val header = peers.values.all { it.modern }
        val opus = Opus.canEncode && peers.values.all { it.opus }
        val pipe = ParcelFileDescriptor.createPipe()
        c.sendPayload(ids, Payload.fromStream(pipe[0]))
        _state.update { it.copy(talking = true) }
        io.execute {
            val seconds = runCatching { Voice.record(ParcelFileDescriptor.AutoCloseOutputStream(pipe[1]), header, opus) { talkingNow.get() } }
                .getOrDefault(0)
            talkingNow.set(false)
            _state.update { it.copy(talking = false) }
            if (seconds > 0) add(ChatLine(now(), name, "", mine = true, voiceSeconds = seconds))
        }
        return true
    }

    fun release() = talkingNow.set(false)

    // ---- Calls ----

    /** The person tapped «Llamar» (or confirmed Arka's request). The caller checked RECORD_AUDIO. */
    fun dial(endpoint: String): Boolean {
        val p = _state.value.peers[endpoint] ?: return false
        if (!on || !p.modern) return false
        val step = synchronized(calls) { calls.dial(endpoint, p.name, now()) } ?: return false
        appContext?.let { RadioService.callMode(it, true) }
        apply(step)
        return true
    }

    /** The person accepted the incoming call. The caller checked RECORD_AUDIO. */
    fun accept() {
        val step = synchronized(calls) { calls.accept(now()) }
        if (step.send.isEmpty()) return
        appContext?.let { RadioService.callMode(it, true); RadioService.ring(it, null) }
        apply(step)
    }

    override fun hangup(): Reply {
        val step = synchronized(calls) { if (calls.state.phase == CallPhase.IDLE) null else calls.hangup(now()) } ?: return Reply.NO_CALL
        apply(step)
        return Reply.OK
    }

    fun speaker(on: Boolean) { audio?.setSpeaker(on); _state.update { it.copy(speaker = on) } }
    fun mute(on: Boolean) { audio?.muted = on; _state.update { it.copy(muted = on) } }

    @Synchronized private fun apply(step: Step) {
        val c = client
        step.send.forEach { (to, msg) -> c?.sendPayload(to, Payload.fromBytes(Packet.call(msg))) }
        val s = calls.state
        if (s.phase == CallPhase.ACTIVE && audio == null) startAudio(s.peer)
        step.ended?.let { e ->
            stopAudio()
            appContext?.let { RadioService.ring(it, null); RadioService.callMode(it, false) }
            val p = _state.value.peers[e.peer]
            add(ChatLine(now(), e.name, e.end.code, mine = e.outgoing, voiceSeconds = e.seconds, kind = Kind.CALL,
                fromId = p?.key ?: Contacts.key("", e.name)))
        }
        if (s.phase == CallPhase.INCOMING && step.ended == null) appContext?.let { RadioService.ring(it, display(s.peer, s.name)) }
        _state.update { it.copy(call = s, callSeconds = calls.seconds(now())) }
    }

    private fun startAudio(endpoint: String) {
        val app = appContext ?: return
        val peer = _state.value.peers[endpoint]
        window.clear()
        audio = CallAudio(app, Opus.canEncode && peer?.opus == true) { bytes ->
            val c = client
            if (c != null && window.canSend()) {
                val payload = Payload.fromBytes(bytes)
                window.sent(payload.id)
                c.sendPayload(endpoint, payload)
            }
        }.also { it.start(); it.setSpeaker(_state.value.speaker) }
        _state.update { it.copy(muted = false) }
    }

    private fun stopAudio() { audio?.stop(); audio = null; window.clear(); _state.update { it.copy(weak = false, muted = false) } }

    // ---- Things only the person may allow (Arka asks, the phone confirms) ----

    override fun askCall(person: Person): Reply {
        val s = _state.value
        if (!s.on) return Reply.OFF
        if (calls.state.phase != CallPhase.IDLE || s.confirm != null) return Reply.BUSY
        val endpoint = s.peers.entries.firstOrNull { it.value.name == person.announced }?.key ?: return Reply.CANNOT_CALL
        if (s.peers[endpoint]?.modern != true) return Reply.CANNOT_CALL
        _state.update { it.copy(confirm = Confirm.Call(endpoint, person.name, now())) }
        appContext?.let { RadioService.ask(it, person.name, null) }
        return Reply.WAITING
    }

    override fun askForget(channel: Int?): Reply {
        if (_state.value.confirm != null) return Reply.BUSY
        val saved = conversations
        if (saved.isEmpty() || (channel != null && saved.none { it.channel == channel })) return Reply.EMPTY
        _state.update { it.copy(confirm = Confirm.Forget(channel, now())) }
        appContext?.let { RadioService.ask(it, null, channel ?: 0) }
        return Reply.WAITING
    }

    /** The person answered the confirmation; [yes] does it (a call needs RECORD_AUDIO, checked by the caller). */
    fun confirmed(yes: Boolean) {
        val c = _state.value.confirm ?: return
        _state.update { it.copy(confirm = null) }
        appContext?.let { RadioService.ask(it, null, null) }
        if (!yes) return
        when (c) {
            is Confirm.Call -> dial(c.endpoint)
            is Confirm.Forget -> if (c.channel == null) forgetAll() else forget(c.channel)
        }
    }

    // ---- History, contacts, settings ----

    /** Deletes one channel's saved conversation (the person did it on the phone). */
    fun forget(channel: Int) {
        history?.forget(channel)
        if (channel == _state.value.channel) _state.update { it.copy(lines = emptyList()) }
        refreshSaved()
    }

    fun forgetAll() { history?.forgetAll(); _state.update { it.copy(lines = emptyList()) }; refreshSaved() }

    fun setExpiry(days: Int) {
        settings?.expiryDays = days
        history?.expiryDays = days
        _state.update { it.copy(expiryDays = settings?.expiryDays ?: days) }
        load(_state.value.channel)
    }

    override fun contact(person: Person, alias: String?, favorite: Boolean?) {
        val p = _state.value.peers.values.firstOrNull { it.name == person.announced } ?: return
        setContact(p.key, alias, favorite)
    }

    fun setContact(key: String, alias: String?, favorite: Boolean?) {
        val s = settings ?: return
        s.contacts = s.contacts.with(key, alias, favorite)
        _state.update { it.copy(contacts = s.contacts) }
    }

    override fun setCallsFrom(policy: CallPolicy) {
        settings?.callsFrom = policy
        _state.update { it.copy(callsFrom = policy) }
        val ids = _state.value.peers.keys.toList()
        if (ids.isNotEmpty()) client?.sendPayload(ids, Payload.fromBytes(Packet.hello(hello())))
    }

    private fun hello() = Hello(settings?.device.orEmpty(), Opus.canDecode, _state.value.callsFrom, Packet.APP)

    private fun load(channel: Int) {
        val lines = history?.load(channel).orEmpty().takeLast(MAX_LINES)
        _state.update { it.copy(channel = channel, lines = lines) }
        refreshSaved()
    }

    private fun refreshSaved() = _state.update { it.copy(saved = history?.conversations()?.sumOf { c -> c.messages } ?: 0) }

    private fun add(line: ChatLine) {
        val ch = _state.value.channel
        _state.update { it.copy(lines = (it.lines + line).takeLast(MAX_LINES)) }
        io.execute { runCatching { history?.add(ch, line) }; refreshSaved() }
    }

    // ---- Timers ----

    private fun tick() {
        val t = now()
        val step = synchronized(calls) { calls.tick(t) }
        if (step.send.isNotEmpty() || step.ended != null) apply(step)
        _state.value.confirm?.let { c -> if (t - c.at > CONFIRM_MS) confirmed(false) }
        _state.update { it.copy(callSeconds = calls.seconds(t), weak = audio?.weak == true) }
    }

    private fun pingAll() {
        val c = client ?: return
        val t = now()
        val modern = _state.value.peers.filterValues { it.modern }
        if (modern.isEmpty()) return
        val links = synchronized(pings) {
            modern.mapValues { (id, p) -> Link.pinged(p.link, unanswered = pings.put(id, t) != null) }
        }
        _state.update { it.copy(peers = it.peers.mapValues { (id, p) -> links[id]?.let { l -> p.copy(link = l) } ?: p }) }
        c.sendPayload(modern.keys.toList(), Payload.fromBytes(Packet.ping(t)))
    }

    private fun now() = System.currentTimeMillis()

    private fun halt() {
        talkingNow.set(false)
        if (calls.state.phase != CallPhase.IDLE) hangup()
        client?.apply { stopAdvertising(); stopDiscovery(); stopAllEndpoints() }
        client = null
        synchronized(pings) { pings.clear() }
    }

    private fun failed(e: Exception) = _state.update { it.copy(error = e.message ?: e.javaClass.simpleName) }

    private val discovery = object : EndpointDiscoveryCallback() {
        override fun onEndpointFound(id: String, info: DiscoveredEndpointInfo) {
            if (info.serviceId != Channels.serviceId(channel) || id in _state.value.peers) return
            client?.requestConnection(name, id, lifecycle) // both phones may ask: Nearby keeps one connection
        }
        override fun onEndpointLost(id: String) = Unit
    }

    private val pending = HashMap<String, String>()

    private val lifecycle = object : ConnectionLifecycleCallback() {
        override fun onConnectionInitiated(id: String, info: ConnectionInfo) {
            synchronized(pending) { pending[id] = Packet.name(info.endpointName, "?") }
            client?.acceptConnection(id, payloads)
        }
        override fun onConnectionResult(id: String, result: ConnectionResolution) {
            val who = synchronized(pending) { pending.remove(id) } ?: return
            if (!result.status.isSuccess) return
            _state.update { it.copy(peers = it.peers + (id to Peer(who))) }
            client?.sendPayload(id, Payload.fromBytes(Packet.hello(hello())))
        }
        override fun onBandwidthChanged(id: String, info: BandwidthInfo) = _state.update {
            val p = it.peers[id] ?: return@update it
            it.copy(peers = it.peers + (id to p.copy(link = p.link.copy(quality = info.quality))))
        }
        override fun onDisconnected(id: String) {
            val step = synchronized(calls) { calls.lost(id, now()) }
            if (step.ended != null) apply(step)
            synchronized(pings) { pings.remove(id) }
            _state.update { it.copy(peers = it.peers - id) }
        }
    }

    private val payloads = object : PayloadCallback() {
        override fun onPayloadReceived(id: String, payload: Payload) {
            val peer = _state.value.peers[id] ?: return
            when (payload.type) {
                Payload.Type.BYTES -> received(id, peer, Packet.read(payload.asBytes()))
                Payload.Type.STREAM -> payload.asStream()?.asInputStream()?.let { input ->
                    if (calls.state.phase != CallPhase.IDLE) runCatching { input.close() } // no push-to-talk over a call
                    else io.execute { hear(peer, input) }
                }
                else -> payload.close()
            }
        }
        override fun onPayloadTransferUpdate(id: String, update: PayloadTransferUpdate) {
            if (update.status != PayloadTransferUpdate.Status.IN_PROGRESS) window.done(update.payloadId)
        }
    }

    private fun received(id: String, peer: Peer, packet: Incoming?) {
        when (packet) {
            null -> Unit
            is Incoming.Text -> add(ChatLine(now(), peer.name, packet.text, mine = false, fromId = peer.key))
            is Incoming.Hi -> _state.update {
                val p = it.peers[id] ?: return@update it
                val h = packet.hello
                it.copy(peers = it.peers + (id to p.copy(device = h.device, opus = h.opus, calls = h.calls, app = h.app)))
            }
            is Incoming.Ping -> client?.sendPayload(id, Payload.fromBytes(Packet.pong(packet.n)))
            is Incoming.Pong -> {
                val sent = synchronized(pings) { if (pings[id] == packet.n) pings.remove(id) else null } ?: return
                _state.update {
                    val p = it.peers[id] ?: return@update it
                    it.copy(peers = it.peers + (id to p.copy(link = Link.answered(p.link, (now() - sent).toInt()))))
                }
            }
            is Incoming.Call -> {
                val s = _state.value
                val allowed = s.contacts.mayCall(peer.key, s.callsFrom)
                val step = synchronized(calls) { calls.received(id, peer.name, packet.msg, allowed, now()) }
                apply(step)
            }
            is Incoming.Audio -> if (calls.state.phase == CallPhase.ACTIVE && calls.state.peer == id) audio?.receive(packet.packet)
            is Incoming.Media -> io.execute {
                val m = packet.media
                // An image must be a picture this phone can show (and not a huge one); then it is sealed and saved.
                if (m.note || Images.decode(m.data, 64) != null) add(mediaLine(m, peer.name, peer.key, mine = false))
            }
        }
    }

    private fun hear(peer: Peer, input: java.io.InputStream) {
        _state.update { it.copy(hearing = it.contacts.display(peer.key, peer.name)) }
        val seconds = runCatching { Voice.play(input) }.getOrDefault(0)
        _state.update { it.copy(hearing = null) }
        if (seconds > 0) add(ChatLine(now(), peer.name, "", mine = false, voiceSeconds = seconds, fromId = peer.key))
    }

    const val MAX_LINES = 200
    private const val PING_S = 4L
    private const val CONFIRM_MS = 60_000L
}
