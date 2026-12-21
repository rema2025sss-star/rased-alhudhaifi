package com.alhudhaifi.rased

import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

object SmartEngine {

    // رد نداء لإرسال إشعار فوري عند التقاط رابط عالي التطابق مع اهتمامات المفضلة
    var onHighInterestLinkFound: ((name: String, url: String, category: String) -> Unit)? = null

    // منفّذ هادئ (Rate-Limited) حتى لا يقيّد واتساب الطلبات ويعطي نتائج دقيقة لحالة الرابط
    private val validatorExecutor = Executors.newSingleThreadExecutor()
    private val isBatchValidating = AtomicBoolean(false)

    private val groupRegex = Regex(
        """(?:https?\s*://\s*)?(?:www\.)?chat\s*\.\s*whatsapp\s*\.\s*com[\s\r\n]*/(?:invite[\s\r\n]*/)?[\s\r\n]*([A-Za-z0-9_-]{16,32})""",
        RegexOption.IGNORE_CASE
    )
    private val channelRegex = Regex(
        """(?:https?\s*://\s*)?(?:www\.)?whatsapp\s*\.\s*com[\s\r\n]*/[\s\r\n]*channel[\s\r\n]*/[\s\r\n]*([A-Za-z0-9_-]{15,64})""",
        RegexOption.IGNORE_CASE
    )
    private val intlPhoneRegex = Regex("""\+(?:\s*\d[\s\-\(\)]*){9,15}""")
    private val nonDigitsRegex = Regex("""[^\d]""")
    private val invisibleCharsRegex = Regex("""[\u00AD\u061C\u200B-\u200F\u202A-\u202E\u2060\u2066-\u2069\uFEFF]""")
    private val tashkeelAndTatweelRegex = Regex("""[\u064B-\u065F\u0670\u0640]""")
    private val chatExportHeaderRegex = Regex("""(?m)^(?=\[?\d{1,4}[/\-\.]\d{1,2}[/\-\.]\d{2,4})""")

    private val stopWords = setOf(
        "قروب", "جروب", "مجموعه", "مجموعات", "واتساب", "واتس", "رابط", "روابط",
        "السعوديه", "سعودي", "سعوديه", "قناه", "قنوات", "مجتمع", "مجتمعات",
        "للنشر", "الكل", "جديد", "الرسمي", "الرسميه", "بدون", "اسم", "على", "في",
        "من", "الى", "عن", "مع", "كل", "هذا", "هذه", "انضمام", "دعوه", "whatsapp", "group", "invite"
    )

    private val htmlHexEntityRegex = Regex("""&#x([0-9a-fA-F]+);""")
    private val htmlDecEntityRegex = Regex("""&#(\d+);""")

    /**
     * فك ترميز كيانات HTML (مثل &#x645; للحروف العربية و &#x1f98b; للإيموجي)
     * ليظهر اسم القروب بالعربية بشكل سليم 100% ويُصنّف بدقة.
     */
    fun decodeHtmlEntities(input: String): String {
        if (!input.contains('&')) return input
        var out = htmlHexEntityRegex.replace(input) { m ->
            val cp = m.groupValues[1].toIntOrNull(16)
            if (cp != null && Character.isValidCodePoint(cp)) String(Character.toChars(cp)) else m.value
        }
        out = htmlDecEntityRegex.replace(out) { m ->
            val cp = m.groupValues[1].toIntOrNull(10)
            if (cp != null && Character.isValidCodePoint(cp)) String(Character.toChars(cp)) else m.value
        }
        return out
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#039;", "'")
            .replace("&apos;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&nbsp;", " ")
            .trim()
    }

    fun cleanInvisibleChars(text: String): String = invisibleCharsRegex.replace(text, "")

