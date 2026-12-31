package com.khodroyar.app.ui.screens

import android.graphics.Bitmap
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.khodroyar.app.core.text.PersianInput
import com.khodroyar.app.vision.CellBox
import com.khodroyar.app.vision.ReportCell
import com.khodroyar.app.vision.ReportField
import com.khodroyar.app.vision.ReportRead
import com.khodroyar.app.vision.ReportRowRead
import kotlinx.coroutines.launch

/**
 * 7.3.0 board 06 «بازبینی ردیف‌ها · همان فرم»: the read values sit in a table drawn like the paper sheet itself — the
 * same columns from right to left, the same row lines and the «جمع» row at the bottom. Every cell (correct ones too)
 * opens the edit sheet with the crop of that cell from the user's photo. A blank cell stays blank, never 0.
 */
private data class CellPos(val row: Int, val col: Int)

private fun ReportCell.problem(): Boolean = !readable || needsReview

private fun columnWidth(field: ReportField, header: String): Float = when (field) {
    ReportField.ROW -> 24f
    ReportField.DATE -> 66f
    ReportField.ORIGIN -> 62f
    ReportField.DESTINATION -> 78f
    ReportField.KM -> 40f
    ReportField.HOURS -> 38f
    ReportField.TIME -> 42f
    ReportField.AMOUNT -> 56f
    ReportField.SERVICE_TYPE, ReportField.DRIVER, ReportField.VEHICLE -> 56f
    ReportField.OTHER -> if ("سری" in header || "سریال" in header) 44f else 32f
}

private fun crop(page: Bitmap, box: CellBox, padX: Float, padY: Float): Bitmap? = runCatching {
    val l = ((box.left - padX).coerceIn(0f, 1f) * page.width).toInt()
    val r = ((box.right + padX).coerceIn(0f, 1f) * page.width).toInt().coerceAtMost(page.width)
    val t = ((box.top - padY).coerceIn(0f, 1f) * page.height).toInt()
    val b = ((box.bottom + padY).coerceIn(0f, 1f) * page.height).toInt().coerceAtMost(page.height)
    if (r - l < 2 || b - t < 2) null else Bitmap.createBitmap(page, l, t, r - l, b - t)
}.getOrNull()

