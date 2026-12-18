package bg.broshuri.mama

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate
import java.util.zip.GZIPInputStream

class SitesTest {
    private val today = LocalDate.of(2026, 12, 15)
    private fun fx(name: String): String =
        GZIPInputStream(javaClass.classLoader!!.getResourceAsStream("fixtures/$name")!!).bufferedReader(Charsets.UTF_8).readText()

    private fun lidlAll(): List<Item> =
        listOf(0, 60, 120, 180, 240).flatMap { Sites.parseLidl(fx("lidl_food_$it.json.gz"), today).items }

    @Test
    fun lidlDates() {
        assertEquals("2026-12-14" to "2026-12-20", Sites.lidlDates("в магазините от 14.12. - 20.12.", today))
        assertEquals("2026-12-07" to "2027-02-14", Sites.lidlDates("в магазините от 07.12. - 14.02.", today))
        assertEquals("2026-12-16" to "2026-12-16", Sites.lidlDates("само на 16.12.", today))
    }

    @Test
    fun lidl() {
        val p = Sites.parseLidl(fx("lidl_food_0.json.gz"), today)
        assertEquals(252, p.numFound)
        val all = lidlAll()
        println("Lidl: ${all.size} оферти с цена, ${all.count { it.onPromo }} с намаление, с дати ${all.count { it.validTo != null }}")
        assertTrue(all.size > 180)
        assertTrue(all.all { it.price > 0 && it.fromSite })
        val nes = all.first { it.name.startsWith("NESCAFÉ") }
        assertEquals("Разтворимо", Types.typesOf(nes).single())
        val caps = all.first { it.name.contains("капсули") }
        assertTrue("Капсули" in Types.typesOf(caps))
        val bell = all.first { it.name == "BELLAROM Мляно кафе Голд" }
        assertEquals(4.29, bell.price, 1e-9); assertEquals(2.79, bell.promo, 1e-9); assertEquals("2026-12-20", bell.validTo)
        assertEquals(0.25, bell.unit!!.amount, 1e-9)
        all.filter { it.onPromo }.take(5).forEach { println("   ${it.displayName} ${Fmt.eur(it.promo)} вместо ${Fmt.eur(it.price)} ${it.size} ${Fmt.brochure(it, today.toString())}") }
    }

    @Test
    fun kaufland() {
        val k = Sites.parseKaufland(fx("kaufland_oferti.html.gz"))
        println("Kaufland: ${k.size} оферти (без играчки/техника/текстил), ${k.count { it.onPromo }} с намаление")
        assertTrue(k.size > 500)
        val lor = k.first { it.name.startsWith("L'OR Разтворимо") }
        assertTrue("Разтворимо" in Types.typesOf(lor))
        assertEquals(10.99, lor.price, 1e-9); assertEquals(7.69, lor.promo, 1e-9)
        val caps = k.first { it.name.contains("Кафе капсули неспресо") }
        assertTrue("Капсули" in Types.typesOf(caps))
        assertFalse(k.any { it.group?.contains("Игри") == true })
        assertTrue(k.none { it.name.contains("Кафемашина") })
        k.filter { it.onPromo }.take(5).forEach { println("   ${it.displayName} ${Fmt.eur(it.promo)} вместо ${Fmt.eur(it.price)} ${it.size} [${it.group}]") }
    }

    @Test
    fun billaIsImageOnly() {
        // Billa публикува брошурата като картинки (Publitas): няма текст и няма продукти -> не я четем
        val s = fx("billa_publitas_spreads.json.gz")
        assertFalse(s.contains("\"hotspots\":[{"))
        assertFalse(Regex("\"text\":\"[^\"]+\"").containsMatchIn(s))
    }