    /**
     * تطبيع النص العربي (Arabic Normalization):
     * توحيد الهمزات (أ/إ/آ -> ا)، التاء المربوطة (ة -> ه)، الألف المقصورة (ى -> ي)، وحذف التشكيل والمدّ.
     */
    fun normalizeArabic(text: String): String {
        val cleaned = tashkeelAndTatweelRegex.replace(cleanInvisibleChars(text), "")
        val sb = StringBuilder(cleaned.length)
        for (ch in cleaned.lowercase()) {
            when (ch) {
                'أ', 'إ', 'آ', 'ٱ' -> sb.append('ا')
                'ة' -> sb.append('ه')
                'ى' -> sb.append('ي')
                'ؤ' -> sb.append('و')
                'ئ' -> sb.append('ي')
                else -> sb.append(ch)
            }
        }
        return sb.toString().replace(Regex("""\s+"""), " ").trim()
    }

    fun extractInviteCode(url: String): String {
        val g = groupRegex.find(url)
        if (g != null) return "G:${g.groupValues[1].trim()}"
        val c = channelRegex.find(url)
        if (c != null) return "C:${c.groupValues[1].trim()}"
        return url.trim()
    }

    fun containsWhatsAppLink(text: String): Boolean {
        val compact = cleanInvisibleChars(text).replace(Regex("""[\s\r\n]+"""), "")
        return compact.contains("chat.whatsapp.com", ignoreCase = true) ||
            compact.contains("whatsapp.com/channel", ignoreCase = true)
    }

