package com.jarvis.tr

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

class JarvisAccessibilityService : AccessibilityService() {

    companion object {
        var instance: JarvisAccessibilityService? = null
            private set
    }

    private val handler = Handler(Looper.getMainLooper())

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    override fun onDestroy() {
        super.onDestroy()
        if (instance == this) instance = null
    }

    /**
     * Aktif ekrandaki tüm anlamlı metin ve butonları okuyup özetler.
     */
    fun describeScreen(): String {
        val root = rootInActiveWindow ?: return "Ekran okunamadı."
        val pkg = root.packageName?.toString() ?: ""
        val appLabel = when {
            pkg.contains("youtube") -> "YouTube"
            pkg.contains("whatsapp") -> "WhatsApp"
            pkg.contains("chrome") -> "Chrome"
            pkg.contains("instagram") -> "Instagram"
            pkg.contains("spotify") -> "Spotify"
            pkg.contains("jarvis") -> "Jarvis"
            pkg.contains("launcher") -> "Ana ekran"
            else -> "açık uygulama"
        }

        val items = mutableListOf<String>()
        fun collect(node: AccessibilityNodeInfo?) {
            if (node == null || items.size >= 14) return
            val label = (node.text?.toString() ?: node.contentDescription?.toString() ?: "").trim()
            if (label.length in 2..60 && (node.isClickable || !node.text.isNullOrBlank())) {
                if (items.none { it.equals(label, ignoreCase = true) }) {
                    items.add(label)
                }
            }
            for (i in 0 until node.childCount) collect(node.getChild(i))
        }
        collect(root)

        return if (items.isEmpty()) {
            "$appLabel açık, yazı bulunamadı."
        } else {
            "$appLabel açık: ${items.joinToString(", ")}."
        }
    }

    /**
     * Bölge + anahtar kelimeye göre ekrandaki en doğru öğeyi bulup tıklar!
     * Örn: "sağ üstteki shorts videosunu aç" -> sağ üst bölgedeki Shorts / video kartına tıklar.
     */
    fun tapSmartByRegion(command: String): Boolean {
        val m = resources.displayMetrics
        val w = m.widthPixels.toFloat()
        val h = m.heightPixels.toFloat()

        val hasLeft = command.contains("sol")
        val hasRight = command.contains("sağ") || command.contains("sag")
        val hasTop = command.contains("üst") || command.contains("ust")
        val hasBottom = command.contains("alt")

        val minX = if (hasRight) w * 0.45f else 0f
        val maxX = if (hasLeft) w * 0.55f else w
        val minY = if (hasBottom) h * 0.50f else h * 0.08f
        val maxY = if (hasTop) h * 0.55f else h * 0.94f

        val targetX = when {
            hasLeft -> w * 0.25f
            hasRight -> w * 0.75f
            else -> w * 0.50f
        }
        val targetY = when {
            hasTop -> h * 0.27f
            hasBottom -> h * 0.78f
            else -> h * 0.50f
        }

        val wantsShorts = command.contains("short") || command.contains("şort")
        val wantsVideo = command.contains("video")

        val root = rootInActiveWindow
        if (root != null) {
            data class Scored(val score: Int, val node: AccessibilityNodeInfo)
            val candidates = mutableListOf<Scored>()

            fun collect(node: AccessibilityNodeInfo?) {
                if (node == null) return
                val rect = Rect()
                node.getBoundsInScreen(rect)
                val cx = rect.exactCenterX()
                val cy = rect.exactCenterY()

                if (node.isClickable && rect.width() > 60 && rect.height() > 50 &&
                    cx in minX..maxX && cy in minY..maxY) {
                    val label = ((node.text?.toString() ?: "") + " " +
                        (node.contentDescription?.toString() ?: "") + " " +
                        (node.viewIdResourceName ?: "")).lowercase(TurkishText.trLocale)

                    var score = 0
                    if (wantsShorts && (label.contains("short") || label.contains("reel"))) score += 100
                    if (wantsVideo && (label.contains("video") || label.contains("thumbnail") ||
                            label.contains("dakika") || label.contains("görüntüleme") ||
                            label.contains("izlenme") || label.contains("önce"))) score += 60
                    // Hedef merkeze yakınlık bonusu
                    val dist = kotlin.math.abs(cx - targetX) + kotlin.math.abs(cy - targetY)
                    score += ((w + h - dist) / 40f).toInt()
                    // Çok dev kapsayıcıları cezalandır
                    if (rect.width() > w * 0.92f && rect.height() > h * 0.6f) score -= 120
                    candidates.add(Scored(score, node))
                }
                for (i in 0 until node.childCount) collect(node.getChild(i))
            }
            collect(root)

            val best = candidates.maxByOrNull { it.score }?.node
            if (best != null && clickNodeOrParent(best)) return true
        }

        // Fallback: doğrudan hesaplanan koordinata dokun
        return tap(targetX, targetY)
    }

