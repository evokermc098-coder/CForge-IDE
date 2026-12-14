package com.cforge.ide.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicInteger

data class DiffLine(
    val prefix: Char, // ' ', '+', '-'
    val text: String
)

data class PendingDiff(
    val id: String,
    val fileName: String,
    val summary: String,
    val oldContent: String,
    val newContent: String,
    val lines: List<DiffLine>,
    val status: String = "pending" // pending | applied | rejected
)

data class McpToolSpec(
    val name: String,
    val description: String,
    val parametersSchema: JSONObject,
    val isRemote: Boolean = false
)

/**
 * Built-in IDE MCP Tool Registry (10 tools) + Remote MCP Client (Streamable HTTP / SSE JSON-RPC 2.0).
 * Includes real Myers/LCS line diffing, recursive workspace tools, and LLDB crash inspection.
 */
class McpManager(
    private val toolchain: ToolchainManager,
    private val projectDir: File,
    private val getDiagnostics: () -> List<DiagnosticItem>,
    private val getActiveSettings: () -> IdeSettings,
    private val onProposeDiff: (PendingDiff) -> Unit,
    private val onAutoAppliedEdit: (file: File, newContent: String, summary: String) -> Unit
) {
    private val rpcId = AtomicInteger(1)
    private var remoteUrl: String = ""
    private var remoteBearerToken: String = ""
    private var remoteSessionId: String? = null
    private var remoteTools: List<McpToolSpec> = emptyList()

    @Volatile
    var autoApplyEdits: Boolean = false

    fun configureRemote(url: String, bearerToken: String) {
        remoteUrl = url.trim()
        remoteBearerToken = bearerToken.trim()
        if (remoteUrl.isEmpty()) {
            remoteTools = emptyList()
            remoteSessionId = null
        }
    }

    fun getRemoteTools(): List<McpToolSpec> = remoteTools

    fun builtInTools(): List<McpToolSpec> = listOf(
        McpToolSpec(
            name = "list_files",
            description = "Recursively list all source, header, and config files in the active C/C++ project.",
            parametersSchema = JSONObject("""{"type":"object","properties":{},"required":[]}""")
        ),
        McpToolSpec(
            name = "search_in_files",
            description = "Search for a text or symbol across all project files with line numbers.",
            parametersSchema = JSONObject("""{"type":"object","properties":{"query":{"type":"string","description":"Substring or regex to search for"}},"required":["query"]}""")
        ),
        McpToolSpec(
            name = "read_file",
            description = "Read a file inside the project (optionally specifying 1-based start_line and end_line).",
            parametersSchema = JSONObject("""{"type":"object","properties":{"path":{"type":"string","description":"Relative file path, e.g. main.cpp or src/app.cpp"},"start_line":{"type":"integer"},"end_line":{"type":"integer"}},"required":["path"]}""")
        ),
        McpToolSpec(
            name = "propose_edit",
            description = "Create or update a file using either exact search-and-replace (old_text + new_text) or full file replacement (new_content).",
            parametersSchema = JSONObject("""{"type":"object","properties":{"path":{"type":"string","description":"Relative file path"},"summary":{"type":"string","description":"Short summary of the change"},"old_text":{"type":"string","description":"Exact snippet to replace (preferred for large files)"},"new_text":{"type":"string","description":"Replacement snippet for old_text"},"new_content":{"type":"string","description":"Full file content when creating or rewriting the entire file"}},"required":["path","summary"]}""")
        ),
        McpToolSpec(
            name = "build_project",
            description = "Compile & link with standalone Clang 21 + LLD (uses CMake target if present, or specified source file).",
            parametersSchema = JSONObject("""{"type":"object","properties":{"file":{"type":"string","description":"Optional relative source file to compile"},"debug_mode":{"type":"boolean","description":"True for Debug (-g -O0), false for Release"}},"required":[]}""")
        ),
        McpToolSpec(
            name = "run_binary",
            description = "Execute the compiled binary (cforge_app) with optional stdin and return stdout/stderr + exit code.",
            parametersSchema = JSONObject("""{"type":"object","properties":{"stdin_input":{"type":"string","description":"Optional stdin text"}},"required":[]}""")
        ),
        McpToolSpec(
            name = "lldb_inspect",
            description = "Run cforge_app under LLDB 21 (optionally at a file:line breakpoint) to capture locals and stack backtrace.",
            parametersSchema = JSONObject("""{"type":"object","properties":{"file":{"type":"string","description":"Optional breakpoint filename"},"line":{"type":"integer","description":"Optional 1-based breakpoint line"}},"required":[]}""")
        ),
        McpToolSpec(
            name = "get_diagnostics",
            description = "Get current compiler and clangd LSP errors/warnings.",
            parametersSchema = JSONObject("""{"type":"object","properties":{},"required":[]}""")
        )
    )

    fun allToolsAsOpenAiJson(): JSONArray {
        val arr = JSONArray()
        for (t in builtInTools() + remoteTools) {
            arr.put(JSONObject().apply {
                put("type", "function")
                put("function", JSONObject().apply {
                    put("name", t.name)
                    put("description", t.description)
                    put("parameters", t.parametersSchema)
                })
            })
        }
        return arr
    }

    private fun resolveSafeProjectFile(relPath: String): File? {
        val clean = relPath.trim().removePrefix("/").replace('\\', '/')
        if (clean.isEmpty() || clean.contains("..")) return null
        val candidate = File(projectDir, clean)
        val rootCanon = projectDir.canonicalPath
        val candCanon = candidate.canonicalPath
        return if (candCanon == rootCanon || candCanon.startsWith(rootCanon + File.separator)) candidate else null
    }

    private fun projectFilesRecursive(): List<File> {
        val rootCanon = projectDir.canonicalPath
        return projectDir.walkTopDown()
            .onEnter { d -> d.canonicalPath == rootCanon || !d.name.startsWith(".") }
            .filter { it.isFile && !it.name.startsWith(".") && it.name != "compile_commands.json" }
            .sortedBy { it.canonicalPath.removePrefix(rootCanon).lowercase() }
            .toList()
    }

    suspend fun callTool(name: String, argsJson: JSONObject): String = withContext(Dispatchers.IO) {
        try {
            val rootCanon = projectDir.canonicalPath
            when (name) {
                "list_files" -> {
                    val files = projectFilesRecursive()
                    if (files.isEmpty()) "Project directory is empty."
                    else files.joinToString("\n") {
                        val rel = it.canonicalPath.removePrefix(rootCanon).removePrefix(File.separator).replace('\\', '/')
                        "$rel (${it.length()} bytes)"
                    }
                }

                "search_in_files" -> {
                    val q = argsJson.optString("query", "").trim()
                    if (q.isEmpty()) return@withContext "Error: query is empty."
                    val matches = mutableListOf<String>()
                    for (f in projectFilesRecursive()) {
                        val rel = f.canonicalPath.removePrefix(rootCanon).removePrefix(File.separator).replace('\\', '/')
                        val lines = try { f.readLines() } catch (_: Throwable) { continue }
                        lines.forEachIndexed { idx, line ->
                            if (line.contains(q, ignoreCase = true)) {
                                matches.add("$rel:${idx + 1}: ${line.trim()}")
                                if (matches.size >= 40) return@forEachIndexed
                            }
                        }
                        if (matches.size >= 40) break
                    }
                    if (matches.isEmpty()) "No matches found for '$q'."
                    else matches.joinToString("\n")
                }

                "read_file" -> {
                    val rel = argsJson.optString("path", "")
                    val f = resolveSafeProjectFile(rel) ?: return@withContext "Error: invalid path '$rel'"
                    if (!f.exists()) return@withContext "Error: file '$rel' does not exist."
                    val allLines = f.readLines()
                    val start = argsJson.optInt("start_line", 1).coerceIn(1, allLines.size.coerceAtLeast(1))
                    val end = argsJson.optInt("end_line", allLines.size).coerceIn(start, allLines.size.coerceAtLeast(1))
                    if (allLines.isEmpty()) return@withContext "(empty file)"
                    val out = (start..end).joinToString("\n") { ln -> "$ln | ${allLines[ln - 1]}" }
                    if (out.length > 24000) out.take(24000) + "\n...[truncated]" else out
                }

                "propose_edit" -> {
                    val rel = argsJson.optString("path", "")
                    val summary = argsJson.optString("summary", "Proposed edit")
                    val f = resolveSafeProjectFile(rel) ?: return@withContext "Error: invalid path '$rel'"
                    val oldContent = if (f.exists()) f.readText() else ""
                    val oldText = argsJson.optString("old_text", "")
                    val newText = argsJson.optString("new_text", "")
                    val fullNew = argsJson.optString("new_content", "")

                    val finalNewContent = when {
                        oldText.isNotEmpty() -> {
                            if (!oldContent.contains(oldText)) {
                                return@withContext "Error: old_text not found verbatim in '$rel'. Read the file first and retry with exact lines."
                            }
                            oldContent.replaceFirst(oldText, newText)
                        }
                        argsJson.has("new_content") -> fullNew
                        else -> return@withContext "Error: provide either (old_text + new_text) or new_content."
                    }

                    val diffLines = computeSimpleDiff(oldContent, finalNewContent)
                    val adds = diffLines.count { it.prefix == '+' }
                    val dels = diffLines.count { it.prefix == '-' }

                    if (autoApplyEdits) {
                        onAutoAppliedEdit(f, finalNewContent, summary)
                        val diff = PendingDiff(
                            id = "diff_${System.currentTimeMillis()}_${rpcId.getAndIncrement()}",
                            fileName = rel,
                            summary = summary,
                            oldContent = oldContent,
                            newContent = finalNewContent,
                            lines = diffLines,
                            status = "applied"
                        )
                        onProposeDiff(diff)
                        "Auto-applied edit to '$rel' (+$adds/-$dels lines)."
                    } else {
                        val diff = PendingDiff(
                            id = "diff_${System.currentTimeMillis()}_${rpcId.getAndIncrement()}",
                            fileName = rel,
                            summary = summary,
                            oldContent = oldContent,
                            newContent = finalNewContent,
                            lines = diffLines,
                            status = "pending"
                        )
                        onProposeDiff(diff)
                        "Diff proposed for '$rel' (+$adds/-$dels lines). User can tap Apply or continue."
                    }
                }

                "build_project" -> {
                    val fileArg = argsJson.optString("file", "").trim()
                    val debugMode = argsJson.optBoolean("debug_mode", true)
                    val s = getActiveSettings()
                    val cmakeTargets = CMakeParser.parseTargets(projectDir)
                    val (sources, std, tgt) = if (fileArg.isNotEmpty()) {
                        val f = resolveSafeProjectFile(fileArg)
                        if (f != null && f.exists()) Triple(listOf(f), s.cppStandard, null)
                        else return@withContext "Error: file '$fileArg' not found."
                    } else if (cmakeTargets.isNotEmpty()) {
                        val firstTgt = cmakeTargets.first()
                        Triple(firstTgt.sources, firstTgt.cppStandard, firstTgt)
                    } else {
                        val mainCpp = File(projectDir, "main.cpp")
                        val srcs = if (mainCpp.exists()) listOf(mainCpp) else projectFilesRecursive().filter { it.name.endsWith(".cpp") || it.name.endsWith(".c") }.take(1)
                        Triple(srcs, s.cppStandard, null)
                    }
                    if (sources.isEmpty()) return@withContext "Error: no source files to build."
                    val log = StringBuilder()
                    val res = toolchain.buildSources(
                        sourceFiles = sources,
                        projectDir = projectDir,
                        cppStandard = std,
                        cStandard = s.cStandard,
                        debugMode = debugMode,
                        optLevel = s.optLevel,
                        warningsAsErrors = s.warningsAsErrors,
                        defines = tgt?.defines ?: emptyList(),
                        extraIncludes = tgt?.includeDirs ?: emptyList(),
                        extraCompilerFlags = s.extraCompilerFlags.split(Regex("\\s+")).filter { it.isNotBlank() },
                        extraLinkerFlags = s.extraLinkerFlags.split(Regex("\\s+")).filter { it.isNotBlank() }
                    ) { line -> log.append(line).append('\n') }
                    buildString {
                        append(if (res.success) "BUILD SUCCEEDED" else "BUILD FAILED")
                        append(" in ${res.durationMs}ms\n")
                        if (res.diagnostics.isNotEmpty()) {
                            append("Diagnostics:\n")
                            for (d in res.diagnostics.take(20)) {
                                append("- ${d.file}:${d.line}:${d.column} [${d.severity}] ${d.message}\n")
                            }
                        }
                        val logStr = log.toString().trim()
                        if (logStr.isNotEmpty()) append("\nLog:\n").append(logStr.takeLast(2500))
                    }
                }

                "run_binary" -> {
                    val bin = File(toolchain.buildDir, "cforge_app")
                    if (!bin.exists()) return@withContext "Error: cforge_app not found. Call build_project first."
                    val stdinData = argsJson.optString("stdin_input", "")
                    val s = getActiveSettings()
                    val progArgs = s.programArgs.split(Regex("\\s+")).filter { it.isNotBlank() }
                    val proc = PtyProcess.spawn(bin.absolutePath, listOf(bin.name) + progArgs, toolchain.baseEnv(s.programEnvVars), projectDir.absolutePath)
                        ?: return@withContext "Error: failed to launch cforge_app."
                    if (stdinData.isNotEmpty()) {
                        proc.writeInput(if (stdinData.endsWith("\n")) stdinData else "$stdinData\n")
                    }
                    val out = StringBuilder()
                    val exitCode = withTimeoutOrNull(8000L) {
                        proc.readLoop { chunk ->
                            if (out.length < 8000) out.append(chunk)
                        }
                    }
                    if (exitCode == null) {
                        proc.kill()
                        "Process timed out after 8s.\nOutput:\n${out.toString().take(4000)}"
                    } else {
                        "Exit code: $exitCode\nOutput:\n${out.toString().take(4000)}"
                    }
                }

                "lldb_inspect" -> {
                    val bin = File(toolchain.buildDir, "cforge_app")
                    if (!bin.exists()) return@withContext "Error: cforge_app not found. Build in debug mode first."
                    val fileArg = argsJson.optString("file", "").trim()
                    val lineArg = argsJson.optInt("line", -1)
                    val lldbArgs = mutableListOf(
                        "lldb", "--no-lldbinit", "--no-use-colors", "--script-language", "none", "--batch",
                        "-o", "settings set auto-confirm true"
                    )
                    if (fileArg.isNotEmpty() && lineArg > 0) {
                        lldbArgs += listOf("-o", "breakpoint set --file $fileArg --line $lineArg")
                    }
                    lldbArgs += listOf("-o", "run", "-o", "frame variable", "-o", "bt", "-o", "kill", bin.absolutePath)
                    val proc = PtyProcess.spawn(toolchain.lldbBin.absolutePath, lldbArgs, toolchain.baseEnv(), projectDir.absolutePath)
                        ?: return@withContext "Error: failed to spawn LLDB."
                    val out = StringBuilder()
                    withTimeoutOrNull(10000L) {
                        proc.readLoop { chunk -> if (out.length < 10000) out.append(chunk) }
                    } ?: proc.kill()
                    val clean = out.toString()
                    val idx = clean.indexOf("(lldb)")
                    (if (idx >= 0) clean.substring(idx) else clean).takeLast(4500)
                }

                "get_diagnostics" -> {
                    val diags = getDiagnostics()
                    if (diags.isEmpty()) "No diagnostics (0 errors, 0 warnings)."
                    else diags.joinToString("\n") { "${it.file}:${it.line}:${it.column} [${it.severity}] ${it.message}" }
                }

                else -> {
                    if (remoteTools.any { it.name == name } && remoteUrl.isNotEmpty()) {
                        callRemoteTool(name, argsJson)
                    } else {
                        "Error: unknown tool '$name'"
                    }
                }
            }
        } catch (t: Throwable) {
            "Tool error ($name): ${t.message}"
        }
    }

    suspend fun connectAndDiscoverRemote(): Result<List<McpToolSpec>> = withContext(Dispatchers.IO) {
        if (remoteUrl.isEmpty()) {
            remoteTools = emptyList()
            return@withContext Result.failure(IllegalStateException("Remote MCP URL is empty"))
        }
        try {
            val initReq = JSONObject().apply {
                put("jsonrpc", "2.0")
                put("id", rpcId.getAndIncrement())
                put("method", "initialize")
                put("params", JSONObject().apply {
                    put("protocolVersion", "2024-11-05")
                    put("capabilities", JSONObject())
                    put("clientInfo", JSONObject().apply {
                        put("name", "CForge-IDE")
                        put("version", "1.0.0")
                    })
                })
            }
            postMcpJsonRpc(initReq)

            val listReq = JSONObject().apply {
                put("jsonrpc", "2.0")
                put("id", rpcId.getAndIncrement())
                put("method", "tools/list")
                put("params", JSONObject())
            }
            val listResp = postMcpJsonRpc(listReq)
            val toolsArr = listResp.optJSONObject("result")?.optJSONArray("tools") ?: JSONArray()
            val discovered = mutableListOf<McpToolSpec>()
            for (i in 0 until toolsArr.length()) {
                val obj = toolsArr.optJSONObject(i) ?: continue
                val tName = obj.optString("name", "").trim()
                if (tName.isEmpty()) continue
                val schema = obj.optJSONObject("inputSchema")
                    ?: JSONObject("""{"type":"object","properties":{}}""")
                discovered += McpToolSpec(
                    name = tName,
                    description = obj.optString("description", "Remote MCP tool"),
                    parametersSchema = schema,
                    isRemote = true
                )
            }
            remoteTools = discovered
            Result.success(discovered)
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    private fun callRemoteTool(name: String, argsJson: JSONObject): String {
        val req = JSONObject().apply {
            put("jsonrpc", "2.0")
            put("id", rpcId.getAndIncrement())
            put("method", "tools/call")
            put("params", JSONObject().apply {
                put("name", name)
                put("arguments", argsJson)
            })
        }
        val resp = postMcpJsonRpc(req)
        val err = resp.optJSONObject("error")
        if (err != null) return "Remote MCP error: ${err.optString("message", err.toString())}"
        val contentArr = resp.optJSONObject("result")?.optJSONArray("content")
        if (contentArr != null) {
            val sb = StringBuilder()
            for (i in 0 until contentArr.length()) {
                val item = contentArr.optJSONObject(i) ?: continue
                if (item.has("text")) sb.append(item.optString("text")).append('\n')
            }
            if (sb.isNotEmpty()) return sb.toString().trim()
        }
        return resp.optJSONObject("result")?.toString() ?: resp.toString()
    }

    private fun postMcpJsonRpc(payload: JSONObject): JSONObject {
        val conn = (URL(remoteUrl).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 10_000
            readTimeout = 20_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Accept", "application/json, text/event-stream")
            if (remoteBearerToken.isNotEmpty()) {
                setRequestProperty("Authorization", "Bearer $remoteBearerToken")
            }
            remoteSessionId?.let { setRequestProperty("Mcp-Session-Id", it) }
        }
        conn.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
        val status = conn.responseCode
        conn.getHeaderField("Mcp-Session-Id")?.takeIf { it.isNotBlank() }?.let { remoteSessionId = it }
        val body = (if (status in 200..299) conn.inputStream else conn.errorStream)
            ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
        conn.disconnect()
        if (status !in 200..299) {
            throw RuntimeException("HTTP $status: ${body.take(300)}")
        }
        val trimmed = body.trim()
        if (trimmed.startsWith("{")) return JSONObject(trimmed)
        val dataLine = trimmed.lines().lastOrNull { it.startsWith("data:") }?.removePrefix("data:")?.trim()
        if (!dataLine.isNullOrEmpty() && dataLine.startsWith("{")) return JSONObject(dataLine)
        throw RuntimeException("Unexpected MCP response: ${trimmed.take(200)}")
    }

    companion object {
        /**
         * LCS-based line diff (with fallback windowing for very large files) so inserting/deleting lines
         * doesn't mark the rest of the file as changed.
         */
        fun computeSimpleDiff(oldText: String, newText: String): List<DiffLine> {
            val a = if (oldText.isEmpty()) emptyList() else oldText.lines()
            val b = if (newText.isEmpty()) emptyList() else newText.lines()
            val n = a.size
            val m = b.size
            if (n * m > 250_000) {
                // Trim common prefix/suffix first for huge files
                var p = 0
                while (p < n && p < m && a[p] == b[p]) p++
                var s = 0
                while (s < n - p && s < m - p && a[n - 1 - s] == b[m - 1 - s]) s++
                val out = mutableListOf<DiffLine>()
                for (i in 0 until p) out.add(DiffLine(' ', a[i]))
                for (i in p until (n - s)) out.add(DiffLine('-', a[i]))
                for (j in p until (m - s)) out.add(DiffLine('+', b[j]))
                for (i in (n - s) until n) out.add(DiffLine(' ', a[i]))
                return out
            }

            val dp = Array(n + 1) { IntArray(m + 1) }
            for (i in n - 1 downTo 0) {
                for (j in m - 1 downTo 0) {
                    dp[i][j] = if (a[i] == b[j]) 1 + dp[i + 1][j + 1] else maxOf(dp[i + 1][j], dp[i][j + 1])
                }
            }
            val out = mutableListOf<DiffLine>()
            var i = 0
            var j = 0
            while (i < n && j < m) {
                when {
                    a[i] == b[j] -> { out.add(DiffLine(' ', a[i])); i++; j++ }
                    dp[i + 1][j] >= dp[i][j + 1] -> { out.add(DiffLine('-', a[i])); i++ }
                    else -> { out.add(DiffLine('+', b[j])); j++ }
                }
            }
            while (i < n) out.add(DiffLine('-', a[i++]))
            while (j < m) out.add(DiffLine('+', b[j++]))
            return out
        }
    }
}
