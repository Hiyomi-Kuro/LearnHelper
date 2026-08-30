package com.kaori.learnhelper.bridge

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.kaori.learnhelper.data.BankManager
import com.kaori.learnhelper.data.Question
import com.kaori.learnhelper.data.SnowflakeId
import com.kaori.learnhelper.data.db.AppDatabase
import com.kaori.learnhelper.data.db.CustomExplanationEntity
import com.kaori.learnhelper.data.db.QuestionBankEntity
import java.util.UUID

class CodexBridgeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION) return

        if (!isAllowedCaller(context)) {
            setResultCode(Activity.RESULT_CANCELED)
            setResultData("LearnHelper Codex bridge denied")
            return
        }

        val pending = goAsync()
        val appContext = context.applicationContext
        val command = intent.getStringExtra(EXTRA_COMMAND).orEmpty()
        val requestId = intent.getStringExtra(EXTRA_REQUEST_ID).orEmpty()
        val fileName = intent.getStringExtra(EXTRA_FILE).orEmpty()
        val bankName = intent.getStringExtra(EXTRA_NAME).orEmpty()

        Thread {
            val store = CodexBridgeStore(appContext)
            val status = try {
                val message = store.handle(command, fileName, bankName)
                BridgeStatus(requestId, command, true, message, System.currentTimeMillis())
            } catch (e: Exception) {
                BridgeStatus(requestId, command, false, e.message ?: e.javaClass.simpleName, System.currentTimeMillis())
            }

            runCatching { store.writeStatus(status) }
            pending.setResultCode(if (status.ok) Activity.RESULT_OK else Activity.RESULT_CANCELED)
            pending.setResultData(status.message)
            pending.finish()
        }.start()
    }

    private fun isAllowedCaller(context: Context): Boolean {
        if ((context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) == 0 || Build.VERSION.SDK_INT < 34) return false
        val uid = sentFromUid
        val packageName = sentFromPackage
        if (packageName == ALLOWED_CALLER) return true
        return context.packageManager.getPackagesForUid(uid)?.contains(ALLOWED_CALLER) == true
    }

    companion object {
        const val ACTION = "com.kaori.learnhelper.CODEX_BRIDGE"
        const val EXTRA_COMMAND = "command"
        const val EXTRA_REQUEST_ID = "requestId"
        const val EXTRA_FILE = "file"
        const val EXTRA_NAME = "name"
        private const val ALLOWED_CALLER = "com.tom.rv2ide"
    }
}

private class CodexBridgeStore(private val context: Context) {
    private val gson: Gson = GsonBuilder().setPrettyPrinting().serializeNulls().create()
    private val resolver = context.contentResolver
    private val db = AppDatabase.getInstance(context)
    private val bankManager = BankManager(context)
    private val bankDao = db.bankDao()
    private val questionDao = db.questionDao()
    private val wrongDao = db.wrongAnswerDao()
    private val explanationDao = db.customExplanationDao()

    fun handle(command: String, fileName: String, bankName: String): String {
        return when (command) {
            "export" -> exportWorkspace()
            "prepare-bank" -> prepareBank(bankName)
            "apply-bank" -> applyBank(requireBridgeFile(fileName.ifBlank { NEW_BANK_FILE }))
            "apply-wrong" -> applyWrong()
            else -> error("未知 bridge command: $command")
        }
    }

    fun writeStatus(status: BridgeStatus) {
        writeJson(STATUS_FILE, status)
    }

    private fun exportWorkspace(): String {
        val banks = bankManager.getBanks()
        val bankFiles = banks.map { bank ->
            val file = bankFileName(bank.id)
            val payload = BridgeBankFile(
                bankId = bank.id,
                name = bank.name,
                isBuiltin = bank.isBuiltin,
                questions = bankManager.loadQuestions(bank.id).map { it.toBridgeQuestion() }
            )
            writeJson(file, payload)
            BridgeBankIndex(bank.id, bank.name, file, bank.questionCount, bank.isBuiltin)
        }

        val allQuestions = bankManager.loadAllQuestions().associateBy { it.dbId }
        val wrongEntries = wrongDao.getAll().mapNotNull { wrong ->
            val question = allQuestions[wrong.questionId] ?: return@mapNotNull null
            BridgeWrongEntry(
                wrongId = wrong.id.toString(),
                questionDbId = wrong.questionId.toString(),
                bankId = bankManager.findBankIdForQuestion(wrong.questionId).orEmpty(),
                question = question.toBridgeQuestion(),
                note = wrong.note,
                aiSolution = explanationDao.findByQuestionId(wrong.questionId)?.content,
                removeFromWrongBook = false
            )
        }
        writeJson(WRONG_FILE, BridgeWrongFile(entries = wrongEntries))

        val manifest = BridgeManifest(
            exportedAt = System.currentTimeMillis(),
            bankFiles = bankFiles,
            wrongFile = WRONG_FILE,
            newBankTemplate = NEW_BANK_FILE
        )
        writeJson(MANIFEST_FILE, manifest)
        return "已导出 ${bankFiles.size} 个题库、${wrongEntries.size} 道错题到 $RELATIVE_PATH"
    }

