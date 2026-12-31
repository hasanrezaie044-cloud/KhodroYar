package com.khodroyar.app.ai.local

import com.khodroyar.app.ai.AgentToolRegistry
import com.khodroyar.app.ai.ParamType
import com.khodroyar.app.ai.ToolKind
import com.khodroyar.app.ai.ToolParam
import com.khodroyar.app.ai.ToolSpec
import org.junit.Assert.*
import org.junit.Test

class ToolGrammarTest {
    private val expense = ToolSpec("add_expense", ToolKind.WRITE, "", listOf(
        ToolParam("amount", ParamType.NUMBER, true), ToolParam("title", ParamType.TEXT, true), ToolParam("date", ParamType.DATE),
        ToolParam("category", ParamType.ENUM, options = listOf("coffee", "food"))))
    private val month = ToolSpec("get_monthly_report", ToolKind.READ, "", listOf(ToolParam("year", ParamType.INT), ToolParam("month", ParamType.INT)))

    private fun rules(g: String) = g.lines().filter { it.contains(" ::= ") }.associate { it.substringBefore(" ::= ") to it.substringAfter(" ::= ") }

    @Test fun grammarOffersOnlyTheGivenToolsAndEveryReferencedRuleIsDefined() {
        val g = ToolGrammar.build(listOf(expense, month, ToolSpec("get_totals", ToolKind.READ, "")))
        val r = rules(g)
        assertEquals("c-add-expense | c-get-monthly-report | c-get-totals", r["call"])
        assertTrue(r.getValue("root").startsWith("\"<tool_call>\\n{\\\"name\\\": \""))
        assertEquals("\"{}\"", r["a-get-totals"])
        // Every identifier used on a right-hand side (outside literals and character classes) has a rule.
        r.values.forEach { rhs ->
            val bare = rhs.replace(Regex("\\[[^\\]]*]"), " ").replace(Regex("\"(\\\\.|[^\"\\\\])*\""), " ")
            Regex("[a-z][a-z0-9-]*").findAll(bare).map { it.value }.forEach { ref -> assertTrue("undefined rule $ref", ref in r) }
        }
    }

    @Test fun requiredParametersComeFirstAndEnumsAreClosedSets() {
        val r = rules(ToolGrammar.build(listOf(expense, ToolSpec("delete_fuel", ToolKind.DELETE, "", listOf(ToolParam("id", ParamType.ID, true))))))
        val body = r.getValue("a-add-expense")
        assertTrue(body.indexOf("amount") < body.indexOf("title"))
        assertFalse("optional date must not be mandatory", body.contains("date\\\": \" date \", "))
        assertTrue(r.values.any { it.contains("(\"\\\"coffee\\\"\" | \"\\\"food\\\"\")") })
        assertTrue(r.getValue("text").contains("{1,${ToolGrammar.TEXT_MAX}}"))
        assertTrue(r.getValue("rid").contains("{4,40}"))
    }

    @Test fun allOptionalToolMayBeCalledWithNoArguments() {
        val body = rules(ToolGrammar.build(listOf(month))).getValue("a-get-monthly-report")
        assertTrue(body.startsWith("\"{\" (") && body.endsWith(")? \"}\""))
    }

    @Test fun literalsEscapeQuotesBackslashesAndNewlines() {
        assertEquals("\"a\\\"b\\\\c\\nd\"", ToolGrammar.lit("a\"b\\c\nd"))
    }

    @Test fun everyRegisteredToolProducesAGrammar() {
        AgentToolRegistry.tools.forEach { tool -> assertTrue(tool.name, ToolGrammar.build(listOf(tool)).contains("c-" + tool.name.replace('_', '-'))) }
    }
}
