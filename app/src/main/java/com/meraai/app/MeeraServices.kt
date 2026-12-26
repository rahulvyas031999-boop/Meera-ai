package com.meraai.app

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.accessibilityservice.AccessibilityService.ScreenshotResult
import android.accessibilityservice.AccessibilityService.TakeScreenshotCallback
import java.util.concurrent.CopyOnWriteArrayList

data class NotifItem(val pkg: String, val title: String, val text: String, val time: Long)
data class NotifReplyAction(
    val pkg: String,
    val title: String,
    val text: String,
    val actionIntent: android.app.PendingIntent,
    val remoteInputs: Array<android.app.RemoteInput>,
    val time: Long
)
data class ScreenElement(val id: Int, val label: String, val kind: String, val bounds: Rect)

class MeeraNotificationService : NotificationListenerService() {
    companion object {
        @Volatile var instance: MeeraNotificationService? = null
            private set
        val recentNotifs = CopyOnWriteArrayList<NotifItem>()
        private val replyActions = java.util.concurrent.ConcurrentHashMap<String, NotifReplyAction>()
        @Volatile var lastAnnouncedTime = 0L
        @Volatile var lastNotifIsGroup = false
        @Volatile private var lastNotifKey = ""
        @Volatile private var lastSelfReplyText = ""
        @Volatile var onIncomingMessage: ((String, String, String) -> Unit)? = null

        /** Syncs unread notifications ALREADY sitting in Android's status bar (even if they arrived before Meera opened) */
        fun syncActiveNotifications() {
            val svc = instance ?: return
            try {
                val activeList = svc.activeNotifications ?: return
                val sorted = activeList.sortedBy { it.postTime }
                for (sbn in sorted) {
                    val pkg = sbn.packageName ?: continue
                    if (pkg == svc.packageName || pkg == "android" || pkg == "com.android.systemui") continue
                    val n = sbn.notification ?: continue
                    val ex = n.extras ?: continue
                    val title = ex.getCharSequence("android.title")?.toString()?.trim().orEmpty()
                    val text = ex.getCharSequence("android.text")?.toString()?.trim().orEmpty()
                    val lowText = text.lowercase()
                    if (title.isBlank() && text.isBlank()) continue
                    if (lowText.contains("checking for new messages") || lowText.contains("messages from") || lowText.contains("new messages")) continue

                    val already = recentNotifs.any { it.pkg == pkg && it.title == title && it.text == text }
                    if (!already) {
                        recentNotifs.add(NotifItem(pkg, title, text, sbn.postTime.takeIf { it > 0L } ?: System.currentTimeMillis()))
                        while (recentNotifs.size > 30) recentNotifs.removeAt(0)
                    }
                    val actions = n.actions
                    if (actions != null) {
                        for (act in actions) {
                            val ris = act.remoteInputs
                            val pi = act.actionIntent
                            if (!ris.isNullOrEmpty() && pi != null) {
                                val item = NotifReplyAction(pkg, title, text, pi, ris, sbn.postTime)
                                val curLatest = replyActions["latest"]
                                if (curLatest == null || item.time >= curLatest.time) {
                                    replyActions["latest"] = item
                                }
                                if (title.isNotBlank()) {
                                    replyActions[title.lowercase()] = item
                                }
                                break
                            }
                        }
                    }
                }
            } catch (_: Exception) {}
        }

        fun getLatestSummary(appFilter: String = ""): String {
            syncActiveNotifications()
            val f = appFilter.trim().lowercase()
            val pool = when {
                f.contains("whatsapp") || f.contains("व्हाट्सएप") || f.contains("व्हाट्सऐप") ->
                    recentNotifs.filter { it.pkg.contains("whatsapp", ignoreCase = true) }
                f.isNotBlank() && f != "all" && f != "सभी" ->
                    recentNotifs.filter { it.pkg.contains(f, ignoreCase = true) || it.title.contains(f, ignoreCase = true) }
                else -> recentNotifs.toList()
            }
            if (pool.isEmpty()) {
                return if (f.contains("whatsapp") || f.contains("व्हाट्सएप")) {
                    "Abhi WhatsApp par koi naya unread notification nahi hai."
                } else {
                    "Abhi koi naya notification nahi hai."
                }
            }
            val dedup = LinkedHashMap<String, NotifItem>()
            for (it in pool) {
                dedup["${it.pkg}|${it.title.lowercase()}|${it.text.lowercase()}"] = it
            }
            return dedup.values.toList().takeLast(10).reversed().joinToString("\n") { item ->
                val appTag = if (item.pkg.contains("whatsapp", ignoreCase = true)) "WhatsApp" else item.pkg.substringAfterLast('.')
                val canReply = replyActions.containsKey(item.title.lowercase())
                val replyHint = if (canReply) " [DirectReply:OK]" else ""
                "• [$appTag | ${item.title}]: ${item.text}$replyHint"
            }
        }

        fun getLatestMessageFrom(senderQuery: String): Pair<String, String>? {
            syncActiveNotifications()
            val q = senderQuery.trim().lowercase()
            if (q.isBlank() || q == "all" || q == "latest") {
                val hit = recentNotifs.lastOrNull { it.pkg.contains("whatsapp", ignoreCase = true) } ?: return null
                return hit.title to hit.text
            }
            val hit = recentNotifs.lastOrNull {
                it.pkg.contains("whatsapp", ignoreCase = true) &&
                    (it.title.lowercase().contains(q) || q.contains(it.title.lowercase()))
            }
            if (hit != null) return hit.title to hit.text
            val actHit = replyActions.entries.firstOrNull { (k, v) ->
                k != "latest" && (k.contains(q) || q.contains(k) || v.title.lowercase().contains(q))
            }?.value
            return actHit?.let { it.title to it.text }
        }

        fun getFreshUnreadAlert(): String {
            val latest = recentNotifs.lastOrNull() ?: return ""
            if (System.currentTimeMillis() - latest.time > 45_000L || latest.time <= lastAnnouncedTime) return ""
            lastAnnouncedTime = latest.time
            return "\n[NEW INCOMING NOTIFICATION just arrived from '${latest.title}': \"${latest.text}\". If appropriate, inform the user and ask if they want to reply using reply_whatsapp_notification.]"
        }

        fun replyToNotification(ctx: Context, senderQuery: String, replyText: String): Pair<Boolean, String> {
            syncActiveNotifications()
            val q = senderQuery.trim().lowercase()
            val target = if (q.isEmpty() || q == "latest" || q == "last" || q.contains("आखिरी") || q.contains("अभी")) {
                replyActions["latest"]
            } else {
                replyActions.entries.firstOrNull { (k, v) ->
                    k != "latest" && (k.contains(q) || q.contains(k) || v.title.lowercase().contains(q))
                }?.value
            } ?: return false to "Is naam ka koi active notification reply button nahi mila."

            return try {
                val fillIn = Intent().addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
                val bundle = Bundle()
                for (ri in target.remoteInputs) {
                    bundle.putCharSequence(ri.resultKey, replyText)
                }
                lastSelfReplyText = replyText.trim().lowercase()
                android.app.RemoteInput.addResultsToIntent(target.remoteInputs, fillIn, bundle)
                target.actionIntent.send(ctx.applicationContext, 0, fillIn)
                true to target.title
            } catch (e: Exception) {
                false to (e.message ?: "Reply intent fail hua")
            }
        }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val n = sbn?.notification ?: return
        val pkg = sbn.packageName ?: return
        if (pkg == packageName) return
        val ex = n.extras ?: return
        val title = ex.getCharSequence("android.title")?.toString()?.trim().orEmpty()
        val text = ex.getCharSequence("android.text")?.toString()?.trim().orEmpty()
        val lowText = text.lowercase()
        if (lowText.contains("checking for new messages") || lowText.contains("messages from")) return

        if (title.isNotBlank() || text.isNotBlank()) {
            recentNotifs.add(NotifItem(pkg, title, text, System.currentTimeMillis()))
            while (recentNotifs.size > 25) recentNotifs.removeAt(0)
            if (pkg.contains("whatsapp", ignoreCase = true)) {
                val isGrp = ex.getBoolean("android.isGroupConversation", false)
                val convTitle = ex.getCharSequence("android.conversationTitle")?.toString()?.trim().orEmpty()
                MeeraWhatsAppConnector.recordNotification(applicationContext, pkg, title, text, isGrp, convTitle)
            }

            val actions = n.actions
            if (actions != null) {
                for (act in actions) {
                    val ris = act.remoteInputs
                    val pi = act.actionIntent
                    if (!ris.isNullOrEmpty() && pi != null) {
                        val item = NotifReplyAction(pkg, title, text, pi, ris, System.currentTimeMillis())
                        replyActions["latest"] = item
                        if (title.isNotBlank()) replyActions[title.lowercase()] = item
                        val notifKey = "$pkg|$title|$text"
                        val isSelfEcho = lastSelfReplyText.isNotEmpty() && text.trim().lowercase() == lastSelfReplyText
                        if (pkg.contains("whatsapp") && notifKey != lastNotifKey && !isSelfEcho) {
                            lastNotifKey = notifKey
                            lastNotifIsGroup = ex.getBoolean("android.isGroupConversation", false)
                            onIncomingMessage?.invoke(pkg, title, text)
                        }
                        break
                    }
                }
            }
        }
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        instance = this
        syncActiveNotifications()
    }

