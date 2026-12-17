package com.meraai.app

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Unified Chat <-> Live Working Context & Project Brief Engine.
 * COMPLETELY ISOLATED from the Yaadein tab (personal memories & skills are NEVER modified here).
 */
object MeeraWorkingContext {
    private const val PREFS_NAME = "meera_working_context_v1"
    private const val KEY_BRIEF = "active_brief"
    private const val KEY_UPDATED_AT = "updated_at_label"
    private const val KEY_AUTO_SYNC = "auto_sync_enabled"
    private const val MAX_BRIEF_CHARS = 1600
    private const val ROLL_EVERY_TURNS = 10
    private const val MIN_ROLL_GAP_MS = 90_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val inFlight = AtomicBoolean(false)
    private val turnsSinceRoll = AtomicInteger(0)
    @Volatile private var lastRollMs = 0L
    @Volatile private var loaded = false

    val briefFlow = MutableStateFlow("")
    val updatedLabelFlow = MutableStateFlow("")
    val autoSyncFlow = MutableStateFlow(true)
    val refreshingFlow = MutableStateFlow(false)

    private val http = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(14, TimeUnit.SECONDS)
        .writeTimeout(10, TimeUnit.SECONDS)
        .build()

    @Synchronized
    fun ensureLoaded(ctx: Context) {
        if (loaded) return
        loaded = true
        val sp = ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        briefFlow.value = sp.getString(KEY_BRIEF, "")?.trim().orEmpty()
        updatedLabelFlow.value = sp.getString(KEY_UPDATED_AT, "")?.trim().orEmpty()
        autoSyncFlow.value = sp.getBoolean(KEY_AUTO_SYNC, true)
    }

    fun getBrief(ctx: Context): String {
        ensureLoaded(ctx)
        return briefFlow.value
    }

