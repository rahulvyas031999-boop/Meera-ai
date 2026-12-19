package com.meraai.app

import android.content.Context
import android.os.Environment
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream

object MeeraPythonDocEngine {
    private val http = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(65, TimeUnit.SECONDS)
        .build()

    private val deepHttp = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(95, TimeUnit.SECONDS)
        .build()

    data class TermuxCaps(
        val checkedAtMs: Long = 0L,
        val dlWritable: Boolean = false,
        val openpyxl: Boolean = false,
        val docx: Boolean = false,
        val reportlab: Boolean = false,
        val pandas: Boolean = false,
        val matplotlib: Boolean = false
    ) {
        fun supports(fmt: String): Boolean = when (fmt.uppercase(Locale.ROOT)) {
            "EXCEL" -> dlWritable && openpyxl
            "WORD" -> dlWritable && docx
            "PDF" -> dlWritable && reportlab
            else -> false
        }

        fun availableList(): List<String> = buildList {
            if (openpyxl) add("openpyxl")
            if (docx) add("python-docx (import docx)")
            if (reportlab) add("reportlab")
            if (pandas) add("pandas")
            if (matplotlib) add("matplotlib")
        }
    }

    @Volatile
    private var cachedCaps: TermuxCaps? = null

    fun invalidateCapabilitiesCache() {
        cachedCaps = null
    }

    private fun hasExistingRichOfficeStructure(item: SharedFileItem): Boolean {
        val f = File(item.localPath)
        if (!f.exists() || f.length() <= 0L) return false
        if (f.length() >= 18_000L) return true
        return try {
            ZipInputStream(f.inputStream().buffered()).use { zis ->
                var e = zis.nextEntry
                while (e != null) {
                    val n = e.name.lowercase(Locale.ROOT)
                    if (n.contains("charts/") || n.contains("drawings/") || n.contains("media/") || n.contains("pivottable")) {
                        return true
                    }
                    zis.closeEntry()
                    e = zis.nextEntry
                }
            }
            false
        } catch (_: Exception) {
            false
        }
    }

    /** Routes complex analytics, charts, conditional formatting, cross-file reconciliation, or non-destructive Office edits to real Python */
    fun shouldUseProEngine(fmt: String, instruction: String, sourceItems: List<SharedFileItem>): Boolean {
        val low = instruction.lowercase(Locale.ROOT)
        val proKeywords = listOf(
            "chart", "graph", "bar chart", "pie chart", "line chart", "चार्ट", "ग्राफ",
            "conditional format", "color scale", "data bar", "highlight", "रंग से हाइलाइट", "हाइलाइट",
            "data validation", "dropdown", "ड्रॉपडाउन", "pivot", "पिवट",
            "reconcil", "compare", "deduplicate", "duplicate", "remove duplicate", "डुप्लिकेट",
            "sort by", "filter", "group by", "summary table",
            "vlookup", "xlookup", "index(", "match(", "sumifs", "countifs",
            "python", "openpyxl", "pandas", "matplotlib", "pro mode", "प्रो मोड",
            "preserve format", "keep format", "keep design", "preserve design",
            "बिना डिज़ाइन", "डिज़ाइन न बिगड़े", "डिज़ाइन बचा", "print area", "landscape"
        )
        if (proKeywords.any { low.contains(it) }) return true
        if (fmt == "EXCEL" && sourceItems.count { it.kind == "EXCEL" } >= 2) return true
        if (fmt in setOf("EXCEL", "WORD") && sourceItems.any { it.kind == fmt && hasExistingRichOfficeStructure(it) }) return true
        return false
    }

