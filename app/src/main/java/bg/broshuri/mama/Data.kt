package bg.broshuri.mama

import java.io.BufferedInputStream
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.io.Reader
import java.io.Writer
import java.util.Locale
import java.util.zip.ZipInputStream

enum class Chain(val label: String, val eik: String, val bg: Long, val fg: Long) {
    LIDL("Lidl", "131071587", 0xFF0050AA, 0xFFFFF000),
    KAUFLAND("Kaufland", "131129282", 0xFFE10915, 0xFFFFFFFF),
    BILLA("Billa", "130007884", 0xFFFFE500, 0xFFD3001F),
}

enum class UnitKind(val per: String) { KG("кг"), L("л"), PCS("бр") }

data class Qty(val amount: Double, val kind: UnitKind)

class Item(
    val chain: Chain,
    val code: String,
    val name: String,
    val cat: Int,
    val price: Double,
    val promo: Double, // 0 = няма промоция
    val fromSite: Boolean = false, // от седмичните оферти на сайта
    val validFrom: String? = null, // ISO дата
    val validTo: String? = null,
    val size: String? = null, // разфасовка от сайта, напр. „250 g“
    val group: String? = null, // група от сайта, когато няма група на КЗП
    val cardOnly: Boolean = false, // цената е само с Kaufland Card
    val extra: String? = null, // описание от сайта - само за търсене и вид
    val pctOnly: Int = 0, // оферта без цена, само „-44%“ (price = 0)
) {
    val displayName: String = Names.display(name)
    val searchName: String = Names.normalize(if (extra != null) "$name $extra" else name)
    val onPromo: Boolean get() = (promo > 0 && promo < price) || pctOnly > 0
    val hasPrice: Boolean get() = pctOnly == 0 && price > 0
    val current: Double get() = if (promo > 0 && promo < price) promo else price
    val discountPct: Int get() = when {
        pctOnly > 0 -> pctOnly
        onPromo -> Math.round((price - promo) / price * 100).toInt()
        else -> 0
    }
    val unit: Qty? = Units.forItem(if (size != null) "$name $size" else name, cat)
    val unitPrice: Double? get() = if (!hasPrice) null else unit?.let { current / it.amount }
    val key: String get() = "${chain.name}|$code"
}

object Fmt {
    private val bg = Locale("bg", "BG")
    fun eur(v: Double) = String.format(bg, "%.2f €", v)

    /** Цената за показване: „1,53 €“ или „-44% с Kaufland Card“ за оферта без цена. */
    fun price(i: Item): String =
        if (i.pctOnly > 0) "-${i.pctOnly}%" + (if (i.cardOnly) " с Kaufland Card" else "") else eur(i.current)

    private fun dm(iso: String) = iso.substring(8, 10) + "." + iso.substring(5, 7)

    /** „от брошурата, до 20.12“ (или „от 18.12 до 24.12“ за бъдещи оферти). */
    fun brochure(i: Item, today: String): String? {
        if (!i.fromSite) return null
        val from = i.validFrom; val to = i.validTo
        val head = if (i.cardOnly) "от брошурата, с Kaufland Card" else "от брошурата"
        return when {
            from != null && from > today && to != null -> "$head, от ${dm(from)} до ${dm(to)}"
            to != null -> "$head, до ${dm(to)}"
            else -> head
        }
    }
    fun unit(i: Item): String? {
        val u = i.unit ?: return null
        val up = i.unitPrice ?: return null
        if (u.kind == UnitKind.PCS && u.amount == 1.0) return null
        if (u.kind != UnitKind.PCS && u.amount == 1.0) return null // цената вече е за кг/л
        return "≈ " + String.format(bg, "%.2f € за %s", up, u.kind.per)
    }

    /** Цена за кг/л/бр винаги (и когато е 1 кг) - за картата „Най-евтино“. */
    fun perUnit(i: Item): String? {
        val u = i.unit ?: return null
        val up = i.unitPrice ?: return null
        if (u.kind == UnitKind.PCS && u.amount == 1.0) return null
        return "≈ " + String.format(bg, "%.2f € за %s", up, u.kind.per)
    }
}

object Names {
    private val billaPrefix = Regex("^\\d{2,3}\\s+")
    private val spaces = Regex("\\s+")
    private val nonWord = Regex("[^a-zа-я0-9%]+")

