package com.penguin.ptt

/** One member on the channel. */
data class Member(val id: Int, val name: String, val lastSeen: Long, val lastTalk: Long) {

    /** True while audio from this member arrived in the last TALK_MS. */
    fun isTalking(now: Long): Boolean {
        return lastTalk > 0 && now - lastTalk < Members.TALK_MS
    }
}

/**
 * Live member table, kept only in memory.
 * A member drops out after timeoutMs without packets.
 */
class Members {

    companion object {
        const val TALK_MS = 400L
    }

    @Volatile var timeoutMs = 6000L
    private val table = HashMap<Int, Member>()

    // region updates
    /** Records a HELLO from a member. */
    @Synchronized
    fun seen(id: Int, name: String, now: Long) {
        val old = table[id]
        table[id] = Member(id, name, now, old?.lastTalk ?: 0L)
    }

    /** Records audio from a member; unknown members get a placeholder name. */
    @Synchronized
    fun heard(id: Int, now: Long) {
        val old = table[id]
        table[id] = Member(id, old?.name ?: "Member " + (id and 0xFFF), now, now)
    }

    /** Removes a member that said BYE. */
    @Synchronized
    fun remove(id: Int) {
        table.remove(id)
    }

    /** Gives everyone graceMs from now to answer before they time out. */
    @Synchronized
    fun grace(now: Long, graceMs: Long) {
        val seen = now - timeoutMs + graceMs
        table.keys.toList().forEach { id ->
            table[id]?.let { table[id] = it.copy(lastSeen = maxOf(it.lastSeen, seen)) }
        }
    }

    /** Forgets everyone, used when the channel changes. */
    @Synchronized
    fun clear() {
        table.clear()
    }
    // endregion updates

    /** The name of someone else talking now, or null. */
    @Synchronized
    fun talker(now: Long, myId: Int): String? {
        val latest = table.values.filter { it.id != myId && it.isTalking(now) }.maxByOrNull { it.lastTalk }
        return latest?.name
    }

    /** Drops timed out members and returns the rest, last talker first, then by name. */
    @Synchronized
    fun list(now: Long): List<Member> {
        table.values.removeAll { now - it.lastSeen > timeoutMs }
        return table.values.sortedWith(compareByDescending<Member> { it.lastTalk }.thenBy { it.name })
    }
}
