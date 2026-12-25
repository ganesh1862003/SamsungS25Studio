package com.s25studio.camera.processing

import android.graphics.Bitmap
import android.util.Log
import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.common.GenAiException
import com.google.mlkit.genai.prompt.Generation
import com.google.mlkit.genai.prompt.GenerativeModel
import com.google.mlkit.genai.prompt.ImagePart
import com.google.mlkit.genai.prompt.ModelReleaseStage
import com.google.mlkit.genai.prompt.TextPart
import com.google.mlkit.genai.prompt.generateContentRequest
import com.google.mlkit.genai.prompt.generationConfig
import com.google.mlkit.genai.prompt.modelConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withTimeout

/** Whether the on-phone language model can be used right now. */
sealed interface AiStatus {
    data object Ready : AiStatus
    data object NeedsDownload : AiStatus
    data object Downloading : AiStatus
    data class Unavailable(val reason: String) : AiStatus
}

/** A failure with a [message] that can be shown to the person as it is. */
class PhotoAiException(override val message: String, cause: Throwable? = null,
    /** What kind of failure, so callers that ask often (Auto Scene) know how long to wait. */
    val failure: com.s25studio.engine.director.SceneAiAdvisor.Failure = com.s25studio.engine.director.SceneAiAdvisor.Failure.OTHER) : Exception(message, cause)

/** A language model on this phone that can look at a photo. An interface so tests, or another local model, can stand in. */
interface PhotoAi {
    suspend fun status(): AiStatus
    /** Has Android fetch the model; emits the bytes so far and ends when it is ready. Fails with [PhotoAiException]. */
    fun download(): Flow<Long>
    suspend fun modelName(): String?
    /** Loads the model ahead of the first question. Best effort. */
    suspend fun warmUp()
    /** Fails with [PhotoAiException]. */
    suspend fun ask(prompt: String, photo: Bitmap): String
    /** A short question that must answer quickly (Auto Scene); fails with [PhotoAiException]. */
    suspend fun askQuick(prompt: String, photo: Bitmap, timeoutMs: Long): String = ask(prompt, photo)
    /** Frees the model. The next call opens it again. */
    fun close()
}

/**
 * Gemini Nano through ML Kit's Prompt API. The model belongs to Android (the AICore system app),
 * which runs it on the phone and downloads it if needed, so this app needs no Internet permission.
 */
class NanoPhotoAi : PhotoAi {
    private var client: GenerativeModel? = null
    private var preview = false
    private fun model(): GenerativeModel = client ?: Generation.getClient().also { client = it }

    override suspend fun status(): AiStatus = try {
        var s = model().checkStatus()
        // Some phones get their Gemini Nano as a preview release first: use that if there is no stable one.
        if (s == FeatureStatus.UNAVAILABLE && !preview) {
            val p = Generation.getClient(generationConfig { modelConfig = modelConfig { releaseStage = ModelReleaseStage.PREVIEW } })
            val ps = try { p.checkStatus() } catch (e: CancellationException) { throw e } catch (e: Throwable) { FeatureStatus.UNAVAILABLE }
            if (ps != FeatureStatus.UNAVAILABLE) { close(); client = p; preview = true; s = ps } else p.close()
        }
        when (s) {
            FeatureStatus.AVAILABLE -> AiStatus.Ready
            FeatureStatus.DOWNLOADABLE -> AiStatus.NeedsDownload
            FeatureStatus.DOWNLOADING -> AiStatus.Downloading
            else -> AiStatus.Unavailable("Android says Gemini Nano isn't available on this phone. If the phone was just updated or restarted, " +
                "Android may still be setting it up, so try again later.")
        }
    } catch (e: CancellationException) { throw e } catch (e: Throwable) {
        // Throwable: phones without AICore can fail while its classes load.
        Log.w(TAG, "status", e)
        AiStatus.Unavailable(explain(e))
    }

    override fun download(): Flow<Long> = flow {
        model().download().collect { s ->
            when (s) {
                is DownloadStatus.DownloadProgress -> emit(s.totalBytesDownloaded)
                is DownloadStatus.DownloadFailed -> throw s.e
                else -> Unit
            }
        }
    }.catch { e -> throw if (e is CancellationException) e else PhotoAiException("Android couldn't download the model. " + explain(e), e) }

