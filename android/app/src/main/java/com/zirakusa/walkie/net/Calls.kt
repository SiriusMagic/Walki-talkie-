package com.zirakusa.walkie.net

/** Where the one-to-one call is. */
enum class CallPhase(val code: String) { IDLE("idle"), OUTGOING("calling"), INCOMING("ringing"), ACTIVE("in_call") }

/** [peer]: Nearby endpoint id; [name]: who, as shown; [since]: when this phase began; [outgoing]: this phone called. */
data class CallState(val phase: CallPhase = CallPhase.IDLE, val peer: String = "", val name: String = "",
    val id: String = "", val since: Long = 0, val outgoing: Boolean = false)

/** How a call ended, stored as the text of its chat line. */
enum class CallEnd(val code: String) {
    DONE("done"), MISSED("missed"), DECLINED("declined"), NO_ANSWER("no_answer"), BUSY("busy"),
    REFUSED("refused"), BLOCKED("blocked"), LOST("lost"), CANCELLED("cancelled");
    companion object { fun of(code: String) = entries.firstOrNull { it.code == code } }
}

/** A call that ended: who, how, how long, and whether this phone was the caller. */
data class Ended(val peer: String, val name: String, val end: CallEnd, val seconds: Int, val outgoing: Boolean)

/** What the radio must do after a step: the control messages to send and, if the call ended, how. */
data class Step(val send: List<Pair<String, CallMsg>> = emptyList(), val ended: Ended? = null)

/**
 * The one-to-one call: invite, the other accepts or declines, [RING_MS] to answer (then «sin respuesta»), the caller
 * may cancel, either side hangs up, and a busy phone or one whose «quién puede llamarme» refuses says so. Only one call
 * at a time. Pure: the radio sends [Step.send] and the tests drive it.
 */
class CallBook(private val newId: () -> String) {
    var state = CallState(); private set

    /** Starts calling [peer]; null when a call is already going on. */
    fun dial(peer: String, name: String, now: Long): Step? {
        if (state.phase != CallPhase.IDLE) return null
        state = CallState(CallPhase.OUTGOING, peer, name, newId(), now, outgoing = true)
        return Step(listOf(peer to CallMsg(CallOp.INVITE, state.id)))
    }

    /** A control message from [peer]. [allowed]: «quién puede llamarme» lets this peer call. */
    fun received(peer: String, name: String, msg: CallMsg, allowed: Boolean, now: Long): Step {
        val same = state.peer == peer && state.id == msg.id
        return when (msg.op) {
            CallOp.INVITE -> when {
                !allowed -> Step(listOf(peer to CallMsg(CallOp.DECLINE, msg.id, WHY_DENIED)),
                    Ended(peer, name, CallEnd.BLOCKED, 0, outgoing = false))
                state.phase != CallPhase.IDLE -> Step(listOf(peer to CallMsg(CallOp.DECLINE, msg.id, WHY_BUSY)),
                    Ended(peer, name, CallEnd.MISSED, 0, outgoing = false))
                else -> { state = CallState(CallPhase.INCOMING, peer, name, msg.id, now); Step() }
            }
            CallOp.ACCEPT -> if (same && state.phase == CallPhase.OUTGOING) {
                state = state.copy(phase = CallPhase.ACTIVE, since = now); Step()
            } else Step(listOf(peer to CallMsg(CallOp.HANGUP, msg.id))) // stale: tell them it is over
            CallOp.DECLINE -> if (same && state.phase == CallPhase.OUTGOING) end(when (msg.why) {
                WHY_BUSY -> CallEnd.BUSY; WHY_DENIED -> CallEnd.REFUSED; else -> CallEnd.DECLINED }, now) else Step()
            CallOp.CANCEL -> if (same && state.phase == CallPhase.INCOMING) end(CallEnd.MISSED, now) else Step()
            CallOp.HANGUP -> if (same && state.phase != CallPhase.IDLE)
                end(if (state.phase == CallPhase.ACTIVE) CallEnd.DONE else CallEnd.MISSED, now) else Step()
            else -> Step()
        }
    }

    /** The person accepted the incoming call. */
    fun accept(now: Long): Step {
        if (state.phase != CallPhase.INCOMING) return Step()
        state = state.copy(phase = CallPhase.ACTIVE, since = now)
        return Step(listOf(state.peer to CallMsg(CallOp.ACCEPT, state.id)))
    }

    /** Hang up, cancel the invitation or decline the incoming call, whichever applies. */
    fun hangup(now: Long): Step {
        val s = state
        return when (s.phase) {
            CallPhase.IDLE -> Step()
            CallPhase.OUTGOING -> end(CallEnd.CANCELLED, now, CallMsg(CallOp.CANCEL, s.id))
            CallPhase.INCOMING -> end(CallEnd.DECLINED, now, CallMsg(CallOp.DECLINE, s.id, WHY_DECLINED))
            CallPhase.ACTIVE -> end(CallEnd.DONE, now, CallMsg(CallOp.HANGUP, s.id))
        }
    }

    /** Timeouts: nobody answered within [RING_MS]. */
    fun tick(now: Long): Step {
        if (now - state.since < RING_MS) return Step()
        return when (state.phase) {
            CallPhase.OUTGOING -> end(CallEnd.NO_ANSWER, now, CallMsg(CallOp.CANCEL, state.id))
            CallPhase.INCOMING -> end(CallEnd.MISSED, now)
            else -> Step()
        }
    }

    /** [peer] disconnected. */
    fun lost(peer: String, now: Long): Step =
        if (state.phase == CallPhase.IDLE || state.peer != peer) Step()
        else end(if (state.phase == CallPhase.INCOMING) CallEnd.MISSED else CallEnd.LOST, now)

    /** Seconds of the active call, for the timer. */
    fun seconds(now: Long) = if (state.phase == CallPhase.ACTIVE) ((now - state.since) / 1000).toInt() else 0

    private fun end(how: CallEnd, now: Long, tell: CallMsg? = null): Step {
        val s = state
        state = CallState()
        val seconds = if (s.phase == CallPhase.ACTIVE) ((now - s.since + 500) / 1000).toInt() else 0
        return Step(listOfNotNull(tell?.let { s.peer to it }), Ended(s.peer, s.name, how, seconds, s.outgoing))
    }

    companion object {
        const val RING_MS = 60_000L
        const val WHY_BUSY = "busy"
        const val WHY_DENIED = "denied"
        const val WHY_DECLINED = "declined"
    }
}
