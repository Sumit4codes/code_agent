package com.koda.dev.core.model

import com.koda.dev.core.model.ProviderType
import kotlinx.serialization.Serializable

@Serializable
data class PopularProvider(
    val id: String,
    val name: String,
    val providerType: ProviderType,
    val defaultBaseUrl: String,
    val defaultModel: String,
    val fallbackModels: List<String>,
    val apiKeyPlaceholder: String,
    val apiKeyHelpUrl: String? = null,
    val description: String,
    val isCustom: Boolean = false
)

object PopularProviders {
    val KILO_FREE = PopularProvider(
        id = "kilo_free",
        name = "Kilo (Free)",
        providerType = ProviderType.OPENAI_COMPATIBLE,
        defaultBaseUrl = "https://api.kilo.ai/api/gateway",
        defaultModel = "kilo-auto/free",
        fallbackModels = listOf(
            "kilo-auto/free",
            "nvidia/nemotron-3.5-super-vl:free",
            "nvidia/nemotron-3.5-lightning:free",
            "cohere/north-mini-code:free",
            "openrouter/free"
        ),
        apiKeyPlaceholder = "Not required (Keyless Kilo Gateway)",
        apiKeyHelpUrl = "https://kilo.ai",
        description = "Free out-of-the-box coding models via Kilo open gateway (~200 req/hr per IP)"
    )

    // Backward-compatible alias for existing saved configurations
    val COMMUNITY_FREE = KILO_FREE

    val ANTIROUTE = PopularProvider(
        id = "antiroute",
        name = "Antiroute Tunnel",
        providerType = ProviderType.ANTIROUTE,
        defaultBaseUrl = "https://tunnel.pinggy.io/v1",
        defaultModel = "gemini-3.8-flash-high",
        fallbackModels = listOf(
            "gemini-3.8-flash-high",
            "gemini-2.5-pro",
            "gemini-2.5-flash",
            "claude-3-5-sonnet-20241022",
            "deepseek-chat"
        ),
        apiKeyPlaceholder = "sk-antigravity-claude",
        apiKeyHelpUrl = null,
        description = "Antiroute secure tunnel proxy connecting mobile apps to Gemini & Claude"
    )

    val OPENAI = PopularProvider(
        id = "openai",
        name = "OpenAI",
        providerType = ProviderType.OPENAI_COMPATIBLE,
        defaultBaseUrl = "https://api.openai.com/v1",
        defaultModel = "gpt-4o",
        fallbackModels = listOf("gpt-4o", "gpt-4o-mini", "o3-mini", "o1", "gpt-4-turbo"),
        apiKeyPlaceholder = "sk-proj-...",
        apiKeyHelpUrl = "https://platform.openai.com/api-keys",
        description = "Official OpenAI GPT-4o, GPT-4o-mini, and o-series reasoning models"
    )

    val ANTHROPIC = PopularProvider(
        id = "anthropic",
        name = "Anthropic",
        providerType = ProviderType.ANTHROPIC,
        defaultBaseUrl = "https://api.anthropic.com/v1",
        defaultModel = "claude-3-7-sonnet-20250219",
        fallbackModels = listOf(
            "claude-3-7-sonnet-20250219",
            "claude-3-5-sonnet-20241022",
            "claude-3-5-haiku-20241022"
        ),
        apiKeyPlaceholder = "sk-ant-api03-...",
        apiKeyHelpUrl = "https://console.anthropic.com/settings/keys",
        description = "Direct Anthropic Claude 3.7 Sonnet & 3.5 Sonnet Messages API"
    )

    val OPENROUTER = PopularProvider(
        id = "openrouter",
        name = "OpenRouter",
        providerType = ProviderType.OPENAI_COMPATIBLE,
        defaultBaseUrl = "https://openrouter.ai/api/v1",
        defaultModel = "anthropic/claude-3.7-sonnet",
        fallbackModels = listOf(
            "anthropic/claude-3.7-sonnet",
            "deepseek/deepseek-r1",
            "deepseek/deepseek-chat",
            "meta-llama/llama-3.3-70b-instruct",
            "google/gemini-2.5-flash",
            "qwen/qwen-2.5-coder-32b-instruct"
        ),
        apiKeyPlaceholder = "sk-or-v1-...",
        apiKeyHelpUrl = "https://openrouter.ai/keys",
        description = "Universal API for 200+ models from Claude, OpenAI, Meta, and DeepSeek"
    )

