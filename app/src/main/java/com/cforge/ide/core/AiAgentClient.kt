package com.cforge.ide.core

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

data class AiSettings(
    val provider: String = "Gemini",
    val baseUrl: String = "https://generativelanguage.googleapis.com/v1beta/openai/chat/completions",
    val model: String = "gemini-2.5-flash",
    val apiKey: String = "",
    val mcpUrl: String = "",
    val mcpToken: String = ""
)

data class AgentChatMessage(
    val id: String,
    val role: String, // "user" | "assistant" | "tool" | "error"
    val content: String,
    val toolName: String? = null,
    val durationMs: Long? = null
)

/**
 * Multi-provider AI Coding Agent with live SSE token streaming, Ask vs Agent modes,
 * automatic IDE workspace context injection, and MCP tool calling.
 */
class AiAgentClient(context: Context) {
    private val prefs = context.getSharedPreferences("cforge_ai_prefs", Context.MODE_PRIVATE)

    fun loadSettings(): AiSettings = AiSettings(
        provider = prefs.getString("provider", "Gemini") ?: "Gemini",
        baseUrl = prefs.getString("base_url", "https://generativelanguage.googleapis.com/v1beta/openai/chat/completions")
            ?: "https://generativelanguage.googleapis.com/v1beta/openai/chat/completions",
        model = prefs.getString("model", "gemini-2.5-flash") ?: "gemini-2.5-flash",
        apiKey = prefs.getString("api_key", "") ?: "",
        mcpUrl = prefs.getString("mcp_url", "") ?: "",
        mcpToken = prefs.getString("mcp_token", "") ?: ""
    )

    fun saveSettings(s: AiSettings) {
        prefs.edit()
            .putString("provider", s.provider)
            .putString("base_url", s.baseUrl.trim())
            .putString("model", s.model.trim())
            .putString("api_key", s.apiKey.trim())
            .putString("mcp_url", s.mcpUrl.trim())
            .putString("mcp_token", s.mcpToken.trim())
            .apply()
    }

    fun isConfigured(s: AiSettings): Boolean {
        if (s.baseUrl.isBlank()) return false
        val isLocal = s.baseUrl.contains("127.0.0.1") || s.baseUrl.contains("localhost") ||
            s.baseUrl.contains("192.168.") || s.baseUrl.contains("10.")
        return isLocal || s.apiKey.isNotBlank()
    }

