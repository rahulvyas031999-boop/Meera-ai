package com.meraai.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import androidx.core.content.FileProvider
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import java.io.ByteArrayOutputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

data class PendingVoiceNoteDraft(
    val recipient: String,
    val targetApp: String,
    val scriptText: String,
    val pcmBytes: ByteArray,
    val shareFile: File,
    val downloadsPath: String,
    val durationSec: Float,
    val createdAt: Long = System.currentTimeMillis()
)

object MeeraVoiceNoteEngine {
    @Volatile var pendingDraft: PendingVoiceNoteDraft? = null

    /**
     * Wired by VoiceViewModel so voice note previews play through the active PcmPlayer
     * with live mic echo-guard protection. Returns true if handled by VoiceViewModel.
     */
    @Volatile var onPlayVoiceNotePreview: ((pcm: ByteArray, durationMs: Long) -> Boolean)? = null

    private val vnHttp: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(25, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(25, TimeUnit.SECONDS)
            .build()
    }

    fun createAndPreviewVoiceNote(
        ctx: Context,
        recipient: String,
        scriptText: String,
        targetApp: String = "whatsapp"
    ): ToolExecutionResult {
        val cleanScript = scriptText.trim()
        val cleanRecipient = recipient.trim()
        val cleanApp = targetApp.trim().lowercase(Locale.US).ifBlank { "whatsapp" }

        if (cleanScript.isBlank()) {
            return ToolExecutionResult(
                true, "create_voice_note",
                "वॉइस नोट में क्या बोलना है, कृपया बताइए।",
                "ERROR: script_text is empty."
            )
        }

        val prefs = Prefs(ctx)
        val taskKey = prefs.getTaskApiKey()
        if (taskKey.isBlank()) {
            return ToolExecutionResult(
                true, "create_voice_note",
                "पहले Gemini API Key डालनी होगी।",
                "ERROR: Missing Task API Key."
            )
        }

        return try {
            val rest = GeminiRest(vnHttp) { prefs.getTaskApiKey() }
            val pcm = runBlocking {
                rest.tts(
                    text = cleanScript,
                    voice = prefs.voice,
                    preferredTts = prefs.ttsModel.ifBlank { Cfg.TTS_MODELS.first() },
                    persona = prefs.persona,
                    gfMode = prefs.girlfriendMode
                )
            }
            if (pcm.isEmpty()) {
                return ToolExecutionResult(
                    true, "create_voice_note",
                    "वॉइस नोट की आवाज़ अभी बन नहीं पाई, कृपया एक बार फिर कोशिश करें।",
                    "FAILED: TTS returned empty audio."
                )
            }

            val durationMs = ((pcm.size.toDouble() / (Cfg.OUT_RATE * 2.0)) * 1000.0).toLong().coerceAtLeast(600L)
            val durationSec = durationMs / 1000f
            val paddedPcm = padSilence(pcm, Cfg.OUT_RATE, leadMs = 150, tailMs = 850)
            val wavBytes = encodePcmToWav(paddedPcm, Cfg.OUT_RATE, 1, 16)

            val stamp = SimpleDateFormat("ddMMyy_HHmmss", Locale.US).format(Date())
            val safeRec = cleanRecipient.replace(Regex("[^a-zA-Z0-9\\u0900-\\u097F_-]+"), "_").trim('_').take(24).ifBlank { "Note" }
            val fileName = "Meera_VoiceNote_${safeRec}_$stamp.wav"

            // 1. Save permanent copy in Downloads/MeeraVoiceNotes/
            val downloadsPath = saveToDownloads(ctx, fileName, wavBytes)

            // 2. Save FileProvider-safe copy in app cache for instant WhatsApp/Share attachment
            val shareDir = File(ctx.cacheDir, "meera_voice_notes").apply { mkdirs() }
            val shareFile = File(shareDir, fileName)
            shareFile.writeBytes(wavBytes)

            val draft = PendingVoiceNoteDraft(
                recipient = cleanRecipient,
                targetApp = cleanApp,
                scriptText = cleanScript,
                pcmBytes = pcm,
                shareFile = shareFile,
                downloadsPath = downloadsPath,
                durationSec = durationSec
            )
            pendingDraft = draft

            playPreviewBlocking(pcm, durationMs)

            val recLabel = if (cleanRecipient.isNotBlank()) cleanRecipient else "मोबाइल"
            val chatCard = "🎙️ [AI Voice Note तैयार • ${String.format(Locale.US, "%.1f", durationSec)}s]\n" +
                "• किसके लिए: $recLabel ($cleanApp)\n" +
                "• स्क्रिप्ट: \"$cleanScript\"\n" +
                "• सेव पाथ: $downloadsPath"
            MeeraAgentFactory.onDeliverToChat?.invoke("AI Voice Note", chatCard)

            val askTarget = if (cleanRecipient.isNotBlank()) "$cleanRecipient को" else "इसे"
            ToolExecutionResult(
                true,
                "create_voice_note",
                "वॉइस नोट सुन लिया? क्या मैं इसे $askTarget भेज दूँ, या कुछ बदलना है?",
                "VERIFIED_SUCCESS: Voice note '${fileName}' (${String.format(Locale.US, "%.1f", durationSec)}s) created, saved to '$downloadsPath', and its AUDIO PREVIEW JUST PLAYED ALOUD to Rahul. " +
                    "DO NOT send it yet! Ask Rahul in ONE short warm sentence whether he liked the preview and wants you to send it to '${cleanRecipient.ifBlank { "the recipient" }}' now (or edit/save only)."
            )
        } catch (e: Exception) {
            MeeraDebugLog.log("VOICE_NOTE", "create failed: ${e.message}")
            ToolExecutionResult(
                true, "create_voice_note",
                "वॉइस नोट बनाने में थोड़ी दिक्कत आई, कृपया दोबारा बोलें।",
                "ERROR: ${e.message}"
            )
        }
    }