    override suspend fun modelName(): String? = try { model().getBaseModelName() } catch (e: CancellationException) { throw e } catch (e: Throwable) { null }

    override suspend fun warmUp() {
        try { model().warmup() } catch (e: CancellationException) { throw e } catch (e: Throwable) { Log.w(TAG, "warmup", e) }
    }

    override suspend fun ask(prompt: String, photo: Bitmap): String = run(prompt, photo, TIMEOUT_MS, 256)

    override suspend fun askQuick(prompt: String, photo: Bitmap, timeoutMs: Long): String = run(prompt, photo, timeoutMs, 48)

    private suspend fun run(prompt: String, photo: Bitmap, timeoutMs: Long, maxTokens: Int): String = try {
        withTimeout(timeoutMs) {
            val r = model().generateContent(generateContentRequest(ImagePart(photo), TextPart(prompt)) {
                temperature = 0.2f
                topK = 10
                candidateCount = 1
                maxOutputTokens = maxTokens
            })
            r.candidates.firstOrNull()?.text.orEmpty()
        }
    } catch (e: TimeoutCancellationException) {
        throw PhotoAiException("The model took too long to answer. Try again.", e, com.s25studio.engine.director.SceneAiAdvisor.Failure.TIMEOUT)
    } catch (e: CancellationException) { throw e } catch (e: Throwable) {
        Log.w(TAG, "ask", e)
        throw PhotoAiException(explain(e), e, failureOf(e))
    }

    private fun failureOf(e: Throwable): com.s25studio.engine.director.SceneAiAdvisor.Failure = when ((e as? GenAiException)?.errorCode) {
        GenAiException.ErrorCode.BUSY -> com.s25studio.engine.director.SceneAiAdvisor.Failure.BUSY
        GenAiException.ErrorCode.PER_APP_BATTERY_USE_QUOTA_EXCEEDED -> com.s25studio.engine.director.SceneAiAdvisor.Failure.QUOTA
        GenAiException.ErrorCode.BACKGROUND_USE_BLOCKED -> com.s25studio.engine.director.SceneAiAdvisor.Failure.BACKGROUND
        else -> com.s25studio.engine.director.SceneAiAdvisor.Failure.OTHER
    }

    override fun close() { runCatching { client?.close() }; client = null; preview = false }

    private fun explain(e: Throwable): String {
        val code = (e as? GenAiException)?.errorCode
        return when (code) {
            GenAiException.ErrorCode.BUSY -> "The model is busy. Wait a few seconds and try again."
            GenAiException.ErrorCode.PER_APP_BATTERY_USE_QUOTA_EXCEEDED -> "Android limits how much each app may use the model, and this app has reached the limit. Try again in an hour or more."
            GenAiException.ErrorCode.BACKGROUND_USE_BLOCKED -> "The model only works while the app is open on screen. Try again."
            GenAiException.ErrorCode.NOT_ENOUGH_DISK_SPACE -> "There isn't enough free storage on the phone for the model."
            GenAiException.ErrorCode.NEEDS_SYSTEM_UPDATE -> "This phone needs a newer Android version for Gemini Nano."
            GenAiException.ErrorCode.AICORE_INCOMPATIBLE -> "Android's AI service (AICore) is missing or too old. Update “Android AICore” in the Play Store."
            GenAiException.ErrorCode.REQUEST_PROCESSING_ERROR, GenAiException.ErrorCode.RESPONSE_PROCESSING_ERROR,
            GenAiException.ErrorCode.RESPONSE_GENERATION_ERROR -> "The model's safety filter declined this photo or request."
            // Listed in Google's setup guide by number only.
            606 -> "Android is still setting up Gemini Nano. Stay on Wi-Fi, restart the phone, and try again later; it can take a few hours."
            601 -> "Android's AI service (AICore) didn't respond. Update “Android AICore” in the Play Store and restart the phone."
            // The code makes a report from the phone useful.
            else -> "The model didn't work" + (code?.let { " (error $it)" } ?: " (${e.javaClass.simpleName})") + ". Try again."
        }
    }

    private companion object { const val TAG = "PhotoAi"; const val TIMEOUT_MS = 90_000L }
}
