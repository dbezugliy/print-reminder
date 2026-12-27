package com.printreminder.app.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogWindowProvider
import com.printreminder.app.CalLink
import com.printreminder.app.Link
import com.printreminder.app.Voice
import com.printreminder.app.core.DAY
import com.printreminder.app.core.Planner
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.WeekFields
import java.util.Locale
import kotlin.random.Random

// The app draws its own square controls: Material's are rounded and animate every change.

val DATE_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE, MMM d")
val TIME_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
fun clock(minutes: Int) = "%02d:%02d".format(minutes / 60, minutes % 60)
fun moment(ms: Long): String = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).let { "${it.format(DATE_FMT)} ${it.format(TIME_FMT)}" }

// --- buttons ---

@Composable
private fun ButtonBox(onClick: () -> Unit, modifier: Modifier, enabled: Boolean, back: Color, front: Color, border: Color?, content: @Composable RowScope.() -> Unit) =
    CompositionLocalProvider(LocalContentColor provides front) {
        val look = when {
            LocalP5.current && back != Color.Transparent -> Modifier.jag(back, Color.White, remember { Random.nextInt() })
            border != null -> Modifier.background(back).border(1.dp, border)
            else -> Modifier.background(back)
        }
        Row(modifier.alpha(if (enabled) 1f else 0.45f)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick).then(look).defaultMinSize(minHeight = 48.dp).padding(horizontal = 14.dp),
            Arrangement.Center, Alignment.CenterVertically, content)
    }

@Composable
private fun ButtonText(text: String) = Text(text, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)

@Composable
fun MainButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) =
    ButtonBox(onClick, modifier, enabled, MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.onPrimary, null) { ButtonText(text) }

@Composable
fun SideButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, icon: ImageVector? = null, onClick: () -> Unit) =
    ButtonBox(onClick, modifier, enabled, MaterialTheme.colorScheme.surfaceContainer, MaterialTheme.colorScheme.onSurface, MaterialTheme.colorScheme.outline) {
        if (icon != null) { Icon(icon, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)) }
        ButtonText(text)
    }

@Composable
fun PlainButton(text: String, enabled: Boolean = true, color: Color = LocalContentColor.current, onClick: () -> Unit) =
    ButtonBox(onClick, Modifier, enabled, Color.Transparent, color, null) { ButtonText(text) }

@Composable
fun IconBtn(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable () -> Unit) =
    Box(modifier.alpha(if (enabled) 1f else 0.45f).clickable(enabled = enabled, role = Role.Button, onClick = onClick).size(48.dp), Alignment.Center) { content() }

