package app.pdfmaster.feature.ask

import android.media.MediaPlayer
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.pdfmaster.core.data.AppContainer
import app.pdfmaster.core.model.RichDocument
import app.pdfmaster.core.pdf.PdfTextExtractor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

internal enum class AskPhase { LOADING, IDLE, LISTENING, THINKING, SPEAKING }

internal enum class AskProblem { NO_KEY, NO_TEXT, UNREADABLE, OFFLINE, KEY_REJECTED, BUSY, NOT_HEARD, MIC_DENIED, FAILED }

internal data class Turn(val question: String, val answer: String? = null, val spoken: Boolean = false)

internal data class AskUiState(
    val documentName: String = "",
    val phase: AskPhase = AskPhase.LOADING,
    val turns: List<Turn> = emptyList(),
    val draft: String = "",
    val problem: AskProblem? = null,
    /** Server wording for [AskProblem.FAILED], shown as-is. */
    val detail: String? = null,
) {
    val ready: Boolean get() = phase == AskPhase.IDLE && problem.let { it == null || it.recoverable }
    val canAsk: Boolean get() = ready && draft.isNotBlank()
}

/** A problem that is about one question, not about the document or the setup. */
internal val AskProblem.recoverable: Boolean
    get() = this != AskProblem.NO_KEY && this != AskProblem.NO_TEXT && this != AskProblem.UNREADABLE

/**
 * Ask the open document, by voice or by typing. Spoken questions are answered
 * aloud in the language they were asked in; typed ones on screen only.
 */