    fun handleVoiceNoteAction(
        ctx: Context,
        action: String,
        recipientOverride: String = ""
    ): ToolExecutionResult {
        val draft = pendingDraft ?: return ToolExecutionResult(
            true, "send_voice_note",
            "अभी कोई तैयार वॉइस नोट ड्राफ़्ट नहीं है। पहले बताइए किसके लिए और क्या वॉइस नोट बनाना है।",
            "FAILED: No pending voice note draft exists."
        )

        val act = action.trim().lowercase(Locale.US).ifBlank { "send_whatsapp" }
        val finalRecipient = recipientOverride.trim().ifBlank { draft.recipient }

        return when (act) {
            "replay", "replay_preview", "preview" -> {
                val durationMs = (draft.durationSec * 1000f).toLong().coerceAtLeast(600L)
                playPreviewBlocking(draft.pcmBytes, durationMs)
                ToolExecutionResult(
                    true, "send_voice_note",
                    "दोबारा सुना दिया—अब भेज दूँ?",
                    "VERIFIED_SUCCESS: Replayed voice note preview aloud. Ask Rahul in 1 short line if you should send it now."
                )
            }
            "save_only", "save" -> {
                val path = draft.downloadsPath
                pendingDraft = null
                ToolExecutionResult(
                    true, "send_voice_note",
                    "ठीक है, वॉइस नोट आपके मोबाइल के Downloads फ़ोल्डर में सेव कर दिया है।",
                    "VERIFIED_SUCCESS: Voice note kept saved at '$path' and draft cleared."
                )
            }
            "cancel", "discard", "delete" -> {
                pendingDraft = null
                ToolExecutionResult(
                    true, "send_voice_note",
                    "ठीक है, वॉइस नोट ड्राफ़्ट कैंसिल कर दिया है।",
                    "VERIFIED_SUCCESS: Voice note draft cancelled."
                )
            }
            "share_other", "share" -> {
                val uri = resolveShareUri(ctx, draft.shareFile) ?: return ToolExecutionResult(
                    true, "send_voice_note",
                    "ऑडियो फ़ाइल शेयर लिंक बनाने में दिक्कत आई।",
                    "ERROR: Could not resolve FileProvider URI for voice note."
                )
                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                    type = "audio/wav"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                val chooser = Intent.createChooser(shareIntent, "Meera Voice Note भेजें").apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                ctx.startActivity(chooser)
                pendingDraft = null
                ToolExecutionResult(
                    true, "send_voice_note",
                    "शेयर मेन्यू खोल दिया है—जिस ऐप में चाहें वॉइस नोट भेज दें।",
                    "VERIFIED_SUCCESS: Android Share Sheet opened with voice note '${draft.shareFile.name}' attached."
                )
            }
            else -> {
                val uri = resolveShareUri(ctx, draft.shareFile) ?: return ToolExecutionResult(
                    true, "send_voice_note",
                    "वॉइस नोट अटैच करने में दिक्कत आई।",
                    "ERROR: Could not resolve FileProvider URI for WhatsApp voice note."
                )
                val pm = ctx.packageManager
                val waPkg = listOf("com.whatsapp", "com.whatsapp.w4b").firstOrNull { pkg ->
                    try { pm.getPackageInfo(pkg, 0); true } catch (_: Exception) { false }
                }
                if (waPkg == null) {
                    return handleVoiceNoteAction(ctx, "share_other", finalRecipient)
                }
                val contact = if (finalRecipient.isNotBlank()) MeeraTools.findContactNumber(ctx, finalRecipient) else null
                val rawDigits = (contact?.second ?: finalRecipient).replace(Regex("[^0-9+]"), "")
                val phone = when {
                    rawDigits.length == 10 -> "91$rawDigits"
                    rawDigits.startsWith("+") -> rawDigits.substring(1)
                    else -> rawDigits
                }
                val searchQuery = when {
                    rawDigits.length >= 10 -> rawDigits.takeLast(10)
                    contact != null -> contact.first
                    else -> MeeraTools.transliterateHindiToEnglish(finalRecipient).ifBlank { finalRecipient }
                }
                val displayTarget = contact?.first ?: finalRecipient.ifBlank { "WhatsApp" }

                val waIntent = Intent(Intent.ACTION_SEND).apply {
                    type = "audio/wav"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    if (phone.length >= 10) putExtra("jid", "$phone@s.whatsapp.net")
                    setPackage(waPkg)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                MeeraMission.setExpectedExternalPkg(waPkg)
                ctx.startActivity(waIntent)
                pendingDraft = null

                val sentFast = if (finalRecipient.isNotBlank()) {
                    autoSendOnWhatsAppNative(searchQuery, displayTarget, phone)
                } else false

                if (sentFast) {
                    ToolExecutionResult(
                        true, "send_voice_note",
                        "$displayTarget को WhatsApp पर वॉइस नोट भेज दिया है!",
                        "VERIFIED_SUCCESS: Voice note '${draft.shareFile.name}' sent to '$displayTarget' on WhatsApp automatically."
                    )
                } else {
                    val recHint = if (finalRecipient.isNotBlank()) " Target recipient: '$displayTarget' (search '$searchQuery')." else ""
                    ToolExecutionResult(
                        true, "send_voice_note",
                        "WhatsApp पर वॉइस नोट अटैच कर दिया है।",
                        "WHATSAPP_SHARE_OPENED: Voice note '${draft.shareFile.name}' is ALREADY attached in WhatsApp.$recHint " +
                            "Select '$displayTarget', tap the green Next/Send arrow, and confirm Send."
                    )
                }
            }
        }
    }

    private fun autoSendOnWhatsAppNative(searchQuery: String, displayName: String, phone: String): Boolean {
        val svc = MeeraAccessibilityService.instance ?: return false
        return try {
            Thread.sleep(1150)
            svc.waitForScreenSettle(900L)
            if (!svc.getActivePackage().contains("whatsapp", ignoreCase = true)) {
                MeeraDebugLog.log("VOICE_NOTE", "STRICT_RECIPIENT_LOCK: active pkg is not WhatsApp; aborting auto-send")
                return false
            }
            val scr0 = svc.readScreenElements(70)
            val low0 = scr0.lowercase(Locale.US)

            if (low0.contains("send to") || low0.contains("search") || low0.contains("खोजें") || low0.contains("frequently contacted")) {
                var picked = false
                if (displayName.isNotBlank() && (low0.contains(displayName.lowercase(Locale.US)) || (phone.length >= 10 && scr0.replace(Regex("[^0-9]"), "").contains(phone.takeLast(10))))) {
                    picked = tapBestContactRow(svc, scr0, displayName, phone)
                }
                if (!picked) {
                    val openedSearch = svc.clickByText("Search") || svc.clickByText("खोजें")
                    if (openedSearch) {
                        Thread.sleep(400)
                        svc.inputText(searchQuery, autoSend = false)
                        Thread.sleep(850)
                        if (!svc.getActivePackage().contains("whatsapp", ignoreCase = true)) return false
                        val scr1 = svc.readScreenElements(70)
                        picked = tapBestContactRow(svc, scr1, displayName, phone)
                    }
                }
                if (!picked) {
                    MeeraDebugLog.log("VOICE_NOTE", "STRICT_RECIPIENT_LOCK: no verified match for '$displayName' ($phone); refusing blind tap")
                    return false
                }
                Thread.sleep(450)
                if (!svc.getActivePackage().contains("whatsapp", ignoreCase = true)) return false
                val nextClicked = svc.clickWhatsAppSendButton() || svc.clickByText("Send") || svc.clickByText("Next") || svc.clickByText("भेजें")
                if (!nextClicked) return false
                Thread.sleep(700)
            }

            if (!svc.getActivePackage().contains("whatsapp", ignoreCase = true)) return false
            val scr2 = svc.readScreenElements(50).lowercase(Locale.US)
            if (scr2.contains("send") || scr2.contains("भेजें") || scr2.contains("add a caption")) {
                svc.clickByText("Send") || svc.clickByText("भेजें") || svc.clickWhatsAppSendButton()
                Thread.sleep(500)
            }
            MeeraDebugLog.log("VOICE_NOTE", "Native WhatsApp auto-send finished with STRICT_RECIPIENT_LOCK for '$displayName'")
            true
        } catch (e: Exception) {
            MeeraDebugLog.log("VOICE_NOTE", "Native auto-send fallback: ${e.message}")
            false
        }
    }

    private fun tapBestContactRow(svc: MeeraAccessibilityService, screenDump: String, displayName: String, phone: String): Boolean {
        val last10 = phone.takeLast(10)
        val last5 = phone.takeLast(5)
        val nameLow = displayName.lowercase(Locale.US).trim()
        val nameTokens = nameLow.split(Regex("\\s+")).filter { it.length >= 2 }
        val rowRegex = Regex("^#(\\d+)\\s+\\[([^\\]]+)\\]\\s+(.*?)\\s+@(\\d+),(\\d+)\\s+(\\d+)x(\\d+)")
        for (line in screenDump.lines()) {
            val m = rowRegex.find(line.trim()) ?: continue
            val id = m.groupValues[1].toIntOrNull() ?: continue
            val kind = m.groupValues[2]
            val label = m.groupValues[3]
            val y = m.groupValues[5].toIntOrNull() ?: continue
            val w = m.groupValues[6].toIntOrNull() ?: continue
            if (y < 210 || w < 260) continue
            if (kind.equals("TopNavBack", true) || kind.equals("Input", true) || kind.equals("Avatar", true)) continue
            val lLow = label.lowercase(Locale.US)
            if (lLow == "search" || lLow == "clear" || lLow == "back" || lLow == "send to..." || lLow == "frequently contacted" || lLow == "recent chats") continue
            val digitsOnly = label.replace(Regex("[^0-9]"), "")
            val fullNameMatch = nameLow.length >= 2 && lLow.contains(nameLow)
            val allTokensMatch = nameTokens.size >= 2 && nameTokens.all { lLow.contains(it) }
            val phoneMatch = (last10.length == 10 && digitsOnly.contains(last10)) ||
                (last10.length < 10 && last5.length == 5 && digitsOnly.endsWith(last5))
            if (fullNameMatch || allTokensMatch || phoneMatch) {
                return svc.tapElementById(id)
            }
        }
        // STRICT_RECIPIENT_LOCK: Never blindly tap an unmatched top row!
        return false
    }

    private fun playPreviewBlocking(pcm: ByteArray, durationMs: Long) {
        val handledByVm = try {
            onPlayVoiceNotePreview?.invoke(pcm, durationMs) == true
        } catch (_: Exception) {
            false
        }
        if (handledByVm) {
            try { Thread.sleep(durationMs + 350L) } catch (_: Exception) {}
            return
        }
        var tmp: PcmPlayer? = null
        try {
            tmp = PcmPlayer()
            tmp.enqueue(pcm)
            Thread.sleep(durationMs + 400L)
        } catch (_: Exception) {
        } finally {
            try { tmp?.release() } catch (_: Exception) {}
        }
    }

    private fun saveToDownloads(ctx: Context, fileName: String, wavBytes: ByteArray): String {
        val candidates = listOfNotNull(
            try {
                File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "MeeraVoiceNotes")
            } catch (_: Exception) { null },
            try {
                File(ctx.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "MeeraVoiceNotes")
            } catch (_: Exception) { null },
            File(ctx.filesDir, "MeeraVoiceNotes")
        )
        for (dir in candidates) {
            try {
                if (!dir.exists()) dir.mkdirs()
                val out = File(dir, fileName)
                out.writeBytes(wavBytes)
                if (out.exists() && out.length() > 44) return out.absolutePath
            } catch (_: Exception) {}
        }
        return fileName
    }

