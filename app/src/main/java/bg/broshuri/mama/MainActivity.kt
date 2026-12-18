package bg.broshuri.mama

import android.Manifest
import android.app.Application
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.AlertDialog
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.window.DialogProperties
import androidx.compose.runtime.DisposableEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import java.io.File
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.format.DateTimeFormatter

// ---------------- състояние ----------------

class MainVm(app: Application) : AndroidViewModel(app) {
    private val repo = Repo(app)
    var items by mutableStateOf<List<Item>>(emptyList()); private set
    var brands by mutableStateOf(BrandIndex(emptyMap())); private set
    var date by mutableStateOf<String?>(null); private set
    var loading by mutableStateOf(false); private set
    var message by mutableStateOf<String?>(null); private set
    var favorites by mutableStateOf(repo.favorites); private set
    var watches by mutableStateOf(repo.watches); private set
    var allowMobile by mutableStateOf(repo.allowMobile); private set
    var siteInfo by mutableStateOf(siteLines()); private set

    /** Тиха информация за офертите от сайтовете (без изскачащи грешки). */
    private fun siteLines(): List<String> {
        val today = LocalDate.now().toString()
        val lines = Repo.SITE_CHAINS.map { c ->
            val st = repo.siteStatus(c)?.split(';')
            when {
                st == null -> "${c.label}: още не са теглени"
                st[0] == "ok" -> "${c.label}: ${st.getOrNull(2) ?: "?"} оферти" + if (st.getOrNull(1) == today) " (днес)" else " (от ${st.getOrNull(1)})"
                else -> "Офертите на ${c.label} не се заредиха" + (if (repo.hasSiteFile(c)) " – показвам последните" else "")
            }
        }
        return lines + "Billa: само цените от КЗП (брошурата им е картинка)"
    }

    // ---- самообновяване ----
    var update by mutableStateOf<UpdateInfo?>(null); private set
    var downloading by mutableStateOf<Float?>(null); private set // 0..1, -1 = без размер
    var readyApk by mutableStateOf<File?>(null); private set
    var needInstallPermission by mutableStateOf(false)
    private val uprefs = app.getSharedPreferences("mama", android.content.Context.MODE_PRIVATE)

    private fun checkUpdateAuto() {
        viewModelScope.launch {
            val u = withContext(Dispatchers.IO) { runCatching { Updater.check(getApplication(), auto = true) }.getOrNull() }
            if (u != null && uprefs.getString("update_later", null) != LocalDate.now().toString()) update = u
        }
    }

    fun checkUpdateManual() {
        viewModelScope.launch {
            message = "Проверявам за нова версия…"
            val r = withContext(Dispatchers.IO) { runCatching { Updater.check(getApplication(), auto = false) } }
            message = when {
                r.isFailure -> "Няма връзка с GitHub. Опитайте пак по-късно."
                r.getOrNull() == null -> "Имате най-новата версия (${Updater.currentName()})."
                else -> { update = r.getOrNull(); null }
            }
        }
    }

    fun updateLater() {
        update = null
        uprefs.edit().putString("update_later", LocalDate.now().toString()).apply()
    }

    fun startUpdate() {
        val u = update ?: return
        update = null
        downloading = 0f
        viewModelScope.launch {
            val r = withContext(Dispatchers.IO) {
                runCatching {
                    Updater.download(getApplication(), u) { p ->
                        viewModelScope.launch(Dispatchers.Main) { downloading = p }
                    }
                }
            }
            downloading = null
            r.onSuccess { readyApk = it; installIfAllowed() }
                .onFailure { message = "Обновяването не стана. Опитайте пак по-късно." }
        }
    }

    /** Пуска инсталатора; ако Android още не позволява - показва обяснение. */
    fun installIfAllowed() {
        val f = readyApk ?: return
        if (Updater.canInstall(getApplication())) {
            needInstallPermission = false
            runCatching { Updater.install(getApplication(), f) }.onFailure { message = "Не можах да отворя инсталатора." }
            readyApk = null
        } else {
            needInstallPermission = true
        }
    }

