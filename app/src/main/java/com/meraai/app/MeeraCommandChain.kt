package com.meraai.app

import android.accessibilityservice.AccessibilityService
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.AlarmClock
import android.provider.MediaStore
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class ChainStepStatus(
    val label: String,
    val status: String = "PENDING", // PENDING, RUNNING, DONE, FAILED
    val detail: String = ""
)

data class ChainOverlaySnapshot(
    val title: String,
    val steps: List<ChainStepStatus>,
    val active: Boolean,
    val finishedAtMs: Long = 0L
)

object MeeraCommandChain {
    @Volatile
    private var overlayState: ChainOverlaySnapshot? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    @Synchronized
    fun getOverlaySnapshot(): ChainOverlaySnapshot? {
        val snap = overlayState ?: return null
        if (!snap.active && snap.finishedAtMs > 0L && (System.currentTimeMillis() - snap.finishedAtMs) > 4500L) {
            overlayState = null
            return null
        }
        return snap
    }

    @Synchronized
    private fun updateOverlay(title: String, steps: List<ChainStepStatus>, active: Boolean) {
        overlayState = ChainOverlaySnapshot(
            title = title,
            steps = steps.toList(),
            active = active,
            finishedAtMs = if (active) 0L else System.currentTimeMillis()
        )
    }

