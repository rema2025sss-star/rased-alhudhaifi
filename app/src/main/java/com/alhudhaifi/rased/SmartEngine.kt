package com.alhudhaifi.rased

import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

object SmartEngine {

    private val executor = Executors.newFixedThreadPool(4)

    private val groupRegex = Regex("""https?://(?:www\.)?chat\.whatsapp\.com/\s*([A-Za-z0-9_-]{20,26})""")
    private val channelRegex = Regex("""https?://(?:www\.)?whatsapp\.com/channel/\s*([A-Za-z0-9_-]+)""")
    // يلتقط الأرقام الدولية بكل تنسيقات واتساب (مثل +966 54 323 1484 أو +20 10 1234 5678 أو +1 (555) 123-4567)
    private val intlPhoneRegex = Regex("""\+(?:\s*\d[\s\-\(\)]*){9,15}""")
    private val nonDigitsRegex = Regex("""[^\d]""")
    private val chatExportHeaderRegex = Regex("""(?m)^(?=\[?\d{1,4}[/\-\.]\d{1,2}[/\-\.]\d{2,4})""")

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

    fun isAllowedSender(blockText: String): Boolean {
        val cleaned = blockText.replace("\u200E", "").replace("\u200F", "")
        // فحص ترويسة الرسالة أولاً (أول سطرين يظهر فيهما رقم المرسل في واتساب)
        val header = cleaned.lines().map { it.trim() }.filter { it.isNotEmpty() }.take(2).joinToString("\n")
        val headerPhones = extractNormalizedIntlPhones(header)
        if (headerPhones.isNotEmpty()) {
            return headerPhones.any { it.startsWith("966") }
        }
        // إذا لم يوجد رقم دولي في الترويسة، نفحص كامل النص؛ وإن لم يوجد أي رقم دولي فالمُرسل مسجل بجهات الاتصال
        val allPhones = extractNormalizedIntlPhones(cleaned)
        if (allPhones.isEmpty()) return true
        return allPhones.any { it.startsWith("966") }
    }

    fun isBlacklisted(text: String, blacklist: List<String>): Boolean {
        val lower = text.lowercase()
        return blacklist.any { it.isNotBlank() && lower.contains(it.lowercase()) }
    }

    fun detectCategory(text: String, categoriesMap: Map<String, List<String>>, isChannel: Boolean): String {
        if (isChannel) return "قنوات سعودية"
        val lower = text.lowercase()
        if (lower.contains("مجتمع") || lower.contains("community")) return "مجتمعات سعودية"
        for ((catName, keywords) in categoriesMap) {
            if (catName in listOf("أخرى", "قنوات سعودية", "مجتمعات سعودية") || keywords.isEmpty()) continue
            if (keywords.any { lower.contains(it.lowercase()) }) return catName
        }
        return "أخرى"
    }

    fun processChatExportText(db: DatabaseHelper, fullText: String, runId: Long = 0): Int {
        val normalized = fullText.replace("\r\n", "\n").replace("\u200E", "").replace("\u200F", "")
        val blocks = chatExportHeaderRegex.split(normalized).filter { it.isNotBlank() }
        var total = 0
        if (blocks.size <= 1) {
            total += processMessageBlock(db, normalized, runId)
        } else {
            for (b in blocks) {
                if (b.contains("whatsapp.com", ignoreCase = true)) {
                    total += processMessageBlock(db, b, runId)
                }
            }
        }
        return total
    }

