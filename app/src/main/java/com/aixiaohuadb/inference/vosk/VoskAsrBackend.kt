package com.aixiaohuadb.inference.vosk

import android.content.Context
import com.aixiaohuadb.config.AsrConfig
import com.aixiaohuadb.config.RecognitionSource
import com.aixiaohuadb.inference.api.AsrBackend
import com.aixiaohuadb.inference.api.Delegate
import com.aixiaohuadb.inference.api.EngineInfo
import org.vosk.Model
import org.vosk.Recognizer
import java.io.File

/** Vosk Android 后端：模型常驻内存，识别会话只存在于指令窗。 */
class VoskAsrBackend(
    private val context: Context,
    private val configProvider: () -> AsrConfig,
) : AsrBackend {
    private val lock = Any()
    private var model: Model? = null
    private var recognizer: Recognizer? = null

    override val source: RecognitionSource = RecognitionSource.VOSK

    override val info: EngineInfo = EngineInfo(
        name = "vosk-android",
        version = "0.3.75",
        activeDelegate = Delegate.CPU,
        supportedDelegates = listOf(Delegate.CPU),
    )

    override val isLoaded: Boolean get() = synchronized(lock) { model != null }

    override fun isSessionActive(): Boolean = synchronized(lock) { recognizer != null }

    override fun load(delegate: Delegate): Result<Unit> = synchronized(lock) {
        if (model != null) return Result.success(Unit)
        runCatching {
            val dir = File(context.filesDir, configProvider().modelDirName)
            require(VoskModelInstaller.isUsable(dir)) { "Vosk 模型未安装：${dir.name}" }
            model = Model(dir.absolutePath)
        }
    }

    override fun startSession(grammar: String): Result<Unit> = synchronized(lock) {
        val currentModel = model ?: return Result.failure(IllegalStateException("Vosk 模型未加载"))
        runCatching {
            cancelLocked()
            recognizer = Recognizer(currentModel, configProvider().sampleRate.toFloat(), grammar).apply {
                setWords(false)
                setPartialWords(false)
                // 短指令：容忍起始静音，词尾静音放宽到 0.5s 容纳字间停顿，单句上限略小于指令窗。
                setEndpointerDelays(0.4f, 0.5f, 2.6f)
            }
        }
    }

    override fun acceptFrame(frame: FloatArray, sampleRate: Int): Boolean = synchronized(lock) {
        val current = recognizer ?: return false
        if (frame.isEmpty()) return false
        val pcm = ShortArray(frame.size) { index ->
            (frame[index].coerceIn(-1f, 1f) * Short.MAX_VALUE).toInt().toShort()
        }
        runCatching { current.acceptWaveForm(pcm, pcm.size) }.getOrDefault(false)
    }

    override fun commit(): Result<String> = synchronized(lock) {
        val current = recognizer ?: return Result.success("")
        runCatching {
            val json = current.getFinalResult()
            cancelLocked()
            parseText(json)
        }.onFailure { cancelLocked() }
    }

    override fun cancel() = synchronized(lock) { cancelLocked() }

    override fun setDelegate(delegate: Delegate) = Unit

    override fun unload() = synchronized(lock) {
        cancelLocked()
        runCatching { model?.close() }
        model = null
    }

    private fun cancelLocked() {
        runCatching { recognizer?.close() }
        recognizer = null
    }

    private fun parseText(json: String): String {
        val match = TEXT_REGEX.find(json) ?: return ""
        return match.groupValues[1]
            .replace("\\\"", "\"")
            .replace("\\\\", "\\")
            .replace("\\n", "\n")
            .replace("\\r", "\r")
            .replace("\\t", "\t")
            .trim()
    }

    private companion object {
        val TEXT_REGEX = Regex("\"text\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\"")
    }
}
