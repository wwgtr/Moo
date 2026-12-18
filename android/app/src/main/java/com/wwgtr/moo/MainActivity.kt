package com.wwgtr.moo

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Article
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import kotlinx.coroutines.delay

private val Bg = Color(0xFF0A0A12)
private val Surface1 = Color(0xFF14141E)
private val Card = Color(0xFF1A1A26)
private val Purple = Color(0xFF7C5CFF)
private val Amber = Color(0xFFE8B04B)
private val TextSec = Color(0xFF9B9BB0)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(
                primary = Purple, secondary = Amber, background = Bg,
                surface = Surface1, surfaceVariant = Card
            )) {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    MooApp()
                }
            }
        }
    }
}

@Composable
private fun MooApp(vm: MooViewModel = viewModel()) {
    val ui by vm.ui.collectAsState()
    val ctx = LocalContext.current
    var showLog by remember { mutableStateOf(false) }

    Box(Modifier.fillMaxSize().background(Bg)) {
        when {
            showLog -> LogScreen { showLog = false }
            ui.details != null -> DetailsScreen(ui.details!!, ui, vm)
            else -> Scaffold(
                containerColor = Bg,
                bottomBar = { BottomBar(ui.tab) { vm.selectTab(it) } }
            ) { pad ->
                Box(Modifier.padding(pad)) {
                    when (ui.tab) {
                        Tab.HOME -> HomeScreen(ui, vm)
                        Tab.SEARCH -> SearchScreen(ui, vm)
                        Tab.MYLIST -> MyListScreen(ui, vm)
                        Tab.ACCOUNT -> AccountScreen(onOpenLog = { showLog = true })
                    }
                }
            }
        }

        if (ui.resolving != null) {
            AlertDialog(onDismissRequest = {}, confirmButton = {},
                containerColor = Card,
                title = { Text("جارٍ التحضير…") },
                text = { Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(12.dp)); Text(ui.resolving!!.title, maxLines = 2)
                } })
        }
        ui.episodePicker?.let { EpisodePickerDialog(it, ui, vm) }
        ui.error?.let { err ->
            LaunchedEffect(err) { }
        }
    }

    LaunchedEffect(ui.playReady) {
        val r = ui.playReady ?: return@LaunchedEffect
        PlaybackHolder.resolved = r; PlaybackHolder.streamIndex = 0
        ctx.startActivity(Intent(ctx, PlayerActivity::class.java)); vm.clearPlay()
    }
}

/* ---------------- Bottom navigation ---------------- */
@Composable
private fun BottomBar(current: Tab, onSelect: (Tab) -> Unit) {
    NavigationBar(containerColor = Color(0xFF101019)) {
        data class N(val tab: Tab, val label: String, val icon: @Composable () -> Unit)
        val items = listOf(
            N(Tab.HOME, "الرئيسية") { Icon(Icons.Default.Home, null) },
            N(Tab.SEARCH, "بحث") { Icon(Icons.Default.Search, null) },
            N(Tab.MYLIST, "قائمتي") { Icon(Icons.Default.List, null) },
            N(Tab.ACCOUNT, "حسابي") { Icon(Icons.Default.Person, null) }
        )
        items.forEach { n ->
            NavigationBarItem(
                selected = current == n.tab, onClick = { onSelect(n.tab) },
                icon = n.icon, label = { Text(n.label) },
                colors = NavigationBarItemDefaults.colors(
                    selectedIconColor = Purple, selectedTextColor = Purple,
                    indicatorColor = Color.Transparent,
                    unselectedIconColor = TextSec, unselectedTextColor = TextSec
                )
            )
        }
    }
}

