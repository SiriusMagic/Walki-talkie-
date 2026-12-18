package com.zirakusa.walkie.net

import android.content.Context
import android.os.ParcelFileDescriptor
import com.google.android.gms.nearby.Nearby
import com.google.android.gms.nearby.connection.AdvertisingOptions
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
import com.zirakusa.walkie.ipc.Sent
import com.zirakusa.walkie.ipc.WalkieControl
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** What the screen shows: on/off, channel, who is connected (endpoint id → name), the chat, who is talking. */
data class RadioState(val on: Boolean = false, val channel: Int = Channels.FIRST, val name: String = "",
    val peers: Map<String, String> = emptyMap(), val lines: List<ChatLine> = emptyList(), val talking: Boolean = false,
    val hearing: String? = null, val error: String? = null)

/**
 * The radio: Nearby Connections with the P2P_CLUSTER strategy (Bluetooth, BLE, Wi-Fi Direct or the local Wi-Fi,
 * whatever works between the phones), advertising and discovering at once on the channel's service id, so every phone
 * on the same channel joins the group by itself. Nearby encrypts every connection. Nothing goes to the internet.
 */
object Radio : WalkieControl {
    private val _state = MutableStateFlow(RadioState())
    val state: StateFlow<RadioState> = _state.asStateFlow()
    private var client: ConnectionsClient? = null
    private var appContext: Context? = null
    private val talkingNow = AtomicBoolean(false)
    private val io = Executors.newCachedThreadPool()
    private val strategy = Strategy.P2P_CLUSTER

    override val on get() = _state.value.on
    override val channel get() = _state.value.channel
    override val name get() = _state.value.name
    override val peers get() = _state.value.peers.values.sorted()
    override val lines get() = _state.value.lines

    /** Turns the radio on (or moves it) on [channel] as [name]. The caller checked the permissions. */
    fun start(context: Context, name: String, channel: Int) {
        halt()
        appContext = context.applicationContext
        val c = Nearby.getConnectionsClient(context.applicationContext).also { client = it }
        _state.update { it.copy(on = true, channel = channel, name = name, peers = emptyMap(), error = null) }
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
        if (on && app != null) start(app, name, channel) else _state.update { it.copy(channel = channel) }
    }

    override fun send(text: String): Sent {
        val ids = _state.value.peers.keys.toList()
        val clean = Packet.clean(text)
        when { !on -> return Sent.OFF; clean.isEmpty() -> return Sent.EMPTY; ids.isEmpty() -> return Sent.ALONE }
        client?.sendPayload(ids, Payload.fromBytes(Packet.message(clean)))
        add(ChatLine(System.currentTimeMillis(), name, clean, mine = true))
        return Sent.OK
    }

    /** Push-to-talk pressed: streams the microphone to everyone until [release]. False when nobody can hear. */
    fun talk(): Boolean {
        val ids = _state.value.peers.keys.toList()
        val c = client
        if (!on || c == null || ids.isEmpty() || !talkingNow.compareAndSet(false, true)) return false
        val pipe = ParcelFileDescriptor.createPipe()
        c.sendPayload(ids, Payload.fromStream(pipe[0]))
        _state.update { it.copy(talking = true) }
        io.execute {
            val seconds = runCatching { Voice.record(ParcelFileDescriptor.AutoCloseOutputStream(pipe[1])) { talkingNow.get() } }
                .getOrDefault(0)
            talkingNow.set(false)
            _state.update { it.copy(talking = false) }
            if (seconds > 0) add(ChatLine(System.currentTimeMillis(), name, "", mine = true, voiceSeconds = seconds))
        }
        return true
    }

    fun release() = talkingNow.set(false)

    private fun halt() {
        talkingNow.set(false)
        client?.apply { stopAdvertising(); stopDiscovery(); stopAllEndpoints() }
        client = null
    }

    private fun failed(e: Exception) = _state.update { it.copy(error = e.message ?: e.javaClass.simpleName) }

    private fun add(line: ChatLine) = _state.update { it.copy(lines = (it.lines + line).takeLast(MAX_LINES)) }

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
            if (result.status.isSuccess) _state.update { it.copy(peers = it.peers + (id to who)) }
        }
        override fun onDisconnected(id: String) = _state.update { it.copy(peers = it.peers - id) }
    }

    private val payloads = object : PayloadCallback() {
        override fun onPayloadReceived(id: String, payload: Payload) {
            val who = _state.value.peers[id] ?: return
            when (payload.type) {
                Payload.Type.BYTES -> Packet.text(payload.asBytes())?.let { add(ChatLine(System.currentTimeMillis(), who, it, mine = false)) }
                Payload.Type.STREAM -> payload.asStream()?.asInputStream()?.let { input -> io.execute { hear(who, input) } }
                else -> payload.close()
            }
        }
        override fun onPayloadTransferUpdate(id: String, update: PayloadTransferUpdate) = Unit
    }

    private fun hear(who: String, input: java.io.InputStream) {
        _state.update { it.copy(hearing = who) }
        val seconds = runCatching { Voice.play(input) }.getOrDefault(0)
        _state.update { it.copy(hearing = null) }
        if (seconds > 0) add(ChatLine(System.currentTimeMillis(), who, "", mine = false, voiceSeconds = seconds))
    }

    const val MAX_LINES = 200
}
