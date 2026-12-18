package bg.broshuri.mama

/** Латиница за сравнение на марки: „Маджаров“ = „Madzharov“, „ВЕРЕЯ“ = „Vereya“. */
object Translit {
    private val map = mapOf(
        'а' to "a", 'б' to "b", 'в' to "v", 'г' to "g", 'д' to "d", 'е' to "e", 'ж' to "zh", 'з' to "z",
        'и' to "i", 'й' to "y", 'к' to "k", 'л' to "l", 'м' to "m", 'н' to "n", 'о' to "o", 'п' to "p",
        'р' to "r", 'с' to "s", 'т' to "t", 'у' to "u", 'ф' to "f", 'х' to "h", 'ц' to "ts", 'ч' to "ch",
        'ш' to "sh", 'щ' to "sht", 'ъ' to "a", 'ь' to "y", 'ю' to "yu", 'я' to "ya", 'ё' to "yo",
    )

    fun key(word: String): String {
        val sb = StringBuilder()
        for (c in word.lowercase()) {
            val m = map[c]
            if (m != null) sb.append(m) else if (c in 'a'..'z' || c.isDigit()) sb.append(c)
        }
        return sb.toString()
    }
}

// ---------------- ВИД ----------------

class TypeDef(val label: String, keys: List<String>) {
    private val keys = keys.map { " " + Names.normalize(it).trim() }
    fun matches(i: Item) = keys.any { i.searchName.contains(it) }
}

class Domain(private val cats: Set<Int>, nameKeys: List<String>, val types: List<TypeDef>) {
    private val nameKeys = nameKeys.map { " " + Names.normalize(it).trim() }
    fun has(i: Item) = i.cat in cats || nameKeys.any { i.searchName.contains(it) }
}

object Types {
    private fun t(label: String, vararg keys: String) = TypeDef(label, keys.toList())

    val domains = listOf(
        Domain(
            setOf(70, 71), listOf("кафе", "coffee", "nescaf", "jacobs", "espresso", "еспресо"),
            listOf(
                t("3 в 1", "3 в 1", "3в1", "3 в1", "3в 1", "3in1", "3 in 1"),
                t("2 в 1", "2 в 1", "2в1", "2 в1", "2в 1", "2in1", "2 in 1"),
                t("Разтворимо", "разтворим", "instant", "инстант", "нескафе"),
                t("Мляно", "мляно", "мл кафе", "ground"),
                t("На зърна", "на зърна", "зърна", "зърно", "beans", "кафе зърна"),
                t("Капсули", "капсул", "caps", "nespresso", "dolce gusto"),
                t("Дози / падове", "дози", "пад", "pads"),
                t("Безкофеиново", "безкофеин", "decaf"),
            ),
        ),
        Domain(
            setOf(42, 43), listOf("олио", "зехтин"),
            listOf(
                t("Слънчогледово", "слънч", "олио", "sunflower"),
                t("Зехтин (маслиново)", "маслин", "масл масло", "virgin", "върджин", "зехтин", "olive"),
                t("Рапично", "рапи"),
                t("Студено пресовано / шарлан", "шарлан", "студено пресов", "първа преса"),
            ),
        ),
        Domain(
            setOf(6, 7), listOf("мляко", "кис мл", "пр мляко"),
            listOf(
                t("Прясно", "прясно", "пр мляко", "пастьоризир"),
                t("Кисело", "кисело", "кис мл", "кисел", "ацидофил", "млечнокисел"),
                t("UHT (дълготрайно)", "uht"),
                t("Без лактоза", "лактоза", "лакт", "k free"),
                t("Растително", "растител", "овесен", "овесено", "соев", "бадем", "кокосов"),
                t("Козе / овче", "козе", "овче"),
            ),
        ),
        Domain(
            setOf(8, 9), listOf("сирене"),
            listOf(
                t("Краве", "краве", "кр мляко", "кр сирене", "кр мл"),
                t("Козе", "козе"),
                t("Овче", "овче"),
                t("Смес", "смес"),
            ),
        ),
        Domain(
            setOf(1, 2, 3, 4), listOf("хляб"),
            listOf(
                t("Бял", "бял"),
                t("Типов", "типов"),
                t("Пълнозърнест", "пълнозърн", "пз хляб", "многозърн"),
                t("Ръжен", "ръж"),
                t("Добруджа", "добруджа"),
                t("С квас", "квас"),
                t("Нарязан", "нарязан"),
            ),
        ),
        Domain(
            setOf(38), listOf("захар"),
            listOf(t("Бяла", "бяла", "кристал"), t("Кафява", "кафява", "тръстик")),
        ),
        Domain(
            setOf(35), listOf("ориз"),
            listOf(
                t("Бисерен / перлен", "бисерен", "перлен"),
                t("Басмати", "басмати"),
                t("Жасмин", "жасмин"),
                t("Дългозърнест", "дългозърн"),
                t("Среднозърнест", "среднозърн"),
                t("Кръглозърнест", "кръглозърн"),
            ),
        ),
        Domain(
            setOf(31, 32), listOf("яйца"),
            listOf(
                TypeDef("Размер M", emptyList()), // по групата на КЗП, вж. typesOf
                TypeDef("Размер L", emptyList()),
                t("Подово отглеждане", "подов", "подово", "под отгл"),
                t("Свободно отглеждане", "свободн"),
                t("Био", "био"),
            ),
        ),
    )

