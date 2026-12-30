package com.kaori.learnhelper.data.db

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

data class BankStats(
    val bankId: String,
    val questionCount: Int,
    val multiCount: Int
)

@Dao
interface QuestionDao {
    @Query("SELECT * FROM questions WHERE bankId = :bankId AND deletedAt IS NULL AND isArchived = 0 ORDER BY tag, number, id")
    suspend fun getByBank(bankId: String): List<QuestionEntity>

    @Query("SELECT * FROM questions WHERE bankId = :bankId AND deletedAt IS NULL ORDER BY tag, number, id")
    suspend fun getByBankIncludingArchived(bankId: String): List<QuestionEntity>

    @Query("SELECT * FROM questions WHERE bankId = :bankId ORDER BY tag, number, id")
    suspend fun getByBankIncludingDeleted(bankId: String): List<QuestionEntity>

    @Query("SELECT * FROM questions WHERE deletedAt IS NULL AND isArchived = 0 ORDER BY bankId, tag, number, id")
    suspend fun getAllActive(): List<QuestionEntity>

    @Query("SELECT * FROM questions WHERE deletedAt IS NULL ORDER BY bankId, tag, number, id")
    suspend fun getAllIncludingArchived(): List<QuestionEntity>

    @Query("SELECT * FROM questions WHERE deletedAt IS NULL AND isArchived = 0 ORDER BY bankId, tag, number, id LIMIT :limit OFFSET :offset")
    suspend fun getPaged(limit: Int, offset: Int): List<QuestionEntity>

    @Query("SELECT * FROM questions WHERE bankId = :bankId AND deletedAt IS NULL AND isArchived = 0 ORDER BY tag, number, id LIMIT :limit OFFSET :offset")
    suspend fun getByBankPaged(bankId: String, limit: Int, offset: Int): List<QuestionEntity>

    @Query("SELECT * FROM questions WHERE id = :id LIMIT 1")
    suspend fun findById(id: Long): QuestionEntity?

    @Query("SELECT * FROM questions WHERE uuid = :uuid LIMIT 1")
    suspend fun findByUuid(uuid: String): QuestionEntity?

    @Query("SELECT * FROM questions WHERE bankId = :bankId AND stringId = :stringId LIMIT 1")
    suspend fun findByStringId(bankId: String, stringId: String): QuestionEntity?

    @Query("SELECT * FROM questions WHERE bankId = :bankId AND contentHash = :contentHash AND deletedAt IS NULL LIMIT 1")
    suspend fun findByContentHash(bankId: String, contentHash: String): QuestionEntity?

    @Query("SELECT * FROM questions WHERE bankId = :bankId AND uuid = :uuid LIMIT 1")
    suspend fun findByBankAndUuid(bankId: String, uuid: String): QuestionEntity?

    @Query("SELECT bankId FROM questions WHERE id = :id LIMIT 1")
    suspend fun findBankById(id: Long): String?

    @Query("SELECT * FROM questions WHERE id IN (:ids)")
    suspend fun findByIds(ids: List<Long>): List<QuestionEntity>

    @Query("SELECT COUNT(*) FROM questions WHERE bankId = :bankId AND deletedAt IS NULL AND isArchived = 0")
    suspend fun countByBank(bankId: String): Int

    @Query("SELECT COUNT(*) FROM questions WHERE bankId = :bankId AND deletedAt IS NULL AND isArchived = 0 AND type = 'multi'")
    suspend fun countMultiByBank(bankId: String): Int

    @Query("SELECT bankId AS bankId, COUNT(*) AS questionCount, COALESCE(SUM(CASE WHEN type = 'multi' THEN 1 ELSE 0 END), 0) AS multiCount FROM questions WHERE deletedAt IS NULL AND isArchived = 0 GROUP BY bankId")
    suspend fun getBankStats(): List<BankStats>

    @Query("SELECT bankId FROM questions WHERE stringId = :stringId LIMIT 1")
    suspend fun findBankByStringId(stringId: String): String?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(question: QuestionEntity): Long

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAll(questions: List<QuestionEntity>)

    @Update
    suspend fun update(question: QuestionEntity)

    @Update
    suspend fun updateAll(questions: List<QuestionEntity>)