    fun probeTermuxCapabilities(ctx: Context, forceRefresh: Boolean = false): TermuxCaps {
        val now = System.currentTimeMillis()
        val existing = cachedCaps
        if (!forceRefresh && existing != null && (now - existing.checkedAtMs) < 10 * 60_000L) {
            return existing
        }
        if (!MeeraTermuxEngine.isTermuxInstalled(ctx) || !MeeraTermuxEngine.hasPermission(ctx)) {
            return TermuxCaps(checkedAtMs = now).also { cachedCaps = it }
        }
        val dlDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val safeDlPath = dlDir.absolutePath.replace("'", "")
        val probeCmd = "python3 -c \"import os,json,importlib.util as u; " +
            "p={m:(u.find_spec(m) is not None) for m in ['openpyxl','docx','reportlab','pandas','matplotlib']}; " +
            "p['dl_ok']=os.access('$safeDlPath', os.W_OK); " +
            "print('MEERA_CAPS:'+json.dumps(p))\""
        val res = MeeraTermuxEngine.execute(ctx, probeCmd, background = true, waitMs = 12_000L, autoOpenUi = false)
        val raw = res.rawDataForAi
        val caps = try {
            val idx = raw.indexOf("MEERA_CAPS:")
            if (idx >= 0) {
                val jsonLine = raw.substring(idx + "MEERA_CAPS:".length).lineSequence().firstOrNull().orEmpty().trim()
                val j = JSONObject(jsonLine)
                TermuxCaps(
                    checkedAtMs = now,
                    dlWritable = j.optBoolean("dl_ok", false),
                    openpyxl = j.optBoolean("openpyxl", false),
                    docx = j.optBoolean("docx", false),
                    reportlab = j.optBoolean("reportlab", false),
                    pandas = j.optBoolean("pandas", false),
                    matplotlib = j.optBoolean("matplotlib", false)
                )
            } else {
                TermuxCaps(checkedAtMs = now)
            }
        } catch (_: Exception) {
            TermuxCaps(checkedAtMs = now)
        }
        cachedCaps = caps
        MeeraDebugLog.log("PRO_DOC", "Termux Caps: dl=${caps.dlWritable}, openpyxl=${caps.openpyxl}, docx=${caps.docx}, reportlab=${caps.reportlab}, pandas=${caps.pandas}")
        return caps
    }

    private fun extractTermuxOutput(raw: String): String {
        return if (raw.contains("FULL_OUTPUT:")) {
            raw.substringAfter("FULL_OUTPUT:").substringBefore("INSTRUCTIONS:").trim()
        } else {
            raw.trim()
        }
    }

