package com.koda.dev.core.ai

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.util.concurrent.ConcurrentHashMap

data class ModelModalities(
    val input: Set<Modality>,
    val output: Set<Modality>
) {
    val supportsVisionInput: Boolean get() = Modality.IMAGE in input
    val supportsAudioInput: Boolean get() = Modality.AUDIO in input
    val supportsAudioOutput: Boolean get() = Modality.AUDIO in output
    val supportsImageOutput: Boolean get() = Modality.IMAGE in output
}

/**
 * Resolves context window token limits and input/output modalities for AI models using a
 * multi-tier resolution hierarchy:
 * 1. User manual override (from settings, for context window)
 * 2. Provider API metadata (reported in /models response, live or cached)
 * 3. Static known catalog table
 * 4. Architectural model family pattern heuristics
 * 5. Safe fallback default (128,000 tokens / TEXT -> TEXT)
 */
object ModelCatalogResolver {

    const val DEFAULT_CONTEXT_WINDOW = 128_000
    val DEFAULT_MODALITIES = ModelModalities(
        input = setOf(Modality.TEXT),
        output = setOf(Modality.TEXT)
    )

    private val reportedModalitiesCache = ConcurrentHashMap<String, ModelModalities>()

    private val TEXT_ONLY = ModelModalities(setOf(Modality.TEXT), setOf(Modality.TEXT))
    private val TEXT_AND_IMAGE_IN = ModelModalities(setOf(Modality.TEXT, Modality.IMAGE), setOf(Modality.TEXT))
    private val GEMINI_MULTIMODAL = ModelModalities(
        setOf(Modality.TEXT, Modality.IMAGE, Modality.AUDIO, Modality.VIDEO),
        setOf(Modality.TEXT)
    )
    private val AUDIO_IN_TEXT_OUT = ModelModalities(setOf(Modality.AUDIO), setOf(Modality.TEXT))
    private val TEXT_IN_AUDIO_OUT = ModelModalities(setOf(Modality.TEXT), setOf(Modality.AUDIO))
    private val TEXT_IN_IMAGE_OUT = ModelModalities(setOf(Modality.TEXT), setOf(Modality.IMAGE))
    private val TEXT_AUDIO_DUPLEX = ModelModalities(
        setOf(Modality.TEXT, Modality.AUDIO),
        setOf(Modality.TEXT, Modality.AUDIO)
    )

