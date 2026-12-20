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
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.KeywordSpotter
import com.k2fsa.sherpa.onnx.KeywordSpotterConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineStream
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import kotlinx.coroutines.flow.MutableStateFlow
import java.nio.FloatBuffer
import kotlin.math.PI
import kotlin.math.sin

/**
 * Meera Always-On Multi-Phrase Wake Word Engine (Phase 1 + Phase 2 + Native Crash-Loop Guard):
 *  - Primary : Sherpa-ONNX Neural KWS (Zipformer-GigaSpeech Standard: INT8 encoder/joiner + FP32 decoder)
 *              -> "Hey Meera", "Wake up Meera", "Hello Meera", "Okay Meera", "OK Meera", "Hi Meera".
 *  - Fallback: openWakeWord (`app/src/main/assets/wakeword/meera.onnx`) if Sherpa assets fail or native crash guard trips.
 *  - Anti-Crash-Loop Guard: Synchronous SharedPreferences checkpoint around native Sherpa init + first decode
 *    so a native JNI crash can NEVER lock the user out of the app!
 */
object MeeraWake {
    const val EXTRA_WAKE = "meera_wake"
    const val EXTRA_WAKE_PHRASE = "meera_wake_phrase"

    const val THRESHOLD = 0.42f
    const val FAST_SPEECH_PEAK = 0.68f
    const val HITS_NEEDED = 2
    const val COOLDOWN_MS = 3200L

    const val MIN_SPEECH_RMS = 0.0055f
    const val MIN_SNR_RATIO = 1.8f

    @Volatile var service: MeeraWakeService? = null
    @Volatile var enabled = true
    @Volatile var pausedForVoiceSession = false

    val deepSleepFlow = MutableStateFlow(false)
    val liveRmsFlow = MutableStateFlow(0f)
    val lastDetectedPhraseFlow = MutableStateFlow("")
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
 * Primary Multi-Phrase Neural KWS Engine powered by Sherpa-ONNX (Zipformer-GigaSpeech Standard).
 * Assets: app/src/main/assets/sherpa_kws/{encoder.onnx,decoder.onnx,joiner.onnx,tokens.txt,keywords.txt}
 */
class SherpaKwsEngine(ctx: Context) {
    private val spotter: KeywordSpotter
    private var stream: OnlineStream

    init {
        val dir = "sherpa_kws"
        val cfg = KeywordSpotterConfig(
            featConfig = FeatureConfig(sampleRate = 16000, featureDim = 80),
            modelConfig = OnlineModelConfig(
                transducer = OnlineTransducerModelConfig(
                    encoder = "$dir/encoder.onnx",
                    decoder = "$dir/decoder.onnx",
                    joiner = "$dir/joiner.onnx",
                ),
                tokens = "$dir/tokens.txt",
                numThreads = 2,
                modelType = "zipformer2",
            ),
            maxActivePaths = 4,
            keywordsFile = "$dir/keywords.txt",
            keywordsScore = 1.6f,
            keywordsThreshold = 0.24f,
            numTrailingBlanks = 2,
        )
        spotter = KeywordSpotter(assetManager = ctx.assets, config = cfg)
        stream = spotter.createStream()
        // Immediate warmup check on 1 chunk inside constructor so crash-loop guard covers first native decode too!
        val warmup = FloatArray(1280) { 0f }
        stream.acceptWaveform(warmup, 16000)
        while (spotter.isReady(stream)) {
            spotter.decode(stream)
        }
        spotter.reset(stream)
    }

    fun reset() {
        try {
            spotter.reset(stream)
        } catch (_: Throwable) {}
    }

    /** Feeds normalized float samples (-1..1 @16kHz); returns detected wake phrase (e.g. "Hey Meera", "Wake up Meera") or "" */
    fun process(samples: FloatArray): String {
        stream.acceptWaveform(samples, 16000)
        while (spotter.isReady(stream)) {
            spotter.decode(stream)
        }
        val rawKw = spotter.getResult(stream).keyword.trim()
        if (rawKw.isNotEmpty()) {
            spotter.reset(stream)
            return rawKw.replace("_", " ").trim()
        }
        return ""
    }

    fun close() {
        try { stream.javaClass.getMethod("release").invoke(stream) } catch (_: Throwable) {}
        try { spotter.release() } catch (_: Throwable) {}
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
        private const val KEY_SHERPA_PENDING_VER = "sherpa_pending_ver"
        private const val KEY_SHERPA_BLOCKED_VER = "sherpa_blocked_ver"
    }

    private var sherpaEngine: SherpaKwsEngine? = null
    private var sherpaInitAttempted = false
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

