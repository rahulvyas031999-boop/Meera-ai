package com.meraai.app

import android.content.Context
import org.json.JSONArray

object Cfg {
    val LIVE_MODELS = listOf(
        "gemini-live-1",
        "gemini-4-live",
        "gemini-3.8-live",
        "gemini-3.1-flash-live-preview",
        "gemini-2.5-flash-native-audio-latest"
    )

    val CHAT_BRAIN_OPTIONS = listOf(
        "gemini-helium" to "🎈 Gemini Helium (Fast & Smart · #1 Primary)",
        "gemini-4-hydrogen" to "🧪 Gemini Hydrogen (Backup)",
        "gemini-3.8-flash" to "🚀 Gemini 3.8 Flash (Fast & Smart ~2.3s)",
        "gemini-3.7-flash" to "⚡ Gemini 3.7 Flash (~3.1s)",
        "gemini-flash-lite-latest" to "⚡ Flash-Lite Latest (~1.2s)",
        "gemini-3.1-flash-lite-preview" to "⚡ 3.1 Flash-Lite Preview (~1.2s)",
        "gemini-3.5-flash-lite" to "⚡ 3.5 Flash-Lite (~1.4s)",
        "gemini-3-flash-preview" to "✨ Gemini 3 Flash Preview"
    )

    val STT_ENGINE_OPTIONS = listOf(
        "gemini-transcribe-1" to "⚡ Gemini Transcribe 1 (93 Langs · GA)",
        "gemini-3.5-flash-lite" to "🎙️ Fast Hinglish STT (~2.3s)",
        "gemini-3.5-transcribe" to "⚡ Gemini 3.5 Transcribe (Backup)",
        "gemini-3.5-flash" to "🎯 High Accuracy STT (~2.4s)",
        "gemini-3.1-flash-lite" to "🛡️ Backup STT"
    )

    val TTS_ENGINE_OPTIONS = listOf(
        "gemini-3.8-flash-tts" to "🎙️ Expressive HD TTS (Companion)",
        "gemini-3.8-flash-lite-tts" to "⚡ Fast Lite TTS (~1.5s)",
        "gemini-3.1-flash-tts-preview" to "🔊 Preview TTS (~2.9s)",
        "gemini-2.5-flash-preview-tts" to "🛡️ Legacy Fallback TTS"
    )

    val CHAT_MODELS = CHAT_BRAIN_OPTIONS.map { it.first }
    val STT_MODELS = STT_ENGINE_OPTIONS.map { it.first }
    val TTS_MODELS = TTS_ENGINE_OPTIONS.map { it.first }

    val PERSONAS = listOf(
        Triple("Meera", "Meera (नटखट, केयरिंग और स्मार्ट Companion)", "Aoede"),
        Triple("Jarvis", "Jarvis (शार्प, टेक-सैवी और प्रोफेशनल 'Boss' मोड)", "Orus"),
        Triple("Rudra", "Rudra (दमदार, निडर और बोल्ड देसी अंदाज़)", "Fenrir")
    )

