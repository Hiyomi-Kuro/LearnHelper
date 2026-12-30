package com.kaori.learnhelper.data

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.util.Base64
import androidx.room.withTransaction
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.JsonParser
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

class BackupManager(private val context: Context, private val repo: AppRepository) {
    private val gson: Gson = GsonBuilder().serializeNulls().create()
    private val prettyGson: Gson = GsonBuilder().setPrettyPrinting().serializeNulls().create()

    companion object {
        private const val FORMAT = "learnhelper-backup"
        private const val CURRENT_VERSION = 1
        private const val PBKDF2_ITERATIONS = 120_000
        private const val PREFS_NAME = "learn_helper"
    }

    data class BackupPayload(
        val format: String = FORMAT,
        val version: Int = CURRENT_VERSION,
        val createdAt: Long = System.currentTimeMillis(),
        val appVersion: String = "1.02",
        val settings: Map<String, Any?> = emptyMap(),
        val webDavPassword: String? = null,
        val llmConfigs: String? = null,
        val tables: Map<String, List<Map<String, Any?>>> = emptyMap()
    )

    data class BackupPreview(
        val fileName: String,
        val createdAt: Long,
        val version: Int,
        val encrypted: Boolean,
        val tableCounts: Map<String, Int>,
        val questionCount: Int,
        val settingsCount: Int,
        val valid: Boolean,
        val message: String
    )

    enum class RestoreMode { MERGE, OVERWRITE }

    data class RestoreSelection(
        val banks: Boolean = true,
        val learning: Boolean = true,
        val ai: Boolean = true,
        val profiles: Boolean = true,
        val settings: Boolean = true
    )

    private val tableCategories = mapOf(
        "bank_folders" to "banks",
        "question_banks" to "banks",
        "questions" to "banks",
        "wrong_answers" to "learning",
        "custom_explanations" to "learning",
        "chat_messages" to "learning",
        "quiz_summaries" to "learning",
        "answer_attempts" to "learning",
        "question_progress" to "learning",
        "review_schedules" to "learning",
        "review_logs" to "learning",
        "quiz_sessions" to "learning",
        "quiz_session_questions" to "learning",
        "quiz_presets" to "learning",
        "bookmarks" to "learning",
        "question_notes" to "learning",
        "flashcards" to "learning",
        "study_profiles" to "profiles",
        "study_goals" to "profiles",
        "ai_tasks" to "ai",
        "ai_task_items" to "ai",
        "knowledge_points" to "learning",
        "question_knowledge_points" to "learning",
        "bank_revisions" to "banks",
        "sync_states" to "learning",
        "sync_logs" to "learning"
    )

    private val backupDir: File
        get() = File(context.getExternalFilesDir("backups") ?: File(context.filesDir, "backups"), "").also { it.mkdirs() }

    suspend fun createBackupBytes(
        includeSensitive: Boolean = false,
        password: String? = null
    ): ByteArray = withContext(Dispatchers.IO) {
        if (includeSensitive && password.isNullOrBlank()) {
            throw Exception("包含 API Key 的备份必须设置加密密码")
        }
        val payload = buildPayloadData(includeSensitive)
        val payloadJson = gson.toJson(payload)
        val hash = sha256(payloadJson)
        val now = System.currentTimeMillis()
        val wrapper = if (!password.isNullOrBlank()) {
            val encrypted = encrypt(payloadJson, password)
            mapOf(
                "format" to FORMAT,
                "version" to CURRENT_VERSION,
                "createdAt" to now,
                "encrypted" to true,
                "salt" to encrypted.salt,
                "iv" to encrypted.iv,
                "ciphertext" to encrypted.ciphertext
            )
        } else {
            mapOf(
                "format" to FORMAT,
                "version" to CURRENT_VERSION,
                "createdAt" to now,
                "encrypted" to false,
                "hash" to hash,
                "payload" to JsonParser.parseString(payloadJson)
            )
        }
        prettyGson.toJson(wrapper).toByteArray(Charsets.UTF_8)
    }

