package com.inkfirst.app.data

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.util.Base64
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/**
 * The format the API key is stored in. On the device the key comes from the
 * Android Keystore; here it is a software key, and the format is the same.
 */
class SecretBoxTest {

    private fun newKey(): SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    private val box = SecretBox(newKey())

    @Test
    fun `a value comes back as it went in`() {
        val sealed = box.seal("gemini_api_key", "AIzaSy-example-ключ")
        assertEquals("AIzaSy-example-ключ", box.open("gemini_api_key", sealed))
    }

    @Test
    fun `the stored form does not contain the value`() {
        val sealed = box.seal("gemini_api_key", "AIzaSyPLAINTEXT")
        assertFalse(sealed.contains("AIzaSyPLAINTEXT"))
        assertFalse(String(Base64.getDecoder().decode(sealed.removePrefix("v1:"))).contains("PLAINTEXT"))
    }

    @Test
    fun `sealing twice gives two different texts`() {
        // A fresh IV each time; a repeated IV under GCM gives the key away.
        assertNotEquals(box.seal("k", "same"), box.seal("k", "same"))
    }

    @Test
    fun `a value moved under another name does not open`() {
        val sealed = box.seal("gemini_api_key", "secret")
        assertNull(box.open("gemini_model", sealed))
    }

    @Test
    fun `a value sealed under a lost key reads as gone`() {
        // What the reader sees after the Keystore entry is wiped: no key,
        // not a crash.
        val sealed = SecretBox(newKey()).seal("k", "secret")
        assertNull(box.open("k", sealed))
    }

    @Test
    fun `a tampered or malformed value reads as gone`() {
        val sealed = box.seal("k", "secret")
        val bytes = Base64.getDecoder().decode(sealed.removePrefix("v1:"))
        bytes[bytes.size - 1] = (bytes[bytes.size - 1].toInt() xor 1).toByte()
        assertNull(box.open("k", "v1:" + Base64.getEncoder().encodeToString(bytes)))

        assertNull(box.open("k", "secret"))
        assertNull(box.open("k", "v1:not base64 !!"))
        assertNull(box.open("k", "v1:"))
    }
}