    fun cancelInstall() { needInstallPermission = false; readyApk = null }

    init {
        RefreshWorker.schedule(app, repo.allowMobile)
        checkUpdateAuto()
        viewModelScope.launch {
            val loaded = withContext(Dispatchers.IO) { repo.load().let { it to Brands.build(it) } }
            items = loaded.first; brands = loaded.second
            date = repo.dataDate
            refresh(silent = loaded.first.isNotEmpty())
        }
    }

    fun refresh(silent: Boolean = false) {
        if (loading) return
        loading = true
        if (!silent) message = null
        viewModelScope.launch {
            try {
                val (r, bi) = withContext(Dispatchers.IO) {
                    val res = repo.refresh()
                    if (res.updated) Notifier.notifyFavorites(getApplication(), repo, res.items)
                    res to (if (res.updated || brands.size == 0) Brands.build(res.items) else brands)
                }
                items = r.items; brands = bi
                date = r.date
                siteInfo = siteLines()
                if (!silent) message = if (r.updated) "Цените са обновени." else "Имате най-новите цени."
            } catch (e: Exception) {
                if (!silent || items.isEmpty()) message = "Няма връзка. Опитайте пак по-късно."
            } finally {
                loading = false
            }
        }
    }

    fun toggleFav(i: Item) {
        favorites = if (i.key in favorites) favorites - i.key else favorites + i.key
        repo.favorites = favorites
    }

    fun addWatch(word: String, filters: Filters = Filters()) {
        val w = word.trim().lowercase()
        if (w.length < 2) return
        val watch = Watch(w, filters.copy(sort = SortBy.UNIT))
        watches = (watches.filterNot { it.id == watch.id } + watch).sortedBy { it.word }
        repo.watches = watches
        message = "Следя „$w“" + (if (filters.isEmpty) "" else " (${filters.describe(brands)})") + ". Вижте в Любими."
    }

    fun removeWatch(w: Watch) {
        watches = watches.filterNot { it.id == w.id }
        repo.watches = watches
    }

    fun setMobile(v: Boolean) {
        allowMobile = v
        repo.allowMobile = v
        RefreshWorker.schedule(getApplication(), v)
    }

    fun clearMessage() { message = null }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val startTab = intent?.getIntExtra("tab", 0) ?: 0
        setContent { MamaTheme { App(startTab) } }
    }
}

// ---------------- стил: едро, контрастно ----------------

private val Ink = Color(0xFF111111)
private val Ink2 = Color(0xFF333333)
private val Line = Color(0xFF8A8A8A)
private val Green = Color(0xFF1B5E20)
private val GreenLight = Color(0xFFE8F5E9)
private val PromoRed = Color(0xFFB71C1C)
private val Amber = Color(0xFFFFA000)

private val BigType = Typography(
    bodyLarge = TextStyle(fontSize = 22.sp, lineHeight = 30.sp),
    bodyMedium = TextStyle(fontSize = 20.sp, lineHeight = 28.sp),
    bodySmall = TextStyle(fontSize = 20.sp, lineHeight = 28.sp, color = Ink2),
    titleLarge = TextStyle(fontSize = 26.sp, lineHeight = 32.sp, fontWeight = FontWeight.Bold),
    titleMedium = TextStyle(fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold),
    labelLarge = TextStyle(fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.SemiBold),
)

@Composable
fun MamaTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = lightColorScheme(
            primary = Green, onPrimary = Color.White, background = Color.White, surface = Color.White,
            onSurface = Ink, onBackground = Ink, outline = Line,
        ),
        typography = BigType,
        content = content,
    )
}

// ---------------- рамка ----------------

@Composable
fun App(startTab: Int, vm: MainVm = viewModel()) {
    var tab by rememberSaveable { mutableIntStateOf(startTab) }
    val ctx = LocalContext.current
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= 33 && !Notifier.canNotify(ctx)) permLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
    Surface(color = Color.White, modifier = Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            TopHeader(vm)
            Box(Modifier.weight(1f).fillMaxWidth().imePadding()) {
                when (tab) {
                    0 -> SearchScreen(vm)
                    1 -> OffersScreen(vm)
                    else -> FavoritesScreen(vm)
                }
            }
            BottomBar(tab) { tab = it }
        }
    }
    UpdateDialogs(vm)
}

