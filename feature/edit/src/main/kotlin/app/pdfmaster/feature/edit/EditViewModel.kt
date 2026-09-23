package app.pdfmaster.feature.edit

import android.graphics.Bitmap
import android.util.LruCache
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.pdfmaster.core.billing.Feature
import app.pdfmaster.core.billing.PricingCatalog
import app.pdfmaster.core.billing.PurchaseResult
import app.pdfmaster.core.data.AppContainer
import app.pdfmaster.core.data.PdfOpenResult
import app.pdfmaster.core.model.EditFont
import app.pdfmaster.core.model.EditPoint
import app.pdfmaster.core.model.EditRect
import app.pdfmaster.core.model.EraseEdit
import app.pdfmaster.core.model.ImageEdit
import app.pdfmaster.core.model.InkEdit
import app.pdfmaster.core.model.PageEdit
import app.pdfmaster.core.model.PdfFile
import app.pdfmaster.core.model.RectCorner
import app.pdfmaster.core.model.ShapeEdit
import app.pdfmaster.core.model.ShapeKind
import app.pdfmaster.core.model.TextEdit
import app.pdfmaster.core.model.boundsContain
import app.pdfmaster.core.model.aspect
import app.pdfmaster.core.model.contains
import app.pdfmaster.core.model.fittedOnPage
import app.pdfmaster.core.model.grown
import app.pdfmaster.core.model.movedBy
import app.pdfmaster.core.model.scaled
import app.pdfmaster.core.model.withCornerMoved
import app.pdfmaster.core.model.withCornerMovedKeepingShape
import app.pdfmaster.core.pdf.PageTextRun
import app.pdfmaster.core.pdf.PdfPageRenderer
import app.pdfmaster.core.pdf.roomToTheRight
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** What a touch on the page means. */
internal enum class EditTool { TEXT, DRAW, SHAPE, IMAGE, ERASE, PICK_COLOUR }

/** What the text sheet is about to change. */
internal sealed interface TextTarget {
    /** Words that are not on the page yet. */
    data class New(val rect: EditRect) : TextTarget

    /** Text this person added earlier and is retyping. */
    data class Added(val id: String) : TextTarget

    /** Text the document came with: it gets erased and written again. */
    data class Existing(val run: PageTextRun) : TextTarget
}

/** The text sheet, and what it started with. */
internal data class TextPrompt(val target: TextTarget, val initial: String)

internal data class EditUiState(
    val document: PdfFile? = null,
    val pageCount: Int = 0,
    val page: Int = 0,
    /** Page size in PDF points, which is the space every edit is stored in. */
    val pageWidthPt: Float = 0f,
    val pageHeightPt: Float = 0f,
    val tool: EditTool = EditTool.DRAW,
    val shape: ShapeKind = ShapeKind.RECTANGLE,
    val colorArgb: Int = 0xFFDC2626.toInt(),
    val strokeWidthPt: Float = 2f,
    val textSizePt: Float = 14f,
    val font: EditFont = EditFont.REGULAR,
    val edits: List<PageEdit> = emptyList(),
    val loading: Boolean = true,
    val failed: Boolean = false,
    val saving: Boolean = false,
    val savedAs: PdfFile? = null,
    val message: String? = null,
    /** False only when this document still has to be paid for. */
    val paidFor: Boolean = true,
    /** The text already on this page, and what can be tapped to change it. */
    val runs: List<PageTextRun> = emptyList(),
    val selectedId: String? = null,
    val textPrompt: TextPrompt? = null,
    val paywall: PaywallReason? = null,
    val price: String = "",
    val purchasing: Boolean = false,
) {
    val canUndo: Boolean get() = edits.isNotEmpty()
    val editsOnPage: List<PageEdit> get() = edits.filter { it.pageIndex == page }
    val selected: PageEdit? get() = edits.firstOrNull { it.id == selectedId }
}

