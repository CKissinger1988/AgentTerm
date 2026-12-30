package dev.clydevibe.voice

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

/** Foreground, one-shot Android on-device recognizer. Never falls back to system speech. */
internal class OnDeviceDictation(private val activity: Activity) {
    companion object {
        fun isAvailable(activity: Activity): Boolean = Build.VERSION.SDK_INT >= 31 &&
            runCatching { SpeechRecognizer.isOnDeviceRecognitionAvailable(activity) }.getOrDefault(false)
    }

    private val handler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var dialog: AlertDialog? = null
    private var completion: ((String?, String?) -> Unit)? = null
    private var generation = 0L
    val isActive get() = completion != null

    fun start(callback: (String?, String?) -> Unit) {
        if (isActive) return
        if (!isAvailable(activity) || Build.VERSION.SDK_INT < 31) {
            callback(null, "On-device recognition is unavailable; no system fallback was used.")
            return
        }
        completion = callback
        val epoch = ++generation
        fun current() = isActive && generation == epoch
        fun complete(text: String?, error: String?) { if (current()) finish(text, error) }
        dialog = AlertDialog.Builder(activity).setTitle("On-device voice input")
            .setMessage("Preparing the local recognizer…")
            .setNegativeButton("Cancel") { _, _ -> cancel() }
            .setOnCancelListener { cancel() }.create().also { it.show() }
        // Let the foreground wake service release the microphone before opening another recognizer.
        handler.postDelayed({
            if (!current()) return@postDelayed
            try {
                val engine = SpeechRecognizer.createOnDeviceSpeechRecognizer(activity)
                recognizer = engine
                engine.setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) { if (current()) dialog?.setMessage("Listening locally. Speak now.") }
                    override fun onBeginningOfSpeech() = Unit
                    override fun onRmsChanged(rmsdB: Float) = Unit
                    override fun onBufferReceived(buffer: ByteArray?) = Unit
                    override fun onEndOfSpeech() { if (current()) dialog?.setMessage("Waiting for final recognition…") }
                    override fun onEvent(eventType: Int, params: Bundle?) = Unit
                    override fun onPartialResults(partialResults: Bundle?) = Unit
                    override fun onResults(results: Bundle?) {
                        val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            ?.firstOrNull()?.trim()?.take(8000)?.takeIf { it.isNotBlank() }
                        complete(text, if (text == null) "No speech recognized." else null)
                    }
                    override fun onError(error: Int) {
                        val message = when (error) {
                            SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ->
                                "The on-device model for this language is unavailable. Download it in Android speech settings."
                            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission is missing."
                            SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "No speech recognized."
                            else -> "On-device recognition failed (code $error). No system fallback was used."
                        }
                        complete(null, message)
                    }
                })
                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, VoiceRecognitionSettings.effectiveLanguage(VoiceRecognitionSettings.read(activity)))
                    putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                    putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                    putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
                }
                engine.startListening(intent)
                handler.postDelayed({ complete(null, "On-device speech recognition timed out.") }, 30_000)
            } catch (_: Exception) {
                complete(null, "Could not start on-device recognition. No system fallback was used.")
            }
        }, 400)
    }

    fun cancel() = finish(null, null)

    private fun finish(text: String?, error: String?) {
        val callback = completion ?: return
        completion = null
        handler.removeCallbacksAndMessages(null)
        runCatching { recognizer?.cancel() }
        runCatching { recognizer?.destroy() }
        recognizer = null
        dialog?.dismiss()
        dialog = null
        callback(text, error)
    }
}
