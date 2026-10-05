package app.pdfmaster.core.data

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import kotlin.random.Random

class ZipWriterTest {

    private fun zip(items: List<ZipItem>, data: Map<String, ByteArray>, compression: ZipCompression = ZipCompression.NORMAL): ByteArray {
        val out = ByteArrayOutputStream()
        ZipWriter.write(out, ZipWriter.plan(items), compression, { data[it.source]?.inputStream() })
        return out.toByteArray()
    }

    private fun entries(zip: ByteArray): List<Pair<ZipEntry, ByteArray>> {
        val list = mutableListOf<Pair<ZipEntry, ByteArray>>()
        ZipInputStream(zip.inputStream(), Charsets.UTF_8).use { z ->
            var e = z.nextEntry
            while (e != null) { list += e to z.readBytes(); e = z.nextEntry }
        }
        return list
    }

    @Test
    fun `files come back byte for byte, in order, with their folders`() {
        val a = "hello world ".repeat(100).toByteArray()
        val b = Random(1).nextBytes(5000)
        val zip = zip(listOf(ZipItem("notes.txt", source = "a"), ZipItem("Photos/2026/IMG_1.jpg", source = "b")), mapOf("a" to a, "b" to b))
        val got = entries(zip)
        assertEquals(listOf("notes.txt", "Photos/2026/IMG_1.jpg"), got.map { it.first.name })
        assertArrayEquals(a, got[0].second)
        assertArrayEquals(b, got[1].second)
    }

    @Test
    fun `text is compressed and already-compressed files are stored`() {
        val text = "the same line again and again\n".repeat(2000).toByteArray()
        val video = Random(2).nextBytes(60_000)
        val zip = zip(listOf(ZipItem("log.txt", source = "t"), ZipItem("clip.mkv", source = "v")), mapOf("t" to text, "v" to video))
        assertTrue("text should shrink a lot", zip.size < text.size / 10 + video.size + 2000)
        val stored = entries(zip).first { it.first.name == "clip.mkv" }.second
        assertArrayEquals(video, stored)
        assertTrue(ZipWriter.isCompressed("Movie.MKV"))
        assertTrue(ZipWriter.isCompressed("song.mp3"))
        assertTrue(ZipWriter.isCompressed("report.docx"))
        assertFalse(ZipWriter.isCompressed("report.pdf"))
        assertFalse(ZipWriter.isCompressed("README"))
    }

    @Test
    fun `best compresses at least as well as fast`() {
        val text = (1..5000).joinToString(" ") { "word${it % 97}" }.toByteArray()
        val fast = zip(listOf(ZipItem("a.txt", source = "t")), mapOf("t" to text), ZipCompression.FAST)
        val best = zip(listOf(ZipItem("a.txt", source = "t")), mapOf("t" to text), ZipCompression.BEST)
        assertTrue("best ${best.size} vs fast ${fast.size}", best.size <= fast.size)
    }

    @Test
    fun `duplicate names are numbered, case-insensitively, keeping the extension`() {
        val planned = ZipWriter.plan(listOf(ZipItem("IMG_1.jpg"), ZipItem("img_1.JPG"), ZipItem("IMG_1.jpg"), ZipItem("a/IMG_1.jpg"), ZipItem("README"), ZipItem("README")))
        assertEquals(listOf("IMG_1.jpg", "img_1 (2).JPG", "IMG_1 (3).jpg", "a/IMG_1.jpg", "README", "README (2)"), planned.map { it.path })
    }

    @Test
    fun `paths cannot escape the folder they are unzipped into`() {
        val planned = ZipWriter.plan(listOf(ZipItem("../../etc/passwd"), ZipItem("/abs/path.txt"), ZipItem("a\\b\\c.txt"), ZipItem("./x/./y.txt"), ZipItem("bad\u0000name.txt")))
        assertEquals(listOf("etc/passwd", "abs/path.txt", "a/b/c.txt", "x/y.txt", "badname.txt"), planned.map { it.path })
        assertTrue(planned.none { it.path.contains("..") || it.path.startsWith("/") })
    }

    @Test
    fun `empty folders are kept as folder entries, and an empty name is dropped`() {
        val planned = ZipWriter.plan(listOf(ZipItem("Album/Empty", isDirectory = true), ZipItem("..", source = "x"), ZipItem("ok.txt", source = "o")))
        assertEquals(listOf("Album/Empty/", "ok.txt"), planned.map { it.path })
        val zip = zip(listOf(ZipItem("Album/Empty", isDirectory = true)), emptyMap())
        assertTrue(entries(zip).single().first.isDirectory)
    }

    @Test
    fun `unicode names unpack as themselves`() {
        val zip = zip(listOf(ZipItem("रिपोर्ट/सारांश.pdf", source = "p")), mapOf("p" to "x".toByteArray()))
        assertEquals("रिपोर्ट/सारांश.pdf", entries(zip).single().first.name)
    }

    @Test
    fun `an empty file is an entry with nothing in it`() {
        val zip = zip(listOf(ZipItem("empty.txt", source = "e")), mapOf("e" to ByteArray(0)))
        assertEquals(0, entries(zip).single().second.size)
    }

    @Test
    fun `progress counts every byte read`() {
        val data = Random(3).nextBytes(200_000)
        var last = 0L
        ZipWriter.write(ByteArrayOutputStream(), ZipWriter.plan(listOf(ZipItem("a.bin", source = "a"))), ZipCompression.FAST, { data.inputStream() }, { last = it })
        assertEquals(200_000L, last)
    }

    @Test(expected = ZipCancelled::class)
    fun `cancelling stops the archive`() {
        var reads = 0
        ZipWriter.write(ByteArrayOutputStream(), ZipWriter.plan(listOf(ZipItem("a.bin", source = "a"))), ZipCompression.FAST,
            { Random(4).nextBytes(1_000_000).inputStream() }, isCancelled = { ++reads > 3 })
    }

    @Test
    fun `a file that cannot be read names itself`() {
        val error = runCatching {
            ZipWriter.write(ByteArrayOutputStream(), ZipWriter.plan(listOf(ZipItem("gone.pdf", source = "x"))), ZipCompression.NORMAL, { null })
        }.exceptionOrNull()
        assertTrue(error is ZipUnreadable && error.path == "gone.pdf")
    }

    @Test
    fun `thousands of entries are written`() {
        val items = (1..3000).map { ZipItem("f/$it.txt", source = "s") }
        val zip = zip(items, mapOf("s" to "x".toByteArray()))
        assertEquals(3000, entries(zip).size)
    }
}
