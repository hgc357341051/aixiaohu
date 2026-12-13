package com.aixiaohuadb.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import javax.crypto.KeyGenerator

class SecretBoxTest {
    private fun box(): SecretBox {
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        return SecretBox.withKey(key)
    }

    @Test
    fun `roundtrip encrypt decrypt`() {
        val box = box()
        val cipher = box.encrypt("dav-secret-密码")
        assertTrue(box.isEncrypted(cipher))
        assertEquals("dav-secret-密码", box.decrypt(cipher))
    }

    @Test
    fun `empty stays empty`() {
        val box = box()
        assertEquals("", box.encrypt(""))
        assertEquals("", box.decrypt(""))
        assertFalse(box.isEncrypted(""))
    }

    @Test
    fun `legacy plaintext passthrough for migration`() {
        val box = box()
        assertFalse(box.isEncrypted("plain-legacy"))
        assertEquals("plain-legacy", box.decrypt("plain-legacy"))
    }

    @Test
    fun `ciphertext differs from plaintext and is not deterministic across boxes with same key still unique iv`() {
        val box = box()
        val a = box.encrypt("same")
        val b = box.encrypt("same")
        assertTrue(a.startsWith(SecretBox.PREFIX))
        assertTrue(b.startsWith(SecretBox.PREFIX))
        // GCM 随机 IV → 同明文两次密文不同
        assertTrue(a != b)
        assertEquals("same", box.decrypt(a))
        assertEquals("same", box.decrypt(b))
    }
}
