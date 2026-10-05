package app.pdfmaster.core.data

import android.content.Context
import android.net.Uri
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * The bytes and name of a file a viewer was asked to open. [source] is a path
 * in this app's storage or a content URI from the system picker — a route
 * carries strings, so callers never model the difference. Reading stops at
 * [maxBytes] rather than running a phone out of memory on a huge file.
 */
internal fun readSource(context: Context, storage: FileStorage, source: String, maxBytes: Long): Pair<ByteArray, String?> {
    if (!source.contains("://")) {
        val file = File(source)
        if (!file.isFile) error("That file is no longer on this device.")
        if (file.length() > maxBytes) error("That file is too large to open.")
        return file.readBytes() to file.name
    }
    val uri = Uri.parse(source)
    val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            total += read
            if (total > maxBytes) error("That file is too large to open.")
            out.write(buffer, 0, read)
        }
        out.toByteArray()
    } ?: error("That file could not be opened.")
    return bytes to storage.displayNameFor(uri)
}
