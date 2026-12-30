package com.kaori.learnhelper.data

import android.content.Context
import android.util.Log
import androidx.room.withTransaction
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.kaori.learnhelper.data.db.AiTaskEntity
import com.kaori.learnhelper.data.db.AiTaskItemEntity
import com.kaori.learnhelper.data.db.AnswerAttemptEntity
import com.kaori.learnhelper.data.db.AppDatabase
import com.kaori.learnhelper.data.db.BankFolderEntity
import com.kaori.learnhelper.data.db.BankRevisionEntity
import com.kaori.learnhelper.data.db.BankStats
import com.kaori.learnhelper.data.db.BookmarkEntity
import com.kaori.learnhelper.data.db.ChatMessageEntity
import com.kaori.learnhelper.data.db.CustomExplanationEntity
import com.kaori.learnhelper.data.db.FlashcardEntity
import com.kaori.learnhelper.data.db.KnowledgePointEntity
import com.kaori.learnhelper.data.db.QuestionBankEntity
import com.kaori.learnhelper.data.db.QuestionEntity
import com.kaori.learnhelper.data.db.QuestionKnowledgePointEntity
import com.kaori.learnhelper.data.db.QuestionNoteEntity
import com.kaori.learnhelper.data.db.QuestionProgressEntity
import com.kaori.learnhelper.data.db.QuizPresetEntity
import com.kaori.learnhelper.data.db.QuizSessionEntity
import com.kaori.learnhelper.data.db.QuizSessionQuestionEntity
import com.kaori.learnhelper.data.db.QuizSummaryEntity
import com.kaori.learnhelper.data.db.ReviewLogEntity
import com.kaori.learnhelper.data.db.ReviewScheduleEntity
import com.kaori.learnhelper.data.db.StudyGoalEntity
import com.kaori.learnhelper.data.db.StudyProfileEntity
import com.kaori.learnhelper.data.db.SyncLogEntity
import com.kaori.learnhelper.data.db.SyncStateEntity
import com.kaori.learnhelper.data.db.WrongAnswerEntity
import com.kaori.learnhelper.domain.FsrsCardState
import com.kaori.learnhelper.domain.FsrsRating
import com.kaori.learnhelper.domain.FsrsScheduler
import com.kaori.learnhelper.domain.FsrsState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import kotlin.math.max
import kotlin.math.min

object StableIds {
    fun uuidFromName(name: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(name.toByteArray(Charsets.UTF_8)).copyOf(16)
        bytes[6] = ((bytes[6].toInt() and 0x0f) or 0x50).toByte()
        bytes[8] = ((bytes[8].toInt() and 0x3f) or 0x80).toByte()
        return bytes.joinToString("") { "%02x".format(it) }
            .let { "${it.substring(0, 8)}-${it.substring(8, 12)}-${it.substring(12, 16)}-${it.substring(16, 20)}-${it.substring(20, 32)}" }
    }

    fun newUuid(): String = UUID.randomUUID().toString()
}

class AppRepository(private val context: Context) {
    private val appContext = context.applicationContext
    private val db: AppDatabase = AppDatabase.getInstance(appContext)
    val prefs = PreferenceManager(appContext)
    private val gson = Gson()

    private val questionDao = db.questionDao()
    private val bankDao = db.bankDao()
    private val folderDao = db.folderDao()
    private val wrongDao = db.wrongAnswerDao()
    private val customExpDao = db.customExplanationDao()
    private val chatDao = db.chatMessageDao()
    private val summaryDao = db.quizSummaryDao()
    private val attemptDao = db.answerAttemptDao()
    private val progressDao = db.progressDao()
    private val reviewScheduleDao = db.reviewScheduleDao()
    private val reviewLogDao = db.reviewLogDao()
    private val sessionDao = db.quizSessionDao()
    private val sessionQuestionDao = db.quizSessionQuestionDao()
    private val presetDao = db.quizPresetDao()
    private val bookmarkDao = db.bookmarkDao()
    private val noteDao = db.noteDao()
    private val flashcardDao = db.flashcardDao()
    private val profileDao = db.profileDao()
    private val goalDao = db.goalDao()
    private val aiTaskDao = db.aiTaskDao()
    private val aiTaskItemDao = db.aiTaskItemDao()
    private val kpDao = db.knowledgePointDao()
    private val qKpDao = db.questionKnowledgePointDao()
    private val revisionDao = db.bankRevisionDao()
    private val syncStateDao = db.syncStateDao()
    private val syncLogDao = db.syncLogDao()

    val importExportManager: ImportExportManager by lazy { ImportExportManager(appContext, this) }
    val backupManager: BackupManager by lazy { BackupManager(appContext, this) }
    val externalSync: ExternalBankSyncManager by lazy { ExternalBankSyncManager(appContext, this) }
    val webDavSync: WebDavSyncManager by lazy { WebDavSyncManager(appContext, this, backupManager) }
    val aiTaskManager: AiBatchManager by lazy { AiBatchManager(appContext, this) }
    val githubSubscriptions: GitHubSubscriptionManager by lazy { GitHubSubscriptionManager(appContext, this) }

    // ==================== Initialization ====================

    suspend fun initialize() {
        withContext(Dispatchers.IO) {
            ensureDefaultProfile()
            ensureBuiltinBanks()
            backfillLegacyHashes()
        }
    }

    private suspend fun ensureDefaultProfile() {
        if (profileDao.findById(AppRepositoryConstants.DEFAULT_PROFILE) == null) {
            profileDao.upsert(
                StudyProfileEntity(
                    id = AppRepositoryConstants.DEFAULT_PROFILE,
                    name = "默认学习档案",
                    isDefault = true
                )
            )
            prefs.activeProfileId = AppRepositoryConstants.DEFAULT_PROFILE
        }
    }

    private suspend fun ensureBuiltinBanks() {
        val manifest = runCatching { QuestionLoader.loadBuiltinManifest(appContext) }.getOrElse {
            Log.e(TAG, "无法读取内置题库索引", it)
            return
        }
        val builtinPrefs = appContext.getSharedPreferences("builtin_banks", Context.MODE_PRIVATE)
        val savedVersion = builtinPrefs.getString("dataset_version", null)
        val existingBanks = bankDao.getAllIncludingDeleted()
        val existingIds = existingBanks.filter { it.isBuiltin && it.deletedAt == null }.map { it.id }.toSet()
        val expectedIds = manifest.banks.map { it.id }.toSet()
        if (savedVersion == manifest.version && existingIds.containsAll(expectedIds)) return

        // Move legacy builtin banks (e.g. the old single system-architect bank) to recycle bin
        // instead of deleting data silently.
        existingBanks.filter { it.isBuiltin && it.id !in expectedIds }.forEach { legacy ->
            bankDao.update(legacy.copy(isBuiltin = false, deletedAt = System.currentTimeMillis()))
        }
        manifest.banks.forEach { entry ->
            val incoming = QuestionLoader.loadFromAssetFile(appContext, entry.file)
            reconcileBankInternal(
                bankId = entry.id,
                bankName = entry.name,
                incoming = incoming,
                isBuiltin = true,
                sourceUrl = manifest.source,
                reason = "内置题库更新 ${manifest.version}",
                archiveMissing = true,
                strategy = ImportStrategy.MERGE
            )
        }
        builtinPrefs.edit().putString("dataset_version", manifest.version).apply()
    }

    private suspend fun backfillLegacyHashes() {
        val all = questionDao.getAllIncludingArchived()
        val updates = mutableListOf<QuestionEntity>()
        all.forEach { entity ->
            val q = entity.toQuestion()
            val correctHash = QuestionHashing.contentHash(q)
            var desired = entity
            if (entity.contentHash.isBlank() || entity.contentHash.startsWith("legacy:")) {
                desired = desired.copy(contentHash = correctHash)
            }
            if (entity.uuid.isBlank()) {
                desired = desired.copy(uuid = StableIds.uuidFromName("${entity.bankId}:${entity.stringId}:${desired.contentHash}"))
            }
            if (desired != entity) updates += desired
        }
        if (updates.isNotEmpty()) questionDao.updateAll(updates)
    }

    // ==================== Mappers ====================

    internal fun QuestionEntity.toQuestion(): Question {
        val optionsType = object : TypeToken<Map<String, String>>() {}.type
        val opts: Map<String, String> = try {
            gson.fromJson(optionsJson, optionsType) ?: emptyMap()
        } catch (_: Exception) { emptyMap() }
        val tags: List<String> = try {
            tagsJson?.let { gson.fromJson<List<String>>(it, object : TypeToken<List<String>>() {}.type) } ?: emptyList()
        } catch (_: Exception) { emptyList() }
        val kps: List<String> = try {
            knowledgePointsJson?.let { gson.fromJson<List<String>>(it, object : TypeToken<List<String>>() {}.type) } ?: emptyList()
        } catch (_: Exception) { emptyList() }
        return Question(
            tag = tag,
            number = number,
            question = questionText,
            options = opts,
            answer = answer,
            explanation = explanation,
            type = type,
            year = year,
            month = month,
            dbId = id,
            uuid = uuid,
            contentHash = contentHash,
            difficulty = difficulty,
            tags = tags,
            knowledgePoints = kps,
            source = source,
            reference = reference,
            score = score,
            groupId = groupId,
            extraJson = extraJson,
            isArchived = isArchived,
            isUserEdited = isUserEdited,
            conflictUpstreamJson = conflictUpstreamJson,
            sortOrder = sortOrder,
            deletedAt = deletedAt,
            mediaJson = mediaJson,
            bankId = bankId
        )
    }

    internal fun Question.toEntity(
        bankId: String,
        existingId: Long = 0L,
        existingUuid: String = "",
        isUserEdited: Boolean = this.isUserEdited
    ): QuestionEntity {
        val computedHash = contentHash.ifBlank { QuestionHashing.contentHash(this) }
        val desiredUuid = existingUuid.ifBlank {
            uuid.ifBlank {
                StableIds.uuidFromName("$bankId:${this.id}:$computedHash")
            }
        }
        return QuestionEntity(
            id = if (existingId > 0) existingId else if (dbId > 0) dbId else SnowflakeId.next(),
            bankId = bankId,
            stringId = this.id,
            tag = tag,
            number = number,
            questionText = question,
            optionsJson = gson.toJson(options),
            answer = answer,
            explanation = explanation,
            type = QuestionType.normalize(type),
            year = year,
            month = month,
            uuid = desiredUuid,
            contentHash = computedHash,
            difficulty = difficulty.coerceIn(1, 5),
            tagsJson = gson.toJson(tags.distinct()),
            knowledgePointsJson = gson.toJson(knowledgePoints.distinct()),
            source = source,
            reference = reference,
            score = score.coerceAtLeast(0f),
            groupId = groupId,
            extraJson = extraJson,
            isArchived = isArchived,
            isUserEdited = isUserEdited,
            conflictUpstreamJson = conflictUpstreamJson,
            sortOrder = sortOrder,
            deletedAt = deletedAt,
            mediaJson = mediaJson
        )
    }

    private fun QuestionBankEntity.toBank(count: Int, multi: Int) = QuestionBank(
        id = id,
        name = name,
        questionCount = count,
        hasMultiChoice = multi > 0,
        isBuiltin = isBuiltin,
        folderId = folderId,
        sortOrder = sortOrder,
        lastUsedAt = lastUsedAt,
        deletedAt = deletedAt,
        sourceUrl = sourceUrl,
        etag = etag,
        remoteVersion = remoteVersion,
        description = description,
        updatedAt = updatedAt
    )

    // ==================== Banks ====================

    suspend fun getBanks(includeDeleted: Boolean = false): List<QuestionBank> {
        val entities = if (includeDeleted) bankDao.getAllIncludingDeleted() else bankDao.getAll()
        val stats = questionDao.getBankStats().associateBy { it.bankId }
        return entities.map { e ->
            val s = stats[e.id]
            e.toBank(s?.questionCount ?: 0, s?.multiCount ?: 0)
        }
    }

