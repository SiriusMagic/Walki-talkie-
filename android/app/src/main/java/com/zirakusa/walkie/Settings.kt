package com.zirakusa.walkie

import android.content.Context
import androidx.core.content.edit
import com.zirakusa.walkie.net.Channels
import com.zirakusa.walkie.net.Packet

/** What the person chose: language (empty until the first screen), name and channel. Only on the phone. */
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

    companion object { val LANGUAGES = listOf("es", "en", "pt") }
}
