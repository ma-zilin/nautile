package io.github.mazilin.nautile.domain.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AiProviderModelsTest {

    @Test
    fun builtInProvidersIncludeDeepSeekOpenAiAnthropic() {
        assertNotNull(AiBuiltInProviders.byId("deepseek"))
        assertNotNull(AiBuiltInProviders.byId("openai"))
        assertNotNull(AiBuiltInProviders.byId("anthropic"))
        assertEquals(AiProviderProtocol.ANTHROPIC, AiBuiltInProviders.ANTHROPIC.protocol)
        assertEquals(AiProviderProtocol.OPENAI_COMPATIBLE, AiBuiltInProviders.DEEPSEEK.protocol)
    }

    @Test
    fun openAiEndpointNormalizesTrailingSlashAndPath() {
        assertEquals(
            "https://api.deepseek.com/chat/completions",
            AiProviderEndpoints.chatEndpoint(AiBuiltInProviders.DEEPSEEK),
        )
        assertEquals(
            "https://api.openai.com/v1/chat/completions",
            AiProviderEndpoints.chatEndpoint(AiProviderProtocol.OPENAI_COMPATIBLE, "https://api.openai.com/v1/"),
        )
        assertEquals(
            "https://custom.example/v1/chat/completions",
            AiProviderEndpoints.chatEndpoint(AiProviderProtocol.OPENAI_COMPATIBLE, "https://custom.example/v1/chat/completions"),
        )
    }

    @Test
    fun anthropicEndpointNormalizesVariants() {
        assertEquals(
            "https://api.anthropic.com/v1/messages",
            AiProviderEndpoints.chatEndpoint(AiProviderProtocol.ANTHROPIC, "https://api.anthropic.com"),
        )
        assertEquals(
            "https://proxy.example/v1/messages",
            AiProviderEndpoints.chatEndpoint(AiProviderProtocol.ANTHROPIC, "https://proxy.example/v1/"),
        )
        assertEquals(
            "https://proxy.example/v1/messages",
            AiProviderEndpoints.chatEndpoint(AiProviderProtocol.ANTHROPIC, "https://proxy.example/v1/messages"),
        )
    }

    @Test
    fun secretKeyPreservesDeepSeekLegacyNameAndSanitizesOthers() {
        assertEquals(
            AiSecretKeys.DEEPSEEK_API_KEY,
            AiSecretKeys.providerApiKey(AiBuiltInProviders.DEEPSEEK_ID),
        )
        assertEquals(
            "ai_provider_openai_api_key",
            AiSecretKeys.providerApiKey("openai"),
        )
        assertEquals(
            "ai_provider_custom_my_proxy_api_key",
            AiSecretKeys.providerApiKey("custom/my proxy"),
        )
    }

    @Test
    fun baseUrlValidationAcceptsHttpAndHttpsOnly() {
        assertTrue(AiProviderEndpoints.isValidBaseUrl("https://api.openai.com/v1"))
        assertTrue(AiProviderEndpoints.isValidBaseUrl("http://127.0.0.1:11434/v1"))
        assertFalse(AiProviderEndpoints.isValidBaseUrl(""))
        assertFalse(AiProviderEndpoints.isValidBaseUrl("ftp://example.com"))
    }
}
