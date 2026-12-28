package com.printreminder.app.core

import org.json.JSONArray
import org.json.JSONObject

enum class JobState { PENDING, SENDING, PRINTED, UNCONFIRMED, SKIPPED }

/** Offset used by a job that was requested with "print now" instead of by the schedule. */
const val NOW = -1
const val DAY = 1440

/** One physical print. The id is stable, so the same print can never be queued twice. */
data class Job(val id: String, val offset: Int, val dueAt: Long, val state: JobState = JobState.PENDING, val doneAt: Long = 0)

data class Ticket(
    val id: String,
    val note: String,
    val sender: String = "",
    val priority: Int = 0,
    /** Event time. For all-day events: local midnight at the start of the day. */
    val at: Long? = null,
    val allDay: Boolean = false,
    /** Minutes before the event at which to print. 0 = at the event itself. */
    val offsets: List<Int> = emptyList(),
    val calKey: String? = null,
    /** Title and time the calendar had at the last sync, to notice when the event itself changes. */
    val calTitle: String = "",
    val calAt: Long? = null,
    /** True once the user changed a calendar ticket by hand; sync then only applies changes made to the event. */
    val edited: Boolean = false,
    val createdAt: Long = 0,
    val jobs: List<Job> = emptyList(),
) {
    val needsAnswer get() = jobs.any { it.state == JobState.UNCONFIRMED }
    val active get() = jobs.any { it.state == JobState.PENDING || it.state == JobState.SENDING || it.state == JobState.UNCONFIRMED }
    val archived get() = jobs.isNotEmpty() && !active
    val nextDue get() = jobs.filter { it.state == JobState.PENDING }.minOfOrNull { it.dueAt }
}

/** A calendar the user connected. The name and account find it again if Android renumbers it. */
data class CalRef(val id: Long, val name: String, val account: String, val type: String)

data class Palette(val id: String, val name: String, val bg: Long, val surface: Long, val text: Long, val accent: Long)

data class Settings(
    val host: String = "",
    val port: Int = 9100,
    val allDayMinutes: Int = 8 * 60,
    val allDayOffsets: List<Int> = listOf(0),
    val calendars: List<CalRef> = emptyList(),
    /** How many days ahead events become tickets. */
    val calendarDays: Int = 7,
    val eventOffsets: List<Int> = listOf(60),
    val includeAllDay: Boolean = true,
    val includeHolidays: Boolean = false,
    val includeBirthdays: Boolean = true,
    val includeRepeating: Boolean = true,
    val excludeWords: List<String> = emptyList(),
    val onlyWords: List<String> = emptyList(),
    /** "colors" uses the palette in [themeId]; "cork" is the bulletin board. */
    val look: String = "colors",
    val themeId: String = "black",
    val customThemes: List<Palette> = emptyList(),
    val headingFont: String = "ticket",
    val bodyFont: String = "mono",
    val textScale: Float = 1f,
    val boldText: Boolean = false,
    /** Font on the printed ticket. "ticket" is the one the web extension uses. */
    val ticketFont: String = "ticket",
    /** Off means scheduled tickets wait until the app is opened. */
    val background: Boolean = true,
    val alerts: Boolean = true,
    /** Google accounts whose tasks become tickets. */
    val taskAccounts: List<String> = emptyList(),
)

data class AppState(
    val tickets: List<Ticket> = emptyList(),
    val settings: Settings = Settings(),
    /** Calendar events the user deleted from the backlog; sync must not bring them back. */
    val dismissed: Map<String, Long> = emptyMap(),
)

object Json {
    fun write(s: AppState): String = JSONObject()
        .put("version", 3)
        .put("tickets", JSONArray(s.tickets.map(::ticket)))
        .put("dismissed", JSONObject(s.dismissed))
        .put("settings", settings(s.settings)).toString()

    fun read(text: String): AppState {
        val o = JSONObject(text)
        val d = o.optJSONObject("dismissed") ?: JSONObject()
        return AppState(
            o.getJSONArray("tickets").objects().map(::ticket),
            settings(o.getJSONObject("settings")).let {
                // Older versions saved the defaults of their time on every phone; move those to the current ones.
                val v = o.optInt("version")
                it.copy(
                    themeId = if (v < 2 && it.themeId == "carbon") "black" else it.themeId,
                    headingFont = if (v < 3 && it.headingFont == "system") "ticket" else it.headingFont,
                    bodyFont = if (v < 3 && it.bodyFont == "system") "mono" else it.bodyFont,
                )
            },
            d.keys().asSequence().associateWith { d.getLong(it) },
        )
    }