    @Query("DELETE FROM questions WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM questions WHERE bankId = :bankId")
    suspend fun deleteAllByBank(bankId: String)

    @Query("UPDATE questions SET deletedAt = :deletedAt WHERE id = :id")
    suspend fun softDeleteById(id: Long, deletedAt: Long = System.currentTimeMillis())

    @Query("UPDATE questions SET deletedAt = NULL WHERE id = :id")
    suspend fun restoreById(id: Long)

    @Query("DELETE FROM questions WHERE deletedAt IS NOT NULL AND deletedAt < :before")
    suspend fun purgeDeletedBefore(before: Long)

    @Query("SELECT * FROM questions WHERE deletedAt IS NOT NULL ORDER BY deletedAt DESC")
    suspend fun getDeleted(): List<QuestionEntity>

    @Query("SELECT * FROM questions WHERE deletedAt IS NULL AND isArchived = 0 AND bankId = :bankId AND (question_text LIKE '%' || :query || '%' OR tag LIKE '%' || :query || '%' OR explanation LIKE '%' || :query || '%') ORDER BY tag, number")
    suspend fun searchInBank(bankId: String, query: String): List<QuestionEntity>

    @Query("SELECT * FROM questions WHERE deletedAt IS NULL AND isArchived = 0 AND (question_text LIKE '%' || :query || '%' OR optionsJson LIKE '%' || :query || '%' OR answer LIKE '%' || :query || '%' OR explanation LIKE '%' || :query || '%' OR tag LIKE '%' || :query || '%' OR tagsJson LIKE '%' || :query || '%' OR knowledgePointsJson LIKE '%' || :query || '%') ORDER BY bankId, tag, number LIMIT :limit OFFSET :offset")
    suspend fun searchGlobal(query: String, limit: Int = 100, offset: Int = 0): List<QuestionEntity>
}

@Dao
interface QuestionBankDao {
    @Query("SELECT * FROM question_banks WHERE deletedAt IS NULL ORDER BY isBuiltin DESC, sortOrder, name")
    suspend fun getAll(): List<QuestionBankEntity>

    @Query("SELECT * FROM question_banks ORDER BY isBuiltin DESC, sortOrder, name")
    suspend fun getAllIncludingDeleted(): List<QuestionBankEntity>

    @Query("SELECT * FROM question_banks WHERE deletedAt IS NOT NULL ORDER BY deletedAt DESC")
    suspend fun getDeleted(): List<QuestionBankEntity>

    @Query("SELECT * FROM question_banks WHERE id = :id LIMIT 1")
    suspend fun findById(id: String): QuestionBankEntity?

