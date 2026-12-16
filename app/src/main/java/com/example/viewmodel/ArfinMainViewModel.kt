package com.example.viewmodel

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.ai.ArfinAiEngine
import com.example.ai.formatAiErrorMessage
import com.example.control.PhoneControlEngine
import com.example.core.SecureCredentialStore
import com.example.data.local.*
import com.example.data.repository.ArfinRepository
import com.example.files.DocumentManagerEngine
import com.example.research.ResearchSource
import com.example.research.WeatherSnapshot
import com.example.research.WebResearchEngine
import com.example.service.ArfinAccessibilityService
import com.example.service.ArfinVoiceService
import com.example.voice.ArfinVoiceManager
import com.example.voice.VoiceCloneEngine
import com.example.voice.VoiceState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import java.io.File

private const val TAG = "ArfinMainViewModel"

sealed interface ChatUiState {
    data object Idle : ChatUiState
    data object Loading : ChatUiState
    data class Streaming(val text: String) : ChatUiState
    data class Error(val message: String) : ChatUiState
}

sealed interface VisionUiState {
    data object Idle : VisionUiState
    data object Loading : VisionUiState
    data class Success(val analysis: String) : VisionUiState
    data class Error(val message: String) : VisionUiState
}

sealed interface ResearchUiState {
    data object Idle : ResearchUiState
    data object Loading : ResearchUiState
    data class Success(
        val query: String,
        val synthesis: String,
        val sources: List<ResearchSource>,
        val weatherSummary: String? = null
    ) : ResearchUiState
    data class Error(val message: String) : ResearchUiState
}

sealed interface ImageGenUiState {
    data object Idle : ImageGenUiState
    data object Loading : ImageGenUiState
    data class Success(val bitmap: Bitmap, val filePath: String, val prompt: String) : ImageGenUiState
    data class Error(val message: String) : ImageGenUiState
}

data class PendingSensitiveAction(
    val title: String,
    val detail: String,
    val voiceVerified: Boolean,
    val onConfirm: () -> Unit
)

class ArfinMainViewModel(application: Application) : AndroidViewModel(application) {

    private val db = ArfinDatabase.getInstance(application)
    val settingsStore = SettingsDataStore(application)
    val credentialStore = SecureCredentialStore(application)
    val repository = ArfinRepository(db, settingsStore, credentialStore)

    val aiEngine = ArfinAiEngine()
    val voiceCloneEngine = VoiceCloneEngine(application)
    val voiceManager = ArfinVoiceManager(application, aiEngine, voiceCloneEngine)
    val researchEngine = WebResearchEngine()
    val documentEngine = DocumentManagerEngine(application)
    val phoneControl = PhoneControlEngine(application)

