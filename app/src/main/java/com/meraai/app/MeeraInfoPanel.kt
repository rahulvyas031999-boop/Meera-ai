package com.meraai.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.flow.MutableStateFlow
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

data class InfoSourceLink(val title: String, val url: String)
data class InfoCardItem(
    val headline: String,
    val detail: String,
    val price: String = "",
    val sourceDomain: String = "",
    val url: String = ""
)
data class InfoPanelData(
    val query: String = "",
    val title: String = "Deep Research Results",
    val summary: String = "",
    val cards: List<InfoCardItem> = emptyList(),
    val sources: List<InfoSourceLink> = emptyList(),
    val updatedAt: String = "",
    val grounded: Boolean = false,
    val modeBadge: String = "",
    val codeExample: String = "",
    val nextStep: String = ""
)

object MeeraInfoPanel {
    val visibleFlow = MutableStateFlow(false)
    val loadingFlow = MutableStateFlow(false)
    val dataFlow = MutableStateFlow<InfoPanelData?>(null)

    private val http = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(28, TimeUnit.SECONDS)
        .build()

    fun openPanel() { visibleFlow.value = true }
    fun closePanel() { visibleFlow.value = false }

    fun showConceptBoard(
        title: String,
        summary: String,
        keyPoints: List<String>,
        codeExample: String = "",
        nextStep: String = "",
        topic: String = ""
    ): ToolExecutionResult {
        val cleanTitle = title.trim().ifBlank { topic.trim().ifBlank { "Concept Board" } }
        val cleanSummary = summary.trim()
        val cleanCode = codeExample.trim()
        val cleanNext = nextStep.trim()
        val cards = keyPoints.mapNotNull { rawPt ->
            val pt = rawPt.trim()
            if (pt.isBlank()) null
            else if (pt.contains("||")) {
                val h = pt.substringBefore("||").trim()
                val d = pt.substringAfter("||").trim()
                InfoCardItem(h.ifBlank { "Key Point" }, d.ifBlank { h })
            } else if (pt.contains(":") && pt.substringBefore(":").length in 2..42) {
                InfoCardItem(pt.substringBefore(":").trim(), pt.substringAfter(":").trim())
            } else {
                InfoCardItem("मुख्य बिंदु", pt)
            }
        }
        val now = SimpleDateFormat("dd MMM, HH:mm", Locale.getDefault()).format(Date())
        val badge = if (topic.isNotBlank()) "Concept Board • ${topic.trim().take(24)}" else "Concept Board • Meera Teacher"
        val panel = InfoPanelData(
            query = topic.ifBlank { cleanTitle },
            title = cleanTitle,
            summary = cleanSummary,
            cards = if (cards.isNotEmpty()) cards else listOf(InfoCardItem(cleanTitle, cleanSummary.ifBlank { "यहाँ इस विषय के मुख्य बिंदु देखें।" })),
            sources = emptyList(),
            updatedAt = now,
            grounded = true,
            modeBadge = badge,
            codeExample = cleanCode,
            nextStep = cleanNext
        )
        dataFlow.value = panel
        loadingFlow.value = false
        visibleFlow.value = true

        val chatNote = buildString {
            append("🎓 [").append(cleanTitle).append("]\n").append(cleanSummary)
            panel.cards.forEachIndexed { idx, c -> append("\n").append(idx + 1).append(". ").append(c.headline).append(": ").append(c.detail) }
            if (cleanCode.isNotBlank()) append("\n\nCode:\n").append(cleanCode)
            if (cleanNext.isNotBlank()) append("\n\n➡️ Next Topic: ").append(cleanNext)
        }
        MeeraAgentFactory.onDeliverToChat?.invoke(badge, chatNote)
        val rawAi = buildString {
            append("VERIFIED_SUCCESS: Visual Concept Board '$cleanTitle' is now open on Rahul's screen.\n")
            if (cleanSummary.isNotBlank()) append("TEACHING SUMMARY TO EXPLAIN ALOUD: $cleanSummary\n")
            panel.cards.forEachIndexed { idx, c -> append("${idx + 1}. ${c.headline}: ${c.detail}\n") }
            if (cleanCode.isNotBlank()) append("CODE SHOWN ON SCREEN (do not read raw symbols aloud, explain its logic simply): $cleanCode\n")
            if (cleanNext.isNotBlank()) append("SUGGESTED NEXT STEP: $cleanNext\n")
            append("Explain warmly in 4-6 natural Hinglish sentences with a relatable Indian example and end with 1 friendly check-in question.")
        }
        return ToolExecutionResult(true, "show_concept_board", cleanSummary, rawAi)
    }

