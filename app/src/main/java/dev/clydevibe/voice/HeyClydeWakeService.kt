package dev.clydevibe.voice

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import dev.clydevibe.MainActivity
import dev.clydevibe.R

/**
 * Opt-in, foreground, app-local wake phrase listener. It is not Google Assistant
 * and uses the Android speech-recognition provider; actual offline support varies.
 */
class HeyClydeWakeService : Service() {
    companion object {
        const val ACTION_WAKE = "dev.clydevibe.voice.HEY_CLYDE"
        const val ACTION_STOP = "dev.clydevibe.voice.STOP"
        const val ACTION_RESUME = "dev.clydevibe.voice.RESUME"
        const val ACTION_PAUSE = "dev.clydevibe.voice.PAUSE"
        const val EXTRA_UTTERANCE = "utterance"
        private const val CHANNEL = "hey_clyde_voice"
        private const val NOTIFICATION_ID = 47
        private const val PREFS = "hey_clyde_voice"
        private const val PREF_ENABLED = "enabled"

        fun isEnabled(context: android.content.Context): Boolean =
            context.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE).getBoolean(PREF_ENABLED, false)
    }

    private val handler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var waitingForCommand = false
    private var destroyed = false

    private val restart = Runnable { if (!waitingForCommand && !destroyed) startListening() }
    // If no foreground activity handles a wake broadcast, resume without remaining stuck.
    private val unclaimedWake = Runnable {
        if (waitingForCommand && !destroyed) {
            waitingForCommand = false
            scheduleRestart(900)
        }
    }

    override fun onCreate() {
        super.onCreate()
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(PREF_ENABLED, true).apply()
        createChannel()
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, HeyClydeWakeService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        startForeground(NOTIFICATION_ID, notification("Listening for “Hey Clyde” · Microphone active", open, stop))
        val config = VoiceRecognitionSettings.read(this)
        val onDeviceAvailable = Build.VERSION.SDK_INT >= 31 &&
            runCatching { SpeechRecognizer.isOnDeviceRecognitionAvailable(this) }.getOrDefault(false)
        val systemAvailable = runCatching { SpeechRecognizer.isRecognitionAvailable(this) }.getOrDefault(false)
        val engines = VoiceRecognitionSettings.wakeEngines(config.wakeProvider, onDeviceAvailable, systemAvailable)
        var selected: VoiceRecognitionSettings.Engine? = null
        for (candidate in engines) {
            val created = runCatching {
                when (candidate) {
                    VoiceRecognitionSettings.Engine.ON_DEVICE ->
                        if (Build.VERSION.SDK_INT >= 31) SpeechRecognizer.createOnDeviceSpeechRecognizer(this) else null
                    VoiceRecognitionSettings.Engine.SYSTEM -> SpeechRecognizer.createSpeechRecognizer(this)
                }
            }.getOrNull()
            if (created != null) {
                recognizer = created
                selected = candidate
                break
            }
        }
        val engine = recognizer
        if (engine == null) {
            val message = if (config.wakeProvider == VoiceRecognitionSettings.WakeProvider.ON_DEVICE_ONLY)
                "On-device speech recognition is unavailable; no system fallback was used."
            else "No configured speech recognition engine is available."
            VoiceRecognitionSettings.reportWakeError(this, message)
            android.widget.Toast.makeText(this, message, android.widget.Toast.LENGTH_LONG).show()
            stopSelf()
            return
        }
        VoiceRecognitionSettings.reportWakeError(this, null)
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID,
            notification(if (selected == VoiceRecognitionSettings.Engine.ON_DEVICE)
                "Listening for Hey Clyde · on-device recognition"
            else "Listening for Hey Clyde · Android system provider", open, stop))
        engine.setRecognitionListener(listener)
        startListening()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> stopSelf()
            ACTION_PAUSE -> {
                waitingForCommand = true
                handler.removeCallbacks(unclaimedWake)
                handler.removeCallbacks(restart)
                try { recognizer?.cancel() } catch (_: Exception) {}
            }
            ACTION_RESUME -> {
                waitingForCommand = false
                handler.removeCallbacks(unclaimedWake)
                handler.removeCallbacks(restart)
                startListening()
            }
        }
        return START_NOT_STICKY
    }

    private val listener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) = Unit
        override fun onBeginningOfSpeech() = Unit
        override fun onRmsChanged(rmsdB: Float) = Unit
        override fun onBufferReceived(buffer: ByteArray?) = Unit
        override fun onEndOfSpeech() = Unit
        override fun onEvent(eventType: Int, params: Bundle?) = Unit

        // Partial transcripts may contain only "Hey Clyde" or half a command. Never act on them.
        override fun onPartialResults(partialResults: Bundle?) = Unit

        override fun onResults(results: Bundle?) {
            val phrase = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
            if (!detectWake(phrase)) scheduleRestart(900)
        }

        override fun onError(error: Int) {
            if (waitingForCommand) return
            if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ||
                error == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED ||
                error == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE) {
                VoiceRecognitionSettings.reportWakeError(this@HeyClydeWakeService,
                    if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) "Microphone permission is unavailable."
                    else "The selected recognizer cannot use the configured speech language.")
                stopSelf()
            } else scheduleRestart(if (error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY) 1600 else 1100)
        }
    }

    private fun detectWake(utterance: String): Boolean {
        if (VoiceCommandRouter.wakeTail(utterance) == null) return false
        if (waitingForCommand) return true
        waitingForCommand = true
        handler.removeCallbacks(restart)
        try { recognizer?.cancel() } catch (_: Exception) {}
        handler.removeCallbacks(unclaimedWake)
        handler.postDelayed(unclaimedWake, 12_000)
        sendBroadcast(Intent(ACTION_WAKE).setPackage(packageName).putExtra(EXTRA_UTTERANCE, utterance))
        return true
    }

    private fun scheduleRestart(delay: Long) {
        handler.removeCallbacks(restart)
        handler.postDelayed(restart, delay)
    }

    private fun startListening() {
        if (destroyed || waitingForCommand) return
        val engine = recognizer ?: return
        try {
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, VoiceRecognitionSettings.effectiveLanguage(VoiceRecognitionSettings.read(this@HeyClydeWakeService)))
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                putExtra(RecognizerIntent.EXTRA_PROMPT, "Say Hey Clyde")
            }
            engine.startListening(intent)
        } catch (_: Exception) {
            scheduleRestart(1800)
        }
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL, "Hey Clyde voice activation", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Visible microphone status while the opt-in Hey Clyde listener is enabled."
                },
            )
        }
    }

    private fun notification(
        text: String,
        open: PendingIntent,
        stop: PendingIntent? = null,
    ): Notification {
        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CHANNEL)
        else Notification.Builder(this)
        builder.setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("ClydeVibe voice control")
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
        if (stop != null) builder.addAction(Notification.Action.Builder(android.graphics.drawable.Icon.createWithResource(this, R.mipmap.ic_launcher), "Stop listening", stop).build())
        return builder.build()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        destroyed = true
        handler.removeCallbacksAndMessages(null)
        try { recognizer?.cancel() } catch (_: Exception) {}
        try { recognizer?.destroy() } catch (_: Exception) {}
        recognizer = null
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(PREF_ENABLED, false).apply()
        getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
        super.onDestroy()
    }
}
