package com.zirakusa.walkie.net

import org.json.JSONObject

/** What this phone knows about another one, by its key ([Contacts.key]): an alias only seen here, and favourite. */
data class Contact(val alias: String = "", val favorite: Boolean = false)

/**
 * Aliases and favourites, kept only on this phone. A phone is known by the id it sends in [Hello] (random, made once
 * per install; not a proof of identity: Nearby connections are not paired) or, for 0.1.0 phones, by its name.
 * Display name: alias > announced name. Pure: tested on the JVM.
 */
class Contacts(private val map: Map<String, Contact> = emptyMap()) {
    fun get(key: String) = map[key] ?: Contact()
    fun display(key: String, announced: String) = get(key).alias.ifEmpty { announced }
    fun favorite(key: String) = get(key).favorite

    /** [alias]: null keeps it, "" clears it. [favorite]: null keeps it. */
    fun with(key: String, alias: String? = null, favorite: Boolean? = null): Contacts {
        val c = get(key)
        val next = Contact(alias?.let { Packet.name(it, "") } ?: c.alias, favorite ?: c.favorite)
        return Contacts(if (next == Contact()) map - key else map + (key to next))
    }

    /** May [key] call this phone under [policy]? */
    fun mayCall(key: String, policy: CallPolicy) = when (policy) {
        CallPolicy.EVERYONE -> true
        CallPolicy.FAVORITES -> favorite(key)
        CallPolicy.NOBODY -> false
    }

    fun toJson(): String = JSONObject().apply {
        map.forEach { (k, c) -> put(k, JSONObject().put("a", c.alias).put("f", c.favorite)) }
    }.toString()

    companion object {
        const val MAX = 200

        fun key(device: String, name: String) = if (device.isNotEmpty()) "id:$device" else "name:$name"

        fun fromJson(json: String?): Contacts = runCatching {
            val o = JSONObject(json ?: return Contacts())
            Contacts(o.keys().asSequence().take(MAX).associateWith { k ->
                o.getJSONObject(k).let { Contact(Packet.name(it.optString("a"), ""), it.optBoolean("f")) }
            })
        }.getOrDefault(Contacts())
    }
}
