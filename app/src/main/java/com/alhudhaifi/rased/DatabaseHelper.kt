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
    val timestamp: Long = System.currentTimeMillis(),
    val inviteCode: String = "",
    val linkType: String = "group",
    val status: String = "PENDING",
    val sourceGroup: String = "",
    val interestScore: Int = 0,
    val lastValidated: Long = 0,
    val isOpened: Boolean = false,
    val note: String = ""
)

data class RunHistoryRecord(
    val id: Long = 0,
    val startedAt: Long,
    val endedAt: Long,
    val groupsScanned: Int,
    val linksFound: Int,
    val summary: String
)

data class SourceStat(
    val sourceGroup: String,
    val totalLinks: Int,
    val validLinks: Int,
    val highInterestLinks: Int
)

data class GroupCheckpoint(
    val groupName: String,
    val lastChecked: Long = 0,
    val lastFingerprint: String = "",
    val isCompleted: Boolean = false,
    val closedSince: Long = 0,
    val isPrivateChat: Boolean = false,
    val lastListTime: String = ""
)

data class AppAlert(
    val id: Long = 0,
    val title: String,
    val details: String,
    val isResolved: Boolean = false,
    val timestamp: Long = System.currentTimeMillis()
)

class DatabaseHelper private constructor(context: Context) :
    SQLiteOpenHelper(context.applicationContext, "rased_alhudhaifi_v2.db", null, 4) {

    companion object {
        val EXTENDED_DEFAULT_BLACKLIST = listOf(
            // العقارات والمقاولات وما يميل إليها
            "عقار", "عقارات", "العقار", "العقارات", "عقاري", "عقارية", "عقاريه",
            "شقق", "شقة", "شقه", "أراضي", "اراضي", "أرض", "ارض", "فلل", "فيلا", "دبلكس", "دوبلكس",
            "إيجار", "ايجار", "للإيجار", "للايجار", "تمليك", "مخططات", "عمارة", "عماره", "عمائر",
            "استراحة", "استراحه", "استراحات", "شاليه", "شاليهات", "سكن", "سكنية", "تجارية",
            "سمسار", "سماسرة", "وسيط عقاري", "مكتب عقار", "مكاتب عقارية", "تمويل عقاري", "رهن عقاري",
            "مقاولات", "مقاول", "بناء", "تشطيب", "ترميم", "تطوير عقاري", "استثمار عقاري",
            // الجنسيات والجاليات والمغتربين وما يميل إليها
            "جالية", "جاليه", "الجالية", "الجاليه", "جاليات", "جنسيات", "جنسية", "جنسيه",
            "مغتربين", "المغتربين", "مغترب", "مقيمين", "المقيمين", "وافدين", "الوافدين",
            "مصر", "مصري", "مصرية", "مصريه", "مصريين", "المصريين", "صعيد", "القاهرة",
            "السودان", "سودان", "سوداني", "سودانية", "سودانيه", "سودانيين", "السودانيين",
            "اليمن", "يمن", "يمني", "يمنية", "يمنيه", "يمنيين", "اليمنيين", "صنعاء", "عدن", "تعز",
            "سوريا", "سوري", "سورية", "سوريه", "سوريين", "السوريين", "شام", "دمشق", "حلب",
            "الأردن", "الاردن", "أردني", "اردني", "أردنية", "اردنية", "اردنيه", "أردنيين", "اردنيين",
            "فلسطين", "فلسطيني", "فلسطينية", "فلسطينيه", "فلسطينيين", "غزة",
            "المغرب", "مغربي", "مغربية", "مغربيه", "مغاربة", "تونس", "تونسي", "تونسية",
            "الجزائر", "جزائري", "جزائرية", "العراق", "عراقي", "عراقية", "عراقيين",
            "لبنان", "لبناني", "لبنانية", "ليبيا", "ليبي", "موريتانيا", "موريتاني",
            "باكستان", "باكستاني", "الهند", "هندي", "بنغلاديش", "بنغالي", "فلبين", "فلبيني",
            "إثيوبيا", "اثيوبيا", "إثيوبي", "اثيوبي", "صومال", "صومالي", "إريتريا", "اريتريا", "تشاد", "نيجيريا",
            "تركيا", "تركي", "أفغانستان", "افغانستان", "أفغاني",
            "نقل كفالة", "نقل كفاله", "استقدام", "تأشيرات", "تاشيرات", "فيزا", "خادمات", "شغالات", "عاملات منزلية"
        )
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
                timestamp INTEGER NOT NULL,
                invite_code TEXT DEFAULT '',
                link_type TEXT DEFAULT 'group',
                status TEXT DEFAULT 'PENDING',
                source_group TEXT DEFAULT '',
                interest_score INTEGER DEFAULT 0,
                last_validated INTEGER DEFAULT 0,
                is_opened INTEGER DEFAULT 0,
                note TEXT DEFAULT ''
            )
        """)
        db.execSQL("CREATE TABLE categories (name TEXT PRIMARY KEY, keywords TEXT NOT NULL)")
        db.execSQL("CREATE TABLE blacklist (word TEXT PRIMARY KEY)")
        db.execSQL("CREATE TABLE whitelist (word TEXT PRIMARY KEY)")
        db.execSQL("CREATE TABLE ignored_groups (group_name TEXT PRIMARY KEY)")
        db.execSQL("CREATE TABLE interest_weights (word TEXT PRIMARY KEY, weight INTEGER NOT NULL)")
        db.execSQL("""
            CREATE TABLE checkpoints (
                group_name TEXT PRIMARY KEY,
                last_checked INTEGER DEFAULT 0,
                last_fingerprint TEXT DEFAULT '',
                is_completed INTEGER DEFAULT 0,
                closed_since INTEGER DEFAULT 0,
                is_private_chat INTEGER DEFAULT 0,
                last_list_time TEXT DEFAULT ''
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
        db.execSQL("""
            CREATE TABLE run_history (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                started_at INTEGER NOT NULL,
                ended_at INTEGER NOT NULL,
                groups_scanned INTEGER DEFAULT 0,
                links_found INTEGER DEFAULT 0,
                summary TEXT DEFAULT ''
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

        val defaultBlacklist = EXTENDED_DEFAULT_BLACKLIST
        for (w in defaultBlacklist) {
            db.insertWithOnConflict("blacklist", null, ContentValues().apply {
                put("word", w)
            }, SQLiteDatabase.CONFLICT_IGNORE)
        }
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            try { db.execSQL("ALTER TABLE checkpoints ADD COLUMN last_list_time TEXT DEFAULT ''") } catch (_: Exception) {}
        }
        if (oldVersion < 3) {
            val alters = listOf(
                "ALTER TABLE links ADD COLUMN invite_code TEXT DEFAULT ''",
                "ALTER TABLE links ADD COLUMN link_type TEXT DEFAULT 'group'",
                "ALTER TABLE links ADD COLUMN status TEXT DEFAULT 'PENDING'",
                "ALTER TABLE links ADD COLUMN source_group TEXT DEFAULT ''",
                "ALTER TABLE links ADD COLUMN interest_score INTEGER DEFAULT 0",
                "ALTER TABLE links ADD COLUMN last_validated INTEGER DEFAULT 0"
            )
            for (sql in alters) {
                try { db.execSQL(sql) } catch (_: Exception) {}
            }
            try { db.execSQL("CREATE TABLE IF NOT EXISTS whitelist (word TEXT PRIMARY KEY)") } catch (_: Exception) {}
            try { db.execSQL("CREATE TABLE IF NOT EXISTS ignored_groups (group_name TEXT PRIMARY KEY)") } catch (_: Exception) {}
            try { db.execSQL("CREATE TABLE IF NOT EXISTS interest_weights (word TEXT PRIMARY KEY, weight INTEGER NOT NULL)") } catch (_: Exception) {}
        }
        if (oldVersion < 4) {
            try { db.execSQL("ALTER TABLE links ADD COLUMN is_opened INTEGER DEFAULT 0") } catch (_: Exception) {}
            try { db.execSQL("ALTER TABLE links ADD COLUMN note TEXT DEFAULT ''") } catch (_: Exception) {}
            try {
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS run_history (
                        id INTEGER PRIMARY KEY AUTOINCREMENT,
                        started_at INTEGER NOT NULL,
                        ended_at INTEGER NOT NULL,
                        groups_scanned INTEGER DEFAULT 0,
                        links_found INTEGER DEFAULT 0,
                        summary TEXT DEFAULT ''
                    )
                """)
            } catch (_: Exception) {}
        }
    }

    @Synchronized
    fun hasInviteCode(inviteCode: String): Boolean {
        if (inviteCode.isBlank()) return false
        readableDatabase.query(
            "links", arrayOf("id"), "invite_code = ?", arrayOf(inviteCode), null, null, null
        ).use { return it.moveToFirst() }
    }

    @Synchronized
    fun hasInviteCodePrefix(prefix: String): Boolean {
        if (prefix.length < 10) return false
        readableDatabase.query(
            "links", arrayOf("id"), "invite_code LIKE ? OR url LIKE ?",
            arrayOf("%$prefix%", "%$prefix%"), null, null, null
        ).use { return it.moveToFirst() }
    }

    @Synchronized
    fun hasGroupName(name: String): Boolean {
        val clean = name.trim()
        if (clean.length < 4) return false
        readableDatabase.query(
            "links", arrayOf("id"), "name = ?", arrayOf(clean), null, null, null
        ).use { return it.moveToFirst() }
    }

    @Synchronized
    fun insertLink(link: GroupLink): Boolean {
        // منع التكرار الصارم على مستوى كود الدعوة الفريد والرابط الكامل
        if (link.inviteCode.isNotBlank() && hasInviteCode(link.inviteCode)) return false
        if (link.url.isNotBlank()) {
            readableDatabase.query(
                "links", arrayOf("id"), "url = ?", arrayOf(link.url), null, null, null
            ).use {
                if (it.moveToFirst()) return false
            }
        }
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
            put("invite_code", link.inviteCode)
            put("link_type", link.linkType)
            put("status", link.status)
            put("source_group", link.sourceGroup)
            put("interest_score", link.interestScore)
            put("last_validated", link.lastValidated)
            put("is_opened", if (link.isOpened) 1 else 0)
            put("note", link.note)
        }
        val res = writableDatabase.insertWithOnConflict("links", null, cv, SQLiteDatabase.CONFLICT_IGNORE)
        if (res != -1L) onDataChanged?.invoke()
        return res != -1L
    }

    @Synchronized
    fun updateLinkValidation(
        url: String,
        newName: String,
        newCategory: String,
        linkType: String,
        status: String,
        needsRetry: Boolean,
        interestScore: Int,
        validatedAt: Long
    ) {
        val cv = ContentValues().apply {
            put("name", newName)
            put("category", newCategory)
            put("link_type", linkType)
            put("status", status)
            put("needs_name_retry", if (needsRetry) 1 else 0)
            put("interest_score", interestScore)
            put("last_validated", validatedAt)
        }
        writableDatabase.update("links", cv, "url = ?", arrayOf(url))
        onDataChanged?.invoke()
    }

    @Synchronized
    fun getPendingNameLinks(): List<GroupLink> {
        val list = mutableListOf<GroupLink>()
        readableDatabase.query(
            "links", null, "needs_name_retry = 1 OR status = 'PENDING'", null, null, null,
            "interest_score DESC, timestamp DESC"
        ).use { c ->
            while (c.moveToNext()) list.add(cursorToLink(c))
        }
        return list
    }

    @Synchronized
    fun getLinksNeedingValidation(olderThanMillis: Long): List<GroupLink> {
        val list = mutableListOf<GroupLink>()
        readableDatabase.query(
            "links", null,
            "status = 'PENDING' OR needs_name_retry = 1 OR last_validated < ?",
            arrayOf(olderThanMillis.toString()),
            null, null,
            "interest_score DESC, timestamp DESC"
        ).use { c ->
            while (c.moveToNext()) list.add(cursorToLink(c))
        }
        return list
    }

    @Synchronized
    fun deleteExpiredLinks(): Int {
        val count = writableDatabase.delete("links", "status = 'EXPIRED' AND is_protected = 0", null)
        if (count > 0) onDataChanged?.invoke()
        return count
    }

    @Synchronized
    fun deleteDuplicatesByName(normalizer: (String) -> String): Int {
        val all = getLinks()
        val seen = HashMap<String, GroupLink>()
        val toDelete = mutableListOf<Long>()
        for (item in all) {
            val norm = normalizer(item.name)
            if (norm.length < 3 || norm.contains("جاري جلب") || norm.contains("بانتظار الانترنت") || norm.contains("قروب بدون اسم")) {
                continue
            }
            val existing = seen[norm]
            if (existing == null) {
                seen[norm] = item
            } else {
                // نُبقي على المحمي أو الشغّال الأحدث ونحذف المكرر غير المحمي
                val keepNew = (!existing.isProtected && item.isProtected) ||
                    (existing.status != "VALID" && item.status == "VALID" && !existing.isProtected)
                if (keepNew) {
                    if (!existing.isProtected) toDelete.add(existing.id)
                    seen[norm] = item
                } else {
                    if (!item.isProtected) toDelete.add(item.id)
                }
            }
        }
        var deleted = 0
        for (id in toDelete) {
            deleted += writableDatabase.delete("links", "id = ? AND is_protected = 0", arrayOf(id.toString()))
        }
        if (deleted > 0) onDataChanged?.invoke()
        return deleted
    }

    @Synchronized
    fun fixEncodedNamesAndRecategorize(
        decoder: (String) -> String,
        categorizer: (String, String) -> String
    ): Int {
        val all = getLinks()
        var fixed = 0
        for (item in all) {
            if (!item.name.contains("&#") && !item.name.contains("&amp;") && !item.name.contains("&quot;")) continue
            val decoded = decoder(item.name)
            if (decoded.isNotBlank() && decoded != item.name) {
                val newCat = categorizer(decoded, item.linkType)
                val cv = ContentValues().apply {
                    put("name", decoded)
                    put("category", newCat)
                }
                writableDatabase.update("links", cv, "id = ?", arrayOf(item.id.toString()))
                fixed++
            }
        }
        if (fixed > 0) onDataChanged?.invoke()
        return fixed
    }

    @Synchronized
    fun recategorizeAllLinks(categorizer: (String, String) -> String): Int {
        val all = getLinks()
        var updated = 0
        for (item in all) {
            if (item.name.contains("جاري جلب") || item.name.contains("بانتظار الإنترنت")) continue
            val newCat = categorizer(item.name, item.linkType)
            if (newCat != item.category) {
                writableDatabase.update("links", ContentValues().apply { put("category", newCat) }, "id = ?", arrayOf(item.id.toString()))
                updated++
            }
        }
        if (updated > 0) onDataChanged?.invoke()
        return updated
    }

    @Synchronized
    fun recalculateAllInterestScores(scorer: (String) -> Int) {
        val all = getLinks()
        for (item in all) {
            val score = scorer(item.name)
            if (score != item.interestScore) {
                writableDatabase.update("links", ContentValues().apply { put("interest_score", score) }, "id = ?", arrayOf(item.id.toString()))
            }
        }
        onDataChanged?.invoke()
    }

    @Synchronized
    fun markOpened(id: Long) {
        writableDatabase.update("links", ContentValues().apply { put("is_opened", 1) }, "id = ?", arrayOf(id.toString()))
        onDataChanged?.invoke()
    }

    @Synchronized
    fun updateNote(id: Long, note: String) {
        writableDatabase.update("links", ContentValues().apply { put("note", note.trim()) }, "id = ?", arrayOf(id.toString()))
        onDataChanged?.invoke()
    }

    @Synchronized
    fun getTopSources(limit: Int = 20): List<SourceStat> {
        val list = mutableListOf<SourceStat>()
        val sql = """
            SELECT source_group,
                   COUNT(*) AS total_cnt,
                   SUM(CASE WHEN status = 'VALID' THEN 1 ELSE 0 END) AS valid_cnt,
                   SUM(CASE WHEN interest_score >= 2 THEN 1 ELSE 0 END) AS hot_cnt
            FROM links
            WHERE source_group IS NOT NULL AND TRIM(source_group) != ''
            GROUP BY source_group
            ORDER BY hot_cnt DESC, valid_cnt DESC, total_cnt DESC
            LIMIT ?
        """.trimIndent()
        readableDatabase.rawQuery(sql, arrayOf(limit.toString())).use { c ->
            while (c.moveToNext()) {
                list.add(SourceStat(c.getString(0), c.getInt(1), c.getInt(2), c.getInt(3)))
            }
        }
        return list
    }

    @Synchronized
    fun saveRunHistory(startedAt: Long, endedAt: Long, groupsScanned: Int, linksFound: Int, summary: String) {
        writableDatabase.insert("run_history", null, ContentValues().apply {
            put("started_at", startedAt)
            put("ended_at", endedAt)
            put("groups_scanned", groupsScanned)
            put("links_found", linksFound)
            put("summary", summary)
        })
        onDataChanged?.invoke()
    }

    @Synchronized
    fun getRunHistory(limit: Int = 25): List<RunHistoryRecord> {
        val list = mutableListOf<RunHistoryRecord>()
        readableDatabase.query("run_history", null, null, null, null, null, "started_at DESC", limit.toString()).use { c ->
            while (c.moveToNext()) {
                list.add(
                    RunHistoryRecord(
                        id = c.getLong(0),
                        startedAt = c.getLong(1),
                        endedAt = c.getLong(2),
                        groupsScanned = c.getInt(3),
                        linksFound = c.getInt(4),
                        summary = c.getString(5) ?: ""
                    )
                )
            }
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
        if (!ignoreProtection) {
            readableDatabase.query("links", arrayOf("is_protected"), "id = ?", arrayOf(id.toString()), null, null, null).use {
                if (it.moveToFirst() && it.getInt(0) == 1) return false
            }
        }
        writableDatabase.delete("links", "id = ?", arrayOf(id.toString()))
        onDataChanged?.invoke()
        return true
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
        category: String = "الكل",
        query: String = "",
        onlySaved: Boolean = false,
        onlyProtected: Boolean = false,
        dateFilter: String = "الكل",
        lastRunId: Long = 0,
        statusFilter: String = "الكل",
        onlyRecommended: Boolean = false,
        hideOpened: Boolean = false
    ): List<GroupLink> {
        val list = mutableListOf<GroupLink>()
        val where = mutableListOf<String>()
        val args = mutableListOf<String>()

        if (category != "الكل") {
            where.add("category = ?")
            args.add(category)
        }
        if (query.isNotBlank()) {
            where.add("(name LIKE ? OR url LIKE ? OR source_group LIKE ? OR note LIKE ?)")
            args.add("%$query%")
            args.add("%$query%")
            args.add("%$query%")
            args.add("%$query%")
        }
        if (onlySaved) where.add("is_saved = 1")
        if (onlyProtected) where.add("is_protected = 1")
        if (statusFilter != "الكل") {
            where.add("status = ?")
            args.add(statusFilter)
        }
        if (onlyRecommended) {
            where.add("interest_score >= 2")
        }
        if (hideOpened) {
            where.add("is_opened = 0")
        }

        val todayStart = startOfDayMillis(0)
        val yesterdayStart = startOfDayMillis(1)
        val weekStart = startOfDayMillis(7)
        when (dateFilter) {
            "آخر جولة" -> if (lastRunId > 0) { where.add("run_id = ?"); args.add(lastRunId.toString()) }
            "اليوم" -> { where.add("timestamp >= ?"); args.add(todayStart.toString()) }
            "أمس" -> { where.add("timestamp >= ? AND timestamp < ?"); args.add(yesterdayStart.toString()); args.add(todayStart.toString()) }
            "آخر 7 أيام" -> { where.add("timestamp >= ?"); args.add(weekStart.toString()) }
        }

        val orderBy = if (onlyRecommended) "interest_score DESC, timestamp DESC" else "timestamp DESC"
        val sel = if (where.isEmpty()) null else where.joinToString(" AND ")
        readableDatabase.query("links", null, sel, args.toTypedArray(), null, null, orderBy).use { c ->
            while (c.moveToNext()) list.add(cursorToLink(c))
        }
        return list
    }

    private fun cursorToLink(c: Cursor) = GroupLink(
        id = c.getLong(0),
        url = c.getString(1),
        name = c.getString(2),
        category = c.getString(3),
        isCopied = c.getInt(4) == 1,
        isSaved = c.getInt(5) == 1,
        isProtected = c.getInt(6) == 1,
        needsNameRetry = c.getInt(7) == 1,
        runId = c.getLong(8),
        timestamp = c.getLong(9),
        inviteCode = if (c.columnCount > 10 && !c.isNull(10)) c.getString(10) else "",
        linkType = if (c.columnCount > 11 && !c.isNull(11)) c.getString(11) else "group",
        status = if (c.columnCount > 12 && !c.isNull(12)) c.getString(12) else "PENDING",
        sourceGroup = if (c.columnCount > 13 && !c.isNull(13)) c.getString(13) else "",
        interestScore = if (c.columnCount > 14 && !c.isNull(14)) c.getInt(14) else 0,
        lastValidated = if (c.columnCount > 15 && !c.isNull(15)) c.getLong(15) else 0L,
        isOpened = if (c.columnCount > 16 && !c.isNull(16)) c.getInt(16) == 1 else false,
        note = if (c.columnCount > 17 && !c.isNull(17)) c.getString(17) else ""
    )

    @Synchronized
    fun getCategoriesMap(): LinkedHashMap<String, List<String>> {
        val map = LinkedHashMap<String, List<String>>()
        readableDatabase.query("categories", null, null, null, null, null, null).use { c ->
            while (c.moveToNext()) {
                val kw = c.getString(1).split(",").map { it.trim() }.filter { it.isNotEmpty() }
                map[c.getString(0)] = kw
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
        readableDatabase.query("blacklist", null, null, null, null, null, "word ASC").use { c ->
            while (c.moveToNext()) list.add(c.getString(0))
        }
        return list
    }

    @Synchronized
    fun addBlacklistWord(word: String) {
        if (word.isBlank()) return
        writableDatabase.insertWithOnConflict("blacklist", null, ContentValues().apply { put("word", word.trim()) }, SQLiteDatabase.CONFLICT_IGNORE)
    }

    @Synchronized
    fun removeBlacklistWord(word: String) {
        writableDatabase.delete("blacklist", "word = ?", arrayOf(word))
    }

    /**
     * يضيف كلمات القائمة السوداء الموسّعة (العقارات + الجنسيات والجاليات) مرة واحدة عند التحديث
     * دون حذف أي كلمات أضافها المستخدم يدوياً.
     */
    @Synchronized
    fun syncExtendedDefaultBlacklist() {
        val db = writableDatabase
        for (w in EXTENDED_DEFAULT_BLACKLIST) {
            db.insertWithOnConflict("blacklist", null, ContentValues().apply {
                put("word", w)
            }, SQLiteDatabase.CONFLICT_IGNORE)
        }
    }

    /**
     * يحذف تلقائياً أي روابط غير محمية محفوظة مسبقاً يطابق اسمها القائمة السوداء.
     */
    @Synchronized
    fun purgeBlacklistedLinks(matcher: (String, List<String>) -> Boolean): Int {
        val bl = getBlacklist()
        if (bl.isEmpty()) return 0
        val all = getLinks()
        var deleted = 0
        for (item in all) {
            if (item.isProtected) continue
            if (item.name.isNotBlank() && matcher(item.name, bl)) {
                writableDatabase.delete("links", "id = ?", arrayOf(item.id.toString()))
                deleted++
            }
        }
        if (deleted > 0) onDataChanged?.invoke()
        return deleted
    }

    // --- القائمة البيضاء ---
    @Synchronized
    fun getWhitelist(): List<String> {
        val list = mutableListOf<String>()
        readableDatabase.query("whitelist", null, null, null, null, null, "word ASC").use { c ->
            while (c.moveToNext()) list.add(c.getString(0))
        }
        return list
    }

    @Synchronized
    fun addWhitelistWord(word: String) {
        if (word.isBlank()) return
        writableDatabase.insertWithOnConflict("whitelist", null, ContentValues().apply { put("word", word.trim()) }, SQLiteDatabase.CONFLICT_IGNORE)
    }

    @Synchronized
    fun removeWhitelistWord(word: String) {
        writableDatabase.delete("whitelist", "word = ?", arrayOf(word))
    }

    // --- القروبات المستثناة (Ignore List) ---
    @Synchronized
    fun getIgnoredGroups(): List<String> {
        val list = mutableListOf<String>()
        readableDatabase.query("ignored_groups", null, null, null, null, null, "group_name ASC").use { c ->
            while (c.moveToNext()) list.add(c.getString(0))
        }
        return list
    }

    @Synchronized
    fun addIgnoredGroup(groupName: String) {
        if (groupName.isBlank()) return
        writableDatabase.insertWithOnConflict("ignored_groups", null, ContentValues().apply { put("group_name", groupName.trim()) }, SQLiteDatabase.CONFLICT_IGNORE)
    }

    @Synchronized
    fun removeIgnoredGroup(groupName: String) {
        writableDatabase.delete("ignored_groups", "group_name = ?", arrayOf(groupName.trim()))
    }

    @Synchronized
    fun isGroupIgnored(groupName: String): Boolean {
        val target = SmartEngine.normalizeArabic(groupName)
        if (target.isEmpty()) return false
        return getIgnoredGroups().any {
            val ign = SmartEngine.normalizeArabic(it)
            ign.isNotEmpty() && (target == ign || target.contains(ign))
        }
    }

    // --- أوزان الاهتمامات (من المفضلة ⭐) ---
    @Synchronized
    fun adjustInterestWeights(words: List<String>, delta: Int) {
        for (w in words) {
            if (w.length < 3) continue
            var cur = 0
            readableDatabase.query("interest_weights", arrayOf("weight"), "word = ?", arrayOf(w), null, null, null).use {
                if (it.moveToFirst()) cur = it.getInt(0)
            }
            val next = cur + delta
            if (next <= 0) {
                writableDatabase.delete("interest_weights", "word = ?", arrayOf(w))
            } else {
                writableDatabase.insertWithOnConflict("interest_weights", null, ContentValues().apply {
                    put("word", w)
                    put("weight", next)
                }, SQLiteDatabase.CONFLICT_REPLACE)
            }
        }
    }

    @Synchronized
    fun getInterestWeights(): Map<String, Int> {
        val map = HashMap<String, Int>()
        readableDatabase.query("interest_weights", null, null, null, null, null, null).use { c ->
            while (c.moveToNext()) map[c.getString(0)] = c.getInt(1)
        }
        return map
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
                    isPrivateChat = it.getInt(5) == 1,
                    lastListTime = if (it.columnCount > 6 && !it.isNull(6)) it.getString(6) else ""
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
            put("last_list_time", cp.lastListTime)
        }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    @Synchronized
    fun addAlert(title: String, details: String) {
        val now = System.currentTimeMillis()
        var existingId: Long = -1
        readableDatabase.query(
            "alerts", arrayOf("id"), "is_resolved = 0 AND title = ?", arrayOf(title), null, null, null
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
                put("inviteCode", l.inviteCode)
                put("linkType", l.linkType)
                put("status", l.status)
                put("sourceGroup", l.sourceGroup)
                put("interestScore", l.interestScore)
                put("isOpened", l.isOpened)
                put("note", l.note)
            })
        }
        return JSONObject().apply {
            put("app", "راصد القروبات - الحذيفي")
            put("version", "3.0")
            put("links", arr)
        }.toString(2)
    }

    @Synchronized
    fun importBackupJson(json: String): Int {
        val cleaned = json.trim().removePrefix("\uFEFF").trim()
        val arr = if (cleaned.startsWith("[")) {
            JSONArray(cleaned)
        } else {
            JSONObject(cleaned).getJSONArray("links")
        }
        var count = 0
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val url = o.optString("url", "").trim()
            if (url.isEmpty()) continue
            val code = o.optString("inviteCode", "").ifBlank { SmartEngine.extractInviteCode(url) }
            val inserted = insertLink(
                GroupLink(
                    url = url,
                    name = o.optString("name", "قروب واتساب"),
                    category = o.optString("category", "أخرى"),
                    isCopied = o.optBoolean("isCopied", false),
                    isSaved = o.optBoolean("isSaved", false),
                    isProtected = o.optBoolean("isProtected", false),
                    timestamp = o.optLong("timestamp", System.currentTimeMillis()),
                    inviteCode = code,
                    linkType = o.optString("linkType", if (url.contains("/channel/")) "channel" else "group"),
                    status = o.optString("status", "PENDING"),
                    sourceGroup = o.optString("sourceGroup", ""),
                    interestScore = o.optInt("interestScore", 0),
                    isOpened = o.optBoolean("isOpened", false),
                    note = o.optString("note", "")
                )
            )
            if (inserted) count++
        }
        return count
    }
}