    fun display(n: String): String {
        var s = n.trim().replace(billaPrefix, "").replace(spaces, " ")
        val letters = s.filter { it.isLetter() }
        if (letters.isNotEmpty() && letters.count { it.isUpperCase() } > letters.length * 0.8) {
            s = s.lowercase().replaceFirstChar { it.uppercase() }
        }
        return s
    }

    private val accents = mapOf(
        'é' to 'e', 'è' to 'e', 'ê' to 'e', 'ë' to 'e', 'à' to 'a', 'á' to 'a', 'â' to 'a', 'ä' to 'a',
        'ö' to 'o', 'ó' to 'o', 'ò' to 'o', 'ô' to 'o', 'ü' to 'u', 'ú' to 'u', 'ù' to 'u', 'û' to 'u',
        'í' to 'i', 'ì' to 'i', 'î' to 'i', 'ï' to 'i', 'ç' to 'c', 'ñ' to 'n', 'ё' to 'е',
    )

    fun normalize(n: String): String {
        val l = n.lowercase()
        val sb = StringBuilder(l.length)
        for (c in l) sb.append(accents[c] ?: c)
        return " " + sb.toString().replace(nonWord, " ").trim() + " "
    }
}

object Units {
    private const val NUM = "(\\d+(?:[.,]\\d+)?)"
    private const val U = "(броя|бр|кг|kg|гр|г|g|мл|ml|л|l)"
    private const val END = "(?![a-zа-я0-9])"
    private val multi = Regex("(?<!\\d)(\\d{1,2})\\s*[xх×*]\\s*$NUM\\s*$U$END")
    private val single = Regex("(?<!\\d)$NUM\\s*$U$END")
    private val bareKg = Regex("(?<![a-zа-я0-9])(кг|kg)$END")
    private val perKg = Regex("на\\s+кг")
    private val pcsUnits = setOf("броя", "бр")

    private val bulkCats = (8..30).toSet() + 62
    private val eggCount = Regex("(?<![a-zа-я])[мml]\\s?(\\d{1,2})(?!\\d)")

    /** Мярка с поправки по групата: сирене/месо „кофа 8 кг“ се продава на кг; яйца „M6“ = 6 бр. */
    fun forItem(name: String, cat: Int): Qty? {
        val q = parse(name)
        if (q != null && q.kind == UnitKind.KG && q.amount >= 2 && cat in bulkCats) return Qty(1.0, UnitKind.KG)
        if (q == null && (cat == 31 || cat == 32)) {
            val m = eggCount.find(name.lowercase())
            val n = m?.groupValues?.get(1)?.toDoubleOrNull()
            if (n != null && n in 4.0..30.0) return Qty(n, UnitKind.PCS)
        }
        return q
    }

    fun parse(raw: String): Qty? {
        val s = raw.lowercase()
        if (perKg.containsMatchIn(s)) return Qty(1.0, UnitKind.KG)
        val m = multi.findAll(s).lastOrNull()
        val n: Double
        val num: String
        val u: String
        if (m != null) {
            n = m.groupValues[1].toDouble(); num = m.groupValues[2]; u = m.groupValues[3]
        } else {
            val all = single.findAll(s).toList()
            // тегло/обем е по-надеждно от „бр“ (напр. „баничка 120гр ... 84бр“ = кашон)
            val sm = all.lastOrNull { it.groupValues[2] !in pcsUnits } ?: all.lastOrNull()
                ?: return if (bareKg.containsMatchIn(s)) Qty(1.0, UnitKind.KG) else null
            n = 1.0; num = sm.groupValues[1]; u = sm.groupValues[2]
        }
        val v = num.replace(',', '.').toDoubleOrNull() ?: return null
        val q = n * v
        val qty = when (u) {
            "кг", "kg" -> Qty(q, UnitKind.KG)
            "гр", "г", "g" -> Qty(q / 1000, UnitKind.KG)
            "мл", "ml" -> Qty(q / 1000, UnitKind.L)
            "л", "l" -> Qty(q, UnitKind.L)
            else -> Qty(q, UnitKind.PCS)
        }
        val ok = when (qty.kind) {
            UnitKind.PCS -> qty.amount in 1.0..500.0
            else -> qty.amount in 0.01..50.0
        }
        return if (ok) qty else null
    }
}

