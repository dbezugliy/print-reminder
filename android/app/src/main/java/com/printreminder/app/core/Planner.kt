package com.printreminder.app.core

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlin.math.roundToLong

private const val MIN = 60_000L
private val DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd")
private val DATE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

/** Decides what prints and when. No Android code, so all of it is unit tested. */
object Planner {
    fun dueAt(at: Long, allDay: Boolean, offset: Int, allDayMinutes: Int, zone: ZoneId): Long {
        if (!allDay) return at - offset * MIN
        val day = Instant.ofEpochMilli(at).atZone(zone).toLocalDate().minusDays((offset / DAY).toLong())
        return day.atTime(allDayMinutes / 60, allDayMinutes % 60).atZone(zone).toInstant().toEpochMilli()
    }

    /** Recomputes the scheduled jobs. Prints that already happened keep their id and are never queued again. */
    fun plan(t: Ticket, now: Long, allDayMinutes: Int, zone: ZoneId = ZoneId.systemDefault()): Ticket {
        val kept = t.jobs.filter { it.state != JobState.PENDING || it.offset == NOW }
        val at = t.at ?: return t.copy(jobs = kept)
        val fresh = t.offsets.distinct().mapNotNull { off ->
            val due = dueAt(at, t.allDay, off, allDayMinutes, zone)
            val id = "${t.id}:$off:$due"
            when {
                kept.any { it.id == id } -> null
                else -> t.jobs.find { it.id == id } ?: if (due < now - MIN) null else Job(id, off, due)
            }
        }
        return t.copy(jobs = kept + fresh)
    }

    data class Due(val print: List<Pair<String, String>>, val skip: Set<String>)

    /**
     * Jobs whose time has come. If several reminders of one ticket piled up while the printer was
     * unreachable, only the latest prints and the older ones are skipped.
     */
    fun due(tickets: List<Ticket>, now: Long): Due {
        val print = mutableListOf<Triple<Long, String, String>>()
        val skip = mutableSetOf<String>()
        for (t in tickets) {
            val ready = t.jobs.filter { it.state == JobState.PENDING && it.dueAt <= now }
            val (manual, timed) = ready.partition { it.offset == NOW }
            manual.forEach { print += Triple(it.dueAt, t.id, it.id) }
            timed.maxByOrNull { it.dueAt }?.let { last ->
                print += Triple(last.dueAt, t.id, last.id)
                timed.filter { it.id != last.id }.forEach { skip += it.id }
            }
        }
        return Due(print.sortedBy { it.first }.map { it.second to it.third }, skip)
    }

    /** The extra line on tickets that print ahead of their event, e.g. "In 3 hours - 2026-12-25 15:00". */
    fun advanceLine(t: Ticket, offset: Int, now: Long, zone: ZoneId = ZoneId.systemDefault()): String? {
        val at = t.at ?: return null
        val event = Instant.ofEpochMilli(at).atZone(zone)
        if (t.allDay) {
            val days = ChronoUnit.DAYS.between(Instant.ofEpochMilli(now).atZone(zone).toLocalDate(), event.toLocalDate())
            val date = event.format(DATE)
            return when {
                days == 0L -> null
                days == 1L -> "Tomorrow - $date"
                days > 1 -> "In $days days - $date"
                else -> "Was due - $date"
            }
        }
        var left = ((at - now) / MIN.toDouble()).roundToLong()
        if (offset > 0 && abs(left - offset) <= 2) left = offset.toLong()
        val time = event.format(DATE_TIME)
        return when {
            left > 0 -> "In ${duration(left)} - $time"
            left < -5 -> "Was due - $time"
            else -> null
        }
    }

    fun senderLines(t: Ticket, offset: Int, now: Long, zone: ZoneId = ZoneId.systemDefault()) =
        listOfNotNull(t.sender.trim().ifEmpty { null }, advanceLine(t, offset, now, zone))

    fun duration(minutes: Long): String {
        fun unit(n: Long, name: String) = if (n == 0L) null else "$n $name${if (n == 1L) "" else "s"}"
        val d = minutes / DAY; val h = minutes % DAY / 60; val m = minutes % 60
        return listOfNotNull(unit(d, "day"), unit(h, "hour"), if (d > 0) null else unit(m, "minute")).joinToString(" ")
    }

    fun offsetLabel(offset: Int, allDay: Boolean) = when {
        offset == 0 -> if (allDay) "Day of" else "On time"
        allDay && offset == DAY -> "Day before"
        else -> "${duration(offset.toLong())} before"
    }

    /** A print interrupted by the app being killed has an unknown result: ask, never resend. */
    fun recover(s: AppState) = s.copy(tickets = s.tickets.map { t ->
        t.copy(jobs = t.jobs.map { if (it.state == JobState.SENDING) it.copy(state = JobState.UNCONFIRMED) else it })
    })

    /** Calls off prints that are waiting for the printer. Later reminders of the same ticket stay scheduled. */
    fun cancelWaiting(t: Ticket, now: Long) = t.copy(jobs = t.jobs.mapNotNull {
        when {
            it.state != JobState.PENDING || it.dueAt > now -> it
            it.offset == NOW -> null
            else -> it.copy(state = JobState.SKIPPED, doneAt = now)
        }
    })

    enum class Kind { EVENT, BIRTHDAY, HOLIDAY, TASK }

    /** Start of the key of every Google task, followed by its account. */
    const val TASK_KEY = "task/"

    /** When a deleted ticket has no date: it stays deleted for as long as its task exists. */
    const val UNDATED = Long.MAX_VALUE

