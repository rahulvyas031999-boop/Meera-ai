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
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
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
        "flower", "rose", "फूल", "गुलाब", "फोटो", "फ़ोटो", "इमेज", "तस्वीर", "गैलरी", "एल्बम", "स्क्रीनशॉट"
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
                    val folder = rawPath.trim('/').substringBeforeLast('/', rawPath.trim('/')).ifBlank { "Gallery" }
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

    private fun decodeSmallThumb(ctx: Context, uri: Uri, targetPx: Int = 210): Bitmap? {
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

    /** Builds ONE lightweight labeled 3x2 JPEG contact sheet (<35 KB) so Gemini Vision checks up to 6 Gallery photos in 1 fast call */
    private fun buildLabeledContactSheet(ctx: Context, photos: List<DevicePhotoItem>): Pair<ByteArray, List<DevicePhotoItem>>? {
        val tiles = mutableListOf<Pair<DevicePhotoItem, Bitmap>>()
        for (p in photos.take(6)) {
            val bmp = decodeSmallThumb(ctx, p.uri, 210)
            if (bmp != null) tiles.add(p to bmp)
        }
        if (tiles.isEmpty()) return null
        val cols = minOf(3, tiles.size)
        val rows = (tiles.size + cols - 1) / cols
        val cell = 210
        val pad = 8
        val sheetW = cols * cell + (cols + 1) * pad
        val sheetH = rows * cell + (rows + 1) * pad
        val sheet = Bitmap.createBitmap(sheetW, sheetH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(sheet)
        canvas.drawColor(Color.parseColor("#0F172A"))
        val badgeBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#EE111827") }
        val badgeTxt = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#2EE6A8")
            textSize = 30f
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
            canvas.drawRect(x.toFloat(), y.toFloat(), (x + 56).toFloat(), (y + 42).toFloat(), badgeBg)
            canvas.drawText("#${idx + 1}", (x + 8).toFloat(), (y + 31).toFloat(), badgeTxt)
            bmp.recycle()
        }
        val bos = ByteArrayOutputStream()
        sheet.compress(Bitmap.CompressFormat.JPEG, 72, bos)
        sheet.recycle()
        return bos.toByteArray() to tiles.map { it.first }
    }

    private fun matchPhotoVisually(ctx: Context, query: String, candidates: List<DevicePhotoItem>): Pair<DevicePhotoItem, String>? {
        val apiKey = Prefs(ctx).getTaskApiKey()
        if (apiKey.isBlank() || candidates.isEmpty()) return null
        val sheetPair = buildLabeledContactSheet(ctx, candidates) ?: return null
        val jpg = sheetPair.first
        val validCandidates = sheetPair.second
        val metaList = validCandidates.mapIndexed { idx, p ->
            "#${idx + 1}: ${p.displayName} (folder=${p.folder}, time=${p.relativeTimeLabel()})"
        }.joinToString("\n")
        val prompt = buildString {
            append("You are looking at a numbered contact sheet of the user's ${validCandidates.size} most recent Android Gallery photos (#1 to #${validCandidates.size}).\n")
            append("Each tile has its green number badge (#1, #2, ...) in its top-left corner.\n")
            append("Photo metadata:\n").append(metaList).append("\n\n")
            append("User is looking for: \"$query\"\n")
            append("Return ONLY valid JSON: {\"match_index\": 1..${validCandidates.size} or 0 if NONE match, \"confidence\": \"high|medium|low\", \"description\": \"short description of matched photo\"}.\n")
            append("IMPORTANT: Pick ONLY a tile that genuinely matches the user's subject/description. If none match, return match_index 0.")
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
        for (model in listOf("gemini-helium", "gemini-3.8-flash", "gemini-flash-lite-latest")) {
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
                    val desc = parsed.optString("description", "").trim()
                    if (matchIdx in 1..validCandidates.size) {
                        val hit = validCandidates[matchIdx - 1]
                        MeeraDebugLog.log("GALLERY_FIND", "Visual match #$matchIdx via $model (${jpg.size / 1024}KB): ${hit.displayName} ($desc)")
                        return hit to desc
                    }
                    MeeraDebugLog.log("GALLERY_FIND", "Visual check via $model: no match for '$query'")
                    return null
                }
            } catch (e: Exception) {
                MeeraDebugLog.log("GALLERY_FIND", "Visual match $model err: ${e.message}")
            }
        }
        return null
    }

    /** Finds the exact device photo by folder/filename first (<20ms), then 1-shot Visual Contact Sheet if descriptive */
    fun findBestMatchingPhoto(ctx: Context, query: String): Pair<DevicePhotoItem, String>? {
        val q = query.trim()
        val low = q.lowercase(Locale.ROOT)
        val folderHint = when {
            low.contains("chatgpt") || low.contains("openai") -> "chatgpt"
            low.contains("screenshot") || low.contains("स्क्रीनशॉट") -> "screenshot"
            low.contains("camera") || low.contains("कैमरा") || low.contains("dcim") -> "dcim"
            low.contains("download") || low.contains("डाउनलोड") -> "download"
            low.contains("whatsapp") || low.contains("व्हाट्सएप") -> "whatsapp"
            else -> ""
        }
        val recent = queryRecentDeviceImages(ctx, limit = 12, folderHint = folderHint)
        if (recent.isEmpty()) return null

        val strippedFolder = low
            .replace(Regex("(?:chatgpt|openai|screenshot|स्क्रीनशॉट|camera|कैमरा|download|downloaded|डाउनलोड|gallery|गैलरी|album|एल्बम|whatsapp|latest|recent|last|new|photo|image|pic|picture|फोटो|फ़ोटो|इमेज|तस्वीर|wali|wala|वाली|वाला|ki|ka|ke|की|का|के|se|से|from|in|mein|में)"), "")
            .trim()
        if (q.isBlank() || isGenericImageQuery(low) || (folderHint.isNotBlank() && strippedFolder.length <= 2)) {
            val top = recent.first()
            return top to "newest in ${top.folder} (${top.relativeTimeLabel()})"
        }

        val cleanBase = low.substringBeforeLast('.').trim()
        val directHit = recent.firstOrNull { p ->
            val nm = p.displayName.lowercase(Locale.ROOT)
            nm == low || nm.contains(low) || (cleanBase.length >= 4 && nm.contains(cleanBase))
        }
        if (directHit != null) {
            return directHit to "matched filename in ${directHit.folder}"
        }

        return matchPhotoVisually(ctx, q, recent.take(6))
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
