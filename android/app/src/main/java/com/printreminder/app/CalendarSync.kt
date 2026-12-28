package com.printreminder.app

import android.Manifest
import android.accounts.Account
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.ContentResolver
import android.content.Context
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.CalendarContract
import android.provider.CalendarContract.Calendars
import android.provider.CalendarContract.Instances
import android.util.Log
import com.printreminder.app.core.CalRef
import com.printreminder.app.core.DAY
import com.printreminder.app.core.Planner
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

/** A calendar on this phone. [synced] is false when its app was told not to download the events. [main] is the account's own calendar. */
data class PhoneCalendar(val ref: CalRef, val synced: Boolean, val main: Boolean)

enum class CalLink(val text: String) {
    OFF("No calendar connected"), CONNECTED("Connected"), NO_ACCESS("Calendar access is off"),
    MISSING("A calendar is missing"), ERROR("Couldn't read the calendar"),
    TASKS("Couldn't read Google Tasks"),
}

/** Reads the calendars on this phone (Google and Samsung alike). Never writes to them. */
object CalendarSync {
    private const val WATCH = 2
    private const val PERIODIC = 3
    private const val DAY_MS = DAY * 60_000L
    private val status = MutableStateFlow(CalLink.OFF)
    val link = status.asStateFlow()

    fun allowed(c: Context) = c.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED

    fun calendars(c: Context): List<PhoneCalendar> {
        if (!allowed(c)) return emptyList()
        val cols = arrayOf(Calendars._ID, Calendars.CALENDAR_DISPLAY_NAME, Calendars.ACCOUNT_NAME, Calendars.ACCOUNT_TYPE, Calendars.SYNC_EVENTS, Calendars.IS_PRIMARY, Calendars.OWNER_ACCOUNT)
        return c.contentResolver.query(Calendars.CONTENT_URI, cols, null, null, "${Calendars.ACCOUNT_TYPE}, ${Calendars.ACCOUNT_NAME}, ${Calendars.CALENDAR_DISPLAY_NAME}")?.use {
            buildList {
                while (it.moveToNext()) {
                    val type = it.getString(3) ?: ""
                    add(PhoneCalendar(CalRef(it.getLong(0), it.getString(1) ?: "Calendar", it.getString(2) ?: "", type), type != GOOGLE || it.getInt(4) == 1,
                        it.getInt(5) == 1 || it.getString(6).orEmpty().equals(it.getString(2).orEmpty(), ignoreCase = true)))
                }
            }
        } ?: emptyList()
    }

    const val GOOGLE = "com.google"

    fun find(ref: CalRef, on: List<PhoneCalendar>) = on.find { it.ref.id == ref.id && it.ref.account == ref.account && it.ref.type == ref.type }
        ?: on.find { it.ref.copy(id = 0) == ref.copy(id = 0) }

    /** Updates the backlog. Tickets from a calendar or task account that can't be read are left as they were. Uses the internet for tasks, so never on the main thread. */
    @Synchronized
    fun run(app: App, force: Boolean = false): CalLink {
        fun safely() = try { sync(app) } catch (e: Exception) { Log.e("CalendarSync", "Sync failed", e); CalLink.ERROR }
        val stale = GoogleTasks.stale(app.store.state.value.settings.taskAccounts, force)
        var result = safely()
        // The calendar is already up to date by now; tasks follow once Google has answered.
        if (stale.isNotEmpty()) { GoogleTasks.refresh(app, stale); result = safely() }
        status.value = result
        return result
    }

    private fun sync(app: App): CalLink {
        val settings = app.store.state.value.settings
        val now = System.currentTimeMillis()
        val until = Planner.calendarEnd(settings, now)
        var link = CalLink.OFF
        // Null means the calendars couldn't be read.
        var events: List<Planner.CalEvent>? = emptyList()
        if (settings.calendars.isNotEmpty()) {
            val access = allowed(app)
            val phone = if (access) calendars(app) else emptyList()
            val ids = settings.calendars.mapNotNull { find(it, phone)?.ref?.id }.toSet()
            events = if (access) try { read(app, now - DAY_MS, until + DAY_MS, ids) } catch (e: Exception) { Log.e("CalendarSync", "Read failed", e); null } else null
            link = if (!access) CalLink.NO_ACCESS else if (events == null) CalLink.ERROR else if (ids.size < settings.calendars.size) CalLink.MISSING else CalLink.CONNECTED
        }
        val tasks = settings.taskAccounts.associateWith { GoogleTasks.events(it) }
        if (tasks.isNotEmpty() && link in listOf(CalLink.OFF, CalLink.CONNECTED))
            link = if (tasks.keys.any { it in GoogleTasks.problems.value }) CalLink.TASKS else CalLink.CONNECTED
        val unread = tasks.filterValues { it == null }.keys.map(GoogleTasks::prefix)
        app.store.update { s ->
            Planner.mergeCalendar(s, events.orEmpty() + tasks.values.flatMap { it.orEmpty() }, now, until) { key ->
                if (key.startsWith(Planner.TASK_KEY)) unread.none(key::startsWith) else events != null
            }
        }
        return link
    }

