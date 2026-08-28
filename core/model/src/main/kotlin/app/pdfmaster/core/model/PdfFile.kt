package app.pdfmaster.core.model

import kotlinx.serialization.Serializable

/**
 * A PDF this device holds. [path] is an absolute path inside app storage for
 * files we created; [externalUri] is set instead when the user opened a document
 * from elsewhere on the device and we only keep a pointer plus reading position.
 */
@Serializable
data class PdfFile(
    val id: String,
    val name: String,
    val path: String? = null,
    val externalUri: String? = null,
    val pageCount: Int = 0,
    val sizeBytes: Long = 0L,
    val createdAt: Long = 0L,
    val lastOpenedAt: Long = 0L,
    val lastReadPage: Int = 0,
) {
    val isExternal: Boolean get() = path == null
}
