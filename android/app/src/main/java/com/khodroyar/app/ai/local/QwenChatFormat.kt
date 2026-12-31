package com.khodroyar.app.ai.local

import com.khodroyar.app.ai.FunctionMessage
import com.khodroyar.app.ai.NativeJson
import com.khodroyar.app.ai.ParamType
import com.khodroyar.app.ai.PersianAgentLimits
import com.khodroyar.app.ai.ToolSpec
import org.json.JSONArray
import org.json.JSONObject

/**
 * 7.2.0 — Qwen3 chat format (ChatML + Hermes-style `<tool_call>` blocks, the format Qwen3-VL-Instruct was trained on)
 * for the provider-neutral [FunctionMessage]s of [com.khodroyar.app.ai.PersianToolAgent], plus the strict parser of the
 * model's reply. Pure Kotlin (unit-tested); nothing here touches the model or Android.
 */
object QwenChatFormat {
    const val TOOL_OPEN = "<tool_call>"
    const val TOOL_CLOSE = "</tool_call>"

    data class ParsedCall(val name: String, val arguments: String)
    data class Parsed(val content: String, val calls: List<ParsedCall>, val malformed: Int)

    fun toolJson(spec: ToolSpec): JSONObject {
        val properties = JSONObject()
        spec.params.distinctBy { it.name }.forEach { p ->
            val type = when (p.type) { ParamType.NUMBER -> "number"; ParamType.INT -> "integer"; else -> "string" }
            properties.put(p.name, JSONObject().put("type", type).apply {
                if (p.desc.isNotBlank()) put("description", p.desc.take(48))
                if (p.options.isNotEmpty()) put("enum", JSONArray(p.options))
                if (p.type == ParamType.DATE) put("format", "YYYY/MM/DD شمسی یا today")
            })
        }
        return JSONObject().put("type", "function").put("function", JSONObject().put("name", spec.name)
            .put("description", (if (spec.kind.name == "READ") "" else "[نیاز به تأیید کاربر] ") + spec.desc.take(90))
            .put("parameters", JSONObject().put("type", "object").put("properties", properties)
                .put("required", JSONArray(spec.params.filter { it.required }.map { it.name }.distinct()))))
    }

    fun systemBlock(system: String, tools: List<ToolSpec>): String = buildString {
        append("<|im_start|>system\n").append(system.trim())
        if (tools.isNotEmpty()) {
            append("\n\n# Tools\n\nYou may call one or more functions to assist with the user query.\n\n")
            append("You are provided with function signatures within <tools></tools> XML tags:\n<tools>")
            tools.forEach { append('\n').append(toolJson(it).toString()) }
            append("\n</tools>\n\nFor each function call, return a json object with function name and arguments within <tool_call></tool_call> XML tags:\n")
            append("<tool_call>\n{\"name\": <function-name>, \"arguments\": <args-json-object>}\n</tool_call>")
        }
        append("<|im_end|>\n")
    }

    /** Full prompt ending in an open assistant turn. [messages] may start with the agent's system message (ignored here). */
    fun render(system: String, tools: List<ToolSpec>, messages: List<FunctionMessage>): String = buildString {
        append(systemBlock(system, tools))
        var inToolBlock = false
        messages.filter { it.role != "system" }.forEach { m ->
            if (m.role == "tool") {
                if (!inToolBlock) { append("<|im_start|>user"); inToolBlock = true }
                append("\n<tool_response>\n").append(clean(m.content)).append("\n</tool_response>")
                return@forEach
            }
            if (inToolBlock) { append("<|im_end|>\n"); inToolBlock = false }
            when (m.role) {
                "assistant" -> {
                    append("<|im_start|>assistant\n").append(clean(m.content))
                    m.calls.forEach { c ->
                        if (m.content.isNotBlank() || c !== m.calls.first()) append('\n')
                        val args = runCatching { NativeJson.objectValue(c.arguments, PersianAgentLimits.ARGUMENT_CHARS).toString() }.getOrDefault("{}")
                        append(TOOL_OPEN).append("\n{\"name\": ").append(JSONObject.quote(c.name)).append(", \"arguments\": ").append(args).append("}\n").append(TOOL_CLOSE)
                    }
                    append("<|im_end|>\n")
                }
                else -> append("<|im_start|>user\n").append(clean(m.content)).append("<|im_end|>\n")
            }
        }
        if (inToolBlock) append("<|im_end|>\n")
        append("<|im_start|>assistant\n")
    }

    /** Chat-control tokens inside user/tool text must never become real control tokens of the prompt. */
    fun clean(text: String): String = text.replace("<|im_start|>", "<im_start>").replace("<|im_end|>", "<im_end>")
        .replace("<|endoftext|>", "").replace(TOOL_OPEN, "<tool-call>").replace(TOOL_CLOSE, "</tool-call>")
        .replace("<tool_response>", "<tool-response>").replace("</tool_response>", "</tool-response>")

    /** Text before any tool call (what the user may see while the reply is streaming). */
    fun visible(text: String): String = stripThink(text).substringBefore(TOOL_OPEN).replace("<|im_end|>", "").trim()

    private fun stripThink(text: String): String {
        var t = text
        while (true) {
            val a = t.indexOf("<think>"); if (a < 0) break
            val b = t.indexOf("</think>", a)
            t = if (b < 0) t.substring(0, a) else t.substring(0, a) + t.substring(b + "</think>".length)
        }
        return t
    }

    fun parse(raw: String): Parsed {
        val text = stripThink(raw).replace("<|im_end|>", "")
        val calls = mutableListOf<ParsedCall>()
        var malformed = 0
        val content = StringBuilder()
        var i = 0
        while (i < text.length) {
            val open = text.indexOf(TOOL_OPEN, i)
            if (open < 0) { content.append(text.substring(i)); break }
            content.append(text, i, open)
            val start = open + TOOL_OPEN.length
            val close = text.indexOf(TOOL_CLOSE, start)
            val body = if (close < 0) text.substring(start) else text.substring(start, close)
            val call = parseCall(body.trim())
            if (call == null || close < 0) malformed++ else calls += call
            i = if (close < 0) text.length else close + TOOL_CLOSE.length
        }
        return Parsed(content.toString().trim(), calls, malformed)
    }

    private fun parseCall(body: String): ParsedCall? = runCatching {
        val o = NativeJson.objectValue(body, PersianAgentLimits.ARGUMENT_CHARS + 512)
        val name = o.getString("name")
        require(Regex("[a-z_]{2,48}").matches(name))
        val args = when (val a = o.opt("arguments")) {
            null, JSONObject.NULL -> JSONObject()
            is JSONObject -> a
            is String -> NativeJson.objectValue(a, PersianAgentLimits.ARGUMENT_CHARS)
            else -> error("arguments")
        }
        require(o.keys().asSequence().all { it == "name" || it == "arguments" })
        ParsedCall(name, args.toString())
    }.getOrNull()
}