/* ---------------- Home ---------------- */
@Composable
private fun HomeScreen(ui: MooUi, vm: MooViewModel) {
    val home = ui.home
    LazyColumn(Modifier.fillMaxSize()) {
        item {
            Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.PlayArrow, null, tint = Purple, modifier = Modifier.size(28.dp))
                Spacer(Modifier.width(6.dp))
                Text("موفي", fontWeight = FontWeight.Bold, fontSize = 22.sp)
                Spacer(Modifier.weight(1f))
                IconButton(onClick = { vm.selectTab(Tab.SEARCH) }) { Icon(Icons.Default.Search, null) }
            }
        }
        if (ui.homeLoading && home.isEmpty()) {
            item { Box(Modifier.fillMaxWidth().height(300.dp), Alignment.Center) { CircularProgressIndicator() } }
        }
        if (home.isNotEmpty()) {
            item { HeroCarousel(home.take(5), onPlay = { vm.play(it) }, onInfo = { vm.openDetails(it) }) }
            item { PosterRow("الأكثر مشاهدة", home.drop(5).take(14), vm) }
            item { PosterRow("لك", home.drop(19).take(14), vm) }
            item { Spacer(Modifier.height(12.dp)) }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun HeroCarousel(items: List<SearchItem>, onPlay: (SearchItem) -> Unit, onInfo: (SearchItem) -> Unit) {
    if (items.isEmpty()) return
    val pager = rememberPagerState(pageCount = { items.size })
    LaunchedEffect(items) {
        while (true) { delay(5000); runCatching { pager.animateScrollToPage((pager.currentPage + 1) % items.size) } }
    }
    Box(Modifier.fillMaxWidth().height(460.dp)) {
        HorizontalPager(state = pager, modifier = Modifier.fillMaxSize()) { page ->
            val it = items[page]
            Box(Modifier.fillMaxSize().clickable { onInfo(it) }) {
                AsyncImage(model = it.cover, contentDescription = it.title,
                    modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(
                    0f to Color.Transparent, 0.55f to Color.Transparent, 1f to Bg)))
                Column(Modifier.align(Alignment.BottomStart).padding(16.dp).fillMaxWidth(0.9f)) {
                    Text("اختيار اليوم", color = Amber, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(4.dp))
                    Text(it.title, fontSize = 30.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(4.dp))
                    Text(listOfNotNull(it.genre, it.year).joinToString(" • "), color = TextSec)
                    Spacer(Modifier.height(12.dp))
                    Button(onClick = { onPlay(it) }, colors = ButtonDefaults.buttonColors(containerColor = Purple),
                        shape = RoundedCornerShape(30.dp)) {
                        Icon(Icons.Default.PlayArrow, null); Spacer(Modifier.width(6.dp)); Text("شاهد الآن", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
        Row(Modifier.align(Alignment.BottomCenter).padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            repeat(items.size) { i ->
                Box(Modifier.size(if (i == pager.currentPage) 10.dp else 7.dp).clip(CircleShape)
                    .background(if (i == pager.currentPage) Purple else TextSec))
            }
        }
    }
}

@Composable
private fun PosterRow(title: String, items: List<SearchItem>, vm: MooViewModel) {
    if (items.isEmpty()) return
    Column(Modifier.padding(top = 16.dp)) {
        SectionHeader(title) {}
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(items, key = { it.subjectId }) { PosterCard(it, Modifier.width(130.dp)) { vm.openDetails(it) } }
        }
    }
}

@Composable
private fun SectionHeader(title: String, onSeeAll: (() -> Unit)?) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(4.dp).height(20.dp).background(Purple, RoundedCornerShape(2.dp)))
        Spacer(Modifier.width(8.dp))
        Text(title, fontWeight = FontWeight.Bold, fontSize = 18.sp, modifier = Modifier.weight(1f))
        if (onSeeAll != null) Text("عرض الكل ›", color = Purple, modifier = Modifier.clickable { onSeeAll() })
    }
}

@Composable
private fun PosterCard(item: SearchItem, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(modifier.aspectRatio(0.66f).clip(RoundedCornerShape(12.dp)).background(Card).clickable { onClick() }) {
        if (!item.cover.isNullOrBlank())
            AsyncImage(model = item.cover, contentDescription = item.title, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.5f to Color.Transparent, 1f to Color(0xE6000000))))
        if (item.isTv) Surface(color = Purple, shape = RoundedCornerShape(6.dp),
            modifier = Modifier.align(Alignment.TopStart).padding(6.dp)) {
            Text("مسلسل", Modifier.padding(horizontal = 6.dp, vertical = 2.dp), color = Color.White, fontSize = 10.sp)
        }
        Column(Modifier.align(Alignment.BottomStart).padding(8.dp)) {
            Text(item.title, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(listOfNotNull(item.genre?.split(",")?.firstOrNull()?.trim(), item.year).joinToString(" • "),
                color = TextSec, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/* ---------------- Search / Discover ---------------- */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SearchScreen(ui: MooUi, vm: MooViewModel) {
    val cats = listOf("الكل", "أفلام", "مسلسلات", "أنمي")
    LazyColumn(Modifier.fillMaxSize()) {
        item {
            Text("اكتشف", fontWeight = FontWeight.Bold, fontSize = 24.sp,
                modifier = Modifier.fillMaxWidth().padding(16.dp), textAlign = TextAlign.Center)
            OutlinedTextField(
                value = ui.query, onValueChange = vm::setQuery, singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                leadingIcon = { Icon(Icons.Default.Search, null) },
                placeholder = { Text("ابحث عن فيلم أو مسلسل") },
                trailingIcon = { if (ui.query.isNotEmpty()) IconButton(onClick = { vm.setQuery("") }) { Icon(Icons.Default.Close, null) } },
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Search),
                keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSearch = { vm.search() }),
                shape = RoundedCornerShape(14.dp)
            )
            LazyRow(contentPadding = PaddingValues(16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(cats) { c ->
                    FilterChip(selected = ui.category == c, onClick = { vm.setCategory(c) }, label = { Text(c) },
                        colors = FilterChipDefaults.filterChipColors(selectedContainerColor = Purple, selectedLabelColor = Color.White))
                }
            }
        }
        if (ui.loading) item { Box(Modifier.fillMaxWidth().padding(24.dp), Alignment.Center) { CircularProgressIndicator() } }
        ui.error?.let { item { Text(it, color = Amber, modifier = Modifier.padding(16.dp)) } }

        val showing = if (ui.query.trim().isNotEmpty() && ui.results.isNotEmpty()) ui.results else vm.applyCategory(ui.home)
        item { SectionHeader(if (ui.results.isNotEmpty()) "النتائج" else "الأكثر رواجاً", null) }
        items(showing.chunked(2), key = { it.first().subjectId }) { pair ->
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                pair.forEach { Box(Modifier.weight(1f)) { PosterCard(it) { vm.openDetails(it) } } }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
        item { Spacer(Modifier.height(12.dp)) }
    }
}

/* ---------------- My List ---------------- */
@Composable
private fun MyListScreen(ui: MooUi, vm: MooViewModel) {
    Column(Modifier.fillMaxSize()) {
        Text("قائمتي", fontWeight = FontWeight.Bold, fontSize = 24.sp,
            modifier = Modifier.fillMaxWidth().padding(16.dp), textAlign = TextAlign.Center)
        if (ui.favorites.isEmpty())
            Box(Modifier.fillMaxSize(), Alignment.Center) { Text("لا عناصر محفوظة بعد", color = TextSec) }
        else LazyVerticalGrid(columns = GridCells.Fixed(3),
            horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(16.dp), modifier = Modifier.fillMaxSize()) {
            items(ui.favorites, key = { it.subjectId }) { PosterCard(it) { vm.openDetails(it) } }
        }
    }
}

/* ---------------- Account ---------------- */
@Composable
private fun AccountScreen(onOpenLog: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text("حسابي", fontWeight = FontWeight.Bold, fontSize = 24.sp, modifier = Modifier.padding(bottom = 20.dp))
        Box(Modifier.size(90.dp).clip(CircleShape).background(Card), Alignment.Center) {
            Icon(Icons.Default.Person, null, Modifier.size(50.dp), tint = TextSec)
        }
        Spacer(Modifier.height(10.dp))
        Text("مستخدم Moo", fontWeight = FontWeight.Bold, fontSize = 18.sp)
        Spacer(Modifier.height(24.dp))
        ListItem(headlineContent = { Text("سجل التتبّع") },
            leadingContent = { Icon(Icons.Default.Article, null) },
            colors = ListItemDefaults.colors(containerColor = Card),
            modifier = Modifier.clip(RoundedCornerShape(12.dp)).clickable { onOpenLog() })
        Spacer(Modifier.height(8.dp))
        Text("Moo v${BuildConfig.VERSION_NAME}", color = TextSec, fontSize = 12.sp, modifier = Modifier.padding(top = 16.dp))
    }
}

/* ---------------- Details ---------------- */
@Composable
private fun DetailsScreen(d: DetailsInfo, ui: MooUi, vm: MooViewModel) {
    val item = d.item
    val fav = vm.isFavorite(item.subjectId)
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Box(Modifier.fillMaxWidth().height(460.dp)) {
            AsyncImage(model = d.backdrop ?: item.cover, contentDescription = item.title,
                modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.4f to Color.Transparent, 1f to Bg)))
            // top bar
            Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                RoundIcon(Icons.Default.Share) {}
                Spacer(Modifier.width(8.dp))
                RoundIcon(if (fav) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                    tint = if (fav) Purple else Color.White) { vm.toggleFavorite(item) }
                Spacer(Modifier.weight(1f))
                RoundIcon(Icons.AutoMirrored.Filled.ArrowForward) { vm.closeDetails() }
            }
            Column(Modifier.align(Alignment.BottomStart).padding(16.dp)) {
                Text(item.title, color = Amber, fontSize = 34.sp, fontWeight = FontWeight.Bold, maxLines = 2)
                Spacer(Modifier.height(6.dp))
                Text(listOfNotNull(item.year, d.durationText, d.genre).joinToString("  •  "), color = TextSec)
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(onClick = { vm.play(item) }, modifier = Modifier.weight(1f),
                colors = ButtonDefaults.buttonColors(containerColor = Purple), shape = RoundedCornerShape(30.dp)) {
                Icon(Icons.Default.PlayArrow, null); Spacer(Modifier.width(6.dp))
                Text(if (item.isTv) "تشغيل" else "تشغيل الفيلم", fontWeight = FontWeight.Bold)
            }
            OutlinedButton(onClick = { vm.toggleFavorite(item) }, modifier = Modifier.weight(1f), shape = RoundedCornerShape(30.dp)) {
                Icon(if (fav) Icons.Default.Check else Icons.Default.Add, null); Spacer(Modifier.width(6.dp))
                Text(if (fav) "في قائمتي" else "أضف إلى قائمتي")
            }
        }
        if (!d.description.isNullOrBlank()) {
            SectionHeader("القصة", null)
            Text(d.description!!, color = Color(0xFFCFCFDA), modifier = Modifier.padding(horizontal = 16.dp), lineHeight = 22.sp)
        }
        if (d.cast.isNotEmpty()) {
            SectionHeader("أبطال العمل", null)
            LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                items(d.cast) { c ->
                    Column(Modifier.width(90.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(Modifier.size(84.dp).clip(RoundedCornerShape(12.dp)).background(Card)) {
                            if (!c.avatar.isNullOrBlank()) AsyncImage(model = c.avatar, contentDescription = c.name,
                                modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                        }
                        Text(c.name, fontSize = 12.sp, maxLines = 2, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 4.dp))
                    }
                }
            }
        }
        if (d.related.isNotEmpty()) {
            SectionHeader("قد يعجبك أيضاً", null)
            LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                items(d.related, key = { it.subjectId }) { PosterCard(it, Modifier.width(130.dp)) { vm.openDetails(it) } }
            }
        }
        if (ui.detailsLoading) Box(Modifier.fillMaxWidth().padding(24.dp), Alignment.Center) { CircularProgressIndicator() }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun RoundIcon(icon: androidx.compose.ui.graphics.vector.ImageVector, tint: Color = Color.White, onClick: () -> Unit) {
    Box(Modifier.size(42.dp).clip(CircleShape).background(Color(0x66000000)).clickable { onClick() }, Alignment.Center) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(22.dp))
    }
}

