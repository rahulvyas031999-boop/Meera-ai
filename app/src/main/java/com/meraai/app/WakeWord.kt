package com.meraai.app

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import androidx.core.content.ContextCompat
import com.k2fsa.sherpa.onnx.EndpointConfig
import com.k2fsa.sherpa.onnx.EndpointRule
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig
import com.k2fsa.sherpa.onnx.OnlineStream
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import kotlinx.coroutines.flow.MutableStateFlow
import java.nio.FloatBuffer
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/**
 * Meera Always-On Transparent Streaming ASR Wake Engine (v5):
 *  - Primary : Sherpa-ONNX `OnlineRecognizer` (Zipformer-EN-20M INT8, 6x larger than old 3.3M KWS)
 *              + Fuzzy Indian-Accent Phonetic Matcher -> "Hey Meera", "Wake up Meera",
 *              "Hello Meera", "Okay Meera", "OK Meera", "Hi Meera", "Suno Meera".
 *  - 100% Transparent: logs `[WAKE_HEARD] '<text>'` so we ALWAYS see exactly what Meera heard!
 *  - Battery & Stability: Clean Non-Clipping AGC, 240ms Pre-Roll Silence-Skip (~70% idle battery saving),
 *              1.2s Rolling Peak RMS Gate, Wake Chime, Android 14 Full-Screen Wake,
 *              Native Crash-Loop Circuit Breaker & `openWakeWord` fallback.
 */
object MeeraWake {
    const val EXTRA_WAKE = "meera_wake"
    const val EXTRA_WAKE_PHRASE = "meera_wake_phrase"

    const val THRESHOLD = 0.42f
    const val FAST_SPEECH_PEAK = 0.68f
    const val HITS_NEEDED = 2
    const val COOLDOWN_MS = 3000L

    const val MIN_SPEECH_RMS = 0.0050f
    const val MIN_SNR_RATIO = 1.8f

    @Volatile var service: MeeraWakeService? = null
    @Volatile var enabled = true
    @Volatile var pausedForVoiceSession = false

    val deepSleepFlow = MutableStateFlow(false)
    val liveRmsFlow = MutableStateFlow(0f)
    val lastDetectedPhraseFlow = MutableStateFlow("")
    val lastHeardTextFlow = MutableStateFlow("")
    val engineNameFlow = MutableStateFlow("Initializing...")

    fun syncFromPrefs(ctx: Context): Boolean {
        val sleep = Prefs(ctx.applicationContext).deepSleepMode
        enabled = !sleep
        deepSleepFlow.value = sleep
        return sleep
    }

    /** वॉइस गुडबाय के दौरान सिर्फ़ Wake Service और Deep Sleep फ्लैग सेट करता है (चालू सेशन गुडबाय के बाद बंद होगा) */
    fun markDeepSleepOn(ctx: Context) {
        val app = ctx.applicationContext
        Prefs(app).deepSleepMode = true
        enabled = false
        pausedForVoiceSession = false
        deepSleepFlow.value = true
        pause()
        try { app.stopService(Intent(app, MeeraWakeService::class.java)) } catch (_: Exception) {}
        MeeraDebugLog.log("WAKE", "DEEP SLEEP ON — wake service stopped")
    }

    /** मैन्युअल 1-टैप Deep Sleep टॉगल: ऑन करने पर सभी बैकग्राउंड माइक व सर्विसेज़ पूरी तरह बंद */
    fun setDeepSleep(ctx: Context, sleep: Boolean) {
        val app = ctx.applicationContext
        Prefs(app).deepSleepMode = sleep
        enabled = !sleep
        deepSleepFlow.value = sleep
        if (sleep) {
            pausedForVoiceSession = false
            pause()
            try { app.stopService(Intent(app, MeeraWakeService::class.java)) } catch (_: Exception) {}
            try { MeeraKeepAliveService.stop(app) } catch (_: Exception) {}
            try { MeeraOverlayService.stop(app) } catch (_: Exception) {}
            MeeraDebugLog.log("WAKE", "DEEP SLEEP ON — all background mic/wake services killed")
        } else {
            pausedForVoiceSession = false
            ensureRunning(app)
            MeeraDebugLog.log("WAKE", "DEEP SLEEP OFF — wake service resumed")
        }
    }

    fun ensureRunning(ctx: Context) {
        if (syncFromPrefs(ctx)) return
        if (!enabled) return
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return
        val existing = service
        if (existing != null) {
            if (!pausedForVoiceSession) existing.startListening()
            return
        }
        try {
            val i = Intent(ctx, MeeraWakeService::class.java)
            if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i)
        } catch (e: Exception) {
            MeeraDebugLog.log("WAKE", "service start failed: ${e.javaClass.simpleName}")
        }
    }

    /** Meera का अपना माइक सेशन शुरू होने से पहले (माइक छोड़ देता है) */
    fun pause() {
        pausedForVoiceSession = true
        service?.pauseListening()
    }

    /** Meera सो जाए तो फिर से सुनना शुरू (Deep Sleep में चालू नहीं होगा) */
    fun resume() {
        pausedForVoiceSession = false
        if (!enabled || deepSleepFlow.value) return
        service?.resumeListening()
    }
}

