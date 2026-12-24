package com.meraai.app

import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

data class DevicePhotoItem(
    val id: Long,
    val uri: Uri,
    val displayName: String,
    val mimeType: String,
    val folder: String,
    val modifiedMs: Long,
    val sizeBytes: Long
) {
    fun relativeTimeLabel(nowMs: Long = System.currentTimeMillis()): String {
        val diffSec = ((nowMs - modifiedMs) / 1000L).coerceAtLeast(0L)
        return when {
            diffSec < 60L -> "अभी (${diffSec}s पहले)"
            diffSec < 3600L -> "${diffSec / 60L} min पहले"
            diffSec < 86400L -> SimpleDateFormat("hh:mm a", Locale.US).format(Date(modifiedMs))
            else -> SimpleDateFormat("dd MMM, hh:mm a", Locale.US).format(Date(modifiedMs))
        }
    }
}

object MeeraGalleryFinder {
    private val http = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .build()

    private val GENERIC_IMAGE_WORDS = setOf(
        "photo", "image", "pic", "picture", "latest photo", "recent photo", "last photo",
        "latest image", "recent image", "last image", "gallery photo", "album photo",
        "downloaded photo", "downloaded image", "new photo", "new image",
        "फोटो", "फ़ोटो", "इमेज", "तस्वीर", "गैलरी फोटो", "नई फोटो", "अभी वाली फोटो", "ताज़ा फोटो"
    )

    private val NON_IMAGE_EXT_HINTS = listOf(
        ".xlsx", ".xls", ".csv", ".pdf", ".docx", ".doc", ".pptx", ".txt", ".zip", ".mp3", ".wav", ".apk",
        "excel", "एक्सेल", "sheet", "शीट", "pdf", "पीडीएफ", "word", "डॉक्यूमेंट", "voice note", "ऑडियो"
    )

    private val IMAGE_INTENT_HINTS = listOf(
        "photo", "image", "pic", "picture", "jpg", "jpeg", "png", "webp",
        "screenshot", "selfie", "camera", "gallery", "album", "chatgpt",
        "flower", "rose", "फूल", "गुलाब", "फोटो", "फ़ोटो", "इमेज", "तस्वीर", "गैलरी", "एल्बम", "स्क्रीनशॉट", "कैमरा", "सेल्फी"
    )

    fun isLikelyImageQuery(query: String): Boolean {
        val low = query.trim().lowercase(Locale.ROOT)
        if (low.isBlank()) return false
        if (NON_IMAGE_EXT_HINTS.any { low.contains(it) }) return false
        return IMAGE_INTENT_HINTS.any { low.contains(it) }
    }

    fun isGenericImageQuery(query: String): Boolean {
        val low = query.trim().lowercase(Locale.ROOT)
            .replace(Regex("\\s+"), " ")
        return low in GENERIC_IMAGE_WORDS
    }

    fun isExplicitImageFilename(query: String): Boolean {
        val q = query.trim()
        if (q.contains(" ")) return false
        return Regex("(?i)^[A-Za-z0-9._-]+\\.(jpg|jpeg|png|webp)$").matches(q)
    }