@Composable
fun UpdateDialogs(vm: MainVm) {
    val ctx = LocalContext.current
    // след връщане от настройките „неизвестни приложения“ - продължаваме
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME && vm.readyApk != null) vm.installIfAllowed() }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }
    vm.update?.let { u ->
        val metered = remember(u) { Updater.isMetered(ctx) }
        AlertDialog(
            onDismissRequest = { vm.updateLater() },
            title = { Text("Има нова версия ${u.versionName}", fontSize = 26.sp, fontWeight = FontWeight.Bold, color = Ink) },
            text = {
                Column {
                    Text("Обнови сега? Отнема около минута.", fontSize = 22.sp, color = Ink)
                    if (metered) {
                        Spacer(Modifier.height(8.dp))
                        val mb = String.format(java.util.Locale("bg"), "%.1f", u.sizeBytes / 1_000_000.0)
                        Text("Внимание: ще се изтеглят около $mb MB по мобилни данни.", fontSize = 20.sp, color = PromoRed)
                    }
                }
            },
            confirmButton = {
                Button(onClick = { vm.startUpdate() }, modifier = Modifier.heightIn(min = 60.dp).widthIn(min = 120.dp)) {
                    Text("Да", fontSize = 22.sp, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                OutlinedButton(onClick = { vm.updateLater() }, modifier = Modifier.heightIn(min = 60.dp), border = BorderStroke(2.dp, Green)) {
                    Text("По-късно", fontSize = 22.sp, color = Green)
                }
            },
            containerColor = Color.White,
        )
    }
    vm.downloading?.let { p ->
        AlertDialog(
            onDismissRequest = {},
            properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false),
            title = { Text("Изтеглям новата версия…", fontSize = 24.sp, fontWeight = FontWeight.Bold, color = Ink) },
            text = {
                Column {
                    if (p >= 0) {
                        LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth().height(12.dp), color = Green)
                        Spacer(Modifier.height(10.dp))
                        Text("${(p * 100).toInt()}%", fontSize = 24.sp, fontWeight = FontWeight.Bold, color = Ink)
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth().height(12.dp), color = Green)
                    }
                }
            },
            confirmButton = {},
            containerColor = Color.White,
        )
    }
    if (vm.needInstallPermission) {
        AlertDialog(
            onDismissRequest = { vm.cancelInstall() },
            title = { Text("Още една стъпка", fontSize = 26.sp, fontWeight = FontWeight.Bold, color = Ink) },
            text = {
                Text("Android трябва да позволи на „Брошури“ да инсталира новата версия. Включете „Разрешаване от този източник“ и се върнете тук.",
                    fontSize = 22.sp, lineHeight = 30.sp, color = Ink)
            },
            confirmButton = {
                Button(onClick = { runCatching { ctx.startActivity(Updater.unknownSourcesIntent(ctx)) } }, modifier = Modifier.heightIn(min = 60.dp)) {
                    Text("Отвори настройките", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                OutlinedButton(onClick = { vm.cancelInstall() }, modifier = Modifier.heightIn(min = 60.dp), border = BorderStroke(2.dp, Green)) {
                    Text("Отказ", fontSize = 20.sp, color = Green)
                }
            },
            containerColor = Color.White,
        )
    }
}

@Composable
fun TopHeader(vm: MainVm) {
    Column(Modifier.background(Green).statusBarsPadding()) {
        Row(Modifier.padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Къде е най-евтино", style = MaterialTheme.typography.titleLarge, color = Color.White)
                Text(vm.date?.let { "Цени към " + prettyDate(it) } ?: "Още няма цени", fontSize = 20.sp, color = Color.White)
            }
            IconButton(onClick = { vm.refresh() }, modifier = Modifier.size(64.dp)) {
                Icon(Icons.Filled.Refresh, "Обнови цените", tint = Color.White, modifier = Modifier.size(36.dp))
            }
        }
    }
    if (vm.loading) {
        LinearProgressIndicator(Modifier.fillMaxWidth().height(6.dp), color = Green)
        Text("Тегля новите цени…", Modifier.padding(horizontal = 16.dp, vertical = 8.dp), style = MaterialTheme.typography.bodyMedium)
    }
    vm.message?.let {
        Surface(color = Color(0xFFFFF3C4), modifier = Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 16.dp)) {
                Text(it, Modifier.weight(1f).padding(vertical = 8.dp), style = MaterialTheme.typography.bodyMedium)
                IconButton(onClick = { vm.clearMessage() }, modifier = Modifier.size(56.dp)) { Icon(Icons.Filled.Clear, "Затвори", tint = Ink) }
            }
        }
    }
}

