package bg.broshuri.mama

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.Test
import java.io.File

class FiltersTest {
    companion object {
        var items: List<Item> = emptyList()
        lateinit var bi: BrandIndex

        @BeforeClass @JvmStatic
        fun load() {
            val path = System.getProperty("kzp.zip").orEmpty()
                .ifEmpty { "test-data/kzp.zip" }
            val f = File(path)
            if (f.exists()) items = f.inputStream().use { KzpParser.parseZip(it) }
            bi = Brands.build(items)
        }
    }

    private fun show(title: String, list: List<Item>) {
        println("\n== $title: ${list.size}")
        list.take(8).forEach { println("   ${it.chain.label} | ${it.displayName} | ${Fmt.eur(it.current)} | марка=${bi.keyOf(it)?.let(bi::label)} | вид=${Types.typesOf(it)}") }
    }

    private fun facets(q: String): Facets {
        val r = Search.search(items, q)
        val f = Facets.of(r, bi)
        println("\n## $q: ${r.size} резултата")
        println("   ВИД: ${f.types}")
        println("   МАРКА: ${f.brands.take(12).map { bi.label(it.first) + " " + it.second }}")
        println("   МАГАЗИН: ${f.chains}; промоции ${f.promoCount}")
        return f
    }

    @Test
    fun synthetic3in1() {
        val list = listOf(
            Item(Chain.LIDL, "1", "Nescafe 3в1 Classic 10x16г", 0, 2.5, 0.0),
            Item(Chain.BILLA, "2", "NESCAFE 3IN1 STRONG 10БР", 0, 2.6, 2.1),
            Item(Chain.KAUFLAND, "3", "Jacobs 2 в 1 кафе 10 бр", 0, 2.2, 0.0),
            Item(Chain.KAUFLAND, "4", "Lavazza Мляно кафе 250г", 70, 4.0, 0.0),
            Item(Chain.LIDL, "5", "Jacobs разтворимо кафе Gold 200г", 0, 9.0, 0.0),
            Item(Chain.BILLA, "6", "Schauma шампоан 3в1 400мл", 82, 3.0, 0.0),
        )
        val b = Brands.build(list)
        val r = Search.search(list, "кафе")
        val only = Filters(types = setOf("3 в 1")).apply(r, b)
        assertEquals(setOf("1", "2"), only.map { it.code }.toSet())
        assertEquals(setOf("3"), Filters(types = setOf("2 в 1")).apply(r, b).map { it.code }.toSet())
        assertFalse(Types.typesOf(list[5]).contains("3 в 1")) // шампоанът не е кафе
        assertEquals(setOf("5"), Filters(types = setOf("Разтворимо")).apply(r, b).map { it.code }.toSet())
        val wj = Watch("кафе", Filters(types = setOf("3 в 1")))
        assertEquals(wj, Watch.decode(wj.encode()))
        assertEquals(listOf("2"), wj.promos(list, b).map { it.code })
        assertEquals(Watch("кафе"), Watch.decode("кафе")) // стар запис от v1
    }

    @Test
    fun realData() {
        assumeTrue(items.isNotEmpty())
        println("Марки в данните: ${bi.size}")

        val fk = facets("кафе")
        val kafe = Search.search(items, "кафе")
        val types = fk.types.map { it.first }
        assertTrue("Мляно" in types && "На зърна" in types)
        assertFalse("няма 3 в 1 в кошницата на КЗП", "3 в 1" in types)
        val mlyano = Filters(types = setOf("Мляно")).apply(kafe, bi)
        show("кафе + Мляно", mlyano)
        assertTrue(mlyano.isNotEmpty() && mlyano.all { "Мляно" in Types.typesOf(it) })
        val zarna = Filters(types = setOf("На зърна")).apply(kafe, bi)
        assertTrue(zarna.none { it.searchName.contains(" мляно") })
        val brandLabels = fk.brands.map { bi.label(it.first).lowercase() }
        for (b in listOf("lavazza", "jacobs", "davidoff")) assertTrue("марка $b", brandLabels.any { it.startsWith(b) })
        val lav = fk.brands.first { bi.label(it.first).lowercase().startsWith("lavazza") }.first
        val lavList = Filters(brands = setOf(lav), chains = setOf(Chain.LIDL, Chain.BILLA)).apply(kafe, bi)
        show("кафе + Lavazza + Lidl/Billa", lavList)
        assertTrue(lavList.isNotEmpty() && lavList.all { it.searchName.contains("lavazza") && it.chain != Chain.KAUFLAND })
        val promo = Filters(promoOnly = true, sort = SortBy.DISCOUNT).apply(kafe, bi)
        assertTrue(promo.all { it.onPromo })
        assertEquals(promo.map { it.discountPct }, promo.map { it.discountPct }.sortedDescending())

        val fo = facets("олио")
        assertTrue(fo.types.any { it.first == "Слънчогледово" })
        val oil = Search.search(items, "олио")
        // „олио“ търси и в групата - зехтинът е в друга група, затова проверяваме и „масло“
        val zeh = Filters(types = setOf("Зехтин (маслиново)")).apply(Search.search(items, "масло"), bi)
        show("масло + Зехтин", zeh)
        assertTrue(zeh.isNotEmpty() && zeh.all { it.searchName.contains("масл") || it.searchName.contains("virgin") })
        val sl = Filters(types = setOf("Слънчогледово")).apply(oil, bi)
        assertTrue(sl.none { it.searchName.contains("маслин") })

        val fm = facets("мляко")
        val mt = fm.types.map { it.first }
        assertTrue("Прясно" in mt && "Кисело" in mt && "UHT (дълготрайно)" in mt)
        val kis = Filters(types = setOf("Кисело")).apply(Search.search(items, "мляко"), bi)
        show("мляко + Кисело", kis)
        assertTrue(kis.none { it.searchName.contains(" прясно") })
        val pr = Filters(types = setOf("Прясно")).apply(Search.search(items, "мляко"), bi)
        assertTrue(pr.none { it.searchName.contains(" кисело") })

        facets("сирене"); facets("хляб"); facets("ориз"); facets("яйца"); facets("захар")
        val s = Search.summary(Search.mainGroup(mlyano, "кафе"))
        println("Най-евтино мляно: ${s?.best?.chain?.label} ${s?.best?.displayName} ${Fmt.unit(s!!.best)}")
    }
}
