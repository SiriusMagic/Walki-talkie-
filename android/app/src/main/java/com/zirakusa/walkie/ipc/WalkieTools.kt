package com.zirakusa.walkie.ipc

import com.zirakusa.walkie.net.Channels
import com.zirakusa.walkie.net.Packet
import org.json.JSONArray
import org.json.JSONObject

/** The four tools, their strict schemas and the argument check every call goes through first. */
object WalkieTools {
    val names = listOf("walkie_status", "walkie_messages", "walkie_send", "walkie_channel")

    fun list(): JSONArray = JSONArray()
        .put(tool("walkie_status", "Radio on/off, channel, this phone's name and who is connected.", true, JSONObject(), emptyList()))
        .put(tool("walkie_messages", "The recent chat of the channel, oldest first (text, or the length of a voice turn).", true,
            JSONObject().put("limit", JSONObject().put("type", "integer").put("minimum", 1).put("maximum", MAX_LIMIT)
                .put("description", "How many lines, default 20.")), emptyList()))
        .put(tool("walkie_send", "Sends a text message to everyone connected on the current channel.", false,
            JSONObject().put("text", JSONObject().put("type", "string").put("minLength", 1).put("maxLength", Packet.MAX_TEXT)),
            listOf("text")))
        .put(tool("walkie_channel", "Moves the radio to another channel; only phones on the same channel talk.", false,
            JSONObject().put("channel", JSONObject().put("type", "integer").put("minimum", Channels.FIRST).put("maximum", Channels.LAST)),
            listOf("channel")))

    /** Throws [ToolError] BAD_ARGUMENTS for unknown, missing or out-of-range arguments. */
    fun check(name: String, args: JSONObject) {
        val allowed = when (name) { "walkie_messages" -> setOf("limit"); "walkie_send" -> setOf("text"); "walkie_channel" -> setOf("channel"); else -> emptySet() }
        args.keys().asSequence().firstOrNull { it !in allowed }?.let { bad("Unknown argument '$it'.") }
        when (name) {
            "walkie_messages" -> if (args.has("limit")) int(args, "limit", 1, MAX_LIMIT)
            "walkie_send" -> {
                val t = args.opt("text") as? String ?: bad("'text' (string) is required.")
                if (Packet.clean(t).isEmpty() || t.length > Packet.MAX_TEXT) bad("'text' must have 1 to ${Packet.MAX_TEXT} characters.")
            }
            "walkie_channel" -> if (args.has("channel")) int(args, "channel", Channels.FIRST, Channels.LAST) else bad("'channel' is required.")
        }
    }

    private fun int(args: JSONObject, key: String, min: Int, max: Int) {
        val v = args.opt(key)
        if (v !is Int || v !in min..max) bad("'$key' must be an integer from $min to $max.")
    }

    private fun bad(message: String): Nothing = throw ToolError("BAD_ARGUMENTS", message)

    private fun tool(name: String, description: String, readOnly: Boolean, properties: JSONObject, required: List<String>) =
        JSONObject().put("name", name).put("description", description)
            .put("inputSchema", JSONObject().put("type", "object").put("properties", properties)
                .put("required", JSONArray(required)).put("additionalProperties", false))
            .put("annotations", JSONObject().put("readOnlyHint", readOnly).put("destructiveHint", false))

    const val MAX_LIMIT = 50
}