@Composable
fun BottomBar(tab: Int, onTab: (Int) -> Unit) {
    val tabs = listOf(
        Triple("Търсене", Icons.Filled.Search, 0),
        Triple("Оферти", Icons.Filled.ShoppingCart, 1),
        Triple("Любими", Icons.Filled.Favorite, 2),
    )
    Surface(color = Color.White, shadowElevation = 8.dp) {
        Column {
            Box(Modifier.fillMaxWidth().height(1.dp).background(Line))
            Row(Modifier.navigationBarsPadding().padding(horizontal = 6.dp, vertical = 6.dp)) {
                for ((label, icon, i) in tabs) {
                    val sel = tab == i
                    Surface(
                        onClick = { onTab(i) },
                        shape = RoundedCornerShape(16.dp),
                        color = if (sel) GreenLight else Color.White,
                        border = if (sel) BorderStroke(2.dp, Green) else null,
                        modifier = Modifier.weight(1f).padding(horizontal = 4.dp).heightIn(min = 72.dp),
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center, modifier = Modifier.padding(vertical = 6.dp)) {
                            Icon(icon, null, tint = if (sel) Green else Ink2, modifier = Modifier.size(34.dp))
                            Text(label, fontSize = 20.sp, fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium, color = if (sel) Green else Ink, maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}

private fun todayIso() = LocalDate.now().toString()

private fun prettyDate(iso: String) = runCatching {
    LocalDate.parse(iso).format(DateTimeFormatter.ofPattern("dd.MM.yyyy"))
}.getOrDefault(iso)

// ---------------- общи части ----------------

@Composable
fun BigChip(text: String, selected: Boolean, onClick: () -> Unit, icon: ImageVector? = null) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(28.dp),
        color = if (selected) Green else Color.White,
        contentColor = if (selected) Color.White else Ink,
        border = BorderStroke(2.dp, if (selected) Green else Line),
        modifier = Modifier.heightIn(min = 56.dp),
    ) {
        Row(Modifier.padding(horizontal = 18.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            val ic = if (selected) Icons.Filled.Check else icon
            if (ic != null) {
                Icon(ic, null, modifier = Modifier.size(24.dp))
                Spacer(Modifier.width(6.dp))
            }
            Text(text, fontSize = 20.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium)
        }
    }
}

@Composable
fun SectionTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))
}

@Composable
fun Header(text: String) {
    Surface(color = GreenLight, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(10.dp)) {
        Text(text, style = MaterialTheme.typography.titleMedium, color = Green, modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp))
    }
}

@Composable
fun Note(text: String) {
    Text(text, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(vertical = 16.dp, horizontal = 4.dp))
}

@Composable
fun ChainLabel(c: Chain, big: Boolean = false) {
    Box(Modifier.background(Color(c.bg), RoundedCornerShape(8.dp)).padding(horizontal = 12.dp, vertical = if (big) 6.dp else 4.dp)) {
        Text(c.label, color = Color(c.fg), fontWeight = FontWeight.Bold, fontSize = if (big) 24.sp else 20.sp)
    }
}

@Composable
fun BigButton(text: String, icon: ImageVector? = null, outlined: Boolean = false, onClick: () -> Unit) {
    val mod = Modifier.fillMaxWidth().heightIn(min = 60.dp)
    val content: @Composable () -> Unit = {
        if (icon != null) { Icon(icon, null, modifier = Modifier.size(28.dp)); Spacer(Modifier.width(10.dp)) }
        Text(text, fontSize = 20.sp, fontWeight = FontWeight.Bold)
    }
    if (outlined) OutlinedButton(onClick = onClick, modifier = mod, border = BorderStroke(2.dp, Green),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = Green)) { content() }
    else Button(onClick = onClick, modifier = mod) { content() }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ItemCard(i: Item, starred: Boolean, onStar: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(if (i.onPromo) 2.dp else 1.dp, if (i.onPromo) PromoRed else Line),
        color = Color.White,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(Modifier.padding(start = 16.dp, top = 12.dp, bottom = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ChainLabel(i.chain)
                    if (i.onPromo) {
                        Spacer(Modifier.width(10.dp))
                        Box(Modifier.background(PromoRed, RoundedCornerShape(8.dp)).padding(horizontal = 10.dp, vertical = 4.dp)) {
                            Text("-${i.discountPct}%", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 20.sp)
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(i.displayName, fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.SemiBold, color = Ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(6.dp))
                FlowRow(verticalArrangement = Arrangement.Center) {
                    Text(Fmt.price(i), color = if (i.onPromo) PromoRed else Ink, fontSize = if (i.hasPrice) 30.sp else 26.sp, fontWeight = FontWeight.Bold)
                    if (i.onPromo && i.hasPrice) {
                        Spacer(Modifier.width(12.dp))
                        Text("вместо ", color = Ink2, fontSize = 20.sp, modifier = Modifier.align(Alignment.CenterVertically))
                        Text(Fmt.eur(i.price), color = Ink2, fontSize = 20.sp, textDecoration = TextDecoration.LineThrough,
                            modifier = Modifier.align(Alignment.CenterVertically))
                    }
                }
                Fmt.unit(i)?.let { Text(it, fontSize = 20.sp, color = Ink2) }
                Fmt.brochure(i, todayIso())?.let { Text(it, fontSize = 20.sp, color = Color(0xFF0D47A1), fontWeight = FontWeight.Medium) }
            }
            IconButton(onClick = onStar, modifier = Modifier.size(64.dp)) {
                Icon(Icons.Filled.Star, if (starred) "Махни от любими" else "Добави в любими",
                    tint = if (starred) Amber else Color(0xFF8A8A8A), modifier = Modifier.size(42.dp))
            }
        }
    }
}

// ---------------- Търсене ----------------

private val quickWords = listOf("олио", "захар", "кафе", "яйца", "мляко", "сирене", "кашкавал", "брашно", "ориз", "масло", "пиле", "хляб")

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SearchScreen(vm: MainVm) {
    var query by rememberSaveable { mutableStateOf("") }
    val focus = LocalFocusManager.current
    var filters by remember(query) { mutableStateOf(Filters()) }
    var moreOpen by rememberSaveable { mutableStateOf(false) }
    var allBrands by remember(query) { mutableStateOf(false) }

    val results = remember(query, vm.items) { Search.search(vm.items, query) }
    val facets = remember(results, vm.brands) { Facets.of(results, vm.brands) }
    val shown = remember(results, filters, vm.brands) { filters.apply(results, vm.brands) }
    val summary = remember(shown) { Search.summary(Search.mainGroup(shown, query)) }

    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            OutlinedTextField(
                value = query, onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth().heightIn(min = 68.dp),
                textStyle = TextStyle(fontSize = 24.sp, color = Ink),
                placeholder = { Text("Какво търсите?", fontSize = 22.sp, color = Ink2) },
                leadingIcon = { Icon(Icons.Filled.Search, null, tint = Ink, modifier = Modifier.size(32.dp)) },
                trailingIcon = {
                    if (query.isNotEmpty()) IconButton(onClick = { query = "" }, modifier = Modifier.size(60.dp)) {
                        Icon(Icons.Filled.Clear, "Изчисти търсенето", tint = Ink, modifier = Modifier.size(34.dp))
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                colors = OutlinedTextFieldDefaults.colors(unfocusedBorderColor = Ink2, focusedBorderColor = Green),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
            )
        }
        when {
            vm.items.isEmpty() -> item { Note(if (vm.loading) "Зареждам цените…" else "Още няма цени. Натиснете стрелката горе вдясно.") }
            query.isBlank() -> {
                item { SectionTitle("Натиснете продукт:") }
                item {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        quickWords.forEach { w -> BigChip(w, false, { query = w; focus.clearFocus() }) }
                    }
                }
                item { Note("Или напишете какво търсите. Ще видите цените в Lidl, Kaufland и Billa – най-евтиното е най-горе.") }
            }
            results.isEmpty() -> item { Note("Нищо не намерих за „$query“. Опитайте с друга дума.") }
            else -> {
                if (facets.types.isNotEmpty()) {
                    item { SectionTitle("Какъв вид?") }
                    item {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            facets.types.forEach { (t, _) ->
                                BigChip(t, t in filters.types, { filters = filters.copy(types = filters.types.toggle(t)) })
                            }
                        }
                    }
                }
                item {
                    val extra = filters.brands.size + filters.chains.size + (if (filters.promoOnly) 1 else 0) + (if (filters.sort != SortBy.UNIT) 1 else 0)
                    BigButton(
                        (if (moreOpen) "Скрий филтрите" else "Още филтри") + if (extra > 0) " ($extra)" else "",
                        icon = if (moreOpen) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown, outlined = true,
                    ) { moreOpen = !moreOpen }
                }
                if (moreOpen) {
                    item { SectionTitle("Магазин") }
                    item {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            facets.chains.forEach { (c, _) -> BigChip(c.label, c in filters.chains, { filters = filters.copy(chains = filters.chains.toggle(c)) }) }
                        }
                    }
                    if (facets.promoCount > 0 || filters.promoOnly) item {
                        BigChip("Само в промоция (${facets.promoCount})", filters.promoOnly, { filters = filters.copy(promoOnly = !filters.promoOnly) })
                    }
                    if (facets.brands.isNotEmpty()) {
                        item { SectionTitle("Марка") }
                        item {
                            val top = if (allBrands) facets.brands else facets.brands.take(6)
                            val list = top.map { it.first } + filters.brands.filter { b -> top.none { it.first == b } }
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                list.forEach { k -> BigChip(vm.brands.label(k), k in filters.brands, { filters = filters.copy(brands = filters.brands.toggle(k)) }) }
                                if (facets.brands.size > 6) BigChip(if (allBrands) "По-малко" else "Още марки (${facets.brands.size - 6})", false, { allBrands = !allBrands })
                            }
                        }
                    }
                    item { SectionTitle("Подреди по") }
                    item {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            SortBy.entries.forEach { s -> BigChip(s.label, filters.sort == s, { filters = filters.copy(sort = s) }) }
                        }
                    }
                }
                if (!filters.isEmpty || filters.sort != SortBy.UNIT) {
                    item { BigButton("Изчисти филтрите", Icons.Filled.Clear, outlined = true) { filters = Filters() } }
                }
                item {
                    Text(countText(shown.size), fontSize = 24.sp, fontWeight = FontWeight.Bold, color = Ink, modifier = Modifier.padding(top = 4.dp))
                }
                if (shown.isEmpty()) {
                    item { Note("Няма продукти с тези филтри. Махнете някой филтър.") }
                } else {
                    summary?.let { s -> item { SummaryCard(s) } }
                    items(shown.take(150), key = { it.key }) { i -> ItemCard(i, i.key in vm.favorites) { vm.toggleFav(i) } }
                    if (shown.size > 150) item { Note("Показвам първите 150. Изберете вид или магазин, за да видите по-малко.") }
                    item {
                        val label = if (filters.isEmpty) "Известявай ме за промоции на „${query.trim()}“"
                        else "Известявай ме за „${query.trim()}“ с тези филтри"
                        BigButton(label, Icons.Filled.Notifications, outlined = true) { vm.addWatch(query, filters) }
                    }
                }
            }
        }
    }
}

