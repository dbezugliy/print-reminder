package com.printreminder.app.ui

import android.graphics.Bitmap
import android.graphics.Paint
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.printreminder.app.Fonts
import com.printreminder.app.R
import com.printreminder.app.Screen
import com.printreminder.app.Vm
import com.printreminder.app.core.*
import kotlinx.coroutines.delay
import java.time.LocalTime

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Root(vm: Vm) {
    val state by vm.state.collectAsState()
    AppTheme(state.settings) {
        val typing = WindowInsets.isImeVisible
        BackHandler(vm.screen != Screen.HOME) { if (vm.focused != null) vm.focused = null else vm.screen = Screen.HOME }
        val route = Route(vm.screen, vm.focused?.takeIf { id -> vm.screen == Screen.BACKLOG && state.tickets.any { it.id == id } })
        Box(Modifier.fillMaxSize().board()) {
            Column(Modifier.fillMaxSize().imePadding()) {
                // Focusable, so focus rests here instead of jumping into a text field and opening the keyboard.
                Box(Modifier.weight(1f).fillMaxWidth().focusable()) {
                    val inset = Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                    val page: @Composable (Route) -> Unit = { r ->
                        Box(inset.fillMaxSize()) {
                            when (r.screen) {
                                Screen.HOME -> Home(vm, typing)
                                Screen.BACKLOG -> state.tickets.find { it.id == r.ticket }?.let { Detail(vm, it) } ?: Backlog(vm, state)
                                Screen.PRINTER -> PrinterScreen(vm, state.settings)
                                Screen.CALENDAR -> CalendarScreen(vm, state)
                                Screen.SETTINGS -> SettingsScreen(vm, state.settings)
                            }
                        }
                    }
                    if (LocalP5.current) P5Stage(route, Modifier.fillMaxSize(), page) else page(route)
                    NoticeBar(vm, inset.align(Alignment.TopCenter))
                }
                if (!typing) NavBar(vm)
            }
            vm.preview?.let { Preview(it) { vm.preview = null } }
        }
    }
}

/** The page background: plain color or cork. */
@Composable
private fun Modifier.board(): Modifier {
    if (LocalP5.current) return background(Color(0xFF0A0A0A))
    if (!LocalCork.current) return background(MaterialTheme.colorScheme.background)
    val tile = androidx.compose.ui.graphics.ImageBitmap.imageResource(R.drawable.cork)
    return background(remember(tile) { ShaderBrush(ImageShader(tile, TileMode.Repeated, TileMode.Repeated)) })
}

