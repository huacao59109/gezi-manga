package tachiyomi.domain.storage.service

import java.io.File
import java.io.IOException

/** A file-backed storage root, usable even when the system has no document picker. */
data class DefaultStorage(val directory: File, val appSpecific: Boolean) {
    companion object {
        // Some ROMs grant storage permission but reject writes. Try real file operations
        // in all three directories before offering the location to the user.
        fun prepare(
            sharedRoot: (() -> File?)?,
            externalAppRoot: () -> File?,
            internalAppRoot: () -> File,
        ): DefaultStorage? {
            if (sharedRoot != null) {
                writableDirectory(sharedRoot)?.let { return DefaultStorage(it, appSpecific = false) }
            }
            val directory = writableDirectory(externalAppRoot) ?: writableDirectory(internalAppRoot)
            return directory?.let { DefaultStorage(it, appSpecific = true) }
        }

        private fun writableDirectory(root: () -> File?): File? {
            return try {
                val parent = root() ?: return null
                val base = File(parent, "GeziManga")
                val folders = listOf(AUTOMATIC_BACKUPS_PATH, DOWNLOADS_PATH, LOCAL_SOURCE_PATH)
                if (ensureWritable(base) && folders.all { ensureWritable(File(base, it)) }) base else null
            } catch (_: IOException) {
                null
            } catch (_: SecurityException) {
                null
            } catch (_: IllegalStateException) {
                // Android can report an unavailable volume while resolving an app directory.
                null
            }
        }

        private fun ensureWritable(directory: File): Boolean {
            if (!directory.isDirectory && !directory.mkdirs()) return false
            if (!directory.canRead()) return false
            val probe = File.createTempFile(".gezi-", ".tmp", directory)
            try {
                probe.outputStream().use { it.write(0) }
            } finally {
                probe.delete()
            }
            return true
        }
    }
}
