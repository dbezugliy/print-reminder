package com.printreminder.app

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.util.AtomicFile
import android.util.Log
import androidx.core.app.NotificationCompat
import com.printreminder.app.core.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

const val CHANNEL_WORK = "work"
const val CHANNEL_ALERT = "alert"

class App : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    lateinit var store: Store private set
    lateinit var printer: Printer private set
    lateinit var engine: PrintEngine private set

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java).createNotificationChannels(listOf(
            NotificationChannel(CHANNEL_WORK, "Printing now", NotificationManager.IMPORTANCE_LOW),
            NotificationChannel(CHANNEL_ALERT, "Printer needs attention", NotificationManager.IMPORTANCE_DEFAULT),
        ))
        store = Store(this)
        printer = Printer(this)
        engine = PrintEngine(this)
        Scheduler.reschedule(this)
        CalendarSync.schedule(this)
    }
}

val Context.app get() = applicationContext as App

/** All app data, held in memory and mirrored to one JSON file. */
class Store(private val app: App) {
    private val file = AtomicFile(File(app.filesDir, "state.json"))
    private val flow = MutableStateFlow(load())
    val state = flow.asStateFlow()
    private var saved = flow.value

    private fun load(): AppState {
        if (!file.baseFile.exists()) return AppState()
        return try {
            Planner.recover(Json.read(file.readFully().decodeToString()))
        } catch (e: Exception) {
            Log.e("Store", "Unreadable data file, keeping a copy", e)
            file.baseFile.copyTo(File(app.filesDir, "state-unreadable.json"), overwrite = true)
            AppState()
        }
    }

    /** Applies a change, and returns only once it is safely on disk. */
    fun update(change: (AppState) -> AppState): AppState = apply(change).also { persist() }

    /** Applies a change at once and saves it in the background, so the screen never waits for storage. */
    fun post(change: (AppState) -> AppState): AppState = apply(change).also {
        app.scope.launch(Dispatchers.IO) { try { persist() } catch (e: Exception) { Log.e("Store", "Save failed", e) } }
    }

    @Synchronized
    private fun apply(change: (AppState) -> AppState): AppState = change(flow.value).also { flow.value = it }

    /** Always writes the newest state, so saves can't overtake each other. */
    private fun persist() { synchronized(file) {
        val now = flow.value
        if (now === saved) return
        val out = file.startWrite()
        try {
            out.write(Json.write(now).toByteArray())
            file.finishWrite(out)
        } catch (e: Exception) {
            file.failWrite(out)
            throw e
        }
        saved = now
        Scheduler.reschedule(app, now)
    } }

    fun ticket(id: String, change: (Ticket) -> Ticket) =
        post { s -> s.copy(tickets = s.tickets.map { if (it.id == id) change(it) else it }) }

    /** Marks a job as sending, on disk. False if it was cancelled or deleted in the meantime. */
    fun claim(ticketId: String, jobId: String): Boolean {
        var ok = false
        update { s ->
            ok = s.tickets.any { t -> t.id == ticketId && t.jobs.any { it.id == jobId && it.state == JobState.PENDING } }
            if (ok) set(s, ticketId, jobId, JobState.SENDING) else s
        }
        return ok
    }

    fun job(ticketId: String, jobId: String, state: JobState) = update { set(it, ticketId, jobId, state) }

    private fun set(s: AppState, ticketId: String, jobId: String, state: JobState) = s.copy(tickets = s.tickets.map { t ->
        if (t.id != ticketId) t
        else t.copy(jobs = t.jobs.map { if (it.id == jobId) it.copy(state = state, doneAt = System.currentTimeMillis()) else it })
    })
}

data class PrintReport(val printed: Int = 0, val waiting: Link? = null, val unknown: Int = 0)

/** The only place that prints. Everything due goes through here, one ticket at a time. */
class PrintEngine(private val app: App) {
    private val lock = Mutex()
    val link = MutableStateFlow(Link.CHECKING)

    suspend fun runDue(): PrintReport = lock.withLock {
        var printed = 0
        var unknown = 0
        val due = Planner.due(app.store.state.value.tickets, System.currentTimeMillis())
        if (due.skip.isNotEmpty()) app.store.update { s ->
            s.copy(tickets = s.tickets.map { t -> t.copy(jobs = t.jobs.map { if (it.id in due.skip) it.copy(state = JobState.SKIPPED) else it }) })
        }
        for ((ticketId, jobId) in due.print) {
            // Re-read: it may have been edited or deleted while earlier tickets were printing.
            val state = app.store.state.value
            val t = state.tickets.find { it.id == ticketId } ?: continue
            val job = t.jobs.find { it.id == jobId && it.state == JobState.PENDING } ?: continue
            val data = render(t, job.offset).toEscPos()
            // Claimed on disk first, so a crash can never lead to a second copy.
            when (val r = app.printer.send(state.settings.host, state.settings.port, data) { app.store.claim(ticketId, jobId) }) {
                SendResult.Printed -> { app.store.job(ticketId, jobId, JobState.PRINTED); printed++; link.value = Link.CONNECTED }
                SendResult.Unknown -> { app.store.job(ticketId, jobId, JobState.UNCONFIRMED); unknown++; notifyUnknown(t) }
                SendResult.Cancelled -> {}
                is SendResult.NotSent -> {
                    link.value = r.link
                    if (r.link != Link.DISCONNECTED) alert(1, r.link.text, "Tickets are waiting to print.")
                    return PrintReport(printed, r.link, unknown)
                }
            }
        }
        if (printed > 0) app.getSystemService(NotificationManager::class.java).cancel(1)
        PrintReport(printed, null, unknown)
    }

    fun render(t: Ticket, offset: Int, now: Long = System.currentTimeMillis()) = TicketRenderer.of(app, app.store.state.value.settings.ticketFont).render(
        t.note, Planner.senderLines(t, offset, now), t.priority, LocalDateTime.ofInstant(Instant.ofEpochMilli(now), ZoneId.systemDefault()),
    )

    suspend fun refreshLink(): Link {
        val s = app.store.state.value.settings
        return app.printer.status(s.host, s.port).also { link.value = it }
    }

    /** Drops the "waiting to print" alert once nothing is waiting. */
    fun clearAlert() {
        if (Planner.due(app.store.state.value.tickets, System.currentTimeMillis()).print.isEmpty())
            app.getSystemService(NotificationManager::class.java).cancel(1)
    }

    private fun notifyUnknown(t: Ticket) = alert(t.id.hashCode(), "Did this ticket print?", "${t.note}\nThe connection dropped while printing. Open the app to confirm.")

    private fun alert(id: Int, title: String, text: String) {
        if (!app.store.state.value.settings.alerts) return
        val open = PendingIntent.getActivity(app, 0, Intent(app, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val n = NotificationCompat.Builder(app, CHANNEL_ALERT).setSmallIcon(R.drawable.ic_print).setContentTitle(title)
            .setContentText(text).setStyle(NotificationCompat.BigTextStyle().bigText(text)).setContentIntent(open).setAutoCancel(true).build()
        // Silently does nothing when the user has not allowed notifications.
        app.getSystemService(NotificationManager::class.java).notify(id, n)
    }
}