    suspend fun getBank(bankId: String): QuestionBank? {
        val e = bankDao.findById(bankId) ?: return null
        val s = questionDao.getBankStats().find { it.bankId == bankId }
        return e.toBank(s?.questionCount ?: 0, s?.multiCount ?: 0)
    }

    suspend fun createBank(name: String, folderId: String? = null, isBuiltin: Boolean = false, id: String = StableIds.newUuid()): String {
        val now = System.currentTimeMillis()
        bankDao.insert(QuestionBankEntity(id = id, name = name, isBuiltin = isBuiltin, folderId = folderId, createdAt = now, updatedAt = now))
        return id
    }

    suspend fun renameBank(bankId: String, name: String) {
        val bank = bankDao.findById(bankId) ?: return
        bankDao.update(bank.copy(name = name, updatedAt = System.currentTimeMillis()))
    }

    suspend fun moveBankToFolder(bankId: String, folderId: String?) {
        val bank = bankDao.findById(bankId) ?: return
        bankDao.update(bank.copy(folderId = folderId, updatedAt = System.currentTimeMillis()))
    }

    suspend fun reorderBanks(ordered: List<String>) {
        val now = System.currentTimeMillis()
        ordered.forEachIndexed { index, id ->
            bankDao.findById(id)?.let { bankDao.update(it.copy(sortOrder = index, updatedAt = now)) }
        }
    }

    suspend fun touchBankUsed(bankId: String) = bankDao.touchLastUsed(bankId)

    suspend fun softDeleteBank(bankId: String) {
        val bank = bankDao.findById(bankId) ?: return
        if (bank.isBuiltin) return
        val now = System.currentTimeMillis()
        bankDao.softDeleteById(bankId, now)
        questionDao.getByBankIncludingDeleted(bankId).forEach { q ->
            if (q.deletedAt == null) questionDao.softDeleteById(q.id, now)
        }
    }

    suspend fun restoreBank(bankId: String) {
        bankDao.restoreById(bankId)
        questionDao.getByBankIncludingDeleted(bankId).forEach { q ->
            questionDao.restoreById(q.id)
        }
    }

    suspend fun purgeBank(bankId: String) {
        db.withTransaction {
            val questions = questionDao.getByBankIncludingDeleted(bankId)
            questions.forEach { deleteQuestionPermanentlyInternal(it.id) }
            bankDao.deleteById(bankId)
        }
    }

    suspend fun copyBank(sourceBankId: String, newName: String, targetFolderId: String? = null): String? {
        val source = bankDao.findById(sourceBankId) ?: return null
        val questions = questionDao.getByBankIncludingArchived(sourceBankId).filter { it.deletedAt == null }
        val newId = StableIds.newUuid()
        val now = System.currentTimeMillis()
        db.withTransaction {
            bankDao.insert(
                QuestionBankEntity(
                    id = newId,
                    name = newName,
                    isBuiltin = false,
                    folderId = targetFolderId ?: source.folderId,
                    createdAt = now,
                    updatedAt = now,
                    description = source.description
                )
            )
            questionDao.insertAll(
                questions.map { q ->
                    q.copy(id = SnowflakeId.next(), bankId = newId, uuid = StableIds.newUuid(), stringId = q.stringId)
                }
            )
        }
        return newId
    }

    suspend fun mergeBanks(bankIds: List<String>, targetName: String): String? {
        if (bankIds.size < 2) return bankIds.firstOrNull()
        val targetId = bankIds.first()
        val now = System.currentTimeMillis()
        db.withTransaction {
            val targetBank = bankDao.findById(targetId) ?: return@withTransaction
            bankDao.update(targetBank.copy(name = targetName, updatedAt = now))
            bankIds.drop(1).forEach { sourceId ->
                val sourceBank = bankDao.findById(sourceId) ?: return@forEach
                if (sourceBank.isBuiltin) return@forEach
                val questions = questionDao.getByBankIncludingDeleted(sourceId)
                questions.forEach { q ->
                    val moved = q.copy(bankId = targetId, id = SnowflakeId.next())
                    questionDao.insert(moved)
                    questionDao.deleteById(q.id)
                }
                bankDao.deleteById(sourceId)
            }
        }
        return targetId
    }

    suspend fun splitBank(sourceBankId: String, newBankName: String, questionIds: Set<Long>): String? {
        val source = bankDao.findById(sourceBankId) ?: return null
        val newId = StableIds.newUuid()
        val now = System.currentTimeMillis()
        db.withTransaction {
            bankDao.insert(QuestionBankEntity(id = newId, name = newBankName, folderId = source.folderId, createdAt = now, updatedAt = now))
            questionDao.getByBankIncludingDeleted(sourceBankId).filter { it.id in questionIds }.forEach { q ->
                questionDao.update(q.copy(bankId = newId))
            }
        }
        return newId
    }

    suspend fun getDeletedBanks(): List<QuestionBank> {
        val stats = questionDao.getBankStats().associateBy { it.bankId }
        return bankDao.getDeleted().map { e ->
            val s = stats[e.id]
            e.toBank(s?.questionCount ?: 0, s?.multiCount ?: 0)
        }
    }

    // ==================== Folders ====================

    suspend fun getFolders(): List<BankFolderEntity> = folderDao.getAll()

    suspend fun createFolder(name: String, parentId: String? = null): String {
        val id = StableIds.newUuid()
        folderDao.upsert(BankFolderEntity(id = id, name = name, parentId = parentId))
        return id
    }

    suspend fun renameFolder(id: String, name: String) {
        folderDao.findById(id)?.let { folderDao.update(it.copy(name = name)) }
    }

    suspend fun deleteFolder(id: String) {
        bankDao.getByFolder(id).forEach { bankDao.update(it.copy(folderId = null)) }
        folderDao.getAll().filter { it.parentId == id }.forEach { folderDao.update(it.copy(parentId = null)) }
        folderDao.deleteById(id)
    }

    // ==================== Questions ====================

    suspend fun loadQuestions(bankId: String, includeArchived: Boolean = false): List<Question> {
        val entities = if (includeArchived) questionDao.getByBankIncludingArchived(bankId) else questionDao.getByBank(bankId)
        return entities.map { it.toQuestion() }
    }

    suspend fun loadAllQuestions(includeArchived: Boolean = false): List<Question> {
        val entities = if (includeArchived) questionDao.getAllIncludingArchived() else questionDao.getAllActive()
        return entities.map { it.toQuestion() }
    }

    suspend fun loadQuestionsByIds(ids: List<Long>): List<Question> {
        if (ids.isEmpty()) return emptyList()
        val map = questionDao.findByIds(ids).associateBy { it.id }
        return ids.mapNotNull { map[it]?.toQuestion() }
    }

    suspend fun getQuestion(id: Long): Question? = questionDao.findById(id)?.toQuestion()

    suspend fun loadQuestionsPaged(bankId: String?, limit: Int, offset: Int): List<Question> {
        val entities = if (bankId == null) questionDao.getPaged(limit, offset)
        else questionDao.getByBankPaged(bankId, limit, offset)
        return entities.map { it.toQuestion() }
    }

    suspend fun searchQuestions(bankId: String?, query: String, limit: Int = 100): List<Question> {
        val safe = query.trim()
        if (safe.isEmpty()) {
            return if (bankId != null) loadQuestions(bankId).take(limit) else loadAllQuestions().take(limit)
        }
        val results = if (bankId != null) questionDao.searchInBank(bankId, safe)
        else questionDao.searchGlobal(safe, limit, 0)
        return results.map { it.toQuestion() }
    }

    suspend fun searchQuestionsAdvanced(query: String, regex: Boolean, filters: QuizFilter): List<Question> {
        val candidates = selectCandidatesByFilters(filters)
        if (query.isBlank()) return candidates
        if (regex) {
            val pattern = runCatching { Regex(query, RegexOption.IGNORE_CASE) }.getOrNull()
                ?: return emptyList()
            return candidates.filter { q ->
                pattern.containsMatchIn(q.question) ||
                    q.options.values.any { pattern.containsMatchIn(it) } ||
                    pattern.containsMatchIn(q.explanationText) ||
                    pattern.containsMatchIn(q.displayTag)
            }
        }
        val terms = query.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
        return candidates.filter { q ->
            val haystack = buildString {
                append(q.question).append(' ').append(q.displayTag).append(' ')
                append(q.options.values.joinToString(" ")).append(' ').append(q.explanationText).append(' ')
                append(q.tags.joinToString(" ")).append(' ').append(q.knowledgePoints.joinToString(" "))
            }.lowercase()
            terms.all { haystack.contains(it.lowercase()) }
        }
    }

    suspend fun saveQuestion(bankId: String, question: Question): Long {
        val existing = if (question.dbId > 0) questionDao.findById(question.dbId) else null
        val now = System.currentTimeMillis()
        val entity = question.toEntity(
            bankId = bankId,
            existingId = existing?.id ?: 0L,
            existingUuid = existing?.uuid ?: question.uuid,
            isUserEdited = existing != null
        )
        val savedId = if (existing == null) {
            val id = questionDao.insert(entity)
            val saved = entity.copy(id = id)
            syncKnowledgePointsForQuestion(saved)
            id
        } else {
            questionDao.update(entity)
            syncKnowledgePointsForQuestion(entity)
            existing.id
        }
        bankDao.findById(bankId)?.let { bankDao.update(it.copy(updatedAt = now)) }
        return savedId
    }

    private suspend fun syncKnowledgePointsForQuestion(entity: QuestionEntity) {
        qKpDao.deleteByQuestion(entity.uuid)
        val kps = entity.toQuestion().knowledgePoints
        val links = mutableListOf<QuestionKnowledgePointEntity>()
        kps.forEach { name ->
            val trimmed = name.trim()
            if (trimmed.isEmpty()) return@forEach
            val existing = kpDao.findByName(trimmed)
            val kp = existing ?: KnowledgePointEntity(
                id = StableIds.uuidFromName("kp:$trimmed"),
                name = trimmed
            ).also { kpDao.upsert(it) }
            links += QuestionKnowledgePointEntity(entity.uuid, kp.id)
        }
        if (links.isNotEmpty()) qKpDao.insertAll(links)
    }

    suspend fun deleteQuestion(questionDbId: Long, permanent: Boolean = false) {
        val bankId = questionDao.findBankById(questionDbId)
        if (permanent) {
            deleteQuestionPermanentlyInternal(questionDbId)
        } else {
            questionDao.softDeleteById(questionDbId)
        }
        bankId?.let { id -> bankDao.findById(id)?.let { bankDao.update(it.copy(updatedAt = System.currentTimeMillis())) } }
    }

    private suspend fun deleteQuestionPermanentlyInternal(questionDbId: Long) {
        val q = questionDao.findById(questionDbId)
        chatDao.deleteByQuestion(questionDbId)
        wrongDao.deleteByQuestionId(questionDbId)
        customExpDao.deleteByQuestionId(questionDbId)
        bookmarkDao.delete(questionDbId)
        noteDao.getAll().filter { it.questionId == questionDbId }.forEach { noteDao.deleteById(it.id) }
        attemptDao.deleteByQuestion(questionDbId)
        progressDao.deleteByQuestion(questionDbId)
        reviewScheduleDao.deleteByQuestion(questionDbId)
        reviewLogDao.deleteByQuestion(questionDbId)
        q?.let {
            qKpDao.deleteByQuestion(it.uuid)
            flashcardDao.deleteByQuestion(questionDbId)
        }
        questionDao.deleteById(questionDbId)
    }

    suspend fun getDeletedQuestions(): List<Question> = questionDao.getDeleted().map { it.toQuestion() }

    suspend fun restoreQuestion(id: Long) = questionDao.restoreById(id)

    suspend fun purgeDeletedQuestions(before: Long) = questionDao.purgeDeletedBefore(before)

    suspend fun moveQuestion(questionDbId: Long, targetBankId: String) {
        val q = questionDao.findById(questionDbId) ?: return
        val oldBank = q.bankId
        val now = System.currentTimeMillis()
        questionDao.update(q.copy(bankId = targetBankId, isUserEdited = true))
        bankDao.findById(oldBank)?.let { bankDao.update(it.copy(updatedAt = now)) }
        bankDao.findById(targetBankId)?.let { bankDao.update(it.copy(updatedAt = now)) }
    }

