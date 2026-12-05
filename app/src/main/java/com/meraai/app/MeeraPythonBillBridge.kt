package com.meraai.app

import android.content.Context
import android.net.Uri
import android.os.Environment
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object MeeraPythonBillBridge {
    private const val ENGINE_ASSET = "meera_bill_engine.py"
    private const val ENGINE_SUBDIR = "meera_engine"

    fun engineDir(): File {
        val dl = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val dir = File(dl, ENGINE_SUBDIR)
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun canRunTermuxPython(ctx: Context): Boolean {
        return MeeraTermuxEngine.isTermuxInstalled(ctx) && MeeraTermuxEngine.hasPermission(ctx)
    }

    fun ensureEngineScript(ctx: Context): File? {
        return try {
            val outFile = File(engineDir(), ENGINE_ASSET)
            ctx.assets.open(ENGINE_ASSET).use { inp ->
                outFile.outputStream().use { out -> inp.copyTo(out) }
            }
            outFile
        } catch (e: Exception) {
            MeeraDebugLog.log("PY_BILL", "Asset deploy error: ${e.message}")
            null
        }
    }

    fun runBatchExcelJob(
        ctx: Context,
        rule: WhatsAppRule,
        mediaFiles: List<ScannedWaMedia>,
        apiKey: String
    ): ToolExecutionResult? {
        if (!canRunTermuxPython(ctx)) return null
        val scriptFile = ensureEngineScript(ctx) ?: return null

        val ts = SimpleDateFormat("ddMMyyyy_HHmmss", Locale.US).format(Date())
        val safeName = rule.name.replace(Regex("[^a-zA-Z0-9_\\- ]"), "").trim().replace(" ", "_").ifBlank { "Meera_Billing" }
        val dlDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val outExcel = File(dlDir, "${safeName}_$ts.xlsx")
        val jobFile = File(engineDir(), "job_$ts.json")
        val resFile = File(engineDir(), "res_$ts.json")

        val bgId = MeeraBackgroundMonitor.startTask(
            "Python Bill Engine (${mediaFiles.size} files)",
            "WhatsApp Connector",
            "Termux Python",
            "${mediaFiles.size} फ़ाइलों से असली बिल निकालकर Excel बन रही है...",
            20
        )

        return try {
            val filesArr = JSONArray()
            mediaFiles.take(50).forEach { filesArr.put(it.path) }

            val jobJson = JSONObject()
                .put("api_key", apiKey)
                .put("rule_name", rule.name)
                .put("custom_prompt", rule.customPrompt)
                .put("files", filesArr)
                .put("output_path", outExcel.absolutePath)
                .put("result_json_path", resFile.absolutePath)
            jobFile.writeText(jobJson.toString())

            val cmd = "python3 '${scriptFile.absolutePath}' '${jobFile.absolutePath}'"
            val waitMs = (180_000L + mediaFiles.size * 25_000L).coerceAtMost(900_000L)
            val termuxRes = MeeraTermuxEngine.execute(
                ctx = ctx,
                rawCommand = cmd,
                background = true,
                waitMs = waitMs,
                autoOpenUi = false
            )

            var waited = 0L
            while (!resFile.exists() && waited < 10_000L) {
                try { Thread.sleep(400L) } catch (_: Exception) { break }
                waited += 400L
            }

            if (resFile.exists()) {
                val resJson = JSONObject(resFile.readText())
                val ok = resJson.optBoolean("ok", false)
                val rows = resJson.optInt("rows_extracted", 0)
                val msg = resJson.optString("message", "Python इंजन पूरा हुआ।")
                if (ok && outExcel.exists() && outExcel.length() > 0L) {
                    try {
                        MeeraFileVault.ingestUri(ctx, Uri.fromFile(outExcel))
                    } catch (e: Exception) {
                        MeeraDebugLog.log("PY_BILL", "Vault ingest note: ${e.message}")
                    }
                    MeeraBackgroundMonitor.completeTask(bgId, true, "100% तैयार — ${outExcel.name} ($rows बिल)")
                    ToolExecutionResult(
                        true,
                        "run_whatsapp_rule",
                        "$msg फ़ाइल Downloads/${outExcel.name} और File Vault में सेव है।",
                        "VERIFIED_SUCCESS: Termux Python Engine extracted $rows real rows from ${mediaFiles.size} files -> ${outExcel.name}"
                    )
                } else {
                    MeeraBackgroundMonitor.completeTask(bgId, false, msg)
                    ToolExecutionResult(true, "run_whatsapp_rule", msg, "EMPTY: $msg")
                }
            } else {
                MeeraDebugLog.log("PY_BILL", "No result json; termux=${termuxRes.rawDataForAi.take(180)}")
                MeeraBackgroundMonitor.completeTask(bgId, false, "Termux Python से रिज़ल्ट नहीं मिला")
                null
            }
        } catch (e: Exception) {
            MeeraDebugLog.log("PY_BILL", "Bridge error: ${e.message}")
            MeeraBackgroundMonitor.completeTask(bgId, false, "Error: ${e.message}")
            null
        } finally {
            try { jobFile.delete() } catch (_: Exception) {}
            try { resFile.delete() } catch (_: Exception) {}
        }
    }
}
