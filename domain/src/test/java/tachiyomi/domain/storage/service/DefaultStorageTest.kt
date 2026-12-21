package tachiyomi.domain.storage.service

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class DefaultStorageTest {
    @TempDir
    lateinit var temp: File

    @Test
    fun sharedFolderSupportsAllThreeUsesAndPreservesExistingFiles() {
        val base = File(temp, "GeziManga")
        val manga = File(base, "local/book.cbz")
        manga.parentFile!!.mkdirs()
        manga.writeText("existing")
        repeat(2) {
            val result = DefaultStorage.prepare({ temp }, { error("unexpected fallback") }, { error("unavailable") })
            assertEquals(DefaultStorage(base, false), result)
            assertEquals("existing", manga.readText())
            assertEquals(setOf("autobackup", "downloads", "local"), base.list()!!.toSet())
            assertFalse(base.walk().any { it.name.startsWith(".gezi-") })
        }
    }

    @Test
    fun withoutSharedAccessOnlyUseAppStorage() {
        val app = File(temp, "external")
        val result = DefaultStorage.prepare(null, { app }, { File(temp, "internal") })
        assertEquals(DefaultStorage(File(app, "GeziManga"), true), result)
        assertFalse(File(temp, "GeziManga").exists())
        assertTrue(File(app, "GeziManga/local").isDirectory)
    }

    @Test
    fun blockedSharedChildFallsBackWithoutOverwritingIt() {
        val conflict = File(temp, "GeziManga/downloads")
        conflict.parentFile!!.mkdirs()
        conflict.writeText("keep")
        val result = DefaultStorage.prepare({ temp }, { File(temp, "app") }, { temp })
        assertEquals(DefaultStorage(File(temp, "app/GeziManga"), true), result)
        assertEquals("keep", conflict.readText())
    }

    @Test
    fun deniedPermissionAndUnmountedStorageFallBackToInternal() {
        val result = DefaultStorage.prepare({ throw SecurityException() }, { null }, { temp })
        assertEquals(DefaultStorage(File(temp, "GeziManga"), true), result)
    }

    @Test
    fun noUsableDirectoryReportsFailure() {
        val conflict = File(temp, "GeziManga")
        conflict.writeText("keep")
        assertNull(DefaultStorage.prepare({ null }, { throw IllegalStateException() }, { temp }))
        assertEquals("keep", conflict.readText())
    }
}