    suspend fun copyQuestion(questionDbId: Long, targetBankId: String): Long? {
        val q = questionDao.findById(questionDbId) ?: return null
        val copy = q.copy(
            id = SnowflakeId.next(),
            bankId = targetBankId,
            uuid = StableIds.newUuid(),
            stringId = q.stringId + "_copy_" + (System.currentTimeMillis() % 10000)
        )
        return questionDao.insert(copy)
    }

    suspend fun updateQuestions(ids: List<Long>, transform: (Question) -> Question) {
        val entities = questionDao.findByIds(ids)
        val updated = entities.mapNotNull { entity ->
            val q = transform(entity.toQuestion())
            q.toEntity(
                bankId = entity.bankId,
                existingId = entity.id,
                existingUuid = entity.uuid,
                isUserEdited = true
            ).copy(deletedAt = entity.deletedAt)
        }
        questionDao.updateAll(updated)
        updated.forEach { syncKnowledgePointsForQuestion(it) }
        val now = System.currentTimeMillis()
        updated.map { it.bankId }.distinct().forEach { bid ->
            bankDao.findById(bid)?.let { bankDao.update(it.copy(updatedAt = now)) }
        }
    }

    suspend fun getRelatedDataCount(questionDbId: Long): RelatedDataCount {
        val q = questionDao.findById(questionDbId)
        return RelatedDataCount(
            chatCount = chatDao.countByQuestion(questionDbId),
            wrongCount = wrongDao.countByQuestionId(questionDbId),
            explanationCount = customExpDao.countByQuestionId(questionDbId),
            bookmarkCount = if (bookmarkDao.exists(questionDbId)) 1 else 0,
            noteCount = noteDao.getByQuestion(questionDbId).size,
            attemptCount = attemptDao.getByQuestion(questionDbId).size
        )
    }

    suspend fun findBankIdForQuestion(questionDbId: Long): String? = questionDao.findBankById(questionDbId)

    // ==================== Reconciliation / builtin incremental update / revisions ====================

    data class BankSnapshot(
        val bankName: String,
        val isBuiltin: Boolean,
        val sourceUrl: String? = null,
        val questions: List<Question> = emptyList()
    )

    suspend fun reconcileBankInternal(
        bankId: String,
        bankName: String,
        incoming: List<Question>,
        isBuiltin: Boolean,
        sourceUrl: String?,
        reason: String,
        archiveMissing: Boolean,
        strategy: ImportStrategy
    ): ImportResult {
        var added = 0
        var updated = 0
        var skipped = 0
        var archived = 0
        val errors = mutableListOf<String>()
        val now = System.currentTimeMillis()

        db.withTransaction {
            val existingBank = bankDao.findById(bankId)
            val existingQuestions = questionDao.getByBankIncludingDeleted(bankId)
            if (existingQuestions.isNotEmpty()) {
                saveRevisionInternal(
                    bankId = bankId,
                    reason = reason,
                    snapshot = BankSnapshot(
                        bankName = existingBank?.name ?: bankName,
                        isBuiltin = existingBank?.isBuiltin ?: isBuiltin,
                        sourceUrl = existingBank?.sourceUrl ?: sourceUrl,
                        questions = existingQuestions.map { it.toQuestion() }
                    )
                )
            }

            if (existingBank == null) {
                bankDao.insert(
                    QuestionBankEntity(
                        id = bankId,
                        name = bankName,
                        isBuiltin = isBuiltin,
                        sourceUrl = sourceUrl,
                        createdAt = now,
                        updatedAt = now
                    )
                )
            } else {
                bankDao.update(
                    existingBank.copy(
                        name = bankName.ifBlank { existingBank.name },
                        isBuiltin = existingBank.isBuiltin || isBuiltin,
                        sourceUrl = sourceUrl ?: existingBank.sourceUrl,
                        updatedAt = now
                    )
                )
            }

            val byUuid = existingQuestions.filter { it.uuid.isNotBlank() }.associateBy { it.uuid }.toMutableMap()
            val byStringId = existingQuestions.associateBy { it.stringId }.toMutableMap()
            val byHash = existingQuestions.filter { it.contentHash.isNotBlank() }.associateBy { it.contentHash }.toMutableMap()
            val usedIds = mutableSetOf<Long>()

            incoming.forEachIndexed { index, raw ->
                val normalized = raw.copy(
                    type = QuestionType.normalize(raw.type),
                    uuid = raw.uuid.ifBlank {
                        if (isBuiltin) StableIds.uuidFromName("builtin:$bankId:${raw.id}")
                        else StableIds.uuidFromName("$bankId:${raw.id}:${QuestionHashing.contentHash(raw)}")
                    },
                    contentHash = raw.contentHash.ifBlank { QuestionHashing.contentHash(raw) }
                )
                val validation = QuestionValidator.validate(normalized)
                if (validation.isNotEmpty() && normalized.resolvedType !in listOf(QuestionType.SHORT)) {
                    // Keep medical data with incomplete non-critical options but report issues.
                    if (normalized.question.isBlank() || normalized.answer.isBlank()) {
                        errors += "第 ${index + 1} 题无效: ${validation.joinToString("、")}"
                        skipped++
                        return@forEachIndexed
                    }
                }
                val matched = byUuid[normalized.uuid]
                    ?: byStringId[normalized.id]?.takeIf { it.id !in usedIds }
                    ?: byHash[normalized.contentHash]?.takeIf { it.id !in usedIds }
                if (matched != null) {
                    usedIds += matched.id
                    if (strategy == ImportStrategy.APPEND && normalized.contentHash == matched.contentHash) {
                        skipped++
                        return@forEachIndexed
                    }
                    val desiredFields = normalized.copy(
                        dbId = matched.id,
                        uuid = matched.uuid.ifBlank { normalized.uuid },
                        contentHash = normalized.contentHash,
                        isArchived = false,
                        deletedAt = null,
                        isUserEdited = matched.isUserEdited
                    )
                    val changed = matched.toQuestion().copy(
                        uuid = matched.uuid,
                        contentHash = matched.contentHash,
                        dbId = matched.id,
                        isUserEdited = matched.isUserEdited,
                        conflictUpstreamJson = matched.conflictUpstreamJson,
                        deletedAt = matched.deletedAt
                    ) != desiredFields.copy(
                        conflictUpstreamJson = matched.conflictUpstreamJson,
                        isUserEdited = matched.isUserEdited
                    )
                    val contentChanged = matched.contentHash != normalized.contentHash ||
                        matched.questionText != normalized.question ||
                        matched.optionsJson != gson.toJson(normalized.options) ||
                        matched.answer != normalized.answer ||
                        matched.explanation != normalized.explanation
                    if (matched.isUserEdited && contentChanged && strategy == ImportStrategy.MERGE) {
                        val conflictEntity = matched.copy(
                            conflictUpstreamJson = gson.toJson(normalized),
                            deletedAt = null
                        )
                        questionDao.update(conflictEntity)
                        updated++
                    } else if (changed || contentChanged || matched.deletedAt != null || matched.isArchived) {
                        questionDao.update(desiredFields.toEntity(bankId = bankId, existingId = matched.id, existingUuid = matched.uuid, isUserEdited = matched.isUserEdited))
                        updated++
                    } else {
                        skipped++
                    }
                } else {
                    val entity = normalized.toEntity(bankId = bankId, existingId = 0L, isUserEdited = false)
                    questionDao.insert(entity)
                    syncKnowledgePointsForQuestion(entity)
                    added++
                }
            }

            val incomingUuids = incoming.map { raw ->
                raw.uuid.ifBlank {
                    if (isBuiltin) StableIds.uuidFromName("builtin:$bankId:${raw.id}")
                    else StableIds.uuidFromName("$bankId:${raw.id}:${QuestionHashing.contentHash(raw)}")
                }
            }.toSet()
            val remaining = existingQuestions.filter { it.id !in usedIds && it.uuid !in incomingUuids && it.stringId !in incoming.map { q -> q.id }.toSet() }
            remaining.forEach { old ->
                if (old.deletedAt == null && !old.isArchived) {
                    if (archiveMissing) {
                        questionDao.update(old.copy(isArchived = true))
                        archived++
                    } else if (strategy == ImportStrategy.OVERWRITE) {
                        questionDao.softDeleteById(old.id, now)
                        archived++
                    }
                }
            }
        }
        return ImportResult(bankId, bankName, added, updated, skipped, archived, errors)
    }

    suspend fun importBankFromQuestions(
        bankName: String,
        questions: List<Question>,
        strategy: ImportStrategy = ImportStrategy.MERGE,
        bankId: String? = null,
        sourceUrl: String? = null,
        archiveMissing: Boolean = strategy == ImportStrategy.OVERWRITE
    ): ImportResult {
        val targetId = bankId ?: StableIds.newUuid()
        return reconcileBankInternal(
            bankId = targetId,
            bankName = bankName.trim().ifBlank { "导入题库" },
            incoming = questions,
            isBuiltin = false,
            sourceUrl = sourceUrl,
            reason = "导入题库: $bankName",
            archiveMissing = archiveMissing,
            strategy = strategy
        )
    }

    suspend fun getConflicts(bankId: String): List<ConflictItem> {
        return questionDao.getByBankIncludingArchived(bankId)
            .filter { !it.conflictUpstreamJson.isNullOrBlank() }
            .mapNotNull { e ->
                val upstream = runCatching { gson.fromJson(e.conflictUpstreamJson, Question::class.java) }.getOrNull() ?: return@mapNotNull null
                ConflictItem(question = e.toQuestion(), upstream = upstream)
            }
    }

    suspend fun resolveConflictKeepLocal(questionDbId: Long) {
        val q = questionDao.findById(questionDbId) ?: return
        questionDao.update(q.copy(conflictUpstreamJson = null, isUserEdited = true))
    }

    suspend fun resolveConflictAcceptUpstream(questionDbId: Long) {
        val q = questionDao.findById(questionDbId) ?: return
        val upstream = runCatching { gson.fromJson(q.conflictUpstreamJson, Question::class.java) }.getOrNull() ?: return
        val updated = upstream.toEntity(
            bankId = q.bankId,
            existingId = q.id,
            existingUuid = q.uuid,
            isUserEdited = false
        ).copy(conflictUpstreamJson = null)
        questionDao.update(updated)
        syncKnowledgePointsForQuestion(updated)
    }

    private suspend fun saveRevisionInternal(bankId: String, reason: String, snapshot: BankSnapshot) {
        val existing = revisionDao.getByBank(bankId)
        val nextRevision = (existing.maxOfOrNull { it.revision } ?: 0) + 1
        revisionDao.insert(
            BankRevisionEntity(
                bankId = bankId,
                revision = nextRevision,
                reason = reason,
                snapshotJson = gson.toJson(snapshot)
            )
        )
    }

    suspend fun getBankRevisions(bankId: String): List<BankRevisionInfo> {
        return revisionDao.getByBank(bankId).map { rev ->
            val snapshot = runCatching { gson.fromJson(rev.snapshotJson, BankSnapshot::class.java) }.getOrNull()
            BankRevisionInfo(
                id = rev.id,
                bankId = rev.bankId,
                revision = rev.revision,
                reason = rev.reason,
                createdAt = rev.createdAt,
                rolledBack = rev.rolledBack,
                questionCount = snapshot?.questions?.size ?: 0
            )
        }
    }

    suspend fun rollbackBankRevision(revisionId: Long): ImportResult {
        val rev = revisionDao.getById(revisionId) ?: return ImportResult(null, "", 0, 0, 0, 0, listOf("版本不存在"))
        val snapshot = runCatching { gson.fromJson(rev.snapshotJson, BankSnapshot::class.java) }.getOrNull()
            ?: return ImportResult(rev.bankId, "", 0, 0, 0, 0, listOf("版本快照损坏"))
        val result = reconcileBankInternal(
            bankId = rev.bankId,
            bankName = snapshot.bankName,
            incoming = snapshot.questions,
            isBuiltin = snapshot.isBuiltin,
            sourceUrl = snapshot.sourceUrl,
            reason = "回滚到版本 ${rev.revision}",
            archiveMissing = true,
            strategy = ImportStrategy.MERGE
        )
        revisionDao.setRolledBack(rev.id, true)
        return result
    }

