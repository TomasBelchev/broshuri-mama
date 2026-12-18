package bg.broshuri.mama

import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

/**
 * Седмичните оферти от сайтовете на веригите (второ, безплатно място за цени).
 * Lidl: публичното JSON API за търсене (категория „Храни и напитки“), robots.txt го позволява.
 * Kaufland: страницата „Всички оферти“ носи данните като JSON (window.SSR).
 * Billa: само брошура-картинка (Publitas без текст и без продукти) - не се чете.
 */
object Sites {
    const val LIDL_URL = "https://www.lidl.bg/q/api/search?assortment=BG&locale=bg_BG&version=v2.0.0&category.id=10068374&fetchsize=60&offset="
    const val KAUFLAND_URL = "https://www.kaufland.bg/aktualni-predlozheniya/oferti.html"

    /** Групи на Kaufland, които не са храна/дрогерия. */
    private val kauflandSkip = listOf("Игри и играчки", "Ел. уреди", "Текстил", "Домашни потреби", "Цветя")

    private fun num(s: String?): Double? =
        s?.replace(Regex("[^0-9,.]"), "")?.replace(',', '.')?.trimEnd('.')?.toDoubleOrNull()

    private fun JSONObject.str(k: String): String? = if (has(k) && !isNull(k)) optString(k).takeIf { it.isNotBlank() } else null
    private fun JSONObject.dbl(k: String): Double? = if (has(k) && !isNull(k)) optDouble(k).takeIf { !it.isNaN() && it > 0 } else null

    private fun round2(v: Double) = Math.round(v * 100) / 100.0

    // ---------------- Lidl ----------------

    class LidlPage(val items: List<Item>, val numFound: Int, val rawCount: Int)

    /** Дати от „в магазините от 14.12. - 20.12.“ (годината - най-близката до днес). */
    fun lidlDates(text: String, today: LocalDate): Pair<String, String>? {
        val m = Regex("(\\d{1,2})\\.(\\d{1,2})\\.").findAll(text).toList()
        if (m.isEmpty()) return null
        fun d(x: MatchResult): LocalDate {
            val day = x.groupValues[1].toInt(); val mon = x.groupValues[2].toInt()
            var y = today.year
            if (mon < today.monthValue - 6) y++ else if (mon > today.monthValue + 6) y--
            return LocalDate.of(y, mon, day)
        }
        val from = d(m.first())
        var to = d(m.last())
        if (to < from) to = to.plusYears(1)
        return from.toString() to to.toString()
    }

    fun parseLidl(json: String, today: LocalDate): LidlPage {
        val root = JSONObject(json)
        val arr = root.optJSONArray("items") ?: JSONArray()
        val out = ArrayList<Item>()
        for (i in 0 until arr.length()) {
            val g = arr.optJSONObject(i)?.optJSONObject("gridbox")?.optJSONObject("data") ?: continue
            val title = g.str("fullTitle") ?: continue
            val p = g.optJSONObject("price") ?: continue
            val price = p.dbl("price") ?: continue
            val old = p.dbl("oldPrice") ?: p.optJSONObject("discount")?.dbl("deletedPrice")
            val size = p.optJSONObject("packaging")?.str("text")?.substringBefore('/')?.trim()
            val ians = g.optJSONArray("ians")
            val codes = (0 until (ians?.length() ?: 0)).mapNotNull { ians?.optString(it)?.takeIf { s -> s.isNotBlank() } }
            val fallback = g.str("erpNumber") ?: g.str("itemId") ?: continue
            val code = codes.joinToString(",").ifEmpty { "L$fallback" }
            val badges = g.optJSONObject("stockAvailability")?.optJSONObject("badgeInfo")?.optJSONArray("badges")
            val badgeText = (0 until (badges?.length() ?: 0)).joinToString(" ") { badges!!.optJSONObject(it)?.optString("text").orEmpty() }
            val dates = lidlDates(badgeText, today)
            val group = g.optJSONObject("keyfacts")?.str("wonCategoryPrimary")?.substringAfterLast('/')
            val regular = if (old != null && old > price) old else price
            out += Item(
                Chain.LIDL, code, title, 0, regular, if (old != null && old > price) price else 0.0,
                fromSite = true, validFrom = dates?.first, validTo = dates?.second ?: today.plusDays(6).toString(), size = size, group = group, // без дата: до седмица
            )
        }
        return LidlPage(out, root.optInt("numFound", out.size), arr.length())
    }

