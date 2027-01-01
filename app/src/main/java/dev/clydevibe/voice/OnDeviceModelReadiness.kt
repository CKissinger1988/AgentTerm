package dev.clydevibe.voice

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.ModelDownloadListener
import android.speech.RecognitionListener
import android.speech.RecognitionSupport
import android.speech.RecognitionSupportCallback
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

/** User-triggered on-device support query; never starts listening or uses a system fallback. */
internal class OnDeviceModelReadiness(private val activity: Activity) {
    private val handler = Handler(Looper.getMainLooper())
    private var engine: SpeechRecognizer? = null
    private var dialog: AlertDialog? = null
    private var generation = 0L

    private fun request(language: String) = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        putExtra(RecognizerIntent.EXTRA_LANGUAGE, language)
        putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
    }

    private fun createEngine(): SpeechRecognizer {
        check(Build.VERSION.SDK_INT >= 31)
        return SpeechRecognizer.createOnDeviceSpeechRecognizer(activity).apply {
            // The recognizer API requires a listener before commands; no recording is started.
            setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) = Unit
                override fun onBeginningOfSpeech() = Unit
                override fun onRmsChanged(rmsdB: Float) = Unit
                override fun onBufferReceived(buffer: ByteArray?) = Unit
                override fun onEndOfSpeech() = Unit
                override fun onError(error: Int) = Unit
                override fun onResults(results: Bundle?) = Unit
                override fun onPartialResults(partialResults: Bundle?) = Unit
                override fun onEvent(eventType: Int, params: Bundle?) = Unit
            })
        }
    }

    fun show(language: String) {
        cancel()
        if (!OnDeviceDictation.isAvailable(activity)) {
            message("No on-device recognition provider is available on this device.")
            return
        }
        if (Build.VERSION.SDK_INT < 33) {
            message("An on-device provider is available, but Android 12 does not expose its installed-language readiness query. Language model status remains unknown.")
            return
        }
        if (HeyClydeWakeService.isEnabled(activity)) {
            message("Stop Hey Clyde before checking model readiness, to avoid competing recognizer instances.")
            return
        }
        val epoch = ++generation
        dialog = AlertDialog.Builder(activity).setTitle("Checking offline speech model")
            .setMessage("Querying the on-device provider for $language. The microphone will not be started.")
            .setNegativeButton("Cancel") { _, _ -> cancel() }.setOnCancelListener { cancel() }.show()
        fun complete(status: OfflineSpeechModelPolicy.Status?, failure: String? = null) {
            if (epoch != generation || activity.isFinishing || activity.isDestroyed) return
            cancel()
            val info = "Language: $language\n\n" +
                (status?.label ?: failure ?: "Readiness unavailable") +
                "\n\nThis is provider-reported status for an exact language tag, not proof of offline wake-word accuracy or battery behavior. No audio was recorded."
            val builder = AlertDialog.Builder(activity).setTitle("On-device model readiness").setMessage(info)
                .setNegativeButton("Close", null)
            if (status == OfflineSpeechModelPolicy.Status.DOWNLOADABLE) builder.setPositiveButton("Request download…") { _, _ ->
                dialog = AlertDialog.Builder(activity).setTitle("Download on-device language model?")
                    .setMessage("Request the on-device provider to download $language. The provider may open system UI, use data and consume storage. Afterward check readiness again.")
                    .setNegativeButton("Cancel", null).setPositiveButton("Request") { _, _ -> requestDownload(language) }.show()
            }
            dialog = builder.show()
        }
        try {
            val recognizer = createEngine()
            engine = recognizer
            recognizer.checkRecognitionSupport(request(language), activity.mainExecutor, object : RecognitionSupportCallback {
                override fun onSupportResult(support: RecognitionSupport) {
                    complete(OfflineSpeechModelPolicy.classify(language, support.installedOnDeviceLanguages,
                        support.pendingOnDeviceLanguages, support.supportedOnDeviceLanguages, support.onlineLanguages))
                }
                override fun onError(error: Int) = complete(null, "The provider could not report readiness (code $error). Status remains unknown.")
            })
            handler.postDelayed({ complete(null, "The readiness query timed out. Status remains unknown.") }, 15_000)
        } catch (_: Exception) {
            complete(null, "The provider did not accept the readiness query. Status remains unknown.")
        }
    }

    private fun requestDownload(language: String) {
        if (Build.VERSION.SDK_INT < 33 || activity.isFinishing || activity.isDestroyed) return
        if (HeyClydeWakeService.isEnabled(activity)) {
            message("Stop Hey Clyde before requesting a model download.")
            return
        }
        cancel()
        val epoch = ++generation
        fun complete(text: String) {
            if (epoch != generation || activity.isFinishing || activity.isDestroyed) return
            cancel()
            message(text)
        }
        try {
            val recognizer = createEngine()
            engine = recognizer
            if (Build.VERSION.SDK_INT >= 34) {
                dialog = AlertDialog.Builder(activity).setTitle("Requesting offline speech model")
                    .setMessage("Waiting for provider status for $language…")
                    .setNegativeButton("Stop observing") { _, _ -> cancel() }
                    .setOnCancelListener { cancel() }.show()
                recognizer.triggerModelDownload(request(language), activity.mainExecutor, object : ModelDownloadListener {
                    override fun onProgress(completedPercent: Int) {
                        if (epoch == generation) dialog?.setMessage("Provider reports ${completedPercent.coerceIn(0, 100)}% for $language.")
                    }
                    override fun onSuccess() = complete("Provider reports the model is ready. Check language readiness again before relying on offline recognition.")
                    override fun onScheduled() = complete("Provider reports that the download is scheduled. It may continue later; recheck readiness.")
                    override fun onError(error: Int) = complete("Download failed or could not be requested (code $error). No installation confirmed.")
                })
                handler.postDelayed({ complete("No final download status was received. The provider may continue the request; recheck readiness.") }, 120_000)
            } else {
                recognizer.triggerModelDownload(request(language))
                // API 33 supplies no completion callback. Release the recognizer after a
                // bounded dispatch window without dismissing the explanatory result.
                handler.postDelayed({
                    if (epoch == generation) {
                        runCatching { engine?.destroy() }
                        engine = null
                    }
                }, 15_000)
                message("A download was requested. The provider may prompt or schedule it. Completion is unverified; check model readiness again.")
            }
        } catch (_: Exception) {
            complete("The download request failed. No model installation was confirmed.")
        }
    }

    private fun message(text: String) {
        if (!activity.isFinishing && !activity.isDestroyed) {
            dialog = AlertDialog.Builder(activity).setTitle("On-device model readiness")
                .setMessage(text).setPositiveButton("Close", null).show()
        }
    }

    fun cancel() {
        generation++
        handler.removeCallbacksAndMessages(null)
        runCatching { engine?.destroy() }
        engine = null
        dialog?.dismiss()
        dialog = null
    }
}
