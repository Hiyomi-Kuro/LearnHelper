package com.kaori.learnhelper.data

import com.kaori.learnhelper.data.db.QuestionEntity

data class QuestionBank(
    val id: String,
    val name: String,
    val questionCount: Int,
    val hasMultiChoice: Boolean = false,
    val isBuiltin: Boolean = false,
    val folderId: String? = null,
    val sortOrder: Int = 0,
    val lastUsedAt: Long = 0L,
    val deletedAt: Long? = null,
    val sourceUrl: String? = null,
    val etag: String? = null,
    val remoteVersion: String? = null,
    val description: String? = null,
    val updatedAt: Long = 0L
)

data class RelatedDataCount(
    val chatCount: Int,
    val wrongCount: Int,
    val explanationCount: Int,
    val bookmarkCount: Int = 0,
    val noteCount: Int = 0,
    val attemptCount: Int = 0
) {
    val hasAny: Boolean get() = chatCount > 0 || wrongCount > 0 || explanationCount > 0 ||
        bookmarkCount > 0 || noteCount > 0 || attemptCount > 0
}

object QuizMode {
    const val SEQUENTIAL = "sequential"
    const val RANDOM = "random"
    const val RECITE = "recite"
    const val WRONG_REVIEW = "wrong_review"
    const val MIXED = "mixed"
    const val UNSEEN = "unseen"
    const val SMART_REVIEW = "smart_review"
    const val WEAK_REINFORCE = "weak_reinforce"
    const val HIGH_FREQ_WRONG = "high_freq_wrong"
    const val BOOKMARK = "bookmark"
    const val CUSTOM = "custom"
    const val MOCK_EXAM = "mock_exam"
    const val DAILY_CHALLENGE = "daily_challenge"
    const val QUICK = "quick"

    fun label(mode: String): String = when (mode) {
        SEQUENTIAL -> "顺序刷题"
        RANDOM -> "随机刷题"
        RECITE -> "背诵模式"
        WRONG_REVIEW -> "错题复习"
        MIXED -> "混合模式"
        UNSEEN -> "未做题"
        SMART_REVIEW -> "智能复习"
        WEAK_REINFORCE -> "薄弱题强化"
        HIGH_FREQ_WRONG -> "高频错题"
        BOOKMARK -> "收藏题"
        CUSTOM -> "自定义刷题"
        MOCK_EXAM -> "模拟考试"
        DAILY_CHALLENGE -> "每日挑战"
        QUICK -> "快速刷题"
        else -> mode
    }
}

enum class ImportStrategy { MERGE, OVERWRITE, APPEND, SKIP_DUPLICATES }

data class ImportPreview(
    val sourceName: String,
    val format: String,
    val questions: List<Question>,
    val errors: List<String>,
    val duplicateCount: Int = 0,
    val warnings: List<String> = emptyList()
)

data class ImportResult(
    val bankId: String?,
    val bankName: String,
    val added: Int,
    val updated: Int,
    val skipped: Int,
    val archived: Int,
    val errors: List<String> = emptyList()
)

data class BankRevisionInfo(
    val id: Long,
    val bankId: String,
    val revision: Int,
    val reason: String,
    val createdAt: Long,
    val rolledBack: Boolean,
    val questionCount: Int
)

data class StudyStats(
    val totalAttempts: Int = 0,
    val distinctQuestions: Int = 0,
    val todayAttempts: Int = 0,
    val last7Attempts: Int = 0,
    val last30Attempts: Int = 0,
    val customAttempts: Int = 0,
    val correctRate: Float = 0f,
    val firstCorrectRate: Float = 0f,
    val totalDurationMs: Long = 0L,
    val avgDurationMs: Long = 0L,
    val coverage: Float = 0f,
    val unseenCount: Int = 0,
    val masteredCount: Int = 0,
    val weakCount: Int = 0,
    val dueCount: Int = 0,
    val streakDays: Int = 0,
    val heatmap: Map<String, Int> = emptyMap(),
    val dailyTrend: List<DailyStat> = emptyList(),
    val topWrongQuestions: List<Pair<Long, Int>> = emptyList(),
    val knowledgeMastery: List<KnowledgeMastery> = emptyList(),
    val examTrend: List<ExamTrendPoint> = emptyList(),
    val reviewCompleted30d: Int = 0
)

data class DailyStat(
    val date: String,
    val attempts: Int,
    val correct: Int,
    val durationMs: Long
) {
    val accuracy: Float get() = if (attempts == 0) 0f else correct.toFloat() / attempts
}

