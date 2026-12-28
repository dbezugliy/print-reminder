package com.printreminder.app

import com.printreminder.app.core.*
import org.junit.Assert.*
import org.junit.Test
import java.time.*

class CoreTest {
    private val zone = ZoneId.of("America/New_York")
    private fun ms(s: String) = LocalDateTime.parse(s).atZone(zone).toInstant().toEpochMilli()
    private val now = ms("2026-12-25T12:00")
    private fun plan(t: Ticket, at: Long = now) = Planner.plan(t, at, 480, zone)

    // --- printing: byte-for-byte what the PC backend sends ---
    @Test fun bytesMatchBackend() = listOf("short", "sender", "word").forEach { n ->
        val gray = javaClass.getResource("/$n.gray")!!.readBytes()
        val px = IntArray(gray.size) { val v = gray[it].toInt() and 0xFF; (0xFF shl 24) or (v shl 16) or (v shl 8) or v }
        assertArrayEquals(n, javaClass.getResource("/$n.bin")!!.readBytes(), EscPos.encode(px, px.size / EscPos.WIDTH))
    }

    // --- planning and duplicates ---
    private val dentist = Ticket("t", "Dentist", at = ms("2026-12-25T15:00"), offsets = listOf(0, 60, 180))

    @Test fun plansFutureOffsetsOnly() {
        val t = plan(dentist, ms("2026-12-25T13:30"))
        assertEquals(listOf(0, 60), t.jobs.map { it.offset })
    }

    @Test fun replanningNeverRequeuesAPrintedJob() {
        val t = plan(dentist)
        val printed = t.copy(jobs = t.jobs.map { if (it.offset == 180) it.copy(state = JobState.PRINTED) else it })
        val again = plan(printed.copy(note = "Dentist!"))
        assertEquals(3, again.jobs.size)
        assertEquals(JobState.PRINTED, again.jobs.single { it.offset == 180 }.state)
    }

    @Test fun overdueJobSurvivesReplan() {
        val t = plan(dentist)
        assertEquals(3, plan(t, ms("2026-12-25T14:30")).jobs.size)
    }

    @Test fun piledUpRemindersPrintOnce() {
        val t = plan(dentist)
        val due = Planner.due(listOf(t), ms("2026-12-25T14:30"))
        assertEquals(1, due.print.size)
        assertEquals(60, t.jobs.single { it.id == due.print[0].second }.offset)
        assertEquals(1, due.skip.size)
    }

    @Test fun interruptedPrintIsNotResent() {
        val t = plan(dentist).let { t -> t.copy(jobs = t.jobs.map { it.copy(state = JobState.SENDING) }) }
        val r = Planner.recover(AppState(listOf(t)))
        assertTrue(r.tickets[0].needsAnswer)
        assertTrue(Planner.due(r.tickets, Long.MAX_VALUE).print.isEmpty())
    }

    @Test fun allDayPrintsAtChosenTimeDayBeforeAndDayOf() {
        val t = plan(Ticket("b", "Birthday", at = ms("2026-12-27T00:00"), allDay = true, offsets = listOf(0, DAY)))
        assertEquals(setOf(ms("2026-12-27T08:00"), ms("2026-12-26T08:00")), t.jobs.map { it.dueAt }.toSet())
    }

    // --- sender line ---
    @Test fun advanceLine() {
        fun line(off: Int, at: String) = Planner.advanceLine(dentist, off, ms(at), zone)
        assertEquals("In 3 hours - 2026-12-25 15:00", line(180, "2026-12-25T12:00:20"))
        assertEquals("In 2 hours 15 minutes - 2026-12-25 15:00", line(180, "2026-12-25T12:45"))
        assertNull(line(0, "2026-12-25T15:00:05"))
        assertEquals("Was due - 2026-12-25 15:00", line(60, "2026-12-25T18:00"))
        val b = Ticket("b", "Birthday", at = ms("2026-12-26T00:00"), allDay = true)
        assertEquals("Tomorrow - 2026-12-26", Planner.advanceLine(b, DAY, now, zone))
        assertEquals("1 day before", Planner.offsetLabel(DAY, false))
    }

