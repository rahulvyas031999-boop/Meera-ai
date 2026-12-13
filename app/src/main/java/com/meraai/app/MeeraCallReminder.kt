package com.meraai.app

import android.app.AlarmManager
import android.app.KeyguardManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.Ringtone
import android.media.RingtoneManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.speech.tts.TextToSpeech
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.CallEnd
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Snooze
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

object MeeraCallReminder {
    const val CHANNEL_ID = "meera_call_reminder_v1"
    const val EXTRA_TASK_ID = "meera_call_task_id"
    const val EXTRA_TASK_TITLE = "meera_call_task_title"
    const val EXTRA_TIME_HINT = "meera_call_time_hint"
    private const val ACTION_CALL_ALARM = "com.meraai.app.ACTION_MEERA_CALL_REMINDER"

    fun ensureChannel(ctx: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                val ch = NotificationChannel(
                    CHANNEL_ID,
                    "Meera Call Reminders",
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    description = "Incoming call style reminders for your tasks"
                    lockscreenVisibility = android.app.Notification.VISIBILITY_PUBLIC
                    setBypassDnd(true)
                    enableVibration(true)
                }
                nm.createNotificationChannel(ch)
            }
        }
    }

    /**
     * Parses natural English/Hindi/Hinglish time hints into epoch millis:
     * - Relative: "10 seconds", "in 2 minutes", "5 min baad", "1 ghante baad"
     * - Clock: "6 PM", "6:30 pm", "18:45", "शाम 6 बजे", "सुबह 7:30 बजे", "shaam 6 baje", "raat 9 baje"
     */
    fun parseTimeMillis(rawHint: String, nowMs: Long = System.currentTimeMillis()): Long? {
        val raw = rawHint.trim()
        if (raw.isBlank()) return null
        val low = raw.lowercase(Locale.ROOT)
            .replace("०", "0").replace("१", "1").replace("२", "2").replace("३", "3").replace("४", "4")
            .replace("५", "5").replace("६", "6").replace("७", "7").replace("८", "8").replace("९", "9")

        // 1. Relative seconds
        Regex("(\\d+)\\s*(?:sec|secs|second|seconds|सेकंड|सेकेंड)").find(low)?.let { m ->
            val secs = m.groupValues[1].toLongOrNull() ?: return null
            if (secs in 5L..86400L) return nowMs + secs * 1000L
        }

        // 2. Relative minutes
        Regex("(\\d+)\\s*(?:min|mins|minute|minutes|मिनट)").find(low)?.let { m ->
            val mins = m.groupValues[1].toLongOrNull() ?: return null
            if (mins in 1L..1440L) return nowMs + mins * 60_000L
        }

        // 3. Relative hours
        Regex("(\\d+)\\s*(?:hr|hrs|hour|hours|घंटे|घंटा|ghante|ghanta)").find(low)?.let { m ->
            val hrs = m.groupValues[1].toLongOrNull() ?: return null
            if (hrs in 1L..48L) return nowMs + hrs * 3_600_000L
        }

        // 4. Clock time: HH:MM or HH with optional am/pm or Hindi/Hinglish period
        val m = Regex("(\\d{1,2})(?::(\\d{2}))?\\s*(am|pm|a\\.m\\.|p\\.m\\.|बजे|baje)?").find(low) ?: return null
        var hour = m.groupValues[1].toIntOrNull() ?: return null
        val minute = m.groupValues[2].toIntOrNull() ?: 0
        val mer = m.groupValues[3]
        if (hour !in 0..23 || minute !in 0..59) return null

        val isPmHint = mer.startsWith("p") ||
            low.contains("pm") || low.contains("शाम") || low.contains("रात") ||
            low.contains("दोपहर") || low.contains("shaam") || low.contains("sham") ||
            low.contains("raat") || low.contains("dopahar") || low.contains("evening") || low.contains("night")
        val isAmHint = mer.startsWith("a") ||
            low.contains("am") || low.contains("सुबह") || low.contains("subah") || low.contains("morning")

        if (isPmHint && hour in 1..11) hour += 12
        else if (isAmHint && hour == 12) hour = 0

        val cal = Calendar.getInstance().apply {
            timeInMillis = nowMs
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, minute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val tomorrowHint = low.contains("कल") || low.contains("kal") || low.contains("tomorrow")
        if (tomorrowHint || cal.timeInMillis <= nowMs + 10_000L) {
            cal.add(Calendar.DAY_OF_YEAR, 1)
        }
        return cal.timeInMillis
    }

    fun formatTime(triggerAtMs: Long): String {
        return SimpleDateFormat("hh:mm a, dd MMM", Locale.getDefault()).format(Date(triggerAtMs))
    }

    private fun buildAlarmPendingIntent(ctx: Context, taskId: String, title: String, timeHint: String): PendingIntent {
        val intent = Intent(ctx.applicationContext, MeeraCallAlarmReceiver::class.java).apply {
            action = ACTION_CALL_ALARM
            putExtra(EXTRA_TASK_ID, taskId)
            putExtra(EXTRA_TASK_TITLE, title)
            putExtra(EXTRA_TIME_HINT, timeHint)
        }
        val reqCode = (taskId.hashCode() and 0x7FFFFFFF)
        return PendingIntent.getBroadcast(
            ctx.applicationContext,
            reqCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    fun scheduleCallReminder(ctx: Context, taskId: String, title: String, triggerAtMs: Long, timeHint: String = ""): Boolean {
        return try {
            ensureChannel(ctx)
            val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val pi = buildAlarmPendingIntent(ctx, taskId, title, timeHint.ifBlank { formatTime(triggerAtMs) })
            val showIntent = Intent(ctx.applicationContext, MeeraIncomingCallActivity::class.java).apply {
                putExtra(EXTRA_TASK_ID, taskId)
                putExtra(EXTRA_TASK_TITLE, title)
                putExtra(EXTRA_TIME_HINT, timeHint.ifBlank { formatTime(triggerAtMs) })
            }
            val showPi = PendingIntent.getActivity(
                ctx.applicationContext,
                (taskId.hashCode() and 0x7FFFFFFF) + 17,
                showIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            try {
                val info = AlarmManager.AlarmClockInfo(triggerAtMs, showPi)
                am.setAlarmClock(info, pi)
            } catch (_: SecurityException) {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMs, pi)
            }
            MeeraDebugLog.log("CALL_REM", "Scheduled call reminder '$title' at ${formatTime(triggerAtMs)}")
            true
        } catch (e: Exception) {
            MeeraDebugLog.log("CALL_REM", "Schedule error: ${e.message}")
            false
        }
    }

    fun cancelCallReminder(ctx: Context, taskId: String) {
        try {
            val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val pi = buildAlarmPendingIntent(ctx, taskId, "", "")
            am.cancel(pi)
        } catch (_: Exception) {}
    }

    fun triggerIncomingCallUi(ctx: Context, taskId: String, title: String, timeHint: String) {
        ensureChannel(ctx)
        val app = ctx.applicationContext
        val fullIntent = Intent(app, MeeraIncomingCallActivity::class.java).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP
            )
            putExtra(EXTRA_TASK_ID, taskId)
            putExtra(EXTRA_TASK_TITLE, title)
            putExtra(EXTRA_TIME_HINT, timeHint)
        }
        val fullPi = PendingIntent.getActivity(
            app,
            (taskId.hashCode() and 0x7FFFFFFF) + 31,
            fullIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notif = NotificationCompat.Builder(app, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.sym_action_call)
            .setContentTitle("📞 Meera Calling...")
            .setContentText("रिमाइंडर: $title")
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setAutoCancel(true)
            .setFullScreenIntent(fullPi, true)
            .setContentIntent(fullPi)
            .build()

        try {
            val nm = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(notifIdFor(taskId), notif)
        } catch (_: Exception) {}

        try {
            app.startActivity(fullIntent)
        } catch (_: Exception) {}
    }

    fun clearCallNotification(ctx: Context, taskId: String) {
        try {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.cancel(notifIdFor(taskId))
        } catch (_: Exception) {}
    }

    private fun notifIdFor(taskId: String): Int = 44000 + ((taskId.hashCode() and 0x7FFF) % 5000)
}

class MeeraCallAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val taskId = intent.getStringExtra(MeeraCallReminder.EXTRA_TASK_ID) ?: "rem_${System.currentTimeMillis()}"
        val title = intent.getStringExtra(MeeraCallReminder.EXTRA_TASK_TITLE)?.trim().orEmpty().ifBlank { "आपका तय किया हुआ टास्क" }
        val timeHint = intent.getStringExtra(MeeraCallReminder.EXTRA_TIME_HINT)?.trim().orEmpty()
        MeeraDebugLog.log("CALL_REM", "Alarm fired for '$title'")

        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val wl = try {
            pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "meera:call_reminder_wl")?.apply { acquire(10_000L) }
        } catch (_: Exception) { null }
        try {
            MeeraCallReminder.triggerIncomingCallUi(context, taskId, title, timeHint)
        } finally {
            try { if (wl?.isHeld == true) wl.release() } catch (_: Exception) {}
        }
    }
}