    /** [key] stays the same when the event is renamed or moved, so its ticket can follow it. Only tasks can lack a [begin]. */
    data class CalEvent(val key: String, val begin: Long?, val title: String, val allDay: Boolean, val kind: Kind = Kind.EVENT, val repeating: Boolean = false)

    private val BIRTHDAY = Regex("birthday|\\bb-?day\\b", RegexOption.IGNORE_CASE)

    /** Android doesn't label these, so go by the calendar they come from, or an all-day title. */
    fun kindOf(calendar: String, owner: String, title: String, allDay: Boolean) = when {
        "holiday" in calendar.lowercase() || "holiday" in owner.lowercase() -> Kind.HOLIDAY
        "birthday" in calendar.lowercase() || owner.startsWith("addressbook#contacts") || allDay && BIRTHDAY.containsMatchIn(title) -> Kind.BIRTHDAY
        else -> Kind.EVENT
    }

    fun accepts(e: CalEvent, s: Settings): Boolean {
        fun hit(words: List<String>) = words.any { it.isNotBlank() && e.title.contains(it.trim(), ignoreCase = true) }
        val kindOk = when (e.kind) {
            Kind.HOLIDAY -> s.includeHolidays
            Kind.BIRTHDAY -> s.includeBirthdays
            Kind.TASK -> true
            Kind.EVENT -> (s.includeAllDay || !e.allDay) && (s.includeRepeating || !e.repeating)
        }
        if (e.title.isBlank() || !kindOk || hit(s.excludeWords)) return false
        return s.onlyWords.all { it.isBlank() } || hit(s.onlyWords)
    }

    /** End of the period that becomes tickets. Reaches further only when a reminder has to print earlier than that. */
    fun calendarEnd(s: Settings, now: Long, zone: ZoneId = ZoneId.systemDefault()): Long {
        val longest = ((s.eventOffsets + s.allDayOffsets).maxOrNull() ?: 0) / DAY
        return startOf(Instant.ofEpochMilli(now).atZone(zone).toLocalDate().plusDays(maxOf(s.calendarDays, longest + 1) + 1L), zone)
    }

    /**
     * Applies the current calendar and task contents to the backlog. [events] must cover everything from [now] to [until],
     * except for keys where [wasRead] is false: their source couldn't be read, so their tickets stay as they are.
     */
    fun mergeCalendar(state: AppState, events: List<CalEvent>, now: Long, until: Long, zone: ZoneId = ZoneId.systemDefault(), wasRead: (String) -> Boolean = { true }): AppState {
        val s = state.settings
        val known = state.tickets.mapNotNull { it.calKey }.toSet()
        // The same event often exists in both Google and Samsung Calendar. Keep the copy that already has a ticket.
        val wanted = events.filter { (it.begin == null || it.begin < until) && accepts(it, s) }
            .groupBy { Triple(it.title.trim().lowercase(), it.begin, it.allDay) }.values
            .filter { copies -> copies.none { it.key in state.dismissed } }
            .map { copies -> copies.sortedWith(compareBy({ it.key !in known }, { it.key })).first() }
            .associateBy { it.key }
        val today = startOf(Instant.ofEpochMilli(now).atZone(zone).toLocalDate(), zone)

        val updated = state.tickets.mapNotNull { t ->
            if (t.calKey == null || !wasRead(t.calKey)) return@mapNotNull t
            wanted[t.calKey]?.let { return@mapNotNull follow(t, it, s, now, zone) }
            // Deleted from the calendar, filtered out or too far ahead. Events that already happened are left alone.
            val at = t.calAt ?: t.at
            val upcoming = at == null || if (t.allDay) at >= today else at > now
            val done = t.jobs.filter { it.state != JobState.PENDING }
            when {
                !upcoming || done.isNotEmpty() && done.size == t.jobs.size -> t
                done.isEmpty() -> null
                else -> t.copy(jobs = done)
            }
        }
        val added = wanted.values.filter { it.key !in known }.map { e ->
            follow(Ticket("cal-${e.key}", "", calKey = e.key, createdAt = now), e, s, now, zone)
        }.filter { it.jobs.isNotEmpty() || it.at == null }
        // A ticket the user deleted stays deleted, also when its event moves to another time.
        val begins = events.associate { it.key to (it.begin ?: UNDATED) }
        val dismissed = state.dismissed.mapValues { begins[it.key] ?: it.value }.filter { (key, at) -> at >= today && (at != UNDATED || key in begins || !wasRead(key)) }
        return state.copy(tickets = updated + added, dismissed = dismissed)
    }

    /** Brings a ticket in line with its event. After a manual edit, only what changed in the calendar is applied. */
    private fun follow(t: Ticket, e: CalEvent, s: Settings, now: Long, zone: ZoneId): Ticket {
        val title = e.title.trim()
        val moved = e.begin != t.calAt
        if (t.archived && !moved) return t
        val usual = offsetsFor(e, s)
        val next = if (!t.edited) t.copy(note = title, at = e.begin, allDay = e.allDay, offsets = usual)
        else t.copy(
            note = if (title != t.calTitle) title else t.note,
            at = if (moved) e.begin else t.at,
            allDay = if (moved) e.allDay else t.allDay,
            offsets = if (e.begin == null && moved) emptyList() else if (moved && (e.allDay != t.allDay || t.offsets.isEmpty())) usual else t.offsets,
        )
        return plan(next.copy(calTitle = title, calAt = e.begin), now, s.allDayMinutes, zone)
    }

    private fun offsetsFor(e: CalEvent, s: Settings) = if (e.begin == null) emptyList() else if (e.allDay) s.allDayOffsets else s.eventOffsets

    fun startOf(date: LocalDate, zone: ZoneId = ZoneId.systemDefault()) = date.atStartOfDay(zone).toInstant().toEpochMilli()
}
