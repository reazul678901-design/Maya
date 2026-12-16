package com.example.voice

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.PlaybackParams
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.util.Log
import com.example.ai.ArfinAiEngine
import com.example.data.local.ArfinSettings
import com.example.data.local.ClonedVoiceEntity
import com.example.data.local.VoiceProfileEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import java.util.UUID
import kotlin.math.abs

private const val TAG = "ArfinVoiceManager"

enum class VoiceState {
    IDLE,
    LISTENING,
    PROCESSING,
    SPEAKING,
    SLEEPING
}

data class VoiceOption(
    val id: String,
    val label: String,
    val localeTag: String,
    val pitchBias: Float = 1.0f,
    val rateBias: Float = 1.0f
)

class ArfinVoiceManager(
    private val context: Context,
    private val aiEngine: ArfinAiEngine? = null,
    private val voiceCloneEngine: VoiceCloneEngine? = null
) : TextToSpeech.OnInitListener {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var speechJob: Job? = null
    private var mediaPlayer: MediaPlayer? = null

    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var speechRecognizer: SpeechRecognizer? = null

    private val _voiceState = MutableStateFlow(VoiceState.IDLE)
    val voiceState: StateFlow<VoiceState> = _voiceState.asStateFlow()

    private val _rmsLevel = MutableStateFlow(0f)
    val rmsLevel: StateFlow<Float> = _rmsLevel.asStateFlow()

    private val _partialTranscript = MutableStateFlow("")
    val partialTranscript: StateFlow<String> = _partialTranscript.asStateFlow()

    private val _availableSystemVoices = MutableStateFlow<List<Voice>>(emptyList())
    val availableSystemVoices: StateFlow<List<Voice>> = _availableSystemVoices.asStateFlow()

    private val _activeEngineUsed = MutableStateFlow("Gemini Neural Voice")
    val activeEngineUsed: StateFlow<String> = _activeEngineUsed.asStateFlow()

    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    private var currentSettings = ArfinSettings()
    private var currentClonedVoice: ClonedVoiceEntity? = null
    private var rmsSamples = mutableListOf<Float>()

    val presetVoices: List<VoiceOption> = listOf(
        VoiceOption("arfin_core", "ARFIN Core (Balanced)", "en-US", 1.0f, 1.0f),
        VoiceOption("arfin_nova", "ARFIN Nova (Warm & Clear)", "en-US", 1.08f, 1.02f),
        VoiceOption("arfin_atlas", "ARFIN Atlas (Deep & Calm)", "en-US", 0.86f, 0.96f),
        VoiceOption("arfin_bn", "ARFIN Bangla (বাংলা)", "bn-BD", 1.0f, 0.98f),
        VoiceOption("arfin_hi", "ARFIN Hindi (हिन्दी)", "hi-IN", 1.0f, 0.98f)
    )

    val geminiNeuralVoices: List<String> = listOf(
        "Aoede",
        "Kore",
        "Puck",
        "Zephyr",
        "Charon",
        "Fenrir"
    )

    init {
        tts = TextToSpeech(context.applicationContext, this)
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            ttsReady = true
            tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {
                    _voiceState.value = VoiceState.SPEAKING
                }

                override fun onDone(utteranceId: String?) {
                    if (_voiceState.value == VoiceState.SPEAKING) {
                        _voiceState.value = VoiceState.IDLE
                        onSpeechFinishedCallback?.invoke()
                    }
                }

                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    _voiceState.value = VoiceState.IDLE
                }
            })
            runCatching {
                _availableSystemVoices.value = tts?.voices?.toList().orEmpty()
            }
            applyVoiceSettings(currentSettings, currentClonedVoice)
        } else {
            _lastError.value = "Text-to-Speech engine unavailable on this device."
        }
    }

    private var onSpeechFinishedCallback: (() -> Unit)? = null

    fun applyVoiceSettings(
        settings: ArfinSettings,
        clonedVoice: ClonedVoiceEntity? = currentClonedVoice
    ) {
        currentSettings = settings
        currentClonedVoice = clonedVoice
        if (!ttsReady) return
        val preset = presetVoices.find { it.label == settings.selectedVoiceName }
        val langTag = preset?.localeTag ?: settings.voiceLanguage
        val locale = Locale.forLanguageTag(langTag)
        val res = tts?.setLanguage(locale)
        if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
            tts?.setLanguage(Locale.US)
        }
        val clonePitchMult = if (settings.clonedVoiceEnabled && clonedVoice != null) clonedVoice.pitchMultiplier else 1.0f
        val cloneRateMult = if (settings.clonedVoiceEnabled && clonedVoice != null) clonedVoice.rateMultiplier else 1.0f
        tts?.setPitch((settings.voicePitch * (preset?.pitchBias ?: 1.0f) * clonePitchMult).coerceIn(0.5f, 2.0f))
        tts?.setSpeechRate((settings.voiceSpeed * (preset?.rateBias ?: 1.0f) * cloneRateMult).coerceIn(0.5f, 2.0f))
    }

    fun speak(
        text: String,
        settings: ArfinSettings,
        activeClonedVoice: ClonedVoiceEntity? = null,
        elevenLabsApiKey: String = "",
        onDone: (() -> Unit)? = null
    ) {
        currentSettings = settings
        currentClonedVoice = activeClonedVoice
        onSpeechFinishedCallback = onDone

        val cleanText = text
            .replace(Regex("[*`#>]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (cleanText.isBlank()) {
            onDone?.invoke()
            return
        }

        stopSpeaking()
        onSpeechFinishedCallback = onDone

        val useCloned = (settings.clonedVoiceEnabled || settings.voiceEngine == "Cloned Voice") && activeClonedVoice != null
        val useGeminiNeural = settings.voiceEngine == "Gemini Neural Voice" ||
            (useCloned && activeClonedVoice?.remoteVoiceId.isNullOrBlank())

        if (useCloned && !activeClonedVoice?.remoteVoiceId.isNullOrBlank() &&
            elevenLabsApiKey.isNotBlank() && voiceCloneEngine != null
        ) {
            speechJob = scope.launch {
                try {
                    _voiceState.value = VoiceState.PROCESSING
                    _activeEngineUsed.value = "Cloned Voice (${activeClonedVoice!!.name} • ElevenLabs)"
                    val outFile = File(context.cacheDir, "el_tts_${System.currentTimeMillis()}.mp3")
                    voiceCloneEngine.synthesizeWithElevenLabs(
                        apiKey = elevenLabsApiKey,
                        voiceId = activeClonedVoice.remoteVoiceId,
                        text = cleanText,
                        outFile = outFile
                    )
                    playAudioFile(outFile, settings, deleteAfterPlay = true, onDone = onDone)
                    return@launch
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "ElevenLabs TTS failed, falling back: ${e.message}")
                    _lastError.value = "Cloned Voice cloud TTS fallback: ${e.message}"
                }
                speakViaGeminiOrSystemTts(cleanText, settings, activeClonedVoice, useGeminiNeural = true, onDone = onDone)
            }
            return
        }

        if (useGeminiNeural && aiEngine != null) {
            speechJob = scope.launch {
                speakViaGeminiOrSystemTts(cleanText, settings, activeClonedVoice, useGeminiNeural = true, onDone = onDone)
            }
            return
        }

        speakSystemTts(cleanText, settings, activeClonedVoice, onDone)
    }

    private suspend fun speakViaGeminiOrSystemTts(
        cleanText: String,
        settings: ArfinSettings,
        activeClonedVoice: ClonedVoiceEntity?,
        useGeminiNeural: Boolean,
        onDone: (() -> Unit)?
    ) {
        if (useGeminiNeural && aiEngine != null) {
            try {
                _voiceState.value = VoiceState.PROCESSING
                val useCloneProfile = (settings.clonedVoiceEnabled || settings.voiceEngine == "Cloned Voice") && activeClonedVoice != null
                val chosenVoice = if (useCloneProfile && activeClonedVoice != null) {
                    activeClonedVoice.recommendedGeminiVoice.ifBlank { settings.geminiVoiceName }
                } else {
                    settings.geminiVoiceName.ifBlank { "Aoede" }
                }
                _activeEngineUsed.value = if (useCloneProfile && activeClonedVoice != null) {
                    "Cloned Acoustic Profile (${activeClonedVoice.name} -> $chosenVoice)"
                } else {
                    "Gemini Neural Voice ($chosenVoice)"
                }
                val chunkedText = cleanText.take(1200)
                val (audioBytes, mimeType) = aiEngine.synthesizeNeuralSpeech(
                    text = chunkedText,
                    voiceName = chosenVoice,
                    languageCode = settings.voiceLanguage
                )
                if (audioBytes.isNotEmpty()) {
                    val tempFile = withContext(Dispatchers.IO) {
                        val isRawPcm = mimeType.contains("pcm", ignoreCase = true) ||
                            mimeType.contains("L16", ignoreCase = true)
                        val ext = when {
                            isRawPcm -> "wav"
                            mimeType.contains("mp3", ignoreCase = true) ||
                                mimeType.contains("mpeg", ignoreCase = true) -> "mp3"
                            mimeType.contains("ogg", ignoreCase = true) -> "ogg"
                            else -> "wav"
                        }
                        val payload = if (isRawPcm) {
                            val rate = parsePcmRateFromMime(mimeType, 24000)
                            createWavBytesFromPcm(audioBytes, sampleRate = rate)
                        } else {
                            audioBytes
                        }
                        val outFile = File(context.cacheDir, "gemini_tts_${System.currentTimeMillis()}.$ext")
                        FileOutputStream(outFile).use { it.write(payload) }
                        outFile
                    }
                    playAudioFile(tempFile, settings, deleteAfterPlay = true, onDone = onDone)
                    return
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Gemini Neural Voice failed, falling back to local TTS: ${e.message}")
            }
        }
        speakSystemTts(cleanText, settings, activeClonedVoice, onDone)
    }

    private fun speakSystemTts(
        cleanText: String,
        settings: ArfinSettings,
        activeClonedVoice: ClonedVoiceEntity?,
        onDone: (() -> Unit)?
    ) {
        if (!ttsReady) {
            _voiceState.value = VoiceState.IDLE
            onDone?.invoke()
            return
        }
        val usingCloneBias = (settings.clonedVoiceEnabled || settings.voiceEngine == "Cloned Voice") && activeClonedVoice != null
        _activeEngineUsed.value = if (usingCloneBias) {
            "Local Cloned Acoustic TTS (${activeClonedVoice!!.name})"
        } else {
            "System Neural TTS"
        }
        applyVoiceSettings(settings, activeClonedVoice)
        val params = Bundle().apply {
            putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, settings.voiceVolume.coerceIn(0.0f, 1.0f))
        }
        _voiceState.value = VoiceState.SPEAKING
        tts?.speak(cleanText.take(3500), TextToSpeech.QUEUE_FLUSH, params, UUID.randomUUID().toString())
    }

    fun playSampleFile(file: File, onDone: (() -> Unit)? = null) {
        if (!file.exists() || file.length() == 0L) {
            _lastError.value = "Audio sample file not found."
            onDone?.invoke()
            return
        }
        stopSpeaking()
        scope.launch {
            playAudioFile(file, currentSettings, deleteAfterPlay = false, onDone = onDone)
        }
    }

    private fun playAudioFile(
        file: File,
        settings: ArfinSettings,
        deleteAfterPlay: Boolean,
        onDone: (() -> Unit)?
    ) {
        releaseMediaPlayer()
        try {
            val player = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANT)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                setDataSource(file.absolutePath)
                prepare()
                val vol = settings.voiceVolume.coerceIn(0.1f, 1.0f)
                setVolume(vol, vol)
                runCatching {
                    playbackParams = PlaybackParams().apply {
                        speed = settings.voiceSpeed.coerceIn(0.6f, 1.8f)
                    }
                }
                setOnCompletionListener {
                    releaseMediaPlayer()
                    if (deleteAfterPlay) runCatching { file.delete() }
                    _voiceState.value = VoiceState.IDLE
                    onDone?.invoke()
                }
                setOnErrorListener { _, _, _ ->
                    releaseMediaPlayer()
                    if (deleteAfterPlay) runCatching { file.delete() }
                    _voiceState.value = VoiceState.IDLE
                    onDone?.invoke()
                    true
                }
                start()
            }
            mediaPlayer = player
            _voiceState.value = VoiceState.SPEAKING
        } catch (e: Exception) {
            Log.e(TAG, "MediaPlayer playback failed", e)
            releaseMediaPlayer()
            if (deleteAfterPlay) runCatching { file.delete() }
            _voiceState.value = VoiceState.IDLE
            _lastError.value = "Audio playback failed: ${e.message}"
            onDone?.invoke()
        }
    }

    private fun releaseMediaPlayer() {
        runCatching {
            mediaPlayer?.let {
                if (it.isPlaying) it.stop()
                it.release()
            }
        }
        mediaPlayer = null
    }

    fun stopSpeaking() {
        speechJob?.cancel()
        speechJob = null
        releaseMediaPlayer()
        tts?.stop()
        if (_voiceState.value == VoiceState.SPEAKING || _voiceState.value == VoiceState.PROCESSING) {
            _voiceState.value = VoiceState.IDLE
        }
    }

    fun startListening(
        settings: ArfinSettings,
        onResult: (transcript: String, avgRmsDb: Float) -> Unit,
        onError: (String) -> Unit
    ) {
        currentSettings = settings
        if (settings.interruptibleSpeech && _voiceState.value == VoiceState.SPEAKING) {
            stopSpeaking()
        }
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            val msg = "On-device Speech Recognition service is not available on this device."
            _lastError.value = msg
            onError(msg)
            return
        }

        rmsSamples.clear()
        _partialTranscript.value = ""
        _lastError.value = null

        speechRecognizer?.destroy()
        speechRecognizer = SpeechRecognizer.createSpeechRecognizer(context).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    _voiceState.value = VoiceState.LISTENING
                }

                override fun onBeginningOfSpeech() {
                    _voiceState.value = VoiceState.LISTENING
                }

                override fun onRmsChanged(rmsdB: Float) {
                    val normalized = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
                    _rmsLevel.value = normalized
                    rmsSamples.add(rmsdB)
                }

                override fun onBufferReceived(buffer: ByteArray?) {}

                override fun onEndOfSpeech() {
                    _rmsLevel.value = 0f
                    _voiceState.value = VoiceState.PROCESSING
                }

                override fun onError(error: Int) {
                    _rmsLevel.value = 0f
                    _voiceState.value = VoiceState.IDLE
                    val msg = when (error) {
                        SpeechRecognizer.ERROR_AUDIO -> "Audio recording error"
                        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission required"
                        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Network speech error"
                        SpeechRecognizer.ERROR_NO_MATCH -> "Didn't catch speech — tap mic to retry"
                        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Speech timeout"
                        else -> "Speech recognition error ($error)"
                    }
                    _lastError.value = msg
                    onError(msg)
                }

                override fun onResults(results: Bundle?) {
                    _rmsLevel.value = 0f
                    val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    val best = matches?.firstOrNull().orEmpty()
                    val avgRms = if (rmsSamples.isNotEmpty()) rmsSamples.average().toFloat() else 0f
                    _voiceState.value = VoiceState.IDLE
                    if (best.isNotBlank()) {
                        onResult(best, avgRms)
                    } else {
                        onError("No speech detected.")
                    }
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    val partial = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull().orEmpty()
                    if (partial.isNotBlank()) {
                        _partialTranscript.value = partial
                    }
                }

                override fun onEvent(eventType: Int, params: Bundle?) {}
            })
        }

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, settings.voiceLanguage)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        }
        try {
            speechRecognizer?.startListening(intent)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start listening", e)
            _voiceState.value = VoiceState.IDLE
            onError(e.localizedMessage ?: "Failed to start microphone")
        }
    }

    fun stopListening() {
        speechRecognizer?.stopListening()
        _rmsLevel.value = 0f
        _voiceState.value = VoiceState.IDLE
    }

    fun setSleeping() {
        stopListening()
        stopSpeaking()
        _voiceState.value = VoiceState.SLEEPING
    }

    fun wakeUp() {
        if (_voiceState.value == VoiceState.SLEEPING) {
            _voiceState.value = VoiceState.IDLE
        }
    }

    fun matchesWakeWord(transcript: String, wakeWord: String): Boolean {
        val norm = transcript.lowercase().trim()
        val target = wakeWord.lowercase().trim()
        return target.isNotBlank() && (norm.contains(target) || norm.contains("hey arfin") || norm.contains("arfin"))
    }

    fun matchesSleepCommand(transcript: String, sleepCmd: String): Boolean {
        val norm = transcript.lowercase().trim()
        val target = sleepCmd.lowercase().trim()
        return target.isNotBlank() && (norm.contains(target) || norm.contains("goodnight arfin") || norm.contains("go to sleep arfin"))
    }

    fun verifyVoiceProfile(avgRmsDb: Float, profiles: List<VoiceProfileEntity>): Boolean {
        if (profiles.isEmpty()) return false
        return profiles.any { abs(it.energyDb - avgRmsDb) <= 8.5f }
    }

    fun release() {
        speechJob?.cancel()
        releaseMediaPlayer()
        scope.cancel()
        speechRecognizer?.destroy()
        speechRecognizer = null
        tts?.stop()
        tts?.shutdown()
        tts = null
    }
}
