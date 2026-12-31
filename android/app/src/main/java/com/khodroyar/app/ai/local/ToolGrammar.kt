package com.khodroyar.app.ai.local

import com.khodroyar.app.ai.ParamType
import com.khodroyar.app.ai.ToolSpec

/**
 * 7.2.0 — GBNF grammar for ONE Qwen tool call, generated from the app's own [ToolSpec]s (the same registry
 * [com.khodroyar.app.ai.FunctionToolSchemas] validates against). With it llama.cpp can only produce
 *
 *     <tool_call>
 *     {"name": "<one of the offered tools>", "arguments": {<declared params, declared types>}}
 *     </tool_call>
 *
 * so a malformed call, an unknown tool or an undeclared parameter is impossible at token level. Ranges, dates in the
 * future, IDs that do not exist etc. are still checked by the app validator afterwards — the grammar is a first gate,
 * never the only one. Key order is fixed (required parameters first) and every optional parameter may be omitted.
 */
object ToolGrammar {
    const val TEXT_MAX = 80

    fun build(tools: List<ToolSpec>): String {
        require(tools.isNotEmpty())
        val rules = LinkedHashMap<String, String>()
        rules["root"] = lit("<tool_call>\n{\"name\": ") + " call " + lit("}\n</tool_call>")
        rules["call"] = tools.joinToString(" | ") { "c-" + id(it.name) }
        val shared = mutableSetOf<String>()
        tools.forEach { spec ->
            val c = "c-" + id(spec.name)
            rules[c] = lit("\"${spec.name}\", \"arguments\": ") + " a-" + id(spec.name)
            rules["a-" + id(spec.name)] = arguments(spec, rules, shared)
        }
        if ("text" in shared) {
            rules["text"] = "\"\\\"\" tchar{1,$TEXT_MAX} \"\\\"\""
            rules["tchar"] = "[^\"\\\\\\x00-\\x1f\\x7f] | \"\\\\\\\"\" | \"\\\\\\\\\""
        }
        if ("number" in shared) rules["number"] = "(\"0\" | [1-9] [0-9]{0,12}) (\".\" [0-9]{1,3})?"
        if ("int" in shared) rules["int"] = "\"-\"? (\"0\" | [1-9] [0-9]{0,8})"
        if ("date" in shared) rules["date"] = "\"\\\"\" ( \"1\" [34] [0-9] [0-9] \"/\" ( \"0\"? [1-9] | \"1\" [0-2] ) \"/\" ( \"0\"? [1-9] | [12] [0-9] | \"3\" [01] ) | \"today\" | \"yesterday\" ) \"\\\"\""
        if ("rid" in shared) rules["rid"] = "\"\\\"\" [A-Za-z0-9-]{4,40} \"\\\"\""
        return rules.entries.joinToString("\n") { (k, v) -> "$k ::= $v" } + "\n"
    }

    private fun arguments(spec: ToolSpec, rules: MutableMap<String, String>, shared: MutableSet<String>): String {
        val params = spec.params.distinctBy { it.name }.sortedBy { if (it.required) 0 else 1 }
        if (params.isEmpty()) return lit("{}")
        val kv = params.map { p ->
            val value = when (p.type) {
                ParamType.TEXT -> "text".also { shared += it }
                ParamType.NUMBER -> "number".also { shared += it }
                ParamType.INT -> "int".also { shared += it }
                ParamType.DATE -> "date".also { shared += it }
                ParamType.ID -> "rid".also { shared += it }
                ParamType.ENUM -> "(" + p.options.joinToString(" | ") { lit("\"$it\"") } + ")"
            }
            lit("\"${p.name}\": ") + " " + value
        }
        val required = params.count { it.required }
        val base = "a-" + id(spec.name)
        // tail_k = optional ", kv_k" followed by tail_{k+1}
        for (k in params.indices.reversed()) {
            if (k < required) continue
            val next = if (k + 1 < params.size) " $base-t${k + 1}" else ""
            rules["$base-t$k"] = "( " + lit(", ") + " " + kv[k] + " )?" + next
        }
        val tail = { k: Int -> if (k < params.size) " $base-t$k" else "" }
        val body = if (required > 0) {
            (0 until required).joinToString(" " + lit(", ") + " ") { kv[it] } + tail(required)
        } else {
            // No required parameter: either nothing, or the first present optional parameter followed by later ones.
            "(" + params.indices.joinToString(" | ") { k -> kv[k] + tail(k + 1) } + ")?"
        }
        return lit("{") + " " + body + " " + lit("}")
    }

    private fun id(name: String) = name.replace('_', '-')

    /** GBNF string literal. */
    fun lit(s: String): String = buildString {
        append('"')
        s.forEach { ch ->
            when (ch) {
                '"' -> append("\\\""); '\\' -> append("\\\\"); '\n' -> append("\\n"); else -> append(ch)
            }
        }
        append('"')
    }
}
