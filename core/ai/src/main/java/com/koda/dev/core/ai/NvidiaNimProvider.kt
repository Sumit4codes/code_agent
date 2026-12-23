package com.koda.dev.core.ai

import com.koda.dev.core.ai.ChatMessage.Role
import com.koda.dev.core.ai.ChatStreamEvent.*
import com.koda.dev.core.model.ToolNames
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.sse.EventSource
import okhttp3.sse.EventSource.Factory
import okhttp3.sse.EventSourceListener
import java.util.concurrent.atomic.AtomicBoolean

/**
 * NVIDIA NIM (NeMo Inference Microservices) provider.
 *
 * NIM endpoints use an OpenAI-compatible API with NVIDIA-specific extensions:
 * - `chat_template_kwargs.enable_thinking` to control reasoning mode (Nemotron 3 Ultra, Nemotron 3.5 Super VL)
 * - `chat_template_kwargs.medium_effort` for medium reasoning effort
 * - Model metadata from `/v1/models` includes `context_window`, `model_type`, `supports_thinking`, `supports_tools`
 *
 * Base URL: https://integrate.api.nvidia.com/v1
 * Authentication: Bearer token (NVIDIA API Key from build.nvidia.com)
 */
class NvidiaNimProvider(
    private val baseUrl: String = "https://integrate.api.nvidia.com/v1",
    private val apiKey: String,
    private val client: OkHttpClient = OpenAiCompatibleProvider.defaultClient(),
    private val sseFactory: Factory,
    private val defaultEnableThinking: Boolean = true
) : AiProvider {

    private data class NvidiaToolState(
        val id: String,
        val name: String,
        val argsBuffer: StringBuilder = StringBuilder()
    )

    private fun buildUrl(path: String): String {
        val cleanPath = if (path.startsWith("/")) path else "/$path"
        val trimmed = baseUrl.trim().trimEnd('/').trimEnd('/')
        return if (trimmed.endsWith("/v1") || trimmed.contains("/v1/")) {
            "$trimmed$cleanPath"
        } else {
            "$trimmed/v1$cleanPath"
        }
    }

    override suspend fun listModels(): List<ModelInfo> = withContext(Dispatchers.IO) {
        val reqBuilder = Request.Builder()
            .url(buildUrl("/models"))
            .header("User-Agent", CLIENT_USER_AGENT)
            .header("X-Title", CLIENT_TITLE)
            .header("HTTP-Referer", CLIENT_REFERER)
            .get()

        if (apiKey.isNotBlank()) {
            reqBuilder.header("Authorization", "Bearer ${apiKey.trim()}")
        }

        try {
            client.newCall(reqBuilder.build()).execute().use { response ->
                if (!response.isSuccessful) return@withContext emptyList()
                val body = response.body?.string() ?: return@withContext emptyList()
                val json = Json.parseToJsonElement(body).jsonObject
                json["data"]?.jsonArray?.mapNotNull { element ->
                    val obj = element.jsonObject
                    val id = obj["id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null

                    // Parse NVIDIA NIM specific model metadata
                    val contextWindow = obj["context_window"]?.jsonPrimitive?.intOrNull
                    val modelType = obj["model_type"]?.jsonPrimitive?.contentOrNull
                    val supportsThinking = obj["supports_thinking"]?.jsonPrimitive?.booleanOrNull ?: false
                    val supportsTools = obj["supports_tools"]?.jsonPrimitive?.booleanOrNull ?: false

                    val reportedModalities = parseNvidiaModalities(obj, supportsThinking, supportsTools)
                    if (reportedModalities != null) {
                        ModelCatalogResolver.recordReportedModalities(id, reportedModalities)
                    }
                    val resolvedModalities = ModelCatalogResolver.resolveModalities(
                        modelId = id,
                        providerReported = reportedModalities
                    )

                    ModelInfo(
                        id = id,
                        name = id,
                        contextWindow = ModelCatalogResolver.resolveContextLimit(
                            modelId = id,
                            providerReportedWindow = contextWindow
                        ),
                        inputModalities = resolvedModalities.input,
                        outputModalities = resolvedModalities.output
                    )
                } ?: emptyList()
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun parseNvidiaModalities(
        obj: JsonObject,
        supportsThinking: Boolean,
        supportsTools: Boolean
    ): ModelModalities? {
        val arch = obj["architecture"] as? JsonObject
        val inputArray = (arch?.get("input_modalities") as? JsonArray)
            ?: (obj["input_modalities"] as? JsonArray)
        val outputArray = (arch?.get("output_modalities") as? JsonArray)
            ?: (obj["output_modalities"] as? JsonArray)

        if (inputArray != null || outputArray != null) {
            val inputs = inputArray?.let(::parseModalityArray).orEmpty().ifEmpty { setOf(Modality.TEXT) }
            val outputs = outputArray?.let(::parseModalityArray).orEmpty().ifEmpty { setOf(Modality.TEXT) }
            return ModelModalities(input = inputs, output = outputs)
        }

        // Fallback: use NVIDIA-specific flags
        val hasVision = obj["model_type"]?.jsonPrimitive?.contentOrNull?.let { it == "vlm" } ?: false
        return ModelModalities(
            input = if (hasVision) setOf(Modality.TEXT, Modality.IMAGE) else setOf(Modality.TEXT),
            output = setOf(Modality.TEXT)
        )
    }

    private fun parseModalityArray(array: JsonArray): Set<Modality> =
        array.mapNotNull { el ->
            el.jsonPrimitive.contentOrNull?.let(::tokenToModality)
        }.toSet()

    private fun tokenToModality(raw: String): Modality? = when (raw.trim().lowercase()) {
        "text" -> Modality.TEXT
        "image", "vision" -> Modality.IMAGE
        "audio", "speech" -> Modality.AUDIO
        "video" -> Modality.VIDEO
        "file", "pdf", "document" -> Modality.FILE
        else -> null
    }

    override suspend fun streamChat(request: ChatRequest): Flow<ChatStreamEvent> = callbackFlow {
        val jsonBody = buildNvidiaRequest(request)
        val reqBuilder = Request.Builder()
            .url(buildUrl("/chat/completions"))
            .header("Content-Type", "application/json")
            .header("User-Agent", CLIENT_USER_AGENT)
            .header("X-Title", CLIENT_TITLE)
            .header("HTTP-Referer", CLIENT_REFERER)
            .post(jsonBody.toRequestBody(JSON_MEDIA_TYPE))

        if (apiKey.isNotBlank()) {
            reqBuilder.header("Authorization", "Bearer ${apiKey.trim()}")
        }

        val httpRequest = reqBuilder.build()

        val activeToolBlocks = mutableMapOf<Int, NvidiaToolState>()
        var terminalEventSent = AtomicBoolean(false)
        val thinkSplitter = InlineThinkTagSplitter()

        fun flushSplitter() {
            thinkSplitter.flush(
                emitThinking = { trySend(ThinkingDelta(it)) },
                emitText = { trySend(TextDelta(it)) }
            )
        }

        fun flushOpenToolBlocks() {
            if (activeToolBlocks.isEmpty()) return
            activeToolBlocks.keys.sorted().forEach { idx ->
                val block = activeToolBlocks.remove(idx) ?: return@forEach
                trySend(
                    ToolCallComplete(
                        ToolCall(
                            id = block.id,
                            name = block.name,
                            arguments = if (block.argsBuffer.isNotEmpty()) block.argsBuffer.toString() else "{}"
                        )
                    )
                )
            }
        }

        val eventSource = sseFactory.newEventSource(httpRequest, object : EventSourceListener() {
            override fun onEvent(source: EventSource, id: String?, type: String?, data: String) {
                if (data == "[DONE]") {
                    flushSplitter()
                    flushOpenToolBlocks()
                    if (terminalEventSent.compareAndSet(false, true)) {
                        trySend(Done)
                        close()
                    }
                    return
                }

                try {
                    val json = Json.parseToJsonElement(data).jsonObject
                    val usage = json["usage"]?.jsonObject
                    val promptTokens = usage?.get("prompt_tokens")?.jsonPrimitive?.intOrNull
                    val completionTokens = usage?.get("completion_tokens")?.jsonPrimitive?.intOrNull
                    if (promptTokens != null && completionTokens != null) {
                        trySend(Usage(promptTokens, completionTokens))
                    }

                    val choices = json["choices"]?.jsonArray ?: return
                    for (choice in choices) {
                        val delta = choice.jsonObject["delta"]?.jsonObject ?: continue

                        // Handle NVIDIA NIM reasoning_content field
                        val reasoning = delta.stringOrNull("reasoning_content")
                            ?: delta.stringOrNull("reasoning")
                            ?: delta.stringOrNull("thinking")
                        if (!reasoning.isNullOrEmpty()) {
                            trySend(ThinkingDelta(reasoning))
                        }

                        val content = delta.stringOrNull("content")
                        if (!content.isNullOrEmpty()) {
                            thinkSplitter.process(
                                chunk = content,
                                emitThinking = { trySend(ThinkingDelta(it)) },
                                emitText = { trySend(TextDelta(it)) }
                            )
                        }

                        val toolCalls = delta["tool_calls"]?.jsonArray
                        if (toolCalls != null) {
                            for (tc in toolCalls) {
                                val tcObj = tc.jsonObject
                                val tcId = tcObj["id"]?.jsonPrimitive?.contentOrNull
                                val tcFunction = tcObj["function"]?.jsonObject
                                val tcName = tcFunction?.get("name")?.jsonPrimitive?.contentOrNull
                                val tcArgs = tcFunction?.get("arguments")?.jsonPrimitive?.contentOrNull

                                if (tcId != null && tcName != null) {
                                    val cleanName = ToolNames.normalize(tcName)
                                    activeToolBlocks[activeToolBlocks.size] = NvidiaToolState(
                                        id = tcId,
                                        name = cleanName
                                    )
                                    trySend(ToolCallStart(tcId, cleanName))
                                }
                                if (tcArgs != null) {
                                    val currentBlock = activeToolBlocks[activeToolBlocks.size - 1]
                                    if (currentBlock != null) {
                                        currentBlock.argsBuffer.append(tcArgs)
                                    }
                                    trySend(ToolCallArgsDelta(tcId ?: "", tcArgs))
                                }
                            }
                        }
                    }
                } catch (_: Exception) {
                    // Ignore malformed frames
                }
            }

            override fun onFailure(source: EventSource, t: Throwable?, response: okhttp3.Response?) {
                val errorBody = try {
                    response?.body?.string()
                } catch (_: Exception) {
                    null
                } finally {
                    try { response?.close() } catch (_: Exception) {}
                }

                if (!terminalEventSent.compareAndSet(false, true)) return

                val errorMsg = formatNvidiaError(response?.code, response?.message, errorBody, t)
                trySend(Error(errorMsg, t))
                close()
            }

            override fun onClosed(source: EventSource) {
                flushSplitter()
                flushOpenToolBlocks()
                if (terminalEventSent.compareAndSet(false, true)) {
                    trySend(Done)
                    close()
                }
            }
        })

        awaitClose {
            eventSource.cancel()
        }
    }

    private fun buildNvidiaRequest(request: ChatRequest): String {
        val messages = request.messages.map { msg ->
            buildJsonObject {
                put("role", when (msg.role) {
                    Role.SYSTEM -> "system"
                    Role.USER -> "user"
                    Role.ASSISTANT -> "assistant"
                    Role.TOOL -> "tool"
                })
                if (msg.role == Role.USER && msg.images.isNotEmpty()) {
                    put("content", buildJsonArray {
                        if (msg.content.isNotBlank()) {
                            add(buildJsonObject {
                                put("type", "text")
                                put("text", msg.content)
                            })
                        }
                        for (img in msg.images) {
                            add(buildJsonObject {
                                put("type", "image_url")
                                put("image_url", buildJsonObject {
                                    put("url", "data:${img.mimeType};base64,${img.base64Data}")
                                })
                            })
                        }
                    })
                } else {
                    put("content", msg.content)
                }
                if (msg.toolCalls.isNotEmpty()) {
                    put("tool_calls", Json.encodeToJsonElement(msg.toolCalls.map { tc ->
                        buildJsonObject {
                            put("id", tc.id)
                            put("type", "function")
                            put("function", buildJsonObject {
                                put("name", tc.name)
                                put("arguments", tc.arguments)
                            })
                        }
                    }))
                }
                if (msg.toolCallId != null) {
                    put("tool_call_id", msg.toolCallId)
                }
            }
        }

        val toolsJson = if (request.tools.isNotEmpty()) {
            buildJsonArray {
                request.tools.forEach { tool ->
                    add(buildJsonObject {
                        put("type", "function")
                        put("function", buildJsonObject {
                            put("name", tool.name)
                            put("description", tool.description)
                            put("parameters", buildJsonObject {
                                put("type", tool.parameters.type.ifBlank { "object" })
                                put("properties", buildJsonObject {
                                    tool.parameters.properties.forEach { (propName, propDef) ->
                                        put(propName, buildJsonObject {
                                            put("type", propDef.type)
                                            put("description", propDef.description)
                                        })
                                    }
                                })
                                put("required", buildJsonArray {
                                    tool.parameters.required.forEach { add(JsonPrimitive(it)) }
                                })
                            })
                        })
                    })
                }
            }
        } else null

        // Build NVIDIA NIM specific chat_template_kwargs
        val chatTemplateKwargs = buildJsonObject {
            val enableThinking = defaultEnableThinking
            if (enableThinking) {
                put("enable_thinking", true)
                // Check if user wants medium effort reasoning (can be added via system prompt or model param)
            }
        }

        return buildJsonObject {
            put("model", request.model)
            put("messages", Json.encodeToJsonElement(messages))
            put("temperature", request.temperature.toDouble())
            put("max_tokens", request.maxTokens)
            put("stream", true)
            if (toolsJson != null) put("tools", toolsJson)
            // NVIDIA NIM specific: chat_template_kwargs for reasoning control
            put("chat_template_kwargs", chatTemplateKwargs)
        }.toString()
    }

    private fun formatNvidiaError(
        code: Int?,
        httpMessage: String?,
        errorBody: String?,
        t: Throwable?
    ): String {
        if (!errorBody.isNullOrBlank()) {
            val parsed = try {
                val root = Json.parseToJsonElement(errorBody).jsonObject
                val detail = root["detail"]?.jsonPrimitive?.contentOrNull
                val title = root["title"]?.jsonPrimitive?.contentOrNull
                val errorObj = root["error"]?.jsonObject
                val message = errorObj?.get("message")?.jsonPrimitive?.contentOrNull
                    ?: root["message"]?.jsonPrimitive?.contentOrNull
                    ?: detail
                    ?: title
                    ?: errorBody
                message
            } catch (_: Exception) {
                errorBody
            }

            return when {
                code == 401 -> "NVIDIA NIM Authentication Failed (HTTP 401): $parsed\n\nGet your API key at https://build.nvidia.com"
                code == 403 -> "NVIDIA NIM Access Forbidden (HTTP 403): $parsed"
                code == 404 -> "NVIDIA NIM Model Not Found (HTTP 404): $parsed\n\nThis model may not be available for your account tier. Check https://build.nvidia.com/explore/discover"
                code == 429 -> "NVIDIA NIM Rate Limit Reached (HTTP 429): $parsed"
                code == 500 -> "NVIDIA NIM Server Error (HTTP 500): $parsed"
                else -> parsed
            }
        }
        return when {
            code != null -> "HTTP error $code: ${httpMessage?.ifBlank { null } ?: "Request failed"}"
            t != null -> t.message ?: "Connection error"
            else -> "Unknown NVIDIA NIM stream error"
        }
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        const val CLIENT_USER_AGENT = "KodaDev/1.0 (Android)"
        const val CLIENT_TITLE = "Koda Dev"
        const val CLIENT_REFERER = "https://github.com/Sumit4codes/code_agent"

        private fun JsonObject.stringOrNull(key: String): String? {
            val prim = this[key] as? JsonPrimitive ?: return null
            return if (prim.isString) prim.content else null
        }

        fun defaultClient(): OkHttpClient = OpenAiCompatibleProvider.defaultClient()
    }
}