package app.pdfmaster.core.data

import java.io.InputStream
import java.io.OutputStream
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** How hard to compress. Already-compressed files are stored either way. */
enum class ZipCompression(val level: Int) {
    FAST(Deflater.BEST_SPEED),
    NORMAL(Deflater.DEFAULT_COMPRESSION),
    BEST(Deflater.BEST_COMPRESSION),
}

/** One thing going into the archive: a file to read, or an empty folder to record. */
data class ZipItem(
    /** Path inside the archive, "/"-separated: "Photos/2026/IMG_1.jpg". */
    val path: String,
    val size: Long = 0,
    val isDirectory: Boolean = false,
    /** Where to read it from — a content URI string — unused for folders. */
    val source: String = "",
)

/**
 * Writing a ZIP, apart from Android so every rule is tested on the JVM.
 *
 * - **Paths are made safe.** No leading slash, no "..", no backslashes, no
 *   control characters: a name like "../../evil" would escape the folder it
 *   is unzipped into on the receiving machine (the "zip slip" bug).
 * - **Names never collide.** Two picked files both called "IMG_1.jpg" become
 *   "IMG_1.jpg" and "IMG_1 (2).jpg" — a ZIP with duplicate names unpacks one
 *   file over the other.
 * - **Compressed files are not compressed again.** A video, a song, a photo
 *   or another archive is already as small as DEFLATE can make it; running it
 *   through again costs minutes on a phone and saves nothing, so those are
 *   stored at level 0.
 * - **Big files work.** Entries over 4 GB and archives over 65,535 entries
 *   use ZIP64, which ZipOutputStream writes on its own.
 * - **Names are UTF-8** and flagged so, so "रिपोर्ट.pdf" unpacks as itself.
 */
object ZipWriter {

    /** Unique, safe archive paths for [items], in order. Folders end with "/". */
    fun plan(items: List<ZipItem>): List<ZipItem> {
        val taken = HashSet<String>()
        return items.mapNotNull { item ->
            val clean = sanitize(item.path).ifEmpty { return@mapNotNull null }
            val unique = if (item.isDirectory) clean else uniqueName(clean, taken)
            val path = if (item.isDirectory) "$unique/" else unique
            if (!taken.add(path.lowercase())) return@mapNotNull null
            item.copy(path = path)
        }
    }

    /**
     * Writes [items] (already [plan]ned) to [out]. [open] supplies each file's
     * bytes; [onProgress] reports bytes read so far; [isCancelled] is checked
     * between buffers so a cancel stops within a fraction of a second.
     *
     * @return the number of entries written.
     */
    fun write(
        out: OutputStream,
        items: List<ZipItem>,
        compression: ZipCompression,
        open: (ZipItem) -> InputStream?,
        onProgress: (Long) -> Unit = {},
        isCancelled: () -> Boolean = { false },
    ): Int {
        var done = 0L
        var count = 0
        ZipOutputStream(out.buffered(BUFFER), Charsets.UTF_8).use { zip ->
            val buffer = ByteArray(BUFFER)
            for (item in items) {
                if (isCancelled()) throw ZipCancelled()
                if (item.isDirectory) {
                    zip.putNextEntry(ZipEntry(item.path))
                    zip.closeEntry()
                    count++
                    continue
                }
                val input = open(item) ?: throw ZipUnreadable(item.path)
                zip.setLevel(if (isCompressed(item.path)) Deflater.NO_COMPRESSION else compression.level)
                zip.putNextEntry(ZipEntry(item.path))
                input.use { source ->
                    while (true) {
                        if (isCancelled()) throw ZipCancelled()
                        val read = source.read(buffer)
                        if (read < 0) break
                        zip.write(buffer, 0, read)
                        done += read
                        onProgress(done)
                    }
                }
                zip.closeEntry()
                count++
            }
        }
        return count
    }

    /** Already compressed: media, images, archives, and Office/ebook files that are ZIPs inside. */
    fun isCompressed(path: String): Boolean = path.substringAfterLast('.', "").lowercase() in COMPRESSED

    internal fun sanitize(path: String): String = path
        .replace('\\', '/')
        .split('/')
        .map { part -> part.filter { it >= ' ' && it != '\u007f' }.trim() }
        .filter { it.isNotEmpty() && it != "." && it != ".." }
        .joinToString("/")

    private fun uniqueName(path: String, taken: Set<String>): String {
        if (path.lowercase() !in taken) return path
        val dir = path.substringBeforeLast('/', "").let { if (it.isEmpty()) "" else "$it/" }
        val file = path.substringAfterLast('/')
        val dot = file.lastIndexOf('.').takeIf { it > 0 } ?: file.length
        val stem = file.substring(0, dot)
        val ext = file.substring(dot)
        var n = 2
        while (true) {
            val candidate = "$dir$stem ($n)$ext"
            if (candidate.lowercase() !in taken) return candidate
            n++
        }
    }

    private const val BUFFER = 64 * 1024

    private val COMPRESSED = setOf(
        // Video
        "mkv", "mp4", "m4v", "mov", "avi", "webm", "3gp", "wmv", "flv", "ts",
        // Audio
        "mp3", "m4a", "aac", "ogg", "opus", "flac", "wma", "amr",
        // Images
        "jpg", "jpeg", "png", "gif", "webp", "heic", "heif", "avif",
        // Archives and packages
        "zip", "rar", "7z", "gz", "tgz", "bz2", "xz", "zst", "apk", "aab", "jar", "obb",
        // Formats that are ZIPs inside
        "docx", "xlsx", "pptx", "odt", "ods", "odp", "epub",
    )
}

class ZipCancelled : Exception("Cancelled.")
class ZipUnreadable(val path: String) : Exception("$path could not be read.")
