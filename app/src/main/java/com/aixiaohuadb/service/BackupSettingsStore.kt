package com.aixiaohuadb.service

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.first

private val Context.backupSettingsDataStore: DataStore<Preferences> by preferencesDataStore(name = "backup_settings")

/** WebDAV 连接配置；密码只保存在应用私有 DataStore，不进入诊断日志。 */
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

    suspend fun load(context: Context): WebDavConfig {
        val prefs = context.applicationContext.backupSettingsDataStore.data.first()
        return WebDavConfig(
            url = prefs[KEY_URL].orEmpty(),
            username = prefs[KEY_USERNAME].orEmpty(),
            password = prefs[KEY_PASSWORD].orEmpty(),
            remoteName = prefs[KEY_REMOTE_NAME]?.takeIf { it.isNotBlank() } ?: "latest.json",
        )
    }

    suspend fun save(context: Context, config: WebDavConfig) {
        context.applicationContext.backupSettingsDataStore.edit { prefs ->
            prefs[KEY_URL] = config.url.trim()
            prefs[KEY_USERNAME] = config.username.trim()
            prefs[KEY_PASSWORD] = config.password
            prefs[KEY_REMOTE_NAME] = config.remoteName.trim().ifBlank { "latest.json" }
        }
    }
}