    private fun prepareBank(name: String): String {
        val payload = BridgeBankFile(
            bankId = null,
            name = name.trim().ifBlank { "新题库" },
            isBuiltin = false,
            questions = emptyList()
        )
        writeJson(NEW_BANK_FILE, payload)
        return "已创建新题库模板 $NEW_BANK_FILE"
    }

    private fun applyBank(fileName: String): String {
        val payload = gson.fromJson(readText(fileName), BridgeBankFile::class.java)
            ?: error("无法解析题库文件 $fileName")
        require(payload.schemaVersion == SCHEMA_VERSION) { "不支持的 schemaVersion: ${payload.schemaVersion}" }
        require(payload.kind == "questionBank") { "文件不是 questionBank: $fileName" }
        require(payload.name.isNotBlank()) { "题库名称不能为空" }

        val requestedId = payload.bankId?.trim().orEmpty()
        val isNew = requestedId.isBlank()
        val targetBankId = if (isNew) UUID.randomUUID().toString() else requestedId
        if (!isNew) require(bankDao.exists(targetBankId)) { "题库不存在: $targetBankId" }

        val existingQuestions = if (isNew) emptyMap() else bankManager.loadQuestions(targetBankId).associateBy { it.dbId }
        val seenExistingIds = mutableSetOf<Long>()
        val duplicateCheck = mutableSetOf<Long>()
        payload.questions.forEachIndexed { index, question ->
            validateQuestion(index, question)
            val dbId = question.dbId?.toLongOrNull()?.takeIf { it > 0 }
            if (dbId != null) {
                require(duplicateCheck.add(dbId)) { "第 ${index + 1} 题重复 dbId: $dbId" }
                require(existingQuestions.containsKey(dbId)) { "第 ${index + 1} 题 dbId 不属于该题库: $dbId" }
            }
        }

        db.runInTransaction {
            if (isNew) {
                bankDao.insert(QuestionBankEntity(targetBankId, payload.name, isBuiltin = false))
            }

            payload.questions.forEach { dto ->
                val dbId = dto.dbId?.toLongOrNull()?.takeIf { it > 0 }
                val question = dto.toQuestion(dbId ?: 0L)
                if (dbId == null) {
                    bankManager.addQuestion(targetBankId, question)
                } else {
                    bankManager.updateQuestion(targetBankId, question)
                    seenExistingIds += dbId
                }
            }

            existingQuestions.keys
                .filterNot { it in seenExistingIds }
                .forEach { bankManager.deleteQuestion(it) }
        }

        exportWorkspace()
        return if (isNew) {
            "已新增题库 ${payload.name} (${payload.questions.size} 题)，bankId=$targetBankId"
        } else {
            "已同步题库 ${payload.name} (${payload.questions.size} 题)"
        }
    }

    private fun applyWrong(): String {
        val payload = gson.fromJson(readText(WRONG_FILE), BridgeWrongFile::class.java)
            ?: error("无法解析 $WRONG_FILE")
        require(payload.schemaVersion == SCHEMA_VERSION) { "不支持的 schemaVersion: ${payload.schemaVersion}" }
        require(payload.kind == "wrongBook") { "文件不是 wrongBook" }

        var explanationUpdates = 0
        var removed = 0
        db.runInTransaction {
            payload.entries.forEachIndexed { index, entry ->
                val questionId = entry.questionDbId.toLongOrNull()
                    ?: error("第 ${index + 1} 条错题的 questionDbId 无效")
                require(questionDao.findById(questionId) != null) { "第 ${index + 1} 条错题对应题目不存在: $questionId" }
                val wrong = wrongDao.findByQuestionId(questionId)
                    ?: error("第 ${index + 1} 条记录已不在错题本: $questionId")

                if (entry.removeFromWrongBook) {
                    wrongDao.deleteByQuestionId(questionId)
                    removed++
                } else {
                    if (wrong.note != entry.note) wrongDao.update(wrong.copy(note = entry.note))
                    entry.aiSolution?.let { solution ->
                        val existing = explanationDao.findByQuestionId(questionId)
                        if (solution.isBlank()) {
                            if (existing != null) explanationDao.deleteByQuestionId(questionId)
                        } else if (existing == null) {
                            explanationDao.insert(
                                CustomExplanationEntity(
                                    id = SnowflakeId.next(),
                                    questionId = questionId,
                                    content = solution
                                )
                            )
                            explanationUpdates++
                        } else if (existing.content != solution) {
                            explanationDao.update(existing.copy(content = solution, timestamp = System.currentTimeMillis()))
                            explanationUpdates++
                        }
                    }
                }
            }
        }

        exportWorkspace()
        return "已同步错题文件：更新 AI 解答 $explanationUpdates 条，移除错题 $removed 条"
    }