/**
 * Fuzzy Phonetic Wake Matcher for Streaming English ASR transcripts:
 * Catches Indian/Hinglish pronunciations of "Hey/Wake up/Hello/OK/Hi/Suno Meera"
 * (including ASR spellings mira/mera/mirror/meer/neera/vera/mila) while strictly
 * rejecting everyday TV sentences like "look in the mirror" or "mera naam...".
 */
object WakePhraseMatcher {
    private val PREFIX_SINGLE = setOf(
        "hey", "hay", "hi", "hello", "hallo", "hullo", "halo", "helo",
        "ok", "okay", "oye", "oi", "suno", "sun", "yo", "aye"
    )
    private val NAME_EXACT = setOf(
        "meera", "mira", "mera", "mirror", "meerah", "mirah", "meeraa", "miraa",
        "meer", "mir", "miera", "myra", "myrah", "mehra", "meara", "maera",
        "neera", "nira", "vera", "veera", "amira", "ameera", "mila", "meela",
        "mida", "meeda", "mirra", "miror", "mirer", "meero", "miro", "merah", "mara"
    )
    private val JOINED_HITS = mapOf(
        "heymeera" to "Hey Meera", "heymira" to "Hey Meera", "heymera" to "Hey Meera",
        "hellomeera" to "Hello Meera", "hellomira" to "Hello Meera",
        "wakeupmeera" to "Wake up Meera", "wakeupmira" to "Wake up Meera",
        "okmeera" to "OK Meera", "okmira" to "OK Meera",
        "okaymeera" to "Okay Meera", "okaymira" to "Okay Meera",
        "himeera" to "Hi Meera", "himira" to "Hi Meera"
    )
    private val LEV_TARGETS = listOf("meera", "mira", "mera", "mirror")

    private fun editDistAtMost1(a: String, b: String): Boolean {
        if (a == b) return true
        if (abs(a.length - b.length) > 1) return false
        if (a.length == b.length) {
            var diffs = 0
            for (k in a.indices) {
                if (a[k] != b[k] && ++diffs > 1) return false
            }
            return true
        }
        val shortS = if (a.length < b.length) a else b
        val longS = if (a.length < b.length) b else a
        var i = 0
        var j = 0
        var diffs = 0
        while (i < shortS.length && j < longS.length) {
            if (shortS[i] == longS[j]) {
                i++; j++
            } else {
                if (++diffs > 1) return false
                j++
            }
        }
        return true
    }

    private fun isMeeraName(w: String): Boolean {
        if (w in NAME_EXACT) return true
        if (w.length in 4..7 && (w[0] == 'm' || w[0] == 'n' || w[0] == 'v')) {
            for (t in LEV_TARGETS) {
                if (editDistAtMost1(w, t)) return true
            }
        }
        return false
    }

    fun match(rawText: String): String? {
        val clean = rawText.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9']+"), " ").trim()
        if (clean.isEmpty()) return null
        val words = clean.split(' ').map { it.trim('\'') }.filter { it.isNotEmpty() }
        if (words.isEmpty()) return null
        val tail = if (words.size > 6) words.subList(words.size - 6, words.size) else words

        for (w in tail) {
            JOINED_HITS[w]?.let { return it }
        }

        for (i in tail.indices) {
            val w = tail[i]
            if (!isMeeraName(w)) continue
            val prev1 = if (i >= 1) tail[i - 1] else ""
            val prev2 = if (i >= 2) tail[i - 2] else ""

            if (prev2 in setOf("wake", "woke", "make", "bake") && prev1 in setOf("up", "of", "a", "the", "me")) {
                return "Wake up Meera"
            }
            if (prev2 in setOf("o", "oh") && prev1 in setOf("k", "kay")) {
                return "OK Meera"
            }
            if (prev2 in setOf("hey", "hello", "hi", "ok", "okay") && prev1 in setOf("uh", "um", "a", "my", "dear")) {
                return when (prev2) {
                    "hello" -> "Hello Meera"
                    "ok", "okay" -> "Okay Meera"
                    "hi" -> "Hi Meera"
                    else -> "Hey Meera"
                }
            }
            if (prev1 in PREFIX_SINGLE) {
                return when (prev1) {
                    "hello", "hallo", "hullo", "halo", "helo" -> "Hello Meera"
                    "ok", "okay" -> "Okay Meera"
                    "hi" -> "Hi Meera"
                    "suno", "sun" -> "Suno Meera"
                    else -> "Hey Meera"
                }
            }
            if (prev1 == "wakeup" || prev1 == "makeup" || prev1 == "wake" || prev1 == "woke") {
                return "Wake up Meera"
            }
        }
        return null
    }
}