    @Query("SELECT * FROM question_banks WHERE folderId = :folderId AND deletedAt IS NULL ORDER BY sortOrder, name")
    suspend fun getByFolder(folderId: String?): List<QuestionBankEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(bank: QuestionBankEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(banks: List<QuestionBankEntity>)

    @Update
    suspend fun update(bank: QuestionBankEntity)

    @Query("DELETE FROM question_banks WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("UPDATE question_banks SET deletedAt = :deletedAt WHERE id = :id")
    suspend fun softDeleteById(id: String, deletedAt: Long = System.currentTimeMillis())

    @Query("UPDATE question_banks SET deletedAt = NULL WHERE id = :id")
    suspend fun restoreById(id: String)

    @Query("SELECT EXISTS(SELECT 1 FROM question_banks WHERE id = :id)")
    suspend fun exists(id: String): Boolean

    @Query("UPDATE question_banks SET lastUsedAt = :time WHERE id = :id")
    suspend fun touchLastUsed(id: String, time: Long = System.currentTimeMillis())
}

@Dao
interface BankFolderDao {
    @Query("SELECT * FROM bank_folders ORDER BY sortOrder, name")
    suspend fun getAll(): List<BankFolderEntity>

    @Query("SELECT * FROM bank_folders WHERE id = :id LIMIT 1")
    suspend fun findById(id: String): BankFolderEntity?

    @Query("SELECT * FROM bank_folders WHERE parentId IS :parentId ORDER BY sortOrder, name")
    suspend fun getChildren(parentId: String?): List<BankFolderEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(folder: BankFolderEntity)

    @Update
    suspend fun update(folder: BankFolderEntity)

    @Query("DELETE FROM bank_folders WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface WrongAnswerDao {
    @Query("SELECT * FROM wrong_answers ORDER BY timestamp DESC")
    suspend fun getAll(): List<WrongAnswerEntity>

    @Query("SELECT * FROM wrong_answers WHERE archived = 0 ORDER BY lastWrongAt DESC, timestamp DESC")
    suspend fun getActive(): List<WrongAnswerEntity>

    @Query("SELECT * FROM wrong_answers WHERE archived = 1 ORDER BY lastWrongAt DESC, timestamp DESC")
    suspend fun getArchived(): List<WrongAnswerEntity>

    @Query("SELECT questionId FROM wrong_answers WHERE archived = 0")
    suspend fun getAllQuestionIds(): List<Long>

    @Query("SELECT questionId FROM wrong_answers WHERE archived = 1")
    suspend fun getArchivedQuestionIds(): List<Long>

    @Query("SELECT EXISTS(SELECT 1 FROM wrong_answers WHERE questionId = :questionId AND archived = 0)")
    suspend fun exists(questionId: Long): Boolean

    @Query("SELECT * FROM wrong_answers WHERE questionId = :questionId LIMIT 1")
    suspend fun findByQuestionId(questionId: Long): WrongAnswerEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: WrongAnswerEntity)

    @Update
    suspend fun update(entity: WrongAnswerEntity)

    @Query("DELETE FROM wrong_answers WHERE questionId = :questionId")
    suspend fun deleteByQuestionId(questionId: Long)

    @Query("UPDATE wrong_answers SET archived = :archived WHERE questionId = :questionId")
    suspend fun setArchived(questionId: Long, archived: Boolean)

    @Query("DELETE FROM wrong_answers")
    suspend fun deleteAll()

    @Query("SELECT COUNT(*) FROM wrong_answers WHERE questionId = :questionId")
    suspend fun countByQuestionId(questionId: Long): Int
}

@Dao
interface CustomExplanationDao {
    @Query("SELECT * FROM custom_explanations WHERE questionId = :questionId LIMIT 1")
    suspend fun findByQuestionId(questionId: Long): CustomExplanationEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: CustomExplanationEntity)

    @Update
    suspend fun update(entity: CustomExplanationEntity)

    @Query("DELETE FROM custom_explanations WHERE questionId = :questionId")
    suspend fun deleteByQuestionId(questionId: Long)

    @Query("SELECT COUNT(*) FROM custom_explanations WHERE questionId = :questionId")
    suspend fun countByQuestionId(questionId: Long): Int
}

@Dao
interface ChatMessageDao {
    @Query("SELECT * FROM chat_messages WHERE questionId = :questionId AND conversationId = :conversationId AND branchId = :branchId AND isDeleted = 0 ORDER BY timestamp, id")
    suspend fun getByQuestion(questionId: Long, conversationId: String = "default", branchId: String = "main"): List<ChatMessageEntity>

    @Query("SELECT * FROM chat_messages WHERE questionId = :questionId ORDER BY timestamp, id")
    suspend fun getAllByQuestion(questionId: Long): List<ChatMessageEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(message: ChatMessageEntity): Long

    @Insert
    suspend fun insertAll(messages: List<ChatMessageEntity>)

    @Query("DELETE FROM chat_messages WHERE questionId = :questionId")
    suspend fun deleteByQuestion(questionId: Long)

    @Query("DELETE FROM chat_messages WHERE questionId = :questionId AND conversationId = :conversationId AND branchId = :branchId")
    suspend fun deleteBranch(questionId: Long, conversationId: String, branchId: String)

    @Query("SELECT DISTINCT questionId FROM chat_messages WHERE isDeleted = 0 ORDER BY questionId")
    suspend fun getAllQuestionIds(): List<Long>

    @Query("SELECT COUNT(*) FROM chat_messages WHERE questionId = :questionId AND isDeleted = 0")
    suspend fun countByQuestion(questionId: Long): Int

    @Query("SELECT * FROM chat_messages WHERE questionId = :questionId AND isDeleted = 0 ORDER BY timestamp DESC, id DESC LIMIT 1")
    suspend fun getLastMessage(questionId: Long): ChatMessageEntity?

