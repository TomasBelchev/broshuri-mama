package bg.broshuri.mama

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit

class Repo(ctx: Context) {
    private val app = ctx.applicationContext
    private val prefs = app.getSharedPreferences("mama", Context.MODE_PRIVATE)
    private val file = File(app.filesDir, "prices.tsv")

    /** Датата на данните, напр. 2026-12-14. */
    val dataDate: String? get() = prefs.getString("date", null)

    private fun today() = LocalDate.now(ZoneId.of("Europe/Sofia"))

    private fun readTsv(f: File): List<Item> = if (f.exists()) f.reader(Charsets.UTF_8).use { Tsv.read(it) } else emptyList()
    private fun siteFile(c: Chain) = File(app.filesDir, "offers_${c.name}.tsv")

    /** Цените на КЗП + живите оферти от сайтовете (изтеклите се скриват). */
    fun load(): List<Item> {
        val kzp = readTsv(file)
        val site = SITE_CHAINS.flatMap { readTsv(siteFile(it)) }
        return Merge.merge(kzp, site, today())
    }

    class Result(val updated: Boolean, val items: List<Item>, val date: String?)

    /**
     * 1) КЗП: търси архив по-нов от наличния (днес и до 6 дни назад).
     * 2) Сайтовете (Lidl, Kaufland): веднъж на ден, всеки поотделно - грешка в един не спира другите.
     */
    fun refresh(force: Boolean = false): Result {
        var kzpError: Exception? = null
        val kzpUpdated = try { refreshKzp() } catch (e: Exception) { kzpError = e; false }
        var siteUpdated = false
        for (c in SITE_CHAINS) siteUpdated = refreshSite(c, force) || siteUpdated
        if (kzpError != null && !file.exists()) throw kzpError
        return Result(kzpUpdated || siteUpdated, load(), dataDate)
    }

    private fun refreshKzp(): Boolean {
        val current = dataDate
        val today = today()
        var lastError: Exception? = null
        for (back in 0..6) {
            val date = today.minusDays(back.toLong()).format(DateTimeFormatter.ISO_LOCAL_DATE)
            if (current != null && date <= current) break
            try {
                val items = download(date) ?: continue
                save(items, date)
                return true
            } catch (e: Exception) {
                lastError = e
            }
        }
        if (lastError != null) throw lastError
        return false
    }

    fun hasSiteFile(c: Chain) = siteFile(c).exists()

    /** Състояние на офертите от сайта: "ok;дата;брой" или "fail;дата". */
    fun siteStatus(c: Chain): String? = prefs.getString("site_${c.name}", null)

    /**
     * Кога да теглим пак офертите: всеки нов ден, след 12 часа, а в деня на новата седмица
     * (Lidl - понеделник, Kaufland - четвъртък) и след 3 часа - сайтът сменя офертите през деня.
     */
    private fun siteDue(c: Chain, today: String): Boolean {
        val p = siteStatus(c)?.split(';') ?: return true
        if (p[0] != "ok" || p.getOrNull(1) != today) return true
        val age = System.currentTimeMillis() - (p.getOrNull(3)?.toLongOrNull() ?: 0L)
        val weekStart = if (c == Chain.LIDL) java.time.DayOfWeek.MONDAY else java.time.DayOfWeek.THURSDAY
        val hours = if (today().dayOfWeek == weekStart) 3 else 12
        return age > hours * 3_600_000L
    }

    private fun refreshSite(c: Chain, force: Boolean): Boolean {
        val today = today().toString()
        if (!force && !siteDue(c, today)) return false
        return try {
            val items = when (c) {
                Chain.LIDL -> fetchLidl()
                Chain.KAUFLAND -> Sites.parseKaufland(get(Sites.KAUFLAND_URL))
                else -> return false
            }
            if (items.isEmpty()) throw IOException("празно")
            val tmp = File(app.filesDir, "offers.tmp")
            tmp.writer(Charsets.UTF_8).use { Tsv.write(items, it) }
            val f = siteFile(c)
            if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
            prefs.edit().putString("site_${c.name}", "ok;$today;${items.size};${System.currentTimeMillis()}").apply()
            true
        } catch (e: Exception) {
            prefs.edit().putString("site_${c.name}", "fail;$today").apply()
            false
        }
    }

    private fun fetchLidl(): List<Item> {
        val today = today()
        val out = ArrayList<Item>()
        var offset = 0
        for (page in 0 until 12) {
            val p = Sites.parseLidl(get(Sites.LIDL_URL + offset), today)
            out += p.items
            offset += 60
            if (p.rawCount == 0 || offset >= p.numFound) break
        }
        return out.distinctBy { it.code }
    }

    private fun get(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 20_000
        c.readTimeout = 60_000
        c.setRequestProperty("User-Agent", UA)
        c.setRequestProperty("Accept-Language", "bg-BG,bg;q=0.9")
        try {
            if (c.responseCode != 200) throw IOException("Сървърът върна ${c.responseCode}")
            return c.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
        } finally {
            c.disconnect()
        }
    }

    companion object {
        val SITE_CHAINS = listOf(Chain.LIDL, Chain.KAUFLAND)
        const val UA = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0 Mobile Safari/537.36"
    }