@Composable
private fun NoticeBar(vm: Vm, modifier: Modifier) {
    val n = vm.notice ?: return
    LaunchedEffect(n) { delay(if (n.action != null) 8_000 else 4_000); if (vm.notice === n) vm.notice = null }
    val c = MaterialTheme.colorScheme
    val look = if (LocalP5.current) key(n) { Modifier.arrive(always = true).jag(Color.White, Color.Black, n.text.hashCode(), rimWidth = 4.dp) } else Modifier.background(c.onSurface)
    Row(modifier.fillMaxWidth().padding(8.dp).then(look).clickable { vm.notice = null }.padding(start = 14.dp).defaultMinSize(minHeight = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(n.text, Modifier.weight(1f).padding(vertical = 10.dp), color = c.surfaceContainer)
        if (n.action != null) PlainButton(n.action, color = c.surfaceContainer) { vm.notice = null; n.run() }
    }
}

@Composable
private fun NavBar(vm: Vm) {
    val link by vm.link.collectAsState()
    val cal by vm.calLink.collectAsState()
    val front = onBarColor
    val p5 = LocalP5.current
    val accent = if (p5) Color.Black else if (LocalCork.current) front else MaterialTheme.colorScheme.primary
    val wiggle = beat(170, p5)
    val turn = beat(110, p5)

    @Composable
    fun RowScope.tab(s: Screen, label: String, icon: Painter, mark: Mark? = null, status: String = "") {
        val on = vm.screen == s
        Column(Modifier.weight(1f).fillMaxHeight().clickable(role = Role.Tab) { vm.focused = null; vm.screen = s }
            .semantics { contentDescription = if (status.isEmpty()) label else "$label: $status" }
            .drawBehind {
                if (!on) return@drawBehind
                if (!p5) return@drawBehind drawRect(accent, size = size.copy(height = 3.dp.toPx()))
                // A white scrap of paper that never quite sits still.
                val j = wiggle.value % 3; val u = 1.dp.toPx(); val w = size.width; val h = size.height
                drawPath(androidx.compose.ui.graphics.Path().apply {
                    moveTo((1 + j) * u, (9 - 2 * j) * u); lineTo(w - 3 * u, (1 + 3 * j) * u); lineTo(w - (5 - 2 * j) * u, h - (5 - j) * u); lineTo((5 - j) * u, h - (1 + 2 * j) * u); close()
                }, Color.White)
            }, Arrangement.Center, Alignment.CenterHorizontally) {
            Box(Modifier.width(44.dp), Alignment.Center) {
                Icon(icon, null, tint = if (on) accent else front.copy(alpha = 0.75f))
                if (mark != null) StatusMark(mark, Modifier.align(Alignment.TopEnd).offset(y = (-4).dp))
            }
            Text(label, color = if (on) accent else front.copy(alpha = 0.75f), style = MaterialTheme.typography.labelMedium, maxLines = 1)
        }
    }
    Row(Modifier.fillMaxWidth().background(barColor).navigationBarsPadding().height(64.dp), verticalAlignment = Alignment.CenterVertically) {
        tab(Screen.BACKLOG, "Backlog", rememberVectorPainter(Icons.AutoMirrored.Filled.List))
        tab(Screen.PRINTER, "Printer", painterResource(R.drawable.ic_print), link.mark(), link.text)
        Box(Modifier.weight(1f), Alignment.Center) {
            Box(Modifier.size(52.dp).then(if (p5) Modifier.starButton { turn.value * 1.5f } else Modifier.background(MaterialTheme.colorScheme.primary)).clickable(role = Role.Button) { vm.focused = null; vm.screen = Screen.HOME }, Alignment.Center) {
                Icon(Icons.Filled.Add, "New ticket", tint = MaterialTheme.colorScheme.onPrimary)
            }
        }
        tab(Screen.CALENDAR, "Calendar", rememberVectorPainter(Icons.Filled.DateRange), cal.mark(), cal.text)
        tab(Screen.SETTINGS, "Settings", rememberVectorPainter(Icons.Filled.Settings))
    }
}

/** Just the ticket on a dimmed screen. */
@Composable
private fun Preview(bmp: Bitmap, close: () -> Unit) {
    BackHandler { close() }
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.8f)).clickable(remember { MutableInteractionSource() }, null, onClick = close).safeDrawingPadding(), Alignment.Center) {
        Column(Modifier.padding(horizontal = 12.dp).spinIn(), horizontalAlignment = Alignment.End) {
            IconBtn(close) { Icon(Icons.Filled.Close, "Close preview", Modifier.size(28.dp), tint = Color.White) }
            Column(Modifier.weight(1f, false).verticalScroll(rememberScrollState())) {
                // Taps on the ticket itself don't close it.
                Image(bmp.asImageBitmap(), "Ticket preview", Modifier.fillMaxWidth().clickable(remember { MutableInteractionSource() }, null) {}, contentScale = ContentScale.FillWidth)
            }
        }
    }
}

// --- home ---

@Composable
private fun Home(vm: Vm, typing: Boolean) {
    val d = vm.draft
    var pickDate by remember { mutableStateOf(false) }
    var pickTime by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 8.dp), Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val title = if (d.editing != null) "Edit ticket" else "New ticket"
            if (LocalP5.current) Ransom(title, Modifier.weight(1f).padding(end = 10.dp), 44.dp) else Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
            PriorityPicker(d.priority) { vm.draft = vm.draft.copy(priority = it) }
        }
        NoteField(vm, Modifier.fillMaxWidth().weight(1f).arrive())
        Field(d.sender, { vm.draft = d.copy(sender = it) }, "Sender (optional)", Modifier.fillMaxWidth().arrive(),
            KeyboardOptions(KeyboardCapitalization.Words, imeAction = ImeAction.Done), KeyboardActions(onDone = { focus.clearFocus() }))
        // While typing, the keyboard needs this space; the options come back when it closes.
        if (!typing) {
            Row(Modifier.arrive(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                SideButton(d.date?.format(DATE_FMT) ?: "Set a date", Modifier.weight(1.3f), icon = Icons.Filled.DateRange) { pickDate = true }
                if (d.date != null) {
                    SideButton(d.time?.format(TIME_FMT) ?: "All day", Modifier.weight(1f)) { pickTime = true }
                    IconBtn({ vm.draft = if (d.time != null) d.copy(time = null, offsets = listOf(0)) else d.copy(date = null, offsets = listOf(0)) }) {
                        Icon(Icons.Filled.Close, if (d.time != null) "Remove time" else "Remove date")
                    }
                }
            }
            if (d.date != null) OffsetChips(d.offsets, d.time == null) { vm.draft = vm.draft.copy(offsets = it) }
        }
        Row(Modifier.arrive(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val m = Modifier.weight(1f).height(52.dp)
            SideButton("Preview", m) { focus.clearFocus(); vm.showPreview() }
            if (d.editing != null) {
                SideButton("Cancel", m) { focus.clearFocus(); vm.cancelEdit() }
                MainButton("Update", m) { focus.clearFocus(); vm.save("Updated") }
            } else {
                if (d.date == null) SideButton("Save", m) { focus.clearFocus(); vm.save("Saved to backlog") }
                MainButton(if (d.date == null) "Print" else "Schedule print", m) { focus.clearFocus(); vm.submit() }
            }
        }
    }
    if (pickDate) PickDate(d.date, { pickDate = false }) { vm.draft = vm.draft.copy(date = it) }
    if (pickTime) PickTime(d.time ?: LocalTime.of(9, 0), { pickTime = false }) { t ->
        vm.draft = vm.draft.let { it.copy(time = t, offsets = if (it.time == null) listOf(0) else it.offsets) }
    }
}