    // ==================== Selection / Quiz sessions ====================

    private suspend fun selectCandidatesByFilters(filter: QuizFilter): List<Question> {
        val all = loadAllQuestions()
        val bankFilter = filter.bankIds.toSet()
        val progressList = progressDao.getAll(prefs.activeProfileId).associateBy { it.questionId }
        val schedules = reviewScheduleDao.getAll(prefs.activeProfileId).associateBy { it.questionId }
        val wrongIds = wrongDao.getActive().map { it.questionId }.toSet()
        val bookmarkIds = bookmarkDao.getAll().map { it.questionId }.toSet()
        val now = System.currentTimeMillis()

        return all.filter { q ->
            if (bankFilter.isNotEmpty() && q.bankId !in bankFilter && AppRepositoryConstants.MIXED_ID !in bankFilter) return@filter false
            if (filter.tags.isNotEmpty() && q.allTags.none { it in filter.tags }) return@filter false
            if (filter.knowledgePoints.isNotEmpty() && q.knowledgePoints.none { it in filter.knowledgePoints }) return@filter false
            if (filter.types.isNotEmpty() && q.resolvedType !in filter.types) return@filter false
            if (filter.difficulties.isNotEmpty() && q.difficulty !in filter.difficulties) return@filter false
            if (filter.years.isNotEmpty() && (q.year ?: "") !in filter.years) return@filter false
            if (filter.bookmarkedOnly && q.dbId !in bookmarkIds) return@filter false
            val p = progressList[q.dbId]
            val s = schedules[q.dbId]
            if (filter.statuses.isNotEmpty()) {
                val ok = filter.statuses.any { status ->
                    when (status) {
                        "new" -> p == null || p.totalAttempts == 0
                        "learning" -> p?.status == "learning" || p?.status == "relearning"
                        "mastered" -> p?.status == "mastered"
                        "wrong" -> q.dbId in wrongIds || (p?.wrongCount ?: 0) > 0
                        "done" -> (p?.totalAttempts ?: 0) > 0
                        "due" -> s != null && s.reps > 0 && s.dueAt <= now
                        "bookmarked" -> q.dbId in bookmarkIds
                        else -> true
                    }
                }
                if (!ok) return@filter false
            }
            if (filter.maxAccuracy != null && p != null && p.totalAttempts > 0) {
                val acc = p.correctAttempts.toFloat() / p.totalAttempts
                if (acc > filter.maxAccuracy) return@filter false
            }
            if (filter.minWrongCount != null && (p?.wrongCount ?: 0) < filter.minWrongCount) return@filter false
            if (filter.answeredSince != null && (p?.lastAnsweredAt ?: 0L) < filter.answeredSince) return@filter false
            true
        }
    }

    suspend fun selectQuestions(config: QuizConfig, profileId: String = prefs.activeProfileId, now: Long = System.currentTimeMillis()): List<Question> {
        val filtered = selectCandidatesByFilters(config.filter)
        val progressMap = progressDao.getAll(profileId).associateBy { it.questionId }
        val scheduleMap = reviewScheduleDao.getAll(profileId).associateBy { it.questionId }
        val wrongMap = wrongDao.getAll().associateBy { it.questionId }
        val bookmarkSet = bookmarkDao.getAll().map { it.questionId }.toSet()
        val seed = config.seed ?: System.currentTimeMillis()
        val random = kotlin.random.Random(seed)

        var list: List<Question> = when (config.mode) {
            QuizMode.WRONG_REVIEW -> filtered.filter { it.dbId in wrongMap.values.filter { w -> !w.archived }.map { w -> w.questionId }.toSet() }
                .sortedByDescending { wrongMap[it.dbId]?.lastWrongAt ?: it.dbId }
            QuizMode.SMART_REVIEW -> {
                val dueIds = scheduleMap.values.filter { it.reps > 0 && it.dueAt <= now }.sortedBy { it.dueAt }.map { it.questionId }.toSet()
                filtered.filter { it.dbId in dueIds }.sortedBy { scheduleMap[it.dbId]?.dueAt ?: Long.MAX_VALUE }
                    .let { due ->
                        if (due.isNotEmpty()) due
                        else {
                            val newLimit = prefs.dailyNewLimit
                            filtered.filter { (progressMap[it.dbId]?.totalAttempts ?: 0) == 0 }.take(newLimit)
                        }
                    }
            }
            QuizMode.WEAK_REINFORCE -> filtered.sortedWith(
                compareBy<Question> { progressMap[it.dbId]?.mastery ?: 0f }
                    .thenByDescending { progressMap[it.dbId]?.wrongCount ?: 0 }
            )
            QuizMode.HIGH_FREQ_WRONG -> filtered.sortedByDescending { p ->
                wrongMap[p.dbId]?.wrongCount ?: progressMap[p.dbId]?.wrongCount ?: 0
            }.filter { (wrongMap[it.dbId]?.wrongCount ?: progressMap[it.dbId]?.wrongCount ?: 0) > 0 }
            QuizMode.BOOKMARK -> filtered.filter { it.dbId in bookmarkSet }
            QuizMode.UNSEEN -> filtered.filter { (progressMap[it.dbId]?.totalAttempts ?: 0) == 0 }
            QuizMode.DAILY_CHALLENGE -> {
                val daySeed = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date(now)).toLong() + profileId.hashCode()
                val dailyRandom = kotlin.random.Random(daySeed)
                val pool = filtered
                val weak = filtered.sortedBy { progressMap[it.dbId]?.mastery ?: 0f }.take(5)
                val rest = (pool - weak.toSet()).shuffled(dailyRandom)
                (weak.shuffled(dailyRandom).take(5) + rest).distinctBy { it.dbId }.take(10)
            }
            QuizMode.QUICK -> filtered.shuffled(random).take(10)
            else -> filtered
        }