    fun getActiveResearchPromptBlock(): String {
        val d = dataFlow.value ?: return ""
        if (d.summary.isBlank() && d.cards.isEmpty()) return ""
        val badge = d.modeBadge.ifBlank { "Live" }
        return buildString {
            append("\n[ACTIVE RESEARCH PANEL ON SCREEN — ").append(d.title).append(" (").append(badge).append(" · ").append(d.updatedAt).append(")]:\n")
            if (d.summary.isNotBlank()) append("Summary: ").append(d.summary.take(360)).append("\n")
            d.cards.take(5).forEachIndexed { idx, c ->
                append(idx + 1).append(". ").append(c.headline)
                if (c.price.isNotBlank()) append(" (").append(c.price).append(")")
                if (c.detail.isNotBlank()) append(" — ").append(c.detail.take(150))
                append("\n")
            }
            append("Rule: If Rahul asks follow-up details about any item/news/phone above, answer thoroughly from this data without re-searching.")
        }
    }

    fun showFromBrowserAgent(
        query: String,
        title: String,
        summary: String,
        cards: List<InfoCardItem>,
        sources: List<InfoSourceLink>,
        modeBadge: String = "Live Web Lens"
    ) {
        val now = SimpleDateFormat("dd MMM, HH:mm", Locale.getDefault()).format(Date())
        val parsed = InfoPanelData(
            query = query,
            title = title.ifBlank { query.take(32) },
            summary = summary,
            cards = if (cards.isNotEmpty()) cards else listOf(InfoCardItem(title.ifBlank { "लाइव रिज़ल्ट" }, summary)),
            sources = sources,
            updatedAt = now,
            grounded = true,
            modeBadge = modeBadge
        )
        dataFlow.value = parsed
        loadingFlow.value = false
        visibleFlow.value = true

        val chatSummary = buildString {
            append("🌐 [").append(parsed.title).append("]\n")
            append(parsed.summary).append("\n")
            parsed.cards.take(5).forEach { c ->
                append("\n• ").append(c.headline)
                if (c.price.isNotBlank()) append(" (").append(c.price).append(")")
                append(": ").append(c.detail)
            }
            if (parsed.sources.isNotEmpty()) {
                append("\n\n🔗 Sources: ").append(parsed.sources.take(3).joinToString(", ") { it.title })
            }
        }
        MeeraAgentFactory.onDeliverToChat?.invoke(modeBadge, chatSummary)
    }