/** The asterisks that print at the top of the ticket. Tapping the current one again clears the priority. */
@Composable
private fun PriorityPicker(value: Int, set: (Int) -> Unit) = Row {
    (1..3).forEach { i ->
        IconBtn({ set(if (value == i) 0 else i) }) {
            Asterisk(32.dp, if (i <= value) priorityColor else LocalContentColor.current.copy(alpha = 0.28f),
                Modifier.semantics { contentDescription = "Priority $i${if (i <= value) ", on" else ""}" })
        }
    }
}

/** Drawn from the ticket font's own outline, so it looks as printed and sits exactly in the middle. */
@Composable
private fun Asterisk(size: Dp, color: Color, modifier: Modifier = Modifier) {
    val c = LocalContext.current
    val shape = remember { android.graphics.Path().also { Paint().apply { typeface = Fonts.load(c, Fonts.TICKET); textSize = 1000f }.getTextPath("*", 0, 1, 0f, 0f, it) } }
    Canvas(modifier.size(size)) {
        val b = android.graphics.RectF().also { shape.computeBounds(it, true) }
        val k = this.size.minDimension * 0.8f / maxOf(b.width(), b.height())
        val m = android.graphics.Matrix().apply { setTranslate(-b.centerX(), -b.centerY()); postScale(k, k); postTranslate(center.x, center.y) }
        drawPath(android.graphics.Path(shape).apply { transform(m) }.asComposePath(), color)
    }
}

private val priorityColor @Composable get() = if (LocalP5.current) Color.White else if (LocalCork.current) MaterialTheme.colorScheme.primary else Color(0xFFFFC83D)

/** The note, with the microphone in its corner. On the cork board it is a sheet of ruled paper. */
@Composable
private fun NoteField(vm: Vm, modifier: Modifier) {
    val cork = LocalCork.current
    val c = MaterialTheme.colorScheme
    val note = vm.draft.note
    // White like a calling card on the Persona 5 look, so its text is dark.
    val p5 = LocalP5.current
    val ink = if (p5) Color(0xFF0A0A0A) else c.onSurface
    // Keeps the cursor at the end when the text is replaced from outside, such as by voice.
    var value by remember { mutableStateOf(TextFieldValue(note, TextRange(note.length))) }
    if (value.text != note) value = TextFieldValue(note, TextRange(note.length))
    var before by remember { mutableStateOf("") }
    val voice = rememberVoice({ before = vm.draft.note.trimEnd() }, { t -> vm.draft = vm.draft.copy(note = if (before.isEmpty()) t.replaceFirstChar(Char::uppercase) else "$before $t") }, { vm.message = it })
    val style = MaterialTheme.typography.titleLarge.copy(color = ink, lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None))

    Box(modifier.then(if (p5) Modifier.jag(Color.White, ink, 11, 8.dp, 4.dp) else (if (cork) Modifier.shadow(4.dp) else Modifier.border(1.dp, c.outline)).background(c.surfaceContainer))) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val full = maxHeight
            val left = if (cork) 44.dp else 14.dp
            Box(Modifier.verticalScroll(rememberScrollState())) {
                BasicTextField(value, { value = it; if (it.text != note) vm.draft = vm.draft.copy(note = it.text) },
                    Modifier.fillMaxWidth().heightIn(min = full).then(if (!cork) Modifier else Modifier.drawBehind {
                        val step = style.lineHeight.toPx()
                        var y = 12.dp.toPx() + step
                        while (y < size.height) { drawLine(Color(0x553B6EA5), Offset(0f, y), Offset(size.width, y), 1.dp.toPx()); y += step }
                        drawLine(Color(0x88C0392B), Offset(34.dp.toPx(), 0f), Offset(34.dp.toPx(), size.height), 1.5.dp.toPx())
                    }).semantics { contentDescription = "Note" }.padding(start = left, end = 14.dp, top = 12.dp, bottom = 60.dp),
                    textStyle = style, cursorBrush = SolidColor(c.primary), keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences),
                    decorationBox = { inner -> if (note.isEmpty()) Text(if (voice.listening) "Listening" else "Write a note", style = style, color = if (p5) Color(0xFF6A6A6A) else c.onSurfaceVariant); inner() })
            }
        }
        Box(Modifier.align(Alignment.BottomEnd).padding(8.dp).background(if (voice.listening) c.error else c.primary)) {
            IconBtn(voice.toggle) {
                if (voice.listening) Icon(Icons.Filled.Close, "Stop listening", tint = c.surfaceContainer)
                else Icon(painterResource(R.drawable.ic_mic), "Speak the note", tint = c.onPrimary)
            }
        }
    }
}

