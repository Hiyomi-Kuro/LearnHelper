package com.kaori.learnhelper.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

// ==================== Questions & Banks ====================

@Entity(
    tableName = "questions",
    indices = [
        Index("bankId"),
        Index("bankId", "stringId"),
        Index(value = ["uuid"], unique = true),
        Index("groupId"),
        Index("deletedAt")
    ]
)
data class QuestionEntity(
    @PrimaryKey val id: Long,
    val bankId: String,
    val stringId: String,
    val tag: String?,
    val number: Int,
    @ColumnInfo(name = "question_text") val questionText: String,
    val optionsJson: String,
    val answer: String,
    val explanation: String?,
    val type: String?,
    val year: String?,
    val month: String?,
    @ColumnInfo(defaultValue = "''") val uuid: String = "",
    @ColumnInfo(defaultValue = "''") val contentHash: String = "",
    @ColumnInfo(defaultValue = "3") val difficulty: Int = 3,
    val tagsJson: String? = null,
    val knowledgePointsJson: String? = null,
    val source: String? = null,
    val reference: String? = null,
    @ColumnInfo(defaultValue = "1.0") val score: Float = 1f,
    val groupId: String? = null,
    val extraJson: String? = null,
    @ColumnInfo(defaultValue = "0") val isArchived: Boolean = false,
    @ColumnInfo(defaultValue = "0") val isUserEdited: Boolean = false,
    val conflictUpstreamJson: String? = null,
    @ColumnInfo(defaultValue = "0") val sortOrder: Int = 0,
    val deletedAt: Long? = null,
    val mediaJson: String? = null
)

@Entity(
    tableName = "question_banks",
    indices = [Index("folderId"), Index("deletedAt")]
)
data class QuestionBankEntity(
    @PrimaryKey val id: String,
    val name: String,
    val isBuiltin: Boolean = false,
    val folderId: String? = null,
    @ColumnInfo(defaultValue = "0") val sortOrder: Int = 0,
    @ColumnInfo(defaultValue = "0") val lastUsedAt: Long = 0L,
    val deletedAt: Long? = null,
    val sourceUrl: String? = null,
    val etag: String? = null,
    val remoteVersion: String? = null,
    val description: String? = null,
    @ColumnInfo(defaultValue = "0") val createdAt: Long = 0L,
    @ColumnInfo(defaultValue = "0") val updatedAt: Long = 0L
)

@Entity(tableName = "bank_folders", indices = [Index("parentId")])
data class BankFolderEntity(
    @PrimaryKey val id: String,
    val name: String,
    val parentId: String? = null,
    val sortOrder: Int = 0,
    val createdAt: Long = System.currentTimeMillis()
)

// ==================== Legacy study data ====================

@Entity(tableName = "wrong_answers", indices = [Index("questionId")])
data class WrongAnswerEntity(
    @PrimaryKey val id: Long,
    val questionId: Long,
    val note: String? = null,
    val timestamp: Long = System.currentTimeMillis(),
    @ColumnInfo(defaultValue = "1") val wrongCount: Int = 1,
    val lastWrongOption: String? = null,
    @ColumnInfo(defaultValue = "0") val correctStreak: Int = 0,
    @ColumnInfo(defaultValue = "0") val firstWrongAt: Long = 0L,
    @ColumnInfo(defaultValue = "0") val lastWrongAt: Long = 0L,
    val errorTag: String? = null,
    @ColumnInfo(defaultValue = "0") val archived: Boolean = false,
    @ColumnInfo(defaultValue = "0") val manualAdded: Boolean = false
)

@Entity(tableName = "custom_explanations", indices = [Index(value = ["questionId"], unique = true)])
data class CustomExplanationEntity(
    @PrimaryKey val id: Long,
    val questionId: Long,
    val content: String,
    val timestamp: Long = System.currentTimeMillis()
)

@Entity(tableName = "chat_messages", indices = [Index("questionId"), Index("questionId", "branchId")])
data class ChatMessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val questionId: Long,
    val role: String,
    val content: String,
    val timestamp: Long = System.currentTimeMillis(),
    @ColumnInfo(defaultValue = "'default'") val conversationId: String = "default",
    @ColumnInfo(defaultValue = "'main'") val branchId: String = "main",
    val modelConfigId: String? = null,
    val parentId: Long? = null,
    @ColumnInfo(defaultValue = "0") val isDeleted: Boolean = false
)

@Entity(tableName = "quiz_summaries")
data class QuizSummaryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val timestamp: Long = System.currentTimeMillis(),
    val totalCount: Int,
    val correctCount: Int,
    val wrongCount: Int,
    val accuracy: Float,
    val aiAnalysis: String? = null,
    val detailJson: String? = null,
    val sessionId: String? = null,
    @ColumnInfo(defaultValue = "'default'") val profileId: String = "default",
    val mode: String? = null,
    @ColumnInfo(defaultValue = "0") val durationMs: Long = 0L,
    @ColumnInfo(defaultValue = "0") val maxScore: Float = 0f,
    val score: Float? = null,
    @ColumnInfo(defaultValue = "0") val examMode: Boolean = false
)

