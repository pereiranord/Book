package com.pereiranord.book.ui.docs

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.SaveAlt
import androidx.compose.material.icons.outlined.TextDecrease
import androidx.compose.material.icons.outlined.TextIncrease
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.navigation.NavHostController
import com.pereiranord.book.core.docs.CsvParser
import com.pereiranord.book.core.docs.DocBlock
import com.pereiranord.book.core.docs.DocKind
import com.pereiranord.book.core.docs.DocTooLargeException
import com.pereiranord.book.core.docs.DocTypes
import com.pereiranord.book.core.docs.DocxParser
import com.pereiranord.book.core.docs.PdfDoc
import com.pereiranord.book.core.docs.SheetData
import com.pereiranord.book.core.docs.TextDecoder
import com.pereiranord.book.core.docs.XlsxParser
import com.pereiranord.book.core.docs.readUpTo
import com.pereiranord.book.core.vault.Vault
import com.pereiranord.book.core.vault.VaultItem
import com.pereiranord.book.ui.theme.BookColors
import com.pereiranord.book.ui.vault.DetailsTable
import com.pereiranord.book.ui.vault.ExportDialog
import com.pereiranord.book.ui.vault.LocalVault
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.saket.telephoto.zoomable.coil.ZoomableAsyncImage

private sealed interface DocContent {
    data object Loading : DocContent
    data class Error(val message: String) : DocContent
    data class Text(val lines: List<String>, val truncated: Boolean) : DocContent
    data class Table(val sheets: List<SheetData>) : DocContent
    data class Docx(val blocks: List<DocBlock>) : DocContent
    data class Pdf(val doc: PdfDoc) : DocContent
}

private const val TEXT_LIMIT = 5 * 1024 * 1024

private suspend fun load(context: android.content.Context, vault: Vault, item: VaultItem): DocContent = withContext(Dispatchers.IO) {
    try {
        when (DocTypes.of(item)) {
            DocKind.PDF -> DocContent.Pdf(PdfDoc.open(context, vault, item.id))
            DocKind.TEXT -> {
                val (bytes, truncated) = vault.openBlobStream(item.id).use { it.readUpTo(TEXT_LIMIT) }
                DocContent.Text(TextDecoder.decode(bytes).lines(), truncated)
            }
            DocKind.CSV -> {
                val (bytes, truncated) = vault.openBlobStream(item.id).use { it.readUpTo(TEXT_LIMIT) }
                val (rows, cut) = CsvParser.parse(TextDecoder.decode(bytes))
                DocContent.Table(listOf(SheetData(item.name, rows, truncated || cut)))
            }
            DocKind.DOCX -> DocContent.Docx(vault.openBlobStream(item.id).use { DocxParser.parse(it) })
            DocKind.XLSX -> DocContent.Table(vault.openBlobStream(item.id).use { XlsxParser.parse(it) })
            DocKind.NONE -> DocContent.Error("Este tipo de arquivo fica guardado, mas não tem visualizador interno. Exporte para abrir em outro app.")
        }
    } catch (e: DocTooLargeException) {
        DocContent.Error(e.message ?: "Documento grande demais")
    } catch (e: Exception) {
        DocContent.Error("Não foi possível abrir este documento (${e.javaClass.simpleName}).")
    }
}