    private fun validateQuestion(index: Int, question: BridgeQuestion) {
        require(question.question.isNotBlank()) { "第 ${index + 1} 题缺少题目内容" }
        require(question.options.size >= 2) { "第 ${index + 1} 题至少需要 2 个选项" }
        require(question.options.values.none { it.isBlank() }) { "第 ${index + 1} 题存在空选项" }
        require(question.answer.isNotBlank()) { "第 ${index + 1} 题缺少答案" }
        val validKeys = question.options.keys
        val answerKeys = question.answer.uppercase().map { it.toString() }
        require(answerKeys.all { it in validKeys }) { "第 ${index + 1} 题答案包含无效选项" }
        if (question.type == "single") require(answerKeys.size == 1) { "第 ${index + 1} 题单选答案只能有 1 个选项" }
        if (question.type == "multi") require(answerKeys.size >= 2) { "第 ${index + 1} 题多选答案至少有 2 个选项" }
    }

    private fun writeJson(fileName: String, value: Any) {
        val safeName = requireBridgeFile(fileName)
        val uri = findDownload(safeName) ?: createDownload(safeName)
        resolver.openOutputStream(uri, "wt")?.bufferedWriter()?.use { writer ->
            writer.write(gson.toJson(value))
        } ?: error("无法写入 $safeName")
    }

    private fun readText(fileName: String): String {
        val safeName = requireBridgeFile(fileName)
        val uri = findDownload(safeName) ?: error("文件不存在: $safeName")
        return resolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
            ?: error("无法读取 $safeName")
    }

    private fun findDownload(fileName: String): Uri? {
        val projection = arrayOf(MediaStore.Downloads._ID)
        val selection = "${MediaStore.Downloads.DISPLAY_NAME}=? AND ${MediaStore.Downloads.RELATIVE_PATH}=?"
        val args = arrayOf(fileName, RELATIVE_PATH)
        resolver.query(MediaStore.Downloads.EXTERNAL_CONTENT_URI, projection, selection, args, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                return Uri.withAppendedPath(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cursor.getLong(0).toString())
            }
        }
        return null
    }

    private fun createDownload(fileName: String): Uri {
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, fileName)
            put(MediaStore.Downloads.MIME_TYPE, "application/json")
            put(MediaStore.Downloads.RELATIVE_PATH, RELATIVE_PATH)
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: error("无法创建 $fileName")
        resolver.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
        return uri
    }

    private fun requireBridgeFile(fileName: String): String {
        require(fileName.matches(Regex("[A-Za-z0-9._-]+"))) { "非法文件名: $fileName" }
        return fileName
    }

    private fun bankFileName(bankId: String): String = "bank_${bankId}.json"

    private fun Question.toBridgeQuestion(): BridgeQuestion = BridgeQuestion(
        dbId = dbId.toString(),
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

    private fun BridgeQuestion.toQuestion(dbId: Long): Question = Question(
        tag = tag,
        number = number,
        question = question,
        options = options,
        answer = answer.uppercase(),
        explanation = explanation,
        type = type,
        year = year,
        month = month,
        dbId = dbId
    )

    companion object {
        private const val SCHEMA_VERSION = 1
        private const val MANIFEST_FILE = "manifest.json"
        private const val WRONG_FILE = "wrong_questions.json"
        private const val NEW_BANK_FILE = "bank_new.json"
        private const val STATUS_FILE = "bridge_status.json"
        private val RELATIVE_PATH = "${Environment.DIRECTORY_DOWNLOADS}/LearnHelperCodex/"
    }
}

private data class BridgeQuestion(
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

private data class BridgeBankFile(
    val schemaVersion: Int = 1,
    val kind: String = "questionBank",
    val bankId: String? = null,
    val name: String = "",
    val isBuiltin: Boolean = false,
    val questions: List<BridgeQuestion> = emptyList()
)

private data class BridgeWrongFile(
    val schemaVersion: Int = 1,
    val kind: String = "wrongBook",
    val entries: List<BridgeWrongEntry> = emptyList()
)

private data class BridgeWrongEntry(
    val wrongId: String,
    val questionDbId: String,
    val bankId: String,
    val question: BridgeQuestion,
    val note: String? = null,
    val aiSolution: String? = null,
    val removeFromWrongBook: Boolean = false
)

private data class BridgeBankIndex(
    val bankId: String,
    val name: String,
    val file: String,
    val questionCount: Int,
    val isBuiltin: Boolean
)

private data class BridgeManifest(
    val schemaVersion: Int = 1,
    val exportedAt: Long,
    val bankFiles: List<BridgeBankIndex>,
    val wrongFile: String,
    val newBankTemplate: String
)

private data class BridgeStatus(
    val requestId: String,
    val command: String,
    val ok: Boolean,
    val message: String,
    val timestamp: Long
)
