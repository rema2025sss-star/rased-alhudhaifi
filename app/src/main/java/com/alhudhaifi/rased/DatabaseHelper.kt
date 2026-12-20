package com.alhudhaifi.rased

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar

data class GroupLink(
    val id: Long = 0,
    val url: String,
    val name: String,
    val category: String,
    val isCopied: Boolean = false,
    val isSaved: Boolean = false,
    val isProtected: Boolean = false,
    val needsNameRetry: Boolean = false,
    val runId: Long = 0,
    val timestamp: Long = System.currentTimeMillis()
)

data class GroupCheckpoint(
    val groupName: String,
    val lastChecked: Long = 0,
    val lastFingerprint: String = "",
    val isCompleted: Boolean = false,
    val closedSince: Long = 0,
    val isPrivateChat: Boolean = false
)

data class AppAlert(
    val id: Long = 0,
    val title: String,
    val details: String,
    val isResolved: Boolean = false,
    val timestamp: Long = System.currentTimeMillis()
)

class DatabaseHelper private constructor(context: Context) :
    SQLiteOpenHelper(context.applicationContext, "rased_alhudhaifi_v2.db", null, 1) {

    companion object {
        @Volatile
        private var instance: DatabaseHelper? = null

        var onDataChanged: (() -> Unit)? = null

        fun getInstance(context: Context): DatabaseHelper {
            return instance ?: synchronized(this) {
                instance ?: DatabaseHelper(context.applicationContext).also { instance = it }
            }
        }
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("""
            CREATE TABLE links (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                url TEXT UNIQUE NOT NULL,
                name TEXT NOT NULL,
                category TEXT NOT NULL,
                is_copied INTEGER DEFAULT 0,
                is_saved INTEGER DEFAULT 0,
                is_protected INTEGER DEFAULT 0,
                needs_name_retry INTEGER DEFAULT 0,
                run_id INTEGER DEFAULT 0,
                timestamp INTEGER NOT NULL
            )
        """)
        db.execSQL("CREATE TABLE categories (name TEXT PRIMARY KEY, keywords TEXT NOT NULL)")
        db.execSQL("CREATE TABLE blacklist (word TEXT PRIMARY KEY)")
        db.execSQL("""
            CREATE TABLE checkpoints (
                group_name TEXT PRIMARY KEY,
                last_checked INTEGER DEFAULT 0,
                last_fingerprint TEXT DEFAULT '',
                is_completed INTEGER DEFAULT 0,
                closed_since INTEGER DEFAULT 0,
                is_private_chat INTEGER DEFAULT 0
            )
        """)
        db.execSQL("""
            CREATE TABLE alerts (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                title TEXT NOT NULL,
                details TEXT NOT NULL,
                is_resolved INTEGER DEFAULT 0,
                timestamp INTEGER NOT NULL
            )
        """)
        insertDefaults(db)
    }

    private fun insertDefaults(db: SQLiteDatabase) {
        val defaults = linkedMapOf(
            "حراج" to "حراج,بيع,شراء,مستعمل,سيارات,جوالات,أثاث,اثاث,معرض",
            "سوالف" to "سوالف,دردشة,وناسة,وناسه,فلة,فله,شات,ضحك,تعارف",
            "استفسارات" to "استفسار,استفسارات,سؤال,مساعدة,مساعده,استشارة,فزعة,فزعه",
            "إعلانات" to "إعلان,اعلان,إعلانات,اعلانات,تسويق,متجر,عروض,تخفيضات,تجارة,تجاره",
            "تجمعات" to "تجمع,تجمعات,ملتقى,ديوانية,ديوانيه,شباب,بنات,أهل,اهل",
            "توصيل ومشاوير" to "توصيل,مشاوير,مشوار,كداد,كدادين,نقل,شحن,مندوب,أوبر,اوبر",
            "نشر روابط" to "نشر,روابط,تبادل,دعم,قروبات,جروبات",
            "مجتمعات سعودية" to "مجتمع,مجتمعات,community",
            "قنوات سعودية" to "قناة,قنوات,channel",
            "أخرى" to ""
        )
        for ((name, kw) in defaults) {
            db.insertWithOnConflict("categories", null, ContentValues().apply {
                put("name", name)
                put("keywords", kw)
            }, SQLiteDatabase.CONFLICT_IGNORE)
        }

        val defaultBlacklist = listOf(
            "عقار", "عقارات", "شقق", "شقة", "شقه", "أراضي", "اراضي", "فلل", "فيلا", "إيجار", "ايجار", "تمليك", "مخططات",
            "مصر", "مصري", "مصريين", "المصريين", "السودان", "سوداني", "سودانيين", "اليمن", "يمني", "يمنيين",
            "سوريا", "سوري", "سوريين", "الأردن", "الاردن", "اردني", "فلسطين", "فلسطيني",
            "المغرب", "مغربي", "تونس", "الجزائر", "العراق", "عراقي", "لبنان", "باكستان", "الهند", "بنغلاديش"
        )
        for (w in defaultBlacklist) {
            db.insertWithOnConflict("blacklist", null, ContentValues().apply {
                put("word", w)
            }, SQLiteDatabase.CONFLICT_IGNORE)
        }
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {}

    @Synchronized
    fun insertLink(link: GroupLink): Boolean {
        val cv = ContentValues().apply {
            put("url", link.url)
            put("name", link.name)
            put("category", link.category)
            put("is_copied", if (link.isCopied) 1 else 0)
            put("is_saved", if (link.isSaved) 1 else 0)
            put("is_protected", if (link.isProtected) 1 else 0)
            put("needs_name_retry", if (link.needsNameRetry) 1 else 0)
            put("run_id", link.runId)
            put("timestamp", link.timestamp)
        }
        val res = writableDatabase.insertWithOnConflict("links", null, cv, SQLiteDatabase.CONFLICT_IGNORE)
        if (res != -1L) {
            onDataChanged?.invoke()
            return true
        }
        return false
    }

    @Synchronized
    fun updateLinkNameAndCategory(url: String, newName: String, newCategory: String, needsRetry: Boolean = false) {
        val cv = ContentValues().apply {
            put("name", newName)
            put("category", newCategory)
            put("needs_name_retry", if (needsRetry) 1 else 0)
        }
        writableDatabase.update("links", cv, "url = ?", arrayOf(url))
        onDataChanged?.invoke()
    }

    @Synchronized
    fun getPendingNameLinks(): List<GroupLink> {
        val list = mutableListOf<GroupLink>()
        readableDatabase.query("links", null, "needs_name_retry = 1", null, null, null, null).use {
            while (it.moveToNext()) list.add(cursorToLink(it))
        }
        return list
    }

    @Synchronized
    fun markCopied(id: Long) {
        writableDatabase.update("links", ContentValues().apply { put("is_copied", 1) }, "id = ?", arrayOf(id.toString()))
        onDataChanged?.invoke()
    }

    @Synchronized
    fun setSaved(id: Long, saved: Boolean) {
        writableDatabase.update("links", ContentValues().apply { put("is_saved", if (saved) 1 else 0) }, "id = ?", arrayOf(id.toString()))
        onDataChanged?.invoke()
    }

    @Synchronized
    fun toggleSaved(id: Long, current: Boolean) {
        setSaved(id, !current)
    }

    @Synchronized
    fun toggleProtected(id: Long, current: Boolean) {
        writableDatabase.update("links", ContentValues().apply { put("is_protected", if (current) 0 else 1) }, "id = ?", arrayOf(id.toString()))
        onDataChanged?.invoke()
    }

    @Synchronized
    fun updateCategory(id: Long, newCat: String) {
        writableDatabase.update("links", ContentValues().apply { put("category", newCat) }, "id = ?", arrayOf(id.toString()))
        onDataChanged?.invoke()
    }

    @Synchronized
    fun deleteLink(id: Long, ignoreProtection: Boolean = false): Boolean {
        val where = if (ignoreProtection) "id = ?" else "id = ? AND is_protected = 0"
        val deleted = writableDatabase.delete("links", where, arrayOf(id.toString()))
        if (deleted > 0) onDataChanged?.invoke()
        return deleted > 0
    }

    @Synchronized
    fun deleteByUrl(url: String) {
        writableDatabase.delete("links", "url = ? AND is_protected = 0", arrayOf(url))
        onDataChanged?.invoke()
    }

    private fun startOfDayMillis(daysAgo: Int): Long {
        val cal = Calendar.getInstance()
        cal.set(Calendar.HOUR_OF_DAY, 0)
        cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        if (daysAgo != 0) cal.add(Calendar.DAY_OF_YEAR, -daysAgo)
        return cal.timeInMillis
    }

    @Synchronized
    fun getLinks(
        category: String? = null,
        searchQuery: String? = null,
        onlySaved: Boolean = false,
        onlyProtected: Boolean = false,
        dateFilter: String = "الكل",
        lastRunId: Long = 0
    ): List<GroupLink> {
        val where = mutableListOf<String>()
        val args = mutableListOf<String>()

        if (!category.isNullOrEmpty() && category != "الكل") {
            where.add("category = ?")
            args.add(category)
        }
        if (onlySaved) where.add("is_saved = 1")
        if (onlyProtected) where.add("is_protected = 1")
        if (!searchQuery.isNullOrBlank()) {
            where.add("(name LIKE ? OR url LIKE ? OR category LIKE ?)")
            val q = "%${searchQuery.trim()}%"
            args.add(q); args.add(q); args.add(q)
        }

        val todayStart = startOfDayMillis(0)
        val yesterdayStart = startOfDayMillis(1)
        val weekStart = startOfDayMillis(7)

        when (dateFilter) {
            "آخر جولة" -> if (lastRunId > 0) {
                where.add("run_id = ?")
                args.add(lastRunId.toString())
            } else {
                where.add("1 = 0")
            }
            "اليوم" -> {
                where.add("timestamp >= ?")
                args.add(todayStart.toString())
            }
            "أمس" -> {
                where.add("timestamp >= ? AND timestamp < ?")
                args.add(yesterdayStart.toString())
                args.add(todayStart.toString())
            }
            "آخر 7 أيام" -> {
                where.add("timestamp >= ?")
                args.add(weekStart.toString())
            }
        }

        val list = mutableListOf<GroupLink>()
        val whereStr = if (where.isEmpty()) null else where.joinToString(" AND ")
        readableDatabase.query("links", null, whereStr, args.toTypedArray(), null, null, "timestamp DESC").use {
            while (it.moveToNext()) list.add(cursorToLink(it))
        }
        return list
    }

    private fun cursorToLink(c: Cursor) = GroupLink(
        id = c.getLong(c.getColumnIndexOrThrow("id")),
        url = c.getString(c.getColumnIndexOrThrow("url")),
        name = c.getString(c.getColumnIndexOrThrow("name")),
        category = c.getString(c.getColumnIndexOrThrow("category")),
        isCopied = c.getInt(c.getColumnIndexOrThrow("is_copied")) == 1,
        isSaved = c.getInt(c.getColumnIndexOrThrow("is_saved")) == 1,
        isProtected = c.getInt(c.getColumnIndexOrThrow("is_protected")) == 1,
        needsNameRetry = c.getInt(c.getColumnIndexOrThrow("needs_name_retry")) == 1,
        runId = c.getLong(c.getColumnIndexOrThrow("run_id")),
        timestamp = c.getLong(c.getColumnIndexOrThrow("timestamp"))
    )

    @Synchronized
    fun getCategoriesMap(): LinkedHashMap<String, List<String>> {
        val map = LinkedHashMap<String, List<String>>()
        readableDatabase.query("categories", null, null, null, null, null, null).use {
            while (it.moveToNext()) {
                val n = it.getString(0)
                val kw = it.getString(1).split(",").map { s -> s.trim() }.filter { s -> s.isNotEmpty() }
                map[n] = kw
            }
        }
        return map
    }

    @Synchronized
    fun saveCategory(name: String, keywordsCsv: String) {
        writableDatabase.insertWithOnConflict("categories", null, ContentValues().apply {
            put("name", name.trim())
            put("keywords", keywordsCsv.trim())
        }, SQLiteDatabase.CONFLICT_REPLACE)
        onDataChanged?.invoke()
    }

    @Synchronized
    fun getBlacklist(): List<String> {
        val list = mutableListOf<String>()
        readableDatabase.query("blacklist", null, null, null, null, null, "word ASC").use {
            while (it.moveToNext()) list.add(it.getString(0))
        }
        return list
    }

    @Synchronized
    fun addBlacklistWord(word: String) {
        if (word.isBlank()) return
        writableDatabase.insertWithOnConflict("blacklist", null, ContentValues().apply {
            put("word", word.trim())
        }, SQLiteDatabase.CONFLICT_IGNORE)
    }

    @Synchronized
    fun removeBlacklistWord(word: String) {
        writableDatabase.delete("blacklist", "word = ?", arrayOf(word))
    }

    @Synchronized
    fun getCheckpoint(groupName: String): GroupCheckpoint? {
        readableDatabase.query("checkpoints", null, "group_name = ?", arrayOf(groupName), null, null, null).use {
            if (it.moveToFirst()) {
                return GroupCheckpoint(
                    groupName = it.getString(0),
                    lastChecked = it.getLong(1),
                    lastFingerprint = it.getString(2),
                    isCompleted = it.getInt(3) == 1,
                    closedSince = it.getLong(4),
                    isPrivateChat = it.getInt(5) == 1
                )
            }
        }
        return null
    }

    @Synchronized
    fun saveCheckpoint(cp: GroupCheckpoint) {
        writableDatabase.insertWithOnConflict("checkpoints", null, ContentValues().apply {
            put("group_name", cp.groupName)
            put("last_checked", cp.lastChecked)
            put("last_fingerprint", cp.lastFingerprint)
            put("is_completed", if (cp.isCompleted) 1 else 0)
            put("closed_since", cp.closedSince)
            put("is_private_chat", if (cp.isPrivateChat) 1 else 0)
        }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    @Synchronized
    fun addAlert(title: String, details: String) {
        val now = System.currentTimeMillis()
        var existingId: Long = -1
        readableDatabase.query(
            "alerts",
            arrayOf("id"),
            "is_resolved = 0 AND title = ?",
            arrayOf(title),
            null, null, null
        ).use {
            if (it.moveToFirst()) existingId = it.getLong(0)
        }

        if (existingId != -1L) {
            writableDatabase.update("alerts", ContentValues().apply {
                put("details", details)
                put("timestamp", now)
            }, "id = ?", arrayOf(existingId.toString()))
        } else {
            writableDatabase.insert("alerts", null, ContentValues().apply {
                put("title", title)
                put("details", details)
                put("is_resolved", 0)
                put("timestamp", now)
            })
        }
        onDataChanged?.invoke()
    }

    @Synchronized
    fun getActiveAlerts(): List<AppAlert> {
        val list = mutableListOf<AppAlert>()
        readableDatabase.query("alerts", null, "is_resolved = 0", null, null, null, "timestamp DESC").use {
            while (it.moveToNext()) {
                list.add(AppAlert(it.getLong(0), it.getString(1), it.getString(2), false, it.getLong(4)))
            }
        }
        return list
    }

    @Synchronized
    fun clearAlerts() {
        writableDatabase.update("alerts", ContentValues().apply { put("is_resolved", 1) }, "is_resolved = 0", null)
        onDataChanged?.invoke()
    }

    @Synchronized
    fun exportBackupJson(): String {
        val arr = JSONArray()
        for (l in getLinks()) {
            arr.put(JSONObject().apply {
                put("url", l.url)
                put("name", l.name)
                put("category", l.category)
                put("isCopied", l.isCopied)
                put("isSaved", l.isSaved)
                put("isProtected", l.isProtected)
                put("timestamp", l.timestamp)
            })
        }
        return arr.toString(2)
    }

    @Synchronized
    fun importBackupJson(json: String): Int {
        var added = 0
        val arr = JSONArray(json)
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val url = o.optString("url", "").trim()
            if (url.isEmpty()) continue
            val ok = insertLink(
                GroupLink(
                    url = url,
                    name = o.optString("name", "قروب واتساب"),
                    category = o.optString("category", "أخرى"),
                    isCopied = o.optBoolean("isCopied", false),
                    isSaved = o.optBoolean("isSaved", false),
                    isProtected = o.optBoolean("isProtected", false),
                    timestamp = o.optLong("timestamp", System.currentTimeMillis())
                )
            )
            if (ok) added++
        }
        return added
    }
}
