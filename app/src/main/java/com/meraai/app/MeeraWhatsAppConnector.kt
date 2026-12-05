package com.meraai.app

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import android.util.Base64
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.UUID

data class WhatsAppRule(
    val id: String = UUID.randomUUID().toString().take(8),
    val name: String,
    val targetChats: List<String> = emptyList(),
    val isArchived: Boolean = false,
    val dataScope: String = "ALL",        // ALL, PDF, IMAGE, TEXT
    val timeRange: String = "TODAY",      // TODAY, YESTERDAY, LAST_7_DAYS, ALL_RECENT
    val customPrompt: String,
    val outputFormat: String = "EXCEL",   // EXCEL, PDF, WORD, SUMMARY
    val lastRunAt: Long = 0L,
    val lastRunStatus: String = ""
)

data class WhatsAppLogEntry(
    val timeMs: Long,
    val pkg: String,
    val chatTitle: String,
    val sender: String,
    val text: String,
    val isGroup: Boolean,
    val hasMediaHint: Boolean
)

data class ScannedWaMedia(
    val path: String,
    val name: String,
    val kind: String, // PDF or IMAGE
    val lastModified: Long,
    val sizeBytes: Long,
    val sourceDir: String
)

object MeeraWhatsAppConnector {
    private const val DIR_NAME = "whatsapp_connector"
    private const val RULES_FILE = "rules.json"
    private const val LOGS_FILE = "notif_index.json"
    private const val MAX_LOGS = 500
    private const val MAX_MEDIA_PER_RUN = 50
    private const val MAX_PDF_BYTES = 8L * 1024L * 1024L

    val rulesFlow = MutableStateFlow<List<WhatsAppRule>>(emptyList())
    val logsCountFlow = MutableStateFlow(0)
    val showConnectorScreen = MutableStateFlow(false)
    val runningRuleIdFlow = MutableStateFlow<String?>(null)

    @Volatile private var loaded = false
    private val lock = Any()
    private val cachedLogs = ArrayList<WhatsAppLogEntry>()

    fun openConnectorScreen() {
        showConnectorScreen.value = true
    }

    fun closeConnectorScreen() {
        showConnectorScreen.value = false
    }

    fun hasAllFilesAccess(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else true
    }