    fun typesOf(i: Item, only: Collection<Domain> = domains): Set<String> {
        val out = LinkedHashSet<String>()
        for (d in only) {
            if (!d.has(i)) continue
            for (t in d.types) if (t.matches(i)) out += t.label
        }
        if (eggs in only) {
            if (i.cat == 31) out += "Размер M"
            if (i.cat == 32) out += "Размер L"
        }
        return out
    }

    private val eggs get() = domains.last()

    val allLabelsInOrder: List<String> = domains.flatMap { d -> d.types.map { it.label } }.distinct()
}

// ---------------- МАРКА ----------------

class BrandIndex(private val display: Map<String, String>) {
    private val cache = HashMap<String, String>()
    private val none = ""

    fun keyOf(i: Item): String? {
        val k = cache.getOrPut(i.key) {
            Brands.tokens(i.name).map { Translit.key(it) }.firstOrNull { it in display } ?: none
        }
        return k.ifEmpty { null }
    }

    fun label(key: String) = display[key] ?: key
    val size get() = display.size
}

object Brands {
    private val tok = Regex("[A-Za-zА-Яа-яЁё][A-Za-zА-Яа-яЁё'`’]*")
    private val qtyPrefix = Regex("^\\s*\\d+([.,]\\d+)?\\s*[A-Za-zА-Яа-я]{0,3}\\.?\\s+")

    fun tokens(name: String): List<String> = tok.findAll(name.replace(qtyPrefix, "")).map { it.value }.toList()

    private val handStop = listOf(
        "extra", "virgin", "uht", "bio", "espresso", "expresso", "crema", "cream", "classic", "classico", "classica",
        "intense", "intenso", "gold", "family", "xxl", "the", "and", "with", "mix", "original", "light", "zero",
        "fresh", "aroma", "premium", "select", "blend", "rich", "max", "men", "care", "white", "black", "red",
        "green", "pvc", "map", "soc", "ont", "oht", "plus", "mini", "maxi", "super", "ultra", "total", "sensitive",
        "kids", "baby", "natural", "nature", "pure", "soft", "strong", "medium", "dark", "roast", "decaf", "cafe",
        "caffe", "coffee", "cappuccino", "latte", "milk", "choco", "chocolate", "lemon", "apple", "mint", "active",
        "protect", "expert", "advance", "pro", "repair", "volume", "shampoo", "pcs", "rossa", "oro", "qualita",
        "grand", "bar", "barista", "nero", "dolce", "brasilia", "brazil", "colombia", "italiano", "italia",
        "прясно", "кисело", "краве", "бял", "бяло", "бяла", "ръчен", "хляб", "мляко", "сирене", "кафе", "ориз",
        "захар", "олио", "масло", "маслиново", "слънчогледово", "нарязан", "пълнозърнест", "типов", "ръжен",
        "пилешко", "свинско", "свински", "пресни", "прясна", "български", "българско", "домашен", "селски",
        "кашкавал", "извара", "яйца", "кокоши", "мляно", "кафява", "леща", "боб", "брашно", "сол", "оцет", "бира",
        "вино", "червено", "ракия", "чай", "шоколад", "бисквити", "вода", "минерална", "лютеница", "домати",
        "филе", "кайма", "салам", "шунка", "кренвирши", "наденица", "луканка", "тоалетна", "хартия", "паста",
        "четка", "шампоан", "сапун", "мокри", "кърпи", "препарат", "баница", "кроасан", "макарони", "спагети",
        "грах", "маслини", "банани", "ябълки", "картофи", "лук", "моркови", "зеле", "краставици", "чесън", "гъби",
        "лимони", "портокали", "бебешко", "био", "гръцко", "гръцки", "немско", "натурален", "екстра", "класик",
        "голд", "занаятчийски", "майсторски", "рустикален", "тостерен", "фермерски", "пресен", "пресна",
        "свинска", "пилешки", "телешко", "агнешко", "охладен", "замразен", "замразена", "пушен", "пушено",
        "варено", "сушен", "сушени", "зрял", "зряло", "меко", "твърдо", "саламурено", "безкофеиново",
    )

