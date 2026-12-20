package com.meraai.app

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Xml
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import kotlinx.coroutines.flow.MutableStateFlow
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream

data class SharedFileItem(
    val id: String,
    val name: String,
    val mimeType: String,
    val kind: String,
    val localPath: String,
    val sizeBytes: Long,
    val timestamp: Long,
    val timeLabel: String,
    val extractedPreview: String = ""
)

object MeeraFileVault {
    private const val VAULT_DIR = "shared_vault"
    private const val INDEX_FILE = "index.json"
    private const val MAX_ITEMS = 30
    private const val MAX_COPY_BYTES = 25L * 1024L * 1024L

    val filesFlow = MutableStateFlow<List<SharedFileItem>>(emptyList())
    val activeFileFlow = MutableStateFlow<SharedFileItem?>(null)
    val activeBatchFlow = MutableStateFlow<List<SharedFileItem>>(emptyList())
    val chipVisibleFlow = MutableStateFlow(false)

    fun setActiveBatch(items: List<SharedFileItem>) {
        if (items.isEmpty()) return
        activeBatchFlow.value = items
        activeFileFlow.value = items.last()
        chipVisibleFlow.value = true
    }
    val vaultScreenOpenFlow = MutableStateFlow(false)

    @Volatile private var loaded = false

    private val http = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .build()

    private fun vaultDir(ctx: Context): File {
        val dir = File(ctx.applicationContext.filesDir, VAULT_DIR)
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    @Synchronized
    fun ensureLoaded(ctx: Context) {
        if (loaded) return
        loaded = true
        val idxFile = File(vaultDir(ctx), INDEX_FILE)
        if (!idxFile.exists()) return
        try {
            val arr = JSONArray(idxFile.readText(Charsets.UTF_8))
            val list = mutableListOf<SharedFileItem>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val path = o.optString("localPath", "")
                if (path.isBlank() || !File(path).exists()) continue
                list.add(
                    SharedFileItem(
                        id = o.optString("id"),
                        name = o.optString("name", "file"),
                        mimeType = o.optString("mimeType", "*/*"),
                        kind = o.optString("kind", "OTHER"),
                        localPath = path,
                        sizeBytes = o.optLong("sizeBytes", 0L),
                        timestamp = o.optLong("timestamp", 0L),
                        timeLabel = o.optString("timeLabel", ""),
                        extractedPreview = o.optString("extractedPreview", "")
                    )
                )
            }
            filesFlow.value = list
            if (activeFileFlow.value == null && list.isNotEmpty()) {
                activeFileFlow.value = list.first()
            }
        } catch (e: Exception) {
            MeeraDebugLog.log("VAULT", "load index error: ${e.message}")
        }
    }

    @Synchronized
    private fun persistIndex(ctx: Context, list: List<SharedFileItem>) {
        try {
            val arr = JSONArray()
            list.forEach { it ->
                arr.put(
                    JSONObject()
                        .put("id", it.id)
                        .put("name", it.name)
                        .put("mimeType", it.mimeType)
                        .put("kind", it.kind)
                        .put("localPath", it.localPath)
                        .put("sizeBytes", it.sizeBytes)
                        .put("timestamp", it.timestamp)
                        .put("timeLabel", it.timeLabel)
                        .put("extractedPreview", it.extractedPreview)
                )
            }
            File(vaultDir(ctx), INDEX_FILE).writeText(arr.toString(), Charsets.UTF_8)
        } catch (e: Exception) {
            MeeraDebugLog.log("VAULT", "save index error: ${e.message}")
        }
    }

    fun dismissChip() { chipVisibleFlow.value = false }
    fun openVaultScreen() { vaultScreenOpenFlow.value = true }
    fun closeVaultScreen() { vaultScreenOpenFlow.value = false }

    private fun recordFileInLongTermMemory(ctx: Context, item: SharedFileItem) {
        // File details stay exclusively in MeeraFileVault (live-linked to system prompt via getVaultSummaryForPrompt).
        // Do NOT duplicate file logs into the Memory tab.
    }

    fun saveUndoSnapshot(ctx: Context, item: SharedFileItem) {
        try {
            val src = File(item.localPath)
            if (src.exists() && src.length() > 0L) {
                val backup = File(vaultDir(ctx.applicationContext), "undo_prev_${item.id}")
                src.copyTo(backup, overwrite = true)
            }
        } catch (_: Exception) {}
    }

    fun hasUndoBackup(ctx: Context, itemId: String): Boolean {
        if (itemId.isBlank()) return false
        val backup = File(vaultDir(ctx.applicationContext), "undo_prev_$itemId")
        return backup.exists() && backup.length() > 0L
    }

    /** Restores the previous version of an edited file in both Vault & public Downloads (1-Tap / Voice Undo) */
    fun undoLastEdit(ctx: Context, fileQueryOrId: String = "latest"): SharedFileItem? {
        ensureLoaded(ctx)
        val app = ctx.applicationContext
        val q = fileQueryOrId.trim()
        val target = filesFlow.value.firstOrNull { it.id == q }
            ?: findFile(ctx, q.ifBlank { "latest" })
            ?: return null
        val backup = File(vaultDir(app), "undo_prev_${target.id}")
        if (!backup.exists() || backup.length() <= 0L) return null
        return try {
            val curFile = File(target.localPath)
            val tmpSwap = File(app.cacheDir, "undo_swap_${System.currentTimeMillis()}")
            val hadCurrent = curFile.exists() && curFile.length() > 0L
            if (hadCurrent) curFile.copyTo(tmpSwap, overwrite = true)

            val ts = System.currentTimeMillis()
            val safeName = target.name.replace(Regex("[^a-zA-Z0-9._-]"), "_").takeLast(64)
            val restoredDest = File(vaultDir(app), "${ts}_$safeName")
            backup.copyTo(restoredDest, overwrite = true)

            if (hadCurrent && tmpSwap.exists()) {
                tmpSwap.copyTo(backup, overwrite = true)
                try { tmpSwap.delete() } catch (_: Exception) {}
            } else {
                try { backup.delete() } catch (_: Exception) {}
            }
            if (curFile.exists() && curFile.absolutePath != restoredDest.absolutePath) {
                try { curFile.delete() } catch (_: Exception) {}
            }

            MeeraFileStudio.saveToPublicDownloads(app, restoredDest, target.name, target.mimeType, overwriteExisting = true)
            val verifiedProof = MeeraFileStudio.verifyWrittenFileFromDisk(restoredDest, target.kind)
            val restoredItem = target.copy(
                localPath = restoredDest.absolutePath,
                sizeBytes = restoredDest.length(),
                timestamp = ts,
                timeLabel = SimpleDateFormat("dd MMM, HH:mm", Locale.getDefault()).format(Date(ts)),
                extractedPreview = "↩️ Restored (Undo) | $verifiedProof"
            )
            val updated = filesFlow.value.map { if (it.id == target.id) restoredItem else it }
            filesFlow.value = updated
            if (activeFileFlow.value?.id == target.id) activeFileFlow.value = restoredItem
            persistIndex(app, updated)
            MeeraDebugLog.log("VAULT", "Undo restored '${target.name}' -> $verifiedProof")
            restoredItem
        } catch (e: Exception) {
            MeeraDebugLog.log("VAULT", "undoLastEdit error: ${e.message}")
            null
        }
    }