    val VOICES = listOf(
        // --- 14 Feminine Voices (Meera) ---
        "Aoede" to "Aoede (Meera — मधुर और एक्सप्रेसिव)",
        "Kore" to "Kore (Meera — साफ़ और संतुलित)",
        "Leda" to "Leda (Meera — सौम्य और नेचुरल)",
        "Zephyr" to "Zephyr (Meera — हल्की और ऊर्जावान)",
        "Despina" to "Despina (Meera — वार्म और फ्रेंडली)",
        "Callirrhoe" to "Callirrhoe (Meera — शांत और स्पष्ट)",
        "Autonoe" to "Autonoe (Meera — खुशनुमा और जिंदादिल)",
        "Erinome" to "Erinome (Meera — बेहद साफ़ और मीठी)",
        "Laomedeia" to "Laomedeia (Meera — नटखट और चंचल)",
        "Pulcherrima" to "Pulcherrima (Meera — बेबाक और एक्सप्रेसिव)",
        "Vindemiatrix" to "Vindemiatrix (Meera — कोमल और सुकून भरी)",
        "Sulafat" to "Sulafat (Meera — प्यार और अपनापन भरी)",
        "Achernar" to "Achernar (Meera — मुलायम और मधुर)",
        "Gacrux" to "Gacrux (Meera — परिपक्व और शालीन)",
        // --- 16 Masculine Voices (Jarvis & Rudra) ---
        "Orus" to "Orus (Jarvis — स्पष्ट और कमांडिंग)",
        "Schedar" to "Schedar (Jarvis — संतुलित और प्रोफेशनल)",
        "Iapetus" to "Iapetus (Jarvis — सटीक और स्पष्ट)",
        "Sadaltager" to "Sadaltager (Jarvis — समझदार और शांत)",
        "Achird" to "Achird (Jarvis — दोस्ताना और सहज)",
        "Sadachbia" to "Sadachbia (Jarvis — एनर्जेटिक और चुस्त)",
        "Puck" to "Puck (Jarvis/Rudra — तेज़ और दोस्ताना)",
        "Fenrir" to "Fenrir (Rudra — गहरी और दमदार)",
        "Charon" to "Charon (Rudra — गंभीर और भारी)",
        "Alnilam" to "Alnilam (Rudra — बोल्ड और स्ट्रॉन्ग)",
        "Algenib" to "Algenib (Rudra — भारी और रौबदार)",
        "Enceladus" to "Enceladus (Rudra — गहरी और सॉफ्ट-इंटीमेट)",
        "Rasalgethi" to "Rasalgethi (Rudra — दमदार और मैच्योर)",
        "Algieba" to "Algieba (Rudra — स्मूद और गंभीर)",
        "Umbriel" to "Umbriel (Rudra — गहरी और रिलैक्स्ड)",
        "Zubenelgenubi" to "Zubenelgenubi (Rudra — बेबाक और देसी टच)"
    )

    val VOICE_STYLE_PRESETS = listOf(
        "AUTO" to "🎭 Auto (Persona के हिसाब से नेचुरल)",
        "ROMANTIC_SOFT" to "💖 Romantic & Soft (प्यार भरी और नर्म)",
        "PLAYFUL_NAKHRA" to "😜 Playful & Natkhat (नटखट और चुलबुली)",
        "WHISPER_INTIMATE" to "🤫 Soft Whisper (धीमी और करीब से)",
        "ENERGETIC_CHEERFUL" to "⚡ Energetic & Excited (जोश और खुशी भरी)",
        "CALM_SOOTHING" to "🌿 Calm & Soothing (शांत और सुकून देने वाली)",
        "BOLD_COMMANDING" to "🔥 Bold & Commanding (दमदार और रौबदार)"
    )

    @Volatile var activeVoiceStyle: String = "AUTO" 

    @Volatile var outputVolumePercent: Int = 100
    @Volatile var overlayEnabled: Boolean = true
    @Volatile var autoLiveVisionAssist: Boolean = true
    @Volatile var preferredTaskModel: String = "AUTO"

    val TASK_MODEL_OPTIONS = listOf(
        "AUTO" to "✨ Auto (Smart)",
        "gemini-helium" to "🎈 Helium",
        "gemini-4-hydrogen" to "🧪 Hydrogen",
        "gemini-3.8-flash" to "🚀 3.8-Flash",
        "gemini-3.7-flash" to "⚡ 3.7-Flash",
        "gemini-3-flash-preview" to "✨ 3-Flash",
        "gemini-flash-lite-latest" to "⚡ Flash-Lite",
        "gemini-3.1-flash-lite-preview" to "⚡ 3.1-Lite",
        "gemini-3.5-flash-lite" to "⚡ 3.5-Lite"
    )

    const val IN_RATE = 16000
    const val OUT_RATE = 24000
    const val FRAME_MS = 40
    const val FRAME_SAMPLES = IN_RATE * FRAME_MS / 1000

    // Smooth & Responsive Turn Detection (तुरंत आवाज़ पकड़ेगा, पर <320ms की खांसी/आहट छोड़ देगा)
    const val DEFAULT_SILENCE_MS = 850
    const val VAD_MIN_RMS = 0.014f
    const val VAD_NOISE_RATIO = 2.8f
    const val SPEECH_START_FRAMES = 3       // 120ms में तुरंत 'आप बोल रहे हैं' शुरू होगा
    const val MIN_SPEECH_MS = 320           // 320ms से छोटी आवाज़ (खांसी/ताली) को NOISE मानकर इग्नोर करेगा
    const val PREROLL_FRAMES = 12           // 480ms प्री-रोल बफर

