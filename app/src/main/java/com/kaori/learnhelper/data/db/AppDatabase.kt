package com.kaori.learnhelper.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        QuestionEntity::class,
        QuestionBankEntity::class,
        BankFolderEntity::class,
        WrongAnswerEntity::class,
        CustomExplanationEntity::class,
        ChatMessageEntity::class,
        QuizSummaryEntity::class,
        AnswerAttemptEntity::class,
        QuestionProgressEntity::class,
        ReviewScheduleEntity::class,
        ReviewLogEntity::class,
        QuizSessionEntity::class,
        QuizSessionQuestionEntity::class,
        QuizPresetEntity::class,
        BookmarkEntity::class,
        QuestionNoteEntity::class,
        FlashcardEntity::class,
        StudyProfileEntity::class,
        StudyGoalEntity::class,
        AiTaskEntity::class,
        AiTaskItemEntity::class,
        KnowledgePointEntity::class,
        QuestionKnowledgePointEntity::class,
        BankRevisionEntity::class,
        SyncStateEntity::class,
        SyncLogEntity::class
    ],
    version = 4,
    exportSchema = true
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun questionDao(): QuestionDao
    abstract fun bankDao(): QuestionBankDao
    abstract fun folderDao(): BankFolderDao
    abstract fun wrongAnswerDao(): WrongAnswerDao
    abstract fun customExplanationDao(): CustomExplanationDao
    abstract fun chatMessageDao(): ChatMessageDao
    abstract fun quizSummaryDao(): QuizSummaryDao
    abstract fun answerAttemptDao(): AnswerAttemptDao
    abstract fun progressDao(): QuestionProgressDao
    abstract fun reviewScheduleDao(): ReviewScheduleDao
    abstract fun reviewLogDao(): ReviewLogDao
    abstract fun quizSessionDao(): QuizSessionDao
    abstract fun quizSessionQuestionDao(): QuizSessionQuestionDao
    abstract fun quizPresetDao(): QuizPresetDao
    abstract fun bookmarkDao(): BookmarkDao
    abstract fun noteDao(): QuestionNoteDao
    abstract fun flashcardDao(): FlashcardDao
    abstract fun profileDao(): StudyProfileDao
    abstract fun goalDao(): StudyGoalDao
    abstract fun aiTaskDao(): AiTaskDao
    abstract fun aiTaskItemDao(): AiTaskItemDao
    abstract fun knowledgePointDao(): KnowledgePointDao
    abstract fun questionKnowledgePointDao(): QuestionKnowledgePointDao
    abstract fun bankRevisionDao(): BankRevisionDao
    abstract fun syncStateDao(): SyncStateDao
    abstract fun syncLogDao(): SyncLogDao

    companion object {
        @Volatile
        private var instance: AppDatabase? = null

        fun getInstance(context: Context): AppDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "learn_helper.db"
                )
                    .addMigrations(DatabaseMigrations.MIGRATION_3_4)
                    .build()
                    .also { instance = it }
            }
        }

        /** For tests / backup restore using an isolated in-memory or file database. */
        fun buildInMemory(context: Context): AppDatabase =
            Room.inMemoryDatabaseBuilder(context.applicationContext, AppDatabase::class.java)
                .addMigrations(DatabaseMigrations.MIGRATION_3_4)
                .build()
    }
}

