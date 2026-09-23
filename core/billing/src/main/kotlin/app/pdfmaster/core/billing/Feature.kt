package app.pdfmaster.core.billing

/**
 * Features that may one day sit behind the lifetime unlock.
 *
 * Two rules, and the second one is the important one:
 *
 * 1. A feature is listed here the day it is written, and its screen asks
 *    [EntitlementRepository] before doing the work — never a payment SDK.
 * 2. **Nothing that shipped free ever moves into this list.** Reading PDFs,
 *    capturing pages, corner cropping, reordering and exporting were promised
 *    free with no pro tier and no watermark, on the first screen of the app and
 *    on the store listing. Monetisation adds new capability; it never takes back
 *    what people already have.
 */
enum class Feature {
    /** Add text, pictures, shapes and freehand marks to a PDF, and take them out again. */
    EDIT_PDF,

    /** Searchable text layer in the exported PDF. */
    OCR_TEXT_LAYER,

    /** Combine several PDFs, or split one into parts. */
    MERGE_AND_SPLIT,

    /** Password-protect an exported PDF. */
    PASSWORD_PROTECT,

    /** Export many documents in one pass. */
    BATCH_EXPORT,

    /** Page sizes beyond A4 / Letter / Original. */
    CUSTOM_PAGE_SIZES,
}
