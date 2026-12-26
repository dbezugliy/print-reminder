package com.printreminder.app

import android.content.Context
import android.graphics.Typeface
import java.io.File

/** Fonts the user can pick, for the app and for printed tickets. Anything not built in is an imported file. */
object Fonts {
    const val SYSTEM = "system"
    const val TICKET = "ticket"
    private val families = mapOf("condensed" to "sans-serif-condensed", "serif" to "serif", "mono" to "monospace",
        "typewriter" to "serif-monospace", "handwritten" to "casual", "cursive" to "cursive")
    val builtIn = listOf(SYSTEM to "System", TICKET to "Ticket", "condensed" to "Condensed", "serif" to "Serif", "mono" to "Mono",
        "typewriter" to "Typewriter", "handwritten" to "Handwritten", "cursive" to "Cursive")

    fun folder(c: Context) = File(c.filesDir, "fonts")
    fun imported(c: Context): List<File> = folder(c).listFiles()?.sortedBy { it.name } ?: emptyList()

    fun load(c: Context, id: String): Typeface = when (id) {
        SYSTEM -> Typeface.DEFAULT
        TICKET -> c.resources.getFont(R.font.nick_titling)
        in families -> Typeface.create(families[id], Typeface.NORMAL)
        else -> runCatching { Typeface.createFromFile(File(folder(c), id)) }.getOrDefault(Typeface.DEFAULT)
    }
}
