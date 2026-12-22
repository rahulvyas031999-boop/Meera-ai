package com.meraai.app

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.sqrt

data class MemoryRecord(
    val id: Long,
    val content: String,
    val category: String,
    val embedding: FloatArray?,
    val importance: Int,
    val updatedAt: Long
)

data class ActiveProposal(
    val goal: String,
    val pitchedFeatures: String,
    val openQuestion: String,
    val attachedFileId: String = "",
    val updatedAt: Long = System.currentTimeMillis()
)

object MeeraProposalState {
    private const val PREF_NAME = "meera_proposal_state_v1"
    private const val TTL_MS = 30L * 60L * 1000L
    @Volatile private var cached: ActiveProposal? = null

    fun setProposal(
        ctx: Context,
        goal: String,
        pitchedFeatures: String,
        openQuestion: String,
        attachedFileId: String = ""
    ) {
        val g = goal.trim()
        if (g.isBlank()) return
        val item = ActiveProposal(
            goal = g.take(240),
            pitchedFeatures = pitchedFeatures.trim().take(420),
            openQuestion = openQuestion.trim().take(240),
            attachedFileId = attachedFileId.trim().take(80),
            updatedAt = System.currentTimeMillis()
        )
        cached = item
        try {
            ctx.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).edit()
                .putString("goal", item.goal)
                .putString("pitched", item.pitchedFeatures)
                .putString("question", item.openQuestion)
                .putString("file_id", item.attachedFileId)
                .putLong("updated_at", item.updatedAt)
                .apply()
            MeeraDebugLog.log("PROPOSAL", "Saved proposal: ${item.goal.take(80)}")
        } catch (_: Exception) {}
    }

    fun clearProposal(ctx: Context) {
        cached = null
        try {
            ctx.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).edit().clear().apply()
            MeeraDebugLog.log("PROPOSAL", "Cleared active proposal")
        } catch (_: Exception) {}
    }

    fun getActive(ctx: Context): ActiveProposal? {
        val now = System.currentTimeMillis()
        val cur = cached ?: run {
            try {
                val sp = ctx.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                val g = sp.getString("goal", "").orEmpty()
                val ts = sp.getLong("updated_at", 0L)
                if (g.isNotBlank() && ts > 0L) {
                    ActiveProposal(
                        goal = g,
                        pitchedFeatures = sp.getString("pitched", "").orEmpty(),
                        openQuestion = sp.getString("question", "").orEmpty(),
                        attachedFileId = sp.getString("file_id", "").orEmpty(),
                        updatedAt = ts
                    ).also { cached = it }
                } else null
            } catch (_: Exception) {
                null
            }
        }
        if (cur != null && (now - cur.updatedAt) > TTL_MS) {
            clearProposal(ctx)
            return null
        }
        return cur
    }

    fun buildPromptBlock(ctx: Context): String {
        val p = getActive(ctx) ?: return ""
        val sb = StringBuilder()
        sb.append("\n\n=== ACTIVE PENDING PROPOSAL (AWAITING RAHUL'S CONFIRMATION) ===\n")
        sb.append("Goal: ").append(p.goal).append("\n")
        if (p.pitchedFeatures.isNotBlank()) sb.append("Pitched Plan: ").append(p.pitchedFeatures).append("\n")
        if (p.openQuestion.isNotBlank()) sb.append("Open Question Asked: ").append(p.openQuestion).append("\n")
        if (p.attachedFileId.isNotBlank()) sb.append("Attached File Ref: ").append(p.attachedFileId).append("\n")
        sb.append("Rule: If Rahul confirms ('haan', 'kar do', 'bana do', 'theek hai') or answers the open question, IMMEDIATELY execute this exact agreed plan with the right tool and then call `clear_pending_proposal`. If he changes or cancels it, update or clear the proposal.")
        return sb.toString()
    }
}

data class LearningTrack(
    val topic: String,
    val completed: String,
    val nextStep: String,
    val level: String = "Beginner",
    val notes: String = "",
    val updatedAt: String = ""
)

object MeeraLearningProgress {
    private const val PREF_NAME = "meera_learning_progress_v1"
    private const val KEY_JSON = "tracks_json"