data class KnowledgeMastery(
    val knowledgePoint: String,
    val total: Int,
    val mastered: Int,
    val accuracy: Float
)

data class ExamTrendPoint(
    val timestamp: Long,
    val score: Float,
    val maxScore: Float
)

data class WrongQuestionItem(
    val entity: com.kaori.learnhelper.data.db.WrongAnswerEntity,
    val question: Question
)

data class QuestionHistoryItem(
    val attempt: com.kaori.learnhelper.data.db.AnswerAttemptEntity,
    val question: Question?
)

data class DueReviewItem(
    val question: Question,
    val schedule: com.kaori.learnhelper.data.db.ReviewScheduleEntity,
    val progress: com.kaori.learnhelper.data.db.QuestionProgressEntity?
)

data class SessionWithProgress(
    val session: com.kaori.learnhelper.data.db.QuizSessionEntity,
    val total: Int,
    val answered: Int,
    val correct: Int
)

data class QualityReport(
    val totalQuestions: Int,
    val issues: List<QuestionQualityIssue>,
    val duplicateGroups: List<List<Question>>,
    val similarGroups: List<Pair<Question, Question>>,
    val missingExplanationCount: Int
)

data class QuizFilter(
    val bankIds: List<String> = emptyList(),
    val tags: List<String> = emptyList(),
    val knowledgePoints: List<String> = emptyList(),
    val types: List<String> = emptyList(),
    val difficulties: List<Int> = emptyList(),
    val years: List<String> = emptyList(),
    val statuses: List<String> = emptyList(), // new, learning, mastered, wrong, due
    val bookmarkedOnly: Boolean = false,
    val maxAccuracy: Float? = null,
    val minWrongCount: Int? = null,
    val answeredSince: Long? = null,
    val limit: Int = 0
)

data class QuizConfig(
    val mode: String = QuizMode.SEQUENTIAL,
    val random: Boolean = false,
    val shuffleOptions: Boolean = false,
    val autoSubmitSingle: Boolean = true,
    val autoAdvance: Boolean = false,
    val hideAnswer: Boolean = false,
    val hideExplanation: Boolean = false,
    val isExam: Boolean = false,
    val durationLimitSec: Int? = null,
    val passingScore: Float? = null,
    val scorePerQuestion: Float = 1f,
    val strategy: String = "sequential", // sequential, random, weak, wrong_count, due
    val seed: Long? = null,
    val filter: QuizFilter = QuizFilter()
)

data class StudyPlanProgress(
    val goal: com.kaori.learnhelper.data.db.StudyGoalEntity,
    val todayQuestions: Int = 0,
    val todayReviews: Int = 0,
    val todayMinutes: Int = 0,
    val daysUntilExam: Long? = null,
    val remainingQuestions: Int = 0,
    val suggestedDailyQuestions: Int = 0
)

data class BackupInfo(
    val fileName: String,
    val createdAt: Long,
    val sizeBytes: Long,
    val encrypted: Boolean,
    val version: String
)

data class SyncLogInfo(
    val time: Long,
    val category: String,
    val level: String,
    val message: String
)

data class SessionBundle(
    val session: com.kaori.learnhelper.data.db.QuizSessionEntity,
    val questions: List<Question>,
    val items: List<com.kaori.learnhelper.data.db.QuizSessionQuestionEntity>,
    val config: QuizConfig
)

data class AnswerSubmissionResult(
    val grade: GradeResult,
    val progress: com.kaori.learnhelper.data.db.QuestionProgressEntity,
    val schedule: com.kaori.learnhelper.data.db.ReviewScheduleEntity,
    val wrongArchived: Boolean = false
)

data class SessionFinishResult(
    val result: QuizResult,
    val session: com.kaori.learnhelper.data.db.QuizSessionEntity,
    val summaryId: Long,
    val examScore: Float? = null,
    val maxScore: Float? = null
)

data class ConflictItem(
    val question: Question,
    val upstream: Question
)

data class AiTaskDraft(
    val item: com.kaori.learnhelper.data.db.AiTaskItemEntity,
    val question: Question?
)

data class AiTaskConfig(
    val modelConfigId: String? = null,
    val promptTemplate: String = "",
    val concurrency: Int = 2,
    val intervalMs: Long = 500L,
    val timeoutMs: Long = 90_000L,
    val maxCostUsd: Double? = null,
    val useStructuredOutput: Boolean = true,
    val targetBankId: String? = null,
    val extraJson: String = "{}"
)
