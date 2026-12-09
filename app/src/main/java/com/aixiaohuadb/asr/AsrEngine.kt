package com.aixiaohuadb.asr

import kotlinx.coroutines.flow.SharedFlow

data class AsrFinal(
    val text: String,
    val confidence: Float,
)

interface AsrEngine {
    val name: String
    val isReady: Boolean
    suspend fun load(): Result<Unit>
    fun unload()
    fun updatePhrases(phrases: List<String>)
    fun startUtterance()
    fun acceptPcm(frame: ShortArray)
    fun stopUtterance()
    val finals: SharedFlow<AsrFinal>
}