    override fun onListenerDisconnected() {
        if (instance === this) instance = null
        super.onListenerDisconnected()
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {}
}

class MeeraAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile var instance: MeeraAccessibilityService? = null
            private set
        @Volatile var currentPackage: String = ""
            private set
    }

    private val lastElements = CopyOnWriteArrayList<ScreenElement>()

    fun clearCachedElements() { lastElements.clear() }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    fun waitForScreenSettle(timeoutMs: Long = 1200L): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        var lastFingerprint = ""
        var stableCount = 0
        while (System.currentTimeMillis() < deadline) {
            val root = rootInActiveWindow
            val currentFingerprint = root?.let { readScreenElements(15, updateCache = false) } ?: ""
            if (currentFingerprint == lastFingerprint) {
                stableCount++
                if (stableCount >= 2) return true
            } else {
                stableCount = 0
                lastFingerprint = currentFingerprint
            }
            try { Thread.sleep(250) } catch (_: Exception) { break }
        }
        return false
    }

    @androidx.annotation.RequiresApi(android.os.Build.VERSION_CODES.R)
    fun captureScreenshot(callback: (android.graphics.Bitmap?) -> Unit) {
        takeScreenshot(android.view.Display.DEFAULT_DISPLAY, java.util.concurrent.Executors.newSingleThreadExecutor(), object : TakeScreenshotCallback {
            override fun onSuccess(screenshot: ScreenshotResult) {
                val bitmap = android.graphics.Bitmap.wrapHardwareBuffer(screenshot.hardwareBuffer, screenshot.colorSpace)
                screenshot.hardwareBuffer.close()
                callback(bitmap)
            }
            override fun onFailure(errorCode: Int) { callback(null) }
        })
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        event?.packageName?.toString()?.let { if (it.isNotBlank()) currentPackage = it }
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    fun getActivePackage(): String {
        val rootPkg = rootInActiveWindow?.packageName?.toString().orEmpty()
        return if (rootPkg.isNotBlank()) rootPkg else currentPackage
    }

    /** Multi-Window root collector: active app + PiP / floating popups / system dialogs */
    private fun allInteractiveRoots(): List<AccessibilityNodeInfo> {
        val roots = ArrayList<AccessibilityNodeInfo>()
        val active = rootInActiveWindow
        if (active != null) roots.add(active)
        try {
            val winList = windows
            if (winList != null) {
                for (w in winList) {
                    val r = w.root ?: continue
                    val wPkg = r.packageName?.toString().orEmpty()
                    if (wPkg == packageName || wPkg == "com.android.systemui") continue
                    if (roots.none { it == r }) roots.add(r)
                }
            }
        } catch (_: Exception) {}
        return roots
    }

    /** Maya UN.java style: Read screen elements with #id numbers across active & floating windows */
    fun readScreenElements(maxItems: Int = 90, updateCache: Boolean = true): String {
        val roots = allInteractiveRoots()
        if (roots.isEmpty()) return ""
        val pkg = roots.first().packageName?.toString().orEmpty()
        val rawList = ArrayList<ScreenElement>()
        for (r in roots) {
            if (rawList.size >= maxItems) break
            collectElements(r, rawList, maxItems)
        }
        val truncated = rawList.size >= maxItems
        val sorted = rawList
            .sortedWith(compareBy({ it.bounds.top / 40 }, { it.bounds.left }))
            .mapIndexed { i, e -> e.copy(id = i + 1) }
        if (updateCache) {
            lastElements.clear()
            lastElements.addAll(sorted)
        }
        if (sorted.isEmpty()) return ""
        val dm = resources.displayMetrics
        val note = if (truncated)
            "\n[NOTE: list cut at $maxItems items, more elements may exist. Scroll or use look_at_screen_visually if something is missing.]"
        else ""
        return "Active App: $pkg\nScreen: ${dm.widthPixels}x${dm.heightPixels} px\n" +
            sorted.joinToString("\n") {
                "#${it.id} [${it.kind}] ${it.label} @${it.bounds.centerX()},${it.bounds.centerY()} ${it.bounds.width()}x${it.bounds.height()}"
            } + note
    }

    fun readScreenText(maxItems: Int = 200): String = readScreenElements(maxItems)

    private fun isGalleryOrMediaApp(pkg: String): Boolean {
        val low = pkg.lowercase()
        return listOf("gallery", "photos", "album", "media", "camera", "picker").any { low.contains(it) }
    }

    /** Bina text wali badi image (jaise ChatGPT ki banayi image, full-screen background ko chhodkar) */
    private fun isBigImage(node: AccessibilityNodeInfo): Boolean {
        if (node.childCount > 4) return false
        val r = Rect()
        node.getBoundsInScreen(r)
        val dm = resources.displayMetrics
        val notFullScreen = r.height() < (dm.heightPixels * 0.82).toInt()
        val inContentZone = r.centerY() in 180..(dm.heightPixels - 140)
        return r.width() >= 220 && r.height() >= 220 && notFullScreen && inContentZone
    }

    /** Recognizes Gallery/Album/Photos grid thumbnails (110px+ tiles) so Meera can see and tap every tile in a row */
    private fun isPhotoGridTile(node: AccessibilityNodeInfo, rect: Rect, resId: String, pkg: String): Boolean {
        val dm = resources.displayMetrics
        val inContentZone = rect.centerY() in 170..(dm.heightPixels - 150)
        if (!inContentZone) return false
        val notFullScreen = rect.width() < (dm.widthPixels * 0.90).toInt() && rect.height() < (dm.heightPixels * 0.72).toInt()
        if (!notFullScreen) return false
        val isTileSize = rect.width() >= 110 && rect.height() >= 110
        if (!isTileSize) return false
        val rLow = resId.lowercase()
        val clsLow = node.className?.toString().orEmpty().lowercase()
        val hasThumbHint = listOf("thumb", "photo", "image", "grid", "cover", "album", "media", "slot", "picture").any { rLow.contains(it) }
        val isImageClass = clsLow.contains("imageview") || clsLow.contains("photo")
        return if (isGalleryOrMediaApp(pkg)) {
            hasThumbHint || isImageClass || (node.isClickable && node.childCount <= 2)
        } else {
            hasThumbHint && (isImageClass || node.isClickable)
        }
    }

    private fun isLeftAvatar(rect: Rect, label: String, resId: String, pkg: String = ""): Boolean {
        if (isGalleryOrMediaApp(pkg)) return false
        val dm = resources.displayMetrics
        val low = label.lowercase()
        val rLow = resId.lowercase()
        // Top/bottom app bars (y < 220 or y > height - 200) me back/home icons hote hain, unhe Avatar na maanein
        val inListVerticalZone = rect.centerY() in 220..(dm.heightPixels - 210)
        val isSmallLeftSquare = rect.left < 185 && rect.width() in 55..195 && rect.height() in 55..195 &&
            kotlin.math.abs(rect.width() - rect.height()) <= 45
        val explicitPhoto = low.contains("profile photo") || low.contains("contact photo") || low.contains("avatar") ||
            rLow.contains("contact_photo") || rLow.contains("avatar") || rLow.contains("profile_pic") || rLow.contains("row_user_imageview")
        return explicitPhoto || (inListVerticalZone && isSmallLeftSquare && (low == "clickable_area" || low.startsWith("icon:") || low.length <= 25))
    }

    private fun isMenuDots(label: String, resId: String): Boolean {
        val low = label.lowercase()
        return low == "more options" || low.contains("अधिक विकल्प") || resId.contains("overflow") || resId.contains("contextual_menu")
    }

    private fun collectElements(node: AccessibilityNodeInfo?, out: MutableList<ScreenElement>, limit: Int) {
        if (node == null || out.size >= limit) return
        if (node.isVisibleToUser) {
            val t = node.text?.toString()?.trim().orEmpty()
            val d = node.contentDescription?.toString()?.trim().orEmpty()
            val hint = if (Build.VERSION.SDK_INT >= 26) node.hintText?.toString()?.trim().orEmpty() else ""
            val resId = node.viewIdResourceName?.substringAfterLast("/")?.trim().orEmpty()
            val pkg = node.packageName?.toString().orEmpty()
            val rect = Rect()
            node.getBoundsInScreen(rect)
            val isTile = isPhotoGridTile(node, rect, resId, pkg)
            val bigImg = !isTile && t.isBlank() && isBigImage(node)
            val label = when {
                t.isNotBlank() && d.isNotBlank() && !t.equals(d, true) -> "$t ($d)"
                t.isNotBlank() -> t
                d.isNotBlank() -> d
                hint.isNotBlank() -> hint
                isTile -> if (resId.isNotBlank()) "photo_tile:$resId" else "photo_tile"
                bigImg -> "image_card"
                node.isClickable && resId.isNotBlank() -> "icon:$resId"
                node.isClickable -> "clickable_area"
                else -> ""
            }
            if (label.length in 1..180) {
                val lowLbl = label.lowercase()
                val isTopLeftBackBtn = rect.centerX() < 215 && rect.centerY() in 55..320 && rect.width() < 210 &&
                    (lowLbl.contains("navigate up") || lowLbl == "back" || lowLbl.contains("पीछे") || lowLbl.contains("वापस") ||
                        resId.lowercase().let { it.contains("back") || it.contains("up") || it.contains("nav") || it == "toolbar" })
                val rLow = resId.lowercase()
                val isOverlayCloseBtn = !isTopLeftBackBtn && (
                    lowLbl.contains("close miniplayer") || lowLbl.contains("close player") ||
                    lowLbl.contains("close ad") || lowLbl.contains("skip ad") ||
                    lowLbl == "close" || lowLbl == "dismiss" || lowLbl == "बंद करें" ||
                    rLow.contains("miniplayer_close") || rLow.contains("floaty_close") ||
                    rLow.contains("close_button") || rLow.contains("ad_skip") || rLow.contains("skip_ad")
                )
                val kind = when {
                    isTile && t.isBlank() -> "PhotoTile"
                    bigImg || label == "image_card" -> "ImageCard"
                    node.isEditable -> "Input"
                    isOverlayCloseBtn -> "OverlayClose"
                    isMenuDots(label, resId) -> "MenuIcon"
                    isTopLeftBackBtn -> "TopNavBack"
                    isLeftAvatar(rect, label, resId, pkg) -> "Avatar"
                    node.isClickable || node.parent?.isClickable == true -> "Button"
                    else -> "Text"
                }
                val duplicate = out.any {
                    it.label.equals(label, ignoreCase = true) &&
                        it.kind == kind &&
                        (it.bounds.centerY() - rect.centerY()) in -22..22 &&
                        (it.bounds.centerX() - rect.centerX()) in -28..28
                }
                if (!duplicate && rect.width() > 10 && rect.height() > 10) {
                    out.add(ScreenElement(out.size + 1, label, kind, rect))
                }
            }
        }
        for (i in 0 until node.childCount) {
            if (out.size >= limit) break
            collectElements(node.getChild(i), out, limit)
        }
    }

    @Volatile private var lastSubfolderEnterMs: Long = 0L

    /** Tap an element by its #id (with TopNavBack anti-ping-pong lock & native node click priority) */
    fun tapElementById(id: Int): Boolean {
        if (lastElements.isEmpty()) return false
        val el = lastElements.find { it.id == id } ?: return false
        val lowLabel = el.label.lowercase()
        val isBackZone = el.kind == "TopNavBack" ||
            (el.bounds.centerX() < 215 && el.bounds.centerY() in 55..320 && el.bounds.width() < 210 &&
                (lowLabel.contains("navigate up") || lowLabel == "back" || lowLabel.startsWith("icon:")))
        if (isBackZone && (System.currentTimeMillis() - lastSubfolderEnterMs) < 10_000L) {
            MeeraDebugLog.log("GUARD", "Blocked accidental TopNavBack tap on #$id (${el.label}) inside subfolder")
            return false
        }
        if (lowLabel.contains("archived") || lowLabel.contains("archive_header") || lowLabel.contains("आर्काइव")) {
            lastSubfolderEnterMs = System.currentTimeMillis()
        }
        if (el.kind == "OverlayClose" && !el.bounds.isEmpty) {
            return tapCoordinates(el.bounds.exactCenterX(), el.bounds.exactCenterY())
        }
        if (!lowLabel.startsWith("icon:") && lowLabel != "clickable_area" && el.kind != "ImageCard" && el.kind != "PhotoTile" && !isBackZone) {
            val root = rootInActiveWindow
            val matchedNode = if (root != null) {
                findExactNode(root, el.label, requireClickable = true)
                    ?: findExactNode(root, el.label, requireClickable = false)
            } else null
            if (matchedNode != null && performClickOnNode(matchedNode)) {
                return true
            }
        }
        if (!el.bounds.isEmpty) {
            return tapCoordinates(el.bounds.exactCenterX(), el.bounds.exactCenterY())
        }
        return clickByText(el.label)
    }

    // SAFETY: पेमेंट ऐप्स में Meera के प्रोग्रामैटिक क्लिक/टैप बंद
    private val blockedPayPackages = setOf(
        "net.one97.paytm",
        "com.phonepe.app",
        "com.google.android.apps.nbu.paisa.user",
        "in.org.npci.upiapp",
        "com.dreamplug.androidapp"
    )

    private fun isPaymentAppActive(): Boolean {
        val pkg = getActivePackage()
        val blocked = pkg in blockedPayPackages
        if (blocked) MeeraDebugLog.log("SAFETY", "Click blocked in payment app: $pkg")
        return blocked
    }

    private val tapRingHandler = android.os.Handler(android.os.Looper.getMainLooper())

    /** Live Visual Tap Target Ring (non-blocking TYPE_ACCESSIBILITY_OVERLAY ripple on every automated tap) */
    fun showTapRing(x: Float, y: Float) {
        if (x <= 0f || y <= 0f) return
        tapRingHandler.post {
            try {
                val wm = getSystemService(Context.WINDOW_SERVICE) as? android.view.WindowManager ?: return@post
                val density = resources.displayMetrics.density
                val sizePx = (74f * density).toInt().coerceAtLeast(80)
                val ringView = object : android.view.View(this@MeeraAccessibilityService) {
                    var prog = 0f
                    private val ringPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                        style = android.graphics.Paint.Style.STROKE
                        strokeWidth = 3.5f * density
                        color = android.graphics.Color.parseColor("#FF4D6D")
                    }
                    private val dotPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                        style = android.graphics.Paint.Style.FILL
                        color = android.graphics.Color.parseColor("#FF4D6D")
                    }
                    override fun onDraw(canvas: android.graphics.Canvas) {
                        val cx = width / 2f
                        val cy = height / 2f
                        val alpha = ((1f - prog) * 235f).toInt().coerceIn(0, 255)
                        val outerR = (10f + 24f * prog) * density
                        ringPaint.alpha = alpha
                        dotPaint.alpha = ((1f - prog * 0.85f) * 210f).toInt().coerceIn(0, 255)
                        canvas.drawCircle(cx, cy, outerR, ringPaint)
                        canvas.drawCircle(cx, cy, 5.5f * density, dotPaint)
                    }
                }
                val lp = android.view.WindowManager.LayoutParams(
                    sizePx,
                    sizePx,
                    android.view.WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                        android.view.WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                        android.view.WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    android.graphics.PixelFormat.TRANSLUCENT
                ).apply {
                    gravity = android.view.Gravity.TOP or android.view.Gravity.START
                    this.x = (x - sizePx / 2f).toInt()
                    this.y = (y - sizePx / 2f).toInt()
                }
                wm.addView(ringView, lp)
                val anim = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = 460L
                    addUpdateListener { va ->
                        ringView.prog = (va.animatedValue as Float)
                        ringView.invalidate()
                    }
                }
                anim.start()
                tapRingHandler.postDelayed({
                    try { wm.removeViewImmediate(ringView) } catch (_: Throwable) {}
                }, 490L)
            } catch (_: Throwable) {}
        }
    }

    fun tapCoordinates(x: Float, y: Float): Boolean {
        if (isPaymentAppActive()) return false
        val path = Path().apply { moveTo(x, y) }
        val stroke = GestureDescription.StrokeDescription(path, 0, 115)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        val isMain = android.os.Looper.myLooper() == android.os.Looper.getMainLooper()
        if (isMain) {
            val ok = dispatchGesture(gesture, null, null)
            if (ok) tapRingHandler.postDelayed({ showTapRing(x, y) }, 130L)
            return ok
        }
        val latch = java.util.concurrent.CountDownLatch(1)
        val gestureCompleted = java.util.concurrent.atomic.AtomicBoolean(false)
        val queued = dispatchGesture(
            gesture,
            object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    gestureCompleted.set(true); latch.countDown()
                }
                override fun onCancelled(gestureDescription: GestureDescription?) {
                    gestureCompleted.set(false); latch.countDown()
                }
            },
            null
        )
        if (!queued) return false
        try { latch.await(450L, java.util.concurrent.TimeUnit.MILLISECONDS) } catch (_: Exception) {}
        val ok = gestureCompleted.get()
        if (ok) showTapRing(x, y)
        return ok
    }

    fun swipeCoordinates(startX: Float, startY: Float, endX: Float, endY: Float, durationMs: Long = 260L): Boolean {
        if (isPaymentAppActive()) return false
        val path = Path().apply { moveTo(startX, startY); lineTo(endX, endY) }
        val stroke = GestureDescription.StrokeDescription(path, 0, durationMs.coerceIn(100L, 800L))
        return dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
    }

    /** Tap center of screen (used for tapping generated images in ChatGPT/Gemini to reveal Save/Download bar) */
    /** Wake & Swipe Up Lock Screen (Maya Voice Unlock Style) */
    fun swipeUpUnlockScreen(): Boolean {
        val dm = resources.displayMetrics
        val cx = dm.widthPixels * 0.5f
        val startY = dm.heightPixels * 0.82f
        val endY = dm.heightPixels * 0.18f
        val path = Path().apply { moveTo(cx, startY); lineTo(cx, endY) }
        val stroke = GestureDescription.StrokeDescription(path, 0, 280)
        return dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
    }

    fun tapCenterImage(): Boolean {
        val dm = resources.displayMetrics
        return tapCoordinates(dm.widthPixels * 0.5f, dm.heightPixels * 0.44f)
    }

    /** Wait for text or viewId to appear or disappear on screen */
    fun waitForScreenText(query: String, mode: String = "appear", timeoutSeconds: Int = 30): Boolean {
        val target = query.trim()
        if (target.isEmpty()) return true
        val deadline = System.currentTimeMillis() + (timeoutSeconds.coerceIn(1, 600) * 1000L)
        val wantAppear = !mode.equals("disappear", ignoreCase = true)
        while (System.currentTimeMillis() < deadline) {
            val root = rootInActiveWindow
            val found = root != null && (findBestNodeByText(root, target) != null)
            if (wantAppear && found) return true
            if (!wantAppear && !found) return true
            try { Thread.sleep(350) } catch (_: Exception) { break }
        }
        return false
    }

    fun hasScreenText(query: String): Boolean {
        val root = rootInActiveWindow ?: return false
        return findBestNodeByText(root, query.trim()) != null
    }

    /** Self-Reflection के लिए स्क्रीन का तेज़ फ़िंगरप्रिंट ताकि पता चले कि एक्शन के बाद स्क्रीन बदली या नहीं */
    fun getScreenSignature(): String {
        val pkg = getActivePackage()
        val snap = readScreenElements(25, updateCache = false)
            .lineSequence()
            .filter { it.startsWith("#") }
            .joinToString("|") { it.substringAfter("]").trim().take(40) }
        return "$pkg::$snap"
    }

    private fun findNodeByViewIdPart(node: AccessibilityNodeInfo?, idParts: List<String>): AccessibilityNodeInfo? {
        if (node == null) return null
        if (node.isVisibleToUser) {
            val rid = node.viewIdResourceName?.lowercase().orEmpty()
            if (rid.isNotBlank() && idParts.any { rid.contains(it) }) {
                val r = Rect()
                node.getBoundsInScreen(r)
                if (r.width() > 12 && r.height() > 12) return node
            }
        }
        for (i in 0 until node.childCount) {
            val found = findNodeByViewIdPart(node.getChild(i), idParts)
            if (found != null) return found
        }
        return null
    }

    private fun findMiniplayerContainer(roots: List<AccessibilityNodeInfo>): AccessibilityNodeInfo? {
        val dm = resources.displayMetrics
        val mpIds = listOf("modern_miniplayer", "miniplayer", "floaty", "pip_controls")
        for (root in roots) {
            val node = findNodeByViewIdPart(root, mpIds)
            if (node != null) {
                val r = Rect()
                node.getBoundsInScreen(r)
                if (r.width() > 140 && r.height() in 70..(dm.heightPixels / 2) && r.bottom > (dm.heightPixels * 0.50f)) {
                    return node
                }
            }
            val closeLblNode = findContainsNode(root, "Close miniplayer", requireClickable = false)
                ?: findContainsNode(root, "Close player", requireClickable = false)
                ?: findContainsNode(root, "मिनीप्लेयर बंद करें", requireClickable = false)
            if (closeLblNode != null) return closeLblNode.parent ?: closeLblNode
        }
        return null
    }

    fun hasFloatingMiniplayer(): Boolean = findMiniplayerContainer(allInteractiveRoots()) != null

    private fun findCloseButtonInside(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (node == null) return null
        if (node.isVisibleToUser) {
            val rid = node.viewIdResourceName?.lowercase().orEmpty()
            val lbl = (node.text?.toString().orEmpty() + " " + node.contentDescription?.toString().orEmpty()).lowercase()
            if (rid.contains("close") || rid.contains("dismiss") ||
                lbl.contains("close") || lbl.contains("dismiss") || lbl.contains("बंद")) {
                val r = Rect()
                node.getBoundsInScreen(r)
                if (r.width() in 24..240 && r.height() in 24..240) return node
            }
        }
        for (i in 0 until node.childCount) {
            val found = findCloseButtonInside(node.getChild(i))
            if (found != null) return found
        }
        return null
    }

    /** Universal Overlay / Miniplayer / PiP / Popup Dismisser (Exact X -> Corner X -> Full Bottom Push -> Strict Verify) */
    fun dismissBlockingPopup(): String? {
        val roots = allInteractiveRoots()
        if (roots.isEmpty()) return null
        val dm = resources.displayMetrics

        // PRIORITY 1: Dedicated Floating Miniplayer / PiP Dismisser with STRICT removal verification
        val mpContainer = findMiniplayerContainer(roots)
        if (mpContainer != null) {
            val mpRect = Rect()
            mpContainer.getBoundsInScreen(mpRect)

            // 1A: Tap exact X node inside miniplayer subtree
            val xNode = findCloseButtonInside(mpContainer)
            if (xNode != null) {
                val xr = Rect()
                xNode.getBoundsInScreen(xr)
                if (!xr.isEmpty) tapCoordinates(xr.exactCenterX(), xr.exactCenterY()) else performClickOnNode(xNode)
                try { Thread.sleep(650) } catch (_: Exception) {}
                if (!hasFloatingMiniplayer()) return "miniplayer_x_node"
                performClickOnNode(xNode)
                try { Thread.sleep(550) } catch (_: Exception) {}
                if (!hasFloatingMiniplayer()) return "miniplayer_x_click"
            }

            // 1B: Tap exact top-right X corner of the floating miniplayer box
            if (!mpRect.isEmpty && mpRect.width() > 160 && mpRect.height() > 80) {
                val cornerX = mpRect.right - (mpRect.width() * 0.11f)
                val cornerY = mpRect.top + (mpRect.height() * 0.22f)
                tapCoordinates(cornerX, cornerY)
                try { Thread.sleep(650) } catch (_: Exception) {}
                if (!hasFloatingMiniplayer()) return "miniplayer_top_right_x"

                // 1C: Full slow drag/push from miniplayer center all the way to the VERY bottom edge
                val cx = mpRect.exactCenterX()
                val cy = mpRect.exactCenterY()
                val bottomEdge = dm.heightPixels.toFloat() - 4f
                swipeCoordinates(cx, cy, cx, bottomEdge, 520L)
                try { Thread.sleep(750) } catch (_: Exception) {}
                if (!hasFloatingMiniplayer()) return "miniplayer_full_bottom_push"

                // 1D: Fast downward flick to bottom edge
                swipeCoordinates(cx, mpRect.top + 30f, cx, bottomEdge, 220L)
                try { Thread.sleep(650) } catch (_: Exception) {}
                if (!hasFloatingMiniplayer()) return "miniplayer_flick_down"
            }
            // Miniplayer is STILL on screen — DO NOT lie and report success!
            return null
        }

        // PRIORITY 2: General Popups / Ads / Dialogs (excluding top search bar clear 'X')
        val closeViewIds = listOf("skip_ad_button", "ad_skip", "close_button", "dismiss_button")
        val partialCloseLabels = listOf(
            "Close ad", "Skip ad", "Skip ads",
            "Dismiss", "Not now", "No thanks", "Later", "Skip", "Got it", "Cancel", "Close",
            "अभी नहीं", "छोड़ें", "बंद करें", "हटाएँ", "बाद में"
        )

        val beforeSig = getScreenSignature()
        for (root in roots) {
            val idNode = findNodeByViewIdPart(root, closeViewIds)
            if (idNode != null) {
                val r = Rect()
                idNode.getBoundsInScreen(r)
                if (r.centerY() < 260) continue
                val tapped = if (!r.isEmpty) tapCoordinates(r.exactCenterX(), r.exactCenterY()) else performClickOnNode(idNode)
                if (tapped) {
                    try { Thread.sleep(500) } catch (_: Exception) {}
                    if (getScreenSignature() != beforeSig) return "viewId:${idNode.viewIdResourceName?.substringAfterLast("/")}"
                }
            }

            for (label in partialCloseLabels) {
                val node = findExactNode(root, label, requireClickable = true)
                    ?: findExactNode(root, label, requireClickable = false)
                    ?: findContainsNode(root, label, requireClickable = true)
                if (node != null) {
                    val r = Rect()
                    node.getBoundsInScreen(r)
                    // Skip top toolbar/search-bar X or Back buttons (y < 260)
                    if (r.centerY() < 260 && (label.equals("Close", true) || label.equals("Dismiss", true))) continue
                    val tapped = if (!r.isEmpty) tapCoordinates(r.exactCenterX(), r.exactCenterY()) else performClickOnNode(node)
                    if (tapped) {
                        try { Thread.sleep(500) } catch (_: Exception) {}
                        if (getScreenSignature() != beforeSig) return label
                    }
                }
            }
        }
        return null
    }

    /** आम सेटिंग्स और ऐप ऑप्शन्स के पर्यायवाची (Synonyms) ताकि अलग-अलग मोबाइल में सही ऑप्शन मिले */
    private fun expandQuerySynonyms(query: String): List<String> {
        val q = query.trim()
        val low = q.lowercase()
        val extras = when {
            low.contains("app management") || low.contains("manage apps") || low == "apps" || low.contains("ऐप मैनेजमेंट") ->
                listOf(q, "App management", "Apps", "Manage apps", "App list", "All apps", "Installed apps", "ऐप्स")
            low.contains("search") || low.contains("खोज") || low.contains("सर्च") ->
                listOf(q, "Search", "Search & Explore", "Explore", "Find", "खोजें")
            low.contains("home") || low.contains("main") || low.contains("dashboard") || low.contains("होम") ->
                listOf(q, "Home", "Home tab", "Feed", "होम")
            low.contains("comment") || low.contains("कमेंट") ->
                listOf(q, "Comment", "Comments", "Add a comment", "Write a comment", "कमेंट")
            else -> listOf(q)
        }
        return extras.distinct()
    }

    /** ऊपर बाएँ कोने में दिखने वाला Back / Navigate Up / Close तीर ढूँढकर दबाना */
    fun clickTopBackOrCloseIcon(): Boolean {
        val root = rootInActiveWindow ?: return false
        val backLabels = listOf("Navigate up", "Back", "Close", "Dismiss", "पीछे जाएँ", "वापस जाएँ", "बंद करें")
        for (lbl in backLabels) {
            val n = findExactNode(root, lbl, requireClickable = true) ?: findContainsNode(root, lbl, requireClickable = true)
            if (n != null && performClickOnNode(n)) return true
        }
        // Top-left clickable icon fallback (x < 220, y in 60..280)
        if (lastElements.isEmpty()) readScreenElements(60)
        val topLeftBtn = lastElements.firstOrNull {
            it.kind == "Button" && it.bounds.centerX() < 220 && it.bounds.centerY() in 60..290 && it.bounds.width() < 180
        }
        if (topLeftBtn != null) {
            return tapCoordinates(topLeftBtn.bounds.exactCenterX(), topLeftBtn.bounds.exactCenterY())
        }
        return false
    }

    /**
     * किसी भी ऐप (Instagram, Hotstar, YouTube, WhatsApp, Settings) में पुरानी सब-स्क्रीन/रील/चैट से निकलकर
     * उसके मुख्य डैशबोर्ड (Main Home Screen) तक स्मार्ट तरीके से वापस आना (अधिकतम 4 स्टेप्स, ऐप से बाहर निकले बिना)
     */
    fun navigateToAppMainScreen(wantSearchReady: Boolean = false): String {
        val startPkg = getActivePackage()
        if (startPkg.isBlank()) return "NO_ACTIVE_APP"
        if (startPkg == packageName) return "ALREADY_IN_MEERA_SELF"

        fun restoreTargetApp(): Boolean {
            return try {
                val launch = packageManager.getLaunchIntentForPackage(startPkg) ?: return false
                launch.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                startActivity(launch)
                try { Thread.sleep(850) } catch (_: Exception) {}
                waitForScreenSettle(700L)
                true
            } catch (_: Exception) {
                false
            }
        }

        val screenH = resources.displayMetrics.heightPixels.coerceAtLeast(1000)

        for (step in 1..4) {
            val root = rootInActiveWindow ?: break
            val curPkg = getActivePackage()
            if (curPkg.isNotBlank() && curPkg != startPkg) {
                restoreTargetApp()
                return "RESTORED_APP_BOUNDARY:$startPkg"
            }

            // 1. अगर हम सिर्फ़ Search चाहते हैं और Search पहले से स्क्रीन पर मौजूद है, तो बैक जाने की ज़रूरत नहीं!
            if (wantSearchReady) {
                val hasSearch = findBestNodeByText(root, "Search") != null ||
                    findBestNodeByText(root, "Search & Explore") != null ||
                    findBestNodeByText(root, "खोजें") != null
                if (hasSearch) return "READY_FOR_SEARCH_ON_CURRENT_SCREEN"
            }

            // 2. कोई पॉपअप अटका हो तो पहले उसे बंद करें
            dismissBlockingPopup()

            // 3. अगर नीचे की बार में 'Home' या 'Chats' टैब दिख रहा है तो सीधे उसे टैप करें
            val homeTab = findExactNode(root, "Home", requireClickable = true)
                ?: findExactNode(root, "Home tab", requireClickable = true)
                ?: (if (startPkg.contains("whatsapp")) findExactNode(root, "Chats", requireClickable = true) else null)

            val beforeSig = getScreenSignature()
            if (homeTab != null) {
                val rect = android.graphics.Rect()
                homeTab.getBoundsInScreen(rect)
                val isBottomNav = rect.top >= (screenH * 0.65f).toInt()
                if (performClickOnNode(homeTab)) {
                    waitForScreenSettle(850L)
                    if (!wantSearchReady && hasFloatingMiniplayer()) {
                        dismissBlockingPopup()
                    }
                    val afterHomeSig = getScreenSignature()
                    if (afterHomeSig != beforeSig) return "REACHED_HOME_VIA_TAB (step $step)"
                    // पहले से ही मुख्य Home/Chats टैब पर हैं — कभी Back दबाकर ऐप से बाहर न निकलें!
                    if (isBottomNav) return "ALREADY_ON_MAIN_SCREEN"
                }
            }

            // 4. वरना ऊपर का Back/Close आइकॉन दबाएँ या सिस्टम Back करें (Package Boundary Lock के साथ)
            if (!clickTopBackOrCloseIcon()) {
                performGlobalAction(GLOBAL_ACTION_BACK)
            }
            waitForScreenSettle(900L)

            val postPkg = getActivePackage()
            if (postPkg.isNotBlank() && postPkg != startPkg) {
                MeeraDebugLog.log("GUARD", "Package boundary exited $startPkg -> $postPkg at step $step; restoring $startPkg")
                restoreTargetApp()
                return "RESTORED_APP_BOUNDARY:$startPkg"
            }

            val afterBackSig = getScreenSignature()
            if (afterBackSig == beforeSig) {
                return "AT_ROOT_SCREEN"
            }
        }
        return "UNWOUND_TO_MAIN_SCREEN"
    }

    /** Error Recovery Level 2: पर्यायवाची (Synonyms) + 3 बार नीचे स्क्रॉल करके ऑप्शन ढूँढना और टैप करना */
    fun clickByTextWithScrollFallback(query: String, maxScrolls: Int = 3): Boolean {
        val q = query.trim()
        if (q.isEmpty()) return false
        val candidates = expandQuerySynonyms(q)
        for (c in candidates) {
            if (clickByText(c)) return true
        }
        for (i in 0 until maxScrolls) {
            val before = getScreenSignature()
            if (!performSystemAction("scroll_down")) break
            try { Thread.sleep(450) } catch (_: Exception) {}
            for (c in candidates) {
                if (clickByText(c)) return true
            }
            if (getScreenSignature() == before) break // लिस्ट के सबसे नीचे पहुँच गए
        }
        return false
    }

    fun clickByText(query: String): Boolean {
        val root = rootInActiveWindow ?: return false
        for (candidate in expandQuerySynonyms(query)) {
            val target = findBestNodeByText(root, candidate)
            if (target != null && performClickOnNode(target)) return true
        }
        return false
    }

    /** WhatsApp Dedicated Send Button Clicker — HARD MIC-BUTTON GUARD (NEVER taps Voice Note Mic!) */
    fun clickWhatsAppSendButton(): Boolean {
        val root = rootInActiveWindow ?: return false
        fun isVoiceMicNode(n: AccessibilityNodeInfo): Boolean {
            val desc = "${n.text ?: ""} ${n.contentDescription ?: ""}".lowercase()
            return listOf("voice", "mic", "record", "audio", "वॉइस", "माइक", "रिकॉर्ड", "ऑडियो").any { desc.contains(it) }
        }
        val primaryIds = listOf(
            "com.whatsapp:id/send",
            "com.whatsapp.w4b:id/send"
        )
        for (resId in primaryIds) {
            val nodes = root.findAccessibilityNodeInfosByViewId(resId)
            if (!nodes.isNullOrEmpty()) {
                for (n in nodes) {
                    if (n.isVisibleToUser && !isVoiceMicNode(n) && performClickOnNode(n)) return true
                }
            }
        }
        // Only click conversation_entry_action_button when it explicitly represents SEND (never when it is the Voice Mic!)
        val actionIds = listOf(
            "com.whatsapp:id/conversation_entry_action_button",
            "com.whatsapp.w4b:id/conversation_entry_action_button"
        )
        for (resId in actionIds) {
            val nodes = root.findAccessibilityNodeInfosByViewId(resId)
            if (!nodes.isNullOrEmpty()) {
                for (n in nodes) {
                    if (!n.isVisibleToUser || isVoiceMicNode(n)) continue
                    val desc = "${n.text ?: ""} ${n.contentDescription ?: ""}".lowercase().trim()
                    val isExplicitSend = desc == "send" || desc == "भेजें" || desc == "next" || desc.startsWith("send ")
                    if (isExplicitSend && performClickOnNode(n)) return true
                }
            }
        }
        // Fallback: exact contentDescription "Send" or "भेजें" (never matching Mic)
        val exactSend = findExactNode(root, "Send") ?: findExactNode(root, "भेजें") ?: findExactNode(root, "Send message")
        if (exactSend != null && !isVoiceMicNode(exactSend)) return performClickOnNode(exactSend)
        return false
    }

    /** <1ms View-ID check: true ONLY when WhatsApp shows a real AlertDialog ("Send file to X?" with Send + Cancel buttons) */
    fun isWhatsAppConfirmDialogOpen(): Boolean {
        val root = rootInActiveWindow ?: return false
        val b1 = root.findAccessibilityNodeInfosByViewId("android:id/button1")?.firstOrNull { it.isVisibleToUser } ?: return false
        val b2 = root.findAccessibilityNodeInfosByViewId("android:id/button2")?.firstOrNull { it.isVisibleToUser } ?: return false
        val t1 = "${b1.text ?: ""} ${b1.contentDescription ?: ""}".lowercase()
        val t2 = "${b2.text ?: ""} ${b2.contentDescription ?: ""}".lowercase()
        val posIsSend = t1.contains("send") || t1.contains("भेजें") || t1.contains("ok")
        val negIsCancel = t2.contains("cancel") || t2.contains("रद्द")
        return posIsSend && negIsCancel
    }

    /** <1ms View-ID check: true ONLY when WhatsApp is on Media Preview / "Add a caption" screen */
    fun isWhatsAppMediaCaptionScreenOpen(): Boolean {
        val root = rootInActiveWindow ?: return false
        val capIds = listOf(
            "com.whatsapp:id/caption",
            "com.whatsapp.w4b:id/caption",
            "com.whatsapp:id/media_caption_layout",
            "com.whatsapp.w4b:id/media_caption_layout"
        )
        for (id in capIds) {
            if (root.findAccessibilityNodeInfosByViewId(id)?.any { it.isVisibleToUser } == true) return true
        }
        return false
    }

    /** <1ms View-ID check: true ONLY when WhatsApp is already inside an open chat conversation */
    fun isWhatsAppInsideOpenChat(): Boolean {
        val root = rootInActiveWindow ?: return false
        if (isWhatsAppConfirmDialogOpen() || isWhatsAppMediaCaptionScreenOpen()) return false
        val chatEntryIds = listOf(
            "com.whatsapp:id/entry",
            "com.whatsapp.w4b:id/entry",
            "com.whatsapp:id/voice_note_btn",
            "com.whatsapp.w4b:id/voice_note_btn"
        )
        for (id in chatEntryIds) {
            if (root.findAccessibilityNodeInfosByViewId(id)?.any { it.isVisibleToUser } == true) return true
        }
        val actNodes = root.findAccessibilityNodeInfosByViewId("com.whatsapp:id/conversation_entry_action_button").orEmpty() +
            root.findAccessibilityNodeInfosByViewId("com.whatsapp.w4b:id/conversation_entry_action_button").orEmpty()
        return actNodes.any { n ->
            if (!n.isVisibleToUser) false
            else {
                val desc = "${n.text ?: ""} ${n.contentDescription ?: ""}".lowercase()
                listOf("voice", "mic", "record", "वॉइस", "माइक").any { desc.contains(it) }
            }
        }
    }

    /**
     * Clicks a real recipient row inside WhatsApp's "Send to..." share picker:
     * - Strictly ignores editable nodes and top search bar (y <= 250) so it NEVER clicks the search text itself.
     * - Normalizes phone digits (+91 97990 32898 == 9799032898) and matches "(You)" self-chat rows.
     */
    fun clickWhatsAppShareRecipientRow(recipient: String, altName: String = "", allowSelfChat: Boolean = false): Boolean {
        val root = rootInActiveWindow ?: return false
        val q1 = recipient.trim().lowercase()
        val q2 = altName.trim().lowercase()
        val targetDigits = recipient.filter { it.isDigit() }.let { if (it.length > 10) it.takeLast(10) else it }
        val isPhoneQuery = targetDigits.length >= 7

        val candidates = ArrayList<Triple<AccessibilityNodeInfo, Rect, Int>>()
        fun walk(n: AccessibilityNodeInfo?) {
            if (n == null) return
            if (n.isVisibleToUser && !n.isEditable) {
                val r = Rect()
                n.getBoundsInScreen(r)
                if (r.top > 250 && r.width() > 90 && r.height() in 20..280) {
                    val rawText = "${n.text ?: ""} ${n.contentDescription ?: ""}".trim()
                    val low = rawText.lowercase()
                    if (rawText.isNotEmpty() && !low.startsWith("search") && low != "my status" && low != "मेरा स्टेटस") {
                        var score = 0
                        if (isPhoneQuery) {
                            val nodeDigits = rawText.filter { it.isDigit() }
                            if (nodeDigits.endsWith(targetDigits) || nodeDigits.contains(targetDigits)) {
                                score += 200
                            }
                        }
                        if (q1.length >= 2 && low.contains(q1)) score += 150
                        if (q2.length >= 2 && low.contains(q2)) score += 140
                        if (allowSelfChat && (low.contains("(you)") || low.contains("message yourself") || low.contains("(आप)"))) {
                            score += 130
                        }
                        if (score > 0) {
                            val finalScore = score * 10 - (r.top / 40) + (if (r.width() > 350) 20 else 0)
                            candidates.add(Triple(n, r, finalScore))
                        }
                    }
                }
            }
            for (i in 0 until n.childCount) walk(n.getChild(i))
        }
        walk(root)

        val best = candidates.maxByOrNull { it.third } ?: return false
        if (performClickOnNode(best.first)) return true
        return tapCoordinates(best.second.exactCenterX(), best.second.exactCenterY())
    }

    /** Wait until WhatsApp chat input box or Send button is actually open on screen */
    fun waitForWhatsAppChatOpen(timeoutSeconds: Int = 7): Boolean {
        val deadline = System.currentTimeMillis() + (timeoutSeconds * 1000L)
        while (System.currentTimeMillis() < deadline) {
            val root = rootInActiveWindow
            if (root != null) {
                val pkg = root.packageName?.toString().orEmpty()
                if (pkg.contains("whatsapp")) {
                    val entry = root.findAccessibilityNodeInfosByViewId("com.whatsapp:id/entry")
                        .takeIf { !it.isNullOrEmpty() }
                        ?: root.findAccessibilityNodeInfosByViewId("com.whatsapp.w4b:id/entry")
                    val sendBtn = root.findAccessibilityNodeInfosByViewId("com.whatsapp:id/send")
                    if (!entry.isNullOrEmpty() || !sendBtn.isNullOrEmpty() || findEditableNode(root) != null) {
                        return true
                    }
                }
            }
            try { Thread.sleep(300) } catch (_: Exception) { break }
        }
        return false
    }

    /** Verified YouTube First Video Clicker: Polls until search results load, skips Shorts/Ads/Mix, prefers title matching queryHint */
    fun clickFirstYoutubeVideoVerified(timeoutMs: Long = 6500L, queryHint: String = ""): Boolean {
        val tokens = queryHint.lowercase()
            .split(Regex("[^a-z0-9\u0900-\u097F]+"))
            .filter { it.length >= 3 }
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val root = rootInActiveWindow
            if (root != null) {
                val candidates = ArrayList<AccessibilityNodeInfo>()
                collectVideoCandidates(root, candidates)
                if (candidates.isNotEmpty()) {
                    val ordered = if (tokens.isNotEmpty()) {
                        candidates.sortedByDescending { node ->
                            val label = "${node.text ?: ""} ${node.contentDescription ?: ""}".lowercase()
                            tokens.count { tok -> label.contains(tok) }
                        }
                    } else {
                        candidates
                    }
                    for (node in ordered) {
                        if (performClickOnNode(node)) {
                            return true
                        }
                    }
                }
            }
            try { Thread.sleep(450) } catch (_: Exception) { break }
        }
        // Smart fallback: find any large clickable row in the middle of YouTube results list
        val root = rootInActiveWindow ?: return false
        val dm = resources.displayMetrics
        val fallbackNode = findLargeClickableInRange(root, (dm.heightPixels * 0.22f).toInt(), (dm.heightPixels * 0.65f).toInt())
        if (fallbackNode != null && performClickOnNode(fallbackNode)) return true
        return false
    }

    fun clickFirstYoutubeVideo(): Boolean = clickFirstYoutubeVideoVerified(5500L)

    private fun collectVideoCandidates(node: AccessibilityNodeInfo?, out: MutableList<AccessibilityNodeInfo>) {
        if (node == null || out.size >= 8) return
        if (node.isVisibleToUser) {
            val t = node.text?.toString()?.trim().orEmpty()
            val d = node.contentDescription?.toString()?.trim().orEmpty()
            val viewId = node.viewIdResourceName?.lowercase().orEmpty()
            val combined = "$t $d".trim()
            val low = combined.lowercase()

            val isAdOrShort = low.contains("shorts") || low.contains("sponsored") ||
                low.contains("mix -") || low.contains("my mix") || low.contains("playlist") ||
                low.contains("ad ·") || low.contains("visit advertiser") || low.contains("install") ||
                low.startsWith("search") || low.contains("filter") ||
                viewId.contains("reel") || viewId.contains("chip") || viewId.contains("miniplayer")

            val hasVideoIndicators = (combined.length >= 12 && (
                low.contains("minutes") || low.contains("seconds") || low.contains("views") ||
                low.contains("ago") || low.contains("watching") || low.contains("मिनट") ||
                low.contains("व्यू") || low.contains("पहले") || combined.contains(":") ||
                viewId.contains("video_info") || viewId.contains("title_wrapper")
            ))

            if (!isAdOrShort && hasVideoIndicators) {
                val r = Rect()
                node.getBoundsInScreen(r)
                if (r.top > 210 && r.height() >= 55 && r.width() >= 200) {
                    out.add(node)
                }
            }
        }
        for (i in 0 until node.childCount) {
            if (out.size >= 8) break
            collectVideoCandidates(node.getChild(i), out)
        }
    }

    private fun findLargeClickableInRange(node: AccessibilityNodeInfo?, minY: Int, maxY: Int): AccessibilityNodeInfo? {
        if (node == null) return null
        if (node.isVisibleToUser && node.isClickable) {
            val r = Rect()
            node.getBoundsInScreen(r)
            val d = node.contentDescription?.toString()?.lowercase().orEmpty()
            if (r.top in minY..maxY && r.width() > 300 && r.height() > 120 && !d.contains("shorts") && !d.contains("sponsored")) {
                return node
            }
        }
        for (i in 0 until node.childCount) {
            val found = findLargeClickableInRange(node.getChild(i), minY, maxY)
            if (found != null) return found
        }
        return null
    }

    /** Two-pass node finder: 1) Exact match (preferring clickable), 2) Contains match (preferring clickable) */
    private fun findBestNodeByText(root: AccessibilityNodeInfo?, q: String): AccessibilityNodeInfo? {
        if (root == null || q.isEmpty()) return null
        findExactNode(root, q, requireClickable = true)?.let { return it }
        findExactNode(root, q, requireClickable = false)?.let { return it }
        findContainsNode(root, q, requireClickable = true)?.let { return it }
        return findContainsNode(root, q, requireClickable = false)
    }

    private fun phoneDigitsMatch(screenText: String, query: String): Boolean {
        val qDigits = query.filter { it.isDigit() }
        if (qDigits.length < 6) return false
        val tDigits = screenText.filter { it.isDigit() }
        if (tDigits.length < 6) return false
        val qCore = if (qDigits.length > 10) qDigits.takeLast(10) else qDigits
        return tDigits.contains(qCore)
    }

    private fun findExactNode(node: AccessibilityNodeInfo?, q: String, requireClickable: Boolean = false): AccessibilityNodeInfo? {
        if (node == null) return null
        if (node.isVisibleToUser) {
            val t = node.text?.toString()?.trim().orEmpty()
            val d = node.contentDescription?.toString()?.trim().orEmpty()
            val matches = t.equals(q, ignoreCase = true) || d.equals(q, ignoreCase = true)
            if (matches && (!requireClickable || node.isClickable || node.parent?.isClickable == true)) {
                return node
            }
        }
        for (i in 0 until node.childCount) {
            val found = findExactNode(node.getChild(i), q, requireClickable)
            if (found != null) return found
        }
        return null
    }

    private fun findContainsNode(node: AccessibilityNodeInfo?, q: String, requireClickable: Boolean = false): AccessibilityNodeInfo? {
        if (node == null) return null
        if (node.isVisibleToUser) {
            val t = node.text?.toString()?.trim().orEmpty()
            val d = node.contentDescription?.toString()?.trim().orEmpty()
            val matches = t.contains(q, ignoreCase = true) || d.contains(q, ignoreCase = true) || phoneDigitsMatch(t, q) || phoneDigitsMatch(d, q)
            if (matches && (!requireClickable || node.isClickable || node.parent?.isClickable == true)) {
                return node
            }
        }
        for (i in 0 until node.childCount) {
            val found = findContainsNode(node.getChild(i), q, requireClickable)
            if (found != null) return found
        }
        return null
    }

    private fun performClickOnNode(node: AccessibilityNodeInfo): Boolean {
        if (isPaymentAppActive()) return false
        val nodeRect = Rect()
        node.getBoundsInScreen(nodeRect)
        var cur: AccessibilityNodeInfo? = node
        while (cur != null) {
            if (cur.isClickable) {
                val r = Rect()
                cur.getBoundsInScreen(r)
                // Agar ye chhota left avatar hai par iske parent me poori row hai, to parent ya row ke center-right par tap karein
                if (r.left < 185 && r.width() in 55..195 && r.height() in 55..195 && cur.parent?.isClickable == true) {
                    cur = cur.parent
                    continue
                }
                if (cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                    if (!r.isEmpty) showTapRing(r.exactCenterX(), r.exactCenterY())
                    return true
                }
            }
            cur = cur.parent
        }
        if (!nodeRect.isEmpty) {
            val safeX = if (nodeRect.left < 185 && nodeRect.width() < 200) (nodeRect.right + 220f).coerceAtMost(resources.displayMetrics.widthPixels * 0.65f) else nodeRect.exactCenterX()
            return tapCoordinates(safeX, nodeRect.exactCenterY())
        }
        return false
    }

    /** Read current text on Android Clipboard (or fallback to lastCopiedText) */
    fun getClipboardPreview(ctx: Context): String {
        try {
            val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
            val clip = cm.primaryClip?.getItemAt(0)?.coerceToText(ctx)?.toString().orEmpty().trim()
            if (clip.isNotBlank()) return clip
        } catch (_: Throwable) {}
        return MeeraDebugLog.lastCopiedText.trim()
    }

    /** Paste current Android Clipboard text into active input field (works in any app) */
    fun pasteClipboardText(ctx: Context, autoSend: Boolean = false): Pair<Boolean, String> {
        val clipText = getClipboardPreview(ctx)
        if (clipText.isBlank()) return false to "Clipboard khali hai."
        val root = rootInActiveWindow
        val editNode = if (root != null) findWhatsAppOrGenericEditable(root) else null
        if (editNode != null) {
            editNode.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
            val pasted = editNode.performAction(AccessibilityNodeInfo.ACTION_PASTE)
            if (!pasted) {
                val args = Bundle().apply {
                    putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, clipText)
                }
                editNode.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
            }
            if (autoSend) {
                try { Thread.sleep(400) } catch (_: Exception) {}
                triggerUniversalSend(editNode)
            }
            return true to clipText.take(60)
        }
        val ok = inputText(clipText, autoSend = autoSend)
        return ok to clipText.take(60)
    }

    /** Universal Send/Post/Submit trigger for any app (WhatsApp, Instagram, YouTube comments, SMS, Search) */
    private fun triggerUniversalSend(editNode: AccessibilityNodeInfo? = null): Boolean {
        if (clickWhatsAppSendButton()) return true
        val sendLabels = listOf("Send", "भेजें", "Send message", "Post", "Comment", "Reply", "Done", "Submit", "Search", "खोजें")
        for (lbl in sendLabels) {
            if (clickByText(lbl)) return true
        }
        if (Build.VERSION.SDK_INT >= 30 && editNode != null) {
            if (editNode.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)) return true
        }
        // Fallback: right-side send/arrow icon on the same horizontal row as the input box
        if (editNode != null) {
            val er = Rect()
            editNode.getBoundsInScreen(er)
            val dm = resources.displayMetrics
            if (lastElements.isEmpty()) readScreenElements(80)
            val rightSendIcon = lastElements.firstOrNull {
                it.kind == "Button" &&
                    it.bounds.centerX() > er.right - 20 &&
                    it.bounds.centerX() > dm.widthPixels * 0.72f &&
                    kotlin.math.abs(it.bounds.centerY() - er.centerY()) < 140
            }
            if (rightSendIcon != null) {
                return tapCoordinates(rightSendIcon.bounds.exactCenterX(), rightSendIcon.bounds.exactCenterY())
            }
        }
        return false
    }

    fun inputText(text: String, autoSend: Boolean = true): Boolean {
        val status = inputTextDetailed(text, autoSend)
        return status != "FAILED"
    }

    /**
     * Universal Two-Stage Input & Verified Send (YouTube, Instagram, WhatsApp, Telegram, Gmail, etc.):
     * - Returns "SENT_VERIFIED" when text was typed AND send succeeded (input box cleared/closed).
     * - Returns "TYPED_ONLY" when text is in the input box (autoSend=false OR send not confirmed).
     * - Returns "FAILED" when no editable input box could be opened or filled.
     */
    fun inputTextDetailed(text: String, autoSend: Boolean = true): String {
        val cleanText = text.trim()
        if (cleanText.isEmpty()) return "FAILED"

        var root = rootInActiveWindow ?: return "FAILED"
        var editNode = findWhatsAppOrGenericEditable(root)

        // Stage 1: Universal two-stage input (auto-taps "Add a comment..." / placeholder, waits for EditText)
        if (editNode == null) {
            if (tapInputPlaceholderIfPresent(root)) {
                for (attempt in 1..3) {
                    try { Thread.sleep(450) } catch (_: Exception) {}
                    root = rootInActiveWindow ?: break
                    editNode = findWhatsAppOrGenericEditable(root)
                    if (editNode != null) break
                }
            }
        }
        if (editNode == null) return "FAILED"

        try { editNode.performAction(AccessibilityNodeInfo.ACTION_CLICK) } catch (_: Exception) {}
        try { editNode.performAction(AccessibilityNodeInfo.ACTION_FOCUS) } catch (_: Exception) {}
        try { Thread.sleep(180) } catch (_: Exception) {}

        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, cleanText)
        }
        var typed = editNode.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)

        // Fallback: Clipboard paste if app rejects ACTION_SET_TEXT
        if (!typed) {
            try {
                val cm = applicationContext.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                cm.setPrimaryClip(android.content.ClipData.newPlainText("meera_input", cleanText))
                typed = editNode.performAction(AccessibilityNodeInfo.ACTION_PASTE)
            } catch (_: Exception) {}
        }
        if (!typed) return "FAILED"

        if (!autoSend) return "TYPED_ONLY"

        val editRect = Rect()
        editNode.getBoundsInScreen(editRect)
        try { Thread.sleep(480) } catch (_: Exception) {}

        val probe = cleanText.take(10).lowercase()
        for (sendAttempt in 1..2) {
            val clicked = clickSendNearEditable(editRect) ||
                triggerUniversalSend(editNode) ||
                clickWhatsAppSendButton()

            if (!clicked && Build.VERSION.SDK_INT >= 30) {
                try {
                    editNode?.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
                } catch (_: Exception) {}
            }

            try { Thread.sleep(750) } catch (_: Exception) {}
            val afterRoot = rootInActiveWindow
            val afterEdit = afterRoot?.let { findWhatsAppOrGenericEditable(it) }
            if (afterEdit == null || isNodeClearedOfProbe(afterEdit, probe)) {
                return "SENT_VERIFIED"
            }
            afterEdit.getBoundsInScreen(editRect)
            editNode = afterEdit
        }
        return "TYPED_ONLY"
    }

    private fun isNodeClearedOfProbe(node: AccessibilityNodeInfo, probeLower: String): Boolean {
        val t = node.text?.toString()?.trim().orEmpty()
        val hint = if (Build.VERSION.SDK_INT >= 26) node.hintText?.toString()?.trim().orEmpty() else ""
        if (t.isEmpty() || t.equals(hint, ignoreCase = true)) return true
        val low = t.lowercase()
        if (low in listOf("message", "मैसेज", "add a comment...", "add a comment", "write a comment", "कमेंट जोड़ें", "टिप्पणी जोड़ें")) {
            return true
        }
        return probeLower.isNotBlank() && !low.contains(probeLower)
    }

    /** True only when a non-search editable input box currently holds unsent user draft text */
    fun hasUnsentDraftInOpenInput(): Boolean {
        val root = rootInActiveWindow ?: return false
        val editNode = findWhatsAppOrGenericEditable(root) ?: return false
        val viewId = editNode.viewIdResourceName?.lowercase().orEmpty()
        val hint = if (Build.VERSION.SDK_INT >= 26) editNode.hintText?.toString()?.lowercase().orEmpty() else ""
        val desc = editNode.contentDescription?.toString()?.lowercase().orEmpty()
        if (viewId.contains("search") || hint.contains("search") || desc.contains("search")) {
            return false
        }
        val t = editNode.text?.toString()?.trim().orEmpty()
        if (t.isEmpty() || t.equals(hint, ignoreCase = true)) return false
        val low = t.lowercase()
        val placeholders = listOf("message", "मैसेज", "add a comment", "write a comment", "reply", "कमेंट जोड़ें", "टिप्पणी जोड़ें", "type a message")
        if (placeholders.any { low == it || low == "$it..." }) return false
        return t.length >= 2
    }

    private fun tapInputPlaceholderIfPresent(root: AccessibilityNodeInfo): Boolean {
        val dm = resources.displayMetrics
        val hints = listOf(
            "add a comment", "add comment", "write a comment", "leave a comment",
            "add a reply", "write a reply", "type a message", "write a message",
            "कमेंट जोड़ें", "टिप्पणी जोड़ें", "मैसेज लिखें"
        )
        val idHints = listOf("comment_box", "comment_composer", "add_comment", "reply_box", "composer_input")
        val matches = ArrayList<Pair<AccessibilityNodeInfo, Rect>>()
        val bottomBarFallback = ArrayList<Pair<AccessibilityNodeInfo, Rect>>()

        fun walk(n: AccessibilityNodeInfo?) {
            if (n == null) return
            if (n.isVisibleToUser) {
                val hintStr = if (Build.VERSION.SDK_INT >= 26) n.hintText?.toString().orEmpty() else ""
                val viewId = n.viewIdResourceName?.lowercase().orEmpty()
                val combined = "${n.text ?: ""} ${n.contentDescription ?: ""} $hintStr".trim().lowercase()
                val r = Rect()
                n.getBoundsInScreen(r)
                val validBox = r.width() > 80 && r.height() in 24..220

                if (validBox && ((combined.length in 3..80 && hints.any { combined.contains(it) }) || idHints.any { viewId.contains(it) })) {
                    matches.add(n to r)
                } else if (
                    r.top > (dm.heightPixels * 0.84f).toInt() &&
                    r.width() > (dm.widthPixels * 0.42f).toInt() &&
                    r.height() in 48..190 &&
                    (n.isClickable || (n.parent?.isClickable == true))
                ) {
                    val isNav = combined.contains("home") || combined.contains("shorts") ||
                        combined.contains("subscriptions") || combined.contains("you")
                    if (!isNav) bottomBarFallback.add(n to r)
                }
            }
            for (i in 0 until n.childCount) walk(n.getChild(i))
        }
        walk(root)

        val best = matches.maxByOrNull { it.second.bottom } ?: bottomBarFallback.maxByOrNull { it.second.bottom } ?: return false
        if (performClickOnNode(best.first)) return true
        return tapCoordinates(best.second.exactCenterX(), best.second.exactCenterY())
    }

    private fun clickSendNearEditable(editRect: Rect): Boolean {
        val root = rootInActiveWindow ?: return false
        val dm = resources.displayMetrics
        val sendKeywords = listOf("send", "post", "submit", "publish", "भेजें", "पोस्ट", "send comment", "comment")
        val sameRowCandidates = ArrayList<Triple<AccessibilityNodeInfo, Rect, Int>>()

        fun walk(n: AccessibilityNodeInfo?) {
            if (n == null) return
            if (n.isVisibleToUser && !n.isEditable) {
                val r = Rect()
                n.getBoundsInScreen(r)
                val onSameBand = kotlin.math.abs(r.centerY() - editRect.centerY()) <= 165
                val isRightSide = r.centerX() > editRect.centerX() &&
                    (r.left >= editRect.right - 130 || r.centerX() > dm.widthPixels * 0.72f)
                val goodSize = r.width() in 24..280 && r.height() in 24..240
                if (onSameBand && isRightSide && goodSize) {
                    val label = "${n.text ?: ""} ${n.contentDescription ?: ""} ${n.viewIdResourceName ?: ""}".lowercase()
                    val isEmojiOrAttach = label.contains("emoji") || label.contains("sticker") ||
                        label.contains("attach") || label.contains("camera") || label.contains("mic") ||
                        label.contains("gif") || label.contains("clear") || label.contains("close")
                    if (!isEmojiOrAttach) {
                        val hasKeyword = sendKeywords.any { label.contains(it) }
                        val clickable = n.isClickable || (n.parent?.isClickable == true)
                        if (hasKeyword || clickable) {
                            val score = (if (hasKeyword) 1000 else 0) + r.centerX()
                            sameRowCandidates.add(Triple(n, r, score))
                        }
                    }
                }
            }
            for (i in 0 until n.childCount) walk(n.getChild(i))
        }
        walk(root)

        val best = sameRowCandidates.maxByOrNull { it.third } ?: return false
        if (performClickOnNode(best.first)) return true
        return tapCoordinates(best.second.exactCenterX(), best.second.exactCenterY())
    }

    /** Directly type and send a message inside the currently open chat screen and verify */
    fun sendInOpenChatVerified(message: String): Boolean {
        val root = rootInActiveWindow ?: return false
        val editNode = findWhatsAppOrGenericEditable(root) ?: return false
        editNode.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, message)
        }
        val typed = editNode.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        if (!typed) return false
        try { Thread.sleep(400) } catch (_: Exception) {}
        val clicked = clickWhatsAppSendButton() || clickByText("Send") || clickByText("भेजें") || clickByText("Send Message")
        if (!clicked) return false
        try { Thread.sleep(550) } catch (_: Exception) {}
        return isInputCleared()
    }

    fun isInputCleared(): Boolean {
        val root = rootInActiveWindow ?: return false
        val editNode = findWhatsAppOrGenericEditable(root) ?: return true
        val t = editNode.text?.toString()?.trim().orEmpty()
        val hint = if (Build.VERSION.SDK_INT >= 26) editNode.hintText?.toString()?.trim().orEmpty() else ""
        return t.isEmpty() || t.equals(hint, ignoreCase = true) || t.equals("Message", ignoreCase = true) || t.equals("मैसेज", ignoreCase = true)
    }

    private fun findWhatsAppOrGenericEditable(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val waEntry = root.findAccessibilityNodeInfosByViewId("com.whatsapp:id/entry")
            ?.firstOrNull { it.isVisibleToUser }
            ?: root.findAccessibilityNodeInfosByViewId("com.whatsapp.w4b:id/entry")
                ?.firstOrNull { it.isVisibleToUser }
        if (waEntry != null) return waEntry
        return findEditableNode(root)
    }

    private fun findEditableNode(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (node == null) return null
        val all = ArrayList<Pair<AccessibilityNodeInfo, Rect>>()
        fun collect(n: AccessibilityNodeInfo?) {
            if (n == null) return
            if (n.isVisibleToUser && n.isEditable) {
                val r = Rect()
                n.getBoundsInScreen(r)
                if (r.width() > 40 && r.height() > 20) all.add(n to r)
            }
            for (i in 0 until n.childCount) collect(n.getChild(i))
        }
        collect(node)
        if (all.isEmpty()) return null
        all.firstOrNull { it.first.isFocused }?.let { return it.first }
        return all.maxByOrNull { it.second.bottom }?.first
    }

    fun performSystemAction(action: String): Boolean {
        return when (action.lowercase().trim()) {
            "home" -> performGlobalAction(GLOBAL_ACTION_HOME)
            "back" -> performGlobalAction(GLOBAL_ACTION_BACK)
            "recents" -> performGlobalAction(GLOBAL_ACTION_RECENTS)
            "notifications" -> performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
            "scroll_down", "down" -> scrollScreen(forward = true)
            "scroll_up", "up" -> scrollScreen(forward = false)
            else -> false
        }
    }

    // Reliable Multi-Scroll: Synchronous swipe + Accessibility node scroll fallback
    private fun scrollScreen(forward: Boolean): Boolean {
        val before = readScreenElements(12, updateCache = false)
        val mainLatch = java.util.concurrent.CountDownLatch(1)
        val dm = resources.displayMetrics
        val cx = dm.widthPixels / 2f
        val startY = if (forward) dm.heightPixels * 0.75f else dm.heightPixels * 0.25f
        val endY   = if (forward) dm.heightPixels * 0.22f else dm.heightPixels * 0.78f
        val path = Path().apply { moveTo(cx, startY); lineTo(cx, endY) }
        val stroke = GestureDescription.StrokeDescription(path, 0, 320)
        dispatchGesture(
            GestureDescription.Builder().addStroke(stroke).build(),
            object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) { mainLatch.countDown() }
                override fun onCancelled(gestureDescription: GestureDescription?) { mainLatch.countDown() }
            },
            null
        )
        try { mainLatch.await(500, java.util.concurrent.TimeUnit.MILLISECONDS) } catch (_: Exception) {}
        try { Thread.sleep(280) } catch (_: Exception) {}
        val after = readScreenElements(12, updateCache = false)
        if (after == before) {
            val action = if (forward) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
            findScrollable(rootInActiveWindow)?.performAction(action)
            try { Thread.sleep(250) } catch (_: Exception) {}
        }
        return true
    }

    private fun findScrollable(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (node == null) return null
        if (node.isScrollable) return node
        for (i in 0 until node.childCount) {
            val f = findScrollable(node.getChild(i))
            if (f != null) return f
        }
        return null
    }
}

