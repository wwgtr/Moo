package com.wwgtr.moo

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Article
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MooTheme { MooApp() } }
    }
}

@Composable
private fun MooTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Color(0xFFE50914), secondary = Color(0xFFF5C518),
            background = Color(0xFF0B0B0F), surface = Color(0xFF15151C),
            surfaceVariant = Color(0xFF20202B)
        ), content = content
    )
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun MooApp(vm: MooViewModel = viewModel()) {
    val ui by vm.ui.collectAsState()
    val ctx = LocalContext.current
    var showLog by remember { mutableStateOf(false) }

    if (showLog) { LogScreen(onBack = { showLog = false }); return }

    Scaffold(
        topBar = { TopAppBar(
            title = { Text("Moo", fontWeight = FontWeight.Bold) },
            actions = {
                IconButton(onClick = { showLog = true }) { Icon(Icons.Default.Article, "السجل") }
            }
        ) }
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().padding(horizontal = 12.dp)) {
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = ui.query, onValueChange = vm::setQuery,
                    modifier = Modifier.weight(1f), singleLine = true,
                    placeholder = { Text("دور فلم / مسلسل…") },
                    trailingIcon = {
                        if (ui.query.isNotEmpty())
                            IconButton(onClick = { vm.setQuery("") }) { Icon(Icons.Default.Close, "مسح") }
                    },
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSearch = { vm.search() })
                )
                FilledIconButton(onClick = { vm.search() }) { Icon(Icons.Default.Search, "بحث") }
            }

            if (ui.loading || ui.homeLoading) {
                LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 4.dp))
            }
            ui.error?.let { Text(it, color = MaterialTheme.colorScheme.secondary, modifier = Modifier.padding(6.dp)) }

            when {
                // typing → suggestions
                ui.query.trim().length >= 2 && ui.results.isEmpty() && ui.suggestions.isNotEmpty() -> {
                    LazyColumn(Modifier.fillMaxSize()) {
                        items(ui.suggestions, key = { it.subjectId }) { s ->
                            ListItem(
                                headlineContent = { Text(s.title) },
                                supportingContent = { Text((if (s.isTv) "مسلسل" else "فلم") + (s.year?.let { " · $it" } ?: "")) },
                                leadingContent = { Icon(Icons.Default.Search, null) },
                                modifier = Modifier.clickable { vm.search(s.title) }
                            )
                            Divider()
                        }
                    }
                }
                // results
                ui.results.isNotEmpty() -> PosterGrid(ui.results) { vm.resolve(it) }
                // idle → history + home (lazy grid for performance)
                else -> {
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(3),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        contentPadding = PaddingValues(vertical = 8.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        if (ui.history.isNotEmpty()) {
                            item(span = { GridItemSpan(maxLineSpan) }) {
                                Column {
                                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                        Icon(Icons.Default.History, null, Modifier.size(18.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("عمليات البحث", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                                        TextButton(onClick = { vm.clearHistory() }) { Text("مسح") }
                                    }
                                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        ui.history.forEach { h ->
                                            AssistChip(onClick = { vm.search(h) }, label = { Text(h) },
                                                trailingIcon = { Icon(Icons.Default.Close, "حذف",
                                                    Modifier.size(16.dp).clickable { vm.removeHistory(h) }) })
                                        }
                                    }
                                }
                            }
                        }
                        if (ui.home.isNotEmpty()) {
                            item(span = { GridItemSpan(maxLineSpan) }) {
                                Text("شاهد اليوم", fontWeight = FontWeight.Bold, fontSize = 18.sp,
                                    color = MaterialTheme.colorScheme.secondary, modifier = Modifier.padding(top = 6.dp))
                            }
                            items(ui.home, key = { it.subjectId }) { item -> PosterCard(item) { vm.resolve(item) } }
                        }
                    }
                }
            }
        }
    }

    if (ui.resolving != null) {
        AlertDialog(onDismissRequest = {}, confirmButton = {},
            title = { Text("جارٍ التحضير…") },
            text = { Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(12.dp)); Text(ui.resolving!!.title, maxLines = 2)
            } })
    }

    ui.episodePicker?.let { item -> EpisodePickerDialog(item, ui, vm) }

    // launch the player directly; quality is chosen inside the player
    LaunchedEffect(ui.playReady) {
        val r = ui.playReady ?: return@LaunchedEffect
        PlaybackHolder.resolved = r
        PlaybackHolder.streamIndex = 0   // best quality (sorted desc); user can switch in-player
        ctx.startActivity(Intent(ctx, PlayerActivity::class.java))
        vm.clearPlay()
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun EpisodePickerDialog(item: SearchItem, ui: MooUi, vm: MooViewModel) {
    var season by remember(item.subjectId) { mutableStateOf(1) }
    AlertDialog(
        onDismissRequest = { vm.cancelEpisodePicker() },
        confirmButton = {},
        dismissButton = { TextButton(onClick = { vm.cancelEpisodePicker() }) { Text("إغلاق") } },
        title = { Text(item.title, maxLines = 2) },
        text = {
            Column(Modifier.heightIn(max = 420.dp)) {
                when {
                    ui.episodeLoading -> Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(10.dp)); Text("جارٍ جلب المواسم…")
                    }
                    ui.episodeSeasons.isNotEmpty() -> {
                        val seasons = ui.episodeSeasons
                        val cur = seasons.firstOrNull { it.season == season } ?: seasons.first()
                        if (seasons.size > 1) {
                            Text("المواسم", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.secondary)
                            Spacer(Modifier.height(6.dp))
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                seasons.forEach { s ->
                                    FilterChip(selected = s.season == cur.season,
                                        onClick = { season = s.season },
                                        label = { Text("موسم ${s.season}") })
                                }
                            }
                            Spacer(Modifier.height(14.dp))
                        }
                        Text("الحلقات · ${cur.episodes.size}", fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.secondary)
                        Spacer(Modifier.height(8.dp))
                        LazyVerticalGrid(columns = GridCells.Adaptive(54.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.heightIn(max = 320.dp)) {
                            items(cur.episodes) { ep ->
                                FilledTonalButton(
                                    onClick = { vm.resolveEpisode(item, cur.season, ep) },
                                    shape = RoundedCornerShape(12.dp),
                                    contentPadding = PaddingValues(0.dp),
                                    modifier = Modifier.height(48.dp)
                                ) { Text("$ep", fontWeight = FontWeight.Bold) }
                            }
                        }
                    }
                    else -> {
                        // fallback numeric
                        var ep by remember(item.subjectId) { mutableStateOf(1) }
                        Text("اختر الموسم والحلقة يدوياً", color = MaterialTheme.colorScheme.onSurfaceVariant)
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
private fun PosterGrid(items: List<SearchItem>, onClick: (SearchItem) -> Unit) {
    LazyVerticalGrid(
        columns = GridCells.Fixed(3),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(vertical = 8.dp)
    ) {
        items(items, key = { it.subjectId }) { item -> PosterCard(item) { onClick(item) } }
    }
}

@Composable
private fun PosterCard(item: SearchItem, onClick: () -> Unit) {
    Column(Modifier.clickable { onClick() }) {
        Box(Modifier.fillMaxWidth().aspectRatio(0.68f)
            .clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceVariant)) {
            if (!item.cover.isNullOrBlank())
                AsyncImage(model = item.cover, contentDescription = item.title,
                    modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            if (item.isTv) Surface(color = Color(0xCCE50914), modifier = Modifier.align(Alignment.TopEnd).padding(4.dp)) {
                Text("TV", Modifier.padding(horizontal = 6.dp, vertical = 2.dp), color = Color.White, fontWeight = FontWeight.Bold)
            }
        }
        Text(item.title, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
        item.year?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp) }
    }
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LogScreen(onBack: () -> Unit) {
    val entries by OperationLog.entries.collectAsState()
    val ctx = LocalContext.current
    Scaffold(
        topBar = { TopAppBar(
            title = { Text("سجل التتبّع (${entries.size})") },
            actions = {
                TextButton(onClick = { ctx.startActivity(Intent.createChooser(OperationLog.exportIntent(ctx), "مشاركة السجل")) }) { Text("مشاركة") }
                TextButton(onClick = {
                    val name = "Moo-log-${System.currentTimeMillis()}.txt"
                    val ok = CrashLogger.writeToDownloads(ctx, name, OperationLog.fullText())
                    OperationLog.add(if (ok) LogLevel.INFO else LogLevel.ERROR,
                        if (ok) "حُفظ بالتنزيلات: Download/Moo/$name" else "فشل الحفظ")
                }) { Text("تنزيل") }
                TextButton(onClick = { OperationLog.clear() }) { Text("مسح") }
                TextButton(onClick = onBack) { Text("رجوع") }
            }
        ) }
    ) { pad ->
        LazyColumn(Modifier.padding(pad).fillMaxSize().padding(horizontal = 10.dp),
            reverseLayout = true, verticalArrangement = Arrangement.spacedBy(6.dp),
            contentPadding = PaddingValues(vertical = 8.dp)) {
            items(entries.reversed()) { e ->
                val color = when (e.level) {
                    LogLevel.ERROR -> Color(0xFFFF8A80); LogLevel.WARN -> Color(0xFFFFD180)
                    LogLevel.REQ -> Color(0xFF9AD0FF); LogLevel.RESP -> Color(0xFF7BE0C0)
                    LogLevel.INFO -> MaterialTheme.colorScheme.onSurface
                }
                Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(8.dp)) {
                    Column(Modifier.fillMaxWidth().padding(8.dp)) {
                        Text("${e.timeStr()} · ${e.level}", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(e.title, color = color, fontWeight = FontWeight.SemiBold, fontFamily = FontFamily.Monospace, fontSize = 13.sp)
                        if (e.detail.isNotBlank()) Text(e.detail, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                    }
                }
            }
        }
    }
}
