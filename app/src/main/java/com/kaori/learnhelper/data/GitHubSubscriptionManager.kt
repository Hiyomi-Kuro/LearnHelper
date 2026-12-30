package com.kaori.learnhelper.data

import android.content.Context
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.TimeUnit

data class GitHubSubscription(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "",
    val url: String,
    val branch: String = "main",
    val bankId: String? = null,
    val fileBanks: Map<String, String> = emptyMap(),
    val etag: String? = null,
    val version: String? = null,
    val lastSyncAt: Long = 0L,
    val lastCheckedAt: Long = 0L,
    val lastError: String? = null,
    val enabled: Boolean = true
)

data class SubscriptionCheckResult(
    val hasUpdate: Boolean,
    val version: String,
    val message: String
)

data class SubscriptionUpdateResult(
    val success: Boolean,
    val message: String,
    val added: Int = 0,
    val updated: Int = 0,
    val archived: Int = 0
)

class GitHubSubscriptionManager(
    private val context: Context,
    private val repo: AppRepository
) {
    private val gson = Gson()
    private val prefs = context.applicationContext.getSharedPreferences("github_subscriptions", Context.MODE_PRIVATE)
    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    private data class RemoteFile(val path: String, val downloadUrl: String, val sha: String)

    fun list(): List<GitHubSubscription> {
        val json = prefs.getString("subscriptions", null) ?: return emptyList()
        return try {
            gson.fromJson(json, object : TypeToken<List<GitHubSubscription>>() {}.type) ?: emptyList()
        } catch (_: Exception) { emptyList() }
    }

    fun save(list: List<GitHubSubscription>) {
        prefs.edit().putString("subscriptions", gson.toJson(list)).apply()
    }

    fun add(name: String, url: String, branch: String): GitHubSubscription {
        val sub = GitHubSubscription(name = name.ifBlank { url.takeLast(30) }, url = url.trim(), branch = branch.trim().ifBlank { "main" })
        save(list() + sub)
        return sub
    }

    fun remove(id: String) {
        save(list().filterNot { it.id == id })
    }

    private fun parseSource(url: String, branchFallback: String): Triple<String, String, String>? {
        // Returns owner, repo, path; branch handled separately.
        val cleaned = url.trim().trimEnd('/')
        val githubTree = Regex("https?://github\\.com/([^/]+)/([^/]+)/(?:tree|blob)/([^/]+)/?(.*)").find(cleaned)
        if (githubTree != null) {
            val owner = githubTree.groupValues[1]
            val repo = githubTree.groupValues[2].removeSuffix(".git")
            val branch = githubTree.groupValues[3]
            val path = githubTree.groupValues[4]
            return Triple(owner, repo, "$branch@@$path")
        }
        val repoUrl = Regex("https?://github\\.com/([^/]+)/([^/]+?)(?:\\.git)?/?$").find(cleaned)
        if (repoUrl != null) {
            return Triple(repoUrl.groupValues[1], repoUrl.groupValues[2], "${branchFallback}@@")
        }
        val raw = Regex("https?://raw\\.githubusercontent\\.com/([^/]+)/([^/]+)/([^/]+)/(.*)").find(cleaned)
        if (raw != null) {
            return Triple(raw.groupValues[1], raw.groupValues[2], "${raw.groupValues[3]}@@${raw.groupValues[4]}")
        }
        return null
    }

    suspend fun checkUpdate(sub: GitHubSubscription): SubscriptionCheckResult = withContext(Dispatchers.IO) {
        try {
            val files = resolveFiles(sub)
            if (files.isEmpty()) return@withContext SubscriptionCheckResult(false, "", "未找到 JSON 题库文件")
            val version = hashFiles(files)
            SubscriptionCheckResult(version != sub.version, version, if (version == sub.version) "已是最新" else "发现 ${files.size} 个题库文件更新")
        } catch (e: Exception) {
            SubscriptionCheckResult(false, sub.version.orEmpty(), "检查失败: ${e.message}")
        }
    }

    suspend fun updateSubscription(
        sub: GitHubSubscription,
        strategy: ImportStrategy = ImportStrategy.MERGE
    ): SubscriptionUpdateResult = withContext(Dispatchers.IO) {
        try {
            val files = resolveFiles(sub)
            if (files.isEmpty()) return@withContext SubscriptionUpdateResult(false, "未找到可导入的 JSON 文件")
            val version = hashFiles(files)
            var added = 0; var updated = 0; var archived = 0
            files.forEach { file ->
                val bytes = downloadBytes(file.downloadUrl) ?: return@forEach
                val preview = repo.importExportManager.preview(file.path.substringAfterLast('/'), bytes, ImportExportManager.Format.JSON)
                val bankName = sub.name + if (files.size > 1) " · " + file.path.substringBeforeLast('.') else ""
                val currentSub = list().firstOrNull { it.id == sub.id } ?: sub
                val existingBankId = currentSub.fileBanks[file.path] ?: currentSub.bankId
                val targetId = existingBankId ?: StableIds.uuidFromName("github:${sub.id}:${file.path}")
                val result = repo.importBankFromQuestions(
                    bankName = bankName,
                    questions = preview.questions,
                    strategy = strategy,
                    bankId = targetId,
                    sourceUrl = file.downloadUrl,
                    archiveMissing = true
                )
                added += result.added; updated += result.updated; archived += result.archived
                val all = list()
                val newList = all.map { s ->
                    if (s.id == sub.id) s.copy(
                        bankId = s.bankId ?: targetId,
                        fileBanks = s.fileBanks + (file.path to targetId),
                        etag = file.sha,
                        version = version,
                        lastSyncAt = System.currentTimeMillis(),
                        lastCheckedAt = System.currentTimeMillis(),
                        lastError = null
                    ) else s
                }
                save(newList)
            }
            repo.logSync("github", "订阅 ${sub.name} 更新完成：+$added ~$updated 归档$archived")
            SubscriptionUpdateResult(true, "更新完成：新增 $added，更新 $updated，归档 $archived", added, updated, archived)
        } catch (e: Exception) {
            val list = list().map { if (it.id == sub.id) it.copy(lastError = e.message, lastCheckedAt = System.currentTimeMillis()) else it }
            save(list)
            repo.logSync("github", "订阅 ${sub.name} 更新失败: ${e.message}", "error")
            SubscriptionUpdateResult(false, "更新失败: ${e.message}")
        }
    }

    private suspend fun resolveFiles(sub: GitHubSubscription): List<RemoteFile> {
        val cleaned = sub.url.trim().trimEnd('/')
        // Raw URL
        if (cleaned.contains("raw.githubusercontent.com") && cleaned.endsWith(".json", true)) {
            val etag = headEtag(cleaned)
            return listOf(RemoteFile(cleaned.substringAfterLast('/'), cleaned, etag.orEmpty()))
        }
        if (cleaned.endsWith(".json", true) && cleaned.startsWith("http")) {
            val etag = headEtag(cleaned)
            return listOf(RemoteFile(cleaned.substringAfterLast('/'), cleaned, etag.orEmpty()))
        }
        // GitHub API contents endpoint or repo/tree URL
        val parsed = parseSource(cleaned, sub.branch)
            ?: return emptyList()
        val owner = parsed.first
        val repoName = parsed.second
        val branchAndPath = parsed.third.split("@@", limit = 2)
        val branch = branchAndPath[0].ifBlank { sub.branch }
        val path = branchAndPath.getOrElse(1) { "" }
        val apiUrl = "https://api.github.com/repos/$owner/$repoName/contents/$path?ref=$branch"
        val json = getText(apiUrl) ?: return emptyList()
        val root = com.google.gson.JsonParser.parseString(json)
        val files = mutableListOf<RemoteFile>()
        if (root.isJsonArray) {
            root.asJsonArray.forEach { el ->
                val obj = el.asJsonObject
                if (obj.get("type")?.asString == "dir") {
                    val subPath = obj.get("path")?.asString.orEmpty()
                    val subUrl = "https://github.com/$owner/$repoName/tree/$branch/$subPath"
                    files += resolveFiles(sub.copy(url = subUrl, branch = branch))
                } else if (obj.get("name")?.asString?.endsWith(".json", true) == true) {
                    files += RemoteFile(
                        obj.get("path")?.asString.orEmpty(),
                        obj.get("download_url")?.asString.orEmpty(),
                        obj.get("sha")?.asString.orEmpty()
                    )
                }
            }
        } else if (root.isJsonObject) {
            val obj = root.asJsonObject
            if (obj.get("type")?.asString == "file" && obj.get("name")?.asString?.endsWith(".json", true) == true) {
                files += RemoteFile(obj.get("path")?.asString.orEmpty(), obj.get("download_url")?.asString.orEmpty(), obj.get("sha")?.asString.orEmpty())
            } else if (obj.get("type")?.asString == "dir") {
                val subPath = path
                val subUrl = "https://github.com/$owner/$repoName/tree/$branch/$subPath"
                files += resolveFiles(sub.copy(url = subUrl, branch = branch))
            }
        }
        return files
    }

    private fun getText(url: String): String? {
        val req = Request.Builder().url(url).header("User-Agent", "LearnHelper/1.02").header("Accept", "application/vnd.github+json").build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw Exception("HTTP ${resp.code}")
            return resp.body?.string()
        }
    }

    private fun downloadBytes(url: String): ByteArray? {
        val req = Request.Builder().url(url).header("User-Agent", "LearnHelper/1.02").build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw Exception("下载失败 HTTP ${resp.code}")
            return resp.body?.bytes()
        }
    }

    private fun headEtag(url: String): String? {
        val req = Request.Builder().url(url).head().header("User-Agent", "LearnHelper/1.02").build()
        client.newCall(req).execute().use { resp -> return resp.header("ETag") ?: resp.header("Last-Modified") }
    }

    private fun hashFiles(files: List<RemoteFile>): String {
        val raw = files.joinToString("|") { it.path + ":" + it.sha }
        return MessageDigest.getInstance("SHA-256").digest(raw.toByteArray()).joinToString("") { "%02x".format(it) }.take(16)
    }
}