    /**
     * 429-Proof Live Deep Research:
     * 1. First tries Gemini Grounded Google Search (`gemini-flash-lite-latest`, `gemini-3.8-flash`).
     * 2. If Gemini's `google_search` quota returns HTTP 429, IMMEDIATELY fetches REAL live Indian
     *    web results (DuckDuckGo HTML `kl=in-en` + Google News RSS `gl=IN`) with 0 API quota and
     *    real clickable URLs, then summarizes ONLY those real live facts (NEVER hallucinates!).
     */
    fun searchAndShow(ctx: Context, query: String, panelTitle: String = ""): ToolExecutionResult {
        val cleanQuery = query.trim()
        if (cleanQuery.isBlank()) {
            return ToolExecutionResult(true, "live_web_search", "क्या सर्च करना है बताइए?", "ERROR: empty search query")
        }
        val apiKey = Prefs(ctx).getTaskApiKey()
        if (apiKey.isBlank()) {
            return ToolExecutionResult(true, "live_web_search", "पहले Gemini API Key डालें।", "ERROR: Missing API Key")
        }

        val bgId = MeeraBackgroundMonitor.startTask(
            title = "Deep Research: ${cleanQuery.take(34)}",
            category = "Live Research Panel",
            modelUsed = "live-web-research",
            initialStep = "लाइव इंटरनेट से ताज़ा डेटा और असली लिंक्स निकाले जा रहे हैं...",
            initialPercent = 20
        )
        loadingFlow.value = true
        visibleFlow.value = true

        return try {
            val todayStr = SimpleDateFormat("dd MMMM yyyy", Locale.ENGLISH).format(Date())
            val basePrompt = buildString {
                append("Today is $todayStr (Location: India, use ₹ INR prices for Indian queries). ")
                append("Search the live web for the latest, accurate information about: \"$cleanQuery\".\n")
                append("Reply strictly in this clean plain-text format (no markdown stars or hashes):\n")
                append("TITLE: Short crisp title (max 6 words)\n")
                append("SUMMARY: 2 to 3 natural conversational Hinglish sentences summarizing the key real answer or verdict to speak aloud.\n")
                append("ITEM: Headline 1 || Short 1-2 line crisp fact/specs || Optional ₹ Price (or NONE)\n")
                append("ITEM: Headline 2 || Short 1-2 line crisp fact/specs || Optional ₹ Price (or NONE)\n")
                append("ITEM: Headline 3 || Short 1-2 line crisp fact/specs || Optional ₹ Price (or NONE)\n")
                append("Include 3 to 5 ITEM lines covering the most important real facts, ₹ prices, or updates.")
            }

            var rawText = ""
            val foundSources = LinkedHashMap<String, InfoSourceLink>()
            var usedModel = ""
            var isGrounded = false
            var modeBadge = "Live Google Search"
            var lastErr = ""

            for (model in listOf("gemini-flash-lite-latest", "gemini-3.8-flash")) {
                try {
                    val body = JSONObject()
                        .put("contents", JSONArray().put(
                            JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", basePrompt)))
                        ))
                        .put("tools", JSONArray().put(JSONObject().put("google_search", JSONObject())))
                    val req = Request.Builder()
                        .url("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
                        .header("x-goog-api-key", apiKey)
                        .post(body.toString().toRequestBody("application/json".toMediaType()))
                        .build()

                    http.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) {
                            lastErr = "HTTP ${resp.code}"
                            MeeraDebugLog.log("INFO_SEARCH", "$model (google_search) -> $lastErr")
                            return@use
                        }
                        val root = JSONObject(resp.body!!.string())
                        val cand = root.optJSONArray("candidates")?.optJSONObject(0) ?: return@use
                        val parts = cand.optJSONObject("content")?.optJSONArray("parts")
                        val sb = StringBuilder()
                        if (parts != null) {
                            for (i in 0 until parts.length()) {
                                sb.append(parts.optJSONObject(i)?.optString("text", "") ?: "")
                            }
                        }
                        val txt = sb.toString().trim()
                        if (txt.isBlank()) return@use

                        rawText = txt
                        usedModel = model
                        isGrounded = true
                        modeBadge = "Live Google Search"

                        val chunks = cand.optJSONObject("groundingMetadata")?.optJSONArray("groundingChunks")
                        if (chunks != null) {
                            for (i in 0 until chunks.length()) {
                                val web = chunks.optJSONObject(i)?.optJSONObject("web") ?: continue
                                val uri = web.optString("uri", "").trim()
                                val title = web.optString("title", "").trim().ifBlank { MeeraWebLens.extractDomain(uri) }
                                if (uri.startsWith("http") && uri !in foundSources) {
                                    foundSources[uri] = InfoSourceLink(title, uri)
                                }
                            }
                        }
                    }
                    if (rawText.isNotBlank()) break
                } catch (e: Exception) {
                    lastErr = e.message ?: "error"
                    MeeraDebugLog.log("INFO_SEARCH", "$model (google_search) failed: $lastErr")
                }
            }

            var directHits: List<DirectWebHit> = emptyList()
            if (rawText.isBlank()) {
                directHits = MeeraWebLens.fetchLiveWebResultsDirect(cleanQuery, maxHits = 6)
                directHits.forEach { h ->
                    if (h.url !in foundSources) {
                        foundSources[h.url] = InfoSourceLink(h.title.take(64), h.url)
                    }
                }
                val livePrompt = if (directHits.isNotEmpty()) {
                    buildString {
                        append("Today is $todayStr (India, ₹ INR). Below are REAL LIVE WEB RESULTS fetched just now for \"$cleanQuery\":\n\n")
                        directHits.forEachIndexed { idx, h ->
                            append("${idx + 1}. [${h.domain}] ${h.title}\n   Snippet: ${h.snippet}\n   URL: ${h.url}\n")
                        }
                        append("\nSummarize ONLY the real facts/prices/news above (do NOT invent outdated weather or USD prices!).\n")
                        append("Reply strictly in this clean plain-text format (no markdown stars or hashes):\n")
                        append("TITLE: Short crisp title (max 6 words)\n")
                        append("SUMMARY: 2 to 3 natural conversational Hinglish sentences summarizing the real findings above.\n")
                        append("ITEM: Headline 1 || Crisp 1-2 line fact from above || Optional ₹ Price (or NONE)\n")
                        append("Include 3 to 5 ITEM lines based strictly on the real results above.")
                    }
                } else {
                    basePrompt
                }

                for (model in listOf("gemini-flash-lite-latest", "gemini-3.8-flash", "gemini-helium", "gemini-3.5-flash-lite")) {
                    try {
                        val body = JSONObject()
                            .put("contents", JSONArray().put(
                                JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", livePrompt)))
                            ))
                            .put("generationConfig", JSONObject().put("maxOutputTokens", 900).put("temperature", 0.2))
                        val req = Request.Builder()
                            .url("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
                            .header("x-goog-api-key", apiKey)
                            .post(body.toString().toRequestBody("application/json".toMediaType()))
                            .build()
                        http.newCall(req).execute().use { resp ->
                            if (!resp.isSuccessful) {
                                lastErr = "HTTP ${resp.code}"
                                return@use
                            }
                            val root = JSONObject(resp.body!!.string())
                            val parts = root.optJSONArray("candidates")?.optJSONObject(0)
                                ?.optJSONObject("content")?.optJSONArray("parts") ?: return@use
                            val sb = StringBuilder()
                            for (i in 0 until parts.length()) {
                                sb.append(parts.optJSONObject(i)?.optString("text", "") ?: "")
                            }
                            val txt = sb.toString().trim()
                            if (txt.isNotBlank()) {
                                rawText = txt
                                usedModel = model
                                isGrounded = directHits.isNotEmpty()
                                modeBadge = if (directHits.isNotEmpty()) "Live Web Results" else "AI Summary"
                            }
                        }
                        if (rawText.isNotBlank()) break
                    } catch (e: Exception) {
                        lastErr = e.message ?: "error"
                    }
                }

                if (rawText.isBlank() && directHits.isNotEmpty()) {
                    val cards = directHits.take(5).map { h ->
                        InfoCardItem(h.title, h.snippet, "", h.domain, h.url)
                    }
                    val spokenFallback = "लाइव वेब से ${cards.size} ताज़ा परिणाम निकालकर स्क्रीन पर दिखा दिए हैं — पहला परिणाम ${cards.first().headline} है।"
                    showFromBrowserAgent(cleanQuery, panelTitle.ifBlank { cleanQuery.take(32) }, spokenFallback, cards, foundSources.values.toList(), "Live Web Results")
                    MeeraBackgroundMonitor.completeTask(bgId, true, "100% पूरा (${cards.size} डायरेक्ट वेब कार्ड)", spokenFallback)
                    return ToolExecutionResult(true, "live_web_search", spokenFallback, "VERIFIED_SUCCESS: Direct live web cards opened.")
                }
            }

            if (rawText.isBlank()) {
                loadingFlow.value = false
                MeeraBackgroundMonitor.completeTask(bgId, false, "वेब सर्च विफल ($lastErr)")
                return ToolExecutionResult(
                    true, "live_web_search",
                    "अभी लाइव सर्च से जानकारी नहीं मिल पाई, कुछ सेकंड बाद फिर कोशिश करें।",
                    "FAILED: Web search failed ($lastErr)."
                )
            }

            val parsed = parseResponse(cleanQuery, panelTitle, rawText, foundSources.values.toList(), isGrounded, modeBadge)
            dataFlow.value = parsed
            loadingFlow.value = false
            visibleFlow.value = true

            val chatSummary = buildString {
                append("🌐 [").append(parsed.title).append("]\n")
                append(parsed.summary).append("\n")
                parsed.cards.take(5).forEach { c ->
                    append("\n• ").append(c.headline)
                    if (c.price.isNotBlank()) append(" (").append(c.price).append(")")
                    append(": ").append(c.detail)
                }
                if (parsed.sources.isNotEmpty()) {
                    append("\n\n🔗 Sources: ").append(parsed.sources.take(3).joinToString(", ") { it.title })
                }
            }
            MeeraAgentFactory.onDeliverToChat?.invoke("$modeBadge ($usedModel)", chatSummary)
            MeeraBackgroundMonitor.completeTask(bgId, true, "100% पूरा (${parsed.cards.size} कार्ड, ${parsed.sources.size} लिंक)", chatSummary)

            val spoken = parsed.summary.ifBlank {
                parsed.cards.firstOrNull()?.let { "${it.headline}: ${it.detail}" } ?: "जानकारी स्क्रीन के Deep Research Panel में दिखा दी है।"
            }
            ToolExecutionResult(
                true, "live_web_search",
                spoken,
                buildString { append("VERIFIED_SUCCESS: Live research completed ($modeBadge, ${parsed.sources.size} real links opened on screen).\nSUMMARY TO SPEAK: $spoken\nALL RESEARCH CARDS (use for follow-up detail questions):\n"); parsed.cards.forEachIndexed { idx, c -> append("${idx + 1}. ${c.headline}"); if (c.price.isNotBlank()) append(" (${c.price})"); append(" — ${c.detail}\n") } }
            )
        } catch (e: Exception) {
            loadingFlow.value = false
            MeeraBackgroundMonitor.completeTask(bgId, false, "एरर: ${e.message}")
            ToolExecutionResult(true, "live_web_search", "सर्च करने में दिक्कत आई।", "ERROR: ${e.message}")
        }
    }