    suspend fun buildPayloadData(includeSensitive: Boolean = false): BackupPayload {
        val tables = mutableMapOf<String, List<Map<String, Any?>>>()
        tableCategories.keys.forEach { table ->
            if (table == "sync_logs") return@forEach
            tables[table] = dumpTable(table)
        }
        val settings = repo.prefs.exportSettingsMap(excludeSecrets = true)
        return BackupPayload(
            settings = settings,
            webDavPassword = if (includeSensitive) repo.prefs.webDavPassword.ifBlank { null } else null,
            llmConfigs = repo.prefs.exportLlmConfigsJson(includeApiKeys = includeSensitive),
            tables = tables
        )
    }

    private fun dumpTable(table: String): List<Map<String, Any?>> {
        val sqlite = repo.database().openHelper.readableDatabase
        val result = mutableListOf<Map<String, Any?>>()
        sqlite.query("SELECT * FROM `$table`").use { c ->
            while (c.moveToNext()) {
                val row = linkedMapOf<String, Any?>()
                for (i in 0 until c.columnCount) {
                    val name = c.getColumnName(i)
                    row[name] = when (c.getType(i)) {
                        Cursor.FIELD_TYPE_NULL -> null
                        Cursor.FIELD_TYPE_INTEGER -> c.getLong(i)
                        Cursor.FIELD_TYPE_FLOAT -> c.getDouble(i)
                        Cursor.FIELD_TYPE_BLOB -> Base64.encodeToString(c.getBlob(i), Base64.NO_WRAP)
                        else -> c.getString(i)
                    }
                }
                result += row
            }
        }
        return result
    }

    fun encodePayload(payload: BackupPayload): ByteArray {
        val payloadJson = gson.toJson(payload)
        val wrapper = mapOf(
            "format" to FORMAT,
            "version" to CURRENT_VERSION,
            "createdAt" to payload.createdAt,
            "encrypted" to false,
            "hash" to sha256(payloadJson),
            "payload" to JsonParser.parseString(payloadJson)
        )
        return prettyGson.toJson(wrapper).toByteArray(Charsets.UTF_8)
    }

    fun parsePayloadFromBackupRoot(bytes: ByteArray, password: String? = null): BackupPayload {
        val root = JsonParser.parseString(bytes.toString(Charsets.UTF_8)).asJsonObject
        if (root.get("format")?.asString != FORMAT) throw Exception("不是 LearnHelper 同步文件")
        val encrypted = root.get("encrypted")?.asBoolean ?: false
        val payloadJson = if (encrypted) {
            if (password.isNullOrBlank()) throw Exception("同步文件已加密，需要密码")
            decrypt(root.get("salt").asString, root.get("iv").asString, root.get("ciphertext").asString, password)
        } else {
            val raw = gson.toJson(root.get("payload"))
            val expected = root.get("hash")?.asString
            if (!expected.isNullOrBlank() && expected != sha256(raw)) throw Exception("同步文件校验失败")
            raw
        }
        return gson.fromJson(payloadJson, BackupPayload::class.java) ?: throw Exception("同步内容解析失败")
    }

    fun payloadHash(payload: BackupPayload): String = sha256(gson.toJson(payload))