@Composable
fun Chip(text: String, on: Boolean, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    val p5 = LocalP5.current
    val look = if (p5) Modifier.jag(if (on) Color.White else c.surfaceContainer, if (on) Color.Black else Color.White, text.hashCode(), 5.dp, 1.5.dp)
    else Modifier.background(if (on) c.primary else c.surfaceContainer).border(1.dp, if (on) c.primary else c.outline)
    Box(Modifier.rotate(if (p5 && on) -2.5f else 0f).clickable(role = Role.Checkbox, onClick = onClick).then(look).defaultMinSize(minHeight = 40.dp).padding(horizontal = 12.dp), Alignment.Center) {
        Text(text, style = MaterialTheme.typography.labelLarge, color = if (on) (if (p5) Color.Black else c.onPrimary) else c.onSurface, maxLines = 1)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Chips(content: @Composable () -> Unit) =
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }

/** A labelled check box. [single] rows are one choice out of several. */
@Composable
fun Check(text: String, on: Boolean, modifier: Modifier = Modifier, single: Boolean = false, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    Row(modifier.clickable(role = if (single) Role.RadioButton else Role.Checkbox, onClick = onClick).defaultMinSize(minHeight = 48.dp)
        .semantics { contentDescription = "$text, ${if (on) "on" else "off"}" }, verticalAlignment = Alignment.CenterVertically) {
        val box = if (LocalP5.current) Modifier.rotate(if (on) -6f else 0f).jag(if (on) c.primary else c.surfaceContainer, Color.White, text.hashCode(), 3.dp, 1.5.dp)
        else Modifier.background(if (on) c.primary else c.surfaceContainer).border(1.5.dp, if (on) c.primary else c.outline)
        Box(Modifier.size(22.dp).then(box), Alignment.Center) {
            if (on) Icon(Icons.Filled.Check, null, Modifier.size(18.dp), tint = c.onPrimary)
        }
        Spacer(Modifier.width(12.dp))
        Text(text)
    }
}

// --- layout ---

@Composable
fun Label(text: String, modifier: Modifier = Modifier) =
    Text(text, modifier, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun Modifier.sheet() = if (LocalP5.current) jag(MaterialTheme.colorScheme.surfaceContainer, Color.White, remember { Random.nextInt() }, 9.dp, 3.dp)
else background(MaterialTheme.colorScheme.surfaceContainer)

/** The name of a screen. */
@Composable
fun Title(text: String, modifier: Modifier = Modifier) =
    if (LocalP5.current) Ransom(text, modifier.fillMaxWidth()) else Text(text, modifier, style = MaterialTheme.typography.headlineSmall)

/** A block of settings. On the cork board it is a sheet of paper. */
@Composable
fun Sheet(modifier: Modifier = Modifier, spacing: Dp = 12.dp, content: @Composable ColumnScope.() -> Unit) =
    Column(modifier.fillMaxWidth().arrive().then(if (LocalCork.current) Modifier.shadow(3.dp) else Modifier).sheet()
        .padding(16.dp), Arrangement.spacedBy(spacing), content = content)

@Composable
fun Field(value: String, set: (String) -> Unit, hint: String, modifier: Modifier = Modifier, keyboard: KeyboardOptions = KeyboardOptions.Default, actions: KeyboardActions = KeyboardActions.Default) {
    val c = MaterialTheme.colorScheme
    val style = MaterialTheme.typography.bodyLarge
    BasicTextField(value, set, modifier.semantics { contentDescription = hint }, textStyle = style.copy(color = c.onSurface), singleLine = true,
        keyboardOptions = keyboard, keyboardActions = actions, cursorBrush = SolidColor(c.primary), decorationBox = { inner ->
            Box((if (LocalP5.current) Modifier.jag(c.surfaceContainer, Color.White, hint.hashCode()) else Modifier.background(c.surfaceContainer).border(1.dp, c.outline)).defaultMinSize(minHeight = 48.dp).padding(horizontal = 12.dp), Alignment.CenterStart) {
                if (value.isEmpty()) Text(hint, style = style, color = c.onSurfaceVariant, maxLines = 1)
                inner()
            }
        })
}

@Composable
fun Popup(title: String, close: () -> Unit, buttons: @Composable RowScope.() -> Unit, content: @Composable ColumnScope.() -> Unit) = Dialog(close) {
    val window = (LocalView.current.parent as? DialogWindowProvider)?.window
    SideEffect { window?.setWindowAnimations(0) }
    val look = if (LocalP5.current) Modifier.padding(8.dp).arrive(always = true).sheet() else Modifier.sheet().border(1.dp, MaterialTheme.colorScheme.outline)
    Column(Modifier.fillMaxWidth().then(look).padding(16.dp), Arrangement.spacedBy(12.dp)) {
        Text(title, style = MaterialTheme.typography.titleLarge)
        Column(Modifier.weight(1f, false).verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp), content = content)
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp, Alignment.End), content = buttons)
    }
}

// --- connection status ---

/** Shape as well as color, so the states can be told apart at a glance: tick, exclamation mark or dash. */
enum class Mark { OK, PROBLEM, NONE }

fun Link.mark() = when (this) { Link.CONNECTED -> Mark.OK; Link.CHECKING, Link.NOT_SET -> Mark.NONE; else -> Mark.PROBLEM }
fun CalLink.mark() = when (this) { CalLink.CONNECTED -> Mark.OK; CalLink.OFF -> Mark.NONE; else -> Mark.PROBLEM }

@Composable
fun StatusMark(mark: Mark, modifier: Modifier = Modifier, size: Dp = 16.dp) = Canvas(modifier.size(size)) {
    val u = this.size.width / 16f
    drawCircle(when (mark) { Mark.OK -> Color(0xFF2E9E46); Mark.PROBLEM -> Color(0xFFD93025); Mark.NONE -> Color(0xFF757575) })
    fun line(x1: Float, y1: Float, x2: Float, y2: Float) =
        drawLine(Color.White, androidx.compose.ui.geometry.Offset(x1 * u, y1 * u), androidx.compose.ui.geometry.Offset(x2 * u, y2 * u), 2f * u, StrokeCap.Square)
    when (mark) {
        Mark.OK -> { line(4.8f, 8.4f, 7f, 10.6f); line(7f, 10.6f, 11.3f, 5.8f) }
        Mark.PROBLEM -> { line(8f, 4.2f, 8f, 8.4f); line(8f, 11.6f, 8f, 11.7f) }
        Mark.NONE -> line(5f, 8f, 11f, 8f)
    }
}

// --- pickers ---

@Composable
fun OffsetChips(selected: List<Int>, allDay: Boolean, onChange: (List<Int>) -> Unit) {
    var custom by remember { mutableStateOf(false) }
    val base = if (allDay) listOf(0, DAY) else listOf(0, 10, 60, DAY)
    Chips {
        (base + selected).distinct().sorted().forEach { o -> Chip(Planner.offsetLabel(o, allDay), o in selected) { onChange(if (o in selected) selected - o else selected + o) } }
        Chip("Custom", false) { custom = true }
    }
    if (custom) CustomOffset(allDay, { custom = false }) { custom = false; onChange((selected + it).distinct()) }
}