/** Two-finger pinch read before the table's own scrolling sees the event, so zooming never fights scrolling. */
private fun Modifier.pinchZoom(onZoom: (Float) -> Unit): Modifier = pointerInput(Unit) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        do {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            if (event.changes.count { it.pressed } >= 2) {
                val zoom = event.calculateZoom()
                if (zoom != 1f) { onZoom(zoom); event.changes.forEach { it.consume() } }
            }
        } while (event.changes.any { it.pressed })
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
internal fun FormReview(
    read: ReportRead,
    page: Bitmap?,
    problemsOnly: Boolean,
    start: Boolean,
    onEdit: (Int, Int, String) -> Unit,
    onAccept: (Int, Int) -> Unit,
    onConfirmRow: (Int) -> Unit,
    onInsertBelow: (Int) -> Unit,
    onDeleteRow: (Int) -> Unit,
    onUndo: () -> Unit,
    onConfirmPage: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var selected by remember { mutableStateOf<CellPos?>(null) }
    var photoView by remember { mutableStateOf(false) }
    var onlyProblems by remember(problemsOnly) { mutableStateOf(problemsOnly) }
    var userZoom by remember { mutableFloatStateOf(1f) }
    var menuRow by remember { mutableStateOf<Int?>(null) }
    var rowPhoto by remember { mutableStateOf<ReportRowRead?>(null) }
    val listState = rememberLazyListState()

    val problems = remember(read) {
        read.rows.flatMap { r -> r.cells.mapIndexedNotNull { c, cell -> if (cell.problem()) CellPos(r.index, c) else null } }
    }
    fun cellAt(p: CellPos): ReportCell? = read.rows.firstOrNull { it.index == p.row }?.cells?.getOrNull(p.col)
    fun order(p: CellPos) = p.row * 1000 + p.col
    /** Next cell needing attention after [from] (wrapping), never [from] itself. */
    fun nextProblem(from: CellPos?): CellPos? {
        val others = problems.filter { it != from }
        if (others.isEmpty()) return null
        if (from == null) return others.first()
        return others.firstOrNull { order(it) > order(from) } ?: others.first()
    }
    fun nextCell(from: CellPos): CellPos? = nextProblem(from) ?: run {
        val flat = read.rows.flatMap { r -> r.cells.indices.map { CellPos(r.index, it) } }
        flat.getOrNull(flat.indexOf(from) + 1)
    }
    fun previousCell(from: CellPos): CellPos? {
        val flat = read.rows.flatMap { r -> r.cells.indices.map { CellPos(r.index, it) } }
        return flat.getOrNull(flat.indexOf(from) - 1)
    }
    fun open(p: CellPos?) {
        selected = p
        if (p != null) {
            val i = read.rows.indexOfFirst { it.index == p.row }
            if (i >= 0 && !photoView) scope.launch { runCatching { listState.animateScrollToItem((i - 3).coerceAtLeast(0)) } }
        }
    }
    LaunchedEffect(start) { if (start && problems.isNotEmpty()) open(nextProblem(null)) }

    val headers = read.headers
    val fields = read.rows.firstOrNull()?.cells?.map { it.field } ?: read.fields
    val columnCount = maxOf(headers.size, read.rows.maxOfOrNull { it.cells.size } ?: 0)
    val base = List(columnCount) { c -> columnWidth(fields.getOrElse(c) { ReportField.OTHER }, headers.getOrElse(c) { "" }) }
    val baseTotal = base.sum().coerceAtLeast(1f)
    val unread = read.rows.sumOf { r -> r.cells.count { !it.readable } }
    val uncertain = read.rows.sumOf { r -> r.cells.count { it.readable && it.needsReview } }
    val edited = read.rows.sumOf { r -> r.cells.count { it.edited } }

    Box(modifier.fillMaxSize().testTag("vision-form-review")) {
        Column(Modifier.fillMaxSize()) {
            // Page tab + legend + «فرم | عکس».
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Surface(shape = CircleShape, color = MaterialTheme.colorScheme.inverseSurface, contentColor = MaterialTheme.colorScheme.inverseOnSurface) {
                    Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(20.dp).clip(CircleShape).background(if (problems.isEmpty()) ReaderColors.checked else ReaderColors.uncertain),
                            contentAlignment = Alignment.Center) {
                            Text(if (problems.isEmpty()) "✓" else "${problems.size}", fontSize = 11.sp, color = Color.White, fontWeight = FontWeight.Bold)
                        }
                        Spacer(Modifier.width(6.dp))
                        Text("صفحهٔ ۱ · ${read.rows.size} ردیف", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold,
                            modifier = Modifier.testTag("vision-page-tab"))
                    }
                }
                Spacer(Modifier.weight(1f))
                FilterChip(onlyProblems, { onlyProblems = !onlyProblems }, label = { Text("مشکل‌دارها") },
                    modifier = Modifier.testTag("vision-filter-problems"))
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                CellLegend(ReaderColors.uncertain, "نامطمئن $uncertain")
                Spacer(Modifier.width(8.dp))
                CellLegend(ReaderColors.unread, "خوانده نشد $unread")
                Spacer(Modifier.width(8.dp))
                CellLegend(ReaderColors.edited, "اصلاح‌شده $edited")
                Spacer(Modifier.weight(1f))
                ReaderSegmented(listOf(false, true), photoView, { if (it) "عکس" else "فرم" }, { if (it) "vision-view-photo" else "vision-view-form" },
                    { photoView = it }, Modifier.width(132.dp), enabled = page != null || !photoView)
            }
            Spacer(Modifier.height(6.dp))
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 8.dp)
                .pinchZoom { z -> userZoom = (userZoom * z).coerceIn(1f, 4f) }) {
                val fit = (maxWidth.value / baseTotal)
                val scale = fit * userZoom
                val widths: List<Dp> = base.map { (it * scale).dp }
                val tableWidth = (baseTotal * scale).dp
                val rowHeight = (21f * scale).coerceAtLeast(18f).dp
                val font = (9.5f * scale).coerceIn(7f, 22f).sp
                if (photoView && page != null) {
                    PhotoView(page, read, problems, selected, userZoom, maxWidth) { p -> open(p) }
                } else Box(Modifier.fillMaxSize().horizontalScroll(rememberScrollState())) {
                    Column(Modifier.width(tableWidth).fillMaxHeight()
                        .background(ReaderColors.paper()).border(1.5.dp, ReaderColors.rule())) {
                        PaperHeader(read, font)
                        // Column titles, as printed.
                        Row(Modifier.fillMaxWidth().height((rowHeight.value * 1.7f).dp).background(ReaderColors.headerFill()).testTag("vision-form-headers")) {
                            for (c in 0 until columnCount) {
                                Box(Modifier.width(widths[c]).fillMaxHeight().border(0.5.dp, ReaderColors.rule()), contentAlignment = Alignment.Center) {
                                    Text(headers.getOrElse(c) { "" }.ifBlank { fields.getOrElse(c) { ReportField.OTHER }.labelFa }, fontSize = font * 0.85f,
                                        fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, color = ReaderColors.ink(), lineHeight = font,
                                        maxLines = 2, overflow = TextOverflow.Clip, modifier = Modifier.padding(horizontal = 1.dp))
                                }
                            }
                        }
                        val rows = if (onlyProblems) read.rows.filter { it.needsReview } else read.rows
                        LazyColumn(Modifier.fillMaxWidth().weight(1f), state = listState) {
                            itemsIndexed(rows, key = { _, r -> "row-${r.index}" }) { _, row ->
                                Box {
                                    Row(Modifier.fillMaxWidth().height(rowHeight).testTag("vision-row-${row.index}")
                                        .then(if (row.issue.isNotEmpty()) Modifier.background(ReaderColors.unread.copy(alpha = 0.07f)) else Modifier)) {
                                        for (c in 0 until columnCount) {
                                            val cell = row.cells.getOrNull(c)
                                            val pos = CellPos(row.index, c)
                                            FormCell(cell, widths[c], font, selected == pos,
                                                Modifier.testTag("vision-cell-${row.index}-$c"),
                                                onTap = { if (cell != null) open(pos) },
                                                onLong = { menuRow = row.index })
                                        }
                                    }
                                    DropdownMenu(expanded = menuRow == row.index, onDismissRequest = { menuRow = null }) {
                                        if (page != null && row.box != null) DropdownMenuItem(text = { Text("عکس این ردیف") },
                                            leadingIcon = { Icon(Icons.Outlined.Image, null) },
                                            onClick = { menuRow = null; rowPhoto = row }, modifier = Modifier.testTag("vision-row-photo-${row.index}"))
                                        DropdownMenuItem(text = { Text("افزودن ردیف زیر این") }, leadingIcon = { Icon(Icons.Outlined.Add, null) },
                                            onClick = { menuRow = null; onInsertBelow(row.index) }, modifier = Modifier.testTag("vision-row-insert-${row.index}"))
                                        DropdownMenuItem(text = { Text("تأیید همهٔ خانه‌های ردیف") }, leadingIcon = { Icon(Icons.Outlined.DoneAll, null) },
                                            onClick = { menuRow = null; onConfirmRow(row.index) }, modifier = Modifier.testTag("vision-row-accept-${row.index}"))
                                        DropdownMenuItem(text = { Text("حذف ردیف", color = MaterialTheme.colorScheme.error) },
                                            leadingIcon = { Icon(Icons.Outlined.DeleteOutline, null, tint = MaterialTheme.colorScheme.error) },
                                            onClick = {
                                                menuRow = null; val idx = row.index; onDeleteRow(idx)
                                                scope.launch {
                                                    if (snackbar.showSnackbar("ردیف $idx حذف شد", "برگرداندن", duration = SnackbarDuration.Short) == SnackbarResult.ActionPerformed) onUndo()
                                                }
                                            }, modifier = Modifier.testTag("vision-row-delete-${row.index}"))
                                    }
                                }
                            }
                            if (read.totals.isNotEmpty() && !onlyProblems) item(key = "totals") {
                                val checks = read.totalChecks.associateBy { it.column }
                                Row(Modifier.fillMaxWidth().height(rowHeight).background(ReaderColors.headerFill()).testTag("vision-form-totals")) {
                                    for (c in 0 until columnCount) {
                                        val check = checks[c]
                                        Box(Modifier.width(widths[c]).fillMaxHeight().border(0.5.dp, ReaderColors.rule()), contentAlignment = Alignment.Center) {
                                            val label = check?.printed.orEmpty()
                                            Text(if (c == 1 && check == null) "جمع" else label, fontSize = font, fontWeight = FontWeight.Bold, maxLines = 1,
                                                color = if (check != null && !check.matches) ReaderColors.unread else ReaderColors.ink())
                                        }
                                    }
                                }
                            }
                            item(key = "hint") {
                                Text("روی هر خانه بزنید تا اصلاح شود · نگه‌داشتن ردیف: عکس، افزودن، تأیید یا حذف · بزرگ‌نمایی با دو انگشت",
                                    fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(8.dp))
                            }
                        }
                    }
                }
            }
            // Bottom bar: next cell needing attention + confirm this page.
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(onClick = { open(nextProblem(selected)) }, enabled = problems.isNotEmpty(),
                    modifier = Modifier.testTag("vision-next-attention"), shape = RoundedCornerShape(16.dp)) {
                    if (problems.isNotEmpty()) {
                        Icon(Icons.Outlined.WarningAmber, null, Modifier.size(18.dp), tint = ReaderColors.uncertain)
                        Spacer(Modifier.width(6.dp)); Text("${problems.size} خانه · بعدی", maxLines = 1)
                    } else Text("همه بررسی شد ✓", maxLines = 1)
                }
                Button(onClick = onConfirmPage, enabled = read.rows.isNotEmpty(), modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("vision-confirm-page"),
                    shape = RoundedCornerShape(16.dp)) {
                    Icon(Icons.Outlined.Check, null); Spacer(Modifier.width(6.dp)); Text("تأیید صفحه", maxLines = 1)
                }
            }
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(bottom = 72.dp)) { data ->
            Snackbar(data, containerColor = Color(0xFF1C1F4A), contentColor = Color.White, actionColor = Color(0xFF9FB6FF))
        }
    }

    // The edit sheet of the selected cell.
    selected?.let { pos ->
        val row = read.rows.firstOrNull { it.index == pos.row }
        val cell = row?.cells?.getOrNull(pos.col)
        if (row == null || cell == null) LaunchedEffect(pos) { selected = null } else
        CellSheet(read, row, pos.col, cell, page,
            onDismiss = { selected = null },
            onPrevious = { previousCell(pos)?.let { open(it) } },
            onSave = { text ->
                val title = cell.header.ifBlank { cell.field.labelFa }
                val initial = cell.value.ifEmpty { cell.raw }
                val changed = text.trim() != initial.trim() || !cell.readable
                if (changed) onEdit(pos.row, pos.col, text.trim()) else onAccept(pos.row, pos.col)
                val next = nextCell(pos)
                open(next)
                scope.launch {
                    val msg = if (changed) "$title ردیف ${pos.row} ← ${text.trim().ifEmpty { "خالی" }} ذخیره شد" else "$title ردیف ${pos.row} تأیید شد"
                    if (snackbar.showSnackbar(msg, "برگرداندن", duration = SnackbarDuration.Short) == SnackbarResult.ActionPerformed) onUndo()
                }
            })
    }
    rowPhoto?.let { row ->
        val image = remember(row.index, page) { page?.let { p -> row.box?.let { crop(p, it.copy(left = 0f, right = 1f), 0f, 0.015f) } } }
        AlertDialog(onDismissRequest = { rowPhoto = null }, title = { Text("عکس ردیف ${row.index}") },
            text = {
                if (image != null) Image(image.asImageBitmap(), "ردیف ${row.index} در عکس برگه", Modifier.fillMaxWidth().testTag("vision-row-photo"),
                    contentScale = ContentScale.FillWidth) else Text("این ردیف در عکس پیدا نشد.")
            },
            confirmButton = { TextButton({ rowPhoto = null }) { Text("بستن") } })
    }
}

