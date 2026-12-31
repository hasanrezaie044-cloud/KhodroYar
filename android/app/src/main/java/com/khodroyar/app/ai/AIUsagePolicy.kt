package com.khodroyar.app.ai

/** Legacy preference fields remain readable. Usage ceilings are not enforced; history/tools preferences still apply. */
data class AIUsageLimits(
    val inputTokens: Int = 12000, val outputTokens: Int = 512,
    val requestsPerTurn: Int = 5, val requestsPerDay: Int = 40, val tokensPerDay: Int = 80000,
    val historyMessages: Int = 4, val historyChars: Int = 2400,
    val toolsEnabled: Boolean = true, val saveHistory: Boolean = true,
) {
    // Compatibility with old preferences/exports only. None of these numeric fields is an allowance.
    fun bounded() = this
}

/** Failures that must never be retried automatically (kept for the agent's retry rule; offline models rarely raise them). */
object ProviderFailurePolicy {
    val NEVER_RETRY = setOf(AiErrorKind.UNAUTHORIZED, AiErrorKind.CREDIT_EXHAUSTED, AiErrorKind.GUARDRAIL_REJECTED)
}
