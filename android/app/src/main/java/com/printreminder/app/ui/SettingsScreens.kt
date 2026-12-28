package com.printreminder.app.ui

import android.Manifest
import android.accounts.AccountManager
import android.annotation.SuppressLint
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.provider.OpenableColumns
import android.provider.Settings as SystemSettings
import androidx.activity.result.IntentSenderRequest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.printreminder.app.*
import com.printreminder.app.core.AppState
import com.printreminder.app.core.CalRef
import com.printreminder.app.core.Palette
import com.printreminder.app.core.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalTime
import java.util.UUID

@Composable
fun PrinterScreen(vm: Vm, s: Settings) = Page {
    Title("Printer")
    Sheet { PrinterSetup(vm, s) }
}

@Composable
private fun PrinterSetup(vm: Vm, s: Settings) {
    val link by vm.link.collectAsState()
    var host by remember(s.host) { mutableStateOf(s.host) }
    var port by remember(s.port) { mutableStateOf(s.port.toString()) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        StatusMark(link.mark(), size = 22.dp); Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(link.text, style = MaterialTheme.typography.titleMedium)
            if (s.host.isNotEmpty()) Label(s.host)
        }
        SideButton("Refresh", enabled = !vm.busy) { vm.refresh() }
    }
    if (link == Link.DISCONNECTED) Text("Check that the printer is on, its network cable is in, and this phone is on your home Wi-Fi.", color = MaterialTheme.colorScheme.onSurfaceVariant)

    Label("1. Find the printer")
    MainButton(if (vm.scanning) "Searching" else "Search this Wi-Fi", enabled = !vm.scanning) { vm.scan() }
    vm.found?.let { found ->
        if (found.isEmpty()) Text("No printers found. The printer's address must start with the same numbers as your Wi-Fi, such as 192.168.0.")
        else {
            Text("Other network printers can show up here too. Match the address to the one on the Rongta's self-test page.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            found.forEach { ip ->
                Check(ip, ip == s.host, Modifier.fillMaxWidth(), single = true) { vm.usePrinter(ip, s.port) }
            }
        }
    }
    Label("Or enter its address")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Field(host, { host = it }, "IP address", Modifier.weight(2f), KeyboardOptions(keyboardType = KeyboardType.Uri))
        Field(port, { port = it.filter(Char::isDigit).take(5) }, "Port", Modifier.weight(1f), KeyboardOptions(keyboardType = KeyboardType.Number))
    }
    val p = port.toIntOrNull()?.takeIf { it in 1..65535 }
    if (host.trim() != s.host || p != s.port) MainButton("Save address", enabled = p != null) { vm.usePrinter(host, p!!) }

    Label("2. Print a test ticket")
    SideButton("Print test ticket", enabled = s.host.isNotEmpty() && !vm.busy) { vm.testPrint() }

    Label("3. Let it print in the background")
    BackgroundAccess(vm, s)
}

