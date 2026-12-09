package com.aixiaohuadb.macro

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

private val Context.macroFavoritesDataStore: DataStore<Preferences> by preferencesDataStore(name = "macro_favorites")

/**
 * HUD 收藏：最多 [MAX] 个 macroId，顺序即快捷条顺序。
 * 管理只在 App 宏库完成；游戏内只读展示。
 */
class MacroFavoritesStore(context: Context) {
    private val app = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val key = stringPreferencesKey("favorite_ids_v1")

    val ids: StateFlow<List<Long>> =
        app.macroFavoritesDataStore.data
            .map { prefs -> decode(prefs[key].orEmpty()) }
            .stateIn(scope, SharingStarted.Eagerly, emptyList())

    fun isFavorite(macroId: Long): Boolean = ids.value.contains(macroId)

    fun toggle(macroId: Long) {
        scope.launch {
            app.macroFavoritesDataStore.edit { prefs ->
                val cur = decode(prefs[key].orEmpty()).toMutableList()
                if (macroId in cur) {
                    cur.remove(macroId)
                } else {
                    if (cur.size >= MAX) cur.removeAt(0)
                    cur += macroId
                }
                prefs[key] = encode(cur)
            }
        }
    }

    fun setAll(macroIds: List<Long>) {
        scope.launch {
            app.macroFavoritesDataStore.edit { prefs ->
                prefs[key] = encode(macroIds.distinct().take(MAX))
            }
        }
    }

    fun remove(macroId: Long) {
        scope.launch {
            app.macroFavoritesDataStore.edit { prefs ->
                prefs[key] = encode(decode(prefs[key].orEmpty()).filterNot { it == macroId })
            }
        }
    }

    companion object {
        const val MAX = 4

        fun decode(raw: String): List<Long> =
            raw.split(',').mapNotNull { it.trim().toLongOrNull() }.distinct()

        fun encode(ids: List<Long>): String = ids.joinToString(",")
    }
}
