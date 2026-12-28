package com.printreminder.app

import android.app.Application
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.database.ContentObserver
import android.graphics.Bitmap
import android.provider.CalendarContract
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.printreminder.app.core.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.util.UUID

enum class Screen { HOME, BACKLOG, PRINTER, CALENDAR, SETTINGS }

data class Draft(
    val note: String = "",
    val sender: String = "",
    val priority: Int = 0,
    val date: LocalDate? = null,
    /** No time with a date means an all-day ticket. */
    val time: LocalTime? = null,
    val offsets: List<Int> = listOf(0),
    val editing: String? = null,
)

/** A line at the bottom of the screen, optionally with something to tap. */
data class Notice(val text: String, val action: String? = null, val run: () -> Unit = {})

class Vm(application: Application) : AndroidViewModel(application) {
    private val app = application.app
    private val store get() = app.store
    val state get() = store.state
    val link get() = app.engine.link
    private val zone get() = ZoneId.systemDefault()

    var screen by mutableStateOf(Screen.HOME)
    var draft by mutableStateOf(Draft())
    var preview by mutableStateOf<Bitmap?>(null)
    var notice by mutableStateOf<Notice?>(null)
    var message: String?
        get() = notice?.text
        set(v) { notice = v?.let { Notice(it) } }
    var focused by mutableStateOf<String?>(null)
    /** Goes up when a font file is added, so open font lists reload. */
    var fontsAdded by mutableIntStateOf(0)
    var busy by mutableStateOf(false)
        private set

    // --- ticket form ---

    private fun build(d: Draft, now: Long = System.currentTimeMillis()): Ticket {
        val old = state.value.tickets.find { it.id == d.editing }
        val at = d.date?.let { day -> day.atTime(d.time ?: LocalTime.MIDNIGHT).atZone(zone).toInstant().toEpochMilli() }
        val base = old ?: Ticket(UUID.randomUUID().toString(), "", createdAt = now)
        return base.copy(note = d.note.trim(), sender = d.sender.trim(), priority = d.priority, at = at,
            allDay = at != null && d.time == null, offsets = if (at == null) emptyList() else d.offsets.sorted(), edited = old?.calKey != null)
    }

    fun showPreview() = viewModelScope.launch {
        val t = build(draft)
        // Show the ticket as it will look when its first reminder prints.
        val now = System.currentTimeMillis()
        val first = Planner.plan(t.copy(id = "preview", jobs = emptyList()), now, state.value.settings.allDayMinutes).jobs.minByOrNull { it.dueAt }
        preview = withContext(Dispatchers.Default) { app.engine.render(t, first?.offset ?: NOW, first?.dueAt ?: now) }
    }

    fun previewTicket(t: Ticket) = viewModelScope.launch {
        val job = t.jobs.filter { it.state == JobState.PENDING }.minByOrNull { it.dueAt } ?: t.jobs.maxByOrNull { it.doneAt }
        val time = job?.let { if (it.state == JobState.PENDING) maxOf(it.dueAt, System.currentTimeMillis()) else it.doneAt.takeIf { d -> d > 0 } } ?: System.currentTimeMillis()
        preview = withContext(Dispatchers.Default) { app.engine.render(t, job?.offset ?: NOW, time) }
    }

    private fun invalid(t: Ticket): String? {
        if (t.note.isEmpty()) return "Write a note first."
        if (t.at != null && t.offsets.isEmpty()) return "Choose when to print."
        if (t.at != null && t.jobs.none { it.state == JobState.PENDING && it.offset != NOW }) return "Those print times have already passed."
        return null
    }

    private fun planned(t: Ticket) = Planner.plan(t, System.currentTimeMillis(), state.value.settings.allDayMinutes)

    /** Main button: prints now, or schedules when a date is set. */
    fun submit() {
        if (draft.date == null) printDraft() else save("Scheduled")
    }

    fun save(done: String) {
        val t = planned(build(draft))
        invalid(t)?.let { message = it; return }
        store.post { s -> if (s.tickets.any { it.id == t.id }) s.copy(tickets = s.tickets.map { if (it.id == t.id) t else it }) else s.copy(tickets = s.tickets + t) }
        val edited = draft.editing != null
        draft = Draft()
        message = done
        if (edited) screen = Screen.BACKLOG
    }

    private fun printDraft() {
        val now = System.currentTimeMillis()
        val t = build(draft, now)
        if (t.note.isEmpty()) { message = "Write a note first."; return }
        store.post { it.copy(tickets = it.tickets + t.copy(jobs = listOf(nowJob(t, now)))) }
        draft = Draft()
        flush()
    }

    private fun nowJob(t: Ticket, now: Long) = Job("${t.id}:now:$now", NOW, now)

    fun printNow(t: Ticket) {
        if (t.jobs.any { it.offset == NOW && (it.state == JobState.PENDING || it.state == JobState.SENDING) }) return flush()
        store.ticket(t.id) { it.copy(jobs = it.jobs + nowJob(it, System.currentTimeMillis())) }
        flush()
    }