    private fun requestPythonPlan(
        apiKey: String,
        fmt: String,
        instruction: String,
        sourceItems: List<SharedFileItem>,
        stagedInputPaths: List<Pair<String, String>>,
        outputPath: String,
        auditJsonPath: String,
        caps: TermuxCaps,
        preferredModel: String,
        taskId: Long,
        previousScript: String = "",
        previousError: String = ""
    ): Triple<String, String, String>? {
        val libs = caps.availableList().joinToString(", ").ifBlank { "standard library" }
        val inputDesc = if (stagedInputPaths.isEmpty()) {
            "None (create from scratch)"
        } else {
            stagedInputPaths.mapIndexed { idx, (origName, stagedPath) ->
                "${idx + 1}. '$origName' -> $stagedPath"
            }.joinToString("\n")
        }

        val repairBlock = if (previousError.isNotBlank()) {
            "\n\nPREVIOUS SCRIPT FAILED — FIX THE EXACT ERROR BELOW AND RETURN COMPLETE CORRECTED PYTHON CODE:\n" +
                "TRACEBACK:\n${previousError.take(1800)}\n\nPREVIOUS CODE:\n${previousScript.take(4500)}"
        } else ""

        val sysRules = buildString {
            append("You are an expert Python Document & Spreadsheet Engineer running inside a local Termux Python 3 sandbox. ")
            append("Available Python libraries: $libs. ")
            append("Target format: $fmt. ")
            append("Return ONLY valid JSON: {\"file_name\":\"clean_human_name\",\"python_code\":\"...\",\"summary_hi\":\"1 short Hindi summary\"}. ")
            append("CRITICAL PYTHON RULES:\n")
            append("1. Write 100% self-contained, complete runnable Python 3 code (ZERO '...' placeholders, ZERO input(), ZERO network calls, ZERO pip install).\n")
            append("2. Staged input files on disk:\n$inputDesc\n")
            append("3. Save the final generated/edited $fmt file to EXACTLY: OUTPUT_PATH = r\"$outputPath\"\n")
            append("4. NON-DESTRUCTIVE EDIT RULE: When editing an existing .xlsx or .docx in INPUT_FILES, load it with openpyxl.load_workbook(path) or docx.Document(path) so all untouched sheets, styles, charts, logos, and formulas stay 100% intact! Change ONLY what the user asked.\n")
            append("5. EXCEL EXCELLENCE (openpyxl): Use real live Excel formulas (=SUM, =AVERAGE, =VLOOKUP, =_xlfn.XLOOKUP, =IF, =SUMIFS, =COUNTIF, etc.), clean borders, dark header fill, auto-fit column widths, freeze panes, charts (BarChart/PieChart/LineChart), ConditionalFormatting/ColorScaleRule, or DataValidation as requested.\n")
            append("6. WORD (python-docx) & PDF (reportlab): Use clean typography, margins, bordered styled tables, bold headings, and proper spacing.\n")
            append("7. SELF-AUDIT MANDATORY: After saving OUTPUT_PATH, re-open OUTPUT_PATH from disk inside the same script, verify file size > 0 and actual structure (sheet names, Row 1 headers, formula count, chart count, or paragraphs/tables), and write JSON to AUDIT_PATH = r\"$auditJsonPath\" with keys {\"ok\": true, \"summary\": \"short factual check\", \"details\": \"Row1/sheets/formulas/charts proof\"}.")
        }

        val imgMaxDim = if (sourceItems.size > 1) 1800 else 2200
        var hasNativeOfficePayload = false
        fun buildBody(allowNativeOffice: Boolean): JSONObject {
            val partsArr = JSONArray()
            var totalBinBytes = 0L
            sourceItems.take(6).forEachIndexed { idx, sItem ->
                if (sourceItems.size > 1) {
                    partsArr.put(JSONObject().put("text", "SOURCE FILE ${idx + 1} OF ${sourceItems.size}: '${sItem.name}' (${sItem.kind})"))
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
                        val coordText = MeeraFileVault.extractFullText(sItem, 14000)
                        if (coordText.isNotBlank()) {
                            partsArr.put(JSONObject().put("text", "COORDINATE/CONTENT PREVIEW OF '${sItem.name}':\n$coordText"))
                        }
                        val remaining = (14L * 1024L * 1024L - totalBinBytes).coerceAtLeast(0L)
                        val nativeOffice = if (allowNativeOffice && remaining > 0L) {
                            MeeraFileVault.readNativeOfficeBytes(sItem, remaining)
                        } else null
                        if (nativeOffice != null) {
                            totalBinBytes += nativeOffice.second.size.toLong()
                            hasNativeOfficePayload = true
                            partsArr.put(JSONObject().put("inlineData", JSONObject().put("mimeType", nativeOffice.first).put("data", b64(nativeOffice.second))))
                        }
                    }
                }
            }
            partsArr.put(JSONObject().put("text", "$sysRules\n\nUSER INSTRUCTION:\n$instruction$repairBlock"))
            return JSONObject()
                .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", partsArr)))
                .put(
                    "generationConfig", JSONObject()
                        .put("responseMimeType", "application/json")
                        .put("temperature", 0.1)
                        .put("maxOutputTokens", 16384)
                )
        }

        val primaryBody = buildBody(allowNativeOffice = true)
        var fallbackBody: JSONObject? = null
        val apiHost = "generativelanguage." + "googleapis.com"
        val defaultQueue = listOf("gemini-helium", "gemini-4-hydrogen", "gemini-3.8-flash", "gemini-3.7-flash")
        val modelQueue = if (preferredModel.isNotBlank() && !preferredModel.equals("AUTO", true)) {
            (listOf(preferredModel) + defaultQueue).distinct()
        } else defaultQueue