    // --- storage ---
    @Test fun stateRoundTrips() {
        val s = AppState(listOf(plan(dentist), Ticket("x", "No date \"quoted\"\nline")),
            Settings(host = "192.168.0.87", calendars = listOf(CalRef(4, "Home", "me", "LOCAL")), calendarDays = 30, includeBirthdays = false, look = "cork", ticketFont = "serif", excludeWords = listOf("gym"), textScale = 1.25f, background = false, alerts = false, taskAccounts = listOf("a@x.com"),
                customThemes = listOf(Palette("c", "Mine", 0xFF000000, 0xFF111111, 0xFFFFFFFF, 0xFFFF8800))),
            mapOf("5@7" to 9L))
        assertEquals(s, Json.read(Json.write(s)))
    }

    @Test fun backgroundAndAlertsStayOnAfterUpdating() {
        val old = Json.write(AppState()).replace("\"background\":true", "\"x\":1").replace("\"alerts\":true", "\"y\":1")
        val s = Json.read(old).settings
        assertTrue(s.background && s.alerts)
    }

    @Test fun oldDefaultsBecomeTheNewOnes() {
        val v1 = Json.write(AppState(settings = Settings(themeId = "carbon"))).replace("\"version\":3", "\"version\":1")
        assertEquals("black", Json.read(v1).settings.themeId)
        assertEquals("carbon", Json.read(Json.write(AppState(settings = Settings(themeId = "carbon")))).settings.themeId)
    }

    @Test fun oldDefaultFontsMoveOnceOnly() {
        val chosen = AppState(settings = Settings(headingFont = "system", bodyFont = "system"))
        val old = Json.read(Json.write(chosen).replace("\"version\":3", "\"version\":2")).settings
        assertEquals("ticket" to "mono", old.headingFont to old.bodyFont)
        assertEquals("picking System later sticks", chosen, Json.read(Json.write(chosen)))
        val serif = AppState(settings = Settings(bodyFont = "serif"))
        assertEquals("serif", Json.read(Json.write(serif).replace("\"version\":3", "\"version\":2")).settings.bodyFont)
    }

    // --- cancelling ---
    @Test fun cancelStopsWaitingPrintOnly() {
        val t = plan(dentist).let { it.copy(jobs = it.jobs + Job("t:now:1", NOW, now)) }
        val at = ms("2026-12-25T12:30")
        val c = Planner.cancelWaiting(t, at)
        assertTrue(Planner.due(listOf(c), at).print.isEmpty())
        assertEquals(setOf(0, 60), c.jobs.filter { it.state == JobState.PENDING }.map { it.offset }.toSet())
        // Replanning, as a sync does, must not bring it back.
        assertTrue(Planner.due(listOf(plan(c, at)), at).print.isEmpty())
        val saved = Planner.cancelWaiting(Ticket("x", "Milk", jobs = listOf(Job("x:now:1", NOW, now))), now)
        assertFalse(saved.archived)
        assertNull(saved.nextDue)
    }

    // --- calendar ---
    private fun ev(key: String, at: String, title: String, allDay: Boolean = false, kind: Planner.Kind = Planner.Kind.EVENT, repeating: Boolean = false) =
        Planner.CalEvent(key, ms(at), title, allDay, kind, repeating)
    private val until = ms("2027-01-10T00:00")
    private fun merge(s: AppState, vararg e: Planner.CalEvent) = Planner.mergeCalendar(s, e.toList(), now, until, zone)
    private val meeting = ev("1", "2026-12-26T10:00", "Meeting")
    private fun edit(s: AppState, f: (Ticket) -> Ticket) = s.copy(tickets = s.tickets.map { plan(f(it).copy(edited = true)) })