    /** Stops a ticket that is waiting for the printer. */
    fun cancelPrint(id: String) {
        val before = state.value.tickets.find { it.id == id } ?: return
        store.ticket(id) { Planner.cancelWaiting(it, System.currentTimeMillis()) }
        app.engine.clearAlert()
        message = if (before.jobs.any { it.state == JobState.SENDING }) "Too late to cancel, it is already printing." else "Print cancelled"
    }

    private var flushAgain = false

    /** Prints whatever is due and reports what happened. Tickets added meanwhile get their own round. */
    private fun flush() {
        flushAgain = true
        if (busy) return
        busy = true
        viewModelScope.launch {
            try {
                while (flushAgain) {
                    flushAgain = false
                    val r = app.engine.runDue()
                    val waiting = Planner.due(state.value.tickets, System.currentTimeMillis()).print.map { it.first }.distinct()
                    when {
                        r.unknown > 0 -> message = "The connection dropped. Check whether the ticket printed."
                        r.waiting != null && waiting.isNotEmpty() -> notice = Notice("${r.waiting.text}. Waiting in the backlog.",
                            if (waiting.size == 1) "Cancel print" else null) { cancelPrint(waiting[0]) }
                        r.printed > 0 -> message = if (r.printed == 1) "Printed" else "Printed ${r.printed} tickets"
                    }
                }
            } finally { busy = false }
        }
    }

    fun edit(t: Ticket) {
        val at = t.at?.let { LocalDateTime.ofInstant(Instant.ofEpochMilli(it), zone) }
        draft = Draft(t.note, t.sender, t.priority, at?.toLocalDate(), if (t.allDay) null else at?.toLocalTime(), t.offsets.ifEmpty { listOf(0) }, t.id)
        focused = null
        screen = Screen.HOME
    }

    fun cancelEdit() { draft = Draft(); screen = Screen.BACKLOG }

    // --- backlog ---

    fun delete(t: Ticket) {
        store.post { s ->
            s.copy(tickets = s.tickets.filter { it.id != t.id },
                dismissed = if (t.calKey != null) s.dismissed + (t.calKey to (t.calAt ?: Planner.UNDATED)) else s.dismissed)
        }
        app.engine.clearAlert()
        focused = null
        message = "Deleted"
    }

    fun setOffsets(t: Ticket, offsets: List<Int>) {
        val next = planned(t.copy(offsets = offsets.distinct().sorted(), edited = t.calKey != null))
        if (next.jobs.none { it.state == JobState.PENDING }) { message = if (offsets.isEmpty()) "Keep at least one print time." else "Those print times have already passed."; return }
        store.ticket(t.id) { planned(it.copy(offsets = next.offsets, edited = next.edited)) }
    }

    fun resolve(t: Ticket, printed: Boolean) {
        store.ticket(t.id) { x ->
            val open = x.jobs.filter { it.state == JobState.UNCONFIRMED }
            val settled = x.jobs.map { if (it in open) it.copy(state = if (printed) JobState.PRINTED else JobState.SKIPPED) else it }
            x.copy(jobs = if (printed) settled else settled + nowJob(x, System.currentTimeMillis()))
        }
        if (!printed) flush()
    }

    /** Checks the printer and the calendars, and prints anything waiting. */
    fun refresh() {
        if (busy) return
        busy = true
        viewModelScope.launch {
            try {
                launch { syncCalendar() }
                link.value = Link.CHECKING
                val l = app.engine.refreshLink()
                val r = if (l == Link.CONNECTED) app.engine.runDue() else null
                message = "Printer: ${l.text.lowercase()}" + if (r != null && r.printed > 0) ". Printed ${r.printed} waiting." else ""
            } finally { busy = false }
            if (flushAgain) flush()
        }
    }

    // --- calendar ---

    val calLink get() = CalendarSync.link
    var syncing by mutableStateOf(false)
        private set

    private suspend fun syncCalendar(): CalLink = withContext(Dispatchers.IO) {
        CalendarSync.fetch(app, state.value.settings.calendars)
        CalendarSync.run(app, force = true)
    }

    fun refreshCalendar() {
        if (syncing) return
        syncing = true
        viewModelScope.launch {
            try {
                val before = state.value.tickets.filter { it.calKey != null }.associateBy { it.id }
                val l = syncCalendar()
                val after = state.value.tickets.filter { it.calKey != null }.associateBy { it.id }
                val added = (after.keys - before.keys).size
                val removed = (before.keys - after.keys).size
                val changed = after.count { (id, t) -> before[id].let { it != null && it != t } }
                val what = listOfNotNull("$added added".takeIf { added > 0 }, "$changed updated".takeIf { changed > 0 }, "$removed removed".takeIf { removed > 0 })
                message = if (l != CalLink.CONNECTED) l.text else if (what.isEmpty()) "Backlog is up to date" else "Backlog: ${what.joinToString()}"
            } finally { syncing = false }
        }
    }