    /**
     * Türkçe ek ve ünsüz yumuşaması destekli tıklama!
     * Örn: "burağa tıkla" -> ekrandaki "Burak" sohbetine tıklar.
     */
    fun clickByTextTurkish(rawLabel: String): Boolean {
        val root = rootInActiveWindow ?: return false
        var matched: AccessibilityNodeInfo? = null

        fun search(node: AccessibilityNodeInfo?) {
            if (node == null || matched != null) return
            val text = node.text?.toString() ?: ""
            val desc = node.contentDescription?.toString() ?: ""
            if (TurkishText.matches(text, rawLabel) || TurkishText.matches(desc, rawLabel)) {
                matched = node
                return
            }
            for (i in 0 until node.childCount) search(node.getChild(i))
        }
        search(root)
        return matched?.let { clickNodeOrParent(it) } ?: false
    }

    /**
     * WhatsApp veya herhangi bir sohbet kutusuna göz önünde hızlıca yazar ve Gönder'e basar!
     */
    fun typeAndSendMessage(text: String): Boolean {
        val root = rootInActiveWindow ?: return false
        val input = findEditableNode(root) ?: return false
        input.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        val typed = input.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        handler.postDelayed({ clickSendButton() }, 220L)
        return typed
    }

    fun clickSendButton(): Boolean {
        val root = rootInActiveWindow ?: return false
        val waSend = root.findAccessibilityNodeInfosByViewId("com.whatsapp:id/send")?.firstOrNull()
        if (waSend != null) return clickNodeOrParent(waSend)

        val igSend = root.findAccessibilityNodeInfosByViewId("com.instagram.android:id/row_thread_composer_button_send")?.firstOrNull()
        if (igSend != null) return clickNodeOrParent(igSend)

        return clickByTextTurkish("gönder") || clickByTextTurkish("send")
    }

    fun scheduleClickWhatsAppSend(delayMs: Long = 1000L) {
        handler.postDelayed({
            if (!clickSendButton()) {
                handler.postDelayed({ clickSendButton() }, 700L)
            }
        }, delayMs)
    }