    @Test fun calendarFilters() {
        val events = arrayOf(meeting, ev("2", "2026-12-26T11:00", "GYM class"), ev("3", "2027-01-01T00:00", "New Year's Day", true, Planner.Kind.HOLIDAY),
            ev("4", "2026-12-28T00:00", "Mum's birthday", true, Planner.Kind.BIRTHDAY), ev("5", "2026-12-29T09:00", "Standup", repeating = true), ev("9", "2026-12-26T10:00", "meeting "))
        fun notes(s: Settings) = merge(AppState(settings = s), *events).tickets.map { it.note }
        assertEquals(listOf("Meeting", "Mum's birthday", "Standup"), notes(Settings(excludeWords = listOf("gym"))))
        assertEquals(listOf("Meeting", "GYM class"), notes(Settings(includeBirthdays = false, includeRepeating = false)))
        assertTrue("New Year's Day" in notes(Settings(includeHolidays = true)))
        assertEquals(listOf("Mum's birthday"), notes(Settings(includeAllDay = false, onlyWords = listOf("birthday"))))
    }

    @Test fun recognisesKinds() {
        fun kind(cal: String, owner: String, title: String, allDay: Boolean = true) = Planner.kindOf(cal, owner, title, allDay)
        assertEquals(Planner.Kind.HOLIDAY, kind("Holidays in United States", "en.usa#holiday@group.v.calendar.google.com", "Labor Day"))
        assertEquals(Planner.Kind.BIRTHDAY, kind("Contacts' birthdays", "", "Sam"))
        assertEquals(Planner.Kind.BIRTHDAY, kind("me", "me", "Sam's Birthday"))
        assertEquals(Planner.Kind.EVENT, kind("me", "me", "Buy birthday cake", false))
    }

    @Test fun onlyTheChosenPeriodBecomesTickets() {
        assertEquals(ms("2027-01-02T00:00"), Planner.calendarEnd(Settings(), now, zone))
        assertEquals(ms("2027-01-25T00:00"), Planner.calendarEnd(Settings(calendarDays = 30), now, zone))
        val far = ev("7", "2027-01-20T10:00", "Far away")
        assertTrue(merge(AppState(), far).tickets.isEmpty())
        val month = Planner.mergeCalendar(AppState(), listOf(far), now, ms("2027-01-25T00:00"), zone)
        assertEquals(1, month.tickets.size)
        assertTrue("back to a week", merge(month, far).tickets.isEmpty())
    }

    @Test fun calendarSyncIsIdempotentAndFollowsChanges() {
        val a = merge(AppState(), meeting)
        assertEquals(a, merge(a, meeting))
        val moved = merge(a, ev("1", "2026-12-26T14:00", "Big meeting")).tickets.single()
        assertEquals(a.tickets[0].id, moved.id)
        assertEquals("Big meeting", moved.note)
        assertEquals(listOf(ms("2026-12-26T13:00")), moved.jobs.map { it.dueAt })
        assertTrue(merge(a).tickets.isEmpty())
    }

    @Test fun editedTicketKeepsEditsButFollowsTheEvent() {
        val e = edit(merge(AppState(), meeting)) { it.copy(note = "Mine", priority = 2, offsets = listOf(10)) }
        assertEquals(e, merge(e, meeting))
        val moved = merge(e, ev("1", "2026-12-26T14:00", "Meeting")).tickets.single()
        assertEquals("Mine", moved.note)
        assertEquals(2, moved.priority)
        assertEquals(listOf(ms("2026-12-26T13:50")), moved.jobs.map { it.dueAt })
        assertEquals("Renamed", merge(e, ev("1", "2026-12-26T10:00", "Renamed")).tickets.single().note)
        assertTrue("deleted event", merge(e).tickets.isEmpty())
    }