    /**
     * Known static limits for common models (especially when the provider /models endpoint
     * does not return a context length, such as standard OpenAI, Anthropic, or NVIDIA NIM endpoints).
     */
    private val STATIC_CATALOG = mapOf(
        // Gemini family
        "gemini-2.5-pro" to 2_000_000,
        "gemini-2.5-flash" to 1_000_000,
        "gemini-2.0-pro" to 2_000_000,
        "gemini-2.0-flash" to 1_000_000,
        "gemini-1.5-pro" to 2_000_000,
        "gemini-1.5-flash" to 1_000_000,
        "gemini-flash" to 1_000_000,
        "gemini-pro" to 1_000_000,

        // Anthropic family
        "claude-3-7-sonnet" to 200_000,
        "claude-3-5-sonnet" to 200_000,
        "claude-3-5-haiku" to 200_000,
        "claude-3-opus" to 200_000,

        // OpenAI family
        "gpt-4o" to 128_000,
        "gpt-4o-mini" to 128_000,
        "o1" to 200_000,
        "o1-mini" to 128_000,
        "o1-preview" to 128_000,
        "o3" to 200_000,
        "o3-mini" to 200_000,
        "gpt-4-turbo" to 128_000,

        // NVIDIA NIM / Nemotron family
        "nvidia/nemotron-3.5-super-vl-120b-a12b" to 128_000,
        "nvidia/nemotron-3.5-super-vl:free" to 1_000_000,
        "nvidia/nemotron-3.5-lightning:free" to 1_000_000,
        "nvidia/llama-3.1-nemotron-70b-instruct" to 128_000,
        "meta/llama-3.3-70b-instruct" to 128_000,
        "meta/llama-3.1-70b-instruct" to 128_000,
        "meta/llama-3.1-8b-instruct" to 128_000,
        "meta/llama-3.1-405b-instruct" to 128_000,

        // Community Free Models
        "kilo-auto/free" to 256_000,
        "cohere/north-mini-code:free" to 256_000,
        "openrouter/free" to 200_000,
        "reflection/beam-free" to 1_048_576,
        "liquid/lfm-3-1.7b:free" to 262_144,

        // DeepSeek family
        "deepseek/deepseek-r1" to 128_000,
        "deepseek/deepseek-chat" to 128_000,
        "deepseek-r1" to 128_000,
        "deepseek-chat" to 128_000,
        "deepseek-reasoner" to 128_000,
        "deepseek-v3" to 128_000,

        // Qwen family
        "qwen/qwen-2.5-coder-32b-instruct" to 128_000,
        "qwen-2.5-coder-32b-instruct" to 128_000,
        "qwen-2.5-coder-7b-instruct" to 128_000,
        "qwen2.5-coder:7b" to 32_768,
        "qwen2.5-coder:14b" to 32_768,
        "qwen2.5-coder:32b" to 32_768,

        // Mistral family
        "mistral-large-latest" to 128_000,
        "mistral-small-latest" to 128_000,
        "codestral-latest" to 256_000,

        // Test models for context & compaction validation
        "test-1k" to 1_000
    )

    /**
     * Resolves the effective context limit using the 4-tier chain:
     * 1. User manual override (if set and > 0)
     * 2. Provider API metadata (e.g. reported in /models)
     * 3. Static catalog lookup
     * 4. Model family heuristic regex
     * 5. Fallback default (128,000)
     */
    fun resolveContextLimit(
        modelId: String,
        providerReportedWindow: Int? = null,
        userOverride: Int? = null
    ): Int {
        if (userOverride != null && userOverride > 0) {
            return userOverride
        }

        if (providerReportedWindow != null && providerReportedWindow > 0) {
            return providerReportedWindow
        }

        val cleanId = modelId.trim().lowercase()
        if (cleanId.isBlank()) return DEFAULT_CONTEXT_WINDOW

        // Exact match or suffix match in static catalog
        STATIC_CATALOG[cleanId]?.let { return it }
        for ((key, window) in STATIC_CATALOG) {
            if (cleanId.endsWith(key) || cleanId.contains(key)) {
                return window
            }
        }

        // Family pattern heuristics
        return when {
            cleanId.contains("gemini") -> when {
                cleanId.contains("pro") -> 2_000_000
                else -> 1_000_000
            }
            cleanId.contains("claude") -> 200_000
            cleanId.contains("o1") || cleanId.contains("o3") -> 200_000
            cleanId.contains("gpt-4") -> 128_000
            cleanId.contains("nemotron") -> 128_000
            cleanId.contains("llama-3.1") || cleanId.contains("llama-3.2") || cleanId.contains("llama-3.3") -> 128_000
            cleanId.contains("deepseek") -> 128_000
            cleanId.contains("codestral") -> 256_000
            cleanId.contains("qwen-2.5") -> 128_000
            cleanId.contains("qwen") || cleanId.contains("phi") || cleanId.contains("mistral") -> 32_768
            else -> DEFAULT_CONTEXT_WINDOW
        }
    }