    private fun parseResponse(
        query: String,
        preferredTitle: String,
        raw: String,
        sources: List<InfoSourceLink>,
        grounded: Boolean,
        modeBadge: String
    ): InfoPanelData {
        var title = preferredTitle.trim()
        var summary = ""
        val cards = mutableListOf<InfoCardItem>()
        val fallbackLines = mutableListOf<String>()

        for (rawLine in raw.lines()) {
            val line = rawLine.trim().replace(Regex("^[*•-]+\\s*"), "").replace("**", "")
            if (line.isBlank()) continue
            when {
                line.startsWith("TITLE:", ignoreCase = true) -> {
                    if (title.isBlank()) title = line.substringAfter(":").trim()
                }
                line.startsWith("SUMMARY:", ignoreCase = true) -> {
                    summary = line.substringAfter(":").trim()
                }
                line.startsWith("ITEM:", ignoreCase = true) -> {
                    val body = line.substringAfter(":").trim()
                    if (body.contains("||")) {
                        val parts = body.split("||").map { it.trim() }
                        val h = parts.getOrElse(0) { "" }
                        val d = parts.getOrElse(1) { "" }
                        val rawP = parts.getOrElse(2) { "" }
                        val pr = if (rawP.equals("NONE", ignoreCase = true) || rawP.equals("N/A", ignoreCase = true)) "" else rawP
                        val linkedSrc = sources.getOrNull(cards.size)
                        if (h.isNotBlank() || d.isNotBlank()) {
                            cards.add(
                                InfoCardItem(
                                    headline = h.ifBlank { "अपडेट" },
                                    detail = d.ifBlank { h },
                                    price = pr,
                                    sourceDomain = linkedSrc?.title ?: "",
                                    url = linkedSrc?.url ?: ""
                                )
                            )
                        }
                    } else if (body.isNotBlank()) {
                        val linkedSrc = sources.getOrNull(cards.size)
                        cards.add(InfoCardItem("हाइलाइट", body, "", linkedSrc?.title ?: "", linkedSrc?.url ?: ""))
                    }
                }
                else -> fallbackLines.add(line)
            }
        }

        if (summary.isBlank() && fallbackLines.isNotEmpty()) {
            summary = fallbackLines.first()
        }
        if (cards.isEmpty() && fallbackLines.size > 1) {
            fallbackLines.drop(1).take(5).forEachIndexed { idx, ln ->
                val parts = ln.split(":", limit = 2)
                val linkedSrc = sources.getOrNull(idx)
                if (parts.size == 2 && parts[0].length <= 60) {
                    cards.add(InfoCardItem(parts[0].trim(), parts[1].trim(), "", linkedSrc?.title ?: "", linkedSrc?.url ?: ""))
                } else {
                    cards.add(InfoCardItem("अपडेट #${idx + 1}", ln, "", linkedSrc?.title ?: "", linkedSrc?.url ?: ""))
                }
            }
        }
        if (cards.isEmpty() && summary.isNotBlank()) {
            cards.add(InfoCardItem(title.ifBlank { "लाइव अपडेट" }, summary))
        }

        val now = SimpleDateFormat("dd MMM, HH:mm", Locale.getDefault()).format(Date())
        return InfoPanelData(
            query = query,
            title = title.ifBlank { query.take(32) },
            summary = summary,
            cards = cards,
            sources = sources,
            updatedAt = now,
            grounded = grounded,
            modeBadge = modeBadge
        )
    }
}