/** Both are the app's own switches. Android's permissions are asked for once, and only when missing. */
@SuppressLint("BatteryLife")
@Composable
private fun BackgroundAccess(vm: Vm, s: Settings) {
    val c = LocalContext.current
    fun unrestricted() = c.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(c.packageName)
    fun canAlert() = c.getSystemService(NotificationManager::class.java).let { it.areNotificationsEnabled() && it.getNotificationChannel(CHANNEL_ALERT)?.importance != NotificationManager.IMPORTANCE_NONE }
    var awake by remember { mutableStateOf(unrestricted()) }
    var alerts by remember { mutableStateOf(canAlert()) }
    // Either can also be changed in the phone's settings while this screen is open.
    LifecycleResumeEffect(Unit) { awake = unrestricted(); alerts = canAlert(); onPauseOrDispose {} }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { awake = unrestricted() }
    fun alertSettings() = c.startActivity(Intent(SystemSettings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(SystemSettings.EXTRA_APP_PACKAGE, c.packageName))
    var asked by remember { mutableLongStateOf(0L) }
    val notify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        alerts = canAlert()
        // Android stops showing its question after two refusals and answers "no" at once; only its settings can help then.
        if (!ok && SystemClock.elapsedRealtime() - asked < 400) alertSettings()
    }

    if (s.background && awake) {
        Text("On. Scheduled tickets print while the phone is asleep.")
        SideButton("Disable background printing") { vm.setBackground(false) }
    } else {
        Text(if (s.background) "Without this, your phone may delay scheduled tickets." else "Off. Scheduled tickets wait until you open the app.")
        SideButton("Allow background printing") {
            vm.setBackground(true)
            if (!awake) ask.launch(Intent(SystemSettings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${c.packageName}")))
        }
    }

    Label("4. Printer alerts")
    if (s.alerts && alerts) {
        Text("On. You get a notification when a ticket is stuck or may not have printed.")
        SideButton("Disable printer alerts") { vm.setAlerts(false) }
    } else {
        Text("Off. Problems only show inside the app.")
        SideButton("Allow printer alerts") {
            vm.setAlerts(true)
            if (!alerts) {
                if (Build.VERSION.SDK_INT >= 33 && c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                    asked = SystemClock.elapsedRealtime(); notify.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else alertSettings()
            }
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    var open by remember { mutableStateOf(false) }
    Sheet(spacing = 0.dp) {
        Row(Modifier.fillMaxWidth().clickable { open = !open }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium); Label(if (open) "Close" else "Open")
        }
        if (open) Column(Modifier.arrive(always = true).padding(top = 12.dp), Arrangement.spacedBy(12.dp), content = content)
    }
}

@Composable
private fun Page(content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp), Arrangement.spacedBy(12.dp), content = content)

@Composable
fun SettingsScreen(vm: Vm, s: Settings) = Page {
    Title("Settings")
    Section("Guide") { GuideContent(vm) }
    Section("Theme") { ThemeSettings(vm, s) }
    Section("App font") { FontSettings(vm, s) }
    Section("Ticket font") { TicketFont(vm, s) }
    Label("Version ${BuildConfig.VERSION_NAME}")
}

// --- calendar ---

private fun CalRef.where() = when {
    type == CalendarSync.GOOGLE -> "Google, $account"
    type.contains("osp") || type.contains("samsung") -> if ('@' in account) "Samsung, $account" else "Samsung"
    type == "LOCAL" -> "On this phone"
    else -> account
}

@Composable
fun CalendarScreen(vm: Vm, state: AppState) = Page {
    val c = LocalContext.current
    val s = state.settings
    val link by vm.calLink.collectAsState()
    var access by remember { mutableStateOf(CalendarSync.allowed(c)) }
    var denied by remember { mutableStateOf(false) }
    var adding by remember { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> access = ok; denied = !ok; adding = ok }
    // Read off the main thread, and again whenever a sync finishes or the list opens.
    val phone by produceState<List<PhoneCalendar>?>(null, access, adding, vm.syncing, link) { value = withContext(Dispatchers.IO) { runCatching { CalendarSync.calendars(c) }.getOrNull() } }

    val connected = s.calendars.isNotEmpty() || s.taskAccounts.isNotEmpty()
    Title("Calendar")
    Sheet {
        Row(verticalAlignment = Alignment.CenterVertically) {
            StatusMark(link.mark(), size = 22.dp); Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(link.text, style = MaterialTheme.typography.titleMedium)
                if (connected) state.tickets.count { it.calKey != null && !it.archived }.let { Label("$it ${if (it == 1) "ticket" else "tickets"} in the backlog") }
            }
            if (connected) SideButton(if (vm.syncing) "Refreshing" else "Refresh", enabled = !vm.syncing) { vm.refreshCalendar() }
        }
        s.calendars.forEach { ref ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(ref.name); Label(ref.where())
                    val here = phone?.let { CalendarSync.find(ref, it) }
                    if (phone != null && access && here == null) Text("No longer on this phone. Remove it, or add its account again.", color = MaterialTheme.colorScheme.error)
                    else if (here?.synced == false) Text("Turned off in Google Calendar, so its events aren't on this phone.", color = MaterialTheme.colorScheme.error)
                }
                SideButton("Remove") { vm.disconnect(ref) }
            }
        }
        if (!access && (s.calendars.isNotEmpty() || denied)) {
            Text("Print Reminder isn't allowed to read your calendar.")
            SideButton("Open app permissions") { c.startActivity(Intent(SystemSettings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${c.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }
        if (!adding) MainButton("Connect a calendar") { if (access) adding = true else ask.launch(Manifest.permission.READ_CALENDAR) }
        else {
            val free = phone?.filter { p -> s.calendars.none { CalendarSync.find(it, listOf(p)) != null } }
            // One entry per account: its own calendar. Classes, holidays and shared calendars stay folded away.
            phone?.groupBy { it.ref.account to it.ref.type }?.forEach { (key, all) ->
                val own = all.filter { it.main }.ifEmpty { all }
                val rest = (all - own.toSet()).filter { it in free.orEmpty() }
                own.filter { it in free.orEmpty() }.forEach { FreeCalendar(it, vm) }
                if (rest.isNotEmpty()) key(key) {
                    var open by remember { mutableStateOf(false) }
                    if (own.none { it in free.orEmpty() }) Label(all[0].ref.where())
                    PlainButton("${if (open) "Hide" else "Show"} ${rest.size} other ${if (rest.size == 1) "calendar" else "calendars"}") { open = !open }
                    if (open) rest.forEach { FreeCalendar(it, vm) }
                }
            }
            if (free?.isEmpty() == true) Text(if (s.calendars.isEmpty()) "No calendars found." else "All of them are connected.")
            Label("Missing one? Add its account in the phone's settings, under Accounts, with calendar sync on.")
            SideButton("Done") { adding = false }
        }
    }
    Sheet { TasksAccess(vm, s) }
    Sheet {
        Text("How far ahead", style = MaterialTheme.typography.titleMedium)
        Label("Only events and tasks in this period become tickets.")
        Chips { listOf(7 to "1 week", 14 to "2 weeks", 30 to "1 month", 90 to "3 months").forEach { (d, n) -> Chip(n, s.calendarDays == d) { vm.settings { it.copy(calendarDays = d) } } } }
    }
    Sheet {
        Text("Which events", style = MaterialTheme.typography.titleMedium)
        Column {
            Check("Birthdays", s.includeBirthdays, Modifier.fillMaxWidth()) { vm.settings { it.copy(includeBirthdays = !it.includeBirthdays) } }
            Check("Public holidays", s.includeHolidays, Modifier.fillMaxWidth()) { vm.settings { it.copy(includeHolidays = !it.includeHolidays) } }
            Check("Other all-day events", s.includeAllDay, Modifier.fillMaxWidth()) { vm.settings { it.copy(includeAllDay = !it.includeAllDay) } }
            Check("Repeating events", s.includeRepeating, Modifier.fillMaxWidth()) { vm.settings { it.copy(includeRepeating = !it.includeRepeating) } }
        }
        Words("Skip events and tasks with these words", s.excludeWords) { w -> vm.settings { it.copy(excludeWords = w) } }
        Words("Only events and tasks with these words", s.onlyWords) { w -> vm.settings { it.copy(onlyWords = w) } }
    }
    Sheet {
        var pick by remember { mutableStateOf(false) }
        Text("When to print", style = MaterialTheme.typography.titleMedium)
        Label("Events with a time")
        OffsetChips(s.eventOffsets, false) { v -> if (v.isNotEmpty()) vm.settings { it.copy(eventOffsets = v.sorted()) } }
        Label("All-day events, birthdays and Google Tasks")
        OffsetChips(s.allDayOffsets, true) { v -> if (v.isNotEmpty()) vm.settings { it.copy(allDayOffsets = v.sorted()) } }
        Label("All-day tickets print at")
        SideButton(clock(s.allDayMinutes)) { pick = true }
        if (pick) PickTime(LocalTime.of(s.allDayMinutes / 60, s.allDayMinutes % 60), { pick = false }) { t -> vm.settings { it.copy(allDayMinutes = t.hour * 60 + t.minute) } }
    }
}

@Composable
private fun TasksAccess(vm: Vm, s: Settings) {
    val problems by GoogleTasks.problems.collectAsState()
    var account by rememberSaveable { mutableStateOf("") }
    val agree = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { if (it.data != null) vm.consented(account, it.data) }
    val choose = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        r.data?.getStringExtra(AccountManager.KEY_ACCOUNT_NAME)?.let { account = it; vm.connectTasks(it) }
    }
    vm.consent?.let { screen -> LaunchedEffect(screen) { vm.consent = null; agree.launch(IntentSenderRequest.Builder(screen).build()) } }

    Text("Google Tasks", style = MaterialTheme.typography.titleMedium)
    Label("Tasks with a date print like all-day events, because Google doesn't share a task's time with other apps. Tasks without a date wait in the backlog as unscheduled.")
    s.taskAccounts.forEach { name ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(name)
                problems[name]?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
            SideButton("Remove") { vm.disconnectTasks(name) }
        }
    }
    MainButton(if (vm.joining) "Connecting" else if (s.taskAccounts.isEmpty()) "Connect Google Tasks" else "Connect another account", enabled = !vm.joining) {
        choose.launch(AccountManager.newChooseAccountIntent(null, null, arrayOf(CalendarSync.GOOGLE), null, null, null, null))
    }
}

@Composable
private fun FreeCalendar(p: PhoneCalendar, vm: Vm) = Row(verticalAlignment = Alignment.CenterVertically) {
    Column(Modifier.weight(1f)) { Text(p.ref.name); Label(p.ref.where()) }
    SideButton("Connect") { vm.connect(p.ref) }
}

@Composable
private fun Words(label: String, words: List<String>, save: (List<String>) -> Unit) {
    var text by remember(words) { mutableStateOf(words.joinToString(", ")) }
    val parsed = text.split(',').map { it.trim() }.filter { it.isNotEmpty() }
    Label(label)
    Field(text, { text = it }, "Words, separated by commas", Modifier.fillMaxWidth())
    if (parsed != words) MainButton("Save words") { save(parsed) }
}

// --- theme ---

@Composable
private fun ThemeSettings(vm: Vm, s: Settings) {
    Check("Colors", s.look == "colors", Modifier.fillMaxWidth(), single = true) { vm.settings { it.copy(look = "colors") } }
    Check("Cork", s.look == CORK, Modifier.fillMaxWidth(), single = true) { vm.settings { it.copy(look = CORK) } }
    Check("Persona 5", s.look == P5, Modifier.fillMaxWidth(), single = true) { vm.settings { it.copy(look = P5) } }
    if (s.look == "colors") { Label("Color theme"); ColorSettings(vm, s) }
}

@Composable
private fun ColorSettings(vm: Vm, s: Settings) {
    var editing by remember { mutableStateOf<Palette?>(null) }
    (PRESETS + s.customThemes).forEach { p ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            Check(p.name, p.id == s.palette().id, Modifier.weight(1f), single = true) { vm.settings { it.copy(themeId = p.id) } }
            if (p in s.customThemes) PlainButton("Edit") { editing = p }
            listOf(p.bg, p.surface, p.text, p.accent).forEach { Swatch(it, 22) }
        }
    }
    SideButton("New color theme") { editing = s.palette().copy(id = UUID.randomUUID().toString(), name = "My theme") }
    editing?.let { p ->
        PaletteEditor(p, p in s.customThemes, { editing = null }, {
            editing = null
            vm.settings { it.copy(customThemes = it.customThemes.filter { t -> t.id != p.id }, themeId = if (it.themeId == p.id) PRESETS[0].id else it.themeId) }
        }) { new ->
            editing = null
            vm.settings { it.copy(customThemes = it.customThemes.filter { t -> t.id != new.id } + new, themeId = new.id) }
        }
    }
}

@Composable
private fun Swatch(argb: Long, size: Int, modifier: Modifier = Modifier) = Box(modifier.padding(horizontal = 2.dp).size(size.dp)
    .background(Color(argb)).border(1.dp, MaterialTheme.colorScheme.outline))

@Composable
private fun PaletteEditor(p: Palette, exists: Boolean, close: () -> Unit, delete: () -> Unit, save: (Palette) -> Unit) {
    var draft by remember { mutableStateOf(p) }
    var slot by remember { mutableIntStateOf(3) }
    val names = listOf("Background", "Cards", "Text", "Accent")
    fun get(i: Int) = when (i) { 0 -> draft.bg; 1 -> draft.surface; 2 -> draft.text; else -> draft.accent }
    fun set(v: Long) { draft = when (slot) { 0 -> draft.copy(bg = v); 1 -> draft.copy(surface = v); 2 -> draft.copy(text = v); else -> draft.copy(accent = v) } }
    // Kept as HSV while sliding, so a grey or black color doesn't lose its hue.
    val hsv = remember(slot) { FloatArray(3).also { android.graphics.Color.colorToHSV(Color(get(slot)).toArgb(), it) }.toList().toMutableStateList() }
    var hex by remember(slot) { mutableStateOf("%06X".format(get(slot) and 0xFFFFFF)) }
    Popup("Theme colors", close, {
        if (exists) PlainButton("Delete", onClick = delete)
        PlainButton("Cancel", onClick = close)
        MainButton("Save", enabled = draft.name.isNotBlank()) { save(draft.copy(name = draft.name.trim())) }
    }) {
                Field(draft.name, { draft = draft.copy(name = it.take(24)) }, "Name", Modifier.fillMaxWidth())
                names.forEachIndexed { i, n ->
                    Row(verticalAlignment = Alignment.CenterVertically) { Check(n, i == slot, Modifier.weight(1f), single = true) { slot = i }; Swatch(get(i), 28) }
                }
                listOf("Hue" to 360f, "Saturation" to 1f, "Brightness" to 1f).forEachIndexed { i, (n, max) ->
                    Label(n)
                    Slider(hsv[i], {
                        hsv[i] = it
                        val v = android.graphics.Color.HSVToColor(hsv.toFloatArray()).toLong() and 0xFFFFFFFFL
                        set(v); hex = "%06X".format(v and 0xFFFFFF)
                    }, valueRange = 0f..max)
                }
                Label("Hex color")
                Field(hex, { t ->
                    hex = t.uppercase().filter { it in "0123456789ABCDEF" }.take(6)
                    if (hex.length == 6) {
                        val v = 0xFF000000L or hex.toLong(16)
                        set(v)
                        FloatArray(3).also { android.graphics.Color.colorToHSV(v.toInt(), it) }.forEachIndexed { i, f -> hsv[i] = f }
                    }
                }, "Such as FFC83D", Modifier.fillMaxWidth())
    }
}

// --- fonts ---

/** Font choices, including files the user adds. */
@Composable
private fun FontChips(vm: Vm, title: String?, value: String, set: (String) -> Unit) {
    val c = LocalContext.current
    if (title != null) Label(title)
    val files = remember(vm.fontsAdded) { Fonts.imported(c) }
    Chips { (Fonts.builtIn + files.map { it.name to it.nameWithoutExtension }).forEach { (id, n) -> Chip(n, id == value) { set(id) } } }
}

@Composable
private fun AddFont(vm: Vm, added: (String) -> Unit) {
    val c = LocalContext.current
    val import = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val name = c.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } ?: "Font.ttf"
        val f = File(Fonts.folder(c).apply { mkdirs() }, name.replace(Regex("[^A-Za-z0-9._ -]"), "_"))
        val ok = runCatching {
            c.contentResolver.openInputStream(uri)!!.use { i -> f.outputStream().use { i.copyTo(it) } }
            android.graphics.fonts.Font.Builder(f).build()
        }.isSuccess
        if (ok) { vm.fontsAdded++; added(f.name) } else { f.delete(); vm.message = "That file isn't a usable font." }
    }
    SideButton("Add a font file") { import.launch(arrayOf("font/*", "application/x-font-ttf", "application/octet-stream")) }
}

