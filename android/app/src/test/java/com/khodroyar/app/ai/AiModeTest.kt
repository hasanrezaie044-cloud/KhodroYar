package com.khodroyar.app.ai

import org.junit.Assert.*
import org.junit.Test

class AiModeTest {
    @Test fun onlyTheTwoOnDeviceModesExist() {
        assertEquals(listOf("LOCAL", "QWEN"), AiMode.entries.map { it.name })
    }

    @Test fun retiredOnlineModesReadBackAsTheInternalAssistantNeverAsANetworkProvider() {
        for (old in listOf("OPENROUTER", "GROQ", "ONLINE", "GAPGPT_DIRECT", "GEMINI", "CLOUDFLARE")) assertEquals(old, AiMode.LOCAL, AiMode.fromStored(old, AiMode.QWEN))
        assertEquals(AiMode.LOCAL, AiMode.fromStored("SOMETHING_NEW", AiMode.QWEN))
    }

    @Test fun storedOnDeviceModesAndMissingValuesAreKept() {
        assertEquals(AiMode.QWEN, AiMode.fromStored("QWEN", AiMode.LOCAL))
        assertEquals(AiMode.LOCAL, AiMode.fromStored("LOCAL", AiMode.QWEN))
        assertEquals(AiMode.QWEN, AiMode.fromStored(null, AiMode.QWEN))
        assertEquals(AiMode.QWEN, AiMode.fromStored("", AiMode.QWEN))
    }

    @Test fun purgeListsCoverEveryRetiredCredentialStore() {
        assertTrue(RetiredAiCredentials.CREDENTIAL_FILES.containsAll(listOf("khodroyar_openrouter_credentials", "khodroyar_provider_credentials", "khodroyar_fastocr_credentials")))
        assertTrue(RetiredAiCredentials.STATE_FILES.containsAll(listOf("khodroyar_ai_models", "khodroyar_ai_usage")))
        assertTrue(AiSettingsStore.RETIRED_KEYS.containsAll(listOf("openrouter_consented_v2", "openrouter_model", "provider_consented_v4")))
    }

    @Test fun credentialErrorsAreNeverRetried() {
        assertTrue(AiErrorKind.UNAUTHORIZED in ProviderFailurePolicy.NEVER_RETRY)
    }
}
