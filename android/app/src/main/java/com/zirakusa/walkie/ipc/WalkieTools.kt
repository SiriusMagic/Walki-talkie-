package com.zirakusa.walkie.ipc

import com.zirakusa.walkie.net.CallPolicy
import com.zirakusa.walkie.net.Channels
import com.zirakusa.walkie.net.Packet
import org.json.JSONArray
import org.json.JSONObject

/** The tools, their strict schemas and the argument check every call goes through first. */
object WalkieTools {
    val names = listOf("walkie_status", "walkie_messages", "walkie_send", "walkie_channel", "walkie_call", "walkie_hangup",
        "walkie_contact", "walkie_calls_from", "walkie_link", "walkie_history", "walkie_forget")

    private val nameArg get() = JSONObject().put("type", "string").put("minLength", 1).put("maxLength", 24)
        .put("description", "The person's name as walkie_status shows it (alias or announced name).")

    fun list(): JSONArray = JSONArray()
        .put(tool("walkie_status", "Radio on/off, channel, this phone's name, voice codec, who cleans the voice of calls, who may call, who is connected " +
            "(alias, favourite, approximate reach, can be called) and the call in progress. needs: bluetooth or location is off and nobody can be found until the person turns it on.", true, JSONObject(), emptyList()))
        .put(tool("walkie_messages", "The recent chat of the channel, oldest first: texts; live voice turns, voice notes and " +
            "calls with their length only (the audio is never given out); images with their size only.", true,
            JSONObject().put("limit", JSONObject().put("type", "integer").put("minimum", 1).put("maximum", MAX_LIMIT)
                .put("description", "How many lines, default 20.")), emptyList()))
        .put(tool("walkie_send", "Sends a text message to everyone connected on the current channel.", false,
            JSONObject().put("text", JSONObject().put("type", "string").put("minLength", 1).put("maxLength", Packet.MAX_TEXT)),
            listOf("text")))
        .put(tool("walkie_channel", "Moves the radio to another channel; only phones on the same channel talk.", false,
            JSONObject().put("channel", JSONObject().put("type", "integer").put("minimum", Channels.FIRST).put("maximum", Channels.LAST)),
            listOf("channel")))
        .put(tool("walkie_call", "Asks the person, on the phone, to confirm a one-to-one voice call to someone connected. " +
            "Nothing is dialled and no microphone opens until they tap Call on the phone.", false,
            JSONObject().put("name", nameArg), listOf("name")))
        .put(tool("walkie_hangup", "Ends the call in progress, cancels the outgoing invitation or declines the incoming call.",
            false, JSONObject(), emptyList()))
        .put(tool("walkie_contact", "Sets or clears (empty string) the alias of a connected person, only seen on this phone, " +
            "and/or marks them as favourite (only phones that proved their identity key; while only favourites may call, " +
            "adding one is confirmed by the person on the phone).", false,
            JSONObject().put("name", nameArg)
                .put("alias", JSONObject().put("type", "string").put("maxLength", 24).put("description", "New alias; \"\" clears it."))
                .put("favorite", JSONObject().put("type", "boolean")), listOf("name")))
        .put(tool("walkie_calls_from", "Who may call this phone: everyone, favorites only, or nobody. Tightening applies at " +
            "once; letting more people call is confirmed by the person on the phone.", false,
            JSONObject().put("who", JSONObject().put("type", "string").put("enum", JSONArray(CallPolicy.entries.map { it.code }))),
            listOf("who")))
        .put(tool("walkie_link", "Approximate reach (near / medium / far) to each connected phone, estimated from the link " +
            "quality (ping round trip and lost pings), not from location or signal strength; also the transport.", true,
            JSONObject(), emptyList()))
        .put(tool("walkie_history", "The saved conversations (encrypted, only on this phone): channel, number of lines, last " +
            "one, and how many days lines are kept.", true, JSONObject(), emptyList()))
        .put(tool("walkie_forget", "Asks the person, on the phone, to confirm deleting the saved history of one channel or " +
            "all of it. Nothing is deleted until they confirm on the phone.", false,
            JSONObject().put("channel", JSONObject().put("type", "integer").put("minimum", Channels.FIRST).put("maximum", Channels.LAST)
                .put("description", "Leave out to delete every conversation.")), emptyList(), destructive = true))

    /** Throws [ToolError] BAD_ARGUMENTS for unknown, missing or out-of-range arguments. */
    fun check(name: String, args: JSONObject) {
        val allowed = when (name) {
            "walkie_messages" -> setOf("limit"); "walkie_send" -> setOf("text"); "walkie_channel" -> setOf("channel")
            "walkie_call" -> setOf("name"); "walkie_contact" -> setOf("name", "alias", "favorite")
            "walkie_calls_from" -> setOf("who"); "walkie_forget" -> setOf("channel")
            else -> emptySet()
        }
        args.keys().asSequence().firstOrNull { it !in allowed }?.let { bad("Unknown argument '$it'.") }
        when (name) {
            "walkie_messages" -> if (args.has("limit")) int(args, "limit", 1, MAX_LIMIT)
            "walkie_send" -> {
                val t = args.opt("text") as? String ?: bad("'text' (string) is required.")
                if (Packet.clean(t).isEmpty() || t.length > Packet.MAX_TEXT) bad("'text' must have 1 to ${Packet.MAX_TEXT} characters.")
            }
            "walkie_channel" -> if (args.has("channel")) int(args, "channel", Channels.FIRST, Channels.LAST) else bad("'channel' is required.")
            "walkie_call" -> person(args)
            "walkie_contact" -> {
                person(args)
                if (!args.has("alias") && !args.has("favorite")) bad("Give 'alias' and/or 'favorite'.")
                if (args.has("alias")) {
                    val a = args.opt("alias") as? String ?: bad("'alias' must be a string.")
                    if (a.length > 24 || (a.isNotBlank() && Packet.name(a, "").isEmpty())) bad("'alias' must be up to 24 letters, digits or spaces.")
                }
                if (args.has("favorite") && args.opt("favorite") !is Boolean) bad("'favorite' must be true or false.")
            }
            "walkie_calls_from" -> if (CallPolicy.of(args.opt("who") as? String) == null)
                bad("'who' must be one of ${CallPolicy.entries.joinToString { it.code }}.")
            "walkie_forget" -> if (args.has("channel")) int(args, "channel", Channels.FIRST, Channels.LAST)
        }
    }

    private fun person(args: JSONObject) {
        val n = args.opt("name") as? String ?: bad("'name' (string) is required.")
        if (n.isBlank() || n.length > 24) bad("'name' must have 1 to 24 characters.")
    }

    private fun int(args: JSONObject, key: String, min: Int, max: Int) {
        val v = args.opt(key)
        if (v !is Int || v !in min..max) bad("'$key' must be an integer from $min to $max.")
    }

    private fun bad(message: String): Nothing = throw ToolError("BAD_ARGUMENTS", message)

    private fun tool(name: String, description: String, readOnly: Boolean, properties: JSONObject, required: List<String>,
        destructive: Boolean = false) =
        JSONObject().put("name", name).put("description", description)
            .put("inputSchema", JSONObject().put("type", "object").put("properties", properties)
                .put("required", JSONArray(required)).put("additionalProperties", false))
            .put("annotations", JSONObject().put("readOnlyHint", readOnly).put("destructiveHint", destructive))

    const val MAX_LIMIT = 50
}