internal class AskViewModel(
    container: AppContainer,
    documentId: String,
    private val audioDir: File,
    apiKey: String = BuildConfig.SARVAM_API_KEY,
) : ViewModel() {

    private val _uiState = MutableStateFlow(AskUiState())
    val uiState: StateFlow<AskUiState> = _uiState.asStateFlow()

    private val sarvam = SarvamClient(apiKey)
    private val recorder = VoiceRecorder()
    private var pages: List<String> = emptyList()
    private var player: MediaPlayer? = null
    private var listening: Job? = null

    init {
        val document = container.documents.byId(documentId)
        _uiState.update { it.copy(documentName = document?.name.orEmpty().removeSuffix(".pdf")) }
        viewModelScope.launch {
            val text = document?.let {
                withContext(Dispatchers.IO) {
                    runCatching {
                        val bytes = container.documents.openInputStream(it)?.use { s -> s.readBytes() } ?: return@runCatching null
                        PdfTextExtractor().extract(bytes).pages.map { page -> RichDocument(page.blocks).plainText }
                    }.getOrNull()
                }
            }
            pages = text.orEmpty()
            val problem = when {
                apiKey.isBlank() -> AskProblem.NO_KEY
                text == null -> AskProblem.UNREADABLE
                pages.all { it.isBlank() } -> AskProblem.NO_TEXT
                else -> null
            }
            _uiState.update { it.copy(phase = AskPhase.IDLE, problem = problem) }
        }
    }

    fun onDraft(text: String) = _uiState.update { it.copy(draft = text) }

    fun onMicDenied() = _uiState.update { it.copy(problem = AskProblem.MIC_DENIED, detail = null) }

    /** A suggested question, asked as if typed. */
    fun ask(question: String) {
        onDraft(question)
        askTyped()
    }

    fun askTyped() {
        val question = _uiState.value.draft.trim()
        if (question.isEmpty() || !_uiState.value.ready) return
        _uiState.update { it.copy(draft = "") }
        viewModelScope.launch { answer(question, languageOf(question), speak = false) }
    }

    /** First tap starts listening; the second stops and asks. */
    fun toggleListening() {
        when (_uiState.value.phase) {
            AskPhase.LISTENING -> recorder.stop()
            AskPhase.SPEAKING -> stopSpeaking()
            AskPhase.IDLE -> if (_uiState.value.ready) listen()
            else -> Unit
        }
    }

    fun stopSpeaking() {
        player?.runCatching { stop(); release() }
        player = null
        if (_uiState.value.phase == AskPhase.SPEAKING) _uiState.update { it.copy(phase = AskPhase.IDLE) }
    }

    private fun listen() {
        stopSpeaking()
        _uiState.update { it.copy(phase = AskPhase.LISTENING, problem = null, detail = null) }
        listening = viewModelScope.launch {
            val wav = runCatching { recorder.record() }.getOrNull()
            if (wav == null || wav.size < VoiceRecorder.MIN_BYTES) {
                _uiState.update { it.copy(phase = AskPhase.IDLE, problem = AskProblem.NOT_HEARD) }
                return@launch
            }
            _uiState.update { it.copy(phase = AskPhase.THINKING) }
            val heard = try {
                sarvam.transcribe(wav)
            } catch (e: SarvamException) {
                fail(e); return@launch
            }
            if (heard.transcript.isBlank()) {
                _uiState.update { it.copy(phase = AskPhase.IDLE, problem = AskProblem.NOT_HEARD) }
                return@launch
            }
            answer(heard.transcript, heard.languageCode, speak = true)
        }
    }

    private suspend fun answer(question: String, languageCode: String, speak: Boolean) {
        val history = _uiState.value.turns.mapNotNull { t -> t.answer?.let { Exchange(t.question, it) } }
        _uiState.update { it.copy(phase = AskPhase.THINKING, problem = null, detail = null, turns = it.turns + Turn(question)) }
        val reply = try {
            sarvam.answer(DocumentContext.build(pages, question), question, languageCode, history)
        } catch (e: SarvamException) {
            _uiState.update { it.copy(turns = it.turns.dropLast(1)) }
            fail(e); return
        }
        _uiState.update { s -> s.copy(turns = s.turns.dropLast(1) + Turn(question, reply, spoken = speak)) }
        if (!speak || reply.isBlank()) {
            _uiState.update { it.copy(phase = AskPhase.IDLE) }
            return
        }
        val audio = runCatching { sarvam.speak(reply, languageCode) }.getOrNull()
        if (audio == null) {
            _uiState.update { it.copy(phase = AskPhase.IDLE) }
            return
        }
        play(audio)
    }

    private suspend fun play(wav: ByteArray) {
        val file = withContext(Dispatchers.IO) { File(audioDir, "answer.wav").apply { writeBytes(wav) } }
        _uiState.update { it.copy(phase = AskPhase.SPEAKING) }
        player = runCatching {
            MediaPlayer().apply {
                setDataSource(file.path)
                setOnCompletionListener { stopSpeaking() }
                prepare()
                start()
            }
        }.getOrElse {
            _uiState.update { s -> s.copy(phase = AskPhase.IDLE) }
            null
        }
    }

    private fun fail(e: SarvamException) {
        val problem = when (e.status) {
            0 -> AskProblem.OFFLINE
            401, 403 -> AskProblem.KEY_REJECTED
            429 -> AskProblem.BUSY
            else -> AskProblem.FAILED
        }
        _uiState.update { it.copy(phase = AskPhase.IDLE, problem = problem, detail = e.message) }
    }

    override fun onCleared() {
        recorder.stop()
        listening?.cancel()
        stopSpeaking()
        runCatching { File(audioDir, "answer.wav").delete() }
    }

    /** A typed question has no detected language; guess it from its script. */
    private fun languageOf(text: String): String {
        val block = text.firstOrNull { it.isLetter() && it.code > 0x7F }?.let { Character.UnicodeBlock.of(it) }
        return when (block) {
            Character.UnicodeBlock.DEVANAGARI -> "hi-IN"
            Character.UnicodeBlock.BENGALI -> "bn-IN"
            Character.UnicodeBlock.GUJARATI -> "gu-IN"
            Character.UnicodeBlock.GURMUKHI -> "pa-IN"
            Character.UnicodeBlock.TAMIL -> "ta-IN"
            Character.UnicodeBlock.TELUGU -> "te-IN"
            Character.UnicodeBlock.KANNADA -> "kn-IN"
            Character.UnicodeBlock.MALAYALAM -> "ml-IN"
            Character.UnicodeBlock.ORIYA -> "od-IN"
            else -> "en-IN"
        }
    }
}