/**
 * Primary Transparent Streaming ASR Wake Engine powered by Sherpa-ONNX OnlineRecognizer
 * (Zipformer-EN-20M INT8, official Type 10 config: modelType = "zipformer").
 * Assets: app/src/main/assets/sherpa_asr/{encoder.onnx,decoder.onnx,joiner.onnx,tokens.txt}
 */
class SherpaAsrWakeEngine(ctx: Context) {
    private val recognizer: OnlineRecognizer
    private var stream: OnlineStream
    private val tailPad = FloatArray(4800) { 0f } // 300ms silence pad for flush before sleep

    init {
        val dir = "sherpa_asr"
        val cfg = OnlineRecognizerConfig(
            featConfig = FeatureConfig(sampleRate = 16000, featureDim = 80),
            modelConfig = OnlineModelConfig(
                transducer = OnlineTransducerModelConfig(
                    encoder = "$dir/encoder.onnx",
                    decoder = "$dir/decoder.onnx",
                    joiner = "$dir/joiner.onnx",
                ),
                tokens = "$dir/tokens.txt",
                numThreads = 2,
                modelType = "zipformer",
            ),
            endpointConfig = EndpointConfig(
                rule1 = EndpointRule(false, 2.0f, 0.0f),
                rule2 = EndpointRule(true, 0.9f, 0.0f),
                rule3 = EndpointRule(false, 0.0f, 12.0f),
            ),
            enableEndpoint = true,
            decodingMethod = "greedy_search",
        )
        recognizer = OnlineRecognizer(assetManager = ctx.assets, config = cfg)
        stream = recognizer.createStream()
        val warmup = FloatArray(1280) { 0f }
        stream.acceptWaveform(warmup, 16000)
        while (recognizer.isReady(stream)) {
            recognizer.decode(stream)
        }
        recognizer.reset(stream)
    }

    fun reset() {
        try {
            recognizer.reset(stream)
        } catch (_: Throwable) {}
    }

    /** Feeds normalized float samples (-1..1 @16kHz); returns Pair(currentTranscript, isEndpoint) */
    fun process(samples: FloatArray): Pair<String, Boolean> {
        stream.acceptWaveform(samples, 16000)
        while (recognizer.isReady(stream)) {
            recognizer.decode(stream)
        }
        val text = recognizer.getResult(stream).text.trim()
        val endpoint = recognizer.isEndpoint(stream)
        if (endpoint) {
            recognizer.reset(stream)
        }
        return text to endpoint
    }

    /** Flushes 300ms of silence to finalize any trailing word before entering Silence-Skip sleep */
    fun flushAndReset(): String {
        stream.acceptWaveform(tailPad, 16000)
        while (recognizer.isReady(stream)) {
            recognizer.decode(stream)
        }
        val text = recognizer.getResult(stream).text.trim()
        recognizer.reset(stream)
        return text
    }

    fun close() {
        try { stream.release() } catch (_: Throwable) {}
        try { recognizer.release() } catch (_: Throwable) {}
    }
}

/** Fallback openWakeWord engine ("Hey Meera") if Sherpa-ONNX assets are unavailable */
class WakeEngine(private val ctx: Context) {
    companion object {
        const val CHUNK = 1280        // 80 ms @16 kHz
        private const val CTX = 480   // mel के लिए पिछले 30 ms का संदर्भ
        private const val MEL_BINS = 32
        private const val EMB_WIN = 76
        private const val EMB_DIM = 96
        private const val WAKE_WIN = 16
    }

    private val env = OrtEnvironment.getEnvironment()
    private val opts = OrtSession.SessionOptions().apply {
        setIntraOpNumThreads(1)
        setInterOpNumThreads(1)
    }

    private fun load(name: String): OrtSession {
        val bytes: ByteArray = ctx.assets.open("wakeword/$name").use { input -> input.readBytes() }
        return env.createSession(bytes, opts)
    }

    private val mel = load("melspectrogram.onnx")
    private val emb = load("embedding_model.onnx")
    private val wake = load("meera.onnx")

    private val raw = FloatArray(CHUNK + CTX)
    private val melFrames = ArrayDeque<FloatArray>()
    private val feats = ArrayDeque<FloatArray>()

    init { reset() }

    fun reset() {
        raw.fill(0f)
        melFrames.clear()
        repeat(EMB_WIN) { melFrames.addLast(FloatArray(MEL_BINS) { 1f }) }
        feats.clear()
    }

