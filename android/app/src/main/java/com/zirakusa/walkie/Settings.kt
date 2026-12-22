package com.zirakusa.walkie

import android.content.Context
import androidx.core.content.edit
import com.zirakusa.walkie.net.CallPolicy
import com.zirakusa.walkie.net.Channels
import com.zirakusa.walkie.net.Contacts
import com.zirakusa.walkie.net.History
import com.zirakusa.walkie.net.Packet
import java.util.UUID

/**
 * What the person chose: language (empty until the first screen), name, channel, who may call, aliases and
 * favourites, how long the history lasts. Only on the phone (no backup).
 */
class Settings(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("walkie", Context.MODE_PRIVATE)

    var language: String
        get() = prefs.getString("language", "").orEmpty()
        set(value) = prefs.edit { putString("language", value.takeIf { it in LANGUAGES } ?: "") }

    var name: String
        get() = prefs.getString("name", "").orEmpty()
        set(value) = prefs.edit { putString("name", Packet.name(value, "")) }

    var channel: Int
        get() = prefs.getInt("channel", Channels.FIRST).takeIf(Channels::valid) ?: Channels.FIRST
        set(value) = prefs.edit { putInt("channel", value.takeIf(Channels::valid) ?: Channels.FIRST) }

    /** The permissions screen was shown once (later the app asks again only for what is missing). */
    var askedPermissions: Boolean
        get() = prefs.getBoolean("asked", false)
        set(value) = prefs.edit { putBoolean("asked", value) }

    /** A random id made once, told to the others so aliases and favourites survive a reconnection. */
    val device: String
        get() = prefs.getString("device", null) ?: UUID.randomUUID().toString().also { id -> prefs.edit { putString("device", id) } }

    var callsFrom: CallPolicy
        get() = CallPolicy.of(prefs.getString("calls", null)) ?: CallPolicy.EVERYONE
        set(value) = prefs.edit { putString("calls", value.code) }

    var contacts: Contacts
        get() = Contacts.fromJson(prefs.getString("contacts", null))
        set(value) = prefs.edit { putString("contacts", value.toJson()) }

    var expiryDays: Int
        get() = prefs.getInt("expiry", History.DEFAULT_EXPIRY).takeIf { it in History.EXPIRY_CHOICES } ?: History.DEFAULT_EXPIRY
        set(value) = prefs.edit { putInt("expiry", value.takeIf { it in History.EXPIRY_CHOICES } ?: History.DEFAULT_EXPIRY) }

    companion object { val LANGUAGES = listOf("es", "en", "pt") }
}