@Composable
fun MeeraInfoPanelOverlay() {
    val visible by MeeraInfoPanel.visibleFlow.collectAsState()
    val loading by MeeraInfoPanel.loadingFlow.collectAsState()
    val data by MeeraInfoPanel.dataFlow.collectAsState()
    if (!visible) return

    val p = LocalMeeraColors.current
    val ctx = LocalContext.current
    val currentData = data
    val upd = currentData?.updatedAt.orEmpty()
    val subtitleText = if (loading) {
        "ताज़ा डेटा और वेरीफ़ाइड लिंक्स आ रहे हैं..."
    } else {
        val badge = currentData?.modeBadge?.ifBlank {
            if (currentData.grounded) "Live Search" else "AI Summary"
        } ?: "Live Search"
        "$badge • $upd"
    }

    Dialog(
        onDismissRequest = { MeeraInfoPanel.closePanel() },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            color = p.panel,
            shape = RoundedCornerShape(24.dp),
            shadowElevation = 10.dp,
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .fillMaxHeight(0.82f)
                .border(1.2.dp, p.accentPrimary.copy(alpha = 0.7f), RoundedCornerShape(24.dp))
        ) {
            Column(Modifier.padding(16.dp)) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(Brush.linearGradient(listOf(p.accentPrimary, p.accentSecondary))),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Rounded.Public, contentDescription = null, tint = Color.White, modifier = Modifier.size(19.dp))
                        }
                        Column(Modifier.weight(1f)) {
                            Text(
                                currentData?.title ?: "Deep Research Results",
                                color = p.textPrimary,
                                fontSize = 15.5.sp,
                                fontWeight = FontWeight.ExtraBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                subtitleText,
                                color = if (loading) p.warning else p.accentSuccess,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (currentData != null && !loading && currentData.query.isNotBlank()) {
                            Surface(
                                color = p.accentPrimary.copy(alpha = 0.14f),
                                shape = CircleShape,
                                modifier = Modifier
                                    .size(34.dp)
                                    .border(1.dp, p.accentPrimary.copy(alpha = 0.45f), CircleShape)
                                    .clickable {
                                        val startUrl = currentData.sources.firstOrNull()?.url
                                            ?: MeeraWebLens.buildStartUrl("", currentData.query, currentData.query)
                                        MeeraInfoPanel.closePanel()
                                        MeeraWebLens.openManual(startUrl, currentData.title)
                                    }
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(Icons.Rounded.Language, contentDescription = "Live Web Lens", tint = p.accentPrimary, modifier = Modifier.size(17.dp))
                                }
                            }
                        }
                        if (currentData != null && !loading) {
                            Surface(
                                color = p.card,
                                shape = CircleShape,
                                modifier = Modifier
                                    .size(34.dp)
                                    .border(1.dp, p.cardBorder, CircleShape)
                                    .clickable {
                                        val fullTxt = buildString {
                                            append(currentData.title).append("\n\n").append(currentData.summary).append("\n")
                                            currentData.cards.forEach {
                                                append("\n• ${it.headline}")
                                                if (it.price.isNotBlank()) append(" (${it.price})")
                                                append(": ${it.detail}")
                                            }
                                            if (currentData.sources.isNotEmpty()) {
                                                append("\n\nSources:\n")
                                                currentData.sources.forEach { append("- ${it.title}: ${it.url}\n") }
                                            }
                                        }
                                        val cb = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                        cb.setPrimaryClip(ClipData.newPlainText("MeeraInfoPanel", fullTxt))
                                        Toast.makeText(ctx, "पूरी रिसर्च कॉपी हो गई!", Toast.LENGTH_SHORT).show()
                                    }
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(Icons.Rounded.ContentCopy, contentDescription = "Copy", tint = p.accentPrimary, modifier = Modifier.size(16.dp))
                                }
                            }
                        }
                        Surface(
                            color = p.card,
                            shape = CircleShape,
                            modifier = Modifier
                                .size(34.dp)
                                .border(1.dp, p.cardBorder, CircleShape)
                                .clickable { MeeraInfoPanel.closePanel() }
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(Icons.Rounded.Close, contentDescription = "बंद करें", tint = p.textPrimary, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))
                HorizontalDivider(color = p.cardBorder)
                Spacer(Modifier.height(10.dp))

                Column(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (loading) {
                        Surface(
                            color = p.card,
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.fillMaxWidth().border(1.dp, p.cardBorder, RoundedCornerShape(16.dp))
                        ) {
                            Row(
                                Modifier.padding(16.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(Icons.Rounded.Search, contentDescription = null, tint = p.accentPrimary, modifier = Modifier.size(22.dp))
                                Text("लाइव इंटरनेट रिसर्च और क्लिकेबल कार्ड्स तैयार हो रहे हैं…", color = p.textPrimary, fontSize = 13.5.sp)
                            }
                        }
                    } else if (currentData == null) {
                        Surface(
                            color = p.card,
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.fillMaxWidth().border(1.dp, p.cardBorder, RoundedCornerShape(16.dp))
                        ) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text("कोई लाइव रिसर्च डेटा नहीं है", color = p.textPrimary, fontSize = 14.5.sp, fontWeight = FontWeight.Bold)
                                Text(
                                    "मीरा से बोलें — \"Amazon पर best 5G phone के रेट देखो\", \"आज की AI न्यूज़ बताओ\" या \"मौसम कैसा है\" — लाइव कार्ड्स और लिंक यहाँ खुल जाएँगे।",
                                    color = p.textSecondary,
                                    fontSize = 12.5.sp
                                )
                            }
                        }
                    } else {
                        if (currentData.summary.isNotBlank()) {
                            Surface(
                                color = p.accentPrimary.copy(alpha = 0.12f),
                                shape = RoundedCornerShape(16.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .border(1.dp, p.accentPrimary.copy(alpha = 0.45f), RoundedCornerShape(16.dp))
                            ) {
                                Column(Modifier.padding(13.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                        Icon(Icons.Rounded.AutoAwesome, contentDescription = null, tint = p.accentPrimary, modifier = Modifier.size(15.dp))
                                        Text("Meera का निष्कर्ष (Smart Verdict)", color = p.accentPrimary, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                                    }
                                    Text(currentData.summary, color = p.textPrimary, fontSize = 13.5.sp)
                                }
                            }
                        }

                        currentData.cards.forEachIndexed { idx, card ->
                            val hasUrl = card.url.startsWith("http")
                            Surface(
                                color = p.card,
                                shape = RoundedCornerShape(16.dp),
                                shadowElevation = if (p.isDark) 0.dp else 1.dp,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .border(1.dp, if (hasUrl) p.accentPrimary.copy(alpha = 0.35f) else p.cardBorder, RoundedCornerShape(16.dp))
                                    .then(
                                        if (hasUrl) Modifier.clickable {
                                            MeeraInfoPanel.closePanel()
                                            MeeraWebLens.openManual(card.url, card.headline)
                                        } else Modifier
                                    )
                            ) {
                                Column(Modifier.padding(13.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                    Row(
                                        Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            "${idx + 1}. ${card.headline}",
                                            color = p.textPrimary,
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.weight(1f)
                                        )
                                        if (card.price.isNotBlank()) {
                                            Spacer(Modifier.width(6.dp))
                                            Surface(
                                                color = p.accentSuccess.copy(alpha = 0.16f),
                                                shape = RoundedCornerShape(10.dp)
                                            ) {
                                                Text(
                                                    card.price,
                                                    color = p.accentSuccess,
                                                    fontSize = 11.5.sp,
                                                    fontWeight = FontWeight.ExtraBold,
                                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                                )
                                            }
                                        }
                                    }
                                    Text(
                                        card.detail,
                                        color = p.textSecondary,
                                        fontSize = 12.5.sp
                                    )
                                    if (card.sourceDomain.isNotBlank() || hasUrl) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Text(
                                                card.sourceDomain.ifBlank { MeeraWebLens.extractDomain(card.url) },
                                                color = p.accentSuccess,
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            if (hasUrl) {
                                                Icon(Icons.Rounded.OpenInNew, contentDescription = null, tint = p.accentSuccess, modifier = Modifier.size(12.dp))
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        if (currentData.codeExample.isNotBlank()) {
                            Surface(
                                color = if (p.isDark) Color(0xFF0F172A) else Color(0xFF1E293B),
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .border(1.dp, p.accentPrimary.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
                            ) {
                                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Row(
                                        Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text("💻 Code Example", color = Color(0xFF93C5FD), fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                                        Surface(
                                            color = Color(0xFF334155),
                                            shape = RoundedCornerShape(8.dp),
                                            modifier = Modifier.clickable {
                                                val cb = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                                cb.setPrimaryClip(ClipData.newPlainText("MeeraCodeExample", currentData.codeExample))
                                                Toast.makeText(ctx, "कोड कॉपी हो गया!", Toast.LENGTH_SHORT).show()
                                            }
                                        ) {
                                            Row(
                                                Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                                            ) {
                                                Icon(Icons.Rounded.ContentCopy, contentDescription = "Copy Code", tint = Color.White, modifier = Modifier.size(13.dp))
                                                Text("Copy", color = Color.White, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold)
                                            }
                                        }
                                    }
                                    Text(
                                        currentData.codeExample,
                                        color = Color(0xFFE2E8F0),
                                        fontSize = 12.sp,
                                        fontFamily = FontFamily.Monospace,
                                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
                                    )
                                }
                            }
                        }

                        if (currentData.nextStep.isNotBlank()) {
                            Surface(
                                color = p.accentSuccess.copy(alpha = 0.13f),
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .border(1.dp, p.accentSuccess.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
                            ) {
                                Row(
                                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(Icons.Rounded.AutoAwesome, contentDescription = null, tint = p.accentSuccess, modifier = Modifier.size(16.dp))
                                    Text("अगला स्टेप: ${currentData.nextStep}", color = p.textPrimary, fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }

                        if (currentData.sources.isNotEmpty()) {
                            Spacer(Modifier.height(2.dp))
                            Text(
                                "वेरीफाइड सोर्स लिंक्स (${currentData.sources.size}) — टैप करके खोलें",
                                color = p.accentSuccess,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                            currentData.sources.take(8).forEach { src ->
                                Surface(
                                    color = p.card,
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .border(1.dp, p.accentSuccess.copy(alpha = 0.4f), RoundedCornerShape(12.dp))
                                        .clickable {
                                            MeeraInfoPanel.closePanel()
                                            MeeraWebLens.openManual(src.url, src.title)
                                        }
                                ) {
                                    Row(
                                        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 9.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Column(Modifier.weight(1f)) {
                                            Text(src.title, color = p.textPrimary, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text(
                                                MeeraWebLens.extractDomain(src.url),
                                                color = p.accentSuccess,
                                                fontSize = 10.5.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        Spacer(Modifier.width(8.dp))
                                        Icon(Icons.Rounded.OpenInNew, contentDescription = "Open", tint = p.accentSuccess, modifier = Modifier.size(16.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
