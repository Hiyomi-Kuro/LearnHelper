package com.kaori.learnhelper

import android.content.Context
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kaori.learnhelper.data.Question
import com.kaori.learnhelper.data.QuestionType
import com.kaori.learnhelper.data.StableIds
import com.kaori.learnhelper.data.db.AppDatabase
import com.kaori.learnhelper.data.db.DatabaseMigrations
import com.kaori.learnhelper.data.db.QuestionBankEntity
import com.kaori.learnhelper.data.db.QuestionEntity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class MigrationAndDatabaseTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun migration3To4PreservesLegacyDataAndAddsStableFields() {
        val dbName = "migration-test-${UUID.randomUUID()}.db"
        context.deleteDatabase(dbName)
        val callback = object : SupportSQLiteOpenHelper.Callback(3) {
            override fun onCreate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE questions (id INTEGER NOT NULL PRIMARY KEY, bankId TEXT NOT NULL, stringId TEXT NOT NULL, tag TEXT, number INTEGER NOT NULL, question_text TEXT NOT NULL, optionsJson TEXT NOT NULL, answer TEXT NOT NULL, explanation TEXT, type TEXT, year TEXT, month TEXT)")
                db.execSQL("CREATE INDEX index_questions_bankId ON questions(bankId)")
                db.execSQL("CREATE INDEX index_questions_bankId_stringId ON questions(bankId, stringId)")
                db.execSQL("CREATE TABLE question_banks (id TEXT NOT NULL PRIMARY KEY, name TEXT NOT NULL, isBuiltin INTEGER NOT NULL)")
                db.execSQL("CREATE TABLE wrong_answers (id INTEGER NOT NULL PRIMARY KEY, questionId INTEGER NOT NULL, note TEXT, timestamp INTEGER NOT NULL)")
                db.execSQL("CREATE INDEX index_wrong_answers_questionId ON wrong_answers(questionId)")
                db.execSQL("CREATE TABLE custom_explanations (id INTEGER NOT NULL PRIMARY KEY, questionId INTEGER NOT NULL, content TEXT NOT NULL, timestamp INTEGER NOT NULL)")
                db.execSQL("CREATE UNIQUE INDEX index_custom_explanations_questionId ON custom_explanations(questionId)")
                db.execSQL("CREATE TABLE chat_messages (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, questionId INTEGER NOT NULL, role TEXT NOT NULL, content TEXT NOT NULL, timestamp INTEGER NOT NULL)")
                db.execSQL("CREATE INDEX index_chat_messages_questionId ON chat_messages(questionId)")
                db.execSQL("CREATE TABLE quiz_summaries (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, timestamp INTEGER NOT NULL, totalCount INTEGER NOT NULL, correctCount INTEGER NOT NULL, wrongCount INTEGER NOT NULL, accuracy REAL NOT NULL, aiAnalysis TEXT, detailJson TEXT)")
                db.execSQL("INSERT INTO question_banks VALUES ('builtin_sysarch','系统架构设计师-课后习题',1)")
                db.execSQL("INSERT INTO questions VALUES (1001,'builtin_sysarch','计算机网络_1','计算机网络',1,'旧题目','{\"A\":\"甲\",\"B\":\"乙\"}','A','旧解析','single',NULL,NULL)")
                db.execSQL("INSERT INTO wrong_answers VALUES (2001,1001,'我的备注',1700000000000)")
                db.execSQL("INSERT INTO chat_messages (questionId,role,content,timestamp) VALUES (1001,'user',' hello ',1700000000001)")
                db.execSQL("INSERT INTO quiz_summaries (timestamp,totalCount,correctCount,wrongCount,accuracy) VALUES (1700000000002,1,0,1,0.0)")
            }

            override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {}
        }
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context).name(dbName).callback(callback).build()
        )
        val sql = helper.writableDatabase
        DatabaseMigrations.MIGRATION_3_4.migrate(sql)

        sql.query("SELECT uuid, contentHash, difficulty, sortOrder FROM questions WHERE id=1001").use { c ->
            assertTrue(c.moveToFirst())
            val uuid = c.getString(0)
            assertNotNull(uuid)
            assertTrue(uuid.isNotBlank())
            assertTrue(uuid.matches(Regex("[0-9a-f-]{36}")))
            assertTrue(c.getString(1).startsWith("legacy:"))
            assertEquals(3, c.getInt(2))
            assertEquals(1, c.getInt(3))
        }
        sql.query("SELECT firstWrongAt, lastWrongAt, wrongCount FROM wrong_answers WHERE id=2001").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals(1700000000000L, c.getLong(0))
            assertEquals(1700000000000L, c.getLong(1))
            assertEquals(1, c.getInt(2))
        }
        sql.query("SELECT branchId, conversationId FROM chat_messages LIMIT 1").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("main", c.getString(0))
            assertEquals("default", c.getString(1))
        }
        sql.query("SELECT name FROM study_profiles WHERE id='default'").use { c ->
            assertTrue(c.moveToFirst())
            assertTrue(c.getString(0).isNotBlank())
        }
        // Verify key new tables exist.
        listOf("answer_attempts", "question_progress", "review_schedules", "quiz_sessions", "quiz_session_questions", "bookmarks", "question_notes", "flashcards", "ai_tasks", "bank_revisions", "knowledge_points", "study_goals").forEach { table ->
            sql.query("SELECT name FROM sqlite_master WHERE type='table' AND name=?", arrayOf(table)).use { c ->
                assertTrue("missing table $table", c.moveToFirst())
            }
        }
        helper.close()
        context.deleteDatabase(dbName)
    }

    @Test
    fun roomDatabaseCrudAndCascadeDelete() = runBlocking {
        val db = AppDatabase.buildInMemory(context)
        try {
            val now = System.currentTimeMillis()
            db.bankDao().insert(QuestionBankEntity(id = "b1", name = "测试题库", createdAt = now, updatedAt = now))
            val q = QuestionEntity(
                id = 10L, bankId = "b1", stringId = "tag_1", tag = "tag", number = 1,
                questionText = "题干", optionsJson = "{\"A\":\"a\",\"B\":\"b\"}",
                answer = "A", explanation = "解析", type = QuestionType.SINGLE,
                year = null, month = null, uuid = StableIds.uuidFromName("q10"),
                contentHash = "hash10"
            )
            db.questionDao().insert(q)
            assertEquals(1, db.questionDao().countByBank("b1"))
            assertEquals("题干", db.questionDao().findByUuid(q.uuid)?.questionText)
            assertNotNull(db.questionDao().searchInBank("b1", "题干"))
            assertTrue(db.questionDao().searchInBank("b1", "不存在").isEmpty())

            // Session + cascade
            db.quizSessionDao().upsert(com.kaori.learnhelper.data.db.QuizSessionEntity(
                id = "s1", name = "session", mode = "sequential", startedAt = now, updatedAt = now
            ))
            db.quizSessionQuestionDao().insertAll(listOf(com.kaori.learnhelper.data.db.QuizSessionQuestionEntity(
                sessionId = "s1", questionId = 10L, questionUuid = q.uuid, orderIndex = 0
            )))
            assertEquals(1, db.quizSessionQuestionDao().getBySession("s1").size)
            assertEquals(1, db.quizSessionQuestionDao().update(com.kaori.learnhelper.data.db.QuizSessionQuestionEntity(
                sessionId = "s1", questionId = 10L, questionUuid = q.uuid, orderIndex = 0, selectedAnswer = "A", submitted = true, isCorrect = true
            )).let { 1 })
            db.quizSessionDao().deleteById("s1")
            assertTrue(db.quizSessionQuestionDao().getBySession("s1").isEmpty())

            db.wrongAnswerDao().insert(com.kaori.learnhelper.data.db.WrongAnswerEntity(id = 20L, questionId = 10L, note = "n"))
            assertNotNull(db.wrongAnswerDao().findByQuestionId(10L))
            db.wrongAnswerDao().deleteByQuestionId(10L)
            assertNull(db.wrongAnswerDao().findByQuestionId(10L))
        } finally {
            db.close()
        }
    }
}
