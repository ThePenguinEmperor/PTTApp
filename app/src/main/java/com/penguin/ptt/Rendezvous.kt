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
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Address exchange through the free public ntfy.sh service; no voice passes through it.
 * Phones of one private channel post short announcements to a topic hashed from the channel key,
 * encrypted with AES-GCM under a key also derived from it, so ntfy.sh cannot read them.
 */
class Rendezvous(channelName: String, private val onMessage: (String) -> Unit) {

    companion object {
        private const val BASE = "https://ntfy.sh/"
        private const val TAG = "PttRendezvous"
        private const val RETRY_MS = 5000L
        private const val RETRY_MAX_MS = 300000L
        private const val POST_TRIES = 3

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
    private val retry = Semaphore(0)
    private var retryMs = RETRY_MS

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
        reconnect()
    }

    /** Drops the stream and connects again at once, for use after a network change. */
    fun reconnect() {
        Thread({
            connection?.disconnect()
            retry.release()
        }, "ptt-reconnect").start()
    }
    // endregion api

    // region network
    private fun post(text: String) {
        for (attempt in 1..POST_TRIES) {
            if (tryPost(text) || !running) {
                return
            }
            Thread.sleep(RETRY_MS * attempt)
        }
    }

    private fun tryPost(text: String): Boolean {
        try {
            val post = URL(BASE + topic).openConnection() as HttpURLConnection
            post.connectTimeout = 15000
            post.readTimeout = 15000
            post.requestMethod = "POST"
            post.doOutput = true
            post.setRequestProperty("Cache", "no")
            post.outputStream.use { it.write(text.toByteArray(Charsets.UTF_8)) }
            val sent = post.responseCode == HttpURLConnection.HTTP_OK
            post.disconnect()
            return sent
        } catch (e: IOException) {
            Log.e(TAG, "publish: " + e.message)
            return false
        }
    }

    private fun listenLoop() {
        while (running) {
            try {
                val get = URL(BASE + topic + "/json").openConnection() as HttpURLConnection
                get.connectTimeout = 15000
                get.readTimeout = 120000
                connection = get
                get.inputStream.bufferedReader().forEachLine { onLine(it) }
            } catch (e: IOException) {
                if (running) Log.e(TAG, "listen: " + e.message)
            }
            if (running) {
                val asked = retry.tryAcquire(retryMs, TimeUnit.MILLISECONDS)
                retryMs = if (asked) RETRY_MS else minOf(retryMs * 2, RETRY_MAX_MS)
                retry.drainPermits()
            }
        }
    }

    private fun onLine(line: String) {
        try {
            val event = JSONObject(line)
            retryMs = RETRY_MS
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
