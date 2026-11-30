package com.customerrecorder

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.net.Uri
import android.provider.OpenableColumns
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import java.io.File
import java.util.UUID

data class Manual(val id: Long, val name: String, val kind: String,
    val version: String, val path: String, val pageCount: Int)
data class ManualHit(val documentId: Long, val manualName: String, val version: String,
    val page: Int, val excerpt: String)

/** Keeps exact model identifiers while extracting useful terms from natural-language questions. */
internal object KnowledgeQuery {
    private val domainTerms = listOf("驱动器", "触摸屏", "工业软件", "上位机", "数据采集",
        "电机", "扭矩", "转矩", "功率", "电流", "电压", "通信", "通讯", "能耗", "水电气")
    private val ignored = setOf("怎么", "如何", "请问", "查询", "有没有", "是否", "关于", "什么", "哪个")

    fun terms(query: String): List<String> {
        val words = Regex("[A-Za-z][A-Za-z0-9._-]*|[0-9][A-Za-z0-9._-]*|[\\u4e00-\\u9fff]{2,}")
            .findAll(query).map { it.value }.toList()
        val expanded = words.flatMap { word ->
            if (word.first() !in '\u4e00'..'\u9fff') listOf(word)
            else {
                val known = domainTerms.filter { word.contains(it) }
                if (known.isNotEmpty()) known else if (word.length <= 6) listOf(word)
                else word.windowed(2, 2).filter { it !in ignored }
            }
        }
        return expanded.filter { it.length >= 2 && it !in ignored }
            .distinctBy { it.lowercase() }.take(8)
    }

    fun score(text: String, name: String, terms: List<String>): Int = terms.sumOf { term ->
        val exact = text.contains(term, ignoreCase = true)
        val title = name.contains(term, ignoreCase = true)
        (if (exact) 10 + term.length else 0) + (if (title) 20 else 0)
    }
}