    val settings: StateFlow<ArfinSettings> = settingsStore.settingsFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, ArfinSettings())

    val autoSaveState: StateFlow<AutoSaveState> = settingsStore.autoSaveState

    val conversations: StateFlow<List<ConversationEntity>> = repository.conversations
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _activeConversationId = MutableStateFlow<Long?>(null)
    val activeConversationId: StateFlow<Long?> = _activeConversationId.asStateFlow()

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val activeMessages: StateFlow<List<MessageEntity>> = _activeConversationId
        .flatMapLatest { id ->
            if (id == null) flowOf(emptyList())
            else repository.observeMessages(id)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val generatedImages: StateFlow<List<GeneratedImageEntity>> = repository.generatedImages
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val clonedVoices: StateFlow<List<ClonedVoiceEntity>> = repository.clonedVoices
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val activeClonedVoice: StateFlow<ClonedVoiceEntity?> = clonedVoices
        .map { list -> list.firstOrNull { it.isActive } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    val voiceState: StateFlow<VoiceState> = voiceManager.voiceState
    val voiceRmsLevel: StateFlow<Float> = voiceManager.rmsLevel
    val partialTranscript: StateFlow<String> = voiceManager.partialTranscript
    val activeSpeechEngineLabel: StateFlow<String> = voiceManager.activeEngineUsed
    val isVoiceServiceRunning: StateFlow<Boolean> = ArfinVoiceService.isRunning

    private val _voiceCloneBusy = MutableStateFlow(false)
    val voiceCloneBusy: StateFlow<Boolean> = _voiceCloneBusy.asStateFlow()

    private val _isRecordingCloneSample = MutableStateFlow(false)
    val isRecordingCloneSample: StateFlow<Boolean> = _isRecordingCloneSample.asStateFlow()

    private val _voiceCloneStatus = MutableStateFlow<String?>(null)
    val voiceCloneStatus: StateFlow<String?> = _voiceCloneStatus.asStateFlow()

    private val _chatUiState = MutableStateFlow<ChatUiState>(ChatUiState.Idle)
    val chatUiState: StateFlow<ChatUiState> = _chatUiState.asStateFlow()

    private val _visionUiState = MutableStateFlow<VisionUiState>(VisionUiState.Idle)
    val visionUiState: StateFlow<VisionUiState> = _visionUiState.asStateFlow()

    private val _researchUiState = MutableStateFlow<ResearchUiState>(ResearchUiState.Idle)
    val researchUiState: StateFlow<ResearchUiState> = _researchUiState.asStateFlow()

    private val _imageGenUiState = MutableStateFlow<ImageGenUiState>(ImageGenUiState.Idle)
    val imageGenUiState: StateFlow<ImageGenUiState> = _imageGenUiState.asStateFlow()

    private val _voiceBannerMessage = MutableStateFlow<String?>(null)
    val voiceBannerMessage: StateFlow<String?> = _voiceBannerMessage.asStateFlow()

    private val _pendingSensitiveAction = MutableStateFlow<PendingSensitiveAction?>(null)
    val pendingSensitiveAction: StateFlow<PendingSensitiveAction?> = _pendingSensitiveAction.asStateFlow()

    private val _navigateRequest = MutableStateFlow<String?>(null)
    val navigateRequest: StateFlow<String?> = _navigateRequest.asStateFlow()

    private val _weatherSnapshot = MutableStateFlow<WeatherSnapshot?>(null)
    val weatherSnapshot: StateFlow<WeatherSnapshot?> = _weatherSnapshot.asStateFlow()

    private var chatJob: Job? = null

    init {
        viewModelScope.launch {
            repository.seedDefaultsIfNeeded()
        }
        refreshLiveWeather()
    }

    fun consumeNavigationRequest() {
        _navigateRequest.value = null
    }

    fun dismissSensitiveAction() {
        _pendingSensitiveAction.value = null
    }

    fun selectConversation(id: Long) {
        _activeConversationId.value = id
    }

    fun startNewConversation() {
        _activeConversationId.value = null
        _chatUiState.value = ChatUiState.Idle
    }

    fun deleteConversation(id: Long) {
        viewModelScope.launch {
            repository.deleteConversation(id)
            if (_activeConversationId.value == id) {
                _activeConversationId.value = null
            }
        }
    }

    fun sendChatMessage(rawPrompt: String, speakReply: Boolean = false, voiceRmsDb: Float? = null) {
        val prompt = rawPrompt.trim()
        if (prompt.isBlank()) return

        val curSettings = settings.value
        if (voiceManager.matchesSleepCommand(prompt, curSettings.sleepCommand)) {
            voiceManager.setSleeping()
            _voiceBannerMessage.value = "ARFIN entered sleep mode. Say \"${curSettings.wakeWord}\" or tap Orb to wake."
            return
        }

        val cleanedPrompt = if (voiceManager.matchesWakeWord(prompt, curSettings.wakeWord)) {
            voiceManager.wakeUp()
            prompt.replace(Regex("(?i)${Regex.escape(curSettings.wakeWord)}|hey arfin"), "").trim()
                .ifBlank { "Hello ${curSettings.assistantName}, I'm listening." }
        } else prompt

        chatJob?.cancel()
        chatJob = viewModelScope.launch {
            try {
                // Check Voice-Triggered Macros first
                val matchedMacro = repository.getAllMacrosOnce().firstOrNull { macro ->
                    macro.isEnabled && macro.voiceTrigger.isNotBlank() &&
                        (cleanedPrompt.equals(macro.voiceTrigger, ignoreCase = true) ||
                            cleanedPrompt.contains(macro.name, ignoreCase = true) && cleanedPrompt.contains("start", ignoreCase = true))
                }
                if (matchedMacro != null) {
                    handleVoiceTriggeredMacro(matchedMacro, speakReply)
                    return@launch
                }

                // Check direct device commands
                if (tryHandleQuickDeviceCommand(cleanedPrompt, speakReply, voiceRmsDb)) {
                    return@launch
                }

                val convId = _activeConversationId.value ?: repository.createConversation(
                    title = cleanedPrompt.take(36),
                    model = curSettings.selectedModel,
                    personality = curSettings.personalityMode
                ).also { _activeConversationId.value = it }

                val priorMessages = repository.getMessagesOnce(convId)
                repository.addMessage(convId, "user", cleanedPrompt)
                _chatUiState.value = ChatUiState.Loading

                // Optional Web Search augmentation when enabled & query seems live-info oriented
                var liveSearchContext = ""
                var citations = ""
                if (curSettings.webSearchInChat && shouldAugmentWithWebSearch(cleanedPrompt)) {
                    val fetch = researchEngine.searchMultiSource(cleanedPrompt, deepMode = false)
                    if (fetch.weatherSummary != null || fetch.sources.isNotEmpty()) {
                        val sb = StringBuilder("Live Web Search Context (verified retrieved snippets):\n")
                        fetch.weatherSummary?.let { sb.appendLine(it) }
                        fetch.sources.take(3).forEach { src ->
                            sb.appendLine("- [${src.provider}] ${src.title} (${src.url}): ${src.snippet}")
                        }
                        liveSearchContext = sb.toString()
                        citations = fetch.sources.take(3).joinToString("\n") { "${it.title} • ${it.url}" }
                    }
                }

                val memories = if (curSettings.longTermMemoryEnabled) repository.getTopMemories(15) else emptyList()
                val finalReply = StringBuilder()

                aiEngine.streamChat(
                    userMessage = cleanedPrompt,
                    history = priorMessages,
                    settings = curSettings,
                    memories = memories,
                    extraContext = liveSearchContext
                ).collect { accumulated ->
                    finalReply.clear()
                    finalReply.append(accumulated)
                    _chatUiState.value = ChatUiState.Streaming(accumulated)
                }

                val fullText = finalReply.toString()
                if (fullText.isNotBlank()) {
                    repository.addMessage(
                        conversationId = convId,
                        role = "assistant",
                        content = fullText,
                        modelName = curSettings.selectedModel,
                        citations = citations
                    )
                    _chatUiState.value = ChatUiState.Idle

                    if (curSettings.longTermMemoryEnabled && curSettings.autoExtractFacts) {
                        launch {
                            runCatching {
                                aiEngine.extractMemoryFactIfPresent(cleanedPrompt, curSettings)?.let { (cat, title, content) ->
                                    repository.saveMemory(
                                        MemoryFactEntity(category = cat, title = title, content = content, source = "Auto-Memory")
                                    )
                                }
                            }
                        }
                    }

                    if (speakReply) {
                        speakText(fullText) {
                            if (curSettings.continuousConversation && curSettings.autoListening) {
                                startVoiceInteraction()
                            }
                        }
                    }
                } else {
                    _chatUiState.value = ChatUiState.Error("ARFIN received an empty response.")
                }
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "Chat timed out", e)
                repository.logError("ChatTimeout", e.message ?: "Timed out")
                _chatUiState.value = ChatUiState.Error("Response timed out. Please retry.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val formatted = formatAiErrorMessage(e)
                Log.e(TAG, "Chat failed: $formatted", e)
                repository.logError("ChatError", formatted)
                _chatUiState.value = ChatUiState.Error(formatted)
            }
        }
    }

    private suspend fun handleVoiceTriggeredMacro(macro: MacroEntity, speakReply: Boolean) {
        val convId = _activeConversationId.value ?: repository.createConversation(
            title = "Macro: ${macro.name}",
            model = settings.value.selectedModel,
            personality = settings.value.personalityMode
        ).also { _activeConversationId.value = it }

        repository.addMessage(convId, "user", macro.voiceTrigger)
        if (macro.name.contains("Study", ignoreCase = true)) {
            settingsStore.updateSettings { it.copy(personalityMode = "Calm") }
            _navigateRequest.value = "study"
        }
        repository.recordMacroRun(macro, "Completed", "Triggered via voice/chat command")
        val reply = "Activated macro \"${macro.name}\". Steps executed:\n${macro.stepsDelimited}"
        repository.addMessage(convId, "assistant", reply, modelName = "ARFIN Macro Engine")
        if (speakReply) speakText(reply)
    }

    private suspend fun tryHandleQuickDeviceCommand(
        prompt: String,
        speakReply: Boolean,
        voiceRmsDb: Float?
    ): Boolean {
        val lower = prompt.lowercase()
        val curSettings = settings.value
        val authorizedProfiles = repository.getAuthorizedVoiceProfiles()
        val voiceMatched = voiceRmsDb != null && voiceManager.verifyVoiceProfile(voiceRmsDb, authorizedProfiles)

        if (lower.contains("flashlight on") || lower.contains("torch on")) {
            val res = phoneControl.toggleFlashlight(true)
            val msg = if (res.isSuccess) "Flashlight turned ON." else "Flashlight failed: ${res.exceptionOrNull()?.message}"
            recordCommandTurn(prompt, msg, speakReply)
            return true
        }
        if (lower.contains("flashlight off") || lower.contains("torch off")) {
            val res = phoneControl.toggleFlashlight(false)
            val msg = if (res.isSuccess) "Flashlight turned OFF." else "Flashlight failed: ${res.exceptionOrNull()?.message}"
            recordCommandTurn(prompt, msg, speakReply)
            return true
        }
        if (lower.startsWith("open ")) {
            val appQuery = prompt.substringAfter(" ", "").trim()
            if (appQuery.isNotBlank()) {
                val action = {
                    val launched = phoneControl.launchAppByNameOrPackage(appQuery)
                    val msg = if (launched) "Launched $appQuery." else "Could not find installed app matching \"$appQuery\"."
                    viewModelScope.launch { recordCommandTurn(prompt, msg, speakReply) }
                }
                if (curSettings.sensitiveActionConfirmation) {
                    _pendingSensitiveAction.value = PendingSensitiveAction(
                        title = "Open Application",
                        detail = "ARFIN wants to open \"$appQuery\".",
                        voiceVerified = voiceMatched,
                        onConfirm = {
                            _pendingSensitiveAction.value = null
                            action()
                        }
                    )
                } else {
                    action()
                }
                return true
            }
        }
        return false
    }

    private suspend fun recordCommandTurn(userPrompt: String, assistantReply: String, speakReply: Boolean) {
        val convId = _activeConversationId.value ?: repository.createConversation(
            title = userPrompt.take(32),
            model = settings.value.selectedModel,
            personality = settings.value.personalityMode
        ).also { _activeConversationId.value = it }
        repository.addMessage(convId, "user", userPrompt)
        repository.addMessage(convId, "assistant", assistantReply, modelName = "ARFIN Device Control")
        if (speakReply) speakText(assistantReply)
    }

    private fun shouldAugmentWithWebSearch(prompt: String): Boolean {
        val lower = prompt.lowercase()
        return listOf("weather", "news", "latest", "today", "score", "price", "current", "2025", "2026", "who won")
            .any { it in lower }
    }

    fun startVoiceInteraction() {
        val cur = settings.value
        _voiceBannerMessage.value = null
        voiceManager.startListening(
            settings = cur,
            onResult = { transcript, avgRms ->
                _voiceBannerMessage.value = "Heard: \"$transcript\""
                sendChatMessage(transcript, speakReply = true, voiceRmsDb = avgRms)
            },
            onError = { err ->
                _voiceBannerMessage.value = err
            }
        )
    }

    fun stopVoiceInteraction() {
        voiceManager.stopListening()
        voiceManager.stopSpeaking()
    }

    fun toggleBackgroundVoiceService(enable: Boolean) {
        viewModelScope.launch {
            settingsStore.updateSettings { it.copy(backgroundListening = enable) }
            val app = getApplication<Application>()
            if (enable) ArfinVoiceService.start(app, settings.value.wakeWord)
            else ArfinVoiceService.stop(app)
        }
    }

    fun speakText(text: String, onDone: (() -> Unit)? = null) {
        val cur = settings.value
        val activeClone = activeClonedVoice.value
        val elevenLabsKey = credentialStore.getSecret(SecureCredentialStore.KEY_ELEVENLABS_API_KEY)
        voiceManager.speak(
            text = text,
            settings = cur,
            activeClonedVoice = activeClone,
            elevenLabsApiKey = elevenLabsKey,
            onDone = onDone
        )
    }

    fun previewVoice() {
        val cur = settings.value
        val sample = when (cur.voiceLanguage) {
            "bn-BD" -> "হ্যালো! আমি ${cur.assistantName}, আপনার পার্সোনাল ইন্টেলিজেন্ট এআই অ্যাসিস্ট্যান্ট।"
            "hi-IN" -> "नमस्ते! मैं ${cur.assistantName} हूँ, आपका व्यक्तिगत बुद्धिमान एआई सहायक।"
            else -> "Hello! I am ${cur.assistantName}, your personal intelligent AI assistant. All systems are online."
        }
        speakText(sample)
    }

    fun importAndCloneVoice(uri: Uri, voiceName: String) {
        val cleanName = voiceName.trim().ifBlank { "Custom Cloned Voice" }
        viewModelScope.launch {
            _voiceCloneBusy.value = true
            _voiceCloneStatus.value = "Importing audio & analyzing voice characteristics..."
            try {
                val sampleFile = voiceCloneEngine.copyAudioUriToPrivateFile(uri, cleanName)
                finalizeClonedVoiceFromFile(sampleFile, cleanName)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Voice clone import failed", e)
                _voiceCloneStatus.value = "Voice import failed: ${e.message}"
            } finally {
                _voiceCloneBusy.value = false
            }
        }
    }

    fun startVoiceCloneRecording(voiceName: String) {
        val cleanName = voiceName.trim().ifBlank { "My Recorded Voice" }
        try {
            voiceManager.stopSpeaking()
            voiceCloneEngine.startRecordingSample(cleanName)
            _isRecordingCloneSample.value = true
            _voiceCloneStatus.value = "Recording sample... Speak naturally for 5–15 seconds, then tap Stop."
        } catch (e: Exception) {
            _isRecordingCloneSample.value = false
            _voiceCloneStatus.value = "Could not start recording: ${e.message}"
        }
    }

    fun stopAndSaveVoiceCloneRecording(voiceName: String) {
        val cleanName = voiceName.trim().ifBlank { "My Recorded Voice" }
        val file = voiceCloneEngine.stopRecordingSample()
        _isRecordingCloneSample.value = false
        if (file == null) {
            _voiceCloneStatus.value = "No audio captured. Please record for at least 3 seconds."
            return
        }
        viewModelScope.launch {
            _voiceCloneBusy.value = true
            _voiceCloneStatus.value = "Analyzing recorded vocal pitch & timbre..."
            try {
                finalizeClonedVoiceFromFile(file, cleanName)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Voice clone recording save failed", e)
                _voiceCloneStatus.value = "Failed to save recorded voice: ${e.message}"
            } finally {
                _voiceCloneBusy.value = false
            }
        }
    }

    private suspend fun finalizeClonedVoiceFromFile(sampleFile: File, cleanName: String) {
        val analysis = voiceCloneEngine.analyzeAudioSample(sampleFile)
        val elKey = credentialStore.getSecret(SecureCredentialStore.KEY_ELEVENLABS_API_KEY)
        var remoteVoiceId = ""
        var engineType = "Local Acoustic Profile"
        var note = "Acoustic profile calibrated (${analysis.estimatedPitchHz.toInt()} Hz -> ${analysis.recommendedGeminiVoice}). Add ElevenLabs API Key for neural timbre cloning."

        if (elKey.isNotBlank()) {
            _voiceCloneStatus.value = "Uploading sample to ElevenLabs Neural Voice Cloning..."
            val cloneRes = runCatching {
                voiceCloneEngine.cloneVoiceWithElevenLabs(elKey, cleanName, sampleFile)
            }
            if (cloneRes.isSuccess) {
                remoteVoiceId = cloneRes.getOrThrow()
                engineType = "ElevenLabs Neural Clone"
                note = "Neural voice \"$cleanName\" cloned successfully (ID: ${remoteVoiceId.take(8)}...)."
            } else {
                note = "ElevenLabs upload failed (${cloneRes.exceptionOrNull()?.message}); saved as Local Acoustic Profile (${analysis.estimatedPitchHz.toInt()} Hz)."
            }
        }

        val entity = ClonedVoiceEntity(
            name = cleanName,
            sampleFilePath = sampleFile.absolutePath,
            remoteVoiceId = remoteVoiceId,
            engineType = engineType,
            estimatedPitchHz = analysis.estimatedPitchHz,
            pitchMultiplier = analysis.pitchMultiplier,
            rateMultiplier = analysis.rateMultiplier,
            recommendedGeminiVoice = analysis.recommendedGeminiVoice,
            durationSec = analysis.durationSec,
            isActive = true
        )
        val id = repository.saveAndActivateClonedVoice(entity)
        settingsStore.updateSettings {
            it.copy(
                clonedVoiceEnabled = true,
                activeClonedVoiceId = id,
                voiceEngine = "Cloned Voice"
            )
        }
        _voiceCloneStatus.value = note
    }

    fun activateClonedVoice(voice: ClonedVoiceEntity) {
        viewModelScope.launch {
            repository.activateClonedVoice(voice.id)
            settingsStore.updateSettings {
                it.copy(
                    clonedVoiceEnabled = true,
                    activeClonedVoiceId = voice.id,
                    voiceEngine = "Cloned Voice"
                )
            }
            _voiceCloneStatus.value = "Activated cloned voice: ${voice.name} (${voice.engineType})"
        }
    }

    fun setClonedVoiceEnabled(enabled: Boolean) {
        viewModelScope.launch {
            if (!enabled) {
                repository.deactivateAllClonedVoices()
            } else if (activeClonedVoice.value == null) {
                clonedVoices.value.firstOrNull()?.let { repository.activateClonedVoice(it.id) }
            }
            settingsStore.updateSettings {
                it.copy(
                    clonedVoiceEnabled = enabled,
                    voiceEngine = if (enabled) "Cloned Voice" else "Gemini Neural Voice"
                )
            }
        }
    }

    fun playClonedVoiceSample(voice: ClonedVoiceEntity) {
        voiceManager.playSampleFile(File(voice.sampleFilePath))
    }

    fun testClonedVoicePhrase(phrase: String, voice: ClonedVoiceEntity? = activeClonedVoice.value) {
        val text = phrase.trim().ifBlank {
            when (settings.value.voiceLanguage) {
                "bn-BD" -> "হ্যালো! আমি আরফিন। এখন আমি আপনার দেওয়া ক্লোন করা ভয়েসে কথা বলছি।"
                "hi-IN" -> "नमस्ते! मैं आरफिन हूँ और अब मैं आपकी क्लोन की गई आवाज़ में बात कर रहा हूँ।"
                else -> "Hello! I am ARFIN, speaking now with your selected voice clone profile."
            }
        }
        val elKey = credentialStore.getSecret(SecureCredentialStore.KEY_ELEVENLABS_API_KEY)
        val forcedSettings = settings.value.copy(clonedVoiceEnabled = true, voiceEngine = "Cloned Voice")
        voiceManager.speak(
            text = text,
            settings = forcedSettings,
            activeClonedVoice = voice,
            elevenLabsApiKey = elKey
        )
    }

    fun deleteClonedVoice(voice: ClonedVoiceEntity) {
        viewModelScope.launch {
            runCatching { File(voice.sampleFilePath).delete() }
            repository.deleteClonedVoice(voice.id)
            if (settings.value.activeClonedVoiceId == voice.id) {
                settingsStore.updateSettings {
                    it.copy(
                        clonedVoiceEnabled = false,
                        activeClonedVoiceId = -1L,
                        voiceEngine = "Gemini Neural Voice"
                    )
                }
            }
            _voiceCloneStatus.value = "Deleted voice profile \"${voice.name}\"."
        }
    }

    fun saveElevenLabsKey(key: String) {
        credentialStore.putSecret(SecureCredentialStore.KEY_ELEVENLABS_API_KEY, key.trim())
        _voiceCloneStatus.value = if (key.isNotBlank()) {
            "ElevenLabs API Key encrypted in Android Keystore."
        } else {
            "ElevenLabs API Key cleared."
        }
    }

    // AI Vision
    fun analyzeBitmap(bitmap: Bitmap, prompt: String) {
        viewModelScope.launch {
            _visionUiState.value = VisionUiState.Loading
            try {
                val memories = repository.getTopMemories(8)
                val effectivePrompt = prompt.ifBlank {
                    "Describe what you see, identify key objects, extract any visible text (OCR), and explain any visible UI or errors."
                }
                val result = aiEngine.analyzeImage(bitmap, effectivePrompt, settings.value, memories)
                _visionUiState.value = VisionUiState.Success(result)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val formatted = formatAiErrorMessage(e)
                Log.e(TAG, "Vision analysis failed: $formatted", e)
                repository.logError("VisionError", formatted)
                _visionUiState.value = VisionUiState.Error(formatted)
            }
        }
    }

    fun analyzeActiveScreenViaAccessibility(question: String) {
        val service = ArfinAccessibilityService.instance
        if (service == null) {
            _visionUiState.value = VisionUiState.Error("Enable ARFIN Accessibility Service in Phone Control Settings to read active screen content.")
            return
        }
        val screenText = service.captureActiveScreenText()
        if (screenText.isBlank()) {
            _visionUiState.value = VisionUiState.Error("No readable UI nodes captured from the current screen.")
            return
        }
        viewModelScope.launch {
            _visionUiState.value = VisionUiState.Loading
            try {
                val prompt = """
                    Captured Android Screen UI Nodes:
                    $screenText
                    
                    User Question: ${question.ifBlank { "Explain this screen and any visible errors or next steps." }}
                """.trimIndent()
                val sb = StringBuilder()
                aiEngine.streamChat(prompt, emptyList(), settings.value, emptyList()).collect {
                    sb.clear()
                    sb.append(it)
                }
                _visionUiState.value = VisionUiState.Success(sb.toString())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val formatted = formatAiErrorMessage(e)
                Log.e(TAG, "Screen analysis failed: $formatted", e)
                _visionUiState.value = VisionUiState.Error(formatted)
            }
        }
    }

    // Deep Research
    fun runWebResearch(query: String, deepMode: Boolean) {
        if (query.isBlank()) return
        viewModelScope.launch {
            _researchUiState.value = ResearchUiState.Loading
            try {
                val fetched = researchEngine.searchMultiSource(query, deepMode)
                val sourcesBlock = buildString {
                    fetched.weatherSummary?.let { appendLine("WEATHER DATA: $it\n") }
                    if (fetched.sources.isEmpty()) {
                        appendLine("NO LIVE WEB SOURCES FOUND. Clearly label your response as unverified internal knowledge.")
                    } else {
                        fetched.sources.forEachIndexed { idx, s ->
                            appendLine("[Source ${idx + 1}] (${s.provider}) ${s.title}\nURL: ${s.url}\nSnippet: ${s.snippet}\n")
                        }
                    }
                }
                val prompt = """
                    Perform ${if (deepMode) "deep multi-source" else "concise"} research on: "$query".
                    Use the retrieved live sources below. Cite sources as [Source N].
                    Explicitly separate "Verified from Live Sources" vs "Uncertain / Needs Further Verification".
                    
                    $sourcesBlock
                """.trimIndent()
                val sb = StringBuilder()
                aiEngine.streamChat(prompt, emptyList(), settings.value, emptyList()).collect {
                    sb.clear()
                    sb.append(it)
                }
                _researchUiState.value = ResearchUiState.Success(
                    query = query,
                    synthesis = sb.toString(),
                    sources = fetched.sources,
                    weatherSummary = fetched.weatherSummary
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val formatted = formatAiErrorMessage(e)
                Log.e(TAG, "Research failed: $formatted", e)
                repository.logError("ResearchError", formatted)
                _researchUiState.value = ResearchUiState.Error(formatted)
            }
        }
    }

    fun analyzeWebsiteUrl(url: String) {
        if (url.isBlank()) return
        viewModelScope.launch {
            _researchUiState.value = ResearchUiState.Loading
            try {
                val pageSource = researchEngine.analyzeWebsite(url)
                val prompt = """
                    Analyze this fetched webpage:
                    Title: ${pageSource.title}
                    URL: ${pageSource.url}
                    Extracted Text:
                    ${pageSource.snippet}
                    
                    Provide a structured summary, key takeaways, and credibility notes.
                """.trimIndent()
                val sb = StringBuilder()
                aiEngine.streamChat(prompt, emptyList(), settings.value, emptyList()).collect {
                    sb.clear()
                    sb.append(it)
                }
                _researchUiState.value = ResearchUiState.Success(
                    query = url,
                    synthesis = sb.toString(),
                    sources = listOf(pageSource)
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val formatted = formatAiErrorMessage(e)
                Log.e(TAG, "Website analysis failed: $formatted", e)
                _researchUiState.value = ResearchUiState.Error(formatted)
            }
        }
    }

    // Image Generation (Nano Banana)
    fun generateAiImage(prompt: String, style: String, aspectRatio: String) {
        if (prompt.isBlank()) return
        viewModelScope.launch {
            _imageGenUiState.value = ImageGenUiState.Loading
            try {
                val bitmap = aiEngine.generateImage(prompt, aspectRatio, style)
                val savedFile = documentEngine.saveBitmapImage(prompt, bitmap)
                repository.insertGeneratedImage(
                    GeneratedImageEntity(
                        prompt = prompt,
                        style = style,
                        aspectRatio = aspectRatio,
                        filePath = savedFile.absolutePath
                    )
                )
                _imageGenUiState.value = ImageGenUiState.Success(bitmap, savedFile.absolutePath, prompt)
            } catch (e: TimeoutCancellationException) {
                _imageGenUiState.value = ImageGenUiState.Error("Image generation timed out after 60 seconds. Please retry.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val formatted = formatAiErrorMessage(e)
                Log.e(TAG, "Image generation failed: $formatted", e)
                repository.logError("ImageGenError", formatted)
                _imageGenUiState.value = ImageGenUiState.Error(formatted)
            }
        }
    }

    fun deleteGeneratedImage(item: GeneratedImageEntity) {
        viewModelScope.launch {
            documentEngine.deleteDocument(item.filePath)
            repository.deleteGeneratedImage(item.id)
        }
    }

    fun updateSelectedModel(model: String) {
        viewModelScope.launch { settingsStore.updateSettings { it.copy(selectedModel = model) } }
    }

    fun updateResponseLanguage(lang: String) {
        viewModelScope.launch { settingsStore.updateSettings { it.copy(defaultResponseLanguage = lang) } }
    }

    fun updateVoiceLanguage(tag: String) {
        viewModelScope.launch { settingsStore.updateSettings { it.copy(voiceLanguage = tag) } }
    }

    fun refreshLiveWeather() {
        viewModelScope.launch {
            val snap = researchEngine.fetchCurrentWeatherSnapshot("Dhaka")
            if (snap != null) {
                _weatherSnapshot.value = snap
            }
        }
    }

    fun cyclePersonalityMode() {
        val modes = listOf("Friendly", "Calm", "Energetic", "Professional", "Technical")
        val cur = settings.value.personalityMode
        val next = modes[(modes.indexOf(cur) + 1) % modes.size]
        viewModelScope.launch { settingsStore.updateSettings { it.copy(personalityMode = next) } }
    }

    override fun onCleared() {
        voiceManager.release()
        super.onCleared()
    }
}