    private fun ticket(t: Ticket) = JSONObject()
        .put("id", t.id).put("note", t.note).put("sender", t.sender).put("priority", t.priority)
        .put("at", t.at ?: JSONObject.NULL).put("allDay", t.allDay).put("offsets", JSONArray(t.offsets))
        .put("calKey", t.calKey ?: JSONObject.NULL).put("calTitle", t.calTitle)
        .put("calAt", t.calAt ?: JSONObject.NULL).put("edited", t.edited).put("createdAt", t.createdAt)
        .put("jobs", JSONArray(t.jobs.map {
            JSONObject().put("id", it.id).put("offset", it.offset).put("dueAt", it.dueAt)
                .put("state", it.state.name).put("doneAt", it.doneAt)
        }))

    private fun ticket(o: JSONObject) = Ticket(
        o.getString("id"), o.getString("note"), o.optString("sender"), o.optInt("priority"),
        if (o.isNull("at")) null else o.getLong("at"), o.optBoolean("allDay"), o.getJSONArray("offsets").ints(),
        if (o.isNull("calKey")) null else o.getString("calKey"), o.optString("calTitle"),
        if (o.isNull("calAt")) null else o.getLong("calAt"), o.optBoolean("edited"), o.optLong("createdAt"),
        o.getJSONArray("jobs").objects().map {
            Job(it.getString("id"), it.getInt("offset"), it.getLong("dueAt"), JobState.valueOf(it.getString("state")), it.optLong("doneAt"))
        },
    )

    private fun settings(s: Settings) = JSONObject()
        .put("host", s.host).put("port", s.port).put("allDayMinutes", s.allDayMinutes)
        .put("allDayOffsets", JSONArray(s.allDayOffsets)).put("calendarDays", s.calendarDays)
        .put("calendars", JSONArray(s.calendars.map {
            JSONObject().put("id", it.id).put("name", it.name).put("account", it.account).put("type", it.type)
        })).put("eventOffsets", JSONArray(s.eventOffsets))
        .put("includeAllDay", s.includeAllDay).put("includeHolidays", s.includeHolidays)
        .put("includeBirthdays", s.includeBirthdays).put("includeRepeating", s.includeRepeating)
        .put("look", s.look).put("ticketFont", s.ticketFont).put("background", s.background).put("alerts", s.alerts)
        .put("taskAccounts", JSONArray(s.taskAccounts))
        .put("excludeWords", JSONArray(s.excludeWords)).put("onlyWords", JSONArray(s.onlyWords))
        .put("themeId", s.themeId).put("headingFont", s.headingFont).put("bodyFont", s.bodyFont)
        .put("textScale", s.textScale.toDouble()).put("boldText", s.boldText)
        .put("customThemes", JSONArray(s.customThemes.map {
            JSONObject().put("id", it.id).put("name", it.name).put("bg", it.bg).put("surface", it.surface)
                .put("text", it.text).put("accent", it.accent)
        }))

    private fun settings(o: JSONObject): Settings {
        val d = Settings()
        return Settings(
            o.optString("host"), o.optInt("port", d.port), o.optInt("allDayMinutes", d.allDayMinutes),
            o.optJSONArray("allDayOffsets")?.ints() ?: d.allDayOffsets, 
            o.optJSONArray("calendars")?.objects()?.map { CalRef(it.getLong("id"), it.getString("name"), it.getString("account"), it.getString("type")) } ?: emptyList(),
            o.optInt("calendarDays", d.calendarDays),
            o.optJSONArray("eventOffsets")?.ints() ?: d.eventOffsets,
            o.optBoolean("includeAllDay", d.includeAllDay), o.optBoolean("includeHolidays", d.includeHolidays),
            o.optBoolean("includeBirthdays", d.includeBirthdays), o.optBoolean("includeRepeating", d.includeRepeating),
            o.optJSONArray("excludeWords")?.strings() ?: emptyList(), o.optJSONArray("onlyWords")?.strings() ?: emptyList(),
            o.optString("look", d.look), o.optString("themeId", d.themeId),
            o.optJSONArray("customThemes")?.objects()?.map {
                Palette(it.getString("id"), it.getString("name"), it.getLong("bg"), it.getLong("surface"), it.getLong("text"), it.getLong("accent"))
            } ?: emptyList(),
            o.optString("headingFont", d.headingFont), o.optString("bodyFont", d.bodyFont),
            o.optDouble("textScale", 1.0).toFloat(), o.optBoolean("boldText"),
            o.optString("ticketFont", d.ticketFont), o.optBoolean("background", true), o.optBoolean("alerts", true),
            o.optJSONArray("taskAccounts")?.strings() ?: emptyList(),
        )
    }

    private fun JSONArray.objects() = (0 until length()).map { getJSONObject(it) }
    private fun JSONArray.ints() = (0 until length()).map { getInt(it) }
    private fun JSONArray.strings() = (0 until length()).map { getString(it) }
}