    @Test
    fun mergeWithKzp() {
        val zip = File(System.getProperty("kzp.zip").orEmpty().ifEmpty { "test-data/kzp.zip" })
        org.junit.Assume.assumeTrue(zip.exists())
        val kzp = zip.inputStream().use { KzpParser.parseZip(it) }
        val site = lidlAll() + Sites.parseKaufland(fx("kaufland_oferti.html.gz"))
        val all = Merge.merge(kzp, site, today)
        val merged = all.filter { it.fromSite && it.cat != 0 }
        println("КЗП ${kzp.size} + сайтове ${site.size} -> ${all.size}; слети с КЗП: ${merged.size} (Lidl ${merged.count { it.chain == Chain.LIDL }}, Kaufland ${merged.count { it.chain == Chain.KAUFLAND }})")
        assertTrue(merged.size > 50)
        merged.take(4).forEach { println("   ${it.chain.label} ${it.displayName}: КЗП ${Fmt.eur(it.price)} -> ${Fmt.eur(it.current)} ${Fmt.brochure(it, today.toString())}") }
        // изтекли оферти не се показват
        val later = Merge.merge(kzp, site, LocalDate.of(2027, 3, 1))
        assertTrue(later.none { it.fromSite })
        assertEquals(kzp.size, later.size)

        val bi = Brands.build(all)
        val kafe = Search.search(all, "кафе")
        val f = Facets.of(kafe, bi)
        println("кафе: ${kafe.size} резултата; ВИД: ${f.types}")
        assertTrue(f.types.any { it.first == "Разтворимо" })
        assertTrue(f.types.any { it.first == "Капсули" })
        val coffeeOffers = site.filter { it.searchName.contains("кафе") || it.searchName.contains("coffee") || it.searchName.contains("nescaf") }
        println("Всички оферти за кафе в сайтовете тази седмица (${coffeeOffers.size}):")
        coffeeOffers.forEach { println("   ${it.chain.label} | ${it.name} | ${it.size ?: ""}") }
        // 3 в 1 тази седмица няма никъде
        assertTrue(site.none { "3 в 1" in Types.typesOf(it) })
        assertFalse(f.types.any { it.first == "3 в 1" })
        val inst = Filters(types = setOf("Разтворимо")).apply(kafe, bi)
        println("кафе + Разтворимо: ${inst.map { "${it.chain.label} ${it.displayName}" }}")
        assertTrue(inst.isNotEmpty())
        // „кафе“ следено с „Капсули“ дава само капсули
        val w = Watch("кафе", Filters(types = setOf("Капсули")))
        val wp = w.promos(all, bi)
        println("Следя кафе+Капсули: ${wp.map { it.displayName + " " + Fmt.eur(it.promo) }}")
        assertTrue(wp.isNotEmpty() && wp.all { it.searchName.contains("капсул") })
    }
}

class MinorKindTest {
    @Test
    fun drinkNotCheapestCoffee() {
        val l = listOf(
            Item(Chain.KAUFLAND, "1", "STARBUCKS Напитка с кафе 300 мл", 0, 1.99, 0.0),
        ) + (2..15).map { Item(Chain.LIDL, "$it", "Мляно кафе $it 250 г", 70, 3.0 + it, 0.0) }
        val s = Search.summary(l)!!
        assertEquals(UnitKind.KG, s.best.unit!!.kind)
        assertEquals("1", Search.search(l, "кафе").last().code)
    }
}

/** Регресия 18.12: Jacobs/Nescafe 2в1 и 3в1 от Kaufland не излизаха (цена само с Kaufland Card, следваща седмица). */
class Kaufland1218Test {
    private val today = LocalDate.of(2026, 12, 18)