@Composable
private fun CellLegend(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(10.dp).clip(RoundedCornerShape(3.dp)).background(color.copy(alpha = 0.35f)).border(1.dp, color, RoundedCornerShape(3.dp)))
        Spacer(Modifier.width(3.dp))
        Text(label, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
    }
}

/** The ruled box above the table, as on the sheet (the reader does not read the title box; the dates come from the rows). */
@Composable
private fun PaperHeader(read: ReportRead, font: androidx.compose.ui.unit.TextUnit) {
    val dates = read.rows.mapNotNull { PersianInput.date(it.date) }
    val month = dates.minOrNull()?.let { d -> com.khodroyar.app.core.jalali.Jalali.parse(d)?.let { "${com.khodroyar.app.core.jalali.Jalali.monthName(it.month)} ماه ${it.year}" } }
    Row(Modifier.fillMaxWidth().border(0.75.dp, ReaderColors.rule()).padding(horizontal = 6.dp, vertical = 4.dp).testTag("vision-form-paper-header"),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("از: ${dates.minOrNull() ?: "—"}", fontSize = font * 0.9f, color = ReaderColors.ink(), maxLines = 1)
            Text("تا: ${dates.maxOrNull() ?: "—"}", fontSize = font * 0.9f, color = ReaderColors.ink(), maxLines = 1)
        }
        Column(Modifier.weight(1.4f), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("صورت حساب کارکرد", fontSize = font * 1.05f, fontWeight = FontWeight.Bold, color = ReaderColors.ink(), maxLines = 1)
            if (month != null) Text("در $month", fontSize = font * 0.9f, color = ReaderColors.ink(), maxLines = 1)
        }
        Column(Modifier.weight(1f), horizontalAlignment = Alignment.End) {
            Text("صفحه: ۱", fontSize = font * 0.9f, color = ReaderColors.ink(), maxLines = 1)
            Text("${read.rows.size} ردیف", fontSize = font * 0.9f, color = ReaderColors.ink(), maxLines = 1)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FormCell(cell: ReportCell?, width: Dp, font: androidx.compose.ui.unit.TextUnit, selected: Boolean, modifier: Modifier,
    onTap: () -> Unit, onLong: () -> Unit) {
    val tone = cell?.tone() ?: CellTone.PLAIN
    val primary = MaterialTheme.colorScheme.primary
    val text = when {
        cell == null -> ""
        !cell.readable -> "؟"
        else -> cell.value
    }
    val state = when (tone) {
        CellTone.UNREAD -> "خوانده نشد"; CellTone.UNCERTAIN -> "نامطمئن"; CellTone.EDITED -> "اصلاح‌شده"; CellTone.CHECKED -> "تأییدشده"; CellTone.PLAIN -> ""
    }
    Box(modifier.width(width).fillMaxHeight().background(tone.fill())
        .border(if (selected) 2.dp else 0.5.dp, if (selected) primary else ReaderColors.rule())
        .combinedClickable(onClick = onTap, onLongClick = onLong)
        .semantics { contentDescription = listOf(cell?.header.orEmpty(), text.ifEmpty { "خالی" }, state).filter { it.isNotEmpty() }.joinToString("، ") },
        contentAlignment = Alignment.Center) {
        Text(text, fontSize = if (cell?.field == ReportField.ORIGIN || cell?.field == ReportField.DESTINATION) font * 0.9f else font,
            fontWeight = if (tone == CellTone.UNREAD || cell?.field == ReportField.ORIGIN) FontWeight.Bold else FontWeight.Normal,
            color = if (tone == CellTone.UNREAD) ReaderColors.unread else ReaderColors.ink(), maxLines = 1, softWrap = false,
            overflow = TextOverflow.Clip, modifier = Modifier.padding(horizontal = 1.dp))
        if (tone == CellTone.EDITED) Box(Modifier.align(Alignment.TopStart).padding(2.dp).size(5.dp).clip(CircleShape).background(ReaderColors.edited))
    }
}

/** «عکس»: the user's own page; cells needing attention are outlined on it and open the same edit sheet. */
@Composable
private fun PhotoView(page: Bitmap, read: ReportRead, problems: List<CellPos>, selected: CellPos?, zoom: Float, maxWidth: Dp, onOpen: (CellPos) -> Unit) {
    val image = remember(page) { page.asImageBitmap() }
    val width = maxWidth * zoom
    val height = width * (page.height.toFloat() / page.width.coerceAtLeast(1))
    val boxes = remember(read, problems) {
        problems.mapNotNull { p -> read.rows.firstOrNull { it.index == p.row }?.cells?.getOrNull(p.col)?.box?.let { p to it } }
    }
    val all = remember(read) { read.rows.flatMap { r -> r.cells.mapIndexedNotNull { c, cell -> cell.box?.let { CellPos(r.index, c) to it } } } }
    val primary = MaterialTheme.colorScheme.primary
    Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).horizontalScroll(rememberScrollState()).testTag("vision-photo-view")) {
        Box(Modifier.size(width, height)) {
            Image(image, "عکس برگهٔ شما", Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
            androidx.compose.foundation.Canvas(Modifier.fillMaxSize().pointerInput(all) {
                detectTapGestures { o ->
                    val x = o.x / size.width; val y = o.y / size.height
                    all.firstOrNull { (_, b) -> x in b.left..b.right && y in b.top..b.bottom }?.let { onOpen(it.first) }
                }
            }) {
                boxes.forEach { (p, b) ->
                    val cell = read.rows.firstOrNull { it.index == p.row }?.cells?.getOrNull(p.col)
                    val color = if (cell?.readable == false) ReaderColors.unread else ReaderColors.uncertain
                    drawRect(color.copy(alpha = 0.25f), Offset(b.left * size.width, b.top * size.height),
                        Size((b.right - b.left) * size.width, (b.bottom - b.top) * size.height))
                    drawRect(color, Offset(b.left * size.width, b.top * size.height),
                        Size((b.right - b.left) * size.width, (b.bottom - b.top) * size.height), style = Stroke(2f))
                }
                selected?.let { s -> all.firstOrNull { it.first == s }?.second }?.let { b ->
                    drawRect(primary, Offset(b.left * size.width, b.top * size.height),
                        Size((b.right - b.left) * size.width, (b.bottom - b.top) * size.height), style = Stroke(4f))
                }
            }
        }
    }
}

/** Suggestions for one cell: the serial sequence of the neighbours, places/values already on this sheet, dates around it. */
private fun suggestions(read: ReportRead, row: ReportRowRead, column: Int, cell: ReportCell): List<String> {
    val at = read.rows.indexOf(row)
    fun neighbour(d: Int): String? = read.rows.getOrNull(at + d)?.cells?.getOrNull(column)?.takeIf { it.readable && it.value.isNotEmpty() }?.value
    val serial = cell.field == ReportField.OTHER && ("سری" in cell.header || "سریال" in cell.header)
    return when {
        serial || cell.field == ReportField.ROW -> {
            val prev = neighbour(-1)?.let { PersianInput.decimal(it)?.toLong() }
            val next = neighbour(1)?.let { PersianInput.decimal(it)?.toLong() }
            listOfNotNull(prev?.plus(1), next?.minus(1), prev?.plus(2)).distinct().map { it.toString() }
        }
        cell.field == ReportField.DATE -> listOfNotNull(neighbour(-1), neighbour(1)).distinct()
        else -> read.rows.mapNotNull { r -> r.cells.getOrNull(column)?.takeIf { it.readable && it.value.isNotEmpty() && !it.needsReview }?.value }
            .groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.take(6).map { it.key }
    }.filter { it != cell.value }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun CellSheet(read: ReportRead, row: ReportRowRead, column: Int, cell: ReportCell, page: Bitmap?,
    onDismiss: () -> Unit, onPrevious: () -> Unit, onSave: (String) -> Unit) {
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val title = cell.header.ifBlank { cell.field.labelFa }
    var text by remember(row.index, column) { mutableStateOf(cell.value.ifEmpty { cell.raw }) }
    val focus = remember { FocusRequester() }
    val numeric = cell.field in setOf(ReportField.KM, ReportField.HOURS, ReportField.AMOUNT, ReportField.ROW) ||
        (cell.field == ReportField.OTHER && ReportField.expectsNumber(cell.field, cell.header))
    val image = remember(row.index, column, page) {
        page?.let { p -> cell.box?.let { b -> crop(p, b, (b.right - b.left) * 1.6f, (b.bottom - b.top) * 1.2f) } }
    }
    val hint = remember(row.index, column, read) { suggestions(read, row, column, cell) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheet, modifier = Modifier.testTag("vision-cell-sheet")) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 16.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("$title · ردیف ${row.index}", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    val context = listOf(row.date, listOf(row.value(ReportField.ORIGIN), row.value(ReportField.DESTINATION)).filter { it.isNotEmpty() }.joinToString(" ← "))
                        .filter { it.isNotEmpty() }.joinToString(" · ")
                    if (context.isNotEmpty()) Text(context, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                val (label, color) = when (cell.tone()) {
                    CellTone.UNREAD -> "خوانده نشد" to ReaderColors.unread
                    CellTone.UNCERTAIN -> "نامطمئن · ${(cell.confidence * 100).toInt()}٪" to ReaderColors.uncertain
                    CellTone.EDITED -> "اصلاح‌شده" to ReaderColors.edited
                    else -> "خوانده شد ✓" to ReaderColors.checked
                }
                Surface(shape = CircleShape, color = color.copy(alpha = 0.15f), contentColor = color) {
                    Text(label, Modifier.padding(horizontal = 10.dp, vertical = 4.dp), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                }
            }
            if (cell.issue.isNotEmpty() || row.issue.isNotEmpty()) Text(listOf(cell.issue, row.issue).filter { it.isNotEmpty() }.joinToString(" · "),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            if (image != null) {
                Text("همین خانه در عکس برگهٔ شما:", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                val bmp = remember(image) { image.asImageBitmap() }
                Box(Modifier.fillMaxWidth().heightIn(max = 110.dp).clip(RoundedCornerShape(10.dp)).border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(10.dp))) {
                    Image(bmp, "خانهٔ $title ردیف ${row.index} در عکس", Modifier.fillMaxWidth().testTag("vision-cell-crop"), contentScale = ContentScale.FillWidth)
                }
            }
            OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth().focusRequester(focus).testTag("vision-cell-edit"), singleLine = true,
                textStyle = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
                shape = RoundedCornerShape(16.dp),
                keyboardOptions = KeyboardOptions(keyboardType = if (numeric) KeyboardType.Number else KeyboardType.Text),
                trailingIcon = { if (text.isNotEmpty()) IconButton({ text = "" }, Modifier.testTag("vision-cell-clear")) { Icon(Icons.Outlined.Close, "پاک کردن") } },
                supportingText = { Text("خالی بگذارید اگر خانه در برگه خالی است؛ خانهٔ خالی هرگز صفر نمی‌شود.") })
            if (hint.isNotEmpty() || !numeric) {
                Text(if (cell.field == ReportField.ORIGIN || cell.field == ReportField.DESTINATION) "مکان‌های همین برگه:" else "پیشنهاد:",
                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    hint.forEachIndexed { i, s ->
                        if (i == 0 && text != s) FilterChip(false, { text = s }, label = { Text(s) },
                            leadingIcon = { Icon(Icons.Outlined.AutoAwesome, null, Modifier.size(16.dp)) },
                            modifier = Modifier.testTag("vision-cell-suggest-$i"))
                        else FilterChip(text == s, { text = s }, label = { Text(s) }, modifier = Modifier.testTag("vision-cell-suggest-$i"))
                    }
                    if (!numeric) AssistChip({ text = ""; runCatching { focus.requestFocus() } }, label = { Text("نوشتن") },
                        leadingIcon = { Icon(Icons.Outlined.Edit, null, Modifier.size(16.dp)) })
                }
                if (cell.field == ReportField.OTHER && ("سری" in cell.header) && hint.isNotEmpty())
                    Text("پیشنهاد از ترتیب سری ردیف‌های قبل و بعد؛ تا شما تأیید نکنید چیزی ثبت نمی‌شود.", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(onPrevious, Modifier.heightIn(min = 52.dp).testTag("vision-cell-previous"), shape = RoundedCornerShape(16.dp)) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowForward, null); Spacer(Modifier.width(4.dp)); Text("قبلی")
                }
                Button({ onSave(text) }, Modifier.weight(1f).heightIn(min = 52.dp).testTag("vision-cell-save"), shape = RoundedCornerShape(16.dp)) {
                    Text("ذخیره و خانهٔ بعدی", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}