    fun deleteFile(ctx: Context, itemId: String): Boolean {
        ensureLoaded(ctx)
        val current = filesFlow.value.toMutableList()
        val target = current.firstOrNull { it.id == itemId } ?: return false
        current.remove(target)
        try { File(target.localPath).delete() } catch (_: Exception) {}
        try { File(vaultDir(ctx.applicationContext), "undo_prev_${target.id}").delete() } catch (_: Exception) {}
        filesFlow.value = current
        if (activeFileFlow.value?.id == itemId) {
            activeFileFlow.value = current.firstOrNull()
            if (activeFileFlow.value == null) chipVisibleFlow.value = false
        }
        persistIndex(ctx.applicationContext, current)
        return true
    }

    /** Instant local file rename in Shared Vault & public Downloads (matches by ID or query, preserves dots in dates) */
    fun renameFile(ctx: Context, fileQuery: String, newBaseName: String): SharedFileItem? {
        ensureLoaded(ctx)
        val q = fileQuery.trim()
        val target = filesFlow.value.firstOrNull { it.id == q }
            ?: findFile(ctx, q.ifBlank { "latest" })
            ?: return null
        val srcFile = File(target.localPath)
        if (!srcFile.exists()) return null

        val ext = srcFile.extension.ifBlank { target.name.substringAfterLast('.', "") }.lowercase()
        val rawNew = newBaseName.trim()
        val stripped = rawNew.replace(Regex("(?i)\\.(?:pdf|xlsx|xls|docx|doc|csv|txt|jpg|jpeg|png|webp)$"), "")
        val cleanBase = stripped
            .replace(Regex("[^a-zA-Z0-9._-]"), "_")
            .trim('_')
            .take(64)
        if (cleanBase.isBlank()) return null

        val newFileName = if (ext.isNotBlank()) "$cleanBase.$ext" else cleanBase
        val destFile = File(srcFile.parentFile ?: vaultDir(ctx), "${target.id}_$newFileName")
        val moved = if (srcFile.absolutePath == destFile.absolutePath) {
            true
        } else {
            try {
                srcFile.copyTo(destFile, overwrite = true)
                srcFile.delete()
                true
            } catch (e: Exception) {
                MeeraDebugLog.log("VAULT", "rename copy error: ${e.message}")
                false
            }
        }
        if (!moved || !destFile.exists()) return null

        // Also mirror renamed file into public Downloads folder so user finds it immediately
        try {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                val values = android.content.ContentValues().apply {
                    put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, newFileName)
                    put(android.provider.MediaStore.MediaColumns.MIME_TYPE, target.mimeType.ifBlank { "application/octet-stream" })
                    put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, android.os.Environment.DIRECTORY_DOWNLOADS)
                }
                val uri = ctx.applicationContext.contentResolver.insert(
                    android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                    values
                )
                if (uri != null) {
                    ctx.applicationContext.contentResolver.openOutputStream(uri)?.use { out ->
                        destFile.inputStream().use { inp -> inp.copyTo(out) }
                    }
                }
            } else {
                @Suppress("DEPRECATION")
                val pubDir = android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS)
                if (!pubDir.exists()) pubDir.mkdirs()
                destFile.copyTo(File(pubDir, newFileName), overwrite = true)
            }
        } catch (e: Exception) {
            MeeraDebugLog.log("VAULT", "rename Downloads mirror warning: ${e.message}")
        }

        val updated = target.copy(name = newFileName, localPath = destFile.absolutePath)
        val current = filesFlow.value.map { if (it.id == target.id) updated else it }
        filesFlow.value = current
        if (activeFileFlow.value?.id == target.id) {
            activeFileFlow.value = updated
        }
        persistIndex(ctx.applicationContext, current)
        recordFileInLongTermMemory(ctx, updated)
        MeeraDebugLog.log("VAULT", "Renamed '${target.name}' -> '$newFileName'")
        return updated
    }

    fun openInExternalApp(ctx: Context, item: SharedFileItem): Boolean {
        val uri = getShareUri(ctx, item) ?: return false
        return try {
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, item.mimeType.ifBlank { "*/*" })
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            ctx.applicationContext.startActivity(intent)
            true
        } catch (e: Exception) {
            MeeraDebugLog.log("VAULT", "openInExternalApp error: ${e.message}")
            false
        }
    }

    fun shareExternally(ctx: Context, item: SharedFileItem, targetPackage: String? = null): Boolean {
        val uri = getShareUri(ctx, item, targetPackage) ?: return false
        return try {
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = item.mimeType.ifBlank { "*/*" }
                putExtra(Intent.EXTRA_STREAM, uri)
                if (!targetPackage.isNullOrBlank()) setPackage(targetPackage)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val finalIntent = if (targetPackage.isNullOrBlank()) {
                Intent.createChooser(intent, "फ़ाइल शेयर करें").apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            } else intent
            ctx.applicationContext.startActivity(finalIntent)
            true
        } catch (e: Exception) {
            MeeraDebugLog.log("VAULT", "shareExternally error: ${e.message}")
            false
        }
    }

    fun exportToWorkspace(ctx: Context, item: SharedFileItem): String? {
        val src = File(item.localPath)
        if (!src.exists()) return null
        return try {
            val safeName = item.name.replace(Regex("[^a-zA-Z0-9._-]"), "_").takeLast(64)
            val primaryDir = File("/sdcard/Download/MeeraWorkspace")
            val targetDir = if (primaryDir.exists() || primaryDir.mkdirs()) {
                primaryDir
            } else {
                File(ctx.applicationContext.getExternalFilesDir(null), "MeeraWorkspace").apply { mkdirs() }
            }
            val dest = File(targetDir, safeName)
            src.copyTo(dest, overwrite = true)
            dest.absolutePath
        } catch (e: Exception) {
            MeeraDebugLog.log("VAULT", "exportToWorkspace error: ${e.message}")
            null
        }
    }

    fun registerLocalFile(
        ctx: Context,
        sourceFile: File,
        displayName: String,
        mimeType: String,
        kind: String,
        preview: String,
        replaceItemId: String? = null
    ): SharedFileItem? {
        ensureLoaded(ctx)
        if (!sourceFile.exists()) return null
        return try {
            val app = ctx.applicationContext
            val ts = System.currentTimeMillis()
            val safeName = displayName.replace(Regex("[^a-zA-Z0-9._-]"), "_").takeLast(64)
            val existingList = filesFlow.value.toMutableList()
            val existingTarget = if (!replaceItemId.isNullOrBlank()) {
                existingList.firstOrNull { it.id == replaceItemId }
                    ?: existingList.firstOrNull { it.name.equals(displayName, ignoreCase = true) && it.kind.equals(kind, ignoreCase = true) }
            } else null

            val dest = File(vaultDir(app), "${ts}_$safeName")
            sourceFile.copyTo(dest, overwrite = true)

            if (existingTarget != null) {
                try {
                    val prevFile = File(existingTarget.localPath)
                    if (prevFile.exists()) {
                        val undoBackup = File(vaultDir(app), "undo_prev_${existingTarget.id}")
                        prevFile.copyTo(undoBackup, overwrite = true)
                        prevFile.delete()
                    }
                } catch (_: Exception) {}
                existingList.removeAll { it.id == existingTarget.id }
                val dupes = existingList.filter { it.name.equals(displayName, ignoreCase = true) && it.kind.equals(kind, ignoreCase = true) }
                for (d in dupes) {
                    try { File(d.localPath).delete() } catch (_: Exception) {}
                    existingList.remove(d)
                }
            }

            val item = SharedFileItem(
                id = existingTarget?.id ?: ts.toString(),
                name = displayName,
                mimeType = mimeType,
                kind = kind,
                localPath = dest.absolutePath,
                sizeBytes = dest.length(),
                timestamp = ts,
                timeLabel = SimpleDateFormat("dd MMM, HH:mm", Locale.getDefault()).format(Date(ts)),
                extractedPreview = preview
            )
            val updated = (listOf(item) + existingList).toMutableList()
            while (updated.size > MAX_ITEMS) {
                val old = updated.removeAt(updated.lastIndex)
                try { File(old.localPath).delete() } catch (_: Exception) {}
            }
            filesFlow.value = updated
            activeFileFlow.value = item
            activeBatchFlow.value = listOf(item)
            chipVisibleFlow.value = true
            persistIndex(app, updated)
            recordFileInLongTermMemory(app, item)
            item
        } catch (e: Exception) {
            MeeraDebugLog.log("VAULT", "registerLocalFile error: ${e.message}")
            null
        }
    }

    fun selectActiveFile(item: SharedFileItem) {
        activeFileFlow.value = item
        chipVisibleFlow.value = true
    }

    fun ingestUri(ctx: Context, uri: Uri): SharedFileItem? {
        ensureLoaded(ctx)
        val app = ctx.applicationContext
        return try {
            val cr = app.contentResolver
            var mime = cr.getType(uri)?.trim().orEmpty()
            var displayName = ""
            try {
                cr.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                    if (c.moveToFirst()) displayName = c.getString(0)?.trim().orEmpty()
                }
            } catch (_: Exception) {}

            if (displayName.isBlank()) {
                val seg = uri.lastPathSegment?.substringAfterLast("/")?.trim().orEmpty()
                if (seg.contains(".")) displayName = seg
            }
            val extFromName = displayName.substringAfterLast(".", "").lowercase(Locale.ROOT)
            if (mime.isBlank() || mime == "application/octet-stream") {
                val guessed = MimeTypeMap.getSingleton().getMimeTypeFromExtension(extFromName)
                if (!guessed.isNullOrBlank()) mime = guessed
            }
            if (displayName.isBlank()) {
                val ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(mime)?.ifBlank { "bin" } ?: "bin"
                displayName = "shared_${SimpleDateFormat("MMdd_HHmmss", Locale.US).format(Date())}.$ext"
            }

            val kind = detectKind(displayName, mime)
            val safeName = displayName.replace(Regex("[^a-zA-Z0-9._-]"), "_").takeLast(64).ifBlank { "file.bin" }
            val ts = System.currentTimeMillis()
            val outFile = File(vaultDir(app), "${ts}_$safeName")

            var totalCopied = 0L
            cr.openInputStream(uri)?.use { input ->
                outFile.outputStream().use { out ->
                    val buf = ByteArray(16384)
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        totalCopied += n
                        if (totalCopied > MAX_COPY_BYTES) break
                        out.write(buf, 0, n)
                    }
                }
            } ?: return null

            if (totalCopied <= 0L) {
                outFile.delete()
                return null
            }

            val preview = extractPreview(outFile, kind)
            val timeLabel = SimpleDateFormat("dd MMM, HH:mm", Locale.getDefault()).format(Date(ts))
            val item = SharedFileItem(
                id = ts.toString(),
                name = displayName,
                mimeType = mime.ifBlank { defaultMimeForKind(kind) },
                kind = kind,
                localPath = outFile.absolutePath,
                sizeBytes = totalCopied,
                timestamp = ts,
                timeLabel = timeLabel,
                extractedPreview = preview
            )

            val updated = (listOf(item) + filesFlow.value).toMutableList()
            while (updated.size > MAX_ITEMS) {
                val old = updated.removeAt(updated.lastIndex)
                try { File(old.localPath).delete() } catch (_: Exception) {}
            }
            filesFlow.value = updated
            activeFileFlow.value = item
            activeBatchFlow.value = listOf(item)
            chipVisibleFlow.value = true
            persistIndex(app, updated)
            recordFileInLongTermMemory(app, item)
            MeeraDebugLog.log("VAULT", "Saved [$kind] $displayName (${totalCopied / 1024} KB)")
            item
        } catch (e: Exception) {
            MeeraDebugLog.log("VAULT", "ingest error: ${e.message}")
            null
        }
    }

    private fun detectKind(name: String, mime: String): String {
        val low = name.lowercase(Locale.ROOT)
        val m = mime.lowercase(Locale.ROOT)
        return when {
            m.startsWith("image/") || low.endsWith(".jpg") || low.endsWith(".jpeg") || low.endsWith(".png") || low.endsWith(".webp") -> "IMAGE"
            m == "application/pdf" || low.endsWith(".pdf") -> "PDF"
            low.endsWith(".xlsx") || low.endsWith(".csv") || m.contains("spreadsheet") || m.contains("excel") || m == "text/csv" -> "EXCEL"
            low.endsWith(".docx") || m.contains("wordprocessingml") || m.contains("msword") -> "WORD"
            m.startsWith("text/") || low.endsWith(".txt") || low.endsWith(".md") || low.endsWith(".json") || low.endsWith(".xml") || low.endsWith(".py") || low.endsWith(".kt") -> "TEXT"
            else -> "OTHER"
        }
    }

    private fun defaultMimeForKind(kind: String): String = when (kind) {
        "IMAGE" -> "image/jpeg"
        "PDF" -> "application/pdf"
        "EXCEL" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
        "WORD" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        "TEXT" -> "text/plain"
        else -> "*/*"
    }

    private fun extractPreview(file: File, kind: String): String {
        return try {
            when (kind) {
                "IMAGE" -> {
                    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeFile(file.absolutePath, opts)
                    "Image ${opts.outWidth}x${opts.outHeight} (${file.length() / 1024} KB)"
                }
                "PDF" -> "PDF Document (${file.length() / 1024} KB)"
                "EXCEL" -> if (file.name.lowercase(Locale.ROOT).endsWith(".csv")) file.readText(Charsets.UTF_8).take(1600) else extractXlsxText(file, 1600)
                "WORD" -> extractDocxText(file, 1600)
                "TEXT" -> file.readText(Charsets.UTF_8).take(1600)
                else -> "File (${file.length() / 1024} KB)"
            }
        } catch (_: Exception) {
            "File (${file.length() / 1024} KB)"
        }
    }

    fun extractFullText(item: SharedFileItem, maxChars: Int = 28000): String {
        val f = File(item.localPath)
        if (!f.exists()) return ""
        return try {
            when (item.kind) {
                "EXCEL" -> if (f.name.lowercase(Locale.ROOT).endsWith(".csv")) f.readText(Charsets.UTF_8).take(maxChars) else extractXlsxText(f, maxChars)
                "WORD" -> extractDocxText(f, maxChars)
                "TEXT" -> f.readText(Charsets.UTF_8).take(maxChars)
                else -> item.extractedPreview
            }
        } catch (_: Exception) {
            item.extractedPreview
        }
    }

    private fun extractXlsxText(file: File, maxChars: Int): String {
        val entries = LinkedHashMap<String, ByteArray>()
        ZipInputStream(file.inputStream().buffered()).use { zis ->
            var e = zis.nextEntry
            while (e != null) {
                val n = e.name
                if (!e.isDirectory && (n == "xl/workbook.xml" || n == "xl/sharedStrings.xml" || (n.startsWith("xl/worksheets/sheet") && n.endsWith(".xml")))) {
                    val bos = ByteArrayOutputStream()
                    val buf = ByteArray(8192)
                    var tot = 0
                    while (true) {
                        val r = zis.read(buf)
                        if (r <= 0) break
                        tot += r
                        if (tot > 3 * 1024 * 1024) break
                        bos.write(buf, 0, r)
                    }
                    entries[n] = bos.toByteArray()
                }
                zis.closeEntry()
                e = zis.nextEntry
            }
        }
        val sharedStrings = mutableListOf<String>()
        entries["xl/sharedStrings.xml"]?.let { bytes ->
            val p = Xml.newPullParser()
            p.setInput(ByteArrayInputStream(bytes), "UTF-8")
            var inSi = false
            val cur = StringBuilder()
            var ev = p.eventType
            while (ev != XmlPullParser.END_DOCUMENT) {
                when (ev) {
                    XmlPullParser.START_TAG -> {
                        if (p.name == "si") { inSi = true; cur.setLength(0) }
                        else if (inSi && p.name == "t") cur.append(p.nextText())
                    }
                    XmlPullParser.END_TAG -> {
                        if (p.name == "si") { sharedStrings.add(cur.toString()); inSi = false }
                    }
                }
                ev = p.next()
            }
        }
        val realSheetNames = mutableListOf<String>()
        entries["xl/workbook.xml"]?.let { wbBytes ->
            val wbXml = String(wbBytes, Charsets.UTF_8)
            Regex("<sheet\\b[^>]*name=\"([^\"]+)\"").findAll(wbXml).forEach { m ->
                realSheetNames.add(m.groupValues[1])
            }
        }
        val sortedSheetKeys = entries.keys
            .filter { it.startsWith("xl/worksheets/sheet") }
            .sortedBy { Regex("sheet(\\d+)\\.xml", RegexOption.IGNORE_CASE).find(it)?.groupValues?.get(1)?.toIntOrNull() ?: 999 }
            .take(10)
        val sb = StringBuilder()
        for ((sIdx, sheetKey) in sortedSheetKeys.withIndex()) {
            val bytes = entries[sheetKey] ?: continue
            val tabTitle = realSheetNames.getOrNull(sIdx) ?: sheetKey.substringAfterLast("/").removeSuffix(".xml")
            sb.append("=== Sheet: ").append(tabTitle).append(" ===\n")
            fun colIndexFromCellRef(ref: String): Int {
                var idx = 0
                for (ch in ref) {
                    if (ch in 'A'..'Z') idx = idx * 26 + (ch.code - 'A'.code + 1)
                    else if (ch in 'a'..'z') idx = idx * 26 + (ch.uppercaseChar().code - 'A'.code + 1)
                    else break
                }
                return idx - 1
            }
            val p = Xml.newPullParser()
            p.setInput(ByteArrayInputStream(bytes), "UTF-8")
            val rowCells = mutableListOf<String>()
            var curRowNum = 0
            var cellRef = ""
            var cellType = ""
            var cellVal = ""
            var cellFormula = ""
            var ev = p.eventType
            while (ev != XmlPullParser.END_DOCUMENT && sb.length < maxChars) {
                when (ev) {
                    XmlPullParser.START_TAG -> when (p.name) {
                        "row" -> {
                            rowCells.clear()
                            curRowNum = p.getAttributeValue(null, "r")?.toIntOrNull() ?: (curRowNum + 1)
                        }
                        "c" -> {
                            cellRef = p.getAttributeValue(null, "r").orEmpty()
                            cellType = p.getAttributeValue(null, "t").orEmpty()
                            cellVal = ""
                            cellFormula = ""
                        }
                        "f" -> cellFormula = p.nextText().trim()
                        "v" -> {
                            val rawV = p.nextText()
                            cellVal = if (cellType == "s") sharedStrings.getOrElse(rawV.toIntOrNull() ?: -1) { rawV } else rawV
                        }
                        "t" -> if (cellType == "inlineStr") cellVal += p.nextText()
                    }
                    XmlPullParser.END_TAG -> when (p.name) {
                        "c" -> {
                            val colIdx = colIndexFromCellRef(cellRef)
                            val display = if (cellFormula.isNotBlank()) {
                                val cleanF = cellFormula.removePrefix("_xlfn.")
                                if (cellVal.isNotBlank()) "=$cleanF [$cellVal]" else "=$cleanF"
                            } else cellVal.trim()
                            if (colIdx >= 0) {
                                while (rowCells.size < colIdx) rowCells.add("")
                                if (colIdx == rowCells.size) rowCells.add(display) else rowCells[colIdx] = display
                            } else {
                                rowCells.add(display)
                            }
                        }
                        "row" -> {
                            if (rowCells.any { it.isNotBlank() }) {
                                sb.append("R").append(curRowNum).append(": ").append(rowCells.joinToString(" | ")).append("\n")
                            }
                        }
                    }
                }
                ev = p.next()
            }
            sb.append("\n")
        }
        return sb.toString().trim().take(maxChars)
    }

    private fun extractDocxText(file: File, maxChars: Int): String {
        var docBytes: ByteArray? = null
        ZipInputStream(file.inputStream().buffered()).use { zis ->
            var e = zis.nextEntry
            while (e != null) {
                if (e.name == "word/document.xml") { docBytes = zis.readBytes(); break }
                zis.closeEntry()
                e = zis.nextEntry
            }
        }
        val bytes = docBytes ?: return ""
        val sb = StringBuilder()
        val p = Xml.newPullParser()
        p.setInput(ByteArrayInputStream(bytes), "UTF-8")
        var ev = p.eventType
        while (ev != XmlPullParser.END_DOCUMENT && sb.length < maxChars) {
            when (ev) {
                XmlPullParser.START_TAG -> {
                    val tag = p.name.substringAfter(":")
                    if (tag == "t") sb.append(p.nextText())
                    else if (tag == "tab") sb.append("\t")
                    else if (tag == "br") sb.append("\n")
                }
                XmlPullParser.END_TAG -> if (p.name.substringAfter(":") == "p") sb.append("\n")
            }
            ev = p.next()
        }
        return sb.toString().trim().take(maxChars)
    }

    fun getShareUri(ctx: Context, item: SharedFileItem, grantPackage: String? = null): Uri? {
        val f = File(item.localPath)
        if (!f.exists()) return null
        return try {
            val app = ctx.applicationContext
            val cleanName = item.name
                .replace(Regex("^\\d{10,14}_"), "")
                .replace(Regex("[/\\\\:*?\"<>|]"), "_")
                .trim()
                .ifBlank { f.name }
            val shareFile = try {
                val cleanDir = File(app.cacheDir, "share_clean").apply { if (!exists()) mkdirs() }
                val cutoff = System.currentTimeMillis() - 30 * 60_000L
                cleanDir.listFiles()?.forEach { old ->
                    if (old.lastModified() < cutoff && !old.name.equals(cleanName, ignoreCase = true)) {
                        try { old.delete() } catch (_: Exception) {}
                    }
                }
                val staged = File(cleanDir, cleanName)
                f.copyTo(staged, overwrite = true)
                staged
            } catch (_: Exception) {
                f
            }
            val u = FileProvider.getUriForFile(app, "${app.packageName}.fileprovider", shareFile)
            if (!grantPackage.isNullOrBlank()) {
                try { app.grantUriPermission(grantPackage, u, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
            }
            u
        } catch (e: Exception) {
            MeeraDebugLog.log("VAULT", "FileProvider URI error: ${e.message}")
            null
        }
    }

    fun findFile(ctx: Context, query: String = "", strict: Boolean = false): SharedFileItem? {
        ensureLoaded(ctx)
        val list = filesFlow.value
        if (list.isEmpty()) return null
        val q = query.trim().lowercase(Locale.ROOT)
        val active = activeFileFlow.value
        if (q.isBlank() || q in listOf("latest", "recent", "active", "shared", "current", "file", "फाइल", "फ़ाइल", "abhi", "अभी", "ye", "yeh", "यह")) {
            return active ?: list.first()
        }
        val clean = q.replace(Regex("(?:फाइल|फ़ाइल|file|wali|wala|वाली|वाला|shared|शेयर)"), "").trim()
        if (clean.isNotBlank()) {
            list.firstOrNull { it.name.lowercase(Locale.ROOT) == clean || it.name.lowercase(Locale.ROOT).contains(clean) }?.let { return it }
            val cleanNoExt = clean.substringBeforeLast('.').trim()
            if (cleanNoExt.length >= 4) {
                list.firstOrNull { it.name.lowercase(Locale.ROOT).contains(cleanNoExt) }?.let { return it }
            }
        }
        val isPhotoWord = q.contains("photo") || q.contains("image") || q.contains("pic") || q.contains("फोटो") || q.contains("इमेज") || q.contains("तस्वीर")
        if (isPhotoWord) {
            if (!strict || MeeraGalleryFinder.isGenericImageQuery(q)) {
                return if (active?.kind == "IMAGE") active else list.firstOrNull { it.kind == "IMAGE" }
            }
            return null
        }
        if (q.contains("excel") || q.contains("xlsx") || q.contains("sheet") || q.contains("csv") || q.contains("एक्सेल")) {
            return if (active?.kind == "EXCEL") active else list.firstOrNull { it.kind == "EXCEL" }
        }
        if (q.contains("pdf") || q.contains("पीडीएफ")) {
            return if (active?.kind == "PDF") active else list.firstOrNull { it.kind == "PDF" }
        }
        if (q.contains("word") || q.contains("docx") || q.contains("doc") || q.contains("डॉक")) {
            return if (active?.kind == "WORD") active else list.firstOrNull { it.kind == "WORD" }
        }
        return if (strict) null else (active ?: list.first())
    }

    fun compressImageForLiveOrGemini(item: SharedFileItem, maxDim: Int = 1400): ByteArray? {
        if (item.kind != "IMAGE") return null
        val f = File(item.localPath)
        if (!f.exists()) return null
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(f.absolutePath, bounds)
            var sample = 1
            while (bounds.outWidth / sample > maxDim || bounds.outHeight / sample > maxDim) sample *= 2
            val bmp = BitmapFactory.decodeFile(f.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
            val bos = ByteArrayOutputStream()
            bmp.compress(Bitmap.CompressFormat.JPEG, 92, bos)
            bmp.recycle()
            bos.toByteArray()
        } catch (_: Exception) { null }
    }

    fun nativeOfficeMimeFor(item: SharedFileItem): String? {
        val ext = item.name.substringAfterLast('.', "").lowercase(Locale.ROOT)
        return when (ext) {
            "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
            "xls" -> "application/vnd.ms-excel"
            "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
            "doc" -> "application/msword"
            "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
            "ppt" -> "application/vnd.ms-powerpoint"
            "ods" -> "application/vnd.oasis.opendocument.spreadsheet"
            "odt" -> "application/vnd.oasis.opendocument.text"
            "odp" -> "application/vnd.oasis.opendocument.presentation"
            else -> null
        }
    }

    fun readNativeOfficeBytes(item: SharedFileItem, maxBytes: Long = 14L * 1024L * 1024L): Pair<String, ByteArray>? {
        val mime = nativeOfficeMimeFor(item) ?: return null
        val f = File(item.localPath)
        if (!f.exists() || f.length() !in 1L..maxBytes) return null
        return try {
            mime to f.readBytes()
        } catch (_: Exception) {
            null
        }
    }

    private fun executeVaultGeminiWithFallback(
        apiKey: String,
        primaryParts: JSONArray,
        fallbackPartsProvider: (() -> JSONArray?)? = null
    ): String {
        val apiHost = "generativelanguage." + "googleapis" + ".com"
        val primaryBody = JSONObject().put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", primaryParts)))
        var fallbackBody: JSONObject? = null
        var lastErr = ""

        fun runCall(model: String, body: JSONObject): Pair<String?, Int> {
            val req = Request.Builder()
                .url("https://$apiHost/v1beta/models/$model:generateContent")
                .header("x-goog-api-key", apiKey)
                .post(body.toString().toRequestBody("application/json".toMediaType()))
                .build()
            http.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    val j = JSONObject(resp.body!!.string())
                    val outParts = j.optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts")
                    val sb = StringBuilder()
                    if (outParts != null) for (i in 0 until outParts.length()) sb.append(outParts.optJSONObject(i)?.optString("text", "") ?: "")
                    val txt = sb.toString().trim()
                    if (txt.isNotBlank()) return txt to resp.code
                }
                return null to resp.code
            }
        }

        for (model in listOf("gemini-helium", "gemini-3.8-flash", "gemini-4-hydrogen", "gemini-flash-lite-latest")) {
            try {
                val (ans, code) = runCall(model, primaryBody)
                if (!ans.isNullOrBlank()) return ans
                lastErr = "HTTP $code"
                if (code == 400 && fallbackPartsProvider != null) {
                    if (fallbackBody == null) {
                        val fbParts = fallbackPartsProvider()
                        if (fbParts != null) {
                            fallbackBody = JSONObject().put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", fbParts)))
                        }
                    }
                    fallbackBody?.let { fb ->
                        MeeraDebugLog.log("VAULT", "Native Office HTTP 400 on $model -> retrying with extracted text fallback")
                        val (fbAns, fbCode) = runCall(model, fb)
                        if (!fbAns.isNullOrBlank()) return fbAns
                        lastErr = "HTTP $fbCode"
                    }
                }
            } catch (e: Exception) {
                lastErr = e.message ?: "error"
            }
        }
        return "फ़ाइल पढ़ने में दिक्कत आई ($lastErr)।"
    }

    fun analyzeFileWithGemini(ctx: Context, item: SharedFileItem, question: String): String {
        val apiKey = Prefs(ctx).getTaskApiKey()
        if (apiKey.isBlank()) return "पहले Gemini API Key डालें ताकि मैं इस फ़ाइल को पढ़ सकूँ।"
        val prompt = question.trim().ifBlank { "इस फ़ाइल को ध्यान से पढ़ो और मुख्य जानकारी आसान Hinglish में समझाओ।" }
        val parts = JSONArray()
        var fallbackProvider: (() -> JSONArray?)? = null

        when (item.kind) {
            "IMAGE" -> {
                val jpg = compressImageForLiveOrGemini(item) ?: return "यह इमेज फ़ाइल पढ़ी नहीं जा सकी।"
                parts.put(JSONObject().put("inlineData", JSONObject().put("mimeType", "image/jpeg").put("data", b64(jpg))))
                parts.put(JSONObject().put("text", "User shared image '${item.name}'. Answer clearly in natural Hinglish:\n$prompt"))
            }
            "PDF" -> {
                val f = File(item.localPath)
                if (!f.exists() || f.length() > 14L * 1024L * 1024L) return "PDF फ़ाइल बहुत बड़ी है या उपलब्ध नहीं है (अधिकतम 14 MB)।"
                parts.put(JSONObject().put("inlineData", JSONObject().put("mimeType", "application/pdf").put("data", b64(f.readBytes()))))
                parts.put(JSONObject().put("text", "User shared PDF '${item.name}'. Answer clearly in natural Hinglish:\n$prompt"))
            }
            else -> {
                val nativeOffice = readNativeOfficeBytes(item)
                if (nativeOffice != null) {
                    val (officeMime, officeBytes) = nativeOffice
                    MeeraDebugLog.log("VAULT", "Native Office inline upload: ${item.name} ($officeMime, ${officeBytes.size / 1024} KB)")
                    parts.put(JSONObject().put("inlineData", JSONObject().put("mimeType", officeMime).put("data", b64(officeBytes))))
                    parts.put(JSONObject().put("text", "User shared native Office document '${item.name}' (${item.kind}). Inspect ALL sheets, formulas, tables, charts, and visual layout accurately, and answer clearly in natural Hinglish:\n$prompt"))
                    fallbackProvider = {
                        val content = extractFullText(item, 28000)
                        if (content.isBlank()) null else JSONArray().put(
                            JSONObject().put("text", "User shared file '${item.name}' (${item.kind}).\n\n=== CONTENT ===\n$content\n\n=== QUESTION ===\n$prompt\n\nAnswer clearly in natural Hinglish.")
                        )
                    }
                } else {
                    val content = extractFullText(item, 28000)
                    if (content.isBlank()) return "फ़ाइल '${item.name}' से टेक्स्ट नहीं निकल पाया।"
                    parts.put(JSONObject().put("text", "User shared file '${item.name}' (${item.kind}).\n\n=== CONTENT ===\n$content\n\n=== QUESTION ===\n$prompt\n\nAnswer clearly in natural Hinglish."))
                }
            }
        }
        return executeVaultGeminiWithFallback(apiKey, parts, fallbackProvider)
    }

    fun resolveTargetFilesForQuery(ctx: Context, query: String, chipVisible: Boolean): List<SharedFileItem> {
        ensureLoaded(ctx)
        val all = filesFlow.value
        if (all.isEmpty()) return emptyList()
        val low = query.lowercase(Locale.ROOT)

        val wantsImage = listOf("इमेज", "फोटो", "फ़ोटो", "तस्वीर", "पिक", "रजिस्टर", "पर्ची", "बिल", "image", "photo", "pic", "picture", "screenshot").any { low.contains(it) }
        val wantsPdf = listOf("पीडीएफ", "pdf").any { low.contains(it) }
        val wantsExcelDoc = listOf("एक्सेल", "एक्सल", "शीट", "excel", "xlsx", "sheet").any { low.contains(it) }
        val wantsFileGeneric = wantsImage || wantsPdf || wantsExcelDoc || listOf(
            "फ़ाइल", "फाइल", "फाइलें", "फ़ाइलें", "डॉक्यूमेंट", "ड्रॉअर", "वॉल्ट", "अपलोड", "शेयर की", "अटैच",
            "file", "files", "document", "vault", "drawer", "upload", "attached", "shared"
        ).any { low.contains(it) }

        val requestedCount = when {
            listOf("दोनों", "दो ", "2 ", "both", "two ").any { low.contains(it) } -> 2
            listOf("तीनों", "तीन ", "3 ", "three ").any { low.contains(it) } -> 3
            listOf("चारों", "चार ", "4 ", "four ").any { low.contains(it) } -> 4
            listOf("पाँच", "पांच", "5 ", "five ").any { low.contains(it) } -> 5
            listOf("सभी", "सारी", "सब ", "all ").any { low.contains(it) } && wantsFileGeneric -> 6
            else -> 0
        }

        // 1. Direct filename mention in Vault always wins (works even when screen chip is dismissed!)
        val namedMatches = all.filter { item ->
            val base = item.name.substringBeforeLast('.').lowercase(Locale.ROOT)
            low.contains(item.name.lowercase(Locale.ROOT)) || (base.length >= 5 && low.contains(base))
        }
        if (namedMatches.isNotEmpty()) return namedMatches.take(6)

        val batch = activeBatchFlow.value.filter { b -> all.any { it.id == b.id } }

        // 2. If screen chip is visible, use the full active batch (or expand to requestedCount if user asked for more)
        if (chipVisible) {
            if (requestedCount > batch.size) {
                val pool = when {
                    wantsImage -> all.filter { it.kind == "IMAGE" }.ifEmpty { all }
                    wantsPdf -> all.filter { it.kind == "PDF" }.ifEmpty { all }
                    else -> all
                }
                return pool.take(requestedCount)
            }
            return batch.ifEmpty { listOfNotNull(activeFileFlow.value ?: all.firstOrNull()) }
        }

        // 3. Chip is dismissed: STILL resolve from Vault whenever user mentions files/images/Excel-from-upload!
        val explicitVaultRecall = wantsFileGeneric && (
            requestedCount > 0 ||
                listOf(
                    "अभी", "पिछल", "जो ", "उस ", "उन ", "इन ", "मेरी", "मेरे", "बना", "पढ़", "देख", "चेक", "बता", "निकाल", "मिलाकर",
                    "recent", "latest", "last", "uploaded", "shared", "vault", "drawer", "create", "make", "read", "analyze", "combine"
                ).any { low.contains(it) }
            )
        if (!explicitVaultRecall) return emptyList()

        if (requestedCount > 0) {
            if (batch.size >= requestedCount && (!wantsImage || batch.all { it.kind == "IMAGE" })) {
                return batch.take(requestedCount)
            }
            val pool = when {
                wantsImage -> all.filter { it.kind == "IMAGE" }.ifEmpty { all }
                wantsPdf -> all.filter { it.kind == "PDF" }.ifEmpty { all }
                else -> all
            }
            return pool.take(requestedCount)
        }

        if (batch.isNotEmpty() && (!wantsImage || batch.any { it.kind == "IMAGE" })) {
            return if (wantsImage) batch.filter { it.kind == "IMAGE" }.ifEmpty { batch } else batch
        }
        val fallbackPool = when {
            wantsImage -> all.filter { it.kind == "IMAGE" }.ifEmpty { all }
            wantsPdf -> all.filter { it.kind == "PDF" }.ifEmpty { all }
            else -> all
        }
        return fallbackPool.take(1)
    }

    fun analyzeFilesWithGemini(ctx: Context, items: List<SharedFileItem>, question: String): String {
        val unique = items.distinctBy { it.id }.take(6)
        if (unique.isEmpty()) return "कोई फ़ाइल नहीं मिली।"
        if (unique.size == 1) return analyzeFileWithGemini(ctx, unique.first(), question)

        val apiKey = Prefs(ctx).getTaskApiKey()
        if (apiKey.isBlank()) return "पहले Gemini API Key डालें ताकि मैं इन फ़ाइलों को पढ़ सकूँ।"
        val prompt = question.trim().ifBlank { "इन सभी फ़ाइलों को ध्यान से पढ़ो और मुख्य जानकारी आसान बोलचाल की Hinglish में समझाओ।" }
        val namesSummary = unique.joinToString(", ") { it.name }
        var usedNativeOffice = false

        fun buildBatchParts(allowNativeOffice: Boolean): Pair<JSONArray, Int> {
            val arr = JSONArray()
            var count = 0
            var totalBinBytes = 0L
            unique.forEachIndexed { idx, item ->
                when (item.kind) {
                    "IMAGE" -> {
                        val jpg = compressImageForLiveOrGemini(item, 1600)
                        if (jpg != null) {
                            arr.put(JSONObject().put("text", "=== FILE ${idx + 1} OF ${unique.size}: '${item.name}' (IMAGE) ==="))
                            arr.put(JSONObject().put("inlineData", JSONObject().put("mimeType", "image/jpeg").put("data", b64(jpg))))
                            count++
                        }
                    }
                    "PDF" -> {
                        val f = File(item.localPath)
                        if (f.exists() && totalBinBytes + f.length() <= 14L * 1024L * 1024L) {
                            totalBinBytes += f.length()
                            arr.put(JSONObject().put("text", "=== FILE ${idx + 1} OF ${unique.size}: '${item.name}' (PDF) ==="))
                            arr.put(JSONObject().put("inlineData", JSONObject().put("mimeType", "application/pdf").put("data", b64(f.readBytes()))))
                            count++
                        }
                    }
                    else -> {
                        val remaining = (14L * 1024L * 1024L - totalBinBytes).coerceAtLeast(0L)
                        val nativeOffice = if (allowNativeOffice && remaining > 0L) readNativeOfficeBytes(item, remaining) else null
                        if (nativeOffice != null) {
                            totalBinBytes += nativeOffice.second.size.toLong()
                            usedNativeOffice = true
                            arr.put(JSONObject().put("text", "=== FILE ${idx + 1} OF ${unique.size}: '${item.name}' (${item.kind} — NATIVE OFFICE) ==="))
                            arr.put(JSONObject().put("inlineData", JSONObject().put("mimeType", nativeOffice.first).put("data", b64(nativeOffice.second))))
                            count++
                        } else {
                            val content = extractFullText(item, 14000)
                            if (content.isNotBlank()) {
                                arr.put(JSONObject().put("text", "=== FILE ${idx + 1} OF ${unique.size}: '${item.name}' (${item.kind}) ===\n$content"))
                                count++
                            }
                        }
                    }
                }
            }
            if (count > 0) {
                arr.put(JSONObject().put("text", "User shared $count files together ($namesSummary). Examine ALL $count files carefully (including all sheets, formulas, charts, and visual layouts — never ignore any file!) and answer naturally in warm Hinglish:\n$prompt"))
            }
            return arr to count
        }

        val (primaryParts, attachedCount) = buildBatchParts(allowNativeOffice = true)
        if (attachedCount == 0) return "इन फ़ाइलों को पढ़ा नहीं जा सका।"
        val fallbackProvider: (() -> JSONArray?)? = if (usedNativeOffice) {
            {
                val (fbArr, fbCount) = buildBatchParts(allowNativeOffice = false)
                if (fbCount > 0) fbArr else null
            }
        } else null
        return executeVaultGeminiWithFallback(apiKey, primaryParts, fallbackProvider)
    }

    fun getVaultSummaryForPrompt(ctx: Context): String {
        ensureLoaded(ctx)
        val list = filesFlow.value
        if (list.isEmpty()) return ""
        val active = activeFileFlow.value ?: list.first()
        val batch = activeBatchFlow.value.filter { b -> list.any { it.id == b.id } }
        val sb = StringBuilder("\n[SHARED FILE VAULT — ALWAYS ACCESSIBLE EVEN IF SCREEN CHIP IS DISMISSED (${list.size} files total)]:\n")
        if (batch.size > 1) {
            sb.append("- ACTIVE UPLOAD BATCH (${batch.size} files): ${batch.joinToString(", ") { "'${it.name}' [${it.kind}]" }}\n")
        } else {
            val actFp = if (active.kind == "EXCEL" && active.extractedPreview.isNotBlank()) " -> ${active.extractedPreview.take(160)}" else ""
            sb.append("- LATEST ACTIVE FILE: '${active.name}' [${active.kind}] (${active.timeLabel})$actFp\n")
        }
        if (list.size > 1) {
            sb.append("- ALL RECENT VAULT FILES:\n")
            list.take(8).forEach { f ->
                val fp = if (f.kind == "EXCEL" && f.extractedPreview.isNotBlank()) " -> ${f.extractedPreview.take(140)}" else ""
                sb.append("  * '${f.name}' [${f.kind}] (${f.timeLabel})$fp\n")
            }
        }
        return sb.toString().trimEnd()
    }
}
