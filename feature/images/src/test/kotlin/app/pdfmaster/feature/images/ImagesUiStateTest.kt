package app.pdfmaster.feature.images

import app.pdfmaster.core.data.PickedImage
import app.pdfmaster.core.model.ImagesToPdfOptions
import app.pdfmaster.core.model.PageSelection
import app.pdfmaster.core.model.PdfImageMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The rules that decide what the two screens let someone press. */
class ImagesUiStateTest {

    private val picture = PickedImage(id = "a", path = "/x.jpg", name = "x.jpg", width = 4, height = 3)

    @Test
    fun `JPG to PDF needs a picture and, for one PDF, a name`() {
        assertFalse(ImagesToPdfUiState(name = "Doc").canConvert)
        assertTrue(ImagesToPdfUiState(images = listOf(picture), name = "Doc").canConvert)
        assertFalse(ImagesToPdfUiState(images = listOf(picture), name = "  ").canConvert)
        // One PDF per picture names each after its picture, so no name is needed.
        assertTrue(
            ImagesToPdfUiState(images = listOf(picture), name = "", options = ImagesToPdfOptions(oneFilePerImage = true)).canConvert,
        )
    }

    @Test
    fun `JPG to PDF cannot start while pictures are still coming in or already running`() {
        assertFalse(ImagesToPdfUiState(images = listOf(picture), name = "Doc", importing = true).canConvert)
        assertFalse(ImagesToPdfUiState(images = listOf(picture), name = "Doc", stage = ToPdfStage.WORKING).canConvert)
    }

    @Test
    fun `all pages means every page, and counts them`() {
        val state = PdfToImagesUiState(stage = ToJpgStage.READY, pageCount = 5)
        assertEquals(PageSelection.Result.Valid(listOf(0, 1, 2, 3, 4)), state.selection)
        assertEquals(5, state.outputCount)
        assertTrue(state.canRun)
    }

    @Test
    fun `a typed selection is counted, and a bad one stops the button`() {
        val ready = PdfToImagesUiState(stage = ToJpgStage.READY, pageCount = 10, allPages = false)
        assertEquals(4, ready.copy(pagesText = "1-3, 7").outputCount)
        assertTrue(ready.copy(pagesText = "1-3, 7").canRun)

        val tooFar = ready.copy(pagesText = "9-12")
        assertEquals(PageSelection.Result.Invalid(PageSelection.Problem.PastTheEnd(12, 10)), tooFar.selection)
        assertEquals(0, tooFar.outputCount)
        assertFalse(tooFar.canRun)
        assertFalse(ready.copy(pagesText = "").canRun)
    }

    @Test
    fun `taking pictures out counts the readable ones and needs at least one`() {
        val ready = PdfToImagesUiState(stage = ToJpgStage.READY, pageCount = 3, mode = PdfImageMode.EXTRACT)
        assertEquals(0, ready.outputCount)
        assertFalse(ready.canRun)
        val withPictures = ready.copy(readableImages = 4, unreadableImages = 2)
        assertEquals(4, withPictures.outputCount)
        assertTrue(withPictures.canRun)
    }

    @Test
    fun `nothing runs before the file is open`() {
        assertFalse(PdfToImagesUiState(stage = ToJpgStage.OPENING, pageCount = 3).canRun)
        assertFalse(PdfToImagesUiState(stage = ToJpgStage.PASSWORD, pageCount = 3).canRun)
    }

    @Test
    fun `sizes read the way people say them`() {
        assertEquals("512 B", readableSize(512))
        assertEquals("380 KB", readableSize(380L * 1024))
        assertTrue(readableSize(4_404_019L).matches(Regex("""4[.,]2 MB""")))
    }
}
