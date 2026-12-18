package com.zirakusa.walkie.ipc

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import androidx.core.content.edit
import org.json.JSONArray
import org.json.JSONObject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Copy of Arka's `familia` › hub module, the same in every app of the family (this one copied from Stone).
 *
 * «Conexión IPC con Gateway Hub»: the app's tools reach the outside only through Arka, over Android IPC.
 * No server, no port, no relay. Locks, all required: Android's signature permission on the provider, the caller being
 * Arka's own package with the same signature ([isArka]), the single switch in the app ([enabled], off until the person
 * or Arka turns it on), and, once Arka opened a [HubSession], an HMAC on every request and answer.
 */
object HubIpc {
    val ARKA = setOf("com.zirakusa.gatewayhub", "com.zirakusa.gatewayhub.prueba")

    private val _on = MutableStateFlow(false)
    /** The switch, for the settings screen. */
    val on: StateFlow<Boolean> = _on.asStateFlow()
    val enabled: Boolean get() = _on.value
    private var prefs: SharedPreferences? = null
    val session = HubSession()
    fun load(context: Context) {
        if (prefs != null) return
        prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).also {
            _on.value = it.getBoolean("enabled", false)
            HubLog.prefs = it
        }
    }

    /** The switch: off also forgets the session, so Arka must sign in again. */
    fun enable(on: Boolean) {
        _on.value = on; prefs?.edit { putBoolean("enabled", on) }
        if (!on) session.close()
    }

    /** Arka itself: its package, with the same signature as this app. */
    fun isArka(context: Context, caller: String?): Boolean = caller in ARKA &&
        context.packageManager.checkSignatures(context.packageName, caller!!) == PackageManager.SIGNATURE_MATCH

    /**
     * One call from the provider. [arka]: [isArka] said yes; [run] answers one JSON-RPC request (null: not ready).
     * Methods: status, connect, disconnect, handshake, tool, access_log, link (no public link any more).
     */
    fun answer(method: String, extras: Bundle?, arka: Boolean, caller: String, run: (String) -> String?, now: Long = System.currentTimeMillis()): Bundle {
        if (!arka) { HubLog.add(caller, 403, method, 0, now); return error("NOT_SAME_DEVELOPER", "Solo Arka (Gateway Hub) puede usar este canal.") }
        return when (method) {
            "status" -> status()
            "connect" -> { enable(true); status() }
            "disconnect" -> { enable(false); status() }
            "handshake" -> if (!enabled) error("IPC_OFF", OFF) else if (session.open(extras?.getString("key"))) Bundle().apply {
                putBoolean("ok", true); putInt("v", 2)
            } else error("BAD_REQUEST", "Clave de sesión no válida.")
            "access_log" -> Bundle().apply { putString("log", HubLog.json()) }
            "tool" -> tool(extras, caller, run, now)
            else -> error("IPC_ONLY", "Sin enlace público: esta app solo habla con Arka por IPC.")
        }
    }

    private fun tool(extras: Bundle?, caller: String, run: (String) -> String?, now: Long): Bundle {
        val request = extras?.getString("request")
        val what = HubLog.what(request)
        if (!enabled) { HubLog.add(caller, 403, what, 0, now); return error("IPC_OFF", OFF) }
        if (request.isNullOrBlank() || request.length > MAX_REQUEST) return error("BAD_REQUEST", "Petición vacía o demasiado grande.")
        val nonce = extras.getString("nonce")
        val signed = extras.containsKey("mac")
        // Arka 0.8.3 and older never sign; once a session is open, every request must.
        if (signed || session.isOpen) session.check(request, nonce, extras.getLong("at"), extras.getString("mac"))?.let { code ->
            HubLog.add(caller, 401, what, 0, now); return error(code, "Firma de la petición no válida: Arka abrirá una sesión nueva.")
        }
        val start = System.nanoTime()
        val response = run(request) ?: return error("NOT_READY", "La app aún no está lista.")
        HubLog.add(caller, 200, what, (System.nanoTime() - start) / 1_000_000, now)
        return Bundle().apply {
            putString("response", response)
            if (signed && nonce != null) putString("mac", session.sign(nonce, response))
        }
    }

    /** What Arka reads: on/off and, for older Arka versions, the old keys (remote = the hub may use the tools). */
    fun status() = Bundle().apply {
        putBoolean("ipc", true); putBoolean("remote", enabled); putBoolean("enabled", enabled); putBoolean("localMcp", enabled)
        putBoolean("session", session.isOpen); putString("state", if (enabled) "IPC" else "OFF")
    }

    fun error(code: String, message: String) = Bundle().apply { putString("error", code); putString("message", message) }

    private const val PREFS = "hub_ipc"
    private const val OFF = "Activa «Conexión IPC con Gateway Hub» en la app o en Arka."
    const val MAX_REQUEST = 1 shl 20
}