/** Групите от „голямата потребителска кошница“ на КЗП (наши кратки имена по продуктите в тях). */
object Categories {
    private val labels = mapOf(
        1 to "Бял хляб", 2 to "Хляб Добруджа", 3 to "Пълнозърнест хляб", 4 to "Типов хляб",
        5 to "Точени кори", 6 to "Прясно мляко", 7 to "Кисело мляко", 8 to "Сирене краве (кофа)",
        9 to "Сирене краве", 10 to "Кашкавал (пита)", 11 to "Кашкавал", 12 to "Краве масло",
        13 to "Извара", 14 to "Извара", 15 to "Цяло пиле", 16 to "Пилешко филе",
        17 to "Пилешки бут", 18 to "Свинска плешка", 19 to "Свински бут", 20 to "Свинско филе",
        21 to "Свински врат", 22 to "Свинско месо за готвене", 23 to "Телешко месо", 24 to "Телешко месо",
        25 to "Кайма", 26 to "Кренвирши и наденици", 27 to "Колбаси, шунка, бекон", 28 to "Салами",
        29 to "Скумрия", 30 to "Риба", 31 to "Яйца M", 32 to "Яйца L", 33 to "Боб", 34 to "Леща",
        35 to "Ориз", 36 to "Макарони и паста", 37 to "Спагети", 38 to "Захар", 39 to "Сол",
        40 to "Брашно тип 500", 41 to "Брашно екстра", 42 to "Олио слънчогледово",
        43 to "Зехтин (маслиново масло)", 44 to "Оцет винен", 45 to "Оцет ябълков",
        46 to "Боб консерва", 47 to "Грах консерва", 48 to "Домати консерва", 49 to "Лютеница",
        50 to "Лимони", 51 to "Портокали", 52 to "Банани", 53 to "Ябълки", 54 to "Домати",
        55 to "Лук", 56 to "Моркови", 57 to "Зеле", 58 to "Краставици", 59 to "Чесън",
        60 to "Гъби", 61 to "Картофи", 62 to "Маслини", 63 to "Бебешки каши",
        64 to "Бебешки пюрета", 65 to "Мляко за бебета", 66 to "Бисквити",
        67 to "Кроасани и закуски", 68 to "Баници", 69 to "Шоколад", 70 to "Кафе мляно",
        71 to "Кафе на зърна", 72 to "Чай", 73 to "Минерална вода", 74 to "Бира",
        75 to "Бяло вино", 76 to "Червено вино", 77 to "Ракия", 78 to "Цигари",
        79 to "Препарат за съдове", 80 to "Четки за зъби", 81 to "Паста за зъби",
        82 to "Шампоан", 83 to "Сапун", 84 to "Мокри кърпи", 85 to "Тоалетна хартия",
    )
    private val norm = labels.mapValues { Names.normalize(it.value) }
    fun label(cat: Int) = labels[cat] ?: "Други"
    fun normLabel(cat: Int) = norm[cat]
}

object Search {
    fun words(query: String) = Names.normalize(query).trim().split(' ').filter { it.length >= 2 }

    private val order = compareBy<Item>(
        { if (it.hasPrice) 0 else 1 }, // оферти без цена - най-отдолу
        { when (it.unit?.kind) { UnitKind.KG, UnitKind.L -> 0; UnitKind.PCS -> 1; null -> 2 } },
        { it.unitPrice ?: it.current },
    )

    /** Латинските имена не съдържат „кафе“: Nescafe 3in1 също трябва да излиза. */
    private val synonyms = mapOf(
        "кафе" to listOf("cafe", "caffe", "coffee", "kaffee"),
        "олио" to listOf("слънчогледово", "шарлан"),
        "зехтин" to listOf("маслиново", "маслин", "virgin"),
        "чай" to listOf("tea"),
        "шоколад" to listOf("chocolate", "choco"),
    )

    private fun catHit(item: Item, w: List<String>): Boolean {
        val l = Categories.normLabel(item.cat) ?: return false
        return w.all { l.contains(it) }
    }