    @Query("UPDATE chat_messages SET isDeleted = 1 WHERE id = :id")
    suspend fun softDelete(id: Long)
}

@Dao
interface QuizSummaryDao {
    @Query("SELECT * FROM quiz_summaries ORDER BY timestamp DESC")
    suspend fun getAll(): List<QuizSummaryEntity>

    @Query("SELECT * FROM quiz_summaries WHERE profileId = :profileId ORDER BY timestamp DESC")
    suspend fun getByProfile(profileId: String): List<QuizSummaryEntity>

    @Query("SELECT * FROM quiz_summaries WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): QuizSummaryEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(summary: QuizSummaryEntity): Long

    @Update
    suspend fun update(summary: QuizSummaryEntity)

    @Query("DELETE FROM quiz_summaries WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM quiz_summaries")
    suspend fun deleteAll()
}

@Dao
interface AnswerAttemptDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(attempt: AnswerAttemptEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(attempts: List<AnswerAttemptEntity>)

    @Query("SELECT * FROM answer_attempts ORDER BY createdAt DESC")
    suspend fun getAll(): List<AnswerAttemptEntity>

    @Query("SELECT * FROM answer_attempts WHERE profileId = :profileId ORDER BY createdAt DESC")
    suspend fun getByProfile(profileId: String): List<AnswerAttemptEntity>

    @Query("SELECT * FROM answer_attempts WHERE profileId = :profileId AND createdAt >= :from ORDER BY createdAt DESC")
    suspend fun getSince(profileId: String, from: Long): List<AnswerAttemptEntity>

    @Query("SELECT * FROM answer_attempts WHERE questionId = :questionId ORDER BY createdAt DESC")
    suspend fun getByQuestion(questionId: Long): List<AnswerAttemptEntity>

    @Query("SELECT * FROM answer_attempts WHERE sessionId = :sessionId ORDER BY createdAt")
    suspend fun getBySession(sessionId: String): List<AnswerAttemptEntity>

    @Query("SELECT COUNT(*) FROM answer_attempts WHERE profileId = :profileId")
    suspend fun countByProfile(profileId: String): Int

    @Query("SELECT COUNT(DISTINCT questionId) FROM answer_attempts WHERE profileId = :profileId")
    suspend fun countDistinctQuestions(profileId: String): Int

    @Query("SELECT COUNT(*) FROM answer_attempts WHERE profileId = :profileId AND createdAt BETWEEN :from AND :to")
    suspend fun countBetween(profileId: String, from: Long, to: Long): Int

    @Query("SELECT * FROM answer_attempts WHERE profileId = :profileId AND questionId = :questionId AND correct = 1 ORDER BY createdAt DESC")
    suspend fun getCorrectAttempts(profileId: String, questionId: Long): List<AnswerAttemptEntity>

    @Query("DELETE FROM answer_attempts WHERE questionId = :questionId")
    suspend fun deleteByQuestion(questionId: Long)
}

@Dao
interface QuestionProgressDao {
    @Query("SELECT * FROM question_progress WHERE profileId = :profileId")
    suspend fun getAll(profileId: String): List<QuestionProgressEntity>

    @Query("SELECT * FROM question_progress WHERE profileId = :profileId")
    fun observeAll(profileId: String): Flow<List<QuestionProgressEntity>>

    @Query("SELECT * FROM question_progress WHERE questionId = :questionId AND profileId = :profileId LIMIT 1")
    suspend fun get(questionId: Long, profileId: String): QuestionProgressEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(progress: QuestionProgressEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(progress: List<QuestionProgressEntity>)

    @Query("SELECT COUNT(*) FROM question_progress WHERE profileId = :profileId AND status = :status")
    suspend fun countByStatus(profileId: String, status: String): Int

    @Query("DELETE FROM question_progress WHERE questionId = :questionId")
    suspend fun deleteByQuestion(questionId: Long)

    @Query("DELETE FROM question_progress WHERE profileId = :profileId")
    suspend fun deleteByProfile(profileId: String)
}

@Dao
interface ReviewScheduleDao {
    @Query("SELECT * FROM review_schedules WHERE profileId = :profileId ORDER BY dueAt")
    suspend fun getAll(profileId: String): List<ReviewScheduleEntity>

