package com.penguin.ptt

import android.util.Log
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.GeneralSecurityException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Address exchange through the free public ntfy.sh service; no voice passes through it.
 * Phones of one internet channel post short announcements to a topic hashed from the channel name,
 * encrypted with AES-GCM under a key also derived from the name, so ntfy.sh cannot read them.
 */
class Rendezvous(channelName: String, private val onMessage: (String) -> Unit) {

    companion object {
        private const val BASE = "https://ntfy.sh/"
        private const val TAG = "PttRendezvous"

        /** Topic for a channel name; the name itself never leaves the phone. */
        fun topic(channelName: String): String {
            return "ptt" + digest("pttapp:", channelName).take(12).joinToString("") { "%02x".format(it) }
        }

        /** Encrypts text for the channel as base64 of IV and AES-GCM cipher text. */
        fun seal(channelName: String, text: String): String {
            val iv = ByteArray(12)
            SecureRandom().nextBytes(iv)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key(channelName), GCMParameterSpec(128, iv))
            return Base64.getEncoder().encodeToString(iv + cipher.doFinal(text.toByteArray(Charsets.UTF_8)))
        }

        /** Decrypts a sealed message; null when it is not from this channel or was changed. */
        fun open(channelName: String, sealed: String): String? {
            return try {
                val data = Base64.getDecoder().decode(sealed)
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.DECRYPT_MODE, key(channelName), GCMParameterSpec(128, data, 0, 12))
                String(cipher.doFinal(data, 12, data.size - 12), Charsets.UTF_8)
            } catch (e: GeneralSecurityException) {
                null
            } catch (e: IllegalArgumentException) {
                null
            }
        }

        private fun key(channelName: String): SecretKeySpec {
            return SecretKeySpec(digest("pttapp-key:", channelName), "AES")
        }

        private fun digest(prefix: String, channelName: String): ByteArray {
            return MessageDigest.getInstance("SHA-256").digest((prefix + channelName.trim().lowercase()).toByteArray())
        }
    }

    private val name = channelName
    private val topic = topic(channelName)
    @Volatile private var running = true
    @Volatile private var connection: HttpURLConnection? = null

    init {
        Thread({ listenLoop() }, "ptt-rendezvous").start()
    }

    // region api
    /** Posts one announcement in the background. */
    fun publish(text: String) {
        Thread({ post(seal(name, text)) }, "ptt-publish").start()
    }

    /** Stops listening. */
    fun close() {
        running = false
        connection?.disconnect()
    }
    // endregion api

    // region network
    private fun post(text: String) {
        try {
            val post = URL(BASE + topic).openConnection() as HttpURLConnection
            post.requestMethod = "POST"
            post.doOutput = true
            post.setRequestProperty("Cache", "no")
            post.outputStream.use { it.write(text.toByteArray(Charsets.UTF_8)) }
            post.responseCode
            post.disconnect()
        } catch (e: IOException) {
            Log.e(TAG, "publish: " + e.message)
        }
    }

    private fun listenLoop() {
        while (running) {
            try {
                val get = URL(BASE + topic + "/json").openConnection() as HttpURLConnection
                get.readTimeout = 120000
                connection = get
                get.inputStream.bufferedReader().forEachLine { onLine(it) }
            } catch (e: IOException) {
                if (running) Log.e(TAG, "listen: " + e.message)
            }
            if (running) Thread.sleep(5000)
        }
    }

    private fun onLine(line: String) {
        try {
            val event = JSONObject(line)
            val text = if (event.optString("event") == "message") open(name, event.optString("message")) else null
            if (text != null) {
                onMessage(text)
            }
        } catch (e: JSONException) {
            Log.e(TAG, "bad line")
        }
    }
    // endregion network
}
