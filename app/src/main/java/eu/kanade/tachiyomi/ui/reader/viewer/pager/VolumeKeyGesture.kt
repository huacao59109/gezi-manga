package eu.kanade.tachiyomi.ui.reader.viewer.pager

/** Distinguishes a single page turn from a hold, including keyboards that send repeated downs. */
internal class VolumeKeyGesture(
    private val timeout: Long,
    private val schedule: (Runnable, Long) -> Unit,
    private val unschedule: (Runnable) -> Unit,
    private val onHold: () -> Unit,
    private val onTap: (Int) -> Unit,
) {
    private var key: Int? = null
    private var started = 0L
    private var held = false
    private val hold = Runnable {
        if (key != null && !held) {
            held = true
            onHold()
        }
    }

    fun down(code: Int, downTime: Long, now: Long) {
        if (key != null) return
        key = code
        started = downTime
        schedule(hold, (downTime + timeout - now).coerceAtLeast(0L))
    }

    fun up(code: Int, downTime: Long, now: Long, canceled: Boolean) {
        if (key != code || started != downTime) return
        val alreadyHeld = held
        cancel()
        if (canceled || alreadyHeld) return
        if (now - downTime >= timeout) onHold() else onTap(code)
    }

    fun cancel() {
        unschedule(hold)
        key = null
        held = false
    }
}