    private fun download(date: String): List<Item>? {
        val c = URL("https://kolkostruva.bg/opendata_files/$date.zip").openConnection() as HttpURLConnection
        c.connectTimeout = 20_000
        c.readTimeout = 60_000
        c.setRequestProperty("User-Agent", UA)
        try {
            val code = c.responseCode
            if (code == 404) return null
            if (code != 200) throw IOException("Сървърът върна $code")
            val type = c.contentType.orEmpty()
            if (type.contains("html")) return null
            return c.inputStream.use { KzpParser.parseZip(it) }
        } finally {
            c.disconnect()
        }
    }

    private fun save(items: List<Item>, date: String) {
        val tmp = File(app.filesDir, "prices.tmp")
        tmp.writer(Charsets.UTF_8).use { Tsv.write(items, it) }
        if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
        prefs.edit().putString("date", date).apply()
    }

    // ---- любими и настройки ----
    var favorites: Set<String>
        get() = prefs.getStringSet("fav", emptySet())!!.toSet()
        set(v) = prefs.edit().putStringSet("fav", v).apply()

    /** Следени думи с филтри (в v1 - само думи; четат се без филтри). */
    var watches: List<Watch>
        get() = prefs.getStringSet("kw", emptySet())!!.map { Watch.decode(it) }.sortedBy { it.word }
        set(v) = prefs.edit().putStringSet("kw", v.map { it.encode() }.toSet()).apply()

    var allowMobile: Boolean
        get() = prefs.getBoolean("mobile", false)
        set(v) = prefs.edit().putBoolean("mobile", v).apply()

    var notified: Set<String>
        get() = prefs.getStringSet("notified", emptySet())!!.toSet()
        set(v) = prefs.edit().putStringSet("notified", v).apply()
}

object Notifier {
    private const val CHANNEL = "promos"

    private fun until(i: Item) = i.validTo?.let { " до " + it.substring(8, 10) + "." + it.substring(5, 7) } ?: ""

    fun canNotify(ctx: Context) = Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    /** Известие за любим продукт или следена дума в промоция; всяка промоция се съобщава само веднъж. */
    fun notifyFavorites(ctx: Context, repo: Repo, items: List<Item>) {
        val fav = repo.favorites
        val msgs = LinkedHashMap<String, String>() // ключ -> текст
        for (i in items) {
            if (i.onPromo && i.key in fav) {
                msgs["${i.key}|${i.promo}"] = "${i.displayName} е в промоция в ${i.chain.label}: ${Fmt.price(i)}" + (if (i.pctOnly > 0) "" else " (-${i.discountPct}%)") + until(i)
            }
        }
        val watches = repo.watches
        val bi = if (watches.isEmpty()) null else Brands.build(items)
        for (w in watches) {
            val promos = w.promos(items, bi!!)
            if (promos.isEmpty()) continue
            val best = promos.first()
            val more = if (promos.size > 1) " и още ${promos.size - 1}" else ""
            val what = if (w.filters.isEmpty) "„${w.word}“" else "„${w.word}“ (${w.filters.describe(bi)})"
            msgs["kw|${w.id.hashCode()}|${best.key}|${best.promo}"] =
                "$what: ${best.displayName} в ${best.chain.label}: ${Fmt.price(best)}${if (best.pctOnly > 0) "" else " (-${best.discountPct}%)"}${until(best)}$more"
        }
        val old = repo.notified
        repo.notified = msgs.keys // спрелите промоции отпадат, за да се съобщят пак, ако се върнат
        val fresh = msgs.filterKeys { it !in old }
        if (fresh.isEmpty() || !canNotify(ctx)) return

        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Промоции на любими", NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(
            ctx, 0, Intent(ctx, MainActivity::class.java).putExtra("tab", 2),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        try {
            fresh.values.take(6).forEachIndexed { idx, text ->
                val n = NotificationCompat.Builder(ctx, CHANNEL)
                    .setSmallIcon(R.drawable.ic_notify)
                    .setContentTitle("Промоция")
                    .setContentText(text)
                    .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                    .setContentIntent(open)
                    .setAutoCancel(true)
                    .build()
                NotificationManagerCompat.from(ctx).notify(1000 + idx, n)
            }
        } catch (_: SecurityException) {
        }
    }
}

class RefreshWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val repo = Repo(applicationContext)
        runCatching { Updater.notifyIfNew(applicationContext) } // тихо: малка заявка, при грешка нищо
        try {
            val r = repo.refresh()
            if (r.updated) Notifier.notifyFavorites(applicationContext, repo, r.items)
            Result.success()
        } catch (e: Exception) {
            if (runAttemptCount < 3) Result.retry() else Result.failure()
        }
    }

    companion object {
        fun schedule(ctx: Context, allowMobile: Boolean) {
            val c = Constraints.Builder()
                .setRequiredNetworkType(if (allowMobile) NetworkType.CONNECTED else NetworkType.UNMETERED)
                .build()
            val req = PeriodicWorkRequestBuilder<RefreshWorker>(12, TimeUnit.HOURS).setConstraints(c)
                .setInitialDelay(6, TimeUnit.HOURS).build() // при отваряне приложението обновява само
            WorkManager.getInstance(ctx).enqueueUniquePeriodicWork("refresh", ExistingPeriodicWorkPolicy.UPDATE, req)
        }
    }
}