    suspend fun runAgentTurn(
        settings: AiSettings,
        userPrompt: String,
        agentMode: Boolean,
        activeFileName: String?,
        activeFileContent: String?,
        projectFileNames: List<String>,
        diagnostics: List<DiagnosticItem>,
        cppStandard: String,
        history: List<AgentChatMessage>,
        mcp: McpManager,
        maxRounds: Int = 6,
        onStatus: (String) -> Unit,
        onStreamDelta: (msgId: String, fullTextSoFar: String) -> Unit,
        onEvent: (AgentChatMessage) -> Unit
    ) = withContext(Dispatchers.IO) {
        if (settings.baseUrl.isBlank()) {
            onEvent(AgentChatMessage("err_${System.currentTimeMillis()}", "error", "API Base URL is empty. Tap Settings to configure."))
            return@withContext
        }
        if (!isConfigured(settings)) {
            onEvent(AgentChatMessage("err_${System.currentTimeMillis()}", "error", "API Key is missing for ${settings.provider}. Tap 'Set API Key' above or switch to Ollama (LAN)."))
            return@withContext
        }

        val systemPrompt = buildString {
            append("You are CForge AI, an expert C/C++ systems engineer embedded in CForge IDE on Android ARM64.\n")
            append("Toolchain: Clang 21, LLD 21, clangd LSP, LLDB 21, Android NDK r27 ($cppStandard), Desktop shims (<conio.h>, <windows.h>, <ncurses.h>, <SDL2/SDL.h>).\n")
            if (agentMode) {
                append("MODE: AGENT (MCP tools enabled).\n")
                append("- Use `search_in_files` / `read_file` to inspect code.\n")
                append("- Use `propose_edit` (prefer exact `old_text`+`new_text` for edits, or `new_content` for new/small files) instead of dumping whole files in chat.\n")
                append("- Use `build_project`, `run_binary`, and `lldb_inspect` to verify fixes.\n")
            } else {
                append("MODE: ASK (direct concise answer with fenced ```cpp code blocks where helpful).\n")
            }
            if (projectFileNames.isNotEmpty()) {
                append("\nProject files: ").append(projectFileNames.take(30).joinToString(", ")).append('\n')
            }
            if (diagnostics.isNotEmpty()) {
                append("\nCurrent IDE Diagnostics:\n")
                for (d in diagnostics.take(12)) {
                    append("- ${d.file}:${d.line}:${d.column} [${d.severity}] ${d.message}\n")
                }
            }
            if (activeFileName != null) {
                append("\nActive Editor File: $activeFileName\n")
                if (!activeFileContent.isNullOrBlank()) {
                    append("```cpp\n").append(activeFileContent.take(7000)).append("\n```\n")
                }
            }
        }

        val isAnthropic = settings.provider.contains("Claude", true) || settings.baseUrl.contains("anthropic.com", true)
        if (isAnthropic) {
            runAnthropicTurn(settings, systemPrompt, userPrompt, history, onStatus, onEvent)
            return@withContext
        }

        val messages = JSONArray()
        messages.put(JSONObject().put("role", "system").put("content", systemPrompt))
        for (h in history.takeLast(10)) {
            if (h.role == "user" || h.role == "assistant") {
                messages.put(JSONObject().put("role", h.role).put("content", h.content))
            }
        }
        messages.put(JSONObject().put("role", "user").put("content", userPrompt))

        val tools = if (agentMode) mcp.allToolsAsOpenAiJson() else JSONArray()
        val rounds = if (agentMode) maxRounds.coerceIn(1, 12) else 1

        for (round in 1..rounds) {
            onStatus(if (round == 1) "Thinking (${settings.model})..." else "Reasoning (step $round/$rounds)...")
            val reqBody = JSONObject().apply {
                put("model", settings.model.ifBlank { "gemini-2.5-flash" })
                put("messages", messages)
                if (tools.length() > 0) {
                    put("tools", tools)
                    put("tool_choice", "auto")
                }
                put("temperature", 0.2)
                put("stream", true)
            }

            val streamId = "asst_${System.currentTimeMillis()}_$round"
            val result = try {
                postOpenAiStreaming(settings, reqBody) { partial ->
                    onStreamDelta(streamId, partial)
                }
            } catch (t: Throwable) {
                onEvent(AgentChatMessage("err_${System.currentTimeMillis()}", "error", "API error: ${t.message}"))
                return@withContext
            }

            val assistantContent = result.content.trim()
            val toolCalls = result.toolCalls

            val msgObj = JSONObject().apply {
                put("role", "assistant")
                put("content", assistantContent)
                if (toolCalls.length() > 0) put("tool_calls", toolCalls)
            }
            messages.put(msgObj)

            if (toolCalls.length() > 0) {
                if (assistantContent.isNotEmpty()) {
                    onEvent(AgentChatMessage(streamId, "assistant", assistantContent))
                }
                for (i in 0 until toolCalls.length()) {
                    val tc = toolCalls.optJSONObject(i) ?: continue
                    val tcId = tc.optString("id", "call_${round}_$i")
                    val fnObj = tc.optJSONObject("function") ?: continue
                    val fnName = fnObj.optString("name", "")
                    val rawArgs = fnObj.optString("arguments", "{}")
                    val parsedArgs = try { JSONObject(rawArgs) } catch (_: Throwable) { JSONObject() }

                    onStatus("Running MCP: $fnName...")
                    val t0 = System.currentTimeMillis()
                    val toolResult = mcp.callTool(fnName, parsedArgs)
                    val dt = System.currentTimeMillis() - t0

                    onEvent(
                        AgentChatMessage(
                            id = "tool_${System.currentTimeMillis()}_${round}_$i",
                            role = "tool",
                            toolName = fnName,
                            content = toolResult,
                            durationMs = dt
                        )
                    )
                    messages.put(JSONObject().apply {
                        put("role", "tool")
                        put("tool_call_id", tcId)
                        put("content", toolResult)
                    })
                }
            } else {
                onEvent(
                    AgentChatMessage(
                        id = streamId,
                        role = "assistant",
                        content = assistantContent.ifEmpty { "(Empty response)" }
                    )
                )
                return@withContext
            }
        }
        onEvent(AgentChatMessage("asst_${System.currentTimeMillis()}_cap", "assistant", "Reached max tool rounds ($rounds)."))
    }