private fun <T> Set<T>.toggle(v: T): Set<T> = if (v in this) this - v else this + v

private fun countText(n: Int) = when (n) { 1 -> "1 продукт"; else -> "$n продукта" }

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SummaryCard(s: Search.Summary) {
    Surface(color = GreenLight, border = BorderStroke(2.dp, Green), shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            FlowRow(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Най-евтино: ", fontSize = 26.sp, fontWeight = FontWeight.Bold, color = Ink, modifier = Modifier.align(Alignment.CenterVertically))
                ChainLabel(s.best.chain, big = true)
            }
            Spacer(Modifier.height(8.dp))
            Text(s.best.displayName, fontSize = 22.sp, lineHeight = 28.sp, color = Ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(Fmt.eur(s.best.current), fontSize = 32.sp, fontWeight = FontWeight.Bold, color = Ink)
            if (s.byUnit) Fmt.perUnit(s.best)?.let { Text(it, fontSize = 20.sp, color = Ink2) }
            if (s.perChain.size > 1) {
                Spacer(Modifier.height(10.dp))
                Box(Modifier.fillMaxWidth().height(1.dp).background(Green))
                Spacer(Modifier.height(8.dp))
                for (i in s.perChain) {
                    val v = if (s.byUnit) (Fmt.perUnit(i) ?: Fmt.eur(i.current)).removePrefix("≈ ") else Fmt.eur(i.current)
                    Text("${i.chain.label}: от $v", fontSize = 20.sp, lineHeight = 28.sp, color = Ink)
                }
            }
        }
    }
}

