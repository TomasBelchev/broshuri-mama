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
