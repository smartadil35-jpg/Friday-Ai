package com.friday.videostudio

import android.content.Context
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import org.vosk.android.StorageService

/**
 * Shared offline Hindi/Hinglish Vosk model. Audio stays on-device.
 */
object FridayVoskEngine {
    @Volatile private var model: Model? = null
    @Volatile private var loading = false
    private val callbacks = mutableListOf<(Model?, String?) -> Unit>()

    fun load(context: Context, callback: (Model?, String?) -> Unit) {
        val readyModel = model
        if (readyModel != null) {
            callback(readyModel, null)
            return
        }
        synchronized(this) {
            val cached = model
            if (cached != null) {
                callback(cached, null)
                return
            }
            callbacks.add(callback)
            if (loading) return
            loading = true
        }
        runCatching {
            StorageService.unpack(
                context.applicationContext,
                "model-hi",
                "friday-vosk",
                { loaded ->
                    val pending: List<(Model?, String?) -> Unit>
                    synchronized(this) {
                        model = loaded
                        loading = false
                        pending = callbacks.toList()
                        callbacks.clear()
                    }
                    pending.forEach { it(loaded, null) }
                },
                { error ->
                    val pending: List<(Model?, String?) -> Unit>
                    synchronized(this) {
                        loading = false
                        pending = callbacks.toList()
                        callbacks.clear()
                    }
                    pending.forEach { it(null, error.message ?: "Vosk model unpack failed") }
                }
            )
        }.onFailure { error ->
            val pending: List<(Model?, String?) -> Unit>
            synchronized(this) {
                loading = false
                pending = callbacks.toList()
                callbacks.clear()
            }
            pending.forEach { it(null, error.message ?: "Vosk model could not load") }
        }
    }

    fun createRecognizer(model: Model): Recognizer = Recognizer(model, 16000.0f)

    /**
     * Vosk uses "text" for endpoint/final hypotheses and "partial" for live
     * hypotheses. Read both so live diagnostics show what the model is hearing.
     */
    fun transcript(hypothesis: String): String = runCatching {
        val result = JSONObject(hypothesis)
        result.optString("text").ifBlank { result.optString("partial") }.trim()
    }.getOrDefault("")
}
