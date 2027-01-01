package com.jarvis.tr

import android.Manifest
import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.provider.AlarmClock
import android.provider.ContactsContract
import android.provider.MediaStore
import android.provider.Settings
import android.telephony.SmsManager
import android.view.KeyEvent
import androidx.core.content.ContextCompat
import java.text.SimpleDateFormat
import java.util.Date

object CommandProcessor {

    var onCommandListener: ((command: String, reply: String) -> Unit)? = null

    private val appPackages = mapOf(
        "youtube" to "com.google.android.youtube",
        "whatsapp" to "com.whatsapp",
        "vatsap" to "com.whatsapp",
        "watsap" to "com.whatsapp",
        "chrome" to "com.android.chrome",
        "instagram" to "com.instagram.android",
        "insta" to "com.instagram.android",
        "spotify" to "com.spotify.music",
        "tiktok" to "com.zhiliaoapp.musically",
        "harita" to "com.google.android.apps.maps",
        "maps" to "com.google.android.apps.maps"
    )

    private val openVerbs = listOf(
        "açsana", "acsana", "girsene", "başlatsana",
        "aç", "ac", "gir", "başlat", "baslat", "çalıştır", "calistir"
    )

    fun processAsync(context: Context, rawInput: String, onDone: (String) -> Unit) {
        val localReply = processLocal(context, rawInput)
        if (localReply != null) {
            onDone(localReply)
            return
        }

        if (GeminiClient.hasApiKey(context)) {
            val screenInfo = JarvisAccessibilityService.instance?.describeScreen()
            GeminiClient.ask(context, rawInput, screenInfo) { aiReply ->
                notify(rawInput, aiReply)
                onDone(aiReply)
            }
        } else {
            onDone("")
        }
    }