/** Visualizador interno de documentos: o arquivo nunca é entregue a outro app. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DocumentViewerScreen(nav: NavHostController, itemId: String) {
    val vault = LocalVault.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val index by vault.index.collectAsState()
    val item = index.items.firstOrNull { it.id == itemId }
    var content by remember { mutableStateOf<DocContent>(DocContent.Loading) }
    var info by remember { mutableStateOf(false) }
    var export by remember { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }

    if (item == null) {
        LaunchedEffect(Unit) { nav.popBackStack() }
        return
    }
    LaunchedEffect(itemId) { content = load(context, vault, item) }
    DisposableEffect(Unit) { onDispose { (content as? DocContent.Pdf)?.doc?.close() } }

    Scaffold(
        containerColor = BookColors.Background,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = { Text(item.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { IconButton(onClick = { nav.popBackStack() }) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Voltar") } },
                actions = {
                    IconButton(onClick = { info = true }) { Icon(Icons.Outlined.Info, "Detalhes") }
                    IconButton(onClick = { export = true }) { Icon(Icons.Outlined.SaveAlt, "Exportar") }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = BookColors.Background),
            )
        },
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            when (val c = content) {
                DocContent.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                is DocContent.Error -> Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                    Text(c.message, color = BookColors.TextMuted)
                }
                is DocContent.Text -> TextView(c)
                is DocContent.Table -> TableView(c.sheets)
                is DocContent.Docx -> DocxView(c.blocks)
                is DocContent.Pdf -> PdfView(c.doc)
            }
        }
    }

    if (info) {
        ModalBottomSheet(onDismissRequest = { info = false }, containerColor = BookColors.SurfaceHigh) {
            Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 32.dp)) { DetailsTable(item) }
        }
    }
    if (export) {
        ExportDialog(vault, listOf(item), onDismiss = { export = false }) { msg ->
            export = false; scope.launch { snackbar.showSnackbar(msg) }
        }
    }
}

@Composable
private fun TextView(c: DocContent.Text) {
    var size by remember { mutableFloatStateOf(15f) }
    var mono by remember { mutableStateOf(false) }
    Column {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { size = (size - 1).coerceAtLeast(10f) }) { Icon(Icons.Outlined.TextDecrease, "Diminuir texto") }
            IconButton(onClick = { size = (size + 1).coerceAtMost(28f) }) { Icon(Icons.Outlined.TextIncrease, "Aumentar texto") }
            Text(
                if (mono) "Fonte fixa" else "Fonte normal",
                color = BookColors.BlueSoft, style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.clickable { mono = !mono }.padding(8.dp),
            )
            Spacer(Modifier.weight(1f))
            Text("${c.lines.size} linhas", style = MaterialTheme.typography.labelSmall, color = BookColors.TextMuted)
        }
        if (c.truncated) Text("Mostrando só os primeiros 5 MB.", color = BookColors.Warning, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 16.dp))
        LazyColumn(contentPadding = PaddingValues(16.dp, 4.dp, 16.dp, 48.dp)) {
            itemsIndexed(c.lines) { _, line ->
                Text(
                    line.ifEmpty { " " },
                    fontSize = size.sp, lineHeight = (size * 1.4f).sp,
                    fontFamily = if (mono) FontFamily.Monospace else FontFamily.Default,
                )
            }
        }
    }
}

@Composable
private fun TableView(sheets: List<SheetData>) {
    var tab by remember { mutableIntStateOf(0) }
    Column {
        if (sheets.size > 1) {
            ScrollableTabRow(selectedTabIndex = tab, containerColor = BookColors.Background, edgePadding = 8.dp) {
                sheets.forEachIndexed { i, s -> Tab(selected = tab == i, onClick = { tab = i }, text = { Text(s.name, maxLines = 1) }) }
            }
        }
        val sheet = sheets.getOrNull(tab)
        if (sheet == null || sheet.rows.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("Planilha vazia", color = BookColors.TextMuted) }
            return
        }
        if (sheet.truncated) Text("Planilha grande: mostrando uma parte.", color = BookColors.Warning, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(8.dp))
        val cols = sheet.rows.maxOf { it.size }.coerceAtLeast(1)
        val colW = 140.dp
        val hScroll = rememberScrollState()
        Box(Modifier.fillMaxSize().horizontalScroll(hScroll)) {
            LazyColumn(Modifier.width(colW * cols + 48.dp), contentPadding = PaddingValues(bottom = 48.dp)) {
                itemsIndexed(sheet.rows) { r, row ->
                    Row(Modifier.background(if (r % 2 == 0) BookColors.Surface else BookColors.Background)) {
                        Text("${r + 1}", style = MaterialTheme.typography.labelSmall, color = BookColors.TextMuted, modifier = Modifier.width(48.dp).padding(6.dp))
                        for (cIdx in 0 until cols) {
                            Text(
                                row.getOrNull(cIdx).orEmpty(),
                                maxLines = 3, overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = if (r == 0) FontWeight.SemiBold else FontWeight.Normal,
                                modifier = Modifier.width(colW).border(0.5.dp, BookColors.Outline).padding(6.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DocxView(blocks: List<DocBlock>) {
    if (blocks.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("Documento sem texto", color = BookColors.TextMuted) }
        return
    }
    LazyColumn(contentPadding = PaddingValues(20.dp, 8.dp, 20.dp, 48.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        itemsIndexed(blocks) { _, b ->
            when (b) {
                is DocBlock.Para -> {
                    val text: AnnotatedString = buildAnnotatedString {
                        if (b.bullet) append("•  ")
                        b.runs.forEach { r ->
                            withStyle(
                                SpanStyle(
                                    fontWeight = if (r.bold) FontWeight.Bold else null,
                                    fontStyle = if (r.italic) FontStyle.Italic else null,
                                    textDecoration = if (r.underline) TextDecoration.Underline else null,
                                ),
                            ) { append(r.text) }
                        }
                    }
                    val style = when (b.heading) {
                        1 -> MaterialTheme.typography.headlineSmall
                        2 -> MaterialTheme.typography.titleLarge
                        3 -> MaterialTheme.typography.titleMedium
                        in 4..6 -> MaterialTheme.typography.titleSmall
                        else -> MaterialTheme.typography.bodyLarge
                    }
                    if (text.isNotEmpty()) Text(text, style = style, modifier = Modifier.padding(start = if (b.bullet) 8.dp else 0.dp))
                    else Spacer(Modifier.height(4.dp))
                }
                is DocBlock.Table -> {
                    val cols = b.rows.maxOfOrNull { it.size } ?: 0
                    Box(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                        Column(Modifier.border(1.dp, BookColors.Outline)) {
                            b.rows.forEach { row ->
                                Row {
                                    for (i in 0 until cols) {
                                        Text(row.getOrNull(i).orEmpty(), style = MaterialTheme.typography.bodySmall,
                                            modifier = Modifier.width(140.dp).border(0.5.dp, BookColors.Outline).padding(6.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PdfView(doc: PdfDoc) {
    val widthPx = with(LocalDensity.current) { LocalConfiguration.current.screenWidthDp.dp.toPx() }.toInt()
    val listState = rememberLazyListState()
    var zoomPage by remember { mutableStateOf<Int?>(null) }
    val count = doc.pageCount
    Box(Modifier.fillMaxSize().background(BookColors.SurfaceHigh)) {
        LazyColumn(state = listState, contentPadding = PaddingValues(12.dp, 12.dp, 12.dp, 64.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            items(count) { page ->
                var aspect by remember(page) { mutableFloatStateOf(1.4142f) }
                var bmp by remember(page) { mutableStateOf<Bitmap?>(null) }
                LaunchedEffect(page) {
                    aspect = doc.aspect(page)
                    bmp = doc.render(page, widthPx)
                }
                Box(
                    Modifier.fillMaxWidth().aspectRatio(1f / aspect).background(Color.White, RoundedCornerShape(4.dp)).clickable { zoomPage = page },
                    contentAlignment = Alignment.Center,
                ) {
                    val b = bmp
                    if (b != null) Image(b.asImageBitmap(), "Página ${page + 1}", contentScale = ContentScale.FillWidth, modifier = Modifier.fillMaxSize())
                    else CircularProgressIndicator()
                }
            }
        }
        val current = listState.firstVisibleItemIndex + 1
        Text(
            "$current / $count",
            color = Color.White, style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.align(Alignment.BottomCenter).padding(16.dp).background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(50)).padding(horizontal = 14.dp, vertical = 6.dp),
        )
        Text("Toque numa página para ampliar", color = BookColors.TextMuted, style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.align(Alignment.TopCenter).padding(top = 2.dp))
    }

    zoomPage?.let { p ->
        Dialog(onDismissRequest = { zoomPage = null }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            var big by remember(p) { mutableStateOf<Bitmap?>(null) }
            LaunchedEffect(p) { big = doc.render(p, (widthPx * 2.5f).toInt()) }
            Box(Modifier.fillMaxSize().background(Color.Black)) {
                val b = big
                if (b != null) ZoomableAsyncImage(model = b, contentDescription = "Página ${p + 1}", modifier = Modifier.fillMaxSize())
                else CircularProgressIndicator(Modifier.align(Alignment.Center))
                IconButton(onClick = { zoomPage = null }, modifier = Modifier.statusBarsPadding().padding(8.dp)) {
                    Icon(Icons.Outlined.Close, "Fechar", tint = Color.White)
                }
                Text("Página ${p + 1}", color = Color.White, modifier = Modifier.align(Alignment.BottomCenter).padding(24.dp))
            }
        }
    }
}

