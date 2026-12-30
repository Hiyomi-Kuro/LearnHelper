package com.kaori.learnhelper.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.provider.OpenableColumns
import com.google.gson.Gson
import com.google.gson.JsonParser
import com.google.gson.reflect.TypeToken
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.min

class ImportExportManager(
    private val context: Context,
    private val repo: AppRepository
) {
    private val gson = Gson()

    companion object {
        private const val MAX_IMPORT_BYTES = 64L * 1024 * 1024
        private const val MAX_ZIP_ENTRIES = 2000
        private const val MAX_ZIP_ENTRY_BYTES = 32L * 1024 * 1024
        private const val MAX_PDF_PAGES = 300
    }

    enum class Format(val extension: String, val mime: String) {
        JSON("json", "application/json"),
        CSV("csv", "text/csv"),
        TSV("tsv", "text/tab-separated-values"),
        XLSX("xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"),
        DOCX("docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document"),
        PDF("pdf", "application/pdf"),
        TXT("txt", "text/plain"),
        MARKDOWN("md", "text/markdown"),
        APKG("apkg", "application/octet-stream"),
        IMAGE("png", "image/*")
    }

    data class ParsedFile(val questions: List<Question>, val warnings: MutableList<String>, val format: Format)

    fun detectFormat(name: String, mime: String?): Format {
        val lower = name.lowercase()
        return when {
            lower.endsWith(".json") || mime == "application/json" -> Format.JSON
            lower.endsWith(".csv") -> Format.CSV
            lower.endsWith(".tsv") || lower.endsWith(".tab") -> Format.TSV
            lower.endsWith(".xlsx") || mime?.contains("spreadsheetml") == true -> Format.XLSX
            lower.endsWith(".docx") || mime?.contains("wordprocessingml") == true -> Format.DOCX
            lower.endsWith(".pdf") || mime == "application/pdf" -> Format.PDF
            lower.endsWith(".md") || lower.endsWith(".markdown") -> Format.MARKDOWN
            lower.endsWith(".anki") || lower.endsWith(".apkg") -> Format.APKG
            lower.endsWith(".png") || lower.endsWith(".jpg") || lower.endsWith(".jpeg") ||
                lower.endsWith(".webp") || mime?.startsWith("image/") == true -> Format.IMAGE
            else -> Format.TXT
        }
    }

    suspend fun readUriBytes(uri: Uri): ByteArray = withContext(Dispatchers.IO) {
        context.contentResolver.openInputStream(uri)?.use { input ->
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(16 * 1024)
            var total = 0L
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                total += read
                if (total > MAX_IMPORT_BYTES) throw Exception("文件过大（最大 64MB）")
                out.write(buffer, 0, read)
            }
            out.toByteArray()
        } ?: throw Exception("无法读取文件")
    }

    fun displayName(uri: Uri): String {
        return try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            } ?: uri.lastPathSegment ?: "import"
        } catch (_: Exception) {
            uri.lastPathSegment ?: "import"
        }
    }

    suspend fun preview(
        sourceName: String,
        bytes: ByteArray,
        format: Format? = null,
        bankNameHint: String? = null
    ): ImportPreview = withContext(Dispatchers.IO) {
        if (bytes.size > MAX_IMPORT_BYTES) throw Exception("文件过大（最大 64MB）")
        val fmt = format ?: detectFormat(sourceName, null)
        val warnings = mutableListOf<String>()
        val parsed: List<Question> = when (fmt) {
            Format.JSON -> parseJson(bytes.toString(Charsets.UTF_8), warnings)
            Format.CSV -> parseDelimited(bytes.toString(Charsets.UTF_8), ',')
            Format.TSV -> parseDelimited(bytes.toString(Charsets.UTF_8), '\t')
            Format.TXT -> parseStructuredText(bytes.toString(Charsets.UTF_8), warnings)
            Format.MARKDOWN -> parseStructuredText(bytes.toString(Charsets.UTF_8), warnings)
            Format.XLSX -> parseXlsx(bytes, warnings)
            Format.DOCX -> parseDocx(bytes, warnings)
            Format.PDF -> parsePdf(bytes, warnings)
            Format.APKG -> parseApkg(bytes, warnings)
            Format.IMAGE -> parseImageOcr(bytes, warnings)
        }
        val normalized = parsed.mapIndexed { i, q ->
            val withIds = q.copy(
                uuid = q.uuid.ifBlank { StableIds.uuidFromName("import:$sourceName:$i:${q.id}:${QuestionHashing.contentHash(q)}") },
                contentHash = q.contentHash.ifBlank { QuestionHashing.contentHash(q) },
                type = QuestionType.normalize(q.type)
            )
            withIds
        }
        val valid = normalized.filter { q ->
            val errors = QuestionValidator.validate(q)
            if (errors.isNotEmpty() && q.question.isBlank()) {
                warnings += "第 ${normalized.indexOf(q) + 1} 题缺少题干，已跳过"
                false
            } else true
        }
        val hashes = valid.map { QuestionHashing.contentHash(it) }
        val dupCount = hashes.size - hashes.distinct().size
        if (dupCount > 0) warnings += "检测到 $dupCount 道重复题目，可在冲突处理中选择合并或跳过"
        ImportPreview(
            sourceName = sourceName,
            format = fmt.name,
            questions = valid,
            errors = emptyList(),
            duplicateCount = dupCount,
            warnings = warnings
        )
    }

    suspend fun applyImport(
        preview: ImportPreview,
        strategy: ImportStrategy,
        bankName: String,
        bankId: String? = null,
        archiveMissing: Boolean = strategy == ImportStrategy.OVERWRITE
    ): ImportResult = withContext(Dispatchers.IO) {
        val deduped = if (strategy == ImportStrategy.SKIP_DUPLICATES) {
            preview.questions.distinctBy { QuestionHashing.contentHash(it) }
        } else preview.questions
        repo.importBankFromQuestions(
            bankName = bankName,
            questions = deduped,
            strategy = strategy,
            bankId = bankId,
            sourceUrl = null,
            archiveMissing = archiveMissing
        )
    }

    // ==================== Parsers ====================

    private fun parseJson(text: String, warnings: MutableList<String>): List<Question> {
        val root = JsonParser.parseString(text)
        if (root.isJsonArray) {
            return gson.fromJson(text, object : TypeToken<List<Question>>() {}.type) ?: emptyList()
        }
        if (!root.isJsonObject) throw Exception("JSON 根节点必须是数组或对象")
        val obj = root.asJsonObject
        // 丁香园导出对象格式
        if (obj.has("题目") && obj.get("题目").isJsonArray) {
            val arr = obj.getAsJsonArray("题目")
            val result = mutableListOf<Question>()
            arr.forEachIndexed { index, el ->
                val q = el.asJsonObject
                val opts = mutableMapOf<String, String>()
                q.getAsJsonObject("选项")?.entrySet()?.forEach { (k, v) -> opts[k] = v.asString }
                val questionText = q.get("题干")?.asString.orEmpty()
                val answer = q.get("正确答案")?.asString.orEmpty()
                if (questionText.isBlank()) return@forEachIndexed
                val explanation = buildString {
                    listOf(
                        "答案精析" to q.get("答案精析")?.asString,
                        "教材提炼" to q.get("教材提炼")?.asString,
                        "解题要点" to q.get("解题要点")?.asString
                    ).forEach { (title, content) ->
                        if (!content.isNullOrBlank()) append("$title：\n$content\n\n")
                    }
                }.trim().ifBlank { null }
                result += Question(
                    tag = q.get("考点")?.asString,
                    number = q.get("题号")?.let { runCatching { it.asInt }.getOrNull() } ?: (index + 1),
                    question = questionText,
                    options = opts,
                    answer = answer,
                    explanation = explanation,
                    type = if (q.get("题型")?.asString == "多选题" || answer.length > 1) QuestionType.MULTI else QuestionType.SINGLE,
                    difficulty = 3
                )
            }
            return result
        }
        // 新版 schema: { schemaVersion, name, questions: [...] }
        if (obj.has("questions") && obj.get("questions").isJsonArray) {
            val listType = object : TypeToken<List<Question>>() {}.type
            val list: List<Question> = gson.fromJson(obj.getAsJsonArray("questions"), listType) ?: emptyList()
            return list
        }
        throw Exception("无法识别的 JSON 题库结构")
    }

    private fun parseDelimited(text: String, delimiter: Char): List<Question> {
        val rows = parseCsvRows(text, delimiter)
        if (rows.isEmpty()) return emptyList()
        val header = rows.first().map { it.trim().lowercase() }
        fun idx(vararg names: String): Int = header.indexOfFirst { h -> names.any { h == it || h.contains(it) } }
        val iQuestion = idx("question", "题干", "题目", "question_text")
        if (iQuestion < 0) throw Exception("缺少 question/题干 列")
        val iTag = idx("tag", "标签", "分类")
        val iOptions = idx("options", "选项")
        val iAnswer = idx("answer", "答案", "正确答案", "standard_answer")
        val iExplanation = idx("explanation", "解析", "答案精析", "analysis")
        val iType = idx("type", "题型")
        val iNumber = idx("number", "题号")
        val iDifficulty = idx("difficulty", "难度")
        val iYear = idx("year", "年份")
        val iTags = idx("tags", "多标签")
        val iKps = idx("knowledgepoints", "knowledge_points", "知识点")
        val iUuid = idx("uuid", "稳定id", "id")
        val iSource = idx("source", "来源")
        val iScore = idx("score", "分值")
        val iA = idx("a", "optiona", "选项a")
        val iB = idx("b", "optionb", "选项b")
        val iC = idx("c", "optionc", "选项c")
        val iD = idx("d", "optiond", "选项d")
        val iE = idx("e", "optione", "选项e")
        return rows.drop(1).filter { it.any { cell -> cell.isNotBlank() } }.mapIndexedNotNull { index, row ->
            fun cell(i: Int): String = row.getOrNull(i)?.trim().orEmpty()
            val questionText = cell(iQuestion)
            if (questionText.isBlank()) return@mapIndexedNotNull null
            var options = mutableMapOf<String, String>()
            if (iOptions >= 0 && cell(iOptions).isNotBlank()) {
                val raw = cell(iOptions)
                options = try {
                    if (raw.startsWith("{")) gson.fromJson(raw, object : TypeToken<Map<String, String>>() {}.type)
                    else parseOptionString(raw)
                } catch (_: Exception) { parseOptionString(raw) }
            }
            if (options.isEmpty()) {
                listOf(iA to "A", iB to "B", iC to "C", iD to "D", iE to "E").forEach { (ci, key) ->
                    if (ci >= 0 && cell(ci).isNotBlank()) options[key] = cell(ci)
                }
            }
            val answer = if (iAnswer >= 0) cell(iAnswer) else ""
            val qtype = when (cell(iType).lowercase()) {
                "multi", "多选", "多选题" -> QuestionType.MULTI
                "judge", "判断", "判断题" -> QuestionType.JUDGE
                "fill", "填空", "填空题" -> QuestionType.FILL
                "short", "简答", "简答题" -> QuestionType.SHORT
                "matching", "配对" -> QuestionType.MATCHING
                "sorting", "排序" -> QuestionType.SORTING
                "cloze", "完形填空" -> QuestionType.CLOZE
                "case", "病例" -> QuestionType.CASE
                "shared_options", "共用备选答案" -> QuestionType.SHARED_OPTIONS
                "image", "图片" -> QuestionType.IMAGE
                else -> if (answer.length > 1) QuestionType.MULTI else QuestionType.SINGLE
            }
            val tags = splitList(cell(iTags)).ifEmpty { splitList(cell(iTag)) }
            Question(
                tag = if (iTag >= 0) cell(iTag).ifBlank { null } else tags.firstOrNull(),
                number = if (iNumber >= 0) cell(iNumber).toIntOrNull() ?: (index + 1) else (index + 1),
                question = questionText,
                options = options,
                answer = answer,
                explanation = if (iExplanation >= 0) cell(iExplanation).ifBlank { null } else null,
                type = qtype,
                difficulty = if (iDifficulty >= 0) cell(iDifficulty).toIntOrNull()?.coerceIn(1, 5) ?: 3 else 3,
                year = if (iYear >= 0) cell(iYear).ifBlank { null } else null,
                uuid = if (iUuid >= 0) cell(iUuid) else "",
                tags = tags,
                knowledgePoints = splitList(cell(iKps)),
                source = if (iSource >= 0) cell(iSource).ifBlank { null } else null,
                score = if (iScore >= 0) cell(iScore).toFloatOrNull() ?: 1f else 1f
            )
        }
    }

    private fun parseOptionString(raw: String): MutableMap<String, String> {
        val result = mutableMapOf<String, String>()
        val regex = Regex("""([A-Ha-h])\s*[.、:：)]\s*([^A-Ha-h]+(?:(?![A-Ha-h]\s*[.、:：)]).)*)""")
        val matches = regex.findAll(raw).toList()
        matches.forEach { m ->
            val key = m.groupValues[1].uppercase()
            val value = m.groupValues[2].trim().trimEnd(';', '；', '|')
            if (value.isNotBlank()) result[key] = value
        }
        if (result.isEmpty() && raw.contains("|")) {
            raw.split("|").forEachIndexed { i, s ->
                val key = ('A' + i).toString()
                if (s.isNotBlank()) result[key] = s.trim()
            }
        }
        return result
    }

    private fun parseCsvRows(text: String, delimiter: Char): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        var row = mutableListOf<String>()
        val cell = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < text.length) {
            val c = text[i]
            when {
                inQuotes && c == '"' -> {
                    if (i + 1 < text.length && text[i + 1] == '"') {
                        cell.append('"'); i++
                    } else inQuotes = false
                }
                c == '"' && cell.isEmpty() -> inQuotes = true
                !inQuotes && c == delimiter -> {
                    row.add(cell.toString()); cell.clear()
                }
                !inQuotes && (c == '\n' || c == '\r') -> {
                    if (c == '\r' && i + 1 < text.length && text[i + 1] == '\n') i++
                    row.add(cell.toString()); cell.clear()
                    if (row.any { it.isNotBlank() }) rows.add(row)
                    row = mutableListOf()
                }
                else -> cell.append(c)
            }
            i++
        }
        if (cell.isNotEmpty() || row.isNotEmpty()) {
            row.add(cell.toString())
            if (row.any { it.isNotBlank() }) rows.add(row)
        }
        return rows
    }

    private fun parseStructuredText(text: String, warnings: MutableList<String>): List<Question> {
        val blocks = text.replace("\r\n", "\n").split(Regex("\\n{2,}")).map { it.trim() }.filter { it.isNotBlank() }
        val questions = mutableListOf<Question>()
        blocks.forEachIndexed { index, block ->
            val lines = block.lines().map { it.trim() }.filter { it.isNotBlank() }
            if (lines.isEmpty()) return@forEachIndexed
            var questionText = ""
            val options = mutableMapOf<String, String>()
            var answer = ""
            var explanation = ""
            var tag: String? = null
            var type: String? = null
            val optionRegex = Regex("""^([A-Ha-h])\s*[.、:：)]\s*(.+)$""")
            lines.forEach { line ->
                val cleaned = line.replace(Regex("""^#{1,6}\s*"""), "")
                when {
                    cleaned.startsWith("答案") && (cleaned.contains(":") || cleaned.contains("：")) -> {
                        answer = cleaned.substringAfter(":").substringAfter("：").trim()
                    }
                    cleaned.startsWith("解析") && (cleaned.contains(":") || cleaned.contains("：")) -> {
                        explanation = cleaned.substringAfter(":").substringAfter("：").trim()
                    }
                    cleaned.startsWith("标签") && (cleaned.contains(":") || cleaned.contains("：")) -> {
                        tag = cleaned.substringAfter(":").substringAfter("：").trim()
                    }
                    cleaned.startsWith("题型") && (cleaned.contains(":") || cleaned.contains("：")) -> {
                        type = cleaned.substringAfter(":").substringAfter("：").trim()
                    }
                    optionRegex.matches(cleaned) -> {
                        val m = optionRegex.matchEntire(cleaned)!!
                        options[m.groupValues[1].uppercase()] = m.groupValues[2].trim()
                    }
                    else -> {
                        val qline = cleaned.replace(Regex("""^\\d+[.、)]\\s*"""), "")
                        if (questionText.isEmpty()) questionText = qline else questionText += "\n$qline"
                    }
                }
            }
            if (questionText.isBlank()) return@forEachIndexed
            val qtype = when (type?.lowercase()) {
                "多选", "multi" -> QuestionType.MULTI
                "判断", "judge" -> QuestionType.JUDGE
                "填空", "fill" -> QuestionType.FILL
                "简答", "short" -> QuestionType.SHORT
                else -> if (options.isEmpty()) QuestionType.SHORT else if (answer.length > 1) QuestionType.MULTI else QuestionType.SINGLE
            }
            val q = Question(
                tag = tag,
                number = index + 1,
                question = questionText,
                options = options,
                answer = answer,
                explanation = explanation.ifBlank { null },
                type = qtype
            )
            if (options.isEmpty() && answer.isNotBlank() && qtype != QuestionType.SHORT) {
                warnings += "第 ${index + 1} 题未解析到选项，已按简答题处理"
            }
            questions += q
        }
        return questions
    }

    private fun parseXlsx(bytes: ByteArray, warnings: MutableList<String>): List<Question> {
        val entries = readZipEntries(bytes, setOf("xl/sharedStrings.xml", "xl/worksheets/sheet1.xml"))
        val sharedXml = entries["xl/sharedStrings.xml"]?.toString(Charsets.UTF_8).orEmpty()
        val shared = mutableListOf<String>()
        if (sharedXml.isNotBlank()) {
            val parser = XmlPullParserFactory.newInstance().newPullParser()
            parser.setInput(ByteArrayInputStream(sharedXml.toByteArray(Charsets.UTF_8)), "UTF-8")
            var inSi = false
            var text = StringBuilder()
            var event = parser.eventType
            while (event != XmlPullParser.END_DOCUMENT) {
                when (event) {
                    XmlPullParser.START_TAG -> if (parser.name == "si") { inSi = true; text = StringBuilder() }
                    XmlPullParser.TEXT -> if (inSi) text.append(parser.text)
                    XmlPullParser.END_TAG -> if (parser.name == "si") { inSi = false; shared += text.toString() }
                }
                event = parser.next()
            }
        }
        val sheetXml = entries["xl/worksheets/sheet1.xml"]?.toString(Charsets.UTF_8)
            ?: throw Exception("XLSX 缺少工作表")
        val rows = mutableListOf<List<String>>()
        val parser = XmlPullParserFactory.newInstance().newPullParser()
        parser.setInput(ByteArrayInputStream(sheetXml.toByteArray(Charsets.UTF_8)), "UTF-8")
        var currentRow = mutableListOf<String>()
        var cellType = ""
        var cellValue = StringBuilder()
        var inCell = false
        var inValue = false
        var inInline = false
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> when (parser.name) {
                    "row" -> currentRow = mutableListOf()
                    "c" -> { inCell = true; cellType = parser.getAttributeValue(null, "t").orEmpty(); cellValue = StringBuilder() }
                    "v" -> if (inCell) inValue = true
                    "is" -> inInline = true
                    "t" -> if (inCell && (cellType == "inlineStr" || inInline)) { /* text handled below */ }
                }
                XmlPullParser.TEXT -> {
                    if (inValue || (inCell && (cellType == "inlineStr" || inInline))) cellValue.append(parser.text)
                }
                XmlPullParser.END_TAG -> when (parser.name) {
                    "v" -> inValue = false
                    "is" -> inInline = false
                    "c" -> {
                        inCell = false
                        val raw = cellValue.toString().trim()
                        val value = if (cellType == "s") shared.getOrNull(raw.toIntOrNull() ?: -1) ?: "" else raw
                        currentRow.add(value)
                    }
                    "row" -> if (currentRow.any { it.isNotBlank() }) rows.add(currentRow)
                }
            }
            event = parser.next()
        }
        if (rows.size < 2) throw Exception("XLSX 中没有可导入的数据")
        val header = rows.first().map { it.trim().lowercase() }
        val text = buildString {
            append(header.joinToString(",") { csvEscape(it) }).append('\n')
            rows.drop(1).forEach { row ->
                append(row.joinToString(",") { csvEscape(it) }).append('\n')
            }
        }
        return parseDelimited(text, ',')
    }

    private fun parseDocx(bytes: ByteArray, warnings: MutableList<String>): List<Question> {
        val entries = readZipEntries(bytes, setOf("word/document.xml"))
        val xml = entries["word/document.xml"]?.toString(Charsets.UTF_8)
            ?: throw Exception("DOCX 缺少 document.xml")
        val parser = XmlPullParserFactory.newInstance().newPullParser()
        parser.setInput(ByteArrayInputStream(xml.toByteArray(Charsets.UTF_8)), "UTF-8")
        val lines = mutableListOf<String>()
        val current = StringBuilder()
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.TEXT -> current.append(parser.text)
                XmlPullParser.END_TAG -> if (parser.name == "p") {
                    lines += current.toString().trim()
                    current.clear()
                }
            }
            event = parser.next()
        }
        return parseStructuredText(lines.filter { it.isNotBlank() }.joinToString("\n\n"), warnings)
    }

    private fun parsePdf(bytes: ByteArray, warnings: MutableList<String>): List<Question> {
        return try {
            PDDocument.load(bytes).use { doc ->
                if (doc.numberOfPages > MAX_PDF_PAGES) throw Exception("PDF 页数过多（最大 $MAX_PDF_PAGES 页）")
                val text = PDFTextStripper().apply { startPage = 1; endPage = min(doc.numberOfPages, MAX_PDF_PAGES) }.getText(doc)
                warnings += "PDF 为本地文本提取，版式复杂时请人工校对"
                parseStructuredText(text, warnings)
            }
        } catch (e: Exception) {
            throw Exception("PDF 文本提取失败: ${e.message}")
        }
    }

    private fun parseImageOcr(bytes: ByteArray, warnings: MutableList<String>): List<Question> {
        val text = parseImageOcrText(bytes)
        if (text.isBlank()) throw Exception("图片中未识别到文字")
        warnings += "OCR 结果可能有误，请导入前人工校对"
        return parseStructuredText(text, warnings)
    }

    private fun parseApkg(bytes: ByteArray, warnings: MutableList<String>): List<Question> {
        val entries = readZipBytes(bytes, setOf("collection.anki2", "collection.anki21", "collection.anki21b"))
        val dbBytes = entries["collection.anki21"] ?: entries["collection.anki21b"] ?: entries["collection.anki2"]
            ?: throw Exception("APKG 中未找到 Anki 集合")
        val temp = File(context.cacheDir, "import_${UUID.randomUUID()}.anki")
        try {
            temp.writeBytes(dbBytes)
            val db = SQLiteDatabase.openDatabase(temp.absolutePath, null, SQLiteDatabase.OPEN_READONLY)
            val notes = mutableListOf<Pair<String, List<String>>>()
            db.rawQuery("SELECT tags, flds FROM notes", null).use { c ->
                while (c.moveToNext()) {
                    val tags = c.getString(0).orEmpty()
                    val flds = c.getString(1).orEmpty().split('\u001f')
                    notes += tags to flds
                }
            }
            db.close()
            return notes.mapIndexedNotNull { index, (tags, fields) ->
                if (fields.isEmpty() || fields.first().isBlank()) return@mapIndexedNotNull null
                val front = fields.first().stripHtml()
                val back = fields.drop(1).joinToString("\n").stripHtml()
                Question(
                    tag = tags.trim().ifBlank { null },
                    number = index + 1,
                    question = front,
                    options = emptyMap(),
                    answer = back,
                    explanation = null,
                    type = QuestionType.SHORT
                )
            }
        } catch (e: Exception) {
            throw Exception("APKG 解析失败: ${e.message}")
        } finally {
            temp.delete()
        }
    }

    private fun String.stripHtml(): String = replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), "\n")
        .replace(Regex("<[^>]+>"), "")
        .replace("&nbsp;", " ")
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .trim()

    private fun readZipEntries(bytes: ByteArray, wanted: Set<String>): Map<String, ByteArray> {
        val remaining = wanted.toMutableSet()
        val result = mutableMapOf<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            var count = 0
            while (true) {
                val entry = zip.nextEntry ?: break
                count++
                if (count > MAX_ZIP_ENTRIES) throw Exception("压缩包文件数量过多")
                // Never use entry name directly on filesystem (ZIP Slip protection).
                val safeName = entry.name.replace('\\', '/').trimStart('/')
                if (safeName.contains("../")) continue
                if (safeName in remaining) {
                    val out = ByteArrayOutputStream()
                    val buf = ByteArray(8192)
                    var total = 0L
                    while (true) {
                        val read = zip.read(buf)
                        if (read <= 0) break
                        total += read
                        if (total > MAX_ZIP_ENTRY_BYTES) throw Exception("压缩包内文件过大")
                        out.write(buf, 0, read)
                    }
                    result[safeName] = out.toByteArray()
                    remaining.remove(safeName)
                    if (remaining.isEmpty()) break
                }
                zip.closeEntry()
            }
        }
        return result
    }

    private fun readZipBytes(bytes: ByteArray, wanted: Set<String>): Map<String, ByteArray> {
        val result = mutableMapOf<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            var count = 0
            while (true) {
                val entry = zip.nextEntry ?: break
                count++
                if (count > MAX_ZIP_ENTRIES) throw Exception("压缩包文件数量过多")
                val safeName = entry.name.replace('\\', '/').trimStart('/')
                if (safeName.contains("../")) continue
                if (safeName in wanted) {
                    val out = ByteArrayOutputStream()
                    val buf = ByteArray(8192)
                    var total = 0L
                    while (true) {
                        val read = zip.read(buf)
                        if (read <= 0) break
                        total += read
                        if (total > MAX_ZIP_ENTRY_BYTES) throw Exception("压缩包内文件过大")
                        out.write(buf, 0, read)
                    }
                    result[safeName] = out.toByteArray()
                }
                zip.closeEntry()
            }
        }
        return result
    }

    fun extractPlainText(bytes: ByteArray, format: Format): String {
        return when (format) {
            Format.PDF -> try {
                PDDocument.load(bytes).use { doc ->
                    PDFTextStripper().apply { endPage = min(doc.numberOfPages, MAX_PDF_PAGES) }.getText(doc)
                }
            } catch (e: Exception) { throw Exception("PDF 文本提取失败: ${e.message}") }
            Format.DOCX -> {
                val entries = readZipEntries(bytes, setOf("word/document.xml"))
                val xml = entries["word/document.xml"]?.toString(Charsets.UTF_8) ?: throw Exception("DOCX 缺少文档内容")
                val parser = XmlPullParserFactory.newInstance().newPullParser()
                parser.setInput(ByteArrayInputStream(xml.toByteArray(Charsets.UTF_8)), "UTF-8")
                val sb = StringBuilder()
                var event = parser.eventType
                while (event != XmlPullParser.END_DOCUMENT) {
                    when (event) {
                        XmlPullParser.TEXT -> sb.append(parser.text)
                        XmlPullParser.END_TAG -> if (parser.name == "p") sb.append('\n')
                    }
                    event = parser.next()
                }
                sb.toString()
            }
            Format.XLSX -> {
                val warnings = mutableListOf<String>()
                parseXlsx(bytes, warnings).joinToString("\n\n") { q ->
                    buildString {
                        append(q.question).append('\n')
                        q.options.forEach { (k, v) -> append("$k. $v\n") }
                        append("答案：${q.answer}")
                    }
                }
            }
            Format.IMAGE -> {
                parseImageOcrText(bytes)
            }
            Format.APKG -> {
                val warnings = mutableListOf<String>()
                parseApkg(bytes, warnings).joinToString("\n\n") { "${it.question}\n${it.answer}" }
            }
            else -> bytes.toString(Charsets.UTF_8)
        }
    }

    private fun parseImageOcrText(bytes: ByteArray): String {
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: throw Exception("无法解码图片")
        val image = InputImage.fromBitmap(bitmap, 0)
        val recognizer = TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
        val latch = java.util.concurrent.CountDownLatch(1)
        var resultText: String? = null
        var error: Exception? = null
        recognizer.process(image)
            .addOnSuccessListener { visionText -> resultText = visionText.text; latch.countDown() }
            .addOnFailureListener { e -> error = e as? Exception ?: Exception(e.message); latch.countDown() }
        latch.await()
        runCatching { recognizer.close() }
        if (error != null) throw Exception("OCR 识别失败: ${error?.message}")
        return resultText.orEmpty()
    }

    // ==================== Export ====================

    fun exportBytes(questions: List<Question>, format: Format): ByteArray = when (format) {
        Format.JSON -> QuestionLoader.toJson(questions).toByteArray(Charsets.UTF_8)
        Format.CSV -> exportDelimited(questions, ',').toByteArray(Charsets.UTF_8)
        Format.TSV -> exportDelimited(questions, '\t').toByteArray(Charsets.UTF_8)
        Format.MARKDOWN -> exportMarkdown(questions).toByteArray(Charsets.UTF_8)
        Format.TXT -> exportText(questions).toByteArray(Charsets.UTF_8)
        Format.XLSX -> exportXlsx(questions)
        Format.DOCX -> exportDocx(questions)
        Format.PDF -> exportPdf(questions)
        Format.APKG -> exportApkg(questions)
        Format.IMAGE -> throw Exception("图片格式不支持导出，请使用截图或 PDF")
    }

    fun exportDelimited(questions: List<Question>, delimiter: Char): String {
        val headers = listOf(
            "uuid", "number", "question", "options", "answer", "explanation", "type",
            "tag", "tags", "knowledgePoints", "difficulty", "year", "source", "reference", "score"
        )
        val sb = StringBuilder()
        sb.append(headers.joinToString(delimiter.toString()) { csvEscape(it) }).append('\n')
        questions.forEach { q ->
            val values = listOf(
                q.uuid, q.number.toString(), q.question, gson.toJson(q.options), q.answer,
                q.explanation.orEmpty(), q.resolvedType, q.tag.orEmpty(), q.tags.joinToString("|"),
                q.knowledgePoints.joinToString("|"), q.difficulty.toString(), q.year.orEmpty(),
                q.source.orEmpty(), q.reference.orEmpty(), q.score.toString()
            )
            sb.append(values.joinToString(delimiter.toString()) { csvEscape(it) }).append('\n')
        }
        return sb.toString()
    }

    private fun csvEscape(text: String): String {
        val s = text.replace("\r\n", "\n")
        return if (s.contains(',') || s.contains('\t') || s.contains('"') || s.contains('\n')) {
            "\"" + s.replace("\"", "\"\"") + "\""
        } else s
    }

    fun exportMarkdown(questions: List<Question>): String = buildString {
        append("# 题库导出\n\n")
        questions.forEachIndexed { index, q ->
            append("## ${index + 1}. ${q.question}\n\n")
            if (q.options.isNotEmpty()) {
                q.options.entries.sortedBy { it.key }.forEach { (k, v) ->
                    append("- **$k.** $v\n")
                }
                append("\n")
            }
            append("**答案：** ${q.answer}\n\n")
            if (!q.explanation.isNullOrBlank()) {
                append("**解析：**\n\n${q.explanation}\n\n")
            }
            if (q.tags.isNotEmpty() || q.knowledgePoints.isNotEmpty()) {
                append("标签：${(q.allTags + q.knowledgePoints).distinct().joinToString("、")}\n\n")
            }
            append("---\n\n")
        }
    }

    private fun exportText(questions: List<Question>): String = buildString {
        questions.forEachIndexed { index, q ->
            append("${index + 1}. ${q.question}\n")
            q.options.entries.sortedBy { it.key }.forEach { (k, v) -> append("$k. $v\n") }
            append("答案：${q.answer}\n")
            if (!q.explanation.isNullOrBlank()) append("解析：${q.explanation}\n")
            append("\n")
        }
    }

    private fun exportXlsx(questions: List<Question>): ByteArray {
        val rows = mutableListOf<List<String>>()
        rows += listOf("uuid", "number", "question", "options", "answer", "explanation", "type", "tag", "tags", "knowledgePoints", "difficulty")
        questions.forEach { q ->
            rows += listOf(
                q.uuid, q.number.toString(), q.question, gson.toJson(q.options), q.answer,
                q.explanation.orEmpty(), q.resolvedType, q.tag.orEmpty(),
                q.tags.joinToString("|"), q.knowledgePoints.joinToString("|"), q.difficulty.toString()
            )
        }
        val sheet = buildString {
            append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
            append("""<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetData>""")
            rows.forEachIndexed { r, row ->
                append("<row r=\"${r + 1}\">")
                row.forEachIndexed { c, value ->
                    val ref = "${columnName(c)}${r + 1}"
                    append("<c r=\"$ref\" t=\"inlineStr\"><is><t xml:space=\"preserve\">${xmlEscape(value)}</t></is></c>")
                }
                append("</row>")
            }
            append("</sheetData></worksheet>")
        }
        return buildZip(mapOf(
            "[Content_Types].xml" to """<?xml version="1.0" encoding="UTF-8"?><Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/><Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/></Types>""",
            "_rels/.rels" to """<?xml version="1.0" encoding="UTF-8"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/></Relationships>""",
            "xl/workbook.xml" to """<?xml version="1.0" encoding="UTF-8"?><workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets><sheet name="Questions" sheetId="1" r:id="rId1"/></sheets></workbook>""",
            "xl/_rels/workbook.xml.rels" to """<?xml version="1.0" encoding="UTF-8"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/></Relationships>""",
            "xl/worksheets/sheet1.xml" to sheet
        ))
    }

    private fun exportDocx(questions: List<Question>): ByteArray {
        val paragraphs = mutableListOf<String>()
        questions.forEachIndexed { index, q ->
            paragraphs += "${index + 1}. ${q.question}"
            q.options.entries.sortedBy { it.key }.forEach { (k, v) -> paragraphs += "$k. $v" }
            paragraphs += "答案：${q.answer}"
            if (!q.explanation.isNullOrBlank()) paragraphs += "解析：${q.explanation}"
            paragraphs += ""
        }
        val document = buildString {
            append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
            append("""<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body>""")
            paragraphs.forEach { p ->
                append("<w:p><w:r><w:t xml:space=\"preserve\">${xmlEscape(p)}</w:t></w:r></w:p>")
            }
            append("</w:body></w:document>")
        }
        return buildZip(mapOf(
            "[Content_Types].xml" to """<?xml version="1.0" encoding="UTF-8"?><Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/></Types>""",
            "_rels/.rels" to """<?xml version="1.0" encoding="UTF-8"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/></Relationships>""",
            "word/document.xml" to document
        ))
    }

    private fun exportPdf(questions: List<Question>): ByteArray {
        val pdf = PdfDocument()
        val paint = Paint().apply { textSize = 11f; color = Color.BLACK }
        val titlePaint = Paint().apply { textSize = 14f; color = Color.BLACK; isFakeBoldText = true }
        val pageWidth = 595
        val pageHeight = 842
        val margin = 36f
        val lineHeight = 15f
        val maxWidth = pageWidth - margin * 2
        var pageNumber = 1
        var page = pdf.startPage(PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNumber).create())
        var canvas = page.canvas
        var y = margin + 12f
        fun newPage() {
            pdf.finishPage(page)
            pageNumber++
            page = pdf.startPage(PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNumber).create())
            canvas = page.canvas
            y = margin + 12f
        }
        fun drawWrapped(text: String, p: Paint) {
            text.split('\n').forEach { paragraph ->
                var line = ""
                paragraph.forEach { ch ->
                    val test = line + ch
                    if (p.measureText(test) > maxWidth && line.isNotEmpty()) {
                        if (y > pageHeight - margin) newPage()
                        canvas.drawText(line, margin, y, p)
                        y += lineHeight
                        line = ch.toString()
                    } else line = test
                }
                if (line.isNotEmpty()) {
                    if (y > pageHeight - margin) newPage()
                    canvas.drawText(line, margin, y, p)
                    y += lineHeight
                }
            }
        }
        questions.forEachIndexed { index, q ->
            if (y > pageHeight - margin - 60) newPage()
            drawWrapped("${index + 1}. ${q.question}", titlePaint)
            q.options.entries.sortedBy { it.key }.forEach { (k, v) -> drawWrapped("$k. $v", paint) }
            drawWrapped("答案：${q.answer}", paint)
            if (!q.explanation.isNullOrBlank()) drawWrapped("解析：${q.explanation}", paint)
            y += 6f
        }
        pdf.finishPage(page)
        val out = ByteArrayOutputStream()
        pdf.writeTo(out)
        pdf.close()
        return out.toByteArray()
    }

    private fun exportApkg(questions: List<Question>): ByteArray {
        val temp = File(context.cacheDir, "export_${UUID.randomUUID()}.anki")
        try {
            if (temp.exists()) temp.delete()
            val db = SQLiteDatabase.openOrCreateDatabase(temp, null)
            db.execSQL("CREATE TABLE notes (id INTEGER PRIMARY KEY, guid TEXT, mid INTEGER, mod INTEGER, usn INTEGER, tags TEXT, flds TEXT, sfld TEXT, csum INTEGER, flags INTEGER, data TEXT)")
            db.execSQL("CREATE TABLE cards (id INTEGER PRIMARY KEY, nid INTEGER, did INTEGER, ord INTEGER, mod INTEGER, usn INTEGER, type INTEGER, queue INTEGER, due INTEGER, ivl INTEGER, factor INTEGER, reps INTEGER, lapses INTEGER, left INTEGER, odue INTEGER, odid INTEGER, flags INTEGER, data TEXT)")
            db.execSQL("CREATE TABLE col (id INTEGER PRIMARY KEY, crts INTEGER, mod INTEGER, scm INTEGER, ver INTEGER, dty INTEGER, usn INTEGER, ls INTEGER, conf TEXT, models TEXT, decks TEXT, dconf TEXT, tags TEXT)")
            val nowSec = System.currentTimeMillis() / 1000
            db.execSQL("INSERT INTO col VALUES (1,$nowSec,$nowSec,$nowSec,11,0,0,0,'{}','{}','{}','{}','{}')")
            questions.forEachIndexed { index, q ->
                val front = q.question.stripHtml()
                val back = buildString {
                    append("答案：${q.answer}")
                    if (!q.explanation.isNullOrBlank()) append("<br><br>${q.explanation}")
                }
                val flds = front.replace("\u001f", " ") + "\u001f" + back.replace("\u001f", " ")
                db.execSQL(
                    "INSERT INTO notes VALUES (?,?,1,?,0,?,?,?,?,0,'')",
                    arrayOf<Any>(index + 1, UUID.randomUUID().toString(), nowSec, "learnhelper", flds, front, front.hashCode())
                )
                db.execSQL(
                    "INSERT INTO cards VALUES (?,?,1,0,?,0,0,0,?,0,2500,0,0,0,0,0,0,'')",
                    arrayOf<Any>(index + 1, index + 1, nowSec, index + 1)
                )
            }
            db.close()
            return buildZip(mapOf("collection.anki2" to temp.readBytes(), "media" to "{}".toByteArray()))
        } finally {
            temp.delete()
        }
    }

    private fun buildZip(entries: Map<String, *>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            entries.forEach { (name, value) ->
                zip.putNextEntry(ZipEntry(name))
                val data = when (value) {
                    is ByteArray -> value
                    else -> value.toString().toByteArray(Charsets.UTF_8)
                }
                zip.write(data)
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    private fun columnName(index: Int): String {
        var n = index
        val sb = StringBuilder()
        while (true) {
            sb.insert(0, ('A' + (n % 26)))
            n = n / 26 - 1
            if (n < 0) break
        }
        return sb.toString()
    }

    private fun xmlEscape(input: String): String = input
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&apos;")

    private fun splitList(raw: String): List<String> =
        raw.split(Regex("[|,，;；、\\n]+")).map { it.trim() }.filter { it.isNotBlank() }.distinct()
}