    /** Първо продуктите от съответната група на КЗП (напр. „кафе“ -> кафе, не бисквити с кафе), после останалите. */
    fun search(items: List<Item>, query: String): List<Item> {
        val w = words(query)
        if (w.isEmpty()) return emptyList()
        val alts = w.map { word -> listOf(word) + synonyms[word].orEmpty() }
        val hits = items.filter { item ->
            alts.all { a -> a.any { item.searchName.contains(it) } || (Categories.normLabel(item.cat)?.contains(a[0]) == true) }
        }
        // основна група: групата на КЗП съвпада, или оферта от сайта със самите думи в името
        val (main, rest) = hits.partition { catHit(it, w) || (it.fromSite && w.all { word -> it.searchName.contains(word) }) }
        return sortDemotingMinor(main) + sortDemotingMinor(rest)
    }

    /** Мярка (кг или л), която е под 10% от кг/л продуктите - напр. „Напитка с кафе 300 мл“ сред кафе на кг. */
    private fun minorKind(list: List<Item>): UnitKind? {
        val kg = list.count { it.unit?.kind == UnitKind.KG }
        val l = list.count { it.unit?.kind == UnitKind.L }
        return when {
            l in 1 until (kg + l) / 10 + 1 && l * 10 < kg + l -> UnitKind.L
            kg in 1 until (kg + l) / 10 + 1 && kg * 10 < kg + l -> UnitKind.KG
            else -> null
        }
    }

    private fun sortDemotingMinor(list: List<Item>): List<Item> {
        val minor = minorKind(list) ?: return list.sortedWith(order)
        val (odd, ok) = list.partition { it.unit?.kind == minor }
        return ok.sortedWith(order) + odd.sortedWith(order)
    }

    /** За „Най-евтино“: само основната група, ако има такава. */
    fun mainGroup(results: List<Item>, query: String): List<Item> {
        val w = words(query)
        val main = results.filter { catHit(it, w) || (it.fromSite && w.all { word -> it.searchName.contains(word) }) }
        return main.ifEmpty { results }
    }

    class Summary(val best: Item, val perChain: List<Item>, val byUnit: Boolean)

    fun summary(all: List<Item>): Summary? {
        val results = all.filter { it.hasPrice } // без цена не участват в „Най-евтино“
        if (results.isEmpty()) return null
        val withUnit = results.filter { it.unitPrice != null }
        val pool: List<Item>
        val byUnit: Boolean
        if (withUnit.size * 2 >= results.size && withUnit.isNotEmpty()) {
            val minor = minorKind(withUnit)
            val kgl = withUnit.filter { it.unit!!.kind != UnitKind.PCS && it.unit.kind != minor }
            val pcs = withUnit.filter { it.unit!!.kind == UnitKind.PCS }
            pool = if (kgl.size >= pcs.size) kgl else pcs
            byUnit = true
        } else {
            pool = results; byUnit = false
        }
        val key: (Item) -> Double = { if (byUnit) it.unitPrice!! else it.current }
        val best = pool.minBy(key)
        val perChain = pool.groupBy { it.chain }.values.map { l -> l.minBy(key) }.sortedBy(key)
        return Summary(best, perChain, byUnit)
    }
}

object Offers {
    /** Намаления над 75% почти винаги са грешка в подадените данни - не ги показваме. */
    fun promos(items: List<Item>, chain: Chain?) =
        items.filter { it.onPromo && it.discountPct in 5..75 && (chain == null || it.chain == chain) }

    fun top(items: List<Item>, chain: Chain?, n: Int = 10) =
        promos(items, chain).sortedByDescending { it.discountPct }.take(n)

    fun byCategory(items: List<Item>, chain: Chain?): List<Pair<String, List<Item>>> =
        promos(items, chain).sortedWith(compareBy({ if (it.group != null) 1 else 0 }, { it.cat }, { it.group }))
            .groupBy { it.group ?: Categories.label(it.cat) }
            .map { (label, l) -> label to l.sortedByDescending { it.discountPct } }
}

/** Чете архива на КЗП „Колко струва“ (по един CSV за всяка верига) и пази само Lidl, Kaufland, Billa. */
object KzpParser {
    private class Acc(val name: String, val cat: Int) {
        val reg = HashMap<Double, Int>()
        val promo = HashMap<Double, Int>()
        var rows = 0
    }