    // ---------------- Kaufland ----------------

    /** Намира JSON обекта след „window.SSR[...] =“ (броене на скоби с внимание към низовете). */
    fun extractSsr(html: String): List<String> {
        val out = ArrayList<String>()
        var idx = html.indexOf("window.SSR[")
        while (idx >= 0) {
            val eq = html.indexOf('=', idx)
            val start = html.indexOf('{', eq)
            if (eq < 0 || start < 0) break
            var depth = 0
            var inStr = false
            var esc = false
            var end = -1
            var i = start
            while (i < html.length) {
                val c = html[i]
                if (inStr) {
                    if (esc) esc = false else if (c == '\\') esc = true else if (c == '"') inStr = false
                } else when (c) {
                    '"' -> inStr = true
                    '{' -> depth++
                    '}' -> { depth--; if (depth == 0) { end = i; break } }
                }
                i++
            }
            if (end < 0) break
            out += html.substring(start, end + 1)
            idx = html.indexOf("window.SSR[", end)
        }
        return out
    }

    fun parseKaufland(html: String): List<Item> {
        val blob = extractSsr(html).map { JSONObject(it) }.firstOrNull { it.optString("component") == "OfferTemplate" }
            ?: throw IllegalStateException("Kaufland: няма данни за оферти")
        val cycles = blob.getJSONObject("props").getJSONObject("offerData").getJSONArray("cycles")
        val seen = HashSet<String>()
        val out = ArrayList<Item>()
        for (c in 0 until cycles.length()) {
            val cats = cycles.getJSONObject(c).optJSONArray("categories") ?: continue
            for (k in 0 until cats.length()) {
                val cat = cats.getJSONObject(k)
                val group = (cat.str("displayName") ?: "").replace(Regex("\\s+\\d{2}\\.\\d{2}\\.\\d{4}.*$"), "").trim()
                if (kauflandSkip.any { group.contains(it) }) continue
                val offers = cat.optJSONArray("offers") ?: continue
                for (o in 0 until offers.length()) {
                    val of = offers.getJSONObject(o)
                    val price = of.dbl("price") ?: continue
                    val code = of.str("klNr") ?: of.str("offerId") ?: continue
                    if (!seen.add(code)) continue
                    val head = of.str("title") ?: of.str("detailTitle")
                    val sub = of.str("subtitle")?.split('\n')?.map { it.trim() }?.filter { it.isNotEmpty() }?.joinToString(", ")
                    val name = listOfNotNull(head, sub).joinToString(" ").replace(Regex("\\s+"), " ").trim()
                    if (name.isEmpty()) continue
                    var old = num(of.str("formattedOldPrice"))
                    val disc = of.optInt("discount", 0)
                    if (old == null && disc in 1..90) old = round2(price / (1 - disc / 100.0))
                    val promo = old != null && old > price
                    out += Item(
                        Chain.KAUFLAND, code, name, 0, if (promo) old!! else price, if (promo) price else 0.0,
                        fromSite = true, validFrom = of.str("dateFrom"), validTo = of.str("dateTo"),
                        size = of.str("unit"), group = group.ifEmpty { null },
                    )
                }
            }
        }
        return out
    }
}

/** Слива цените на КЗП с офертите от сайтовете. */
object Merge {
    private fun norm(c: String) = c.trim().trimStart('0')

    fun merge(kzp: List<Item>, site: List<Item>, today: LocalDate): List<Item> {
        val t = today.toString()
        val live = site.filter { it.validTo == null || it.validTo >= t }
        val index = HashMap<String, Int>()
        kzp.forEachIndexed { i, it -> index.putIfAbsent("${it.chain}|${norm(it.code)}", i) }
        val out = kzp.toMutableList()
        val replaced = HashSet<Int>()
        val extra = ArrayList<Item>()
        for (s in live) {
            val hit = s.code.split(',').map { index["${s.chain}|${norm(it)}"] }.firstOrNull { it != null }
            if (hit != null && hit !in replaced) {
                val k = kzp[hit]
                val promo = when {
                    s.current < k.price -> s.current // цената от брошурата
                    else -> k.promo
                }
                out[hit] = Item(
                    k.chain, k.code, s.name, k.cat, k.price, promo,
                    fromSite = true, validFrom = s.validFrom, validTo = s.validTo, size = s.size, group = null,
                )
                replaced += hit
            } else if (hit == null) {
                extra += s
            }
        }
        return out + extra
    }
}