// ---------------- Оферти ----------------

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
fun OffersScreen(vm: MainVm) {
    var chainIdx by rememberSaveable { mutableIntStateOf(-1) }
    val chain = Chain.entries.getOrNull(chainIdx)
    val top = remember(vm.items, chain) { Offers.top(vm.items, chain, 10) }
    val groups = remember(vm.items, chain) { Offers.byCategory(vm.items, chain) }

    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { SectionTitle("Кой магазин?") }
        item {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                BigChip("Всички", chain == null, { chainIdx = -1 })
                Chain.entries.forEach { c -> BigChip(c.label, chain == c, { chainIdx = c.ordinal }) }
            }
        }
        if (top.isEmpty()) {
            item { Note(if (vm.items.isEmpty()) "Още няма цени." else "Няма намаления в момента.") }
        } else {
            item { Header("Най-големи намаления") }
            items(top, key = { "top" + it.key }) { i -> ItemCard(i, i.key in vm.favorites) { vm.toggleFav(i) } }
            for ((cat, list) in groups) {
                stickyHeader(key = "h$cat") { Header("$cat (${list.size})") }
                items(list, key = { cat + it.key }) { i -> ItemCard(i, i.key in vm.favorites) { vm.toggleFav(i) } }
            }
        }
    }
}