    fun parseZip(input: InputStream): List<Item> {
        val accs = HashMap<String, Acc>()
        val zin = ZipInputStream(BufferedInputStream(input, 1 shl 16), Charsets.ISO_8859_1)
        val found = HashSet<Chain>()
        while (true) {
            val e = zin.nextEntry ?: break
            val chain = Chain.entries.firstOrNull { e.name.contains(it.eik) }
            if (chain != null && !e.isDirectory) {
                found += chain
                readCsv(BufferedReader(InputStreamReader(zin, Charsets.UTF_8), 1 shl 16), chain, accs)
            }
            zin.closeEntry()
        }
        if (found.isEmpty()) throw IOException("В архива няма Lidl, Kaufland и Billa")
        return accs.map { (key, a) ->
            val chain = Chain.valueOf(key.substringBefore('|'))
            val reg = a.reg.maxBy { it.value }.key
            val promoRows = a.promo.values.sum()
            var promo = if (promoRows * 2 >= a.rows && a.promo.isNotEmpty()) a.promo.maxBy { it.value }.key else 0.0
            if (promo >= reg) promo = 0.0
            Item(chain, key.substringAfter('|'), a.name, a.cat, reg, promo)
        }.sortedWith(compareBy({ it.chain }, { it.cat }))
    }

    private fun readCsv(r: BufferedReader, chain: Chain, accs: HashMap<String, Acc>) {
        var first = true
        while (true) {
            val line = r.readLine() ?: break
            if (first) { first = false; if (line.contains("Наименование")) continue }
            val f = splitCsv(line)
            if (f.size < 7) continue
            val n = f.size
            val price = num(f[n - 2]) ?: continue
            if (price <= 0) continue
            val promo = num(f[n - 1]) ?: 0.0
            val cat = f[n - 3].trim().toIntOrNull() ?: 0
            val code = f[n - 4].trim()
            val name = f.subList(2, n - 4).joinToString(",").trim()
            if (code.isEmpty() || name.isEmpty()) continue
            val acc = accs.getOrPut("${chain.name}|$code") { Acc(name, cat) }
            acc.rows++
            acc.reg.merge(price, 1, Int::plus)
            if (promo > 0) acc.promo.merge(promo, 1, Int::plus)
        }
    }

    private fun num(s: String): Double? = s.trim().replace(',', '.').toDoubleOrNull()

    fun splitCsv(line: String): List<String> {
        val out = ArrayList<String>(8)
        val sb = StringBuilder()
        var q = false
        var i = 0
        while (i < line.length) {
            val c = line[i]
            if (q) {
                if (c == '"') {
                    if (i + 1 < line.length && line[i + 1] == '"') { sb.append('"'); i++ } else q = false
                } else sb.append(c)
            } else when (c) {
                '"' -> q = true
                ',' -> { out.add(sb.toString()); sb.setLength(0) }
                else -> sb.append(c)
            }
            i++
        }
        out.add(sb.toString())
        return out
    }
}

/** Компактен локален файл: един ред = един продукт. */
object Tsv {
    fun write(items: List<Item>, w: Writer) {
        for (i in items) {
            fun c(x: String?) = (x ?: "").replace('\t', ' ').replace('\n', ' ')
            w.write(
                "${i.chain.name}\t${i.code}\t${i.cat}\t${i.price}\t${i.promo}\t${c(i.name)}" +
                    "\t${if (i.fromSite) "S" else ""}\t${c(i.validFrom)}\t${c(i.validTo)}\t${c(i.size)}\t${c(i.group)}" +
                    "\t${if (i.cardOnly) "C" else ""}\t${c(i.extra)}\t${i.pctOnly}\n",
            )
        }
        w.flush()
    }

    fun read(r: Reader): List<Item> = r.buffered().lineSequence().mapNotNull { l ->
        val f = l.split('\t')
        if (f.size < 6) return@mapNotNull null
        val chain = runCatching { Chain.valueOf(f[0]) }.getOrNull() ?: return@mapNotNull null
        fun o(i: Int) = f.getOrNull(i)?.takeIf { it.isNotEmpty() }
        Item(
            chain, f[1], f[5], f[2].toIntOrNull() ?: 0, f[3].toDoubleOrNull() ?: return@mapNotNull null, f[4].toDoubleOrNull() ?: 0.0,
            fromSite = o(6) == "S", validFrom = o(7), validTo = o(8), size = o(9), group = o(10),
            cardOnly = o(11) == "C", extra = o(12), pctOnly = o(13)?.toIntOrNull() ?: 0,
        )
    }.toList()
}
