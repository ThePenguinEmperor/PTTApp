package com.penguin.ptt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Covers the rendezvous topic (stable, hides the name) and sealing of announcements.
 * Run: ./gradlew testDebugUnitTest --tests "*RendezvousTest"
 */
class RendezvousTest {

    // region cases
    @Test
    fun sameNameGivesSameTopic() {
        assertEquals(Rendezvous.topic("Family"), Rendezvous.topic("  family "))
    }

    @Test
    fun differentNamesGiveDifferentTopics() {
        assertNotEquals(Rendezvous.topic("family"), Rendezvous.topic("friends"))
    }

    @Test
    fun topicHidesTheName() {
        val topic = Rendezvous.topic("family")
        assertEquals(27, topic.length)
        assertTrue(topic.startsWith("ptt") && !topic.contains("family"))
    }
    @Test
    fun sealedTextOpensOnlyWithTheSameName() {
        val sealed = Rendezvous.seal("family", "1|1.2.3.4 5|Bob")
        assertTrue(!sealed.contains("Bob"))
        assertEquals("1|1.2.3.4 5|Bob", Rendezvous.open(" Family", sealed))
        assertNull(Rendezvous.open("friends", sealed))
        assertNull(Rendezvous.open("family", "not base64!"))
    }
    // endregion cases
}