/* ---------------- Episode picker ---------------- */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EpisodePickerDialog(item: SearchItem, ui: MooUi, vm: MooViewModel) {
    var season by remember(item.subjectId) { mutableStateOf(1) }
    AlertDialog(
        onDismissRequest = { vm.cancelEpisodePicker() }, confirmButton = {},
        containerColor = Card,
        dismissButton = { TextButton(onClick = { vm.cancelEpisodePicker() }) { Text("إغلاق") } },
        title = { Text(item.title, maxLines = 2) },
        text = {
            Column(Modifier.heightIn(max = 420.dp)) {
                when {
                    ui.episodeLoading -> Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(10.dp)); Text("جارٍ جلب المواسم…") }
                    ui.episodeSeasons.isNotEmpty() -> {
                        val seasons = ui.episodeSeasons
                        val cur = seasons.firstOrNull { it.season == season } ?: seasons.first()
                        if (seasons.size > 1) {
                            Text("المواسم", fontWeight = FontWeight.Bold, color = Amber)
                            Spacer(Modifier.height(6.dp))
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                seasons.forEach { s -> FilterChip(selected = s.season == cur.season,
                                    onClick = { season = s.season }, label = { Text("موسم ${s.season}") }) }
                            }
                            Spacer(Modifier.height(14.dp))
                        }
                        Text("الحلقات · ${cur.episodes.size}", fontWeight = FontWeight.Bold, color = Amber)
                        Spacer(Modifier.height(8.dp))
                        LazyVerticalGrid(columns = GridCells.Adaptive(54.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.heightIn(max = 320.dp)) {
                            items(cur.episodes) { ep ->
                                FilledTonalButton(onClick = { vm.resolveEpisode(item, cur.season, ep) },
                                    shape = RoundedCornerShape(12.dp), contentPadding = PaddingValues(0.dp),
                                    modifier = Modifier.height(48.dp)) { Text("$ep", fontWeight = FontWeight.Bold) }
                            }
                        }
                    }
                    else -> {
                        var ep by remember(item.subjectId) { mutableStateOf(1) }
                        Text("اختر الموسم والحلقة", color = TextSec)
                        Spacer(Modifier.height(10.dp))
                        NumberStepper("الموسم", season) { season = it }
                        Spacer(Modifier.height(8.dp))
                        NumberStepper("الحلقة", ep) { ep = it }
                        Spacer(Modifier.height(12.dp))
                        Button(onClick = { vm.resolveEpisode(item, season, ep) }, modifier = Modifier.fillMaxWidth()) { Text("تشغيل") }
                    }
                }
            }
        }
    )
}