object DatabaseMigrations {
    val MIGRATION_3_4 = object : Migration(3, 4) {
        override fun migrate(db: SupportSQLiteDatabase) {
            // --- questions ---
            db.execSQL("ALTER TABLE questions ADD COLUMN uuid TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE questions ADD COLUMN contentHash TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE questions ADD COLUMN difficulty INTEGER NOT NULL DEFAULT 3")
            db.execSQL("ALTER TABLE questions ADD COLUMN tagsJson TEXT")
            db.execSQL("ALTER TABLE questions ADD COLUMN knowledgePointsJson TEXT")
            db.execSQL("ALTER TABLE questions ADD COLUMN source TEXT")
            db.execSQL("ALTER TABLE questions ADD COLUMN reference TEXT")
            db.execSQL("ALTER TABLE questions ADD COLUMN score REAL NOT NULL DEFAULT 1.0")
            db.execSQL("ALTER TABLE questions ADD COLUMN groupId TEXT")
            db.execSQL("ALTER TABLE questions ADD COLUMN extraJson TEXT")
            db.execSQL("ALTER TABLE questions ADD COLUMN isArchived INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE questions ADD COLUMN isUserEdited INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE questions ADD COLUMN conflictUpstreamJson TEXT")
            db.execSQL("ALTER TABLE questions ADD COLUMN sortOrder INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE questions ADD COLUMN deletedAt INTEGER")
            db.execSQL("ALTER TABLE questions ADD COLUMN mediaJson TEXT")
            db.execSQL(
                "UPDATE questions SET uuid = lower(hex(randomblob(4))) || '-' || lower(hex(randomblob(2))) || '-4' || " +
                    "substr(lower(hex(randomblob(2))), 2) || '-' || substr('89ab', abs(random()) % 4 + 1, 1) || " +
                    "substr(lower(hex(randomblob(2))), 2) || '-' || lower(hex(randomblob(6))) WHERE uuid = ''"
            )
            db.execSQL("UPDATE questions SET contentHash = 'legacy:' || bankId || ':' || stringId WHERE contentHash = ''")
            db.execSQL("UPDATE questions SET sortOrder = number WHERE sortOrder = 0")
            db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_questions_uuid` ON `questions` (`uuid`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_questions_bankId` ON `questions` (`bankId`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_questions_bankId_stringId` ON `questions` (`bankId`, `stringId`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_questions_groupId` ON `questions` (`groupId`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_questions_deletedAt` ON `questions` (`deletedAt`)")

            // --- question_banks ---
            db.execSQL("ALTER TABLE question_banks ADD COLUMN folderId TEXT")
            db.execSQL("ALTER TABLE question_banks ADD COLUMN sortOrder INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE question_banks ADD COLUMN lastUsedAt INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE question_banks ADD COLUMN deletedAt INTEGER")
            db.execSQL("ALTER TABLE question_banks ADD COLUMN sourceUrl TEXT")
            db.execSQL("ALTER TABLE question_banks ADD COLUMN etag TEXT")
            db.execSQL("ALTER TABLE question_banks ADD COLUMN remoteVersion TEXT")
            db.execSQL("ALTER TABLE question_banks ADD COLUMN description TEXT")
            db.execSQL("ALTER TABLE question_banks ADD COLUMN createdAt INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE question_banks ADD COLUMN updatedAt INTEGER NOT NULL DEFAULT 0")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_question_banks_folderId` ON `question_banks` (`folderId`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_question_banks_deletedAt` ON `question_banks` (`deletedAt`)")

            // --- wrong_answers ---
            db.execSQL("ALTER TABLE wrong_answers ADD COLUMN wrongCount INTEGER NOT NULL DEFAULT 1")
            db.execSQL("ALTER TABLE wrong_answers ADD COLUMN lastWrongOption TEXT")
            db.execSQL("ALTER TABLE wrong_answers ADD COLUMN correctStreak INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE wrong_answers ADD COLUMN firstWrongAt INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE wrong_answers ADD COLUMN lastWrongAt INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE wrong_answers ADD COLUMN errorTag TEXT")
            db.execSQL("ALTER TABLE wrong_answers ADD COLUMN archived INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE wrong_answers ADD COLUMN manualAdded INTEGER NOT NULL DEFAULT 0")
            db.execSQL("UPDATE wrong_answers SET firstWrongAt = timestamp WHERE firstWrongAt = 0")
            db.execSQL("UPDATE wrong_answers SET lastWrongAt = timestamp WHERE lastWrongAt = 0")

            // --- chat_messages ---
            db.execSQL("ALTER TABLE chat_messages ADD COLUMN conversationId TEXT NOT NULL DEFAULT 'default'")
            db.execSQL("ALTER TABLE chat_messages ADD COLUMN branchId TEXT NOT NULL DEFAULT 'main'")
            db.execSQL("ALTER TABLE chat_messages ADD COLUMN modelConfigId TEXT")
            db.execSQL("ALTER TABLE chat_messages ADD COLUMN parentId INTEGER")
            db.execSQL("ALTER TABLE chat_messages ADD COLUMN isDeleted INTEGER NOT NULL DEFAULT 0")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_chat_messages_questionId_branchId` ON `chat_messages` (`questionId`, `branchId`)")

            // --- quiz_summaries ---
            db.execSQL("ALTER TABLE quiz_summaries ADD COLUMN sessionId TEXT")
            db.execSQL("ALTER TABLE quiz_summaries ADD COLUMN profileId TEXT NOT NULL DEFAULT 'default'")
            db.execSQL("ALTER TABLE quiz_summaries ADD COLUMN mode TEXT")
            db.execSQL("ALTER TABLE quiz_summaries ADD COLUMN durationMs INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE quiz_summaries ADD COLUMN maxScore REAL NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE quiz_summaries ADD COLUMN score REAL")
            db.execSQL("ALTER TABLE quiz_summaries ADD COLUMN examMode INTEGER NOT NULL DEFAULT 0")

            // --- new tables ---
            db.execSQL(CREATE_BANK_FOLDERS)
            db.execSQL(CREATE_ANSWER_ATTEMPTS)
            db.execSQL(CREATE_PROGRESS)
            db.execSQL(CREATE_REVIEW_SCHEDULES)
            db.execSQL(CREATE_REVIEW_LOGS)
            db.execSQL(CREATE_QUIZ_SESSIONS)
            db.execSQL(CREATE_QUIZ_SESSION_QUESTIONS)
            db.execSQL(CREATE_QUIZ_PRESETS)
            db.execSQL(CREATE_BOOKMARKS)
            db.execSQL(CREATE_NOTES)
            db.execSQL(CREATE_FLASHCARDS)
            db.execSQL(CREATE_PROFILES)
            db.execSQL(CREATE_GOALS)
            db.execSQL(CREATE_AI_TASKS)
            db.execSQL(CREATE_AI_TASK_ITEMS)
            db.execSQL(CREATE_KNOWLEDGE_POINTS)
            db.execSQL(CREATE_QUESTION_KNOWLEDGE)
            db.execSQL(CREATE_BANK_REVISIONS)
            db.execSQL(CREATE_SYNC_STATES)
            db.execSQL(CREATE_SYNC_LOGS)

            db.execSQL("CREATE INDEX IF NOT EXISTS `index_bank_folders_parentId` ON `bank_folders` (`parentId`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_wrong_answers_questionId` ON `wrong_answers` (`questionId`)")
            db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_custom_explanations_questionId` ON `custom_explanations` (`questionId`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_chat_messages_questionId` ON `chat_messages` (`questionId`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_answer_attempts_questionId` ON `answer_attempts` (`questionId`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_answer_attempts_sessionId` ON `answer_attempts` (`sessionId`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_answer_attempts_createdAt` ON `answer_attempts` (`createdAt`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_answer_attempts_profileId` ON `answer_attempts` (`profileId`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_question_progress_questionUuid` ON `question_progress` (`questionUuid`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_question_progress_status` ON `question_progress` (`status`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_question_progress_lastAnsweredAt` ON `question_progress` (`lastAnsweredAt`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_review_schedules_dueAt` ON `review_schedules` (`dueAt`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_review_schedules_questionUuid` ON `review_schedules` (`questionUuid`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_review_logs_questionId` ON `review_logs` (`questionId`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_review_logs_reviewedAt` ON `review_logs` (`reviewedAt`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_quiz_sessions_profileId` ON `quiz_sessions` (`profileId`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_quiz_sessions_status` ON `quiz_sessions` (`status`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_quiz_sessions_updatedAt` ON `quiz_sessions` (`updatedAt`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_quiz_session_questions_sessionId` ON `quiz_session_questions` (`sessionId`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_quiz_session_questions_questionId` ON `quiz_session_questions` (`questionId`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_quiz_presets_mode` ON `quiz_presets` (`mode`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_bookmarks_groupName` ON `bookmarks` (`groupName`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_question_notes_questionId` ON `question_notes` (`questionId`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_question_notes_updatedAt` ON `question_notes` (`updatedAt`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_flashcards_groupId` ON `flashcards` (`groupId`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_flashcards_dueAt` ON `flashcards` (`dueAt`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_flashcards_questionId` ON `flashcards` (`questionId`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_study_goals_profileId` ON `study_goals` (`profileId`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_ai_tasks_status` ON `ai_tasks` (`status`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_ai_tasks_createdAt` ON `ai_tasks` (`createdAt`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_ai_task_items_taskId` ON `ai_task_items` (`taskId`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_ai_task_items_status` ON `ai_task_items` (`status`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_knowledge_points_parentId` ON `knowledge_points` (`parentId`)")
            db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_knowledge_points_name` ON `knowledge_points` (`name`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_question_knowledge_points_knowledgePointId` ON `question_knowledge_points` (`knowledgePointId`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_question_knowledge_points_questionUuid` ON `question_knowledge_points` (`questionUuid`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_bank_revisions_bankId` ON `bank_revisions` (`bankId`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_bank_revisions_createdAt` ON `bank_revisions` (`createdAt`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_sync_logs_createdAt` ON `sync_logs` (`createdAt`)")

            // default profile / goal for existing users
            db.execSQL("INSERT OR IGNORE INTO study_profiles (id, name, examName, examDate, isDefault, createdAt) VALUES ('default', '默认学习档案', NULL, NULL, 1, strftime('%s','now') * 1000)")
        }
    }

    private const val CREATE_BANK_FOLDERS = "CREATE TABLE IF NOT EXISTS `bank_folders` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `parentId` TEXT, `sortOrder` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, PRIMARY KEY(`id`))"
    private const val CREATE_ANSWER_ATTEMPTS = "CREATE TABLE IF NOT EXISTS `answer_attempts` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `questionId` INTEGER NOT NULL, `questionUuid` TEXT NOT NULL, `sessionId` TEXT, `userAnswer` TEXT NOT NULL, `correct` INTEGER NOT NULL, `isFirstAttempt` INTEGER NOT NULL, `elapsedMs` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, `mode` TEXT, `profileId` TEXT NOT NULL, `rating` INTEGER, `aiScore` REAL, `scoreAwarded` REAL NOT NULL)"
    private const val CREATE_PROGRESS = "CREATE TABLE IF NOT EXISTS `question_progress` (`questionId` INTEGER NOT NULL, `profileId` TEXT NOT NULL, `questionUuid` TEXT NOT NULL, `status` TEXT NOT NULL, `totalAttempts` INTEGER NOT NULL, `correctAttempts` INTEGER NOT NULL, `wrongCount` INTEGER NOT NULL, `consecutiveCorrect` INTEGER NOT NULL, `firstAnsweredAt` INTEGER, `lastAnsweredAt` INTEGER, `lastCorrectAt` INTEGER, `lastAnswer` TEXT, `avgElapsedMs` INTEGER NOT NULL, `mastery` REAL NOT NULL, `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`questionId`, `profileId`))"
    private const val CREATE_REVIEW_SCHEDULES = "CREATE TABLE IF NOT EXISTS `review_schedules` (`questionId` INTEGER NOT NULL, `profileId` TEXT NOT NULL, `questionUuid` TEXT NOT NULL, `dueAt` INTEGER NOT NULL, `stability` REAL NOT NULL, `difficulty` REAL NOT NULL, `elapsedDays` REAL NOT NULL, `scheduledDays` REAL NOT NULL, `reps` INTEGER NOT NULL, `lapses` INTEGER NOT NULL, `state` INTEGER NOT NULL, `lastReviewAt` INTEGER, `lastRating` INTEGER, PRIMARY KEY(`questionId`, `profileId`))"
    private const val CREATE_REVIEW_LOGS = "CREATE TABLE IF NOT EXISTS `review_logs` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `questionId` INTEGER NOT NULL, `profileId` TEXT NOT NULL, `rating` INTEGER NOT NULL, `state` INTEGER NOT NULL, `dueAt` INTEGER NOT NULL, `stability` REAL NOT NULL, `difficulty` REAL NOT NULL, `elapsedMs` INTEGER NOT NULL, `reviewedAt` INTEGER NOT NULL)"
    private const val CREATE_QUIZ_SESSIONS = "CREATE TABLE IF NOT EXISTS `quiz_sessions` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `bankIdsJson` TEXT NOT NULL, `mode` TEXT NOT NULL, `presetId` TEXT, `isExam` INTEGER NOT NULL, `randomSeed` INTEGER NOT NULL, `currentIndex` INTEGER NOT NULL, `startedAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, `finishedAt` INTEGER, `durationLimitSec` INTEGER, `timeSpentMs` INTEGER NOT NULL, `status` TEXT NOT NULL, `profileId` TEXT NOT NULL, `settingsJson` TEXT, `filterJson` TEXT, `score` REAL, `maxScore` REAL, PRIMARY KEY(`id`))"
    private const val CREATE_QUIZ_SESSION_QUESTIONS = "CREATE TABLE IF NOT EXISTS `quiz_session_questions` (`sessionId` TEXT NOT NULL, `questionId` INTEGER NOT NULL, `questionUuid` TEXT NOT NULL, `orderIndex` INTEGER NOT NULL, `selectedAnswer` TEXT, `submitted` INTEGER NOT NULL, `isCorrect` INTEGER, `isMarked` INTEGER NOT NULL, `markType` TEXT, `elapsedMs` INTEGER NOT NULL, `answeredAt` INTEGER, `scoreAwarded` REAL NOT NULL, `attempts` INTEGER NOT NULL, PRIMARY KEY(`sessionId`, `questionId`), FOREIGN KEY(`sessionId`) REFERENCES `quiz_sessions`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )"
    private const val CREATE_QUIZ_PRESETS = "CREATE TABLE IF NOT EXISTS `quiz_presets` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `mode` TEXT NOT NULL, `configJson` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`id`))"
    private const val CREATE_BOOKMARKS = "CREATE TABLE IF NOT EXISTS `bookmarks` (`questionId` INTEGER NOT NULL, `groupName` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, PRIMARY KEY(`questionId`))"
    private const val CREATE_NOTES = "CREATE TABLE IF NOT EXISTS `question_notes` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `questionId` INTEGER, `knowledgePointId` TEXT, `title` TEXT NOT NULL, `content` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL)"
    private const val CREATE_FLASHCARDS = "CREATE TABLE IF NOT EXISTS `flashcards` (`id` TEXT NOT NULL, `groupId` TEXT NOT NULL, `questionId` INTEGER, `questionUuid` TEXT, `front` TEXT NOT NULL, `back` TEXT NOT NULL, `mediaJson` TEXT, `dueAt` INTEGER NOT NULL, `stability` REAL NOT NULL, `difficulty` REAL NOT NULL, `elapsedDays` REAL NOT NULL, `scheduledDays` REAL NOT NULL, `reps` INTEGER NOT NULL, `lapses` INTEGER NOT NULL, `state` INTEGER NOT NULL, `lastReviewAt` INTEGER, `lastRating` INTEGER, `createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`id`))"
    private const val CREATE_PROFILES = "CREATE TABLE IF NOT EXISTS `study_profiles` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `examName` TEXT, `examDate` INTEGER, `isDefault` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, PRIMARY KEY(`id`))"
    private const val CREATE_GOALS = "CREATE TABLE IF NOT EXISTS `study_goals` (`id` TEXT NOT NULL, `profileId` TEXT NOT NULL, `title` TEXT NOT NULL, `dailyQuestions` INTEGER NOT NULL, `dailyReviews` INTEGER NOT NULL, `dailyMinutes` INTEGER NOT NULL, `examDate` INTEGER, `active` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`id`))"
    private const val CREATE_AI_TASKS = "CREATE TABLE IF NOT EXISTS `ai_tasks` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `type` TEXT NOT NULL, `status` TEXT NOT NULL, `configJson` TEXT NOT NULL, `promptTemplate` TEXT NOT NULL, `modelConfigId` TEXT, `totalItems` INTEGER NOT NULL, `completedItems` INTEGER NOT NULL, `failedItems` INTEGER NOT NULL, `skippedItems` INTEGER NOT NULL, `concurrency` INTEGER NOT NULL, `intervalMs` INTEGER NOT NULL, `timeoutMs` INTEGER NOT NULL, `maxCostUsd` REAL, `inputTokens` INTEGER NOT NULL, `outputTokens` INTEGER NOT NULL, `costUsd` REAL NOT NULL, `errorMessage` TEXT, `createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`id`))"
    private const val CREATE_AI_TASK_ITEMS = "CREATE TABLE IF NOT EXISTS `ai_task_items` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `taskId` TEXT NOT NULL, `questionId` INTEGER, `itemIndex` INTEGER NOT NULL, `status` TEXT NOT NULL, `inputJson` TEXT, `resultJson` TEXT, `draftJson` TEXT, `error` TEXT, `attempts` INTEGER NOT NULL, `inputTokens` INTEGER NOT NULL, `outputTokens` INTEGER NOT NULL, `costUsd` REAL NOT NULL, `updatedAt` INTEGER NOT NULL)"
    private const val CREATE_KNOWLEDGE_POINTS = "CREATE TABLE IF NOT EXISTS `knowledge_points` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `parentId` TEXT, `description` TEXT, `createdAt` INTEGER NOT NULL, PRIMARY KEY(`id`))"
    private const val CREATE_QUESTION_KNOWLEDGE = "CREATE TABLE IF NOT EXISTS `question_knowledge_points` (`questionUuid` TEXT NOT NULL, `knowledgePointId` TEXT NOT NULL, PRIMARY KEY(`questionUuid`, `knowledgePointId`))"
    private const val CREATE_BANK_REVISIONS = "CREATE TABLE IF NOT EXISTS `bank_revisions` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `bankId` TEXT NOT NULL, `revision` INTEGER NOT NULL, `reason` TEXT NOT NULL, `snapshotJson` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, `rolledBack` INTEGER NOT NULL)"
    private const val CREATE_SYNC_STATES = "CREATE TABLE IF NOT EXISTS `sync_states` (`key` TEXT NOT NULL, `lastSyncAt` INTEGER NOT NULL, `lastHash` TEXT, `status` TEXT NOT NULL, `message` TEXT, `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`key`))"
    private const val CREATE_SYNC_LOGS = "CREATE TABLE IF NOT EXISTS `sync_logs` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `category` TEXT NOT NULL, `level` TEXT NOT NULL, `message` TEXT NOT NULL, `createdAt` INTEGER NOT NULL)"
}