    private val STATIC_MODALITIES: Map<String, ModelModalities> = mapOf(
        // Gemini family
        "gemini-2.5-pro" to GEMINI_MULTIMODAL,
        "gemini-2.5-flash" to GEMINI_MULTIMODAL,
        "gemini-2.0-pro" to GEMINI_MULTIMODAL,
        "gemini-2.0-flash" to GEMINI_MULTIMODAL,
        "gemini-1.5-pro" to GEMINI_MULTIMODAL,
        "gemini-1.5-flash" to GEMINI_MULTIMODAL,

        // Anthropic family
        "claude-3-7-sonnet" to TEXT_AND_IMAGE_IN,
        "claude-3-5-sonnet" to TEXT_AND_IMAGE_IN,
        "claude-3-5-haiku" to TEXT_AND_IMAGE_IN,
        "claude-3-opus" to TEXT_AND_IMAGE_IN,
        "claude-3-sonnet" to TEXT_AND_IMAGE_IN,
        "claude-3-haiku" to TEXT_AND_IMAGE_IN,

        // OpenAI family
        "gpt-4o-audio-preview" to TEXT_AUDIO_DUPLEX,
        "gpt-4o-mini-audio-preview" to TEXT_AUDIO_DUPLEX,
        "gpt-4o" to TEXT_AND_IMAGE_IN,
        "gpt-4o-mini" to TEXT_AND_IMAGE_IN,
        "gpt-4-turbo" to TEXT_AND_IMAGE_IN,
        "gpt-4.1" to TEXT_AND_IMAGE_IN,
        "gpt-4.5" to TEXT_AND_IMAGE_IN,
        "o1-mini" to TEXT_ONLY,
        "o1-preview" to TEXT_ONLY,
        "o1" to TEXT_AND_IMAGE_IN,
        "o3-mini" to TEXT_ONLY,
        "o3" to TEXT_AND_IMAGE_IN,
        "o4-mini" to TEXT_AND_IMAGE_IN,

        // NVIDIA NIM / Nemotron family
        "nvidia/nemotron-3.5-super-vl-120b-a12b" to TEXT_AND_IMAGE_IN,
        "nvidia/nemotron-3.5-super-vl:free" to TEXT_AND_IMAGE_IN,
        "nvidia/nemotron-3.5-lightning:free" to TEXT_ONLY,
        "nvidia/llama-3.1-nemotron-70b-instruct" to TEXT_ONLY,
        "meta/llama-3.3-70b-instruct" to TEXT_ONLY,
        "meta/llama-3.1-70b-instruct" to TEXT_ONLY,
        "meta/llama-3.1-8b-instruct" to TEXT_ONLY,
        "meta/llama-3.1-405b-instruct" to TEXT_ONLY,

        // Known text-only coding/reasoning models
        "cohere/north-mini-code:free" to TEXT_ONLY,
        "deepseek-r1" to TEXT_ONLY,
        "deepseek-chat" to TEXT_ONLY,
        "deepseek-reasoner" to TEXT_ONLY,
        "deepseek-v3" to TEXT_ONLY,
        "qwen-2.5-coder" to TEXT_ONLY,
        "qwen2.5-coder" to TEXT_ONLY,
        "codestral-latest" to TEXT_ONLY
    )

    fun recordReportedModalities(modelId: String, modalities: ModelModalities) {
        val cleanId = modelId.trim().lowercase()
        if (cleanId.isNotEmpty() && modalities.input.isNotEmpty()) {
            reportedModalitiesCache[cleanId] = modalities
        }
    }

    internal fun clearReportedModalitiesCache() {
        reportedModalitiesCache.clear()
    }

    /**
     * Parses input/output modalities from an OpenRouter/Kilo/OpenAI-compatible `/models` entry.
     * Supports:
     * - `architecture.input_modalities` / `architecture.output_modalities` arrays
     * - top-level `input_modalities` / `output_modalities` arrays
     * - `architecture.modality` shorthand string (e.g. `"text+image->text"`)
     */
    fun parseModalitiesFromJson(obj: JsonObject): ModelModalities? {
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

        val modalityStr = arch?.get("modality")?.jsonPrimitive?.contentOrNull?.trim()
            ?: obj["modality"]?.jsonPrimitive?.contentOrNull?.trim()
        if (!modalityStr.isNullOrBlank() && modalityStr.contains("->")) {
            val (inPart, outPart) = modalityStr.split("->", limit = 2)
            val inputs = parseModalityTokenList(inPart).ifEmpty { setOf(Modality.TEXT) }
            val outputs = parseModalityTokenList(outPart).ifEmpty { setOf(Modality.TEXT) }
            return ModelModalities(input = inputs, output = outputs)
        }

        return null
    }