@Composable
private fun NumberStepper(label: String, value: Int, onChange: (Int) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, modifier = Modifier.weight(1f))
        OutlinedButton(onClick = { if (value > 1) onChange(value - 1) }) { Text("−") }
        Text("$value", modifier = Modifier.padding(horizontal = 16.dp), fontWeight = FontWeight.Bold)
        OutlinedButton(onClick = { onChange(value + 1) }) { Text("+") }
    }
}

/* ---------------- Log ---------------- */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LogScreen(onBack: () -> Unit) {
    val entries by OperationLog.entries.collectAsState()
    val ctx = LocalContext.current
    Scaffold(containerColor = Bg, topBar = {
        TopAppBar(title = { Text("سجل التتبّع (${entries.size})") },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = Surface1),
            actions = {
                TextButton(onClick = { ctx.startActivity(Intent.createChooser(OperationLog.exportIntent(ctx), "مشاركة")) }) { Text("مشاركة") }
                TextButton(onClick = {
                    val name = "Moo-log-${System.currentTimeMillis()}.txt"
                    val ok = CrashLogger.writeToDownloads(ctx, name, OperationLog.fullText())
                    OperationLog.add(if (ok) LogLevel.INFO else LogLevel.ERROR, if (ok) "حُفظ: Download/Moo/$name" else "فشل الحفظ")
                }) { Text("تنزيل") }
                TextButton(onClick = { OperationLog.clear() }) { Text("مسح") }
                TextButton(onClick = onBack) { Text("رجوع") }
            })
    }) { pad ->
        LazyColumn(Modifier.padding(pad).fillMaxSize().padding(horizontal = 10.dp), reverseLayout = true,
            verticalArrangement = Arrangement.spacedBy(6.dp), contentPadding = PaddingValues(vertical = 8.dp)) {
            items(entries.reversed()) { e ->
                val color = when (e.level) {
                    LogLevel.ERROR -> Color(0xFFFF8A80); LogLevel.WARN -> Color(0xFFFFD180)
                    LogLevel.REQ -> Color(0xFF9AD0FF); LogLevel.RESP -> Color(0xFF7BE0C0); LogLevel.INFO -> Color.White }
                Surface(color = Card, shape = RoundedCornerShape(8.dp)) {
                    Column(Modifier.fillMaxWidth().padding(8.dp)) {
                        Text("${e.timeStr()} · ${e.level}", fontSize = 10.sp, color = TextSec)
                        Text(e.title, color = color, fontWeight = FontWeight.SemiBold, fontFamily = FontFamily.Monospace, fontSize = 13.sp)
                        if (e.detail.isNotBlank()) Text(e.detail, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                    }
                }
            }
        }
    }
}
