package bg.broshuri.mama

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.io.StringReader
import java.io.StringWriter

class DataTest {
    private fun q(s: String) = Units.parse(s)

    @Test
    fun units() {
        assertEquals(Qty(1.0, UnitKind.L), q("Слънчогледово олио 1 л"))
        assertEquals(0.5, q("Симид Хляб Добруджа нарязан 500 гр")!!.amount, 1e-9)
        assertEquals(UnitKind.KG, q("Симид Хляб Добруджа нарязан 500 гр")!!.kind)
        assertEquals(9.0, q("Velingrad Минерална вода 6x1,5l")!!.amount, 1e-9)
        assertEquals(0.15, q("Paradontax Паста за зъби 2х75 мл")!!.amount, 1e-9)
        assertEquals(Qty(1.0, UnitKind.KG), q("Ябълки, червени, сладки на кг"))
        assertEquals(Qty(1.0, UnitKind.KG), q("ЧЕСЪН СУХ КГ"))
        assertEquals(Qty(8.0, UnitKind.PCS), q("Тоалетна хартия 8бр"))
        assertEquals(Qty(6.0, UnitKind.PCS), q("Мизия Кокоши яйца със селен М6 броя"))
        assertEquals(Qty(2.0, UnitKind.L), q("Kamenitza Бира 4.4%, Plato 10.2°,2л"))
        assertNull(q("Бяло саламурено сирене"))
        assertNull(q("Прясно мляко 3,5%"))
    }

    @Test
    fun names() {
        assertEquals("Ретро кренвирш майстор цветко 240г", Names.display("001 РЕТРО КРЕНВИРШ МАЙСТОР ЦВЕТКО 240Г"))
        assertEquals("Milki Dream Кашкавал", Names.display("Milki Dream Кашкавал"))
        assertEquals(listOf("кафе"), KzpParser.splitCsv("кафе"))
        assertEquals(listOf("68134", "Кауфланд София, ул. 3", "Сол", "1", "39", "0.59", "0"),
            KzpParser.splitCsv("68134,\"Кауфланд София, ул. 3\",Сол,1,39,0.59,0"))
    }

    @Test
    fun realZip() {
        val path = System.getProperty("kzp.zip").orEmpty()
            .ifEmpty { "test-data/kzp.zip" }
        val zip = File(path)
        assumeTrue("няма тестов архив", zip.exists())
        val t0 = System.currentTimeMillis()
        val items = zip.inputStream().use { KzpParser.parseZip(it) }
        println("Парсване: ${System.currentTimeMillis() - t0} ms, продукти ${items.size}")
        for (c in Chain.entries) {
            val l = items.filter { it.chain == c }
            println("${c.label}: ${l.size} продукта, ${l.count { it.onPromo }} в промоция, с мярка ${l.count { it.unit != null }}")
            assertTrue("${c.label} има продукти", l.size > 300)
        }
        for (word in listOf("кафе", "олио", "захар", "яйца", "сирене")) {
            val r = Search.search(items, word)
            val s = Search.summary(Search.mainGroup(r, word))
            println("\n== $word: ${r.size} резултата; най-евтино: ${s?.best?.chain?.label} ${s?.best?.displayName} ${s?.best?.let { Fmt.eur(it.current) }} ${s?.best?.let { Fmt.unit(it) }}")
            s?.perChain?.forEach { println("   ${it.chain.label}: ${it.displayName} ${Fmt.eur(it.current)} ${Fmt.unit(it) ?: ""}") }
            r.take(6).forEach { println("   ${it.chain.label} | ${it.displayName} | ${Fmt.eur(it.price)} promo ${it.promo} -${it.discountPct}% | ${Fmt.unit(it)}") }
            assertTrue("$word: има резултати", r.isNotEmpty())
            assertTrue("$word: поне 2 вериги", r.map { it.chain }.toSet().size >= 2)
            assertNotNull(s)
        }
        val top = Offers.top(items, null, 15)
        println("\n== Топ оферти")
        top.forEach { println("   -${it.discountPct}% ${it.chain.label} ${it.displayName} ${Fmt.eur(it.price)} -> ${Fmt.eur(it.promo)} [${Categories.label(it.cat)}]") }
        assertTrue(top.isNotEmpty())
        val groups = Offers.byCategory(items, null)
        println("Категории с промоции: ${groups.size}, общо ${groups.sumOf { it.second.size }}")
        for (c in Chain.entries) println("   ${c.label}: ${Offers.promos(items, c).size} оферти")
        assertTrue(groups.isNotEmpty())
        // запис и четене
        val sw = StringWriter(); Tsv.write(items, sw)
        println("TSV размер: ${sw.toString().toByteArray().size / 1024} KB")
        val back = Tsv.read(StringReader(sw.toString()))
        assertEquals(items.size, back.size)
        assertEquals(items.map { it.key + it.current }, back.map { it.key + it.current })
    }
}

class UnitFixTest {
    @Test
    fun bulkAndEggs() {
        assertEquals(Qty(1.0, UnitKind.KG), Units.forItem("NN Бяло краве сирене средна масл 8 кг", 8))
        assertEquals(Qty(6.0, UnitKind.PCS), Units.forItem("ЯЙЦА M6 ПОДОВО ОТГЛЕЖДАНЕ ДОНЧЕВО", 31))
        assertEquals(Qty(10.0, UnitKind.PCS), Units.forItem("Зора Кокоши яйца М 10бр подови", 31))
        assertEquals(5.0, Units.forItem("Захар 5 кг", 38)!!.amount, 1e-9)
        assertEquals(Qty(0.12, UnitKind.KG), Units.forItem("Белла 120гр баничка със сирене 84бр", 68))
    }
}