    fun closeCurrentApp(): Boolean {
        val ok = performGlobalAction(GLOBAL_ACTION_RECENTS)
        if (!ok) return goHome()
        handler.postDelayed({
            val m = resources.displayMetrics
            val x = m.widthPixels * 0.5f
            val path = Path().apply {
                moveTo(x, m.heightPixels * 0.55f)
                lineTo(x, m.heightPixels * 0.12f)
            }
            val gesture = GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path, 0, 220))
                .build()
            dispatchGesture(gesture, null, null)
            handler.postDelayed({ goHome() }, 250L)
        }, 380L)
        return true
    }

    fun searchOnYouTube(query: String, openFirstVideo: Boolean, initialDelayMs: Long = 1100L) {
        handler.postDelayed({
            val root = rootInActiveWindow ?: return@postDelayed
            val existingInput = findEditableNode(root)
            if (existingInput != null) {
                setTextAndSubmit(existingInput, query, submit = true)
                if (openFirstVideo) scheduleClickFirstYouTubeVideo(delayMs = 1900L)
                return@postDelayed
            }
            val searchBtn = findNodeByKeywords(root, listOf("ara", "search", "arama"))
            if (searchBtn != null) {
                clickNodeOrParent(searchBtn)
                handler.postDelayed({
                    val newRoot = rootInActiveWindow ?: return@postDelayed
                    val inputNode = findEditableNode(newRoot)
                    if (inputNode != null) {
                        setTextAndSubmit(inputNode, query, submit = true)
                        if (openFirstVideo) scheduleClickFirstYouTubeVideo(delayMs = 1900L)
                    }
                }, 550L)
            }
        }, initialDelayMs)
    }

    fun scheduleClickFirstYouTubeVideo(delayMs: Long = 900L) {
        handler.postDelayed({
            if (!clickFirstYouTubeVideo()) {
                handler.postDelayed({ clickFirstYouTubeVideo() }, 1300L)
            }
        }, delayMs)
    }

    fun clickFirstYouTubeVideo(): Boolean {
        val root = rootInActiveWindow ?: return false
        val screenH = resources.displayMetrics.heightPixels
        val candidates = mutableListOf<Pair<Int, AccessibilityNodeInfo>>()

        fun collect(node: AccessibilityNodeInfo?) {
            if (node == null) return
            val rect = Rect()
            node.getBoundsInScreen(rect)
            val viewId = node.viewIdResourceName?.lowercase() ?: ""
            val desc = node.contentDescription?.toString()?.lowercase() ?: ""
            val looksLikeVideoRow =
                (rect.top > (screenH * 0.14).toInt() &&
                    rect.bottom < (screenH * 0.90).toInt() &&
                    rect.height() > (screenH * 0.10).toInt() &&
                    node.isClickable &&
                    (viewId.contains("video") || viewId.contains("thumbnail") ||
                        desc.contains("dakika") || desc.contains("minute") ||
                        desc.contains("görüntüleme") || desc.contains("view") ||
                        desc.contains("önce") || desc.contains("ago") ||
                        desc.contains("shorts")))
            if (looksLikeVideoRow) candidates.add(rect.top to node)
            for (i in 0 until node.childCount) collect(node.getChild(i))
        }
        collect(root)
        val best = candidates.minByOrNull { it.first }?.second
        if (best != null) return clickNodeOrParent(best)
        return tap(resources.displayMetrics.widthPixels * 0.5f, screenH * 0.30f)
    }

    fun scheduleSpotifyPlayTopResult(delayMs: Long = 1600L) {
        handler.postDelayed({
            val root = rootInActiveWindow ?: return@postDelayed
            val playBtn = findNodeByKeywords(root, listOf("çal", "oynat", "play"))
            if (playBtn != null) {
                clickNodeOrParent(playBtn)
                return@postDelayed
            }
            // Yoksa ilk sonucu tıkla
            tap(resources.displayMetrics.widthPixels * 0.45f, resources.displayMetrics.heightPixels * 0.28f)
        }, delayMs)
    }

    fun typeIntoFocusedOrFirstInput(text: String, submit: Boolean = false): Boolean {
        val root = rootInActiveWindow ?: return false
        val target = findEditableNode(root) ?: return false
        return setTextAndSubmit(target, text, submit)
    }

    private fun setTextAndSubmit(node: AccessibilityNodeInfo, text: String, submit: Boolean): Boolean {
        node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        val typed = node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        if (submit) {
            handler.postDelayed({
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    node.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
                }
            }, 260L)
        }
        return typed
    }

    fun swipe(down: Boolean): Boolean {
        val metrics = resources.displayMetrics
        val x = metrics.widthPixels / 2f
        val startY = if (down) metrics.heightPixels * 0.75f else metrics.heightPixels * 0.25f
        val endY = if (down) metrics.heightPixels * 0.25f else metrics.heightPixels * 0.75f
        val path = Path().apply {
            moveTo(x, startY)
            lineTo(x, endY)
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 260))
            .build()
        return dispatchGesture(gesture, null, null)
    }

    fun tap(x: Float, y: Float): Boolean {
        val path = Path().apply { moveTo(x, y) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 65))
            .build()
        return dispatchGesture(gesture, null, null)
    }

    fun goBack(): Boolean = performGlobalAction(GLOBAL_ACTION_BACK)
    fun goHome(): Boolean = performGlobalAction(GLOBAL_ACTION_HOME)
    fun openRecents(): Boolean = performGlobalAction(GLOBAL_ACTION_RECENTS)
    fun openNotifications(): Boolean = performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
    fun takeScreenshot(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) performGlobalAction(GLOBAL_ACTION_TAKE_SCREENSHOT) else false
    fun lockScreen(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN) else false
    fun powerDialog(): Boolean = performGlobalAction(GLOBAL_ACTION_POWER_DIALOG)

    private fun clickNodeOrParent(node: AccessibilityNodeInfo): Boolean {
        var current: AccessibilityNodeInfo? = node
        while (current != null) {
            if (current.isClickable) return current.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            current = current.parent
        }
        return node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
    }

    private fun findEditableNode(root: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (root == null) return null
        if (root.isEditable || root.className?.contains("EditText") == true) return root
        for (i in 0 until root.childCount) {
            val found = findEditableNode(root.getChild(i))
            if (found != null) return found
        }
        return null
    }

    private fun findNodeByKeywords(root: AccessibilityNodeInfo?, keywords: List<String>): AccessibilityNodeInfo? {
        if (root == null) return null
        val text = root.text?.toString()?.lowercase(TurkishText.trLocale) ?: ""
        val desc = root.contentDescription?.toString()?.lowercase(TurkishText.trLocale) ?: ""
        if (keywords.any { text.contains(it) || desc.contains(it) }) return root
        for (i in 0 until root.childCount) {
            val found = findNodeByKeywords(root.getChild(i), keywords)
            if (found != null) return found
        }
        return null
    }
}