class MeeraKeepAliveService : Service() {
    companion object {
        private const val CH_ID = "meera_live_channel"
        fun start(ctx: Context) {
            try {
                val i = Intent(ctx, MeeraKeepAliveService::class.java)
                if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i)
            } catch (_: Exception) {}
        }
        fun stop(ctx: Context) {
            try { ctx.stopService(Intent(ctx, MeeraKeepAliveService::class.java)) } catch (_: Exception) {}
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == MicMute.ACTION) MicMute.toggle()
        try {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (Build.VERSION.SDK_INT >= 26) {
                nm.createNotificationChannel(NotificationChannel(CH_ID, "Meera Active Voice", NotificationManager.IMPORTANCE_LOW))
            }
            val notif = if (Build.VERSION.SDK_INT >= 26) {
                Notification.Builder(this, CH_ID)
                    .setContentTitle("Meera AI चालू है 🎙️")
                    .setContentText(if (MicMute.muted) "🔇 म्यूट है — बाहर की आवाज़ नहीं सुन रही" else "आप किसी भी ऐप में बोलकर कमांड दे सकते हैं")
                    .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                    .setOngoing(true)
                    .addAction(
                        android.R.drawable.ic_lock_silent_mode,
                        if (MicMute.muted) "🔊 अनम्यूट" else "🔇 म्यूट",
                        android.app.PendingIntent.getService(
                            this, 7,
                            Intent(this, MeeraKeepAliveService::class.java).setAction(MicMute.ACTION),
                            android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT
                        )
                    )
                    .build()
            } else Notification()

            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(101, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            } else {
                startForeground(101, notif)
            }
        } catch (_: Exception) {}
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null
}


object MicMute {
    const val ACTION = "com.meraai.app.TOGGLE_MUTE"
    val flow = kotlinx.coroutines.flow.MutableStateFlow(false)
    val muted: Boolean get() = flow.value
    fun toggle() { flow.value = !flow.value }
    fun set(v: Boolean) { flow.value = v }
}

class MeeraUpgradeReceiver : android.content.BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            MeeraDebugLog.log("UPGRADE", "New APK update installed seamless! Services refreshed.")
        }
    }
}