    fun setAutoSync(ctx: Context, enabled: Boolean) {
        ensureLoaded(ctx)
        autoSyncFlow.value = enabled
        ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_AUTO_SYNC, enabled).apply()
    }

    fun saveManualBrief(ctx: Context, rawText: String) {
        ensureLoaded(ctx)
        val clean = rawText.trim().take(MAX_BRIEF_CHARS)
        val tsLabel = SimpleDateFormat("dd MMM, hh:mm a", Locale.US).format(Date())
        briefFlow.value = clean
        updatedLabelFlow.value = if (clean.isBlank()) "" else tsLabel
        ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_BRIEF, clean)
            .putString(KEY_UPDATED_AT, updatedLabelFlow.value)
            .apply()
    }

    fun clearBrief(ctx: Context) {
        ensureLoaded(ctx)
        turnsSinceRoll.set(0)
        briefFlow.value = ""
        updatedLabelFlow.value = ""
        ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_BRIEF)
            .remove(KEY_UPDATED_AT)
            .apply()
    }

    fun buildPromptBlock(ctx: Context): String {
        ensureLoaded(ctx)
        val b = briefFlow.value
        if (b.isBlank()) return ""
        val upd = updatedLabelFlow.value.ifBlank { "Recent" }
        return "\n\n[ACTIVE WORKING CONTEXT & PROJECT BRIEF (SHARED ACROSS CHAT & LIVE — Updated: $upd)]:\n$b\n" +
            "(Use this seamlessly to stay aware of Rahul's ongoing projects, topics, and recent thread across Chat and Live without ever mentioning this internal brief.)"
    }

    /** Called silently whenever a Chat or Live message is logged; auto-rolls every 10 turns on Task Key */
    fun onNewTurnLogged(ctx: Context, allMessages: List<ChatMessage>) {
        ensureLoaded(ctx)
        if (!autoSyncFlow.value) return
        val count = turnsSinceRoll.incrementAndGet()
        val now = System.currentTimeMillis()
        if (count < ROLL_EVERY_TURNS || (now - lastRollMs) < MIN_ROLL_GAP_MS) return
        if (allMessages.size < 4) return
        val snapshot = allMessages.takeLast(24).toList()
        scope.launch {
            rollBriefInternal(ctx.applicationContext, snapshot, force = false)
        }
    }

    /** Manual 1-tap refresh triggered from the Chat tab's Context sheet */
    fun refreshNowSync(ctx: Context, allMessages: List<ChatMessage>): Boolean {
        ensureLoaded(ctx)
        val snapshot = allMessages.takeLast(28).toList()
        if (snapshot.isEmpty()) return false
        return rollBriefInternal(ctx.applicationContext, snapshot, force = true)
    }

    private fun rollBriefInternal(ctx: Context, recent: List<ChatMessage>, force: Boolean): Boolean {
        if (!inFlight.compareAndSet(false, true)) return false
        refreshingFlow.value = true
        try {
            val apiKey = Prefs(ctx).getTaskApiKey()
            if (apiKey.isBlank()) return false

            val prevBrief = briefFlow.value
            val transcript = buildString {
                recent.forEach { m ->
                    val who = if (m.role == "user") "Rahul" else "Meera"
                    val txt = m.text.replace('\n', ' ').trim().take(260)
                    if (txt.isNotBlank()) append("[$who ${m.time}]: $txt\n")
                }
            }
            if (transcript.length < 40) return false

            val prompt = buildString {
                append("Maintain a crisp, compact Working Context & Project Brief (max 220 words, clean Hinglish/English bullet points) so Meera AI remembers Rahul's ongoing projects, active conversation thread, and preferences across BOTH Chat and Live modes.\n")
                append("STRICT RULES:\n")
                append("- Keep ONLY 4 short sections if relevant: 1) Ongoing Projects/Goals, 2) Current Active Topic / Where Conversation Left Off, 3) Recent Decisions & Style Preferences, 4) Active Files/Tasks Mentioned.\n")
                append("- Merge new information with the Previous Brief; DROP outdated completed trivia, greetings, and small talk.\n")
                append("- Do NOT copy raw chat logs or long file dumps. Plain concise bullets only (no markdown code blocks).\n\n")
                if (prevBrief.isNotBlank()) {
                    append("=== PREVIOUS BRIEF ===\n")
                    append(prevBrief)
                    append("\n\n")
                }
                append("=== RECENT UNIFIED CHAT & LIVE TRANSCRIPT ===\n")
                append(transcript)
            }

            val body = JSONObject()
                .put(
                    "contents", JSONArray().put(
                        JSONObject().put("role", "user").put(
                            "parts", JSONArray().put(JSONObject().put("text", prompt))
                        )
                    )
                )
                .put("generationConfig", JSONObject().put("temperature", 0.2).put("maxOutputTokens", 512))

            val apiHost = "generativelanguage." + "googleapis" + ".com"
            val models = listOf("gemini-flash-lite-latest", "gemini-3.5-flash-lite")
            for (m in models) {
                try {
                    val req = Request.Builder()
                        .url("https://$apiHost/v1beta/models/$m:generateContent")
                        .header("x-goog-api-key", apiKey)
                        .post(body.toString().toRequestBody("application/json".toMediaType()))
                        .build()
                    http.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) return@use
                        val j = JSONObject(resp.body!!.string())
                        val parts = j.optJSONArray("candidates")?.optJSONObject(0)
                            ?.optJSONObject("content")?.optJSONArray("parts")
                        val sb = StringBuilder()
                        if (parts != null) {
                            for (i in 0 until parts.length()) {
                                sb.append(parts.optJSONObject(i)?.optString("text", "") ?: "")
                            }
                        }
                        val out = sb.toString().trim()
                        if (out.length >= 20) {
                            saveManualBrief(ctx, out)
                            turnsSinceRoll.set(0)
                            lastRollMs = System.currentTimeMillis()
                            MeeraDebugLog.log("WORK_CTX", "Updated working context brief (${out.length} chars) via $m")
                            return true
                        }
                    }
                } catch (e: Exception) {
                    MeeraDebugLog.log("WORK_CTX", "Roll failed on $m: ${e.message}")
                }
            }
            if (!force) lastRollMs = System.currentTimeMillis()
            return false
        } finally {
            refreshingFlow.value = false
            inFlight.set(false)
        }
    }
}