    /** Asks Google and Samsung to fetch changes made on other devices. They arrive later, through [watch] or the open app. */
    fun fetch(c: Context, refs: List<CalRef>) = refs.map { Account(it.account, it.type) }.distinct().forEach { a ->
        runCatching {
            ContentResolver.requestSync(a, CalendarContract.AUTHORITY, Bundle().apply {
                putBoolean(ContentResolver.SYNC_EXTRAS_MANUAL, true); putBoolean(ContentResolver.SYNC_EXTRAS_EXPEDITED, true)
            })
        }
    }

    private fun read(c: Context, from: Long, until: Long, ids: Set<Long>): List<Planner.CalEvent>? {
        val uri = Instances.CONTENT_URI.buildUpon().appendPath("$from").appendPath("$until").build()
        val cols = arrayOf(Instances.EVENT_ID, Instances.BEGIN, Instances.TITLE, Instances.ALL_DAY, Instances.CALENDAR_ID,
            Instances.OWNER_ACCOUNT, Instances.CALENDAR_DISPLAY_NAME, Instances.SELF_ATTENDEE_STATUS, Instances.STATUS,
            Instances.RRULE, Instances.RDATE, Instances.ORIGINAL_ID, Instances.ORIGINAL_INSTANCE_TIME)
        return c.contentResolver.query(uri, cols, null, null, Instances.BEGIN)?.use { q ->
            buildList {
                while (q.moveToNext()) {
                    if (q.getLong(4) !in ids) continue
                    if (q.getInt(7) == CalendarContract.Attendees.ATTENDEE_STATUS_DECLINED) continue
                    if (!q.isNull(8) && q.getInt(8) == CalendarContract.Events.STATUS_CANCELED) continue
                    val allDay = q.getInt(3) == 1
                    // All-day events are stored as UTC midnight; move them to local midnight.
                    fun day(ms: Long) = Instant.ofEpochMilli(ms).atZone(if (allDay) ZoneOffset.UTC else ZoneId.systemDefault()).toLocalDate()
                    val begin = q.getLong(1)
                    val series = !q.getString(9).isNullOrEmpty() || !q.getString(10).isNullOrEmpty()
                    // One occurrence moved out of a series is a separate event that points back to its original day.
                    val changed = !q.isNull(11) && !q.isNull(12)
                    val key = when {
                        changed -> "${q.getLong(11)}/${day(q.getLong(12))}"
                        series -> "${q.getLong(0)}/${day(begin)}"
                        else -> "${q.getLong(0)}"
                    }
                    val title = q.getString(2) ?: ""
                    add(Planner.CalEvent(key, if (allDay) Planner.startOf(day(begin)) else begin, title, allDay,
                        Planner.kindOf(q.getString(6) ?: "", q.getString(5) ?: "", title, allDay), series || changed))
                }
            }
        }
    }

    fun schedule(c: Context) {
        val jobs = c.getSystemService(JobScheduler::class.java)
        // The open app syncs by itself, so with background printing off nothing needs to run.
        if (!c.app.store.state.value.settings.background) { jobs.cancel(PERIODIC); jobs.cancel(WATCH); return }
        val name = ComponentName(c, CalendarJob::class.java)
        if (jobs.getPendingJob(PERIODIC) == null) jobs.schedule(JobInfo.Builder(PERIODIC, name).setPeriodic(6 * 60 * 60_000L).setPersisted(true).build())
        if (allowed(c) && jobs.getPendingJob(WATCH) == null) watch(c)
    }

    /** Runs shortly after any calendar app changes an event. Such jobs fire once, so each run sets the next. */
    fun watch(c: Context) {
        c.getSystemService(JobScheduler::class.java).schedule(JobInfo.Builder(WATCH, ComponentName(c, CalendarJob::class.java))
            .addTriggerContentUri(JobInfo.TriggerContentUri(CalendarContract.CONTENT_URI, JobInfo.TriggerContentUri.FLAG_NOTIFY_FOR_DESCENDANTS))
            .setTriggerContentUpdateDelay(5_000).setTriggerContentMaxDelay(60_000).build())
    }
}

class CalendarJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        app.scope.launch {
            CalendarSync.run(app)
            jobFinished(params, false)
            if (params.triggeredContentUris != null || params.triggeredContentAuthorities != null) CalendarSync.schedule(app)
        }
        return true
    }

    override fun onStopJob(params: JobParameters) = false
}