/**
 * Holds the edits someone is making and the page they are looking at.
 *
 * Edits are kept as a list and applied to the original file only when it is
 * saved, so undo is a `dropLast` rather than a re-render, and the file on disk
 * is untouched until the moment it is deliberately written.
 */
internal class EditViewModel(
    private val container: AppContainer,
    private val documentId: String,
) : ViewModel() {

    private val _uiState = MutableStateFlow(EditUiState())
    val uiState: StateFlow<EditUiState> = _uiState.asStateFlow()

    private var renderer: PdfPageRenderer? = null
    private val rendererLock = Mutex()

    private val pictures = HashMap<String, Bitmap>()

    private val pageCache = object : LruCache<String, Bitmap>(
        (Runtime.getRuntime().maxMemory() / 8).coerceAtMost(48L * 1024 * 1024).toInt()
    ) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    init {
        viewModelScope.launch {
            val document = container.documents.byId(documentId)
            if (document == null) {
                _uiState.value = EditUiState(loading = false, failed = true)
                return@launch
            }
            when (val opened = container.documents.openRenderer(document)) {
                is PdfOpenResult.Opened -> {
                    rendererLock.withLock { renderer = opened.renderer }
                    val count = withContext(Dispatchers.IO) { opened.renderer.pageCount }
                    _uiState.value = _uiState.value.copy(
                        document = document,
                        pageCount = count,
                        loading = false,
                        failed = count == 0,
                    )
                    measurePage(0)
                    refreshEntitlement()
                    loadRuns(0)
                }
                // A protected document is unlocked in the reader, which is where
                // the person came from; the editor does not ask a second time.
                else -> _uiState.value = EditUiState(document = document, loading = false, failed = true)
            }
        }
    }

    suspend fun page(index: Int, widthPx: Int): Bitmap? {
        val key = "$index@$widthPx"
        pageCache.get(key)?.let { return it }
        val active = rendererLock.withLock { renderer } ?: return null
        return withContext(Dispatchers.IO) {
            active.renderPage(index, widthPx)?.also { pageCache.put(key, it) }
        }
    }

    /** An added picture, for the preview. Decoded once and kept while editing. */
    suspend fun picture(path: String): Bitmap? {
        pictures[path]?.let { return it }
        return container.applyPdfEdits.preview(path)?.also { pictures[path] = it }
    }

    fun goToPage(index: Int) {
        val bounded = index.coerceIn(0, (_uiState.value.pageCount - 1).coerceAtLeast(0))
        _uiState.value = _uiState.value.copy(page = bounded, selectedId = null, runs = emptyList())
        viewModelScope.launch {
            measurePage(bounded)
            loadRuns(bounded)
        }
    }

    /** What the page already says, so it can be tapped and changed. */
    private suspend fun loadRuns(index: Int) {
        val document = _uiState.value.document ?: return
        val runs = container.pageText.runs(document, index)
        if (_uiState.value.page == index) _uiState.value = _uiState.value.copy(runs = runs)
    }

    /**
     * The page's size in points, which is what turns a finger position on the
     * screen into a position in the document.
     */
    private suspend fun measurePage(index: Int) {
        val active = rendererLock.withLock { renderer } ?: return
        val (width, height) = withContext(Dispatchers.IO) { active.sizePt(index) }
        _uiState.value = _uiState.value.copy(pageWidthPt = width, pageHeightPt = height)
    }

    fun setTool(tool: EditTool) {
        _uiState.value = _uiState.value.copy(tool = tool)
    }

    fun setShape(kind: ShapeKind) {
        _uiState.value = _uiState.value.copy(shape = kind, tool = EditTool.SHAPE)
    }

    fun setColor(argb: Int) {
        _uiState.value = _uiState.value.copy(colorArgb = argb)
    }

    fun setStrokeWidth(points: Float) {
        _uiState.value = _uiState.value.copy(strokeWidthPt = points)
    }

    fun setTextSize(points: Float) {
        _uiState.value = _uiState.value.copy(textSizePt = points)
    }

    fun setFont(font: EditFont) {
        _uiState.value = _uiState.value.copy(font = font)
    }

    // ---- touching the page --------------------------------------------------

    /**
     * A tap decides for itself what it meant, in this order: something already
     * added is selected, text on the page is opened for editing, and anything
     * else starts something new. Guessing in that order is what makes the
     * editor feel like it understands the page rather than the toolbar.
     */
    fun tapAt(point: EditPoint) {
        val state = _uiState.value

        if (state.tool == EditTool.PICK_COLOUR) {
            runAt(point)?.let { pickColour(it.colorArgb) }
            return
        }

        val hit = editAt(point)
        if (hit != null) {
            _uiState.value = state.copy(selectedId = hit.id)
            return
        }
        // Only a selection that still exists is worth a tap to dismiss.
        if (state.selected != null) {
            _uiState.value = state.copy(selectedId = null)
            return
        }

        if (state.tool == EditTool.TEXT) {
            val run = runAt(point)
            _uiState.value = if (run != null) {
                // Text the document came with: retype it in place.
                state.copy(textPrompt = TextPrompt(TextTarget.Existing(run), run.text))
            } else {
                state.copy(textPrompt = TextPrompt(TextTarget.New(newTextRect(point)), ""))
            }
        }
    }

    /** A second tap on one's own text opens it for retyping. */
    fun doubleTapAt(point: EditPoint) {
        val edit = editAt(point) as? TextEdit ?: return
        _uiState.value = _uiState.value.copy(
            selectedId = edit.id,
            textPrompt = TextPrompt(TextTarget.Added(edit.id), edit.text),
        )
    }

    /** The topmost edit under the finger: the last drawn is the first found. */
    private fun editAt(point: EditPoint): PageEdit? =
        _uiState.value.editsOnPage.lastOrNull { it.boundsContain(point) }

    private fun runAt(point: EditPoint): PageTextRun? =
        _uiState.value.runs.firstOrNull { it.rect.grown(RUN_TOUCH_SLOP_PT).contains(point) }

    private fun newTextRect(point: EditPoint): EditRect {
        val width = (_uiState.value.pageWidthPt - point.x - TEXT_MARGIN_PT).coerceAtLeast(MIN_TEXT_WIDTH_PT)
        return EditRect(point.x, point.y, width, _uiState.value.textSizePt * 3f)
    }

    // ---- changing what is there ---------------------------------------------

    /** Confirms the text sheet, whatever it was about. */
    fun confirmText(text: String) {
        val prompt = _uiState.value.textPrompt ?: return
        _uiState.value = _uiState.value.copy(textPrompt = null)
        if (text.isBlank()) {
            if (prompt.target is TextTarget.Added) deleteEdit((prompt.target as TextTarget.Added).id)
            return
        }

        when (val target = prompt.target) {
            is TextTarget.New -> addText(target.rect, text)
            is TextTarget.Added -> updateEdit(target.id) { (it as TextEdit).copy(text = text) }
            is TextTarget.Existing -> replaceRun(target.run, text)
        }
    }

    fun dismissText() {
        _uiState.value = _uiState.value.copy(textPrompt = null)
    }

    /**
     * Swaps a line the document came with for new words: the original glyphs
     * are erased and the replacement is drawn in their place, at the size and
     * colour the page was using.
     */
    private fun replaceRun(run: PageTextRun, text: String) {
        val state = _uiState.value
        val erase = EraseEdit(pageIndex = state.page, rect = run.rect.grown(REPLACE_PADDING_PT))
        val width = replacementWidth(run, text)
        val replacement = TextEdit(
            pageIndex = state.page,
            rect = EditRect(
                left = run.rect.left,
                top = run.rect.top,
                width = width,
                height = wrappedHeight(text, width, run.sizePt),
            ),
            text = text,
            sizePt = run.sizePt,
            colorArgb = run.colorArgb,
            font = state.font,
        )
        _uiState.value = state.copy(
            edits = state.edits + erase + replacement,
            selectedId = replacement.id,
        )
    }

    /**
     * The width the replacement is laid out in.
     *
     * Shorter words than the ones being replaced keep the original box, so a
     * small correction stays exactly where it was. Longer words get the whole
     * column and no more — measuring them here would need a font and a text
     * engine the ViewModel has no business holding, and an estimate that comes
     * out short clips the last word off instead of wrapping it.
     */
    private fun replacementWidth(run: PageTextRun, text: String): Float {
        val state = _uiState.value
        if (text.length <= run.text.length) return run.rect.width
        return roomToTheRight(
            run = run,
            others = state.runs,
            pageWidthPt = state.pageWidthPt,
            marginPt = TEXT_MARGIN_PT,
            gapPt = COLUMN_GAP_PT,
        )
    }

    /**
     * Tall enough for the lines the words will wrap onto, plus one.
     *
     * The spare line is the whole point: the count comes from an estimated
     * glyph width, and an estimate that runs short cuts the tail off the text
     * rather than wrapping it. Height costs nothing here — the box is only a
     * wrapping constraint, and the outline drawn round a selection is measured
     * from the type size, not from this.
     */
    private fun wrappedHeight(text: String, width: Float, sizePt: Float): Float {
        val perLine = (width / (sizePt * AVERAGE_GLYPH_WIDTH)).coerceAtLeast(1f)
        val lines = kotlin.math.ceil(text.length / perLine).coerceAtLeast(1f)
        return (lines + 1f) * sizePt * LINE_HEIGHT
    }

    /** Drag: moves what is selected. */
    fun moveSelected(dx: Float, dy: Float) {
        val id = _uiState.value.selectedId ?: return
        updateEdit(id) { edit ->
            when (edit) {
                is TextEdit -> edit.copy(rect = onPage(edit.rect.movedBy(dx, dy)))
                is ImageEdit -> edit.copy(rect = keepingShape(edit.rect.movedBy(dx, dy)))
                is ShapeEdit -> edit.copy(rect = onPage(edit.rect.movedBy(dx, dy)))
                is EraseEdit -> edit.copy(rect = onPage(edit.rect.movedBy(dx, dy)))
                is InkEdit -> edit.copy(points = edit.points.map { EditPoint(it.x + dx, it.y + dy) })
            }
        }
    }

    /** Two fingers: text grows by its type size, everything else by its box. */
    fun resizeSelected(factor: Float) {
        val id = _uiState.value.selectedId ?: return
        if (factor.isNaN() || factor <= 0f) return
        updateEdit(id) { edit ->
            when (edit) {
                is TextEdit -> {
                    val size = (edit.sizePt * factor).coerceIn(MIN_TEXT_SIZE_PT, MAX_TEXT_SIZE_PT)
                    edit.copy(sizePt = size, rect = onPage(edit.rect.copy(height = size * 3f)))
                }
                // A picture keeps its shape: both sides by the same amount.
                is ImageEdit -> edit.copy(rect = keepingShape(edit.rect.scaled(factor)))
                is ShapeEdit -> edit.copy(rect = onPage(edit.rect.scaled(factor)))
                is EraseEdit -> edit.copy(rect = onPage(edit.rect.scaled(factor)))
                is InkEdit -> edit.copy(strokeWidthPt = (edit.strokeWidthPt * factor).coerceIn(0.5f, 24f))
            }
        }
    }

    /**
     * Dragging the corner handle. Text grows by its type size and a picture
     * keeps its proportions, so a corner never squashes what it is resizing.
     */
    fun resizeSelectedBy(corner: RectCorner, dx: Float, dy: Float) {
        val id = _uiState.value.selectedId ?: return
        updateEdit(id) { edit ->
            when (edit) {
                // A box someone drew is adjusted a corner at a time, which is
                // the whole point of being able to take hold of one: an erase
                // put down roughly is trimmed to the words it should cover
                // without starting again.
                is EraseEdit -> edit.copy(
                    rect = onPage(edit.rect.withCornerMoved(corner, dx, dy, MIN_IMAGE_PT))
                )
                is ShapeEdit -> edit.copy(
                    rect = onPage(edit.rect.withCornerMoved(corner, dx, dy, MIN_IMAGE_PT))
                )
                is ImageEdit -> edit.copy(
                    rect = keepingShape(
                        edit.rect.withCornerMovedKeepingShape(corner, dx, dy, MIN_IMAGE_PT)
                    )
                )
                else -> resizeByDrag(edit, dx, dy)
            }
        }
    }

    /** Text sizes from its one grip: wider with the drag, taller by type size. */
    private fun resizeByDrag(edit: PageEdit, dx: Float, dy: Float): PageEdit = when (edit) {
        is TextEdit -> {
            val size = (edit.sizePt + dy * TEXT_SIZE_PER_POINT).coerceIn(MIN_TEXT_SIZE_PT, MAX_TEXT_SIZE_PT)
            edit.copy(
                sizePt = size,
                rect = onPage(
                    edit.rect.copy(
                        width = (edit.rect.width + dx).coerceAtLeast(MIN_TEXT_WIDTH_PT),
                        height = size * 3f,
                    )
                ),
            )
        }
        // A stroke has no box to pull; two fingers scale its width instead.
        else -> edit
    }

    /** A colour lifted off the page, or chosen from the palette. */
    fun pickColour(argb: Int) {
        val state = _uiState.value.copy(colorArgb = argb)
        _uiState.value = state
        val id = state.selectedId ?: return
        updateEdit(id) { edit ->
            when (edit) {
                is TextEdit -> edit.copy(colorArgb = argb)
                is ShapeEdit -> edit.copy(strokeArgb = argb)
                is InkEdit -> edit.copy(colorArgb = argb)
                else -> edit
            }
        }
    }

    fun deleteSelected() {
        _uiState.value.selectedId?.let { deleteEdit(it) }
    }

    private fun deleteEdit(id: String) {
        _uiState.value = _uiState.value.copy(
            edits = _uiState.value.edits.filterNot { it.id == id },
            selectedId = null,
        )
    }

    private fun updateEdit(id: String, block: (PageEdit) -> PageEdit) {
        _uiState.value = _uiState.value.copy(
            edits = _uiState.value.edits.map { if (it.id == id) block(it) else it },
        )
    }

    // ---- adding edits -------------------------------------------------------

    fun addText(rect: EditRect, text: String) {
        if (text.isBlank()) return
        val state = _uiState.value
        add(
            TextEdit(
                pageIndex = state.page,
                rect = onPage(rect),
                text = text,
                sizePt = state.textSizePt,
                colorArgb = state.colorArgb,
                font = state.font,
            )
        )
    }

    fun addShape(rect: EditRect) {
        val state = _uiState.value
        add(
            ShapeEdit(
                pageIndex = state.page,
                rect = onPage(rect),
                kind = state.shape,
                strokeArgb = state.colorArgb,
                strokeWidthPt = state.strokeWidthPt,
            )
        )
    }

    fun addInk(points: List<EditPoint>) {
        if (points.size < 2) return
        val state = _uiState.value
        add(
            InkEdit(
                pageIndex = state.page,
                points = points,
                colorArgb = state.colorArgb,
                strokeWidthPt = state.strokeWidthPt,
            )
        )
    }

    /**
     * Places a picture at the proportions it actually has.
     *
     * [rect] says where the person put it and, if they dragged a box, how big
     * they want it; the shape comes from the picture. Stretching a photo to fit
     * whatever rectangle a finger swept is the difference between an editor and
     * a toy.
     */
    fun addImage(rect: EditRect, path: String) {
        viewModelScope.launch {
            val kept = container.applyPdfEdits.keepImage(path)
            val size = container.applyPdfEdits.imageSize(kept)
            val shaped = if (size == null || size.first <= 0 || size.second <= 0) {
                rect
            } else {
                fitToAspect(rect, size.first.toFloat() / size.second.toFloat())
            }
            add(ImageEdit(pageIndex = _uiState.value.page, rect = onPage(shaped), imagePath = kept))
        }
    }

    /** The largest box of this shape that fits where the picture was put. */
    private fun fitToAspect(rect: EditRect, aspect: Float): EditRect {
        val state = _uiState.value
        val maxWidth = (state.pageWidthPt - rect.left).coerceAtLeast(MIN_IMAGE_PT)
        val maxHeight = (state.pageHeightPt - rect.top).coerceAtLeast(MIN_IMAGE_PT)

        // A tap gives a default size; a drag gives the box the finger swept.
        val wanted = if (rect.width <= MIN_IMAGE_PT || rect.height <= MIN_IMAGE_PT) {
            minOf(DEFAULT_IMAGE_PT, maxWidth) to minOf(DEFAULT_IMAGE_PT / aspect, maxHeight)
        } else {
            rect.width to rect.height
        }

        var width = minOf(wanted.first, maxWidth)
        var height = width / aspect
        if (height > minOf(wanted.second, maxHeight)) {
            height = minOf(wanted.second, maxHeight)
            width = height * aspect
        }
        return EditRect(rect.left, rect.top, width, height)
    }

    fun addErase(rect: EditRect) {
        if (rect.width < 1f || rect.height < 1f) return
        add(EraseEdit(pageIndex = _uiState.value.page, rect = onPage(rect)))
    }

    /**
     * Keeps an edit on the sheet. A box that starts near the right edge is
     * narrowed rather than allowed to run off the page, where the writer would
     * happily put ink nobody can see or print.
     */
    /** [fittedOnPage], with this page's size filled in. */
    private fun keepingShape(rect: EditRect): EditRect {
        val state = _uiState.value
        return rect.fittedOnPage(state.pageWidthPt, state.pageHeightPt, MIN_IMAGE_PT)
    }

    private fun onPage(rect: EditRect): EditRect {
        val state = _uiState.value
        val pageWidth = state.pageWidthPt.takeIf { it > 0f } ?: return rect
        val pageHeight = state.pageHeightPt.takeIf { it > 0f } ?: return rect

        val left = rect.left.coerceIn(0f, pageWidth)
        val top = rect.top.coerceIn(0f, pageHeight)
        return EditRect(
            left = left,
            top = top,
            width = rect.width.coerceAtMost(pageWidth - left),
            height = rect.height.coerceAtMost(pageHeight - top),
        )
    }

    private companion object {
        const val TEXT_MARGIN_PT = 24f
        const val MIN_TEXT_WIDTH_PT = 90f
        const val MIN_TEXT_SIZE_PT = 5f
        const val MAX_TEXT_SIZE_PT = 96f

        /** How much type size a point of downward drag is worth. */
        const val TEXT_SIZE_PER_POINT = 0.25f

        /** A finger is wider than a line of 9pt type. */
        const val RUN_TOUCH_SLOP_PT = 6f

        /** A tapped picture arrives this wide; a dragged one takes the box. */
        const val DEFAULT_IMAGE_PT = 180f
        const val MIN_IMAGE_PT = 12f

        /** Erasing a hair beyond the glyphs, so no stray dot of the old line survives. */
        const val REPLACE_PADDING_PT = 1.5f

        /**
         * A rough advance per character, as a fraction of the type size. Only
         * used to size a box before the text is measured for real on screen;
         * mixed scripts and wide digits make anything more precise a lie.
         */
        const val AVERAGE_GLYPH_WIDTH = 0.52f
        const val LINE_HEIGHT = 1.2f

        /** Kept clear of whatever sits in the next column. */
        const val COLUMN_GAP_PT = 4f

        const val PENDING_MESSAGE = "Payment is still going through. The document saves as soon as it lands."
    }

    private fun add(edit: PageEdit) {
        _uiState.value = _uiState.value.copy(
            edits = _uiState.value.edits + edit,
            // Whatever was just made is what the handles should be around.
            selectedId = edit.id,
        )
    }

    fun undo() {
        val edits = _uiState.value.edits
        if (edits.isEmpty()) return
        val remaining = edits.dropLast(1)
        // Dropping the selected edit must drop the selection with it. Left
        // dangling, the id still reads as "something is selected", so the next
        // tap on the page is spent clearing it and appears to do nothing.
        _uiState.value = _uiState.value.copy(
            edits = remaining,
            selectedId = _uiState.value.selectedId?.takeIf { id -> remaining.any { it.id == id } },
        )
    }

    // ---- paying and saving --------------------------------------------------

    /**
     * Whether this document has been paid for. Everything up to this point —
     * opening the editor, drawing, erasing, seeing the result — is free; the
     * charge is for keeping it.
     */
    private fun paidFor(): Boolean {
        val document = _uiState.value.document ?: return true
        return container.entitlements.covers(Feature.EDIT_PDF, document.id)
    }

    private fun refreshEntitlement() {
        _uiState.value = _uiState.value.copy(paidFor = paidFor())
        if (!paidFor()) {
            viewModelScope.launch {
                val price = container.purchases.displayPrice(Feature.EDIT_PDF)
                    ?: PricingCatalog.of(Feature.EDIT_PDF)?.fallbackDisplay.orEmpty()
                _uiState.value = _uiState.value.copy(price = price)
            }
        }
    }

    fun save() {
        val state = _uiState.value
        if (state.edits.isEmpty() || state.saving) return
        if (!state.paidFor) {
            _uiState.value = state.copy(paywall = PaywallReason.SAVE)
            return
        }
        write()
    }

    /**
     * A capture got through — a cast or a mirrored screen, since the window
     * flag stops the rest. The result is on screen, so this is the moment to
     * ask rather than a moment to scold.
     */
    fun onScreenCaptured() {
        if (_uiState.value.paidFor || _uiState.value.paywall != null) return
        _uiState.value = _uiState.value.copy(paywall = PaywallReason.SCREENSHOT)
    }

    fun dismissPaywall() {
        _uiState.value = _uiState.value.copy(paywall = null)
    }

    /** [host] is the Activity the store's own sheet needs. */
    fun pay(host: Any) {
        val state = _uiState.value
        val document = state.document ?: return
        if (state.purchasing) return

        _uiState.value = state.copy(purchasing = true)
        viewModelScope.launch {
            when (val result = container.purchases.purchase(host, Feature.EDIT_PDF, document.id)) {
                PurchaseResult.Purchased, PurchaseResult.AlreadyOwned -> {
                    _uiState.value = _uiState.value.copy(
                        purchasing = false,
                        paywall = null,
                        paidFor = true,
                    )
                    write()
                }
                // UPI settles after the sheet closes; the save waits for it.
                PurchaseResult.Pending -> _uiState.value = _uiState.value.copy(
                    purchasing = false,
                    paywall = null,
                    message = PENDING_MESSAGE,
                )
                PurchaseResult.Cancelled -> _uiState.value = _uiState.value.copy(purchasing = false)
                is PurchaseResult.Failed -> _uiState.value = _uiState.value.copy(
                    purchasing = false,
                    paywall = null,
                    message = result.message,
                )
            }
        }
    }

    private fun write() {
        val state = _uiState.value
        val document = state.document ?: return
        _uiState.value = state.copy(saving = true)
        viewModelScope.launch {
            val result = container.applyPdfEdits(document, state.edits)
            // The credit is spent only once the file exists: a failed write
            // must never cost someone the thing they paid for.
            if (result.isSuccess) container.entitlements.spend(Feature.EDIT_PDF, document.id)
            _uiState.value = _uiState.value.copy(
                saving = false,
                savedAs = result.getOrNull(),
                message = result.exceptionOrNull()?.message,
                paidFor = paidFor(),
            )
        }
    }

    fun onMessageShown() {
        _uiState.value = _uiState.value.copy(message = null)
    }

    override fun onCleared() {
        pageCache.evictAll()
        renderer?.close()
        renderer = null
    }

}