// ==================== Attempts, progress, FSRS ====================

@Entity(
    tableName = "answer_attempts",
    indices = [Index("questionId"), Index("sessionId"), Index("createdAt"), Index("profileId")]
)
data class AnswerAttemptEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val questionId: Long,
    val questionUuid: String = "",
    val sessionId: String? = null,
    val userAnswer: String,
    val correct: Boolean,
    val isFirstAttempt: Boolean = false,
    val elapsedMs: Long = 0L,
    val createdAt: Long = System.currentTimeMillis(),
    val mode: String? = null,
    val profileId: String = "default",
    val rating: Int? = null,
    val aiScore: Float? = null,
    val scoreAwarded: Float = 0f
)

@Entity(
    tableName = "question_progress",
    primaryKeys = ["questionId", "profileId"],
    indices = [Index("questionUuid"), Index("status"), Index("lastAnsweredAt")]
)
data class QuestionProgressEntity(
    val questionId: Long,
    val profileId: String = "default",
    val questionUuid: String = "",
    val status: String = "new", // new, learning, review, mastered, relearning, archived
    val totalAttempts: Int = 0,
    val correctAttempts: Int = 0,
    val wrongCount: Int = 0,
    val consecutiveCorrect: Int = 0,
    val firstAnsweredAt: Long? = null,
    val lastAnsweredAt: Long? = null,
    val lastCorrectAt: Long? = null,
    val lastAnswer: String? = null,
    val avgElapsedMs: Long = 0L,
    val mastery: Float = 0f,
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "review_schedules",
    primaryKeys = ["questionId", "profileId"],
    indices = [Index("dueAt"), Index("questionUuid")]
)
data class ReviewScheduleEntity(
    val questionId: Long,
    val profileId: String = "default",
    val questionUuid: String = "",
    val dueAt: Long = 0L,
    val stability: Float = 0f,
    val difficulty: Float = 0f,
    val elapsedDays: Float = 0f,
    val scheduledDays: Float = 0f,
    val reps: Int = 0,
    val lapses: Int = 0,
    val state: Int = 0, // 0 new, 1 learning, 2 review, 3 relearning
    val lastReviewAt: Long? = null,
    val lastRating: Int? = null
)

@Entity(tableName = "review_logs", indices = [Index("questionId"), Index("reviewedAt")])
data class ReviewLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val questionId: Long,
    val profileId: String = "default",
    val rating: Int,
    val state: Int,
    val dueAt: Long,
    val stability: Float,
    val difficulty: Float,
    val elapsedMs: Long = 0L,
    val reviewedAt: Long = System.currentTimeMillis()
)

// ==================== Sessions & presets ====================

@Entity(tableName = "quiz_sessions", indices = [Index("profileId"), Index("status"), Index("updatedAt")])
data class QuizSessionEntity(
    @PrimaryKey val id: String,
    val name: String,
    val bankIdsJson: String = "[]",
    val mode: String = "sequential",
    val presetId: String? = null,
    val isExam: Boolean = false,
    val randomSeed: Long = 0L,
    val currentIndex: Int = 0,
    val startedAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val finishedAt: Long? = null,
    val durationLimitSec: Int? = null,
    val timeSpentMs: Long = 0L,
    val status: String = "active", // active, paused, finished, deleted
    val profileId: String = "default",
    val settingsJson: String? = null,
    val filterJson: String? = null,
    val score: Float? = null,
    val maxScore: Float? = null
)

@Entity(
    tableName = "quiz_session_questions",
    primaryKeys = ["sessionId", "questionId"],
    indices = [Index("sessionId"), Index("questionId")],
    foreignKeys = [
        ForeignKey(
            entity = QuizSessionEntity::class,
            parentColumns = ["id"],
            childColumns = ["sessionId"],
            onDelete = ForeignKey.CASCADE
        )
    ]
)
data class QuizSessionQuestionEntity(
    val sessionId: String,
    val questionId: Long,
    val questionUuid: String = "",
    val orderIndex: Int,
    val selectedAnswer: String? = null,
    val submitted: Boolean = false,
    val isCorrect: Boolean? = null,
    val isMarked: Boolean = false,
    val markType: String? = null, // difficult, uncertain, guessed
    val elapsedMs: Long = 0L,
    val answeredAt: Long? = null,
    val scoreAwarded: Float = 0f,
    val attempts: Int = 0
)