// ---------------- Любими ----------------

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FavoritesScreen(vm: MainVm) {
    var word by rememberSaveable { mutableStateOf("") }
    val ctx = LocalContext.current
    var canNotify by remember { mutableStateOf(Notifier.canNotify(ctx)) }
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { canNotify = it }
    val favItems = remember(vm.items, vm.favorites) { vm.items.filter { it.key in vm.favorites }.sortedByDescending { it.discountPct } }

    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { Text("Ще ви кажа с известие, когато нещо от тук е в промоция.", style = MaterialTheme.typography.bodyLarge) }
        if (!canNotify && Build.VERSION.SDK_INT >= 33) {
            item { BigButton("Разреши известията", Icons.Filled.Notifications) { permLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) } }
        }
        item { Header("Следени думи") }
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = word, onValueChange = { word = it }, modifier = Modifier.weight(1f).heightIn(min = 64.dp),
                    placeholder = { Text("напр. кафе", fontSize = 20.sp, color = Ink2) }, singleLine = true,
                    textStyle = TextStyle(fontSize = 22.sp, color = Ink),
                    shape = RoundedCornerShape(14.dp),
                    colors = OutlinedTextFieldDefaults.colors(unfocusedBorderColor = Ink2, focusedBorderColor = Green),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { vm.addWatch(word); word = "" }),
                )
                Spacer(Modifier.width(10.dp))
                Button(onClick = { vm.addWatch(word); word = "" }, modifier = Modifier.heightIn(min = 64.dp).widthIn(min = 64.dp)) {
                    Text("Добави", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
        item {
            Text("Съвет: в Търсене изберете вид или марка и натиснете „Известявай ме…“ – така следите само това.",
                style = MaterialTheme.typography.bodySmall)
        }
        if (vm.watches.isEmpty()) item { Text("Още няма следени думи.", style = MaterialTheme.typography.bodyMedium) }
        items(vm.watches, key = { "w" + it.id }) { w -> WatchCard(w, vm) }
        item { Header("Любими продукти") }
        if (favItems.isEmpty()) {
            item { Text("Натиснете звездичката до продукт, за да го добавите тук.", style = MaterialTheme.typography.bodyMedium) }
        }
        items(favItems, key = { "f" + it.key }) { i -> ItemCard(i, true) { vm.toggleFav(i) } }
        item { Header("Настройки") }
        item {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
                Text("Обновявай и с мобилни данни", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                Switch(checked = vm.allowMobile, onCheckedChange = { vm.setMobile(it) })
            }
            Text(
                if (vm.allowMobile) "Цените се обновяват сами всеки ден (около 20 MB)." else "Цените се обновяват сами всеки ден, само по Wi-Fi.",
                style = MaterialTheme.typography.bodySmall,
            )
        }
        item { BigButton("Обнови цените сега", Icons.Filled.Refresh, outlined = true) { vm.refresh() } }
        item {
            Text("Версия на приложението: ${Updater.currentName()}", style = MaterialTheme.typography.bodyMedium)
        }
        item { BigButton("Провери за нова версия", Icons.Filled.Refresh, outlined = true) { vm.checkUpdateManual() } }
        item {
            Column {
                Text("Оферти от сайтовете на веригите:", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
                vm.siteInfo.forEach { Text("• $it", style = MaterialTheme.typography.bodySmall) }
            }
        }
        item {
            Text(
                "Цените са от „Колко струва“ на КЗП – официалните дневни цени на веригите, плюс седмичните оферти от сайтовете на Lidl и Kaufland (с надпис „от брошурата“). " +
                    "Показвам най-честата цена в страната; в отделен магазин може да е малко различна.",
                style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 12.dp),
            )
        }
    }
}