    @Test
    fun coffee3in1() {
        val res = javaClass.classLoader!!.getResourceAsStream("fixtures/kaufland_oferti_1218.html.gz")
        org.junit.Assume.assumeTrue("няма локален fixture", res != null)
        val html = GZIPInputStream(res!!).bufferedReader(Charsets.UTF_8).readText()
        val k = Sites.parseKaufland(html)
        println("Kaufland 18.12: ${k.size} оферти, само с Kaufland Card: ${k.count { it.cardOnly }}")
        val jac = k.first { it.code == "20829786" }
        assertEquals("Jacobs Разтворимо кафе, 2 в 1 или 3 в 1", jac.name)
        assertEquals(setOf("Разтворимо", "3 в 1", "2 в 1"), Types.typesOf(jac).toSet())
        assertEquals(0.16, jac.promo, 1e-9); assertEquals(0.22, jac.price, 1e-9)
        assertEquals("2026-12-21", jac.validFrom)
        val nes = k.first { it.code == "20129247" }
        assertTrue(nes.cardOnly)
        assertEquals(1.53, nes.promo, 1e-9); assertEquals(2.76, nes.price, 1e-9)
        assertTrue("3 в 1" in Types.typesOf(nes) && "2 в 1" in Types.typesOf(nes))
        assertEquals("от брошурата, с Kaufland Card, от 21.12 до 27.12", Fmt.brochure(nes, today.toString()))
        assertTrue(nes.searchName.contains("10 бр"))          // описанието е в търсенето
        assertFalse(nes.displayName.contains("Цена с"))

        // показват се (почват до 7 дни), търсене „кафе“ -> вид „3 в 1“ -> Jacobs и Nescafe
        val all = Merge.merge(emptyList(), k, today)
        assertTrue(all.any { it.code == "20829786" })
        assertTrue(Merge.merge(emptyList(), k, LocalDate.of(2026, 12, 10)).none { it.code == "20829786" }) // по-рано от 7 дни - не
        val bi = Brands.build(all)
        val kafe = Search.search(all, "кафе")
        val f = Facets.of(kafe, bi)
        println("кафе: ВИД ${f.types}")
        assertTrue(f.types.any { it.first == "3 в 1" } && f.types.any { it.first == "2 в 1" })
        val three = Filters(types = setOf("3 в 1")).apply(kafe, bi)
        println("кафе + 3 в 1: ${three.map { "${it.displayName} ${Fmt.eur(it.current)} ${Fmt.brochure(it, today.toString())}" }}")
        assertTrue(three.any { it.name.startsWith("Jacobs") } && three.any { it.name.startsWith("Nescafe") })
        assertTrue(three.all { "3 в 1" in Types.typesOf(it) })
        // TSV запазва новите полета
        val back = Tsv.read(java.io.StringReader(java.io.StringWriter().also { Tsv.write(listOf(nes), it) }.toString())).single()
        assertTrue(back.cardOnly); assertEquals(nes.extra, back.extra)
    }
}

class PctOnlyTest {
    @Test
    fun offerWithoutPrice() {
        val html = """<script>window.SSR['x'] = {"component":"OfferTemplate","props":{"offerData":{"cycles":[{"categories":[
            {"displayName":"Кафе аромати","offers":[
              {"klNr":"1","title":"Nescafe","subtitle":"Разтворимо кафе 3в1\n10 бр.","loyaltyDiscount":44,"label":"none","dateFrom":"2026-12-21","dateTo":"2026-12-27","unit":"80 - 170 г"},
              {"klNr":"2","title":"Jacobs","subtitle":"Разтворимо кафе 3 в 1","price":0.16,"formattedOldPrice":"0,22 €","discount":27,"dateFrom":"2026-12-21","dateTo":"2026-12-27","unit":"15 г"}
            ]}]}]}}};</script>"""
        val k = Sites.parseKaufland(html)
        val nes = k.first { it.code == "1" }
        assertEquals(44, nes.pctOnly); assertTrue(nes.cardOnly); assertFalse(nes.hasPrice)
        assertEquals("-44% с Kaufland Card", Fmt.price(nes))
        assertEquals(44, nes.discountPct); assertTrue(nes.onPromo)
        val today = LocalDate.of(2026, 12, 18)
        assertEquals("от брошурата, с Kaufland Card, от 21.12 до 27.12", Fmt.brochure(nes, today.toString()))
        val all = Merge.merge(emptyList(), k, today)
        val r = Search.search(all, "кафе")
        assertEquals(listOf("2", "1"), r.map { it.code }) // без цена - след тези с цена
        assertEquals("2", Search.summary(r)!!.best.code) // и не е в „Най-евтино“
        assertEquals("2", Filters(sort = SortBy.PRICE).apply(r, Brands.build(all)).first().code)
        // запис/четене
        val back = Tsv.read(java.io.StringReader(java.io.StringWriter().also { Tsv.write(listOf(nes), it) }.toString())).single()
        assertEquals(44, back.pctOnly)
        // слято с КЗП: процентът се смята върху цената от КЗП
        val kzp = listOf(Item(Chain.KAUFLAND, "0001", "Nescafe 3в1", 0, 3.00, 0.0))
        val m = Merge.merge(kzp, k, today).first { it.code == "0001" }
        assertEquals(1.68, m.promo, 1e-9); assertTrue(m.hasPrice)
    }
}
