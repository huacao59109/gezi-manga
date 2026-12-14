package eu.kanade.tachiyomi.ui.reader.remote

internal fun String?.isHohemQ() = this?.startsWith("iSQ-", ignoreCase = true) == true

/** Android can own the HID link without reporting a connected GATT client. */
internal fun <T> selectHohem(
    connected: List<T>,
    bonded: Collection<T>,
    inputs: Set<String>,
    retry: Boolean,
    name: (T) -> String?,
): T? {
    val active = connected.filter { name(it).isHohemQ() }
    val paired = bonded.filter { name(it).isHohemQ() }
    return active.firstOrNull { name(it) in inputs }
        ?: paired.singleOrNull { name(it) in inputs }
        ?: active.firstOrNull()
        // A stale bond shouldn't prevent the second attempt from scanning.
        ?: paired.singleOrNull()?.takeUnless { retry }
}
