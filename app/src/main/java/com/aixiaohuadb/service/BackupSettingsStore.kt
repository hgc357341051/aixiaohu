package com.aixiaohuadb.service

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.aixiaohuadb.security.SecretBox
import kotlinx.coroutines.flow.first

private val Context.backupSettingsDataStore: DataStore<Preferences> by preferencesDataStore(name = "backup_settings")

/** WebDAV 连接配置；密码以 AES-GCM 密文写入 DataStore，明文不落盘。 */
data class WebDavConfig(
    val url: String = "",
    val username: String = "",
    val password: String = "",
    val remoteName: String = "latest.json",
)

object BackupSettingsStore {
    private val KEY_URL = stringPreferencesKey("webdav_url")
    private val KEY_USERNAME = stringPreferencesKey("webdav_username")
    private val KEY_PASSWORD = stringPreferencesKey("webdav_password")
    private val KEY_REMOTE_NAME = stringPreferencesKey("webdav_remote_name")

    suspend fun load(context: Context, secretBox: SecretBox = SecretBox.forApp(context)): WebDavConfig {
        val app = context.applicationContext
        val prefs = app.backupSettingsDataStore.data.first()
        val storedPassword = prefs[KEY_PASSWORD].orEmpty()
        val plainPassword = runCatching { secretBox.decrypt(storedPassword) }.getOrDefault("")
        // 明文遗留：读到后立刻改写成密文，避免继续以明文驻留。
        if (storedPassword.isNotEmpty() && !secretBox.isEncrypted(storedPassword) && plainPassword.isNotEmpty()) {
            app.backupSettingsDataStore.edit { it[KEY_PASSWORD] = secretBox.encrypt(plainPassword) }
        }
        return WebDavConfig(
            url = prefs[KEY_URL].orEmpty(),
            username = prefs[KEY_USERNAME].orEmpty(),
            password = plainPassword,
            remoteName = prefs[KEY_REMOTE_NAME]?.takeIf { it.isNotBlank() } ?: "latest.json",
        )
    }

    suspend fun save(context: Context, config: WebDavConfig, secretBox: SecretBox = SecretBox.forApp(context)) {
        val encryptedPassword = if (config.password.isEmpty()) "" else secretBox.encrypt(config.password)
        context.applicationContext.backupSettingsDataStore.edit { prefs ->
            prefs[KEY_URL] = config.url.trim()
            prefs[KEY_USERNAME] = config.username.trim()
            prefs[KEY_PASSWORD] = encryptedPassword
            prefs[KEY_REMOTE_NAME] = config.remoteName.trim().ifBlank { "latest.json" }
        }
    }
}
