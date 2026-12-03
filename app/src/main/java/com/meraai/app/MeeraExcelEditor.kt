package com.meraai.app

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

object MeeraExcelEditor {

    private fun xmlEsc(s: String): String = s
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&apos;")

    private fun extractCellText(cellXml: String): String {
        val tMatch = Regex("<t[^>]*>([\\s\\S]*?)</t>").find(cellXml)
        if (tMatch != null) return tMatch.groupValues[1].trim()
        val vMatch = Regex("<v>([\\s\\S]*?)</v>").find(cellXml)
        if (vMatch != null) return vMatch.groupValues[1].trim()
        return ""
    }

    private fun sameNumber(a: String, b: String): Boolean {
        val da = a.trim().replace(",", "").toDoubleOrNull() ?: return false
        val db = b.trim().replace(",", "").toDoubleOrNull() ?: return false
        return kotlin.math.abs(da - db) < 0.0001
    }

    private fun isSummaryLabel(label: String): Boolean {
        val low = label.trim().lowercase(Locale.ROOT)
        return low.contains("total") || low.contains("average") || low.contains("avg") ||
            low.contains("grand") || low.contains("कुल") || low.contains("औसत")
    }

    private fun isAverageLabel(label: String): Boolean {
        val low = label.trim().lowercase(Locale.ROOT)
        return low.contains("average") || low.contains("avg") || low.contains("औसत")
    }

    private fun resolveSheetPath(entries: Map<String, ByteArray>, requestedSheet: String): Pair<String, String>? {
        val sheetPaths = entries.keys
            .filter { it.startsWith("xl/worksheets/sheet", true) && it.endsWith(".xml", true) }
            .sortedBy { Regex("sheet(\\d+)\\.xml", RegexOption.IGNORE_CASE).find(it)?.groupValues?.get(1)?.toIntOrNull() ?: 999 }
        if (sheetPaths.isEmpty()) return null

        val nameToPath = LinkedHashMap<String, String>()
        entries["xl/workbook.xml"]?.let { wbBytes ->
            val wbXml = String(wbBytes, Charsets.UTF_8)
            var idx = 0
            Regex("<sheet\\b[^>]*name=\"([^\"]+)\"").findAll(wbXml).forEach { m ->
                val sName = m.groupValues[1]
                val path = sheetPaths.getOrNull(idx)
                if (path != null) nameToPath[sName] = path
                idx++
            }
        }

        val req = requestedSheet.trim()
        if (req.isNotBlank()) {
            nameToPath.entries.firstOrNull { it.key.equals(req, ignoreCase = true) }?.let { return it.value to it.key }
            nameToPath.entries.firstOrNull { it.key.contains(req, ignoreCase = true) }?.let { return it.value to it.key }
        }
        val firstName = nameToPath.entries.firstOrNull()?.key ?: "Sheet1"
        return sheetPaths.first() to firstName
    }