    private val stop: Set<String> by lazy {
        val s = HashSet<String>()
        handStop.forEach { s += Translit.key(it) }
        for (c in 1..85) Categories.label(c).split(' ', '(', ')', ',').forEach { if (it.length >= 3) s += Translit.key(it) }
        Types.domains.forEach { d -> d.types.forEach { t -> t.label.split(' ', '/', '(', ')').forEach { if (it.length >= 3) s += Translit.key(it) } } }
        s
    }

    private fun isLatin(c: Char) = c in 'A'..'Z' || c in 'a'..'z'
    private fun allCaps(s: String): Boolean {
        val l = s.filter { it.isLetter() }
        return l.isNotEmpty() && l.count { it.isUpperCase() } > l.length * 0.8
    }

    fun build(items: List<Item>): BrandIndex {
        val latin = HashMap<String, Int>()
        val cyrFirst = HashMap<String, Int>()
        val cyrOther = HashMap<String, Int>()
        val forms = HashMap<String, HashMap<String, Int>>()
        for (i in items) {
            val caps = allCaps(i.name)
            val seen = HashSet<String>()
            tokens(i.name).forEachIndexed { idx, t ->
                val key = Translit.key(t)
                if (key.length < 3 || key in stop || !seen.add(key)) return@forEachIndexed
                if (t.all { isLatin(it) || it in "'`’" }) {
                    latin.merge(key, 1, Int::plus)
                    forms.getOrPut(key) { HashMap() }.merge(t, 1, Int::plus)
                } else if (!caps) {
                    if (idx == 0 && t[0].isUpperCase()) {
                        cyrFirst.merge(key, 1, Int::plus)
                        forms.getOrPut(key) { HashMap() }.merge(t, 1, Int::plus)
                    } else {
                        cyrOther.merge(key, 1, Int::plus)
                    }
                }
            }
        }
        val keys = HashSet<String>()
        latin.forEach { (k, n) -> if (n >= 2) keys += k }
        cyrFirst.forEach { (k, n) -> if (n >= 2 && (cyrOther[k] ?: 0) < n) keys += k }
        val display = keys.associateWith { k ->
            val f = forms[k].orEmpty()
            val best = f.entries.sortedWith(compareBy({ allCaps(it.key) && it.key.length > 3 }, { -it.value })).firstOrNull()?.key ?: k
            if (allCaps(best) && best.length > 3) best.lowercase().replaceFirstChar { it.uppercase() } else best
        }
        return BrandIndex(display)
    }
}

// ---------------- ФИЛТРИ ----------------

enum class SortBy(val label: String) { UNIT("Цена за кг/л"), PRICE("Цена"), DISCOUNT("Най-голямо намаление") }