    /** Applies smooth Far-Field Software AGC (boosts quiet 2-3m speech up to 7.5x without amplifying silence/hiss) */
    private fun applyFarFieldAgc(
        src: ShortArray,
        rms: Float,
        currentGain: Float,
        outShort: ShortArray,
        outFloat: FloatArray
    ): Float {
        val targetGain = if (rms >= 0.0032f) {
            (0.11f / rms).coerceIn(1.0f, 7.5f)
        } else {
            1.4f
        }
        val alpha = if (targetGain > currentGain) 0.25f else 0.40f
        val gain = (currentGain * (1f - alpha) + targetGain * alpha).coerceIn(1.0f, 7.5f)
        for (i in src.indices) {
            var x = src[i] * gain
            if (x > 26000f) x = 26000f + (x - 26000f) * 0.30f
            else if (x < -26000f) x = -26000f + (x + 26000f) * 0.30f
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

    private fun ensureSherpaLoaded(): SherpaKwsEngine? {
        if (sherpaEngine != null) return sherpaEngine
        if (sherpaInitAttempted) return null
        sherpaInitAttempted = true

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

        // Synchronous checkpoint before touching native JNI so any SIGSEGV/SIGABRT is caught on next boot!
        sp.edit().putLong(KEY_SHERPA_PENDING_VER, ver).commit()
        return try {
            val eng = SherpaKwsEngine(applicationContext)
            sherpaEngine = eng
            MeeraWake.engineNameFlow.value = "Sherpa-ONNX Multi-Phrase KWS"
            MeeraDebugLog.log("WAKE", "Loaded Sherpa-ONNX Neural KWS (Hey/Wake up/Hello/OK Meera)")
            eng
        } catch (t: Throwable) {
            sp.edit().putLong(KEY_SHERPA_PENDING_VER, -1L).commit()
            MeeraDebugLog.log("WAKE", "Sherpa KWS unavailable (${t.javaClass.simpleName}: ${t.message}) -> openWakeWord fallback")
            null
        }
    }

    private fun markSherpaHealthy() {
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
            val sherpa = ensureSherpaLoaded()
            val fallback = if (sherpa == null) {
                (fallbackEngine ?: WakeEngine(applicationContext).also { fallbackEngine = it }).also {
                    it.reset()
                    MeeraWake.engineNameFlow.value = "openWakeWord (Hey Meera)"
                }
            } else {
                sherpa.reset()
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
            val modeName = if (sherpa != null) "SHERPA_KWS" else "OPENWAKEWORD"
            MeeraDebugLog.log("WAKE", "listening [$modeName] MIC+FarFieldAGC")

            val rawBuf = ShortArray(WakeEngine.CHUNK)
            val agcShort = ShortArray(WakeEngine.CHUNK)
            val agcFloat = FloatArray(WakeEngine.CHUNK)
            val speechWin = BooleanArray(10)
            var speechPtr = 0
            val scoreWin = FloatArray(3)
            var scorePtr = 0
            var agcGain = 2.0f
            var noiseFloor = 0.005f
            var lastWake = 0L
            var peak = 0f
            var frames = 0
            var sherpaVerifiedFrames = 0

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
                    MeeraWake.liveRmsFlow.value = 0f
                    continue
                }

                frames++
                val rawRms = rmsOf(rawBuf)
                MeeraWake.liveRmsFlow.value = (rawRms * 12f).coerceIn(0f, 1f)
                agcGain = applyFarFieldAgc(rawBuf, rawRms, agcGain, agcShort, agcFloat)

                if (frames < 6) continue

                val now = System.currentTimeMillis()
                if (sherpa != null) {
                    val detectedPhrase = sherpa.process(agcFloat)
                    if (sherpaVerifiedFrames < 10) {
                        sherpaVerifiedFrames++
                        if (sherpaVerifiedFrames == 10) markSherpaHealthy()
                    }
                    if (frames % 150 == 0) {
                        MeeraDebugLog.log("WAKE", "[SHERPA] alive rms=${"%.4f".format(rawRms)} gain=${"%.1f".format(agcGain)}x")
                    }
                    if (detectedPhrase.isNotEmpty() && rawRms >= 0.0028f && now - lastWake > MeeraWake.COOLDOWN_MS) {
                        lastWake = now
                        running = false
                        MeeraWake.lastDetectedPhraseFlow.value = detectedPhrase
                        MeeraDebugLog.log(
                            "WAKE",
                            "DETECTED [SHERPA] phrase='$detectedPhrase' rawRms=${"%.4f".format(rawRms)} gain=${"%.1f".format(agcGain)}x"
                        )
                        playWakeChime()
                        main.post { launchApp(detectedPhrase) }
                        break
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
                        MeeraDebugLog.log("WAKE", "[OWW] peak=${"%.2f".format(peak)} floor=${"%.4f".format(noiseFloor)} gain=${"%.1f".format(agcGain)}x")
                        peak = 0f
                    }
                    if (s >= 0.25f) {
                        MeeraDebugLog.log("WAKE", "[OWW] cand s=${"%.2f".format(s)} rms=${"%.4f".format(rawRms)} sp=$speechFrames")
                    }
                    val recentHits = scoreWin.count { it >= MeeraWake.THRESHOLD }
                    val strongSinglePeak = s >= MeeraWake.FAST_SPEECH_PEAK && speechFrames >= 1
                    val confirmedMultiHit = recentHits >= MeeraWake.HITS_NEEDED && speechFrames >= 1
                    if ((confirmedMultiHit || strongSinglePeak) && now - lastWake > MeeraWake.COOLDOWN_MS) {
                        lastWake = now
                        running = false
                        MeeraWake.lastDetectedPhraseFlow.value = "Hey Meera"
                        MeeraDebugLog.log("WAKE", "DETECTED [OWW] s=${"%.2f".format(s)} hits=$recentHits rms=${"%.4f".format(rawRms)}")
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
        try { sherpaEngine?.close() } catch (_: Throwable) {}
        sherpaEngine = null
        try { fallbackEngine?.close() } catch (_: Throwable) {}
        fallbackEngine = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
