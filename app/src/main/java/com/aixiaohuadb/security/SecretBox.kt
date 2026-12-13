package com.aixiaohuadb.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * AES-GCM 机密盒：密钥驻留 AndroidKeyStore，密文可安全写入 DataStore。
 * 信封格式：`v1:` + Base64(IV ‖ ciphertext+tag)
 */
class SecretBox(
    private val keyAlias: String = DEFAULT_ALIAS,
    private val keyProvider: () -> SecretKey = { androidKeystoreKey(keyAlias) },
) {
    fun encrypt(plain: String): String {
        if (plain.isEmpty()) return ""
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, keyProvider())
        val iv = cipher.iv
        val encrypted = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        val packed = ByteArray(iv.size + encrypted.size)
        System.arraycopy(iv, 0, packed, 0, iv.size)
        System.arraycopy(encrypted, 0, packed, iv.size, encrypted.size)
        return PREFIX + Base64.getEncoder().encodeToString(packed)
    }

    fun decrypt(stored: String): String {
        if (stored.isEmpty()) return ""
        if (!stored.startsWith(PREFIX)) {
            // 明文遗留：原样返回，由调用方负责迁移加密。
            return stored
        }
        val packed = Base64.getDecoder().decode(stored.removePrefix(PREFIX))
        require(packed.size > IV_BYTES) { "ciphertext too short" }
        val iv = packed.copyOfRange(0, IV_BYTES)
        val encrypted = packed.copyOfRange(IV_BYTES, packed.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, keyProvider(), GCMParameterSpec(TAG_BITS, iv))
        return cipher.doFinal(encrypted).toString(Charsets.UTF_8)
    }

    fun isEncrypted(stored: String): Boolean = stored.startsWith(PREFIX)

    companion object {
        const val PREFIX = "v1:"
        private const val DEFAULT_ALIAS = "aixiaohu_webdav_password"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val IV_BYTES = 12
        private const val TAG_BITS = 128

        fun forApp(context: Context): SecretBox {
            // context 预留：未来若换 MasterKey / EncryptedFile 可挂应用作用域。
            @Suppress("UNUSED_VARIABLE")
            val app = context.applicationContext
            return SecretBox()
        }

        /** JVM / 单测：注入固定密钥，不碰 AndroidKeyStore。 */
        fun withKey(secretKey: SecretKey): SecretBox = SecretBox(keyProvider = { secretKey })

        private fun androidKeystoreKey(alias: String): SecretKey {
            val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            val existing = keyStore.getKey(alias, null) as? SecretKey
            if (existing != null) return existing
            val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
            generator.init(
                KeyGenParameterSpec.Builder(
                    alias,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build(),
            )
            return generator.generateKey()
        }
    }
}
