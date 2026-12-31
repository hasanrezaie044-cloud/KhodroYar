package com.khodroyar.app.ai

/** One message sent to the model. [role] is "system", "user" or "assistant". */
data class AiMessage(val role: String, val content: String)

/**
 * 7.2.0: exactly two assistant systems, both fully on the device:
 *  - [QWEN]  the main offline intelligence (Qwen3-VL-2B, the reader's own downloaded model, text only);
 *  - [LOCAL] the internal rule-based command assistant (no model, always available).
 * The online providers (OpenRouter, Groq) were removed. Every value written by an older version for an online or
 * retired connection reads back as [LOCAL]: nothing can silently start a model download or a network connection.
 */
enum class AiMode {
    LOCAL, QWEN;

    companion object {
        val RETIRED = setOf("OPENROUTER", "GROQ", "ONLINE", "GAPGPT_DIRECT", "GEMINI", "CLOUDFLARE", "CEREBRAS", "HUGGING_FACE", "AVALAI", "CLAUDE", "FIREWORKS", "GPT")
        fun fromStored(raw: String?, absent: AiMode): AiMode = when {
            raw.isNullOrBlank() -> absent
            raw in RETIRED -> LOCAL
            else -> entries.firstOrNull { it.name == raw } ?: LOCAL
        }
    }
}

enum class AiErrorKind {
    OFFLINE, TIMEOUT, NOT_CONFIGURED, DISABLED, BAD_REQUEST, UNAUTHORIZED,
    CREDIT_EXHAUSTED, RATE_LIMITED, NOT_FOUND, SERVER, UNKNOWN, MODEL_INVALID, GUARDRAIL_REJECTED,
}

sealed interface AiResult {
    data class Success(val content: String, val model: String) : AiResult
    data class Failure(
        val kind: AiErrorKind,
        val message: String,
        val retryAfterSec: Int? = null,
    ) : AiResult
}

/** A message in the visible chat. */
enum class ChatRole { USER, ASSISTANT, RESULT, ERROR }

data class ChatEntry(
    val id: String,
    val role: ChatRole,
    val text: String,
    val createdAt: Long,
    val image: ChatImageRef? = null,
)

data class Conversation(
    val id: String,
    val title: String,
    val createdAt: Long,
    val updatedAt: Long,
    val messages: List<ChatEntry>,
    val mode: AiMode = AiMode.LOCAL,
    /** Legacy (online-provider) histories carry a scope and are shown read-only; they are never sent to a model. */
    val accountScope: String = "",
    /** Earlier visible messages belong to a different assistant/connection and are never sent implicitly. */
    val contextStart: Int = 0,
)

/** Record-summary minimisation only, never a chat/input/output/token usage allowance. */
object AiLimits { const val MAX_TOOL_RESULT_CHARS = 3000 }
