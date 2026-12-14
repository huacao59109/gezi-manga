package eu.kanade.tachiyomi.ui.reader.remote

/**
 * One reader session starts in the user's normal position. Remember the last
 * requested panel orientation across a brief pause, never the physical angle.
 */
internal class HohemMotor {
    private var rotated = false
    private var readyAt = 0L

    fun remaining(now: Long) = (readyAt - now).coerceAtLeast(0L)

    fun follow(wide: Boolean, now: Long, send: (ByteArray) -> Boolean): Boolean {
        if (wide == rotated) return true
        if (remaining(now) > 0 || !send(TOGGLE)) return false
        rotated = wide
        readyAt = now + TRAVEL_MS
        return true
    }

    private companion object {
        // Native M switch stops itself. Don't send another toggle during travel.
        val TOGGLE = byteArrayOf(-86, 85, 6, 0, 18, 0x48, 0x60, -1)
        const val TRAVEL_MS = 1000L
    }
}
