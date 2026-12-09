package com.aixiaohuadb.asr

import com.aixiaohuadb.inference.api.Delegate
import com.aixiaohuadb.inference.vosk.VoskAsrBackend
import com.aixiaohuadb.inference.vosk.VoskModelInstaller
import com.aixiaohuadb.recognition.CommandGrammar
import com.aixiaohuadb.recognition.RecognitionPhrase
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/**
 * [AsrEngine] 适配层：包装既有 [VoskAsrBackend] 与本地模型安装状态。
 */
class VoskAsrEngine(
    private val backend: VoskAsrBackend,
    private val modelInstaller: VoskModelInstaller,
    private val modelDirName: () -> String,
    private val sampleRate: () -> Int,
) : AsrEngine {
    override val name: String = "vosk"

    override val isReady: Boolean
        get() = backend.isLoaded

    private val _finals = MutableSharedFlow<AsrFinal>(extraBufferCapacity = 8)
    override val finals: SharedFlow<AsrFinal> = _finals.asSharedFlow()

    @Volatile
    private var phrases: List<String> = emptyList()

    override suspend fun load(): Result<Unit> {
        val dirName = modelDirName()
        if (!modelInstaller.status(dirName).installed) {
            return Result.failure(IllegalStateException("Vosk 模型未安装：$dirName"))
        }
        return backend.load(Delegate.CPU)
    }

    override fun unload() {
        backend.unload()
    }

    override fun updatePhrases(phrases: List<String>) {
        this.phrases = phrases
    }

    override fun startUtterance() {
        val grammar = CommandGrammar.build(
            phrases.mapIndexed { index, phrase ->
                RecognitionPhrase(slot = index, phrase = phrase)
            },
        )
        backend.startSession(grammar)
    }

    override fun acceptPcm(frame: ShortArray) {
        if (frame.isEmpty()) return
        val floats = FloatArray(frame.size) { i -> frame[i] / Short.MAX_VALUE.toFloat() }
        backend.acceptFrame(floats, sampleRate())
    }

    override fun stopUtterance() {
        val text = backend.commit().getOrDefault("")
        if (text.isNotBlank()) {
            _finals.tryEmit(AsrFinal(text = text, confidence = 1f))
        }
    }
}