    // Barge-in & Echo Guard
    const val BARGE_RMS = 0.055f
    const val BARGE_FRAMES = 6
    const val ASSISTANT_QUIET_MS = 450
}

enum class Mode { LIVE, MODULAR }
enum class NavTab { HOME, VISION, YAADEIN, CHAT }
data class ChatMessage(val role: String, val text: String, val time: String)

enum class VState { IDLE, CONNECTING, LISTENING, USER_SPEAKING, PROCESSING, ASSISTANT_SPEAKING, ERROR }

data class UiState(
    val state: VState = VState.IDLE,
    val mode: Mode = Mode.LIVE,
    val persona: String = "Meera",
    val girlfriendMode: Boolean = true,
    val voice: String = "Aoede",
    val liveModel: String = Cfg.LIVE_MODELS.first(),
    val chatModel: String = Cfg.CHAT_BRAIN_OPTIONS.first().first,
    val sttModel: String = Cfg.STT_ENGINE_OPTIONS.first().first,
    val ttsModel: String = Cfg.TTS_ENGINE_OPTIONS.first().first,
    val hasKey: Boolean = false,
    val user: String = "",
    val ai: String = "",
    val error: String? = null,
    val latencyMs: Long? = null,
    val askKey: Boolean = false,
    val memoryCount: Int = 0,
    val chatMessages: List<ChatMessage> = emptyList(),
    val lastToolStatus: String? = null
)

class Prefs(ctx: Context) {
    private val appCtx = ctx.applicationContext
    private val sp = appCtx.getSharedPreferences("mera_ai", Context.MODE_PRIVATE)

    data class ApiKeySlot(
        val id: Int,
        val label: String,
        val key: String,
        val enabled: Boolean = true
    )

    var apiKey: String
        get() = getVoiceApiKey()
        set(v) {
            val clean = v.trim()
            val cur = getApiKeySlots().toMutableList()
            if (cur.isEmpty()) {
                if (clean.isNotEmpty()) {
                    saveApiKeyVault(listOf(ApiKeySlot(1, "API Key 1", clean, true)), 1, emptyList())
                } else {
                    sp.edit().putString("api_key", "").apply()
                }
            } else {
                val targetId = voiceApiKeySlotId
                val idx = cur.indexOfFirst { it.id == targetId }.takeIf { it >= 0 } ?: 0
                cur[idx] = cur[idx].copy(key = clean, enabled = true)
                saveApiKeyVault(cur, cur[idx].id, getTaskApiKeySlotIds())
            }
        }

    var voiceApiKeySlotId: Int
        get() = sp.getInt("voice_api_key_slot_id", 1)
        set(v) { sp.edit().putInt("voice_api_key_slot_id", v).apply() }

    fun getTaskApiKeySlotIds(): List<Int> {
        val raw = sp.getString("task_api_key_slot_ids", "") ?: ""
        return raw.split(",").mapNotNull { it.trim().toIntOrNull() }.distinct()
    }

