package app.pdfmaster.core.ai

import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.InputData
import com.google.ai.edge.litertlm.SessionConfig
import org.junit.Test
import java.io.File

/**
 * The same bench as [LlmBenchTest], run on LiteRT-LM instead of MediaPipe.
 *
 * It exists because MediaPipe's `LlmInference` refuses Qwen3's weights outright
 * — "SentencePiece tokenizer is not found in the model" — so the only way to
 * hold Qwen3 against the shipping model is to run it on the newer runtime and
 * feed it the identical prompt.
 *
 *   adb push <model> /sdcard/Android/data/app.pdfmaster.core.ai.test/files/llm-model.litertlm
 *   ./gradlew :core:ai:connectedDebugAndroidTest
 */
class LiteRtLmBenchTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun bench() {
        val model = locateModel() ?: error("no llm-model.litertlm in ${context.getExternalFilesDir(null)}")
        say("MODEL ${model.name} ${model.length()} bytes")

        val loadStart = System.currentTimeMillis()
        val engine = Engine(
            EngineConfig(
                modelPath = model.absolutePath,
                backend = Backend.CPU,
                maxNumTokens = MAX_TOKENS,
                cacheDir = context.cacheDir.absolutePath,
            ),
        )
        engine.initialize()
        say("LOAD ${System.currentTimeMillis() - loadStart} ms")

        engine.use { live ->
            BenchRun.run(context, ::say) { prompt ->
                // A session per question: a carried-over KV cache would let one
                // question see the last one's answer.
                live.createSession(SessionConfig()).use { session ->
                    runCatching { session.generateContent(listOf(InputData.Text(prompt))) }
                        .onFailure { say("generation failed: $it") }
                        .getOrNull()
                }
            }
        }
    }

    private fun locateModel(): File? =
        context.getExternalFilesDir(null)
            ?.listFiles()
            ?.firstOrNull { it.name.endsWith(".litertlm") && it.length() > 0 }

    /** logcat truncates a long line, so long output goes out in pieces. */
    private fun say(line: String) = line.chunked(CHUNK).forEach { Log.i(TAG, it) }

    private companion object {
        const val TAG = "LlmBench"
        const val CHUNK = 900
        const val MAX_TOKENS = 512
    }
}
