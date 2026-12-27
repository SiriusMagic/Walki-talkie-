package com.zirakusa.walkie

import android.content.Context
import androidx.core.content.edit
import com.zirakusa.walkie.net.CallPolicy
import com.zirakusa.walkie.net.Channels
import com.zirakusa.walkie.net.Contacts
import com.zirakusa.walkie.net.History
import com.zirakusa.walkie.net.Packet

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

    var callsFrom: CallPolicy
        get() = CallPolicy.of(prefs.getString("calls", null)) ?: CallPolicy.EVERYONE
        set(value) = prefs.edit { putString("calls", value.code) }

    var contacts: Contacts
        get() = Contacts.fromJson(prefs.getString("contacts", null))
        set(value) = prefs.edit { putString("contacts", value.toJson()) }

    var expiryDays: Int
        get() = prefs.getInt("expiry", History.DEFAULT_EXPIRY).takeIf { it in History.EXPIRY_CHOICES } ?: History.DEFAULT_EXPIRY
        set(value) = prefs.edit { putInt("expiry", value.takeIf { it in History.EXPIRY_CHOICES } ?: History.DEFAULT_EXPIRY) }

    /** The voice of a call is cleaned by the app, the same on every phone (off: by the phone, if it can). */
    var ownCleaning: Boolean
        get() = prefs.getBoolean("cleaning", true)
        set(value) = prefs.edit { putBoolean("cleaning", value) }

    companion object { val LANGUAGES = listOf("es", "en", "pt") }
}
