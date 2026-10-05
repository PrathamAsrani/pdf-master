package app.pdfmaster.feature.archive

import app.pdfmaster.core.data.ZipItem
import app.pdfmaster.core.data.ZipSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ArchiveUiStateTest {
    private val file = ZipSource("a.mkv", false, listOf(ZipItem("a.mkv", 1000)))
    private val folder = ZipSource("Photos", true, listOf(ZipItem("Photos/1.jpg", 200), ZipItem("Photos/2.jpg", 300), ZipItem("Photos/Empty", isDirectory = true)))

    @Test fun `counts files and bytes across files and folders, not empty folders`() {
        val s = ArchiveUiState(sources = listOf(file, folder), name = "x")
        assertEquals(3, s.fileCount)
        assertEquals(1500L, s.totalBytes)
    }

    @Test fun `create needs something to zip, a name, and no folder still being read`() {
        assertFalse(ArchiveUiState(name = "x").canCreate)
        assertTrue(ArchiveUiState(sources = listOf(file), name = "x").canCreate)
        assertFalse(ArchiveUiState(sources = listOf(file), name = "  ").canCreate)
        assertFalse(ArchiveUiState(sources = listOf(file), name = "x", readingFolder = true).canCreate)
        assertFalse(ArchiveUiState(sources = listOf(file), name = "x", stage = ZipStage.WORKING).canCreate)
    }

    @Test fun `the file name ends in exactly one zip`() {
        assertEquals("Holiday.zip", ArchiveUiState(name = "Holiday").fileName)
        assertEquals("Holiday.zip", ArchiveUiState(name = "Holiday.zip").fileName)
        assertEquals("Archive.zip", ArchiveUiState(name = "  ").fileName)
    }

    @Test fun `progress stays between nothing and done`() {
        assertEquals(0f, ArchiveUiState(total = 0).progress)
        assertEquals(0.5f, ArchiveUiState(done = 50, total = 100).progress)
        assertEquals(1f, ArchiveUiState(done = 150, total = 100).progress)
    }

    @Test fun `sizes read naturally`() {
        assertEquals("512 B", size(512))
        assertEquals("380 KB", size(380L * 1024))
        assertTrue(size(5L * 1024 * 1024).matches(Regex("5[.,]0 MB")))
        assertTrue(size(3L * 1024 * 1024 * 1024).matches(Regex("3[.,]00 GB")))
    }
}
