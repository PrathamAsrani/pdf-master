package app.pdfmaster.core.ai

import android.content.Context
import android.util.Log
import com.google.mediapipe.tasks.genai.llminference.LlmInference
import com.google.mediapipe.tasks.genai.llminference.LlmInferenceSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.File

/**
 * A small language model, run entirely on this device.
 *
 * Consulted last, never first. Arithmetic goes to a parser, categories ("which
 * company") to the entity matcher, and anything the pages answer directly is
 * quoted from them — all three are exact. This exists for what none of those can
 * take: paraphrase, and general knowledge the document does not contain.
 *
 * Small enough to fit in a phone app, and small enough to be wrong. Everything
 * it produces is labelled as written by the model rather than quoted, because a
 * reader has to be able to tell the two apart.
 *
 * No network: the weights are a local file and the runtime's own INTERNET
 * permission is stripped from the merged manifest.
 */
class LlmAnswerer(private val context: Context) : Closeable {

    private val loadLock = Mutex()
    private var engine: LlmInference? = null
    private var unavailable = false

    /** True once a model has been loaded successfully. */
    val isReady: Boolean get() = engine != null

    suspend fun answer(question: String, excerpts: List<String>): String? =
        withContext(Dispatchers.Default) {
            val llm = load() ?: return@withContext null
            runCatching { generate(llm, ReplyText.buildPrompt(question, excerpts)) }
                .onFailure { Log.w(TAG, "generation failed", it) }
                .getOrNull()
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?.let { ReplyText.stopAtTurnEnd(it) }
                ?.let { ReplyText.stopAtRepetition(it) }
                ?.takeIf { it.isNotEmpty() }
                ?.let { ReplyText.trimToWholeSentences(it) }
                ?.takeIf { it.isNotEmpty() }
        }

    /**
     * One turn, in its own session.
     *
     * The session is where the sampler lives. Left to itself the runtime decodes
     * greedily, and a model this small answering from a page of proper nouns
     * falls into a loop on one of them — a real answer here degenerated into the
     * word "LinkedIn" forty times over. A little sampling breaks the loop; the
     * seed is fixed so the same question still gives the same answer twice.
     *
     * A session per call also means no turn can see the last one's tokens.
     */
    private fun generate(llm: LlmInference, prompt: String): String =
        LlmInferenceSession.createFromOptions(
            llm,
            LlmInferenceSession.LlmInferenceSessionOptions.builder()
                .setTopK(TOP_K)
                .setTopP(TOP_P)
                .setTemperature(TEMPERATURE)
                .setRandomSeed(RANDOM_SEED)
                .build(),
        ).use { session ->
            session.addQueryChunk(prompt)
            session.generateResponse()
        }

    private suspend fun load(): LlmInference? = loadLock.withLock {
        engine?.let { return it }
        if (unavailable) return null

        val modelFile = locateModel()
        if (modelFile == null) {
            Log.w(TAG, "no model file present")
            unavailable = true
            return null
        }

        val loaded = runCatching {
            Log.i(TAG, "loading " + modelFile.name + ", " + modelFile.length() + " bytes")
            val options = LlmInference.LlmInferenceOptions.builder()
                .setModelPath(modelFile.absolutePath)
                .setMaxTokens(MAX_TOKENS)
                // The ceiling the session's own topK is allowed to ask for.
                .setMaxTopK(TOP_K)
                .build()
            LlmInference.createFromOptions(context, options).also { Log.i(TAG, "model ready") }
        }.onFailure { Log.w(TAG, "model load failed", it) }.getOrNull()

        if (loaded == null) unavailable = true
        engine = loaded
        loaded
    }

    /**
     * Where the weights are, in order of precedence.
     *
     * A file pushed to the app's external files directory wins, so a different
     * model can be tried with one `adb push` and no rebuild. Otherwise the copy
     * bundled in the APK is used, unpacked once on first use.
     */
    private fun locateModel(): File? {
        val external = context.getExternalFilesDir(null)?.let { File(it, MODEL_FILE) }
        if (external != null && external.exists() && external.length() > 0) return external

        val internal = File(context.filesDir, MODEL_FILE)
        if (internal.exists() && internal.length() > 0) return internal

        return unpackBundledModel(internal)
    }

    /**
     * Copies the bundled weights out of the APK the first time they are needed.
     *
     * The runtime opens the model by path and an asset inside an APK is not a
     * path, so there is no way around writing it out once. It costs the user the
     * model's size in storage on top of the install, and about half a minute the
     * first time they ask something — after that the file is simply there.
     *
     * Written to a partial name and renamed, so an install interrupted halfway
     * cannot leave behind a truncated file that later loads as a corrupt model.
     */
    private fun unpackBundledModel(target: File): File? {
        val partial = File(target.parentFile, target.name + ".part")
        return runCatching {
            partial.delete()
            Log.i(TAG, "unpacking bundled model")
            val started = System.currentTimeMillis()
            context.assets.open(MODEL_FILE).use { input ->
                partial.outputStream().use { output -> input.copyTo(output) }
            }
            check(partial.renameTo(target)) { "could not rename unpacked model into place" }
            Log.i(TAG, "unpacked in " + (System.currentTimeMillis() - started) + " ms")
            target
        }.onFailure {
            // Out of space is the likely one. The panel keeps its exact answers.
            Log.w(TAG, "no bundled model available", it)
            partial.delete()
        }.getOrNull()
    }

    override fun close() {
        runCatching { engine?.close() }
        engine = null
    }

    private companion object {
        const val TAG = "PdfMasterLlm"
        const val MODEL_FILE = "llm-model.task"
        const val MAX_TOKENS = 512

        // Enough sampling to break a loop, not so much that the answer wanders.
        const val TOP_K = 40
        const val TOP_P = 0.95f
        const val TEMPERATURE = 0.8f

        /** Fixed, so asking the same thing twice gives the same answer twice. */
        const val RANDOM_SEED = 1
    }

}