class MeeraIncomingCallActivity : ComponentActivity() {
    private var ringtone: Ringtone? = null
    private var vibrator: Vibrator? = null
    private var player: PcmPlayer? = null
    private var androidTts: TextToSpeech? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val autoTimeoutHandler = Handler(Looper.getMainLooper())
    private val http = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()

    private var taskId by mutableStateOf("")
    private var taskTitle by mutableStateOf("टास्क रिमाइंडर")
    private var timeHint by mutableStateOf("")
    private var callAccepted by mutableStateOf(false)
    private var statusLine by mutableStateOf("Incoming Reminder Call...")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        wakeAndShowOnLockScreen()
        readExtras(intent)
        Prefs(this).let { p -> p.outputVolumePercent }
        startRingingAndVibration()

        autoTimeoutHandler.postDelayed({
            if (!callAccepted && !isFinishing) {
                stopRingingAndVibration()
                finish()
            }
        }, 45_000L)

        setContent {
            MeraTheme {
                IncomingCallScreen(
                    persona = Prefs(this).persona,
                    title = taskTitle,
                    timeHint = timeHint,
                    accepted = callAccepted,
                    statusLine = statusLine,
                    onAccept = { acceptCallAndSpeak() },
                    onSnooze = { snoozeTenMinutes() },
                    onDecline = { declineAndClose() },
                    onMarkDone = {
                        MeeraDailyTasks.markDoneByQuery(this, taskTitle)
                        MeeraCallReminder.cancelCallReminder(this, taskId)
                        Toast.makeText(this, "✅ टास्क पूरा (Done) मार्क हो गया!", Toast.LENGTH_SHORT).show()
                        declineAndClose()
                    },
                    onTalkLive = {
                        stopRingingAndVibration()
                        MeeraCallReminder.clearCallNotification(this, taskId)
                        val launch = Intent(this, MainActivity::class.java).apply {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                            putExtra(MeeraWake.EXTRA_WAKE, true)
                        }
                        startActivity(launch)
                        finish()
                    }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        readExtras(intent)
    }

    private fun readExtras(i: Intent?) {
        taskId = i?.getStringExtra(MeeraCallReminder.EXTRA_TASK_ID) ?: "rem_${System.currentTimeMillis()}"
        taskTitle = i?.getStringExtra(MeeraCallReminder.EXTRA_TASK_TITLE)?.trim().orEmpty().ifBlank { "आपका टास्क रिमाइंडर" }
        timeHint = i?.getStringExtra(MeeraCallReminder.EXTRA_TIME_HINT)?.trim().orEmpty()
    }

    @Suppress("DEPRECATION")
    private fun wakeAndShowOnLockScreen() {
        try {
            if (Build.VERSION.SDK_INT >= 27) {
                setShowWhenLocked(true)
                setTurnScreenOn(true)
            } else {
                window.addFlags(
                    WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                        WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or
                        WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                )
            }
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            if (Build.VERSION.SDK_INT >= 26) {
                val km = getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
                km?.requestDismissKeyguard(this, null)
            }
        } catch (_: Exception) {}
    }

    @Suppress("DEPRECATION")
    private fun startRingingAndVibration() {
        try {
            val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            val rt = RingtoneManager.getRingtone(this, uri)
            if (Build.VERSION.SDK_INT >= 28) {
                rt.isLooping = true
            }
            rt.audioAttributes = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            rt.play()
            ringtone = rt
        } catch (_: Exception) {}

        try {
            vibrator = if (Build.VERSION.SDK_INT >= 31) {
                (getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
            } else {
                getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
            val pattern = longArrayOf(0L, 600L, 500L, 600L, 800L)
            if (Build.VERSION.SDK_INT >= 26) {
                vibrator?.vibrate(VibrationEffect.createWaveform(pattern, 0))
            } else {
                vibrator?.vibrate(pattern, 0)
            }
        } catch (_: Exception) {}
    }

    private fun stopRingingAndVibration() {
        try { ringtone?.stop() } catch (_: Exception) {}
        ringtone = null
        try { vibrator?.cancel() } catch (_: Exception) {}
    }

    private fun acceptCallAndSpeak() {
        if (callAccepted) return
        callAccepted = true
        stopRingingAndVibration()
        MeeraCallReminder.clearCallNotification(this, taskId)
        statusLine = "कनेक्टेड • मीरा रिमाइंडर बोल रही है..."

        val prefs = Prefs(this)
        val reminderSpeech = "अरे राहुल, मैं ${prefs.persona} बोल रही हूँ! आपका रिमाइंडर टाइम हो गया है — $taskTitle. ध्यान रखिएगा, इसे पूरा कर लीजिए!"

        scope.launch {
            var spokeWithGemini = false
            if (prefs.getTaskApiKey().isNotBlank()) {
                try {
                    val rest = GeminiRest(http) { prefs.getTaskApiKey() }
                    val pcm = rest.tts(reminderSpeech, prefs.voice, prefs.ttsModel, prefs.persona, prefs.girlfriendMode)
                    val p = PcmPlayer()
                    player = p
                    p.enqueue(pcm)
                    spokeWithGemini = true
                } catch (e: Exception) {
                    MeeraDebugLog.log("CALL_REM", "Gemini TTS fallback to Android TTS: ${e.message}")
                }
            }
            if (!spokeWithGemini) {
                Handler(Looper.getMainLooper()).post {
                    androidTts = TextToSpeech(this@MeeraIncomingCallActivity) { st ->
                        if (st == TextToSpeech.SUCCESS) {
                            androidTts?.language = Locale("hi", "IN")
                            androidTts?.speak(reminderSpeech, TextToSpeech.QUEUE_FLUSH, null, "meera_rem_tts")
                        }
                    }
                }
            }
            Handler(Looper.getMainLooper()).post {
                statusLine = "रिमाइंडर सुनाया गया • नीचे एक्शन चुनें"
            }
        }
    }

    private fun snoozeTenMinutes() {
        stopRingingAndVibration()
        MeeraCallReminder.clearCallNotification(this, taskId)
        val nextMs = System.currentTimeMillis() + 10 * 60_000L
        MeeraCallReminder.scheduleCallReminder(this, taskId, taskTitle, nextMs, "10 min snooze")
        Toast.makeText(this, "⏰ 10 मिनट बाद मीरा दोबारा कॉल करेगी!", Toast.LENGTH_LONG).show()
        finish()
    }

    private fun declineAndClose() {
        stopRingingAndVibration()
        MeeraCallReminder.clearCallNotification(this, taskId)
        finish()
    }

    override fun onDestroy() {
        autoTimeoutHandler.removeCallbacksAndMessages(null)
        stopRingingAndVibration()
        try { player?.release() } catch (_: Exception) {}
        try { androidTts?.stop(); androidTts?.shutdown() } catch (_: Exception) {}
        scope.cancel()
        super.onDestroy()
    }
}

@Composable
private fun IncomingCallScreen(
    persona: String,
    title: String,
    timeHint: String,
    accepted: Boolean,
    statusLine: String,
    onAccept: () -> Unit,
    onSnooze: () -> Unit,
    onDecline: () -> Unit,
    onMarkDone: () -> Unit,
    onTalkLive: () -> Unit
) {
    val inf = rememberInfiniteTransition(label = "call_pulse")
    val pulse by inf.animateFloat(
        initialValue = 0.94f,
        targetValue = 1.09f,
        animationSpec = infiniteRepeatable(tween(950, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "pulse_scale"
    )

    Column(
        Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(Color(0xFF070B16), Color(0xFF0F172A), Color(0xFF170F2B))
                )
            )
            .systemBarsPadding()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Spacer(Modifier.height(18.dp))
            Text(
                if (accepted) "🔊 $persona Call Connected" else "📞 $persona Calling...",
                color = if (accepted) Color(0xFF2EE6A8) else Color(0xFF38BDF8),
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold
            )
            Text(statusLine, color = Color(0xFF94A3B8), fontSize = 12.5.sp)
        }

        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(18.dp)) {
            Box(
                Modifier
                    .size(156.dp)
                    .scale(if (accepted) 1.02f else pulse)
                    .clip(CircleShape)
                    .background(
                        Brush.radialGradient(
                            listOf(Color(0xFF2EE6A8), Color(0xFF5B8CFF), Color(0xFF1E1B4B))
                        )
                    )
                    .border(2.5.dp, Color(0xFF2EE6A8), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    persona.take(1).uppercase(),
                    color = Color.White,
                    fontSize = 54.sp,
                    fontWeight = FontWeight.ExtraBold
                )
            }

            Surface(
                color = Color(0x22FFFFFF),
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, Color(0x552EE6A8), RoundedCornerShape(20.dp))
            ) {
                Column(
                    Modifier.padding(18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text("टास्क रिमाइंडर", color = Color(0xFF2EE6A8), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    Text(
                        title,
                        color = Color.White,
                        fontSize = 21.sp,
                        fontWeight = FontWeight.ExtraBold,
                        textAlign = TextAlign.Center
                    )
                    if (timeHint.isNotBlank()) {
                        Text("⏰ $timeHint", color = Color(0xFFCBD5E1), fontSize = 13.sp)
                    }
                }
            }
        }

        if (!accepted) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(bottom = 18.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(
                        Modifier
                            .size(66.dp)
                            .clip(CircleShape)
                            .background(Color(0xFFEF4444))
                            .clickable(onClick = onDecline),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Rounded.CallEnd, contentDescription = "Decline", tint = Color.White, modifier = Modifier.size(30.dp))
                    }
                    Text("काटें", color = Color(0xFFFFB4B4), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }

                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(
                        Modifier
                            .size(58.dp)
                            .clip(CircleShape)
                            .background(Color(0xFFF59E0B))
                            .clickable(onClick = onSnooze),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Rounded.Snooze, contentDescription = "Snooze", tint = Color(0xFF090D18), modifier = Modifier.size(26.dp))
                    }
                    Text("10 min बाद", color = Color(0xFFFDE68A), fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                }

                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(
                        Modifier
                            .size(66.dp)
                            .clip(CircleShape)
                            .background(Color(0xFF10B981))
                            .clickable(onClick = onAccept),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Rounded.Call, contentDescription = "Accept", tint = Color.White, modifier = Modifier.size(30.dp))
                    }
                    Text("उठाएँ", color = Color(0xFF2EE6A8), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }
        } else {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Surface(
                        color = Color(0xFF10B981),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .weight(1f)
                            .clickable(onClick = onMarkDone)
                    ) {
                        Row(
                            Modifier.padding(vertical = 13.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = Color(0xFF090D18), modifier = Modifier.size(18.dp))
                            Text(" Task Done", color = Color(0xFF090D18), fontSize = 13.sp, fontWeight = FontWeight.ExtraBold)
                        }
                    }
                    Surface(
                        color = Color(0xFF5B8CFF),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .weight(1f)
                            .clickable(onClick = onTalkLive)
                    ) {
                        Row(
                            Modifier.padding(vertical = 13.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Rounded.Mic, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                            Text(" बात करें", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold)
                        }
                    }
                }
                Surface(
                    color = Color(0xFFEF4444),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(onClick = onDecline)
                ) {
                    Box(Modifier.padding(vertical = 12.dp), contentAlignment = Alignment.Center) {
                        Text("📵 कॉल बंद करें", color = Color.White, fontSize = 13.5.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}
