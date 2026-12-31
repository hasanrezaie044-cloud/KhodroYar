package com.khodroyar.app.ai.local

import com.khodroyar.app.ai.AiErrorKind
import com.khodroyar.app.ai.FunctionCall
import com.khodroyar.app.ai.FunctionMessage
import com.khodroyar.app.ai.FunctionResult
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

/** The provider against a scripted session: no native library and no model file. */
class LocalQwenProviderTest {
    private class Fake(private val replies: List<String>, private val nCtxValue: Int = 3072, private val fail: LocalModelHost.Unavailable? = null,
        private val error: String = "") : QwenRuntime {
        val prompts = mutableListOf<String>(); val grammars = mutableListOf<String>(); val lazies = mutableListOf<Boolean>()
        var index = 0
        override suspend fun <T> session(block: suspend (QwenSession) -> T): T {
            fail?.let { throw it }
            return block(object : QwenSession {
                override val nCtx = nCtxValue
                override fun countTokens(text: String) = text.length / 2
                override fun generate(prompt: String, grammar: String, lazy: Boolean, maxTokens: Int, temperature: Float, onText: (String) -> Boolean): AgentEngine.Output {
                    prompts += prompt; grammars += grammar; lazies += lazy
                    val text = replies.getOrElse(index++) { "" }
                    onText(text)
                    return AgentEngine.Output(error.isEmpty(), error, text, 10, 0, 10, 1, 1, false)
                }
                override fun cancel() = Unit
            })
        }
    }
    private fun user(text: String) = listOf(FunctionMessage("system", "agent"), FunctionMessage("user", text))

    @Test fun greetingIsAnsweredWithoutToolsOrGrammar() = runBlocking {
        val fake = Fake(listOf("سلام! در خدمتم."))
        val r = LocalQwenProvider(fake).complete(user("سلام")) as FunctionResult.Reply
        assertEquals("سلام! در خدمتم.", r.message.content); assertTrue(r.message.calls.isEmpty())
        assertEquals("", fake.grammars.single()); assertFalse(fake.prompts.single().contains("<tools>"))
        assertEquals(QwenPrompts.MODEL_ID, r.model)
    }

    @Test fun dataQuestionForcesAGrammarConstrainedToolCall() = runBlocking {
        val fake = Fake(listOf("<tool_call>\n{\"name\": \"analyze_fuel\", \"arguments\": {}}\n</tool_call>"))
        val r = LocalQwenProvider(fake).complete(user("مصرف سوخت این ماه چقدر بوده؟")) as FunctionResult.Reply
        assertEquals("analyze_fuel", r.message.calls.single().name)
        assertTrue(r.message.calls.single().id.startsWith("qwen-"))
        assertTrue(fake.grammars.single().contains("c-analyze-fuel"))
        assertFalse("first reply must be a tool call", fake.lazies.single())
    }

    @Test fun afterToolResultsTheModelMayAnswerInFreeText() = runBlocking {
        val fake = Fake(listOf("مصرف شما ۸ لیتر در صد کیلومتر است."))
        val messages = user("مصرف سوخت این ماه چقدر بوده؟") + listOf(
            FunctionMessage("assistant", "", listOf(FunctionCall("qwen-1", "analyze_fuel", "{}"))),
            FunctionMessage("tool", "{\"ok\":true,\"text\":\"8\"}", toolCallId = "qwen-1"))
        val r = LocalQwenProvider(fake).complete(messages) as FunctionResult.Reply
        assertTrue(r.message.calls.isEmpty()); assertTrue(fake.lazies.single())
        assertTrue(fake.prompts.single().contains("<tool_response>"))
    }

    @Test fun onlyOneCallPerReplyIsPassedOn() = runBlocking {
        val call = "<tool_call>\n{\"name\": \"analyze_fuel\", \"arguments\": {}}\n</tool_call>"
        val r = LocalQwenProvider(Fake(listOf(call + call))).complete(user("مصرف سوخت چقدر بوده؟")) as FunctionResult.Reply
        assertEquals(1, r.message.calls.size)
    }

    @Test fun malformedCallIsReportedHonestlyAndNothingIsCalled() = runBlocking {
        val r = LocalQwenProvider(Fake(listOf("<tool_call>\n{\"name\": \"analyze_fuel\", \"arguments\": {\n</tool_call>")))
            .complete(user("مصرف سوخت چقدر بوده؟")) as FunctionResult.Reply
        assertTrue(r.message.calls.isEmpty()); assertTrue(r.message.content.contains("داده‌ای تغییر نکرده"))
    }

    @Test fun toolsSwitchedOffMeansNoToolsAreOffered() = runBlocking {
        val fake = Fake(listOf("بدون ابزار"))
        LocalQwenProvider(fake, toolsEnabled = { false }).complete(user("مصرف سوخت چقدر بوده؟"))
        assertEquals("", fake.grammars.single())
    }

    @Test fun missingModelAndLowMemoryBecomeClearFailures() = runBlocking {
        val missing = LocalQwenProvider(Fake(emptyList(), fail = LocalModelHost.Unavailable(LocalModelHost.Kind.NOT_DOWNLOADED, "مدل نیست")))
            .complete(user("سلام")) as FunctionResult.Failed
        assertEquals(AiErrorKind.NOT_CONFIGURED, missing.error.kind); assertEquals("مدل نیست", missing.error.message)
        val busy = LocalQwenProvider(Fake(emptyList(), fail = LocalModelHost.Unavailable(LocalModelHost.Kind.READER_BUSY, "گزارش‌خوان")))
            .complete(user("سلام")) as FunctionResult.Failed
        assertEquals(AiErrorKind.RATE_LIMITED, busy.error.kind)
        val oom = LocalQwenProvider(Fake(listOf(""), error = "out_of_memory")).complete(user("سلام")) as FunctionResult.Failed
        assertTrue(oom.error.message.contains("حافظه"))
    }

    @Test fun tooLongConversationAsksForANewChatInsteadOfOverflowing() = runBlocking {
        val r = LocalQwenProvider(Fake(listOf("x"), nCtxValue = 300)).complete(user("سلام " + "خیلی ".repeat(400))) as FunctionResult.Failed
        assertTrue(r.error.message.contains("گفتگوی جدید"))
    }

    @Test fun olderTurnsAreDroppedFirstToFitTheContext() {
        val fake = Fake(emptyList(), nCtxValue = 1400)
        val old = (1..20).flatMap { listOf(FunctionMessage("user", "پیام قدیمی $it " + "الف".repeat(60)), FunctionMessage("assistant", "پاسخ $it")) }
        val prompt = runBlocking { fake.session { s -> LocalQwenProvider(fake).fit(s, "sys", emptyList(), old + FunctionMessage("user", "پرسش تازه"), 192) } }
        assertNotNull(prompt)
        assertTrue(prompt!!.contains("پرسش تازه")); assertFalse(prompt.contains("پیام قدیمی 1 "))
    }
}
