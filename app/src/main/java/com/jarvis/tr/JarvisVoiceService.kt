package com.jarvis.tr

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.widget.Toast
import androidx.core.app.NotificationCompat
import java.util.Locale

class JarvisVoiceService : Service(), TextToSpeech.OnInitListener {

    companion object {
        const val EXTRA_START_LIVE = "start_live"
        private const val CHANNEL_ID = "jarvis_voice_channel"
        private const val NOTIF_ID = 101
        private const val LIVE_TIMEOUT_MS = 60_000L

        var isRunning: Boolean = false
            private set
        var isLiveMode: Boolean = false
            private set
        var isMediaGuardBlocking: Boolean = false
            private set
        private var lastCommandAtMs: Long = 0L

        fun remainingLiveSeconds(): Int {
            if (!isLiveMode) return 0
            val left = LIVE_TIMEOUT_MS - (System.currentTimeMillis() - lastCommandAtMs)
            return if (left > 0) (left / 1000L).toInt() else 0
        }

        fun enterSleepMode() {
            isLiveMode = false
        }
    }

    private var speechRecognizer: SpeechRecognizer? = null
    private var recognizerIntent: Intent? = null
    private var tts: TextToSpeech? = null
    private lateinit var audioManager: AudioManager
    private val handler = Handler(Looper.getMainLooper())
    private var ttsReady = false
    private var isSpeaking = false

    private val timeoutWatcher = object : Runnable {
        override fun run() {
            if (!isRunning) return
            if (isLiveMode && (System.currentTimeMillis() - lastCommandAtMs) >= LIVE_TIMEOUT_MS) {
                isLiveMode = false
                updateNotification("Uyku: Hey Jarvis bekleniyor...")
                feedback("Uyku modu", speakOut = false)
            }
            handler.postDelayed(this, 1000L)
        }
    }

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        createNotificationChannel()
        startForeground(NOTIF_ID, buildNotification("Jarvis TR v5 hazır"))
        tts = TextToSpeech(this, this)
        setupRecognizer()
        handler.post(timeoutWatcher)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.getBooleanExtra(EXTRA_START_LIVE, true) == true) {
            activateLiveMode()
        }
        return START_STICKY
    }

    private fun activateLiveMode() {
        isLiveMode = true
        lastCommandAtMs = System.currentTimeMillis()
        updateNotification("LIVE aktif (60 sn)")
        feedback("Aktif", speakOut = true)
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            val res = tts?.setLanguage(Locale("tr", "TR"))
            ttsReady = res != TextToSpeech.LANG_MISSING_DATA &&
                res != TextToSpeech.LANG_NOT_SUPPORTED
            tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) { isSpeaking = true }
                override fun onDone(utteranceId: String?) {
                    isSpeaking = false
                    restartListening(120L)
                }
                override fun onError(utteranceId: String?) {
                    isSpeaking = false
                    restartListening(250L)
                }
            })
        }
        startListening()
    }

    private fun feedback(text: String, speakOut: Boolean = true) {
        if (text.isBlank()) {
            restartListening(120L)
            return
        }
        updateNotification(text)
        handler.post { Toast.makeText(this, text, Toast.LENGTH_SHORT).show() }

        val allowTts = speakOut && ttsReady && GeminiClient.isTtsEnabled(this)
        if (!allowTts) {
            restartListening(120L)
            return
        }
        isSpeaking = true
        try { speechRecognizer?.cancel() } catch (_: Exception) {}
        tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "jarvis_${System.currentTimeMillis()}")
    }

    private fun isSpeakerMediaPlayingWithoutHeadset(): Boolean {
        if (audioManager.mode == AudioManager.MODE_IN_CALL ||
            audioManager.mode == AudioManager.MODE_IN_COMMUNICATION) return true
        if (!audioManager.isMusicActive) return false
        val devices = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        val hasHeadset = devices.any {
            it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                it.type == AudioDeviceInfo.TYPE_USB_HEADSET
        }
        return !hasHeadset
    }

    private fun setupRecognizer() {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) return
        speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this)
        recognizerIntent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "tr-TR")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 2200L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1600L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 4000L)
        }

        speechRecognizer?.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
            override fun onPartialResults(partialResults: Bundle?) {}

            override fun onError(error: Int) {
                if (!isRunning || isSpeaking) return
                val delay = when (error) {
                    SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> 800L
                    SpeechRecognizer.ERROR_NO_MATCH,
                    SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> 140L
                    else -> 450L
                }
                restartListening(delay)
            }

            override fun onResults(results: Bundle?) {
                if (!isRunning || isSpeaking) return
                val spoken = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()?.trim()
                if (spoken.isNullOrBlank()) {
                    restartListening(140L)
                    return
                }

                val lower = spoken.lowercase(TurkishText.trLocale)
                val hasWakeWord = lower.contains("jarvis") || lower.contains("friday")
                val speakerMediaActive = isSpeakerMediaPlayingWithoutHeadset()
                isMediaGuardBlocking = speakerMediaActive

                if (speakerMediaActive && !hasWakeWord) {
                    restartListening(220L)
                    return
                }

                if (!isLiveMode) {
                    if (hasWakeWord) {
                        val stripped = lower
                            .replace("hey", "")
                            .replace("jarvis", "")
                            .replace("friday", "")
                            .trim()
                        activateLiveMode()
                        if (stripped.isNotEmpty()) {
                            CommandProcessor.processAsync(this@JarvisVoiceService, spoken) { reply ->
                                feedback(reply)
                            }
                        }
                    } else {
                        restartListening(140L)
                    }
                    return
                }

                CommandProcessor.processAsync(this@JarvisVoiceService, spoken) { reply ->
                    if (reply.isNotBlank()) {
                        lastCommandAtMs = System.currentTimeMillis()
                        feedback(reply)
                    } else {
                        restartListening(140L)
                    }
                }
            }
        })
    }

    private fun startListening() {
        if (!isRunning || isSpeaking) return
        isMediaGuardBlocking = isSpeakerMediaPlayingWithoutHeadset()
        handler.post {
            try { speechRecognizer?.startListening(recognizerIntent) } catch (_: Exception) {
                restartListening(600L)
            }
        }
    }

    private fun restartListening(delayMs: Long) {
        if (!isRunning || isSpeaking) return
        handler.postDelayed({
            if (!isRunning || isSpeaking) return@postDelayed
            isMediaGuardBlocking = isSpeakerMediaPlayingWithoutHeadset()
            try {
                speechRecognizer?.cancel()
                speechRecognizer?.startListening(recognizerIntent)
            } catch (_: Exception) {}
        }, delayMs)
    }

    private fun updateNotification(text: String) {
        val manager = getSystemService(NotificationManager::class.java)
        manager.notify(NOTIF_ID, buildNotification(text))
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(CHANNEL_ID, "Jarvis Sesli Asistan", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun buildNotification(text: String): Notification {
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Jarvis TR v5 TURBO")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setOngoing(true)
            .build()
    }

    override fun onDestroy() {
        isRunning = false
        isLiveMode = false
        isMediaGuardBlocking = false
        handler.removeCallbacksAndMessages(null)
        speechRecognizer?.destroy()
        tts?.shutdown()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