    val DEEPSEEK = PopularProvider(
        id = "deepseek",
        name = "DeepSeek",
        providerType = ProviderType.OPENAI_COMPATIBLE,
        defaultBaseUrl = "https://api.deepseek.com/v1",
        defaultModel = "deepseek-chat",
        fallbackModels = listOf("deepseek-chat", "deepseek-reasoner"),
        apiKeyPlaceholder = "sk-...",
        apiKeyHelpUrl = "https://platform.deepseek.com/api_keys",
        description = "DeepSeek-V3 coding and DeepSeek-R1 reasoning models"
    )

    val GROQ = PopularProvider(
        id = "groq",
        name = "Groq",
        providerType = ProviderType.OPENAI_COMPATIBLE,
        defaultBaseUrl = "https://api.groq.com/openai/v1",
        defaultModel = "llama-3.3-70b-versatile",
        fallbackModels = listOf(
            "llama-3.3-70b-versatile",
            "llama-3.1-8b-instant",
            "qwen-2.5-coder-32b"
        ),
        apiKeyPlaceholder = "gsk_...",
        apiKeyHelpUrl = "https://console.groq.com/keys",
        description = "Ultra high-speed LPU inference for Llama 3.3 and Qwen Coder"
    )

    val GEMINI = PopularProvider(
        id = "gemini",
        name = "Google Gemini",
        providerType = ProviderType.OPENAI_COMPATIBLE,
        defaultBaseUrl = "https://generativelanguage.googleapis.com/v1beta/openai/",
        defaultModel = "gemini-2.5-flash",
        fallbackModels = listOf("gemini-2.5-flash", "gemini-2.5-pro", "gemini-2.0-flash"),
        apiKeyPlaceholder = "AIzaSy...",
        apiKeyHelpUrl = "https://aistudio.google.com/apikey",
        description = "Google AI Studio OpenAI endpoint for Gemini 2.5 Flash & Pro"
    )

    val OLLAMA = PopularProvider(
        id = "ollama",
        name = "Ollama (Local)",
        providerType = ProviderType.OPENAI_COMPATIBLE,
        defaultBaseUrl = "http://localhost:11434/v1",
        defaultModel = "qwen2.5-coder",
        fallbackModels = listOf("qwen2.5-coder", "llama3.2", "deepseek-r1", "codellama"),
        apiKeyPlaceholder = "Optional (leave blank for local)",
        apiKeyHelpUrl = "https://ollama.com",
        description = "Run open-weight models privately on local device or LAN"
    )

    val NVIDIA = PopularProvider(
        id = "nvidia",
        name = "NVIDIA NIM",
        providerType = ProviderType.NVIDIA_NIM,
        defaultBaseUrl = "https://integrate.api.nvidia.com/v1",
        defaultModel = "nvidia/nemotron-3-ultra-550b-a55b",
        fallbackModels = listOf(
            "nvidia/nemotron-3-ultra-550b-a55b",
            "nvidia/nemotron-3.5-super-vl-120b-a12b",
            "nvidia/nemotron-3.5-lightning-30b-a3b",
            "nvidia/nemotron-3.5-bolt-e4b",
            "meta/llama-3.3-70b-instruct",
            "meta/llama-3.1-70b-instruct",
            "meta/llama-3.1-8b-instruct",
            "deepseek-ai/deepseek-r1",
            "mistralai/mistral-large-2-instruct",
            "google/gemma-3-12b-it",
            "qwen/qwen-2.5-coder-32b-instruct"
        ),
        apiKeyPlaceholder = "nvapi-...",
        apiKeyHelpUrl = "https://build.nvidia.com/explore/discover",
        description = "NVIDIA NIM serverless inference: Nemotron 3 Ultra (1M ctx), Nemotron 3.5 Super VL, Nemotron 3.5 Lightning. Get API key at build.nvidia.com"
    )

    val CUSTOM = PopularProvider(
        id = "custom",
        name = "Custom Provider",
        providerType = ProviderType.OPENAI_COMPATIBLE,
        defaultBaseUrl = "http://localhost:8000/v1",
        defaultModel = "",
        fallbackModels = emptyList(),
        apiKeyPlaceholder = "API Key (if required)",
        apiKeyHelpUrl = null,
        description = "Connect to any OpenAI or Anthropic compatible API server",
        isCustom = true
    )

    val allPopular: List<PopularProvider> = listOf(
        KILO_FREE,
        ANTIROUTE,
        OPENROUTER,
        OPENAI,
        ANTHROPIC,
        DEEPSEEK,
        GROQ,
        GEMINI,
        NVIDIA,
        OLLAMA,
        CUSTOM
    )

    fun findById(id: String): PopularProvider? =
        if (id == "community_free") KILO_FREE
        else allPopular.firstOrNull { it.id == id }
}
