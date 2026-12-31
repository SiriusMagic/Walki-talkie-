package com.zirakusa.walkie.net

import android.content.Context
import android.os.ParcelFileDescriptor
import androidx.core.location.LocationManagerCompat
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.nearby.Nearby
import com.google.android.gms.nearby.connection.AdvertisingOptions
import com.google.android.gms.nearby.connection.BandwidthInfo
import com.google.android.gms.nearby.connection.ConnectionInfo
import com.google.android.gms.nearby.connection.ConnectionLifecycleCallback
import com.google.android.gms.nearby.connection.ConnectionResolution
import com.google.android.gms.nearby.connection.ConnectionsClient
import com.google.android.gms.nearby.connection.ConnectionsStatusCodes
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
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** A connected phone: its announced [name], what it told in [Hello] (nothing for 0.1.0), and how the link goes. */
data class Peer(val name: String, val device: String = "", val opus: Boolean = false, val calls: CallPolicy? = null,
    val app: Int = 1, val link: LinkStats = LinkStats()) {
    /** It proved its key ([Identity]): [device] is that key's fingerprint. */
    val verified get() = device.isNotEmpty()
    val key get() = Contacts.key(device, name)
    /** Runs 1.0.0 or later: calls, images and voice notes. */
    val modern get() = app >= Packet.APP
}

/** Something Arka asked that only the person may allow, waiting for their tap on the phone. */
sealed interface Confirm {
    val at: Long
    data class Call(val endpoint: String, val name: String, override val at: Long) : Confirm
    data class Forget(val channel: Int?, override val at: Long) : Confirm
    data class Policy(val policy: CallPolicy, override val at: Long) : Confirm
    data class Favorite(val key: String, val name: String, override val at: Long) : Confirm
}