    fun connect(ref: CalRef) = settings { it.copy(calendars = it.calendars.filter { c -> c != ref } + ref) }
    fun disconnect(ref: CalRef) = settings { it.copy(calendars = it.calendars - ref) }

    // --- Google Tasks ---

    var joining by mutableStateOf(false)
        private set
    /** Google's own screen, waiting to be shown, where the user agrees to share the tasks. */
    var consent by mutableStateOf<PendingIntent?>(null)

    /** Connects an account, or asks for [consent] first. */
    fun connectTasks(account: String) {
        if (joining) return
        joining = true
        viewModelScope.launch {
            try {
                val r = withContext(Dispatchers.IO) { GoogleTasks.authorize(app, account) }
                if (r.hasResolution()) consent = r.pendingIntent else addTasks(account)
            } catch (e: Exception) { tasksFailed(e) } finally { joining = false }
        }
    }

    fun consented(account: String, data: Intent?) {
        try { if (GoogleTasks.agreed(app, data)) addTasks(account) else message = "Google Tasks wasn't connected." } catch (e: Exception) { tasksFailed(e) }
    }

    private fun tasksFailed(e: Exception) {
        Log.w("Vm", "Google Tasks", e)
        message = GoogleTasks.explain(e)
    }

    private fun addTasks(account: String) { settings { it.copy(taskAccounts = (it.taskAccounts + account).distinct()) } }

    fun disconnectTasks(account: String) {
        settings { it.copy(taskAccounts = it.taskAccounts - account) }
        GoogleTasks.forget(app, account)
    }

    /** While the app is open, follows calendar changes within a second or so. */
    suspend fun watchCalendar() {
        withContext(Dispatchers.IO) { CalendarSync.run(app) }
        while (!CalendarSync.allowed(app)) delay(2_000)
        callbackFlow {
            val o = object : ContentObserver(null) { override fun onChange(self: Boolean) { trySend(Unit) } }
            app.contentResolver.registerContentObserver(CalendarContract.CONTENT_URI, true, o)
            awaitClose { app.contentResolver.unregisterContentObserver(o) }
        }.conflate().collect {
            delay(800)
            withContext(Dispatchers.IO) { CalendarSync.run(app) }
        }
    }

    /** Runs while the app is on screen: live status, and prints anything waiting once the printer is back. */
    suspend fun watchPrinter() {
        while (true) {
            val l = app.engine.refreshLink()
            if (l == Link.CONNECTED && Planner.due(state.value.tickets, System.currentTimeMillis()).print.isNotEmpty()) app.engine.runDue()
            delay(if (l == Link.CONNECTED) 15_000 else 8_000)
        }
    }

    // --- printer setup ---

    var found by mutableStateOf<List<String>?>(null)
    var scanning by mutableStateOf(false)
        private set

    fun scan() {
        if (scanning) return
        scanning = true
        viewModelScope.launch { try { found = app.printer.discover(state.value.settings.port) } finally { scanning = false } }
    }

    fun usePrinter(host: String, port: Int) {
        settings { it.copy(host = host.trim(), port = port) }
        link.value = Link.CHECKING
        viewModelScope.launch { app.engine.refreshLink() }
    }

    fun testPrint() {
        if (busy) return
        busy = true
        viewModelScope.launch {
            try {
                val s = state.value.settings
                val data = withContext(Dispatchers.Default) { TicketRenderer.of(app, s.ticketFont).render("Printer test", listOf("Print Reminder"), 1).toEscPos() }
                message = when (val r = app.printer.send(s.host, s.port, data) { true }) {
                    SendResult.Printed -> "Test ticket sent"
                    SendResult.Unknown -> "The printer did not confirm. Check whether a ticket came out."
                    is SendResult.NotSent -> r.link.text
                    SendResult.Cancelled -> null
                }
            } finally { busy = false }
            if (flushAgain) flush()
        }
    }

    // --- settings ---

    fun setBackground(on: Boolean) {
        settings { it.copy(background = on) }
        CalendarSync.schedule(app)
    }

    fun setAlerts(on: Boolean) {
        settings { it.copy(alerts = on) }
        if (!on) app.getSystemService(NotificationManager::class.java).cancelAll()
    }

    fun settings(change: (Settings) -> Settings) {
        val before = state.value.settings
        val after = store.post { it.copy(settings = change(it.settings)) }.settings
        if (before.allDayMinutes != after.allDayMinutes) store.post { s -> s.copy(tickets = s.tickets.map { if (it.allDay && !it.archived) planned(it) else it }) }
        val calendar = { s: Settings -> listOf(s.calendars, s.taskAccounts, s.calendarDays, s.includeBirthdays, s.includeRepeating, s.eventOffsets, s.allDayOffsets, s.includeAllDay, s.includeHolidays, s.excludeWords, s.onlyWords, s.allDayMinutes) }
        if (calendar(before) != calendar(after)) viewModelScope.launch(Dispatchers.IO) { CalendarSync.run(app); CalendarSync.schedule(app) }
    }
}