@Entity(tableName = "quiz_presets", indices = [Index("mode")])
data class QuizPresetEntity(
    @PrimaryKey val id: String,
    val name: String,
    val mode: String,
    val configJson: String,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

// ==================== Wrong book, bookmarks, notes, flashcards ====================

@Entity(tableName = "bookmarks", indices = [Index("groupName")])
data class BookmarkEntity(
    @PrimaryKey val questionId: Long,
    val groupName: String = "默认分组",
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "question_notes", indices = [Index("questionId"), Index("updatedAt")])
data class QuestionNoteEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val questionId: Long? = null,
    val knowledgePointId: String? = null,
    val title: String = "",
    val content: String,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "flashcards", indices = [Index("groupId"), Index("dueAt"), Index("questionId")])
data class FlashcardEntity(
    @PrimaryKey val id: String,
    val groupId: String = "默认分组",
    val questionId: Long? = null,
    val questionUuid: String? = null,
    val front: String,
    val back: String,
    val mediaJson: String? = null,
    val dueAt: Long = System.currentTimeMillis(),
    val stability: Float = 0f,
    val difficulty: Float = 0f,
    val elapsedDays: Float = 0f,
    val scheduledDays: Float = 0f,
    val reps: Int = 0,
    val lapses: Int = 0,
    val state: Int = 0,
    val lastReviewAt: Long? = null,
    val lastRating: Int? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

// ==================== Goals & profiles ====================

@Entity(tableName = "study_profiles")
data class StudyProfileEntity(
    @PrimaryKey val id: String,
    val name: String,
    val examName: String? = null,
    val examDate: Long? = null,
    val isDefault: Boolean = false,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "study_goals", indices = [Index("profileId")])
data class StudyGoalEntity(
    @PrimaryKey val id: String,
    val profileId: String = "default",
    val title: String = "",
    val dailyQuestions: Int = 0,
    val dailyReviews: Int = 0,
    val dailyMinutes: Int = 0,
    val examDate: Long? = null,
    val active: Boolean = true,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

// ==================== AI tasks & knowledge ====================

@Entity(tableName = "ai_tasks", indices = [Index("status"), Index("createdAt")])
data class AiTaskEntity(
    @PrimaryKey val id: String,
    val name: String,
    val type: String, // explain, check_answer, fix_format, analyze_options, extract_tags, similar, flashcards, mnemonics, error_analysis, translate, generate_bank
    val status: String = "pending", // pending, running, paused, completed, cancelled, failed
    val configJson: String = "{}",
    val promptTemplate: String = "",
    val modelConfigId: String? = null,
    val totalItems: Int = 0,
    val completedItems: Int = 0,
    val failedItems: Int = 0,
    val skippedItems: Int = 0,
    val concurrency: Int = 2,
    val intervalMs: Long = 500L,
    val timeoutMs: Long = 60_000L,
    val maxCostUsd: Double? = null,
    val inputTokens: Long = 0L,
    val outputTokens: Long = 0L,
    val costUsd: Double = 0.0,
    val errorMessage: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "ai_task_items", indices = [Index("taskId"), Index("status")])
data class AiTaskItemEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val taskId: String,
    val questionId: Long? = null,
    val itemIndex: Int,
    val status: String = "pending", // pending, running, done, failed, skipped, applied, rejected
    val inputJson: String? = null,
    val resultJson: String? = null,
    val draftJson: String? = null,
    val error: String? = null,
    val attempts: Int = 0,
    val inputTokens: Long = 0L,
    val outputTokens: Long = 0L,
    val costUsd: Double = 0.0,
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "knowledge_points", indices = [Index("parentId"), Index(value = ["name"], unique = true)])
data class KnowledgePointEntity(
    @PrimaryKey val id: String,
    val name: String,
    val parentId: String? = null,
    val description: String? = null,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "question_knowledge_points",
    primaryKeys = ["questionUuid", "knowledgePointId"],
    indices = [Index("knowledgePointId"), Index("questionUuid")]
)
data class QuestionKnowledgePointEntity(
    val questionUuid: String,
    val knowledgePointId: String
)

// ==================== History, revisions, sync ====================

@Entity(tableName = "bank_revisions", indices = [Index("bankId"), Index("createdAt")])
data class BankRevisionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val bankId: String,
    val revision: Int,
    val reason: String,
    val snapshotJson: String,
    val createdAt: Long = System.currentTimeMillis(),
    val rolledBack: Boolean = false
)

@Entity(tableName = "sync_states")
data class SyncStateEntity(
    @PrimaryKey val key: String,
    val lastSyncAt: Long = 0L,
    val lastHash: String? = null,
    val status: String = "idle",
    val message: String? = null,
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "sync_logs", indices = [Index("createdAt")])
data class SyncLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val category: String,
    val level: String = "info",
    val message: String,
    val createdAt: Long = System.currentTimeMillis()
)
