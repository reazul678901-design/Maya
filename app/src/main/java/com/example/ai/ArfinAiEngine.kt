package com.example.ai

import android.graphics.Bitmap
import android.util.Log
import com.example.data.local.ArfinSettings
import com.example.data.local.MemoryFactEntity
import com.example.data.local.MessageEntity
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.AspectRatio
import com.google.firebase.ai.type.ImageConfig
import com.google.firebase.ai.type.ImagePart
import com.google.firebase.ai.type.ImageSize
import com.google.firebase.ai.type.InlineDataPart
import com.google.firebase.ai.type.PublicPreviewAPI
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.ResponseModality
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.SpeechConfig
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.UnknownException
import com.google.firebase.ai.type.Voice
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeoutException
import javax.net.ssl.SSLException

private const val TAG = "ArfinAiEngine"
private const val PRIMARY_TIMEOUT_MS = 25_000L
private const val FALLBACK_TIMEOUT_MS = 35_000L
private const val IMAGE_TIMEOUT_MS = 60_000L

private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
private val TRANSIENT_SERVER_ERROR_PHRASES = listOf(
    "unavailable",
    "overloaded",
    "high demand",
    "resource exhausted",
    "resource_exhausted",
    "quota",
    "rate limit",
    "too many requests",
    "deadline exceeded",
)
private val TRANSIENT_CAUSE_PHRASES = listOf(
    "timeout",
    "timed out",
    "connection",
    "reset",
    "eof",
    "broken pipe",
    "stream",
    "network",
    "unavailable",
    "unable to resolve host",
)

data class AgentStepPlan(
    val title: String,
    val tool: String,
    val detail: String,
    val requiresConfirmation: Boolean
)

data class AgentPlanResult(
    val summary: String,
    val steps: List<AgentStepPlan>
)

data class WhiteboardLesson(
    val topic: String,
    val explanation: String,
    val formulas: List<String>,
    val diagramNodes: List<String>,
    val practiceQuestion: String
)

internal fun causeChain(error: Throwable): List<Throwable> {
    val visited = LinkedHashSet<Throwable>()
    var cur: Throwable? = error
    while (cur != null && visited.size < 8 && visited.add(cur)) {
        cur = cur.cause
    }
    return visited.toList()
}

internal fun isTransientAiFailure(e: Throwable): Boolean {
    if (e is RequestTimeoutException || e is QuotaExceededException) {
        return true
    }
    if (e is ServerException) {
        val message = e.message.orEmpty().lowercase()
        if ("app check" in message || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
            return false
        }
        return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
            TRANSIENT_SERVER_ERROR_PHRASES.any { phrase -> phrase in message }
    }
    val causes = causeChain(e)
    val hasTransientCause = causes.any { c ->
        c is IOException ||
            c is TimeoutException ||
            c::class.java.simpleName.contains("Serialization", ignoreCase = true) ||
            TRANSIENT_CAUSE_PHRASES.any { phrase -> c.message.orEmpty().lowercase().contains(phrase) }
    }
    if (e is UnknownException) {
        return hasTransientCause
    }
    return hasTransientCause
}

fun formatAiErrorMessage(error: Throwable): String {
    val causes = causeChain(error)
    val root = causes.lastOrNull() ?: error

    causes.firstOrNull { it is UnknownHostException || it is ConnectException }?.let { netErr ->
        val detail = netErr.message?.takeIf { it.isNotBlank() } ?: netErr::class.simpleName
        return "Network unreachable: unable to connect to AI service ($detail). Check internet access."
    }
    causes.firstOrNull { it is SocketTimeoutException }?.let { timeoutErr ->
        val detail = timeoutErr.message?.takeIf { it.isNotBlank() } ?: "socket timeout"
        return "AI connection timed out ($detail). Please retry."
    }
    causes.firstOrNull { it is SSLException }?.let { sslErr ->
        val detail = sslErr.message?.takeIf { it.isNotBlank() } ?: sslErr::class.simpleName
        return "Secure AI connection error ($detail). Check device date, time, or network."
    }

    val baseMessage = error.localizedMessage?.takeIf { it.isNotBlank() }
        ?: error.message?.takeIf { it.isNotBlank() }
        ?: error::class.simpleName
        ?: "AI request failed."

    val cause = causes.drop(1).firstOrNull()
    if (error is UnknownException && cause != null) {
        val causeText = "${cause::class.simpleName}: ${cause.message ?: "no details"}"
        return "$baseMessage ($causeText)"
    }
    if (root !== error) {
        val rootMsg = root.message?.takeIf { it.isNotBlank() }
        val rootLabel = if (rootMsg != null) "${root::class.simpleName}: $rootMsg" else root::class.simpleName
        if (!rootLabel.isNullOrBlank() && !baseMessage.contains(rootLabel, ignoreCase = true)) {
            return "$baseMessage ($rootLabel)"
        }
    }
    return baseMessage
}