@Composable
private fun FontSettings(vm: Vm, s: Settings) {
    FontChips(vm, "Headings", s.headingFont) { f -> vm.settings { it.copy(headingFont = f) } }
    FontChips(vm, "Text", s.bodyFont) { f -> vm.settings { it.copy(bodyFont = f) } }
    AddFont(vm) { f -> vm.settings { it.copy(bodyFont = f) } }
    var scale by remember(s.textScale) { mutableFloatStateOf(s.textScale) }
    Label("Text size: ${(scale * 100).toInt()}%")
    Slider(scale, { scale = it }, valueRange = 0.8f..1.4f, steps = 11, onValueChangeFinished = { vm.settings { it.copy(textScale = scale) } })
    Check("Bold text", s.boldText, Modifier.fillMaxWidth()) { vm.settings { it.copy(boldText = !it.boldText) } }
}

@Composable
private fun TicketFont(vm: Vm, s: Settings) {
    val c = LocalContext.current
    val sample = remember(s.ticketFont) { TicketRenderer.of(c, s.ticketFont).render("Buy milk and eggs", listOf("In 3 hours - 2026-12-25 15:00"), 1).asImageBitmap() }
    Image(sample, "Sample ticket", Modifier.fillMaxWidth(), contentScale = ContentScale.FillWidth)
    FontChips(vm, null, s.ticketFont) { f -> vm.settings { it.copy(ticketFont = f) } }
    AddFont(vm) { f -> vm.settings { it.copy(ticketFont = f) } }
    Label("\"Ticket\" is the original font, the same as the web extension.")
}
