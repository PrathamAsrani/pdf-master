package app.pdfmaster.core.ai

import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import com.google.mediapipe.tasks.genai.llminference.LlmInference
import org.junit.Test
import java.io.File

/**
 * A bench, not an assertion. Runs one fixed question set through whichever model
 * file has been pushed to this test app's files directory and prints both the
 * raw generation and what [LlmAnswerer]'s post-processing makes of it, so two
 * candidate models can be held against the same prompts.
 *
 * Deliberately outside `./gradlew test`: it needs a device and a set of weights
 * that are not in the repository.
 *
 *   adb push <model> /sdcard/Android/data/app.pdfmaster.core.ai.test/files/llm-model.litertlm
 *   ./gradlew :core:ai:connectedDebugAndroidTest
 */
class LlmBenchTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun bench() {
        val model = locateModel() ?: error("no llm-model.* in ${context.getExternalFilesDir(null)}")
        say("MODEL ${model.name} ${model.length()} bytes")

        val loadStart = System.currentTimeMillis()
        val llm = LlmInference.createFromOptions(
            context,
            LlmInference.LlmInferenceOptions.builder()
                .setModelPath(model.absolutePath)
                .setMaxTokens(MAX_TOKENS)
                .build(),
        )
        say("LOAD ${System.currentTimeMillis() - loadStart} ms")

        llm.use { engine ->
            BenchRun.run(context, ::say) { prompt ->
                runCatching { engine.generateResponse(prompt) }
                    .onFailure { say("generation failed: $it") }
                    .getOrNull()
            }
        }
    }

    private fun locateModel(): File? =
        context.getExternalFilesDir(null)
            ?.listFiles()
            ?.firstOrNull { it.name.startsWith("llm-model.") && it.length() > 0 }

    /** logcat truncates a long line, so long output goes out in pieces. */
    private fun say(line: String) = line.chunked(CHUNK).forEach { Log.i(TAG, it) }

    private companion object {
        const val TAG = "LlmBench"
        const val CHUNK = 900
        const val MAX_TOKENS = 512
    }
}