    fun getAll(ctx: Context): List<LearningTrack> {
        val out = mutableListOf<LearningTrack>()
        try {
            val raw = ctx.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).getString(KEY_JSON, "[]").orEmpty()
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val t = o.optString("topic", "").trim()
                if (t.isNotBlank()) {
                    out.add(
                        LearningTrack(
                            topic = t,
                            completed = o.optString("completed", "").trim(),
                            nextStep = o.optString("next_step", "").trim(),
                            level = o.optString("level", "Beginner").trim().ifBlank { "Beginner" },
                            notes = o.optString("notes", "").trim(),
                            updatedAt = o.optString("updated_at", "").trim()
                        )
                    )
                }
            }
        } catch (_: Exception) {}
        return out
    }

    fun saveProgress(
        ctx: Context,
        topic: String,
        completed: String,
        nextStep: String,
        level: String = "Beginner",
        notes: String = ""
    ): LearningTrack? {
        val cleanTopic = topic.trim().take(60)
        if (cleanTopic.isBlank()) return null
        val list = getAll(ctx).toMutableList()
        val nowLabel = SimpleDateFormat("dd MMM", Locale.getDefault()).format(Date())
        val existingIdx = list.indexOfFirst { it.topic.equals(cleanTopic, ignoreCase = true) }
        val prev = if (existingIdx >= 0) list[existingIdx] else null
        val mergedDone = completed.trim().ifBlank { prev?.completed.orEmpty() }.take(320)
        val mergedNext = nextStep.trim().ifBlank { prev?.nextStep.orEmpty() }.take(180)
        val mergedLevel = level.trim().ifBlank { prev?.level ?: "Beginner" }.take(30)
        val mergedNotes = notes.trim().ifBlank { prev?.notes.orEmpty() }.take(240)
        val updated = LearningTrack(cleanTopic, mergedDone, mergedNext, mergedLevel, mergedNotes, nowLabel)
        if (existingIdx >= 0) list.removeAt(existingIdx)
        list.add(0, updated)
        val capped = list.take(12)
        try {
            val arr = JSONArray()
            capped.forEach { tr ->
                arr.put(
                    JSONObject()
                        .put("topic", tr.topic)
                        .put("completed", tr.completed)
                        .put("next_step", tr.nextStep)
                        .put("level", tr.level)
                        .put("notes", tr.notes)
                        .put("updated_at", tr.updatedAt)
                )
            }
            ctx.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                .edit().putString(KEY_JSON, arr.toString()).apply()
            MeeraDebugLog.log("LEARN", "Saved progress: ${updated.topic} | Done=${updated.completed.take(60)} | Next=${updated.nextStep.take(50)}")
        } catch (_: Exception) {}
        return updated
    }

    fun buildPromptBlock(ctx: Context): String {
        val tracks = getAll(ctx)
        if (tracks.isEmpty()) return ""
        return buildString {
            append("\n[PERMANENT LEARNING PROGRESS TRACKER]:\n")
            tracks.take(6).forEach { tr ->
                append("• ").append(tr.topic).append(" (").append(tr.level)
                if (tr.updatedAt.isNotBlank()) append(" · ").append(tr.updatedAt)
                append(")")
                if (tr.completed.isNotBlank()) append(" | Completed: ").append(tr.completed)
                if (tr.nextStep.isNotBlank()) append(" | Next: ").append(tr.nextStep)
                if (tr.notes.isNotBlank()) append(" | Note: ").append(tr.notes)
                append("\n")
            }
            append("Rule: Whenever Rahul says 'aage sikhao', 'coding continue karo', or asks about a tracked topic, warmly remind him what was completed and resume directly from 'Next'. After finishing any subtopic, call `save_learning_progress` to update his progress.")
        }
    }
}


