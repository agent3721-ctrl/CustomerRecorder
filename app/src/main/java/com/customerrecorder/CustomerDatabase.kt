package com.customerrecorder

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONArray
import org.json.JSONObject

data class Meeting(
    val id: Long,
    val customerId: Long?,
    val title: String,
    val audioPath: String?,
    val transcript: String,
    val summary: String
)

data class Customer(
    val id: Long,
    val name: String,
    val company: String,
    val phone: String,
    val notes: String,
    val officeAddress: String = "",
    val siteAddress: String = "",
    val department: String = "",
    val title: String = "",
    val email: String = "",
    val wechat: String = ""
)

data class Contact(val id: Long, val customerId: Long, val name: String,
    val title: String, val phone: String, val email: String, val wechat: String)

data class Issue(val id: Long, val customerId: Long, val quote: String,
    val description: String, val missingInfo: String, val sourceAudio: String?, val status: String,
    val evidenceType: String = "客户原句")

data class FollowupTask(val id: Long, val issueId: Long, val action: String,
    val owner: String, val dueDate: String, val status: String, val result: String)

data class ReviewedTask(val quote: String, val description: String, val missingInfo: String,
    val action: String, val owner: String, val dueDate: String,
    val evidenceType: String = "客户原句")

data class Opportunity(val id: Long, val customerId: Long, val goal: String,
    val currentState: String, val missingData: String, val pilot: String, val status: String)

data class IssueCitation(val id: Long, val issueId: Long, val manualName: String,
    val version: String, val page: Int, val excerpt: String)

