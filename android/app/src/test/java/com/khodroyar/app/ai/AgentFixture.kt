package com.khodroyar.app.ai

/** Synthetic provider-neutral fixtures for agent tests; not evidence of real model quality. */
internal object AgentFixture {
    /** Model label attached to scripted replies (the offline provider's id). */
    const val FREE = com.khodroyar.app.ai.local.QwenPrompts.MODEL_ID
    /** A credential-shaped secret that must never be stored, shown or backed up (redaction tests). */
    val key get() = "sk-or-v1-" + "a".repeat(64)
    fun call(name: String, args: String = "{}", id: String = "call_1") = FunctionCall(id, name, args)
}