private class MeeraMemoryDbHelper(ctx: Context) : SQLiteOpenHelper(ctx, "meera_memory_v1.db", null, 2) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS chat_messages (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                "role TEXT NOT NULL, " +
                "text TEXT NOT NULL, " +
                "time_label TEXT NOT NULL, " +
                "created_at INTEGER NOT NULL)"
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_chat_created_at ON chat_messages(created_at)")

        db.execSQL(
            "CREATE TABLE IF NOT EXISTS long_term_memories (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                "content TEXT NOT NULL UNIQUE, " +
                "category TEXT NOT NULL DEFAULT 'fact', " +
                "embedding_json TEXT NOT NULL DEFAULT '', " +
                "importance INTEGER NOT NULL DEFAULT 2, " +
                "created_at INTEGER NOT NULL, " +
                "updated_at INTEGER NOT NULL)"
        )

        db.execSQL(
            "CREATE TABLE IF NOT EXISTS daily_summaries (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                "day_key TEXT NOT NULL UNIQUE, " +
                "summary TEXT NOT NULL, " +
                "updated_at INTEGER NOT NULL)"
        )

        // Phase 2: Context & Contact Knowledge Graph tables
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS graph_nodes (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                "type TEXT NOT NULL, " +
                "name TEXT NOT NULL, " +
                "norm_name TEXT NOT NULL, " +
                "meta_json TEXT NOT NULL DEFAULT '{}', " +
                "updated_at INTEGER NOT NULL, " +
                "UNIQUE(type, norm_name))"
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_graph_nodes_norm ON graph_nodes(norm_name)")

        db.execSQL(
            "CREATE TABLE IF NOT EXISTS graph_edges (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                "from_id INTEGER NOT NULL, " +
                "relation TEXT NOT NULL, " +
                "to_id INTEGER NOT NULL, " +
                "weight INTEGER NOT NULL DEFAULT 1, " +
                "updated_at INTEGER NOT NULL, " +
                "UNIQUE(from_id, relation, to_id))"
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_graph_edges_from ON graph_edges(from_id)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_graph_edges_to ON graph_edges(to_id)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        onCreate(db)
    }
}

object MeeraMemoryManager {
    @Volatile private var dbHelper: MeeraMemoryDbHelper? = null
    @Volatile private var migrated = false
    @Volatile private var graphSeeded = false

    private val http = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    private fun db(ctx: Context): SQLiteDatabase {
        val helper = dbHelper ?: synchronized(this) {
            dbHelper ?: MeeraMemoryDbHelper(ctx.applicationContext).also { dbHelper = it }
        }
        return helper.writableDatabase
    }

    // ==================== 1. PERSISTENT CHAT HISTORY (7 / 15 / 30 DAYS) ====================

    fun saveChatMessage(ctx: Context, role: String, text: String, timeLabel: String) {
        val clean = text.trim()
        if (clean.isBlank()) return
        try {
            val cv = ContentValues().apply {
                put("role", role)
                put("text", clean)
                put("time_label", timeLabel)
                put("created_at", System.currentTimeMillis())
            }
            db(ctx).insert("chat_messages", null, cv)
        } catch (e: Exception) {
            MeeraDebugLog.log("MEMORY_DB", "saveChatMessage error: ${e.message}")
        }
    }

    fun pruneOldChats(ctx: Context, retentionDays: Int = Prefs(ctx).chatRetentionDays): Int {
        val days = retentionDays.coerceIn(7, 30)
        val cutoffMs = System.currentTimeMillis() - (days.toLong() * 24L * 60L * 60L * 1000L)
        return try {
            db(ctx).delete("chat_messages", "created_at < ?", arrayOf(cutoffMs.toString()))
        } catch (_: Exception) {
            0
        }
    }

    fun loadRecentChats(ctx: Context, limit: Int = 200): List<ChatMessage> {
        pruneOldChats(ctx)
        val out = ArrayList<ChatMessage>()
        try {
            val c = db(ctx).rawQuery(
                "SELECT role, text, time_label FROM chat_messages ORDER BY created_at DESC LIMIT ?",
                arrayOf(limit.toString())
            )
            c.use {
                while (it.moveToNext()) {
                    out.add(ChatMessage(it.getString(0), it.getString(1), it.getString(2)))
                }
            }
        } catch (e: Exception) {
            MeeraDebugLog.log("MEMORY_DB", "loadRecentChats error: ${e.message}")
        }
        return out.reversed()
    }

    fun clearAllChats(ctx: Context) {
        try {
            db(ctx).delete("chat_messages", null, null)
        } catch (_: Exception) {}
    }

    // ==================== 2. LONG-TERM HYBRID MEMORY (VECTOR + KEYWORD) ====================

    fun migrateLegacyIfNeeded(ctx: Context, legacyFacts: List<String>) {
        if (migrated || legacyFacts.isEmpty()) return
        migrated = true
        val now = System.currentTimeMillis()
        try {
            val database = db(ctx)
            for (fact in legacyFacts) {
                val clean = fact.trim()
                if (clean.length < 4) continue
                val cat = if (clean.startsWith("सीखा हुआ स्किल")) "skill" else "fact"
                val cv = ContentValues().apply {
                    put("content", clean)
                    put("category", cat)
                    put("embedding_json", "")
                    put("importance", if (cat == "skill") 3 else 2)
                    put("created_at", now)
                    put("updated_at", now)
                }
                database.insertWithOnConflict("long_term_memories", null, cv, SQLiteDatabase.CONFLICT_IGNORE)
            }
        } catch (_: Exception) {}
    }

    fun upsertMemory(
        ctx: Context,
        content: String,
        category: String = "fact",
        importance: Int = 2,
        fetchEmbeddingAsync: Boolean = true
    ) {
        val clean = content.trim()
        if (clean.length < 4) return
        val now = System.currentTimeMillis()
        try {
            val database = db(ctx)
            val existing = getAllMemoryRecords(ctx).firstOrNull { it.content.equals(clean, ignoreCase = true) }
            if (existing != null) {
                val cv = ContentValues().apply {
                    put("updated_at", now)
                    put("importance", maxOf(existing.importance, importance))
                }
                database.update("long_term_memories", cv, "id = ?", arrayOf(existing.id.toString()))
                return
            }
            val cv = ContentValues().apply {
                put("content", clean)
                put("category", category)
                put("embedding_json", "")
                put("importance", importance.coerceIn(1, 5))
                put("created_at", now)
                put("updated_at", now)
            }
            val rowId = database.insertWithOnConflict("long_term_memories", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            if (fetchEmbeddingAsync && rowId > 0) {
                val apiKey = Prefs(ctx).getTaskApiKey()
                if (apiKey.isNotBlank()) {
                    Thread {
                        val vec = fetchGeminiEmbedding(apiKey, clean)
                        if (vec != null) {
                            saveEmbeddingForRow(ctx, rowId, vec)
                        }
                    }.start()
                }
            }
        } catch (e: Exception) {
            MeeraDebugLog.log("MEMORY_DB", "upsertMemory error: ${e.message}")
        }
    }

    fun deleteMemory(ctx: Context, content: String) {
        try {
            db(ctx).delete("long_term_memories", "LOWER(content) = LOWER(?)", arrayOf(content.trim()))
        } catch (_: Exception) {}
    }

    fun updateMemory(ctx: Context, oldContent: String, newContent: String) {
        val clean = newContent.trim()
        if (clean.length < 4) return
        try {
            val cv = ContentValues().apply {
                put("content", clean)
                put("embedding_json", "")
                put("updated_at", System.currentTimeMillis())
            }
            val updated = db(ctx).update("long_term_memories", cv, "LOWER(content) = LOWER(?)", arrayOf(oldContent.trim()))
            if (updated == 0) upsertMemory(ctx, clean)
        } catch (_: Exception) {}
    }

    fun clearAllMemories(ctx: Context) {
        try {
            db(ctx).delete("long_term_memories", null, null)
            db(ctx).delete("daily_summaries", null, null)
        } catch (_: Exception) {}
    }

    @Volatile private var legacyFileMemoriesPurged = false

    fun purgeFileMemories(ctx: Context) {
        if (legacyFileMemoriesPurged) return
        legacyFileMemoriesPurged = true
        try {
            db(ctx).delete(
                "long_term_memories",
                "category = ? OR content LIKE ?",
                arrayOf("file", "शेयर/सेव फ़ाइल%")
            )
            val sp = ctx.applicationContext.getSharedPreferences("mera_ai", Context.MODE_PRIVATE)
            val raw = sp.getString("memories_json", null)
            if (!raw.isNullOrBlank()) {
                val arr = org.json.JSONArray(raw)
                val clean = org.json.JSONArray()
                for (i in 0 until arr.length()) {
                    val s = arr.optString(i, "")
                    if (s.isNotBlank() && !s.startsWith("शेयर/सेव फ़ाइल")) clean.put(s)
                }
                sp.edit().putString("memories_json", clean.toString()).apply()
            }
        } catch (_: Exception) {}
    }

    fun getAllMemoryStrings(ctx: Context): List<String> =
        getAllMemoryRecords(ctx).map { it.content }

    private fun getAllMemoryRecords(ctx: Context): List<MemoryRecord> {
        purgeFileMemories(ctx)
        val out = ArrayList<MemoryRecord>()
        try {
            val c = db(ctx).rawQuery(
                "SELECT id, content, category, embedding_json, importance, updated_at FROM long_term_memories ORDER BY updated_at ASC",
                null
            )
            c.use {
                while (it.moveToNext()) {
                    val embRaw = it.getString(3).orEmpty()
                    out.add(
                        MemoryRecord(
                            id = it.getLong(0),
                            content = it.getString(1),
                            category = it.getString(2),
                            embedding = parseEmbeddingJson(embRaw),
                            importance = it.getInt(4),
                            updatedAt = it.getLong(5)
                        )
                    )
                }
            }
        } catch (_: Exception) {}
        return out
    }

    fun hybridSearch(ctx: Context, query: String, topK: Int = 8): List<String> {
        val all = getAllMemoryRecords(ctx)
        if (all.size <= topK) return all.map { it.content }

        val qTokens = tokenize(query)
        val apiKey = Prefs(ctx).getTaskApiKey()
        val hasAnyEmbeddings = all.any { it.embedding != null }
        val queryVec = if (hasAnyEmbeddings && apiKey.isNotBlank() && query.trim().length >= 3) {
            fetchGeminiEmbedding(apiKey, query)
        } else null

        val scored = all.map { rec ->
            val recTokens = tokenize(rec.content)
            val kwScore = if (qTokens.isEmpty() || recTokens.isEmpty()) 0f else {
                val overlap = qTokens.count { qt -> recTokens.any { rt -> rt == qt || (qt.length >= 4 && rt.contains(qt)) } }
                overlap.toFloat() / qTokens.size.toFloat()
            }
            val vecScore = if (queryVec != null && rec.embedding != null) {
                cosineSimilarity(queryVec, rec.embedding).coerceAtLeast(0f)
            } else 0f
            val impBoost = (rec.importance.coerceIn(1, 5) * 0.04f)
            val finalScore = if (queryVec != null && rec.embedding != null) {
                (vecScore * 0.58f) + (kwScore * 0.38f) + impBoost
            } else {
                (kwScore * 0.85f) + impBoost
            }
            rec.content to finalScore
        }

        return scored.sortedByDescending { it.second }.take(topK).map { it.first }
    }

    // ==================== 3. DAILY EPISODIC SUMMARIES ====================

    fun saveDailySummary(ctx: Context, summary: String, dayKey: String = todayKey()) {
        val clean = summary.trim()
        if (clean.length < 8) return
        try {
            val cv = ContentValues().apply {
                put("day_key", dayKey)
                put("summary", clean)
                put("updated_at", System.currentTimeMillis())
            }
            db(ctx).insertWithOnConflict("daily_summaries", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        } catch (_: Exception) {}
    }

    fun getRecentSummaries(ctx: Context, limit: Int = 3): List<String> {
        val out = ArrayList<String>()
        try {
            val c = db(ctx).rawQuery(
                "SELECT day_key, summary FROM daily_summaries ORDER BY day_key DESC LIMIT ?",
                arrayOf(limit.toString())
            )
            c.use {
                while (it.moveToNext()) {
                    out.add("[${it.getString(0)}]: ${it.getString(1)}")
                }
            }
        } catch (_: Exception) {}
        return out
    }

    // ==================== 4. PHASE 2: CONTEXT & CONTACT KNOWLEDGE GRAPH ====================

    fun seedDefaultGraphIfNeeded(ctx: Context) {
        if (graphSeeded) return
        graphSeeded = true
        try {
            val c = db(ctx).rawQuery("SELECT COUNT(*) FROM graph_nodes", null)
            val count = c.use { if (it.moveToFirst()) it.getInt(0) else 0 }
            if (count == 0) {
                recordGraphRelation(ctx, "PERSON", "Rahul", "PREFERS_STYLE", "PREF", "Clean industrial Excel/PDF with 0.00 alignment & Total/Average")
                recordGraphRelation(ctx, "PERSON", "Rahul", "COMPANION_MODE", "PREF", "Pitch plan & clarify before heavy/ambiguous tasks")
            }
        } catch (_: Exception) {}
    }

    fun upsertGraphNode(ctx: Context, type: String, name: String, metaJson: String = "{}"): Long {
        val cleanType = type.trim().uppercase(Locale.ROOT).ifBlank { "ENTITY" }.take(24)
        val cleanName = name.trim().take(120)
        if (cleanName.length < 2) return -1L
        val norm = cleanName.lowercase(Locale.ROOT)
        val now = System.currentTimeMillis()
        return try {
            val database = db(ctx)
            val cur = database.rawQuery(
                "SELECT id FROM graph_nodes WHERE type = ? AND norm_name = ? LIMIT 1",
                arrayOf(cleanType, norm)
            )
            val existingId = cur.use { if (it.moveToFirst()) it.getLong(0) else -1L }
            if (existingId > 0L) {
                val cv = ContentValues().apply {
                    put("name", cleanName)
                    if (metaJson.isNotBlank() && metaJson != "{}") put("meta_json", metaJson.take(400))
                    put("updated_at", now)
                }
                database.update("graph_nodes", cv, "id = ?", arrayOf(existingId.toString()))
                existingId
            } else {
                val cv = ContentValues().apply {
                    put("type", cleanType)
                    put("name", cleanName)
                    put("norm_name", norm)
                    put("meta_json", metaJson.ifBlank { "{}" }.take(400))
                    put("updated_at", now)
                }
                database.insertWithOnConflict("graph_nodes", null, cv, SQLiteDatabase.CONFLICT_IGNORE)
            }
        } catch (e: Exception) {
            MeeraDebugLog.log("GRAPH_DB", "upsertGraphNode error: ${e.message}")
            -1L
        }
    }

    fun recordGraphRelation(
        ctx: Context,
        fromType: String,
        fromName: String,
        relation: String,
        toType: String,
        toName: String,
        fromMeta: String = "{}",
        toMeta: String = "{}"
    ): Boolean {
        val rel = relation.trim().uppercase(Locale.ROOT).replace(Regex("[^A-Z0-9_]+"), "_").trim('_').take(40)
        if (rel.isBlank()) return false
        val fromId = upsertGraphNode(ctx, fromType, fromName, fromMeta)
        val toId = upsertGraphNode(ctx, toType, toName, toMeta)
        if (fromId <= 0L || toId <= 0L) return false
        val now = System.currentTimeMillis()
        return try {
            val database = db(ctx)
            val cur = database.rawQuery(
                "SELECT id, weight FROM graph_edges WHERE from_id = ? AND relation = ? AND to_id = ? LIMIT 1",
                arrayOf(fromId.toString(), rel, toId.toString())
            )
            var edgeId = -1L
            var weight = 0
            cur.use {
                if (it.moveToFirst()) {
                    edgeId = it.getLong(0)
                    weight = it.getInt(1)
                }
            }
            if (edgeId > 0L) {
                val cv = ContentValues().apply {
                    put("weight", (weight + 1).coerceAtMost(99))
                    put("updated_at", now)
                }
                database.update("graph_edges", cv, "id = ?", arrayOf(edgeId.toString()))
            } else {
                val cv = ContentValues().apply {
                    put("from_id", fromId)
                    put("relation", rel)
                    put("to_id", toId)
                    put("weight", 1)
                    put("updated_at", now)
                }
                database.insertWithOnConflict("graph_edges", null, cv, SQLiteDatabase.CONFLICT_IGNORE)
            }
            true
        } catch (e: Exception) {
            MeeraDebugLog.log("GRAPH_DB", "recordGraphRelation error: ${e.message}")
            false
        }
    }

    fun queryGraphContext(ctx: Context, queryHint: String = "", limit: Int = 10): List<String> {
        seedDefaultGraphIfNeeded(ctx)
        val out = ArrayList<Pair<String, Int>>()
        val qTokens = tokenize(queryHint)
        try {
            val sql = "SELECT n1.type, n1.name, e.relation, n2.type, n2.name, e.weight, e.updated_at " +
                "FROM graph_edges e " +
                "JOIN graph_nodes n1 ON e.from_id = n1.id " +
                "JOIN graph_nodes n2 ON e.to_id = n2.id " +
                "ORDER BY e.weight DESC, e.updated_at DESC LIMIT 80"
            val c = db(ctx).rawQuery(sql, null)
            c.use {
                while (it.moveToNext()) {
                    val t1 = it.getString(0)
                    val n1 = it.getString(1)
                    val rel = it.getString(2)
                    val t2 = it.getString(3)
                    val n2 = it.getString(4)
                    val weight = it.getInt(5)
                    val line = "[$t1] $n1 --($rel)--> [$t2] $n2"
                    var score = weight * 2
                    if (qTokens.isNotEmpty()) {
                        val rowTokens = tokenize("$n1 $rel $n2")
                        val matches = qTokens.count { qt -> rowTokens.any { rt -> rt == qt || (qt.length >= 4 && rt.contains(qt)) } }
                        score += matches * 25
                    }
                    out.add(line to score)
                }
            }
        } catch (e: Exception) {
            MeeraDebugLog.log("GRAPH_DB", "queryGraphContext error: ${e.message}")
        }
        return out.sortedByDescending { it.second }.take(limit).map { it.first }
    }

    fun autoLearnGraphFromText(ctx: Context, text: String) {
        val clean = text.trim()
        if (clean.length < 6) return
        val low = clean.lowercase(Locale.ROOT)
        try {
            val phoneMatch = Regex("(?:\\+91[\\s-]?)?([6-9]\\d{9})").find(clean)
            if (phoneMatch != null) {
                val digits = phoneMatch.groupValues[1]
                val isSelf = low.contains("mera") || low.contains("my number") || low.contains("मेरा") || low.contains("खुद")
                if (isSelf) {
                    recordGraphRelation(ctx, "PERSON", "Rahul", "SELF_NUMBER", "CONTACT", "+91 $digits")
                } else {
                    recordGraphRelation(ctx, "PERSON", "Rahul", "KNOWN_NUMBER", "CONTACT", "+91 $digits")
                }
            }
            if (low.contains("weight") || low.contains("वजन") || low.contains("cotton") || low.contains("register")) {
                recordGraphRelation(ctx, "PERSON", "Rahul", "WORKS_ON", "WORK", "Weight & Cotton Register")
                if (low.contains("0.00") || low.contains("decimal") || low.contains("total") || low.contains("average") || low.contains("align")) {
                    recordGraphRelation(ctx, "WORK", "Weight & Cotton Register", "FORMAT_PREF", "PREF", "Aligned table, 0.00 decimals, Total & Average")
                }
            }
            val grpMatch = Regex("(?i)([A-Za-z0-9\\u0900-\\u097F _-]{2,28})\\s+(?:group|ग्रुप)").find(clean)
            if (grpMatch != null) {
                val grpName = grpMatch.groupValues[1].trim()
                if (grpName.length >= 2 && !grpName.lowercase(Locale.ROOT).startsWith("whatsapp")) {
                    recordGraphRelation(ctx, "PERSON", "Rahul", "MEMBER_OF", "GROUP", grpName)
                }
            }
        } catch (_: Exception) {}
    }

    fun buildCompanionAndGraphPromptBlock(ctx: Context, queryHint: String = ""): String {
        val graphLines = queryGraphContext(ctx, queryHint, limit = 10)
        val sb = StringBuilder()
        sb.append("\n\n=== CONTEXT & CONTACT KNOWLEDGE GRAPH (SQLite) ===\n")
        if (graphLines.isEmpty()) {
            sb.append("(Graph empty yet — use `save_context_graph_relation` when Rahul mentions important contacts, groups, work projects, or formatting preferences.)\n")
        } else {
            graphLines.forEach { sb.append("• ").append(it).append("\n") }
        }
        sb.append("\n=== COMPANION CO-PILOT LOOP (MAYA-STYLE UNDERSTAND -> PITCH -> CLARIFY -> EXECUTE) ===\n")
        sb.append("1. PATH A — FAST ATOMIC ACTIONS (ZERO FRICTION): For simple, unambiguous commands (e.g., open app, play YouTube song, set call reminder, rename file, check battery/time, read screen), execute IMMEDIATELY without asking extra questions.\n")
        sb.append("2. PATH B — CO-PILOT LOOP (FOR DATA, FILES, REPORTS, CODING, CREATIVE OR AMBIGUOUS TASKS):\n")
        sb.append("   a) INSPECT & UNDERSTAND FIRST: Look at the Context Graph and any shared file preview so you genuinely understand WHAT the data is and WHY Rahul gave it.\n")
        sb.append("   b) PROACTIVE PITCH (MAYA-STYLE): Before blindly firing heavy creation tools when details are open-ended or missing, pitch your upgrade idea in 2–3 crisp, enthusiastic sentences (e.g., 'Main sirf simple sheet nahi banaungi — isme clean header, 0.00 alignment, auto Total/Average aur summary bhi add karungi').\n")
        sb.append("   c) SMART CLARIFY: Ask at most 1–2 short, focused questions for genuinely missing details (like party name, date header, PDF+Excel both, or design choice), and call `save_pending_proposal` so you remember the exact plan.\n")
        sb.append("   d) CONFIRM -> EXECUTE -> CLEAR: If Rahul already gave complete explicit instructions OR says 'haan bana do / direct bana do', execute immediately without stalling, and call `clear_pending_proposal` once done.\n")
        sb.append("3. NEVER give raw Markdown table excuses like 'copy-paste into Excel' when Rahul asks for a file — always use `create_or_edit_file` once confirmed.")
        sb.append(MeeraProposalState.buildPromptBlock(ctx))
        return sb.toString()
    }

    private fun todayKey(): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

    private fun saveEmbeddingForRow(ctx: Context, rowId: Long, vec: FloatArray) {
        try {
            val arr = JSONArray()
            for (v in vec) arr.put(v.toDouble())
            val cv = ContentValues().apply { put("embedding_json", arr.toString()) }
            db(ctx).update("long_term_memories", cv, "id = ?", arrayOf(rowId.toString()))
        } catch (_: Exception) {}
    }

    private fun fetchGeminiEmbedding(apiKey: String, text: String): FloatArray? {
        val models = listOf("text-embedding-004", "gemini-embedding-001")
        for (m in models) {
            try {
                val body = JSONObject().put(
                    "content", JSONObject().put(
                        "parts", JSONArray().put(JSONObject().put("text", text.take(800)))
                    )
                )
                val req = Request.Builder()
                    .url("https://generativelanguage.googleapis.com/v1beta/models/$m:embedContent")
                    .header("x-goog-api-key", apiKey)
                    .post(body.toString().toRequestBody("application/json".toMediaType()))
                    .build()
                http.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val values = JSONObject(resp.body!!.string())
                            .optJSONObject("embedding")
                            ?.optJSONArray("values")
                        if (values != null && values.length() > 0) {
                            val out = FloatArray(values.length())
                            for (i in 0 until values.length()) out[i] = values.optDouble(i, 0.0).toFloat()
                            return out
                        }
                    }
                }
            } catch (_: Exception) {}
        }
        return null
    }

    private fun parseEmbeddingJson(raw: String): FloatArray? {
        if (raw.length < 4 || !raw.startsWith("[")) return null
        return try {
            val arr = JSONArray(raw)
            val out = FloatArray(arr.length())
            for (i in 0 until arr.length()) out[i] = arr.optDouble(i, 0.0).toFloat()
            out
        } catch (_: Exception) {
            null
        }
    }

    private fun tokenize(s: String): Set<String> =
        s.lowercase(Locale.ROOT)
            .split(Regex("[^a-z0-9\\u0900-\\u097F]+"))
            .filter { it.length >= 2 }
            .toSet()

    private fun cosineSimilarity(a: FloatArray, b: FloatArray): Float {
        if (a.size != b.size || a.isEmpty()) return 0f
        var dot = 0f
        var na = 0f
        var nb = 0f
        for (i in a.indices) {
            dot += a[i] * b[i]
            na += a[i] * a[i]
            nb += b[i] * b[i]
        }
        val denom = sqrt(na) * sqrt(nb)
        return if (denom > 0f) dot / denom else 0f
    }
}