    fun openAllFilesPermissionSettings(ctx: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                    data = Uri.parse("package:${ctx.packageName}")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                ctx.startActivity(intent)
            } catch (_: Exception) {
                try {
                    val fallback = Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    ctx.startActivity(fallback)
                } catch (_: Exception) {}
            }
        }
    }

    private fun storeDir(ctx: Context): File {
        val dir = File(ctx.applicationContext.filesDir, DIR_NAME)
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun ensureLoaded(ctx: Context) {
        if (loaded) return
        synchronized(lock) {
            if (loaded) return
            loadRulesLocked(ctx)
            loadLogsLocked(ctx)
            loaded = true
        }
    }

    private fun defaultStarterRules(): List<WhatsAppRule> = listOf(
        WhatsAppRule(
            id = "rfd_daily",
            name = "RFD Daily Billing",
            targetChats = listOf("RFD COTTON BILL GROUP", "RFD Billing Group", "आरएफडी कॉटन मिल"),
            isArchived = false,
            dataScope = "ALL",
            timeRange = "TODAY",
            customPrompt = "Extract Bill No, Bill Date, Prepared By, Party Name, Quality, Rolls, Weight (0.00), Rate, and Grand Total. Add live SUM and AVERAGE formulas at bottom and a Party Summary tab.",
            outputFormat = "EXCEL"
        )
    )

    private fun loadRulesLocked(ctx: Context) {
        val f = File(storeDir(ctx), RULES_FILE)
        if (!f.exists()) {
            val starter = defaultStarterRules()
            rulesFlow.value = starter
            saveRulesLocked(ctx, starter)
            return
        }
        try {
            val arr = JSONArray(f.readText())
            val out = ArrayList<WhatsAppRule>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val chatsArr = o.optJSONArray("targetChats") ?: JSONArray()
                val chats = ArrayList<String>()
                for (c in 0 until chatsArr.length()) {
                    val v = chatsArr.optString(c, "").trim()
                    if (v.isNotEmpty()) chats.add(v)
                }
                out.add(
                    WhatsAppRule(
                        id = o.optString("id", UUID.randomUUID().toString().take(8)),
                        name = o.optString("name", "Untitled Rule"),
                        targetChats = chats,
                        isArchived = o.optBoolean("isArchived", false),
                        dataScope = o.optString("dataScope", "ALL"),
                        timeRange = o.optString("timeRange", "TODAY"),
                        customPrompt = o.optString("customPrompt", ""),
                        outputFormat = o.optString("outputFormat", "EXCEL"),
                        lastRunAt = o.optLong("lastRunAt", 0L),
                        lastRunStatus = o.optString("lastRunStatus", "")
                    )
                )
            }
            rulesFlow.value = out
        } catch (e: Exception) {
            MeeraDebugLog.log("WA_CONNECTOR", "loadRules error: ${e.message}")
            rulesFlow.value = defaultStarterRules()
        }
    }

    private fun saveRulesLocked(ctx: Context, list: List<WhatsAppRule>) {
        try {
            val arr = JSONArray()
            for (r in list) {
                val chats = JSONArray()
                r.targetChats.forEach { chats.put(it) }
                arr.put(
                    JSONObject()
                        .put("id", r.id)
                        .put("name", r.name)
                        .put("targetChats", chats)
                        .put("isArchived", r.isArchived)
                        .put("dataScope", r.dataScope)
                        .put("timeRange", r.timeRange)
                        .put("customPrompt", r.customPrompt)
                        .put("outputFormat", r.outputFormat)
                        .put("lastRunAt", r.lastRunAt)
                        .put("lastRunStatus", r.lastRunStatus)
                )
            }
            File(storeDir(ctx), RULES_FILE).writeText(arr.toString())
        } catch (e: Exception) {
            MeeraDebugLog.log("WA_CONNECTOR", "saveRules error: ${e.message}")
        }
    }

    private fun loadLogsLocked(ctx: Context) {
        val f = File(storeDir(ctx), LOGS_FILE)
        cachedLogs.clear()
        if (f.exists()) {
            try {
                val arr = JSONArray(f.readText())
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    cachedLogs.add(
                        WhatsAppLogEntry(
                            timeMs = o.optLong("timeMs", 0L),
                            pkg = o.optString("pkg", ""),
                            chatTitle = o.optString("chatTitle", ""),
                            sender = o.optString("sender", ""),
                            text = o.optString("text", ""),
                            isGroup = o.optBoolean("isGroup", false),
                            hasMediaHint = o.optBoolean("hasMediaHint", false)
                        )
                    )
                }
            } catch (_: Exception) {}
        }
        logsCountFlow.value = cachedLogs.size
    }

    private fun saveLogsLocked(ctx: Context) {
        try {
            val arr = JSONArray()
            for (e in cachedLogs) {
                arr.put(
                    JSONObject()
                        .put("timeMs", e.timeMs)
                        .put("pkg", e.pkg)
                        .put("chatTitle", e.chatTitle)
                        .put("sender", e.sender)
                        .put("text", e.text)
                        .put("isGroup", e.isGroup)
                        .put("hasMediaHint", e.hasMediaHint)
                )
            }
            File(storeDir(ctx), LOGS_FILE).writeText(arr.toString())
        } catch (_: Exception) {}
    }

    fun saveRule(ctx: Context, rule: WhatsAppRule): WhatsAppRule {
        ensureLoaded(ctx)
        synchronized(lock) {
            val cur = rulesFlow.value.toMutableList()
            val idx = cur.indexOfFirst { it.id == rule.id }
            if (idx >= 0) cur[idx] = rule else cur.add(0, rule)
            rulesFlow.value = cur
            saveRulesLocked(ctx, cur)
        }
        return rule
    }

    fun deleteRule(ctx: Context, ruleId: String) {
        ensureLoaded(ctx)
        synchronized(lock) {
            val cur = rulesFlow.value.filterNot { it.id == ruleId }
            rulesFlow.value = cur
            saveRulesLocked(ctx, cur)
        }
    }

    fun findRule(ctx: Context, query: String): WhatsAppRule? {
        ensureLoaded(ctx)
        val q = query.trim().lowercase()
        if (q.isEmpty()) return rulesFlow.value.firstOrNull()
        val list = rulesFlow.value
        return list.firstOrNull { it.id.equals(q, true) || it.name.equals(q, true) }
            ?: list.firstOrNull { it.name.lowercase().contains(q) || q.contains(it.name.lowercase()) }
            ?: list.firstOrNull { r -> r.targetChats.any { it.lowercase().contains(q) || q.contains(it.lowercase()) } }
    }

    fun recordNotification(
        ctx: Context,
        pkg: String,
        rawTitle: String,
        rawText: String,
        isGroup: Boolean,
        conversationTitle: String = ""
    ) {
        if (!pkg.contains("whatsapp", ignoreCase = true)) return
        val title = rawTitle.trim()
        val text = rawText.trim()
        if (title.isEmpty() && text.isEmpty()) return
        val low = text.lowercase()
        if (low.contains("checking for new messages") || low.contains("messages from") || low.contains("whatsapp web is currently active")) {
            return
        }

        ensureLoaded(ctx)

        // Parse WhatsApp title formats: "Group Name: Sender" or "Group Name (3 messages): Sender"
        var chatTitle = conversationTitle.trim()
        var sender = ""
        if (chatTitle.isEmpty()) {
            val colonIdx = title.indexOf(':')
            if (colonIdx > 0) {
                chatTitle = title.substring(0, colonIdx).replace(Regex("\\s*\\(\\d+\\s+messages?\\)"), "").trim()
                sender = title.substring(colonIdx + 1).trim()
            } else {
                chatTitle = title.replace(Regex("\\s*\\(\\d+\\s+messages?\\)"), "").trim()
                sender = chatTitle
            }
        } else {
            val colonIdx = title.indexOf(':')
            sender = if (colonIdx > 0) title.substring(colonIdx + 1).trim() else title
        }

        val mediaHint = low.contains(".pdf") || low.contains("document") || low.contains("photo") ||
            low.contains("image") || text.contains("📄") || text.contains("📷") || low.contains("pages")

        val now = System.currentTimeMillis()
        synchronized(lock) {
            val prev = cachedLogs.lastOrNull()
            if (prev != null && prev.chatTitle == chatTitle && prev.text == text && (now - prev.timeMs) < 12_000L) {
                return
            }
            cachedLogs.add(
                WhatsAppLogEntry(
                    timeMs = now,
                    pkg = pkg,
                    chatTitle = chatTitle,
                    sender = sender,
                    text = text,
                    isGroup = isGroup || (sender.isNotEmpty() && sender != chatTitle),
                    hasMediaHint = mediaHint
                )
            )
            while (cachedLogs.size > MAX_LOGS) cachedLogs.removeAt(0)
            logsCountFlow.value = cachedLogs.size
            saveLogsLocked(ctx)
        }
    }

    private fun timeWindowMs(timeRange: String): Pair<Long, Long> {
        val now = System.currentTimeMillis()
        val cal = Calendar.getInstance()
        cal.set(Calendar.HOUR_OF_DAY, 0)
        cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        val todayStart = cal.timeInMillis
        return when (timeRange.uppercase()) {
            "TODAY" -> todayStart to now
            "YESTERDAY" -> (todayStart - 86_400_000L) to todayStart
            "LAST_7_DAYS" -> (todayStart - 6L * 86_400_000L) to now
            else -> (todayStart - 30L * 86_400_000L) to now
        }
    }

    fun getMatchingLogs(ctx: Context, targetChats: List<String>, timeRange: String): List<WhatsAppLogEntry> {
        ensureLoaded(ctx)
        val (startMs, endMs) = timeWindowMs(timeRange)
        val normalizedTargets = targetChats.map { it.trim().lowercase() }.filter { it.isNotEmpty() }
        synchronized(lock) {
            return cachedLogs.filter { entry ->
                entry.timeMs in startMs..endMs && (
                    normalizedTargets.isEmpty() || normalizedTargets.any { t ->
                        entry.chatTitle.lowercase().contains(t) || t.contains(entry.chatTitle.lowercase())
                    }
                )
            }
        }
    }

    fun scanWhatsAppMedia(dataScope: String, timeRange: String, limit: Int = MAX_MEDIA_PER_RUN): List<ScannedWaMedia> {
        val scope = dataScope.uppercase()
        if (scope == "TEXT") return emptyList()
        val (startMs, endMs) = timeWindowMs(timeRange)
        val extRoot = Environment.getExternalStorageDirectory()

        val docDirs = listOf(
            File(extRoot, "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Documents"),
            File(extRoot, "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Documents/Private"),
            File(extRoot, "Android/media/com.whatsapp.w4b/WhatsApp Business/Media/WhatsApp Business Documents"),
            File(extRoot, "Android/media/com.whatsapp.w4b/WhatsApp Business/Media/WhatsApp Business Documents/Private"),
            File(extRoot, "WhatsApp/Media/WhatsApp Documents"),
            File(extRoot, "WhatsApp/Media/WhatsApp Documents/Private")
        )
        val imgDirs = listOf(
            File(extRoot, "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Images"),
            File(extRoot, "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Images/Private"),
            File(extRoot, "Android/media/com.whatsapp.w4b/WhatsApp Business/Media/WhatsApp Business Images"),
            File(extRoot, "Android/media/com.whatsapp.w4b/WhatsApp Business/Media/WhatsApp Business Images/Private"),
            File(extRoot, "WhatsApp/Media/WhatsApp Images"),
            File(extRoot, "WhatsApp/Media/WhatsApp Images/Private")
        )

        val found = ArrayList<ScannedWaMedia>()
        fun collect(dirs: List<File>, kind: String) {
            for (d in dirs) {
                if (!d.exists() || !d.isDirectory) continue
                val children = d.listFiles() ?: continue
                for (f in children) {
                    if (!f.isFile || f.length() <= 0L) continue
                    val mod = f.lastModified()
                    if (mod !in startMs..endMs) continue
                    val low = f.name.lowercase()
                    val resolvedKind = when (kind) {
                        "PDF" -> if (low.endsWith(".pdf")) "PDF" else ""
                        "WORD" -> if (low.endsWith(".docx") || low.endsWith(".txt") || low.endsWith(".csv")) "WORD" else ""
                        "DOC_ANY" -> when {
                            low.endsWith(".pdf") -> "PDF"
                            low.endsWith(".docx") || low.endsWith(".txt") || low.endsWith(".csv") -> "WORD"
                            else -> ""
                        }
                        else -> if (low.endsWith(".jpg") || low.endsWith(".jpeg") || low.endsWith(".png") || low.endsWith(".webp")) "IMAGE" else ""
                    }
                    if (resolvedKind.isNotEmpty()) {
                        found.add(
                            ScannedWaMedia(
                                path = f.absolutePath,
                                name = f.name,
                                kind = resolvedKind,
                                lastModified = mod,
                                sizeBytes = f.length(),
                                sourceDir = d.name
                            )
                        )
                    }
                }
            }
        }

        when (scope) {
            "ALL" -> {
                collect(docDirs, "DOC_ANY")
                collect(imgDirs, "IMAGE")
            }
            "PDF" -> collect(docDirs, "PDF")
            "WORD" -> collect(docDirs, "WORD")
            "IMAGE" -> collect(imgDirs, "IMAGE")
            else -> collect(docDirs, "DOC_ANY")
        }

        return found
            .distinctBy { "${it.name}|${it.sizeBytes}" }
            .sortedByDescending { it.lastModified }
            .take(limit)
    }

    fun executeRule(ctx: Context, rule: WhatsAppRule, selectedMediaOverride: List<ScannedWaMedia>? = null): ToolExecutionResult {
        ensureLoaded(ctx)
        val apiKey = Prefs(ctx).getTaskApiKey()
        if (apiKey.isBlank()) {
            return ToolExecutionResult(true, "run_whatsapp_rule", "पहले Gemini API Key सेट करें।", "ERROR: Missing API Key")
        }

        runningRuleIdFlow.value = rule.id
        try {
            val matchedLogs = getMatchingLogs(ctx, rule.targetChats, rule.timeRange)
            val scannedMedia = when {
                selectedMediaOverride != null -> selectedMediaOverride.take(MAX_MEDIA_PER_RUN)
                rule.dataScope.equals("TEXT", true) -> emptyList()
                else -> scanWhatsAppMedia(rule.dataScope, rule.timeRange, MAX_MEDIA_PER_RUN)
            }

            if (matchedLogs.isEmpty() && scannedMedia.isEmpty()) {
                val permNote = if (!hasAllFilesAccess()) {
                    " (Note: 'All Files Access' परमिशन अभी बंद है—WhatsApp Documents पढ़ने के लिए इसे ऑन करें।)"
                } else ""
                val archivedHint = if (rule.isArchived) {
                    " यह Archived चैट है, इसलिए नोटिफ़िकेशन नहीं आते—WhatsApp में एक बार PDF डाउनलोड कर लें या AI स्क्रीन रीडर चलाएँ।"
                } else ""
                val msg = "रूल '${rule.name}' के लिए (${rule.timeRange}) कोई नया WhatsApp मैसेज या बिल फ़ाइल नहीं मिली।$permNote$archivedHint"
                updateRuleRunStatus(ctx, rule, "No matching data (${rule.timeRange})")
                return ToolExecutionResult(true, "run_whatsapp_rule", msg, "EMPTY: $msg")
            }

            if (rule.outputFormat.equals("EXCEL", true) && scannedMedia.isNotEmpty() && MeeraPythonBillBridge.canRunTermuxPython(ctx)) {
                val pyRes = MeeraPythonBillBridge.runBatchExcelJob(ctx, rule, scannedMedia, apiKey)
                if (pyRes != null) {
                    val st = if (pyRes.rawDataForAi.contains("VERIFIED_SUCCESS")) {
                        "Python OK: ${scannedMedia.size} files -> EXCEL"
                    } else {
                        pyRes.spokenReply.take(60)
                    }
                    updateRuleRunStatus(ctx, rule, st)
                    return pyRes
                }
            }

            val extracted = extractStructuredDataWithGemini(apiKey, rule, matchedLogs, scannedMedia.take(8))
            if (extracted.length < 40) {
                val err = "बिलों से सटीक डेटा नहीं निकल पाया (नकली डेटा नहीं बनाया गया)। बेहतर एक्यूरेसी के लिए Termux Permission ऑन रखें।"
                updateRuleRunStatus(ctx, rule, "Extraction incomplete")
                return ToolExecutionResult(true, "run_whatsapp_rule", err, "FAILED: Short/empty extraction")
            }
            if (extracted.isBlank()) {
                val err = "Gemini से बिल/चैट डेटा एक्सट्रैक्ट नहीं हो पाया, कृपया एक बार फिर कोशिश करें।"
                updateRuleRunStatus(ctx, rule, "Extraction failed")
                return ToolExecutionResult(true, "run_whatsapp_rule", err, "FAILED: Empty extraction")
            }

            val fmt = rule.outputFormat.uppercase()
            if (fmt == "SUMMARY") {
                updateRuleRunStatus(ctx, rule, "Summary ready (${matchedLogs.size} msgs, ${scannedMedia.size} files)")
                return ToolExecutionResult(
                    true,
                    "run_whatsapp_rule",
                    extracted.take(360),
                    "VERIFIED_SUCCESS: WhatsApp Rule '${rule.name}' summary (${matchedLogs.size} msgs, ${scannedMedia.size} files):\n$extracted"
                )
            }

            val dateTag = SimpleDateFormat("ddMMyyyy", Locale.US).format(Date())
            val safeTitle = "${rule.name.replace(Regex("[^a-zA-Z0-9_\\- ]"), "").trim().replace(" ", "_")}_$dateTag"
            val studioInstruction = buildString {
                append("Create a clean, industrial $fmt report from the following verified WhatsApp Connector data.\n")
                append("Rule Name: ${rule.name}\n")
                append("User Custom Requirements & Columns:\n${rule.customPrompt}\n\n")
                append("Extracted Verified Data:\n$extracted")
            }

            val studioRes = MeeraFileStudio.createOrEditFile(
                ctx = ctx,
                outputFormat = fmt,
                instruction = studioInstruction,
                fileQuery = "none",
                fileTitle = safeTitle
            )
            val statusShort = if (studioRes.rawDataForAi.contains("VERIFIED_SUCCESS")) {
                "Done: ${scannedMedia.size} files, ${matchedLogs.size} msgs -> $fmt"
            } else {
                "Issue: ${studioRes.spokenReply.take(60)}"
            }
            updateRuleRunStatus(ctx, rule, statusShort)
            return studioRes
        } catch (e: Exception) {
            MeeraDebugLog.log("WA_CONNECTOR", "executeRule error: ${e.message}")
            updateRuleRunStatus(ctx, rule, "Error: ${e.message?.take(50)}")
            return ToolExecutionResult(
                true,
                "run_whatsapp_rule",
                "WhatsApp रूल चलाने में दिक्कत आई: ${e.message}",
                "ERROR: ${e.message}"
            )
        } finally {
            runningRuleIdFlow.value = null
        }
    }

    private fun updateRuleRunStatus(ctx: Context, rule: WhatsAppRule, status: String) {
        saveRule(ctx, rule.copy(lastRunAt = System.currentTimeMillis(), lastRunStatus = status))
    }

    private fun extractStructuredDataWithGemini(
        apiKey: String,
        rule: WhatsAppRule,
        logs: List<WhatsAppLogEntry>,
        media: List<ScannedWaMedia>
    ): String {
        val parts = JSONArray()
        val timeFmt = SimpleDateFormat("dd-MM HH:mm", Locale.US)

        val prompt = buildString {
            append("You are Meera AI's WhatsApp Connector Data Extractor.\n")
            append("Rule Name: ${rule.name}\n")
            append("Target Chats/Groups: ${rule.targetChats.joinToString(", ").ifBlank { "Any" }}\n")
            append("Time Range: ${rule.timeRange}\n")
            append("USER'S EXACT CUSTOM RULE / COLUMNS:\n${rule.customPrompt}\n\n")
            append("INSTRUCTIONS:\n")
            append("1. Inspect EVERY attached WhatsApp PDF/Image and WhatsApp message log below.\n")
            append("2. Ignore non-bill / irrelevant spam images or general notices if the rule asks for bills/dispatch data.\n")
            append("3. Extract all requested columns accurately with zero hallucination. Mark any blurry/uncertain number with [CHECK].\n")
            append("4. Return a clean, complete Markdown table + totals summary ready for Excel/PDF/Word generation.\n\n")
            if (logs.isNotEmpty()) {
                append("=== WHATSAPP MESSAGE LOGS (${logs.size}) ===\n")
                for (l in logs.takeLast(60)) {
                    append("[${timeFmt.format(Date(l.timeMs))}] [${l.chatTitle}] ${l.sender}: ${l.text}\n")
                }
            }
            if (media.isNotEmpty()) {
                append("\n=== ATTACHED WHATSAPP MEDIA FILES (${media.size}) ===\n")
                for (m in media) {
                    append("- ${m.name} (${m.kind}, ${timeFmt.format(Date(m.lastModified))})\n")
                }
            }
        }
        parts.put(JSONObject().put("text", prompt))

        for (m in media) {
            val f = File(m.path)
            if (!f.exists() || !f.canRead()) continue
            if (m.kind == "PDF" && f.length() <= MAX_PDF_BYTES) {
                try {
                    val b64 = Base64.encodeToString(f.readBytes(), Base64.NO_WRAP)
                    parts.put(
                        JSONObject().put(
                            "inline_data",
                            JSONObject().put("mime_type", "application/pdf").put("data", b64)
                        )
                    )
                } catch (_: Exception) {}
            } else if (m.kind == "IMAGE") {
                val jpegBytes = compressImageFile(f, 1280)
                if (jpegBytes != null) {
                    val b64 = Base64.encodeToString(jpegBytes, Base64.NO_WRAP)
                    parts.put(
                        JSONObject().put(
                            "inline_data",
                            JSONObject().put("mime_type", "image/jpeg").put("data", b64)
                        )
                    )
                }
            }
        }

        val models = listOf("gemini-3.8-flash", "gemini-3.5-flash", "gemini-3.5-flash-lite")
        for (model in models) {
            try {
                val url = URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 20_000
                    readTimeout = 60_000
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json")
                    setRequestProperty("x-goog-api-key", apiKey)
                }
                val body = JSONObject()
                    .put("contents", JSONArray().put(JSONObject().put("parts", parts)))
                    .put("generationConfig", JSONObject().put("temperature", 0.1).put("maxOutputTokens", 4096))
                conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }

                val code = conn.responseCode
                val respText = (if (code in 200..299) conn.inputStream else conn.errorStream)
                    ?.bufferedReader()?.use { it.readText() }.orEmpty()
                if (code in 200..299) {
                    val j = JSONObject(respText)
                    val respParts = j.optJSONArray("candidates")
                        ?.optJSONObject(0)
                        ?.optJSONObject("content")
                        ?.optJSONArray("parts")
                    val sb = StringBuilder()
                    if (respParts != null) {
                        for (i in 0 until respParts.length()) {
                            val p = respParts.optJSONObject(i) ?: continue
                            if (!p.optBoolean("thought", false)) {
                                sb.append(p.optString("text", ""))
                            }
                        }
                    }
                    val out = sb.toString().trim()
                    if (out.isNotEmpty()) {
                        MeeraDebugLog.log("WA_CONNECTOR", "Extracted via $model (${out.length} chars)")
                        return out
                    }
                } else {
                    MeeraDebugLog.log("WA_CONNECTOR", "$model HTTP $code: ${respText.take(120)}")
                }
            } catch (e: Exception) {
                MeeraDebugLog.log("WA_CONNECTOR", "$model err: ${e.message}")
            }
        }
        return ""
    }

    private fun compressImageFile(file: File, maxDim: Int): ByteArray? {
        return try {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, opts)
            var sample = 1
            while (opts.outWidth / sample > maxDim * 2 || opts.outHeight / sample > maxDim * 2) {
                sample *= 2
            }
            val dec = BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample })
                ?: return null
            val scale = minOf(1f, maxDim.toFloat() / maxOf(dec.width, dec.height).toFloat())
            val bmp = if (scale < 1f) {
                Bitmap.createScaledBitmap(dec, (dec.width * scale).toInt(), (dec.height * scale).toInt(), true)
            } else dec
            val baos = ByteArrayOutputStream()
            bmp.compress(Bitmap.CompressFormat.JPEG, 82, baos)
            if (bmp !== dec) bmp.recycle()
            dec.recycle()
            baos.toByteArray()
        } catch (_: Exception) {
            null
        }
    }
}
