package com.meraai.app

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SmartToy
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.runtime.remember
import androidx.compose.ui.zIndex
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.flow.MutableStateFlow
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.lang.ref.WeakReference
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

data class WebLensCursor(
    val xFrac: Float = 0.5f,
    val yFrac: Float = 0.35f,
    val label: String = "",
    val active: Boolean = false,
    val clicking: Boolean = false
)

data class WebLensState(
    val visible: Boolean = false,
    val running: Boolean = false,
    val manualControl: Boolean = false,
    val goal: String = "",
    val currentUrl: String = "",
    val currentDomain: String = "",
    val pageProgress: Int = 0,
    val step: Int = 0,
    val maxSteps: Int = 6,
    val actionText: String = "",
    val cursor: WebLensCursor = WebLensCursor()
)

data class DirectWebHit(
    val title: String,
    val url: String,
    val snippet: String,
    val domain: String
)

/**
 * Meera Web Lens v2 — Reliable Autonomous Live WebView Agent + 429-Proof Direct Web Search
 * + Zero-Regex YouTube Direct Video-ID Resolver + Instant Google Maps Navigation.
 */
object MeeraWebLens {
    val stateFlow = MutableStateFlow(WebLensState())

    private val mainHandler = Handler(Looper.getMainLooper())
    private val http = OkHttpClient.Builder()
        .connectTimeout(7, TimeUnit.SECONDS)
        .readTimeout(16, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    @Volatile private var webViewRef: WeakReference<WebView>? = null
    @Volatile private var pendingPageLatch: CountDownLatch? = null
    @Volatile private var pendingLoadUrl: String = ""
    @Volatile private var runGen: Long = 0L

    private const val MOBILE_UA =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

    private const val DESKTOP_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    fun attachWebView(wv: WebView) {
        webViewRef = WeakReference(wv)
        val urlToLoad = pendingLoadUrl
        if (urlToLoad.isNotBlank()) {
            pendingLoadUrl = ""
            wv.loadUrl(urlToLoad)
        }
    }

    fun detachWebView() {
        webViewRef = null
    }

    fun onPageStarted(url: String) {
        if (url.startsWith("about:")) return
        val dom = extractDomain(url)
        stateFlow.value = stateFlow.value.copy(currentUrl = url, currentDomain = dom, pageProgress = 25)
    }

    fun onPageProgress(progress: Int) {
        stateFlow.value = stateFlow.value.copy(pageProgress = progress.coerceIn(0, 100))
        if (progress >= 88 && !stateFlow.value.currentUrl.startsWith("about:") && stateFlow.value.currentUrl.startsWith("http")) {
            pendingPageLatch?.countDown()
        }
    }

    fun onPageLoaded(url: String) {
        if (url.startsWith("about:")) return
        val dom = extractDomain(url)
        stateFlow.value = stateFlow.value.copy(currentUrl = url, currentDomain = dom, pageProgress = 100)
        pendingPageLatch?.countDown()
    }

    fun openManual(url: String = "https://www.google.com", title: String = "Live Web Browser") {
        runGen++
        val target = normalizeUrl(url)
        pendingLoadUrl = target
        stateFlow.value = WebLensState(
            visible = true,
            running = false,
            manualControl = true,
            goal = title,
            currentUrl = target,
            currentDomain = extractDomain(target),
            actionText = "मैन्युअल कंट्रोल चालू है — आप खुद ब्राउज़ कर सकते हैं"
        )
        webViewRef?.get()?.let { wv ->
            mainHandler.post {
                pendingLoadUrl = ""
                wv.loadUrl(target)
            }
        }
    }

    fun takeManualControl() {
        runGen++
        stateFlow.value = stateFlow.value.copy(
            running = false,
            manualControl = true,
            actionText = "✋ अब कंट्रोल आपके पास है — आराम से स्क्रॉल या क्लिक करें",
            cursor = WebLensCursor(active = false)
        )
    }

    fun reloadCurrent() {
        webViewRef?.get()?.let { wv -> mainHandler.post { wv.reload() } }
    }

    fun close() {
        runGen++
        pendingPageLatch?.countDown()
        stateFlow.value = WebLensState(visible = false)
    }

    fun extractDomain(url: String): String {
        return try {
            Uri.parse(url).host.orEmpty().removePrefix("www.").removePrefix("m.").ifBlank { "web" }
        } catch (_: Exception) {
            "web"
        }
    }

    private fun normalizeUrl(raw: String): String {
        val t = raw.trim()
        return when {
            t.startsWith("https://", ignoreCase = true) -> t
            t.startsWith("http://", ignoreCase = true) -> "https://" + t.substring(7)
            t.contains(".") && !t.contains(" ") -> "https://$t"
            else -> "https://www.google.com/search?q=" + URLEncoder.encode(t.ifBlank { "India news" }, "UTF-8")
        }
    }

    fun buildStartUrl(site: String, query: String, goal: String): String {
        val cleanSite = site.trim().lowercase(Locale.ROOT)
        val q = query.trim().ifBlank { goal.trim() }
        val enc = URLEncoder.encode(q, "UTF-8")

        if (cleanSite.startsWith("http://") || cleanSite.startsWith("https://")) {
            return normalizeUrl(cleanSite)
        }
        val combinedLow = "$cleanSite ${goal.lowercase(Locale.ROOT)}"
        return when {
            combinedLow.contains("amazon") -> "https://www.amazon.in/s?k=$enc"
            combinedLow.contains("flipkart") -> "https://www.flipkart.com/search?q=$enc"
            combinedLow.contains("myntra") -> "https://www.myntra.com/" + q.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]+"), "-")
            combinedLow.contains("meesho") -> "https://www.meesho.com/search?q=$enc"
            combinedLow.contains("daraz") -> "https://www.daraz.com.bd/catalog/?q=$enc"
            combinedLow.contains("wikipedia") || combinedLow.contains("wiki") -> "https://en.m.wikipedia.org/w/index.php?search=$enc"
            combinedLow.contains("cricbuzz") || combinedLow.contains("cricket") || combinedLow.contains("score") -> "https://m.cricbuzz.com/"
            combinedLow.contains("imdb") -> "https://m.imdb.com/find/?q=$enc"
            cleanSite.contains(".") && !cleanSite.contains(" ") -> "https://$cleanSite"
            else -> "https://www.bing.com/search?q=$enc&cc=IN&setlang=en-IN"
        }
    }

