package com.khodroyar.app.ai

import android.content.Context

/**
 * Assistant preferences, in their own SharedPreferences file (not the main settings JSON or the database). The full
 * backup carries only these non-secret choices. 7.2.0: there are no provider keys, consent flags, model catalogues or
 * account scopes any more — both assistants run on the device.
 */
data class AiSettings(
    val enabled: Boolean = true,
    /** Fresh installs start with the offline Qwen intelligence; without its model the screen offers the download or the internal assistant. */
    val mode: AiMode = AiMode.QWEN,
    val usage: AIUsageLimits = AIUsageLimits(),
)

class AiSettingsStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun load(): AiSettings = AiSettings(
        enabled = prefs.getBoolean("enabled", true),
        mode = AiMode.fromStored(prefs.getString("mode", null), absent = AiMode.QWEN),
        usage = AIUsageLimits(toolsEnabled = prefs.getBoolean("tools_enabled", true), saveHistory = prefs.getBoolean("save_history", true)),
    )

    fun save(s: AiSettings) {
        prefs.edit()
            .putBoolean("enabled", s.enabled)
            .putString("mode", s.mode.name)
            .putBoolean("tools_enabled", s.usage.toolsEnabled).putBoolean("save_history", s.usage.saveHistory)
            .apply()
    }

    companion object {
        const val FILE = "khodroyar_ai"
        /** Keys written by 4.x–7.1.x for online providers; removed by [RetiredAiCredentials.purge]. */
        val RETIRED_KEYS = listOf(
            "provider_consented_v4", "openrouter_consented_v2", "openrouter_consented_v1", "openrouter_model", "model_selection_mode",
            "model_account_scope", "provider_models", "free_accounts", "account_terms", "use_region", "cloudflare_account",
            "model_fallback_opt_in", "input_limit", "output_limit", "turn_limit", "day_request_limit", "day_token_limit",
            "history_messages", "history_chars", "backend_url", "model", "client_token", "gapgpt_base_url", "gapgpt_model",
        )
    }
}

fun AiSettings.effectiveUsage(): AIUsageLimits = usage.bounded()
