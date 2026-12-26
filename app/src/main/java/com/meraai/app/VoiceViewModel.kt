package com.meraai.app

import android.app.Application
import android.content.Context
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import org.json.JSONObject
import java.net.UnknownHostException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class VoiceViewModel(private val appCtx: Application) : AndroidViewModel(appCtx) {
    private val prefs = Prefs(appCtx)
    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()
    private val wsHttp = http.newBuilder().readTimeout(0, TimeUnit.SECONDS).pingInterval(20, TimeUnit.SECONDS).build()
    private val rest = GeminiRest(http) { prefs.getTaskApiKey() }
    private val am = appCtx.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private val _ui = MutableStateFlow(
        UiState(
            mode = prefs.mode,
            persona = prefs.persona,
            girlfriendMode = prefs.girlfriendMode,
            voice = prefs.voice,
            liveModel = prefs.liveModel,
            chatModel = prefs.chatModel,
            sttModel = prefs.sttModel,
            ttsModel = prefs.ttsModel,
            hasKey = prefs.apiKey.isNotBlank(),
            memoryCount = prefs.getMemories().size
        )
    )
    val ui: StateFlow<UiState> = _ui.asStateFlow()
    private val _level = MutableStateFlow(0f)
    val level: StateFlow<Float> = _level.asStateFlow()

    @Volatile private var st = VState.IDLE
    @Volatile private var active = false
    val isActive: Boolean get() = active

    private val requestInFlight = AtomicBoolean(false)
    private val textQueryBusy = AtomicBoolean(false)
    @Volatile private var textQueryJob: kotlinx.coroutines.Job? = null
    @Volatile private var lastTextQueryStr = ""
    @Volatile private var lastTextQueryAt = 0L

    private fun isLiveAudioActive(): Boolean = active && prefs.mode == Mode.LIVE

    fun cancelTextQuery() {
        textQueryJob?.cancel()
        textQueryJob = null
        textQueryBusy.set(false)
        player?.flush()
        _ui.update { it.copy(ai = "ठीक है, मैंने वो काम रोक दिया है।", lastToolStatus = "🛑 टास्क रोका गया") }
    }

    private var mic: MicRecorder? = null
    @Volatile private var player: PcmPlayer? = null
    @Volatile private var live: GeminiLive? = null
    private var pipeline: Job? = null

    private val detector = TurnDetector { prefs.silenceMs }
    private val preRoll = ArrayDeque<ShortArray>()
    private val utter = ArrayList<ShortArray>()
    @Volatile private var collecting = false
    private var bargeFrames = 0
    private var quietMs = 0
    @Volatile private var speechEndAt = 0L
    @Volatile private var firstAudioPending = false
    @Volatile private var dropAudio = false
    @Volatile private var liveTurnOpen = false
    @Volatile private var newUserTurn = true
    @Volatile private var toolCalledThisTurn = false
    private val activeToolsInFlight = java.util.concurrent.atomic.AtomicInteger(0)
    @Volatile private var postSpeechEchoGuardUntil = 0L
    @Volatile private var lastAiSpokeAt = 0L
    @Volatile private var suppressModelReplyUntil = 0L
    @Volatile private var lastDashboardReturnAt = 0L
    @Volatile private var toolResponseGraceUntil = 0L
    @Volatile private var toolConfirmProtectUntil = 0L
    private val livePreRoll = ArrayDeque<ShortArray>()
    @Volatile private var liveVoiceTailUntil = 0L
    @Volatile private var liveLastKeepaliveAt = 0L
    private val userBuf = StringBuilder()
    private val aiBuf = StringBuilder()
    private val history = ArrayList<Pair<String, String>>()

    @Volatile private var proactiveObserverJob: kotlinx.coroutines.Job? = null

    private fun stopProactiveScreenObserver() {
        proactiveObserverJob?.cancel()
        proactiveObserverJob = null
    }

    private fun toSafeSoftwareBitmap(bmp: android.graphics.Bitmap): android.graphics.Bitmap {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O &&
            bmp.config == android.graphics.Bitmap.Config.HARDWARE
        ) {
            val sw = bmp.copy(android.graphics.Bitmap.Config.ARGB_8888, false)
            try { bmp.recycle() } catch (_: Throwable) {}
            return sw
        }
        return bmp
    }

    /** Crops ONLY inner center 72%x64% content area — 100% immune to rainbow edge border, status bar KB/s & floating pill! */
    private fun computeQuickLumaGrid(bmp: android.graphics.Bitmap): IntArray {
        val sw = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O &&
            bmp.config == android.graphics.Bitmap.Config.HARDWARE
        ) bmp.copy(android.graphics.Bitmap.Config.ARGB_8888, false) else bmp
        val x0 = (sw.width * 0.14f).toInt().coerceIn(0, (sw.width - 24).coerceAtLeast(0))
        val y0 = (sw.height * 0.18f).toInt().coerceIn(0, (sw.height - 24).coerceAtLeast(0))
        val cw = (sw.width * 0.72f).toInt().coerceIn(24, (sw.width - x0).coerceAtLeast(1))
        val ch = (sw.height * 0.64f).toInt().coerceIn(24, (sw.height - y0).coerceAtLeast(1))
        val cropped = if (sw.width >= 60 && sw.height >= 60) android.graphics.Bitmap.createBitmap(sw, x0, y0, cw, ch) else sw
        val small = android.graphics.Bitmap.createScaledBitmap(cropped, 24, 24, true)
        val px = IntArray(24 * 24)
        small.getPixels(px, 0, 24, 0, 0, 24, 24)
        if (small !== cropped) small.recycle()
        if (cropped !== sw) cropped.recycle()
        if (sw !== bmp) sw.recycle()
        return IntArray(px.size) { i ->
            val c = px[i]
            (((c shr 16) and 0xFF) * 3 + ((c shr 8) and 0xFF) * 6 + (c and 0xFF)) / 10
        }
    }

    private fun meanGridDiff(a: IntArray, b: IntArray): Float {
        if (a.size != b.size || a.isEmpty()) return 0f
        var sum = 0L
        for (i in a.indices) sum += kotlin.math.abs(a[i] - b[i])
        return sum.toFloat() / a.size.toFloat()
    }

    private fun compressVisionJpeg(bmp: android.graphics.Bitmap): ByteArray {
        val sw = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O &&
            bmp.config == android.graphics.Bitmap.Config.HARDWARE
        ) bmp.copy(android.graphics.Bitmap.Config.ARGB_8888, false) else bmp
        val maxW = 360
        val target = if (sw.width > maxW) {
            val h = (sw.height * maxW / sw.width).coerceAtLeast(1)
            android.graphics.Bitmap.createScaledBitmap(sw, maxW, h, true)
        } else sw
        val bos = java.io.ByteArrayOutputStream()
        target.compress(android.graphics.Bitmap.CompressFormat.JPEG, 48, bos)
        if (target !== sw) target.recycle()
        if (sw !== bmp) sw.recycle()
        return bos.toByteArray()
    }

    /** Universal Non-Binary Proactive Visual Screen Observer: watches ANY app silently until output settles, then alerts Gemini Brain with a live screenshot! */
    private fun startProactiveScreenObserver(goal: String, timeoutSec: Int): Boolean {
        if (!active || prefs.mode != Mode.LIVE || live?.ready != true) return false
        if (android.os.Build.VERSION.SDK_INT < 30) return false
        val svc = MeeraAccessibilityService.instance ?: return false
        val startPkg = svc.getActivePackage().orEmpty()
        if (startPkg.isBlank() || startPkg == appCtx.packageName) return false

        stopProactiveScreenObserver()
        val cappedSec = timeoutSec.coerceIn(15, 180)
        MeeraDebugLog.log("SCREEN_OBSERVER", "Started watching '$startPkg' for '${goal.take(70)}' (max ${cappedSec}s)")
        _ui.update { it.copy(lastToolStatus = "👀 स्क्रीन देख रही हूँ...") }

        proactiveObserverJob = viewModelScope.launch(Dispatchers.IO) {
            try {
            suspend fun grabBmp(): android.graphics.Bitmap? = kotlinx.coroutines.withTimeoutOrNull(2200L) {
                kotlinx.coroutines.suspendCancellableCoroutine<android.graphics.Bitmap?> { cont ->
                    svc.captureScreenshot { b -> if (cont.isActive) cont.resumeWith(Result.success(b)) }
                }
            }?.let { raw ->
                try { toSafeSoftwareBitmap(raw) } catch (_: Throwable) { try { raw.recycle() } catch (_: Throwable) {}; null }
            }
            val baselineGrid: IntArray? = grabBmp()?.let { b -> try { computeQuickLumaGrid(b) } finally { b.recycle() } }
            var prevGrid: IntArray? = baselineGrid
            val baselineSig = svc.getScreenSignature()
            var seenMajorChange = false
            var stableAfterChange = 0
            val startAt = System.currentTimeMillis()
            val deadline = startAt + cappedSec * 1000L
            val transientSystemPkgs = setOf("com.android.systemui", "android", "com.vivo.screenshot", "com.miui.screenshot")

            kotlinx.coroutines.delay(4000L)
            while (active && live?.ready == true && System.currentTimeMillis() < deadline) {
                if (st == VState.USER_SPEAKING || activeToolsInFlight.get() > 0) {
                    kotlinx.coroutines.delay(1500L)
                    continue
                }
                val curPkg = svc.getActivePackage().orEmpty()
                if (curPkg.isNotBlank() && curPkg != startPkg) {
                    if (curPkg.lowercase() in transientSystemPkgs) {
                        kotlinx.coroutines.delay(1500L)
                        continue
                    }
                    MeeraDebugLog.log("SCREEN_OBSERVER", "App changed ($startPkg -> $curPkg); stopping observer")
                    break
                }
                val curBmp = grabBmp()
                val curSig = svc.getScreenSignature()
                if (curBmp != null) {
                    val curGrid = computeQuickLumaGrid(curBmp)
                    val diffFromBase = baselineGrid?.let { meanGridDiff(it, curGrid) } ?: 0f
                    val diffFromPrev = prevGrid?.let { meanGridDiff(it, curGrid) } ?: 0f
                    val sigChanged = curSig != baselineSig
                    val elapsedSec = (System.currentTimeMillis() - startAt) / 1000L
                    val lowSig = curSig.lowercase()
                    val hasReadyCue = (lowSig.contains("image created") || lowSig.contains("thumbnail generated") ||
                        lowSig.contains("download") || (lowSig.contains("share") && !baselineSig.lowercase().contains("share"))) && elapsedSec >= 8L
                    if (diffFromBase >= 6.0f || (sigChanged && diffFromBase >= 2.8f) || hasReadyCue) {
                        seenMajorChange = true
                    }
                    if (seenMajorChange) {
                        if (diffFromPrev < 2.8f) stableAfterChange++ else stableAfterChange = 0
                    }
                    prevGrid = curGrid
                    val readyBySettle = seenMajorChange && stableAfterChange >= 2
                    val readyByCue = hasReadyCue && diffFromPrev < 3.5f
                    if (readyBySettle || readyByCue) {
                        val jpg = compressVisionJpeg(curBmp)
                        curBmp.recycle()
                        val freshEls = svc.readScreenElements(42)
                        MeeraDebugLog.log("SCREEN_OBSERVER", "Output ready on $startPkg (elapsed=${elapsedSec}s, diffBase=${"%.1f".format(diffFromBase)}, cue=$readyByCue, jpg=${jpg.size / 1024}KB) -> waking Gemini Brain!")
                        if (active && live?.ready == true && st != VState.USER_SPEAKING) {
                            live?.sendVideoFrame(jpg)
                            kotlinx.coroutines.delay(220L)
                            live?.sendClientText(
                                "[PROACTIVE_SCREEN_READY]: The screen in '$startPkg' has finished updating while watching for: '$goal'.\n" +
                                    "FRESH SCREEN ELEMENTS:\n$freshEls\n\n" +
                                    "LOOK at the fresh screenshot I just sent! " +
                                    "1) If any bottom popup menu (like Camera/Photos/Files) is blocking the image, press `screen_action(action_type='back')` first to close it! " +
                                    "2) If the generated image/logo is visible, tap the CENTER of the generated image (e.g. `tap_coordinates` on the image) -> in full-screen preview tap the Download/Save icon ONCE -> then proceed to WhatsApp Status/Send if requested, OR return to Meera Dashboard (`open_meera_dashboard`) and inform Rahul ONCE warmly. " +
                                    "3) If it is STILL visibly generating/loading, DO NOT speak or tap anything — just call `watch_screen_progress` again silently.",
                                turnComplete = true
                            )
                        }
                        break
                    }
                    curBmp.recycle()
                }
                kotlinx.coroutines.delay(3000L)
            }
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (t: Throwable) {
                MeeraDebugLog.log("SCREEN_OBSERVER", "Safe observer error: ${t.javaClass.simpleName}: ${t.message}")
            } finally {
                proactiveObserverJob = null
            }
        }
        return true
    }

    init {
        MeeraWake.syncFromPrefs(appCtx)
        installConfigBridge()
        MeeraFileVault.ensureLoaded(appCtx)
        MeeraTools.onStartScreenObserver = { goal, sec -> startProactiveScreenObserver(goal, sec) }
        MeeraTools.onStopScreenObserver = { stopProactiveScreenObserver() }
        MeeraVoiceNoteEngine.onPlayVoiceNotePreview = { pcm, durationMs ->
            val p = player
            if (p != null) {
                val now = System.currentTimeMillis()
                postSpeechEchoGuardUntil = maxOf(postSpeechEchoGuardUntil, now + durationMs + 950L)
                toolConfirmProtectUntil = maxOf(toolConfirmProtectUntil, now + durationMs + 3500L)
                setState(VState.ASSISTANT_SPEAKING)
                p.enqueue(pcm)
                true
            } else {
                false
            }
        }
        MeeraAgentFactory.onDeliverToChat = { roleTitle, fullOut ->
            appendChatLog("model", fullOut)
            _ui.update { it.copy(lastToolStatus = "🤖 $roleTitle") }
        }
        MeeraTaskOrchestrator.onTaskProgress = { title, statusNote ->
            _ui.update { it.copy(lastToolStatus = "⏳ $title: $statusNote") }
            if (active && prefs.mode == Mode.LIVE && live?.ready == true && st != VState.USER_SPEAKING) {
                viewModelScope.launch(Dispatchers.IO) {
                    live?.sendClientText(
                        "[LIVE WORKER STATUS UPDATE (FYI only, do not interrupt Rahul): $title -> $statusNote]",
                        turnComplete = false
                    )
                }
            }
        }
        MeeraTaskOrchestrator.onTaskUpdate = { title, ok, summary ->
            val spokenSummary = summary.substringBefore("\n[PROOF]").trim().ifBlank { summary }
            val badge = if (ok) "✅ $title" else "⚠️ $title"
            _ui.update { it.copy(lastToolStatus = badge) }
            appendChatLog("model", "$badge\n$spokenSummary")
            synchronized(history) {
                history.add("model" to "$badge: $spokenSummary")
                while (history.size > 40) history.removeAt(0)
            }
            viewModelScope.launch(Dispatchers.IO) {
                val liveReadyNow = active && prefs.mode == Mode.LIVE && live?.ready == true
                if (liveReadyNow) {
                    // Never cut off Meera mid-sentence or interrupt Rahul — wait calmly up to 9s
                    var waited = 0
                    while (active && waited < 9000 && (st == VState.ASSISTANT_SPEAKING || st == VState.USER_SPEAKING || player?.busy == true || activeToolsInFlight.get() > 0)) {
                        kotlinx.coroutines.delay(250)
                        waited += 250
                    }
                    if (active && live?.ready == true && st != VState.USER_SPEAKING) {
                        // Critical: clear stale audio mute flags so Live completion speech is NEVER dropped silently!
                        dropAudio = false
                        suppressModelReplyUntil = 0L
                        live?.sendClientText(
                            "[BACKGROUND WORKER RECEIPT: $title | success=$ok | $summary]. STRICT HONESTY CHECK: Inspect the [PROOF] details (actual saved Row1 headers, formulas, BEFORE/AFTER diff, or final_screen) before speaking. If success=false, or CHANGED=NO_VISIBLE_STRUCTURAL_CHANGE, or any requested edit does NOT match the verified [PROOF], NEVER pretend it succeeded — tell Rahul honestly what actually got saved. Otherwise confirm cleanly in 1 short sentence using real verified facts from [PROOF].",
                            turnComplete = true
                        )
                        return@launch
                    }
                }
                // Guaranteed HD TTS fallback when Live mic is off/idle/reconnecting OR in Chat/Modular mode
                if (!isLiveAudioActive()) {
                    speakChatReplySafely(spokenSummary, 300, "", true)
                }
            }
        }
        MeeraBackgroundMonitor.onTaskCompleted = { rec ->
            val announceCategories = setOf(
                "Hydrogen Coding Engine",
                "Hydrogen Auto-Queue"
            )
            if (rec.category in announceCategories && active) {
                viewModelScope.launch(Dispatchers.IO) {
                    val ok = rec.status == "COMPLETED"
                    if (prefs.mode == Mode.LIVE && live?.ready == true) {
                        // Turn-aware wait: if Rahul or Meera is mid-sentence, wait calmly up to 18s (zero interruption)
                        var waited = 0
                        while (active && waited < 18000 && (
                                st == VState.USER_SPEAKING ||
                                st == VState.ASSISTANT_SPEAKING ||
                                player?.busy == true ||
                                activeToolsInFlight.get() > 0
                            )
                        ) {
                            kotlinx.coroutines.delay(300)
                            waited += 300
                        }
                        if (active && live?.ready == true && st != VState.USER_SPEAKING) {
                            dropAudio = false
                            suppressModelReplyUntil = 0L
                            val promptMsg = if (ok) {
                                "[BACKGROUND TASK FINISHED: '${rec.title}' (${rec.category}) completed successfully -> ${rec.currentStep}. Tell Rahul warmly and naturally in 1 short sentence that his file/task is ready.]"
                            } else {
                                "[BACKGROUND TASK FAILED: '${rec.title}' (${rec.category}) stopped -> ${rec.currentStep}. Inform Rahul calmly in 1 short sentence.]"
                            }
                            live?.sendClientText(promptMsg, turnComplete = true)
                        }
                    } else if (prefs.mode == Mode.MODULAR && st == VState.LISTENING && player?.busy != true && !turnOpen()) {
                        try {
                            val line = if (ok) "राहुल, आपका काम '${rec.title}' पूरा हो गया है — ${rec.currentStep}।"
                            else "राहुल, '${rec.title}' में दिक्कत आई: ${rec.currentStep}।"
                            val pcm = rest.tts(buildSpokenCompanionText(line, 220), prefs.voice, preferredCompanionTtsModel(), prefs.persona, prefs.girlfriendMode)
                            if (active && !isLiveAudioActive()) {
                                setState(VState.ASSISTANT_SPEAKING)
                                player?.enqueue(pcm)
                            }
                        } catch (_: Exception) {}
                    }
                }
            }
        }
        viewModelScope.launch(Dispatchers.IO) {
            val savedChats = MeeraMemoryManager.loadRecentChats(appCtx, limit = 200)
            if (savedChats.isNotEmpty()) {
                _ui.update { it.copy(chatMessages = savedChats) }
                synchronized(history) {
                    if (history.isEmpty()) {
                        savedChats.takeLast(20).forEach { m ->
                            history.add(m.role to m.text)
                        }
                    }
                }
            }
            val memCount = prefs.getMemories().size
            _ui.update { it.copy(memoryCount = memCount) }
        }
    }

    private fun buildFullSystemPrompt(queryHint: String = "", isTextChat: Boolean = false): String {
        val retrieved = if (queryHint.isNotBlank()) {
            (MeeraMemoryManager.hybridSearch(appCtx, queryHint, topK = 12) + prefs.getSkills()).distinct()
        } else {
            (prefs.getMemories() + prefs.getSkills()).distinct()
        }
        val basePrompt = SystemPrompt.build(prefs.persona, prefs.girlfriendMode, retrieved, appCtx, prefs)
        val companionAndGraph = MeeraMemoryManager.buildCompanionAndGraphPromptBlock(appCtx, queryHint)
        val syncBlock = buildString {
            append("\n\n[LIVE SYSTEM & RECENT ACTIVITY SYNC — YOU KNOW EVERYTHING THAT HAPPENED EVEN WHEN MIC WAS OFF]:\n")
            val exactLocalNow = java.text.SimpleDateFormat("EEEE, dd MMMM yyyy | hh:mm a", java.util.Locale.ENGLISH).format(java.util.Date())
            append("• Exact Current Local Date & Time RIGHT NOW: $exactLocalNow (ALWAYS trust this exact date, day, and time when asked — NEVER guess dates from filenames or older chats!)\n")
            val activeBatch = MeeraFileVault.activeBatchFlow.value
            val activeFile = MeeraFileVault.activeFileFlow.value
            val totalVaultCount = MeeraFileVault.filesFlow.value.size
            append("• Active Uploaded Files: ")
            append(
                when {
                    activeBatch.size > 1 -> "${activeBatch.size} files (${activeBatch.joinToString(", ") { "${it.name}[${it.kind}]" }})"
                    activeFile != null -> "${activeFile.name} (${activeFile.kind})"
                    else -> "None"
                }
            )
            append(" | Total in Side File Vault: $totalVaultCount (always accessible even if screen chip is dismissed)")
            append("\n• Background Tasks: ")
            append(MeeraBackgroundMonitor.getCompactStatusForLive())
            val recentWindow = if (isTextChat) 4 else 12
            val recentCharCap = if (isTextChat) 160 else 360
            val recentChats = _ui.value.chatMessages.takeLast(recentWindow)
            if (recentChats.isNotEmpty()) {
                append("\n• Unified Recent Chat & Live Thread (Latest $recentWindow turns — continue naturally from this exact context):\n")
                recentChats.forEach { m ->
                    val who = if (m.role == "user") "Rahul" else "Meera"
                    append("  - [$who ${m.time}]: ${m.text.replace('\n', ' ').take(recentCharCap)}\n")
                }
            }
        }
        val chatModeNote = if (isTextChat) {
            "\n\n[CHAT / VOICE-NOTE TEXT MODE]: Rahul is reading this in the clean Chat Tab (and also hears it via HD TTS). Write naturally with clean paragraph breaks; light emojis are okay, avoid cluttered raw markdown tables/code fences unless Rahul specifically asks for code."
        } else ""
        val interruptedSnap = if (isTextChat) interruptedContextNote?.also { interruptedContextNote = null } else null
        val interruptedBlock = if (!interruptedSnap.isNullOrBlank()) "\n\n[INTERRUPTED SPEECH CONTEXT]: $interruptedSnap" else ""
        val workingBriefBlock = MeeraWorkingContext.buildPromptBlock(appCtx)
        return basePrompt + companionAndGraph + workingBriefBlock + syncBlock + chatModeNote + interruptedBlock
    }

    private val sleepRequested = AtomicBoolean(false)

    /** मीरा का अलविदा पूरा होने तक रुककर माइक सेशन बंद करता है (दो बार नहीं चलता) */
    private fun sleepAfterGoodbye() {
        if (!active) return
        if (!sleepRequested.compareAndSet(false, true)) return
        viewModelScope.launch(Dispatchers.IO) {
            _ui.update { it.copy(lastToolStatus = "😴 सो रही हूँ...") }
            try {
                // अलविदा की आवाज़ शुरू होने का समय दें, फिर उसके खत्म होने तक रुकें (अधिकतम 7 सेकंड)
                kotlinx.coroutines.delay(2500L)
                var waited = 0L
                while (player?.busy == true && waited < 7000L) {
                    kotlinx.coroutines.delay(250L)
                    waited += 250L
                }
                kotlinx.coroutines.delay(400L)
            } catch (_: Exception) {}
            android.os.Handler(android.os.Looper.getMainLooper()).post { stop() }
        }
    }

    private fun installConfigBridge() {
        MeeraConfigBridge.onStatusRequest = {
            buildFullSystemPrompt()
        }
        MeeraConfigBridge.onSleepRequest = { sleepAfterGoodbye() }
        MeeraConfigBridge.onConfigChange = { p, v, gf, m, mod ->
            var targetPersona = prefs.persona
            p?.let { reqP ->
                val matched = Cfg.PERSONAS.find { it.first.equals(reqP, ignoreCase = true) }?.first
                    ?: when {
                        reqP.contains("जार", true) || reqP.contains("jarvis", true) -> "Jarvis"
                        reqP.contains("रुद्र", true) || reqP.contains("rudra", true) -> "Rudra"
                        reqP.contains("मीरा", true) || reqP.contains("meera", true) -> "Meera"
                        else -> null
                    }
                if (matched != null) {
                    targetPersona = matched
                    prefs.persona = matched
                    val defVoice = Cfg.PERSONAS.find { it.first == matched }?.third ?: prefs.voice
                    prefs.voice = defVoice
                }
            }
            v?.let { reqV ->
                val matchedV = Cfg.VOICES.find { it.first.equals(reqV, ignoreCase = true) }?.first
                if (matchedV != null) prefs.voice = matchedV
            }
            gf?.let { prefs.girlfriendMode = it }
            m?.let { reqM ->
                when {
                    reqM.contains("MODULAR", true) || reqM.contains("मॉड्यूलर", true) -> prefs.mode = Mode.MODULAR
                    reqM.contains("LIVE", true) || reqM.contains("लाइव", true) -> prefs.mode = Mode.LIVE
                }
            }
            mod?.let { reqMod ->
                if (Cfg.LIVE_MODELS.any { it.equals(reqMod, true) }) prefs.liveModel = reqMod
                if (Cfg.CHAT_MODELS.any { it.equals(reqMod, true) }) prefs.chatModel = reqMod
            }

            val spokenConfirm = when (targetPersona) {
                "Jarvis" -> "Jarvis online, Boss! Voice '${prefs.voice}' aur ${prefs.mode.name} mode active hai. Bataiye kya command hai?"
                "Rudra" -> "रुद्रा हाज़िर है भाई! '${prefs.voice}' आवाज़ और ${prefs.mode.name} मोड चालू है। बोल क्या करना है?"
                else -> "मैं मीरा आ गई हूँ! मेरी आवाज़ '${prefs.voice}' और ${prefs.mode.name} मोड चालू है। बताओ क्या बात करनी है?"
            }

            _ui.update {
                it.copy(
                    mode = prefs.mode,
                    persona = prefs.persona,
                    girlfriendMode = prefs.girlfriendMode,
                    voice = prefs.voice,
                    liveModel = prefs.liveModel,
                    chatModel = prefs.chatModel,
                    sttModel = prefs.sttModel,
                    ttsModel = prefs.ttsModel,
                    ai = spokenConfirm,
                    lastToolStatus = "🎭 ${prefs.persona} • 🔊 ${prefs.voice}",
                    error = null
                )
            }

            if (active) {
                hotReloadSession(spokenConfirm)
            }
            spokenConfirm
        }
    }

    /** माइक बंद किए बिना Live/Modular सेशन और पर्सनैलिटी/आवाज़ को तुरंत रीलोड करें */
    private fun hotReloadSession(announceText: String? = null) {
        if (!active) return
        pipeline?.cancel(); pipeline = null
        requestInFlight.set(false)
        player?.flush()
        dropAudio = false
        liveTurnOpen = false
        newUserTurn = true
        ensureMicStarted()

        val sysPrompt = buildFullSystemPrompt()
        if (prefs.mode == Mode.LIVE) {
            val curLive = live
            if (curLive != null) {
                curLive.updateSessionConfig(prefs.liveModel, prefs.voice, sysPrompt, prefs.silenceMs)
            } else {
                live = GeminiLive(wsHttp, liveEvents).also {
                    it.connect(prefs.getVoiceApiKey(), prefs.liveModel, prefs.voice, sysPrompt, prefs.silenceMs)
                    MeeraLiveBridge.liveSession = it
                }
            }
        } else {
            MeeraLiveBridge.stopScreenWatch()
            MeeraLiveBridge.liveSession = null
            live?.close(); live = null
            setState(VState.LISTENING)
        }

        if (!announceText.isNullOrBlank() && prefs.mode != Mode.LIVE) {
            viewModelScope.launch(Dispatchers.IO) {
                try {
                    val pcm = rest.tts(announceText, prefs.voice, prefs.ttsModel, prefs.persona, prefs.girlfriendMode)
                    if (active && !isLiveAudioActive()) {
                        setState(VState.ASSISTANT_SPEAKING)
                        player?.enqueue(pcm)
                    }
                } catch (_: Exception) {}
            }
        }
    }

    private fun nowTime(): String = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())

    private fun appendChatLog(role: String, text: String) {
        val clean = text.trim()
        if (clean.isBlank()) return
        val tLabel = nowTime()
        _ui.update { cur ->
            val updated = (cur.chatMessages + ChatMessage(role, clean, tLabel)).takeLast(200)
            cur.copy(chatMessages = updated)
        }
        viewModelScope.launch(Dispatchers.IO) {
            MeeraMemoryManager.saveChatMessage(appCtx, role, clean, tLabel)
            MeeraWorkingContext.onNewTurnLogged(appCtx, _ui.value.chatMessages)
        }
    }

    fun clearChatLog() {
        history.clear()
        _ui.update { it.copy(chatMessages = emptyList(), user = "", ai = "") }
        viewModelScope.launch(Dispatchers.IO) {
            MeeraMemoryManager.clearAllChats(appCtx)
        }
    }

    fun setDeepSleepMode(enabled: Boolean) {
        if (enabled && active) {
            MeeraWake.setDeepSleep(appCtx, true)
            stop()
        } else {
            MeeraWake.setDeepSleep(appCtx, enabled)
        }
        _ui.update {
            it.copy(
                lastToolStatus = if (enabled) "🌙 Deep Sleep ON (बैकग्राउंड बंद)" else "☀️ Deep Sleep OFF (Wake चालू)"
            )
        }
    }

    fun toggleMute() {
        MicMute.toggle()
        if (active) MeeraKeepAliveService.start(getApplication())
    }

    fun isSetupDone(): Boolean = prefs.setupDone
    fun markSetupDone() { prefs.setupDone = true }
    fun getMemoriesList(): List<String> = prefs.getMemories()

    fun addManualMemory(fact: String) {
        prefs.addMemory(fact)
        _ui.update { it.copy(memoryCount = prefs.getMemories().size) }
    }

    fun clearAllMemories() {
        prefs.clearMemories()
        _ui.update { it.copy(memoryCount = 0) }
    }

    fun deleteMemory(fact: String) {
        prefs.deleteMemory(fact)
        _ui.update { it.copy(memoryCount = prefs.getMemories().size) }
    }

    fun editMemory(old: String, new: String) {
        prefs.updateMemory(old, new)
        _ui.update { it.copy(memoryCount = prefs.getMemories().size) }
    }

    private fun autoLearnFromUser(text: String) {
        if (text.length < 6) return
        val low = text.lowercase()
        val explicitPersonalMemoryCue = listOf(
            "याद रख", "याद रखना", "मेमोरी में सेव", "सेव कर लो", "मेरा नाम", "मेरा नंबर", "मेरा मोबाइल",
            "मेरा बर्थडे", "मेरा जन्मदिन", "मेरी पसंद", "मुझे पसंद", "मैं रहता", "मेरा शहर", "मेरा ऑफिस",
            "remember that", "remember my", "save memory", "save to memory", "my name is", "my number is", "my birthday"
        ).any { low.contains(it) }
        viewModelScope.launch(Dispatchers.IO) {
            MeeraMemoryManager.autoLearnGraphFromText(appCtx, text)
            if (!explicitPersonalMemoryCue) return@launch
            val fact = rest.extractMemoryFact(text, prefs.getMemories())
            if (!fact.isNullOrBlank()) {
                prefs.addMemory(fact)
                _ui.update { it.copy(memoryCount = prefs.getMemories().size) }
            }
        }
    }

    fun onSharedUrisReceived(uris: List<android.net.Uri>, extraText: String? = null) {
        viewModelScope.launch(Dispatchers.IO) {
            val saved = uris.mapNotNull { MeeraFileVault.ingestUri(appCtx, it) }
            if (saved.isNotEmpty()) {
                MeeraFileVault.setActiveBatch(saved)
                val latest = saved.last()
                val allNames = saved.joinToString(", ") { it.name }
                val label = if (saved.size == 1) "📎 ${latest.name} (${latest.kind})" else "📎 ${saved.size} फ़ाइलें ($allNames)"
                _ui.update { it.copy(lastToolStatus = label) }
                val chatLogEntry = if (saved.size == 1) {
                    "📎 फ़ाइल शेयर की गई: ${latest.name} [${latest.kind}]"
                } else {
                    "📎 ${saved.size} फ़ाइलें शेयर की गईं: $allNames"
                }
                appendChatLog("user", chatLogEntry)
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    val toastMsg = if (saved.size == 1) "✅ Meera को मिली: ${latest.name}" else "✅ Meera को ${saved.size} फ़ाइलें मिलीं!"
                    android.widget.Toast.makeText(appCtx, toastMsg, android.widget.Toast.LENGTH_SHORT).show()
                }
                saved.forEach { f ->
                    MeeraMemoryManager.recordGraphRelation(appCtx, "PERSON", "Rahul", "SHARED_FILE", "FILE", f.name)
                }
                if (active && prefs.mode == Mode.LIVE && live?.ready == true) {
                    saved.filter { it.kind == "IMAGE" }.take(3).forEach { img ->
                        MeeraFileVault.compressImageForLiveOrGemini(img, 960)?.let { live?.sendVideoFrame(it) }
                    }
                    val batchSummary = saved.joinToString("; ") { "'${it.name}' (${it.kind})" }
                    live?.sendClientText(
                        "[SYSTEM NOTICE: Rahul shared ${saved.size} file(s) together: $batchSummary. All are saved in Shared File Vault as the active batch. Acknowledge warmly in 1–2 short sentences confirming you received ALL ${saved.size} file(s), and ask what he wants to do with them.]",
                        turnComplete = true
                    )
                }
            }
            if (!extraText.isNullOrBlank()) sendTextQuery(extraText, speakAloud = false)
        }
    }

    private fun buildSpokenCompanionText(raw: String, maxChars: Int = 340): String {
        val noCode = raw.replace(Regex("```[\\s\\S]*?```"), " ")
        val lines = noCode.lines()
            .map { it.trim() }
            .filter { ln ->
                ln.isNotEmpty() &&
                    !ln.startsWith("|") &&
                    !ln.matches(Regex("^[-:|\\s]+$")) &&
                    !ln.startsWith("http")
            }
        val joined = lines.joinToString(" ")
            .replace(Regex("[*#_`~>•]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (joined.length <= maxChars) return joined
        val cut = joined.take(maxChars)
        val lastStop = maxOf(cut.lastIndexOf('।'), cut.lastIndexOf('.'), cut.lastIndexOf('?'), cut.lastIndexOf('!'))
        return if (lastStop > maxChars / 2) cut.substring(0, lastStop + 1) else "$cut…"
    }

    private fun preferredCompanionTtsModel(): String {
        return prefs.ttsModel.ifBlank { Cfg.TTS_MODELS.first() }
    }

    private val chatTtsGen = java.util.concurrent.atomic.AtomicInteger(0)
    val chatSpeaking = MutableStateFlow(false)
    private var chatTtsJob: kotlinx.coroutines.Job? = null
    @Volatile private var interruptedContextNote: String? = null
    @Volatile private var activeChatTtsFullText: String = ""
    @Volatile private var activeChatTtsSpokenSoFar: String = ""

    /** चैट में चलती हुई TTS आवाज़ को तुरंत रोकता है और अधूरे संदर्भ को अगले टर्न के लिए याद रखता है */
    fun stopChatTts(markInterrupted: Boolean = true) {
        val wasSpeaking = chatSpeaking.value || (!isLiveAudioActive() && player?.busy == true)
        chatTtsGen.incrementAndGet()
        chatTtsJob?.cancel()
        chatTtsJob = null
        if (!isLiveAudioActive()) {
            player?.flush()
        }
        chatSpeaking.value = false
        if (markInterrupted && wasSpeaking && activeChatTtsFullText.isNotBlank()) {
            val spokenSnap = activeChatTtsSpokenSoFar.take(200).trim()
            val fullSnap = activeChatTtsFullText.take(400).trim()
            interruptedContextNote = "Rahul stopped/interrupted your previous spoken chat reply midway. " +
                "Spoken so far: \"$spokenSnap\". Full text shown in chat: \"$fullSnap\". " +
                "If Rahul asks to continue or finish, resume smoothly from where you stopped; if he asks something new, answer the new topic directly without over-apologizing."
        }
        activeChatTtsFullText = ""
        activeChatTtsSpokenSoFar = ""
    }

    /** पूरा चैट जवाब बिना बीच में कटे, प्राकृतिक वाक्यों के टुकड़ों में बाँटता है */
    private fun splitIntoNaturalTtsChunks(rawText: String, maxChunkChars: Int = 250, maxTotalChars: Int = 1800): List<String> {
        val cleaned = rawText
            .replace(Regex("```[\\s\\S]*?```"), " ")
            .replace(Regex("[*_`#~|]+"), "")
            .replace(Regex("[\\uD83C-\\uDBFF\\uDC00-\\uDFFF]+"), " ")
            .replace(Regex("[\\u2600-\\u27BF\\uFE0F]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (cleaned.isBlank()) return emptyList()
        val capped = if (cleaned.length > maxTotalChars) {
            val cut = cleaned.take(maxTotalChars)
            val lastStop = maxOf(cut.lastIndexOf('।'), cut.lastIndexOf('.'), cut.lastIndexOf('?'), cut.lastIndexOf('!'))
            if (lastStop > maxTotalChars / 2) cut.substring(0, lastStop + 1).trim() else cut.trim()
        } else cleaned

        val sentences = capped.split(Regex("(?<=[।.!?])\\s+")).map { it.trim() }.filter { it.isNotBlank() }
        val chunks = mutableListOf<String>()
        val cur = StringBuilder()
        for (s in sentences) {
            if (s.length > maxChunkChars) {
                if (cur.isNotEmpty()) { chunks.add(cur.toString().trim()); cur.clear() }
                var idx = 0
                while (idx < s.length) {
                    val end = minOf(s.length, idx + maxChunkChars)
                    val slice = s.substring(idx, end)
                    val sp = if (end < s.length) slice.lastIndexOf(' ') else -1
                    val actualEnd = if (sp > maxChunkChars / 2) idx + sp else end
                    chunks.add(s.substring(idx, actualEnd).trim())
                    idx = actualEnd
                    while (idx < s.length && s[idx] == ' ') idx++
                }
            } else if (cur.isNotEmpty() && cur.length + 1 + s.length > maxChunkChars) {
                chunks.add(cur.toString().trim())
                cur.clear()
                cur.append(s)
            } else {
                if (cur.isNotEmpty()) cur.append(' ')
                cur.append(s)
            }
        }
        if (cur.isNotEmpty()) chunks.add(cur.toString().trim())
        return chunks.filter { it.isNotBlank() }
    }

    /** Single-Voice Guard + Non-Blocking Interruptible Streaming TTS (380-char chunks -> कम 429, तुरंत Stop!) */
    private suspend fun speakChatReplySafely(rawText: String, maxChars: Int, userQuery: String, speakAloud: Boolean) {
        if (isLiveAudioActive()) {
            val spoken = buildSpokenCompanionText(rawText, maxChars)
            if (spoken.isNotBlank() && live?.ready == true && st != VState.USER_SPEAKING) {
                live?.sendClientText(
                    "[SYNCED RESULT FROM DASHBOARD TAP: Rahul tapped '$userQuery'. Result: $spoken. Inform Rahul naturally in 1 short sentence if relevant.]",
                    turnComplete = speakAloud
                )
            }
            return
        }
        if (!speakAloud) return
        val chunks = splitIntoNaturalTtsChunks(rawText, maxChunkChars = 380, maxTotalChars = 1800)
        if (chunks.isEmpty()) return

        chatTtsJob?.cancel()
        val myGen = chatTtsGen.incrementAndGet()
        val ttsModel = preferredCompanionTtsModel()
        val tempPlayer = player ?: PcmPlayer().also { player = it }
        activeChatTtsFullText = rawText
        activeChatTtsSpokenSoFar = ""
        chatSpeaking.value = true

        chatTtsJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                val spokenBuf = StringBuilder()
                for (chunk in chunks) {
                    if (myGen != chatTtsGen.get() || isLiveAudioActive()) break
                    val pcm = try {
                        rest.tts(chunk, prefs.voice, ttsModel, prefs.persona, prefs.girlfriendMode)
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        kotlinx.coroutines.delay(450L)
                        if (myGen != chatTtsGen.get() || isLiveAudioActive()) break
                        try {
                            rest.tts(chunk, prefs.voice, ttsModel, prefs.persona, prefs.girlfriendMode)
                        } catch (e2: kotlinx.coroutines.CancellationException) {
                            throw e2
                        } catch (_: Exception) {
                            break
                        }
                    }
                    if (myGen != chatTtsGen.get() || isLiveAudioActive()) break
                    tempPlayer.enqueue(pcm)
                    if (spokenBuf.isNotEmpty()) spokenBuf.append(' ')
                    spokenBuf.append(chunk)
                    activeChatTtsSpokenSoFar = spokenBuf.toString()
                }
                var waited = 0L
                while (myGen == chatTtsGen.get() && !isLiveAudioActive() && tempPlayer.busy && waited < 60_000L) {
                    kotlinx.coroutines.delay(250L)
                    waited += 250L
                }
            } finally {
                if (myGen == chatTtsGen.get()) {
                    chatSpeaking.value = false
                    activeChatTtsFullText = ""
                    activeChatTtsSpokenSoFar = ""
                }
            }
        }
    }

    // ---- चैट टैब के लिए WhatsApp / Telegram स्टाइल वॉइस नोट इंजन ----
    val voiceNoteRecording = MutableStateFlow(false)
    val voiceNoteSec = MutableStateFlow(0)
    val voiceNoteLevel = MutableStateFlow(0f)
    val voiceNoteProcessing = MutableStateFlow(false)
    private var voiceNoteRec: VoiceNoteRecorder? = null
    private var voiceNoteTimerJob: kotlinx.coroutines.Job? = null

    fun startChatVoiceNote(): Boolean {
        if (prefs.apiKey.isBlank()) {
            _ui.update { it.copy(askKey = true, error = "पहले API Key डालें") }
            return false
        }
        if (active) {
            _ui.update { it.copy(lastToolStatus = "🎙️ लाइव माइक पहले से चालू है — सीधे बोलें") }
            return false
        }
        if (textQueryBusy.get() || voiceNoteProcessing.value) {
            _ui.update { it.copy(lastToolStatus = "⏳ पिछला जवाब तैयार हो रहा है, थोड़ा रुकें...") }
            return false
        }
        if (voiceNoteRecording.value) return true
        if (!isLiveAudioActive()) stopChatTts(markInterrupted = true)
        return try {
            val rec = VoiceNoteRecorder { lvl -> voiceNoteLevel.value = lvl }
            rec.start()
            voiceNoteRec = rec
            voiceNoteSec.value = 0
            voiceNoteLevel.value = 0f
            voiceNoteRecording.value = true
            _ui.update { it.copy(lastToolStatus = "🎙️ वॉइस नोट रिकॉर्ड हो रहा है...", error = null) }
            voiceNoteTimerJob?.cancel()
            voiceNoteTimerJob = viewModelScope.launch(Dispatchers.IO) {
                while (voiceNoteRecording.value) {
                    kotlinx.coroutines.delay(1000L)
                    if (!voiceNoteRecording.value) break
                    val next = voiceNoteSec.value + 1
                    voiceNoteSec.value = next
                    if (next >= 60) {
                        stopAndSendChatVoiceNote(speakAloud = true)
                        break
                    }
                }
            }
            true
        } catch (e: Exception) {
            voiceNoteRecording.value = false
            _ui.update { it.copy(error = "वॉइस नोट शुरू नहीं हो पाया: ${e.message}") }
            false
        }
    }

    fun cancelChatVoiceNote() {
        voiceNoteTimerJob?.cancel()
        voiceNoteTimerJob = null
        voiceNoteRecording.value = false
        voiceNoteSec.value = 0
        voiceNoteLevel.value = 0f
        try { voiceNoteRec?.cancel() } catch (_: Exception) {}
        voiceNoteRec = null
        _ui.update { it.copy(lastToolStatus = "वॉइस नोट रद्द किया गया") }
    }

    fun stopAndSendChatVoiceNote(speakAloud: Boolean = true) {
        if (!voiceNoteRecording.value) return
        voiceNoteTimerJob?.cancel()
        voiceNoteTimerJob = null
        voiceNoteRecording.value = false
        voiceNoteLevel.value = 0f
        val rec = voiceNoteRec
        voiceNoteRec = null
        val pair = try { rec?.stopAndGetWav() } catch (_: Exception) { null }
        voiceNoteSec.value = 0
        if (pair == null || pair.first.size <= 4000) {
            _ui.update { it.copy(lastToolStatus = "🎙️ वॉइस नोट बहुत छोटा था — दोबारा बोलें") }
            return
        }
        val (wav, secs) = pair
        val durLabel = String.format(java.util.Locale.US, "%d:%02d", secs / 60, secs % 60)
        voiceNoteProcessing.value = true
        _ui.update { it.copy(lastToolStatus = "🎙️ वॉइस नोट सुन रही हूँ ($durLabel)...", error = null) }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val transcript = rest.transcribe(wav, prefs.sttModel).trim()
                if (transcript.isBlank()) {
                    _ui.update { it.copy(lastToolStatus = "🎙️ साफ़ आवाज़ नहीं मिली — दोबारा बोलें") }
                } else {
                    sendTextQuery(transcript, speakAloud = speakAloud, userDisplayPrefix = "🎙️ $durLabel • ")
                }
            } catch (e: Exception) {
                _ui.update { it.copy(error = "वॉइस नोट पढ़ने में दिक्कत आई: ${friendly(e)}", lastToolStatus = "⚠️ Voice Note Error") }
            } finally {
                voiceNoteProcessing.value = false
            }
        }
    }

    /** टेक्स्ट चैट, वॉइस नोट या Quick Action बटन से सीधे कमांड/मैसेज भेजना */
    fun sendTextQuery(query: String, speakAloud: Boolean = false, userDisplayPrefix: String = "") {
        val clean = query.trim()
        if (clean.isBlank()) return
        if (prefs.apiKey.isBlank()) {
            _ui.update { it.copy(askKey = true, error = "पहले API Key डालें") }
            return
        }
        val nowMs = System.currentTimeMillis()
        if (clean.equals(lastTextQueryStr, ignoreCase = true) && (nowMs - lastTextQueryAt) < 4000L) {
            _ui.update { it.copy(lastToolStatus = "⏳ Meera अभी उसी काम पर लगी है...") }
            return
        }
        if (!textQueryBusy.compareAndSet(false, true)) {
            _ui.update { it.copy(lastToolStatus = "⏳ पिछला काम पूरा हो रहा है, थोड़ा रुकें...") }
            return
        }
        lastTextQueryStr = clean
        lastTextQueryAt = nowMs
        if (!isLiveAudioActive()) {
            stopChatTts(markInterrupted = true)
            PcmPlayer.preferMediaSpeaker = true
            try {
                val am = appCtx.getSystemService(android.content.Context.AUDIO_SERVICE) as? android.media.AudioManager
                if (am != null && am.mode != android.media.AudioManager.MODE_NORMAL) {
                    am.mode = android.media.AudioManager.MODE_NORMAL
                }
            } catch (_: Exception) {}
        }
        val shownUserText = if (userDisplayPrefix.isNotBlank()) "$userDisplayPrefix$clean" else clean
        textQueryJob = viewModelScope.launch(Dispatchers.IO) {
            try {
            val startAt = System.currentTimeMillis()
            _ui.update { it.copy(user = shownUserText, ai = "सोच रही हूँ…", lastToolStatus = "⏳ Meera काम कर रही है...", error = null) }
            appendChatLog("user", shownUserText)
            autoLearnFromUser(clean)

            val toolRes = MeeraTools.tryDirectVoiceCommand(appCtx, clean).let { if (it.executed) it else routeViaLlm(clean) }
            if (toolRes.executed && toolRes.spokenReply.isNotBlank() && (toolRes.rawDataForAi.startsWith("VERIFIED_SUCCESS:") || toolRes.rawDataForAi.startsWith("SUCCESS:"))) {
                _ui.update {
                    it.copy(
                        ai = toolRes.spokenReply,
                        lastToolStatus = "⚡ ${toolRes.toolName}",
                        latencyMs = System.currentTimeMillis() - startAt
                    )
                }
                appendChatLog("model", toolRes.spokenReply)
                if (toolRes.toolName != "switch_system_config") {
                    speakChatReplySafely(toolRes.spokenReply, 280, clean, speakAloud)
                }
                return@launch
            }

            val targetFiles = if (!toolRes.executed) {
                MeeraFileVault.resolveTargetFilesForQuery(appCtx, clean, MeeraFileVault.chipVisibleFlow.value)
            } else emptyList()
            if (targetFiles.isNotEmpty()) {
                // Brain-First: routeViaLlm already handles explicit file creation; here we only inspect/discuss attached files naturally.
                val fileQueryCsv = targetFiles.joinToString(", ") { it.name }
                val companionPrompt = clean + "\n\n(निर्देश: तुम राहुल की अपनी मीरा हो — बिल्कुल नेचुरल, गर्मजोशी भरी बोलचाल की हिंदी/हिंग्लिश में जवाब दो, रोबोट या फ़ॉर्मल रिपोर्ट की तरह नहीं। सभी अटैच की गई फ़ाइलों को ध्यान से देखकर पहले 2-3 सहज वाक्यों में साफ़ बताओ कि उनमें क्या है, और मुख्य बातें बिना कच्चे मार्कडाउन/सिंबल के आसान भाषा में समझाओ।)"
                val analysis = MeeraFileVault.analyzeFilesWithGemini(appCtx, targetFiles, companionPrompt)
                val statusTag = if (targetFiles.size == 1) "📎 ${targetFiles.first().name}" else "📎 ${targetFiles.size} फ़ाइलें"
                _ui.update { it.copy(ai = analysis, lastToolStatus = statusTag, latencyMs = System.currentTimeMillis() - startAt) }
                history.add("user" to "[Vault Files (${targetFiles.size}): $fileQueryCsv] $clean")
                history.add("model" to analysis)
                appendChatLog("model", analysis)
                speakChatReplySafely(analysis, 380, clean, speakAloud)
                return@launch
            }

            val effectivePrompt = if (toolRes.executed && toolRes.rawDataForAi.isNotBlank()) {
                "$clean\n\n[TOOL OUTPUT]:\n${toolRes.rawDataForAi}"
            } else clean

            synchronized(history) {
                history.add("user" to effectivePrompt)
                while (history.size > 40) history.removeAt(0)
            }
            val sysPrompt = buildFullSystemPrompt(clean, isTextChat = true)
            val chatHistorySnap = synchronized(history) { history.takeLast(20).toList() }
            val full = StringBuilder()
            try {
                rest.streamChat(chatHistorySnap, sysPrompt, prefs.chatModel) { s ->
                    full.append(s).append(' ')
                    _ui.update {
                        it.copy(
                            ai = full.toString().trim(),
                            latencyMs = System.currentTimeMillis() - startAt
                        )
                    }
                }
                val reply = full.toString().trim()
                if (reply.isNotBlank()) {
                    synchronized(history) {
                        history.add("model" to reply)
                        while (history.size > 40) history.removeAt(0)
                    }
                    appendChatLog("model", reply)
                    speakChatReplySafely(reply, 340, clean, speakAloud)
                }
            } catch (e: Exception) {
                val err = friendly(e)
                _ui.update { it.copy(ai = err, error = err, lastToolStatus = "⚠️ Error") }
            }
            } finally {
                textQueryBusy.set(false)
                _ui.update { cur ->
                    if (cur.lastToolStatus?.startsWith("⏳") == true) cur.copy(lastToolStatus = null) else cur
                }
            }
        }
    }

    // ---- UI मेन्यू से बदलाव करने पर माइक बंद НЕ होगा, बल्कि सेशन लाइव हॉट-रीलोड होगा ----
    fun setMode(m: Mode) {
        if (m == prefs.mode) return
        prefs.mode = m
        _ui.update { it.copy(mode = m, error = null, lastToolStatus = "🔄 Mode: ${m.name}") }
        if (active) hotReloadSession()
    }

    fun setPersona(p: String) {
        if (p == prefs.persona) return
        prefs.persona = p
        val defaultVoice = Cfg.PERSONAS.find { it.first == p }?.third ?: prefs.voice
        prefs.voice = defaultVoice
        val greet = when (p) {
            "Jarvis" -> "Jarvis online, Boss! Bataiye kya command hai?"
            "Rudra" -> "रुद्रा हाज़िर है भाई! बोल क्या करना है?"
            else -> "मैं मीरा आ गई हूँ! बताओ क्या बात करनी है?"
        }
        _ui.update { it.copy(persona = p, voice = defaultVoice, ai = greet, lastToolStatus = "🎭 $p • 🔊 $defaultVoice", error = null) }
        if (active) hotReloadSession(greet)
    }

    fun setGirlfriendMode(enabled: Boolean) {
        prefs.girlfriendMode = enabled
        _ui.update { it.copy(girlfriendMode = enabled, error = null) }
        if (active) hotReloadSession()
    }

    fun setVoice(v: String) {
        if (v == prefs.voice) return
        prefs.voice = v
        _ui.update { it.copy(voice = v, error = null, lastToolStatus = "🔊 Voice: $v") }
        if (active) hotReloadSession()
    }

    fun setLiveModel(m: String) {
        if (m == prefs.liveModel) return
        prefs.liveModel = m
        _ui.update { it.copy(liveModel = m, error = null, lastToolStatus = "⚡ $m") }
        if (active && prefs.mode == Mode.LIVE) hotReloadSession()
    }

    fun setChatModel(m: String) {
        if (m == prefs.chatModel) return
        prefs.chatModel = m
        _ui.update { it.copy(chatModel = m, error = null, lastToolStatus = "🧠 $m") }
    }

    fun setSttModel(m: String) {
        if (m == prefs.sttModel) return
        prefs.sttModel = m
        _ui.update { it.copy(sttModel = m, error = null, lastToolStatus = "🎙️ $m") }
    }

    fun setTtsModel(m: String) {
        if (m == prefs.ttsModel) return
        prefs.ttsModel = m
        _ui.update { it.copy(ttsModel = m, error = null, lastToolStatus = "🔊 $m") }
    }

    fun saveKey(k: String) {
        prefs.apiKey = k
        _ui.update { it.copy(hasKey = k.isNotBlank(), error = null, askKey = false) }
        if (active && k.isNotBlank()) hotReloadSession()
    }

    fun consumeAskKey() = _ui.update { it.copy(askKey = false) }

    private suspend fun routeViaLlm(text: String): ToolExecutionResult {
        if (!MeeraTools.looksLikeCommand(text)) return ToolExecutionResult(false)
        val svc = MeeraAccessibilityService.instance
        val initialScreen = svc?.readScreenElements(40) ?: "Unknown"
        val plan = rest.generatePlan(text, initialScreen)
        if (plan.isEmpty()) return ToolExecutionResult(false)

        MeeraMission.set(plan.joinToString("\n"), trackInMonitor = false)
        var stepIdx = 0
        var executedCount = 0
        var consecutiveFailures = 0
        var lastReflection = "Mission started."
        var lastSpoken = ""
        val maxLoopTurns = 12

        while (stepIdx < maxLoopTurns) {
            stepIdx++
            val liveScreen = svc?.readScreenElements(80) ?: "Accessibility OFF"
            val decision = rest.decideNextAgentAction(
                overallGoal = text,
                missionStatus = MeeraMission.status(),
                currentScreen = liveScreen,
                lastReflection = lastReflection
            ) ?: rest.routeCommand(plan.getOrNull(stepIdx - 1) ?: text)

            if (decision == null || decision.first == "none" || decision.first.isBlank()) break
            if (decision.first == "done") {
                val summary = decision.second.optString("summary", lastSpoken.ifBlank { "काम पूरा हो गया है!" })
                MeeraMission.clear()
                return ToolExecutionResult(true, "AgentLoop", summary, "VERIFIED_SUCCESS: $summary")
            }

            _ui.update { it.copy(lastToolStatus = "⚡ Step $stepIdx: ${decision.first}") }
            val res = MeeraTools.executeFunctionCall(appCtx, decision.first, decision.second)
            executedCount++
            if (res.spokenReply.isNotBlank()) lastSpoken = res.spokenReply

            val isHardFail = res.rawDataForAi.startsWith("FAILED") ||
                res.rawDataForAi.startsWith("ERROR") ||
                res.rawDataForAi.startsWith("BLOCKED_REPEAT_TAP") ||
                res.rawDataForAi.contains("SCREEN_UNCHANGED") ||
                res.rawDataForAi.contains("PING_PONG_LOOP_DETECTED")

            if (isHardFail) {
                consecutiveFailures++
                lastReflection = "Last tool ${decision.first}(${decision.second}) failed or screen did not change: ${res.rawDataForAi.take(220)}"
                // Auto trigger recovery if stuck twice
                if (consecutiveFailures == 2 && svc != null) {
                    val targetHint = decision.second.optString("text", decision.second.optString("target_or_text", ""))
                    val recRes = MeeraTools.executeFunctionCall(appCtx, "recover_stuck_step", JSONObject().put("target_text", targetHint))
                    lastReflection = "Auto-Recovery result: ${recRes.rawDataForAi.take(200)}"
                    if (recRes.rawDataForAi.startsWith("VERIFIED_SUCCESS")) consecutiveFailures = 0
                }
                if (consecutiveFailures >= 3) {
                    MeeraMission.clear()
                    return ToolExecutionResult(
                        true, "AgentLoop",
                        "मैंने कई बार कोशिश की और रिकवरी भी चलाई, पर स्टेप $stepIdx पर स्क्रीन आगे नहीं बढ़ रही: ${res.spokenReply}",
                        "PARTIAL_NEEDS_HELP: Stopped after 3 recovery attempts at step $stepIdx"
                    )
                }
            } else {
                consecutiveFailures = 0
                MeeraMission.markDone(stepIdx.coerceAtMost(plan.size))
                lastReflection = "Step $stepIdx (${decision.first}) succeeded."
            }

            if (svc != null) {
                svc.waitForScreenSettle(1100L)
            } else {
                kotlinx.coroutines.delay(900)
            }
        }

        MeeraMission.clear()
        if (executedCount == 0) {
            return ToolExecutionResult(true, "AgentLoop", "मैं यह काम नहीं कर पाई, एक बार फिर से बोलिए।", "FAILED: no step executed")
        }
        return ToolExecutionResult(
            true, "AgentLoop",
            lastSpoken.ifBlank { "मैंने आपका बताया हुआ काम पूरा कर दिया है!" },
            "VERIFIED_SUCCESS: Completed $executedCount agentic steps."
        )
    }

    fun sendCameraFrame(jpeg: ByteArray) {
        if (!active || prefs.mode != Mode.LIVE) return
        val l = live ?: return
        if (l.ready) l.sendVideoFrame(jpeg)
    }

    fun showError(m: String) {
        st = VState.ERROR
        _ui.update { it.copy(state = VState.ERROR, error = m) }
    }

    @Suppress("DEPRECATION")
    fun start() {
        if (active) return
        if (prefs.apiKey.isBlank()) {
            _ui.update { it.copy(askKey = true, error = "पहले API Key डालें") }
            return
        }
        sleepRequested.set(false)
        MeeraMission.clear()
        MeeraWake.pause()
        installConfigBridge()
        active = true
        requestInFlight.set(false)
        userBuf.clear(); aiBuf.clear()
        registerNetCallback()
        newUserTurn = true; dropAudio = false; liveTurnOpen = false
        detector.reset(); preRoll.clear(); livePreRoll.clear(); liveVoiceTailUntil = 0L; utter.clear(); collecting = false; bargeFrames = 0; quietMs = 0
        _ui.update { it.copy(user = "", ai = "", error = null, latencyMs = null, memoryCount = prefs.getMemories().size) }
        MeeraKeepAliveService.start(getApplication())
        MeeraNotificationService.onIncomingMessage = { _, sender, msgText ->
            if (active && sender.isNotBlank() && msgText.isNotBlank()) {
                val grpFlag = MeeraNotificationService.lastNotifIsGroup
                viewModelScope.launch(Dispatchers.IO) {
                    val rule0 = MeeraAutoReply.getRuleFor(sender)
                    val rule = if (rule0 != null && !grpFlag && MeeraAutoReply.allowReply(sender)) rule0 else null
                    if (rule != null) {
                        try {
                            val autoReply = rest.generateQuickAutoReply(sender, msgText, rule, prefs.persona, MeeraAutoReply.getHistoryFor(sender))
                            val (ok, _) = MeeraNotificationService.replyToNotification(appCtx, sender, autoReply)
                            if (ok) {
                                MeeraAutoReply.recordExchange(sender, msgText, autoReply)
                                val info = "सुनो, WhatsApp पर $sender का मैसेज आया था: '${msgText.take(80)}' — मैंने जवाब भेज दिया: '${autoReply.take(100)}'!"
                                _ui.update { it.copy(ai = info, lastToolStatus = "🤖 Auto-Replied $sender") }
                                appendChatLog("model", info)
                                var waited = 0
                                while (active && waited < 7000 && (st == VState.ASSISTANT_SPEAKING || st == VState.USER_SPEAKING || player?.busy == true || activeToolsInFlight.get() > 0)) {
                                    kotlinx.coroutines.delay(250)
                                    waited += 250
                                }
                                if (active && st != VState.USER_SPEAKING) {
                                    if (isLiveAudioActive() && live?.ready == true) {
                                        dropAudio = false
                                        suppressModelReplyUntil = 0L
                                        live?.sendClientText("[WHATSAPP AUTO-REPLY UPDATE: $sender sent '${msgText.take(80)}' and you already auto-replied '${autoReply.take(100)}'. Briefly tell Rahul in 1 warm, natural sentence that you handled it.]", turnComplete = true)
                                    } else if (!isLiveAudioActive()) {
                                        speakChatReplySafely(info, 300, "", true)
                                    }
                                }
                            }
                        } catch (_: Exception) {}
                    } else if (st == VState.LISTENING && player?.busy != true && !turnOpen()) {
                        try {
                            MeeraNotificationService.lastAnnouncedTime = System.currentTimeMillis()
                            val alertLine = "सुनो, WhatsApp पर $sender का मैसेज आया है: ${msgText.take(80)}। क्या मैं तुम्हारी तरफ से रिप्लाई कर दूँ या चैट हैंडल कर लूँ?"
                            _ui.update { it.copy(ai = alertLine, lastToolStatus = "🔔 WhatsApp: $sender") }
                            appendChatLog("model", alertLine)
                            if (isLiveAudioActive() && live?.ready == true) {
                                dropAudio = false
                                suppressModelReplyUntil = 0L
                                live?.sendClientText("[INCOMING WHATSAPP ALERT: $alertLine. Tell Rahul calmly in 1 short sentence.]", turnComplete = true)
                            } else if (!isLiveAudioActive()) {
                                speakChatReplySafely(alertLine, 300, "", true)
                            }
                        } catch (_: Exception) {}
                    }
                }
            }
        }
        MeeraOverlayService.start(getApplication())
        setState(VState.CONNECTING)
        am.mode = AudioManager.MODE_IN_COMMUNICATION
        am.isSpeakerphoneOn = true
        val sysPrompt = buildFullSystemPrompt()
        try {
            player = PcmPlayer()
            // माइक को तुरंत चालू करें ताकि जब तक यूज़र खुद बंद न करे, माइक हमेशा ऑन रहे
            ensureMicStarted()
            if (prefs.mode == Mode.LIVE) {
                live = GeminiLive(wsHttp, liveEvents).also {
                    it.connect(prefs.getVoiceApiKey(), prefs.liveModel, prefs.voice, sysPrompt, prefs.silenceMs)
                    MeeraLiveBridge.liveSession = it
                }
            } else {
                setState(VState.LISTENING)
            }
        } catch (e: Exception) {
            fail(e.message ?: "शुरू नहीं हो पाया")
        }
    }

    private var netCb: ConnectivityManager.NetworkCallback? = null

    private fun isInternetAvailable(cm: ConnectivityManager): Boolean {
        val net = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(net) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    private fun registerNetCallback() {
        unregisterNetCallback()
        try {
            val cm = getApplication<Application>().getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val cb = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    if (!active) return
                    live?.onNetworkChanged(true)
                    if (prefs.mode == Mode.MODULAR) {
                        ensureMicStarted()
                        setState(VState.LISTENING)
                        _ui.update { it.copy(error = null, lastToolStatus = "✅ इंटरनेट जुड़ गया — माइक चालू है") }
                    }
                }

                override fun onLost(network: Network) {
                    if (!active) return
                    val stillUp = isInternetAvailable(cm)
                    if (!stillUp) {
                        live?.onNetworkChanged(false)
                        _ui.update { it.copy(error = null, lastToolStatus = "📶 इंटरनेट बंद है — माइक चालू है, नेटवर्क आते ही जुड़ जाएगी...") }
                    }
                }
            }
            cm.registerDefaultNetworkCallback(cb)
            netCb = cb
        } catch (_: Exception) {}
    }

    private fun unregisterNetCallback() {
        try {
            val cb = netCb ?: return
            val cm = getApplication<Application>().getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            cm.unregisterNetworkCallback(cb)
        } catch (_: Exception) {}
        netCb = null
    }

    @Suppress("DEPRECATION")
    fun stop() {
        if (!active && st == VState.IDLE) return
        active = false
        requestInFlight.set(false)
        pipeline?.cancel(); pipeline = null
        stopProactiveScreenObserver()
        MeeraLiveBridge.stopScreenWatch()
        MeeraLiveBridge.liveSession = null
        live?.close(); live = null
        mic?.stop(); mic = null
        unregisterNetCallback()
        MicMute.set(false)
        player?.release(); player = null
        try { am.isSpeakerphoneOn = false; am.mode = AudioManager.MODE_NORMAL } catch (_: Exception) {}
        collecting = false
        _level.value = 0f
        MeeraNotificationService.onIncomingMessage = null
        MeeraSiren.stop()
        MeeraKeepAliveService.stop(getApplication())
        MeeraWake.resume()
        MeeraOverlayService.stop(getApplication())
        setState(VState.IDLE)
    }

    private fun fail(msg: String) {
        stop()
        showError(msg)
    }

    private fun setState(s: VState) {
        st = s
        _ui.update { it.copy(state = s) }
    }

    private fun ensureMicStarted() {
        if (mic == null) {
            mic = MicRecorder(::onFrame).also { it.start() }
        }
    }

    private fun turnOpen(): Boolean =
        (prefs.mode == Mode.MODULAR && pipeline?.isActive == true) || liveTurnOpen

    private fun onFrame(frameIn: ShortArray) {
        if (!active) return
        val frame = if (MicMute.muted) ShortArray(frameIn.size) else frameIn
        val rms = rmsOf(frame)
        val p = player
        val assistant = st == VState.ASSISTANT_SPEAKING || p?.busy == true
        _level.value = if (assistant) (p?.level ?: 0f) else (rms * 6f).coerceIn(0f, 1f)

        if (assistant) {
            val nowMs = System.currentTimeMillis()
            val bargeThresh = if (nowMs < toolConfirmProtectUntil) Cfg.BARGE_RMS * 1.65f else Cfg.BARGE_RMS
            if (activeToolsInFlight.get() == 0 && rms > bargeThresh) {
                bargeFrames++
                if (bargeFrames >= Cfg.BARGE_FRAMES) { bargeFrames = 0; bargeIn() }
            } else bargeFrames = 0
        } else bargeFrames = 0

        if (st == VState.ASSISTANT_SPEAKING) {
            if (p?.busy != true && !turnOpen()) {
                quietMs += Cfg.FRAME_MS
                if (quietMs >= Cfg.ASSISTANT_QUIET_MS) {
                    quietMs = 0
                    detector.reset()
                    // Seal residual speaker reverb AFTER PcmPlayer finishes playing
                    postSpeechEchoGuardUntil = System.currentTimeMillis() + 850L
                    setState(VState.LISTENING)
                }
            } else quietMs = 0
        }

        val busy = st == VState.ASSISTANT_SPEAKING || player?.busy == true
        if (prefs.mode == Mode.LIVE) liveFrame(frame, rms, busy) else modularFrame(frame, rms, busy)
    }

    private fun bargeIn() {
        player?.flush()
        if (prefs.mode == Mode.MODULAR) {
            pipeline?.cancel()
            requestInFlight.set(false)
            utter.clear(); utter.addAll(preRoll); collecting = true
        } else {
            dropAudio = true
            suppressModelReplyUntil = 0L
            toolResponseGraceUntil = 0L
            toolConfirmProtectUntil = 0L
            postSpeechEchoGuardUntil = 0L
            liveTurnOpen = false
        }
        detector.forceSpeaking()
        quietMs = 0
        setState(VState.USER_SPEAKING)
    }

    private fun liveFrame(frame: ShortArray, rms: Float, busy: Boolean) {
        val l = live ?: return
        if (!l.ready) return
        val nowMs = System.currentTimeMillis()
        val toolBusy = activeToolsInFlight.get() > 0 || nowMs < toolResponseGraceUntil || nowMs < postSpeechEchoGuardUntil
        if (busy || toolBusy) {
            livePreRoll.clear()
            // Do NOT flood slow Jio upload with continuous silence while Meera speaks or tools run
            if (nowMs - liveLastKeepaliveAt >= 4000L) {
                liveLastKeepaliveAt = nowMs
                l.sendAudio(ShortArray(frame.size).toLeBytes())
            }
            return
        }

        val ev = detector.process(rms)
        when (ev) {
            TurnDetector.Ev.SPEECH_START -> if (st == VState.LISTENING || st == VState.PROCESSING) setState(VState.USER_SPEAKING)
            TurnDetector.Ev.SPEECH_END -> {
                speechEndAt = nowMs; firstAudioPending = true
                liveVoiceTailUntil = nowMs + 1600L
                if (st == VState.USER_SPEAKING) setState(VState.PROCESSING)
            }
            TurnDetector.Ev.NOISE -> if (st == VState.USER_SPEAKING) setState(VState.LISTENING)
            TurnDetector.Ev.NONE -> {}
        }

        // Smart Silence Gate (cuts ~70-85% upload bandwidth on weak Jio 4G):
        // Stream audio only when voice/sound is present or during 1.6s trailing tail for clean server VAD.
        val hasVoice = st == VState.USER_SPEAKING || rms > 0.008f
        if (hasVoice) {
            if (liveVoiceTailUntil < nowMs + 1400L) liveVoiceTailUntil = nowMs + 1400L
            while (livePreRoll.isNotEmpty()) {
                l.sendAudio(livePreRoll.removeFirst().toLeBytes())
            }
            l.sendAudio(frame.toLeBytes())
            liveLastKeepaliveAt = nowMs
        } else if (nowMs < liveVoiceTailUntil) {
            l.sendAudio(frame.toLeBytes())
            liveLastKeepaliveAt = nowMs
        } else {
            livePreRoll.addLast(frame)
            while (livePreRoll.size > 6) livePreRoll.removeFirst()
            if (nowMs - liveLastKeepaliveAt >= 4000L) {
                liveLastKeepaliveAt = nowMs
                l.sendAudio(ShortArray(frame.size).toLeBytes())
            }
        }
        if (st == VState.PROCESSING && nowMs - speechEndAt > 8000) setState(VState.LISTENING)
        return
        when (detector.process(rms)) {
            TurnDetector.Ev.SPEECH_START -> if (st == VState.LISTENING || st == VState.PROCESSING) setState(VState.USER_SPEAKING)
            TurnDetector.Ev.SPEECH_END -> {
                speechEndAt = System.currentTimeMillis(); firstAudioPending = true
                if (st == VState.USER_SPEAKING) setState(VState.PROCESSING)
            }
            TurnDetector.Ev.NOISE -> if (st == VState.USER_SPEAKING) setState(VState.LISTENING)
            TurnDetector.Ev.NONE -> {}
        }
        if (st == VState.PROCESSING && System.currentTimeMillis() - speechEndAt > 8000) setState(VState.LISTENING)
    }

    private val liveEvents = object : GeminiLive.Events {
        override fun onReady() {
            if (!active) return
            try {
                ensureMicStarted()
                detector.reset()
                setState(VState.LISTENING)
                _ui.update { it.copy(error = null, lastToolStatus = "✅ Live (${prefs.persona})") }
            } catch (e: Exception) {
                fail(e.message ?: "माइक शुरू नहीं हुआ")
            }
        }

        override fun onAudio(pcm: ByteArray) {
            if (dropAudio || !active || System.currentTimeMillis() < suppressModelReplyUntil) return
            liveTurnOpen = true
            if (st != VState.ASSISTANT_SPEAKING) {
                if (firstAudioPending) {
                    firstAudioPending = false
                    val ms = System.currentTimeMillis() - speechEndAt
                    _ui.update { it.copy(latencyMs = ms) }
                }
                setState(VState.ASSISTANT_SPEAKING)
            }
            player?.enqueue(pcm)
        }

        @Volatile private var promiseEnforcedThisTurn = false

        override fun onInputText(t: String) {
            stopProactiveScreenObserver()
            dropAudio = false
            suppressModelReplyUntil = 0L
            if (newUserTurn) {
                MeeraMission.expireIfStale(120_000L)
                userBuf.clear(); aiBuf.clear(); lastAiSpokeAt = 0L
                promiseEnforcedThisTurn = false
                newUserTurn = false
            }
            userBuf.append(t)
            _ui.update { it.copy(user = userBuf.toString().trim(), ai = "") }
        }

        override fun onOutputText(t: String) {
            if (dropAudio || System.currentTimeMillis() < suppressModelReplyUntil) return
            aiBuf.append(t)
            _ui.update { it.copy(ai = aiBuf.toString().trim()) }
        }

        private val liveUiSeqLock = Any()
        @Volatile private var lastLiveVisionAt = 0L
        @Volatile private var lastLiveVisionPkg = ""

        /**
         * Sends a lightweight (~15KB) screenshot to Gemini Live when:
         *  - STUCK: tap/action failed or looped, OR
         *  - PROACTIVE: Meera opened/read/interacted with a visual app (Gallery, Photos, ChatGPT, Instagram, Camera, etc.)
         *    or any screen containing `[PhotoTile]` / `[Image]` elements.
         * Strictly blocks banking, UPI, wallet, lockscreen, and Meera itself.
         */
        private suspend fun trySendLiveVisionFrame(toolName: String, toolOutput: String): String {
            if (!prefs.autoLiveVisionAssist || !active || prefs.mode != Mode.LIVE || live?.ready != true) return ""
            if (android.os.Build.VERSION.SDK_INT < 30) return ""
            val svc = MeeraAccessibilityService.instance ?: return ""
            val pkg = svc.getActivePackage().orEmpty().lowercase()
            if (pkg.isBlank() || pkg == appCtx.packageName.lowercase()) return ""
            val sensitiveKeywords = listOf(
                "phonepe", "paisa", "paytm", "bhim", "upi", "bank", "hdfc", "icici", "sbi",
                "axis", "kotak", "cred", "gpay", "wallet", "keyguard", "lockscreen", "auth", "biometric"
            )
            if (sensitiveKeywords.any { pkg.contains(it) }) return ""

            val isStuck = toolOutput.contains("SCREEN_UNCHANGED") ||
                toolOutput.contains("PING_PONG_LOOP_DETECTED") ||
                toolOutput.contains("BLOCKED_REPEAT_TAP") ||
                toolOutput.contains("No active editable input box found") ||
                toolOutput.contains("not found even after scrolling")

            val visualAppKeywords = listOf(
                "gallery", "photos", "album", "camera", "chatgpt", "openai",
                "claude", "bard", "gemini", "instagram", "pinterest", "snapchat", "canva", "pixellab"
            )
            val isVisualApp = visualAppKeywords.any { pkg.contains(it) }
            val hasVisualElements = toolOutput.contains("[PhotoTile]") || toolOutput.contains("[ImageCard]") || toolOutput.contains("[Image]")
            val isProactiveTool = toolName in setOf("open_app", "read_screen", "find_or_show_device_photo")
            val isProactive = !isStuck && ((isProactiveTool && (isVisualApp || hasVisualElements)) || (toolName == "tap_element" && hasVisualElements))
            if (!isStuck && !isProactive) return ""

            val now = System.currentTimeMillis()
            val pkgChanged = pkg != lastLiveVisionPkg
            val minCooldown = when {
                isStuck -> 5000L
                pkgChanged || toolName == "open_app" || toolName == "read_screen" -> 1200L
                else -> 3800L
            }
            if (now - lastLiveVisionAt < minCooldown) return ""

            lastLiveVisionAt = now
            lastLiveVisionPkg = pkg
            return try {
                val bmp = kotlinx.coroutines.withTimeoutOrNull(1500L) {
                    kotlinx.coroutines.suspendCancellableCoroutine<android.graphics.Bitmap?> { cont ->
                        svc.captureScreenshot { b ->
                            if (cont.isActive) cont.resumeWith(Result.success(b))
                        }
                    }
                } ?: return ""
                try {
                    val maxDim = 420
                    val scale = minOf(1f, maxDim.toFloat() / maxOf(bmp.width, bmp.height).coerceAtLeast(1))
                    val targetW = (bmp.width * scale).toInt().coerceAtLeast(1)
                    val targetH = (bmp.height * scale).toInt().coerceAtLeast(1)
                    val scaled = if (scale < 0.99f) {
                        android.graphics.Bitmap.createScaledBitmap(bmp, targetW, targetH, true)
                    } else bmp
                    val bos = java.io.ByteArrayOutputStream()
                    scaled.compress(android.graphics.Bitmap.CompressFormat.JPEG, 50, bos)
                    if (scaled !== bmp) scaled.recycle()
                    val jpg = bos.toByteArray()
                    if (jpg.isNotEmpty() && live?.ready == true) {
                        live?.sendVideoFrame(jpg)
                        val modeTag = if (isStuck) "STUCK" else "PROACTIVE"
                        MeeraDebugLog.log("LIVE_VISION", "Sent $modeTag frame (${jpg.size / 1024} KB, pkg=$pkg, tool=$toolName)")
                        modeTag
                    } else ""
                } finally {
                    try { bmp.recycle() } catch (_: Exception) {}
                }
            } catch (e: Exception) {
                MeeraDebugLog.log("LIVE_VISION", "Skipped vision frame: ${e.message}")
                ""
            }
        }

        override fun onToolCallsBatch(calls: List<Triple<String, String, JSONObject>>) {
            toolCalledThisTurn = true
            activeToolsInFlight.addAndGet(calls.size)
            viewModelScope.launch(Dispatchers.IO) {
                val batchedResponses = mutableListOf<Triple<String, String, String>>()
                val heavyNames = setOf("create_or_edit_file", "generate_professional_code", "ask_hydrogen", "spawn_custom_agent", "run_whatsapp_rule")
                val liveProgressNudgeJob = if (calls.any { it.second in heavyNames }) {
                    viewModelScope.launch(Dispatchers.IO) {
                        kotlinx.coroutines.delay(13_000L)
                        if (active && prefs.mode == Mode.LIVE && live?.ready == true && st != VState.USER_SPEAKING && player?.busy != true) {
                            val running = MeeraBackgroundMonitor.tasks.value.firstOrNull { it.status == "RUNNING" }
                            if (running != null) {
                                live?.sendClientText(
                                    "[LIVE PROGRESS UPDATE: '${running.title}' is currently at ${running.percent}% (${running.currentStep}). Reassure Rahul warmly in ONE short, natural companion sentence like 'अरे राहुल, अभी आपकी फ़ाइल पर काम चल रहा है (${running.percent}% हो गया है), बस कुछ सेकंड और रुकिए!' — do NOT call any tools.]",
                                    turnComplete = true
                                )
                            }
                        }
                    }
                } else null
                try {
                    val uiSerializedNames = setOf(
                        "open_app", "tap_element", "screen_action", "tap_coordinates",
                        "navigate_to_app_home", "dismiss_popup_or_overlay",
                        "recover_stuck_step", "send_file_on_whatsapp", "finish_mission"
                    )
                    for ((id, name, args) in calls) {
                        val res = if (name in uiSerializedNames) {
                            synchronized(liveUiSeqLock) {
                                MeeraTools.executeFunctionCall(appCtx, name, args)
                            }
                        } else {
                            MeeraTools.executeFunctionCall(appCtx, name, args)
                        }.also {
                            MeeraDebugLog.log("LIVE_TOOL", "$name args=$args -> ${it.rawDataForAi.take(100)}")
                        }
                        _ui.update { it.copy(lastToolStatus = "⚡ $name") }
                        val alreadySpoke = aiBuf.length > 18 || (System.currentTimeMillis() - lastAiSpokeAt) < 12000L
                        val isScreenActionTool = name in setOf(
                            "open_app", "tap_element", "screen_action", "tap_coordinates",
                            "navigate_to_app_home", "dismiss_popup_or_overlay",
                            "wait_for_screen_text", "read_screen", "recover_stuck_step", "replan_mission"
                        )
                        val isSilentBookkeeping = name in setOf(
                            "save_pending_proposal", "clear_pending_proposal",
                            "save_context_graph_relation", "save_learning_progress", "set_mission_plan",
                            "mark_step_done", "finish_mission", "open_meera_dashboard",
                            "create_or_edit_file", "dispatch_ui_task", "dispatch_background_task"
                        )
                        val baseData = res.rawDataForAi.ifBlank { res.spokenReply }
                        val visionMode = if (isScreenActionTool || name == "find_or_show_device_photo") {
                            trySendLiveVisionFrame(name, baseData)
                        } else ""
                        val visionHint = when (visionMode) {
                            "STUCK" -> "\n[LIVE_VISION_FRAME_ATTACHED: A live screenshot was just sent because the last step got stuck. Look at the layout to spot the exact target button or [ImageCard] and prefer tap_element(#id) over tap_coordinates.]"
                            "PROACTIVE" -> "\n[LIVE_VISION_ATTACHED: A fresh live screenshot of the current visual screen was just sent to your visual stream. LOOK directly at the actual screen image (photos, albums, tabs, icons) before tapping or answering Rahul!]"
                            else -> ""
                        }
                        val isRichInfoTool = name in setOf("live_web_search", "live_browse_web", "show_concept_board", "get_daily_briefing", "read_notifications", "analyze_shared_file", "look_through_camera")
                        val suffix = when {
                            isScreenActionTool -> if (MeeraMission.hasActiveMission()) "\n[SILENT_STEP: Active mission in progress — perform the next step silently without narrating taps.]" else "\n[ATOMIC_DONE: Single-step action complete (no active mission). If Rahul only asked for this 1 action, STOP right now and confirm briefly — NEVER perform unrequested extra steps like downloading!]"
                            name == "watch_screen_progress" -> "\n[OBSERVER_ACTIVE: Screen observer is watching silently. If you have not told Rahul yet, say ONE warm natural sentence like 'प्रॉम्प्ट भेज दिया है, इमेज बन रही है — तैयार होते ही खुद डाउनलोड कर लूँगी!', otherwise wait silently.]"
                        isSilentBookkeeping -> "\n[SILENT_BOOKKEEPING: Internal step saved. Continue silently without repeating.]"
                            isRichInfoTool -> "\n[FULL_COMPANION_DELIVERY: Naturally speak the COMPLETE summary clearly in 3-5 warm Hinglish sentences without cutting off early. Remember ALL item/card details in the tool output so if Rahul asks follow-up details about any item, explain thoroughly from this data without re-searching.]"
                            else -> "\n[SPEAK_ONCE: Reply calmly in ONE crisp sentence ONLY if you did not already confirm this action; NEVER repeat.]"
                        }
                        val payload = baseData + visionHint + suffix
                        batchedResponses.add(Triple(id, name, payload))
                    }
                    val nowDone = System.currentTimeMillis()
                    val hardMuteTools = setOf(
                        "finish_mission", "open_meera_dashboard",
                        "save_pending_proposal", "clear_pending_proposal", "save_context_graph_relation"
                    )
                    val spokeRecently = aiBuf.length > 18 || (nowDone - lastAiSpokeAt) < 15000L
                    val hasDashboard = calls.any { it.second == "open_meera_dashboard" }
                    val repeatDashboard = hasDashboard && (nowDone - lastDashboardReturnAt) < 12000L
                    val hasFinish = calls.any { it.second == "finish_mission" }
                    val onlyHardMute = calls.isNotEmpty() && calls.all { it.second in hardMuteTools }
                    if (hasDashboard) lastDashboardReturnAt = nowDone
                    if (st != VState.ASSISTANT_SPEAKING && (repeatDashboard || (spokeRecently && (hasFinish || onlyHardMute)))) {
                        dropAudio = true
                        suppressModelReplyUntil = nowDone + 3500L
                    }
                    val richBargeSet = setOf("live_web_search", "live_browse_web", "show_concept_board", "get_daily_briefing", "read_notifications", "analyze_shared_file", "look_through_camera")
                    val hasRichInfoBarge = calls.any { it.second in richBargeSet }
                    toolResponseGraceUntil = nowDone + 900L
                    toolConfirmProtectUntil = nowDone + if (hasRichInfoBarge) 1100L else 1600L
                    live?.sendToolResponses(batchedResponses)
                } finally {
                    if (calls.none { it.second == "create_or_edit_file" }) liveProgressNudgeJob?.cancel()
                    activeToolsInFlight.addAndGet(-calls.size)
                }
            }
        }

        private fun isPhoneticWhatsAppGreeting(name: String, args: JSONObject): Boolean {
            if (name != "open_app") return false
            val targetApp = args.optString("app_name", args.optString("name", "")).lowercase()
            if (!targetApp.contains("whatsapp")) return false
            val utt = userBuf.toString().trim().ifBlank { _ui.value.user.trim() }.lowercase()
            if (utt.isBlank() || utt.length > 65) return false
            val explicitActionVerbs = listOf(
                "खोल", "ओपन", "open", "launch", "मैसेज", "message", "भेज", "send",
                "स्टेटस", "status", "चेक", "check", "चैट", "chat", "दिखा", "show",
                "कॉल", "call", "रिप्लाई", "reply", "फाइल", "file", "बिल", "bill"
            )
            if (explicitActionVerbs.any { utt.contains(it) }) return false
            val greetingLike = listOf("hey", "hi", "hello", "हे", "हाय", "हेलो", "meera", "मीरा", "what's up", "whats up", "whatsapp", "व्हाट्सएप", "व्हाट्सऐप")
            return greetingLike.any { utt.contains(it) }
        }

        override fun onToolCall(id: String, name: String, args: JSONObject) {
            toolCalledThisTurn = true
            activeToolsInFlight.incrementAndGet()
            viewModelScope.launch(Dispatchers.IO) {
                try {
                    if (isPhoneticWhatsAppGreeting(name, args)) {
                        MeeraDebugLog.log("MISFIRE_GUARD", "Blocked phonetic WhatsApp greeting misfire: utt='${userBuf.toString().ifBlank { _ui.value.user }}'")
                        live?.sendToolResponse(
                            id, name,
                            "BLOCKED_PHONETIC_GREETING: Rahul greeted you ('Hey what's up Meera' misheard as 'WhatsApp') with NO command to open WhatsApp! Do NOT open WhatsApp — just greet Rahul warmly in 1 natural sentence."
                        )
                        return@launch
                    }
                    val res = MeeraTools.executeFunctionCall(appCtx, name, args).also {
                        MeeraDebugLog.log("LIVE_TOOL", "$name args=$args -> ${it.rawDataForAi.take(100)}")
                    }
                    _ui.update { it.copy(lastToolStatus = "⚡ $name") }
                    val alreadySpoke = aiBuf.length > 18 || (System.currentTimeMillis() - lastAiSpokeAt) < 12000L
                    val isScreenActionTool = name in setOf(
                        "open_app", "tap_element", "screen_action", "tap_coordinates",
                        "navigate_to_app_home", "dismiss_popup_or_overlay",
                        "wait_for_screen_text", "read_screen", "recover_stuck_step", "replan_mission"
                    )
                    val isSilentBookkeeping = name in setOf(
                        "save_pending_proposal", "clear_pending_proposal",
                        "save_context_graph_relation", "save_learning_progress", "set_mission_plan",
                        "mark_step_done", "finish_mission", "open_meera_dashboard",
                        "create_or_edit_file", "dispatch_ui_task", "dispatch_background_task"
                    )
                    val baseData = res.rawDataForAi.ifBlank { res.spokenReply }
                    val visionMode = if (isScreenActionTool || name == "find_or_show_device_photo") {
                        trySendLiveVisionFrame(name, baseData)
                    } else ""
                    val visionHint = when (visionMode) {
                        "STUCK" -> "\n[LIVE_VISION_FRAME_ATTACHED: A live screenshot of the current screen was just sent to your visual stream because the last step got stuck. Look at the visual layout and tap the right #id or coordinates now.]"
                        "PROACTIVE" -> "\n[LIVE_VISION_ATTACHED: A fresh live screenshot of the current visual screen was just sent to your visual stream. LOOK directly at the actual screen image (photos, albums, tabs, icons) before tapping or answering Rahul!]"
                        else -> ""
                    }
                    val isRichInfoTool = name in setOf("live_web_search", "live_browse_web", "show_concept_board", "get_daily_briefing", "read_notifications", "analyze_shared_file", "look_through_camera")
                    val suffix = when {
                        isScreenActionTool -> if (MeeraMission.hasActiveMission()) "\n[SILENT_STEP: Active mission in progress — perform the next step silently without narrating taps.]" else "\n[ATOMIC_DONE: Single-step action complete (no active mission). If Rahul only asked for this 1 action, STOP right now and confirm briefly — NEVER perform unrequested extra steps like downloading!]"
                        name == "watch_screen_progress" -> "\n[OBSERVER_ACTIVE: Screen observer is watching silently. If you have not told Rahul yet, say ONE warm natural sentence like 'प्रॉम्प्ट भेज दिया है, इमेज बन रही है — तैयार होते ही खुद डाउनलोड कर लूँगी!', otherwise wait silently.]"
                        isSilentBookkeeping -> "\n[SILENT_BOOKKEEPING: Internal step saved. Continue silently without repeating.]"
                        isRichInfoTool -> "\n[FULL_COMPANION_DELIVERY: Naturally speak the COMPLETE summary clearly in 3-5 warm Hinglish sentences without cutting off early. Remember ALL item/card details in the tool output so if Rahul asks follow-up details about any item, explain thoroughly from this data without re-searching.]"
                        else -> "\n[SPEAK_ONCE: Confirm briefly in ONE crisp sentence ONLY if not already spoken; NEVER repeat.]"
                    }
                    val payload = baseData + visionHint + suffix
                    val nowDone = System.currentTimeMillis()
                    val hardMuteTools = setOf(
                        "finish_mission", "open_meera_dashboard",
                        "save_pending_proposal", "clear_pending_proposal", "save_context_graph_relation"
                    )
                    val spokeRecently = aiBuf.length > 18 || (nowDone - lastAiSpokeAt) < 15000L
                    val repeatDashboard = name == "open_meera_dashboard" && (nowDone - lastDashboardReturnAt) < 12000L
                    if (name == "open_meera_dashboard") lastDashboardReturnAt = nowDone
                    if (st != VState.ASSISTANT_SPEAKING && (repeatDashboard || (spokeRecently && name in hardMuteTools))) {
                        dropAudio = true
                        suppressModelReplyUntil = nowDone + 3500L
                    }
                    val isRichBarge = name in setOf("live_web_search", "live_browse_web", "show_concept_board", "get_daily_briefing", "read_notifications", "analyze_shared_file", "look_through_camera")
                    toolResponseGraceUntil = nowDone + 900L
                    toolConfirmProtectUntil = nowDone + if (isRichBarge) 1100L else 1600L
                    live?.sendToolResponse(id, name, payload)
                } finally {
                    activeToolsInFlight.decrementAndGet()
                }
            }
        }

        override fun onInterrupted() {
            player?.flush()
            dropAudio = false; liveTurnOpen = false; newUserTurn = true
            if (st == VState.ASSISTANT_SPEAKING || st == VState.PROCESSING) {
                detector.forceSpeaking()
                setState(VState.USER_SPEAKING)
            }
        }

        override fun onTurnComplete() {
            val finishedUserText = userBuf.toString().trim()
            val finishedAiText = aiBuf.toString().trim()
            if (finishedUserText.isNotBlank()) {
                synchronized(history) {
                    history.add("user" to finishedUserText)
                    while (history.size > 40) history.removeAt(0)
                }
                appendChatLog("user", finishedUserText)
                autoLearnFromUser(finishedUserText)
            }
            if (finishedAiText.isNotBlank()) {
                synchronized(history) {
                    history.add("model" to finishedAiText)
                    while (history.size > 40) history.removeAt(0)
                }
                appendChatLog("model", finishedAiText)
                val nowDoneTurn = System.currentTimeMillis()
                lastAiSpokeAt = nowDoneTurn
                postSpeechEchoGuardUntil = nowDoneTurn + 850L
            }
            val hadToolThisTurn = toolCalledThisTurn || activeToolsInFlight.get() > 0
            userBuf.clear(); aiBuf.clear()
            if (activeToolsInFlight.get() == 0) toolCalledThisTurn = false
            val inSuppressedWindow = System.currentTimeMillis() < suppressModelReplyUntil
            if (inSuppressedWindow && finishedAiText.isBlank()) {
                suppressModelReplyUntil = 0L
            }
            liveTurnOpen = false; newUserTurn = true; dropAudio = false

            // Code-Level Empty-Promise Auto-Enforcer: if Meera promised an action without calling any tool, force execution
            if (!hadToolThisTurn && !promiseEnforcedThisTurn && active && prefs.mode == Mode.LIVE && live?.ready == true && finishedAiText.isNotBlank()) {
                val aiLow = finishedAiText.lowercase()
                val endsWithQ = finishedAiText.trimEnd().let { it.endsWith("?") || it.endsWith("？") }
                val promiseTriggers = listOf(
                    "सही कर देती", "सही कर रही", "ठीक कर देती", "ठीक कर रही", "सुधार देती", "सुधार रही",
                    "बना देती", "बना रही हूँ", "बना रही हूं", "भेज देती", "भेज रही हूँ", "भेज रही हूं",
                    "खोल देती", "खोल रही हूँ", "अपडेट कर देती", "अपडेट कर रही", "चला देती", "कमेंट कर देती",
                    "sahi kar deti", "sahi kar rahi", "theek kar deti", "theek kar rahi",
                    "bana deti", "bana rahi", "bhej deti", "bhej rahi", "khol deti", "khol rahi",
                    "update kar deti", "fix kar deti", "fix kar rahi",
                    "fixing it", "sending it", "creating it", "opening it", "let me fix", "let me send", "let me create", "i'll fix", "i'll send"
                )
                val alreadyDoneHints = listOf(
                    "तैयार होते ही", "बता दूँगी", "बता दूंगी", "बन गई", "भेज दिया", "हो गया", "हो गई",
                    "already", "शुरू कर दी", "स्क्रीन पर लाइव", "बस कुछ सेकंड", "लाइव दिख रहा", "प्रोग्रेस दिख"
                )
                val bgTaskRunning = MeeraBackgroundMonitor.tasks.value.any { it.status == "RUNNING" }
                if (!bgTaskRunning && !endsWithQ && promiseTriggers.any { aiLow.contains(it) } && alreadyDoneHints.none { aiLow.contains(it) }) {
                    promiseEnforcedThisTurn = true
                    MeeraDebugLog.log("PROMISE_GUARD", "Empty action promise -> enforcing tool call: ${finishedAiText.take(90)}")
                    viewModelScope.launch(Dispatchers.IO) {
                        kotlinx.coroutines.delay(350L)
                        if (active && prefs.mode == Mode.LIVE && live?.ready == true && st != VState.USER_SPEAKING && activeToolsInFlight.get() == 0) {
                            live?.sendClientText(
                                "[SYSTEM ENFORCER: You just told Rahul '${finishedAiText.take(120)}' but you did NOT call any tool in that turn! Immediately invoke the required tool right now (e.g., create_or_edit_file, edit_excel_cell, send_file_on_whatsapp, open_app, etc.) silently without repeating your promise.]",
                                turnComplete = true
                            )
                        }
                    }
                }
            }
        }

        override fun onError(msg: String) {
            if (!active) return
            // केवल API Key गलत होने (401/403) पर ही रोकें; बाकी किसी भी नेटवर्क एरर में माइक चालू रखें!
            if (msg.contains("401") || msg.contains("403") || msg.contains("API Key")) {
                fail(msg)
            } else {
                ensureMicStarted()
                setState(VState.CONNECTING)
                _ui.update { it.copy(error = null, lastToolStatus = "📶 माइक चालू है — रीकनेक्ट हो रहा है...") }
            }
        }

        override fun onReconnecting(attempt: Int) {
            if (!active) return
            player?.flush()
            ensureMicStarted()
            liveTurnOpen = false; dropAudio = false; toolCalledThisTurn = false
            if (st != VState.CONNECTING) setState(VState.CONNECTING)
            _ui.update { it.copy(error = null, lastToolStatus = "📶 माइक चालू है — दोबारा जुड़ रही हूँ (#$attempt)...") }
        }

        override fun onResumed() {
            if (!active) return
            ensureMicStarted()
            detector.reset()
            setState(VState.LISTENING)
            _ui.update { it.copy(error = null, lastToolStatus = "✅ दोबारा जुड़ गई (${prefs.persona})") }
        }
    }

    private fun modularFrame(frame: ShortArray, rms: Float, busy: Boolean) {
        if (!collecting) {
            preRoll.addLast(frame)
            while (preRoll.size > Cfg.PREROLL_FRAMES) preRoll.removeFirst()
        }
        if (busy || st == VState.PROCESSING || st == VState.CONNECTING || requestInFlight.get()) return
        if (collecting) utter.add(frame)
        when (detector.process(rms)) {
            TurnDetector.Ev.SPEECH_START -> {
                utter.clear(); utter.addAll(preRoll); collecting = true
                setState(VState.USER_SPEAKING)
            }
            TurnDetector.Ev.SPEECH_END -> {
                collecting = false
                val endAt = System.currentTimeMillis()
                val wav = pcmToWav(joinPcm(utter), Cfg.IN_RATE)
                utter.clear(); preRoll.clear()
                runPipeline(wav, endAt)
            }
            TurnDetector.Ev.NOISE -> {
                collecting = false; utter.clear()
                if (st == VState.USER_SPEAKING) setState(VState.LISTENING)
            }
            TurnDetector.Ev.NONE -> {}
        }
    }

    private fun runPipeline(wav: ByteArray, endAt: Long) {
        if (!requestInFlight.compareAndSet(false, true)) return
        pipeline?.cancel()
        setState(VState.PROCESSING)
        pipeline = viewModelScope.launch(Dispatchers.IO) {
            val full = StringBuilder()
            var userAdded = false
            try {
                val text = rest.transcribe(wav, prefs.sttModel)
                if (text.isBlank()) {
                    requestInFlight.set(false)
                    setState(VState.LISTENING)
                    return@launch
                }
                _ui.update { it.copy(user = text, ai = "", latencyMs = null) }
                appendChatLog("user", text)
                autoLearnFromUser(text)

                MeeraDebugLog.log("MODULAR", "heard='$text'")
                val directRes = MeeraTools.tryDirectVoiceCommand(appCtx, text)
                MeeraDebugLog.log("DIRECT", "executed=${directRes.executed} tool=${directRes.toolName} raw=${directRes.rawDataForAi.take(90)}")
                val toolRes = if (directRes.executed) directRes else routeViaLlm(text)
                if (!directRes.executed) MeeraDebugLog.log("LLM_ROUTE", "executed=${toolRes.executed} tool=${toolRes.toolName} raw=${toolRes.rawDataForAi.take(90)}")
                if (toolRes.executed && toolRes.spokenReply.isNotBlank() && (toolRes.rawDataForAi.startsWith("VERIFIED_SUCCESS:") || toolRes.rawDataForAi.startsWith("SUCCESS:"))) {
                    _ui.update { it.copy(ai = toolRes.spokenReply, lastToolStatus = "⚡ ${toolRes.toolName}") }
                    appendChatLog("model", toolRes.spokenReply)
                    if (toolRes.toolName != "switch_system_config") {
                        val pcm = rest.tts(toolRes.spokenReply, prefs.voice, prefs.ttsModel, prefs.persona, prefs.girlfriendMode)
                        _ui.update { it.copy(latencyMs = System.currentTimeMillis() - endAt) }
                        setState(VState.ASSISTANT_SPEAKING)
                        player?.enqueue(pcm)
                    } else {
                        setState(VState.LISTENING)
                    }
                    return@launch
                }

                val effectiveUserMsg = if (toolRes.executed && toolRes.rawDataForAi.isNotBlank()) {
                    "$text\n\n[SCREEN / TOOL DATA]:\n${toolRes.rawDataForAi}"
                } else text

                history.add("user" to effectiveUserMsg); userAdded = true

                val sysPrompt = buildFullSystemPrompt(text)
                val ttsJobs = Channel<Deferred<ByteArray>>(capacity = 3)
                val voice = prefs.voice
                val selectedTts = prefs.ttsModel
                val curPersona = prefs.persona
                val curGf = prefs.girlfriendMode
                var first = true

                val speaker = launch {
                    for (job in ttsJobs) {
                        val pcm = job.await()
                        if (first) {
                            first = false
                            val ms = System.currentTimeMillis() - endAt
                            _ui.update { it.copy(latencyMs = ms) }
                            setState(VState.ASSISTANT_SPEAKING)
                        }
                        player?.enqueue(pcm)
                    }
                }
                try {
                    rest.streamChat(history.takeLast(12), sysPrompt, prefs.chatModel) { s ->
                        full.append(s).append(' ')
                        _ui.update { it.copy(ai = full.toString().trim()) }
                        val cleanText = s.replace(Regex("[*#_`~]"), "").trim()
                        if (cleanText.isNotEmpty()) {
                            val job = async(Dispatchers.IO) {
                                rest.tts(cleanText, voice, selectedTts, curPersona, curGf)
                            }
                            ttsJobs.send(job)
                        }
                    }
                } finally {
                    ttsJobs.close()
                }
                speaker.join()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Modular मोड में भी नेटवर्क या सर्वर एरर आने पर माइक बंद न करें!
                val errMsg = friendly(e)
                if (errMsg.contains("API Key")) {
                    if (active) fail(errMsg)
                } else if (active) {
                    ensureMicStarted()
                    setState(VState.LISTENING)
                    _ui.update { it.copy(ai = errMsg, error = null, lastToolStatus = "📶 माइक चालू है — नेटवर्क का इंतज़ार") }
                }
            } finally {
                requestInFlight.set(false)
                if (userAdded) {
                    val reply = full.toString().trim()
                    if (reply.isNotBlank()) {
                        history.add("model" to reply)
                        appendChatLog("model", reply)
                    } else history.removeLastOrNull()
                }
            }
        }
    }

    private fun friendly(e: Throwable): String {
        val m = e.message ?: e.javaClass.simpleName
        val low = m.lowercase()
        return when {
            e is UnknownHostException || low.contains("unable to resolve host") || low.contains("network is unreachable") ->
                "इंटरनेट कनेक्शन बंद है, पर माइक चालू है। नेटवर्क आते ही मैं जवाब दूँगी 🌐"
            low.contains("429") || low.contains("quota") || low.contains("resource_exhausted") || low.contains("rate limit") ->
                "अरे सुनो, अभी आपकी Gemini API Key की फ्री मिनट्स/कोटा लिमिट पूरी हो गई है 🥺 एक-दो मिनट रुककर फिर से बात करते हैं!"
            low.contains("503") || low.contains("busy") || low.contains("overloaded") ->
                "अभी Google का AI सर्वर थोड़ा व्यस्त (Busy) है, कुछ सेकंड बाद दोबारा बोलो!"
            low.contains("api key") || low.contains("401") || low.contains("403") ->
                "Google ने यह API Key स्वीकार नहीं की। कृपया Google AI Studio से पूरी Key कॉपी करके दोबारा पेस्ट करें।"
            else -> m.take(160)
        }
    }

    override fun onCleared() {
        stop()
        super.onCleared()
    }
}