    /**
     * Resolves input/output modalities using the priority chain:
     * 1. Explicit provider-reported metadata
     * 2. Cached provider-reported metadata from prior `/models` calls
     * 3. Static catalog table (exact match, then longest key match)
     * 4. Model family pattern heuristics
     * 5. Conservative fallback: TEXT -> TEXT
     */
    fun resolveModalities(
        modelId: String,
        providerReported: ModelModalities? = null
    ): ModelModalities {
        if (providerReported != null && providerReported.input.isNotEmpty()) {
            return providerReported
        }

        val cleanId = modelId.trim().lowercase()
        if (cleanId.isBlank()) return DEFAULT_MODALITIES

        reportedModalitiesCache[cleanId]?.let { return it }

        STATIC_MODALITIES[cleanId]?.let { return it }
        var bestMatch: ModelModalities? = null
        var bestLen = -1
        for ((key, mods) in STATIC_MODALITIES) {
            if (key.length > bestLen && (cleanId.endsWith(key) || cleanId.contains(key))) {
                bestMatch = mods
                bestLen = key.length
            }
        }
        if (bestMatch != null) return bestMatch

        return when {
            cleanId.contains("whisper") -> AUDIO_IN_TEXT_OUT
            cleanId.contains("tts") -> TEXT_IN_AUDIO_OUT
            cleanId.contains("dall-e") || cleanId.contains("gpt-image") ||
                cleanId.contains("imagen") || cleanId.contains("flux") -> TEXT_IN_IMAGE_OUT
            cleanId.contains("audio-preview") || cleanId.contains("realtime") -> TEXT_AUDIO_DUPLEX
            cleanId.contains("gemini") && !cleanId.contains("embedding") -> GEMINI_MULTIMODAL
            cleanId.contains("claude-3") || cleanId.contains("claude-4") ||
                cleanId.contains("claude-sonnet") || cleanId.contains("claude-opus") ||
                cleanId.contains("claude-haiku") -> TEXT_AND_IMAGE_IN
            cleanId.contains("gpt-4o") || cleanId.contains("gpt-4.1") ||
                cleanId.contains("gpt-4.5") || cleanId.contains("gpt-4-turbo") ||
                cleanId.contains("gpt-5") || cleanId.contains("o4-") -> TEXT_AND_IMAGE_IN
            cleanId.contains("-vl") || cleanId.contains("_vl") ||
                cleanId.contains("vision") || cleanId.contains("llava") ||
                cleanId.contains("pixtral") || cleanId.contains("internvl") ||
                cleanId.contains("minicpm-v") || cleanId.contains("gemma-3") -> TEXT_AND_IMAGE_IN
            else -> DEFAULT_MODALITIES
        }
    }

    private fun parseModalityArray(array: JsonArray): Set<Modality> =
        array.mapNotNull { el ->
            el.jsonPrimitive.contentOrNull?.let(::tokenToModality)
        }.toSet()

    private fun parseModalityTokenList(raw: String): Set<Modality> =
        raw.split('+', ',', ' ')
            .mapNotNull { tokenToModality(it) }
            .toSet()

    private fun tokenToModality(raw: String): Modality? = when (raw.trim().lowercase()) {
        "text" -> Modality.TEXT
        "image", "vision" -> Modality.IMAGE
        "audio", "speech" -> Modality.AUDIO
        "video" -> Modality.VIDEO
        "file", "pdf", "document" -> Modality.FILE
        else -> null
    }
}
