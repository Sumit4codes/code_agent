package com.koda.dev.core.ai

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelCatalogResolverTest {

    @After
    fun tearDown() {
        ModelCatalogResolver.clearReportedModalitiesCache()
    }

    @Test
    fun userOverrideTakesHighestPriority() {
        val limit = ModelCatalogResolver.resolveContextLimit(
            modelId = "gemini-2.0-flash",
            providerReportedWindow = 1_000_000,
            userOverride = 32_000
        )
        assertEquals(32_000, limit)
    }

    @Test
    fun providerReportedWindowTakesPrecedenceOverStaticCatalog() {
        val limit = ModelCatalogResolver.resolveContextLimit(
            modelId = "gpt-4o",
            providerReportedWindow = 65_536
        )
        assertEquals(65_536, limit)
    }

    @Test
    fun staticCatalogResolvesStandardModels() {
        assertEquals(2_000_000, ModelCatalogResolver.resolveContextLimit("gemini-2.0-pro"))
        assertEquals(1_000_000, ModelCatalogResolver.resolveContextLimit("gemini-2.0-flash"))
        assertEquals(200_000, ModelCatalogResolver.resolveContextLimit("claude-3-7-sonnet"))
        assertEquals(200_000, ModelCatalogResolver.resolveContextLimit("claude-3-5-sonnet"))
        assertEquals(128_000, ModelCatalogResolver.resolveContextLimit("gpt-4o"))
        assertEquals(200_000, ModelCatalogResolver.resolveContextLimit("o1"))
        assertEquals(128_000, ModelCatalogResolver.resolveContextLimit("nvidia/nemotron-3.5-super-vl-120b-a12b"))
        assertEquals(128_000, ModelCatalogResolver.resolveContextLimit("deepseek-r1"))
        assertEquals(256_000, ModelCatalogResolver.resolveContextLimit("kilo-auto/free"))
        assertEquals(1_000_000, ModelCatalogResolver.resolveContextLimit("nvidia/nemotron-3.5-super-vl:free"))
        assertEquals(256_000, ModelCatalogResolver.resolveContextLimit("cohere/north-mini-code:free"))
        assertEquals(200_000, ModelCatalogResolver.resolveContextLimit("openrouter/free"))
    }

    @Test
    fun familyPatternMatchingHandlesVariants() {
        assertEquals(1_000_000, ModelCatalogResolver.resolveContextLimit("custom/my-gemini-model-v2"))
        assertEquals(200_000, ModelCatalogResolver.resolveContextLimit("anthropic/claude-something-new"))
        assertEquals(128_000, ModelCatalogResolver.resolveContextLimit("my-llama-3.3-fine-tune"))
        assertEquals(32_768, ModelCatalogResolver.resolveContextLimit("local/phi-4-mini"))
        assertEquals(128_000, ModelCatalogResolver.resolveContextLimit("unknown-xyz-vendor-model"))
    }

    @Test
    fun parsesArchitectureInputAndOutputModalityArrays() {
        val obj = Json.parseToJsonElement(
            """{"id":"test/mm","architecture":{"input_modalities":["text","image","audio"],"output_modalities":["text","audio"]}}"""
        ).jsonObject

        val parsed = ModelCatalogResolver.parseModalitiesFromJson(obj)
        assertNotNull(parsed)
        assertEquals(setOf(Modality.TEXT, Modality.IMAGE, Modality.AUDIO), parsed!!.input)
        assertEquals(setOf(Modality.TEXT, Modality.AUDIO), parsed.output)
        assertTrue(parsed.supportsVisionInput)
        assertTrue(parsed.supportsAudioInput)
        assertTrue(parsed.supportsAudioOutput)
        assertFalse(parsed.supportsImageOutput)
    }

    @Test
    fun parsesArchitectureModalityShorthandString() {
        val obj = Json.parseToJsonElement(
            """{"id":"test/sh","architecture":{"modality":"text+image->text"}}"""
        ).jsonObject

        val parsed = ModelCatalogResolver.parseModalitiesFromJson(obj)
        assertNotNull(parsed)
        assertEquals(setOf(Modality.TEXT, Modality.IMAGE), parsed!!.input)
        assertEquals(setOf(Modality.TEXT), parsed.output)
        assertTrue(parsed.supportsVisionInput)
    }

    @Test
    fun returnsNullWhenJsonHasNoModalityMetadata() {
        val obj = Json.parseToJsonElement("""{"id":"gpt-4o","object":"model"}""").jsonObject
        assertNull(ModelCatalogResolver.parseModalitiesFromJson(obj))
    }

    @Test
    fun cachedProviderModalitiesOverrideStaticCatalogAndHeuristics() {
        ModelCatalogResolver.recordReportedModalities(
            "deepseek-r1",
            ModelModalities(setOf(Modality.TEXT, Modality.IMAGE), setOf(Modality.TEXT))
        )
        val resolved = ModelCatalogResolver.resolveModalities("deepseek-r1")
        assertTrue(resolved.supportsVisionInput)
    }

    @Test
    fun staticCatalogAndLongestMatchResolveAccurateModalities() {
        assertTrue(ModelCatalogResolver.resolveModalities("gemini-2.5-flash").supportsAudioInput)
        assertTrue(ModelCatalogResolver.resolveModalities("gemini-2.5-flash").supportsVisionInput)
        assertTrue(ModelCatalogResolver.resolveModalities("claude-3-5-sonnet").supportsVisionInput)
        assertTrue(ModelCatalogResolver.resolveModalities("gpt-4o").supportsVisionInput)
        assertTrue(ModelCatalogResolver.resolveModalities("gpt-4o-audio-preview").supportsAudioOutput)
        assertFalse(ModelCatalogResolver.resolveModalities("o1-mini").supportsVisionInput)
        assertTrue(ModelCatalogResolver.resolveModalities("o1").supportsVisionInput)
        assertFalse(ModelCatalogResolver.resolveModalities("deepseek-r1").supportsVisionInput)
        assertFalse(ModelCatalogResolver.resolveModalities("cohere/north-mini-code:free").supportsVisionInput)
        assertTrue(ModelCatalogResolver.resolveModalities("nvidia/nemotron-3.5-super-vl:free").supportsVisionInput)
    }

    @Test
    fun familyHeuristicsAndConservativeFallbackWork() {
        assertTrue(ModelCatalogResolver.resolveModalities("acme/whisper-large-v3").supportsAudioInput)
        assertTrue(ModelCatalogResolver.resolveModalities("openai/tts-1").supportsAudioOutput)
        assertTrue(ModelCatalogResolver.resolveModalities("openai/dall-e-3").supportsImageOutput)
        assertTrue(ModelCatalogResolver.resolveModalities("qwen/qwen2.5-vl-72b").supportsVisionInput)
        assertTrue(ModelCatalogResolver.resolveModalities("meta/llama-3.2-11b-vision-instruct").supportsVisionInput)
        assertFalse(ModelCatalogResolver.resolveModalities("acme/unknown-chat-model").supportsVisionInput)
        assertEquals(
            setOf(Modality.TEXT),
            ModelCatalogResolver.resolveModalities("acme/unknown-chat-model").input
        )
    }
}
