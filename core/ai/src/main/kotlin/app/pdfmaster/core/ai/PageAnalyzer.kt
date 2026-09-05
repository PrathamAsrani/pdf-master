package app.pdfmaster.core.ai

import android.content.Context
import android.graphics.Bitmap
import androidx.annotation.WorkerThread
import com.googlecode.tesseract.android.TessBaseAPI
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.tensorflow.lite.Interpreter
import java.io.Closeable
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel

/** Reads one rendered page. Implementations run entirely on this device. */
interface PageAnalyzer : Closeable {
    suspend fun analyze(pageIndex: Int, bitmap: Bitmap): PageContent
}

/**
 * OCR plus image classification, both from models bundled in the APK.
 *
 * Nothing here opens a socket. Tesseract's language data and the classifier
 * weights ship inside the app precisely because the app has no way to download
 * them — and no permission to try.
 *
 * A page is treated as one or the other, not both: once enough text comes off a
 * page, the classifier's opinion of it is noise ("menu", "web site", "envelope"
 * are what ImageNet calls a document) and is discarded. Labels are only kept for
 * pages that are essentially pictures.
 */
class OnDeviceAnalyzer(private val context: Context) : PageAnalyzer {

    private val tesseract: TessBaseAPI? by lazy { initTesseract() }
    private val classifier: Interpreter? by lazy { initClassifier() }
    private val labels: List<String> by lazy { readLabels() }

    override suspend fun analyze(pageIndex: Int, bitmap: Bitmap): PageContent =
        withContext(Dispatchers.Default) {
            val text = recogniseText(bitmap)
            val labels = if (text.length < MIN_TEXT_FOR_A_TEXT_PAGE) classify(bitmap) else emptyList()
            PageContent(pageIndex = pageIndex, text = text, labels = labels)
        }

    @WorkerThread
    private fun recogniseText(bitmap: Bitmap): String {
        val api = tesseract ?: return ""
        return runCatching {
            synchronized(api) {
                api.setImage(bitmap)
                val text = api.utF8Text.orEmpty()
                api.clear()
                text
            }
        }.getOrDefault("").trim().normaliseWhitespace()
    }

    @WorkerThread
    private fun classify(bitmap: Bitmap): List<String> {
        val interpreter = classifier ?: return emptyList()
        if (labels.isEmpty()) return emptyList()

        return runCatching {
            val input = bitmap.toModelInput()
            val output = Array(1) { ByteArray(labels.size) }
            synchronized(interpreter) { interpreter.run(input, output) }

            output[0]
                .mapIndexed { index, score -> index to (score.toInt() and 0xFF) / 255f }
                .filter { (index, confidence) ->
                    // Index 0 is ImageNet's "background" class and never useful.
                    index != 0 && confidence >= MIN_LABEL_CONFIDENCE
                }
                .sortedByDescending { it.second }
                .take(MAX_LABELS_PER_PAGE)
                .flatMap { (index, _) -> PageLabels.expand(labels[index]) }
                .distinct()
        }.getOrDefault(emptyList())
    }

    /** Quantised MobileNet wants 224x224 unsigned bytes, RGB, no normalisation. */
    private fun Bitmap.toModelInput(): ByteBuffer {
        val scaled = Bitmap.createScaledBitmap(this, INPUT_SIZE, INPUT_SIZE, true)
        val buffer = ByteBuffer.allocateDirect(INPUT_SIZE * INPUT_SIZE * CHANNELS)
        buffer.order(ByteOrder.nativeOrder())

        val pixels = IntArray(INPUT_SIZE * INPUT_SIZE)
        scaled.getPixels(pixels, 0, INPUT_SIZE, 0, 0, INPUT_SIZE, INPUT_SIZE)
        pixels.forEach { pixel ->
            buffer.put(((pixel shr 16) and 0xFF).toByte())
            buffer.put(((pixel shr 8) and 0xFF).toByte())
            buffer.put((pixel and 0xFF).toByte())
        }
        buffer.rewind()
        if (scaled !== this) scaled.recycle()
        return buffer
    }

    /**
     * Tesseract reads its language data off the filesystem, not out of the APK,
     * so the bundled copy is unpacked once into app storage.
     */
    private fun initTesseract(): TessBaseAPI? = runCatching {
        val dataDir = File(context.filesDir, TESS_DIR)
        val tessdata = File(dataDir, "tessdata")
        val trained = File(tessdata, "$LANGUAGE.traineddata")

        if (!trained.exists() || trained.length() == 0L) {
            tessdata.mkdirs()
            context.assets.open("tessdata/$LANGUAGE.traineddata").use { input ->
                trained.outputStream().use { output -> input.copyTo(output) }
            }
        }

        TessBaseAPI().apply {
            if (!init(dataDir.absolutePath, LANGUAGE)) {
                recycle()
                return null
            }
            pageSegMode = TessBaseAPI.PageSegMode.PSM_AUTO
        }
    }.getOrNull()

    private fun initClassifier(): Interpreter? = runCatching {
        val descriptor = context.assets.openFd(CLASSIFIER_ASSET)
        val model = descriptor.use {
            it.createInputStream().channel.map(
                FileChannel.MapMode.READ_ONLY,
                it.startOffset,
                it.declaredLength,
            )
        }
        Interpreter(model, Interpreter.Options().apply { numThreads = 2 })
    }.getOrNull()

    private fun readLabels(): List<String> = runCatching {
        context.assets.open(LABELS_ASSET).bufferedReader().useLines { lines ->
            lines.map { it.trim() }.toList()
        }
    }.getOrDefault(emptyList())

    override fun close() {
        runCatching { tesseract?.recycle() }
        runCatching { classifier?.close() }
    }

    private companion object {
        const val LANGUAGE = "eng"
        const val TESS_DIR = "tesseract"
        const val CLASSIFIER_ASSET = "page-classifier.tflite"
        const val LABELS_ASSET = "page-classifier-labels.txt"

        const val INPUT_SIZE = 224
        const val CHANNELS = 3

        /**
         * Below this many characters a page is a picture with incidental marks
         * on it, not a document, and its labels are worth keeping.
         */
        const val MIN_TEXT_FOR_A_TEXT_PAGE = 40

        const val MIN_LABEL_CONFIDENCE = 0.20f
        const val MAX_LABELS_PER_PAGE = 3
    }
}

private fun String.normaliseWhitespace(): String =
    split('\n').joinToString("\n") { it.trim() }
        .replace(Regex("[ \t]+"), " ")
        .replace(Regex("\n{3,}"), "\n\n")
        .trim()