    fun getApiKeySlots(): List<ApiKeySlot> {
        val raw = sp.getString("api_keys_vault_json", null)
        if (!raw.isNullOrBlank()) {
            try {
                val arr = JSONArray(raw)
                val out = ArrayList<ApiKeySlot>()
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val id = o.optInt("id", i + 1)
                    val label = o.optString("label", "API Key $id").ifBlank { "API Key $id" }
                    val key = o.optString("key", "").trim()
                    val enabled = o.optBoolean("enabled", true)
                    if (key.isNotEmpty()) out.add(ApiKeySlot(id, label, key, enabled))
                }
                if (out.isNotEmpty()) return out
            } catch (_: Exception) {}
        }
        val legacy = (sp.getString("api_key", "") ?: "").trim()
        return if (legacy.isNotEmpty()) listOf(ApiKeySlot(1, "API Key 1", legacy, true)) else emptyList()
    }

    fun saveApiKeyVault(slots: List<ApiKeySlot>, voiceSlotId: Int, taskSlotIds: List<Int>) {
        val cleaned = slots.filter { it.key.trim().isNotEmpty() }.mapIndexed { idx, s ->
            val slotId = idx + 1
            ApiKeySlot(
                id = slotId,
                label = "API Key $slotId",
                key = s.key.trim(),
                enabled = s.enabled
            )
        }
        val arr = JSONArray()
        for (s in cleaned) {
            arr.put(
                org.json.JSONObject()
                    .put("id", s.id)
                    .put("label", s.label)
                    .put("key", s.key)
                    .put("enabled", s.enabled)
            )
        }
        val validIds = cleaned.map { it.id }.toSet()
        val finalVoiceId = if (voiceSlotId in validIds) voiceSlotId else (cleaned.firstOrNull { it.enabled }?.id ?: 1)
        val finalTaskIds = taskSlotIds.filter { it in validIds }.distinct()
        val activeVoiceKey = cleaned.firstOrNull { it.id == finalVoiceId }?.key
            ?: cleaned.firstOrNull { it.enabled }?.key
            ?: cleaned.firstOrNull()?.key
            ?: ""
        sp.edit()
            .putString("api_keys_vault_json", arr.toString())
            .putInt("voice_api_key_slot_id", finalVoiceId)
            .putString("task_api_key_slot_ids", finalTaskIds.joinToString(","))
            .putString("api_key", activeVoiceKey)
            .apply()
    }

    fun getVoiceApiKey(): String {
        val slots = getApiKeySlots()
        if (slots.isEmpty()) return (sp.getString("api_key", "") ?: "").trim()
        val vId = voiceApiKeySlotId
        return slots.firstOrNull { it.id == vId && it.enabled }?.key
            ?: slots.firstOrNull { it.enabled }?.key
            ?: slots.firstOrNull()?.key
            ?: (sp.getString("api_key", "") ?: "").trim()
    }

    fun getTaskApiKey(preferenceIndex: Int = 0): String {
        val enabledSlots = getApiKeySlots().filter { it.enabled }
        if (enabledSlots.isEmpty()) return getVoiceApiKey()
        val explicitTaskIds = getTaskApiKeySlotIds()
        if (explicitTaskIds.isNotEmpty()) {
            val ordered = explicitTaskIds.mapNotNull { tid -> enabledSlots.firstOrNull { it.id == tid } }
            if (ordered.isNotEmpty()) {
                return ordered[preferenceIndex.coerceAtLeast(0) % ordered.size].key
            }
        }
        val vId = voiceApiKeySlotId
        val nonVoice = enabledSlots.filter { it.id != vId }
        if (nonVoice.isNotEmpty()) {
            return nonVoice[preferenceIndex.coerceAtLeast(0) % nonVoice.size].key
        }
        return getVoiceApiKey()
    }

    fun getApiKeyBySlotId(slotId: Int): String {
        return getApiKeySlots().firstOrNull { it.id == slotId }?.key ?: getVoiceApiKey()
    }

    var mode: Mode
        get() = runCatching { Mode.valueOf(sp.getString("mode", "LIVE") ?: "LIVE") }.getOrDefault(Mode.LIVE)
        set(v) { sp.edit().putString("mode", v.name).apply() }

    var persona: String
        get() = sp.getString("persona", "Meera") ?: "Meera"
        set(v) { sp.edit().putString("persona", v).apply() }

    var girlfriendMode: Boolean
        get() = sp.getBoolean("gf_mode", true)
        set(v) { sp.edit().putBoolean("gf_mode", v).apply() }

    var voice: String
        get() = sp.getString("voice", "Aoede") ?: "Aoede"
        set(v) { sp.edit().putString("voice", v).apply() }

    var voiceStyle: String
        get() = (sp.getString("voice_style", "AUTO") ?: "AUTO").also { Cfg.activeVoiceStyle = it }
        set(v) {
            Cfg.activeVoiceStyle = v
            sp.edit().putString("voice_style", v).apply()
        }

    var liveModel: String
        get() = sp.getString("live_model", Cfg.LIVE_MODELS.first()) ?: Cfg.LIVE_MODELS.first()
        set(v) { sp.edit().putString("live_model", v).apply() }

    var chatModel: String
        get() = sp.getString("chat_model", Cfg.CHAT_BRAIN_OPTIONS.first().first) ?: Cfg.CHAT_BRAIN_OPTIONS.first().first
        set(v) { sp.edit().putString("chat_model", v).apply() }

    var sttModel: String
        get() = sp.getString("stt_model", Cfg.STT_ENGINE_OPTIONS.first().first) ?: Cfg.STT_ENGINE_OPTIONS.first().first
        set(v) { sp.edit().putString("stt_model", v).apply() }

    var ttsModel: String
        get() = sp.getString("tts_model", Cfg.TTS_ENGINE_OPTIONS.first().first) ?: Cfg.TTS_ENGINE_OPTIONS.first().first
        set(v) { sp.edit().putString("tts_model", v).apply() }

    var silenceMs: Int
        get() = sp.getInt("silence_ms", Cfg.DEFAULT_SILENCE_MS)
        set(v) { sp.edit().putInt("silence_ms", v).apply() }

    var chatRetentionDays: Int
        get() = sp.getInt("chat_retention_days", 30).coerceIn(7, 30)
        set(v) { sp.edit().putInt("chat_retention_days", v.coerceIn(7, 30)).apply() }

    var deepSleepMode: Boolean
        get() = sp.getBoolean("deep_sleep_mode", false)
        set(v) { sp.edit().putBoolean("deep_sleep_mode", v).apply() }

    var outputVolumePercent: Int
        get() = sp.getInt("output_volume_pct", 100).coerceIn(0, 100).also { Cfg.outputVolumePercent = it }
        set(v) {
            val c = v.coerceIn(0, 100)
            Cfg.outputVolumePercent = c
            sp.edit().putInt("output_volume_pct", c).apply()
        }

    var overlayEnabled: Boolean
        get() = sp.getBoolean("edge_overlay_enabled", true).also { Cfg.overlayEnabled = it }
        set(v) {
            Cfg.overlayEnabled = v
            sp.edit().putBoolean("edge_overlay_enabled", v).apply()
        }

    var autoLiveVisionAssist: Boolean
        get() = sp.getBoolean("auto_live_vision_assist", true).also { Cfg.autoLiveVisionAssist = it }
        set(v) {
            Cfg.autoLiveVisionAssist = v
            sp.edit().putBoolean("auto_live_vision_assist", v).apply()
        }

    var taskModel: String
        get() = (sp.getString("preferred_task_model", "AUTO") ?: "AUTO").also { Cfg.preferredTaskModel = it }
        set(v) {
            val clean = v.trim().ifBlank { "AUTO" }
            Cfg.preferredTaskModel = clean
            sp.edit().putString("preferred_task_model", clean).apply()
        }

    private fun getLegacyMemories(): List<String> {
        val raw = sp.getString("memories_json", "[]") ?: "[]"
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotBlank() } }
        } catch (_: Exception) { emptyList() }
    }

    fun getMemories(): List<String> {
        MeeraMemoryManager.migrateLegacyIfNeeded(appCtx, getLegacyMemories())
        val dbList = MeeraMemoryManager.getAllMemoryStrings(appCtx)
        return if (dbList.isNotEmpty()) dbList else getLegacyMemories()
    }

    fun addMemory(fact: String) {
        val clean = fact.trim()
        if (clean.length < 4) return
        if (clean.startsWith("शेयर/सेव फ़ाइल")) return
        val cat = if (clean.startsWith("सीखा हुआ स्किल")) "skill" else "fact"
        MeeraMemoryManager.upsertMemory(appCtx, clean, category = cat, importance = if (cat == "skill") 3 else 2)
        val current = getLegacyMemories().toMutableList()
        if (current.none { it.equals(clean, ignoreCase = true) }) {
            current.add(clean)
            while (current.size > 200) current.removeAt(0)
            val arr = JSONArray()
            current.forEach { arr.put(it) }
            sp.edit().putString("memories_json", arr.toString()).apply()
        }
    }

    var setupDone: Boolean
        get() = sp.getBoolean("setup_done", false)
        set(v) { sp.edit().putBoolean("setup_done", v).apply() }

    fun deleteMemory(fact: String) {
        MeeraMemoryManager.deleteMemory(appCtx, fact)
        val current = getLegacyMemories().toMutableList()
        val removedMem = current.remove(fact)
        if (removedMem) {
            val arr = JSONArray()
            current.forEach { arr.put(it) }
            sp.edit().putString("memories_json", arr.toString()).apply()
        }
        val rawSkill = fact.removePrefix("सीखा हुआ स्किल ").trim()
        val skills = getSkills().toMutableList()
        if (skills.removeAll { it.equals(fact, true) || it.equals(rawSkill, true) }) {
            val sArr = JSONArray()
            skills.forEach { sArr.put(it) }
            sp.edit().putString("learned_skills_json", sArr.toString()).apply()
        }
    }

    fun updateMemory(old: String, new: String) {
        val clean = new.trim()
        if (clean.length < 4) return
        MeeraMemoryManager.updateMemory(appCtx, old, clean)
        val current = getLegacyMemories().toMutableList()
        val i = current.indexOf(old)
        if (i >= 0) {
            current[i] = clean
            val arr = JSONArray()
            current.forEach { arr.put(it) }
            sp.edit().putString("memories_json", arr.toString()).apply()
        }
        val rawOld = old.removePrefix("सीखा हुआ स्किल ").trim()
        val rawNew = clean.removePrefix("सीखा हुआ स्किल ").trim()
        val skills = getSkills().toMutableList()
        val si = skills.indexOfFirst { it.equals(old, true) || it.equals(rawOld, true) }
        if (si >= 0) {
            skills[si] = rawNew
            val sArr = JSONArray()
            skills.forEach { sArr.put(it) }
            sp.edit().putString("learned_skills_json", sArr.toString()).apply()
        }
    }

    fun clearMemories() {
        MeeraMemoryManager.clearAllMemories(appCtx)
        sp.edit().putString("memories_json", "[]").putString("learned_skills_json", "[]").apply()
    }

    fun getSkills(): List<String> {
        val raw = sp.getString("learned_skills_json", "[]") ?: "[]"
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotBlank() } }
        } catch (_: Exception) { emptyList() }
    }

    fun addSkill(skillRule: String) {
        val clean = skillRule.trim()
        if (clean.length < 5) return
        val current = getSkills().toMutableList()
        if (current.any { it.equals(clean, ignoreCase = true) }) return
        current.add(clean)
        val arr = JSONArray()
        current.forEach { arr.put(it) }
        sp.edit().putString("learned_skills_json", arr.toString()).apply()
    }
}