        val strategy = config.strategy.ifBlank { if (config.random) "random" else "sequential" }
        list = when (strategy) {
            "random" -> list.shuffled(random)
            "weak" -> list.sortedBy { progressMap[it.dbId]?.mastery ?: 0f }
            "wrong_count" -> list.sortedByDescending { progressMap[it.dbId]?.wrongCount ?: 0 }
            "due" -> list.sortedBy { scheduleMap[it.dbId]?.dueAt ?: Long.MAX_VALUE }
            else -> list.sortedWith(compareBy({ it.bankId ?: "" }, { it.sortOrder }, { it.number }))
        }
        if (config.random && strategy == "sequential" && config.mode !in listOf(QuizMode.WRONG_REVIEW, QuizMode.SMART_REVIEW)) {
            list = list.shuffled(random)
        }
        val limit = config.filter.limit.takeIf { it > 0 } ?: when (config.mode) {
            QuizMode.QUICK -> 10
            QuizMode.DAILY_CHALLENGE -> 10
            else -> 0
        }
        if (limit > 0) list = list.take(limit)
        return list
    }

    suspend fun createSession(
        name: String,
        config: QuizConfig,
        questions: List<Question>,
        profileId: String = prefs.activeProfileId
    ): SessionBundle? {
        if (questions.isEmpty()) return null
        val now = System.currentTimeMillis()
        val sessionId = "ses_" + StableIds.newUuid()
        val seed = config.seed ?: now
        val session = QuizSessionEntity(
            id = sessionId,
            name = name.ifBlank { QuizMode.label(config.mode) },
            bankIdsJson = gson.toJson(config.filter.bankIds),
            mode = config.mode,
            presetId = null,
            isExam = config.isExam,
            randomSeed = seed,
            currentIndex = 0,
            startedAt = now,
            updatedAt = now,
            durationLimitSec = config.durationLimitSec,
            status = "active",
            profileId = profileId,
            settingsJson = gson.toJson(config),
            filterJson = gson.toJson(config.filter)
        )
        val items = questions.mapIndexed { index, q ->
            QuizSessionQuestionEntity(
                sessionId = sessionId,
                questionId = q.dbId,
                questionUuid = q.uuid,
                orderIndex = index
            )
        }
        db.withTransaction {
            sessionDao.upsert(session)
            sessionQuestionDao.insertAll(items)
        }
        if (questions.firstOrNull()?.bankId?.isNotBlank() == true) {
            config.filter.bankIds.filter { it != AppRepositoryConstants.MIXED_ID }.forEach { touchBankUsed(it) }
        }
        return SessionBundle(session, questions, items, config)
    }

    suspend fun loadSession(sessionId: String): SessionBundle? {
        val session = sessionDao.getById(sessionId) ?: return null
        val items = sessionQuestionDao.getBySession(sessionId)
        val questions = loadQuestionsByIds(items.map { it.questionId })
        val qMap = questions.associateBy { it.dbId }
        val orderedQuestions = items.mapNotNull { qMap[it.questionId] }
        val config = session.settingsJson?.let { runCatching { gson.fromJson(it, QuizConfig::class.java) }.getOrNull() }
            ?: QuizConfig(mode = session.mode, isExam = session.isExam, durationLimitSec = session.durationLimitSec)
        return SessionBundle(session, orderedQuestions, items, config)
    }

    suspend fun getUnfinishedSessions(profileId: String = prefs.activeProfileId): List<SessionWithProgress> {
        return sessionDao.getByProfile(profileId).filter { it.status == "active" || it.status == "paused" }.mapNotNull { session ->
            val items = sessionQuestionDao.getBySession(session.id)
            if (items.isEmpty()) null else SessionWithProgress(
                session = session,
                total = items.size,
                answered = items.count { it.submitted || !it.selectedAnswer.isNullOrBlank() },
                correct = items.count { it.isCorrect == true }
            )
        }
    }

    suspend fun getSessionHistory(profileId: String = prefs.activeProfileId, limit: Int = 100): List<QuizSessionEntity> =
        sessionDao.getByProfile(profileId).take(limit)

    suspend fun updateSessionPosition(sessionId: String, index: Int, timeSpentMs: Long) {
        val s = sessionDao.getById(sessionId) ?: return
        sessionDao.update(s.copy(currentIndex = index.coerceAtLeast(0), timeSpentMs = timeSpentMs, updatedAt = System.currentTimeMillis()))
    }

    suspend fun setSessionStatus(sessionId: String, status: String) {
        sessionDao.updateStatus(sessionId, status)
    }

    suspend fun deleteSession(sessionId: String) {
        db.withTransaction {
            sessionQuestionDao.deleteBySession(sessionId)
            sessionDao.deleteById(sessionId)
        }
    }

    suspend fun toggleMark(sessionId: String, questionId: Long, markType: String?) {
        val item = sessionQuestionDao.get(sessionId, questionId) ?: return
        val updated = if (item.markType == markType) item.copy(markType = null, isMarked = false)
        else item.copy(markType = markType, isMarked = markType != null)
        sessionQuestionDao.upsert(updated)
    }

    suspend fun saveExamSelection(sessionId: String, questionId: Long, answer: String) {
        val item = sessionQuestionDao.get(sessionId, questionId) ?: return
        sessionQuestionDao.upsert(item.copy(selectedAnswer = answer))
    }

    suspend fun submitPracticeAnswer(
        sessionId: String,
        questionId: Long,
        userAnswer: String,
        elapsedMs: Long,
        manualCorrect: Boolean? = null,
        now: Long = System.currentTimeMillis()
    ): AnswerSubmissionResult? {
        val session = sessionDao.getById(sessionId) ?: return null
        val item = sessionQuestionDao.get(sessionId, questionId) ?: return null
        val question = questionDao.findById(questionId)?.toQuestion() ?: return null
        if (item.submitted) {
            val existingProgress = progressDao.get(questionId, session.profileId) ?: QuestionProgressEntity(questionId, session.profileId)
            val existingSchedule = reviewScheduleDao.get(questionId, session.profileId) ?: ReviewScheduleEntity(questionId, session.profileId)
            val grade = QuestionScoring.grade(question, item.selectedAnswer.orEmpty())
            return AnswerSubmissionResult(grade, existingProgress, existingSchedule)
        }
        var result: AnswerSubmissionResult? = null
        db.withTransaction {
            result = recordAttemptInternal(session, item, question, userAnswer, elapsedMs, now, manualCorrect)
        }
        return result
    }

    private suspend fun recordAttemptInternal(
        session: QuizSessionEntity,
        item: QuizSessionQuestionEntity,
        question: Question,
        userAnswer: String,
        elapsedMs: Long,
        now: Long,
        manualCorrect: Boolean?
    ): AnswerSubmissionResult {
        var grade = QuestionScoring.grade(question, userAnswer)
        if (manualCorrect != null) {
            grade = GradeResult(manualCorrect, if (manualCorrect) 1f else 0f, false, "人工自评")
        }
        val firstAttempt = (progressDao.get(question.dbId, session.profileId)?.totalAttempts ?: 0) == 0
        val previousProgress = progressDao.get(question.dbId, session.profileId)
        val previousSchedule = reviewScheduleDao.get(question.dbId, session.profileId)

        val attempts = (previousProgress?.totalAttempts ?: 0) + 1
        val correctAttempts = (previousProgress?.correctAttempts ?: 0) + if (grade.correct) 1 else 0
        val wrongCount = (previousProgress?.wrongCount ?: 0) + if (grade.correct) 0 else 1
        val consecutive = if (grade.correct) (previousProgress?.consecutiveCorrect ?: 0) + 1 else 0
        val avgElapsed = if (attempts == 1) elapsedMs else ((previousProgress?.avgElapsedMs ?: 0L) * (attempts - 1) + elapsedMs) / attempts

        val scheduleCard = previousSchedule?.toFsrsCard() ?: FsrsCardState()
        val rating = if (grade.correct) FsrsRating.GOOD else FsrsRating.AGAIN
        val reviewResult = FsrsScheduler.review(
            card = scheduleCard,
            rating = rating,
            nowMs = now,
            desiredRetention = prefs.desiredRetention
        )
        val schedule = reviewResult.state.toEntity(question.dbId, session.profileId, question.uuid)
        reviewScheduleDao.upsert(schedule)
        reviewLogDao.insert(
            ReviewLogEntity(
                questionId = question.dbId,
                profileId = session.profileId,
                rating = rating.value,
                state = reviewResult.state.state,
                dueAt = reviewResult.state.dueAt,
                stability = reviewResult.state.stability,
                difficulty = reviewResult.state.difficulty,
                elapsedMs = elapsedMs,
                reviewedAt = now
            )
        )
        val mastery = ((correctAttempts.toFloat() / attempts) * 0.65f +
            min(1f, consecutive / 3f) * 0.2f +
            min(1f, reviewResult.state.stability / 21f) * 0.15f).coerceIn(0f, 1f)
        val status = when {
            consecutive >= 3 && mastery >= 0.85f -> "mastered"
            reviewResult.state.state == FsrsState.RELEARNING -> "relearning"
            reviewResult.state.state == FsrsState.LEARNING -> "learning"
            else -> "review"
        }
        val progress = QuestionProgressEntity(
            questionId = question.dbId,
            profileId = session.profileId,
            questionUuid = question.uuid,
            status = status,
            totalAttempts = attempts,
            correctAttempts = correctAttempts,
            wrongCount = wrongCount,
            consecutiveCorrect = consecutive,
            firstAnsweredAt = previousProgress?.firstAnsweredAt ?: now,
            lastAnsweredAt = now,
            lastCorrectAt = if (grade.correct) now else previousProgress?.lastCorrectAt,
            lastAnswer = userAnswer,
            avgElapsedMs = avgElapsed,
            mastery = mastery,
            updatedAt = now
        )
        progressDao.upsert(progress)

        attemptDao.insert(
            AnswerAttemptEntity(
                questionId = question.dbId,
                questionUuid = question.uuid,
                sessionId = session.id,
                userAnswer = userAnswer,
                correct = grade.correct,
                isFirstAttempt = firstAttempt,
                elapsedMs = max(0L, elapsedMs),
                createdAt = now,
                mode = session.mode,
                profileId = session.profileId,
                scoreAwarded = grade.scorePercent * question.score
            )
        )

        val updatedItem = item.copy(
            selectedAnswer = userAnswer,
            submitted = true,
            isCorrect = grade.correct,
            elapsedMs = elapsedMs,
            answeredAt = now,
            scoreAwarded = grade.scorePercent * question.score,
            attempts = item.attempts + 1
        )
        sessionQuestionDao.upsert(updatedItem)
        sessionDao.update(session.copy(updatedAt = now, timeSpentMs = session.timeSpentMs + max(0L, elapsedMs)))

        val wrongArchived = updateWrongBookInternal(question, session.mode, userAnswer, grade.correct, now)
        return AnswerSubmissionResult(grade, progress, schedule, wrongArchived)
    }

    private suspend fun updateWrongBookInternal(
        question: Question,
        mode: String,
        userAnswer: String,
        correct: Boolean,
        now: Long
    ): Boolean {
        val existing = wrongDao.findByQuestionId(question.dbId)
        if (!correct) {
            if (existing == null) {
                wrongDao.insert(
                    WrongAnswerEntity(
                        id = SnowflakeId.next(),
                        questionId = question.dbId,
                        note = null,
                        timestamp = now,
                        wrongCount = 1,
                        lastWrongOption = userAnswer,
                        correctStreak = 0,
                        firstWrongAt = now,
                        lastWrongAt = now,
                        archived = false,
                        manualAdded = false
                    )
                )
            } else {
                wrongDao.update(
                    existing.copy(
                        wrongCount = existing.wrongCount + 1,
                        lastWrongOption = userAnswer,
                        correctStreak = 0,
                        lastWrongAt = now,
                        firstWrongAt = if (existing.firstWrongAt == 0L) now else existing.firstWrongAt,
                        archived = false,
                        timestamp = now
                    )
                )
            }
            return false
        } else if (existing != null) {
            val streak = existing.correctStreak + 1
            val threshold = prefs.autoArchiveWrongStreak
            val shouldArchive = mode == QuizMode.WRONG_REVIEW || (threshold > 0 && streak >= threshold)
            wrongDao.update(
                existing.copy(
                    correctStreak = streak,
                    archived = existing.archived || shouldArchive,
                    timestamp = if (mode == QuizMode.WRONG_REVIEW) now else existing.timestamp
                )
            )
            return shouldArchive
        }
        return false
    }

    suspend fun finishSession(sessionId: String, now: Long = System.currentTimeMillis()): SessionFinishResult? {
        val session = sessionDao.getById(sessionId) ?: return null
        if (session.status == "finished") {
            val bundle = loadSession(sessionId) ?: return null
            val summary = summaryDao.getByProfile(session.profileId).firstOrNull { it.sessionId == sessionId }
            val records = bundle.questions.mapNotNull { q ->
                val item = bundle.items.firstOrNull { it.questionId == q.dbId }
                val ans = item?.selectedAnswer.orEmpty()
                AnswerRecord(q, ans, item?.isCorrect ?: false)
            }
            return SessionFinishResult(QuizResult(records), session, summary?.id ?: 0L, session.score, session.maxScore)
        }
        var result: SessionFinishResult? = null
        db.withTransaction {
            val items = sessionQuestionDao.getBySession(sessionId)
            val questionMap = questionDao.findByIds(items.map { it.questionId }).associateBy { it.id }
            val config = session.settingsJson?.let { runCatching { gson.fromJson(it, QuizConfig::class.java) }.getOrNull() } ?: QuizConfig()
            var totalScore = 0f
            var maxScore = 0f
            val records = mutableListOf<AnswerRecord>()
            items.forEach { item ->
                val entity = questionMap[item.questionId]
                if (entity == null) return@forEach
                val question = entity.toQuestion()
                val answer = item.selectedAnswer.orEmpty()
                val submittedItem = if (item.submitted) item else {
                    // Exam grading happens at finish.
                    val grade = QuestionScoring.grade(question, answer)
                    val updated = item.copy(
                        submitted = true,
                        isCorrect = grade.correct,
                        answeredAt = item.answeredAt ?: now,
                        scoreAwarded = grade.scorePercent * question.score,
                        attempts = item.attempts + 1
                    )
                    sessionQuestionDao.upsert(updated)
                    // Record attempts at finalization.
                    val previousProgress = progressDao.get(question.dbId, session.profileId)
                    val firstAttempt = (previousProgress?.totalAttempts ?: 0) == 0
                    val attempts = (previousProgress?.totalAttempts ?: 0) + 1
                    val correctAttempts = (previousProgress?.correctAttempts ?: 0) + if (grade.correct) 1 else 0
                    val wrongCount = (previousProgress?.wrongCount ?: 0) + if (grade.correct) 0 else 1
                    val consecutive = if (grade.correct) (previousProgress?.consecutiveCorrect ?: 0) + 1 else 0
                    val avgElapsed = if (attempts == 1) item.elapsedMs else ((previousProgress?.avgElapsedMs ?: 0L) * (attempts - 1) + item.elapsedMs) / attempts
                    val prevSchedule = reviewScheduleDao.get(question.dbId, session.profileId)
                    val rating = if (grade.correct) FsrsRating.GOOD else FsrsRating.AGAIN
                    val reviewResult = FsrsScheduler.review(
                        prevSchedule?.toFsrsCard() ?: FsrsCardState(),
                        rating,
                        now,
                        prefs.desiredRetention
                    )
                    reviewScheduleDao.upsert(reviewResult.state.toEntity(question.dbId, session.profileId, question.uuid))
                    reviewLogDao.insert(
                        ReviewLogEntity(
                            questionId = question.dbId,
                            profileId = session.profileId,
                            rating = rating.value,
                            state = reviewResult.state.state,
                            dueAt = reviewResult.state.dueAt,
                            stability = reviewResult.state.stability,
                            difficulty = reviewResult.state.difficulty,
                            elapsedMs = item.elapsedMs,
                            reviewedAt = now
                        )
                    )
                    val mastery = ((correctAttempts.toFloat() / attempts) * 0.65f +
                        min(1f, consecutive / 3f) * 0.2f +
                        min(1f, reviewResult.state.stability / 21f) * 0.15f).coerceIn(0f, 1f)
                    progressDao.upsert(
                        QuestionProgressEntity(
                            questionId = question.dbId,
                            profileId = session.profileId,
                            questionUuid = question.uuid,
                            status = when {
                                consecutive >= 3 && mastery >= 0.85f -> "mastered"
                                reviewResult.state.state == FsrsState.LEARNING || reviewResult.state.state == FsrsState.RELEARNING -> "learning"
                                else -> "review"
                            },
                            totalAttempts = attempts,
                            correctAttempts = correctAttempts,
                            wrongCount = wrongCount,
                            consecutiveCorrect = consecutive,
                            firstAnsweredAt = previousProgress?.firstAnsweredAt ?: now,
                            lastAnsweredAt = now,
                            lastCorrectAt = if (grade.correct) now else previousProgress?.lastCorrectAt,
                            lastAnswer = answer,
                            avgElapsedMs = avgElapsed,
                            mastery = mastery,
                            updatedAt = now
                        )
                    )
                    attemptDao.insert(
                        AnswerAttemptEntity(
                            questionId = question.dbId,
                            questionUuid = question.uuid,
                            sessionId = session.id,
                            userAnswer = answer,
                            correct = grade.correct,
                            isFirstAttempt = firstAttempt,
                            elapsedMs = item.elapsedMs,
                            createdAt = now,
                            mode = session.mode,
                            profileId = session.profileId,
                            scoreAwarded = grade.scorePercent * question.score
                        )
                    )
                    updateWrongBookInternal(question, session.mode, answer, grade.correct, now)
                    updated
                }
                val finalCorrect = submittedItem.isCorrect ?: false
                val awarded = if (config.scorePerQuestion > 0 && !config.isExam) question.score
                else submittedItem.scoreAwarded
                totalScore += awarded
                maxScore += question.score
                records += AnswerRecord(question, answer, finalCorrect)
            }
            val quizResult = QuizResult(records)
            val wrongDetails = quizResult.wrongRecords.map { rec ->
                WrongDetail(
                    question = rec.question.question,
                    options = rec.question.options,
                    userAnswer = rec.userAnswer,
                    correctAnswer = rec.question.answer,
                    explanation = rec.question.explanationText.ifBlank { null }
                )
            }
            val summaryId = summaryDao.insert(
                QuizSummaryEntity(
                    timestamp = now,
                    totalCount = quizResult.totalCount,
                    correctCount = quizResult.correctCount,
                    wrongCount = quizResult.wrongCount,
                    accuracy = quizResult.accuracy,
                    detailJson = gson.toJson(wrongDetails),
                    sessionId = session.id,
                    profileId = session.profileId,
                    mode = session.mode,
                    durationMs = session.timeSpentMs,
                    maxScore = if (config.isExam) maxScore else 0f,
                    score = if (config.isExam) totalScore else null,
                    examMode = config.isExam
                )
            )
            val finished = session.copy(
                status = "finished",
                finishedAt = now,
                updatedAt = now,
                score = if (config.isExam) totalScore else quizResult.correctCount.toFloat(),
                maxScore = if (config.isExam) maxScore else quizResult.totalCount.toFloat(),
                timeSpentMs = session.timeSpentMs
            )
            sessionDao.update(finished)
            result = SessionFinishResult(quizResult, finished, summaryId, finished.score, finished.maxScore)
        }
        return result
    }

    // ==================== FSRS explicit review ====================

    suspend fun rateReviewQuestion(
        questionId: Long,
        rating: FsrsRating,
        profileId: String = prefs.activeProfileId,
        now: Long = System.currentTimeMillis(),
        elapsedMs: Long = 0L
    ): ReviewScheduleEntity? {
        val question = questionDao.findById(questionId)?.toQuestion() ?: return null
        val prev = reviewScheduleDao.get(questionId, profileId)
        val card = prev?.toFsrsCard() ?: FsrsCardState()
        val res = FsrsScheduler.review(card, rating, now, prefs.desiredRetention)
        val entity = res.state.toEntity(questionId, profileId, question.uuid)
        reviewScheduleDao.upsert(entity)
        reviewLogDao.insert(
            ReviewLogEntity(
                questionId = questionId,
                profileId = profileId,
                rating = rating.value,
                state = res.state.state,
                dueAt = res.state.dueAt,
                stability = res.state.stability,
                difficulty = res.state.difficulty,
                elapsedMs = elapsedMs,
                reviewedAt = now
            )
        )
        val progress = progressDao.get(questionId, profileId)
        if (progress != null) {
            progressDao.upsert(progress.copy(status = FsrsScheduler.masteryStatus(res.state), updatedAt = now))
        }
        return entity
    }

    suspend fun getDueReviews(profileId: String = prefs.activeProfileId, now: Long = System.currentTimeMillis(), limit: Int = 100): List<DueReviewItem> {
        val due = reviewScheduleDao.getDue(profileId, now).take(limit)
        val qMap = questionDao.findByIds(due.map { it.questionId }).associateBy { it.id }
        val pMap = progressDao.getAll(profileId).associateBy { it.questionId }
        return due.mapNotNull { s ->
            qMap[s.questionId]?.let { DueReviewItem(it.toQuestion(), s, pMap[s.questionId]) }
        }
    }

    suspend fun getAllReviewItems(profileId: String = prefs.activeProfileId): List<DueReviewItem> {
        val all = reviewScheduleDao.getAll(profileId)
        val qMap = questionDao.findByIds(all.map { it.questionId }).associateBy { it.id }
        val pMap = progressDao.getAll(profileId).associateBy { it.questionId }
        return all.mapNotNull { s -> qMap[s.questionId]?.let { DueReviewItem(it.toQuestion(), s, pMap[s.questionId]) } }
    }

    suspend fun getReviewForecast(profileId: String = prefs.activeProfileId, days: Int = 14, now: Long = System.currentTimeMillis()): List<Pair<java.time.LocalDate, Int>> {
        val schedules = reviewScheduleDao.getAll(profileId).map { it.toFsrsCard() }
        return FsrsScheduler.forecast(schedules, now, days)
    }

    // ==================== Wrong book ====================

    suspend fun getWrongItems(includeArchived: Boolean = false, filter: String = "", bankId: String? = null, sort: String = "recent", errorTag: String? = null): List<WrongQuestionItem> {
        val entities = if (includeArchived) wrongDao.getAll() else wrongDao.getActive()
        val filtered = if (filter.isBlank() && bankId == null && errorTag == null) entities else {
            val questions = loadAllQuestions(includeArchived = true).associateBy { it.dbId }
            entities.filter { w ->
                val q = questions[w.questionId] ?: return@filter false
                if (bankId != null && q.bankId != bankId) return@filter false
                if (errorTag != null && w.errorTag != errorTag) return@filter false
                if (filter.isNotBlank()) {
                    val hay = q.question + q.displayTag + q.options.values.joinToString(" ") + (w.note ?: "")
                    hay.contains(filter, ignoreCase = true)
                } else true
            }
        }
        val qMap = questionDao.findByIds(filtered.map { it.questionId }).associateBy { it.id }
        val items = filtered.mapNotNull { w -> qMap[w.questionId]?.let { WrongQuestionItem(w, it.toQuestion()) } }
        return when (sort) {
            "wrong_count" -> items.sortedByDescending { it.entity.wrongCount }
            "time" -> items.sortedByDescending { it.entity.lastWrongAt }
            "mastery" -> items.sortedBy { it.entity.correctStreak }
            else -> items.sortedByDescending { it.entity.lastWrongAt }
        }
    }

    suspend fun addWrongManual(questionId: Long, note: String? = null) {
        val now = System.currentTimeMillis()
        val existing = wrongDao.findByQuestionId(questionId)
        if (existing == null) {
            wrongDao.insert(
                WrongAnswerEntity(
                    id = SnowflakeId.next(),
                    questionId = questionId,
                    note = note,
                    timestamp = now,
                    wrongCount = 0,
                    firstWrongAt = 0L,
                    lastWrongAt = 0L,
                    manualAdded = true,
                    archived = false
                )
            )
        } else {
            wrongDao.update(existing.copy(archived = false, manualAdded = true))
        }
    }

    suspend fun removeWrongManual(questionId: Long) = wrongDao.deleteByQuestionId(questionId)

    suspend fun archiveWrong(questionId: Long, archived: Boolean = true) = wrongDao.setArchived(questionId, archived)

    suspend fun updateWrongDetails(questionId: Long, note: String?, errorTag: String?) {
        val existing = wrongDao.findByQuestionId(questionId) ?: return
        wrongDao.update(existing.copy(note = note, errorTag = errorTag))
    }

    suspend fun batchArchiveWrong(questionIds: List<Long>, archived: Boolean) {
        questionIds.forEach { wrongDao.setArchived(it, archived) }
    }

    // ==================== Bookmarks / Notes ====================

    suspend fun isBookmarked(questionId: Long): Boolean = bookmarkDao.exists(questionId)

    suspend fun toggleBookmark(questionId: Long, groupName: String = "默认分组"): Boolean {
        return if (bookmarkDao.exists(questionId)) {
            bookmarkDao.delete(questionId)
            false
        } else {
            bookmarkDao.upsert(BookmarkEntity(questionId, groupName))
            true
        }
    }

    suspend fun setBookmarkGroup(questionId: Long, groupName: String) = bookmarkDao.move(questionId, groupName)

    suspend fun getBookmarkedQuestions(groupName: String? = null): List<Question> {
        val bookmarks = bookmarkDao.getAll().filter { groupName == null || it.groupName == groupName }
        val qMap = questionDao.findByIds(bookmarks.map { it.questionId }).associateBy { it.id }
        return bookmarks.mapNotNull { b -> qMap[b.questionId]?.toQuestion() }
    }

    suspend fun getBookmarkGroups(): List<String> = bookmarkDao.getAll().map { it.groupName }.distinct().ifEmpty { listOf("默认分组") }

    suspend fun batchRemoveBookmarks(questionIds: List<Long>) = questionIds.forEach { bookmarkDao.delete(it) }

    suspend fun getNotes(questionId: Long? = null, query: String = ""): List<QuestionNoteEntity> {
        return when {
            !query.isBlank() -> noteDao.search(query)
            questionId != null -> noteDao.getByQuestion(questionId)
            else -> noteDao.getAll()
        }
    }

    suspend fun saveNote(note: QuestionNoteEntity): Long {
        val now = System.currentTimeMillis()
        val entity = note.copy(updatedAt = now, createdAt = if (note.id == 0L) now else note.createdAt)
        return noteDao.upsert(entity)
    }

    suspend fun deleteNote(id: Long) = noteDao.deleteById(id)

    // ==================== Flashcards ====================

    suspend fun getFlashcards(groupId: String? = null): List<FlashcardEntity> =
        if (groupId == null) flashcardDao.getAll() else flashcardDao.getByGroup(groupId)

    suspend fun getDueFlashcards(now: Long = System.currentTimeMillis()): List<FlashcardEntity> = flashcardDao.getDue(now)

    suspend fun saveFlashcard(card: FlashcardEntity) = flashcardDao.upsert(card.copy(updatedAt = System.currentTimeMillis()))

    suspend fun saveFlashcards(cards: List<FlashcardEntity>) = flashcardDao.upsertAll(cards)

    suspend fun deleteFlashcard(id: String) = flashcardDao.deleteById(id)

    suspend fun reviewFlashcard(id: String, rating: FsrsRating, now: Long = System.currentTimeMillis()): FlashcardEntity? {
        val card = flashcardDao.getById(id) ?: return null
        val state = FsrsCardState(
            dueAt = card.dueAt,
            stability = card.stability,
            difficulty = card.difficulty,
            elapsedDays = card.elapsedDays,
            scheduledDays = card.scheduledDays,
            reps = card.reps,
            lapses = card.lapses,
            state = card.state,
            lastReviewAt = card.lastReviewAt,
            lastRating = card.lastRating
        )
        val res = FsrsScheduler.review(state, rating, now, prefs.desiredRetention)
        val updated = card.copy(
            dueAt = res.state.dueAt,
            stability = res.state.stability,
            difficulty = res.state.difficulty,
            elapsedDays = res.state.elapsedDays,
            scheduledDays = res.state.scheduledDays,
            reps = res.state.reps,
            lapses = res.state.lapses,
            state = res.state.state,
            lastReviewAt = res.state.lastReviewAt,
            lastRating = res.state.lastRating,
            updatedAt = now
        )
        flashcardDao.upsert(updated)
        return updated
    }

    suspend fun createFlashcardFromQuestion(question: Question, groupId: String = "默认分组"): FlashcardEntity {
        val front = buildString {
            append(question.question)
            if (question.options.isNotEmpty()) {
                append("\n\n")
                question.options.entries.sortedBy { it.key }.forEach { (k, v) ->
                    append("$k. $v\n")
                }
            }
        }
        val back = buildString {
            append("答案：${question.answer}\n")
            if (question.explanationText.isNotBlank()) append("\n${question.explanationText}")
        }
        val card = FlashcardEntity(
            id = StableIds.newUuid(),
            groupId = groupId,
            questionId = question.dbId,
            questionUuid = question.uuid,
            front = front,
            back = back
        )
        flashcardDao.upsert(card)
        return card
    }

    // ==================== Presets ====================

    suspend fun getPresets(): List<QuizPresetEntity> = presetDao.getAll()

    suspend fun savePreset(name: String, mode: String, config: QuizConfig, id: String? = null): String {
        val now = System.currentTimeMillis()
        val existing = id?.let { presetDao.getById(it) }
        val presetId = id ?: StableIds.newUuid()
        presetDao.upsert(
            QuizPresetEntity(
                id = presetId,
                name = name,
                mode = mode,
                configJson = gson.toJson(config),
                createdAt = existing?.createdAt ?: now,
                updatedAt = now
            )
        )
        return presetId
    }

    suspend fun duplicatePreset(id: String): String? {
        val p = presetDao.getById(id) ?: return null
        val newId = StableIds.newUuid()
        presetDao.upsert(p.copy(id = newId, name = p.name + " 副本", createdAt = System.currentTimeMillis(), updatedAt = System.currentTimeMillis()))
        return newId
    }

    suspend fun deletePreset(id: String) = presetDao.deleteById(id)

    fun parsePresetConfig(preset: QuizPresetEntity): QuizConfig =
        runCatching { gson.fromJson(preset.configJson, QuizConfig::class.java) }.getOrNull()
            ?: QuizConfig(mode = preset.mode)

    // ==================== Study profiles / goals ====================

    suspend fun getProfiles(): List<StudyProfileEntity> = profileDao.getAll()

    suspend fun saveProfile(profile: StudyProfileEntity) {
        profileDao.upsert(profile)
    }

    suspend fun deleteProfile(id: String) {
        if (id == AppRepositoryConstants.DEFAULT_PROFILE) return
        profileDao.deleteById(id)
        if (prefs.activeProfileId == id) prefs.activeProfileId = AppRepositoryConstants.DEFAULT_PROFILE
    }

    suspend fun getGoals(profileId: String = prefs.activeProfileId): List<StudyGoalEntity> = goalDao.getByProfile(profileId)

    suspend fun saveGoal(goal: StudyGoalEntity) = goalDao.upsert(goal.copy(updatedAt = System.currentTimeMillis()))

    suspend fun deleteGoal(id: String) = goalDao.deleteById(id)

    // ==================== Stats ====================

    suspend fun getStudyStats(
        profileId: String = prefs.activeProfileId,
        from: Long? = null,
        to: Long? = null,
        filter: QuizFilter? = null,
        now: Long = System.currentTimeMillis()
    ): StudyStats {
        val allQuestions = loadAllQuestions()
        val questionMap = allQuestions.associateBy { it.dbId }
        val allowedIds: Set<Long>? = filter?.let { f ->
            selectCandidatesByFilters(f).map { it.dbId }.toSet()
        }
        val attemptsAll = attemptDao.getByProfile(profileId)
            .filter { allowedIds == null || it.questionId in allowedIds }
        val attemptsRange = attemptsAll.filter { a -> (from == null || a.createdAt >= from) && (to == null || a.createdAt <= to) }

        val zone = TimeZone.getDefault()
        val cal = Calendar.getInstance(zone).apply { timeInMillis = now }
        val todayStart = Calendar.getInstance(zone).apply {
            timeInMillis = now
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val start7 = todayStart - 6 * DAY_MS
        val start30 = todayStart - 29 * DAY_MS

        val total = attemptsRange.size
        val correct = attemptsRange.count { it.correct }
        val distinct = attemptsRange.map { it.questionId }.distinct().size
        val firstAttempts = attemptsRange.filter { it.isFirstAttempt }
        val firstCorrectRate = if (firstAttempts.isEmpty()) 0f else firstAttempts.count { it.correct }.toFloat() / firstAttempts.size
        val totalDuration = attemptsRange.sumOf { it.elapsedMs }
        val progress = progressDao.getAll(profileId)
        val progressMap = progress.associateBy { it.questionId }
        val schedules = reviewScheduleDao.getAll(profileId)
        val dueIds = schedules.filter { it.reps > 0 && it.dueAt <= now }.map { it.questionId }.toSet()
        val activeQuestionIds = allQuestions.map { it.dbId }.toSet()

        val heatmap = HashMap<String, Int>()
        val dayFormat = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = zone }
        attemptsRange.forEach { a ->
            val key = dayFormat.format(Date(a.createdAt))
            heatmap[key] = (heatmap[key] ?: 0) + 1
        }
        val trend = (0 until 30).map { offset ->
            val dayStart = todayStart - (29 - offset) * DAY_MS
            val dayEnd = dayStart + DAY_MS
            val dayKey = dayFormat.format(Date(dayStart))
            val list = attemptsRange.filter { it.createdAt in dayStart until dayEnd }
            DailyStat(
                date = dayKey,
                attempts = list.size,
                correct = list.count { it.correct },
                durationMs = list.sumOf { it.elapsedMs }
            )
        }

        val streak: Int = run {
            val days = heatmap.keys.mapNotNull { runCatching { java.time.LocalDate.parse(it) }.getOrNull() }.toSet()
            if (days.isEmpty()) return@run 0
            val today = java.time.LocalDate.now()
            var cursor = if (today in days) today else if (today.minusDays(1) in days) today.minusDays(1) else return@run 0
            var count = 0
            while (cursor in days) {
                count++
                cursor = cursor.minusDays(1)
            }
            count
        }

        val wrongEntities = wrongDao.getAll().filter { allowedIds == null || it.questionId in allowedIds }
        val topWrong = wrongEntities.sortedByDescending { it.wrongCount }.take(10).map { it.questionId to it.wrongCount }

        val kpStats = HashMap<String, MutableList<Long>>()
        attemptsRange.forEach { a ->
            val q = questionMap[a.questionId] ?: return@forEach
            val kps = (q.knowledgePoints + q.allTags + listOfNotNull(q.displayTag.takeIf { it.isNotBlank() })).distinct()
            kps.forEach { kp -> kpStats.getOrPut(kp) { mutableListOf() }.add(a.questionId) }
        }
        val knowledgeMastery = kpStats.map { (kp, qids) ->
            val distinctQ = qids.distinct()
            val mastered = distinctQ.count { progressMap[it]?.status == "mastered" }
            val attempts = attemptsRange.filter { it.questionId in distinctQ }
            KnowledgeMastery(
                knowledgePoint = kp,
                total = distinctQ.size,
                mastered = mastered,
                accuracy = if (attempts.isEmpty()) 0f else attempts.count { it.correct }.toFloat() / attempts.size
            )
        }.sortedByDescending { it.total }.take(30)

        val examSummaries = summaryDao.getByProfile(profileId).filter { it.examMode }
        val examTrend = examSummaries.mapNotNull { s ->
            val scored = s.score ?: return@mapNotNull null
            ExamTrendPoint(s.timestamp, scored, s.maxScore)
        }

        val review30 = reviewLogDao.getSince(profileId, start30).size
        val coverage = if (activeQuestionIds.isEmpty()) 0f else distinct.toFloat() / activeQuestionIds.size
        val unseen = activeQuestionIds.count { (progressMap[it]?.totalAttempts ?: 0) == 0 }

        return StudyStats(
            totalAttempts = total,
            distinctQuestions = distinct,
            todayAttempts = attemptsRange.count { it.createdAt >= todayStart },
            last7Attempts = attemptsRange.count { it.createdAt >= start7 },
            last30Attempts = attemptsRange.count { it.createdAt >= start30 },
            customAttempts = total.shiftedIfRange(from, to),
            correctRate = if (total == 0) 0f else correct.toFloat() / total,
            firstCorrectRate = firstCorrectRate,
            totalDurationMs = totalDuration,
            avgDurationMs = if (total == 0) 0L else totalDuration / total,
            coverage = coverage,
            unseenCount = unseen,
            masteredCount = progress.count { it.status == "mastered" && it.questionId in activeQuestionIds },
            weakCount = progress.count { it.totalAttempts > 0 && (it.correctAttempts.toFloat() / it.totalAttempts) < 0.6f && it.questionId in activeQuestionIds },
            dueCount = dueIds.size,
            streakDays = streak,
            heatmap = heatmap,
            dailyTrend = trend,
            topWrongQuestions = topWrong,
            knowledgeMastery = knowledgeMastery,
            examTrend = examTrend,
            reviewCompleted30d = review30
        )
    }

    private fun Int.shiftedIfRange(from: Long?, to: Long?): Int = if (from != null || to != null) this else this

    suspend fun getQuestionHistory(questionId: Long): List<AnswerAttemptEntity> = attemptDao.getByQuestion(questionId)

    suspend fun getGlobalAttemptHistory(profileId: String = prefs.activeProfileId, limit: Int = 500): List<QuestionHistoryItem> {
        val attempts = attemptDao.getByProfile(profileId).take(limit)
        val qMap = questionDao.findByIds(attempts.map { it.questionId }.distinct()).associateBy { it.id }
        return attempts.map { QuestionHistoryItem(it, qMap[it.questionId]?.toQuestion()) }
    }

    suspend fun getStudyPlanProgress(profileId: String = prefs.activeProfileId, now: Long = System.currentTimeMillis()): List<StudyPlanProgress> {
        val goals = goalDao.getByProfile(profileId)
        val zone = TimeZone.getDefault()
        val todayStart = Calendar.getInstance(zone).apply {
            timeInMillis = now
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val todayAttempts = attemptDao.getByProfile(profileId).filter { it.createdAt >= todayStart }
        val todayReviews = reviewLogDao.getSince(profileId, todayStart)
        val allQuestions = loadAllQuestions()
        val progress = progressDao.getAll(profileId).associateBy { it.questionId }
        val remaining = allQuestions.count { (progress[it.dbId]?.status ?: "new") != "mastered" }
        return goals.map { goal ->
            val examTs = goal.examDate
            val days = if (examTs != null) max(0L, (examTs - todayStart) / DAY_MS) else null
            val suggested = if (days != null && days > 0) ((remaining + days - 1) / days).toInt() else goal.dailyQuestions
            StudyPlanProgress(
                goal = goal,
                todayQuestions = todayAttempts.size,
                todayReviews = todayReviews.size,
                todayMinutes = (todayAttempts.sumOf { it.elapsedMs } / 60000L).toInt(),
                daysUntilExam = days,
                remainingQuestions = remaining,
                suggestedDailyQuestions = suggested
            )
        }
    }

    // ==================== Knowledge points ====================

    suspend fun getKnowledgePoints(): List<KnowledgePointEntity> = kpDao.getAll()

    suspend fun searchKnowledgePoints(q: String): List<KnowledgePointEntity> = if (q.isBlank()) kpDao.getAll() else kpDao.search(q)

    suspend fun saveKnowledgePoint(name: String, parentId: String? = null, description: String? = null, id: String? = null): KnowledgePointEntity {
        val existing = id?.let { kpDao.findById(it) } ?: kpDao.findByName(name.trim())
        val entity = existing?.copy(name = name.trim(), parentId = parentId, description = description)
            ?: KnowledgePointEntity(
                id = StableIds.uuidFromName("kp:${name.trim()}:${System.currentTimeMillis()}"),
                name = name.trim(),
                parentId = parentId,
                description = description
            )
        kpDao.upsert(entity)
        return entity
    }

    suspend fun deleteKnowledgePoint(id: String) {
        qKpDao.deleteByKnowledgePoint(id)
        kpDao.deleteById(id)
    }

    suspend fun getLinkedQuestionsForKnowledgePoint(kpNameOrId: String): List<Question> {
        val kp = kpDao.findById(kpNameOrId) ?: kpDao.findByName(kpNameOrId)
        val linkedUuids = if (kp != null) qKpDao.getByKnowledgePoint(kp.id).map { it.questionUuid }.toSet() else emptySet()
        return loadAllQuestions().filter { q ->
            q.uuid in linkedUuids || q.knowledgePoints.contains(kpNameOrId) || kp?.name?.let { q.knowledgePoints.contains(it) } == true
        }
    }

    // ==================== AI tasks persistence ====================

    suspend fun createAiTask(task: AiTaskEntity, items: List<AiTaskItemEntity>) {
        db.withTransaction {
            aiTaskDao.upsert(task)
            aiTaskItemDao.insertAll(items)
        }
    }

    suspend fun updateAiTask(task: AiTaskEntity) = aiTaskDao.upsert(task.copy(updatedAt = System.currentTimeMillis()))

    suspend fun getAiTasks(): List<AiTaskEntity> = aiTaskDao.getAll()

    suspend fun getAiTask(id: String): AiTaskEntity? = aiTaskDao.getById(id)

    suspend fun getAiTaskItems(taskId: String): List<AiTaskItemEntity> = aiTaskItemDao.getByTask(taskId)

    suspend fun updateAiTaskItem(item: AiTaskItemEntity) = aiTaskItemDao.upsert(item.copy(updatedAt = System.currentTimeMillis()))

    suspend fun deleteAiTask(id: String) {
        db.withTransaction {
            aiTaskItemDao.deleteByTask(id)
            aiTaskDao.deleteById(id)
        }
    }

    // ==================== Chat ====================

    suspend fun getChatMessages(questionId: Long, branchId: String = "main", conversationId: String = "default"): List<ChatMessage> =
        chatDao.getByQuestion(questionId, conversationId, branchId).map {
            ChatMessage(
                role = it.role,
                content = it.content,
                timestamp = it.timestamp,
                branchId = it.branchId,
                modelConfigId = it.modelConfigId,
                parentId = it.parentId,
                dbId = it.id
            )
        }

    suspend fun saveChatMessages(questionId: Long, messages: List<ChatMessage>, branchId: String = "main", conversationId: String = "default") {
        db.withTransaction {
            chatDao.deleteBranch(questionId, conversationId, branchId)
            chatDao.insertAll(messages.map { m ->
                ChatMessageEntity(
                    questionId = questionId,
                    role = m.role,
                    content = m.content,
                    timestamp = m.timestamp,
                    conversationId = conversationId,
                    branchId = branchId,
                    modelConfigId = m.modelConfigId,
                    parentId = m.parentId
                )
            })
        }
    }

    suspend fun appendChatMessage(questionId: Long, message: ChatMessage, branchId: String = "main"): Long {
        return chatDao.insert(
            ChatMessageEntity(
                questionId = questionId,
                role = message.role,
                content = message.content,
                timestamp = message.timestamp,
                branchId = branchId,
                modelConfigId = message.modelConfigId,
                parentId = message.parentId
            )
        )
    }

    suspend fun getChatQuestionIds(): List<Long> = chatDao.getAllQuestionIds()

    suspend fun getChatLastMessage(questionId: Long): ChatMessage? =
        chatDao.getLastMessage(questionId)?.let { ChatMessage(it.role, it.content, it.timestamp, it.branchId, it.modelConfigId, null, it.parentId, it.id) }

    suspend fun getChatMessageCount(questionId: Long): Int = chatDao.countByQuestion(questionId)

    suspend fun deleteChatMessages(questionId: Long) = chatDao.deleteByQuestion(questionId)

    suspend fun getCustomExplanation(questionId: Long): String? = customExpDao.findByQuestionId(questionId)?.content

    suspend fun saveCustomExplanation(questionId: Long, content: String) {
        val existing = customExpDao.findByQuestionId(questionId)
        if (existing != null) customExpDao.update(existing.copy(content = content, timestamp = System.currentTimeMillis()))
        else customExpDao.insert(CustomExplanationEntity(id = SnowflakeId.next(), questionId = questionId, content = content))
    }

    // ==================== Summaries ====================

    suspend fun getSummaries(profileId: String = prefs.activeProfileId): List<QuizSummaryItem> =
        summaryDao.getByProfile(profileId).map { entity ->
            val details: List<WrongDetail> = try {
                gson.fromJson(entity.detailJson ?: "[]", Array<WrongDetail>::class.java).toList()
            } catch (_: Exception) { emptyList() }
            QuizSummaryItem(
                id = entity.id,
                timestamp = entity.timestamp,
                totalCount = entity.totalCount,
                correctCount = entity.correctCount,
                wrongCount = entity.wrongCount,
                accuracy = entity.accuracy,
                aiAnalysis = entity.aiAnalysis,
                wrongDetails = details,
                examMode = entity.examMode,
                score = entity.score,
                maxScore = entity.maxScore,
                durationMs = entity.durationMs,
                mode = entity.mode,
                sessionId = entity.sessionId
            )
        }

    suspend fun updateSummaryAnalysis(id: Long, analysis: String) {
        val existing = summaryDao.getById(id) ?: return
        summaryDao.update(existing.copy(aiAnalysis = analysis))
    }

    suspend fun deleteSummary(id: Long) = summaryDao.deleteById(id)

    suspend fun saveManualSummary(result: QuizResult, aiAnalysis: String? = null): Long {
        val wrongDetails = result.wrongRecords.map {
            WrongDetail(
                question = it.question.question,
                options = it.question.options,
                userAnswer = it.userAnswer,
                correctAnswer = it.question.answer,
                explanation = it.question.explanationText.ifBlank { null }
            )
        }
        return summaryDao.insert(
            QuizSummaryEntity(
                totalCount = result.totalCount,
                correctCount = result.correctCount,
                wrongCount = result.wrongCount,
                accuracy = result.accuracy,
                aiAnalysis = aiAnalysis,
                detailJson = gson.toJson(wrongDetails),
                profileId = prefs.activeProfileId
            )
        )
    }

    // ==================== Quality / duplicates ====================

    suspend fun runQualityCheck(): QualityReport {
        val all = loadAllQuestions(includeArchived = true)
        val issues = mutableListOf<QuestionQualityIssue>()
        all.forEach { q ->
            val errors = QuestionValidator.validate(q)
            if (!q.isSubjective && q.explanation.isNullOrBlank()) {
                issues += QuestionQualityIssue("missing_explanation", "缺少解析", q.dbId, q.uuid, q.bankId, q.title)
            }
            errors.forEach { err ->
                val type = when {
                    err.contains("题干") -> "empty_question"
                    err.contains("答案") -> "invalid_answer"
                    err.contains("选项") -> "invalid_options"
                    else -> "validation"
                }
                issues += QuestionQualityIssue(type, err, q.dbId, q.uuid, q.bankId, q.title)
            }
        }
        val byHash = all.groupBy { it.contentHash.ifBlank { QuestionHashing.contentHash(it) } }
        val duplicateGroups = byHash.values.filter { it.size > 1 }
        val similar = mutableListOf<Pair<Question, Question>>()
        val sorted = all.sortedBy { it.question.length }
        for (i in sorted.indices) {
            if (similar.size >= 100) break
            val a = sorted[i]
            if (a.question.length < 8) continue
            for (j in i + 1 until sorted.size) {
                val b = sorted[j]
                if (kotlin.math.abs(a.question.length - b.question.length) > max(20, a.question.length / 2)) continue
                if (QuestionHashing.bigramSimilarity(a.question, b.question) >= 0.92 && a.contentHash != b.contentHash) {
                    similar += a to b
                    if (similar.size >= 100) break
                }
            }
        }
        return QualityReport(
            totalQuestions = all.size,
            issues = issues,
            duplicateGroups = duplicateGroups,
            similarGroups = similar,
            missingExplanationCount = all.count { !it.isSubjective && it.explanation.isNullOrBlank() }
        )
    }

    suspend fun mergeDuplicateQuestions(keepId: Long, duplicateIds: List<Long>) {
        val keep = questionDao.findById(keepId) ?: return
        db.withTransaction {
            duplicateIds.forEach { dupId ->
                if (dupId == keepId) return@forEach
                attemptDao.getByQuestion(dupId).forEach { attemptDao.insert(it.copy(id = 0, questionId = keepId, questionUuid = keep.uuid)) }
                wrongDao.findByQuestionId(dupId)?.let { wrong ->
                    val existingKeep = wrongDao.findByQuestionId(keepId)
                    if (existingKeep == null) wrongDao.insert(wrong.copy(id = SnowflakeId.next(), questionId = keepId))
                    else wrongDao.update(existingKeep.copy(wrongCount = existingKeep.wrongCount + wrong.wrongCount))
                    wrongDao.deleteByQuestionId(dupId)
                }
                bookmarkDao.find(dupId)?.let { bookmarkDao.upsert(it.copy(questionId = keepId)) }
                chatDao.getAllByQuestion(dupId).forEach { chatDao.insert(it.copy(id = 0, questionId = keepId)) }
                deleteQuestionPermanentlyInternal(dupId)
            }
        }
    }

    // ==================== Sync state/log ====================

    suspend fun getSyncState(key: String): SyncStateEntity? = syncStateDao.get(key)
    suspend fun saveSyncState(state: SyncStateEntity) = syncStateDao.upsert(state)
    suspend fun logSync(category: String, message: String, level: String = "info") {
        syncLogDao.insert(SyncLogEntity(category = category, level = level, message = message))
    }
    suspend fun getSyncLogs(limit: Int = 200): List<SyncLogEntity> = syncLogDao.getRecent(limit)
    suspend fun clearSyncLogs() = syncLogDao.clear()

    // ==================== Derived state recomputation ====================

    suspend fun recomputeProgressFromAttempts(profileId: String) {
        val allAttempts = attemptDao.getByProfile(profileId).sortedBy { it.createdAt }
        val grouped = allAttempts.groupBy { it.questionId }
        val existingProgress = progressDao.getAll(profileId).associateBy { it.questionId }
        val schedules = reviewScheduleDao.getAll(profileId).associateBy { it.questionId }
        db.withTransaction {
            progressDao.deleteByProfile(profileId)
            grouped.forEach { (questionId, attempts) ->
                val correct = attempts.count { it.correct }
                val wrong = attempts.size - correct
                val first = attempts.first()
                val last = attempts.last()
                var consecutive = 0
                for (a in attempts.reversed()) {
                    if (a.correct) consecutive++ else break
                }
                val avgElapsed = if (attempts.isEmpty()) 0L else attempts.sumOf { it.elapsedMs } / attempts.size
                val schedule = schedules[questionId]
                val stability = schedule?.stability ?: 0f
                val mastery = ((correct.toFloat() / max(1, attempts.size)) * 0.65f +
                    min(1f, consecutive / 3f) * 0.2f +
                    min(1f, stability / 21f) * 0.15f).coerceIn(0f, 1f)
                val status = when {
                    consecutive >= 3 && mastery >= 0.85f -> "mastered"
                    schedule?.state == FsrsState.LEARNING || schedule?.state == FsrsState.RELEARNING -> "learning"
                    else -> "review"
                }
                val prev = existingProgress[questionId]
                progressDao.upsert(
                    QuestionProgressEntity(
                        questionId = questionId,
                        profileId = profileId,
                        questionUuid = first.questionUuid.ifBlank { prev?.questionUuid.orEmpty() },
                        status = status,
                        totalAttempts = attempts.size,
                        correctAttempts = correct,
                        wrongCount = wrong,
                        consecutiveCorrect = consecutive,
                        firstAnsweredAt = first.createdAt,
                        lastAnsweredAt = last.createdAt,
                        lastCorrectAt = attempts.lastOrNull { it.correct }?.createdAt,
                        lastAnswer = last.userAnswer,
                        avgElapsedMs = avgElapsed,
                        mastery = mastery,
                        updatedAt = System.currentTimeMillis()
                    )
                )
            }
        }
    }

    // ==================== Export helpers for backup ====================

    fun gsonInstance(): Gson = gson

    internal fun database(): AppDatabase = db

    fun entityToQuestionForRevision(q: Question): String = gson.toJson(q)

    private fun ReviewScheduleEntity.toFsrsCard(): FsrsCardState = FsrsCardState(
        dueAt = dueAt,
        stability = stability,
        difficulty = difficulty,
        elapsedDays = elapsedDays,
        scheduledDays = scheduledDays,
        reps = reps,
        lapses = lapses,
        state = state,
        lastReviewAt = lastReviewAt,
        lastRating = lastRating
    )

    private fun FsrsCardState.toEntity(questionId: Long, profileId: String, uuid: String) = ReviewScheduleEntity(
        questionId = questionId,
        profileId = profileId,
        questionUuid = uuid,
        dueAt = dueAt,
        stability = stability,
        difficulty = difficulty,
        elapsedDays = elapsedDays,
        scheduledDays = scheduledDays,
        reps = reps,
        lapses = lapses,
        state = state,
        lastReviewAt = lastReviewAt,
        lastRating = lastRating
    )

    companion object {
        private const val TAG = "AppRepository"
        private const val DAY_MS = 86_400_000L
    }
}

object AppRepositoryConstants {
    const val DEFAULT_PROFILE = "default"
    const val MIXED_ID = "_mixed_all_"
    const val SHARED_DIRECTORY_PATH = "/storage/emulated/0/Download/LearnHelperCodex"
}
