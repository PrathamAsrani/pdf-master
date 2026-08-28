package app.pdfmaster.core.model

import kotlinx.serialization.Serializable

/**
 * One page of a PDF being assembled. [imagePath] points at a file this app owns
 * inside its own storage — a camera capture or a copy of an image the user picked.
 * Nothing here is uploaded, and the source is never read again after the copy.
 *
 * The page's ordinal is its index in the list, never a field: that way a reorder
 * is one list operation and cannot leave a stale number behind. The number shown
 * in Arrange is derived at render time and never reaches the exported PDF.
 */
@Serializable
data class ScanPage(
    val id: Long,
    val imagePath: String,
    val quad: CropQuad = CropQuad.FULL,
    val rotationDegrees: Int = 0,
) {
    fun rotatedCw(): ScanPage = copy(
        rotationDegrees = (rotationDegrees + 90) % 360,
        quad = quad.rotatedCw(),
    )
}