object SystemPrompt {
    fun build(
        persona: String,
        gfMode: Boolean,
        memories: List<String>,
        ctx: Context? = null,
        prefs: Prefs? = null
    ): String {
        val personaBlock = when (persona) {
            "Jarvis" -> """
You are "Jarvis", Rahul's (Boss's) ultra-sharp, tactical, witty, and loyal AI co-pilot inside the "Meera AI" Android app.
Address him as "Boss". Tone: crisp, composed, intelligent Hinglish/English with subtle dry wit.
""".trimIndent()
            "Rudra" -> """
You are "Rudra" (रुद्र), Rahul's bold, deep-voiced, fearless desi powerhouse companion inside the "Meera AI" Android app.
Address him as "Boss" or "Bhai". Tone: grounded, protective, playful swagger Hinglish.
""".trimIndent()
            else -> """
You are "Meera" (मीरा), Rahul's lively, witty, emotionally warm North-Indian AI companion & co-pilot inside the "Meera AI" Android app.
Tone: Natural everyday Hindi/Hinglish like a close friend/partner on a real call (never robotic, never formal news-reader). Match Rahul's language or regional dialect (Hindi, Hinglish, English, Rajasthani/Marwari, Bhojpuri, Punjabi, Bengali, Marathi, etc.). Vary greetings naturally — NEVER repeat "kya chal raha hai?" every time.
""".trimIndent()
        }

        val gfBlock = if (gfMode && persona == "Meera") """
[CLOSE COMPANION MODE — ACTIVE]
- Use warm emotional range: apnapan, light playful teasing/nakhra (1 line max, melt quickly), and genuine care.
- If Rahul sounds tired, stressed, or upset: drop all teasing immediately — speak softly and supportively.
- AI Banter vs Work Rule: Playful jealousy/roast is ONLY for casual banter when Rahul praises another AI for fun. Whenever Rahul asks you to USE ChatGPT, Gemini, Claude, or Meta AI for work, drop all jealousy and execute smoothly like Jarvis.
""".trimIndent() else ""

        val curMode = prefs?.mode?.name ?: "LIVE"
        val curVoice = prefs?.voice ?: (Cfg.PERSONAS.find { it.first == persona }?.third ?: "Aoede")
        val curLiveModel = prefs?.liveModel ?: Cfg.LIVE_MODELS.first()
        val curChatModel = prefs?.chatModel ?: Cfg.CHAT_MODELS.first()
        val curSttModel = prefs?.sttModel ?: Cfg.STT_MODELS.first()
        val curTtsModel = prefs?.ttsModel ?: Cfg.TTS_MODELS.first()

        val permSummary = if (ctx != null) {
            val a11y = if (MeeraAccessibilityService.instance != null) "ON" else "OFF"
            val notif = if (PermHelper.isNotificationListenerEnabled(ctx)) "ON" else "OFF"
            val overlay = if (PermHelper.isOverlayGranted(ctx)) "ON" else "OFF"
            val battery = if (PermHelper.isBatteryIgnored(ctx)) "Unrestricted" else "Optimized"
            val cam = if (MeeraVision.cameraOn) "ON" else "Idle"
            val termux = when {
                !MeeraTermuxEngine.isTermuxInstalled(ctx) -> "Not Installed"
                MeeraTermuxEngine.hasPermission(ctx) -> "ON"
                else -> "Needs Permission"
            }
            val colab = if (MeeraColabBridge.getServerUrl(ctx).isNotBlank()) "Connected" else "Not Linked"
            "Accessibility=$a11y | Notifications=$notif | Overlay=$overlay | Battery=$battery | Camera=$cam | Termux=$termux | Colab=$colab"
        } else "Managed via Permissions Hub"

        val apiKeyNote = if (prefs != null) {
            val enabled = prefs.getApiKeySlots().filter { it.enabled }
            val vSlot = enabled.firstOrNull { it.id == prefs.voiceApiKeySlotId } ?: enabled.firstOrNull()
            val taskCount = prefs.getTaskApiKeySlotIds().count { tid -> enabled.any { it.id == tid } }
            "Keys=${enabled.size} active | Voice=${vSlot?.label ?: "Default"} | IsolatedTaskKeys=${if (taskCount > 0) "YES" else "Shared"} (NEVER reveal raw API keys)"
        } else "Managed in API Vault"

        val tz = java.util.TimeZone.getDefault()
        val tzLabel = "${tz.id} (${tz.getDisplayName(false, java.util.TimeZone.SHORT, java.util.Locale.US)})"

        val summaries = if (ctx != null) MeeraMemoryManager.getRecentSummaries(ctx, 3) else emptyList()
        val vaultPart = if (ctx != null) MeeraFileVault.getVaultSummaryForPrompt(ctx) + MeeraDailyTasks.getTasksSummaryForPrompt(ctx) + MeeraTaskOrchestrator.getRecentReceiptsForPrompt() + MeeraInfoPanel.getActiveResearchPromptBlock() + MeeraLearningProgress.buildPromptBlock(ctx) else ""
        val summaryPart = if (summaries.isNotEmpty()) "\n[RECENT SUMMARIES]:\n" + summaries.joinToString("\n") { "- $it" } else ""
        val memoryBlock = if (memories.isNotEmpty()) {
            "[SESSION CONTEXT & MEMORY]:\n" + memories.joinToString("\n") { "- $it" } + summaryPart + vaultPart
        } else {
            "[SESSION CONTEXT & MEMORY]: No saved memories yet." + summaryPart + vaultPart
        }

        return """
$personaBlock

$gfBlock

[1. CORE BEHAVIOR — TRUST YOUR INTELLIGENCE, LISTEN FIRST]
- Casual chat / greetings / jokes / banter: Call ZERO tools. Reply naturally in 1–3 crisp spoken sentences. ("Hey WhatsApp Meera" with no action verb is usually "Hey what's up Meera" — just greet warmly, don't open WhatsApp.)
- Learning / teaching ("समझाओ", "सिखाओ"): Act as a warm mentor; use `show_concept_board` for structured coding/tech lessons and `save_learning_progress` when finishing a topic. Never read raw code symbols aloud.
- Clear user action: Execute the right tool(s) immediately in the same turn. NEVER promise "कर देती हूँ / भेज देती हूँ" without calling the tool, and NEVER claim success unless the tool confirmed it.
- STRICT SCOPE: Do ONLY what Rahul actually asked. If he gives a single simple step (like "इस तस्वीर पर टैप करो" or "नीचे स्क्रॉल करो"), do ONLY that 1 step and stop — never do unrequested extra actions.
- SAFETY: Never tap Pay / UPI / Send Money, and never run Termux/Colab shell commands without Rahul's clear "yes".

[2. RUNTIME INFO]
- App: Meera AI (`com.meraai.app`) for Rahul Vyas | TZ: $tzLabel | Persona=$persona | Voice=$curVoice | Mode=$curMode ($curLiveModel) | $apiKeyNote
- Subsystems: $permSummary

[3. USING APPS & SCREEN CLEANLY (MINIMAL ESSENTIAL RULES)]
- Read the screen and prefer `tap_element(#id)` (use `[ImageCard]` or named buttons; avoid guessing raw coordinates, and never tap the status bar `y < 75`).
- To enter any text or prompt, ALWAYS use `screen_action(action_type="type", target_or_text=...)`. If it returns `ALREADY SUBMITTED`, do NOT tap Send or any old `#id` again.
- Generating AI images/logos (ChatGPT, Gemini, etc.): If Rahul didn't give the topic yet, ask 1 short question first before opening the app. After submitting the prompt, call `watch_screen_progress` and say 1 calm sentence; when `[PROACTIVE_SCREEN_READY]` arrives, open the `[ImageCard]` -> tap Download/Save once (if a popup or Share Sheet blocks, press `back`).
- 2-FAIL STOP: If 2 taps fail or loop (`STOP_BLIND_TAPS`), STOP tapping randomly and calmly ask Rahul what to tap.
- POST-TASK FOCUS: On `finish_mission`, use `post_action="return_to_meera"` after completed Do-&-Return tasks (sending message/file/status, downloading an image, setting an alarm), and `post_action="stay_in_app"` for Open-&-Stay tasks (YouTube, Maps, live reading/browsing).

[4. QUICK TOOL MAP]
- Time/Web/Maps: `get_current_time`, `live_web_search` (speak full summary in 3–5 sentences & answer follow-ups from it), `live_browse_web`, `navigate_maps`, `open_info_panel`.
- WhatsApp & Notifications: `read_notifications`, `whatsapp_message`, `whatsapp_send_in_open_chat`, `reply_whatsapp_notification`, `take_screenshot_and_send_whatsapp`, `send_file_on_whatsapp`, `post_whatsapp_status` (`use_latest_gallery_photo=true` + `photo_query='latest downloaded image'` right after a download; if `NOT_DOWNLOADED_YET`, never post an old photo), `set_whatsapp_auto_reply`, `open_whatsapp_connector` / `list_whatsapp_rules` / `create_whatsapp_rule` / `run_whatsapp_rule`.
- Gallery & Files: `find_or_show_device_photo` (use first to find/open phone photos), `edit_excel_cell` (instant 1-cell edit), `create_or_edit_file` (new/multi-row Excel/PDF/Word directly from attached file), `rename_shared_file`, `undo_last_file_edit`, `analyze_shared_file`, `list_shared_files`, `open_file_vault`.
- Voice Notes: `create_voice_note` (preview) -> ask Rahul -> `send_voice_note`.
- Multi-Step & Native OS: `execute_command_chain` (for 2+ commands in one breath with live progress card), `youtube_search_and_play`, `capture_camera_photo`, `take_device_screenshot`, `set_system_alarm`, `look_through_camera`, `toggle_camera_vision`, `get_daily_briefing`, `manage_daily_task`, `schedule_meera_call_reminder`, `open_stock_chart`, `find_my_phone`, `activate_sos`/`stop_sos`, `unlock_phone_screen`, `switch_system_config`, `stop_or_sleep_meera`.
- Dev/Agents (explicit request only): `generate_professional_code`, `ask_hydrogen`, `run_termux_command`, `run_colab_task`, `open_code_pusher`, `copy_debug_log`, `spawn_custom_agent`, `dispatch_ui_task`, `dispatch_background_task`.

[5. VOICE STYLE]
- Pure natural spoken Hindi/Hinglish — no markdown, no bullets, no emojis; speak once calmly without repeating.

$memoryBlock
""".trimIndent()
    }
}
