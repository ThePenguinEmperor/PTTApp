package com.penguin.ptt

import java.security.SecureRandom

/**
 * A saved channel: a display name and a random 128 bit key as 32 hex digits.
 * The key is the channel secret; it is shared only by LAN invite and drives the rendezvous topic and encryption.
 */
data class Channel(val key: String, val name: String) {

    companion object {

        /** Makes a new channel with a fresh random key. */
        fun create(name: String): Channel {
            val bytes = ByteArray(16)
            SecureRandom().nextBytes(bytes)
            return Channel(bytes.joinToString("") { "%02x".format(it) }, name.trim().replace('|', ' '))
        }

        /** Reads "key|name"; null when the key is not 32 hex digits or the name is empty. */
        fun decode(text: String): Channel? {
            val parts = text.split('|', limit = 2)
            if (parts.size < 2 || !parts[0].matches(Regex("[0-9a-f]{32}")) || parts[1].isBlank()) {
                return null
            }
            return Channel(parts[0], parts[1])
        }
    }

    /** Writes "key|name", the stored and invite form. */
    fun encode(): String {
        return "$key|$name"
    }
}
