package com.khodroyar.app.ai

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class AIToolExposureTest {
    @Test fun greetingOmitsAllToolsAndOrdinarySchemasAreFarSmallerThanTheWholeRegistry() {
        val greeting = listOf(FunctionMessage("user", "سلام!"))
        assertTrue(AIToolExposure.tools(greeting, true).isEmpty())
        val tools = AIToolExposure.tools(listOf(FunctionMessage("user", "وضعیت سرویس را بگو")), true)
        assertEquals(10, tools.size); assertTrue(tools.any { it.name == AIToolExposure.DISCOVER })
        // 7.2.0: the schemas are rendered for the on-device model (the online wire format was removed).
        val compact = com.khodroyar.app.ai.local.QwenChatFormat.render("", tools, emptyList()).toByteArray().size
        val full = com.khodroyar.app.ai.local.QwenChatFormat.render("", AgentToolRegistry.tools, emptyList()).toByteArray().size
        assertTrue("compact=$compact full=$full", compact < full / 3)
        assertTrue(AIToolExposure.tools(greeting, false).isEmpty())
    }
    @Test fun everyExistingToolRemainsDiscoverableWithBoundedSchemaPagesWithoutReadingData() {
        val discovered = mutableSetOf<String>()
        for (group in listOf("services", "finance", "vehicle", "reports", "automation", "memory", "other")) for (page in 1..10) {
            val call = FunctionCall("discover_${group}_$page", AIToolExposure.DISCOVER, """{"group":"$group","page":$page}""")
            val messages = listOf(FunctionMessage("user", "ابزار لازم را پیدا کن"), FunctionMessage("assistant", calls = listOf(call)))
            val schemas = AIToolExposure.tools(messages, true)
            // discovery + 9 always-on (incl. plan/mark/recall/search) + one 8-tool page
            assertTrue(schemas.size <= 18); discovered += schemas.map { it.name }
            assertTrue(AIToolExposure.discover(call).ok)
        }
        // 7.2.0: the hidden company comparison is not discoverable while its 5-tap switch is off (the JVM default).
        val expected = AgentToolRegistry.tools.map { it.name }.toSet() - AIToolExposure.COMPANY_TOOL
        assertTrue(discovered.containsAll(expected))
        assertEquals(expected, discovered - AIToolExposure.DISCOVER)
        assertFalse(AIToolExposure.COMPANY_TOOL in discovered)
    }
    @Test fun invalidDiscoveryNeverAccessesApplicationRecordsOrProducesDefinitionsForUnknownTools() {
        for (args in listOf("{}", """{"group":"private","page":1}""", """{"group":"finance","page":1.5}""", """{"group":"finance","page":0}""", """{"group":"finance","page":1,"sql":"secret"}""")) {
            assertFalse(AIToolExposure.discover(FunctionCall("bad", AIToolExposure.DISCOVER, args)).ok)
        }
    }
    private val runner = object : AgentToolRunner {
        override suspend fun execute(call: ValidatedCall): ToolOutcome = error("No tool may run")
        override fun describe(call: ValidatedCall) = error("No approval may be prepared")
        override suspend fun describeTarget(call: ValidatedCall): String? = null
    }
    @Test fun toolsDisabledAlsoRejectsUnsolicitedCallsWithoutAnotherInference() = runBlocking {
        var requests = 0
        val provider = object : FunctionCallingProvider {
            override suspend fun complete(messages: List<FunctionMessage>, onText: (String) -> Unit): FunctionResult {
                requests++; return FunctionResult.Reply(FunctionMessage("assistant", calls = listOf(FunctionCall("no", "get_today_expenses", "{}"))), "mock")
            }
        }
        val step = PersianToolAgent(provider, runner, { AIUsageLimits(toolsEnabled = false) }).start(listOf(ChatEntry("u", ChatRole.USER, "گزارش بده", 1)))
        assertTrue(step is AgentStep.Reply); assertEquals(1, requests)
    }
    @Test fun manualRetryAfterAuthenticationBillingQuotaOrPermissionDoesNotSendAnotherInference() = runBlocking {
        for (kind in ProviderFailurePolicy.NEVER_RETRY) {
            var requests = 0
            val provider = object : FunctionCallingProvider {
                override suspend fun complete(messages: List<FunctionMessage>, onText: (String) -> Unit): FunctionResult {
                    requests++; return FunctionResult.Failed(AiResult.Failure(kind, "mock"))
                }
            }
            val agent = PersianToolAgent(provider, runner)
            assertTrue(agent.start(listOf(ChatEntry("u", ChatRole.USER, "متن", 1))) is AgentStep.Failure)
            agent.retry(); assertEquals(1, requests)
        }
    }
    @Test fun retiredHistoryAllowanceDoesNotTruncateChatButGreetingStillOmitsPrivateContext() = runBlocking {
        val transcripts = mutableListOf<List<FunctionMessage>>()
        val provider = object : FunctionCallingProvider {
            override suspend fun complete(messages: List<FunctionMessage>, onText: (String) -> Unit): FunctionResult {
                transcripts += messages; return FunctionResult.Reply(FunctionMessage("assistant", "سلام"), "mock")
            }
        }
        val old = listOf(ChatEntry("old", ChatRole.USER, "PRIVATE-OLD-MESSAGE", 1), ChatEntry("a", ChatRole.ASSISTANT, "PRIVATE-OLD-REPLY", 2))
        val agent = PersianToolAgent(provider, runner, { AIUsageLimits(historyMessages = 0) })
        agent.start(old + ChatEntry("new", ChatRole.USER, "پیام جدید", 3))
        agent.start(old + ChatEntry("greet", ChatRole.USER, "سلام", 4))
        assertEquals(4, transcripts.first().size)
        assertTrue(transcripts.first().any { "PRIVATE-OLD-MESSAGE" in it.content })
        assertEquals(2, transcripts.last().size); assertTrue(transcripts.last().none { "PRIVATE-OLD" in it.content })
        val id = requireNotNull(transcripts.last().first().turnId)
        assertFalse(com.khodroyar.app.ai.local.QwenChatFormat.render(transcripts.last().first().content, emptyList(), transcripts.last().drop(1)).contains(id))
        assertTrue(transcripts.last().first().content.toByteArray().size < 500)
    }
}