internal fun sanitizeChatHistoryTurns(
    history: List<MessageEntity>,
    maxMessages: Int = 14
): List<Pair<String, String>> {
    val merged = mutableListOf<Pair<String, String>>()
    for (msg in history.takeLast(maxMessages)) {
        val text = msg.content.trim()
        if (text.isEmpty()) continue
        val role = if (msg.role == "user") "user" else "model"
        val last = merged.lastOrNull()
        if (last != null && last.first == role) {
            merged[merged.lastIndex] = role to "${last.second}\n\n$text"
        } else {
            merged.add(role to text)
        }
    }
    while (merged.firstOrNull()?.first == "model") {
        merged.removeAt(0)
    }
    while (merged.lastOrNull()?.first == "user") {
        merged.removeAt(merged.lastIndex)
    }
    return merged
}

internal suspend fun <T> executeWithTimeoutFailover(
    primaryTimeoutMs: Long = PRIMARY_TIMEOUT_MS,
    fallbackTimeoutMs: Long = FALLBACK_TIMEOUT_MS,
    onWarn: (String, Throwable) -> Unit = { msg, err -> Log.w(TAG, msg, err) },
    runPrimary: suspend () -> T,
    runFallback: suspend () -> T
): T {
    try {
        return withTimeout(primaryTimeoutMs) { runPrimary() }
    } catch (e: TimeoutCancellationException) {
        currentCoroutineContext().ensureActive()
        onWarn("Primary model timed out after ${primaryTimeoutMs}ms; failing over", e)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        if (!isTransientAiFailure(e)) throw e
        onWarn("Primary model transient failure; failing over: ${formatAiErrorMessage(e)}", e)
    }
    return withTimeout(fallbackTimeoutMs) { runFallback() }
}