    private data class StreamedCompletion(
        val content: String,
        val toolCalls: JSONArray
    )

    private fun postOpenAiStreaming(
        settings: AiSettings,
        body: JSONObject,
        onPartialText: (String) -> Unit
    ): StreamedCompletion {
        val conn = (URL(settings.baseUrl).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15_000
            readTimeout = 90_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Accept", "text/event-stream, application/json")
            if (settings.apiKey.isNotBlank()) {
                setRequestProperty("Authorization", "Bearer ${settings.apiKey}")
            }
        }
        conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
        val status = conn.responseCode
        val contentType = conn.contentType.orEmpty()
        val stream = if (status in 200..299) conn.inputStream else conn.errorStream

        if (status !in 200..299) {
            val errBody = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            conn.disconnect()
            throw RuntimeException("HTTP $status: ${errBody.take(350)}")
        }

        // If server returned non-streaming JSON despite stream=true, parse normally
        if (!contentType.contains("text/event-stream", ignoreCase = true)) {
            val raw = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            conn.disconnect()
            if (raw.trimStart().startsWith("{")) {
                val root = JSONObject(raw)
                val msg = root.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")
                val text = msg?.optString("content", "") ?: ""
                val tcs = msg?.optJSONArray("tool_calls") ?: JSONArray()
                return StreamedCompletion(text, tcs)
            }
            // Fall through and try parsing SSE lines if body was SSE without header
            return parseSseLines(raw.lines(), onPartialText)
        }

        val textAcc = StringBuilder()
        val tcMap = linkedMapOf<Int, MutableToolCall>()
        BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { reader ->
            var line: String? = reader.readLine()
            while (line != null) {
                val trimmed = line.trim()
                if (trimmed.startsWith("data:")) {
                    val data = trimmed.removePrefix("data:").trim()
                    if (data == "[DONE]") break
                    if (data.startsWith("{")) {
                        processSseChunk(data, textAcc, tcMap)
                        if (textAcc.isNotEmpty()) onPartialText(textAcc.toString())
                    }
                }
                line = reader.readLine()
            }
        }
        conn.disconnect()
        return StreamedCompletion(textAcc.toString(), buildToolCallsArray(tcMap))
    }

    private fun parseSseLines(lines: List<String>, onPartialText: (String) -> Unit): StreamedCompletion {
        val textAcc = StringBuilder()
        val tcMap = linkedMapOf<Int, MutableToolCall>()
        for (line in lines) {
            val trimmed = line.trim()
            if (trimmed.startsWith("data:")) {
                val data = trimmed.removePrefix("data:").trim()
                if (data == "[DONE]") break
                if (data.startsWith("{")) {
                    processSseChunk(data, textAcc, tcMap)
                    if (textAcc.isNotEmpty()) onPartialText(textAcc.toString())
                }
            }
        }
        return StreamedCompletion(textAcc.toString(), buildToolCallsArray(tcMap))
    }

    private data class MutableToolCall(
        var id: String = "",
        var name: String = "",
        val args: StringBuilder = StringBuilder(),
        var extraContent: JSONObject? = null
    )