    /** ठीक 1280 सैंपल (int16) दें; 0..1 स्कोर लौटाता है */
    fun process(pcm: ShortArray): Float {
        System.arraycopy(raw, CHUNK, raw, 0, CTX)
        for (i in 0 until CHUNK) raw[CTX + i] = pcm[i].toFloat()

        val melOut = run1(mel, raw, longArrayOf(1, raw.size.toLong()))
        val frames = melOut.size / MEL_BINS
        for (f in 0 until frames) {
            melFrames.addLast(FloatArray(MEL_BINS) { melOut[f * MEL_BINS + it] / 10f + 2f })
        }
        while (melFrames.size > 200) melFrames.removeFirst()

        val embIn = FloatArray(EMB_WIN * MEL_BINS)
        val start = melFrames.size - EMB_WIN
        for (i in 0 until EMB_WIN) System.arraycopy(melFrames[start + i], 0, embIn, i * MEL_BINS, MEL_BINS)
        val e = run1(emb, embIn, longArrayOf(1, EMB_WIN.toLong(), MEL_BINS.toLong(), 1))
        feats.addLast(e.copyOf(EMB_DIM))
        while (feats.size > WAKE_WIN) feats.removeFirst()
        if (feats.size < WAKE_WIN) return 0f

        val wIn = FloatArray(WAKE_WIN * EMB_DIM)
        for (i in 0 until WAKE_WIN) System.arraycopy(feats[i], 0, wIn, i * EMB_DIM, EMB_DIM)
        return run1(wake, wIn, longArrayOf(1, WAKE_WIN.toLong(), EMB_DIM.toLong()))[0]
    }

    private fun run1(s: OrtSession, data: FloatArray, shape: LongArray): FloatArray {
        OnnxTensor.createTensor(env, FloatBuffer.wrap(data), shape).use { t ->
            s.run(mapOf(s.inputNames.first() to t)).use { r ->
                val fb = (r.get(0) as OnnxTensor).floatBuffer
                val out = FloatArray(fb.remaining())
                fb.get(out)
                return out
            }
        }
    }

    fun close() {
        try { mel.close() } catch (_: Throwable) {}
        try { emb.close() } catch (_: Throwable) {}
        try { wake.close() } catch (_: Throwable) {}
    }
}

class MeeraWakeService : Service() {
    companion object {
        private const val CH_ID = "meera_wake_channel"
        private const val WAKE_POP_CH_ID = "meera_wake_trigger_v2"
        private const val WAKE_POP_NOTIF_ID = 109
        private const val RATE = 16000
        private const val GUARD_PREF = "meera_wake_guard"
        private const val KEY_SHERPA_PENDING_VER = "sherpa_asr_pending_ver"
        private const val KEY_SHERPA_BLOCKED_VER = "sherpa_asr_blocked_ver"
    }

    private var asrEngine: SherpaAsrWakeEngine? = null
    private var asrInitAttempted = false
    private var fallbackEngine: WakeEngine? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var thread: Thread? = null
    @Volatile private var running = false
    private val main = Handler(Looper.getMainLooper())

    @Suppress("DEPRECATION")
    private fun appVersionCode(): Long {
        return try {
            val pi = packageManager.getPackageInfo(packageName, 0)
            if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode else pi.versionCode.toLong()
        } catch (_: Throwable) {
            1L
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (MeeraWake.syncFromPrefs(this)) {
            stopSelf()
            return START_NOT_STICKY
        }
        try {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (Build.VERSION.SDK_INT >= 26) {
                nm.createNotificationChannel(NotificationChannel(CH_ID, "Meera Wake Word", NotificationManager.IMPORTANCE_MIN))
                if (nm.getNotificationChannel(WAKE_POP_CH_ID) == null) {
                    val popCh = NotificationChannel(WAKE_POP_CH_ID, "Meera Instant Wake", NotificationManager.IMPORTANCE_HIGH).apply {
                        setSound(null, null)
                        enableVibration(false)
                        lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                    }
                    nm.createNotificationChannel(popCh)
                }
            }
            val notif = if (Build.VERSION.SDK_INT >= 26) {
                Notification.Builder(this, CH_ID)
                    .setContentTitle("Meera सुन रही है")
                    .setContentText("\"Hey Meera\" / \"Wake up Meera\" / \"Hello Meera\"")
                    .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                    .setOngoing(true)
                    .build()
            } else Notification()
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(102, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            } else {
                startForeground(102, notif)
            }
        } catch (e: Exception) {
            MeeraDebugLog.log("WAKE", "startForeground failed: ${e.javaClass.simpleName}")
        }
        MeeraWake.service = this
        if (!MeeraWake.pausedForVoiceSession) {
            startListening()
        }
        return START_STICKY
    }

    private fun acquirePartialWakeLock() {
        try {
            val wl = wakeLock
            if (wl != null && wl.isHeld) return
            val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "meera:wake_mic_lock").apply {
                setReferenceCounted(false)
                acquire()
            }
        } catch (_: Throwable) {}
    }