    suspend fun parseBackup(bytes: ByteArray, password: String? = null): BackupPayload = withContext(Dispatchers.IO) {
        val root = JsonParser.parseString(bytes.toString(Charsets.UTF_8)).asJsonObject
        if (root.get("format")?.asString != FORMAT) throw Exception("不是 LearnHelper 备份文件")
        val version = root.get("version")?.asInt ?: 1
        if (version > CURRENT_VERSION) throw Exception("备份版本过新: $version")
        val encrypted = root.get("encrypted")?.asBoolean ?: false
        val payloadJson: String = if (encrypted) {
            if (password.isNullOrBlank()) throw Exception("该备份已加密，请输入密码")
            val salt = root.get("salt").asString
            val iv = root.get("iv").asString
            val ciphertext = root.get("ciphertext").asString
            decrypt(salt, iv, ciphertext, password)
        } else {
            val payload = root.get("payload") ?: throw Exception("备份文件损坏：缺少 payload")
            val raw = gson.toJson(payload)
            val expected = root.get("hash")?.asString
            if (expected != null && expected.isNotBlank() && expected != sha256(raw)) {
                throw Exception("备份文件校验失败：内容可能已损坏")
            }
            raw
        }
        gson.fromJson(payloadJson, BackupPayload::class.java) ?: throw Exception("备份内容无法解析")
    }

    suspend fun preview(bytes: ByteArray, fileName: String, password: String? = null): BackupPreview {
        return try {
            val root = runCatching { JsonParser.parseString(bytes.toString(Charsets.UTF_8)).asJsonObject }.getOrNull()
            val encrypted = root?.get("encrypted")?.asBoolean ?: false
            if (encrypted && password.isNullOrBlank()) {
                return BackupPreview(fileName, 0L, 1, true, emptyMap(), 0, 0, false, "需要密码解密")
            }
            val payload = parseBackup(bytes, password)
            BackupPreview(
                fileName = fileName,
                createdAt = payload.createdAt,
                version = payload.version,
                encrypted = encrypted,
                tableCounts = payload.tables.mapValues { it.value.size },
                questionCount = payload.tables["questions"]?.size ?: 0,
                settingsCount = payload.settings.size,
                valid = true,
                message = "备份有效"
            )
        } catch (e: Exception) {
            BackupPreview(fileName, 0L, 1, false, emptyMap(), 0, 0, false, e.message ?: "备份无效")
        }
    }

    suspend fun restore(
        payload: BackupPayload,
        mode: RestoreMode = RestoreMode.MERGE,
        selection: RestoreSelection = RestoreSelection()
    ): String = withContext(Dispatchers.IO) {
        val db = repo.database()
        val selectedTables = tableCategories.filter { (_, cat) ->
            when (cat) {
                "banks" -> selection.banks
                "learning" -> selection.learning
                "ai" -> selection.ai
                "profiles" -> selection.profiles
                else -> false
            }
        }.keys
        var restoredRows = 0
        db.withTransaction {
            selectedTables.forEach { table ->
                val rows = payload.tables[table] ?: return@forEach
                if (mode == RestoreMode.OVERWRITE) {
                    db.openHelper.writableDatabase.execSQL("DELETE FROM `$table`")
                }
                val sqlite = db.openHelper.writableDatabase
                rows.forEach { row ->
                    val values = ContentValues()
                    row.forEach { (key, value) ->
                        when (value) {
                            null -> values.putNull(key)
                            is Number -> {
                                if (value is Float || value is Double) {
                                    val d = value.toDouble()
                                    if (d == d.toLong().toDouble()) values.put(key, d.toLong()) else values.put(key, d)
                                } else values.put(key, value.toLong())
                            }
                            is Boolean -> values.put(key, if (value) 1 else 0)
                            else -> values.put(key, value.toString())
                        }
                    }
                    try {
                        val columns = values.keySet().toList()
                        val placeholders = columns.joinToString(",") { "?" }
                        val colSql = columns.joinToString(",") { "`$it`" }
                        val args = columns.map { col ->
                            when (val v = values.get(col)) {
                                null -> null
                                is Number -> if (v is Float || v is Double) v.toDouble() else v.toLong()
                                is Boolean -> if (v) 1L else 0L
                                else -> v.toString()
                            }
                        }.toTypedArray()
                        sqlite.execSQL("INSERT OR REPLACE INTO `$table` ($colSql) VALUES ($placeholders)", args)
                        restoredRows++
                    } catch (_: Exception) {
                        // Skip rows violating current schema constraints.
                    }
                }
            }
        }
        if (selection.settings) {
            repo.prefs.importSettingsMap(payload.settings)
            if (!payload.webDavPassword.isNullOrBlank()) repo.prefs.webDavPassword = payload.webDavPassword
            if (!payload.llmConfigs.isNullOrBlank()) {
                repo.prefs.importLlmConfigsJson(payload.llmConfigs, overwrite = mode == RestoreMode.OVERWRITE)
            }
        }
        "已恢复 $restoredRows 行数据"
    }