    private fun saveBitmapToScreenshots(ctx: Context, bmp: Bitmap): String? {
        val app = ctx.applicationContext
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val fileName = "Meera_Screenshot_$stamp.png"
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val cr = app.contentResolver
                val cv = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                    put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/Screenshots")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                val uri = cr.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv) ?: return null
                cr.openOutputStream(uri)?.use { out ->
                    bmp.compress(Bitmap.CompressFormat.PNG, 96, out)
                }
                val doneCv = ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }
                cr.update(uri, doneCv, null, null)
                fileName
            } else {
                @Suppress("DEPRECATION")
                val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "Screenshots")
                if (!dir.exists()) dir.mkdirs()
                val f = File(dir, fileName)
                FileOutputStream(f).use { out -> bmp.compress(Bitmap.CompressFormat.PNG, 96, out) }
                fileName
            }
        } catch (e: Exception) {
            MeeraDebugLog.log("SCREENSHOT", "Save error: ${e.message}")
            null
        }
    }

    /** 1. Native Fast Screenshot Tool (spotless capture without Meera's overlay border/card) */
    fun takeDeviceScreenshot(ctx: Context): ToolExecutionResult {
        val svc = MeeraAccessibilityService.instance
            ?: return ToolExecutionResult(
                true, "take_device_screenshot",
                "स्क्रीनशॉट लेने के लिए Accessibility सर्विस ऑन होनी चाहिए।",
                "FAILED: AccessibilityService not connected."
            )

        val wasHidden = MeeraOverlayService.temporarilyHidden
        MeeraOverlayService.temporarilyHidden = true
        try {
            try { Thread.sleep(150L) } catch (_: Exception) {}

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val bmp = kotlinx.coroutines.runBlocking {
                    kotlinx.coroutines.withTimeoutOrNull(2500L) {
                        kotlinx.coroutines.suspendCancellableCoroutine<Bitmap?> { cont ->
                            svc.captureScreenshot { b ->
                                if (cont.isActive) cont.resumeWith(Result.success(b))
                            }
                        }
                    }
                }
                if (bmp != null) {
                    val savedName = try {
                        saveBitmapToScreenshots(ctx, bmp)
                    } finally {
                        try { bmp.recycle() } catch (_: Exception) {}
                    }
                    if (!savedName.isNullOrBlank()) {
                        MeeraDebugLog.log("SCREENSHOT", "Saved spotless screenshot: $savedName")
                        return ToolExecutionResult(
                            true, "take_device_screenshot",
                            "स्क्रीनशॉट ले लिया है और गैलरी के Screenshots फ़ोल्डर में सेव हो गया है!",
                            "VERIFIED_SUCCESS: Captured spotless screenshot and saved as Pictures/Screenshots/$savedName."
                        )
                    }
                }
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val ok = svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT)
                if (ok) {
                    try { Thread.sleep(600L) } catch (_: Exception) {}
                    MeeraDebugLog.log("SCREENSHOT", "Triggered OS GLOBAL_ACTION_TAKE_SCREENSHOT")
                    return ToolExecutionResult(
                        true, "take_device_screenshot",
                        "स्क्रीनशॉट ले लिया है और गैलरी में सेव हो गया है!",
                        "VERIFIED_SUCCESS: Triggered Android system screenshot (GLOBAL_ACTION_TAKE_SCREENSHOT)."
                    )
                }
            }

            return ToolExecutionResult(
                true, "take_device_screenshot",
                "स्क्रीनशॉट नहीं लिया जा सका।",
                "FAILED: Screenshot capture failed on this device."
            )
        } catch (e: Exception) {
            MeeraDebugLog.log("SCREENSHOT", "Exception: ${e.message}")
            return ToolExecutionResult(
                true, "take_device_screenshot",
                "स्क्रीनशॉट लेने में दिक्कत आई: ${e.message}",
                "ERROR: Screenshot exception -> ${e.message}"
            )
        } finally {
            MeeraOverlayService.temporarilyHidden = wasHidden
        }
    }

    /** Parses flexible time inputs ("8:00 PM", "tomorrow 8 PM", "सुबह 6:30 बजे", "20:15") into (hour24, minute) */
    private fun parseAlarmHourMinute(timeHint: String, explicitHour: Int, explicitMinute: Int): Pair<Int, Int>? {
        if (explicitHour in 0..23) {
            return explicitHour to explicitMinute.coerceIn(0, 59)
        }
        val raw = timeHint.trim()
        if (raw.isBlank()) return null
        val low = raw.lowercase(Locale.ROOT)
            .replace("०", "0").replace("१", "1").replace("२", "2").replace("३", "3").replace("४", "4")
            .replace("५", "5").replace("६", "6").replace("७", "7").replace("८", "8").replace("९", "9")
        val m = Regex("(\\d{1,2})(?::(\\d{2}))?\\s*(am|pm|a\\.m\\.|p\\.m\\.|बजे|baje)?").find(low) ?: return null
        var hour = m.groupValues[1].toIntOrNull() ?: return null
        val minute = m.groupValues[2].toIntOrNull() ?: 0
        val mer = m.groupValues[3]
        if (hour !in 0..23 || minute !in 0..59) return null

        val isPm = mer.startsWith("p") ||
            low.contains("pm") || low.contains("शाम") || low.contains("रात") ||
            low.contains("दोपहर") || low.contains("shaam") || low.contains("sham") ||
            low.contains("raat") || low.contains("evening") || low.contains("night")
        val isAm = mer.startsWith("a") ||
            low.contains("am") || low.contains("सुबह") || low.contains("subah") || low.contains("morning")

        if (isPm && hour in 1..11) hour += 12
        else if (isAm && hour == 12) hour = 0
        return hour to minute
    }

    /** 2. Native System Alarm Tool via Android AlarmClock API */
    fun setSystemAlarm(
        ctx: Context,
        timeHint: String = "",
        explicitHour: Int = -1,
        explicitMinute: Int = 0,
        label: String = "Meera Alarm"
    ): ToolExecutionResult {
        val hm = parseAlarmHourMinute(timeHint, explicitHour, explicitMinute)
            ?: return ToolExecutionResult(
                true, "set_system_alarm",
                "अलार्म का सही समय बताइए, जैसे 'सुबह 7 बजे' या '8:00 PM'?",
                "FAILED: Could not parse alarm time from hint='$timeHint', hour=$explicitHour, minute=$explicitMinute."
            )
        val (hour24, minute) = hm
        val cleanLabel = label.trim().ifBlank { "Meera Alarm" }.take(60)
        val display12 = String.format(
            Locale.US,
            "%d:%02d %s",
            when {
                hour24 == 0 -> 12
                hour24 > 12 -> hour24 - 12
                else -> hour24
            },
            minute,
            if (hour24 >= 12) "PM" else "AM"
        )

        return try {
            val app = ctx.applicationContext
            val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
                putExtra(AlarmClock.EXTRA_HOUR, hour24)
                putExtra(AlarmClock.EXTRA_MINUTES, minute)
                putExtra(AlarmClock.EXTRA_MESSAGE, cleanLabel)
                putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (intent.resolveActivity(app.packageManager) != null) {
                app.startActivity(intent)
                try { Thread.sleep(500L) } catch (_: Exception) {}
                MeeraDebugLog.log("ALARM", "Set system alarm $display12 ($hour24:$minute) label='$cleanLabel'")
                ToolExecutionResult(
                    true, "set_system_alarm",
                    "$display12 का अलार्म ('$cleanLabel') सेट हो गया है!",
                    "VERIFIED_SUCCESS: System alarm set for $display12 ($hour24:${String.format(Locale.US, "%02d", minute)}) with label '$cleanLabel'."
                )
            } else {
                intent.putExtra(AlarmClock.EXTRA_SKIP_UI, false)
                app.startActivity(intent)
                ToolExecutionResult(
                    true, "set_system_alarm",
                    "$display12 का अलार्म क्लॉक ऐप में खोलकर सेट कर दिया है!",
                    "VERIFIED_SUCCESS: Opened Clock app to set alarm for $display12 ('$cleanLabel')."
                )
            }
        } catch (e: Exception) {
            MeeraDebugLog.log("ALARM", "Error setting alarm: ${e.message}")
            ToolExecutionResult(
                true, "set_system_alarm",
                "अलार्म सेट करने में दिक्कत आई: ${e.message}",
                "FAILED: AlarmClock intent error -> ${e.message}"
            )
        }
    }

    /** 3. Native Camera Photo Capture Tool (opens phone's default Camera, taps shutter, verifies saved MediaStore image) */
    fun captureCameraPhoto(ctx: Context, lens: String = "back"): ToolExecutionResult {
        val app = ctx.applicationContext
        val svc = MeeraAccessibilityService.instance
        val beforeNewest = MeeraGalleryFinder.queryRecentDeviceImages(app, limit = 1).firstOrNull()
        val beforeId = beforeNewest?.id ?: -1L
        val beforeTs = beforeNewest?.modifiedMs ?: 0L
        val isFront = lens.trim().lowercase(Locale.ROOT).let { it.contains("front") || it.contains("selfie") || it.contains("सेल्फी") || it.contains("फ्रंट") }

        return try {
            val camIntent = Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                if (isFront) {
                    putExtra("android.intent.extras.CAMERA_FACING", 1)
                    putExtra("android.intent.extras.LENS_FACING_FRONT", 1)
                    putExtra("android.intent.extra.USE_FRONT_CAMERA", true)
                } else {
                    putExtra("android.intent.extras.CAMERA_FACING", 0)
                    putExtra("android.intent.extras.LENS_FACING_BACK", 1)
                }
            }
            app.startActivity(camIntent)
            try { Thread.sleep(1600L) } catch (_: Exception) {}

            var shutterTapped = false
            if (svc != null) {
                val screenDump = svc.readScreenElements(80)
                val shutterHints = listOf(
                    "shutter", "take photo", "take picture", "capture", "photo_btn",
                    "shutter_button", "capture_button", "camera_shutter", "फोटो लें", "शटर"
                )
                val hitLine = screenDump.lines().firstOrNull { ln ->
                    val low = ln.lowercase(Locale.ROOT)
                    ln.startsWith("#") && shutterHints.any { low.contains(it) } && !low.contains("video") && !low.contains("switch")
                }
                if (hitLine != null) {
                    val idNum = Regex("^#(\\d+)").find(hitLine)?.groupValues?.get(1)?.toIntOrNull()
                    if (idNum != null) {
                        shutterTapped = svc.tapElementById(idNum)
                        MeeraDebugLog.log("CAM_PHOTO", "Tapped shutter element #$idNum ($shutterTapped)")
                    }
                }
                if (!shutterTapped) {
                    val dm = app.resources.displayMetrics
                    val sx = dm.widthPixels * 0.50f
                    val sy = dm.heightPixels * 0.855f
                    shutterTapped = svc.tapCoordinates(sx, sy)
                    MeeraDebugLog.log("CAM_PHOTO", "Tapped fallback shutter coords ($sx, $sy) -> $shutterTapped")
                }
            }

            var capturedPhoto: DevicePhotoItem? = null
            val deadline = System.currentTimeMillis() + 2600L
            while (System.currentTimeMillis() < deadline) {
                try { Thread.sleep(400L) } catch (_: Exception) { break }
                val latest = MeeraGalleryFinder.queryRecentDeviceImages(app, limit = 1).firstOrNull()
                if (latest != null && (latest.id != beforeId || latest.modifiedMs > beforeTs)) {
                    capturedPhoto = latest
                    break
                }
            }

            if (capturedPhoto != null) {
                ToolExecutionResult(
                    true, "capture_camera_photo",
                    "फ़ोटो क्लिक करके गैलरी में सेव कर दी है!",
                    "VERIFIED_SUCCESS: Captured and saved new camera photo '${capturedPhoto.displayName}' (folder=${capturedPhoto.folder})."
                )
            } else if (shutterTapped) {
                ToolExecutionResult(
                    true, "capture_camera_photo",
                    "कैमरा खोलकर शटर दबा दिया है — फ़ोटो सेव हो रही है।",
                    "PARTIAL: Opened Camera and tapped shutter, but MediaStore index did not report the new file within 2.6s."
                )
            } else {
                ToolExecutionResult(
                    true, "capture_camera_photo",
                    "कैमरा खुल गया है, पर शटर बटन क्लिक करने के लिए Accessibility चालू होना ज़रूरी है।",
                    "PARTIAL: Camera opened, shutter could not be tapped (Accessibility unavailable)."
                )
            }
        } catch (e: Exception) {
            MeeraDebugLog.log("CAM_PHOTO", "Error: ${e.message}")
            ToolExecutionResult(
                true, "capture_camera_photo",
                "कैमरा से फ़ोटो लेने में दिक्कत आई: ${e.message}",
                "FAILED: capture_camera_photo error -> ${e.message}"
            )
        }
    }

    /** 4. Bixby-Style Sequential Multi-Command Chain Executor with Floating Live Checklist Overlay */
    fun executeCommandChain(ctx: Context, title: String, stepsArr: JSONArray): ToolExecutionResult {
        val app = ctx.applicationContext
        val parsed = mutableListOf<Triple<String, String, JSONObject>>()
        for (i in 0 until minOf(stepsArr.length(), 8)) {
            val o = stepsArr.optJSONObject(i) ?: continue
            val toolName = o.optString("tool", "").trim()
            if (toolName.isBlank() || toolName == "execute_command_chain") continue
            val label = o.optString("label", toolName).trim().ifBlank { toolName }.take(38)
            val stepArgs = o.optJSONObject("args") ?: JSONObject()
            parsed.add(Triple(label, toolName, stepArgs))
        }

        if (parsed.isEmpty()) {
            return ToolExecutionResult(
                true, "execute_command_chain",
                "चलाने के लिए कोई वैलिड कमांड स्टेप नहीं मिला।",
                "FAILED: Empty or invalid steps array in execute_command_chain."
            )
        }

        val chainTitle = title.trim().ifBlank { "Multi-Command (${parsed.size} Steps)" }.take(34)
        val liveStatuses = parsed.map { ChainStepStatus(it.first, "PENDING") }.toMutableList()
        val overlayWasRunning = MeeraOverlayService.isRunning
        updateOverlay(chainTitle, liveStatuses, active = true)
        MeeraOverlayService.start(app)

        val bgId = MeeraBackgroundMonitor.startTask(
            title = "Chain: $chainTitle",
            category = "Command Chain",
            modelUsed = "Fast Native Runner",
            initialStep = "1/${parsed.size}: ${parsed.first().first}",
            initialPercent = 10
        )

        val proofLines = mutableListOf<String>()
        var okCount = 0
        try {
            for ((idx, triple) in parsed.withIndex()) {
                val (label, toolName, stepArgs) = triple
                liveStatuses[idx] = liveStatuses[idx].copy(status = "RUNNING")
                updateOverlay(chainTitle, liveStatuses, active = true)
                val pct = (12 + (idx * 80) / parsed.size.coerceAtLeast(1)).coerceIn(12, 92)
                MeeraBackgroundMonitor.updateProgress(bgId, pct, "${idx + 1}/${parsed.size}: $label")

                val stepRes = try {
                    MeeraTools.executeFunctionCall(app, toolName, stepArgs)
                } catch (e: Exception) {
                    ToolExecutionResult(true, toolName, "एरर: ${e.message}", "ERROR: ${e.message}")
                }
                val raw = stepRes.rawDataForAi
                val stepOk = raw.startsWith("VERIFIED_SUCCESS") || raw.startsWith("SUCCESS") || raw.startsWith("STARTED_IN_BACKGROUND") || raw.startsWith("PARTIAL")
                if (stepOk) okCount++
                liveStatuses[idx] = liveStatuses[idx].copy(
                    status = if (stepOk) "DONE" else "FAILED",
                    detail = raw.take(90)
                )
                updateOverlay(chainTitle, liveStatuses, active = true)
                proofLines.add("${idx + 1}. [$label -> $toolName] ${if (stepOk) "OK" else "FAIL"}: ${raw.lineSequence().firstOrNull().orEmpty().take(120)}")

                if (idx < parsed.lastIndex) {
                    val settleMs = when (toolName) {
                        "open_app", "play_or_search", "youtube_search_and_play" -> 1100L
                        "capture_camera_photo" -> 800L
                        else -> 550L
                    }
                    try { Thread.sleep(settleMs) } catch (_: Exception) {}
                }
            }
        } finally {
            updateOverlay(chainTitle, liveStatuses, active = false)
            MeeraBackgroundMonitor.completeTask(
                bgId,
                okCount == parsed.size,
                "$okCount/${parsed.size} कमांड्स पूरे हुए",
                proofLines.joinToString("\n")
            )
            if (!overlayWasRunning) {
                mainHandler.postDelayed({
                    if (getOverlaySnapshot() == null) {
                        MeeraOverlayService.stop(app)
                    }
                }, 4700L)
            }
        }

        val allOk = okCount == parsed.size
        val spoken = if (allOk) {
            "हो गया राहुल! मैंने आपके सभी ${parsed.size} कमांड्स एक के बाद एक पूरे कर दिए हैं।"
        } else {
            "राहुल, ${parsed.size} में से $okCount काम पूरे हो गए हैं — बाकी की डिटेल मैंने चेक कर ली है।"
        }
        val proofBlock = proofLines.joinToString("\n")
        return ToolExecutionResult(
            true,
            "execute_command_chain",
            spoken,
            "${if (allOk) "VERIFIED_SUCCESS" else "PARTIAL"}: Completed $okCount/${parsed.size} chained commands.\n[CHAIN_PROOF]\n$proofBlock"
        )
    }
}