/** Local-only customer database. No network permission or remote sync is required. */
class CustomerDatabase(context: Context) : SQLiteOpenHelper(context, "customer_recorder.db", null, 5) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE customers (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                name TEXT NOT NULL,
                company TEXT NOT NULL DEFAULT '',
                phone TEXT NOT NULL DEFAULT '',
                notes TEXT NOT NULL DEFAULT '',
                office_address TEXT NOT NULL DEFAULT '',
                site_address TEXT NOT NULL DEFAULT '',
                department TEXT NOT NULL DEFAULT '',
                title TEXT NOT NULL DEFAULT '',
                email TEXT NOT NULL DEFAULT '',
                wechat TEXT NOT NULL DEFAULT '',
                created_at INTEGER NOT NULL
            )"""
        )
        db.execSQL(
            """CREATE TABLE meetings (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                customer_id INTEGER REFERENCES customers(id),
                title TEXT NOT NULL,
                audio_path TEXT,
                transcript TEXT NOT NULL DEFAULT '',
                summary TEXT NOT NULL DEFAULT '',
                created_at INTEGER NOT NULL
            )"""
        )
        db.execSQL("CREATE INDEX idx_meetings_customer ON meetings(customer_id)")
        createFollowupTables(db)
        createCitationTable(db)
        createContactsTable(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) createFollowupTables(db)
        if (oldVersion < 3) createCitationTable(db)
        if (oldVersion < 4) {
            listOf("office_address", "site_address", "department", "title", "email", "wechat")
                .forEach { db.execSQL("ALTER TABLE customers ADD COLUMN $it TEXT NOT NULL DEFAULT ''") }
            createContactsTable(db)
            db.execSQL("UPDATE customers SET company=name WHERE TRIM(company)=''")
            db.execSQL("INSERT INTO contacts (customer_id,name,title,phone,email,wechat,created_at) " +
                "SELECT id,name,'',phone,'','',created_at FROM customers WHERE TRIM(name)!=''")
        }
        if (oldVersion in 2..4) db.execSQL(
            "ALTER TABLE issues ADD COLUMN evidence_type TEXT NOT NULL DEFAULT '客户原句'")
    }

    private fun createContactsTable(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE IF NOT EXISTS contacts (
            id INTEGER PRIMARY KEY AUTOINCREMENT, customer_id INTEGER NOT NULL,
            name TEXT NOT NULL, title TEXT NOT NULL DEFAULT '',
            phone TEXT NOT NULL DEFAULT '', email TEXT NOT NULL DEFAULT '',
            wechat TEXT NOT NULL DEFAULT '', created_at INTEGER NOT NULL)""")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_contacts_customer ON contacts(customer_id)")
    }

    private fun createCitationTable(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE IF NOT EXISTS issue_citations (
            id INTEGER PRIMARY KEY AUTOINCREMENT, issue_id INTEGER NOT NULL,
            manual_name TEXT NOT NULL, version TEXT NOT NULL,
            page_number INTEGER NOT NULL, excerpt TEXT NOT NULL,
            created_at INTEGER NOT NULL)""")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_citations_issue ON issue_citations(issue_id)")
    }

    private fun createFollowupTables(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE IF NOT EXISTS issues (
            id INTEGER PRIMARY KEY AUTOINCREMENT, customer_id INTEGER NOT NULL,
            quote TEXT NOT NULL, description TEXT NOT NULL, missing_info TEXT NOT NULL,
            source_audio TEXT, status TEXT NOT NULL DEFAULT '待处理',
            evidence_type TEXT NOT NULL DEFAULT '客户原句', created_at INTEGER NOT NULL)""")
        db.execSQL("""CREATE TABLE IF NOT EXISTS followup_tasks (
            id INTEGER PRIMARY KEY AUTOINCREMENT, issue_id INTEGER NOT NULL,
            action TEXT NOT NULL, owner TEXT NOT NULL, due_date TEXT NOT NULL,
            status TEXT NOT NULL DEFAULT '待办', result TEXT NOT NULL DEFAULT '',
            created_at INTEGER NOT NULL)""")
        db.execSQL("""CREATE TABLE IF NOT EXISTS opportunities (
            id INTEGER PRIMARY KEY AUTOINCREMENT, customer_id INTEGER NOT NULL,
            goal TEXT NOT NULL, current_state TEXT NOT NULL, missing_data TEXT NOT NULL,
            pilot TEXT NOT NULL, status TEXT NOT NULL DEFAULT '线索', created_at INTEGER NOT NULL)""")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_issues_customer ON issues(customer_id)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_opportunities_customer ON opportunities(customer_id)")
    }

    fun addCustomer(name: String, company: String, phone: String, notes: String,
        officeAddress: String = "", siteAddress: String = "", department: String = "",
        title: String = "", email: String = "", wechat: String = ""): Long {
        require(company.isNotBlank() || name.isNotBlank()) { "请填写公司名称" }
        val values = ContentValues().apply {
            put("name", name.trim())
            put("company", company.ifBlank { name }.trim())
            put("phone", phone.trim())
            put("notes", notes.trim())
            put("office_address", officeAddress.trim())
            put("site_address", siteAddress.trim())
            put("department", department.trim())
            put("title", title.trim())
            put("email", email.trim())
            put("wechat", wechat.trim())
            put("created_at", System.currentTimeMillis())
        }
        val db = writableDatabase
        db.beginTransaction()
        try {
            val customerId = db.insertOrThrow("customers", null, values)
            if (name.isNotBlank()) addContact(customerId, name, title, phone, email, wechat)
            db.setTransactionSuccessful()
            return customerId
        } finally { db.endTransaction() }
    }

    fun addContact(customerId: Long, name: String, title: String, phone: String,
        email: String, wechat: String): Long {
        require(name.isNotBlank()) { "请填写联系人姓名" }
        return writableDatabase.insertOrThrow("contacts", null, ContentValues().apply {
            put("customer_id", customerId); put("name", name.trim())
            put("title", title.trim()); put("phone", phone.trim())
            put("email", email.trim()); put("wechat", wechat.trim())
            put("created_at", System.currentTimeMillis())
        })
    }

    fun updateCompany(customer: Customer) {
        require(customer.company.isNotBlank()) { "请填写公司名称" }
        val db = writableDatabase
        db.beginTransaction()
        try {
            val count = db.update("customers", ContentValues().apply {
                put("name", customer.name.trim()); put("company", customer.company.trim())
                put("phone", customer.phone.trim()); put("notes", customer.notes.trim())
                put("office_address", customer.officeAddress.trim())
                put("site_address", customer.siteAddress.trim())
                put("department", customer.department.trim()); put("title", customer.title.trim())
                put("email", customer.email.trim()); put("wechat", customer.wechat.trim())
            }, "id=?", arrayOf(customer.id.toString()))
            check(count == 1) { "公司档案不存在" }
            val primary = listContacts(customer.id).firstOrNull()
            if (primary != null) {
                db.update("contacts", ContentValues().apply {
                    put("name", customer.name.trim()); put("title", customer.title.trim())
                    put("phone", customer.phone.trim()); put("email", customer.email.trim())
                    put("wechat", customer.wechat.trim())
                }, "id=?", arrayOf(primary.id.toString()))
            } else if (customer.name.isNotBlank()) {
                addContact(customer.id, customer.name, customer.title, customer.phone,
                    customer.email, customer.wechat)
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    fun listContacts(customerId: Long): List<Contact> = buildList {
        readableDatabase.rawQuery(
            "SELECT id,customer_id,name,title,phone,email,wechat FROM contacts WHERE customer_id=? ORDER BY id",
            arrayOf(customerId.toString())).use { cursor ->
            while (cursor.moveToNext()) add(Contact(cursor.getLong(0), cursor.getLong(1),
                cursor.getString(2), cursor.getString(3), cursor.getString(4),
                cursor.getString(5), cursor.getString(6)))
        }
    }

    fun listCustomers(): List<Customer> {
        val customers = mutableListOf<Customer>()
        readableDatabase.query(
            "customers", arrayOf("id", "name", "company", "phone", "notes",
                "office_address", "site_address", "department", "title", "email", "wechat"),
            null, null, null, null, "created_at DESC"
        ).use { cursor ->
            while (cursor.moveToNext()) {
                customers.add(
                    Customer(
                        cursor.getLong(0), cursor.getString(1),
                        cursor.getString(2), cursor.getString(3), cursor.getString(4),
                        cursor.getString(5), cursor.getString(6), cursor.getString(7),
                        cursor.getString(8), cursor.getString(9), cursor.getString(10)
                    )
                )
            }
        }
        return customers
    }

    fun meetingForAudio(audioPath: String): Meeting? {
        readableDatabase.query(
            "meetings", arrayOf("id", "customer_id", "title", "audio_path", "transcript", "summary"),
            "audio_path = ?", arrayOf(audioPath), null, null, "id DESC", "1"
        ).use { cursor ->
            if (!cursor.moveToFirst()) return null
            return Meeting(cursor.getLong(0), if (cursor.isNull(1)) null else cursor.getLong(1),
                cursor.getString(2), cursor.getString(3), cursor.getString(4), cursor.getString(5))
        }
    }

    fun saveMeeting(
        audioPath: String, customerId: Long?, title: String, transcript: String, summary: String
    ) {
        require(title.isNotBlank()) { "请填写会议标题" }
        val existing = meetingForAudio(audioPath)
        val values = ContentValues().apply {
            if (customerId == null) putNull("customer_id") else put("customer_id", customerId)
            put("title", title.trim())
            put("audio_path", audioPath)
            put("transcript", transcript.trim())
            put("summary", summary.trim())
            if (existing == null) put("created_at", System.currentTimeMillis())
        }
        if (existing == null) writableDatabase.insertOrThrow("meetings", null, values)
        else writableDatabase.update("meetings", values, "id = ?", arrayOf(existing.id.toString()))
    }

    fun addMeeting(customerId: Long?, title: String, audioPath: String?): Long {
        val values = ContentValues().apply {
            if (customerId != null) put("customer_id", customerId) else putNull("customer_id")
            put("title", title)
            put("audio_path", audioPath)
            put("created_at", System.currentTimeMillis())
        }
        return writableDatabase.insertOrThrow("meetings", null, values)
    }

    fun renameRecording(old: java.io.File, label: String): java.io.File {
        val clean = label.trim().removeSuffix(".m4a")
        require(clean.isNotBlank() && clean.length <= 60 &&
            !clean.contains('/') && !clean.contains('\\') &&
            clean.none { it.isISOControl() } && clean != "." && clean != "..") {
            "名称需为 1–60 字，且不能含路径符号" }
        val next = java.io.File(old.parentFile, "$clean.m4a")
        require(old.isFile) { "录音不存在" }
        if (old.absolutePath == next.absolutePath) return old
        require(!next.exists()) { "已有同名录音" }
        check(old.renameTo(next)) { "重命名失败" }
        val db = writableDatabase
        try {
            db.beginTransaction()
            db.execSQL("UPDATE meetings SET audio_path = ? WHERE audio_path = ?",
                arrayOf(next.absolutePath, old.absolutePath))
            db.execSQL("UPDATE issues SET source_audio = ? WHERE source_audio = ?",
                arrayOf(next.absolutePath, old.absolutePath))
            db.setTransactionSuccessful()
        } catch (error: Exception) {
            next.renameTo(old)
            throw error
        } finally {
            db.endTransaction()
        }
        return next
    }

    fun deleteRecording(file: java.io.File) {
        require(file.isFile) { "录音不存在" }
        check(file.delete()) { "删除录音失败" }
        writableDatabase.delete("meetings", "audio_path = ?", arrayOf(file.absolutePath))
        writableDatabase.execSQL("UPDATE issues SET source_audio = NULL WHERE source_audio = ?",
            arrayOf(file.absolutePath))
    }

    fun addIssue(customerId: Long, quote: String, description: String,
                 missingInfo: String, sourceAudio: String?, evidenceType: String = "客户原句"): Long {
        require(evidenceType in listOf("客户原句", "AI建议", "待核对")) { "无效的待办来源" }
        require(description.isNotBlank() && (evidenceType != "客户原句" || quote.isNotBlank())) {
            "请填写痛点描述；客户原句类型还需填写原句" }
        val values = ContentValues().apply {
            put("customer_id", customerId)
            put("quote", quote.trim())
            put("description", description.trim())
            put("missing_info", missingInfo.trim())
            put("evidence_type", evidenceType)
            if (sourceAudio == null) putNull("source_audio") else put("source_audio", sourceAudio)
            put("created_at", System.currentTimeMillis())
        }
        return writableDatabase.insertOrThrow("issues", null, values)
    }

    fun listIssues(customerId: Long): List<Issue> = buildList {
        readableDatabase.rawQuery(
            "SELECT id,customer_id,quote,description,missing_info,source_audio,status,evidence_type " +
                "FROM issues WHERE customer_id=? ORDER BY id DESC", arrayOf(customerId.toString())
        ).use { cursor ->
            while (cursor.moveToNext()) add(Issue(cursor.getLong(0), cursor.getLong(1),
                cursor.getString(2), cursor.getString(3), cursor.getString(4),
                if (cursor.isNull(5)) null else cursor.getString(5), cursor.getString(6), cursor.getString(7)))
        }
    }

    fun addCitation(issueId: Long, hit: ManualHit): Long {
        require(hit.excerpt.isNotBlank()) { "引用片段为空" }
        return writableDatabase.insertOrThrow("issue_citations", null, ContentValues().apply {
            put("issue_id", issueId); put("manual_name", hit.manualName)
            put("version", hit.version); put("page_number", hit.page)
            put("excerpt", hit.excerpt); put("created_at", System.currentTimeMillis())
        })
    }

    fun listCitations(issueId: Long): List<IssueCitation> = buildList {
        readableDatabase.rawQuery(
            "SELECT id,issue_id,manual_name,version,page_number,excerpt " +
                "FROM issue_citations WHERE issue_id=? ORDER BY id DESC",
            arrayOf(issueId.toString())
        ).use { cursor ->
            while (cursor.moveToNext()) add(IssueCitation(cursor.getLong(0), cursor.getLong(1),
                cursor.getString(2), cursor.getString(3), cursor.getInt(4), cursor.getString(5)))
        }
    }

    fun setIssueStatus(id: Long, status: String) {
        require(status == "待处理" || status == "已解决") { "无效状态" }
        writableDatabase.execSQL("UPDATE issues SET status=? WHERE id=?", arrayOf(status, id))
    }

    fun addTask(issueId: Long, action: String, owner: String, dueDate: String): Long {
        require(action.isNotBlank()) { "请填写具体待办动作" }
        if (dueDate.isNotBlank()) require(runCatching { java.time.LocalDate.parse(dueDate.trim()) }.isSuccess) {
            "截止日请用 YYYY-MM-DD 格式" }
        val values = ContentValues().apply {
            put("issue_id", issueId)
            put("action", action.trim())
            put("owner", owner.trim())
            put("due_date", dueDate.trim())
            put("created_at", System.currentTimeMillis())
        }
        return writableDatabase.insertOrThrow("followup_tasks", null, values)
    }

    fun createIssueAndTask(customerId: Long, quote: String, description: String,
        missingInfo: String, sourceAudio: String?, action: String, owner: String,
        dueDate: String): Long {
        require(owner.isNotBlank()) { "请填写待办负责人" }
        val db = writableDatabase
        db.beginTransaction()
        try {
            val issueId = addIssue(customerId, quote, description, missingInfo, sourceAudio)
            addTask(issueId, action, owner, dueDate)
            db.setTransactionSuccessful()
            return issueId
        } finally { db.endTransaction() }
    }

    fun saveReviewedTasks(customerId: Long, sourceAudio: String?, tasks: List<ReviewedTask>): Int {
        require(tasks.isNotEmpty()) { "请先选择待办" }
        tasks.forEach { task ->
            require((task.evidenceType != "客户原句" || task.quote.isNotBlank()) &&
                task.evidenceType in listOf("客户原句", "AI建议", "待核对") && task.description.isNotBlank() &&
                task.action.isNotBlank() && task.owner.isNotBlank()) {
                "请检查每条待办的来源、痛点、动作和负责人" }
            if (task.dueDate.isNotBlank()) require(runCatching {
                java.time.LocalDate.parse(task.dueDate.trim()) }.isSuccess) { "截止日请用 YYYY-MM-DD 格式" }
        }
        val db = writableDatabase
        db.beginTransaction()
        try {
            tasks.forEach { task ->
                val issue = addIssue(customerId, task.quote, task.description,
                    task.missingInfo, sourceAudio, task.evidenceType)
                addTask(issue, task.action, task.owner, task.dueDate)
            }
            db.setTransactionSuccessful()
            return tasks.size
        } finally { db.endTransaction() }
    }

    fun listTasks(customerId: Long): List<FollowupTask> = buildList {
        readableDatabase.rawQuery(
            "SELECT t.id,t.issue_id,t.action,t.owner,t.due_date,t.status,t.result " +
                "FROM followup_tasks t JOIN issues i ON i.id=t.issue_id " +
                "WHERE i.customer_id=? ORDER BY t.id DESC", arrayOf(customerId.toString())
        ).use { cursor ->
            while (cursor.moveToNext()) add(FollowupTask(cursor.getLong(0), cursor.getLong(1),
                cursor.getString(2), cursor.getString(3), cursor.getString(4),
                cursor.getString(5), cursor.getString(6)))
        }
    }

    fun completeTask(id: Long, result: String) {
        require(result.isNotBlank()) { "请填写处理结果" }
        writableDatabase.execSQL("UPDATE followup_tasks SET status='已完成',result=? WHERE id=?",
            arrayOf(result.trim(), id))
    }

    fun addOpportunity(customerId: Long, goal: String, currentState: String,
                       missingData: String, pilot: String): Long {
        require(goal.isNotBlank()) { "请填写客户希望改善的指标或目标" }
        val values = ContentValues().apply {
            put("customer_id", customerId)
            put("goal", goal.trim())
            put("current_state", currentState.trim())
            put("missing_data", missingData.trim())
            put("pilot", pilot.trim())
            put("created_at", System.currentTimeMillis())
        }
        return writableDatabase.insertOrThrow("opportunities", null, values)
    }

    fun listOpportunities(customerId: Long): List<Opportunity> = buildList {
        readableDatabase.rawQuery(
            "SELECT id,customer_id,goal,current_state,missing_data,pilot,status " +
                "FROM opportunities WHERE customer_id=? ORDER BY id DESC", arrayOf(customerId.toString())
        ).use { cursor ->
            while (cursor.moveToNext()) add(Opportunity(cursor.getLong(0), cursor.getLong(1),
                cursor.getString(2), cursor.getString(3), cursor.getString(4),
                cursor.getString(5), cursor.getString(6)))
        }
    }

    fun setOpportunityStatus(id: Long, status: String) {
        require(status in setOf("线索", "试点中", "已结束")) { "无效状态" }
        writableDatabase.execSQL("UPDATE opportunities SET status=? WHERE id=?", arrayOf(status, id))
    }

    fun exportJson(): JSONObject {
        val result = JSONObject().put("version", 5)
        val customers = JSONArray()
        readableDatabase.rawQuery(
            "SELECT id,name,company,phone,notes,created_at,office_address,site_address," +
                "department,title,email,wechat FROM customers ORDER BY id", null
        ).use { cursor ->
            while (cursor.moveToNext()) customers.put(JSONObject()
                .put("id", cursor.getLong(0)).put("name", cursor.getString(1))
                .put("company", cursor.getString(2)).put("phone", cursor.getString(3))
                .put("notes", cursor.getString(4)).put("created_at", cursor.getLong(5))
                .put("office_address", cursor.getString(6)).put("site_address", cursor.getString(7))
                .put("department", cursor.getString(8)).put("title", cursor.getString(9))
                .put("email", cursor.getString(10)).put("wechat", cursor.getString(11)))
        }
        val meetings = JSONArray()
        readableDatabase.rawQuery(
            "SELECT id,customer_id,title,audio_path,transcript,summary,created_at FROM meetings ORDER BY id", null
        ).use { cursor ->
            while (cursor.moveToNext()) meetings.put(JSONObject()
                .put("id", cursor.getLong(0))
                .put("customer_id", if (cursor.isNull(1)) JSONObject.NULL else cursor.getLong(1))
                .put("title", cursor.getString(2))
                .put("audio", if (cursor.isNull(3)) JSONObject.NULL else
                    java.io.File(cursor.getString(3)).name)
                .put("transcript", cursor.getString(4)).put("summary", cursor.getString(5))
                .put("created_at", cursor.getLong(6)))
        }
        result.put("customers", customers).put("meetings", meetings)
        listOf("issues", "followup_tasks", "opportunities", "issue_citations", "contacts").forEach { table ->
            val items = JSONArray()
            readableDatabase.rawQuery("SELECT * FROM $table ORDER BY id", null).use { cursor ->
                while (cursor.moveToNext()) {
                    val item = JSONObject()
                    for (column in 0 until cursor.columnCount) {
                        val key = cursor.getColumnName(column)
                        val value: Any = when {
                            cursor.isNull(column) -> JSONObject.NULL
                            cursor.getType(column) == android.database.Cursor.FIELD_TYPE_INTEGER -> cursor.getLong(column)
                            else -> cursor.getString(column)
                        }
                        item.put(key, if (key == "source_audio" && value is String)
                            java.io.File(value).name else value)
                    }
                    items.put(item)
                }
            }
            result.put(table, items)
        }
        return result
    }

    /** Merge validated backup data; existing rows are never deleted or changed. */
    fun importJson(data: JSONObject, audioPaths: Map<String, String>): Pair<Int, Int> {
        val version = data.getInt("version")
        require(version in 1..5) { "不支持此备份版本" }
        val customers = data.getJSONArray("customers")
        val meetings = data.getJSONArray("meetings")
        val issues = if (version >= 2) data.getJSONArray("issues") else JSONArray()
        val tasks = if (version >= 2) data.getJSONArray("followup_tasks") else JSONArray()
        val opportunities = if (version >= 2) data.getJSONArray("opportunities") else JSONArray()
        val citations = if (version >= 3) data.getJSONArray("issue_citations") else JSONArray()
        val contacts = if (version >= 4) data.getJSONArray("contacts") else JSONArray()
        val db = writableDatabase
        val idMap = mutableMapOf<Long, Long>()
        val issueMap = mutableMapOf<Long, Long>()
        db.beginTransaction()
        try {
            for (i in 0 until customers.length()) {
                val item = customers.getJSONObject(i)
                val values = ContentValues().apply {
                    put("name", item.getString("name"))
                    put("company", item.getString("company").ifBlank { item.getString("name") })
                    put("phone", item.getString("phone"))
                    put("notes", item.getString("notes"))
                    put("office_address", item.optString("office_address"))
                    put("site_address", item.optString("site_address"))
                    put("department", item.optString("department"))
                    put("title", item.optString("title"))
                    put("email", item.optString("email"))
                    put("wechat", item.optString("wechat"))
                    put("created_at", item.getLong("created_at"))
                }
                val newId = db.insertOrThrow("customers", null, values)
                idMap[item.getLong("id")] = newId
                if (version < 4 && item.getString("name").isNotBlank())
                    addContact(newId, item.getString("name"), "", item.getString("phone"), "", "")
            }
            for (i in 0 until contacts.length()) {
                val item = contacts.getJSONObject(i)
                db.insertOrThrow("contacts", null, ContentValues().apply {
                    put("customer_id", idMap[item.getLong("customer_id")]
                        ?: error("备份中缺少联系人关联公司"))
                    put("name", item.getString("name")); put("title", item.getString("title"))
                    put("phone", item.getString("phone")); put("email", item.getString("email"))
                    put("wechat", item.getString("wechat")); put("created_at", item.getLong("created_at"))
                })
            }
            for (i in 0 until meetings.length()) {
                val item = meetings.getJSONObject(i)
                val oldCustomer = if (item.isNull("customer_id")) null else item.getLong("customer_id")
                val audioName = if (item.isNull("audio")) null else item.getString("audio")
                val values = ContentValues().apply {
                    if (oldCustomer == null) putNull("customer_id")
                    else put("customer_id", idMap[oldCustomer] ?: error("备份中缺少关联客户"))
                    put("title", item.getString("title"))
                    if (audioName == null) putNull("audio_path")
                    else put("audio_path", audioPaths[audioName] ?: error("备份中缺少录音：$audioName"))
                    put("transcript", item.getString("transcript"))
                    put("summary", item.getString("summary"))
                    put("created_at", item.getLong("created_at"))
                }
                db.insertOrThrow("meetings", null, values)
            }
            for (i in 0 until issues.length()) {
                val item = issues.getJSONObject(i)
                val audioName = if (item.isNull("source_audio")) null else item.getString("source_audio")
                val values = ContentValues().apply {
                    put("customer_id", idMap[item.getLong("customer_id")]
                        ?: error("备份中缺少痛点关联客户"))
                    put("quote", item.getString("quote"))
                    put("description", item.getString("description"))
                    put("missing_info", item.getString("missing_info"))
                    put("evidence_type", item.optString("evidence_type", "客户原句"))
                    if (audioName == null) putNull("source_audio")
                    else put("source_audio", audioPaths[audioName]
                        ?: error("备份中缺少痛点关联录音：$audioName"))
                    put("status", item.getString("status"))
                    put("created_at", item.getLong("created_at"))
                }
                issueMap[item.getLong("id")] = db.insertOrThrow("issues", null, values)
            }
            for (i in 0 until tasks.length()) {
                val item = tasks.getJSONObject(i)
                val values = ContentValues().apply {
                    put("issue_id", issueMap[item.getLong("issue_id")]
                        ?: error("备份中缺少待办关联痛点"))
                    put("action", item.getString("action"))
                    put("owner", item.getString("owner"))
                    put("due_date", item.getString("due_date"))
                    put("status", item.getString("status"))
                    put("result", item.getString("result"))
                    put("created_at", item.getLong("created_at"))
                }
                db.insertOrThrow("followup_tasks", null, values)
            }
            for (i in 0 until opportunities.length()) {
                val item = opportunities.getJSONObject(i)
                val values = ContentValues().apply {
                    put("customer_id", idMap[item.getLong("customer_id")]
                        ?: error("备份中缺少机会关联客户"))
                    put("goal", item.getString("goal"))
                    put("current_state", item.getString("current_state"))
                    put("missing_data", item.getString("missing_data"))
                    put("pilot", item.getString("pilot"))
                    put("status", item.getString("status"))
                    put("created_at", item.getLong("created_at"))
                }
                db.insertOrThrow("opportunities", null, values)
            }
            for (i in 0 until citations.length()) {
                val item = citations.getJSONObject(i)
                db.insertOrThrow("issue_citations", null, ContentValues().apply {
                    put("issue_id", issueMap[item.getLong("issue_id")]
                        ?: error("备份中缺少引用关联痛点"))
                    put("manual_name", item.getString("manual_name"))
                    put("version", item.getString("version"))
                    put("page_number", item.getInt("page_number"))
                    put("excerpt", item.getString("excerpt"))
                    put("created_at", item.getLong("created_at"))
                })
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        return customers.length() to meetings.length()
    }
}