/** What the screen shows. */
data class RadioState(val on: Boolean = false, val channel: Int = Channels.FIRST, val name: String = "",
    val peers: Map<String, Peer> = emptyMap(), val lines: List<ChatLine> = emptyList(), val talking: Boolean = false,
    val hearing: String? = null, val error: String? = null, val call: CallState = CallState(), val callSeconds: Int = 0,
    val weak: Boolean = false, val speaker: Boolean = false, val muted: Boolean = false, val confirm: Confirm? = null,
    val contacts: Contacts = Contacts(), val callsFrom: CallPolicy = CallPolicy.EVERYONE,
    val expiryDays: Int = History.DEFAULT_EXPIRY, val saved: Int = 0, val paused: Boolean = false,
    val micLimited: Boolean = false, val ownCleaning: Boolean = true, val turnedOff: Off? = null)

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
    // Bounded: a flood of packets from a peer cannot pile up threads or memory.
    private val io = ThreadPoolExecutor(2, 2, 30, TimeUnit.SECONDS, LinkedBlockingQueue(256), ThreadPoolExecutor.DiscardOldestPolicy())
    private val streams = ThreadPoolExecutor(0, 3, 30, TimeUnit.SECONDS, SynchronousQueue())
    private val clock = Executors.newSingleThreadScheduledExecutor()
    private val strategy = Strategy.P2P_CLUSTER
    private val calls = CallBook { UUID.randomUUID().toString() }
    private var audio: CallAudio? = null
    private val window = SendWindow()
    private val pings = HashMap<String, Long>()
    private var identity: Identity? = null
    private val challenges = HashMap<String, ByteArray>() // the challenge sent to each endpoint on this connection
    private val keys = HashMap<String, java.security.PublicKey>() // the key each endpoint claimed in its hello
    private val acceptToken = OneTimeToken()
    private val invites = RateLimit(3, 60_000)
    // Photos stay in memory for this session only (owner's decision: only messages and voice notes are saved).
    private val photos = object : LinkedHashMap<String, ByteArray>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ByteArray>) = size > MAX_PHOTOS
    }
    private var lastPrune = 0L
    private val finder = Finder()
    /** Each time the radio starts or changes channel; an answer from an earlier one is ignored. */
    @Volatile private var turn = 0
    private var retryAt = 0L

    /** Loads the settings and the history; safe to call more than once (the IPC provider may start first). */
    @Synchronized fun init(context: Context) {
        if (appContext != null) return
        val app = context.applicationContext
        appContext = app
        val s = Settings(app).also { settings = it }
        Notes.sweep(app.cacheDir)
        Shot.sweep(app)
        identity = runCatching { Identity.keystore() }.getOrNull()
        history = runCatching { History(java.io.File(app.noBackupFilesDir, "history"), Sealer.keystore()) }.getOrNull()
            ?.apply { expiryDays = s.expiryDays }
        _state.update { it.copy(contacts = s.contacts, callsFrom = s.callsFrom, expiryDays = s.expiryDays, ownCleaning = s.ownCleaning) }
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
    override val ownCleaning get() = _state.value.ownCleaning && Cleaner.available
    override val turnedOff get() = _state.value.turnedOff?.takeIf { on }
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
        client = Nearby.getConnectionsClient(context.applicationContext)
        _state.update { it.copy(on = true, name = name, peers = emptyMap(), error = null) }
        load(channel)
        finder.clear(now())
        advertise(turn)
        discover(turn)
    }

    private fun advertise(mine: Int) {
        client?.startAdvertising(name, Channels.serviceId(channel), Lifecycle(mine), AdvertisingOptions.Builder().setStrategy(strategy).build())
            ?.addOnFailureListener { failed(mine, it) }
    }

    private fun discover(mine: Int) {
        finder.restart(now())
        client?.startDiscovery(Channels.serviceId(channel), Discovery(mine), DiscoveryOptions.Builder().setStrategy(strategy).build())
            ?.addOnFailureListener { failed(mine, it) }
    }

    /**
     * Every second: asks the next phone ([Finder]), and starts the search again when it failed (Bluetooth was off) or
     * has found nobody for a while. Not while someone talks: asking takes the radio away from the voice.
     */
    private fun seek(t: Long) {
        val c = client ?: return
        val mine = turn
        val off = turnedOffNow()
        if (off != _state.value.turnedOff) _state.update { it.copy(turnedOff = off) }
        if (retryAt in 1..t) {
            retryAt = 0
            c.stopAdvertising(); c.stopDiscovery()
            _state.update { it.copy(error = null) }
            advertise(mine); discover(mine)
        } else if (finder.stale(t)) { c.stopDiscovery(); discover(mine) }
        val s = _state.value
        if (s.talking || s.hearing != null || calls.state.phase != CallPhase.IDLE) return
        val id = finder.next(t) ?: return
        c.requestConnection(name, id, Lifecycle(mine)).addOnFailureListener { e ->
            if (mine != turn) return@addOnFailureListener
            when ((e as? ApiException)?.statusCode) {
                ConnectionsStatusCodes.STATUS_ENDPOINT_UNKNOWN -> finder.forget(id)
                // Nearby still holds a connection this app no longer has: let go of it, then ask again.
                ConnectionsStatusCodes.STATUS_ALREADY_CONNECTED_TO_ENDPOINT ->
                    if (id in _state.value.peers) finder.connected(id) else { client?.disconnectFromEndpoint(id); finder.failed(id, now()) }
                else -> if (id !in _state.value.peers) finder.failed(id, now())
            }
        }
    }

    /** Bluetooth, or (up to Android 12) Location: without them Android finds no phones and says nothing. */
    private fun turnedOffNow(): Off? {
        val app = appContext ?: return null
        val bluetooth = app.getSystemService(android.bluetooth.BluetoothManager::class.java)?.adapter
        if (bluetooth != null && runCatching { bluetooth.isEnabled }.getOrDefault(true).not()) return Off.BLUETOOTH
        val location = app.getSystemService(android.location.LocationManager::class.java)
        if (android.os.Build.VERSION.SDK_INT <= 32 && location != null && !LocationManagerCompat.isLocationEnabled(location)) return Off.LOCATION
        return null
    }

    fun stop() { halt(); _state.update { it.copy(on = false, peers = emptyMap(), talking = false, hearing = null) } }

    override fun moveTo(channel: Int) {
        require(Channels.valid(channel)) { "Channel must be ${Channels.FIRST}..${Channels.LAST}" }
        if (on && channel == _state.value.channel) return // already there: starting again would drop everyone
        val app = appContext
        if (on && app != null) start(app, name, channel) else load(channel)
    }

    override fun send(text: String): Sent {
        val ids = _state.value.peers.keys.toList()
        val clean = Packet.clean(text)
        when { !on -> return Sent.OFF; clean.isEmpty() -> return Sent.EMPTY; ids.isEmpty() -> return Sent.ALONE }
        val line = ChatLine(now(), name, clean, mine = true, id = UUID.randomUUID().toString(), state = Delivery.SENDING)
        add(line)
        deliver(ids, Packet.message(clean), line)
        return Sent.OK
    }

    /** Sends an image or a voice note to the phones that can take them (1.0.0+). */
    fun sendMedia(media: MediaPacket): Sent {
        val ids = _state.value.peers.filterValues { it.modern }.keys.toList()
        when { !on -> return Sent.OFF; ids.isEmpty() -> return Sent.ALONE }
        val line = mediaLine(media, name, "", mine = true)
        add(line)
        deliver(ids, media.encode(), line)
        return Sent.OK
    }

    /** The plain bytes of a photo (memory, this session) or a saved note, for this screen only. */
    fun attachment(id: String): ByteArray? =
        if (id.startsWith(MEM)) synchronized(photos) { photos[id] } else history?.attachment(id)

    /** A note is sealed into the history; a photo only kept in memory (its line says «Foto»). */
    private fun mediaLine(m: MediaPacket, from: String, fromId: String, mine: Boolean): ChatLine {
        val file = if (m.note) history?.attach(m.data)
            else (MEM + UUID.randomUUID()).also { synchronized(photos) { photos[it] = m.data } }
        return ChatLine(now(), from, "", mine, m.seconds, if (m.note) Kind.NOTE else Kind.IMAGE, fromId, file, m.data.size,
            id = if (mine) UUID.randomUUID().toString() else "", state = if (mine) Delivery.SENDING else Delivery.NONE)
    }

    /** Hands [bytes] to Nearby and follows the line [line] to «enviado» or «fallido». */
    private fun deliver(ids: List<String>, bytes: ByteArray, line: ChatLine) {
        val ch = _state.value.channel
        val c = client ?: return setDelivery(ch, line.id, Delivery.FAILED)
        c.sendPayload(ids, Payload.fromBytes(bytes))
            .addOnSuccessListener { setDelivery(ch, line.id, Delivery.SENT) }
            .addOnFailureListener { setDelivery(ch, line.id, Delivery.FAILED) }
    }

    private fun setDelivery(channel: Int, id: String, state: Delivery) {
        if (channel == _state.value.channel) _state.update { s -> s.copy(lines = s.lines.map { if (it.id == id) it.copy(state = state) else it }) }
        io.execute { runCatching { history?.update(channel, id, state) } }
    }

    /** «Reintentar» on a failed text, note or photo: sent again to whoever is connected now. */
    fun retry(id: String): Sent {
        val line = _state.value.lines.firstOrNull { it.id == id && it.mine && it.state == Delivery.FAILED } ?: return Sent.EMPTY
        val bytes = when (line.kind) {
            Kind.TEXT -> Packet.message(line.text)
            Kind.NOTE -> line.file?.let(::attachment)?.let { MediaPacket(true, noteMime(it), line.voiceSeconds, it).encode() }
            Kind.IMAGE -> line.file?.let(::attachment)?.let { MediaPacket(false, "image/jpeg", 0, it).encode() }
            else -> null
        } ?: return Sent.EMPTY
        val ids = _state.value.peers.filterValues { line.kind == Kind.TEXT || it.modern }.keys.toList()
        when { !on -> return Sent.OFF; ids.isEmpty() -> return Sent.ALONE }
        setDelivery(_state.value.channel, id, Delivery.SENDING)
        deliver(ids, bytes, line)
        return Sent.OK
    }

    private fun noteMime(b: ByteArray) = if (b.size > 4 && String(b, 0, 4, Charsets.ISO_8859_1) == "OggS") "audio/ogg" else "audio/mp4"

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
        Thread({
            val seconds = runCatching { Voice.record(ParcelFileDescriptor.AutoCloseOutputStream(pipe[1]), header, opus) { talkingNow.get() } }
                .getOrDefault(0)
            talkingNow.set(false)
            _state.update { it.copy(talking = false) }
            if (seconds > 0) add(ChatLine(now(), name, "", mine = true, voiceSeconds = seconds))
        }, "talk").start()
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

    /** «Aceptar» from the notification: only with this call's one-time token (see [OneTimeToken]). */
    fun acceptWith(token: String?) { if (calls.state.phase == CallPhase.INCOMING && acceptToken.use(token)) accept() }

    /** Microphone service during the call: false = Android refused it, so the call may stop with the screen off. */
    fun micKept(ok: Boolean) = _state.update { it.copy(micLimited = !ok) }

    /** The person accepted the incoming call on the screen. The caller checked RECORD_AUDIO. */
    fun accept() {
        acceptToken.clear()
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
            acceptToken.clear()
            appContext?.let { RadioService.ring(it, null); RadioService.callMode(it, false) }
            val p = _state.value.peers[e.peer]
            add(ChatLine(now(), e.name, e.end.code, mine = e.outgoing, voiceSeconds = e.seconds, kind = Kind.CALL,
                fromId = p?.key ?: Contacts.key("", e.name)))
        }
        if (s.phase == CallPhase.INCOMING && step.ended == null && _state.value.call.phase != CallPhase.INCOMING)
            appContext?.let { RadioService.ring(it, display(s.peer, s.name), acceptToken.issue()) }
        _state.update { it.copy(call = s, callSeconds = calls.seconds(now())) }
    }

    private fun startAudio(endpoint: String) {
        val app = appContext ?: return
        val peer = _state.value.peers[endpoint]
        window.clear()
        audio = CallAudio(app, Opus.canEncode && peer?.opus == true, _state.value.ownCleaning) { bytes ->
            val c = client
            if (c != null && window.canSend()) {
                val payload = Payload.fromBytes(bytes)
                window.sent(payload.id)
                c.sendPayload(endpoint, payload)
            }
        }.also { a ->
            a.onPause = { p -> _state.update { it.copy(paused = p) } }
            a.start(); a.setSpeaker(_state.value.speaker)
        }
        _state.update { it.copy(muted = false) }
    }

    private fun stopAudio() {
        audio?.stop(); audio = null; window.clear()
        _state.update { it.copy(weak = false, muted = false, paused = false, micLimited = false) }
    }

    // ---- Things only the person may allow (Arka asks, the phone confirms) ----

    override fun askCall(person: Person): Reply {
        val s = _state.value
        val endpoint = s.peers.entries.firstOrNull { it.value.name == person.announced }?.key
        val d = Asks.call(s.on, calls.state.phase == CallPhase.IDLE, s.confirm != null, endpoint != null,
            endpoint?.let { s.peers[it]?.modern } == true)
        if (d != Decision.ASK) return reply(d)
        ask(Confirm.Call(endpoint!!, person.name, now()))
        return Reply.WAITING
    }

    override fun askForget(channel: Int?): Reply {
        val d = Asks.forget(_state.value.confirm != null, conversations.map { it.channel }.toSet(), channel)
        if (d != Decision.ASK) return reply(d)
        ask(Confirm.Forget(channel, now()))
        return Reply.WAITING
    }

    private fun ask(c: Confirm) {
        _state.update { it.copy(confirm = c) }
        val app = appContext ?: return
        when (c) {
            is Confirm.Call -> RadioService.ask(app, app.getString(com.zirakusa.walkie.R.string.ask_call, c.name), null)
            is Confirm.Forget -> RadioService.ask(app, null, c.channel ?: 0)
            is Confirm.Policy -> RadioService.ask(app, app.getString(com.zirakusa.walkie.R.string.ask_policy), null)
            is Confirm.Favorite -> RadioService.ask(app, app.getString(com.zirakusa.walkie.R.string.ask_favorite, c.name), null)
        }
    }

    private fun reply(d: Decision) = when (d) {
        Decision.DIRECT -> Reply.OK; Decision.ASK -> Reply.WAITING; Decision.BUSY -> Reply.BUSY; Decision.OFF -> Reply.OFF
        Decision.CANNOT -> Reply.CANNOT_CALL; Decision.EMPTY -> Reply.EMPTY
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
            is Confirm.Policy -> chooseCallsFrom(c.policy)
            is Confirm.Favorite -> setContact(c.key, null, true)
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

    /** Who cleans the voice of a call: Walkie-Talkie's engine or the phone. From the next call on. */
    fun setOwnCleaning(on: Boolean) { settings?.ownCleaning = on; _state.update { it.copy(ownCleaning = on) } }

    fun setExpiry(days: Int) {
        settings?.expiryDays = days
        history?.expiryDays = days
        _state.update { it.copy(expiryDays = settings?.expiryDays ?: days) }
        load(_state.value.channel)
    }

    /** From Arka: an alias is direct; a favourite goes through [Asks.favorite]. */
    override fun contact(person: Person, alias: String?, favorite: Boolean?): Reply {
        val st = _state.value
        val p = st.peers.values.firstOrNull { it.name == person.announced } ?: return Reply.CANNOT_CALL
        val fav = when (favorite) {
            null -> Decision.DIRECT
            else -> Asks.favorite(favorite, st.callsFrom, p.verified, st.confirm != null)
        }
        if (fav == Decision.CANNOT || fav == Decision.BUSY) return reply(fav)
        setContact(p.key, alias, if (fav == Decision.DIRECT) favorite else null)
        if (fav == Decision.ASK) { ask(Confirm.Favorite(p.key, person.name, now())); return Reply.WAITING }
        return Reply.OK
    }

    /** The person's own change on the screen (aliases, favourites of phones that proved their key). */
    fun setContact(key: String, alias: String?, favorite: Boolean?) {
        val s = settings ?: return
        s.contacts = s.contacts.with(key, alias, favorite)
        _state.update { it.copy(contacts = s.contacts) }
    }

    /** From Arka: tightening is direct, opening it up asks the person on the phone ([Asks.policy]). */
    override fun setCallsFrom(policy: CallPolicy): Reply {
        val d = Asks.policy(_state.value.callsFrom, policy, _state.value.confirm != null)
        when (d) {
            Decision.DIRECT -> chooseCallsFrom(policy)
            Decision.ASK -> ask(Confirm.Policy(policy, now()))
            else -> Unit
        }
        return reply(d)
    }

    /** The person chose «quién puede llamarme» on the screen. */
    fun chooseCallsFrom(policy: CallPolicy) {
        settings?.callsFrom = policy
        _state.update { it.copy(callsFrom = policy) }
        _state.value.peers.keys.forEach { sendHello(it) }
    }

    private fun sendHello(endpoint: String) {
        val me = identity ?: return
        val challenge = synchronized(challenges) { challenges.getOrPut(endpoint) { Identity.challenge() } }
        val h = Hello(me.publicBase64, java.util.Base64.getEncoder().encodeToString(challenge), Opus.canDecode,
            _state.value.callsFrom, Packet.APP)
        client?.sendPayload(endpoint, Payload.fromBytes(Packet.hello(h)))
    }


    private fun load(channel: Int) {
        val lines = history?.load(channel).orEmpty().takeLast(MAX_LINES)
        _state.update { it.copy(channel = channel, lines = lines) }
        refreshSaved()
    }

    private fun refreshSaved() = _state.update { it.copy(saved = history?.conversations()?.sumOf { c -> c.messages } ?: 0) }

    private fun add(line: ChatLine) {
        if (Flood.repeated(_state.value.lines.lastOrNull(), line)) return // the same missed/blocked call again
        val ch = _state.value.channel
        _state.update { it.copy(lines = (it.lines + line).takeLast(MAX_LINES)) }
        io.execute { runCatching { history?.add(ch, line) }; refreshSaved() }
    }

    // ---- Timers ----

    private fun tick() {
        val t = now()
        seek(t)
        val step = synchronized(calls) { calls.tick(t) }
        if (step.send.isNotEmpty() || step.ended != null) apply(step)
        _state.value.confirm?.let { c -> if (t - c.at > CONFIRM_MS) confirmed(false) }
        if (t - lastPrune > PRUNE_MS) { // the expiry also runs while the app stays open
            lastPrune = t
            io.execute { runCatching { history?.prune() }; val ch = _state.value.channel
                val kept = history?.load(ch)?.takeLast(MAX_LINES)
                if (kept != null && kept.size < _state.value.lines.size) _state.update { it.copy(lines = kept) }
                refreshSaved() }
        }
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
        turn++
        client?.apply { stopAdvertising(); stopDiscovery(); stopAllEndpoints() }
        client = null
        retryAt = 0
        finder.clear(now())
        synchronized(pending) { pending.clear() }
        synchronized(pings) { pings.clear() }
        synchronized(challenges) { challenges.clear(); keys.clear() }
    }

    /** Advertising or searching did not start: shown, and tried again in a few seconds. */
    private fun failed(mine: Int, e: Exception) {
        if (mine != turn) return
        _state.update { it.copy(error = e.message ?: e.javaClass.simpleName) }
        retryAt = now() + RETRY_MS
    }

    private class Discovery(private val mine: Int) : EndpointDiscoveryCallback() {
        override fun onEndpointFound(id: String, info: DiscoveredEndpointInfo) {
            if (mine == turn && info.serviceId == Channels.serviceId(channel)) finder.found(id, name, info.endpointName, now())
        }
        override fun onEndpointLost(id: String) { if (mine == turn) finder.lost(id) }
    }

    private val pending = HashMap<String, String>()

    private class Lifecycle(private val mine: Int) : ConnectionLifecycleCallback() {
        override fun onConnectionInitiated(id: String, info: ConnectionInfo) {
            if (mine != turn) { client?.rejectConnection(id); return } // meant for the channel this phone just left
            finder.starting(id, now())
            synchronized(pending) { pending[id] = Packet.name(info.endpointName, "?") }
            client?.acceptConnection(id, payloads)
        }
        override fun onConnectionResult(id: String, result: ConnectionResolution) {
            if (mine != turn) return
            val who = synchronized(pending) { pending.remove(id) } ?: return
            if (!result.status.isSuccess) { finder.failed(id, now()); return }
            finder.connected(id)
            _state.update { it.copy(peers = it.peers + (id to Peer(who))) }
            sendHello(id)
        }
        override fun onBandwidthChanged(id: String, info: BandwidthInfo) = _state.update {
            val p = it.peers[id] ?: return@update it
            it.copy(peers = it.peers + (id to p.copy(link = p.link.copy(quality = info.quality))))
        }
        override fun onDisconnected(id: String) {
            if (mine != turn) return
            finder.dropped(id, now())
            val step = synchronized(calls) { calls.lost(id, now()) }
            if (step.ended != null) apply(step)
            synchronized(pings) { pings.remove(id) }
            synchronized(challenges) { challenges.remove(id); keys.remove(id) }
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
                    else try { streams.execute { hear(peer, input) } } catch (_: java.util.concurrent.RejectedExecutionException) {
                        runCatching { input.close() } // already playing three turns
                    }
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
            is Incoming.Hi -> {
                val h = packet.hello
                _state.update {
                    val p = it.peers[id] ?: return@update it
                    it.copy(peers = it.peers + (id to p.copy(opus = h.opus, calls = h.calls, app = h.app)))
                }
                // Remember the key it claims and prove ours by signing its challenge; it is trusted only after its proof.
                Identity.publicKey(h.pub)?.let { k -> synchronized(challenges) { keys[id] = k } }
                val challenge = runCatching { java.util.Base64.getDecoder().decode(h.challenge) }.getOrNull()
                val me = identity
                if (me != null && challenge != null && challenge.size == Identity.CHALLENGE)
                    runCatching { me.sign(challenge) }.getOrNull()?.let { client?.sendPayload(id, Payload.fromBytes(Packet.proof(it))) }
            }
            is Incoming.Proof -> {
                val (key, mine) = synchronized(challenges) { keys[id] to challenges[id] }
                if (key != null && mine != null && Identity.verify(key, mine, packet.signature)) _state.update {
                    val p = it.peers[id] ?: return@update it
                    it.copy(peers = it.peers + (id to p.copy(device = Identity.fingerprint(key.encoded))))
                }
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
                // At most a few invitations per phone and minute; more are dropped without ringing or logging.
                if (packet.msg.op == CallOp.INVITE && !invites.allow(peer.key, now())) return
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
    private const val MAX_PHOTOS = 30
    private const val MEM = "mem:"
    private const val PRUNE_MS = 10 * 60_000L
    private const val PING_S = 4L
    private const val RETRY_MS = 8_000L
    private const val CONFIRM_MS = 60_000L
}