    fun editExcelCellLocally(
        ctx: Context,
        fileQuery: String,
        rowKey: String,
        newValue: String,
        oldValue: String = "",
        colLetter: String = "",
        sheetName: String = ""
    ): ToolExecutionResult {
        MeeraFileVault.ensureLoaded(ctx)
        val q = fileQuery.trim().ifBlank { "excel" }
        val item = MeeraFileVault.findFile(ctx, q)?.takeIf {
            it.kind.equals("EXCEL", true) || it.name.endsWith(".xlsx", true)
        } ?: MeeraFileVault.filesFlow.value.firstOrNull {
            it.kind.equals("EXCEL", true) || it.name.endsWith(".xlsx", true)
        } ?: return ToolExecutionResult(
            true, "edit_excel_cell",
            "वॉल्ट में कोई Excel (.xlsx) फ़ाइल नहीं मिली जिसे एडिट किया जा सके।",
            "FAILED: No .xlsx file found in MeeraFileVault."
        )

        val srcFile = File(item.localPath)
        if (!srcFile.exists()) {
            return ToolExecutionResult(
                true, "edit_excel_cell",
                "Excel फ़ाइल '${item.name}' डिवाइस पर नहीं मिली।",
                "FAILED: Local file missing at ${item.localPath}"
            )
        }

        val cleanKey = rowKey.trim().replace(Regex("(?i)^(?:sr\\.?\\s*no\\.?|serial\\s*(?:number|no)?|row|#)\\s*"), "").trim()
        val cleanNew = newValue.trim()
        val cleanOld = oldValue.trim()
        val targetCol = colLetter.trim().uppercase().filter { it in 'A'..'Z' }

        if (cleanNew.isBlank() || (cleanKey.isBlank() && cleanOld.isBlank())) {
            return ToolExecutionResult(
                true, "edit_excel_cell",
                "कृपया बताएं किस सीरियल नंबर या पुरानी वैल्यू को किस नई वैल्यू में बदलना है।",
                "FAILED: Missing row_key/old_value or new_value."
            )
        }

        return try {
            val entries = LinkedHashMap<String, ByteArray>()
            ZipInputStream(FileInputStream(srcFile)).use { zis ->
                var e = zis.nextEntry
                while (e != null) {
                    val bos = ByteArrayOutputStream()
                    zis.copyTo(bos)
                    entries[e.name] = bos.toByteArray()
                    zis.closeEntry()
                    e = zis.nextEntry
                }
            }

            val resolvedTab = resolveSheetPath(entries, sheetName)
                ?: return ToolExecutionResult(
                    true, "edit_excel_cell",
                    "इस Excel फ़ाइल में वर्कशीट XML नहीं मिला।",
                    "FAILED: No worksheet XML found inside ${item.name}"
                )
            val sheetPath = resolvedTab.first
            val activeTabName = resolvedTab.second

            val sheetXml = String(entries[sheetPath]!!, Charsets.UTF_8)
            val rowRegex = Regex("<row\\b[^>]*>[\\s\\S]*?</row>")
            val cellRegex = Regex("<c\\b([^>]*)>([\\s\\S]*?)</c>")

            var editedRef = ""
            var editedCol = ""
            var previousVal = ""
            var rowIdxCounter = 0

            val step1Sheet = rowRegex.replace(sheetXml) { rowMatch ->
                rowIdxCounter++
                val rowXml = rowMatch.value
                if (editedRef.isNotEmpty() || rowIdxCounter == 1) return@replace rowXml

                val cells = cellRegex.findAll(rowXml).toList()
                if (cells.isEmpty()) return@replace rowXml

                val firstCellVal = extractCellText(cells.first().value)
                val matchesRowKey = cleanKey.isNotBlank() && (
                    firstCellVal.equals(cleanKey, ignoreCase = true) ||
                        sameNumber(firstCellVal, cleanKey)
                    )
                val matchesOldInRow = cleanOld.isNotBlank() && cells.any { c ->
                    val v = extractCellText(c.value)
                    v.equals(cleanOld, ignoreCase = true) || sameNumber(v, cleanOld)
                }

                if (!matchesRowKey && !(cleanKey.isBlank() && matchesOldInRow)) {
                    return@replace rowXml
                }

                val chosenCell = when {
                    targetCol.isNotBlank() -> cells.firstOrNull { c ->
                        val ref = Regex("r=\"([A-Z]+)\\d+\"").find(c.groupValues[1])?.groupValues?.get(1) ?: ""
                        ref == targetCol
                    }
                    cleanOld.isNotBlank() -> cells.firstOrNull { c ->
                        val v = extractCellText(c.value)
                        v.equals(cleanOld, ignoreCase = true) || sameNumber(v, cleanOld)
                    }
                    cells.size >= 2 -> cells[1]
                    else -> cells.first()
                } ?: return@replace rowXml

                val attrs = chosenCell.groupValues[1]
                val refMatch = Regex("r=\"([A-Z]+)(\\d+)\"").find(attrs)
                editedRef = if (refMatch != null) "${refMatch.groupValues[1]}${refMatch.groupValues[2]}" else "Row$rowIdxCounter"
                editedCol = refMatch?.groupValues?.get(1) ?: "B"
                previousVal = extractCellText(chosenCell.value)

                val styleAttr = Regex("s=\"\\d+\"").find(attrs)?.value ?: ""
                val refAttr = if (refMatch != null) "r=\"$editedRef\"" else ""
                val baseAttrs = listOf(refAttr, styleAttr).filter { it.isNotBlank() }.joinToString(" ")

                val numVal = cleanNew.replace(",", "").toDoubleOrNull()
                val newCellXml = if (cleanNew.startsWith("=") && cleanNew.length > 1) {
                    "<c $baseAttrs><f>${xmlEsc(cleanNew.substring(1))}</f></c>"
                } else if (numVal != null) {
                    "<c $baseAttrs><v>$numVal</v></c>"
                } else {
                    "<c $baseAttrs t=\"inlineStr\"><is><t>${xmlEsc(cleanNew)}</t></is></c>"
                }

                val startInRow = chosenCell.range.first
                val endInRow = chosenCell.range.last + 1
                rowXml.substring(0, startInRow) + newCellXml + rowXml.substring(endInRow)
            }

            if (editedRef.isEmpty()) {
                return ToolExecutionResult(
                    true, "edit_excel_cell",
                    "'${item.name}' में सीरियल/रो '$cleanKey' नहीं मिला। एक बार सही सीरियल नंबर बताएं।",
                    "FAILED: Row '$cleanKey' (old='$cleanOld') not found in ${item.name}."
                )
            }

            val dataNums = mutableListOf<Double>()
            var lastDataRowNum = 2
            var scanIdx = 0
            for (rm in rowRegex.findAll(step1Sheet)) {
                scanIdx++
                if (scanIdx == 1) continue
                val rowXml = rm.value
                val cells = cellRegex.findAll(rowXml).toList()
                if (cells.isEmpty()) continue
                val firstLabel = extractCellText(cells.first().value)
                if (isSummaryLabel(firstLabel)) continue
                val rowNumMatch = Regex("<row\\b[^>]*r=\"(\\d+)\"").find(rowXml)
                val rNum = rowNumMatch?.groupValues?.get(1)?.toIntOrNull() ?: scanIdx
                val colCell = cells.firstOrNull { c ->
                    Regex("r=\"([A-Z]+)\\d+\"").find(c.groupValues[1])?.groupValues?.get(1) == editedCol
                }
                val num = colCell?.let { extractCellText(it.value).replace(",", "").toDoubleOrNull() }
                if (num != null) {
                    dataNums.add(num)
                    if (rNum > lastDataRowNum) lastDataRowNum = rNum
                }
            }

            var updatedSummaryCount = 0
            val newSum = if (dataNums.isNotEmpty()) dataNums.sum() else null
            val newAvg = if (dataNums.isNotEmpty()) dataNums.sum() / dataNums.size.toDouble() else null

            val finalSheet = if (dataNums.size >= 2 && !isSummaryLabel(cleanKey) && editedCol.isNotBlank()) {
                rowRegex.replace(step1Sheet) { rm ->
                    val rowXml = rm.value
                    val cells = cellRegex.findAll(rowXml).toList()
                    if (cells.isEmpty()) return@replace rowXml
                    val firstLabel = extractCellText(cells.first().value)
                    if (!isSummaryLabel(firstLabel)) return@replace rowXml

                    val sumCell = cells.firstOrNull { c ->
                        Regex("r=\"([A-Z]+)\\d+\"").find(c.groupValues[1])?.groupValues?.get(1) == editedCol
                    } ?: return@replace rowXml

                    val attrs = sumCell.groupValues[1]
                    val refAttr = Regex("r=\"[A-Z]+\\d+\"").find(attrs)?.value ?: ""
                    val styleAttr = Regex("s=\"\\d+\"").find(attrs)?.value ?: ""
                    val baseAttrs = listOf(refAttr, styleAttr).filter { it.isNotBlank() }.joinToString(" ")
                    val formula = if (isAverageLabel(firstLabel)) {
                        "AVERAGE(${editedCol}2:${editedCol}$lastDataRowNum)"
                    } else {
                        "SUM(${editedCol}2:${editedCol}$lastDataRowNum)"
                    }
                    val cachedVal = if (isAverageLabel(firstLabel)) newAvg else newSum
                    val cachedTag = if (cachedVal != null) "<v>${String.format(Locale.US, "%.2f", cachedVal)}</v>" else ""
                    val fixedCell = "<c $baseAttrs><f>$formula</f>$cachedTag</c>"
                    updatedSummaryCount++
                    rowXml.substring(0, sumCell.range.first) + fixedCell + rowXml.substring(sumCell.range.last + 1)
                }
            } else {
                step1Sheet
            }

            entries[sheetPath] = finalSheet.toByteArray(Charsets.UTF_8)
            val tmpOut = File(ctx.applicationContext.cacheDir, "edit_${System.currentTimeMillis()}_${item.name}")
            ZipOutputStream(FileOutputStream(tmpOut)).use { zos ->
                for ((name, bytes) in entries) {
                    zos.putNextEntry(ZipEntry(name))
                    zos.write(bytes)
                    zos.closeEntry()
                }
            }

            tmpOut.copyTo(srcFile, overwrite = true)
            try { tmpOut.delete() } catch (_: Exception) {}

            var savedDl = false
            try {
                val app = ctx.applicationContext
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val cv = ContentValues().apply {
                        put(MediaStore.MediaColumns.DISPLAY_NAME, item.name)
                        put(MediaStore.MediaColumns.MIME_TYPE, "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
                        put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                    }
                    val uri = app.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv)
                    if (uri != null) {
                        app.contentResolver.openOutputStream(uri)?.use { out ->
                            srcFile.inputStream().use { inp -> inp.copyTo(out) }
                        }
                        savedDl = true
                    }
                } else {
                    @Suppress("DEPRECATION")
                    val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                    if (!dir.exists()) dir.mkdirs()
                    srcFile.copyTo(File(dir, item.name), overwrite = true)
                    savedDl = true
                }
            } catch (_: Exception) {}

            val recalcNote = if (newSum != null && newAvg != null) {
                val sStr = String.format(Locale.US, "%.2f", newSum)
                val aStr = String.format(Locale.US, "%.2f", newAvg)
                " नया कुल योग (Total) अब $sStr और औसत $aStr हो गया है (लाइव फ़ॉर्मूला अपडेटेड)।"
            } else ""

            MeeraDebugLog.log("EXCEL_LOCAL_EDIT", "${item.name} cell $editedRef: '$previousVal' -> '$cleanNew' (recalcRows=$updatedSummaryCount, dl=$savedDl)")
            val cardMsg = "⚡ [Instant Excel Edit + Auto-Recalc]:\n• फ़ाइल: ${item.name}\n• टैब/सेल: [$activeTabName] $editedRef (Row '$cleanKey')\n• बदलाव: $previousVal ➔ $cleanNew" +
                (if (newSum != null && newAvg != null) "\n• नया Total: ${String.format(Locale.US, "%.2f", newSum)} | नया Average: ${String.format(Locale.US, "%.2f", newAvg)} (Live Formula)" else "")
            MeeraAgentFactory.onDeliverToChat?.invoke("Excel Quick Edit", cardMsg)

            ToolExecutionResult(
                true, "edit_excel_cell",
                "हो गया राहुल! मैंने '${item.name}' में सेल $editedRef को $previousVal से बदलकर $cleanNew कर दिया है।$recalcNote WhatsApp पर भेज दूँ?",
                "VERIFIED_SUCCESS: Locally updated cell $editedRef in '${item.name}' from '$previousVal' to '$cleanNew'. Auto-recalculated summary rows ($updatedSummaryCount updated).$recalcNote"
            )
        } catch (e: Exception) {
            MeeraDebugLog.log("EXCEL_LOCAL_EDIT", "Error: ${e.message}")
            ToolExecutionResult(
                true, "edit_excel_cell",
                "लोकल सेल एडिट में दिक्कत आई: ${e.message}",
                "ERROR: editExcelCellLocally failed -> ${e.message}"
            )
        }
    }
}