    @Test fun ticketPostponedByHandOutlivesItsEvent() {
        val e = edit(merge(AppState(), ev("1", "2026-12-25T14:00", "Call"))) { it.copy(at = ms("2026-12-28T09:00")) }
        val later = ms("2026-12-27T12:00")
        assertEquals(1, Planner.mergeCalendar(e, emptyList(), later, until, zone).tickets.size)
    }

    @Test fun printedTicketPrintsAgainOnlyIfItsEventMoves() {
        val a = merge(AppState(), meeting)
        val done = a.copy(tickets = a.tickets.map { t -> t.copy(jobs = t.jobs.map { it.copy(state = JobState.PRINTED) }) })
        assertEquals(done, merge(done, meeting))
        assertTrue(merge(done, ev("1", "2026-12-26T10:00", "Renamed")).tickets.single().archived)
        val moved = merge(done, ev("1", "2026-12-27T10:00", "Meeting")).tickets.single()
        assertEquals(1, moved.jobs.count { it.state == JobState.PENDING })
        assertEquals("history kept, no reprint", done, merge(done))
    }

    @Test fun cancelledEventStopsItsRemainingReminders() {
        val a = merge(AppState(settings = Settings(eventOffsets = listOf(0, 60))), meeting)
        val half = a.copy(tickets = a.tickets.map { t -> t.copy(jobs = t.jobs.map { if (it.offset == 60) it.copy(state = JobState.PRINTED) else it }) })
        assertTrue(merge(half).tickets.single().archived)
    }

    @Test fun deletedCalendarTicketStaysDeleted() {
        val s = AppState(dismissed = mapOf("1" to meeting.begin!!))
        val later = ev("1", "2026-12-28T10:00", "Meeting")
        val r = merge(s, later)
        assertTrue(r.tickets.isEmpty())
        assertEquals(later.begin, r.dismissed["1"])
        assertTrue("nor through its copy in another calendar", merge(s, meeting, meeting.copy(key = "2")).tickets.isEmpty())
    }

    @Test fun addingASecondCalendarKeepsTheExistingTicket() {
        val a = merge(AppState(), meeting.copy(key = "5"))
        assertEquals(a, merge(a, meeting.copy(key = "2"), meeting.copy(key = "5")))
    }

    // --- Google Tasks ---
    private fun task(id: String, title: String, day: String, account: String = "a@x.com") =
        Planner.CalEvent("${Planner.TASK_KEY}$account/$id", ms("${day}T00:00"), title, true, Planner.Kind.TASK)

    @Test fun datedTasksPrintLikeAllDayEventsWhateverTheAllDayFilterSays() {
        val s = merge(AppState(settings = Settings(includeAllDay = false)), task("1", "Pay rent", "2026-12-27"))
        assertEquals(listOf(ms("2026-12-27T08:00")), s.tickets.single().jobs.map { it.dueAt })
        assertTrue(merge(s).tickets.isEmpty()) // finished or deleted
    }

    @Test fun undatedTasksWaitUnscheduledAndKeepADateGivenInTheApp() {
        val e = Planner.CalEvent("${Planner.TASK_KEY}a@x.com/1", null, "Fix bike", false, Planner.Kind.TASK)
        val s = merge(AppState(), e)
        val t = s.tickets.single()
        assertTrue(t.at == null && t.jobs.isEmpty() && !t.archived)
        assertEquals(s, merge(s, e))
        // Scheduled by hand: stays through a sync, and follows a new title.
        val mine = s.copy(tickets = listOf(plan(t.copy(at = ms("2026-12-27T15:00"), offsets = listOf(60), edited = true))))
        val after = merge(mine, e.copy(title = "Fix the bike")).tickets.single()
        assertEquals("Fix the bike", after.note)
        assertEquals(listOf(ms("2026-12-27T14:00")), after.jobs.map { it.dueAt })
        // Finished in Google Tasks: gone, unless it couldn't be read.
        assertTrue(merge(s).tickets.isEmpty())
        assertTrue(merge(mine).tickets.isEmpty())
        assertEquals(s.tickets, Planner.mergeCalendar(s, emptyList(), now, until, zone) { false }.tickets)
        // Gets a date in Google Tasks, and loses it again.
        val dated = merge(s, task("1", "Fix bike", "2026-12-27"))
        assertEquals(listOf(ms("2026-12-27T08:00")), dated.tickets.single().jobs.map { it.dueAt })
        assertEquals(s.tickets, merge(dated, e).tickets)
    }