/**
 * Who used the channel, so the person sees it in Arka › Puertos: when, which app called, the answer (200, 401 bad
 * signature, 403 not Arka or switched off), what was asked («tools/call nombre») and how long it took. Never the
 * arguments or the answer. The last [MAX], only on the phone (outside backups).
 */
object HubLog {
    const val MAX = 200
    internal var prefs: SharedPreferences? = null
    private val lock = Any()

    fun add(from: String, status: Int, what: String, ms: Long, at: Long = System.currentTimeMillis()) {
        val p = prefs ?: return
        synchronized(lock) {
            val old = runCatching { JSONArray(p.getString("log", null) ?: "[]") }.getOrDefault(JSONArray())
            val next = JSONArray().put(JSONObject().put("at", at).put("via", "phone").put("from", clean(from))
                .put("status", status).put("what", safe(what)).put("ms", ms))
            for (i in 0 until minOf(old.length(), MAX - 1)) old.optJSONObject(i)?.let { next.put(it) }
            p.edit { putString("log", next.toString()) }
        }
    }

    /** `{"v":2,"log":[…]}`, newest first (the same shape Arka read before, plus «ms»). */
    fun json(): String = JSONObject().put("v", 2)
        .put("log", runCatching { JSONArray(prefs?.getString("log", null) ?: "[]") }.getOrDefault(JSONArray())).toString()

    fun clear() { prefs?.edit { remove("log") } }

    /** What a JSON-RPC body asked for: «tools/call nombre», «tools/list», «batch»; never its arguments. */
    fun what(body: String?): String {
        val text = body?.trim().orEmpty()
        if (text.startsWith("[")) return "batch"
        return runCatching {
            val o = JSONObject(text)
            val method = o.optString("method")
            val tool = if (method == "tools/call") o.optJSONObject("params")?.optString("name").orEmpty() else ""
            safe(if (tool.isBlank()) method else "$method $tool")
        }.getOrDefault("")
    }

    fun clean(from: String) = from.trim().takeIf { it.length in 2..100 && it.all { c -> c.isLetterOrDigit() || c in ".:_" } } ?: "?"
    private fun safe(what: String) = what.filter { it.isLetterOrDigit() || it in "/_.- " }.take(80)
}

/**
 * The provider every app declares (signature permission, `com.zirakusa.gatewayhub.link` meta-data): it only checks
 * that Arka is calling and hands each JSON-RPC request to [run].
 */
abstract class HubIpcProvider : ContentProvider() {
    /** Answers one JSON-RPC request with the app's tools (null: not ready yet). */
    abstract fun run(context: Context, request: String): String?

    override fun onCreate(): Boolean { context?.let(HubIpc::load); return true }
    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        if (method !in METHODS) return null
        val context = context ?: return null
        HubIpc.load(context)
        val caller = callingPackage ?: "?"
        return HubIpc.answer(method, extras, HubIpc.isArka(context, caller), caller, { run(context, it) })
    }
    override fun query(uri: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, s: String?, a: Array<out String>?) = 0
    override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<out String>?) = 0

    private companion object { val METHODS = setOf("link", "connect", "disconnect", "status", "handshake", "tool", "access_log") }
}