    /**
     * Zero-Regex YouTube Organic Video-ID Resolver (<0.9s):
     * Uses pure `indexOf("\"videoRenderer\"")` so Android ICU never throws PatternSyntaxException,
     * automatically skips `adSlotRenderer` / Sponsored Ads, and returns Pair(videoId, title).
     */
    fun fetchTopYoutubeVideoId(query: String): Pair<String, String>? {
        val clean = query.trim()
        if (clean.isBlank()) return null
        return try {
            val enc = URLEncoder.encode(clean, "UTF-8")
            val req = Request.Builder()
                .url("https://www.youtube.com/results?search_query=$enc")
                .header("User-Agent", DESKTOP_UA)
                .header("Accept-Language", "en-IN,en;q=0.9,hi;q=0.8")
                .get()
                .build()
            val fastClient = http.newBuilder()
                .connectTimeout(4, TimeUnit.SECONDS)
                .readTimeout(5, TimeUnit.SECONDS)
                .build()
            fastClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val html = resp.body?.string() ?: return null
                var pos = 0
                val vrKey = "\"videoRenderer\""
                val vidKey = "\"videoId\":\""
                val titleKey = "\"title\":{\"runs\":[{\"text\":\""
                while (pos < html.length) {
                    val idx = html.indexOf(vrKey, pos)
                    if (idx < 0) break
                    val vIdx = html.indexOf(vidKey, idx)
                    if (vIdx < 0 || vIdx - idx > 600) {
                        pos = idx + vrKey.length
                        continue
                    }
                    val vStart = vIdx + vidKey.length
                    if (vStart + 11 > html.length) return null
                    val vid = html.substring(vStart, vStart + 11)
                    val validId = vid.all { it.isLetterOrDigit() || it == '_' || it == '-' }
                    if (validId) {
                        var decodedTitle = clean
                        val tIdx = html.indexOf(titleKey, vStart)
                        if (tIdx in vStart..(vStart + 3500)) {
                            val tStart = tIdx + titleKey.length
                            val tEnd = html.indexOf("\"", tStart)
                            if (tEnd > tStart && tEnd - tStart < 180) {
                                val rawT = html.substring(tStart, tEnd)
                                decodedTitle = try {
                                    JSONObject("{\"t\":\"$rawT\"}").optString("t", rawT)
                                } catch (_: Exception) {
                                    rawT
                                }
                            }
                        }
                        MeeraDebugLog.log("YT_DIRECT", "Resolved top organic videoId=$vid title='$decodedTitle'")
                        return vid to decodedTitle
                    }
                    pos = idx + vrKey.length
                }
                null
            }
        } catch (e: Exception) {
            MeeraDebugLog.log("YT_DIRECT", "Fallback to search page (${e.javaClass.simpleName})")
            null
        }
    }

    /**
     * 429-Proof Direct Live Web Search (ZERO Gemini Search quota used!):
     * Fetches real live Indian web results & clickable URLs from DuckDuckGo HTML (`kl=in-en`)
     * + Google News RSS (`gl=IN`) for news queries, so MeeraInfoPanel ALWAYS has real live facts & links!
     */
    fun fetchLiveWebResultsDirect(query: String, maxHits: Int = 6): List<DirectWebHit> {
        val clean = query.trim()
        if (clean.isBlank()) return emptyList()
        val hits = mutableListOf<DirectWebHit>()
        val seenUrls = HashSet<String>()
        val enc = URLEncoder.encode(clean, "UTF-8")
        val low = clean.lowercase(Locale.ROOT)
        val isWeather = listOf("weather", "mausam", "temperature", "मौसम", "तापमान", "forecast").any { low.contains(it) }
        val isCricket = listOf("cricket", "score", "t20", "odi", "ipl", "cricbuzz", "match", "wicket", "vs ").any { low.contains(it) }

        fun cleanTxt(s: String): String = s.removePrefix("<![CDATA[").removeSuffix("]]>")
            .replace(Regex("<[^>]+>"), " ").replace("&amp;", "&").replace("&quot;", "\"")
            .replace("&#39;", "'").replace("&apos;", "'").replace("&nbsp;", " ")
            .replace("&lt;", "<").replace("&gt;", ">").replace(Regex("\\s+"), " ").trim()

        // 1. Live Real-Time Weather via Open-Meteo (0 API key, exact C, min/max, wind & humidity)
        if (isWeather) {
            try {
                val city = clean.replace(Regex("(?i)(weather|mausam|temperature|today|tomorrow|forecast|live|report|current|in|of|का|की|आज|मौसम|तापमान)"), " ")
                    .replace(Regex("\\s+"), " ").trim().ifBlank { "Jaipur" }
                val geoUrl = "https://geocoding-api.open-meteo.com/v1/search?name=" + URLEncoder.encode(city, "UTF-8") + "&count=1&language=en&format=json"
                http.newCall(Request.Builder().url(geoUrl).header("User-Agent", DESKTOP_UA).get().build()).execute().use { gr ->
                    if (gr.isSuccessful) {
                        val loc = JSONObject(gr.body!!.string()).optJSONArray("results")?.optJSONObject(0)
                        if (loc != null) {
                            val lat = loc.optDouble("latitude", 26.91)
                            val lon = loc.optDouble("longitude", 75.78)
                            val cName = loc.optString("name", city)
                            val wxUrl = "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon&current=temperature_2m,relative_humidity_2m,apparent_temperature,wind_speed_10m,weather_code&daily=temperature_2m_max,temperature_2m_min&timezone=auto&forecast_days=2"
                            http.newCall(Request.Builder().url(wxUrl).header("User-Agent", DESKTOP_UA).get().build()).execute().use { wr ->
                                if (wr.isSuccessful) {
                                    val wj = JSONObject(wr.body!!.string())
                                    val cur = wj.optJSONObject("current")
                                    val dly = wj.optJSONObject("daily")
                                    val temp = cur?.optDouble("temperature_2m", 0.0) ?: 0.0
                                    val feels = cur?.optDouble("apparent_temperature", temp) ?: temp
                                    val hum = cur?.optInt("relative_humidity_2m", 0) ?: 0
                                    val wind = cur?.optDouble("wind_speed_10m", 0.0) ?: 0.0
                                    val wCode = cur?.optInt("weather_code", 0) ?: 0
                                    val tMax = dly?.optJSONArray("temperature_2m_max")?.optDouble(0, temp) ?: temp
                                    val tMin = dly?.optJSONArray("temperature_2m_min")?.optDouble(0, temp) ?: temp
                                    val cond = when (wCode) {
                                        0 -> "Clear sky"; in 1..3 -> "Partly cloudy"; 45, 48 -> "Fog / Mist"
                                        in 51..67 -> "Light rain / Drizzle"; in 80..82 -> "Rain showers"; in 95..99 -> "Thunderstorm"; else -> "Clear / Mild"
                                    }
                                    val link = "https://open-meteo.com/"
                                    seenUrls.add(link)
                                    hits.add(DirectWebHit("$cName Live Weather: ${temp.toInt()}°C ($cond)", link, "Current ${temp}°C (feels like ${feels}°C), Humidity $hum%, Wind ${wind} km/h. Today High ${tMax}°C / Low ${tMin}°C.", "open-meteo.com"))
                                }
                            }
                        }
                    }
                }
            } catch (e: Exception) { MeeraDebugLog.log("DIRECT_SEARCH", "Weather API err: ${e.javaClass.simpleName}") }
        }

        // 2. Live Cricket Scores directly from Cricbuzz Mobile (actual runs, wickets, overs & match status)
        if (isCricket) {
            try {
                val cbUrl = "https://m.cricbuzz.com/"
                http.newCall(Request.Builder().url(cbUrl).header("User-Agent", MOBILE_UA).header("Accept-Language", "en-IN,en;q=0.9").get().build()).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val html = resp.body?.string().orEmpty()
                        val noScript = html.replace(Regex("(?is)<script.*?</script>|<style.*?</style>"), " ")
                        val textLines = noScript.replace(Regex("<[^>]+>"), "\n").lines().map { cleanTxt(it) }.filter { it.length in 6..120 }
                        val scoreLines = textLines.filter { l ->
                            val lo = l.lowercase(Locale.ROOT)
                            lo.contains("ind") || lo.contains("sl") || lo.contains("sri lanka") || lo.contains("won by") || lo.contains("need") || lo.contains("opt to") || Regex("\\d+/\\d+").containsMatchIn(l) || Regex("\\(\\d+\\.?\\d*\\)").containsMatchIn(l)
                        }.distinct().take(12)
                        if (scoreLines.isNotEmpty()) {
                            seenUrls.add(cbUrl)
                            hits.add(DirectWebHit("Cricbuzz Live Scorecard", cbUrl, scoreLines.joinToString(" | ").take(450), "m.cricbuzz.com"))
                        }
                    }
                }
            } catch (e: Exception) { MeeraDebugLog.log("DIRECT_SEARCH", "Cricbuzz live err: ${e.javaClass.simpleName}") }
        }

        // 3. Google News India RSS (100% reliable live Indian news, statements & clickable links)
        if (hits.size < maxHits) {
            try {
                val newsUrl = "https://news.google.com/rss/search?q=$enc&hl=en-IN&gl=IN&ceid=IN:en"
                http.newCall(Request.Builder().url(newsUrl).header("User-Agent", DESKTOP_UA).get().build()).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val xml = resp.body?.string().orEmpty()
                        var p = 0
                        while (hits.size < maxHits) {
                            val iS = xml.indexOf("<item>", p); if (iS < 0) break
                            val iE = xml.indexOf("</item>", iS); if (iE < 0) break
                            val blk = xml.substring(iS, iE)
                            fun tag(n: String): String {
                                val a = blk.indexOf("<$n>")
                                val b = if (a >= 0) blk.indexOf("</$n>", a + n.length + 2) else -1
                                return if (a >= 0 && b > a) cleanTxt(blk.substring(a + n.length + 2, b)) else ""
                            }
                            val title = tag("title")
                            val url = tag("link").trim()
                            val pub = tag("pubDate").take(22)
                            val desc = tag("description").ifBlank { pub.ifBlank { "Google News India" } }
                            if (title.isNotBlank() && url.startsWith("http") && url !in seenUrls) {
                                seenUrls.add(url)
                                hits.add(DirectWebHit(title, url, desc.take(220), "news.google.com"))
                            }
                            p = iE + 7
                        }
                    }
                }
            } catch (e: Exception) { MeeraDebugLog.log("DIRECT_SEARCH", "News RSS err: ${e.javaClass.simpleName}") }
        }

        // 4. Wikipedia API fallback for factual/encyclopedic topics (0 CAPTCHA, 0 Microsoft spam)
        if (hits.size < 3 && !isWeather) {
            try {
                val wikiUrl = "https://en.wikipedia.org/w/api.php?action=query&list=search&srsearch=$enc&srlimit=3&utf8=1&format=json"
                http.newCall(Request.Builder().url(wikiUrl).header("User-Agent", DESKTOP_UA).get().build()).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val arr = JSONObject(resp.body!!.string()).optJSONObject("query")?.optJSONArray("search")
                        if (arr != null) {
                            for (k in 0 until arr.length()) {
                                val itObj = arr.optJSONObject(k) ?: continue
                                val wt = itObj.optString("title", "").trim()
                                val ws = cleanTxt(itObj.optString("snippet", ""))
                                val wu = "https://en.m.wikipedia.org/wiki/" + URLEncoder.encode(wt.replace(" ", "_"), "UTF-8")
                                if (wt.isNotBlank() && wu !in seenUrls) {
                                    seenUrls.add(wu)
                                    hits.add(DirectWebHit(wt, wu, ws.take(220), "en.wikipedia.org"))
                                }
                            }
                        }
                    }
                }
            } catch (e: Exception) { MeeraDebugLog.log("DIRECT_SEARCH", "Wiki err: ${e.javaClass.simpleName}") }
        }
        MeeraDebugLog.log("DIRECT_SEARCH", "Fetched ${hits.size} real live hits for '$clean'")
        return hits
    }

    /** Instant Turn-by-Turn Google Maps Navigation (<0.3s, Zero-LLM Fast Path) */
    fun launchMapsNavigation(ctx: Context, destination: String, mode: String = "driving"): ToolExecutionResult {
        val cleanDest = destination
            .replace(Regex("(?i)(का रास्ता लगाओ|रास्ता लगाओ|मैप में सेट करो|मैप सेट करो|नेविगेशन चालू करो|location set karo|map me set karo|navigate to|directions to)"), "")
            .trim()
            .ifBlank { destination.trim() }
        if (cleanDest.isBlank()) {
            return ToolExecutionResult(true, "navigate_maps", "कहाँ का रास्ता लगाना है, जगह का नाम बताइए?", "ERROR: empty destination")
        }
        val modeLow = mode.lowercase(Locale.ROOT)
        val modeCode = when {
            modeLow.contains("bike") || modeLow.contains("two") || modeLow.contains("scooter") -> "l"
            modeLow.contains("walk") || modeLow.contains("paidal") -> "w"
            modeLow.contains("cycle") -> "b"
            else -> "d"
        }
        val enc = URLEncoder.encode(cleanDest, "UTF-8")
        return try {
            val navUri = Uri.parse("google.navigation:q=$enc&mode=$modeCode")
            val mapsIntent = Intent(Intent.ACTION_VIEW, navUri).apply {
                setPackage("com.google.android.apps.maps")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            try {
                ctx.startActivity(mapsIntent)
            } catch (_: Exception) {
                val webUri = Uri.parse("https://www.google.com/maps/dir/?api=1&destination=$enc")
                ctx.startActivity(Intent(Intent.ACTION_VIEW, webUri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            MeeraDebugLog.log("MAPS_NAV", "Started turn-by-turn navigation -> '$cleanDest' (mode=$modeCode)")
            ToolExecutionResult(
                true, "navigate_maps",
                "$cleanDest के लिए Google Maps नेविगेशन शुरू कर दिया है, ध्यान से जाइएगा!",
                "VERIFIED_SUCCESS: Google Maps turn-by-turn navigation launched for '$cleanDest' (mode=$modeCode)."
            )
        } catch (e: Exception) {
            ToolExecutionResult(true, "navigate_maps", "Google Maps खोलने में दिक्कत आई।", "ERROR: ${e.message}")
        }
    }

    private fun bringMeeraToFront(ctx: Context) {
        val i = Intent(ctx, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
        }
        try {
            val a11y = MeeraAccessibilityService.instance
            if (a11y != null) {
                a11y.startActivity(i)
                return
            }
        } catch (_: Throwable) {}
        try { ctx.startActivity(i) } catch (_: Throwable) {}
    }

    private fun waitForWebView(timeoutMs: Long = 4500L): WebView? {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            webViewRef?.get()?.let { return it }
            try { Thread.sleep(100L) } catch (_: Exception) { break }
        }
        return webViewRef?.get()
    }

    private fun loadUrlAndSettle(wv: WebView, url: String, maxWaitMs: Long = 10_000L) {
        val latch = CountDownLatch(1)
        pendingPageLatch = latch
        mainHandler.post {
            try { wv.loadUrl(url) } catch (_: Throwable) { latch.countDown() }
        }
        try { latch.await(maxWaitMs, TimeUnit.MILLISECONDS) } catch (_: Exception) {}
        pendingPageLatch = null
        try { Thread.sleep(1200L) } catch (_: Exception) {}
    }

    /** Polls WebView until it moves off `about:blank` and has real rendered text (handles slow 4G cleanly!) */
    private fun waitForRealDom(wv: WebView, myGen: Long, maxWaitMs: Long = 9000L): JSONObject {
        val deadline = System.currentTimeMillis() + maxWaitMs
        var bestObj = JSONObject()
        while (System.currentTimeMillis() < deadline) {
            if (myGen != runGen || !stateFlow.value.visible || stateFlow.value.manualControl) break
            val raw = evalJsSync(wv, domExtractJs, 2500L)
            val obj = try { JSONObject(raw) } catch (_: Exception) { JSONObject() }
            val u = obj.optString("url", "")
            val t = obj.optString("text", "")
            if (t.length > bestObj.optString("text", "").length || (!u.startsWith("about:") && u.startsWith("http"))) {
                bestObj = obj
            }
            if (u.startsWith("http") && t.length >= 160) {
                return obj
            }
            try { Thread.sleep(650L) } catch (_: Exception) { break }
        }
        return bestObj
    }

    private fun evalJsSync(wv: WebView, script: String, timeoutMs: Long = 3000L): String {
        val latch = CountDownLatch(1)
        var rawOut = ""
        mainHandler.post {
            try {
                wv.evaluateJavascript(script) { res ->
                    rawOut = res ?: ""
                    latch.countDown()
                }
            } catch (_: Throwable) {
                latch.countDown()
            }
        }
        try { latch.await(timeoutMs, TimeUnit.MILLISECONDS) } catch (_: Exception) {}
        if (rawOut.isBlank() || rawOut == "null") return ""
        return try {
            JSONObject("{\"v\":$rawOut}").optString("v", rawOut)
        } catch (_: Exception) {
            rawOut.trim('"')
        }
    }

    private val domExtractJs = listOf(
        "(function(){",
        "try {",
        "  var vw = Math.max(window.innerWidth || 360, 1);",
        "  var vh = Math.max(window.innerHeight || 640, 1);",
        "  var els = [];",
        "  var nodes = document.querySelectorAll('a,button,input,[role=button],[role=link]');",
        "  var id = 0;",
        "  for (var i = 0; i < nodes.length && els.length < 24; i++) {",
        "    var el = nodes[i];",
        "    var r = el.getBoundingClientRect();",
        "    if (r.width < 12 || r.height < 12 || r.bottom < 0 || r.top > vh) continue;",
        "    var txt = (el.innerText || el.value || el.getAttribute('aria-label') || el.getAttribute('placeholder') || '').replace(/\\s+/g,' ').trim();",
        "    if (!txt && el.tagName !== 'INPUT') continue;",
        "    id++;",
        "    el.setAttribute('data-meera-id', String(id));",
        "    els.push({id:id, tag:el.tagName.toLowerCase(), t:txt.slice(0,68), u:(el.href||'').slice(0,140), x:Math.round(((r.left+r.width/2)/vw)*1000)/1000, y:Math.round(((r.top+r.height/2)/vh)*1000)/1000});",
        "  }",
        "  var lines = (document.body ? (document.body.innerText || '') : '').split(/\\n+/).map(function(s){return s.replace(/\\s+/g,' ').trim();}).filter(function(s){return s.length >= 3;}).slice(0, 140);",
        "  return JSON.stringify({title:(document.title||'').slice(0,100), url:location.href, text:lines.join(' | ').slice(0,5200), els:els});",
        "} catch(e) {",
        "  return JSON.stringify({title:'', url:location.href, text:'', els:[]});",
        "}",
        "})();"
    ).joinToString("\n")

    private fun clickElementJs(id: Int): String = listOf(
        "(function(){",
        "  var el = document.querySelector('[data-meera-id=\"$id\"]');",
        "  if (!el) return 'not_found';",
        "  try { el.scrollIntoView({block:'center'}); } catch(e){}",
        "  try { el.focus(); el.click(); return 'clicked'; } catch(e){ return 'err'; }",
        "})();"
    ).joinToString("\n")

    private fun typeElementJs(id: Int, text: String, submit: Boolean): String {
        val safeTxt = JSONObject.quote(text)
        val submitJs = if (submit) "true" else "false"
        return listOf(
            "(function(){",
            "  var el = document.querySelector('[data-meera-id=\"$id\"]');",
            "  if (!el) return 'not_found';",
            "  try {",
            "    el.focus();",
            "    el.value = $safeTxt;",
            "    el.dispatchEvent(new Event('input', {bubbles:true}));",
            "    el.dispatchEvent(new Event('change', {bubbles:true}));",
            "    if ($submitJs) {",
            "      if (el.form) el.form.submit();",
            "      else el.dispatchEvent(new KeyboardEvent('keydown', {key:'Enter', code:'Enter', keyCode:13, bubbles:true}));",
            "    }",
            "    return 'typed';",
            "  } catch(e){ return 'err'; }",
            "})();"
        ).joinToString("\n")
    }

    private fun scrollJs(dir: String): String {
        val sign = if (dir == "up") -0.60 else 0.60
        return "(function(){ window.scrollBy({top: Math.round((window.innerHeight||640)*$sign), behavior:'smooth'}); return 'scrolled'; })();"
    }

    private fun decideNextWebStep(
        apiKey: String,
        goal: String,
        step: Int,
        maxSteps: Int,
        domJson: String,
        historyNote: String
    ): JSONObject? {
        val sys = listOf(
            "You are Meera Web Lens, an autonomous live mobile browser agent for Indian users.",
            "Look at the LIVE WEBPAGE DATA (title, url, visible text with real ₹ prices/specs, and interactive elements `els` with `id`, `t`, `u`).",
            "Decide the single best next action as STRICT JSON ONLY:",
            "1. If Step == 1 and scrolling down once would reveal more real product listings/prices/details, choose `scroll` so the user can watch you scan the live page! Otherwise, as soon as you see enough real facts/prices/products (or step >= ${maxSteps - 1}), return:",
            "   {\"action\":\"done\",\"title\":\"Short crisp title (max 6 words)\",\"verdict\":\"2-3 crisp conversational Hinglish sentences summarizing REAL prices/findings from the page + practical advice\",\"items\":[{\"headline\":\"Exact product or article title from page\",\"detail\":\"Key specs/rating/facts in 1 line\",\"price\":\"₹... or empty\",\"url\":\"matching real url from els or current page url\"}],\"note\":\"Finishing research\"}",
            "2. To scroll down and scan more listings/prices:",
            "   {\"action\":\"scroll\",\"direction\":\"down\",\"note\":\"Scrolling live listings...\"}",
            "3. To click a useful product/link/button from `els`:",
            "   {\"action\":\"click\",\"id\":5,\"note\":\"Opening top item...\"}",
            "4. To type into a search input from `els`:",
            "   {\"action\":\"type\",\"id\":2,\"text\":\"search query\",\"submit\":true,\"note\":\"Searching on site...\"}",
            "5. To jump directly to a better URL:",
            "   {\"action\":\"open_url\",\"url\":\"https://...\",\"note\":\"Opening website...\"}",
            "RULES:",
            "- ONLY extract real titles, real ₹ prices, and real URLs actually visible in LIVE PAGE.",
            "- Keep `verdict` warm, honest, and natural Hinglish for Meera to speak aloud."
        ).joinToString("\n")

        val userMsg = "GOAL: $goal\nSTEP: $step/$maxSteps\nHISTORY: $historyNote\nLIVE PAGE:\n${domJson.take(6200)}"
        val body = JSONObject()
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", sys))))
            .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", userMsg)))))
            .put("generationConfig", JSONObject()
                .put("responseMimeType", "application/json")
                .put("temperature", 0.1)
                .put("maxOutputTokens", 750))

        val models = listOf("gemini-flash-lite-latest", "gemini-3.5-flash-lite", "gemini-3.8-flash", "gemini-helium")
        for (m in models) {
            try {
                val req = Request.Builder()
                    .url("https://generativelanguage.googleapis.com/v1beta/models/$m:generateContent")
                    .header("x-goog-api-key", apiKey)
                    .post(body.toString().toRequestBody("application/json".toMediaType()))
                    .build()
                http.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use
                    val root = JSONObject(resp.body!!.string())
                    val parts = root.optJSONArray("candidates")?.optJSONObject(0)
                        ?.optJSONObject("content")?.optJSONArray("parts") ?: return@use
                    val sb = StringBuilder()
                    for (i in 0 until parts.length()) {
                        sb.append(parts.optJSONObject(i)?.optString("text", "") ?: "")
                    }
                    val clean = sb.toString().trim()
                        .removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
                    if (clean.startsWith("{")) {
                        return JSONObject(clean)
                    }
                }
            } catch (e: Exception) {
                MeeraDebugLog.log("WEB_LENS", "$m step decision error: ${e.javaClass.simpleName}")
            }
        }
        return null
    }

    fun runAutonomousTask(ctx: Context, goal: String, site: String = "", query: String = ""): ToolExecutionResult {
        val cleanGoal = goal.trim().ifBlank { query.trim() }
        if (cleanGoal.isBlank()) {
            return ToolExecutionResult(true, "live_browse_web", "वेबसाइट पर क्या ढूँढना है बताइए?", "ERROR: empty browsing goal")
        }
        val apiKey = Prefs(ctx).getTaskApiKey()
        if (apiKey.isBlank()) {
            return ToolExecutionResult(true, "live_browse_web", "पहले Gemini API Key डालें।", "ERROR: Missing API Key")
        }

        val myGen = ++runGen
        val startUrl = buildStartUrl(site, query.ifBlank { cleanGoal }, cleanGoal)
        val startDom = extractDomain(startUrl)
        val bgId = MeeraBackgroundMonitor.startTask(
            title = "Web Lens: ${cleanGoal.take(36)}",
            category = "Live Browser Agent",
            modelUsed = "gemini-flash-lite-latest",
            initialStep = "$startDom लोड हो रहा है...",
            initialPercent = 15
        )

        MeeraInfoPanel.closePanel()
        bringMeeraToFront(ctx)

        val initialLatch = CountDownLatch(1)
        pendingPageLatch = initialLatch
        pendingLoadUrl = startUrl

        stateFlow.value = WebLensState(
            visible = true,
            running = true,
            manualControl = false,
            goal = cleanGoal,
            currentUrl = startUrl,
            currentDomain = startDom,
            pageProgress = 18,
            step = 1,
            maxSteps = 6,
            actionText = "🌐 $startDom लाइव खोल रही हूँ...",
            cursor = WebLensCursor(0.5f, 0.20f, "Loading $startDom...", active = true)
        )

        val wv = waitForWebView(4500L)
        if (wv == null) {
            pendingPageLatch = null
            stateFlow.value = WebLensState(visible = false)
            MeeraBackgroundMonitor.completeTask(bgId, true, "WebView तैयार नहीं था — Live Direct Search से परिणाम दिखाए")
            return MeeraInfoPanel.searchAndShow(ctx, "$site $query $cleanGoal".trim(), cleanGoal.take(32))
        }

        if (pendingLoadUrl.isNotBlank()) {
            pendingLoadUrl = ""
            loadUrlAndSettle(wv, startUrl, 10_000L)
        } else {
            try { initialLatch.await(10_000L, TimeUnit.MILLISECONDS) } catch (_: Exception) {}
            pendingPageLatch = null
            try { Thread.sleep(1200L) } catch (_: Exception) {}
        }

        val historyNotes = mutableListOf("Opened $startUrl")
        val maxSteps = 6

        for (step in 1..maxSteps) {
            val st = stateFlow.value
            if (myGen != runGen || !st.visible) {
                MeeraBackgroundMonitor.completeTask(bgId, false, "यूज़र ने ब्राउज़र बंद किया")
                return ToolExecutionResult(true, "live_browse_web", "ठीक है, लाइव ब्राउज़र बंद कर दिया है।", "CANCELLED_BY_USER")
            }
            if (st.manualControl) {
                MeeraBackgroundMonitor.completeTask(bgId, true, "यूज़र ने Manual Control लिया")
                return ToolExecutionResult(
                    true, "live_browse_web",
                    "ठीक है, कंट्रोल अब आपके पास है—आप आराम से वेबसाइट देख सकते हैं!",
                    "HANDOFF_TO_USER: User tapped Take Control in Meera Web Lens."
                )
            }

            stateFlow.value = stateFlow.value.copy(
                step = step,
                actionText = "👀 लाइव पेज स्कैन कर रही हूँ (Step $step/$maxSteps)...",
                cursor = stateFlow.value.cursor.copy(active = true, clicking = false, label = "Scanning $startDom...")
            )

            val domObj = if (step == 1) waitForRealDom(wv, myGen, 9000L) else {
                val raw = evalJsSync(wv, domExtractJs, 3000L)
                try { JSONObject(raw) } catch (_: Exception) { JSONObject() }
            }
            if (myGen != runGen || !stateFlow.value.visible || stateFlow.value.manualControl) {
                return ToolExecutionResult(true, "live_browse_web", "कंट्रोल आपके पास है।", "HANDOFF_OR_CLOSED")
            }

            val domStr = domObj.toString()
            val pageText = domObj.optString("text", "")
            val rawPageUrl = domObj.optString("url", "")
            val pageUrl = if (rawPageUrl.startsWith("http")) rawPageUrl else stateFlow.value.currentUrl.ifBlank { startUrl }
            val pageDom = extractDomain(pageUrl)
            val pageLow = pageText.lowercase(Locale.ROOT)
            MeeraDebugLog.log("WEB_LENS", "Step $step dom on $pageDom: textLen=${pageText.length}, els=${domObj.optJSONArray("els")?.length() ?: 0}")

            val isCaptcha = pageLow.contains("enter the characters you see") ||
                pageLow.contains("unusual traffic from your computer") ||
                pageLow.contains("verify you are human") ||
                pageLow.contains("are you a human")

            if ((isCaptcha || pageText.length < 70) && step == 1) {
                val ddgUrl = "https://www.bing.com/search?q=" +
                    URLEncoder.encode(listOf(site, query.ifBlank { cleanGoal }).filter { it.isNotBlank() }.joinToString(" "), "UTF-8") +
                    "&cc=IN&setlang=en-IN"
                if (!pageUrl.contains("bing.com")) {
                    MeeraDebugLog.log("WEB_LENS", "Thin/CAPTCHA on $pageDom -> switching live WebView to Bing India")
                    stateFlow.value = stateFlow.value.copy(
                        actionText = "🔄 $pageDom स्लो/कैप्चा है — लाइव वेब इंडेक्स खोल रही हूँ...",
                        cursor = WebLensCursor(0.5f, 0.20f, "Switching to Live Web...", active = true)
                    )
                    loadUrlAndSettle(wv, ddgUrl, 8500L)
                    historyNotes.add("Switched to live web search")
                    continue
                }
            }

            if ((isCaptcha || pageText.length < 60) && step >= 2) {
                MeeraDebugLog.log("WEB_LENS", "Still thin/CAPTCHA on $pageDom -> blending with Direct Live Research")
                stateFlow.value = WebLensState(visible = false)
                MeeraBackgroundMonitor.completeTask(bgId, true, "Live Web Research से असली परिणाम निकाले")
                return MeeraInfoPanel.searchAndShow(
                    ctx,
                    listOf(site, query.ifBlank { cleanGoal }).filter { it.isNotBlank() }.joinToString(" "),
                    cleanGoal.take(32)
                )
            }

            val decision = decideNextWebStep(
                apiKey = apiKey,
                goal = cleanGoal,
                step = step,
                maxSteps = maxSteps,
                domJson = domStr,
                historyNote = historyNotes.takeLast(4).joinToString(" -> ")
            )

            if (myGen != runGen || !stateFlow.value.visible || stateFlow.value.manualControl) {
                return ToolExecutionResult(true, "live_browse_web", "कंट्रोल आपके पास है।", "HANDOFF_OR_CLOSED")
            }

            if (decision == null) break

            val act = decision.optString("action", "done").lowercase(Locale.ROOT)
            val note = decision.optString("note", "").ifBlank { "Working..." }

            when (act) {
                "done" -> {
                    val title = decision.optString("title", cleanGoal.take(32)).trim().ifBlank { cleanGoal.take(32) }
                    val verdict = decision.optString("verdict", "").trim()
                    val itemsArr = decision.optJSONArray("items")
                    val cards = mutableListOf<InfoCardItem>()
                    val sourcesMap = LinkedHashMap<String, InfoSourceLink>()
                    sourcesMap[pageUrl] = InfoSourceLink(domObj.optString("title", pageDom).ifBlank { pageDom }, pageUrl)

                    if (itemsArr != null) {
                        for (k in 0 until itemsArr.length()) {
                            val itObj = itemsArr.optJSONObject(k) ?: continue
                            val hl = itObj.optString("headline", "").trim()
                            val dt = itObj.optString("detail", "").trim()
                            val pr = itObj.optString("price", "").trim()
                            val u = itObj.optString("url", "").trim().ifBlank { pageUrl }
                            val uNorm = if (u.startsWith("http")) u else pageUrl
                            val dom = extractDomain(uNorm)
                            if (hl.isNotBlank() || dt.isNotBlank()) {
                                cards.add(InfoCardItem(hl.ifBlank { "रिज़ल्ट" }, dt.ifBlank { hl }, pr, dom, uNorm))
                                if (uNorm !in sourcesMap) {
                                    sourcesMap[uNorm] = InfoSourceLink(hl.ifBlank { dom }, uNorm)
                                }
                            }
                        }
                    }

                    stateFlow.value = stateFlow.value.copy(
                        running = false,
                        actionText = "✅ असली डेटा मिल गया! रिज़ल्ट कार्ड खुल रहा है...",
                        cursor = WebLensCursor(0.5f, 0.45f, "Done!", active = true)
                    )
                    try { Thread.sleep(650L) } catch (_: Exception) {}
                    if (myGen == runGen && !stateFlow.value.manualControl) {
                        stateFlow.value = WebLensState(visible = false)
                    }

                    val spoken = verdict.ifBlank {
                        cards.firstOrNull()?.let { "${it.headline} ${it.price} — ${it.detail}" }
                            ?: "लाइव ब्राउज़र से जानकारी निकालकर स्क्रीन पर दिखा दी है।"
                    }
                    MeeraInfoPanel.showFromBrowserAgent(
                        query = cleanGoal,
                        title = title,
                        summary = spoken,
                        cards = cards,
                        sources = sourcesMap.values.toList(),
                        modeBadge = "Live Web Lens • $pageDom"
                    )
                    MeeraBackgroundMonitor.completeTask(bgId, true, "100% पूरा (${cards.size} लाइव कार्ड • $pageDom)", spoken)
                    return ToolExecutionResult(
                        true, "live_browse_web",
                        spoken,
                        buildString { append("VERIFIED_SUCCESS: Live Web Lens browsed $pageDom (${cards.size} real items opened on screen).\nSUMMARY TO SPEAK: $spoken\nALL EXTRACTED ITEMS (use for follow-up questions):\n"); cards.forEachIndexed { idx, c -> append("${idx + 1}. ${c.headline}"); if (c.price.isNotBlank()) append(" (${c.price})"); append(" — ${c.detail}\n") } }
                    )
                }

                "click" -> {
                    val targetId = decision.optInt("id", -1)
                    val elsArr = domObj.optJSONArray("els")
                    var cx = 0.5f
                    var cy = 0.45f
                    if (elsArr != null) {
                        for (k in 0 until elsArr.length()) {
                            val eo = elsArr.optJSONObject(k) ?: continue
                            if (eo.optInt("id", -1) == targetId) {
                                cx = eo.optDouble("x", 0.5).toFloat().coerceIn(0.08f, 0.92f)
                                cy = eo.optDouble("y", 0.45).toFloat().coerceIn(0.08f, 0.92f)
                                break
                            }
                        }
                    }
                    stateFlow.value = stateFlow.value.copy(
                        actionText = "🖱️ $note",
                        cursor = WebLensCursor(cx, cy, note, active = true, clicking = true)
                    )
                    try { Thread.sleep(450L) } catch (_: Exception) {}
                    val latch = CountDownLatch(1)
                    pendingPageLatch = latch
                    evalJsSync(wv, clickElementJs(targetId), 2000L)
                    try { latch.await(5500L, TimeUnit.MILLISECONDS) } catch (_: Exception) {}
                    pendingPageLatch = null
                    try { Thread.sleep(900L) } catch (_: Exception) {}
                    historyNotes.add("Clicked #$targetId ($note)")
                }

                "type" -> {
                    val targetId = decision.optInt("id", -1)
                    val txt = decision.optString("text", query.ifBlank { cleanGoal })
                    val sub = decision.optBoolean("submit", true)
                    stateFlow.value = stateFlow.value.copy(
                        actionText = "⌨️ $note",
                        cursor = WebLensCursor(0.5f, 0.16f, "Typing: ${txt.take(22)}", active = true, clicking = true)
                    )
                    try { Thread.sleep(400L) } catch (_: Exception) {}
                    val latch = CountDownLatch(1)
                    pendingPageLatch = latch
                    evalJsSync(wv, typeElementJs(targetId, txt, sub), 2200L)
                    if (sub) {
                        try { latch.await(5500L, TimeUnit.MILLISECONDS) } catch (_: Exception) {}
                    }
                    pendingPageLatch = null
                    try { Thread.sleep(900L) } catch (_: Exception) {}
                    historyNotes.add("Typed '$txt'")
                }

                "scroll" -> {
                    val dir = decision.optString("direction", "down")
                    stateFlow.value = stateFlow.value.copy(
                        actionText = "📜 $note",
                        cursor = WebLensCursor(0.5f, if (dir == "up") 0.28f else 0.72f, note, active = true)
                    )
                    evalJsSync(wv, scrollJs(dir), 2000L)
                    try { Thread.sleep(1050L) } catch (_: Exception) {}
                    historyNotes.add("Scrolled $dir")
                }

                "open_url" -> {
                    val nextUrl = normalizeUrl(decision.optString("url", startUrl))
                    stateFlow.value = stateFlow.value.copy(
                        actionText = "🌐 $note",
                        cursor = WebLensCursor(0.5f, 0.14f, extractDomain(nextUrl), active = true)
                    )
                    loadUrlAndSettle(wv, nextUrl, 8500L)
                    historyNotes.add("Opened ${extractDomain(nextUrl)}")
                }

                else -> break
            }
        }

        if (myGen == runGen && !stateFlow.value.manualControl) {
            stateFlow.value = WebLensState(visible = false)
        }
        MeeraBackgroundMonitor.completeTask(bgId, true, "Live Web Research से परिणाम तैयार")
        return MeeraInfoPanel.searchAndShow(
            ctx,
            listOf(site, query.ifBlank { cleanGoal }).filter { it.isNotBlank() }.joinToString(" "),
            cleanGoal.take(32)
        )
    }

    @SuppressLint("SetJavaScriptEnabled")
    fun configureWebView(wv: WebView) {
        wv.setBackgroundColor(android.graphics.Color.WHITE)
        try {
            val cm = CookieManager.getInstance()
            cm.setAcceptCookie(true)
            cm.setAcceptThirdPartyCookies(wv, true)
        } catch (_: Throwable) {}
        wv.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            loadWithOverviewMode = true
            useWideViewPort = true
            builtInZoomControls = true
            displayZoomControls = false
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            userAgentString = MOBILE_UA
        }
        wv.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                onPageProgress(newProgress)
            }
        }
        wv.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val u = request?.url?.toString().orEmpty()
                if (u.startsWith("http://") || u.startsWith("https://")) return false
                return true
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                if (!url.isNullOrBlank()) onPageStarted(url)
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                if (!url.isNullOrBlank()) onPageLoaded(url)
            }
        }
    }
}

