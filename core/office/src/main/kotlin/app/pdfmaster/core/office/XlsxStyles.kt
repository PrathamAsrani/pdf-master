package app.pdfmaster.core.office

import app.pdfmaster.core.model.CellStyle
import app.pdfmaster.core.model.HorizontalAlign
import app.pdfmaster.core.model.VerticalAlign
import org.w3c.dom.Element

/**
 * A workbook's `styles.xml`, resolved: for every style index a cell can name,
 * its number format code, whether it is bold, and the rest of its look.
 *
 * A cell says `s="7"`; entry 7 of `cellXfs` points at a number format, a font,
 * a fill and a border by index, and colours inside those may be theme slots.
 * All of that is followed once, here, so reading a cell is one list lookup.
 */
internal class XlsxStyles private constructor(private val formats: List<Format>) {

    data class Format(val code: String?, val bold: Boolean, val style: CellStyle)

    operator fun get(index: Int?): Format = index?.let { formats.getOrNull(it) } ?: PLAIN

    companion object {
        private val PLAIN = Format(code = null, bold = false, style = CellStyle.PLAIN)
        val EMPTY = XlsxStyles(emptyList())

        fun parse(styles: Element?, theme: List<Int>): XlsxStyles {
            if (styles == null) return EMPTY
            val custom = styles.childrenNamed("numFmts").firstOrNull()?.childrenNamed("numFmt").orEmpty()
                .mapNotNull { format ->
                    val id = format.attr("numFmtId")?.toIntOrNull() ?: return@mapNotNull null
                    id to format.attr("formatCode").orEmpty()
                }.toMap()

            val fonts = styles.childrenNamed("fonts").firstOrNull()?.childrenNamed("font").orEmpty()
            val defaultSize = fonts.firstOrNull()?.childrenNamed("sz")?.firstOrNull()?.attr("val")?.toFloatOrNull()
            val fills = styles.childrenNamed("fills").firstOrNull()?.childrenNamed("fill").orEmpty()
            val borders = styles.childrenNamed("borders").firstOrNull()?.childrenNamed("border").orEmpty()
            val xfs = styles.childrenNamed("cellXfs").firstOrNull()?.childrenNamed("xf").orEmpty()

            return XlsxStyles(
                xfs.map { xf ->
                    val numFmtId = xf.attr("numFmtId")?.toIntOrNull() ?: 0
                    val font = fonts.getOrNull(xf.attr("fontId")?.toIntOrNull() ?: 0)
                    val fill = fills.getOrNull(xf.attr("fillId")?.toIntOrNull() ?: 0)
                    val border = borders.getOrNull(xf.attr("borderId")?.toIntOrNull() ?: 0)
                    val alignment = xf.childrenNamed("alignment").firstOrNull()

                    val size = font?.childrenNamed("sz")?.firstOrNull()?.attr("val")?.toFloatOrNull()
                    Format(
                        code = custom[numFmtId] ?: NumberFormat.builtIn(numFmtId),
                        bold = font?.has("b") == true,
                        style = CellStyle(
                            italic = font?.has("i") == true,
                            underline = font?.has("u") == true,
                            strike = font?.has("strike") == true,
                            textColor = font?.childrenNamed("color")?.firstOrNull()?.let { color(it, theme) }
                                // Black text is the default; recording it would only stop dark mode adjusting it.
                                ?.takeIf { it != 0x000000 },
                            fillColor = fill?.let { fillColor(it, theme) },
                            sizePt = if (size != null && size != defaultSize) size else 0f,
                            horizontal = when (alignment?.attr("horizontal")) {
                                "left" -> HorizontalAlign.LEFT
                                "center", "centerContinuous" -> HorizontalAlign.CENTER
                                "right" -> HorizontalAlign.RIGHT
                                else -> HorizontalAlign.GENERAL
                            },
                            vertical = when (alignment?.attr("vertical")) {
                                "top" -> VerticalAlign.TOP
                                "center" -> VerticalAlign.CENTER
                                else -> VerticalAlign.BOTTOM
                            },
                            wrap = alignment?.attr("wrapText").let { it == "1" || it == "true" },
                            borderTop = border?.let { side(it, "top", theme) },
                            borderRight = border?.let { side(it, "right", theme) },
                            borderBottom = border?.let { side(it, "bottom", theme) },
                            borderLeft = border?.let { side(it, "left", theme) },
                        ),
                    )
                },
            )
        }

        /**
         * A `<b/>` that is not `<b val="0"/>`. Excel writes the second to turn
         * bold *off* in a style that would otherwise inherit it.
         */
        private fun Element.has(name: String): Boolean {
            val element = childrenNamed(name).firstOrNull() ?: return false
            val value = element.attr("val")
            return value != "0" && value != "false" && value != "none"
        }

        /** A solid fill's colour. Patterned fills (hatching) are shown by their foreground. */
        private fun fillColor(fill: Element, theme: List<Int>): Int? {
            val pattern = fill.childrenNamed("patternFill").firstOrNull() ?: return null
            val type = pattern.attr("patternType")
            if (type == null || type == "none") return null
            val colour = pattern.childrenNamed("fgColor").firstOrNull() ?: pattern.childrenNamed("bgColor").firstOrNull()
            return colour?.let { color(it, theme) }
        }

        private fun side(border: Element, name: String, theme: List<Int>): Int? {
            val side = border.childrenNamed(name).firstOrNull() ?: return null
            val styleName = side.attr("style")
            if (styleName == null || styleName == "none") return null
            return side.childrenNamed("color").firstOrNull()?.let { color(it, theme) } ?: 0x000000
        }

        /** `rgb`, `indexed` or `theme` + `tint`, to 0xRRGGBB. `auto` is the default colour: null. */
        fun color(element: Element, theme: List<Int>): Int? {
            if (element.attr("auto") == "1") return null
            val base = element.attr("rgb")?.let { argb ->
                argb.takeLast(6).toIntOrNull(16)
            } ?: element.attr("theme")?.toIntOrNull()?.let { ExcelPalette.theme(it, theme) }
                ?: element.attr("indexed")?.toIntOrNull()?.let { index ->
                    // 64 is "system foreground" and 65 "system background": the defaults.
                    if (index >= 64) null else ExcelPalette.indexed(index)
                }
                ?: return null
            val tint = element.attr("tint")?.toDoubleOrNull() ?: 0.0
            return ExcelPalette.tint(base, tint)
        }

        /**
         * The colour scheme from `theme1.xml`, in its written order: dk1, lt1,
         * dk2, lt2, accent1–6, hlink, folHlink. A system colour carries its
         * last value in `lastClr`.
         */
        fun theme(root: Element?): List<Int> {
            val scheme = root?.allDescendantsNamed("clrScheme")?.firstOrNull() ?: return ExcelPalette.DEFAULT_THEME
            val names = listOf("dk1", "lt1", "dk2", "lt2", "accent1", "accent2", "accent3", "accent4", "accent5", "accent6", "hlink", "folHlink")
            return names.mapIndexed { index, name ->
                val slot = scheme.childrenNamed(name).firstOrNull()
                val srgb = slot?.childrenNamed("srgbClr")?.firstOrNull()?.attr("val")
                val sys = slot?.childrenNamed("sysClr")?.firstOrNull()?.attr("lastClr")
                (srgb ?: sys)?.toIntOrNull(16) ?: ExcelPalette.DEFAULT_THEME[index]
            }
        }
    }
}
