package com.kaori.learnhelper.data

import android.content.Context
import android.util.Base64
import com.google.gson.GsonBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit

enum class SyncMode { AUTO, PUSH, PULL, MERGE }

data class SyncOutcome(
    val success: Boolean,
    val message: String,
    val conflict: Boolean = false,
    val localHash: String = "",
    val remoteHash: String = "",
    val uploaded: Boolean = false,
    val downloaded: Boolean = false
)

class WebDavSyncManager(
    private val context: Context,
    private val repo: AppRepository,
    private val backupManager: BackupManager
) {
    private val gson = GsonBuilder().serializeNulls().create()
    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()
    private val syncPrefs = context.applicationContext.getSharedPreferences("sync_prefs", Context.MODE_PRIVATE)

    private val categoryTables = mapOf(
        "banks" to setOf("bank_folders", "question_banks", "questions", "bank_revisions"),
        "learning" to setOf(
            "wrong_answers", "custom_explanations", "chat_messages", "quiz_summaries",
            "answer_attempts", "question_progress", "review_schedules", "review_logs",
            "quiz_sessions", "quiz_session_questions", "quiz_presets", "bookmarks",
            "question_notes", "flashcards", "knowledge_points", "question_knowledge_points"
        ),
        "ai" to setOf("ai_tasks", "ai_task_items"),
        "profiles" to setOf("study_profiles", "study_goals")
    )

    private val autoIdTables = setOf(
        "chat_messages", "quiz_summaries", "answer_attempts", "review_logs",
        "question_notes", "ai_task_items", "bank_revisions"
    )

    private val mergeKeys: Map<String, List<String>> = mapOf(
        "questions" to listOf("uuid"),
        "question_banks" to listOf("id"),
        "bank_folders" to listOf("id"),
        "wrong_answers" to listOf("questionId"),
        "custom_explanations" to listOf("questionId"),
        "chat_messages" to listOf("questionId", "role", "content", "timestamp"),
        "quiz_summaries" to listOf("sessionId", "timestamp"),
        "answer_attempts" to listOf("questionUuid", "createdAt", "userAnswer"),
        "question_progress" to listOf("questionId", "profileId"),
        "review_schedules" to listOf("questionId", "profileId"),
        "review_logs" to listOf("questionId", "reviewedAt", "rating"),
        "quiz_sessions" to listOf("id"),
        "quiz_session_questions" to listOf("sessionId", "questionId"),
        "quiz_presets" to listOf("id"),
        "bookmarks" to listOf("questionId"),
        "question_notes" to listOf("questionId", "title", "content", "updatedAt"),
        "flashcards" to listOf("id"),
        "study_profiles" to listOf("id"),
        "study_goals" to listOf("id"),
        "ai_tasks" to listOf("id"),
        "ai_task_items" to listOf("taskId", "itemIndex"),
        "knowledge_points" to listOf("id"),
        "question_knowledge_points" to listOf("questionUuid", "knowledgePointId"),
        "bank_revisions" to listOf("bankId", "revision")
    )

    fun hasConfig(): Boolean = repo.prefs.webDavUrl.isNotBlank()

    suspend fun testConnection(): SyncOutcome = withContext(Dispatchers.IO) {
        val url = repo.prefs.webDavUrl.trimEnd('/')
        if (url.isBlank()) return@withContext SyncOutcome(false, "请先填写 WebDAV 地址")
        try {
            val request = Request.Builder()
                .url("$url/learnhelper/")
                .method("PROPFIND", """<?xml version="1.0"?><d:propfind xmlns:d="DAV:"><d:prop><d:displayname/></d:prop></d:propfind>""".toRequestBody("application/xml".toMediaType()))
                .header("Depth", "0")
                .apply { addAuth(this) }
                .build()
            client.newCall(request).execute().use { resp ->
                if (resp.isSuccessful || resp.code == 404) {
                    SyncOutcome(true, "连接成功（HTTP ${resp.code}）")
                } else {
                    SyncOutcome(false, "连接失败 HTTP ${resp.code}: ${resp.body?.string()?.take(120).orEmpty()}")
                }
            }
        } catch (e: Exception) {
            SyncOutcome(false, "连接失败: ${e.message}")
        }
    }

    suspend fun sync(categories: Set<String> = setOf("banks", "learning", "ai", "profiles"), mode: SyncMode = SyncMode.AUTO): SyncOutcome =
        withContext(Dispatchers.IO) {
            val remoteUrl = repo.prefs.webDavUrl.trimEnd('/').trimEnd('/') + "/learnhelper/sync.json"
            if (repo.prefs.webDavUrl.isBlank()) return@withContext SyncOutcome(false, "请先配置 WebDAV")
            try {
                val localPayload = filteredPayload(backupManager.buildPayloadData(false), categories)
                val localHash = backupManager.payloadHash(localPayload)
                val state = repo.getSyncState("webdav")
                val lastHash = state?.lastHash.orEmpty()
                val etag = state?.etagOrNull()
                // Download remote payload (If-None-Match when unchanged).
                val getReq = Request.Builder().url(remoteUrl).get().apply {
                    addAuth(this)
                    if (!etag.isNullOrBlank()) header("If-None-Match", etag)
                }.build()
                val getResp = client.newCall(getReq).execute()
                var remoteBytes: ByteArray? = null
                var newEtag: String? = null
                var remoteHash = ""
                var remotePayload: BackupManager.BackupPayload? = null
                getResp.use { resp ->
                    when {
                        resp.code == 304 -> return@withContext SyncOutcome(true, "云端无变化", localHash = localHash, remoteHash = lastHash)
                        resp.code == 404 -> { /* first sync */ }
                        !resp.isSuccessful -> return@withContext SyncOutcome(false, "下载失败 HTTP ${resp.code}")
                        else -> {
                            remoteBytes = resp.body?.bytes()
                            newEtag = resp.header("ETag")
                            remotePayload = remoteBytes?.let { backupManager.parsePayloadFromBackupRoot(it) }
                            remoteHash = remotePayload?.let { backupManager.payloadHash(it) } ?: ""
                        }
                    }
                }
                if (remotePayload == null || mode == SyncMode.PUSH) {
                    val bytes = backupManager.encodePayload(localPayload)
                    val putReq = Request.Builder().url(remoteUrl)
                        .put(bytes.toRequestBody("application/json".toMediaType()))
                        .apply { addAuth(this) }
                        .build()
                    client.newCall(putReq).execute().use { resp ->
                        if (!resp.isSuccessful) return@withContext SyncOutcome(false, "上传失败 HTTP ${resp.code}: ${resp.body?.string()?.take(120).orEmpty()}")
                        repo.saveSyncState(com.kaori.learnhelper.data.db.SyncStateEntity(
                            key = "webdav",
                            lastSyncAt = System.currentTimeMillis(),
                            lastHash = localHash,
                            status = "success",
                            message = "上传完成 etag=${resp.header("ETag").orEmpty()}"
                        ))
                        repo.logSync("webdav", "上传同步文件 ${bytes.size} 字节")
                    }
                    return@withContext SyncOutcome(true, "已上传本地数据", localHash = localHash, remoteHash = remoteHash, uploaded = true)
                }
                if (mode == SyncMode.AUTO && lastHash.isNotBlank() && remotePayload != null &&
                    localHash != lastHash && remoteHash != lastHash && localHash != remoteHash) {
                    // Remote changed since last sync and local also changed.
                    repo.logSync("webdav", "检测到双端修改冲突", "warn")
                    return@withContext SyncOutcome(true, "检测到云端和本地均有修改，请选择合并/上传/下载", conflict = true, localHash = localHash, remoteHash = remoteHash)
                }
                when (mode) {
                    SyncMode.PULL -> {
                        backupManager.restore(remotePayload!!, BackupManager.RestoreMode.MERGE, selectionFor(categories))
                        saveSyncSuccess(localHash = remoteHash, remoteHash = remoteHash, message = "已应用云端数据")
                        return@withContext SyncOutcome(true, "已下载并应用云端数据", localHash = localHash, remoteHash = remoteHash, downloaded = true)
                    }
                    SyncMode.PUSH -> {
                        val bytes = backupManager.encodePayload(localPayload)
                        putRemote(remoteUrl, bytes)
                        saveSyncSuccess(localHash, remoteHash, "已上传覆盖云端")
                        return@withContext SyncOutcome(true, "已上传覆盖云端", localHash = localHash, remoteHash = remoteHash, uploaded = true)
                    }
                    else -> {
                        if (remoteHash == localHash) {
                            saveSyncSuccess(localHash, remoteHash, "双端一致")
                            return@withContext SyncOutcome(true, "双端数据已一致", localHash = localHash, remoteHash = remoteHash)
                        }
                        val merged = mergePayloads(localPayload, remotePayload, categories)
                        backupManager.restore(merged, BackupManager.RestoreMode.OVERWRITE, selectionFor(categories))
                        repo.recomputeProgressFromAttempts(repo.prefs.activeProfileId)
                        val bytes = backupManager.encodePayload(merged)
                        putRemote(remoteUrl, bytes)
                        val mergedHash = backupManager.payloadHash(merged)
                        saveSyncSuccess(mergedHash, mergedHash, "合并并上传完成")
                        repo.logSync("webdav", "合并同步完成，本地与云端已更新")
                        return@withContext SyncOutcome(true, "已合并双端数据并同步", localHash = mergedHash, remoteHash = mergedHash, uploaded = true, downloaded = true)
                    }
                }
            } catch (e: Exception) {
                repo.logSync("webdav", "同步失败: ${e.message}", "error")
                SyncOutcome(false, "同步失败: ${e.message}")
            }
        }

    suspend fun syncViaSyncthingFolder(mode: SyncMode = SyncMode.AUTO): SyncOutcome = withContext(Dispatchers.IO) {
        val folderPath = repo.prefs.syncthingFolder.trim()
        if (folderPath.isBlank()) return@withContext SyncOutcome(false, "请先配置 Syncthing 同步目录")
        try {
            val folder = File(folderPath)
            if (!folder.exists()) folder.mkdirs()
            val file = File(folder, "learnhelper-sync.json")
            val categories = setOf("banks", "learning", "ai", "profiles")
            val localPayload = filteredPayload(backupManager.buildPayloadData(false), categories)
            val localHash = backupManager.payloadHash(localPayload)
            if (!file.exists()) {
                writeAtomic(file, backupManager.encodePayload(localPayload))
                saveSyncSuccess(localHash, localHash, "Syncthing 初始写入完成")
                return@withContext SyncOutcome(true, "已写入同步目录", uploaded = true)
            }
            val remotePayload = runCatching { backupManager.parsePayloadFromBackupRoot(file.readBytes()) }.getOrElse {
                repo.logSync("syncthing", "同步文件损坏，保留最近有效数据: ${it.message}", "warn")
                return@withContext SyncOutcome(false, "同步文件损坏，未覆盖本地数据")
            }
            val remoteHash = backupManager.payloadHash(remotePayload)
            if (remoteHash == localHash) return@withContext SyncOutcome(true, "同步文件已是最新", localHash = localHash, remoteHash = remoteHash)
            if (mode == SyncMode.PUSH) {
                writeAtomic(file, backupManager.encodePayload(localPayload))
                return@withContext SyncOutcome(true, "已写入同步目录", uploaded = true)
            }
            if (mode == SyncMode.PULL) {
                backupManager.restore(remotePayload, BackupManager.RestoreMode.MERGE, selectionFor(categories))
                return@withContext SyncOutcome(true, "已应用同步目录数据", downloaded = true)
            }
            val merged = mergePayloads(localPayload, remotePayload, categories)
            backupManager.restore(merged, BackupManager.RestoreMode.OVERWRITE, selectionFor(categories))
            repo.recomputeProgressFromAttempts(repo.prefs.activeProfileId)
            writeAtomic(file, backupManager.encodePayload(merged))
            val hash = backupManager.payloadHash(merged)
            saveSyncSuccess(hash, hash, "Syncthing 合并完成")
            SyncOutcome(true, "已从 Syncthing 目录合并并回写", localHash = hash, remoteHash = hash, uploaded = true, downloaded = true)
        } catch (e: Exception) {
            repo.logSync("syncthing", "同步失败: ${e.message}", "error")
            SyncOutcome(false, "同步失败: ${e.message}")
        }
    }

    private fun writeAtomic(file: File, bytes: ByteArray) {
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeBytes(bytes)
        if (!tmp.renameTo(file)) {
            tmp.copyTo(file, overwrite = true)
            tmp.delete()
        }
    }

    private suspend fun putRemote(url: String, bytes: ByteArray) {
        val request = Request.Builder().url(url)
            .put(bytes.toRequestBody("application/json".toMediaType()))
            .apply { addAuth(this) }
            .build()
        client.newCall(request).execute().use { resp ->
            if (!resp.isSuccessful) throw Exception("上传失败 HTTP ${resp.code}")
        }
    }

    private suspend fun saveSyncSuccess(localHash: String, remoteHash: String, message: String) {
        repo.saveSyncState(com.kaori.learnhelper.data.db.SyncStateEntity(
            key = "webdav",
            lastSyncAt = System.currentTimeMillis(),
            lastHash = localHash,
            status = "success",
            message = message
        ))
    }

    private fun addAuth(builder: Request.Builder) {
        val user = repo.prefs.webDavUser
        val pass = repo.prefs.webDavPassword
        if (user.isNotBlank() || pass.isNotBlank()) {
            builder.header("Authorization", Credentials.basic(user, pass))
        }
    }

    private fun selectionFor(categories: Set<String>) = BackupManager.RestoreSelection(
        banks = "banks" in categories,
        learning = "learning" in categories,
        ai = "ai" in categories,
        profiles = "profiles" in categories,
        settings = false
    )

    private fun filteredPayload(payload: BackupManager.BackupPayload, categories: Set<String>): BackupManager.BackupPayload {
        val allowed = categories.flatMap { categoryTables[it].orEmpty() }.toSet()
        return payload.copy(
            tables = payload.tables.filterKeys { it in allowed },
            settings = emptyMap(),
            llmConfigs = null,
            webDavPassword = null
        )
    }

    private fun mergePayloads(
        local: BackupManager.BackupPayload,
        remote: BackupManager.BackupPayload,
        categories: Set<String>
    ): BackupManager.BackupPayload {
        val tables = mutableMapOf<String, List<Map<String, Any?>>>()
        val allTables = categories.flatMap { categoryTables[it].orEmpty() }.toSet()

        // Remap remote questionIds using stable UUIDs so cross-device references survive.
        val localQuestions = local.tables["questions"].orEmpty()
        val remoteQuestions = remote.tables["questions"].orEmpty()
        val localUuidToId = localQuestions.associate {
            (it["uuid"]?.toString().orEmpty()) to (it["id"] as? Number)?.toLong()
        }
        val occupiedIds = localQuestions.mapNotNull { (it["id"] as? Number)?.toLong() }.toMutableSet()
        val remoteIdToMappedId = HashMap<Long, Long>()
        var nextGeneratedId = (occupiedIds.maxOrNull() ?: 1L) + 1L
        remoteQuestions.forEach { row ->
            val oldId = (row["id"] as? Number)?.toLong() ?: return@forEach
            val uuid = row["uuid"]?.toString().orEmpty()
            val mapped = localUuidToId[uuid] ?: run {
                var candidate = if (oldId !in occupiedIds) oldId else nextGeneratedId++
                while (candidate in occupiedIds) candidate = nextGeneratedId++
                candidate
            }
            occupiedIds += mapped
            remoteIdToMappedId[oldId] = mapped
        }
        val remappedRemoteQuestions = remoteQuestions.map { row ->
            val oldId = (row["id"] as? Number)?.toLong()
            val mapped = oldId?.let { remoteIdToMappedId[it] } ?: row["id"]
            row.toMutableMap().also { it["id"] = mapped }
        }
        fun remapRow(table: String, row: Map<String, Any?>): Map<String, Any?>? {
            val mutable = row.toMutableMap()
            val qid = (row["questionId"] as? Number)?.toLong()
            if (qid != null && table != "questions") {
                val mapped = remoteIdToMappedId[qid]
                if (mapped != null) {
                    mutable["questionId"] = mapped
                } else {
                    // Question not present in either side: avoid orphan references.
                    return null
                }
            }
            return mutable
        }

        for (table in allTables) {
            val localRows = local.tables[table].orEmpty().map { it.toMutableMap() }
            val sourceRemoteRows = if (table == "questions") remappedRemoteQuestions else remote.tables[table].orEmpty()
            val remoteRows = sourceRemoteRows.mapNotNull { remapRow(table, it)?.toMutableMap() }
            if (localRows.isEmpty() && remoteRows.isEmpty()) continue
            val keys = mergeKeys[table] ?: listOf("id")
            val merged = LinkedHashMap<String, MutableMap<String, Any?>>()
            localRows.forEach { row ->
                val key = keys.joinToString("|") { row[it]?.toString().orEmpty() }
                merged[key] = row
            }
            var nextId = (localRows.mapNotNull { (it["id"] as? Number)?.toLong() }.maxOrNull() ?: 0L) + 1
            val remoteMaxId = (remoteRows.mapNotNull { (it["id"] as? Number)?.toLong() }.maxOrNull() ?: 0L) + 1
            nextId = maxOf(nextId, remoteMaxId)
            remoteRows.forEach { row ->
                val key = keys.joinToString("|") { row[it]?.toString().orEmpty() }
                val existing = merged[key]
                when (table) {
                    "wrong_answers" -> {
                        if (existing == null) {
                            merged[key] = row
                        } else {
                            val keep = existing.toMutableMap()
                            keep["wrongCount"] = maxOf((existing["wrongCount"] as? Number)?.toInt() ?: 0, (row["wrongCount"] as? Number)?.toInt() ?: 0)
                            keep["correctStreak"] = maxOf((existing["correctStreak"] as? Number)?.toInt() ?: 0, (row["correctStreak"] as? Number)?.toInt() ?: 0)
                            keep["firstWrongAt"] = minOf((existing["firstWrongAt"] as? Number)?.toLong() ?: Long.MAX_VALUE, (row["firstWrongAt"] as? Number)?.toLong() ?: Long.MAX_VALUE)
                            keep["lastWrongAt"] = maxOf((existing["lastWrongAt"] as? Number)?.toLong() ?: 0L, (row["lastWrongAt"] as? Number)?.toLong() ?: 0L)
                            if ((existing["note"] as? String).isNullOrBlank() && !(row["note"] as? String).isNullOrBlank()) keep["note"] = row["note"]
                            if ((existing["errorTag"] as? String).isNullOrBlank() && !(row["errorTag"] as? String).isNullOrBlank()) keep["errorTag"] = row["errorTag"]
                            merged[key] = keep
                        }
                    }
                    "question_progress", "review_schedules" -> {
                        if (existing == null) merged[key] = row
                        else {
                            val existingUpdated = (existing["lastAnsweredAt"] as? Number)?.toLong()
                                ?: (existing["lastReviewAt"] as? Number)?.toLong() ?: 0L
                            val remoteUpdated = (row["lastAnsweredAt"] as? Number)?.toLong()
                                ?: (row["lastReviewAt"] as? Number)?.toLong() ?: 0L
                            if (remoteUpdated > existingUpdated) merged[key] = row
                        }
                    }
                    else -> {
                        if (existing == null) {
                            if (table in autoIdTables) row["id"] = nextId++
                            merged[key] = row
                        }
                    }
                }
            }
            tables[table] = merged.values.toList()
        }
        // Ensure any local-only tables retained.
        return local.copy(tables = tables)
    }

    private fun com.kaori.learnhelper.data.db.SyncStateEntity?.etagOrNull(): String? {
        val msg = this?.message ?: return null
        return Regex("etag=([^ ]+)").find(msg)?.groupValues?.getOrNull(1)
    }
}