    @Query("SELECT * FROM review_schedules WHERE profileId = :profileId AND dueAt <= :now ORDER BY dueAt")
    suspend fun getDue(profileId: String, now: Long): List<ReviewScheduleEntity>

    @Query("SELECT * FROM review_schedules WHERE questionId = :questionId AND profileId = :profileId LIMIT 1")
    suspend fun get(questionId: Long, profileId: String): ReviewScheduleEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(schedule: ReviewScheduleEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(schedules: List<ReviewScheduleEntity>)

    @Query("SELECT COUNT(*) FROM review_schedules WHERE profileId = :profileId AND dueAt <= :now AND reps > 0")
    suspend fun countDue(profileId: String, now: Long): Int

    @Query("DELETE FROM review_schedules WHERE questionId = :questionId")
    suspend fun deleteByQuestion(questionId: Long)
}

@Dao
interface ReviewLogDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(log: ReviewLogEntity): Long

    @Query("SELECT * FROM review_logs WHERE questionId = :questionId ORDER BY reviewedAt DESC")
    suspend fun getByQuestion(questionId: Long): List<ReviewLogEntity>

    @Query("SELECT * FROM review_logs WHERE profileId = :profileId AND reviewedAt >= :from ORDER BY reviewedAt DESC")
    suspend fun getSince(profileId: String, from: Long): List<ReviewLogEntity>

    @Query("DELETE FROM review_logs WHERE questionId = :questionId")
    suspend fun deleteByQuestion(questionId: Long)
}

@Dao
interface QuizSessionDao {
    @Query("SELECT * FROM quiz_sessions WHERE status IN ('active', 'paused') ORDER BY updatedAt DESC")
    suspend fun getUnfinished(): List<QuizSessionEntity>

    @Query("SELECT * FROM quiz_sessions ORDER BY updatedAt DESC")
    suspend fun getAll(): List<QuizSessionEntity>

    @Query("SELECT * FROM quiz_sessions WHERE profileId = :profileId ORDER BY updatedAt DESC")
    suspend fun getByProfile(profileId: String): List<QuizSessionEntity>