// --- backlog ---

/** The time, refreshed so that "Prints 15:00" turns into "Waiting for printer" by itself. */
@Composable
private fun ticking(): Long = produceState(System.currentTimeMillis()) { while (true) { delay(5_000); value = System.currentTimeMillis() } }.value

@Composable
private fun Backlog(vm: Vm, state: AppState) {
    var archived by remember { mutableStateOf(false) }
    var unscheduled by remember { mutableStateOf(false) }
    val now = ticking()
    val (old, open) = remember(state.tickets, archived, unscheduled) {
        val (a, b) = state.tickets.partition { it.archived }
        (if (archived) a.sortedByDescending { t -> t.jobs.maxOf { it.doneAt } } else emptyList()) to
            b.filter { !unscheduled || unscheduled(it) }.sortedWith(compareBy({ !it.needsAnswer }, { it.nextDue ?: Long.MAX_VALUE }, { -it.createdAt }))
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Title("Backlog", Modifier.weight(1f))
            IconBtn({ vm.refresh() }, enabled = !vm.busy) { Icon(Icons.Filled.Refresh, "Refresh") }
        }
        // Archived adds the printed tickets; Unscheduled narrows the list down, so only one is on at a time.
        Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            Check("Archived", archived) { archived = !archived; unscheduled = false }
            Check("Unscheduled", unscheduled) { unscheduled = !unscheduled; archived = false }
        }
        if (open.isEmpty() && old.isEmpty()) Box(Modifier.fillMaxSize(), Alignment.Center) {
            Text(if (unscheduled) "No unscheduled tickets." else "No tickets waiting. Tap + to write one.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else LazyVerticalGrid(GridCells.Adaptive(156.dp), contentPadding = PaddingValues(vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(if (LocalCork.current) 18.dp else 12.dp)) {
            items(open + old, { it.id }) { t -> TicketCard(t, now, { vm.cancelPrint(t.id) }) { vm.focused = t.id } }
        }
    }
}

/** Saved without a print time, so it stays in the backlog until someone comes back to it. */
private fun unscheduled(t: Ticket) = !t.archived && !t.needsAnswer && t.nextDue == null && t.jobs.none { it.state == JobState.SENDING }

private fun waiting(t: Ticket, now: Long) = !t.needsAnswer && t.nextDue?.let { it <= now } == true

fun statusOf(t: Ticket, now: Long): String = when {
    t.needsAnswer -> "Did it print?"
    t.jobs.any { it.state == JobState.SENDING } -> "Printing"
    t.archived -> t.jobs.filter { it.state == JobState.PRINTED }.maxOfOrNull { it.doneAt }?.let { "Printed ${moment(it)}" } ?: "Not printed"
    t.nextDue == null -> "Not scheduled"
    t.nextDue!! <= now -> "Waiting for printer"
    else -> "Prints ${moment(t.nextDue!!)}"
}

private val NOTES = listOf(Color(0xFFFFEE8C), Color(0xFFFFC9D6), Color(0xFFBFE6FA), Color(0xFFCDEFB4), Color(0xFFFFD7A3))

