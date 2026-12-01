package com.aixiaohuadb.recognition

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

private val Context.scriptAliasDataStore: DataStore<Preferences> by preferencesDataStore(name = "script_aliases")

/**
 * 红脚本语音别名的唯一持久化数据源。
 * 写入即触发 DataStore 落盘；Grammar 与映射表都从 aliases 读取 READY 别名。
 */
class ScriptAliasStore(context: Context) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val key = stringPreferencesKey("aliases_v1")

    /** DataStore 首次读取完成（成功或失败都置 true），冷启动重派生必须等待。 */
    private val _initialized = MutableStateFlow(false)
    val initialized: StateFlow<Boolean> = _initialized.asStateFlow()

    /** DataStore 读取失败：此时快照为空不能当作「真的没有别名」，冷启动重派生需跳过。 */
    private val _restoreFailed = MutableStateFlow(false)
    val restoreFailed: StateFlow<Boolean> = _restoreFailed.asStateFlow()

    val aliases: StateFlow<List<ScriptAlias>> =
        appContext.scriptAliasDataStore.data
            .map { prefs -> prefs[key]?.let(ScriptAliasCodec::decode).orEmpty() }
            .catch {
                _restoreFailed.value = true
                emit(emptyList())
            }
            .onEach { _initialized.value = true }
            .stateIn(scope, SharingStarted.Eagerly, emptyList())

    val readyAliases: StateFlow<List<ScriptAlias>> =
        aliases.map { list -> list.filter { it.isReady } }
            .stateIn(scope, SharingStarted.Eagerly, emptyList())

    suspend fun replaceAll(list: List<ScriptAlias>) {
        appContext.scriptAliasDataStore.edit { it[key] = ScriptAliasCodec.encode(list) }
    }

    suspend fun upsert(alias: ScriptAlias) {
        appContext.scriptAliasDataStore.edit { prefs ->
            val current = prefs[key]?.let(ScriptAliasCodec::decode).orEmpty().toMutableList()
            val index = current.indexOfFirst { it.macroId == alias.macroId }
            if (index >= 0) current[index] = alias else current += alias
            prefs[key] = ScriptAliasCodec.encode(current)
        }
    }

    suspend fun remove(macroId: Long) {
        appContext.scriptAliasDataStore.edit { prefs ->
            prefs[key] = ScriptAliasCodec.encode(
                prefs[key]?.let(ScriptAliasCodec::decode).orEmpty().filterNot { it.macroId == macroId },
            )
        }
    }

    suspend fun clear() {
        appContext.scriptAliasDataStore.edit { it.remove(key) }
    }

    /** 同步读取内存快照，供帧热路径构建 Grammar 使用。 */
    fun snapshot(): List<ScriptAlias> = aliases.value

    fun enqueueAsync(list: List<ScriptAlias>) {
        scope.launch { replaceAll(list) }
    }
}