    private fun resolveShareUri(ctx: Context, primaryFile: File): Uri? {
        val authority = "${ctx.packageName}.fileprovider"
        val candidates = mutableListOf(primaryFile)
        try {
            val fDir = File(ctx.filesDir, "meera_voice_notes").apply { mkdirs() }
            val fCopy = File(fDir, primaryFile.name)
            if (!fCopy.exists()) primaryFile.copyTo(fCopy, overwrite = true)
            candidates.add(fCopy)
        } catch (_: Exception) {}
        try {
            val eDir = File(ctx.getExternalFilesDir(null), "meera_voice_notes").apply { mkdirs() }
            val eCopy = File(eDir, primaryFile.name)
            if (!eCopy.exists()) primaryFile.copyTo(eCopy, overwrite = true)
            candidates.add(eCopy)
        } catch (_: Exception) {}

        for (f in candidates) {
            try {
                return FileProvider.getUriForFile(ctx, authority, f)
            } catch (_: Exception) {}
        }
        return null
    }

    private fun padSilence(pcm: ByteArray, sampleRate: Int, leadMs: Int, tailMs: Int): ByteArray {
        val bytesPerMs = (sampleRate * 2) / 1000
        val leadBytes = ((leadMs * bytesPerMs) / 2) * 2
        val tailBytes = ((tailMs * bytesPerMs) / 2) * 2
        val out = ByteArray(leadBytes + pcm.size + tailBytes)
        System.arraycopy(pcm, 0, out, leadBytes, pcm.size)
        return out
    }