/** Local text extraction and keyword search for user-selected manuals. */
class KnowledgeDatabase(private val context: Context) :
    SQLiteOpenHelper(context, "knowledge.db", null, 1) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE documents (
            id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL, kind TEXT NOT NULL,
            version TEXT NOT NULL, path TEXT NOT NULL, page_count INTEGER NOT NULL,
            created_at INTEGER NOT NULL)""")
        db.execSQL("""CREATE TABLE pages (
            id INTEGER PRIMARY KEY AUTOINCREMENT, document_id INTEGER NOT NULL,
            page_number INTEGER NOT NULL, text TEXT NOT NULL)""")
        db.execSQL("CREATE INDEX idx_pages_document ON pages(document_id)")
    }
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    fun importManual(uri: Uri, kind: String, version: String): Manual {
        val fileName = context.contentResolver.query(uri,
            arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        } ?: uri.lastPathSegment ?: "资料"
        val isPdf = fileName.endsWith(".pdf", true)
        require(isPdf || fileName.endsWith(".txt", true)) { "目前支持文字版 PDF 或 TXT" }
        val targetDir = File(context.filesDir, "manuals")
        check(targetDir.isDirectory || targetDir.mkdirs()) { "无法创建资料目录" }
        val target = File(targetDir, "${UUID.randomUUID()}.${if (isPdf) "pdf" else "txt"}")
        try {
            val input = context.contentResolver.openInputStream(uri) ?: error("无法读取资料")
            input.use { source -> target.outputStream().use { destination ->
                var total = 0L
                val buffer = ByteArray(8192)
                while (true) {
                    val count = source.read(buffer)
                    if (count < 0) break
                    total += count
                    require(total <= 30L * 1024 * 1024) { "资料超过 30 MB，请拆分后导入" }
                    destination.write(buffer, 0, count)
                }
            } }
            val pages = extractPages(target)
            require(pages.any { it.isNotBlank() }) { "未提取到文字；扫描版 PDF 暂需 OCR" }
            val db = writableDatabase
            db.beginTransaction()
            try {
                val documentId = db.insertOrThrow("documents", null, ContentValues().apply {
                    put("name", fileName.take(200)); put("kind", kind.trim())
                    put("version", version.trim()); put("path", target.absolutePath)
                    put("page_count", pages.size); put("created_at", System.currentTimeMillis())
                })
                pages.forEachIndexed { index, text ->
                    if (text.isNotBlank()) db.insertOrThrow("pages", null, ContentValues().apply {
                        put("document_id", documentId); put("page_number", index + 1)
                        put("text", text)
                    })
                }
                db.setTransactionSuccessful()
                return Manual(documentId, fileName, kind.trim(), version.trim(),
                    target.absolutePath, pages.size)
            } finally { db.endTransaction() }
        } catch (error: Exception) {
            target.delete()
            throw error
        }
    }

    private fun extractPages(file: File): List<String> {
        if (file.extension.equals("txt", true)) return listOf(file.readText(Charsets.UTF_8))
        PDFBoxResourceLoader.init(context)
        PDDocument.load(file).use { document ->
            require(document.numberOfPages <= 1000) { "资料超过 1000 页，请拆分后导入" }
            val stripper = PDFTextStripper()
            return (1..document.numberOfPages).map { page ->
                stripper.startPage = page
                stripper.endPage = page
                stripper.getText(document).trim()
            }
        }
    }

    fun listManuals(): List<Manual> = buildList {
        readableDatabase.rawQuery(
            "SELECT id,name,kind,version,path,page_count FROM documents ORDER BY id DESC", null
        ).use { cursor ->
            while (cursor.moveToNext()) add(Manual(cursor.getLong(0), cursor.getString(1),
                cursor.getString(2), cursor.getString(3), cursor.getString(4), cursor.getInt(5)))
        }
    }

    fun search(query: String, kind: String? = null): List<ManualHit> {
        val terms = KnowledgeQuery.terms(query)
        if (terms.isEmpty()) return emptyList()
        val conditions = "(" + terms.joinToString(" OR ") {
            "p.text LIKE ? ESCAPE '\\' OR d.name LIKE ? ESCAPE '\\'"
        } + ")" + if (kind.isNullOrBlank()) "" else " AND d.kind=?"
        val escaped = terms.map { "%" + it.replace("\\", "\\\\")
            .replace("%", "\\%").replace("_", "\\_") + "%" }
        val args = (escaped.flatMap { listOf(it, it) } +
            if (kind.isNullOrBlank()) emptyList() else listOf(kind)).toTypedArray()
        val candidates = buildList {
            readableDatabase.rawQuery(
                "SELECT d.id,d.name,d.version,p.page_number,p.text FROM pages p " +
                    "JOIN documents d ON d.id=p.document_id WHERE $conditions " +
                    "ORDER BY d.id DESC,p.page_number LIMIT 400", args
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    val text = cursor.getString(4)
                    val name = cursor.getString(1)
                    val at = terms.map { text.indexOf(it, ignoreCase = true) }
                        .firstOrNull { it >= 0 } ?: 0
                    val start = (at - 55).coerceAtLeast(0)
                    val end = (at + 135).coerceAtMost(text.length)
                    add(KnowledgeQuery.score(text, name, terms) to ManualHit(cursor.getLong(0),
                        name, cursor.getString(2), cursor.getInt(3),
                        text.substring(start, end).replace(Regex("\\s+"), " "))))
                }
            }
        }
        return candidates.sortedByDescending { it.first }.take(50).map { it.second }
    }

    fun pageText(documentId: Long, page: Int): String = readableDatabase.rawQuery(
        "SELECT text FROM pages WHERE document_id=? AND page_number=? LIMIT 1",
        arrayOf(documentId.toString(), page.toString())
    ).use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else "资料页不存在" }

    fun delete(manual: Manual) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete("pages", "document_id=?", arrayOf(manual.id.toString()))
            db.delete("documents", "id=?", arrayOf(manual.id.toString()))
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        File(manual.path).delete()
    }
}
