package bg.broshuri.mama

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.FileProvider
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate

/**
 * Самообновяване от GitHub: проверка на releases/latest, сваляне на APK-то в кеша
 * и пускане на системния инсталатор. Всяка грешка е тиха - приложението не спира.
 */
object Updater {
    private const val CHANNEL = "updates"

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("mama", Context.MODE_PRIVATE)

    fun currentName(): String = BuildConfig.VERSION_NAME
    fun currentCode(): Int = BuildConfig.VERSION_CODE

    /** Запомнена по-нова версия (намерена при отваряне или от работника на заден план). */
    fun pending(ctx: Context): UpdateInfo? =
        UpdateInfo.decode(prefs(ctx).getString("update_info", null))?.takeIf { it.isNewerThan(currentCode(), currentName()) }

    /**
     * Проверка в GitHub. auto=true: най-много веднъж на ден. Връща по-новата версия или null.
     * Хвърля грешка само при ръчна проверка (за съобщение „няма връзка“).
     */
    fun check(ctx: Context, auto: Boolean): UpdateInfo? {
        val p = prefs(ctx)
        val today = LocalDate.now().toString()
        if (auto && p.getString("update_checked", null) == today) return pending(ctx)
        val info = try {
            fetchLatest()
        } catch (e: Exception) {
            if (auto) return pending(ctx) else throw e
        }
        p.edit().putString("update_checked", today).putString("update_info", info?.encode()).apply()
        return info?.takeIf { it.isNewerThan(currentCode(), currentName()) }
    }

    private fun fetchLatest(): UpdateInfo? {
        val c = URL(BuildConfig.UPDATE_URL).openConnection() as HttpURLConnection
        c.connectTimeout = 10_000
        c.readTimeout = 15_000
        c.setRequestProperty("User-Agent", "broshuri-mama-app")
        c.setRequestProperty("Accept", "application/vnd.github+json")
        try {
            if (c.responseCode != 200) throw IOException("GitHub върна ${c.responseCode}") // напр. 403 при лимит
            return UpdateInfo.parse(c.inputStream.use { it.readBytes().toString(Charsets.UTF_8) })
        } finally {
            c.disconnect()
        }
    }

    /** Известие от работника на заден план - веднъж за всяка нова версия. */
    fun notifyIfNew(ctx: Context) {
        val info = try { check(ctx, auto = true) } catch (_: Exception) { null } ?: return
        val p = prefs(ctx)
        if (p.getString("update_notified", null) == info.versionName) return
        p.edit().putString("update_notified", info.versionName).apply()
        if (!Notifier.canNotify(ctx)) return
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Нова версия", NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(
            ctx, 1, Intent(ctx, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_notify)
            .setContentTitle("Има нова версия на приложението")
            .setContentText("Версия ${info.versionName}. Отворете приложението, за да я инсталирате.")
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        try { NotificationManagerCompat.from(ctx).notify(2000, n) } catch (_: SecurityException) {}
    }

    /** Мобилни данни (с ограничение) ли ползваме в момента? */
    fun isMetered(ctx: Context): Boolean {
        val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: return false
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }

    private fun apkFile(ctx: Context) = File(File(ctx.cacheDir, "updates").apply { mkdirs() }, UpdateInfo.ASSET)

    /** Сваля APK-то в кеша; progress е 0..1 (или -1, ако размерът не е известен). */
    fun download(ctx: Context, info: UpdateInfo, progress: (Float) -> Unit): File {
        val out = apkFile(ctx)
        val tmp = File(out.parentFile, "part.tmp")
        var url = info.apkUrl
        var conn: HttpURLConnection? = null
        try {
            // GitHub пренасочва към друг адрес - следваме ръчно (и при смяна на домейна)
            for (hop in 0 until 5) {
                val c = URL(url).openConnection() as HttpURLConnection
                c.instanceFollowRedirects = false
                c.connectTimeout = 15_000
                c.readTimeout = 30_000
                c.setRequestProperty("User-Agent", "broshuri-mama-app")
                val code = c.responseCode
                if (code in 300..399) {
                    url = URL(URL(url), c.getHeaderField("Location")).toString()
                    c.disconnect()
                    continue
                }
                if (code != 200) { c.disconnect(); throw IOException("Изтеглянето върна $code") }
                conn = c
                break
            }
            val c = conn ?: throw IOException("Твърде много пренасочвания")
            val total = c.contentLengthLong.takeIf { it > 0 } ?: info.sizeBytes
            c.inputStream.use { inp ->
                tmp.outputStream().use { o ->
                    val buf = ByteArray(64 * 1024)
                    var done = 0L
                    while (true) {
                        val n = inp.read(buf)
                        if (n < 0) break
                        o.write(buf, 0, n)
                        done += n
                        progress(if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else -1f)
                    }
                }
            }
        } finally {
            conn?.disconnect()
        }
        verify(ctx, tmp)
        out.delete()
        if (!tmp.renameTo(out)) throw IOException("Не можах да запиша файла")
        return out
    }

    /** Проверка, че файлът е нашето приложение и е по-нова версия. */
    private fun verify(ctx: Context, f: File) {
        val pm = ctx.packageManager
        val pi = pm.getPackageArchiveInfo(f.path, 0) ?: throw IOException("Файлът не е приложение")
        if (pi.packageName != ctx.packageName) throw IOException("Друго приложение")
        val code = if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode else @Suppress("DEPRECATION") pi.versionCode.toLong()
        if (code <= currentCode()) throw IOException("Не е по-нова версия")
    }

    fun canInstall(ctx: Context) = ctx.packageManager.canRequestPackageInstalls()

    /** Екранът „Инсталиране на неизвестни приложения“ за това приложение. */
    fun unknownSourcesIntent(ctx: Context) =
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}"))

    fun downloadedApk(ctx: Context): File? = apkFile(ctx).takeIf { it.exists() && it.length() > 0 }

    /** Пуска системния инсталатор за сваления файл. */
    fun install(ctx: Context, f: File) {
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", f)
        val i = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(i)
    }
}