    @Test fun deletedUndatedTaskStaysDeletedWhileItExists() {
        val e = Planner.CalEvent("${Planner.TASK_KEY}a@x.com/1", null, "Fix bike", false, Planner.Kind.TASK)
        val gone = Json.read(Json.write(AppState(dismissed = mapOf(e.key to Planner.UNDATED))))
        assertTrue(merge(merge(gone, e), e).tickets.isEmpty())
        assertEquals(1, Planner.mergeCalendar(gone, emptyList(), now, until, zone) { false }.dismissed.size)
        assertTrue(merge(gone).dismissed.isEmpty())
    }

    @Test fun sourcesThatCannotBeReadKeepTheirTickets() {
        val s = merge(AppState(), task("1", "A", "2026-12-27"), task("2", "B", "2026-12-27", "b@x.com"), Planner.CalEvent("9", ms("2026-12-27T10:00"), "Event", false))
        assertEquals(3, s.tickets.size)
        fun left(read: (String) -> Boolean) = Planner.mergeCalendar(s, emptyList(), now, until, zone, read).tickets.map { it.note }
        assertEquals(listOf("A"), left { !it.startsWith("task/a@x.com/") })
        assertEquals(listOf("Event"), left { it.startsWith("task/") })
    }

    @Test fun readsTasksFromEveryListAndPage() {
        val asked = java.util.Collections.synchronizedList(mutableListOf<String>())
        val server = java.net.ServerSocket(0, 50, java.net.InetAddress.getByName("127.0.0.1"))
        kotlin.concurrent.thread(isDaemon = true) { while (true) (try { server.accept() } catch (e: java.io.IOException) { break }).use { x ->
            val head = generateSequence(x.getInputStream().bufferedReader().let { r -> { r.readLine() } }).takeWhile { it.isNotEmpty() }.toList()
            val u = head[0].split(' ')[1]; asked += u
            val ok = "Authorization: Bearer good" in head
            val body = when {
                !ok -> "{}"
                "users/@me/lists" in u -> """{"items":[{"id":"L 1"},{"id":"L2"}]}"""
                "L2" in u -> "{}"
                "pageToken=p%2B2" in u -> """{"items":[{"id":"c","title":"Second page","status":"needsAction","due":"2026-12-31T00:00:00.000Z"}]}"""
                else -> """{"nextPageToken":"p+2","items":[{"id":"a","title":"Pay rent","status":"needsAction","due":"2026-12-27T00:00:00.000Z"},
                    {"id":"b","title":"No date","status":"needsAction"},{"id":"o","title":"Overdue","status":"needsAction","due":"2026-12-01T00:00:00.000Z"},{"id":"d","title":"Done","status":"completed","due":"2026-12-28T00:00:00.000Z"}]}"""
            }.toByteArray()
            x.getOutputStream().write("HTTP/1.1 ${if (ok) "200 OK" else "401 Unauthorized"}\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray() + body)
        } }
        try {
            val base = "http://127.0.0.1:${server.localPort}"
            val day = LocalDate.of(2026, 12, 25)
            assertEquals(listOf(OpenTask("a", "Pay rent", LocalDate.of(2026, 12, 27)), OpenTask("b", "No date", null), OpenTask("c", "Second page", LocalDate.of(2026, 12, 31))), TasksApi("good", base).open(day))
            assertTrue(asked.any { "/lists/L%201/" in it })
            assertEquals(401, assertThrows(TasksHttpError::class.java) { TasksApi("old", base).open(day) }.code)
        } finally { server.close() }
    }
}