    fun queryRecentDeviceImages(ctx: Context, limit: Int = 12, folderHint: String = ""): List<DevicePhotoItem> {
        val cr = ctx.applicationContext.contentResolver
        val colUri = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val cols = mutableListOf(
            MediaStore.Images.Media._ID,
            MediaStore.Images.Media.DISPLAY_NAME,
            MediaStore.Images.Media.MIME_TYPE,
            MediaStore.Images.Media.DATE_MODIFIED,
            MediaStore.Images.Media.DATE_ADDED,
            MediaStore.Images.Media.SIZE
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            cols.add(MediaStore.Images.Media.RELATIVE_PATH)
        } else {
            @Suppress("DEPRECATION")
            cols.add(MediaStore.Images.Media.DATA)
        }
        val sort = "${MediaStore.Images.Media.DATE_MODIFIED} DESC, ${MediaStore.Images.Media.DATE_ADDED} DESC"
        val out = mutableListOf<DevicePhotoItem>()
        try {
            cr.query(colUri, cols.toTypedArray(), null, null, sort)?.use { cur ->
                val idxId = cur.getColumnIndex(MediaStore.Images.Media._ID)
                val idxName = cur.getColumnIndex(MediaStore.Images.Media.DISPLAY_NAME)
                val idxMime = cur.getColumnIndex(MediaStore.Images.Media.MIME_TYPE)
                val idxMod = cur.getColumnIndex(MediaStore.Images.Media.DATE_MODIFIED)
                val idxAdd = cur.getColumnIndex(MediaStore.Images.Media.DATE_ADDED)
                val idxSize = cur.getColumnIndex(MediaStore.Images.Media.SIZE)
                val idxPath = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    cur.getColumnIndex(MediaStore.Images.Media.RELATIVE_PATH)
                } else {
                    @Suppress("DEPRECATION")
                    cur.getColumnIndex(MediaStore.Images.Media.DATA)
                }
                var scanned = 0
                while (cur.moveToNext() && scanned < 80 && out.size < limit * 2) {
                    scanned++
                    val id = if (idxId >= 0) cur.getLong(idxId) else continue
                    val name = if (idxName >= 0) cur.getString(idxName)?.trim().orEmpty() else ""
                    if (name.isBlank() || name.startsWith(".pending", ignoreCase = true)) continue
                    val size = if (idxSize >= 0) cur.getLong(idxSize) else 0L
                    if (size in 1L..1024L) continue
                    val mime = (if (idxMime >= 0) cur.getString(idxMime) else null).orEmpty().ifBlank { "image/jpeg" }
                    val modSec = if (idxMod >= 0) cur.getLong(idxMod) else 0L
                    val addSec = if (idxAdd >= 0) cur.getLong(idxAdd) else 0L
                    val tsMs = maxOf(modSec, addSec) * 1000L
                    val rawPath = if (idxPath >= 0) cur.getString(idxPath).orEmpty() else ""
                    val folder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        rawPath.trim('/').ifBlank { "Gallery" }
                    } else {
                        val trimmed = rawPath.trim('/')
                        val parent = trimmed.substringBeforeLast('/', "")
                        parent.substringAfterLast('/', parent).ifBlank { "Gallery" }
                    }
                    val uri = ContentUris.withAppendedId(colUri, id)
                    out.add(DevicePhotoItem(id, uri, name, mime, folder, tsMs, size))
                }
            }
        } catch (e: Exception) {
            MeeraDebugLog.log("GALLERY_FIND", "MediaStore query error: ${e.message}")
        }
        val hint = folderHint.trim().lowercase(Locale.ROOT)
        if (hint.isNotBlank()) {
            val prioritized = out.filter {
                it.folder.lowercase(Locale.ROOT).contains(hint) || it.displayName.lowercase(Locale.ROOT).contains(hint)
            }
            if (prioritized.isNotEmpty()) {
                return (prioritized + out.filterNot { it in prioritized }).take(limit)
            }
        }
        return out.take(limit)
    }

    private fun decodeSmallThumb(ctx: Context, uri: Uri, targetPx: Int = 190): Bitmap? {
        return try {
            val cr = ctx.applicationContext.contentResolver
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
            if (opts.outWidth <= 0 || opts.outHeight <= 0) return null
            var sample = 1
            while (opts.outWidth / sample > targetPx * 2 || opts.outHeight / sample > targetPx * 2) {
                sample *= 2
            }
            val decOpts = BitmapFactory.Options().apply { inSampleSize = sample }
            val raw = cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, decOpts) } ?: return null
            val side = minOf(raw.width, raw.height).coerceAtLeast(1)
            val left = (raw.width - side) / 2
            val top = (raw.height - side) / 2
            val square = Bitmap.createBitmap(raw, left, top, side, side)
            if (square !== raw) raw.recycle()
            val scaled = Bitmap.createScaledBitmap(square, targetPx, targetPx, true)
            if (scaled !== square) square.recycle()
            scaled
        } catch (_: Exception) {
            null
        }
    }

    /** Builds ONE lightweight labeled 4x2 JPEG contact sheet (~38 KB) so Gemini Brain visually inspects up to 8 Gallery photos in 1 fast call */
    private fun buildLabeledContactSheet(ctx: Context, photos: List<DevicePhotoItem>): Pair<ByteArray, List<DevicePhotoItem>>? {
        val tiles = mutableListOf<Pair<DevicePhotoItem, Bitmap>>()
        for (p in photos.take(8)) {
            val bmp = decodeSmallThumb(ctx, p.uri, 190)
            if (bmp != null) tiles.add(p to bmp)
        }
        if (tiles.isEmpty()) return null
        val cols = minOf(4, tiles.size)
        val rows = (tiles.size + cols - 1) / cols
        val cell = 190
        val pad = 7
        val sheetW = cols * cell + (cols + 1) * pad
        val sheetH = rows * cell + (rows + 1) * pad
        val sheet = Bitmap.createBitmap(sheetW, sheetH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(sheet)
        canvas.drawColor(Color.parseColor("#0F172A"))
        val badgeBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#EE111827") }
        val badgeTxt = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#2EE6A8")
            textSize = 28f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val dst = Rect()
        tiles.forEachIndexed { idx, (_, bmp) ->
            val r = idx / cols
            val c = idx % cols
            val x = pad + c * (cell + pad)
            val y = pad + r * (cell + pad)
            dst.set(x, y, x + cell, y + cell)
            canvas.drawBitmap(bmp, null, dst, null)
            canvas.drawRect(x.toFloat(), y.toFloat(), (x + 52).toFloat(), (y + 38).toFloat(), badgeBg)
            canvas.drawText("#${idx + 1}", (x + 7).toFloat(), (y + 28).toFloat(), badgeTxt)
            bmp.recycle()
        }
        val bos = ByteArrayOutputStream()
        sheet.compress(Bitmap.CompressFormat.JPEG, 70, bos)
        sheet.recycle()
        return bos.toByteArray() to tiles.map { it.first }
    }

    /** Gemini Brain "See Before Send" Visual Selector: inspects ACTUAL pixels + full folder paths + timestamps before any file is picked */
    private fun selectPhotoWithGeminiBrain(ctx: Context, query: String, candidates: List<DevicePhotoItem>): Triple<DevicePhotoItem?, String, String> {
        val apiKey = Prefs(ctx).getTaskApiKey()
        if (apiKey.isBlank() || candidates.isEmpty()) {
            return Triple(null, "गैलरी में कोई फ़ोटो उपलब्ध नहीं है।", "")
        }
        val sheetPair = buildLabeledContactSheet(ctx, candidates)
            ?: return Triple(null, "गैलरी थंबनेल लोड नहीं हो पाए।", "")
        val jpg = sheetPair.first
        val validCandidates = sheetPair.second
        val metaList = validCandidates.mapIndexed { idx, p ->
            "#${idx + 1}: name='${p.displayName}' | folder='${p.folder}' | time='${p.relativeTimeLabel()}'"
        }.joinToString("\n")
        val prompt = buildString {
            append("You are Meera AI's Visual File Picker (See-Before-Send Guard).\n")
            append("You are looking at a numbered contact sheet of the user's ${validCandidates.size} most recent Android Gallery images (#1 to #${validCandidates.size}, newest first).\n")
            append("Each tile has a green badge (#1..#${validCandidates.size}) in its top-left corner.\n\n")
            append("EXACT METADATA:\n").append(metaList).append("\n\n")
            append("USER REQUESTED: \"$query\"\n\n")
            append("CRITICAL ACCURACY RULES:\n")
            append("1. Look closely at BOTH the actual image pixels AND the full folder path/filename!\n")
            append("2. NEVER mistake a phone UI screenshot (YouTube/WhatsApp/Settings screen, or folder containing 'Screenshots') for a real camera photo or selfie!\n")
            append("3. If user asks for 'camera photo' / 'selfie' / 'photo I just clicked', pick ONLY a real camera photo (e.g. DCIM/Camera, DCIM/MeeraCamera, real scene/face) — if ONLY screenshots exist, return match_index=0!\n")
            append("4. If user asks for a screenshot (e.g. 'YouTube screenshot' or 'latest screenshot'), pick the matching screenshot tile.\n")
            append("5. If user asks generically for 'latest photo' without saying screenshot, prefer the newest real photo (Camera/ChatGPT/Download/WhatsApp photo) over a system UI screenshot; if unsure or only screenshots exist, return match_index=0 and explain in reason.\n")
            append("6. Return ONLY valid JSON: {\"match_index\": 0..${validCandidates.size}, \"confidence\": \"high|medium|low\", \"reason\": \"short clear explanation of what matched or what is actually in gallery\"}")
        }
        val body = JSONObject()
            .put(
                "contents", JSONArray().put(
                    JSONObject().put("role", "user").put(
                        "parts", JSONArray()
                            .put(JSONObject().put("inlineData", JSONObject().put("mimeType", "image/jpeg").put("data", b64(jpg))))
                            .put(JSONObject().put("text", prompt))
                    )
                )
            )
            .put(
                "generationConfig", JSONObject()
                    .put("responseMimeType", "application/json")
                    .put("temperature", 0.0)
                    .put("maxOutputTokens", 256)
            )
        val apiHost = "generativelanguage." + "googleapis.com"
        for (model in listOf("gemini-flash-lite-latest", "gemini-helium", "gemini-3.8-flash")) {
            try {
                val activeBody = if (model.contains("helium")) {
                    JSONObject(body.toString()).apply {
                        optJSONObject("generationConfig")?.apply {
                            remove("temperature")
                            put("thinkingConfig", JSONObject().put("thinkingLevel", "LOW"))
                        }
                    }
                } else body
                val req = Request.Builder()
                    .url("https://$apiHost/v1beta/models/$model:generateContent")
                    .header("x-goog-api-key", apiKey)
                    .post(activeBody.toString().toRequestBody("application/json".toMediaType()))
                    .build()
                http.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use
                    val j = JSONObject(resp.body!!.string())
                    val parts = j.optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts")
                    val sb = StringBuilder()
                    if (parts != null) {
                        for (i in 0 until parts.length()) sb.append(parts.optJSONObject(i)?.optString("text", "") ?: "")
                    }
                    val raw = sb.toString().trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
                    val parsed = JSONObject(raw)
                    val matchIdx = parsed.optInt("match_index", 0)
                    val reason = parsed.optString("reason", parsed.optString("description", "")).trim()
                    if (matchIdx in 1..validCandidates.size) {
                        val hit = validCandidates[matchIdx - 1]
                        MeeraDebugLog.log("SEE_BEFORE_SEND", "Brain($model) picked #$matchIdx (${jpg.size / 1024}KB): ${hit.displayName} [${hit.folder}] -> $reason")
                        return Triple(hit, reason.ifBlank { "visually matched #${matchIdx}" }, metaList)
                    }
                    MeeraDebugLog.log("SEE_BEFORE_SEND", "Brain($model) BLOCKED send (match=0) for '$query': $reason")
                    return Triple(null, reason.ifBlank { "गैलरी की ताज़ा फ़ोटो में '$query' से सही मैच नहीं मिला।" }, metaList)
                }
            } catch (e: Exception) {
                MeeraDebugLog.log("SEE_BEFORE_SEND", "Model $model err: ${e.message}")
            }
        }
        return Triple(null, "विज़ुअल वेरिफ़िकेशन अभी पूरा नहीं हो पाया, गलत फ़ाइल भेजने से रोकने के लिए सेंड रोका गया।", metaList)
    }

    /** Detailed See-Before-Send resolver: exact filename = <20ms instant; anything descriptive/generic = Gemini Brain visual check */
    /** Honest Sensor + See-Before-Send resolver: exact/screenshot <20ms; downloads poll up to 6s & NEVER silently pick old WhatsApp photos! */
    fun findBestMatchingPhotoDetailed(ctx: Context, query: String): Triple<DevicePhotoItem?, String, String> {
        val q = query.trim()
        val low = q.lowercase(Locale.ROOT)
        var recent = queryRecentDeviceImages(ctx, limit = 16)
        if (recent.isEmpty()) return Triple(null, "गैलरी में कोई हाल की फ़ोटो नहीं मिली।", "")

        if (isExplicitImageFilename(q)) {
            val exact = recent.firstOrNull { it.displayName.equals(q, ignoreCase = true) }
                ?: recent.firstOrNull { it.displayName.lowercase(Locale.ROOT).contains(low.substringBeforeLast('.')) }
            if (exact != null) {
                return Triple(exact, "exact filename match in ${exact.folder}", "")
            }
        }

        val pureScreenshotWords = setOf(
            "screenshot", "latest screenshot", "recent screenshot", "last screenshot", "new screenshot",
            "स्क्रीनशॉट", "ताज़ा स्क्रीनशॉट", "अभी वाला स्क्रीनशॉट", "abhi wala screenshot"
        )
        if (low in pureScreenshotWords) {
            val shot = recent.firstOrNull {
                it.folder.lowercase(Locale.ROOT).contains("screenshot") ||
                    it.displayName.lowercase(Locale.ROOT).contains("screenshot")
            }
            if (shot != null) {
                MeeraDebugLog.log("SEE_BEFORE_SEND", "Instant screenshot fast-path -> ${shot.displayName} [${shot.folder}]")
                return Triple(shot, "instant newest screenshot in ${shot.folder}", "")
            }
        }

        val fastLatestWords = setOf(
            "latest", "recent", "last", "latest photo", "recent photo", "last photo",
            "latest image", "recent image", "last image", "new photo", "new image",
            "downloaded", "downloaded photo", "downloaded image", "latest downloaded image",
            "latest downloaded photo", "chatgpt photo", "chatgpt image", "latest chatgpt photo",
            "नई फोटो", "अभी वाली फोटो", "ताज़ा फोटो", "डाउनलोड फोटो"
        )
        if (low.isBlank() || low in fastLatestWords) {
            val wantsDownloaded = low.contains("download") || low.contains("chatgpt") || low.contains("डाउनलोड")
            if (wantsDownloaded) {
                // Honest 6-Second Download Sensor: wait up to 6s for a genuinely fresh (<=120s) non-WhatsApp image!
                for (poll in 0..11) {
                    val nowMs = System.currentTimeMillis()
                    val freshDownload = recent.firstOrNull { ph ->
                        val f = ph.folder.lowercase(Locale.ROOT)
                        val n = ph.displayName.lowercase(Locale.ROOT)
                        val isShotOrWa = f.contains("screenshot") || f.contains("whatsapp") || n.startsWith("meera_screenshot_")
                        val isFresh = (nowMs - ph.modifiedMs) <= 120_000L
                        !isShotOrWa && isFresh
                    }
                    if (freshDownload != null) {
                        MeeraDebugLog.log("DOWNLOAD_SENSOR", "Verified fresh download (poll #$poll) -> ${freshDownload.displayName} [${freshDownload.folder}] (${freshDownload.relativeTimeLabel()})")
                        return Triple(freshDownload, "verified fresh download in ${freshDownload.folder} (${freshDownload.relativeTimeLabel()})", "")
                    }
                    if (poll < 11) {
                        try { Thread.sleep(500L) } catch (_: Exception) { break }
                        recent = queryRecentDeviceImages(ctx, limit = 16)
                    }
                }
                val newest = recent.firstOrNull()
                val hint = if (newest != null) "${newest.displayName} (${newest.folder}, ${newest.relativeTimeLabel()})" else "none"
                MeeraDebugLog.log("DOWNLOAD_SENSOR", "NOT_DOWNLOADED_YET after 6s wait for '$q' (newest=$hint)")
                return Triple(
                    null,
                    "NOT_DOWNLOADED_YET: पिछले 2 मिनट में कोई नई डाउनलोड या ChatGPT इमेज गैलरी में सेव नहीं हुई (सबसे नई फ़ोटो $hint है)। पहले डाउनलोड पूरा होने दें या Download बटन दोबारा टैप करें!",
                    ""
                )
            }

            // Generic 'latest photo' (not download): prefer newest non-screenshot, non-WhatsApp gallery photo
            val nonShotNonWa = recent.filterNot {
                val f = it.folder.lowercase(Locale.ROOT)
                f.contains("screenshot") || f.contains("whatsapp") || it.displayName.lowercase(Locale.ROOT).startsWith("meera_screenshot_")
            }
            val picked = nonShotNonWa.firstOrNull() ?: recent.firstOrNull { !it.folder.lowercase(Locale.ROOT).contains("screenshot") } ?: recent.first()
            MeeraDebugLog.log("SEE_BEFORE_SEND", "Latest-photo resolver ('$q') -> ${picked.displayName} [${picked.folder}]")
            return Triple(picked, "newest photo in ${picked.folder} (${picked.relativeTimeLabel()})", "")
        }

        return selectPhotoWithGeminiBrain(ctx, q.ifBlank { "latest photo" }, recent.take(8))
    }

    fun findBestMatchingPhoto(ctx: Context, query: String): Pair<DevicePhotoItem, String>? {
        val (photo, reason, _) = findBestMatchingPhotoDetailed(ctx, query)
        return if (photo != null) photo to reason else null
    }

    fun openDevicePhotoInGallery(ctx: Context, photo: DevicePhotoItem): Boolean {
        return try {
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(photo.uri, photo.mimeType.ifBlank { "image/*" })
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            ctx.applicationContext.startActivity(intent)
            true
        } catch (e: Exception) {
            MeeraDebugLog.log("GALLERY_FIND", "openDevicePhotoInGallery error: ${e.message}")
            false
        }
    }
}
