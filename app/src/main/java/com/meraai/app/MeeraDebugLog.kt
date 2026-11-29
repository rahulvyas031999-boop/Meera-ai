package com.meraai.app

import android.app.Activity
import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList

object MeeraDebugLog {
    @Volatile var lastCopiedText: String = ""
    fun getFullLog(): String = if (lines.isEmpty()) "Abhi koi debug log record nahi hua hai." else lines.joinToString("\n")
    fun lineCount(): Int = lines.size
    private val lines = CopyOnWriteArrayList<String>()
    @Volatile private var dirty = false
    @Volatile private var hooked = false

    private fun maskSecrets(s: String): String = s
        .replace(Regex("gh[pousr]_[A-Za-z0-9_]+"), "ghp_***MASKED***")
        .replace(Regex("github_pat_[A-Za-z0-9_]+"), "github_pat_***MASKED***")
        .replace(Regex("AIza[0-9A-Za-z_-]{20,}"), "AIza***MASKED***")
        .replace(Regex("Bearer\\s+[A-Za-z0-9._-]+"), "Bearer ***MASKED***")

    fun log(tag: String, msg: String) {
        if (tag == "WAKE" && (msg.startsWith("peak score 0.0") || msg.startsWith("peak score 0.1"))) return
        val t = SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date())
        val safeMsg = maskSecrets(msg).take(300)
        lines.add("$t [$tag] $safeMsg")
        while (lines.size > 200) lines.removeAt(0)
        dirty = true
    }

    fun copyNow(ctx: Context) {
        val app = ctx.applicationContext
        Handler(Looper.getMainLooper()).post {
            try {
                val cm = app.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                val dump = getFullLog()
                lastCopiedText = dump
                cm.setPrimaryClip(ClipData.newPlainText("meera_debug", dump))
                dirty = false
                Toast.makeText(app, "Debug log copy ho gaya. Paste karke bhejo.", Toast.LENGTH_LONG).show()
            } catch (_: Throwable) {}
        }
    }

    fun hook(app: Application) {
        if (hooked) return
        hooked = true
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityResumed(a: Activity) {}
            override fun onActivityCreated(a: Activity, b: Bundle?) {}
            override fun onActivityStarted(a: Activity) {}
            override fun onActivityPaused(a: Activity) {}
            override fun onActivityStopped(a: Activity) {}
            override fun onActivitySaveInstanceState(a: Activity, b: Bundle) {}
            override fun onActivityDestroyed(a: Activity) {}
        })
    }
}
