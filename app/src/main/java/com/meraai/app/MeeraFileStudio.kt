package com.meraai.app

import android.content.ContentValues
import android.content.Context
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

object MeeraFileStudio {
    private val http = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(55, TimeUnit.SECONDS)
        .build()

    private val hydrogenHttp = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .build()

    private data class AuditedTable(
        val rows: List<List<String>>,
        val dataRowCount: Int,
        val numericColIndices: Set<Int>,
        val serialColIndices: Set<Int>,
        val hasSummaryRow: Boolean,
        val auditNote: String,
        val decimalColIndices: Set<Int> = numericColIndices
    )

    private data class ExcelSheetSpec(
        val name: String,
        val table: AuditedTable
    )

    fun createOrEditFile(
        ctx: Context,
        outputFormat: String,
        instruction: String,
        fileQuery: String = "latest",
        fileTitle: String = ""
    ): ToolExecutionResult {
        val apiKey = Prefs(ctx).getTaskApiKey()
        if (apiKey.isBlank()) {
            return ToolExecutionResult(true, "create_or_edit_file", "पहले Gemini API Key डालें।", "ERROR: Missing API Key")
        }

        val fmt = normalizeFormat(outputFormat, instruction)
        val instLow = instruction.lowercase(Locale.ROOT)
        val wantsImageSource = listOf(
            "image", "photo", "pic", "picture", "screenshot", "register", "page", "scan",
            "इमेज", "फोटो", "फ़ोटो", "तस्वीर", "रजिस्टर", "पर्ची"
        ).any { instLow.contains(it) }
        val isGenericQuery = fileQuery.isBlank() ||
            fileQuery.equals("latest", true) ||
            fileQuery.equals("recent", true) ||
            fileQuery.equals("last", true)
        val multiCountHint = when {
            listOf("दोनों", "दो ", "2 ", "both", "two ").any { instLow.contains(it) } -> 2
            listOf("तीनों", "तीन ", "3 ", "three ").any { instLow.contains(it) } -> 3
            listOf("चारों", "चार ", "4 ", "four ").any { instLow.contains(it) } -> 4
            listOf("सभी", "सारी", "all ").any { instLow.contains(it) } -> 6
            else -> 0
        }
        val sourceItems: List<SharedFileItem> = if (fileQuery.isNotBlank() && !fileQuery.equals("none", true)) {
            MeeraFileVault.ensureLoaded(ctx)
            when {
                fileQuery.contains(",") -> {
                    fileQuery.split(",").map { it.trim() }.filter { it.isNotBlank() }
                        .mapNotNull { q -> MeeraFileVault.findFile(ctx, q) }
                        .distinctBy { it.id }
                        .take(6)
                }
                fileQuery.equals("ACTIVE_BATCH", true) -> {
                    MeeraFileVault.activeBatchFlow.value.ifEmpty {
                        listOfNotNull(MeeraFileVault.activeFileFlow.value)
                    }.take(6)
                }
                multiCountHint >= 2 && isGenericQuery -> {
                    val pool = if (wantsImageSource) {
                        MeeraFileVault.filesFlow.value.filter { it.kind == "IMAGE" }.ifEmpty { MeeraFileVault.filesFlow.value }
                    } else {
                        MeeraFileVault.filesFlow.value
                    }
                    pool.take(multiCountHint)
                }
                else -> {
                    val latestImg = if (wantsImageSource && isGenericQuery) {
                        MeeraFileVault.filesFlow.value.firstOrNull { it.kind == "IMAGE" }
                    } else null
                    listOfNotNull(latestImg ?: MeeraFileVault.findFile(ctx, fileQuery))
                }
            }
        } else if (multiCountHint >= 2 && wantsImageSource) {
            MeeraFileVault.ensureLoaded(ctx)
            MeeraFileVault.filesFlow.value.filter { it.kind == "IMAGE" }.take(multiCountHint)
        } else emptyList()
        val sourceItem = sourceItems.firstOrNull()
        val hasDataEditWords = listOf(
            "add ", "calculate", "total", "update", "fix", "correct", "edit", "weight",
            "serial", "row", "cell", "value", "from ", "should have", "create a new", "header", "border"
        ).any { instLow.contains(it) }
        val isPureRename = sourceItem != null &&
            instruction.length <= 115 &&
            (instLow.contains("rename") || instLow.contains("file name") || instLow.contains("filename") ||
                instLow.contains("naam badal") || instLow.contains("name change") || instLow.contains("नाम बदल")) &&
            !hasDataEditWords
        if (isPureRename && sourceItem != null) {
            val extractedFromInst = Regex("(?i)(?:rename(?:\\s+the\\s+file)?\\s+to|to)\\s+([A-Za-z0-9._-]+)")
                .find(instruction)?.groupValues?.getOrNull(1).orEmpty()
            val candidateName = when {
                fileTitle.isNotBlank() && !sourceItem.name.startsWith(fileTitle, ignoreCase = true) -> fileTitle
                extractedFromInst.isNotBlank() -> extractedFromInst
                else -> fileTitle
            }
            if (candidateName.isNotBlank()) {
                val renamed = MeeraFileVault.renameFile(ctx, sourceItem.id, candidateName)
                if (renamed != null) {
                    return ToolExecutionResult(
                        true, "create_or_edit_file",
                        "हो गया! फ़ाइल का नाम बदलकर '${renamed.name}' कर दिया है और Downloads में सेव कर दिया है।",
                        "VERIFIED_SUCCESS: Renamed file to '${renamed.name}' (vault_id=${renamed.id})."
                    )
                }
            }
        }

        val prefTaskModel = Prefs(ctx).taskModel
        val initialModelLabel = if (prefTaskModel != "AUTO") prefTaskModel else "gemini-helium"
        val taskId = synchronized(MeeraFileStudio) {
            val runningStudio = MeeraBackgroundMonitor.tasks.value.firstOrNull {
                it.category == "AI File Studio" &&
                    it.status == "RUNNING" &&
                    (System.currentTimeMillis() - it.updatedAtMs) < 95_000L
            }
            if (runningStudio != null) {
                return ToolExecutionResult(
                    true, "create_or_edit_file",
                    "अरे राहुल, आपकी वही फ़ाइल अभी बन ही रही है (${runningStudio.percent}% हो गई है — ${runningStudio.currentStep})। बस कुछ सेकंड रुकिए, तैयार होते ही बताती हूँ!",
                    "ALREADY_RUNNING: AI File Studio task #${runningStudio.id} is ALREADY in progress (${runningStudio.percent}% - ${runningStudio.currentStep}). Do NOT start a duplicate file run; warmly reassure Rahul in 1 short sentence that it is already being generated."
                )
            }
            MeeraBackgroundMonitor.startTask(
                title = "File Studio ($fmt): ${instruction.take(36)}",
                category = "AI File Studio",
                modelUsed = initialModelLabel,
                initialStep = "$initialModelLabel से डेटा और लेआउट तैयार हो रहा है...",
                initialPercent = 15
            )
        }

        return try {
            val planResult = requestStructuredFilePlan(ctx, apiKey, fmt, instruction, sourceItem, prefTaskModel, taskId, sourceItems)
            val aiJson = planResult?.first
                ?: run {
                    MeeraBackgroundMonitor.completeTask(taskId, false, "AI से स्ट्रक्चर्ड डेटा नहीं मिला")
                    return ToolExecutionResult(
                        true, "create_or_edit_file",
                        "फ़ाइल का डेटा तैयार नहीं हो पाया, एक बार फिर से कोशिश करें।",
                        "FAILED: AI returned empty structured file plan."
                    )
                }
            val usedModel = planResult.second

            MeeraBackgroundMonitor.updateProgress(taskId, 65, "$fmt इंडस्ट्रियल फ़ॉर्मेटिंग व ऑडिट चल रहा है...")
            val extRegex = Regex("(?i)\\.(xlsx|xls|pdf|docx|doc|csv)$")
            val rawBase = fileTitle.ifBlank { aiJson.optString("file_name", "Meera_File") }
                .replace(extRegex, "")
                .replace(Regex("_?\\d{8}_\\d{6}$"), "")
                .replace(Regex("[^a-zA-Z0-9._ -]"), "_")
                .replace(Regex("[\\s_]+"), "_")
                .trim('_', '.')
                .ifBlank { "Meera_File" }
                .take(44)

            val ext = when (fmt) {
                "EXCEL" -> "xlsx"
                "PDF" -> "pdf"
                else -> "docx"
            }
            val wantsNewCopy = instLow.contains("new file") || instLow.contains("new copy") ||
                instLow.contains("naya file") || instLow.contains("nayi file") ||
                instLow.contains("alag file") || instLow.contains("save as") ||
                instLow.contains("अलग फ़ाइल") || instLow.contains("नई फ़ाइल") || instLow.contains("नई कॉपी")
            val srcBaseClean = sourceItem?.name?.replace(extRegex, "")?.trim().orEmpty()
            var isInPlaceEdit = sourceItem != null &&
                sourceItem.kind.equals(fmt, true) &&
                !wantsNewCopy &&
                (fileTitle.isBlank() || fileTitle.replace(extRegex, "").equals(srcBaseClean, ignoreCase = true))
            var replaceVaultId: String? = if (isInPlaceEdit) sourceItem?.id else null

            MeeraFileVault.ensureLoaded(ctx)
            var finalName = if (isInPlaceEdit && sourceItem != null) {
                sourceItem.name
            } else {
                resolveCleanHumanFileName(rawBase, ext, MeeraFileVault.filesFlow.value.map { it.name })
            }
            val beforeProof = if (isInPlaceEdit && sourceItem != null) {
                verifyWrittenFileFromDisk(File(sourceItem.localPath), fmt)
            } else ""
            val tempFile = File(ctx.applicationContext.cacheDir, "tmp_${System.currentTimeMillis()}_${rawBase}.$ext")

            val summaryNote: String
            val auditLog: String
            val mimeType: String
            when (fmt) {
                "EXCEL" -> {
                    val sheetSpecs = mutableListOf<ExcelSheetSpec>()
                    val sheetsArr = aiJson.optJSONArray("sheets")
                    if (sheetsArr != null && sheetsArr.length() > 0) {
                        for (sIdx in 0 until sheetsArr.length()) {
                            val sObj = sheetsArr.optJSONObject(sIdx) ?: continue
                            val sName = sObj.optString("sheet_name", "Sheet${sIdx + 1}").ifBlank { "Sheet${sIdx + 1}" }
                            val sHeaders = parseHeaderRow(sObj.optJSONArray("headers"))
                            val sBody = parseRows(sObj.optJSONArray("rows"))
                            val sRaw = if (sHeaders.isNotEmpty() && sBody.firstOrNull()?.map { it.trim().lowercase(Locale.ROOT) } != sHeaders.map { it.trim().lowercase(Locale.ROOT) }) {
                                listOf(sHeaders) + sBody
                            } else sBody
                            if (sRaw.isEmpty()) continue
                            val sSum = parseIntSet(sObj.optJSONArray("sum_cols"))
                            val sDec = parseIntSet(sObj.optJSONArray("decimal_cols"))
                            val sPreserve = sObj.optBoolean("preserve_layout", false) || aiJson.optBoolean("preserve_layout", false)
                            val auditedTab = auditAndNormalizeTable(sRaw, forExcel = true, aiSumCols = sSum, aiDecimalCols = sDec, preserveLayout = sPreserve)
                            sheetSpecs.add(ExcelSheetSpec(sName, auditedTab))
                        }
                    }
                    if (sheetSpecs.isEmpty()) {
                        val sheetName = aiJson.optString("sheet_name", "Sheet1").take(28).ifBlank { "Sheet1" }
                        val aiHeaders = parseHeaderRow(aiJson.optJSONArray("headers"))
                        val bodyRaw = parseRows(aiJson.optJSONArray("rows"))
                        val rawRows = if (aiHeaders.isNotEmpty() && bodyRaw.firstOrNull()?.map { it.trim().lowercase(Locale.ROOT) } != aiHeaders.map { it.trim().lowercase(Locale.ROOT) }) {
                            listOf(aiHeaders) + bodyRaw
                        } else bodyRaw
                        if (rawRows.isEmpty()) throw IllegalStateException("Excel के लिए कोई डेटा रो नहीं मिली")
                        val aiSumCols = parseIntSet(aiJson.optJSONArray("sum_cols"))
                        val aiDecCols = parseIntSet(aiJson.optJSONArray("decimal_cols"))
                        val preserveLay = aiJson.optBoolean("preserve_layout", false)
                        val audited = auditAndNormalizeTable(rawRows, forExcel = true, aiSumCols = aiSumCols, aiDecimalCols = aiDecCols, preserveLayout = preserveLay)
                        sheetSpecs.add(ExcelSheetSpec(sheetName, audited))
                    }
                    // Strip any stale AI-copied Summary tab before regenerating a fresh Summary
                    val nonSummarySpecs = sheetSpecs.filterNot { sp ->
                        sp.name.equals("Summary", ignoreCase = true) ||
                            sp.table.rows.firstOrNull()?.firstOrNull()?.equals("Sheet / Lot", ignoreCase = true) == true
                    }
                    val newActiveSpecs = if (nonSummarySpecs.isNotEmpty()) nonSummarySpecs else sheetSpecs
                    val wantsAppendSheet = sourceItem != null && sourceItem.kind != "EXCEL" && (
                        instLow.contains("sheet 2") || instLow.contains("sheet2") ||
                        instLow.contains("शीट 2") || instLow.contains("शीट2") || instLow.contains("दूसरी शीट") ||
                        instLow.contains("append") || instLow.contains("नया टैब") || instLow.contains("new tab") ||
                        instLow.contains("उसी excel") || instLow.contains("पुरानी excel") ||
                        instLow.contains("existing excel") || instLow.contains("में जोड़") || instLow.contains("me jod")
                    )
                    val targetAppendExcel: SharedFileItem? = if (wantsAppendSheet) {
                        MeeraFileVault.ensureLoaded(ctx)
                        val byTitle = if (fileTitle.isNotBlank()) {
                            MeeraFileVault.filesFlow.value.firstOrNull {
                                it.kind == "EXCEL" && it.name.contains(fileTitle.replace(extRegex, "").trim(), ignoreCase = true)
                            }
                        } else null
                        byTitle ?: MeeraFileVault.filesFlow.value.firstOrNull { it.kind == "EXCEL" }
                    } else null
                    val existingSpecsForAppend = if (targetAppendExcel != null) {
                        readExistingXlsxSheets(File(targetAppendExcel.localPath))
                    } else emptyList()
                    val activeSpecs = if (existingSpecsForAppend.isNotEmpty()) {
                        if (targetAppendExcel != null && !wantsNewCopy) {
                            isInPlaceEdit = true
                            replaceVaultId = targetAppendExcel.id
                            finalName = targetAppendExcel.name
                        }
                        val usedNames = existingSpecsForAppend.map { it.name.lowercase(Locale.ROOT) }.toMutableSet()
                        val renamedNew = newActiveSpecs.mapIndexed { idx, sp ->
                            val baseNm = if (sp.name.lowercase(Locale.ROOT) in usedNames) {
                                "Lot_${existingSpecsForAppend.size + idx + 1}"
                            } else sp.name
                            usedNames.add(baseNm.lowercase(Locale.ROOT))
                            sp.copy(name = baseNm)
                        }
                        existingSpecsForAppend + renamedNew
                    } else newActiveSpecs
                    val finalSheets = buildList {
                        addAll(activeSpecs)
                        if (activeSpecs.size >= 2) {
                            val sumRows = mutableListOf<List<String>>()
                            sumRows.add(listOf("Sheet / Lot", "Total Entries", "Total Value"))
                            for (sp in activeSpecs) {
                                val primaryNumCol = sp.table.decimalColIndices.lastOrNull()
                                    ?: sp.table.numericColIndices.lastOrNull()
                                val tabTotal = if (primaryNumCol != null) {
                                    sp.table.rows.drop(1)
                                        .filterNot { isSummaryRow(it) || isSectionRow(it) }
                                        .mapNotNull { parseNumericValue(it.getOrElse(primaryNumCol) { "" }) }
                                        .sum()
                                } else 0.0
                                sumRows.add(listOf(sp.name, sp.table.dataRowCount.toString(), String.format(Locale.US, "%.2f", tabTotal)))
                            }
                            val summaryTable = auditAndNormalizeTable(
                                sumRows,
                                forExcel = true,
                                aiSumCols = setOf(1, 2),
                                aiDecimalCols = setOf(2),
                                includeAverage = false
                            )
                            add(ExcelSheetSpec("Summary", summaryTable))
                        }
                    }
                    buildMultiSheetXlsxFile(tempFile, finalSheets)
                    mimeType = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
                    val totalDataRows = activeSpecs.sumOf { it.table.dataRowCount }
                    val tabNames = finalSheets.joinToString(", ") { it.name }
                    val lotFp = buildLotFingerprint(activeSpecs)
                    auditLog = "Tabs=${finalSheets.size} ($tabNames), TotalRows=$totalDataRows, Summary=Verified | $lotFp"
                    summaryNote = if (activeSpecs.size >= 2) {
                        "मल्टी-शीट Excel (${finalSheets.size} टैब: $tabNames — कुल $totalDataRows डेटा रो, हर टैब का अलग =SUM फ़ॉर्मूला)"
                    } else {
                        "इंडस्ट्रियल Excel '${activeSpecs.first().name}' ($totalDataRows डेटा रो, बॉर्डर और लाइव फ़ॉर्मूला)"
                    }
                }
                "PDF" -> {
                    val title = aiJson.optString("title", rawBase).ifBlank { rawBase }
                    val subtitle = aiJson.optString("subtitle", "").trim()
                    val sections = parseRichDocSections(aiJson)
                    val tableCount = sections.count { it.table != null }
                    val totalRows = sections.sumOf { it.table?.dataRowCount ?: 0 }
                    buildPdfFile(tempFile, title, subtitle, sections)
                    mimeType = "application/pdf"
                    auditLog = "PDF sections=${sections.size}, tables=$tableCount, rows=$totalRows"
                    val detailInfo = when {
                        tableCount > 1 -> " (${sections.size} सेक्शन, $tableCount टेबल्स, $totalRows डेटा रो)"
                        tableCount == 1 -> " ($totalRows डेटा रो, ग्रिड टेबल)"
                        else -> " (${sections.size} सेक्शन)"
                    }
                    summaryNote = "रिच PDF '$title'$detailInfo"
                }
                else -> {
                    val title = aiJson.optString("title", rawBase).ifBlank { rawBase }
                    val subtitle = aiJson.optString("subtitle", "").trim()
                    val sections = parseRichDocSections(aiJson)
                    val tableCount = sections.count { it.table != null }
                    val totalRows = sections.sumOf { it.table?.dataRowCount ?: 0 }
                    buildDocxFile(tempFile, title, subtitle, sections)
                    mimeType = "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
                    auditLog = "DOCX sections=${sections.size}, tables=$tableCount, rows=$totalRows"
                    val detailInfo = if (tableCount > 0) " (${sections.size} सेक्शन, $tableCount बॉर्डर टेबल)" else " (${sections.size} सेक्शन)"
                    summaryNote = "प्रोफ़ेशनल Word डॉक्यूमेंट '$title'$detailInfo"
                }
            }

            val afterProof = verifyWrittenFileFromDisk(tempFile, fmt)
            val diffProof = buildString {
                append("File=").append(finalName).append(" | Mode=").append(if (isInPlaceEdit) "IN_PLACE_EDIT" else "NEW_FILE")
                append(" | Model=").append(usedModel)
                if (beforeProof.isNotBlank()) {
                    append(" | BEFORE=[").append(beforeProof).append("]")
                    append(" | AFTER=[").append(afterProof).append("]")
                    append(" | CHANGED=").append(if (beforeProof == afterProof) "NO_VISIBLE_STRUCTURAL_CHANGE" else "YES")
                } else {
                    append(" | SAVED_DISK_VERIFY=[").append(afterProof).append("]")
                }
            }
            MeeraDebugLog.log("FILE_AUDIT", "$fmt $finalName [$usedModel] -> $auditLog | $afterProof")
            MeeraBackgroundMonitor.updateProgress(taskId, 88, "Downloads और Shared Vault में सेव हो रही है...")
            val savedToDownloads = saveToPublicDownloads(ctx, tempFile, finalName, mimeType, overwriteExisting = isInPlaceEdit)
            val registered = MeeraFileVault.registerLocalFile(
                ctx = ctx,
                sourceFile = tempFile,
                displayName = finalName,
                mimeType = mimeType,
                kind = fmt,
                preview = "$summaryNote | $auditLog (${(tempFile.length() / 1024).coerceAtLeast(1)} KB)",
                replaceItemId = replaceVaultId
            )
            try { tempFile.delete() } catch (_: Exception) {}

            val uncertainRows = parseStringList(aiJson.optJSONArray("uncertain_rows"))
            val doubtSpoken = if (uncertainRows.isNotEmpty()) {
                " बस एक बार ${uncertainRows.take(4).joinToString(", ")} चेक कर लेना, हैंडराइटिंग थोड़ी धुंधली थी।"
            } else ""
            val doubtCard = if (uncertainRows.isNotEmpty()) {
                "\n• ⚠️ कन्फ़र्म करें (हैंडराइटिंग डाउट): ${uncertainRows.take(6).joinToString(", ")}"
            } else ""
            val dlNote = if (savedToDownloads) "Downloads/$finalName" else finalName
            val actionVerb = if (isInPlaceEdit) "अपडेट करके" else "बनाकर"
            val cleanBody = buildString {
                append("आपकी फ़ाइल ").append(finalName).append(" तैयार है और ").append(dlNote).append(" में सेव हो गई है।\n\n")
                append(summaryNote).append("।")
                if (auditLog.isNotBlank()) append("\nऑडिट: ").append(auditLog)
                if (afterProof.isNotBlank()) append("\nवेरिफ़ाइड: ").append(afterProof)
                if (doubtCard.isNotBlank()) append(doubtCard)
                append("\n\nअगर आप चाहें तो इसे सीधे WhatsApp पर भेज दूँ या इसमें कोई बदलाव कर दूँ।")
            }
            val cardMsg = "[[MEERA_FILE_CARD|$finalName|$fmt|$usedModel]]\n$cleanBody"
            MeeraAgentFactory.onDeliverToChat?.invoke("File Studio ($fmt)", cardMsg)
            MeeraBackgroundMonitor.completeTask(taskId, true, "100% तैयार — $dlNote", cleanBody)
            ToolExecutionResult(
                true, "create_or_edit_file",
                "हो गया! मैंने $summaryNote $actionVerb $dlNote में सेव कर दिया है।$doubtSpoken चाहें तो अभी WhatsApp पर भेज दूँ?",
                "VERIFIED_SUCCESS: Saved $fmt file '$dlNote' (vault_id=${registered?.id ?: "none"}, audit=$auditLog, uncertain=${uncertainRows.joinToString("; ")})\n[PROOF] $diffProof"
            )
        } catch (e: Exception) {
            MeeraDebugLog.log("FILE_STUDIO", "Error: ${e.message}")
            MeeraBackgroundMonitor.completeTask(taskId, false, "एरर: ${e.message}")
            ToolExecutionResult(
                true, "create_or_edit_file",
                "फ़ाइल बनाने में दिक्कत आई: ${e.message}",
                "ERROR: File Studio failed -> ${e.message}"
            )
        }
    }