    fun processMessageBlock(db: DatabaseHelper, blockText: String, runId: Long = 0): Int {
        if (!isAllowedSender(blockText)) return 0
        val cleaned = blockText.replace("\u200E", "").replace("\u200F", "")
        val blacklist = db.getBlacklist()

        val totalGroupMatches = groupRegex.findAll(cleaned).count()
        val totalChannelMatches = channelRegex.findAll(cleaned).count()
        val totalLinks = totalGroupMatches + totalChannelMatches
        if (totalLinks == 0) return 0

        val singleLinkMode = (totalLinks == 1)
        if (singleLinkMode && isBlacklisted(cleaned, blacklist)) return 0

        val lines = cleaned.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val categories = db.getCategoriesMap()
        var addedCount = 0

        for (i in lines.indices) {
            val line = lines[i]
            val prevContext = if (i > 0) "${lines[i - 1]} $line" else line

            for (m in groupRegex.findAll(line)) {
                if (!singleLinkMode && isBlacklisted(prevContext, blacklist)) continue
                val cleanUrl = "https://chat.whatsapp.com/${m.groupValues[1]}"
                val initCat = detectCategory(prevContext, categories, isChannel = false)
                val inserted = db.insertLink(
                    GroupLink(
                        url = cleanUrl,
                        name = "جاري جلب الاسم...",
                        category = initCat,
                        needsNameRetry = true,
                        runId = runId
                    )
                )
                if (inserted) {
                    addedCount++
                    fetchNameAsync(db, cleanUrl, initCat, isChannel = false)
                }
            }

            for (m in channelRegex.findAll(line)) {
                if (!singleLinkMode && isBlacklisted(prevContext, blacklist)) continue
                val cleanUrl = "https://whatsapp.com/channel/${m.groupValues[1]}"
                val inserted = db.insertLink(
                    GroupLink(
                        url = cleanUrl,
                        name = "جاري جلب اسم القناة...",
                        category = "قنوات سعودية",
                        needsNameRetry = true,
                        runId = runId
                    )
                )
                if (inserted) {
                    addedCount++
                    fetchNameAsync(db, cleanUrl, "قنوات سعودية", isChannel = true)
                }
            }
        }
        return addedCount
    }

    fun retryPendingNames(db: DatabaseHelper) {
        val pending = db.getPendingNameLinks()
        if (pending.isEmpty()) return
        for (link in pending) {
            fetchNameAsync(db, link.url, link.category, link.url.contains("/channel/"))
        }
    }

    private fun fetchNameAsync(db: DatabaseHelper, url: String, fallbackCat: String, isChannel: Boolean) {
        executor.execute {
            try {
                val conn = URL(url).openConnection() as HttpURLConnection
                conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Android 14; Mobile)")
                conn.connectTimeout = 7000
                conn.readTimeout = 7000
                val html = conn.inputStream.bufferedReader().use { it.readText() }
                conn.disconnect()

                val titleMatch = Regex("""<meta\s+property="og:title"\s+content="([^"]+)"""").find(html)
                val fetched = titleMatch?.groupValues?.get(1)?.trim()
                    ?.replace("&amp;", "&")
                    ?.replace("&#039;", "'") ?: ""

                if (fetched.isBlank() || fetched.equals("WhatsApp Group Invite", true)) {
                    db.updateLinkNameAndCategory(url, if (isChannel) "قناة واتساب" else "قروب بدون اسم", fallbackCat, false)
                    return@execute
                }

                if (isBlacklisted(fetched, db.getBlacklist())) {
                    db.deleteByUrl(url)
                    return@execute
                }

                val betterCat = detectCategory(fetched, db.getCategoriesMap(), isChannel)
                val finalCat = if (betterCat != "أخرى") betterCat else fallbackCat
                db.updateLinkNameAndCategory(url, fetched, finalCat, false)
            } catch (_: Exception) {
                db.updateLinkNameAndCategory(url, "بانتظار الإنترنت لجلب الاسم", fallbackCat, true)
                val pendingCount = db.getPendingNameLinks().size
                db.addAlert(
                    "مهمة مؤجلة: جلب أسماء روابط",
                    "يوجد ($pendingCount) رابط بانتظار توفر الإنترنت لجلب أسمائها؛ ستُحدّث تلقائياً عند الاتصال."
                )
            }
        }
    }
}