    suspend fun saveBackupFile(
        includeSensitive: Boolean = false,
        password: String? = null
    ): File = withContext(Dispatchers.IO) {
        val bytes = createBackupBytes(includeSensitive, password)
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val name = "learnhelper-backup-$stamp${if (!password.isNullOrBlank()) "-encrypted" else ""}.lhbackup"
        val file = File(backupDir, name)
        file.writeBytes(bytes)
        repo.prefs.lastBackupAt = System.currentTimeMillis()
        cleanupOldBackups()
        file
    }

    fun listBackups(): List<BackupInfo> {
        return backupDir.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".lhbackup") }
            ?.sortedByDescending { it.lastModified() }
            ?.map { f ->
                val encrypted = f.name.contains("encrypted")
                BackupInfo(
                    fileName = f.name,
                    createdAt = f.lastModified(),
                    sizeBytes = f.length(),
                    encrypted = encrypted,
                    version = CURRENT_VERSION.toString()
                )
            } ?: emptyList()
    }

    fun readBackupFile(fileName: String): ByteArray? {
        val file = File(backupDir, File(fileName).name)
        return if (file.exists()) file.readBytes() else null
    }

    fun deleteBackupFile(fileName: String) {
        File(backupDir, File(fileName).name).takeIf { it.exists() }?.delete()
    }

    suspend fun autoBackupIfDue(): File? {
        if (!repo.prefs.autoBackupEnabled) return null
        val intervalMs = repo.prefs.backupIntervalDays * 24L * 3600_000L
        val elapsed = System.currentTimeMillis() - repo.prefs.lastBackupAt
        if (repo.prefs.lastBackupAt > 0 && elapsed < intervalMs) return null
        return saveBackupFile(includeSensitive = false, password = null)
    }

    private fun cleanupOldBackups() {
        val keep = repo.prefs.backupKeepCount.coerceAtLeast(1)
        val files = backupDir.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".lhbackup") }
            ?.sortedByDescending { it.lastModified() } ?: return
        files.drop(keep).forEach { it.delete() }
    }

    private fun encrypt(plain: String, password: String): EncryptedData {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val key = deriveKey(password, salt)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
        val encrypted = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        return EncryptedData(
            salt = Base64.encodeToString(salt, Base64.NO_WRAP),
            iv = Base64.encodeToString(iv, Base64.NO_WRAP),
            ciphertext = Base64.encodeToString(encrypted, Base64.NO_WRAP)
        )
    }

    private fun decrypt(saltB64: String, ivB64: String, cipherB64: String, password: String): String {
        val salt = Base64.decode(saltB64, Base64.NO_WRAP)
        val iv = Base64.decode(ivB64, Base64.NO_WRAP)
        val data = Base64.decode(cipherB64, Base64.NO_WRAP)
        val key = deriveKey(password, salt)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
        return String(cipher.doFinal(data), Charsets.UTF_8)
    }

    private fun deriveKey(password: String, salt: ByteArray): SecretKeySpec {
        val spec = PBEKeySpec(password.toCharArray(), salt, PBKDF2_ITERATIONS, 256)
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        return SecretKeySpec(factory.generateSecret(spec).encoded, "AES")
    }

    private fun sha256(text: String): String = MessageDigest.getInstance("SHA-256")
        .digest(text.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }

    private data class EncryptedData(val salt: String, val iv: String, val ciphertext: String)
}
