package com.penguin.ptt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Covers the member table: ordering by last talker, timeouts, talking state and removal.
 * Run: ./gradlew testDebugUnitTest --tests "*MembersTest"
 */
class MembersTest {

    // region cases
    @Test
    fun lastTalkerComesFirstThenByName() {
        val members = Members()
        members.seen(1, "Bob", 0)
        members.seen(2, "Al", 0)
        members.seen(3, "Cy", 0)
        members.heard(3, 100)
        members.heard(1, 200)
        assertEquals(listOf("Bob", "Cy", "Al"), members.list(300).map { it.name })
    }

    @Test
    fun silentMembersTimeOut() {
        val members = Members()
        members.seen(1, "Bob", 0)
        members.seen(2, "Al", 5000)
        members.timeoutMs = 6000L
        assertEquals(listOf("Al"), members.list(members.timeoutMs + 1).map { it.name })
    }

    @Test
    fun talkingStopsAfterTalkWindow() {
        val members = Members()
        members.heard(1, 1000)
        val member = members.list(1000).first()
        assertTrue(member.isTalking(1000 + Members.TALK_MS - 1))
        assertFalse(member.isTalking(1000 + Members.TALK_MS))
    }

    @Test
    fun helloKeepsTalkTimeAndUnknownTalkerGetsName() {
        val members = Members()
        members.heard(5, 100)
        assertEquals("Member 5", members.list(100).first().name)
        members.seen(5, "Eve", 200)
        val member = members.list(200).first()
        assertEquals("Eve", member.name)
        assertEquals(100L, member.lastTalk)
    }

    @Test
    fun removeAndClearForgetMembers() {
        val members = Members()
        members.seen(1, "Bob", 0)
        members.seen(2, "Al", 0)
        members.remove(1)
        assertEquals(1, members.list(0).size)
        members.clear()
        assertTrue(members.list(0).isEmpty())
    }

    @Test
    fun graceLetsStaleMembersAnswer() {
        val members = Members()
        members.seen(1, "Bob", 0)
        members.timeoutMs = 6000L
        members.grace(100000, 2000)
        assertEquals(1, members.list(101000).size)
        assertTrue(members.list(102001).isEmpty())
    }

    @Test
    fun talkerIsTheLatestOtherVoice() {
        val members = Members()
        members.seen(1, "Me", 0)
        members.seen(2, "Al", 0)
        members.heard(1, 1000)
        assertEquals(null, members.talker(1000, 1))
        members.heard(2, 1000)
        assertEquals("Al", members.talker(1100, 1))
        assertEquals(null, members.talker(1000 + Members.TALK_MS, 1))
    }
    // endregion cases
}