data class Filters(
    val types: Set<String> = emptySet(),
    val brands: Set<String> = emptySet(), // ключове от BrandIndex
    val chains: Set<Chain> = emptySet(),
    val promoOnly: Boolean = false,
    val sort: SortBy = SortBy.UNIT,
) {
    val activeCount: Int get() = types.size + brands.size + chains.size + (if (promoOnly) 1 else 0)
    val isEmpty: Boolean get() = activeCount == 0

    /** В една група - „или“, между групите - „и“. */
    fun apply(list: List<Item>, bi: BrandIndex): List<Item> {
        val out = list.filter { i ->
            (chains.isEmpty() || i.chain in chains) &&
                (!promoOnly || i.onPromo) &&
                (brands.isEmpty() || bi.keyOf(i) in brands) &&
                (types.isEmpty() || Types.typesOf(i).any { it in types })
        }
        return when (sort) {
            SortBy.UNIT -> out // търсенето вече е подредено по цена за кг/л
            SortBy.PRICE -> out.sortedWith(compareBy({ if (it.hasPrice) 0 else 1 }, { it.current }))
            SortBy.DISCOUNT -> out.sortedWith(compareBy({ -it.discountPct }, { if (it.hasPrice) 0 else 1 }, { it.current }))
        }
    }

    fun describe(bi: BrandIndex?): String {
        val parts = ArrayList<String>()
        parts += types
        parts += brands.map { bi?.label(it) ?: it }
        parts += chains.map { it.label }
        if (promoOnly) parts += "само промоции"
        return parts.joinToString(" · ")
    }

    fun encode(): String = listOf(
        types.joinToString(S2), brands.joinToString(S2), chains.joinToString(S2) { it.name }, if (promoOnly) "1" else "0",
    ).joinToString(S1)

    companion object {
        private const val S1 = "§"
        private const val S2 = "¦"
        fun decode(s: String): Filters {
            val f = s.split(S1)
            fun set(i: Int) = f.getOrNull(i)?.split(S2)?.filter { it.isNotEmpty() }?.toSet().orEmpty()
            return Filters(
                types = set(0), brands = set(1),
                chains = set(2).mapNotNull { n -> Chain.entries.firstOrNull { it.name == n } }.toSet(),
                promoOnly = f.getOrNull(3) == "1",
            )
        }
    }
}

/** Следена дума с филтри: „кафе“ + „3 в 1“ -> известие само за 3 в 1. */
data class Watch(val word: String, val filters: Filters = Filters()) {
    fun encode() = word + SEP + filters.encode()
    val id: String get() = encode()

    fun promos(items: List<Item>, bi: BrandIndex): List<Item> =
        filters.copy(sort = SortBy.DISCOUNT).apply(Search.search(items, word), bi).filter { it.onPromo }

    companion object {
        private const val SEP = "‖"
        fun decode(s: String): Watch {
            val i = s.indexOf(SEP)
            return if (i < 0) Watch(s) else Watch(s.substring(0, i), Filters.decode(s.substring(i + 1)))
        }
    }
}

class Facets(
    val types: List<Pair<String, Int>>,
    val brands: List<Pair<String, Int>>, // ключ, брой
    val chains: List<Pair<Chain, Int>>,
    val promoCount: Int,
) {
    companion object {
        fun of(results: List<Item>, bi: BrandIndex): Facets {
            val typeCount = HashMap<String, Int>()
            val brandCount = HashMap<String, Int>()
            // видове само от групите, които са поне 1/4 от резултатите („ориз“ не показва размер на яйца)
            val main = Types.domains.filter { d -> results.count { d.has(it) } * 4 >= results.size }
            for (i in results) {
                Types.typesOf(i, main).forEach { typeCount.merge(it, 1, Int::plus) }
                bi.keyOf(i)?.let { brandCount.merge(it, 1, Int::plus) }
            }
            val n = results.size
            val types = Types.allLabelsInOrder.mapNotNull { l -> typeCount[l]?.let { c -> if (c < n || n == 1) l to c else null } }
            val brands = brandCount.entries.sortedWith(compareBy({ -it.value }, { it.key })).map { it.key to it.value }
            val chains = Chain.entries.mapNotNull { c -> results.count { it.chain == c }.takeIf { it > 0 }?.let { c to it } }
            return Facets(types, brands, chains, results.count { it.onPromo })
        }
    }
}
