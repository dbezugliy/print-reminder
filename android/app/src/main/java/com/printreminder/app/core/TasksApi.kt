package com.printreminder.app.core

import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.LocalDate

/** An unfinished task. Google only gives other apps its date, never its time. */
data class DatedTask(val id: String, val title: String, val due: LocalDate)

class TasksHttpError(val code: Int, val body: String) : IOException("Google Tasks answered $code")

/** Reads Google Tasks. Never writes to them. */
class TasksApi(private val token: String, private val base: String = "https://tasks.googleapis.com/tasks/v1") {
    /** Unfinished tasks due on [from] or later, from every list. Throws if any part can't be read. */
    fun open(from: LocalDate): List<DatedTask> = pages("/users/@me/lists?maxResults=100").flatMap { list ->
        pages("/lists/${encode(list.getString("id"))}/tasks?maxResults=100&showCompleted=false&showAssigned=true&dueMin=${encode("${from}T00:00:00Z")}")
    }.mapNotNull { t ->
        // The date is sent as UTC midnight, so it must not be converted to local time.
        val due = t.optString("due").take(10).ifEmpty { return@mapNotNull null }.let(LocalDate::parse)
        if (t.optString("status") == "completed" || t.optBoolean("deleted") || due < from) null
        else DatedTask(t.getString("id"), t.optString("title"), due)
    }

    private fun pages(path: String): List<JSONObject> = buildList {
        var next = ""
        do {
            val o = get(path + if (next.isEmpty()) "" else "&pageToken=${encode(next)}")
            o.optJSONArray("items")?.let { a -> for (i in 0 until a.length()) add(a.getJSONObject(i)) }
            next = o.optString("nextPageToken")
        } while (next.isNotEmpty())
    }

    private fun get(path: String): JSONObject {
        val c = URL(base + path).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 8_000; c.readTimeout = 8_000
            c.setRequestProperty("Authorization", "Bearer $token")
            val code = c.responseCode
            if (code != 200) throw TasksHttpError(code, c.errorStream?.use { it.readBytes().decodeToString() }.orEmpty())
            return JSONObject(c.inputStream.use { it.readBytes().decodeToString() })
        } finally { c.disconnect() }
    }

    private fun encode(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
}
