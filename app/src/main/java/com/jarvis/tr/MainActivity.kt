package com.jarvis.tr

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    private lateinit var tvAccessibilityStatus: TextView
    private lateinit var tvPermissionsStatus: TextView
    private lateinit var tvApiStatus: TextView
    private lateinit var tvTtsStatus: TextView
    private lateinit var tvVoiceStatus: TextView
    private lateinit var tvAudioGuard: TextView
    private lateinit var tvLastCommand: TextView
    private lateinit var btnToggleTts: Button
    private lateinit var btnToggleVoice: Button
    private lateinit var etApiKey: EditText

    private val PERM_REQUEST_CODE = 1001
    private val uiHandler = Handler(Looper.getMainLooper())
    private val uiTicker = object : Runnable {
        override fun run() {
            updateStatusUI()
            uiHandler.postDelayed(this, 1000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        tvAccessibilityStatus = findViewById(R.id.tvAccessibilityStatus)
        tvPermissionsStatus = findViewById(R.id.tvPermissionsStatus)
        tvApiStatus = findViewById(R.id.tvApiStatus)
        tvTtsStatus = findViewById(R.id.tvTtsStatus)
        tvVoiceStatus = findViewById(R.id.tvVoiceStatus)
        tvAudioGuard = findViewById(R.id.tvAudioGuard)
        tvLastCommand = findViewById(R.id.tvLastCommand)
        btnToggleTts = findViewById(R.id.btnToggleTts)
        btnToggleVoice = findViewById(R.id.btnToggleVoice)
        etApiKey = findViewById(R.id.etApiKey)

        val savedKey = GeminiClient.getApiKey(this)
        if (savedKey.isNotBlank()) etApiKey.setText(savedKey)

        findViewById<Button>(R.id.btnSaveApiKey).setOnClickListener {
            val key = etApiKey.text.toString().trim()
            GeminiClient.saveApiKey(this, key)
            updateStatusUI()
            Toast.makeText(
                this,
                if (key.isNotBlank()) "Gemini API Key kaydedildi ✓" else "API Key temizlendi",
                Toast.LENGTH_SHORT
            ).show()
        }

        findViewById<Button>(R.id.btnEnableAccessibility).setOnClickListener {
            Toast.makeText(
                this,
                "Yüklü Uygulamalar > Jarvis TR Ekran Kontrolü seçeneğini açın.",
                Toast.LENGTH_LONG
            ).show()
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }

        findViewById<Button>(R.id.btnRequestPermissions).setOnClickListener {
            requestAllPermissions()
        }

        btnToggleTts.setOnClickListener {
            val next = !GeminiClient.isTtsEnabled(this)
            GeminiClient.setTtsEnabled(this, next)
            updateStatusUI()
            Toast.makeText(
                this,
                if (next) "Asistan sesi açıldı" else "Asistan sesi kapatıldı",
                Toast.LENGTH_SHORT
            ).show()
        }

        btnToggleVoice.setOnClickListener {
            if (!hasCoreVoicePermission()) {
                requestAllPermissions()
                return@setOnClickListener
            }
            if (JarvisVoiceService.isRunning) {
                stopService(Intent(this, JarvisVoiceService::class.java))
            } else {
                val serviceIntent = Intent(this, JarvisVoiceService::class.java).apply {
                    putExtra(JarvisVoiceService.EXTRA_START_LIVE, true)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    startForegroundService(serviceIntent)
                } else {
                    startService(serviceIntent)
                }
            }
            uiHandler.postDelayed({ updateStatusUI() }, 300)
        }

        val etTestCommand = findViewById<EditText>(R.id.etTestCommand)
        findViewById<Button>(R.id.btnRunTest).setOnClickListener {
            val cmd = etTestCommand.text.toString().trim()
            if (cmd.isEmpty()) {
                Toast.makeText(this, "Komut yazın", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            CommandProcessor.processAsync(this, cmd) { reply ->
                tvLastCommand.text = "Son komut: $cmd\nYanıt: $reply"
                if (reply.isNotBlank()) Toast.makeText(this, reply, Toast.LENGTH_SHORT).show()
            }
        }

        CommandProcessor.onCommandListener = { cmd, reply ->
            runOnUiThread {
                tvLastCommand.text = "Son komut: $cmd\nYanıt: $reply"
            }
        }
    }

    override fun onResume() {
        super.onResume()
        uiHandler.post(uiTicker)
    }

    override fun onPause() {
        super.onPause()
        uiHandler.removeCallbacks(uiTicker)
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        updateStatusUI()
    }

    private fun updateStatusUI() {
        val accActive = JarvisAccessibilityService.instance != null
        tvAccessibilityStatus.text =
            if (accActive) "Erişilebilirlik İzni: AKTİF ✓" else "Erişilebilirlik İzni: Kapalı"
        tvAccessibilityStatus.setTextColor(if (accActive) 0xFF00E676.toInt() else 0xFFFF6B6B.toInt())

        val allOk = hasAllPermissions()
        tvPermissionsStatus.text = if (allOk) {
            "Mikrofon / Rehber / Arama / SMS: TAMAM ✓"
        } else {
            "Mikrofon / Rehber / Arama / SMS: Eksik"
        }
        tvPermissionsStatus.setTextColor(if (allOk) 0xFF00E676.toInt() else 0xFFFFD166.toInt())

        val apiOk = GeminiClient.hasApiKey(this)
        tvApiStatus.text = if (apiOk) "Gemini API Key: KAYITLI ✓" else "Gemini API Key: Girilmedi"
        tvApiStatus.setTextColor(if (apiOk) 0xFF00E676.toInt() else 0xFFFFD166.toInt())

        val ttsOn = GeminiClient.isTtsEnabled(this)
        tvTtsStatus.text = if (ttsOn) "Asistan Sesi: AÇIK" else "Asistan Sesi: KAPALI (sessiz & hızlı)"
        tvTtsStatus.setTextColor(if (ttsOn) 0xFF00E676.toInt() else 0xFF00E5FF.toInt())
        btnToggleTts.text = if (ttsOn) "Asistan Sesini Kapat" else "Asistan Sesini Aç"

        if (!JarvisVoiceService.isRunning) {
            tvVoiceStatus.text = "LIVE Modu: Kapalı"
            tvVoiceStatus.setTextColor(0xFFFF6B6B.toInt())
            btnToggleVoice.text = "3. LIVE Modunu Başlat (60 sn)"
        } else if (JarvisVoiceService.isLiveMode) {
            val sec = JarvisVoiceService.remainingLiveSeconds()
            tvVoiceStatus.text = "LIVE: AKTİF ● (kalan: ${sec} sn)"
            tvVoiceStatus.setTextColor(0xFF00E676.toInt())
            btnToggleVoice.text = "Servisi Durdur"
        } else {
            tvVoiceStatus.text = "Uyku: 'Hey Jarvis' bekleniyor..."
            tvVoiceStatus.setTextColor(0xFF00E5FF.toInt())
            btnToggleVoice.text = "Servisi Durdur"
        }

        tvAudioGuard.text = if (JarvisVoiceService.isMediaGuardBlocking) {
            "Video Ses Koruması: AKTİF (hoparlör sesi yok sayılıyor)"
        } else {
            "Video Ses Koruması: Hazır"
        }
    }

    private fun hasCoreVoicePermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            this, Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun hasAllPermissions(): Boolean {
        val list = mutableListOf(
            Manifest.permission.RECORD_AUDIO,
            Manifest.permission.READ_CONTACTS,
            Manifest.permission.CALL_PHONE,
            Manifest.permission.SEND_SMS
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            list.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        return list.all {
            ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED
        }
    }

    private fun requestAllPermissions() {
        val list = mutableListOf(
            Manifest.permission.RECORD_AUDIO,
            Manifest.permission.READ_CONTACTS,
            Manifest.permission.CALL_PHONE,
            Manifest.permission.SEND_SMS
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            list.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        ActivityCompat.requestPermissions(this, list.toTypedArray(), PERM_REQUEST_CODE)
    }
}
