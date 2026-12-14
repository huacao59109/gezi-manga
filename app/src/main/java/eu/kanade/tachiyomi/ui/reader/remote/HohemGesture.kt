package eu.kanade.tachiyomi.ui.reader.remote

/** The Q reports directions with a stop on release and the shutter as a discrete click. */
internal class HohemGesture {
    enum class Action { PREVIOUS, NEXT, TOGGLE_PANELS }
    private enum class ShutterSource { BLE, KEY }

    private var pending: Action? = null
    private var started = 0L
    private var unmatchedShutter: ShutterSource? = null
    private var shutterTime = 0L

    fun cancel() {
        pending = null
        unmatchedShutter = null
    }

    fun shutterKey(now: Long) = shutter(ShutterSource.KEY, now)

    private fun shutter(source: ShutterSource, now: Long): Action? {
        // One press can produce both FFE2 and a system key, in either order.
        // Turn on the first report without delaying a second click from the same source.
        if (unmatchedShutter != null && unmatchedShutter != source && now - shutterTime in 0..PAIR_MS) {
            unmatchedShutter = null
            return null
        }
        pending = null
        unmatchedShutter = source
        shutterTime = now
        return Action.NEXT
    }

    fun accept(packet: ByteArray, now: Long): Action? {
        val key = when {
            packet.contentEquals(SHUTTER) -> return shutter(ShutterSource.BLE, now)
            packet.contentEquals(UP) -> Action.PREVIOUS
            packet.contentEquals(DOWN) -> Action.NEXT
            packet.contentEquals(STOP) || packet.contentEquals(ZOOM_STOP) -> {
                val direction = pending ?: return null
                pending = null
                return when (now - started) {
                    in 0L until HOLD_MS -> direction
                    in HOLD_MS..MAX_MS -> Action.TOGGLE_PANELS
                    else -> null
                }
            }
            else -> {
                // Rotation and shutter share stop frames with the direction keys.
                // Discard an unfinished tap before their stop can complete it.
                if (packet.contentEquals(ROTATION) || packet.contentEquals(DOUBLE_SHUTTER)) pending = null
                return null
            }
        }
        if (key != pending || now - started >= REPEAT_MS) {
            pending = key
            started = now
        }
        return null
    }

    private companion object {
        const val HOLD_MS = 1_000L
        const val MAX_MS = 4_000L
        const val REPEAT_MS = 150L
        const val PAIR_MS = 300L

        // Match the entire FFE2 frame, including the checksum, not just the command suffix.
        val SHUTTER = frame(0, 0xa5, 1, 0xad)
        val DOUBLE_SHUTTER = frame(0, 0xa5, 2, 0xae)
        val UP = frame(0, 0xa5, 3, 0xaf)
        val DOWN = frame(0, 0xa5, 4, 0xb0)
        val ZOOM_STOP = frame(0, 0xa5, 5, 0xb1)
        val ROTATION = frame(0x12, 0xb0, 1, 0xca)
        val STOP = frame(0x12, 0xb0, 2, 0xcb)

        fun frame(source: Int, command: Int, value: Int, checksum: Int) =
            byteArrayOf(0xaa.toByte(), 0x55, 7, 0, source.toByte(), command.toByte(), value.toByte(), checksum.toByte(), -1)
    }
}