    private fun encodePcmToWav(pcm: ByteArray, sampleRate: Int, channels: Int, bitsPerSample: Int): ByteArray {
        val byteRate = sampleRate * channels * bitsPerSample / 8
        val blockAlign = channels * bitsPerSample / 8
        val dataSize = pcm.size
        val chunkSize = 36 + dataSize
        val out = ByteArrayOutputStream(44 + dataSize)

        fun writeStr(s: String) = out.write(s.toByteArray(Charsets.US_ASCII))
        fun writeIntLE(v: Int) {
            out.write(v and 0xFF)
            out.write((v shr 8) and 0xFF)
            out.write((v shr 16) and 0xFF)
            out.write((v shr 24) and 0xFF)
        }
        fun writeShortLE(v: Int) {
            out.write(v and 0xFF)
            out.write((v shr 8) and 0xFF)
        }

        writeStr("RIFF")
        writeIntLE(chunkSize)
        writeStr("WAVE")
        writeStr("fmt ")
        writeIntLE(16)
        writeShortLE(1)
        writeShortLE(channels)
        writeIntLE(sampleRate)
        writeIntLE(byteRate)
        writeShortLE(blockAlign)
        writeShortLE(bitsPerSample)
        writeStr("data")
        writeIntLE(dataSize)
        out.write(pcm)
        return out.toByteArray()
    }
}