    @Query("SELECT * FROM quiz_sessions WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): QuizSessionEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(session: QuizSessionEntity)

    @Update
    suspend fun update(session: QuizSessionEntity)

    @Query("DELETE FROM quiz_sessions WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("UPDATE quiz_sessions SET status = :status, updatedAt = :updatedAt WHERE id = :id")
    suspend fun updateStatus(id: String, status: String, updatedAt: Long = System.currentTimeMillis())
}

@Dao
interface QuizSessionQuestionDao {
    @Query("SELECT * FROM quiz_session_questions WHERE sessionId = :sessionId ORDER BY orderIndex")
    suspend fun getBySession(sessionId: String): List<QuizSessionQuestionEntity>

    @Query("SELECT * FROM quiz_session_questions WHERE sessionId = :sessionId AND questionId = :questionId LIMIT 1")
    suspend fun get(sessionId: String, questionId: Long): QuizSessionQuestionEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(items: List<QuizSessionQuestionEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: QuizSessionQuestionEntity)

    @Update
    suspend fun update(item: QuizSessionQuestionEntity)

    @Query("DELETE FROM quiz_session_questions WHERE sessionId = :sessionId")
    suspend fun deleteBySession(sessionId: String)
}

@Dao
interface BookmarkDao {
    @Query("SELECT * FROM bookmarks ORDER BY createdAt DESC")
    suspend fun getAll(): List<BookmarkEntity>

    @Query("SELECT * FROM bookmarks WHERE questionId = :questionId LIMIT 1")
    suspend fun find(questionId: Long): BookmarkEntity?

    @Query("SELECT EXISTS(SELECT 1 FROM bookmarks WHERE questionId = :questionId)")
    suspend fun exists(questionId: Long): Boolean

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(bookmark: BookmarkEntity)

    @Query("DELETE FROM bookmarks WHERE questionId = :questionId")
    suspend fun delete(questionId: Long)

    @Query("UPDATE bookmarks SET groupName = :groupName WHERE questionId = :questionId")
    suspend fun move(questionId: Long, groupName: String)

    @Query("DELETE FROM bookmarks")
    suspend fun deleteAll()
}

@Dao
interface QuestionNoteDao {
    @Query("SELECT * FROM question_notes ORDER BY updatedAt DESC")
    suspend fun getAll(): List<QuestionNoteEntity>

    @Query("SELECT * FROM question_notes WHERE questionId = :questionId ORDER BY updatedAt DESC")
    suspend fun getByQuestion(questionId: Long): List<QuestionNoteEntity>

    @Query("SELECT * FROM question_notes WHERE knowledgePointId = :kpId ORDER BY updatedAt DESC")
    suspend fun getByKnowledgePoint(kpId: String): List<QuestionNoteEntity>

    @Query("SELECT * FROM question_notes WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): QuestionNoteEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(note: QuestionNoteEntity): Long

    @Query("DELETE FROM question_notes WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("SELECT * FROM question_notes WHERE title LIKE '%' || :query || '%' OR content LIKE '%' || :query || '%' ORDER BY updatedAt DESC")
    suspend fun search(query: String): List<QuestionNoteEntity>
}

@Dao
interface FlashcardDao {
    @Query("SELECT * FROM flashcards ORDER BY updatedAt DESC")
    suspend fun getAll(): List<FlashcardEntity>

    @Query("SELECT * FROM flashcards WHERE groupId = :groupId ORDER BY updatedAt DESC")
    suspend fun getByGroup(groupId: String): List<FlashcardEntity>

    @Query("SELECT * FROM flashcards WHERE dueAt <= :now ORDER BY dueAt")
    suspend fun getDue(now: Long): List<FlashcardEntity>

    @Query("SELECT * FROM flashcards WHERE questionId = :questionId")
    suspend fun getByQuestion(questionId: Long): List<FlashcardEntity>

    @Query("SELECT * FROM flashcards WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): FlashcardEntity?

    @Query("SELECT * FROM flashcards WHERE front LIKE '%' || :query || '%' OR back LIKE '%' || :query || '%'")
    suspend fun search(query: String): List<FlashcardEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(card: FlashcardEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(cards: List<FlashcardEntity>)

    @Query("DELETE FROM flashcards WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM flashcards WHERE questionId = :questionId")
    suspend fun deleteByQuestion(questionId: Long)
}

@Dao
interface StudyProfileDao {
    @Query("SELECT * FROM study_profiles ORDER BY isDefault DESC, createdAt")
    suspend fun getAll(): List<StudyProfileEntity>

    @Query("SELECT * FROM study_profiles WHERE id = :id LIMIT 1")
    suspend fun findById(id: String): StudyProfileEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(profile: StudyProfileEntity)

    @Query("DELETE FROM study_profiles WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface StudyGoalDao {
    @Query("SELECT * FROM study_goals ORDER BY createdAt DESC")
    suspend fun getAll(): List<StudyGoalEntity>

    @Query("SELECT * FROM study_goals WHERE profileId = :profileId ORDER BY createdAt DESC")
    suspend fun getByProfile(profileId: String): List<StudyGoalEntity>

    @Query("SELECT * FROM study_goals WHERE id = :id LIMIT 1")
    suspend fun findById(id: String): StudyGoalEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(goal: StudyGoalEntity)

    @Query("DELETE FROM study_goals WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface AiTaskDao {
    @Query("SELECT * FROM ai_tasks ORDER BY createdAt DESC")
    suspend fun getAll(): List<AiTaskEntity>

    @Query("SELECT * FROM ai_tasks WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): AiTaskEntity?

    @Query("SELECT * FROM ai_tasks WHERE status = :status ORDER BY createdAt")
    suspend fun getByStatus(status: String): List<AiTaskEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(task: AiTaskEntity)

    @Query("DELETE FROM ai_tasks WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface AiTaskItemDao {
    @Query("SELECT * FROM ai_task_items WHERE taskId = :taskId ORDER BY itemIndex")
    suspend fun getByTask(taskId: String): List<AiTaskItemEntity>

    @Query("SELECT * FROM ai_task_items WHERE taskId = :taskId AND status = :status ORDER BY itemIndex")
    suspend fun getByStatus(taskId: String, status: String): List<AiTaskItemEntity>

    @Query("SELECT * FROM ai_task_items WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): AiTaskItemEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(item: AiTaskItemEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(items: List<AiTaskItemEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: AiTaskItemEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(items: List<AiTaskItemEntity>)

    @Query("DELETE FROM ai_task_items WHERE taskId = :taskId")
    suspend fun deleteByTask(taskId: String)
}

@Dao
interface KnowledgePointDao {
    @Query("SELECT * FROM knowledge_points ORDER BY name")
    suspend fun getAll(): List<KnowledgePointEntity>

    @Query("SELECT * FROM knowledge_points WHERE id = :id LIMIT 1")
    suspend fun findById(id: String): KnowledgePointEntity?

    @Query("SELECT * FROM knowledge_points WHERE name = :name LIMIT 1")
    suspend fun findByName(name: String): KnowledgePointEntity?

    @Query("SELECT * FROM knowledge_points WHERE name LIKE '%' || :query || '%' OR description LIKE '%' || :query || '%' ORDER BY name")
    suspend fun search(query: String): List<KnowledgePointEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(point: KnowledgePointEntity)

    @Query("DELETE FROM knowledge_points WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface QuestionKnowledgePointDao {
    @Query("SELECT * FROM question_knowledge_points WHERE questionUuid = :uuid")
    suspend fun getByQuestion(uuid: String): List<QuestionKnowledgePointEntity>

    @Query("SELECT * FROM question_knowledge_points WHERE knowledgePointId = :kpId")
    suspend fun getByKnowledgePoint(kpId: String): List<QuestionKnowledgePointEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(links: List<QuestionKnowledgePointEntity>)

    @Query("DELETE FROM question_knowledge_points WHERE questionUuid = :uuid")
    suspend fun deleteByQuestion(uuid: String)

    @Query("DELETE FROM question_knowledge_points WHERE knowledgePointId = :kpId")
    suspend fun deleteByKnowledgePoint(kpId: String)
}

@Dao
interface BankRevisionDao {
    @Query("SELECT * FROM bank_revisions WHERE bankId = :bankId ORDER BY revision DESC")
    suspend fun getByBank(bankId: String): List<BankRevisionEntity>

    @Query("SELECT * FROM bank_revisions WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): BankRevisionEntity?

    @Query("SELECT * FROM bank_revisions ORDER BY createdAt DESC LIMIT :limit")
    suspend fun getRecent(limit: Int = 100): List<BankRevisionEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(revision: BankRevisionEntity): Long

    @Query("UPDATE bank_revisions SET rolledBack = :rolledBack WHERE id = :id")
    suspend fun setRolledBack(id: Long, rolledBack: Boolean)
}

@Dao
interface SyncStateDao {
    @Query("SELECT * FROM sync_states WHERE `key` = :key LIMIT 1")
    suspend fun get(key: String): SyncStateEntity?

    @Query("SELECT * FROM sync_states ORDER BY updatedAt DESC")
    suspend fun getAll(): List<SyncStateEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(state: SyncStateEntity)

    @Query("DELETE FROM sync_states WHERE `key` = :key")
    suspend fun delete(key: String)
}

@Dao
interface SyncLogDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(log: SyncLogEntity): Long

    @Query("SELECT * FROM sync_logs ORDER BY createdAt DESC LIMIT :limit")
    suspend fun getRecent(limit: Int = 200): List<SyncLogEntity>

    @Query("DELETE FROM sync_logs")
    suspend fun clear()
}

@Dao
interface QuizPresetDao {
    @Query("SELECT * FROM quiz_presets ORDER BY updatedAt DESC")
    suspend fun getAll(): List<QuizPresetEntity>

    @Query("SELECT * FROM quiz_presets WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): QuizPresetEntity?

    @Query("SELECT * FROM quiz_presets WHERE mode = :mode ORDER BY updatedAt DESC")
    suspend fun getByMode(mode: String): List<QuizPresetEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(preset: QuizPresetEntity)

    @Query("DELETE FROM quiz_presets WHERE id = :id")
    suspend fun deleteById(id: String)
}