    private fun normalizeDigits(text: String): String {
        val sb = StringBuilder(text.length)
        for (ch in text) {
            when (ch) {
                in '٠'..'٩' -> sb.append(('0'.code + (ch.code - '٠'.code)).toChar())
                in '۰'..'۹' -> sb.append(('0'.code + (ch.code - '۰'.code)).toChar())
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    private fun extractNormalizedIntlPhones(text: String): List<String> {
        val norm = normalizeDigits(text)
        return intlPhoneRegex.findAll(norm)
            .map { nonDigitsRegex.replace(it.value, "") }
            .filter { it.length in 9..15 }
            .toList()
    }

    fun isAllowedSender(blockText: String, saudiOnly: Boolean = true): Boolean {
        if (!saudiOnly) return true
        val cleaned = cleanInvisibleChars(blockText)
        val headerLines = cleaned.lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.contains("whatsapp.com", ignoreCase = true) && !it.contains("http", ignoreCase = true) }
            .take(2)
            .joinToString("\n")
        val headerPhones = extractNormalizedIntlPhones(headerLines)
        if (headerPhones.isNotEmpty()) {
            return headerPhones.any { it.startsWith("966") }
        }
        return true
    }

    fun isBlacklisted(text: String, blacklist: List<String>): Boolean {
        val normText = normalizeArabic(text)
        if (normText.isEmpty()) return false
        return blacklist.any {
            val nw = normalizeArabic(it)
            nw.isNotEmpty() && normText.contains(nw)
        }
    }

    fun passesWhitelist(text: String, whitelist: List<String>, whitelistEnabled: Boolean): Boolean {
        if (!whitelistEnabled || whitelist.isEmpty()) return true
        val normText = normalizeArabic(text)
        if (normText.isEmpty()) return false
        return whitelist.any {
            val nw = normalizeArabic(it)
            nw.isNotEmpty() && normText.contains(nw)
        }
    }

    /**
     * التصنيف بناءً على "اسم الرابط نفسه" فقط (مع التطبيع العربي) — مفصول تماماً عن اسم القروب المصدر.
     */
    fun detectCategoryByLinkName(linkName: String, categoriesMap: Map<String, List<String>>, linkType: String): String {
        if (linkType == "channel") return "قنوات سعودية"
        if (linkType == "community") return "مجتمعات سعودية"
        val normName = normalizeArabic(linkName)
        if (normName.isEmpty()) return "أخرى"
        if (normName.contains("مجتمع") || normName.contains("community")) return "مجتمعات سعودية"

        for ((catName, keywords) in categoriesMap) {
            if (catName in listOf("أخرى", "قنوات سعودية", "مجتمعات سعودية") || keywords.isEmpty()) continue
            if (keywords.any { kw ->
                val nkw = normalizeArabic(kw)
                nkw.isNotEmpty() && normName.contains(nkw)
            }) return catName
        }
        return "أخرى"
    }

    // --- محرك تعلّم الاهتمامات من المفضلة ⭐ ---
    fun extractInterestWords(name: String): List<String> {
        val norm = normalizeArabic(name)
        return norm.split(Regex("""[^\p{L}\p{N}]+"""))
            .map { it.trim() }
            .filter { it.length >= 3 && it !in stopWords }
            .distinct()
    }

    fun computeInterestScore(name: String, weights: Map<String, Int>): Int {
        if (weights.isEmpty()) return 0
        val words = extractInterestWords(name)
        var score = 0
        for (w in words) {
            score += weights[w] ?: 0
        }
        return score
    }

    fun onFavoriteToggled(db: DatabaseHelper, linkName: String, isNowSaved: Boolean) {
        val words = extractInterestWords(linkName)
        if (words.isEmpty()) return
        db.adjustInterestWeights(words, if (isNowSaved) 2 else -2)
        val weights = db.getInterestWeights()
        db.recalculateAllInterestScores { name -> computeInterestScore(name, weights) }
    }

    fun processChatExportText(
        db: DatabaseHelper,
        fullText: String,
        runId: Long = 0,
        saudiOnly: Boolean = true,
        sourceGroup: String = "ملف مستورد",
        whitelistEnabled: Boolean = false
    ): Int {
        val normalized = cleanInvisibleChars(fullText.replace("\r\n", "\n"))
        val blocks = chatExportHeaderRegex.split(normalized).filter { it.isNotBlank() }
        var total = 0
        if (blocks.size <= 1) {
            total += processMessageBlock(db, normalized, runId, saudiOnly, sourceGroup, whitelistEnabled)
        } else {
            for (b in blocks) {
                if (containsWhatsAppLink(b)) {
                    total += processMessageBlock(db, b, runId, saudiOnly, sourceGroup, whitelistEnabled)
                }
            }
        }
        return total
    }

    fun processMessageBlock(
        db: DatabaseHelper,
        blockText: String,
        runId: Long = 0,
        saudiOnly: Boolean = true,
        sourceGroup: String = "",
        whitelistEnabled: Boolean = false
    ): Int {
        if (!isAllowedSender(blockText, saudiOnly)) return 0
        val cleaned = cleanInvisibleChars(blockText)

        val groupMatches = groupRegex.findAll(cleaned).toList()
        val channelMatches = channelRegex.findAll(cleaned).toList()
        val totalLinks = groupMatches.size + channelMatches.size
        if (totalLinks == 0) return 0

        val seenCodes = HashSet<String>()
        var addedCount = 0

        for (m in groupMatches) {
            val rawCode = m.groupValues[1].trim()
            val inviteCode = "G:$rawCode"
            if (rawCode.length < 16 || !seenCodes.add(inviteCode)) continue

            val cleanUrl = "https://chat.whatsapp.com/$rawCode"
            // يبدأ في قسم "أخرى" مؤقتاً حتى يُجلب اسم الرابط الحقيقي ويُصنّف حسب اسمه فقط
            val inserted = db.insertLink(
                GroupLink(
                    url = cleanUrl,
                    name = "جاري جلب الاسم...",
                    category = "أخرى",
                    needsNameRetry = true,
                    runId = runId,
                    inviteCode = inviteCode,
                    linkType = "group",
                    status = "PENDING",
                    sourceGroup = sourceGroup
                )
            )
            if (inserted) {
                addedCount++
                queueValidateLink(db, cleanUrl, "group", whitelistEnabled)
            }
        }

        for (m in channelMatches) {
            val rawCode = m.groupValues[1].trim()
            val inviteCode = "C:$rawCode"
            if (rawCode.length < 15 || !seenCodes.add(inviteCode)) continue

            val cleanUrl = "https://whatsapp.com/channel/$rawCode"
            val inserted = db.insertLink(
                GroupLink(
                    url = cleanUrl,
                    name = "جاري جلب اسم القناة...",
                    category = "قنوات سعودية",
                    needsNameRetry = true,
                    runId = runId,
                    inviteCode = inviteCode,
                    linkType = "channel",
                    status = "PENDING",
                    sourceGroup = sourceGroup
                )
            )
            if (inserted) {
                addedCount++
                queueValidateLink(db, cleanUrl, "channel", whitelistEnabled)
            }
        }

        return addedCount
    }

    fun retryPendingNames(db: DatabaseHelper, whitelistEnabled: Boolean = false) {
        val pending = db.getPendingNameLinks()
        if (pending.isEmpty()) return
        for (link in pending) {
            queueValidateLink(db, link.url, link.linkType, whitelistEnabled)
        }
    }

    /**
     * فحص صلاحية متدرّج وآمن (Rate-Limited Batch Validator) للروابط المعلقة أو القديمة (> 7 أيام).
     */
    fun validateStaleOrPendingLinks(
        db: DatabaseHelper,
        whitelistEnabled: Boolean = false,
        olderThanDays: Int = 7,
        onFinished: ((checked: Int, valid: Int, expired: Int) -> Unit)? = null
    ) {
        if (!isBatchValidating.compareAndSet(false, true)) return
        val cutoff = System.currentTimeMillis() - (olderThanDays * 24L * 60 * 60 * 1000)
        validatorExecutor.execute {
            var checked = 0
            var valid = 0
            var expired = 0
            try {
                val targets = db.getLinksNeedingValidation(cutoff)
                for (link in targets) {
                    val result = validateSingleLinkSync(db, link.url, link.linkType, whitelistEnabled)
                    checked++
                    if (result == "VALID") valid++
                    else if (result == "EXPIRED") expired++
                    try { Thread.sleep(650L) } catch (_: InterruptedException) {}
                }
            } finally {
                isBatchValidating.set(false)
                onFinished?.invoke(checked, valid, expired)
            }
        }
    }

    private fun queueValidateLink(db: DatabaseHelper, url: String, initialType: String, whitelistEnabled: Boolean) {
        validatorExecutor.execute {
            validateSingleLinkSync(db, url, initialType, whitelistEnabled)
            try { Thread.sleep(550L) } catch (_: InterruptedException) {}
        }
    }

    private fun validateSingleLinkSync(
        db: DatabaseHelper,
        url: String,
        initialType: String,
        whitelistEnabled: Boolean
    ): String {
        val now = System.currentTimeMillis()
        try {
            val conn = URL(url).openConnection() as HttpURLConnection
            conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Android 14; Mobile)")
            conn.connectTimeout = 8000
            conn.readTimeout = 8000
            val code = conn.responseCode
            if (code == 404 || code == 410) {
                conn.disconnect()
                db.updateLinkValidation(url, "رابط منتهي أو ملغى", "أخرى", initialType, "EXPIRED", false, 0, now)
                return "EXPIRED"
            }

            val html = conn.inputStream.bufferedReader().use { it.readText() }
            conn.disconnect()

            val titleMatch = Regex("""<meta\s+property="og:title"\s+content="([^"]+)"""").find(html)
            val rawTitle = titleMatch?.groupValues?.get(1)?.trim() ?: ""
            val fetched = decodeHtmlEntities(rawTitle)

            val lowerHtml = html.lowercase()
            val isGenericOrEmpty = fetched.isBlank() ||
                fetched.equals("WhatsApp Group Invite", true) ||
                fetched.equals("WhatsApp", true) ||
                fetched.equals("Share on WhatsApp", true)

            if (isGenericOrEmpty) {
                val isChannel = initialType == "channel" || url.contains("/channel/")
                db.updateLinkValidation(
                    url = url,
                    newName = if (isChannel) "قناة غير متاحة" else "رابط منتهي أو ملغى",
                    newCategory = if (isChannel) "قنوات سعودية" else "أخرى",
                    linkType = if (isChannel) "channel" else initialType,
                    status = "EXPIRED",
                    needsRetry = false,
                    interestScore = 0,
                    validatedAt = now
                )
                return "EXPIRED"
            }

            // فحص القائمة السوداء والبيضاء على الاسم الحقيقي للرابط (مع التطبيع العربي)
            if (isBlacklisted(fetched, db.getBlacklist())) {
                db.deleteByUrl(url)
                return "BLACKLISTED"
            }
            if (!passesWhitelist(fetched, db.getWhitelist(), whitelistEnabled)) {
                db.deleteByUrl(url)
                return "FILTERED"
            }

            // كشف النوع الدقيق: قناة / مجتمع / قروب
            val detectedType = when {
                initialType == "channel" || url.contains("/channel/") -> "channel"
                fetched.contains("مجتمع") || fetched.contains("community", ignoreCase = true) ||
                    lowerHtml.contains("whatsapp community") -> "community"
                else -> "group"
            }

            // التصنيف بناءً على "اسم الرابط الحقيقي" فقط مع التطبيع العربي
            val finalCat = detectCategoryByLinkName(fetched, db.getCategoriesMap(), detectedType)
            val score = computeInterestScore(fetched, db.getInterestWeights())

            db.updateLinkValidation(
                url = url,
                newName = fetched,
                newCategory = finalCat,
                linkType = detectedType,
                status = "VALID",
                needsRetry = false,
                interestScore = score,
                validatedAt = now
            )
            return "VALID"
        } catch (_: Exception) {
            db.updateLinkValidation(
                url = url,
                newName = "بانتظار الإنترنت للفحص",
                newCategory = if (initialType == "channel") "قنوات سعودية" else "أخرى",
                linkType = initialType,
                status = "PENDING",
                needsRetry = true,
                interestScore = 0,
                validatedAt = 0L
            )
            val pendingCount = db.getPendingNameLinks().size
            db.addAlert(
                "مهمة مؤجلة: فحص وجلب أسماء روابط",
                "يوجد ($pendingCount) رابط بانتظار توفر الإنترنت لفحص صلاحيتها وجلب أسمائها تلقائياً."
            )
            return "PENDING"
        }
    }

    fun buildCsvContent(links: List<GroupLink>, dateFormatter: (Long) -> String): String {
        fun esc(s: String): String {
            val cleaned = s.replace("\"", "\"\"")
            return "\"$cleaned\""
        }
        val sb = StringBuilder()
        // UTF-8 BOM لفتح الملف باللغة العربية بشكل سليم في Excel
        sb.append('\uFEFF')
        sb.append("اسم القروب,الرابط,القسم,النوع,الحالة,القروب المصدر,الملاحظة,التاريخ\n")
        for (l in links) {
            val typeAr = when (l.linkType) {
                "channel" -> "قناة"
                "community" -> "مجتمع"
                else -> "قروب"
            }
            val statusAr = when (l.status) {
                "VALID" -> "شغال"
                "EXPIRED" -> "منتهي"
                else -> "بانتظار الفحص"
            }
            sb.append(esc(l.name)).append(",")
                .append(esc(l.url)).append(",")
                .append(esc(l.category)).append(",")
                .append(esc(typeAr)).append(",")
                .append(esc(statusAr)).append(",")
                .append(esc(l.sourceGroup)).append(",")
                .append(esc(l.note)).append(",")
                .append(esc(dateFormatter(l.timestamp))).append("\n")
        }
        return sb.toString()
    }
}