    private fun processLocal(context: Context, rawInput: String): String? {
        val cleaned = rawInput
            .lowercase(TurkishText.trLocale)
            .replace("hey jarvis", "")
            .replace("hey friday", "")
            .replace("jarvis", "")
            .replace("friday", "")
            .replace(Regex("""\s+"""), " ")
            .trim()

        if (cleaned.isEmpty()) return notify(rawInput, "Aktif")

        val acc = JarvisAccessibilityService.instance

        // --- Sistem Bilgi / Sürpriz Özellikler ---
        if (cleaned.contains("şarj") || cleaned.contains("sarj") || cleaned.contains("pil")) {
            val bm = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
            val pct = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
            return notify(rawInput, "Şarjın yüzde $pct.")
        }
        if (cleaned.contains("saat kaç") || cleaned.contains("saat kac")) {
            val t = SimpleDateFormat("HH:mm", TurkishText.trLocale).format(Date())
            return notify(rawInput, "Saat $t.")
        }
        if (cleaned.contains("tarih") || cleaned.contains("ayın kaçı") || cleaned.contains("bugün ne")) {
            val d = SimpleDateFormat("d MMMM EEEE", TurkishText.trLocale).format(Date())
            return notify(rawInput, "Bugün $d.")
        }
        if (cleaned.contains("ekran görüntüsü") || cleaned.contains("ss al") || cleaned.contains("ekran resmi")) {
            if (acc == null) return notify(rawInput, "Erişilebilirlik kapalı.")
            val ok = acc.takeScreenshot()
            return notify(rawInput, if (ok) "Ekran görüntüsü alındı." else "Desteklenmiyor.")
        }
        if (cleaned.contains("ekranı kilitle") || cleaned.contains("ekrani kilitle") || cleaned == "kilitle") {
            if (acc == null) return notify(rawInput, "Erişilebilirlik kapalı.")
            val ok = acc.lockScreen()
            return notify(rawInput, if (ok) "Ekran kilitlendi." else "Desteklenmiyor.")
        }
        if (cleaned.contains("güç menüsü") || cleaned.contains("kapatma menüsü")) {
            if (acc == null) return notify(rawInput, "Erişilebilirlik kapalı.")
            acc.powerDialog()
            return notify(rawInput, "Güç menüsü açıldı.")
        }
        if (cleaned.contains("wifi") || cleaned.contains("wi-fi") || cleaned.contains("internet")) {
            val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY)
            } else Intent(Settings.ACTION_WIFI_SETTINGS)
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            return notify(rawInput, "İnternet paneli açıldı.")
        }
        if (cleaned.contains("bluetooth")) {
            context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return notify(rawInput, "Bluetooth ayarları açıldı.")
        }

        // Alarm kurma: "07:30 alarm kur" / "7 30'a alarm kur"
        val alarmResult = handleAlarmOrTimer(context, cleaned)
        if (alarmResult != null) return notify(rawInput, alarmResult)

        // Yol tarifi / Haritalar: "konya'ya yol tarifi"
        if (cleaned.contains("yol tarifi") || cleaned.contains("navigasyon")) {
            val dest = cleaned
                .replace(Regex("""(yol tarifi|navigasyon|aç|ac|ver|başlat|götür|gotur)"""), " ")
                .replace(Regex("""('ya|'ye|'a|'e)\b"""), "")
                .replace(Regex("""\s+"""), " ")
                .trim()
            if (dest.isNotBlank()) {
                val uri = Uri.parse("google.navigation:q=" + Uri.encode(dest))
                val intent = Intent(Intent.ACTION_VIEW, uri).apply {
                    setPackage("com.google.android.apps.maps")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                return try {
                    context.startActivity(intent)
                    notify(rawInput, "$dest için yol tarifi başlatılıyor.")
                } catch (_: Exception) {
                    notify(rawInput, "Haritalar bulunamadı.")
                }
            }
        }

        // --- Ekran Okuma / Özetleme ---
        if (cleaned.contains("ekranı özetle") || cleaned.contains("ekrani ozetle")) return null
        if (cleaned.contains("ekranda ne var") || cleaned.contains("ekranı oku") || cleaned.contains("ekrani oku")) {
            if (acc == null) return notify(rawInput, "Erişilebilirlik kapalı.")
            return notify(rawInput, acc.describeScreen())
        }

        // --- LIVE Modu Kapatma ---
        if (cleaned.contains("live kapat") || cleaned.contains("uyku moduna") || cleaned.contains("sessiz ol")) {
            JarvisVoiceService.enterSleepMode()
            return notify(rawInput, "Uyku moduna geçildi.")
        }

        // --- Uygulama Kapatma ---
        if (cleaned == "kapat" || cleaned == "açma kapat" || cleaned == "acma kapat" ||
            cleaned.contains("uygulamayı kapat") || cleaned.contains("uygulamayi kapat")) {
            if (acc == null) return notify(rawInput, "Erişilebilirlik kapalı.")
            sendMediaKey(context, KeyEvent.KEYCODE_MEDIA_PAUSE)
            acc.closeCurrentApp()
            return notify(rawInput, "Kapatılıyor.")
        }

        // --- Akıllı Bölge + Öğe Tıklama ("sağ üstteki shorts videosunu aç") ---
        val hasSpatial = cleaned.contains("sağ") || cleaned.contains("sag") ||
            cleaned.contains("sol") || cleaned.contains("üst") ||
            cleaned.contains("ust") || cleaned.contains("alt") || cleaned.contains("orta")
        if (hasSpatial && (cleaned.contains("dokun") || cleaned.contains("tıkla") || cleaned.contains("tikla") ||
                cleaned.contains("aç") || cleaned.contains("ac") || cleaned.contains("bas") ||
                cleaned.contains("short") || cleaned.contains("video"))) {
            if (acc == null) return notify(rawInput, "Erişilebilirlik kapalı.")
            val ok = acc.tapSmartByRegion(cleaned)
            return notify(rawInput, if (ok) "Açılıyor." else "Bulunamadı.")
        }

        // --- Medya Kontrol ---
        if (cleaned == "durdur" || cleaned.contains("videoyu durdur") || cleaned.contains("müziği durdur")) {
            sendMediaKey(context, KeyEvent.KEYCODE_MEDIA_PAUSE)
            return notify(rawInput, "Durduruldu.")
        }
        if (cleaned == "oynat" || cleaned == "devam et" || cleaned.contains("videoyu başlat")) {
            sendMediaKey(context, KeyEvent.KEYCODE_MEDIA_PLAY)
            return notify(rawInput, "Devam ediyor.")
        }
        if (cleaned.contains("sonraki video") || cleaned.contains("sonraki şarkı") || cleaned == "geç") {
            sendMediaKey(context, KeyEvent.KEYCODE_MEDIA_NEXT)
            return notify(rawInput, "Sonrakine geçildi.")
        }

        // --- Fener & Ses ---
        if (cleaned.contains("fener") || cleaned.contains("flaş") || cleaned.contains("flas")) {
            val on = cleaned.contains("aç") || cleaned.contains("ac") || cleaned.contains("yak")
            return notify(rawInput, toggleFlashlight(context, on))
        }
        if (cleaned.contains("sesi aç") || cleaned.contains("sesi ac") || cleaned.contains("ses yükselt")) {
            adjustVolume(context, AudioManager.ADJUST_RAISE)
            return notify(rawInput, "Ses açıldı.")
        }
        if (cleaned.contains("sesi kıs") || cleaned.contains("sesi kis") || cleaned.contains("ses azalt")) {
            adjustVolume(context, AudioManager.ADJUST_LOWER)
            return notify(rawInput, "Ses kısıldı.")
        }
        if (cleaned.contains("sessize al") || cleaned.contains("sesi kapat")) {
            adjustVolume(context, AudioManager.ADJUST_MUTE)
            return notify(rawInput, "Sessize alındı.")
        }

        // --- Spotify Arama & Çalma ---
        val spotifyRes = handleSpotify(context, cleaned, acc)
        if (spotifyRes != null) return notify(rawInput, spotifyRes)

        // --- WhatsApp Tek Hamle Mesaj ("whatsapp'tan burak'a selam yaz") ---
        val waRes = handleWhatsAppMessage(context, cleaned, acc)
        if (waRes != null) return notify(rawInput, waRes)

        // --- Sohbet İçindeyken Göz Önünde Hızlı Yaz & Gönder ("selam yaz gönder") ---
        val quickSendRx = Regex("""^(?:mesaj\s+|yaz\s+)?(.+?)\s+(?:yaz\s+gönder|yaz\s+gonder|gönder|gonder)$""")
        val quickSendMatch = quickSendRx.find(cleaned)
        if (quickSendMatch != null && acc != null) {
            val msg = quickSendMatch.groupValues[1].trim()
            if (msg.isNotBlank() && acc.typeAndSendMessage(msg)) {
                return notify(rawInput, "Gönderildi: $msg")
            }
        }
        if (cleaned == "gönder" || cleaned == "gonder") {
            if (acc != null && acc.clickSendButton()) return notify(rawInput, "Gönderildi.")
        }

        // --- SMS & Telefon Arama ---
        val smsRes = handleSms(context, cleaned)
        if (smsRes != null) return notify(rawInput, smsRes)
        val callRes = handlePhoneCall(context, cleaned)
        if (callRes != null) return notify(rawInput, callRes)

        // --- YouTube Arama (+ İlk Video) ---
        val openFirstVideo = Regex("""(ilk\s+video\w*|ilkini|birinci\s+video\w*)\s*(aç|ac|oynat)?""").containsMatchIn(cleaned)
        val isYouTubeSearch = cleaned.contains("youtube") || cleaned.contains("arama yerine") ||
            (cleaned.contains("ara") && openFirstVideo)
        if (isYouTubeSearch && (cleaned.contains("arama") || cleaned.contains("yaz") || cleaned.contains("ara") || openFirstVideo)) {
            val query = extractCleanYouTubeQuery(cleaned)
            if (query.isNotBlank()) {
                if (acc != null) {
                    launchApp(context, "com.google.android.youtube")
                    acc.searchOnYouTube(query, openFirstVideo = openFirstVideo, initialDelayMs = 1100L)
                    return notify(rawInput, if (openFirstVideo) "YouTube: '$query' ilk video açılıyor." else "YouTube: '$query' aranıyor.")
                } else {
                    context.startActivity(Intent(Intent.ACTION_SEARCH).apply {
                        setPackage("com.google.android.youtube")
                        putExtra("query", query)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    })
                    return notify(rawInput, "YouTube'da '$query' aranıyor.")
                }
            }
        }

        if (openFirstVideo) {
            if (acc == null) return notify(rawInput, "Erişilebilirlik kapalı.")
            return notify(rawInput, if (acc.clickFirstYouTubeVideo()) "İlk video açılıyor." else "Video bulunamadı.")
        }

        // --- Chrome Arama ---
        if (cleaned.contains("chrome") && (cleaned.contains("ara") || cleaned.contains("yaz"))) {
            val query = cleaned
                .replace(Regex("""\b(chrome|chromu|aç|ac|gir|arama yerine|araya|ara|yaz|ve)\b"""), " ")
                .replace(Regex("""\s+"""), " ")
                .trim()
            if (query.isNotBlank()) {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=" + Uri.encode(query))).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                })
                return notify(rawInput, "Chrome'da '$query' aranıyor.")
            }
        }

        // --- Uygulama Aç / Gir / Başlat (TÜM Türkçe eklerle & TÜM uygulamalar!) ---
        val openVerbFound = openVerbs.firstOrNull { cleaned.endsWith(" $it") || cleaned == it }
        if (openVerbFound != null && cleaned != openVerbFound) {
            val rawApp = cleaned.removeSuffix(openVerbFound).trim()
            if (rawApp.contains("ayar")) {
                context.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return notify(rawInput, "Ayarlar açılıyor.")
            }
            if (rawApp.contains("kamera")) {
                context.startActivity(Intent("android.media.action.STILL_IMAGE_CAMERA").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return notify(rawInput, "Kamera açılıyor.")
            }
            val knownPkg = appPackages.entries.firstOrNull { TurkishText.matches(it.key, rawApp) || rawApp.contains(it.key) }?.value
            if (knownPkg != null && launchApp(context, knownPkg)) {
                return notify(rawInput, "$rawApp açılıyor.")
            }
            val dynPkg = findInstalledAppByName(context, rawApp)
            if (dynPkg != null && launchApp(context, dynPkg)) {
                return notify(rawInput, "$rawApp açılıyor.")
            }
        }

        // --- Ekrana Yazı Yaz ---
        val typeMatch = Regex("""^(?:ekrana|arama yerine|yazı yerine)?\s*(.+?)\s+yaz$""").find(cleaned)
        if (typeMatch != null) {
            if (acc == null) return notify(rawInput, "Erişilebilirlik kapalı.")
            val txt = typeMatch.groupValues[1].trim()
            val ok = acc.typeIntoFocusedOrFirstInput(txt, submit = false)
            return notify(rawInput, if (ok) "Yazıldı: $txt" else "Yazı alanı bulunamadı.")
        }

        // --- Türkçe Akıllı Tıklama ("burağa tıkla" -> "Burak") ---
        val clickVerb = listOf("tıkla", "tikla", "dokun", "bas").firstOrNull { cleaned.endsWith(it) }
        if (clickVerb != null) {
            if (acc == null) return notify(rawInput, "Erişilebilirlik kapalı.")
            val label = cleaned.removeSuffix(clickVerb).trim()
            if (label.isNotBlank()) {
                val ok = acc.clickByTextTurkish(label)
                return notify(rawInput, if (ok) "'$label' tıklandı." else "'$label' bulunamadı.")
            }
        }

        // --- Gezinme ---
        if (cleaned.contains("geri git") || cleaned == "geri") {
            acc?.goBack(); return notify(rawInput, "Geri.")
        }
        if (cleaned.contains("ana ekran")) {
            acc?.goHome(); return notify(rawInput, "Ana ekran.")
        }
        if (cleaned.contains("aşağı kaydır") || cleaned.contains("asagi kaydir")) {
            acc?.swipe(down = true); return notify(rawInput, "Aşağı kaydırıldı.")
        }
        if (cleaned.contains("yukarı kaydır") || cleaned.contains("yukari kaydir")) {
            acc?.swipe(down = false); return notify(rawInput, "Yukarı kaydırıldı.")
        }
        if (cleaned.contains("bildirimler")) {
            acc?.openNotifications(); return notify(rawInput, "Bildirimler.")
        }
        if (cleaned.contains("son uygulamalar")) {
            acc?.openRecents(); return notify(rawInput, "Son uygulamalar.")
        }

        return null
    }

    private fun handleSpotify(
        context: Context,
        cleaned: String,
        acc: JarvisAccessibilityService?
    ): String? {
        val isSpotify = cleaned.contains("spotify") || cleaned.contains("müzik aç") ||
            cleaned.contains("muzik ac") || cleaned.contains("şarkı aç") || cleaned.contains("sarki ac")
        if (!isSpotify) return null

        val query = cleaned
            .replace(Regex("""\b(spotify|spotify'a|spotify'da|gir|aç|ac|müzik|muzik|şarkı|sarki|ara|çal|cal|oynat|ve)\b"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()

        if (query.isBlank()) {
            return if (launchApp(context, "com.spotify.music")) "Spotify açılıyor." else "Spotify bulunamadı."
        }

        return try {
            val intent = Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH).apply {
                setPackage("com.spotify.music")
                putExtra(SearchManager.QUERY, query)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            acc?.scheduleSpotifyPlayTopResult(delayMs = 1500L)
            "Spotify'da '$query' çalınıyor."
        } catch (_: Exception) {
            try {
                val uri = Uri.parse("spotify:search:" + Uri.encode(query))
                context.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                acc?.scheduleSpotifyPlayTopResult(delayMs = 1500L)
                "Spotify'da '$query' aranıyor."
            } catch (_: Exception) {
                "Spotify açılamadı."
            }
        }
    }

    private fun handleAlarmOrTimer(context: Context, cleaned: String): String? {
        if (cleaned.contains("zamanlayıcı") || cleaned.contains("zamanlayici") || cleaned.contains("sayaç") || cleaned.contains("sayac")) {
            val m = Regex("""(\d+)\s*(dakika|dk|saniye|sn|saat)""").find(cleaned) ?: return null
            val num = m.groupValues[1].toIntOrNull() ?: return null
            val unit = m.groupValues[2]
            val seconds = when {
                unit.startsWith("saat") -> num * 3600
                unit.startsWith("d") -> num * 60
                else -> num
            }
            val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
                putExtra(AlarmClock.EXTRA_LENGTH, seconds)
                putExtra(AlarmClock.EXTRA_SKIP_UI, false)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            return "$num $unit zamanlayıcı kuruldu."
        }

        if (cleaned.contains("alarm")) {
            val m = Regex("""(\d{1,2})[:.\s](\d{2})""").find(cleaned) ?: return null
            val hour = m.groupValues[1].toIntOrNull() ?: return null
            val min = m.groupValues[2].toIntOrNull() ?: return null
            if (hour !in 0..23 || min !in 0..59) return null
            val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
                putExtra(AlarmClock.EXTRA_HOUR, hour)
                putExtra(AlarmClock.EXTRA_MINUTES, min)
                putExtra(AlarmClock.EXTRA_SKIP_UI, false)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            return String.format("%02d:%02d alarmı kuruldu.", hour, min)
        }
        return null
    }

    private fun extractCleanYouTubeQuery(cleaned: String): String {
        var q = cleaned
        q = q.replace(Regex("""\b(ve\s+)?(ilk\s+video\w*|ilkini|birinci\s+video\w*)\s*(aç|ac|oynat|tıkla|tikla)?\b.*"""), "")
        q = q.replace(Regex("""^.*?(?:arama yerine|arama kutusuna|arama çubuğuna|youtubeda|youtube'da)\s*"""), "")
        q = q.replace(Regex("""\b(youtube|youtube'u|youtube'a|aç|ac|gir)\b"""), " ")
        q = q.replace(Regex("""\s+(yaz|ara|arattır|oynat)$"""), "")
        return q.replace(Regex("""\s+"""), " ").trim()
    }

    private fun handleWhatsAppMessage(
        context: Context,
        cleaned: String,
        acc: JarvisAccessibilityService?
    ): String? {
        if (!cleaned.contains("whatsapp") && !cleaned.contains("vatsap") && !cleaned.contains("watsap")) {
            return null
        }
        val rx = Regex("""(?:whatsapp|vatsap|watsap)(?:'tan|tan|ten|dan|den)?\s+(?:mesaj\s+)?(.+?)(?:'ye|'ya|'e|'a|ye|ya)?\s+(.+?)\s*(?:yaz|gönder|gonder|at)$""")
        val m = rx.find(cleaned) ?: return null
        val contactName = m.groupValues[1].trim()
        val messageText = m.groupValues[2].trim()
        if (contactName.isBlank() || messageText.isBlank()) return null

        val number = findContactNumber(context, contactName)
            ?: return "Rehberde '$contactName' bulunamadı."

        val intl = normalizePhoneForWhatsApp(number)
        val url = "https://api.whatsapp.com/send?phone=$intl&text=${Uri.encode(messageText)}"
        return try {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                setPackage("com.whatsapp")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            })
            acc?.scheduleClickWhatsAppSend(delayMs = 1100L)
            "WhatsApp: '$contactName' -> $messageText"
        } catch (_: Exception) {
            "WhatsApp açılamadı."
        }
    }

    private fun handleSms(context: Context, cleaned: String): String? {
        if (!cleaned.contains("sms")) return null
        val rx = Regex("""(?:sms\s+)?(.+?)(?:'ye|'ya|'e|'a|ye|ya)?\s+sms(?:le)?\s+(.+?)\s*(?:yaz|gönder|gonder|at)$""")
        val m = rx.find(cleaned) ?: return null
        val contactName = m.groupValues[1].trim()
        val messageText = m.groupValues[2].trim()
        val number = findContactNumber(context, contactName) ?: return "Rehberde '$contactName' bulunamadı."
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.SEND_SMS) != PackageManager.PERMISSION_GRANTED) {
            return "SMS izni yok."
        }
        return try {
            @Suppress("DEPRECATION")
            SmsManager.getDefault().sendTextMessage(number, null, messageText, null, null)
            "SMS gönderildi."
        } catch (_: Exception) {
            "SMS gönderilemedi."
        }
    }

    private fun handlePhoneCall(context: Context, cleaned: String): String? {
        if (cleaned.contains("arama yerine") || cleaned.contains("youtube") ||
            cleaned.contains("chrome") || cleaned.contains("spotify")) return null
        if (!cleaned.endsWith("ara")) return null
        val target = cleaned.removeSuffix("ara").trim()
        if (target.isBlank()) return null

        val digitsOnly = target.replace(Regex("""[^0-9+]"""), "")
        val number = if (digitsOnly.length >= 7) digitsOnly else {
            findContactNumber(context, target) ?: return "Rehberde '$target' bulunamadı."
        }
        val canDirect = ContextCompat.checkSelfPermission(context, Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED
        context.startActivity(Intent(if (canDirect) Intent.ACTION_CALL else Intent.ACTION_DIAL, Uri.parse("tel:$number")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        })
        return "'$target' aranıyor."
    }

    private fun findContactNumber(context: Context, queryName: String): String? {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) return null
        val cursor = context.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER),
            null, null, null
        )
        cursor?.use { c ->
            val nameIdx = c.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
            val numIdx = c.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
            while (c.moveToNext()) {
                val name = c.getString(nameIdx) ?: continue
                val num = c.getString(numIdx) ?: continue
                if (TurkishText.matches(name, queryName)) return num
            }
        }
        return null
    }

    private fun normalizePhoneForWhatsApp(raw: String): String {
        var digits = raw.replace(Regex("""[^0-9]"""), "")
        if (digits.startsWith("0") && digits.length == 11) digits = "9$digits"
        else if (digits.length == 10 && digits.startsWith("5")) digits = "90$digits"
        return digits
    }

    private fun toggleFlashlight(context: Context, on: Boolean): String {
        return try {
            val cm = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val id = cm.cameraIdList.firstOrNull() ?: return "Flaş yok."
            cm.setTorchMode(id, on)
            if (on) "Fener açıldı." else "Fener kapatıldı."
        } catch (_: Exception) { "Fener hatası." }
    }

    private fun adjustVolume(context: Context, direction: Int) {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        am.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, AudioManager.FLAG_SHOW_UI)
    }

    private fun sendMediaKey(context: Context, keyCode: Int) {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
    }

    private fun findInstalledAppByName(context: Context, name: String): String? {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) }
        val apps = pm.queryIntentActivities(intent, 0)
        for (info in apps) {
            val label = info.loadLabel(pm).toString()
            if (TurkishText.matches(label, name)) return info.activityInfo.packageName
        }
        return null
    }

    private fun launchApp(context: Context, packageName: String): Boolean {
        val intent = context.packageManager.getLaunchIntentForPackage(packageName) ?: return false
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        return true
    }

    private fun notify(command: String, reply: String): String {
        if (reply.isNotBlank()) onCommandListener?.invoke(command, reply)
        return reply
    }
}
