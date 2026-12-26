package com.printreminder.app.core

import java.io.ByteArrayOutputStream

/** Produces the same byte stream as the PC backend (escpos-coffee BitImageWrapper, feed 5, cut). */
object EscPos {
    const val WIDTH = 576
    private const val THRESHOLD = 127

    /** [pixels] is ARGB, [WIDTH] wide. */
    fun encode(pixels: IntArray, height: Int): ByteArray {
        val out = ByteArrayOutputStream(pixels.size / 8 + 512)
        fun put(vararg b: Int) = b.forEach { out.write(it) }
        put(0x1B, 0x61, 0x30, 0x1B, 0x33, 0x10)
        for (top in 0 until height step 24) {
            put(0x1B, 0x2A, 0x21, WIDTH and 0xFF, WIDTH shr 8)
            for (x in 0 until WIDTH) for (k in 0 until 3) {
                var b = 0
                for (bit in 0 until 8) {
                    val y = top + k * 8 + bit
                    if (y < height && dark(pixels[y * WIDTH + x])) b = b or (0x80 shr bit)
                }
                out.write(b)
            }
            put(0x0A)
        }
        put(0x1B, 0x4D, 0x30, 0x1B, 0x45, 0x00, 0x1D, 0x21, 0x00, 0x1B, 0x2D, 0x30, 0x1B, 0x61, 0x30, 0x1B, 0x32, 0x1D, 0x42, 0x00)
        put(0x0A, 0x0A, 0x0A, 0x0A, 0x0A)
        put(0x1D, 0x56, 0x30)
        return out.toByteArray()
    }

    private fun dark(p: Int) = ((p shr 16 and 0xFF) + (p shr 8 and 0xFF) + (p and 0xFF)) / 3 < THRESHOLD
}