@Composable
fun WatchCard(w: Watch, vm: MainVm) {
    val promos = remember(vm.items, vm.brands, w) { w.promos(vm.items, vm.brands) }
    Surface(shape = RoundedCornerShape(14.dp), border = BorderStroke(1.dp, Line), color = Color.White, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(start = 16.dp, top = 8.dp, bottom = 12.dp, end = 4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("„${w.word}“", fontSize = 24.sp, fontWeight = FontWeight.Bold, color = Ink)
                    if (!w.filters.isEmpty) Text("Само: " + w.filters.describe(vm.brands), fontSize = 20.sp, color = Ink2)
                }
                IconButton(onClick = { vm.removeWatch(w) }, modifier = Modifier.size(60.dp)) {
                    Icon(Icons.Filled.Delete, "Спри да следиш", tint = Ink2, modifier = Modifier.size(32.dp))
                }
            }
            if (promos.isEmpty()) {
                Text("Няма промоции в момента.", fontSize = 20.sp, color = Ink2)
            } else {
                Text("В промоция: ${promos.size}", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = PromoRed)
                for (p in promos.take(3)) {
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(end = 12.dp)) {
                        ChainLabel(p.chain)
                        Spacer(Modifier.width(10.dp))
                        Text("${p.displayName}: ${Fmt.price(p)}" + if (p.hasPrice) " (-${p.discountPct}%)" else "", fontSize = 20.sp, lineHeight = 26.sp, color = Ink,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}