    private fun buildLotFingerprint(specs: List<ExcelSheetSpec>): String {
        val parts = specs.take(4).map { sp ->
            val dataRows = sp.table.rows.drop(1).filterNot { isSummaryRow(it) }
            val idCol = if (sp.table.rows.firstOrNull()?.size ?: 0 >= 2) 1 else 0
            val firstId = dataRows.firstOrNull()?.getOrElse(idCol) { "" }?.trim().orEmpty()
            val lastId = dataRows.lastOrNull()?.getOrElse(idCol) { "" }?.trim().orEmpty()
            val numCol = sp.table.decimalColIndices.lastOrNull() ?: sp.table.numericColIndices.lastOrNull()
            val sumVal = if (numCol != null) dataRows.mapNotNull { parseNumericValue(it.getOrElse(numCol) { "" }) }.sum() else 0.0
            val idPart = if (firstId.isNotBlank() && lastId.isNotBlank()) " IDs:$firstId..$lastId" else ""
            val sumPart = if (numCol != null) String.format(Locale.US, " Total:%.2f", sumVal) else ""
            "${sp.name}(${dataRows.size} rows$idPart$sumPart)"
        }
        return "Lots: " + parts.joinToString("; ")
    }

    /** Zero-dependency local XLSX sheet reader so Sheet-2 Append preserves all existing tabs untouched */
    private fun readExistingXlsxSheets(file: File): List<ExcelSheetSpec> {
        if (!file.exists()) return emptyList()
        return try {
            val entries = LinkedHashMap<String, ByteArray>()
            java.util.zip.ZipInputStream(file.inputStream().buffered()).use { zis ->
                var e = zis.nextEntry
                while (e != null) {
                    val n = e.name
                    if (!e.isDirectory && (n == "xl/workbook.xml" || n == "xl/sharedStrings.xml" || (n.startsWith("xl/worksheets/sheet") && n.endsWith(".xml")))) {
                        val bos = java.io.ByteArrayOutputStream()
                        val buf = ByteArray(8192)
                        while (true) {
                            val r = zis.read(buf)
                            if (r <= 0) break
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
                val p = android.util.Xml.newPullParser()
                p.setInput(java.io.ByteArrayInputStream(bytes), "UTF-8")
                var inSi = false
                val cur = StringBuilder()
                var ev = p.eventType
                while (ev != org.xmlpull.v1.XmlPullParser.END_DOCUMENT) {
                    when (ev) {
                        org.xmlpull.v1.XmlPullParser.START_TAG -> {
                            if (p.name == "si") { inSi = true; cur.setLength(0) }
                            else if (inSi && p.name == "t") cur.append(p.nextText())
                        }
                        org.xmlpull.v1.XmlPullParser.END_TAG -> {
                            if (p.name == "si") { sharedStrings.add(cur.toString()); inSi = false }
                        }
                    }
                    ev = p.next()
                }
            }
            val sheetNames = mutableListOf<String>()
            entries["xl/workbook.xml"]?.let { wbBytes ->
                val wbXml = String(wbBytes, Charsets.UTF_8)
                Regex("<sheet\\b[^>]*name=\"([^\"]+)\"").findAll(wbXml).forEach { m ->
                    sheetNames.add(m.groupValues[1])
                }
            }
            val sheetKeys = entries.keys.filter { it.startsWith("xl/worksheets/sheet") && it.endsWith(".xml") }
                .sortedBy { Regex("sheet(\\d+)\\.xml").find(it)?.groupValues?.get(1)?.toIntOrNull() ?: 999 }

            val out = mutableListOf<ExcelSheetSpec>()
            sheetKeys.forEachIndexed { idx, key ->
                val sName = sheetNames.getOrNull(idx) ?: "Sheet${idx + 1}"
                if (sName.equals("Summary", ignoreCase = true)) return@forEachIndexed
                val bytes = entries[key] ?: return@forEachIndexed
                val p = android.util.Xml.newPullParser()
                p.setInput(java.io.ByteArrayInputStream(bytes), "UTF-8")
                val rows = mutableListOf<List<String>>()
                var curRow = mutableListOf<String>()
                var cellType = ""
                var inCell = false
                var cellVal = ""
                var ev = p.eventType
                while (ev != org.xmlpull.v1.XmlPullParser.END_DOCUMENT) {
                    when (ev) {
                        org.xmlpull.v1.XmlPullParser.START_TAG -> {
                            when (p.name) {
                                "row" -> curRow = mutableListOf()
                                "c" -> {
                                    inCell = true
                                    cellType = p.getAttributeValue(null, "t").orEmpty()
                                    cellVal = ""
                                }
                                "v" -> if (inCell) {
                                    val raw = p.nextText()
                                    cellVal = if (cellType == "s") sharedStrings.getOrNull(raw.toIntOrNull() ?: -1).orEmpty() else raw
                                }
                                "t" -> if (inCell && cellType == "inlineStr") {
                                    cellVal += p.nextText()
                                }
                            }
                        }
                        org.xmlpull.v1.XmlPullParser.END_TAG -> {
                            when (p.name) {
                                "c" -> { if (inCell) { curRow.add(cellVal.trim()); inCell = false } }
                                "row" -> {
                                    if (curRow.any { it.isNotBlank() } && !isSummaryRow(curRow)) {
                                        rows.add(curRow.toList())
                                    }
                                }
                            }
                        }
                    }
                    ev = p.next()
                }
                if (rows.size >= 2) {
                    val audited = auditAndNormalizeTable(rows, forExcel = true)
                    out.add(ExcelSheetSpec(sName, audited))
                }
            }
            out
        } catch (e: Exception) {
            MeeraDebugLog.log("FILE_STUDIO", "readExistingXlsxSheets error: ${e.message}")
            emptyList()
        }
    }

    private fun normalizeFormat(outputFormat: String, instruction: String): String {
        val f = outputFormat.trim().uppercase(Locale.ROOT)
        val low = instruction.lowercase(Locale.ROOT)
        return when {
            f.contains("XLS") || f.contains("EXCEL") || f.contains("CSV") || f.contains("SHEET") -> "EXCEL"
            f.contains("PDF") -> "PDF"
            f.contains("DOC") || f.contains("WORD") -> "WORD"
            low.contains("excel") || low.contains("xlsx") || low.contains("एक्सेल") || low.contains("शीट") -> "EXCEL"
            low.contains("pdf") || low.contains("पीडीएफ") -> "PDF"
            else -> "WORD"
        }
    }

    private fun isSummaryRow(row: List<String>): Boolean {
        val firstTwo = row.take(2).joinToString(" ").lowercase(Locale.ROOT)
        return firstTwo.contains("total") || firstTwo.contains("average") ||
            firstTwo.contains("avg") || firstTwo.contains("grand") ||
            firstTwo.contains("कुल") || firstTwo.contains("औसत")
    }

    private fun isIdentifierHeader(h: String): Boolean {
        val low = h.trim().lowercase(Locale.ROOT)
        return low in setOf("sr", "sr.", "sr no", "sr. no.", "s.no", "s.no.", "sno", "no", "no.", "#", "id", "क्रम", "क्र.") ||
            low.contains("serial") || low.startsWith("sr ") || low.startsWith("sr.") ||
            low.contains("roll") || low.contains("lot") || low.contains("batch") ||
            low.contains("code") || low.contains("challan") || low.contains("invoice") ||
            low.contains("bill") || low.contains("phone") || low.contains("mobile") ||
            low.contains("रोल") || low.contains("नंबर") || low.contains("कोड")
    }

    private fun isSectionRow(row: List<String>): Boolean {
        val nonBlank = row.filter { it.isNotBlank() }
        if (nonBlank.size != 1) return false
        val first = row.firstOrNull().orEmpty().trim()
        return first.isNotBlank() && parseNumericValue(first) == null && !isSummaryRow(row)
    }

    private fun looksLikeDataRow(row: List<String>): Boolean {
        val nonBlank = row.filter { it.isNotBlank() }
        if (nonBlank.isEmpty()) return false
        val numCount = nonBlank.count { parseNumericValue(it) != null }
        return numCount * 2 >= nonBlank.size
    }

    private fun parseNumericValue(raw: String): Double? {
        val t = raw.trim().replace(",", "")
        if (t.isBlank() || t.startsWith("=")) return null
        if (t.length > 1 && t.startsWith("0") && !t.startsWith("0.")) return null
        return t.toDoubleOrNull()
    }

    private fun parseIntSet(arr: JSONArray?): Set<Int> {
        if (arr == null) return emptySet()
        val out = mutableSetOf<Int>()
        for (i in 0 until arr.length()) {
            val v = arr.optInt(i, -1)
            if (v >= 0) out.add(v)
        }
        return out
    }

    private fun normalizeHeaderForUnwrap(h: String): String {
        return h.trim().lowercase(Locale.ROOT)
            .replace(Regex("[\\s_\\-#]*\\d+$"), "")
            .replace(Regex("[^a-z0-9]+"), " ")
            .trim()
    }

    /** Deterministically unwraps 2-col or 3-col side-by-side repeated tables (e.g. Sr No|Roll No|Weight 1|Sr No 2|Roll No 2|Weight 2 -> 3-col table) */
    private fun unwrapSideBySideTable(
        rawRows: List<List<String>>,
        aiSumCols: Set<Int>,
        aiDecimalCols: Set<Int>
    ): Triple<List<List<String>>, Set<Int>, Set<Int>> {
        if (rawRows.size < 2) return Triple(rawRows, aiSumCols, aiDecimalCols)
        val maxC = rawRows.maxOfOrNull { it.size } ?: return Triple(rawRows, aiSumCols, aiDecimalCols)
        val padded = rawRows.map { row ->
            if (row.size == maxC) row.map { it.trim() } else row.map { it.trim() } + List(maxC - row.size) { "" }
        }
        val header = padded.first()
        val normed = header.map { normalizeHeaderForUnwrap(it) }

        for (k in listOf(2, 3)) {
            if (maxC >= 2 * k && maxC % k == 0) {
                val chunkLen = maxC / k
                if (chunkLen < 2) continue
                val base = normed.subList(0, chunkLen)
                if (base.any { it.isBlank() }) continue
                val allMatch = (1 until k).all { pIdx ->
                    normed.subList(pIdx * chunkLen, (pIdx + 1) * chunkLen) == base
                }
                if (allMatch) {
                    val cleanHeader = (0 until chunkLen).map { i ->
                        header[i].replace(Regex("[\\s_\\-#]+1$"), "").trim().ifBlank { header[i] }
                    }
                    val bodyRows = padded.drop(1).filterNot { isSummaryRow(it) }
                    val merged = mutableListOf<List<String>>()
                    merged.add(cleanHeader)
                    for (pIdx in 0 until k) {
                        val c0 = pIdx * chunkLen
                        val c1 = c0 + chunkLen
                        for (row in bodyRows) {
                            val seg = row.subList(c0, c1)
                            if (seg.any { it.isNotBlank() } && !isSummaryRow(seg)) {
                                merged.add(seg)
                            }
                        }
                    }
                    val mappedSum = aiSumCols.map { it % chunkLen }.toSet()
                    val mappedDec = aiDecimalCols.map { it % chunkLen }.toSet()
                    return Triple(merged, mappedSum, mappedDec)
                }
            }
        }
        return Triple(rawRows, aiSumCols, aiDecimalCols)
    }

    private fun auditAndNormalizeTable(
        rawRows: List<List<String>>,
        forExcel: Boolean,
        aiSumCols: Set<Int> = emptySet(),
        aiDecimalCols: Set<Int> = emptySet(),
        includeAverage: Boolean = true,
        preserveLayout: Boolean = false
    ): AuditedTable {
        val hasCustomFormulas = rawRows.drop(1).any { r -> r.any { it.trim().startsWith("=") && it.trim().length > 1 } }
        val keepFreeLayout = preserveLayout || hasCustomFormulas
        val (unwrappedRows, effSumCols, effDecCols) = if (keepFreeLayout) {
            Triple(rawRows, aiSumCols, aiDecimalCols)
        } else {
            unwrapSideBySideTable(rawRows, aiSumCols, aiDecimalCols)
        }
        val maxCols = unwrappedRows.maxOfOrNull { it.size } ?: 1
        val normalized = unwrappedRows.map { row ->
            if (row.size == maxCols) row.map { it.trim() }
            else row.map { it.trim() } + List(maxCols - row.size) { "" }
        }.toMutableList()

        // Missing-Header Auto-Guard: If AI forgot header row & started with numbers, inject clean headers
        if (!keepFreeLayout && normalized.isNotEmpty() && looksLikeDataRow(normalized.first())) {
            val autoHeader = when (maxCols) {
                2 -> listOf("Sr No", "Value")
                3 -> listOf("Sr No", "Roll / ID No", "Weight (kg)")
                else -> (1..maxCols).map { i -> if (i == 1) "Sr No" else "Column $i" }
            }
            normalized.add(0, autoHeader)
        }

        val header = normalized.firstOrNull().orEmpty()
        val hasSummary = normalized.drop(1).any { isSummaryRow(it) }
        val bodyRows = if (keepFreeLayout) normalized.drop(1) else normalized.drop(1).filterNot { isSummaryRow(it) }
        val dataRows = bodyRows.filterNot { isSectionRow(it) || isSummaryRow(it) }

        val serialCols = mutableSetOf<Int>()
        val numericCols = mutableSetOf<Int>()

        // Trust AI-declared sum_cols / decimal_cols first (zero brittle hardcoding for bills, salaries, registers)
        val aiProvidedCols = (effSumCols + effDecCols).filter { it in 0 until maxCols }.toSet()
        if (aiProvidedCols.isNotEmpty()) {
            numericCols.addAll(aiProvidedCols)
            for (c in 0 until maxCols) {
                if (c !in numericCols) {
                    val nonEmpty = dataRows.map { it.getOrElse(c) { "" } }.filter { it.isNotBlank() }
                    val nums = nonEmpty.mapNotNull { parseNumericValue(it) }
                    if (nonEmpty.isNotEmpty() && nums.size >= (nonEmpty.size * 0.7f) && nums.all { it % 1.0 == 0.0 }) {
                        serialCols.add(c)
                    }
                }
            }
        } else {
            for (c in 0 until maxCols) {
                val h = header.getOrElse(c) { "" }
                if (isIdentifierHeader(h)) {
                    serialCols.add(c)
                    continue
                }
                val nonEmpty = dataRows.map { it.getOrElse(c) { "" } }.filter { it.isNotBlank() }
                if (nonEmpty.isEmpty()) continue
                val nums = nonEmpty.mapNotNull { parseNumericValue(it) }
                if (nums.size >= (nonEmpty.size * 0.65f)) {
                    val allInts = nums.all { it % 1.0 == 0.0 }
                    if (c == 0 && allInts && nums.size >= 3) {
                        serialCols.add(c)
                    } else {
                        numericCols.add(c)
                    }
                }
            }
        }

        var addedAutoSummary = false
        // Only auto-inject bottom Total/Average when Gemini did NOT design a custom layout or custom live formulas
        if (!keepFreeLayout && dataRows.size >= 2 && numericCols.isNotEmpty()) {
            normalized.clear()
            if (header.isNotEmpty()) normalized.add(header)
            normalized.addAll(bodyRows)
            val dataEndRow = 1 + bodyRows.size
            val totalRow = MutableList(maxCols) { "" }
            val avgRow = MutableList(maxCols) { "" }
            totalRow[0] = "Total"
            avgRow[0] = "Average"
            for (c in numericCols) {
                val colL = colLetter(c)
                val vals = dataRows.mapNotNull { parseNumericValue(it.getOrElse(c) { "" }) }
                if (vals.isNotEmpty()) {
                    if (forExcel) {
                        totalRow[c] = "=SUM(${colL}2:${colL}$dataEndRow)"
                        avgRow[c] = "=AVERAGE(${colL}2:${colL}$dataEndRow)"
                    } else {
                        val sum = vals.sum()
                        val avg = sum / vals.size.toDouble()
                        totalRow[c] = String.format(Locale.US, "%.2f", sum)
                        avgRow[c] = String.format(Locale.US, "%.2f", avg)
                    }
                }
            }
            normalized.add(totalRow)
            if (includeAverage) normalized.add(avgRow)
            addedAutoSummary = true
        }

        val finalRows = if (!forExcel) {
            normalized.mapIndexed { rIdx, row ->
                if (rIdx == 0) row else row.mapIndexed { cIdx, cell ->
                    val num = parseNumericValue(cell)
                    if (num != null && cIdx in numericCols) {
                        String.format(Locale.US, "%.2f", num)
                    } else cell
                }
            }
        } else normalized

        val auditSummary = "Rows=${dataRows.size}, Cols=$maxCols, NumCols=${numericCols.size}, Summary=${if (hasSummary || addedAutoSummary) "Verified" else "N/A"}"
        val decCols = if (effDecCols.isNotEmpty()) {
            effDecCols.filter { it in 0 until maxCols }.toSet()
        } else if (effSumCols.isNotEmpty()) {
            numericCols.filter { c ->
                dataRows.any { row -> row.getOrElse(c) { "" }.contains(".") }
            }.toSet()
        } else {
            numericCols
        }
        return AuditedTable(
            rows = finalRows,
            dataRowCount = dataRows.size,
            numericColIndices = numericCols,
            serialColIndices = serialCols,
            hasSummaryRow = hasSummary || addedAutoSummary,
            auditNote = auditSummary,
            decimalColIndices = decCols
        )
    }

    private fun requestStructuredFilePlan(
        ctx: Context,
        apiKey: String,
        fmt: String,
        instruction: String,
        sourceItem: SharedFileItem?,
        preferredModel: String = "AUTO",
        taskId: Long = -1L,
        sourceItems: List<SharedFileItem> = listOfNotNull(sourceItem)
    ): Pair<JSONObject, String>? {
        val naturalGuidance = "Act as an expert document, spreadsheet, and data engineer. " +
            "(1) USER INSTRUCTION IS ALWAYS #1 PRIORITY: Follow the user's exact requested layout, edits, formulas, column arrangement, and structure across Excel, Word, and PDF. NEVER override a user's explicit request with rigid defaults! " +
            "(2) EDITING EXISTING FILES (EXCEL / WORD / PDF): When modifying an existing document, preserve all untouched data, tab names, and sections faithfully — change ONLY what the user asked to add, reorganize, calculate, or edit. Do not include the auto-generated `Summary` tab inside `sheets[]`. " +
            "(3) EXCEL FULL FREEDOM (SIDE-BY-SIDE BLOCKS & CUSTOM FORMULAS): You can place ANY valid Excel formula starting with `=` directly inside any cell in `rows` (e.g. `=SUM(C2:C11)`, `=AVERAGE(C2:C11)`, `=SUM(G2:G33)`, `=B2*C2`, `=C12*0.18`, `=C12+G34`). If the user asks for side-by-side tables on the SAME sheet (e.g. first 10 rows in cols A-C, an empty separator column `\"\"` in col D, and 32 rows in cols E-G with separate totals), OR asks for custom formulas/layout, set `\"preserve_layout\": true` on that sheet and output the exact 2D grid + live `=` formulas in `rows`! Remember Excel row 1 is `headers` and row 2 is `rows[0]`. " +
            "(4) SMART DEFAULTS (ONLY WHEN USER GIVES NO SPECIAL LAYOUT): Keep each entry on one row; unwrap paper-wrapped side-by-side scans into one clean vertical table (`\"preserve_layout\": false`); put distinct lots/parties into separate tabs in `sheets[]` when helpful; set `sum_cols` and `decimal_cols` (0-based indices) for clean auto-totals and 0.00 formatting. " +
            "(5) WORD & PDF FULL FREEDOM: Structure any letter, resume, invoice, report, or edited document freely using `subtitle` (optional) and `sections[]` — each section can include `heading`, `subheading`, `paragraphs[]`, `bullets[]`, `key_values` (array of [label, value] pairs), and/or a styled `table` (`{\"headers\":[...],\"rows\":[...],\"sum_cols\":[...],\"decimal_cols\":[...],\"preserve_layout\":false}`). You can include 0, 1, or multiple tables across sections, and Word will render real bordered tables. When editing an existing Word/PDF file, keep all untouched sections intact and change ONLY what the user requested! " +
            "(6) If any handwritten/blurry value is genuinely uncertain, note it briefly in `uncertain_rows`; otherwise return []."

        val schemaPrompt = if (fmt == "EXCEL") {
            "Return ONLY valid JSON: {\"file_name\":\"clean_name\",\"sheets\":[{\"sheet_name\":\"Sheet1\",\"preserve_layout\":false,\"headers\":[\"Col1\",\"Col2\"],\"rows\":[[\"v1\",\"v2\"]],\"sum_cols\":[1],\"decimal_cols\":[1]}],\"uncertain_rows\":[]}. $naturalGuidance"
        } else {
            "Return ONLY valid JSON: {\"file_name\":\"clean_name\",\"title\":\"Document Title\",\"subtitle\":\"Optional Subtitle / Date\",\"sections\":[{\"heading\":\"Section Heading\",\"subheading\":\"\",\"key_values\":[[\"Label\",\"Value\"]],\"paragraphs\":[\"Body text\"],\"bullets\":[\"Point 1\"],\"table\":{\"preserve_layout\":false,\"headers\":[\"Col1\",\"Col2\"],\"rows\":[[\"v1\",\"v2\"]],\"sum_cols\":[1],\"decimal_cols\":[1]}}],\"uncertain_rows\":[]}. $naturalGuidance"
        }

        val allSources = sourceItems.ifEmpty { listOfNotNull(sourceItem) }.distinctBy { it.id }.take(6)
        val imgMaxDim = if (allSources.size > 1) 1800 else 2200
        val recentExcelNotes = if (fmt == "EXCEL" && sourceItem != null && sourceItem.kind != "EXCEL") {
            MeeraFileVault.ensureLoaded(ctx)
            MeeraFileVault.filesFlow.value
                .filter { it.kind == "EXCEL" && it.extractedPreview.isNotBlank() }
                .take(3)
                .joinToString("\n") { "- Existing Vault Excel '${it.name}': ${it.extractedPreview.take(220)}" }
        } else ""
        val existingLotCtx = if (recentExcelNotes.isNotBlank()) {
            "\n\nEXISTING EXCEL LOT FINGERPRINTS ALREADY IN VAULT:\n$recentExcelNotes"
        } else ""
        val multiFileHint = if (allSources.size > 1) {
            "\n\nMULTI-FILE INPUT (${allSources.size} files attached: ${allSources.joinToString(", ") { it.name }}): Extract data from ALL ${allSources.size} files completely — NEVER skip any image or page! If they are continuation pages of the same table, merge all rows cleanly in order; if they are separate lots/bills/parties, give each its own tab in `sheets[]`."
        } else ""

        var hasNativeOfficePayload = false
        fun buildStudioBody(allowNativeOffice: Boolean): JSONObject {
            val partsArr = JSONArray()
            var totalBinBytes = 0L
            allSources.forEachIndexed { idx, sItem ->
                if (allSources.size > 1) {
                    partsArr.put(JSONObject().put("text", "SOURCE FILE ${idx + 1} OF ${allSources.size}: '${sItem.name}' (${sItem.kind})"))
                }
                when (sItem.kind) {
                    "IMAGE" -> {
                        MeeraFileVault.compressImageForLiveOrGemini(sItem, imgMaxDim)?.let { jpg ->
                            partsArr.put(JSONObject().put("inlineData", JSONObject().put("mimeType", "image/jpeg").put("data", b64(jpg))))
                        }
                    }
                    "PDF" -> {
                        val f = File(sItem.localPath)
                        if (f.exists() && totalBinBytes + f.length() <= 14L * 1024L * 1024L) {
                            totalBinBytes += f.length()
                            partsArr.put(JSONObject().put("inlineData", JSONObject().put("mimeType", "application/pdf").put("data", b64(f.readBytes()))))
                        }
                    }
                    else -> {
                        val remaining = (14L * 1024L * 1024L - totalBinBytes).coerceAtLeast(0L)
                        val nativeOffice = if (allowNativeOffice && remaining > 0L) {
                            MeeraFileVault.readNativeOfficeBytes(sItem, remaining)
                        } else null
                        if (nativeOffice != null) {
                            totalBinBytes += nativeOffice.second.size.toLong()
                            hasNativeOfficePayload = true
                            MeeraDebugLog.log("FILE_STUDIO", "Native Office source attached: ${sItem.name} (${nativeOffice.first})")
                            partsArr.put(JSONObject().put("inlineData", JSONObject().put("mimeType", nativeOffice.first).put("data", b64(nativeOffice.second))))
                        } else {
                            val txt = MeeraFileVault.extractFullText(sItem, if (allSources.size > 1) 14000 else 24000)
                            if (txt.isNotBlank()) {
                                partsArr.put(JSONObject().put("text", "EXISTING SOURCE FILE '${sItem.name}' (${sItem.kind}):\n$txt"))
                            }
                        }
                    }
                }
            }
            partsArr.put(JSONObject().put("text", "$schemaPrompt$existingLotCtx$multiFileHint\n\nUSER INSTRUCTION:\n$instruction"))
            return JSONObject()
                .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", partsArr)))
                .put("generationConfig", JSONObject()
                    .put("responseMimeType", "application/json")
                    .put("temperature", 0.1)
                    .put("maxOutputTokens", 8192))
        }

        val body = buildStudioBody(allowNativeOffice = true)
        var fallbackTextBody: JSONObject? = null

        val apiHost = "generativelanguage." + "googleapis.com"
        val defaultQueue = listOf(
            "gemini-helium",
            "gemini-4-hydrogen",
            "gemini-3.8-flash",
            "gemini-3.7-flash",
            "gemini-flash-lite-latest"
        )
        val modelQueue = if (preferredModel.isNotBlank() && !preferredModel.equals("AUTO", true)) {
            (listOf(preferredModel) + defaultQueue).distinct()
        } else {
            defaultQueue
        }

        for ((idx, model) in modelQueue.withIndex()) {
            try {
                if (taskId > 0L) {
                    val pct = (20 + idx * 8).coerceAtMost(55)
                    MeeraBackgroundMonitor.updateProgress(taskId, pct, "मॉडल '$model' से फ़ाइल डेटा तैयार हो रहा है...", model)
                }
                val isHeliumOrHydrogen = model.contains("helium") || model.contains("hydrogen")
                val client = if (isHeliumOrHydrogen) hydrogenHttp else http
                val payloadsToTry = mutableListOf(body)
                var retryIdx = 0
                while (retryIdx < payloadsToTry.size) {
                    val rawBody = payloadsToTry[retryIdx]
                    retryIdx++
                    val activeBody = if (model.contains("helium") || model.contains("hydrogen")) {
                        JSONObject(rawBody.toString()).apply {
                            optJSONObject("generationConfig")?.apply {
                                if (model.contains("helium")) remove("temperature")
                                put("maxOutputTokens", 32768)
                                put("thinkingConfig", JSONObject().put("thinkingLevel", "HIGH"))
                            }
                        }
                    } else rawBody
                    val req = Request.Builder()
                        .url("https://$apiHost/v1beta/models/$model:generateContent")
                        .header("x-goog-api-key", apiKey)
                        .post(activeBody.toString().toRequestBody("application/json".toMediaType()))
                        .build()
                    client.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) {
                            val codeNum = resp.code
                            MeeraDebugLog.log("FILE_STUDIO", "Model $model HTTP $codeNum:${resp.body?.string()?.take(180)}")
                            if (codeNum == 400 && hasNativeOfficePayload && payloadsToTry.size == 1) {
                                MeeraDebugLog.log("FILE_STUDIO", "Native Office HTTP 400 on $model -> retrying with extracted text fallback")
                                if (fallbackTextBody == null) fallbackTextBody = buildStudioBody(allowNativeOffice = false)
                                fallbackTextBody?.let { payloadsToTry.add(it) }
                            } else if (taskId > 0L) {
                                MeeraBackgroundMonitor.updateProgress(taskId, (24 + idx * 8).coerceAtMost(58), "$model व्यस्त (HTTP $codeNum) → अगले मॉडल पर शिफ्ट...", model)
                            }
                            return@use
                        }
                        val j = JSONObject(resp.body!!.string())
                        val outParts = j.optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts")
                        val sb = StringBuilder()
                        if (outParts != null) {
                            for (i in 0 until outParts.length()) {
                                sb.append(outParts.optJSONObject(i)?.optString("text", "") ?: "")
                            }
                        }
                        val rawTxt = sb.toString().trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
                        val startIdx = rawTxt.indexOf('{')
                        val endIdx = rawTxt.lastIndexOf('}')
                        if (startIdx >= 0 && endIdx > startIdx) {
                            return JSONObject(rawTxt.substring(startIdx, endIdx + 1)) to model
                        } else {
                            MeeraDebugLog.log("FILE_STUDIO", "Model $model returned non-JSON (${rawTxt.length} chars)")
                        }
                    }
                }
            } catch (e: Exception) {
                MeeraDebugLog.log("FILE_STUDIO", "Model $model failed: ${e.message}")
                if (taskId > 0L) {
                    MeeraBackgroundMonitor.updateProgress(taskId, (24 + idx * 8).coerceAtMost(58), "$model टाइमआउट/एरर → अगले मॉडल पर शिफ्ट...", model)
                }
            }
        }
        return null
    }

    private fun parseRows(arr: JSONArray?): List<List<String>> {
        if (arr == null) return emptyList()
        val out = mutableListOf<List<String>>()
        for (i in 0 until arr.length()) {
            val rowArr = arr.optJSONArray(i) ?: continue
            val cells = mutableListOf<String>()
            for (c in 0 until rowArr.length()) {
                val v = rowArr.opt(c)
                cells.add(if (v == null || v == JSONObject.NULL) "" else v.toString())
            }
            if (cells.isNotEmpty()) out.add(cells)
        }
        return out
    }

    private fun parseStringList(arr: JSONArray?): List<String> {
        if (arr == null) return emptyList()
        val out = mutableListOf<String>()
        for (i in 0 until arr.length()) {
            val s = arr.optString(i, "").trim()
            if (s.isNotBlank()) out.add(s)
        }
        return out
    }

    /** Preserves empty separator cells ("") inside headers so side-by-side tables never shift left */
    private fun parseHeaderRow(arr: JSONArray?): List<String> {
        if (arr == null) return emptyList()
        val out = mutableListOf<String>()
        for (i in 0 until arr.length()) {
            val v = arr.opt(i)
            val s = if (v == null || v == JSONObject.NULL) "" else v.toString().trim()
            out.add(s)
        }
        return if (out.all { it.isBlank() }) emptyList() else out
    }

    /** Clean human-readable filenames without machine timestamps (adds _v2/_v3 only on collision) */
    private fun resolveCleanHumanFileName(base: String, ext: String, existingNames: List<String>): String {
        val existingSet = existingNames.map { it.lowercase(Locale.ROOT) }.toSet()
        val first = "$base.$ext"
        if (first.lowercase(Locale.ROOT) !in existingSet) return first
        for (v in 2..99) {
            val cand = "${base}_v$v.$ext"
            if (cand.lowercase(Locale.ROOT) !in existingSet) return cand
        }
        return "${base}_${System.currentTimeMillis() % 10000}.$ext"
    }

    /** Prefixes modern Excel functions with _xlfn. in OOXML so Excel/Sheets never show #NAME? */
    private fun normalizeExcelFormula(rawF: String): String {
        val modernFns = listOf(
            "XLOOKUP", "XMATCH", "IFS", "SWITCH", "TEXTJOIN",
            "MAXIFS", "MINIFS", "FILTER", "UNIQUE", "SORT", "SORTBY", "LET", "LAMBDA"
        )
        var out = rawF.trim()
        for (fn in modernFns) {
            out = Regex("(?i)(?<![A-Z0-9_.])($fn)\\(").replace(out) { m ->
                "_xlfn.${m.groupValues[1].uppercase(Locale.ROOT)}("
            }
        }
        return out
    }

    /** Reads back the actual saved file from disk to build a factual, zero-hallucination verification proof */
    private fun verifyWrittenFileFromDisk(file: File, fmt: String): String {
        if (!file.exists() || file.length() <= 0L) return "MISSING_OR_EMPTY_FILE"
        return try {
            val kb = (file.length() / 1024L).coerceAtLeast(1L)
            when (fmt.uppercase(Locale.ROOT)) {
                "EXCEL" -> {
                    val entries = LinkedHashMap<String, ByteArray>()
                    java.util.zip.ZipInputStream(file.inputStream().buffered()).use { zis ->
                        var e = zis.nextEntry
                        while (e != null) {
                            val n = e.name
                            if (!e.isDirectory && (n == "xl/workbook.xml" || n == "xl/sharedStrings.xml" || (n.startsWith("xl/worksheets/sheet") && n.endsWith(".xml")))) {
                                entries[n] = zis.readBytes()
                            }
                            zis.closeEntry()
                            e = zis.nextEntry
                        }
                    }
                    val sharedStrings = mutableListOf<String>()
                    entries["xl/sharedStrings.xml"]?.let { bytes ->
                        val p = android.util.Xml.newPullParser()
                        p.setInput(java.io.ByteArrayInputStream(bytes), "UTF-8")
                        var inSi = false
                        val cur = StringBuilder()
                        var ev = p.eventType
                        while (ev != org.xmlpull.v1.XmlPullParser.END_DOCUMENT) {
                            when (ev) {
                                org.xmlpull.v1.XmlPullParser.START_TAG -> {
                                    if (p.name == "si") { inSi = true; cur.setLength(0) }
                                    else if (inSi && p.name == "t") cur.append(p.nextText())
                                }
                                org.xmlpull.v1.XmlPullParser.END_TAG -> {
                                    if (p.name == "si") { sharedStrings.add(cur.toString()); inSi = false }
                                }
                            }
                            ev = p.next()
                        }
                    }
                    val sheetNames = mutableListOf<String>()
                    entries["xl/workbook.xml"]?.let { wbBytes ->
                        Regex("<sheet\\b[^>]*name=\"([^\"]+)\"").findAll(String(wbBytes, Charsets.UTF_8)).forEach { m ->
                            sheetNames.add(m.groupValues[1])
                        }
                    }
                    val sheetKeys = entries.keys.filter { it.startsWith("xl/worksheets/sheet") && it.endsWith(".xml") }
                        .sortedBy { Regex("sheet(\\d+)\\.xml").find(it)?.groupValues?.get(1)?.toIntOrNull() ?: 999 }
                    val summaries = mutableListOf<String>()
                    sheetKeys.take(3).forEachIndexed { idx, key ->
                        val sName = sheetNames.getOrNull(idx) ?: "Sheet${idx + 1}"
                        val bytes = entries[key] ?: return@forEachIndexed
                        val p = android.util.Xml.newPullParser()
                        p.setInput(java.io.ByteArrayInputStream(bytes), "UTF-8")
                        var rowCount = 0
                        var curRowNum = 0
                        var cellRef = ""
                        var cellType = ""
                        var inCell = false
                        var cellVal = ""
                        var cellFormula = ""
                        val row1Cells = mutableListOf<String>()
                        val formulas = mutableListOf<String>()
                        var ev = p.eventType
                        while (ev != org.xmlpull.v1.XmlPullParser.END_DOCUMENT) {
                            when (ev) {
                                org.xmlpull.v1.XmlPullParser.START_TAG -> {
                                    when (p.name) {
                                        "row" -> {
                                            rowCount++
                                            curRowNum = p.getAttributeValue(null, "r")?.toIntOrNull() ?: rowCount
                                        }
                                        "c" -> {
                                            inCell = true
                                            cellRef = p.getAttributeValue(null, "r").orEmpty()
                                            cellType = p.getAttributeValue(null, "t").orEmpty()
                                            cellVal = ""
                                            cellFormula = ""
                                        }
                                        "f" -> if (inCell) cellFormula = p.nextText().trim()
                                        "v" -> if (inCell) {
                                            val raw = p.nextText()
                                            cellVal = if (cellType == "s") sharedStrings.getOrNull(raw.toIntOrNull() ?: -1).orEmpty() else raw
                                        }
                                        "t" -> if (inCell && cellType == "inlineStr") cellVal += p.nextText()
                                    }
                                }
                                org.xmlpull.v1.XmlPullParser.END_TAG -> {
                                    if (p.name == "c" && inCell) {
                                        if (curRowNum == 1 && row1Cells.size < 12) {
                                            val disp = if (cellVal.isBlank()) "(blank)" else cellVal.trim().take(20)
                                            row1Cells.add("$cellRef='$disp'")
                                        }
                                        if (cellFormula.isNotBlank() && formulas.size < 8) {
                                            val vTag = if (cellVal.isNotBlank()) "[$cellVal]" else ""
                                            formulas.add("$cellRef=$cellFormula$vTag")
                                        }
                                        inCell = false
                                    }
                                }
                            }
                            ev = p.next()
                        }
                        val fPart = if (formulas.isNotEmpty()) ", Formulas=${formulas.joinToString(", ")}" else ""
                        summaries.add("$sName(rows=$rowCount, Row1=[${row1Cells.joinToString(", ")}]$fPart)")
                    }
                    "XLSX(${kb}KB, tabs=${sheetKeys.size}): ${summaries.joinToString(" | ")}"
                }
                "WORD" -> {
                    var docXml = ""
                    java.util.zip.ZipInputStream(file.inputStream().buffered()).use { zis ->
                        var e = zis.nextEntry
                        while (e != null) {
                            if (e.name == "word/document.xml") {
                                docXml = zis.readBytes().toString(Charsets.UTF_8)
                                break
                            }
                            zis.closeEntry()
                            e = zis.nextEntry
                        }
                    }
                    val paraCount = Regex("<w:p[ >]").findAll(docXml).count()
                    val tblCount = Regex("<w:tbl[ >]").findAll(docXml).count()
                    "DOCX(${kb}KB, paragraphs=$paraCount, tables=$tblCount)"
                }
                "PDF" -> {
                    val bytes = file.readBytes()
                    val headerOk = bytes.size >= 5 && String(bytes, 0, 5, Charsets.US_ASCII) == "%PDF-"
                    val txt = String(bytes, Charsets.ISO_8859_1)
                    val pages = Regex("/Type\\s*/Page\\b").findAll(txt).count().coerceAtLeast(1)
                    "PDF(${kb}KB, validHeader=$headerOk, pages=$pages)"
                }
                else -> "${fmt}(${kb}KB)"
            }
        } catch (e: Exception) {
            "VERIFY_ERR(${e.message?.take(60)})"
        }
    }

    private fun xmlEsc(s: String): String = s
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&apos;")

    private fun colLetter(idx: Int): String {
        var n = idx + 1
        val sb = StringBuilder()
        while (n > 0) {
            val rem = (n - 1) % 26
            sb.insert(0, ('A'.code + rem).toChar())
            n = (n - 1) / 26
        }
        return sb.toString()
    }

    private fun sanitizeSheetName(raw: String, usedNames: MutableSet<String>, fallbackIdx: Int): String {
        val base = raw.replace(Regex("[\\\\/*?:\\[\\]]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .ifBlank { "Sheet$fallbackIdx" }
            .take(28)
        var cand = base
        var n = 2
        while (cand.lowercase(Locale.ROOT) in usedNames) {
            cand = "${base.take(25)}_$n"
            n++
        }
        usedNames.add(cand.lowercase(Locale.ROOT))
        return cand
    }

    private fun colIndexFromLetters(letters: String): Int {
        var idx = 0
        for (ch in letters.uppercase(Locale.ROOT)) {
            if (ch in 'A'..'Z') idx = idx * 26 + (ch.code - 'A'.code + 1)
        }
        return idx - 1
    }

    private fun evalSimpleRangeFormula(rawF: String, rows: List<List<String>>): Double? {
        val m = Regex("(?i)^(SUM|AVERAGE)\\(([A-Z]+)(\\d+):([A-Z]+)(\\d+)\\)$").matchEntire(rawF.trim()) ?: return null
        val fn = m.groupValues[1].uppercase(Locale.ROOT)
        val cStart = colIndexFromLetters(m.groupValues[2])
        val rStart = (m.groupValues[3].toIntOrNull() ?: return null) - 1
        val cEnd = colIndexFromLetters(m.groupValues[4])
        val rEnd = (m.groupValues[5].toIntOrNull() ?: return null) - 1
        if (cStart < 0 || cEnd < cStart || rStart < 0 || rEnd < rStart) return null
        val vals = mutableListOf<Double>()
        for (r in rStart..minOf(rEnd, rows.lastIndex)) {
            val row = rows[r]
            for (c in cStart..minOf(cEnd, row.lastIndex)) {
                parseNumericValue(row[c])?.let { vals.add(it) }
            }
        }
        if (vals.isEmpty()) return null
        return if (fn == "SUM") vals.sum() else vals.sum() / vals.size.toDouble()
    }

    private fun buildWorksheetXml(table: AuditedTable, nsBase: String, isFirstSheet: Boolean = true): String {
        val rows = table.rows
        val maxCols = rows.maxOfOrNull { it.size } ?: 1
        val colWidths = IntArray(maxCols) { 14 }
        for (row in rows) {
            for (c in row.indices) {
                val v = row[c]
                val effectiveLen = if (v.startsWith("=")) 13 else v.length
                val padded = (effectiveLen + 6).coerceIn(12, 42)
                if (padded > colWidths[c]) {
                    colWidths[c] = padded
                }
            }
        }

        val colsXml = StringBuilder("<cols>")
        for (c in 0 until maxCols) {
            val idx1 = c + 1
            colsXml.append("<col min=\"$idx1\" max=\"$idx1\" width=\"${colWidths[c]}\" customWidth=\"1\"/>")
        }
        colsXml.append("</cols>")

        val tabAttr = if (isFirstSheet) " tabSelected=\"1\"" else ""
        val sheetViewsXml = if (rows.size >= 2) {
            "<sheetViews><sheetView$tabAttr showGridLines=\"1\" workbookViewId=\"0\">" +
                "<pane ySplit=\"1\" topLeftCell=\"A2\" activePane=\"bottomLeft\" state=\"frozen\"/>" +
                "<selection pane=\"bottomLeft\" activeCell=\"A2\" sqref=\"A2\"/>" +
                "</sheetView></sheetViews>"
        } else {
            "<sheetViews><sheetView$tabAttr showGridLines=\"1\" workbookViewId=\"0\"/></sheetViews>"
        }

        val sheetXml = StringBuilder()
        sheetXml.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>")
        sheetXml.append("<worksheet xmlns=\"$nsBase/spreadsheetml/2006/main\">")
        sheetXml.append(sheetViewsXml)
        sheetXml.append(colsXml)
        sheetXml.append("<sheetData>")

        for ((rIdx, row) in rows.withIndex()) {
            val rNum = rIdx + 1
            val isHeader = rIdx == 0
            val isSummary = !isHeader && (isSummaryRow(row) || isSectionRow(row))
            val isZebra = !isHeader && !isSummary && (rIdx % 2 == 0)
            val rowH = when {
                isHeader -> "28"
                isSummary -> "24"
                else -> "22"
            }
            sheetXml.append("<row r=\"$rNum\" ht=\"$rowH\" customHeight=\"1\">")
            for ((cIdx, rawVal) in row.withIndex()) {
                val ref = "${colLetter(cIdx)}$rNum"
                val trimmed = rawVal.trim()
                val isDecCol = cIdx in table.decimalColIndices
                val isLeadingZeroCode = trimmed.length > 1 && trimmed.startsWith("0") && trimmed.all { it.isDigit() }
                val isLongIdCode = !isHeader && !isSummary && !isDecCol && trimmed.length >= 7 && trimmed.all { it.isDigit() }
                val keepAsTextCode = isLeadingZeroCode || isLongIdCode
                val num = if (keepAsTextCode) null else parseNumericValue(trimmed)
                val isFormula = trimmed.startsWith("=") && trimmed.length > 1
                val isSerial = cIdx in table.serialColIndices

                val cellLow = trimmed.lowercase(Locale.ROOT)
                val isCellSummaryLabel = !isHeader && (
                    cellLow == "total" || cellLow == "average" || cellLow == "grand total" ||
                        cellLow == "subtotal" || cellLow.startsWith("total ") || cellLow == "कुल" || cellLow == "औसत"
                    )
                val isCellSummaryStyle = isCellSummaryLabel || (isFormula && (trimmed.uppercase(Locale.ROOT).startsWith("=SUM(") || trimmed.uppercase(Locale.ROOT).startsWith("=AVERAGE("))) ||
                    (isSummary && row.size <= 4)

                val styleId = when {
                    isHeader && trimmed.isNotEmpty() -> 1
                    isHeader -> 0
                    isCellSummaryStyle && (isFormula || num != null) -> if (isDecCol || isFormula) 8 else 9
                    isCellSummaryStyle -> 7
                    keepAsTextCode -> if (isZebra) 11 else 10
                    isSerial && num != null -> if (isZebra) 6 else 5
                    (isFormula || num != null) && !isDecCol -> if (isZebra) 6 else 5
                    (isFormula || num != null) -> if (isZebra) 4 else 3
                    else -> if (isZebra && trimmed.isNotEmpty()) 2 else 0
                }

                if (isFormula) {
                    val rawF = trimmed.substring(1)
                    val f = xmlEsc(normalizeExcelFormula(rawF))
                    val cachedNum: Double? = evalSimpleRangeFormula(rawF, rows)
                    val cachedTag = if (cachedNum != null) {
                        val fmtVal = if (isDecCol || (cachedNum % 1.0 != 0.0)) String.format(Locale.US, "%.2f", cachedNum) else String.format(Locale.US, "%.0f", cachedNum)
                        "<v>$fmtVal</v>"
                    } else ""
                    sheetXml.append("<c r=\"$ref\" s=\"$styleId\"><f>$f</f>$cachedTag</c>")
                } else if (num != null) {
                    val plainNum = try {
                        java.math.BigDecimal.valueOf(num).stripTrailingZeros().toPlainString()
                    } catch (_: Exception) {
                        num.toString()
                    }
                    sheetXml.append("<c r=\"$ref\" s=\"$styleId\"><v>$plainNum</v></c>")
                } else {
                    sheetXml.append("<c r=\"$ref\" s=\"$styleId\" t=\"inlineStr\"><is><t>${xmlEsc(rawVal)}</t></is></c>")
                }
            }
            sheetXml.append("</row>")
        }
        sheetXml.append("</sheetData>")
        if (rows.size >= 2 && maxCols >= 1) {
            val firstSummaryIdx = rows.drop(1).indexOfFirst { isSummaryRow(it) || isSectionRow(it) }
            val lastFilterRow = if (firstSummaryIdx > 0) (1 + firstSummaryIdx) else rows.size
            if (lastFilterRow >= 2) {
                sheetXml.append("<autoFilter ref=\"A1:${colLetter(maxCols - 1)}$lastFilterRow\"/>")
            }
        }
        sheetXml.append("</worksheet>")
        return sheetXml.toString()
    }

    private fun buildMultiSheetXlsxFile(outFile: File, sheets: List<ExcelSheetSpec>) {
        val nsBase = "http://schemas." + "openxmlformats.org"
        val usedNames = mutableSetOf<String>()
        val cleanSheets = sheets.mapIndexed { idx, spec ->
            sanitizeSheetName(spec.name, usedNames, idx + 1) to spec.table
        }

        val sheetOverrides = StringBuilder()
        val sheetTags = StringBuilder()
        val sheetRels = StringBuilder()
        for ((idx, pair) in cleanSheets.withIndex()) {
            val sNum = idx + 1
            val safeName = xmlEsc(pair.first)
            sheetOverrides.append("  <Override PartName=\"/xl/worksheets/sheet$sNum.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>\n")
            sheetTags.append("    <sheet name=\"$safeName\" sheetId=\"$sNum\" r:id=\"rId$sNum\"/>\n")
            sheetRels.append("  <Relationship Id=\"rId$sNum\" Type=\"$nsBase/officeDocument/2006/relationships/worksheet\" Target=\"worksheets/sheet$sNum.xml\"/>\n")
        }
        val styleRelId = "rId${cleanSheets.size + 1}"

        val contentTypes = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n" +
            "<Types xmlns=\"$nsBase/package/2006/content-types\">\n" +
            "  <Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>\n" +
            "  <Default Extension=\"xml\" ContentType=\"application/xml\"/>\n" +
            "  <Override PartName=\"/xl/workbook.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml\"/>\n" +
            sheetOverrides.toString() +
            "  <Override PartName=\"/xl/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml\"/>\n" +
            "</Types>"

        val rootRels = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n" +
            "<Relationships xmlns=\"$nsBase/package/2006/relationships\">\n" +
            "  <Relationship Id=\"rId1\" Type=\"$nsBase/officeDocument/2006/relationships/officeDocument\" Target=\"xl/workbook.xml\"/>\n" +
            "</Relationships>"

        val workbook = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n" +
            "<workbook xmlns=\"$nsBase/spreadsheetml/2006/main\" xmlns:r=\"$nsBase/officeDocument/2006/relationships\">\n" +
            "  <sheets>\n" +
            sheetTags.toString() +
            "  </sheets>\n" +
            "  <calcPr calcId=\"171027\" fullCalcOnLoad=\"1\"/>\n" +
            "</workbook>"

        val wbRels = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n" +
            "<Relationships xmlns=\"$nsBase/package/2006/relationships\">\n" +
            sheetRels.toString() +
            "  <Relationship Id=\"$styleRelId\" Type=\"$nsBase/officeDocument/2006/relationships/styles\" Target=\"styles.xml\"/>\n" +
            "</Relationships>"

        val styles = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n" +
            "<styleSheet xmlns=\"$nsBase/spreadsheetml/2006/main\">\n" +
            "  <fonts count=\"3\">\n" +
            "    <font><sz val=\"10.5\"/><color rgb=\"FF1F2937\"/><name val=\"Arial\"/></font>\n" +
            "    <font><b/><sz val=\"10.5\"/><color rgb=\"FFFFFFFF\"/><name val=\"Arial\"/></font>\n" +
            "    <font><b/><sz val=\"10.5\"/><color rgb=\"FF111827\"/><name val=\"Arial\"/></font>\n" +
            "  </fonts>\n" +
            "  <fills count=\"5\">\n" +
            "    <fill><patternFill patternType=\"none\"/></fill>\n" +
            "    <fill><patternFill patternType=\"gray125\"/></fill>\n" +
            "    <fill><patternFill patternType=\"solid\"><fgColor rgb=\"FF1F2937\"/><bgColor indexed=\"64\"/></patternFill></fill>\n" +
            "    <fill><patternFill patternType=\"solid\"><fgColor rgb=\"FFF9FAFB\"/><bgColor indexed=\"64\"/></patternFill></fill>\n" +
            "    <fill><patternFill patternType=\"solid\"><fgColor rgb=\"FFF1F5F9\"/><bgColor indexed=\"64\"/></patternFill></fill>\n" +
            "  </fills>\n" +
            "  <borders count=\"3\">\n" +
            "    <border><left/><right/><top/><bottom/><diagonal/></border>\n" +
            "    <border><left style=\"thin\"><color rgb=\"FFE2E8F0\"/></left><right style=\"thin\"><color rgb=\"FFE2E8F0\"/></right><top style=\"thin\"><color rgb=\"FFE2E8F0\"/></top><bottom style=\"thin\"><color rgb=\"FFE2E8F0\"/></bottom><diagonal/></border>\n" +
            "    <border><left style=\"thin\"><color rgb=\"FFCBD5E1\"/></left><right style=\"thin\"><color rgb=\"FFCBD5E1\"/></right><top style=\"medium\"><color rgb=\"FF334155\"/></top><bottom style=\"double\"><color rgb=\"FF334155\"/></bottom><diagonal/></border>\n" +
            "  </borders>\n" +
            "  <cellStyleXfs count=\"1\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\"/></cellStyleXfs>\n" +
            "  <cellXfs count=\"12\">\n" +
            "    <xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"1\" xfId=\"0\" applyFont=\"1\" applyBorder=\"1\" applyAlignment=\"1\"><alignment horizontal=\"left\" vertical=\"center\" wrapText=\"1\"/></xf>\n" +
            "    <xf numFmtId=\"0\" fontId=\"1\" fillId=\"2\" borderId=\"1\" xfId=\"0\" applyFont=\"1\" applyFill=\"1\" applyBorder=\"1\" applyAlignment=\"1\"><alignment horizontal=\"center\" vertical=\"center\" wrapText=\"1\"/></xf>\n" +
            "    <xf numFmtId=\"0\" fontId=\"0\" fillId=\"3\" borderId=\"1\" xfId=\"0\" applyFont=\"1\" applyFill=\"1\" applyBorder=\"1\" applyAlignment=\"1\"><alignment horizontal=\"left\" vertical=\"center\" wrapText=\"1\"/></xf>\n" +
            "    <xf numFmtId=\"2\" fontId=\"0\" fillId=\"0\" borderId=\"1\" xfId=\"0\" applyNumberFormat=\"1\" applyFont=\"1\" applyBorder=\"1\" applyAlignment=\"1\"><alignment horizontal=\"right\" vertical=\"center\"/></xf>\n" +
            "    <xf numFmtId=\"2\" fontId=\"0\" fillId=\"3\" borderId=\"1\" xfId=\"0\" applyNumberFormat=\"1\" applyFont=\"1\" applyFill=\"1\" applyBorder=\"1\" applyAlignment=\"1\"><alignment horizontal=\"right\" vertical=\"center\"/></xf>\n" +
            "    <xf numFmtId=\"1\" fontId=\"0\" fillId=\"0\" borderId=\"1\" xfId=\"0\" applyNumberFormat=\"1\" applyFont=\"1\" applyBorder=\"1\" applyAlignment=\"1\"><alignment horizontal=\"center\" vertical=\"center\"/></xf>\n" +
            "    <xf numFmtId=\"1\" fontId=\"0\" fillId=\"3\" borderId=\"1\" xfId=\"0\" applyNumberFormat=\"1\" applyFont=\"1\" applyFill=\"1\" applyBorder=\"1\" applyAlignment=\"1\"><alignment horizontal=\"center\" vertical=\"center\"/></xf>\n" +
            "    <xf numFmtId=\"0\" fontId=\"2\" fillId=\"4\" borderId=\"2\" xfId=\"0\" applyFont=\"1\" applyFill=\"1\" applyBorder=\"1\" applyAlignment=\"1\"><alignment horizontal=\"left\" vertical=\"center\"/></xf>\n" +
            "    <xf numFmtId=\"2\" fontId=\"2\" fillId=\"4\" borderId=\"2\" xfId=\"0\" applyNumberFormat=\"1\" applyFont=\"1\" applyFill=\"1\" applyBorder=\"1\" applyAlignment=\"1\"><alignment horizontal=\"right\" vertical=\"center\"/></xf>\n" +
            "    <xf numFmtId=\"1\" fontId=\"2\" fillId=\"4\" borderId=\"2\" xfId=\"0\" applyNumberFormat=\"1\" applyFont=\"1\" applyFill=\"1\" applyBorder=\"1\" applyAlignment=\"1\"><alignment horizontal=\"center\" vertical=\"center\"/></xf>\n" +
            "    <xf numFmtId=\"49\" fontId=\"0\" fillId=\"0\" borderId=\"1\" xfId=\"0\" applyNumberFormat=\"1\" applyFont=\"1\" applyBorder=\"1\" applyAlignment=\"1\"><alignment horizontal=\"center\" vertical=\"center\"/></xf>\n" +
            "    <xf numFmtId=\"49\" fontId=\"0\" fillId=\"3\" borderId=\"1\" xfId=\"0\" applyNumberFormat=\"1\" applyFont=\"1\" applyFill=\"1\" applyBorder=\"1\" applyAlignment=\"1\"><alignment horizontal=\"center\" vertical=\"center\"/></xf>\n" +
            "  </cellXfs>\n" +
            "  <cellStyles count=\"1\"><cellStyle name=\"Normal\" xfId=\"0\" builtinId=\"0\"/></cellStyles>\n" +
            "</styleSheet>"

        ZipOutputStream(FileOutputStream(outFile)).use { zos ->
            fun put(name: String, data: String) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(data.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
            put("[Content_Types].xml", contentTypes)
            put("_rels/.rels", rootRels)
            put("xl/workbook.xml", workbook)
            put("xl/_rels/workbook.xml.rels", wbRels)
            put("xl/styles.xml", styles)
            for ((idx, pair) in cleanSheets.withIndex()) {
                val sNum = idx + 1
                put("xl/worksheets/sheet$sNum.xml", buildWorksheetXml(pair.second, nsBase, idx == 0))
            }
        }
    }

    private data class DocSection(
        val heading: String = "",
        val subheading: String = "",
        val keyValues: List<Pair<String, String>> = emptyList(),
        val paragraphs: List<String> = emptyList(),
        val bullets: List<String> = emptyList(),
        val table: AuditedTable? = null
    )

    private fun parseKeyValues(arr: JSONArray?): List<Pair<String, String>> {
        if (arr == null) return emptyList()
        val out = mutableListOf<Pair<String, String>>()
        for (i in 0 until arr.length()) {
            val item = arr.opt(i)
            when (item) {
                is JSONArray -> {
                    val k = item.optString(0, "").trim()
                    val v = item.optString(1, "").trim()
                    if (k.isNotBlank() || v.isNotBlank()) out.add(k to v)
                }
                is JSONObject -> {
                    val k = item.optString("label", item.optString("key", "")).trim()
                    val v = item.optString("value", "").trim()
                    if (k.isNotBlank() || v.isNotBlank()) out.add(k to v)
                }
            }
        }
        return out
    }

    private fun parseAuditedDocTable(obj: JSONObject?): AuditedTable? {
        if (obj == null) return null
        val h = parseHeaderRow(obj.optJSONArray("headers"))
        val b = parseRows(obj.optJSONArray("rows"))
        val raw = if (h.isNotEmpty() && b.firstOrNull()?.map { it.trim().lowercase(Locale.ROOT) } != h.map { it.trim().lowercase(Locale.ROOT) }) {
            listOf(h) + b
        } else b
        if (raw.isEmpty()) return null
        val sumC = parseIntSet(obj.optJSONArray("sum_cols"))
        val decC = parseIntSet(obj.optJSONArray("decimal_cols"))
        val preserve = obj.optBoolean("preserve_layout", false)
        return auditAndNormalizeTable(raw, forExcel = false, aiSumCols = sumC, aiDecimalCols = decC, preserveLayout = preserve)
    }

    private fun parseRichDocSections(aiJson: JSONObject): List<DocSection> {
        val out = mutableListOf<DocSection>()
        val secArr = aiJson.optJSONArray("sections")
        if (secArr != null && secArr.length() > 0) {
            for (i in 0 until secArr.length()) {
                val o = secArr.optJSONObject(i) ?: continue
                val heading = o.optString("heading", "").trim()
                val subheading = o.optString("subheading", "").trim()
                val kvs = parseKeyValues(o.optJSONArray("key_values"))
                val paras = parseStringList(o.optJSONArray("paragraphs"))
                val bullets = parseStringList(o.optJSONArray("bullets"))
                val tblObj = o.optJSONObject("table") ?: if (o.has("rows") || o.has("headers")) o else null
                val tbl = parseAuditedDocTable(tblObj)
                if (heading.isNotBlank() || subheading.isNotBlank() || kvs.isNotEmpty() || paras.isNotEmpty() || bullets.isNotEmpty() || tbl != null) {
                    out.add(DocSection(heading, subheading, kvs, paras, bullets, tbl))
                }
            }
        }
        // Seamless backward compatibility if Gemini returned top-level paragraphs / headers / rows
        val topParas = parseStringList(aiJson.optJSONArray("paragraphs"))
        val topBullets = parseStringList(aiJson.optJSONArray("bullets"))
        val topKvs = parseKeyValues(aiJson.optJSONArray("key_values"))
        val topTbl = if (out.none { it.table != null } && (aiJson.has("rows") || aiJson.has("headers"))) {
            parseAuditedDocTable(aiJson)
        } else null
        if (out.isEmpty()) {
            if (topKvs.isNotEmpty() || topParas.isNotEmpty() || topBullets.isNotEmpty() || topTbl != null) {
                out.add(DocSection(keyValues = topKvs, paragraphs = topParas, bullets = topBullets, table = topTbl))
            }
        } else if (topTbl != null) {
            out.add(DocSection(table = topTbl))
        }
        return out
    }

    private fun buildPdfFile(outFile: File, title: String, subtitle: String, sections: List<DocSection>) {
        val doc = PdfDocument()
        val pageW = 595
        val pageH = 842
        val margin = 36f
        val maxW = pageW - margin * 2

        val bannerBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#1E3A8A") }
        val bannerTitle = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 15.5f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val bannerSub = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#CBD5E1")
            textSize = 9.5f
        }
        val headingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#1E3A8A")
            textSize = 12.2f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val subheadPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#334155")
            textSize = 10.6f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val accentBar = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#2563EB")
            strokeWidth = 1.4f
        }
        val kvLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#0F172A")
            textSize = 10.2f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#1E293B")
            textSize = 10.3f
        }
        val tblHeaderBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#1E3A8A") }
        val tblHeaderText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 9.6f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val zebraBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#F8FAFC") }
        val summaryBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#DBEAFE") }
        val summaryText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#0F172A")
            textSize = 9.8f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val cellText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#1E293B")
            textSize = 9.6f
        }
        val gridStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#CBD5E1")
            style = Paint.Style.STROKE
            strokeWidth = 0.8f
        }
        val footerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#64748B")
            textSize = 8.5f
        }

        val dateLabel = SimpleDateFormat("dd MMM yyyy, hh:mm a", Locale.US).format(Date())
        var pageNum = 1
        var page = doc.startPage(PdfDocument.PageInfo.Builder(pageW, pageH, pageNum).create())
        var canvas = page.canvas
        var y = margin

        fun drawFooter() {
            canvas.drawLine(margin, pageH - 30f, pageW - margin, pageH - 30f, gridStroke)
            canvas.drawText("Generated by Meera AI • $dateLabel", margin, pageH - 18f, footerPaint)
            val pg = "Page $pageNum"
            canvas.drawText(pg, pageW - margin - footerPaint.measureText(pg), pageH - 18f, footerPaint)
        }

        fun startNextPage() {
            drawFooter()
            doc.finishPage(page)
            pageNum++
            page = doc.startPage(PdfDocument.PageInfo.Builder(pageW, pageH, pageNum).create())
            canvas = page.canvas
            y = margin
        }

        canvas.drawRoundRect(RectF(margin, y, pageW - margin, y + 48f), 6f, 6f, bannerBg)
        canvas.drawText(title.take(58), margin + 12f, y + 22f, bannerTitle)
        val bannerSubText = subtitle.ifBlank { dateLabel }.take(78)
        canvas.drawText(bannerSubText, margin + 12f, y + 38f, bannerSub)
        y += 62f

        fun drawWrappedText(text: String, paint: Paint = bodyPaint, indentX: Float = 0f, lineH: Float = 14.8f) {
            val availW = (maxW - indentX).coerceAtLeast(80f)
            val words = text.split(Regex("\\s+"))
            var line = ""
            for (w in words) {
                val cand = if (line.isEmpty()) w else "$line $w"
                if (paint.measureText(cand) <= availW) {
                    line = cand
                } else {
                    if (y + lineH > pageH - 42f) startNextPage()
                    canvas.drawText(line, margin + indentX, y, paint)
                    y += lineH
                    line = w
                }
            }
            if (line.isNotEmpty()) {
                if (y + lineH > pageH - 42f) startNextPage()
                canvas.drawText(line, margin + indentX, y, paint)
                y += lineH
            }
        }

        fun drawTableBlock(table: AuditedTable) {
            val rows = table.rows
            if (rows.isEmpty()) return
            y += 4f
            val colCount = rows.first().size.coerceAtLeast(1)
            val weights = FloatArray(colCount) { 1f }
            for (c in 0 until colCount) {
                var maxLen = 4
                for (r in rows) maxLen = maxOf(maxLen, r.getOrElse(c) { "" }.length)
                weights[c] = maxLen.coerceIn(4, 28).toFloat()
            }
            val totalW = weights.sum().coerceAtLeast(1f)
            val colW = FloatArray(colCount) { c -> (weights[c] / totalW) * maxW }

            fun fitText(s: String, paint: Paint, maxCellW: Float): String {
                val avail = (maxCellW - 10f).coerceAtLeast(16f)
                if (paint.measureText(s) <= avail) return s
                var out = s
                while (out.length > 2 && paint.measureText("$out…") > avail) {
                    out = out.dropLast(1)
                }
                return "$out…"
            }

            fun drawGridRow(row: List<String>, isHeader: Boolean, isZebra: Boolean, isSummary: Boolean) {
                val rowH = if (isHeader) 24f else 20f
                val bgPaint = when {
                    isHeader -> tblHeaderBg
                    isSummary -> summaryBg
                    isZebra -> zebraBg
                    else -> null
                }
                if (bgPaint != null) {
                    canvas.drawRect(margin, y, margin + maxW, y + rowH, bgPaint)
                }
                var x = margin
                for (c in 0 until colCount) {
                    val w = colW[c]
                    canvas.drawRect(x, y, x + w, y + rowH, gridStroke)
                    val txtPaint = when {
                        isHeader -> tblHeaderText
                        isSummary -> summaryText
                        else -> cellText
                    }
                    val txt = fitText(row.getOrElse(c) { "" }, txtPaint, w)
                    val tw = txtPaint.measureText(txt)
                    val tx = when {
                        isHeader || c in table.serialColIndices -> x + (w - tw) / 2f
                        c in table.numericColIndices -> x + w - tw - 6f
                        else -> x + 6f
                    }
                    val ty = y + (rowH / 2f) + (txtPaint.textSize * 0.34f)
                    canvas.drawText(txt, tx.coerceAtLeast(x + 3f), ty, txtPaint)
                    x += w
                }
                y += rowH
            }

            val headerRow = rows.first()
            if (y + 44f > pageH - 42f) startNextPage()
            drawGridRow(headerRow, isHeader = true, isZebra = false, isSummary = false)

            for (rIdx in 1 until rows.size) {
                val row = rows[rIdx]
                val isSum = isSummaryRow(row)
                val isZeb = !isSum && (rIdx % 2 == 0)
                if (y + 22f > pageH - 42f) {
                    startNextPage()
                    drawGridRow(headerRow, isHeader = true, isZebra = false, isSummary = false)
                }
                drawGridRow(row, isHeader = false, isZebra = isZeb, isSummary = isSum)
            }
            y += 8f
        }

        for (sec in sections) {
            if (sec.heading.isNotBlank()) {
                if (y + 34f > pageH - 42f) startNextPage()
                y += 4f
                drawWrappedText(sec.heading, headingPaint, indentX = 0f, lineH = 16.5f)
                canvas.drawLine(margin, y - 9f, pageW - margin, y - 9f, accentBar)
                y += 3f
            }
            if (sec.subheading.isNotBlank()) {
                if (y + 20f > pageH - 42f) startNextPage()
                drawWrappedText(sec.subheading, subheadPaint, indentX = 0f, lineH = 15f)
                y += 2f
            }
            for ((k, v) in sec.keyValues) {
                val lineText = if (k.isNotBlank() && v.isNotBlank()) "$k: $v" else (k + v)
                if (k.isNotBlank() && v.isNotBlank() && kvLabelPaint.measureText("$k: ") + bodyPaint.measureText(v) <= maxW) {
                    if (y + 15f > pageH - 42f) startNextPage()
                    val labelStr = "$k: "
                    canvas.drawText(labelStr, margin, y, kvLabelPaint)
                    canvas.drawText(v, margin + kvLabelPaint.measureText(labelStr), y, bodyPaint)
                    y += 15f
                } else {
                    drawWrappedText(lineText, bodyPaint, indentX = 0f, lineH = 14.8f)
                }
            }
            if (sec.keyValues.isNotEmpty()) y += 4f
            for (p in sec.paragraphs) {
                drawWrappedText(p, bodyPaint, indentX = 0f, lineH = 14.8f)
                y += 4f
            }
            for (b in sec.bullets) {
                drawWrappedText("• $b", bodyPaint, indentX = 10f, lineH = 14.6f)
                y += 2.5f
            }
            if (sec.bullets.isNotEmpty()) y += 3f
            sec.table?.let { drawTableBlock(it) }
            y += 4f
        }

        drawFooter()
        doc.finishPage(page)
        FileOutputStream(outFile).use { doc.writeTo(it) }
        doc.close()
    }

    private fun buildDocxFile(outFile: File, title: String, subtitle: String, sections: List<DocSection>) {
        val nsBase = "http://schemas." + "openxmlformats.org"
        val body = StringBuilder()

        fun appendParagraph(
            text: String,
            bold: Boolean = false,
            halfPtSize: Int = 22,
            colorHex: String = "1E293B",
            spaceBefore: Int = 40,
            spaceAfter: Int = 100,
            leftIndent: Int = 0,
            bottomBorderHex: String? = null
        ) {
            body.append("<w:p><w:pPr>")
            body.append("<w:spacing w:before=\"$spaceBefore\" w:after=\"$spaceAfter\" w:line=\"276\" w:lineRule=\"auto\"/>")
            if (leftIndent > 0) body.append("<w:ind w:left=\"$leftIndent\"/>")
            if (bottomBorderHex != null) {
                body.append("<w:pBdr><w:bottom w:val=\"single\" w:sz=\"8\" w:space=\"4\" w:color=\"$bottomBorderHex\"/></w:pBdr>")
            }
            body.append("</w:pPr><w:r><w:rPr>")
            body.append("<w:rFonts w:ascii=\"Calibri\" w:hAnsi=\"Calibri\"/>")
            if (bold) body.append("<w:b/>")
            body.append("<w:color w:val=\"$colorHex\"/><w:sz w:val=\"$halfPtSize\"/><w:szCs w:val=\"$halfPtSize\"/>")
            body.append("</w:rPr><w:t xml:space=\"preserve\">${xmlEsc(text)}</w:t></w:r></w:p>")
        }

        fun appendTableXml(table: AuditedTable) {
            val rows = table.rows
            if (rows.isEmpty()) return
            val colCount = rows.first().size.coerceAtLeast(1)
            val totalDxa = 9360
            val weights = IntArray(colCount) { 4 }
            for (c in 0 until colCount) {
                var maxLen = 4
                for (r in rows) maxLen = maxOf(maxLen, r.getOrElse(c) { "" }.length)
                weights[c] = maxLen.coerceIn(4, 28)
            }
            val sumW = weights.sum().coerceAtLeast(1)
            val colWidths = IntArray(colCount) { c -> ((weights[c].toLong() * totalDxa) / sumW).toInt().coerceAtLeast(650) }

            body.append("<w:tbl><w:tblPr>")
            body.append("<w:tblW w:w=\"$totalDxa\" w:type=\"dxa\"/>")
            body.append("<w:tblBorders>")
            body.append("<w:top w:val=\"single\" w:sz=\"6\" w:space=\"0\" w:color=\"CBD5E1\"/>")
            body.append("<w:left w:val=\"single\" w:sz=\"6\" w:space=\"0\" w:color=\"CBD5E1\"/>")
            body.append("<w:bottom w:val=\"single\" w:sz=\"6\" w:space=\"0\" w:color=\"CBD5E1\"/>")
            body.append("<w:right w:val=\"single\" w:sz=\"6\" w:space=\"0\" w:color=\"CBD5E1\"/>")
            body.append("<w:insideH w:val=\"single\" w:sz=\"4\" w:space=\"0\" w:color=\"E2E8F0\"/>")
            body.append("<w:insideV w:val=\"single\" w:sz=\"4\" w:space=\"0\" w:color=\"E2E8F0\"/>")
            body.append("</w:tblBorders>")
            body.append("<w:tblCellMar>")
            body.append("<w:top w:w=\"90\" w:type=\"dxa\"/><w:left w:w=\"120\" w:type=\"dxa\"/>")
            body.append("<w:bottom w:w=\"90\" w:type=\"dxa\"/><w:right w:w=\"120\" w:type=\"dxa\"/>")
            body.append("</w:tblCellMar></w:tblPr>")
            body.append("<w:tblGrid>")
            for (w in colWidths) body.append("<w:gridCol w:w=\"$w\"/>")
            body.append("</w:tblGrid>")

            for ((rIdx, row) in rows.withIndex()) {
                val isHeader = rIdx == 0
                val isSum = !isHeader && isSummaryRow(row)
                val isZebra = !isHeader && !isSum && (rIdx % 2 == 0)
                val fillHex = when {
                    isHeader -> "1E3A8A"
                    isSum -> "DBEAFE"
                    isZebra -> "F8FAFC"
                    else -> null
                }
                val textColor = if (isHeader) "FFFFFF" else "1E293B"
                val isBold = isHeader || isSum

                body.append("<w:tr>")
                if (isHeader) body.append("<w:trPr><w:tblHeader/></w:trPr>")
                for (c in 0 until colCount) {
                    val cellVal = row.getOrElse(c) { "" }
                    val jc = when {
                        isHeader || c in table.serialColIndices -> "center"
                        c in table.numericColIndices -> "right"
                        else -> "left"
                    }
                    body.append("<w:tc><w:tcPr><w:tcW w:w=\"${colWidths[c]}\" w:type=\"dxa\"/>")
                    if (fillHex != null) body.append("<w:shd w:val=\"clear\" w:color=\"auto\" w:fill=\"$fillHex\"/>")
                    body.append("<w:vAlign w:val=\"center\"/></w:tcPr>")
                    body.append("<w:p><w:pPr><w:jc w:val=\"$jc\"/><w:spacing w:before=\"0\" w:after=\"0\"/></w:pPr>")
                    body.append("<w:r><w:rPr><w:rFonts w:ascii=\"Calibri\" w:hAnsi=\"Calibri\"/>")
                    if (isBold) body.append("<w:b/>")
                    body.append("<w:color w:val=\"$textColor\"/><w:sz w:val=\"20\"/><w:szCs w:val=\"20\"/>")
                    body.append("</w:rPr><w:t xml:space=\"preserve\">${xmlEsc(cellVal)}</w:t></w:r></w:p></w:tc>")
                }
                body.append("</w:tr>")
            }
            body.append("</w:tbl>")
            appendParagraph("", spaceBefore = 0, spaceAfter = 100)
        }

        // Document Title & Optional Subtitle
        appendParagraph(title, bold = true, halfPtSize = 36, colorHex = "1E3A8A", spaceBefore = 0, spaceAfter = if (subtitle.isNotBlank()) 40 else 140, bottomBorderHex = if (subtitle.isBlank()) "2563EB" else null)
        if (subtitle.isNotBlank()) {
            appendParagraph(subtitle, bold = false, halfPtSize = 20, colorHex = "64748B", spaceBefore = 0, spaceAfter = 160, bottomBorderHex = "CBD5E1")
        }

        for (sec in sections) {
            if (sec.heading.isNotBlank()) {
                appendParagraph(sec.heading, bold = true, halfPtSize = 26, colorHex = "1E3A8A", spaceBefore = 180, spaceAfter = 80, bottomBorderHex = "E2E8F0")
            }
            if (sec.subheading.isNotBlank()) {
                appendParagraph(sec.subheading, bold = true, halfPtSize = 22, colorHex = "334155", spaceBefore = 100, spaceAfter = 60)
            }
            for ((k, v) in sec.keyValues) {
                body.append("<w:p><w:pPr><w:spacing w:before=\"30\" w:after=\"60\"/></w:pPr>")
                if (k.isNotBlank()) {
                    body.append("<w:r><w:rPr><w:rFonts w:ascii=\"Calibri\" w:hAnsi=\"Calibri\"/><w:b/><w:color w:val=\"0F172A\"/><w:sz w:val=\"21\"/><w:szCs w:val=\"21\"/></w:rPr><w:t xml:space=\"preserve\">${xmlEsc("$k: ")}</w:t></w:r>")
                }
                body.append("<w:r><w:rPr><w:rFonts w:ascii=\"Calibri\" w:hAnsi=\"Calibri\"/><w:color w:val=\"1E293B\"/><w:sz w:val=\"21\"/><w:szCs w:val=\"21\"/></w:rPr><w:t xml:space=\"preserve\">${xmlEsc(v)}</w:t></w:r></w:p>")
            }
            for (p in sec.paragraphs) {
                appendParagraph(p, bold = false, halfPtSize = 22, colorHex = "1E293B", spaceBefore = 40, spaceAfter = 110)
            }
            for (b in sec.bullets) {
                appendParagraph("•  $b", bold = false, halfPtSize = 21, colorHex = "1E293B", spaceBefore = 25, spaceAfter = 60, leftIndent = 360)
            }
            sec.table?.let { appendTableXml(it) }
        }

        // Standard 0.75-inch printable page margins for clean MS Word / Google Docs / WPS layout
        body.append("<w:sectPr><w:pgSz w:w=\"11906\" w:h=\"16838\"/><w:pgMar w:top=\"1080\" w:right=\"1080\" w:bottom=\"1080\" w:left=\"1080\" w:header=\"720\" w:footer=\"720\" w:gutter=\"0\"/></w:sectPr>")

        val docXml = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n" +
            "<w:document xmlns:w=\"$nsBase/wordprocessingml/2006/main\"><w:body>$body</w:body></w:document>"

        val contentTypes = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n" +
            "<Types xmlns=\"$nsBase/package/2006/content-types\">\n" +
            "  <Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>\n" +
            "  <Default Extension=\"xml\" ContentType=\"application/xml\"/>\n" +
            "  <Override PartName=\"/word/document.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml\"/>\n" +
            "</Types>"

        val rootRels = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n" +
            "<Relationships xmlns=\"$nsBase/package/2006/relationships\">\n" +
            "  <Relationship Id=\"rId1\" Type=\"$nsBase/officeDocument/2006/relationships/officeDocument\" Target=\"word/document.xml\"/>\n" +
            "</Relationships>"

        ZipOutputStream(FileOutputStream(outFile)).use { zos ->
            fun put(name: String, data: String) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(data.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
            put("[Content_Types].xml", contentTypes)
            put("_rels/.rels", rootRels)
            put("word/document.xml", docXml)
        }
    }

    private fun saveToPublicDownloads(
        ctx: Context,
        file: File,
        displayName: String,
        mimeType: String,
        overwriteExisting: Boolean = false
    ): Boolean {
        return try {
            val app = ctx.applicationContext
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val cr = app.contentResolver
                if (overwriteExisting) {
                    try {
                        cr.query(
                            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                            arrayOf(MediaStore.MediaColumns._ID),
                            "${MediaStore.MediaColumns.DISPLAY_NAME} = ?",
                            arrayOf(displayName),
                            "${MediaStore.MediaColumns.DATE_MODIFIED} DESC"
                        )?.use { cur ->
                            if (cur.moveToFirst()) {
                                val id = cur.getLong(0)
                                val existingUri = android.content.ContentUris.withAppendedId(MediaStore.Downloads.EXTERNAL_CONTENT_URI, id)
                                cr.openOutputStream(existingUri, "wt")?.use { out ->
                                    file.inputStream().use { it.copyTo(out) }
                                }
                                return true
                            }
                        }
                    } catch (e: Exception) {
                        MeeraDebugLog.log("FILE_STUDIO", "In-place MediaStore overwrite fallback: ${e.message}")
                    }
                }
                val cv = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
                    put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                    put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                }
                val uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv) ?: return false
                cr.openOutputStream(uri)?.use { out -> file.inputStream().use { it.copyTo(out) } }
                true
            } else {
                @Suppress("DEPRECATION")
                val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                if (!dir.exists()) dir.mkdirs()
                file.copyTo(File(dir, displayName), overwrite = true)
                true
            }
        } catch (_: Exception) {
            false
        }
    }
}