internal suspend fun streamOrUnaryText(
    streamFlow: Flow<String?>,
    unaryFallback: suspend () -> String?,
    onAccumulated: suspend (String) -> Unit,
    onWarn: (String, Throwable) -> Unit = { msg, err -> Log.w(TAG, msg, err) }
): String {
    val buffer = StringBuilder()
    try {
        streamFlow.collect { delta ->
            if (!delta.isNullOrEmpty()) {
                buffer.append(delta)
                onAccumulated(buffer.toString())
            }
        }
        if (buffer.isNotBlank()) {
            return buffer.toString()
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        // If SSE streaming hits an unexpected stream/parser error before yielding text, retry unary once.
        if (buffer.isNotEmpty() || e !is UnknownException) {
            throw e
        }
        onWarn("Stream failed with UnknownException; retrying unary call: ${formatAiErrorMessage(e)}", e)
    }
    val unaryText = unaryFallback().orEmpty()
    if (unaryText.isNotEmpty()) {
        buffer.clear()
        buffer.append(unaryText)
        onAccumulated(unaryText)
    }
    return buffer.toString()
}

class ArfinAiEngine {

    private val fallbackImageModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-nano-banana-2.1",
            generationConfig = generationConfig {
                responseModalities = listOf(ResponseModality.IMAGE)
            }
        )
    }

    private fun resolveThinkingLevel(modelName: String): ThinkingLevel = when (modelName) {
        "gemini-3.5-flash-lite" -> ThinkingLevel.MINIMAL
        "gemini-4-argon" -> ThinkingLevel.LOW
        "gemini-3.8-flash" -> ThinkingLevel.LOW
        else -> ThinkingLevel.LOW // gemini-4-hydrogen requires LOW/MEDIUM/HIGH (MINIMAL throws HTTP 400)
    }

    private fun buildSystemInstructionText(
        settings: ArfinSettings,
        memories: List<MemoryFactEntity>
    ): String {
        val memoryBlock = if (settings.longTermMemoryEnabled && memories.isNotEmpty()) {
            memories.joinToString("\n") { "- [${it.category}] ${it.title}: ${it.content}" }
        } else {
            "None stored yet."
        }
        val lengthGuidance = when (settings.responseLength) {
            "Short" -> "Keep replies concise and direct (2-4 sentences unless code/steps are requested)."
            "Long" -> "Provide thorough, well-structured explanations with clear headings and examples."
            else -> "Keep replies clear, balanced, and helpful."
        }
        val languageGuidance = when (settings.defaultResponseLanguage) {
            "Bengali" -> "Respond primarily in natural Bengali (বাংলা) unless the user asks for another language."
            "Hindi" -> "Respond primarily in natural Hindi (हिन्दी) unless the user asks for another language."
            "English" -> "Respond in English unless asked to translate."
            else -> "Detect the user's language (English, Bengali বাংলা, Hindi हिन्दी, or others) and reply fluently in that language."
        }
        val personalityGuidance = when (settings.personalityMode) {
            "Professional" -> "Adopt an executive, crisp, and composed professional tone."
            "Technical" -> "Adopt a senior systems-engineer precision tone with accurate technical terminology."
            "Energetic" -> "Adopt an upbeat, motivating, high-energy assistant tone."
            "Calm" -> "Adopt a soothing, mindful, unhurried, and reassuring tone."
            else -> "Adopt a warm, intelligent, approachable personal assistant tone."
        }

        return """
            You are ${settings.assistantName}, a personal intelligent Android AI assistant ("${settings.assistantName} AI").
            Always introduce yourself as ${settings.assistantName} when asked who you are. Never impersonate other AI brands.
            Personality: $personalityGuidance
            Language rule: $languageGuidance
            Style rule: $lengthGuidance (${settings.responseStyle} style)
            User long-term memory context:
            $memoryBlock
            Be truthful: distinguish verified facts from uncertain estimates and never fabricate tool execution results.
        """.trimIndent()
    }

    private fun createChatModel(
        modelName: String,
        settings: ArfinSettings,
        memories: List<MemoryFactEntity>,
        extraInstruction: String = ""
    ): GenerativeModel {
        val sysText = buildSystemInstructionText(settings, memories) +
            if (extraInstruction.isNotBlank()) "\n\n$extraInstruction" else ""
        return Firebase.ai.generativeModel(
            modelName = modelName,
            generationConfig = generationConfig {
                temperature = settings.temperature.coerceIn(0.0f, 1.0f)
                thinkingConfig = thinkingConfig {
                    thinkingLevel = resolveThinkingLevel(modelName)
                }
            },
            systemInstruction = content("system") { text(sysText) }
        )
    }

    private suspend fun <T> runWithFallback(
        primary: GenerativeModel,
        fallback: GenerativeModel,
        block: suspend (GenerativeModel) -> T
    ): T = executeWithTimeoutFailover(
        runPrimary = { block(primary) },
        runFallback = { block(fallback) }
    )

    fun streamChat(
        userMessage: String,
        history: List<MessageEntity>,
        settings: ArfinSettings,
        memories: List<MemoryFactEntity>,
        extraContext: String = ""
    ): Flow<String> = channelFlow {
        val primaryName = settings.selectedModel.ifBlank { "gemini-4-hydrogen" }
        val primary = createChatModel(primaryName, settings, memories, extraContext)
        val fallback = createChatModel("gemini-3.5-flash-lite", settings, memories, extraContext)

        val chatHistory = if (settings.conversationMemoryEnabled) {
            sanitizeChatHistoryTurns(history).map { (role, text) ->
                content(role) { text(text) }
            }
        } else emptyList()

        val result = runWithFallback(primary, fallback) { model ->
            if (settings.streamingEnabled) {
                streamOrUnaryText(
                    streamFlow = kotlinx.coroutines.flow.flow {
                        val chat = model.startChat(history = chatHistory)
                        chat.sendMessageStream(userMessage).collect { emit(it.text) }
                    },
                    unaryFallback = {
                        val chat = model.startChat(history = chatHistory)
                        chat.sendMessage(userMessage).text
                    },
                    onAccumulated = { accumulated -> send(accumulated) }
                )
            } else {
                val chat = model.startChat(history = chatHistory)
                val full = chat.sendMessage(userMessage).text.orEmpty()
                if (full.isNotEmpty()) send(full)
                full
            }
        }
        if (result.isBlank()) {
            throw IllegalStateException("Model returned an empty response.")
        }
    }

    suspend fun analyzeImage(
        bitmap: Bitmap,
        prompt: String,
        settings: ArfinSettings,
        memories: List<MemoryFactEntity>
    ): String {
        val primaryName = settings.selectedModel.ifBlank { "gemini-4-hydrogen" }
        val primary = createChatModel(primaryName, settings, memories)
        val fallback = createChatModel("gemini-3.5-flash-lite", settings, memories)
        val inputContent = content {
            image(bitmap)
            text(prompt)
        }
        return runWithFallback(primary, fallback) { model ->
            streamOrUnaryText(
                streamFlow = kotlinx.coroutines.flow.flow {
                    model.generateContentStream(inputContent).collect { emit(it.text) }
                },
                unaryFallback = { model.generateContent(inputContent).text },
                onAccumulated = {}
            ).ifBlank {
                throw IllegalStateException("Vision model returned an empty analysis.")
            }
        }
    }

    suspend fun generateImage(
        prompt: String,
        aspectRatioLabel: String,
        style: String
    ): Bitmap {
        val aspect = when (aspectRatioLabel) {
            "16:9" -> AspectRatio.LANDSCAPE_16x9
            "9:16" -> AspectRatio.PORTRAIT_9x16
            "4:3" -> AspectRatio.LANDSCAPE_4x3
            "3:4" -> AspectRatio.PORTRAIT_3x4
            else -> AspectRatio.SQUARE_1x1
        }
        val styledPrompt = if (style == "Default") prompt else "$prompt, $style style, high detail"
        val model = try {
            Firebase.ai.generativeModel(
                modelName = "gemini-nano-banana-2.1",
                generationConfig = generationConfig {
                    responseModalities = listOf(ResponseModality.IMAGE)
                    imageConfig = ImageConfig.builder()
                        .setAspectRatio(aspect)
                        .setImageSize(ImageSize.SIZE_1K)
                        .build()
                }
            )
        } catch (_: Exception) {
            fallbackImageModel
        }

        return withTimeout(IMAGE_TIMEOUT_MS) {
            val response = model.generateContent(styledPrompt)
            val imagePart = response.candidates.firstOrNull()
                ?.content?.parts?.filterIsInstance<ImagePart>()
                ?.firstOrNull()
            imagePart?.image ?: throw IllegalStateException("No image was returned by Gemini.")
        }
    }

    suspend fun planAgentTask(goal: String, settings: ArfinSettings): AgentPlanResult {
        val schema = Schema.obj(
            properties = mapOf(
                "summary" to Schema.string(description = "One-line goal summary"),
                "steps" to Schema.array(
                    items = Schema.obj(
                        properties = mapOf(
                            "title" to Schema.string(description = "Short step title"),
                            "tool" to Schema.enumeration(
                                listOf("AI_REASONING", "WEB_RESEARCH", "DOCUMENT_CREATE", "MEMORY_SAVE", "PHONE_ACTION", "SMART_HOME", "PC_TASK", "REMINDER"),
                                description = "Execution tool"
                            ),
                            "detail" to Schema.string(description = "Concrete action instruction"),
                            "requiresConfirmation" to Schema.boolean(description = "True if phone/SMS/external action needs approval")
                        )
                    )
                )
            )
        )
        val primary = createStructuredModel("gemini-4-hydrogen", ThinkingLevel.LOW, schema, settings)
        val fallback = createStructuredModel("gemini-3.5-flash-lite", ThinkingLevel.MINIMAL, schema, settings)

        val prompt = """
            Plan a clear 3-to-5 step execution workflow for this user goal: "$goal".
            Choose the most appropriate tool for each step. Mark requiresConfirmation=true for any phone control, call, SMS, smart home, or PC action.
        """.trimIndent()

        val jsonStr = runWithFallback(primary, fallback) { model ->
            streamOrUnaryText(
                streamFlow = kotlinx.coroutines.flow.flow {
                    model.generateContentStream(prompt).collect { emit(it.text) }
                },
                unaryFallback = { model.generateContent(prompt).text },
                onAccumulated = {}
            )
        }
        val obj = JSONObject(jsonStr)
        val arr = obj.getJSONArray("steps")
        val steps = (0 until arr.length()).map { i ->
            val s = arr.getJSONObject(i)
            AgentStepPlan(
                title = s.getString("title"),
                tool = s.getString("tool"),
                detail = s.getString("detail"),
                requiresConfirmation = s.optBoolean("requiresConfirmation", false)
            )
        }
        return AgentPlanResult(summary = obj.getString("summary"), steps = steps)
    }

    suspend fun generateStudyLesson(topic: String, settings: ArfinSettings): WhiteboardLesson {
        val schema = Schema.obj(
            properties = mapOf(
                "topic" to Schema.string(description = "Lesson title"),
                "explanation" to Schema.string(description = "Clear step-by-step teaching explanation"),
                "formulas" to Schema.array(items = Schema.string(), description = "Key formulas or code rules"),
                "diagramNodes" to Schema.array(items = Schema.string(), description = "3 to 5 sequential concept nodes for whiteboard flow diagram"),
                "practiceQuestion" to Schema.string(description = "A practice problem for the student")
            )
        )
        val primary = createStructuredModel("gemini-4-hydrogen", ThinkingLevel.LOW, schema, settings)
        val fallback = createStructuredModel("gemini-3.5-flash-lite", ThinkingLevel.MINIMAL, schema, settings)

        val prompt = "Create a structured interactive whiteboard lesson for: $topic"
        val jsonStr = runWithFallback(primary, fallback) { model ->
            streamOrUnaryText(
                streamFlow = kotlinx.coroutines.flow.flow {
                    model.generateContentStream(prompt).collect { emit(it.text) }
                },
                unaryFallback = { model.generateContent(prompt).text },
                onAccumulated = {}
            )
        }
        val obj = JSONObject(jsonStr)
        val fArr = obj.getJSONArray("formulas")
        val dArr = obj.getJSONArray("diagramNodes")
        return WhiteboardLesson(
            topic = obj.getString("topic"),
            explanation = obj.getString("explanation"),
            formulas = (0 until fArr.length()).map { fArr.getString(it) },
            diagramNodes = (0 until dArr.length()).map { dArr.getString(it) },
            practiceQuestion = obj.getString("practiceQuestion")
        )
    }

    suspend fun extractMemoryFactIfPresent(
        userMessage: String,
        settings: ArfinSettings
    ): Triple<String, String, String>? {
        val schema = Schema.obj(
            properties = mapOf(
                "shouldSave" to Schema.boolean(description = "True only if the user shared a durable preference, personal fact, goal, or instruction"),
                "category" to Schema.enumeration(listOf("Preference", "Fact", "Skill", "Context")),
                "title" to Schema.string(description = "Short 2-4 word memory title"),
                "content" to Schema.string(description = "Concise fact to remember")
            )
        )
        val primary = createStructuredModel("gemini-3.5-flash-lite", ThinkingLevel.MINIMAL, schema, settings)
        val prompt = "Analyze if this user message contains a durable personal fact, name, language/study preference, or recurring goal worth saving to long-term memory. Message: \"$userMessage\""
        val jsonStr = withTimeout(15_000L) {
            streamOrUnaryText(
                streamFlow = kotlinx.coroutines.flow.flow {
                    primary.generateContentStream(prompt).collect { emit(it.text) }
                },
                unaryFallback = { primary.generateContent(prompt).text },
                onAccumulated = {}
            )
        }
        val obj = JSONObject(jsonStr)
        if (!obj.optBoolean("shouldSave", false)) return null
        val title = obj.optString("title")
        val content = obj.optString("content")
        if (title.isBlank() || content.isBlank()) return null
        return Triple(obj.optString("category", "Fact"), title, content)
    }

    @OptIn(PublicPreviewAPI::class)
    suspend fun synthesizeNeuralSpeech(
        text: String,
        voiceName: String = "Aoede",
        languageCode: String? = null
    ): Pair<ByteArray, String> {
        val cleanText = text.trim().take(2400)
        require(cleanText.isNotEmpty()) { "Text to speak is empty." }
        val model = Firebase.ai.generativeModel(
            modelName = "gemini-3.1-flash-tts-preview",
            generationConfig = generationConfig {
                responseModalities = listOf(ResponseModality.AUDIO)
                speechConfig = SpeechConfig(
                    voice = Voice(voiceName.ifBlank { "Aoede" }),
                    languageCode = languageCode?.takeIf { it.isNotBlank() }
                )
            }
        )
        return withTimeout(18_000L) {
            val response = model.generateContent("Read the following text naturally and expressively without adding extra commentary:\n\n$cleanText")
            val audioPart = response.candidates.firstOrNull()
                ?.content?.parts?.filterIsInstance<InlineDataPart>()
                ?.firstOrNull()
                ?: throw IllegalStateException("Gemini TTS returned no audio data.")
            audioPart.inlineData to audioPart.mimeType
        }
    }

    private fun createStructuredModel(
        modelName: String,
        level: ThinkingLevel,
        schema: Schema,
        settings: ArfinSettings
    ): GenerativeModel = Firebase.ai.generativeModel(
        modelName = modelName,
        generationConfig = generationConfig {
            responseMimeType = "application/json"
            responseSchema = schema
            maxOutputTokens = 4096
            temperature = settings.temperature.coerceIn(0.0f, 1.0f)
            thinkingConfig = thinkingConfig {
                thinkingLevel = level
            }
        }
    )
}