    private fun releasePartialWakeLock() {
        try {
            wakeLock?.let { if (it.isHeld) it.release() }
        } catch (_: Throwable) {}
    }

    @Synchronized
    fun startListening() {
        if (running || !MeeraWake.enabled || MeeraWake.syncFromPrefs(this)) return
        try { thread?.join(600) } catch (_: Exception) {}
        running = true
        acquirePartialWakeLock()
        thread = Thread({ loop() }, "meera-wake").also { it.isDaemon = true; it.start() }
    }

    fun pauseListening() {
        running = false
        val t = thread
        if (t != null && t != Thread.currentThread()) try { t.join(800) } catch (_: Exception) {}
        releasePartialWakeLock()
    }

    fun resumeListening() {
        if (!MeeraWake.enabled || MeeraWake.syncFromPrefs(this) || MeeraWake.pausedForVoiceSession) return
        main.postDelayed({
            if (MeeraWake.service === this && MeeraWake.enabled && !MeeraWake.pausedForVoiceSession) {
                startListening()
            }
        }, 450)
    }

    /** Crisp 140ms ascending dual-tone chime (880Hz -> 1320Hz) so user hears wake confirmation even from 2-3m away */
    private fun playWakeChime() {
        Thread({
            var track: AudioTrack? = null
            try {
                val sr = 24000
                val totalSamples = (sr * 0.14).toInt()
                val half = totalSamples / 2
                val pcm = ShortArray(totalSamples)
                for (i in 0 until totalSamples) {
                    val freq = if (i < half) 880.0 else 1320.0
                    val localPos = if (i < half) i.toDouble() / half else (i - half).toDouble() / (totalSamples - half)
                    val env = sin(PI * localPos).coerceIn(0.0, 1.0)
                    val sample = sin(2.0 * PI * freq * i / sr) * env * 14000.0
                    pcm[i] = sample.toInt().coerceIn(-32767, 32767).toShort()
                }
                val minBytes = AudioTrack.getMinBufferSize(sr, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
                track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setSampleRate(sr)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .build()
                    )
                    .setBufferSizeInBytes(maxOf(minBytes, pcm.size * 2))
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .build()
                track.write(pcm, 0, pcm.size)
                track.play()
                try { Thread.sleep(180L) } catch (_: Exception) {}
            } catch (_: Throwable) {
            } finally {
                try { track?.stop() } catch (_: Throwable) {}
                try { track?.release() } catch (_: Throwable) {}
            }
        }, "meera-wake-chime").start()
    }

    /** Clean non-clipping AGC: instant release when close to mic (0.75), smooth boost up to 6.0x for 2-3m far-field */
    private fun applyCleanAgc(
        src: ShortArray,
        rms: Float,
        currentGain: Float,
        outShort: ShortArray,
        outFloat: FloatArray
    ): Float {
        val targetGain = if (rms >= 0.0020f) {
            (0.065f / rms).coerceIn(1.0f, 6.0f)
        } else {
            1.0f
        }
        val alpha = if (targetGain < currentGain) 0.75f else 0.22f
        val gain = (currentGain * (1f - alpha) + targetGain * alpha).coerceIn(1.0f, 6.0f)
        for (i in src.indices) {
            var x = src[i] * gain
            if (x > 27000f) x = 27000f + (x - 27000f) * 0.25f
            else if (x < -27000f) x = -27000f + (x + 27000f) * 0.25f
            val clamped = x.toInt().coerceIn(-32767, 32767)
            outShort[i] = clamped.toShort()
            outFloat[i] = clamped / 32768.0f
        }
        return gain
    }

    private fun zeroCrossingRate(buf: ShortArray): Float {
        if (buf.size < 2) return 0f
        var crossings = 0
        var prev = buf[0].toInt()
        for (i in 1 until buf.size) {
            val cur = buf[i].toInt()
            if ((prev >= 0 && cur < 0) || (prev < 0 && cur >= 0)) crossings++
            prev = cur
        }
        return crossings.toFloat() / buf.size.toFloat()
    }

