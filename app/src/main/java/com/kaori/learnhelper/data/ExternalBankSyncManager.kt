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
import java.io.File
import java.util.UUID
import java.util.concurrent.CopyOnWriteArraySet

internal class ExternalBankSyncManager(
    context: Context,
    private val bankManager: BankManager
) {
    private val appContext = context.applicationContext
    private val gson: Gson = GsonBuilder().setPrettyPrinting().serializeNulls().create()
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val listeners = CopyOnWriteArraySet<() -> Unit>()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val workerThread = HandlerThread("LearnHelperBankSync").apply { start() }
    private val worker = Handler(workerThread.looper)

    @Volatile
    private var running = false
    private var observer: FileObserver? = null

    private val directory: File
        get() = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            DIRECTORY_NAME
        )

    private val rescanRunnable = Runnable {
        if (!running || !hasStorageAccess()) return@Runnable
        val changed = runCatching { syncInternal() }
            .onFailure { Log.e(TAG, "Shared bank sync failed", it) }
            .getOrDefault(false)
        if (changed) notifyListeners()
    }

    private val pendingBankWrites = mutableSetOf<String>()
    private val flushBankWritesRunnable = Runnable {
        if (!hasStorageAccess()) return@Runnable
        val bankIds = pendingBankWrites.toList()
        pendingBankWrites.clear()
        runCatching {
            ensureDirectory()
            bankIds.forEach { writeBankSnapshot(it) }
        }.onFailure { Log.e(TAG, "Unable to flush shared bank writes", it) }
    }

    fun hasStorageAccess(): Boolean {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.R || Environment.isExternalStorageManager()
    }

    fun start() {
        if (!hasStorageAccess() || running) return
        running = true
        worker.post {
            if (!running) return@post
            runCatching {
                ensureDirectory()
                startObserver()
                syncInternal()
            }.onFailure { Log.e(TAG, "Unable to start shared bank sync", it) }
            notifyListeners()
        }
    }

    fun stop() {
        running = false
        worker.removeCallbacks(rescanRunnable)
        worker.post {
            observer?.stopWatching()
            observer = null
        }
    }

    fun addListener(listener: () -> Unit): () -> Unit {
        listeners += listener
        return { listeners -= listener }
    }

    fun syncNow() {
        if (!hasStorageAccess()) return
        worker.post {
            val changed = runCatching {
                ensureDirectory()
                syncInternal()
            }.onFailure { Log.e(TAG, "Manual shared bank sync failed", it) }
                .getOrDefault(false)
            if (changed) notifyListeners()
        }
    }

    fun writeBank(bankId: String) {
        if (!hasStorageAccess()) return
        worker.post {
            pendingBankWrites += bankId
            worker.removeCallbacks(flushBankWritesRunnable)
            worker.postDelayed(flushBankWritesRunnable, WRITE_COALESCE_DELAY_MS)
        }
    }

    fun deleteBankFile(bankId: String) {
        if (!hasStorageAccess()) {
            clearMapping(bankId)
            return
        }
        worker.post {
            runCatching {
                pendingBankWrites.remove(bankId)
                val source = sourceForBank(bankId)
                if (source != null) {
                    File(directory, source).takeIf { it.exists() }?.delete()
                }
                clearMapping(bankId)
            }.onFailure { Log.e(TAG, "Unable to remove shared bank $bankId", it) }
        }
    }

    private fun startObserver() {
        observer?.stopWatching()
        val mask = FileObserver.CLOSE_WRITE or
            FileObserver.CREATE or
            FileObserver.MOVED_TO or
            FileObserver.DELETE or
            FileObserver.MOVED_FROM
        observer = object : FileObserver(directory.absolutePath, mask) {
            override fun onEvent(event: Int, path: String?) {
                if (!running || path == null) return
                if (!path.endsWith(".json", ignoreCase = true)) return
                worker.removeCallbacks(rescanRunnable)
                worker.postDelayed(rescanRunnable, RESCAN_DELAY_MS)
            }
        }.also { it.startWatching() }
    }

    private fun syncInternal(): Boolean {
        ensureDirectory()
        var changed = false
        val failedFiles = mutableSetOf<String>()

        directory.listFiles()
            ?.asSequence()
            ?.filter { it.isFile && it.extension.equals("json", ignoreCase = true) }
            ?.filterNot { it.name in RESERVED_FILES }
            ?.sortedBy { it.name.lowercase() }
            ?.forEach { file ->
                runCatching { syncFile(file) }
                    .onSuccess { if (it) changed = true }
                    .onFailure {
                        failedFiles += file.name
                        Log.w(TAG, "Ignoring invalid shared bank ${file.name}: ${it.message}")
                    }
            }

        bankManager.getBanks().forEach { bank ->
            val source = sourceForBank(bank.id) ?: defaultFileName(bank.id).also {
                bind(bank.id, it)
            }
            if (source !in failedFiles) {
                runCatching { writeBankSnapshot(bank.id, source) }
                    .onFailure { Log.e(TAG, "Unable to refresh shared bank $source", it) }
            }
        }
        return changed
    }

    private fun syncFile(file: File): Boolean {
        require(file.length() <= MAX_BANK_FILE_BYTES) { "题库文件过大" }
        val text = file.readText(Charsets.UTF_8)
        val parsed = parseBank(text, file.nameWithoutExtension)

        val bankId = parsed.bankId?.trim()?.takeIf { it.isNotEmpty() }
            ?: bankForFile(file.name)
            ?: UUID.randomUUID().toString()
        require(bankId != BankManager.MIXED_ID) { "保留 bankId 不可用于题库" }
        require(bankId.matches(SAFE_BANK_ID)) { "bankId 含非法字符: $bankId" }

        val existingSource = sourceForBank(bankId)
        if (existingSource != null && existingSource != file.name) {
            val existingFile = File(directory, existingSource)
            if (existingFile.exists()) {
                Log.w(TAG, "Duplicate bankId $bankId in ${file.name}; keeping $existingSource")
                return false
            }
        }
        bind(bankId, file.name)

        val normalized = parsed.questions.map { question ->
            if (question.type == null && question.answer.length > 1) {
                question.copy(type = "multi")
            } else {
                question
            }
        }
        validateQuestions(normalized)

        val changed = bankManager.reconcileExternalBank(
            bankId = bankId,
            name = parsed.name.ifBlank { file.nameWithoutExtension },
            questions = normalized
        )
        writeBankSnapshot(bankId, file.name)
        return changed
    }

    private fun parseBank(text: String, fallbackName: String): ParsedBank {
        val root = JsonParser.parseString(text)
        if (root.isJsonArray) {
            val questions = QuestionLoader.parseQuestions(text)
            require(questions.isNotEmpty()) { "题库为空" }
            return ParsedBank(
                bankId = null,
                name = fallbackName,
                isBuiltin = false,
                questions = questions
            )
        }

        require(root.isJsonObject) { "题库必须是 JSON 数组或 questionBank 对象" }
        val payload = gson.fromJson(root, BankFilePayload::class.java)
            ?: error("无法解析题库")
        require(payload.schemaVersion == SCHEMA_VERSION) {
            "不支持的 schemaVersion: ${payload.schemaVersion}"
        }
        require(payload.kind == KIND_QUESTION_BANK) { "JSON 对象不是 questionBank" }
        require(payload.questions.isNotEmpty()) { "题库为空" }
        return ParsedBank(
            bankId = payload.bankId,
            name = payload.name.ifBlank { fallbackName },
            isBuiltin = payload.isBuiltin,
            questions = payload.questions.map { it.toQuestion() }
        )
    }

    private fun validateQuestions(questions: List<Question>) {
        val stableIds = mutableSetOf<String>()
        questions.forEachIndexed { index, question ->
            require(question.question.isNotBlank()) { "第 ${index + 1} 题缺少题目内容" }
            require(question.options.size >= 2) { "第 ${index + 1} 题至少需要 2 个选项" }
            require(question.options.values.none { it.isBlank() }) { "第 ${index + 1} 题存在空选项" }
            require(question.answer.isNotBlank()) { "第 ${index + 1} 题缺少答案" }
            val answerKeys = question.answer.uppercase().map { it.toString() }
            require(answerKeys.all { it in question.options.keys }) { "第 ${index + 1} 题答案包含无效选项" }
            if (question.type == "single") require(answerKeys.size == 1) {
                "第 ${index + 1} 题单选答案只能有 1 个选项"
            }
            if (question.type == "multi") require(answerKeys.size >= 2) {
                "第 ${index + 1} 题多选答案至少有 2 个选项"
            }
            require(stableIds.add(question.id)) {
                "第 ${index + 1} 题与前面的题目具有相同稳定标识 ${question.id}"
            }
        }
    }

    private fun writeBankSnapshot(bankId: String, sourceOverride: String? = null): Boolean {
        val bank = bankManager.getBanks().firstOrNull { it.id == bankId } ?: return false
        val source = sourceOverride ?: sourceForBank(bankId) ?: defaultFileName(bankId).also {
            bind(bankId, it)
        }
        val target = File(directory, source)
        val payload = BankFilePayload(
            bankId = bank.id,
            name = bank.name,
            isBuiltin = bank.isBuiltin,
            questions = bankManager.loadQuestions(bank.id).map { it.toFileQuestion() }
        )
        val desired = gson.toJson(payload) + "\n"
        if (target.exists() && target.readText(Charsets.UTF_8) == desired) return false
        target.writeText(desired, Charsets.UTF_8)
        return true
    }

    private fun ensureDirectory() {
        if (!directory.exists()) {
            require(directory.mkdirs()) { "无法创建共享题库目录 ${directory.absolutePath}" }
        }
        require(directory.isDirectory) { "共享题库路径不是目录 ${directory.absolutePath}" }
    }

    private fun notifyListeners() {
        mainHandler.post {
            listeners.forEach { listener -> runCatching { listener() } }
        }
    }

    private fun bind(bankId: String, fileName: String) {
        val oldFile = sourceForBank(bankId)
        val oldBank = bankForFile(fileName)
        val editor = prefs.edit()
        if (oldFile != null && oldFile != fileName) editor.remove(fileKey(oldFile))
        if (oldBank != null && oldBank != bankId) editor.remove(bankKey(oldBank))
        editor.putString(bankKey(bankId), fileName)
        editor.putString(fileKey(fileName), bankId)
        editor.apply()
    }

    private fun clearMapping(bankId: String) {
        val fileName = sourceForBank(bankId)
        val editor = prefs.edit().remove(bankKey(bankId))
        if (fileName != null) editor.remove(fileKey(fileName))
        editor.apply()
    }

    private fun sourceForBank(bankId: String): String? = prefs.getString(bankKey(bankId), null)

    private fun bankForFile(fileName: String): String? = prefs.getString(fileKey(fileName), null)

    private fun bankKey(bankId: String): String = "bank::$bankId"

    private fun fileKey(fileName: String): String = "file::$fileName"

    private fun defaultFileName(bankId: String): String = "bank_$bankId.json"

    private fun FileQuestion.toQuestion(): Question {
        return Question(
            tag = tag,
            number = number,
            question = question,
            options = options,
            answer = answer.uppercase(),
            explanation = explanation,
            type = type,
            year = year,
            month = month,
            dbId = dbId?.toLongOrNull()?.takeIf { it > 0 } ?: 0L
        )
    }

    private fun Question.toFileQuestion(): FileQuestion {
        return FileQuestion(
            dbId = dbId.takeIf { it > 0 }?.toString(),
            tag = tag,
            number = number,
            question = question,
            options = options,
            answer = answer,
            explanation = explanation,
            type = type,
            year = year,
            month = month
        )
    }

    private data class ParsedBank(
        val bankId: String?,
        val name: String,
        val isBuiltin: Boolean,
        val questions: List<Question>
    )

    private data class BankFilePayload(
        val schemaVersion: Int = SCHEMA_VERSION,
        val kind: String = KIND_QUESTION_BANK,
        val bankId: String? = null,
        val name: String = "",
        val isBuiltin: Boolean = false,
        val questions: List<FileQuestion> = emptyList()
    )

    private data class FileQuestion(
        val dbId: String? = null,
        val tag: String? = null,
        val number: Int = 0,
        val question: String = "",
        val options: Map<String, String> = emptyMap(),
        val answer: String = "",
        val explanation: String? = null,
        val type: String? = null,
        val year: String? = null,
        val month: String? = null
    )

    companion object {
        private const val TAG = "LearnHelperBankSync"
        private const val PREFS_NAME = "external_bank_sync"
        private const val DIRECTORY_NAME = "LearnHelperCodex"
        private const val SCHEMA_VERSION = 1
        private const val KIND_QUESTION_BANK = "questionBank"
        private const val RESCAN_DELAY_MS = 250L
        private const val WRITE_COALESCE_DELAY_MS = 120L
        private const val MAX_BANK_FILE_BYTES = 32L * 1024L * 1024L
        private val SAFE_BANK_ID = Regex("[A-Za-z0-9._-]{1,120}")
        private val RESERVED_FILES = setOf(
            "manifest.json",
            "wrong_questions.json",
            "bank_new.json",
            "bridge_status.json"
        )
    }
}
