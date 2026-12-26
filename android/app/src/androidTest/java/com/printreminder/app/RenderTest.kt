package com.printreminder.app

import android.graphics.Bitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.LocalDateTime

/** Heights are those GenerateService produced for the same text. The PNGs are kept for pixel comparison. */
@RunWith(AndroidJUnit4::class)
class RenderTest {
    @Test fun ticketLengthsMatchBackend() {
        val c = InstrumentationRegistry.getInstrumentation().targetContext
        val r = TicketRenderer.of(c)
        val at = LocalDateTime.parse("2026-12-25T19:46")
        fun check(name: String, height: Int, title: String, sender: String?, priority: Int) {
            val b = r.render(title, listOfNotNull(sender), priority, at)
            File(c.filesDir, "render-$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
            assertEquals(name, height, b.height)
        }
        check("short", 201, "Buy milk", null, 0)
        check("sender", 360, "Dentist appointment", "In 3 hours - 2026-12-25 15:00", 2)
        check("long", 322, "Pick up the parcel from the post office before it closes and remember to bring your photo ID and the slip", "Sam", 3)
        check("word", 382, "Supercalifragilisticexpialidocious-extraordinary", null, 1)
        check("empty", 120, "", null, 0)
        check("punct", 378, "Call Bob: 555-0199 (re: invoice #42), \$30.50 & tax!", "Work", 1)
    }
}