        for ((idx, model) in modelQueue.withIndex()) {
            try {
                if (taskId > 0L) {
                    val pct = (22 + idx * 7).coerceAtMost(48)
                    val stepMsg = if (previousError.isNotBlank()) {
                        "Pro Python ($model) ऑटो-रिपेयर कर रहा है..."
                    } else {
                        "Pro Python ($model) स्क्रिप्ट तैयार कर रहा है..."
                    }
                    MeeraBackgroundMonitor.updateProgress(taskId, pct, stepMsg, "Pro Python ($model)")
                }
                val isDeep = model.contains("helium") || model.contains("hydrogen")
                val client = if (isDeep) deepHttp else http
                val payloads = mutableListOf(primaryBody)
                var pIdx = 0
                while (pIdx < payloads.size) {
                    val rawBody = payloads[pIdx++]
                    val activeBody = if (isDeep) {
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
                            MeeraDebugLog.log("PRO_DOC", "Model $model HTTP $codeNum")
                            if (codeNum == 400 && hasNativeOfficePayload && payloads.size == 1) {
                                if (fallbackBody == null) fallbackBody = buildBody(allowNativeOffice = false)
                                fallbackBody?.let { payloads.add(it) }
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
                        val sIdx = rawTxt.indexOf('{')
                        val eIdx = rawTxt.lastIndexOf('}')
                        if (sIdx >= 0 && eIdx > sIdx) {
                            val parsed = JSONObject(rawTxt.substring(sIdx, eIdx + 1))
                            val pyCode = parsed.optString("python_code", "").trim()
                            val fName = parsed.optString("file_name", "").trim()
                            val sumHi = parsed.optString("summary_hi", "").trim()
                            if (pyCode.length >= 25) {
                                return Triple(pyCode, "$fName|||$sumHi", model)
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                MeeraDebugLog.log("PRO_DOC", "Model $model error: ${e.message}")
            }
        }
        return null
    }

    /** Executes a Pro Python document job in Termux; returns null on missing libraries/failure so Native Engine seamlessly takes over */
    fun tryExecuteProJob(
        ctx: Context,
        apiKey: String,
        fmt: String,
        instruction: String,
        fileTitle: String,
        sourceItems: List<SharedFileItem>,
        preferredModel: String,
        taskId: Long
    ): ToolExecutionResult? {
        val caps = probeTermuxCapabilities(ctx)
        if (!caps.supports(fmt)) {
            MeeraDebugLog.log("PRO_DOC", "Skipping Pro Python for $fmt (caps not ready) -> Native Engine fallback")
            return null
        }

        val dlDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val jobRoot = File(dlDir, "meera_engine/doc_jobs/job_${System.currentTimeMillis()}")
        val inputsDir = File(jobRoot, "inputs")
        val ext = when (fmt) {
            "EXCEL" -> "xlsx"
            "PDF" -> "pdf"
            else -> "docx"
        }
        val mimeType = when (fmt) {
            "EXCEL" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
            "PDF" -> "application/pdf"
            else -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        }
        val outputFile = File(jobRoot, "output.$ext")
        val auditFile = File(jobRoot, "audit.json")
        val scriptFile = File(jobRoot, "run_doc_job.py")

        return try {
            inputsDir.mkdirs()
            val stagedInputs = mutableListOf<Pair<String, String>>()
            sourceItems.take(6).forEachIndexed { idx, item ->
                val src = File(item.localPath)
                if (src.exists()) {
                    val safeNm = item.name.replace(Regex("[^a-zA-Z0-9._-]"), "_").takeLast(60)
                    val dst = File(inputsDir, "${idx + 1}_$safeNm")
                    src.copyTo(dst, overwrite = true)
                    stagedInputs.add(item.name to dst.absolutePath)
                }
            }

            var plan = requestPythonPlan(
                apiKey, fmt, instruction, sourceItems, stagedInputs,
                outputFile.absolutePath, auditFile.absolutePath, caps, preferredModel, taskId
            ) ?: return null

            var pyCode = plan.first
            var metaParts = plan.second.split("|||")
            var aiFileName = metaParts.getOrElse(0) { "" }.trim()
            var aiSummaryHi = metaParts.getOrElse(1) { "" }.trim()
            var usedModel = plan.third

            var succeeded = false
            for (attempt in 1..2) {
                if (outputFile.exists()) outputFile.delete()
                if (auditFile.exists()) auditFile.delete()
                scriptFile.writeText(pyCode, Charsets.UTF_8)

                MeeraBackgroundMonitor.updateProgress(
                    taskId,
                    if (attempt == 1) 58 else 72,
                    if (attempt == 1) "Termux Pro Python इंजन फ़ाइल बना/एडिट कर रहा है..." else "Pro Python रिपेयर स्क्रिप्ट दोबारा चल रही है...",
                    "Pro Python ($usedModel)"
                )

                val runRes = MeeraTermuxEngine.execute(
                    ctx = ctx,
                    rawCommand = "python3 -u '${scriptFile.absolutePath}' 2>&1",
                    background = true,
                    waitMs = 65_000L,
                    autoOpenUi = false
                )
                val outTxt = extractTermuxOutput(runRes.rawDataForAi)
                val exitOk = runRes.rawDataForAi.startsWith("VERIFIED_SUCCESS: Termux executed")
                val fileReady = outputFile.exists() && outputFile.length() > 64L

                if (exitOk && fileReady) {
                    succeeded = true
                    break
                }

                MeeraDebugLog.log("PRO_DOC", "Attempt $attempt failed (exitOk=$exitOk, fileReady=$fileReady): ${outTxt.take(260)}")
                if (outTxt.contains("ModuleNotFoundError") || outTxt.contains("Permission denied")) {
                    invalidateCapabilitiesCache()
                    return null
                }
                if (attempt == 1) {
                    val repairErr = outTxt.ifBlank { "Script finished without creating valid output file at ${outputFile.absolutePath}" }
                    plan = requestPythonPlan(
                        apiKey, fmt, instruction, sourceItems, stagedInputs,
                        outputFile.absolutePath, auditFile.absolutePath, caps, preferredModel, taskId,
                        previousScript = pyCode, previousError = repairErr
                    ) ?: return null
                    pyCode = plan.first
                    metaParts = plan.second.split("|||")
                    if (metaParts.getOrElse(0) { "" }.isNotBlank()) aiFileName = metaParts[0].trim()
                    if (metaParts.getOrElse(1) { "" }.isNotBlank()) aiSummaryHi = metaParts[1].trim()
                    usedModel = plan.third
                }
            }

            if (!succeeded || !outputFile.exists() || outputFile.length() <= 64L) {
                return null
            }

            val instLow = instruction.lowercase(Locale.ROOT)
            val sourceItem = sourceItems.firstOrNull()
            val extRegex = Regex("(?i)\\.(xlsx|xls|pdf|docx|doc|csv)$")
            val rawBase = fileTitle.ifBlank { aiFileName.ifBlank { "Meera_Pro_File" } }
                .replace(extRegex, "")
                .replace(Regex("_?\\d{8}_\\d{6}$"), "")
                .replace(Regex("[^a-zA-Z0-9._ -]"), "_")
                .replace(Regex("[\\s_]+"), "_")
                .trim('_', '.')
                .ifBlank { "Meera_Pro_File" }
                .take(44)
            val wantsNewCopy = instLow.contains("new file") || instLow.contains("new copy") ||
                instLow.contains("naya file") || instLow.contains("nayi file") ||
                instLow.contains("alag file") || instLow.contains("save as") ||
                instLow.contains("अलग फ़ाइल") || instLow.contains("नई फ़ाइल") || instLow.contains("नई कॉपी")
            val srcBaseClean = sourceItem?.name?.replace(extRegex, "")?.trim().orEmpty()
            val isInPlaceEdit = sourceItem != null &&
                sourceItem.kind.equals(fmt, true) &&
                !wantsNewCopy &&
                (fileTitle.isBlank() || fileTitle.replace(extRegex, "").equals(srcBaseClean, ignoreCase = true))
            val replaceVaultId: String? = if (isInPlaceEdit) sourceItem?.id else null

            MeeraFileVault.ensureLoaded(ctx)
            val finalName = if (isInPlaceEdit && sourceItem != null) {
                sourceItem.name
            } else {
                MeeraFileStudio.resolveCleanHumanFileName(rawBase, ext, MeeraFileVault.filesFlow.value.map { it.name })
            }

            val beforeProof = if (isInPlaceEdit && sourceItem != null) {
                MeeraFileStudio.verifyWrittenFileFromDisk(File(sourceItem.localPath), fmt)
            } else ""
            val afterProof = MeeraFileStudio.verifyWrittenFileFromDisk(outputFile, fmt)
            val pyAuditNote = if (auditFile.exists()) {
                try {
                    val aj = JSONObject(auditFile.readText(Charsets.UTF_8))
                    val s = aj.optString("summary", "").trim()
                    val d = aj.optString("details", "").trim()
                    listOf(s, d).filter { it.isNotBlank() }.joinToString(" | ").take(240)
                } catch (_: Exception) { "" }
            } else ""

            val diffProof = buildString {
                append("Engine=PRO_PYTHON | File=").append(finalName)
                append(" | Mode=").append(if (isInPlaceEdit) "IN_PLACE_EDIT" else "NEW_FILE")
                append(" | Model=").append(usedModel)
                if (beforeProof.isNotBlank()) {
                    append(" | BEFORE=[").append(beforeProof).append("]")
                    append(" | AFTER=[").append(afterProof).append("]")
                    append(" | CHANGED=").append(if (beforeProof == afterProof && pyAuditNote.isBlank()) "NO_VISIBLE_STRUCTURAL_CHANGE" else "YES")
                } else {
                    append(" | SAVED_DISK_VERIFY=[").append(afterProof).append("]")
                }
                if (pyAuditNote.isNotBlank()) append(" | PY_AUDIT=[").append(pyAuditNote).append("]")
            }

            MeeraDebugLog.log("PRO_DOC", "SUCCESS $fmt $finalName [$usedModel] -> $afterProof")
            MeeraBackgroundMonitor.updateProgress(taskId, 88, "Downloads और Shared Vault में सेव हो रही है...", "Pro Python ($usedModel)")
            val savedToDownloads = MeeraFileStudio.saveToPublicDownloads(ctx, outputFile, finalName, mimeType, overwriteExisting = isInPlaceEdit)
            val summaryNote = aiSummaryHi.ifBlank { "Pro Python $fmt फ़ाइल '$finalName'" }
            val registered = MeeraFileVault.registerLocalFile(
                ctx = ctx,
                sourceFile = outputFile,
                displayName = finalName,
                mimeType = mimeType,
                kind = fmt,
                preview = "$summaryNote | Pro Python | $afterProof",
                replaceItemId = replaceVaultId
            )

            val dlNote = if (savedToDownloads) "Downloads/$finalName" else finalName
            val actionVerb = if (isInPlaceEdit) "अपडेट करके" else "बनाकर"
            val cleanBody = buildString {
                append("आपकी फ़ाइल ").append(finalName).append(" Pro Python इंजन से तैयार होकर ").append(dlNote).append(" में सेव हो गई है।\n\n")
                append(summaryNote).append("।")
                if (afterProof.isNotBlank()) append("\nवेरिफ़ाइड: ").append(afterProof)
                if (pyAuditNote.isNotBlank()) append("\nऑडिट: ").append(pyAuditNote)
                append("\n\nअगर आप चाहें तो इसे सीधे WhatsApp पर भेज दूँ या इसमें कोई और बदलाव कर दूँ।")
            }
            val cardMsg = "[[MEERA_FILE_CARD|$finalName|$fmt|Pro Python · $usedModel]]\n$cleanBody"
            MeeraAgentFactory.onDeliverToChat?.invoke("File Studio Pro ($fmt)", cardMsg)
            MeeraBackgroundMonitor.completeTask(taskId, true, "100% तैयार (Pro Python) — $dlNote", cleanBody)
            ToolExecutionResult(
                true,
                "create_or_edit_file",
                "हो गया! मैंने Pro Python इंजन से $summaryNote $actionVerb $dlNote में सेव कर दिया है। चाहें तो अभी WhatsApp पर भेज दूँ?",
                "VERIFIED_SUCCESS: Saved $fmt file '$dlNote' via Pro Python (vault_id=${registered?.id ?: "none"})\n[PROOF] $diffProof"
            )
        } catch (e: Exception) {
            MeeraDebugLog.log("PRO_DOC", "Pro engine exception (falling back to Native): ${e.message}")
            null
        } finally {
            try { jobRoot.deleteRecursively() } catch (_: Exception) {}
        }
    }
}