    private fun ensureAsrLoaded(): SherpaAsrWakeEngine? {
        if (asrEngine != null) return asrEngine
        if (asrInitAttempted) return null
        asrInitAttempted = true

        val sp = applicationContext.getSharedPreferences(GUARD_PREF, Context.MODE_PRIVATE)
        val ver = appVersionCode()
        val blockedVer = sp.getLong(KEY_SHERPA_BLOCKED_VER, -1L)
        val pendingVer = sp.getLong(KEY_SHERPA_PENDING_VER, -1L)
        if (blockedVer == ver || pendingVer == ver) {
            if (blockedVer != ver) {
                sp.edit().putLong(KEY_SHERPA_BLOCKED_VER, ver).putLong(KEY_SHERPA_PENDING_VER, -1L).commit()
            }
            MeeraDebugLog.log("WAKE", "Native crash-loop guard tripped for build v$ver -> safely using openWakeWord fallback")
            return null
        }

        sp.edit().putLong(KEY_SHERPA_PENDING_VER, ver).commit()
        return try {
            val eng = SherpaAsrWakeEngine(applicationContext)
            asrEngine = eng
            MeeraWake.engineNameFlow.value = "Sherpa-ONNX Streaming ASR (20M)"
            MeeraDebugLog.log("WAKE", "Loaded Sherpa-ONNX Streaming ASR 20M (Hey/Wake up/Hello/OK Meera)")
            eng
        } catch (t: Throwable) {
            sp.edit().putLong(KEY_SHERPA_PENDING_VER, -1L).commit()
            MeeraDebugLog.log("WAKE", "Sherpa ASR unavailable (${t.javaClass.simpleName}: ${t.message}) -> openWakeWord fallback")
            null
        }
    }

    private fun markAsrHealthy() {
        try {
            val sp = applicationContext.getSharedPreferences(GUARD_PREF, Context.MODE_PRIVATE)
            if (sp.getLong(KEY_SHERPA_PENDING_VER, -1L) != -1L) {
                sp.edit().putLong(KEY_SHERPA_PENDING_VER, -1L).commit()
            }
        } catch (_: Throwable) {}
    }