/** Card on a color theme; a note pinned slightly askew on the cork board, the same way every time. */
@Composable
private fun Modifier.note(id: String, tilt: Boolean = true): Modifier {
    if (LocalP5.current) return arrive().rotate(if (tilt) (Math.floorMod(id.hashCode(), 5) - 2) * 0.7f else 0f).jag(MaterialTheme.colorScheme.surfaceContainer, Color.White, id.hashCode(), 9.dp, 3.dp)
    if (!LocalCork.current) return background(MaterialTheme.colorScheme.surfaceContainer)
    val n = Math.floorMod(id.hashCode(), 1000)
    return (if (tilt) rotate((n % 7 - 3) * 0.6f) else this).drawWithContent {
        drawContent()
        val r = 6.dp.toPx(); val at = Offset(size.width / 2, r + 3.dp.toPx())
        drawCircle(Color(0x55000000), r, at + Offset(2.dp.toPx(), 3.dp.toPx()))
        drawCircle(Color(0xFFC62828), r, at)
        drawCircle(Color(0x99FFFFFF), r * 0.3f, at - Offset(r * 0.35f, r * 0.35f))
    }.shadow(5.dp).background(NOTES[n % NOTES.size])
}

@Composable
private fun PriorityMark(n: Int) = Row { repeat(n) { Asterisk(18.dp, priorityColor) } }

@Composable
fun TicketCard(t: Ticket, now: Long, cancel: () -> Unit, open: () -> Unit) {
    val c = MaterialTheme.colorScheme
    val cork = LocalCork.current
    Column(Modifier.fillMaxWidth().note(t.id).clickable(role = Role.Button, onClick = open).padding(start = 14.dp, end = 14.dp, bottom = 14.dp, top = if (cork) 24.dp else 14.dp).heightIn(min = 96.dp), Arrangement.spacedBy(6.dp)) {
        if (t.priority > 0) PriorityMark(t.priority)
        Text(t.note, color = if (t.archived) c.onSurfaceVariant else c.onSurface, style = MaterialTheme.typography.titleMedium, maxLines = 4, overflow = TextOverflow.Ellipsis)
        Text(statusOf(t, now), style = MaterialTheme.typography.bodySmall, color = if (t.needsAnswer) c.error else c.onSurfaceVariant)
        if (waiting(t, now)) SideButton("Cancel print", Modifier.fillMaxWidth(), onClick = cancel)
    }
}

@Composable
private fun Detail(vm: Vm, t: Ticket) {
    var confirm by remember { mutableStateOf(false) }
    val now = ticking()
    val c = MaterialTheme.colorScheme
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBtn({ vm.focused = null }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back to backlog") }
            Spacer(Modifier.weight(1f))
            IconBtn({ vm.edit(t) }) { Icon(Icons.Filled.Edit, "Edit") }
            IconBtn({ confirm = true }) { Icon(Icons.Filled.Delete, "Delete") }
        }
        Column(Modifier.weight(1f).fillMaxWidth().note(t.id, tilt = false).verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, bottom = 16.dp, top = if (LocalCork.current) 28.dp else 16.dp), Arrangement.spacedBy(14.dp)) {
            if (t.priority > 0) PriorityMark(t.priority)
            Text(t.note, style = MaterialTheme.typography.headlineMedium)
            if (t.sender.isNotEmpty()) Text(t.sender, style = MaterialTheme.typography.titleMedium, color = c.onSurfaceVariant)
            t.at?.let { Text(if (t.allDay) "${moment(it).substringBeforeLast(' ')}, all day" else moment(it)) }
            Text(statusOf(t, now), color = c.onSurfaceVariant)
            if (t.needsAnswer) {
                Text("The connection dropped while this was printing. Did the ticket come out?", color = c.error)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MainButton("It printed") { vm.resolve(t, true) }
                    SideButton("Print again") { vm.resolve(t, false) }
                }
            }
            if (t.at != null && !t.archived) {
                Label("When to print")
                OffsetChips(t.offsets, t.allDay) { vm.setOffsets(t, it) }
            }
        }
        Row(Modifier.padding(vertical = 12.dp), Arrangement.spacedBy(8.dp)) {
            val m = Modifier.weight(1f).height(52.dp)
            SideButton("Preview", m) { vm.previewTicket(t) }
            if (waiting(t, now)) MainButton("Cancel print", m) { vm.cancelPrint(t.id) }
            else MainButton(if (t.archived) "Print again" else "Print now", m, enabled = !t.needsAnswer && t.jobs.none { it.state == JobState.SENDING }) { vm.printNow(t) }
        }
    }
    if (confirm) Popup("Delete this ticket?", { confirm = false }, { PlainButton("Cancel") { confirm = false }; MainButton("Delete") { confirm = false; vm.delete(t) } }) {
        Text(if (t.calKey?.startsWith(com.printreminder.app.core.Planner.TASK_KEY) == true) "The task stays in Google Tasks." else if (t.calKey != null) "The event stays in your calendar." else "It won't print.")
    }
}
