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
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Article
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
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
    val scheme = darkColorScheme(
        primary = Color(0xFFE50914),
        secondary = Color(0xFFF5C518),
        background = Color(0xFF0B0B0F),
        surface = Color(0xFF15151C),
        surfaceVariant = Color(0xFF20202B)
    )
    MaterialTheme(colorScheme = scheme, content = content)
}

@OptIn(ExperimentalMaterial3Api::class)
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
                IconButton(onClick = { showLog = true }) {
                    Icon(Icons.Default.Article, contentDescription = "السجل")
                }
            }
        ) }
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().padding(horizontal = 12.dp)) {
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = ui.query,
                    onValueChange = vm::setQuery,
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                    placeholder = { Text("دور فلم / مسلسل…") }
                )
                FilledIconButton(onClick = { vm.search() }) {
                    Icon(Icons.Default.Search, contentDescription = "بحث")
                }
            }

            if (ui.loading) {
                Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            }
            ui.error?.let {
                Text(it, color = MaterialTheme.colorScheme.secondary, modifier = Modifier.padding(8.dp))
            }

            LazyVerticalGrid(
                columns = GridCells.Fixed(3),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(vertical = 8.dp)
            ) {
                items(ui.results, key = { it.subjectId }) { item ->
                    PosterCard(item) { vm.resolve(item) }
                }
            }
        }
    }

    // resolving spinner overlay
    if (ui.resolving != null) {
        AlertDialog(
            onDismissRequest = { },
            confirmButton = {},
            title = { Text("جارٍ التحضير…") },
            text = { Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(12.dp)); Text(ui.resolving!!.title, maxLines = 2)
            } }
        )
    }

    // episode picker (TV)
    ui.episodePicker?.let { item ->
        var season by remember(item.subjectId) { mutableStateOf(1) }
        var episode by remember(item.subjectId) { mutableStateOf(1) }
        AlertDialog(
            onDismissRequest = { vm.cancelEpisodePicker() },
            confirmButton = { TextButton(onClick = { vm.resolveEpisode(item, season, episode) }) { Text("تشغيل") } },
            dismissButton = { TextButton(onClick = { vm.cancelEpisodePicker() }) { Text("إلغاء") } },
            title = { Text(item.title, maxLines = 2) },
            text = {
                Column {
                    Text("هذا مسلسل — اختر الموسم والحلقة", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(12.dp))
                    NumberStepper("الموسم", season) { season = it }
                    Spacer(Modifier.height(8.dp))
                    NumberStepper("الحلقة", episode) { episode = it }
                }
            }
        )
    }

    // quality picker
    ui.playReady?.let { r ->
        AlertDialog(
            onDismissRequest = { vm.clearPlay() },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { vm.clearPlay() }) { Text("إغلاق") } },
            title = { Text(r.title, maxLines = 2) },
            text = {
                Column {
                    Text("${r.subtitles.size} ترجمة متوفّرة", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(8.dp))
                    r.streams.forEachIndexed { i, s ->
                        ListItem(
                            headlineContent = { Text(s.resolutionLabel) },
                            supportingContent = {
                                Text(buildString {
                                    append(s.format)
                                    s.sizeBytes?.let { append(" · ${it / (1024*1024)} MB") }
                                })
                            },
                            leadingContent = { Icon(Icons.Default.PlayArrow, null) },
                            modifier = Modifier.clickable {
                                PlaybackHolder.resolved = r
                                PlaybackHolder.streamIndex = i
                                vm.clearPlay()
                                ctx.startActivity(Intent(ctx, PlayerActivity::class.java))
                            }
                        )
                    }
                }
            }
        )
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
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, "رجوع") } },
            actions = {
                TextButton(onClick = {
                    ctx.startActivity(Intent.createChooser(OperationLog.exportIntent(ctx), "مشاركة السجل"))
                }) { Text("مشاركة") }
                TextButton(onClick = {
                    val name = "Moo-log-${System.currentTimeMillis()}.txt"
                    val ok = CrashLogger.writeToDownloads(ctx, name, OperationLog.fullText())
                    OperationLog.add(if (ok) LogLevel.INFO else LogLevel.ERROR,
                        if (ok) "حُفظ بالتنزيلات: Download/Moo/$name" else "فشل الحفظ بالتنزيلات")
                }) { Text("تنزيل") }
                TextButton(onClick = { OperationLog.clear() }) { Text("مسح") }
            }
        ) }
    ) { pad ->
        LazyColumn(
            Modifier.padding(pad).fillMaxSize().padding(horizontal = 10.dp),
            reverseLayout = true,
            verticalArrangement = Arrangement.spacedBy(6.dp),
            contentPadding = PaddingValues(vertical = 8.dp)
        ) {
            items(entries.reversed()) { e ->
                val color = when (e.level) {
                    LogLevel.ERROR -> Color(0xFFFF8A80)
                    LogLevel.WARN -> Color(0xFFFFD180)
                    LogLevel.REQ -> Color(0xFF9AD0FF)
                    LogLevel.RESP -> Color(0xFF7BE0C0)
                    LogLevel.INFO -> MaterialTheme.colorScheme.onSurface
                }
                Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(8.dp)) {
                    Column(Modifier.fillMaxWidth().padding(8.dp)) {
                        Text("${e.timeStr()} · ${e.level}", fontSize = androidx.compose.ui.unit.TextUnit.Unspecified,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(e.title, color = color, fontWeight = FontWeight.SemiBold, fontFamily = FontFamily.Monospace)
                        if (e.detail.isNotBlank())
                            Text(e.detail, fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurface)
                    }
                }
            }
        }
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

@Composable
private fun PosterCard(item: SearchItem, onClick: () -> Unit) {
    Column(Modifier.clickable { onClick() }) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(0.68f)
                .clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceVariant)
        ) {
            if (!item.cover.isNullOrBlank()) {
                AsyncImage(
                    model = item.cover, contentDescription = item.title,
                    modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop
                )
            }
            if (item.isTv) {
                Surface(color = Color(0xCCE50914), modifier = Modifier.align(Alignment.TopEnd).padding(4.dp)) {
                    Text("TV", Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        color = Color.White, fontWeight = FontWeight.Bold)
                }
            }
        }
        Text(item.title, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 4.dp))
        item.year?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}