    private fun loop() {
        var rec: AudioRecord? = null
        try {
            val asr = ensureAsrLoaded()
            val fallback = if (asr == null) {
                (fallbackEngine ?: WakeEngine(applicationContext).also { fallbackEngine = it }).also {
                    it.reset()
                    MeeraWake.engineNameFlow.value = "openWakeWord (Hey Meera)"
                }
            } else {
                asr.reset()
                null
            }

            val min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            @Suppress("MissingPermission")
            rec = AudioRecord(
                MediaRecorder.AudioSource.MIC, RATE,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
                maxOf(min, WakeEngine.CHUNK * 2 * 8)
            )
            if (rec.state != AudioRecord.STATE_INITIALIZED) {
                MeeraDebugLog.log("WAKE", "mic init failed")
                running = false
                return
            }

            rec.startRecording()
            val modeName = if (asr != null) "SHERPA_ASR_20M_v5" else "OPENWAKEWORD"
            MeeraDebugLog.log("WAKE", "listening [$modeName] MIC+CleanAGC+FuzzyMatch+SilenceSkip")

            val rawBuf = ShortArray(WakeEngine.CHUNK)
            val agcShort = ShortArray(WakeEngine.CHUNK)
            val agcFloat = FloatArray(WakeEngine.CHUNK)

            val rmsWin = FloatArray(15)
            var rmsPtr = 0
            val preRoll = Array(3) { FloatArray(WakeEngine.CHUNK) }
            var preRollCount = 0
            var preRollIdx = 0
            var silentChunks = 0
            var asrSleeping = false
            var lastPartialText = ""
            var lastLoggedHeard = ""

            val speechWin = BooleanArray(10)
            var speechPtr = 0
            val scoreWin = FloatArray(3)
            var scorePtr = 0
            var agcGain = 1.5f
            var noiseFloor = 0.005f
            var lastWake = 0L
            var peak = 0f
            var intervalPeakRms = 0f
            var frames = 0
            var asrVerifiedFrames = 0

            while (running) {
                var got = 0
                while (got < WakeEngine.CHUNK && running) {
                    val n = rec.read(rawBuf, got, WakeEngine.CHUNK - got)
                    if (n <= 0) break
                    got += n
                }
                if (got < WakeEngine.CHUNK) break
                if (MicMute.muted) {
                    speechWin.fill(false)
                    scoreWin.fill(0f)
                    rmsWin.fill(0f)
                    MeeraWake.liveRmsFlow.value = 0f
                    continue
                }

                frames++
                val rawRms = rmsOf(rawBuf)
                if (rawRms > intervalPeakRms) intervalPeakRms = rawRms
                rmsWin[rmsPtr] = rawRms
                rmsPtr = (rmsPtr + 1) % rmsWin.size
                var recentPeakRms = 0f
                for (v in rmsWin) if (v > recentPeakRms) recentPeakRms = v

                MeeraWake.liveRmsFlow.value = (rawRms * 12f).coerceIn(0f, 1f)
                agcGain = applyCleanAgc(rawBuf, rawRms, agcGain, agcShort, agcFloat)

                if (frames < 6) continue

                val now = System.currentTimeMillis()
                if (asr != null) {
                    if (frames % 150 == 0) {
                        val stTag = if (asrSleeping) "idle" else "active"
                        MeeraDebugLog.log("WAKE", "[ASR_20M/$stTag] 12sPeakRms=${"%.4f".format(intervalPeakRms)} gain=${"%.1f".format(agcGain)}x")
                        intervalPeakRms = 0f
                    }

                    val isAudible = rawRms >= 0.0014f
                    if (isAudible) {
                        silentChunks = 0
                    } else {
                        silentChunks++
                    }

                    // Silence-Skip Battery Saver: after 1.6s of silence, flush any pending word, check wake, then sleep NN
                    if (!isAudible && silentChunks > 20 && asrVerifiedFrames >= 10) {
                        if (!asrSleeping) {
                            val flushed = asr.flushAndReset()
                            val finalText = if (flushed.isNotBlank()) flushed else lastPartialText
                            lastPartialText = ""
                            if (finalText.isNotBlank()) {
                                MeeraWake.lastHeardTextFlow.value = finalText
                                if (finalText != lastLoggedHeard) {
                                    lastLoggedHeard = finalText
                                    MeeraDebugLog.log("WAKE_HEARD", "'$finalText' (peak1.2s=${"%.4f".format(recentPeakRms)})")
                                }
                                val matched = WakePhraseMatcher.match(finalText)
                                if (matched != null && recentPeakRms >= 0.0020f && now - lastWake > MeeraWake.COOLDOWN_MS) {
                                    lastWake = now
                                    running = false
                                    MeeraWake.lastDetectedPhraseFlow.value = matched
                                    MeeraDebugLog.log("WAKE", "DETECTED [ASR_20M] phrase='$matched' from='$finalText' -> waking Meera!")
                                    playWakeChime()
                                    main.post { launchApp(matched) }
                                    break
                                }
                            }
                            asrSleeping = true
                        }
                        System.arraycopy(agcFloat, 0, preRoll[preRollIdx], 0, WakeEngine.CHUNK)
                        preRollIdx = (preRollIdx + 1) % preRoll.size
                        if (preRollCount < preRoll.size) preRollCount++
                        continue
                    }

                    var curText = ""
                    var isEnd = false
                    if (asrSleeping) {
                        asrSleeping = false
                        val startIdx = (preRollIdx - preRollCount + preRoll.size) % preRoll.size
                        for (k in 0 until preRollCount) {
                            val pr = preRoll[(startIdx + k) % preRoll.size]
                            val (tPr, endPr) = asr.process(pr)
                            if (tPr.isNotBlank()) curText = tPr
                            if (endPr) isEnd = true
                        }
                        preRollCount = 0
                    }
                    val (tCur, endCur) = asr.process(agcFloat)
                    if (tCur.isNotBlank()) curText = tCur
                    if (endCur) isEnd = true

                    if (asrVerifiedFrames < 10) {
                        asrVerifiedFrames++
                        if (asrVerifiedFrames == 10) markAsrHealthy()
                    }

                    if (curText.isNotBlank()) {
                        lastPartialText = curText
                        MeeraWake.lastHeardTextFlow.value = curText
                        val matched = WakePhraseMatcher.match(curText)
                        if (matched != null && recentPeakRms >= 0.0020f && now - lastWake > MeeraWake.COOLDOWN_MS) {
                            lastWake = now
                            running = false
                            asr.reset()
                            lastPartialText = ""
                            MeeraWake.lastDetectedPhraseFlow.value = matched
                            MeeraDebugLog.log("WAKE_HEARD", "'$curText' -> MATCH '$matched'")
                            MeeraDebugLog.log("WAKE", "DETECTED [ASR_20M] phrase='$matched' from='$curText' peak1.2s=${"%.4f".format(recentPeakRms)}")
                            playWakeChime()
                            main.post { launchApp(matched) }
                            break
                        }
                    }

                    if (isEnd) {
                        if (lastPartialText.isNotBlank() && lastPartialText != lastLoggedHeard) {
                            lastLoggedHeard = lastPartialText
                            MeeraDebugLog.log("WAKE_HEARD", "'$lastPartialText' (peak1.2s=${"%.4f".format(recentPeakRms)})")
                        }
                        lastPartialText = ""
                    }
                } else if (fallback != null) {
                    val zcr = zeroCrossingRate(rawBuf)
                    if (rawRms < 0.015f) {
                        noiseFloor = (noiseFloor * 0.96f + rawRms * 0.04f).coerceIn(0.002f, 0.016f)
                    }
                    val speechThreshold = maxOf(MeeraWake.MIN_SPEECH_RMS, noiseFloor * MeeraWake.MIN_SNR_RATIO)
                    val isHumanSpeech = rawRms >= speechThreshold && zcr in 0.012f..0.45f
                    speechWin[speechPtr] = isHumanSpeech
                    speechPtr = (speechPtr + 1) % speechWin.size
                    val speechFrames = speechWin.count { it }

                    val s = fallback.process(agcShort)
                    scoreWin[scorePtr] = s
                    scorePtr = (scorePtr + 1) % scoreWin.size

                    if (s > peak) peak = s
                    if (frames % 125 == 0) {
                        MeeraDebugLog.log("WAKE", "[OWW] peak=${"%.2f".format(peak)} 10sRms=${"%.4f".format(intervalPeakRms)} floor=${"%.4f".format(noiseFloor)}")
                        peak = 0f
                        intervalPeakRms = 0f
                    }
                    if (s >= 0.25f) {
                        MeeraDebugLog.log("WAKE", "[OWW] cand s=${"%.2f".format(s)} peak1.2s=${"%.4f".format(recentPeakRms)} sp=$speechFrames")
                    }
                    val recentHits = scoreWin.count { it >= MeeraWake.THRESHOLD }
                    val strongSinglePeak = s >= MeeraWake.FAST_SPEECH_PEAK && speechFrames >= 1
                    val confirmedMultiHit = recentHits >= MeeraWake.HITS_NEEDED && speechFrames >= 1
                    if ((confirmedMultiHit || strongSinglePeak) && now - lastWake > MeeraWake.COOLDOWN_MS) {
                        lastWake = now
                        running = false
                        MeeraWake.lastDetectedPhraseFlow.value = "Hey Meera"
                        MeeraDebugLog.log("WAKE", "DETECTED [OWW] s=${"%.2f".format(s)} hits=$recentHits peak1.2s=${"%.4f".format(recentPeakRms)}")
                        playWakeChime()
                        main.post { launchApp("Hey Meera") }
                        break
                    }
                }
            }
        } catch (t: Throwable) {
            MeeraDebugLog.log("WAKE", "loop error: ${t.javaClass.simpleName} ${t.message}")
            running = false
        } finally {
            try { rec?.stop() } catch (_: Throwable) {}
            try { rec?.release() } catch (_: Throwable) {}
            releasePartialWakeLock()
        }
    }