    private fun processSseChunk(
        jsonStr: String,
        textAcc: StringBuilder,
        tcMap: MutableMap<Int, MutableToolCall>
    ) {
        try {
            val obj = JSONObject(jsonStr)
            val choice = obj.optJSONArray("choices")?.optJSONObject(0) ?: return
            val delta = choice.optJSONObject("delta") ?: choice.optJSONObject("message") ?: return
            if (!delta.isNull("content")) {
                val piece = delta.optString("content", "")
                if (piece.isNotEmpty()) textAcc.append(piece)
            }
            val tcs = delta.optJSONArray("tool_calls") ?: return
            for (i in 0 until tcs.length()) {
                val tc = tcs.optJSONObject(i) ?: continue
                val idx = tc.optInt("index", i)
                val entry = tcMap.getOrPut(idx) { MutableToolCall() }
                tc.optString("id", "").takeIf { it.isNotEmpty() }?.let { entry.id = it }
                tc.optJSONObject("extra_content")?.let { entry.extraContent = it }
                val fn = tc.optJSONObject("function")
                if (fn != null) {
                    fn.optString("name", "").takeIf { it.isNotEmpty() }?.let { entry.name = it }
                    fn.optString("arguments", "").takeIf { it.isNotEmpty() }?.let { entry.args.append(it) }
                }
            }
        } catch (_: Throwable) {}
    }

    private fun buildToolCallsArray(tcMap: Map<Int, MutableToolCall>): JSONArray {
        val arr = JSONArray()
        for ((idx, tc) in tcMap) {
            if (tc.name.isBlank()) continue
            arr.put(JSONObject().apply {
                put("id", tc.id.ifBlank { "call_$idx" })
                put("type", "function")
                tc.extraContent?.let { put("extra_content", it) }
                put("function", JSONObject().apply {
                    put("name", tc.name)
                    put("arguments", tc.args.toString().ifBlank { "{}" })
                })
            })
        }
        return arr
    }

    private fun runAnthropicTurn(
        settings: AiSettings,
        systemPrompt: String,
        userPrompt: String,
        history: List<AgentChatMessage>,
        onStatus: (String) -> Unit,
        onEvent: (AgentChatMessage) -> Unit
    ) {
        onStatus("Asking ${settings.model}...")
        val msgs = JSONArray()
        for (h in history.takeLast(8)) {
            if (h.role == "user" || h.role == "assistant") {
                msgs.put(JSONObject().put("role", h.role).put("content", h.content))
            }
        }
        msgs.put(JSONObject().put("role", "user").put("content", userPrompt))

        val req = JSONObject().apply {
            put("model", settings.model.ifBlank { "claude-3-7-sonnet-latest" })
            put("max_tokens", 2048)
            put("system", systemPrompt)
            put("messages", msgs)
        }
        try {
            val conn = (URL(settings.baseUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 15_000
                readTimeout = 60_000
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("x-api-key", settings.apiKey)
                setRequestProperty("anthropic-version", "2023-06-01")
            }
            conn.outputStream.use { it.write(req.toString().toByteArray(Charsets.UTF_8)) }
            val status = conn.responseCode
            val body = (if (status in 200..299) conn.inputStream else conn.errorStream)
                ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            conn.disconnect()
            if (status !in 200..299) {
                onEvent(AgentChatMessage("err_${System.currentTimeMillis()}", "error", "Claude HTTP $status: ${body.take(300)}"))
                return
            }
            val arr = JSONObject(body).optJSONArray("content") ?: JSONArray()
            val text = (0 until arr.length())
                .mapNotNull { arr.optJSONObject(it)?.optString("text") }
                .joinToString("\n")
            onEvent(AgentChatMessage("asst_${System.currentTimeMillis()}", "assistant", text.ifEmpty { "(Empty)" }))
        } catch (t: Throwable) {
            onEvent(AgentChatMessage("err_${System.currentTimeMillis()}", "error", "Claude error: ${t.message}"))
        }
    }

    companion object {
        val PROVIDER_PRESETS = listOf(
            Triple("Gemini", "https://generativelanguage.googleapis.com/v1beta/openai/chat/completions", "gemini-2.5-flash"),
            Triple("OpenAI", "https://api.openai.com/v1/chat/completions", "gpt-4o-mini"),
            Triple("DeepSeek", "https://api.deepseek.com/v1/chat/completions", "deepseek-chat"),
            Triple("Claude", "https://api.anthropic.com/v1/messages", "claude-3-7-sonnet-latest"),
            Triple("Ollama (LAN)", "http://192.168.1.2:11434/v1/chat/completions", "qwen2.5-coder:7b")
        )
    }
}
