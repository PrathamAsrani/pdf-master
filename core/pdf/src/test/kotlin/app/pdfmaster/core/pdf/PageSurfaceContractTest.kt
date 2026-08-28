package app.pdfmaster.core.pdf

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The product promise "page numbers are guides in the app, never printed" is
 * kept by giving the exporter a drawing surface that cannot express text.
 *
 * If this test fails, someone widened [PageSurface]. Do not update the expected
 * value — remove whatever was added, and draw it in the Arrange UI instead.
 */
class PageSurfaceContractTest {

    @Test
    fun `a page surface can only draw an image`() {
        val methods = PageSurface::class.java.declaredMethods.map { it.name }.sorted()
        assertEquals(listOf("drawPageImage"), methods)
    }
}