@Composable
private fun CustomOffset(allDay: Boolean, close: () -> Unit, add: (Int) -> Unit) {
    var n by remember { mutableStateOf("") }
    val units = if (allDay) listOf("days" to DAY) else listOf("minutes" to 1, "hours" to 60, "days" to DAY)
    var unit by remember { mutableStateOf(units[0]) }
    val value = n.toIntOrNull()?.takeIf { it > 0 }?.let { it.toLong() * unit.second }?.takeIf { it <= 365L * DAY }
    Popup("Print ahead by", close, { PlainButton("Cancel", onClick = close); MainButton("Add", enabled = value != null) { add(value!!.toInt()) } }) {
        Field(n, { n = it.filter(Char::isDigit).take(4) }, "Number of ${unit.first}", Modifier.fillMaxWidth(), KeyboardOptions(keyboardType = KeyboardType.Number))
        if (units.size > 1) Chips { units.forEach { u -> Chip(u.first, u == unit) { unit = u } } }
    }
}

@Composable
private fun RowScope.Cell(text: String, on: Boolean, enabled: Boolean = true, marked: Boolean = false, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    Box(Modifier.weight(1f).height(44.dp).background(if (on) c.primary else Color.Transparent).then(if (marked && !on) Modifier.border(1.dp, c.outline) else Modifier)
        .clickable(enabled = enabled, onClick = onClick), Alignment.Center) {
        Text(text, color = (if (on) c.onPrimary else c.onSurface).copy(alpha = if (enabled) 1f else 0.35f))
    }
}

@Composable
fun PickDate(initial: LocalDate?, close: () -> Unit, pick: (LocalDate) -> Unit) {
    val today = LocalDate.now()
    var month by remember { mutableStateOf(YearMonth.from(initial ?: today)) }
    val first = WeekFields.of(Locale.getDefault()).firstDayOfWeek
    Popup("Pick a date", close, { PlainButton("Cancel", onClick = close) }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBtn({ month = month.minusMonths(1) }, enabled = month > YearMonth.from(today)) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Previous month") }
            Text(month.format(DateTimeFormatter.ofPattern("MMMM yyyy")), Modifier.weight(1f), textAlign = TextAlign.Center, style = MaterialTheme.typography.titleMedium)
            IconBtn({ month = month.plusMonths(1) }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Next month") }
        }
        Column {
            Row { (0L..6).forEach { Label(DayOfWeek.from(first).plus(it).getDisplayName(TextStyle.SHORT, Locale.getDefault()).take(2), Modifier.weight(1f).wrapContentWidth()) } }
            val blank = (month.atDay(1).dayOfWeek.value - first.value + 7) % 7
            for (week in 0..5) Row(Modifier.height(44.dp)) {
                for (i in 0..6) {
                    val n = week * 7 + i - blank + 1
                    if (n !in 1..month.lengthOfMonth()) Spacer(Modifier.weight(1f))
                    else month.atDay(n).let { d -> Cell("$n", d == initial, d >= today, d == today) { pick(d); close() } }
                }
            }
        }
    }
}

@Composable
fun PickTime(initial: LocalTime, close: () -> Unit, pick: (LocalTime) -> Unit) {
    var t by remember { mutableStateOf(initial.withSecond(0).withNano(0)) }
    Popup("Pick a time", close, { PlainButton("Cancel", onClick = close); MainButton("Set time") { pick(t); close() } }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SideButton("-1 min") { t = t.minusMinutes(1) }
            Text(t.format(TIME_FMT), Modifier.weight(1f), textAlign = TextAlign.Center, style = MaterialTheme.typography.headlineMedium)
            SideButton("+1 min") { t = t.plusMinutes(1) }
        }
        Label("Hour")
        Column { (0..23).chunked(6).forEach { r -> Row { r.forEach { h -> Cell("%02d".format(h), h == t.hour) { t = t.withHour(h) } } } } }
        Label("Minute")
        Column { (0..55 step 5).chunked(6).forEach { r -> Row { r.forEach { m -> Cell("%02d".format(m), m == t.minute) { t = t.withMinute(m) } } } } }
    }
}

// --- voice ---

class VoiceState(val listening: Boolean, val toggle: () -> Unit)

/** Microphone control including the permission request. [heard] gets the text so far, again and again while speaking. */
@Composable
fun rememberVoice(started: () -> Unit, heard: (String) -> Unit, problem: (String) -> Unit): VoiceState {
    val c = LocalContext.current
    var on by remember { mutableStateOf(false) }
    val onStarted by rememberUpdatedState(started)
    val onHeard by rememberUpdatedState(heard)
    val onProblem by rememberUpdatedState(problem)
    val voice = remember { Voice(c, { t, _ -> onHeard(t) }, { e -> on = false; e?.let { onProblem(it) } }) }
    DisposableEffect(Unit) { onDispose { voice.stop() } }
    val begin = { on = true; onStarted(); voice.start() }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) begin() else onProblem("Allow the microphone to use voice.")
    }
    return VoiceState(on) {
        when {
            on -> { voice.stop(); on = false }
            c.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED -> begin()
            else -> ask.launch(Manifest.permission.RECORD_AUDIO)
        }
    }
}