    @Suppress("DEPRECATION")
    private fun wakeScreenBriefly() {
        try {
            val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
            if (!pm.isInteractive) {
                val screenWl = pm.newWakeLock(
                    PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP or PowerManager.ON_AFTER_RELEASE,
                    "meera:wake_screen_on"
                )
                screenWl.acquire(4000L)
            }
        } catch (_: Throwable) {}
    }

    private fun launchApp(phrase: String) {
        wakeScreenBriefly()
        val wakeIntent = Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
            .putExtra(MeeraWake.EXTRA_WAKE, true)
            .putExtra(MeeraWake.EXTRA_WAKE_PHRASE, phrase)

        try {
            val pi = PendingIntent.getActivity(
                this,
                WAKE_POP_NOTIF_ID,
                wakeIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            if (Build.VERSION.SDK_INT >= 26) {
                val popNotif = Notification.Builder(this, WAKE_POP_CH_ID)
                    .setContentTitle("✨ $phrase")
                    .setContentText("Meera AI जाग गई है...")
                    .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                    .setCategory(Notification.CATEGORY_CALL)
                    .setFullScreenIntent(pi, true)
                    .setAutoCancel(true)
                    .build()
                val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                nm.notify(WAKE_POP_NOTIF_ID, popNotif)
                main.postDelayed({ try { nm.cancel(WAKE_POP_NOTIF_ID) } catch (_: Throwable) {} }, 2500L)
            }
        } catch (_: Throwable) {}

        try {
            startActivity(wakeIntent)
        } catch (e: Exception) {
            MeeraDebugLog.log("WAKE", "direct startActivity blocked (${e.javaClass.simpleName}); FullScreenIntent used")
        }

        main.postDelayed({
            if (MeeraWake.service === this && MeeraWake.enabled && !MeeraWake.pausedForVoiceSession && !running) {
                MeeraDebugLog.log("WAKE", "Watchdog: Voice session did not start -> resuming wake listener")
                startListening()
            }
        }, 3500L)
    }

    override fun onDestroy() {
        running = false
        if (MeeraWake.service === this) MeeraWake.service = null
        try { thread?.join(500) } catch (_: Exception) {}
        releasePartialWakeLock()
        try { asrEngine?.close() } catch (_: Throwable) {}
        asrEngine = null
        try { fallbackEngine?.close() } catch (_: Throwable) {}
        fallbackEngine = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