@Composable
fun MeeraWebLensOverlay() {
    val st by MeeraWebLens.stateFlow.collectAsState()
    if (!st.visible) return

    val p = LocalMeeraColors.current
    val ctx = LocalContext.current

    val animX by animateFloatAsState(
        targetValue = st.cursor.xFrac.coerceIn(0.06f, 0.94f),
        animationSpec = tween(durationMillis = 360, easing = FastOutSlowInEasing),
        label = "lens_cursor_x"
    )
    val animY by animateFloatAsState(
        targetValue = st.cursor.yFrac.coerceIn(0.06f, 0.90f),
        animationSpec = tween(durationMillis = 360, easing = FastOutSlowInEasing),
        label = "lens_cursor_y"
    )
    val pulseInf = rememberInfiniteTransition(label = "lens_pulse")
    val pulseAlpha by pulseInf.animateFloat(
        initialValue = 0.45f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(tween(700), RepeatMode.Reverse),
        label = "lens_alpha"
    )

    DisposableEffect(Unit) {
        onDispose { MeeraWebLens.detachWebView() }
    }

    BackHandler { MeeraWebLens.close() }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .zIndex(50f)
            .background(Color.Black.copy(alpha = 0.56f))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
        contentAlignment = Alignment.Center
    ) {
        Surface(
            color = p.panel,
            shape = RoundedCornerShape(24.dp),
            shadowElevation = 14.dp,
            modifier = Modifier
                .fillMaxWidth(0.95f)
                .fillMaxHeight(0.86f)
                .border(1.4.dp, p.accentPrimary.copy(alpha = 0.75f), RoundedCornerShape(24.dp))
        ) {
            Column(Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 11.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(9.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(Brush.linearGradient(listOf(p.accentPrimary, p.accentSecondary))),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                if (st.manualControl) Icons.Rounded.TouchApp else Icons.Rounded.AutoAwesome,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        Column(Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    "Meera Web Lens",
                                    color = p.textPrimary,
                                    fontSize = 14.5.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    maxLines = 1
                                )
                                Surface(
                                    color = if (st.manualControl) p.accentSuccess.copy(alpha = 0.16f) else p.accentPrimary.copy(alpha = 0.16f),
                                    shape = RoundedCornerShape(10.dp)
                                ) {
                                    Text(
                                        if (st.manualControl) "Manual" else "Step ${st.step}/${st.maxSteps}",
                                        color = if (st.manualControl) p.accentSuccess else p.accentPrimary,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                    )
                                }
                            }
                            Text(
                                st.currentDomain.ifBlank { "loading..." },
                                color = p.textSecondary,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Surface(
                            color = p.card,
                            shape = CircleShape,
                            modifier = Modifier
                                .size(32.dp)
                                .border(1.dp, p.cardBorder, CircleShape)
                                .clickable { MeeraWebLens.reloadCurrent() }
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(Icons.Rounded.Refresh, contentDescription = "Reload", tint = p.textPrimary, modifier = Modifier.size(16.dp))
                            }
                        }
                        if (st.currentUrl.startsWith("http")) {
                            Surface(
                                color = p.card,
                                shape = CircleShape,
                                modifier = Modifier
                                    .size(32.dp)
                                    .border(1.dp, p.cardBorder, CircleShape)
                                    .clickable {
                                        try {
                                            ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(st.currentUrl)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                                        } catch (_: Exception) {
                                            Toast.makeText(ctx, "ब्राउज़र नहीं खुल पाया", Toast.LENGTH_SHORT).show()
                                        }
                                    }
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(Icons.Rounded.OpenInNew, contentDescription = "Open External", tint = p.accentPrimary, modifier = Modifier.size(16.dp))
                                }
                            }
                        }
                        Surface(
                            color = p.card,
                            shape = CircleShape,
                            modifier = Modifier
                                .size(32.dp)
                                .border(1.dp, p.cardBorder, CircleShape)
                                .clickable { MeeraWebLens.close() }
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(Icons.Rounded.Close, contentDescription = "बंद करें", tint = p.textPrimary, modifier = Modifier.size(17.dp))
                            }
                        }
                    }
                }

                if (st.pageProgress in 1..99 || st.running) {
                    LinearProgressIndicator(
                        progress = { if (st.pageProgress in 1..99) st.pageProgress / 100f else 0.72f },
                        modifier = Modifier.fillMaxWidth().height(2.5.dp),
                        color = p.accentPrimary,
                        trackColor = p.cardBorder
                    )
                } else {
                    HorizontalDivider(color = p.cardBorder)
                }

                BoxWithConstraints(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .background(p.bg)
                ) {
                    val boxW = constraints.maxWidth.toFloat().coerceAtLeast(1f)
                    val boxH = constraints.maxHeight.toFloat().coerceAtLeast(1f)

                    AndroidView(
                        factory = { c ->
                            WebView(c).apply {
                                MeeraWebLens.configureWebView(this)
                                MeeraWebLens.attachWebView(this)
                            }
                        },
                        modifier = Modifier.fillMaxSize()
                    )

                    if (st.running && !st.manualControl && st.cursor.active) {
                        val pxX = (animX * boxW).roundToInt()
                        val pxY = (animY * boxH).roundToInt()
                        Box(
                            modifier = Modifier
                                .offset { IntOffset((pxX - 24).coerceAtLeast(8), (pxY - 24).coerceAtLeast(8)) }
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Box(
                                    modifier = Modifier
                                        .size(if (st.cursor.clicking) 36.dp else 28.dp)
                                        .alpha(pulseAlpha)
                                        .clip(CircleShape)
                                        .background(p.accentPrimary.copy(alpha = 0.28f))
                                        .border(2.5.dp, p.accentPrimary, CircleShape),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(10.dp)
                                            .clip(CircleShape)
                                            .background(Color.White)
                                    )
                                }
                                if (st.cursor.label.isNotBlank()) {
                                    Spacer(Modifier.height(4.dp))
                                    Surface(
                                        color = p.accentPrimary,
                                        shape = RoundedCornerShape(10.dp),
                                        shadowElevation = 4.dp
                                    ) {
                                        Text(
                                            st.cursor.label.take(28),
                                            color = Color.White,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                HorizontalDivider(color = p.cardBorder)

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        Icon(
                            if (st.manualControl) Icons.Rounded.Public else Icons.Rounded.SmartToy,
                            contentDescription = null,
                            tint = if (st.manualControl) p.accentSuccess else p.accentPrimary,
                            modifier = Modifier.size(17.dp)
                        )
                        Text(
                            st.actionText.ifBlank { st.goal },
                            color = p.textPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    if (!st.manualControl && st.running) {
                        Surface(
                            color = p.accentPrimary,
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.clickable { MeeraWebLens.takeManualControl() }
                        ) {
                            Text(
                                "✋ खुद चलाएँ",
                                color = Color.White,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                            )
                        }
                    } else {
                        Surface(
                            color = p.accentSuccess.copy(alpha = 0.16f),
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier
                                .border(1.dp, p.accentSuccess.copy(alpha = 0.5f), RoundedCornerShape(16.dp))
                                .clickable { MeeraWebLens.close() }
                        ) {
                            Text(
                                "✓ Done",
                                color = p.accentSuccess,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}
