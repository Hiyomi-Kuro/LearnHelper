package com.kaori.learnhelper.data

import android.content.Context
import android.os.Build
import android.os.Environment
import android.os.FileObserver
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.util.Log
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.JsonParser
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.CopyOnWriteArraySet

data class ExternalSyncStatus(
    val running: Boolean = false,
    val lastSyncAt: Long = 0L,
    val status: String = "idle",
    val message: String = "",
    val syncedFiles: Int = 0,
    val conflicts: Int = 0
)

data class FileConflict(
    val id: String,
    val source: String,
    val bankId: String,
    val remoteFile: String,
    val detectedAt: Long,
    val message: String
)

/**
 * Bidirectional JSON bank folder sync.
 * - atomic writes (temp + rename)
 * - hash/mtime based incremental skip
 * - path traversal and size validation
 * - conflict copies instead of silently overwriting user data
 */
class ExternalBankSyncManager(
    context: Context,
    private val repo: AppRepository
) {
    private val appContext = context.applicationContext
    private val gson: Gson = GsonBuilder().setPrettyPrinting().serializeNulls().create()
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val listeners = CopyOnWriteArraySet<() -> Unit>()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val workerThread = HandlerThread("LearnHelperBankSync").apply { start() }
    private val worker = Handler(workerThread.looper)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _status = MutableStateFlow(ExternalSyncStatus())
    val status: StateFlow<ExternalSyncStatus> = _status.asStateFlow()

    @Volatile
    private var running = false
    private val observers = mutableMapOf<String, FileObserver>()
    private var syncing = false

    private val directory: File
        get() = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            DIRECTORY_NAME
        )

    private val rescanRunnable = Runnable {
        if (!running || !hasStorageAccess()) return@Runnable
        scope.launch { runSync() }
    }

    private val pendingBankWrites = mutableSetOf<String>()
    private val flushRunnable = Runnable {
        val ids = pendingBankWrites.toList()
        pendingBankWrites.clear()
        if (ids.isEmpty() || !hasStorageAccess()) return@Runnable
        scope.launch {
            ids.forEach { bankId ->
                runCatching { writeBankSnapshot(bankId) }
                    .onFailure { Log.e(TAG, "Unable to write shared bank $bankId", it) }
            }
            notifyListeners()
        }
    }

    fun hasStorageAccess(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.R || Environment.isExternalStorageManager()

    fun start() {
        if (!hasStorageAccess() || running) return
        running = true
        worker.post {
            if (!running) return@post
            runCatching { ensureDirectory(); refreshObservers() }
            scope.launch { runSync() }
        }
    }

    fun stop() {
        running = false
        worker.removeCallbacks(rescanRunnable)
        worker.removeCallbacks(flushRunnable)
        worker.post {
            observers.values.forEach { it.stopWatching() }
            observers.clear()
        }
        _status.value = _status.value.copy(running = false, status = "stopped")
    }

    fun addListener(listener: () -> Unit): () -> Unit {
        listeners += listener
        return { listeners -= listener }
    }

    fun syncNow() {
        if (!hasStorageAccess()) return
        worker.post {
            runCatching { ensureDirectory(); refreshObservers() }
            scope.launch { runSync(force = true) }
        }
    }

    fun writeBank(bankId: String) {
        if (!hasStorageAccess()) return
        worker.removeCallbacks(flushRunnable)
        pendingBankWrites += bankId
        worker.postDelayed(flushRunnable, 250L)
    }

    fun deleteBankFile(bankId: String) {
        if (!hasStorageAccess()) {
            clearMapping(bankId)
            return
        }
        worker.post {
            val source = sourceForBank(bankId)
            if (source != null) {
                val file = File(directory, source)
                if (isSafePath(file)) file.takeIf { it.exists() }?.delete()
            }
            clearMapping(bankId)
        }
    }

    private suspend fun runSync(force: Boolean = false) {
        if (syncing) return
        syncing = true
        try {
            ensureDirectory()
            refreshObservers()
            val start = System.currentTimeMillis()
            var processed = 0
            val conflicts = mutableMapOf<String, FileConflict>()
            val files = directory.walkTopDown()
                .filter { it.isFile && it.extension.equals("json", ignoreCase = true) }
                .filter { it.length() in 1..MAX_BANK_FILE_BYTES }
                .filter { isSafePath(it) }
                .sortedBy { it.absolutePath.lowercase() }
                .toList()
            files.forEach { file ->
                val source = relativeSource(file)
                if (source in RESERVED_FILES) return@forEach
                val hash = sha256(file.readBytes())
                val lastHash = prefs.getString("file_hash::$source", null)
                val lastWrite = prefs.getString("written_hash::$source", null)
                val fileChanged = hash != lastHash
                if (!force && !fileChanged && hash == lastWrite) return@forEach
                if (hash == lastWrite) {
                    prefs.edit().putString("file_hash::$source", hash).apply()
                    return@forEach
                }
                val existingBankId = bankForFile(source)
                val localBank = existingBankId?.let { repo.database().bankDao().findById(it) }
                val lastSync = prefs.getLong("bank_synced::$source", 0L)
                // Detect concurrent local edit + external file edit.
                if (localBank != null && localBank.updatedAt > lastSync && lastSync > 0 && fileChanged) {
                    val conflictId = UUID.randomUUID().toString()
                    val conflictFile = File(directory, "$source.conflict-${start}.json")
                    file.copyTo(conflictFile, overwrite = true)
                    conflicts[conflictId] = FileConflict(
                        id = conflictId,
                        source = source,
                        bankId = localBank.id,
                        remoteFile = conflictFile.name,
                        detectedAt = start,
                        message = "本地题库与文件夹内容均发生变化，已保留冲突副本"
                    )
                    saveConflicts(conflicts.values.toList())
                    Log.w(TAG, "Conflict detected for $source")
                    return@forEach
                }
                runCatching {
                    val preview = repo.importExportManager.preview(file.name, file.readBytes(), ImportExportManager.Format.JSON)
                    val explicitBankId = parseBankId(file)
                    val targetId = explicitBankId ?: existingBankId ?: UUID.randomUUID().toString()
                    val targetName = parseBankName(file).ifBlank { source.substringBeforeLast('.') }
                    val result = repo.importBankFromQuestions(
                        bankName = targetName,
                        questions = preview.questions,
                        strategy = ImportStrategy.MERGE,
                        bankId = targetId,
                        sourceUrl = file.absolutePath,
                        archiveMissing = true
                    )
                    bind(targetId, source)
                    prefs.edit()
                        .putString("file_hash::$source", hash)
                        .putLong("bank_synced::$source", System.currentTimeMillis())
                        .apply()
                    processed++
                    Log.i(TAG, "Synced $source: +${result.added} ~${result.updated} archived=${result.archived}")
                }.onFailure { e ->
                    repo.logSync("external", "无法导入 $source: ${e.message}", "warn")
                    Log.w(TAG, "Ignoring invalid shared bank $source: ${e.message}")
                }
            }
            // Write local/imported banks back to folder, skipping unchanged hashes.
            val banks = repo.getBanks()
            banks.forEach { bank ->
                val source = sourceForBank(bank.id) ?: defaultFileName(bank.id).also { bind(bank.id, it) }
                if (bank.deletedAt == null) {
                    runCatching { writeBankSnapshot(bank.id, source) }
                }
            }
            prefs.edit().putLong("last_sync_at", System.currentTimeMillis()).apply()
            _status.value = ExternalSyncStatus(
                running = running,
                lastSyncAt = System.currentTimeMillis(),
                status = "success",
                message = "扫描 ${files.size} 个文件，更新 $processed 个题库" + if (conflicts.isNotEmpty()) "，冲突 ${conflicts.size} 个" else "",
                syncedFiles = files.size,
                conflicts = conflicts.size + loadConflicts().size.coerceAtLeast(0).let { if (it > conflicts.size) it else 0 }
            )
            repo.logSync("external", _status.value.message)
            if (processed > 0) notifyListeners()
        } catch (e: Exception) {
            _status.value = _status.value.copy(status = "error", message = e.message ?: "同步失败")
            repo.logSync("external", "同步失败: ${e.message}", "error")
            Log.e(TAG, "Shared bank sync failed", e)
        } finally {
            syncing = false
        }
    }

    private suspend fun writeBankSnapshot(bankId: String, sourceOverride: String? = null) {
        val bank = repo.getBank(bankId) ?: return
        if (bank.deletedAt != null) return
        val source = sourceOverride ?: sourceForBank(bankId) ?: defaultFileName(bankId).also { bind(bankId, it) }
        val target = File(directory, source)
        if (!isSafePath(target)) throw Exception("非法题库路径")
        target.parentFile?.let { if (!it.exists()) it.mkdirs() }
        val questions = repo.loadQuestions(bankId, includeArchived = true)
        // Persist new schema object compatible with old client reader plus stable ids.
        val payload = mapOf(
            "schemaVersion" to 1,
            "kind" to "questionBank",
            "bankId" to bank.id,
            "name" to bank.name,
            "isBuiltin" to bank.isBuiltin,
            "questions" to questions.map { q ->
                mapOf(
                    "dbId" to q.dbId.toString(),
                    "uuid" to q.uuid,
                    "tag" to q.tag,
                    "number" to q.number,
                    "question" to q.question,
                    "options" to q.options,
                    "answer" to q.answer,
                    "explanation" to q.explanation,
                    "type" to q.resolvedType,
                    "year" to q.year,
                    "month" to q.month,
                    "difficulty" to q.difficulty,
                    "tags" to q.tags,
                    "knowledgePoints" to q.knowledgePoints,
                    "source" to q.source,
                    "reference" to q.reference,
                    "score" to q.score,
                    "groupId" to q.groupId,
                    "extraJson" to q.extraJson,
                    "mediaJson" to q.mediaJson,
                    "isArchived" to q.isArchived,
                    "sortOrder" to q.sortOrder
                )
            }
        )
        val desired = gson.toJson(payload) + "\n"
        val desiredBytes = desired.toByteArray(Charsets.UTF_8)
        if (target.exists()) {
            val currentBytes = target.readBytes()
            if (currentBytes.contentEquals(desiredBytes)) {
                prefs.edit()
                    .putString("written_hash::$source", sha256(desiredBytes))
                    .putString("file_hash::$source", sha256(desiredBytes))
                    .putLong("bank_synced::$source", System.currentTimeMillis())
                    .apply()
                return
            }
        }
        val temp = File(target.parentFile, ".${target.name}.tmp-${System.currentTimeMillis()}")
        temp.writeBytes(desiredBytes)
        if (!temp.renameTo(target)) {
            temp.copyTo(target, overwrite = true)
            temp.delete()
        }
        val hash = sha256(desiredBytes)
        prefs.edit()
            .putString("written_hash::$source", hash)
            .putString("file_hash::$source", hash)
            .putLong("bank_synced::$source", System.currentTimeMillis())
            .apply()
    }

    private fun refreshObservers() {
        val desiredPaths = directory.walkTopDown()
            .filter { it.isDirectory && isSafePath(it) }
            .map { it.absolutePath }
            .toSet()
        observers.keys.filterNot { it in desiredPaths }.forEach { path ->
            observers.remove(path)?.stopWatching()
        }
        desiredPaths.filterNot { it in observers }.forEach { path ->
            val mask = FileObserver.CLOSE_WRITE or FileObserver.CREATE or FileObserver.MOVED_TO or
                FileObserver.DELETE or FileObserver.MOVED_FROM
            observers[path] = object : FileObserver(path, mask) {
                override fun onEvent(event: Int, childPath: String?) {
                    scheduleRescan()
                }
            }.also { it.startWatching() }
        }
    }

    private fun scheduleRescan() {
        if (!running) return
        worker.removeCallbacks(rescanRunnable)
        worker.postDelayed(rescanRunnable, 400L)
    }

    private fun ensureDirectory() {
        if (!directory.exists()) {
            if (!directory.mkdirs()) throw Exception("无法创建共享题库目录 ${directory.absolutePath}")
        }
        if (!directory.isDirectory) throw Exception("共享题库路径不是目录")
    }

    private fun isSafePath(file: File): Boolean {
        return try {
            val root = directory.canonicalFile
            val target = file.canonicalFile
            val rootPath = root.path.trimEnd(File.separatorChar) + File.separator
            target.path.startsWith(rootPath)
        } catch (_: Exception) { false }
    }

    private fun relativeSource(file: File): String {
        val root = directory.canonicalFile
        val target = file.canonicalFile
        val rootPrefix = root.path.trimEnd(File.separatorChar) + File.separator
        require(target.path.startsWith(rootPrefix)) { "题库文件不在共享目录内" }
        return target.path.removePrefix(rootPrefix).replace(File.separatorChar, '/')
    }

    private fun notifyListeners() {
        mainHandler.post { listeners.forEach { runCatching { it() } } }
    }

    private fun bind(bankId: String, source: String) {
        val oldSource = sourceForBank(bankId)
        val oldBank = bankForFile(source)
        val editor = prefs.edit()
        if (oldSource != null && oldSource != source) editor.remove(fileKey(oldSource))
        if (oldBank != null && oldBank != bankId) editor.remove(bankKey(oldBank))
        editor.putString(bankKey(bankId), source)
        editor.putString(fileKey(source), bankId)
        editor.apply()
    }

    private fun clearMapping(bankId: String) {
        val source = sourceForBank(bankId)
        val editor = prefs.edit().remove(bankKey(bankId))
        if (source != null) editor.remove(fileKey(source))
        editor.apply()
    }

    private fun sourceForBank(bankId: String): String? = prefs.getString(bankKey(bankId), null)
    private fun bankForFile(source: String): String? = prefs.getString(fileKey(source), null)
    private fun bankKey(bankId: String) = "bank::$bankId"
    private fun fileKey(source: String) = "file::$source"
    private fun defaultFileName(bankId: String) = "bank_$bankId.json"

    private fun parseBankId(file: File): String? {
        return try {
            val root = JsonParser.parseString(file.readText(Charsets.UTF_8))
            if (!root.isJsonObject) return null
            root.asJsonObject.get("bankId")?.takeIf { !it.isJsonNull }?.asString
                ?.trim()?.takeIf { it.matches(Regex("[A-Za-z0-9._-]{1,120}")) && it != AppRepositoryConstants.MIXED_ID }
        } catch (_: Exception) { null }
    }

    private fun parseBankName(file: File): String {
        return try {
            val root = JsonParser.parseString(file.readText(Charsets.UTF_8))
            if (!root.isJsonObject) return ""
            root.asJsonObject.get("name")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
        } catch (_: Exception) { "" }
    }

    fun loadConflicts(): List<FileConflict> {
        val json = prefs.getString("conflicts", null) ?: return emptyList()
        return try {
            gson.fromJson(json, object : TypeToken<List<FileConflict>>() {}.type) ?: emptyList()
        } catch (_: Exception) { emptyList() }
    }

    private fun saveConflicts(list: List<FileConflict>) {
        prefs.edit().putString("conflicts", gson.toJson(list)).apply()
        _status.value = _status.value.copy(conflicts = list.size)
    }

    suspend fun resolveConflictUseRemote(conflict: FileConflict) {
        val remoteFile = File(directory, conflict.remoteFile)
        if (!remoteFile.exists() || !isSafePath(remoteFile)) throw Exception("冲突文件不存在")
        val preview = repo.importExportManager.preview(remoteFile.name, remoteFile.readBytes(), ImportExportManager.Format.JSON)
        val result = repo.importBankFromQuestions(
            bankName = repo.getBank(conflict.bankId)?.name ?: preview.sourceName,
            questions = preview.questions,
            strategy = ImportStrategy.OVERWRITE,
            bankId = conflict.bankId,
            sourceUrl = File(directory, conflict.source).absolutePath,
            archiveMissing = true
        )
        val target = File(directory, conflict.source)
        val temp = File(target.parentFile, ".${target.name}.tmp-${System.currentTimeMillis()}")
        remoteFile.copyTo(temp, overwrite = true)
        if (!temp.renameTo(target)) { temp.copyTo(target, overwrite = true); temp.delete() }
        saveConflicts(loadConflicts().filterNot { it.id == conflict.id })
        repo.logSync("external", "冲突已处理（使用文件夹版本）: ${conflict.source}")
        notifyListeners()
    }

    suspend fun resolveConflictKeepLocal(conflict: FileConflict) {
        writeBankSnapshot(conflict.bankId, conflict.source)
        saveConflicts(loadConflicts().filterNot { it.id == conflict.id })
        repo.logSync("external", "冲突已处理（保留本地版本）: ${conflict.source}")
        notifyListeners()
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    companion object {
        private const val TAG = "LearnHelperBankSync"
        private const val PREFS_NAME = "external_bank_sync"
        const val DIRECTORY_NAME = "LearnHelperCodex"
        private const val MAX_BANK_FILE_BYTES = 32L * 1024L * 1024L
        private val RESERVED_FILES = setOf("manifest.json", "wrong_questions.json", "bank_new.json")
    }
}
