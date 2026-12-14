package com.cforge.ide.core

import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.File
import java.io.OutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

data class CompletionItem(
    val label: String,
    val insertText: String,
    val detail: String,
    val kind: Int // LSP CompletionItemKind
)

/**
 * Real JSON-RPC 2.0 LSP client talking to standalone arm64 libclangd_bin.so.
 */
class ClangdLspClient(
    private val toolchain: ToolchainManager,
    private val onDiagnostics: (fileName: String, items: List<DiagnosticItem>) -> Unit
) {
    private var proc: Process? = null
    private var outStream: OutputStream? = null
    private var readerJob: Job? = null
    private val nextId = AtomicInteger(1)
    private val pending = ConcurrentHashMap<Int, CompletableDeferred<JSONObject?>>()
    private val openedFiles = ConcurrentHashMap<String, Int>()
    private val writeLock = Any()

    @Volatile
    var isReady: Boolean = false
        private set

    suspend fun start(projectDir: File, scope: CoroutineScope): Boolean = withContext(Dispatchers.IO) {
        stop()
        val bin = toolchain.clangdBin
        if (!bin.exists()) return@withContext false

        try {
            val pb = ProcessBuilder(
                bin.absolutePath,
                "--compile-commands-dir=${projectDir.absolutePath}",
                "--background-index=false",
                "--clang-tidy=false",
                "--header-insertion=never",
                "--limit-results=25",
                "--log=error"
            )
            pb.directory(projectDir)
            pb.environment().putAll(toolchain.baseEnv())
            val p = pb.start()
            proc = p
            outStream = p.outputStream

            readerJob = scope.launch(Dispatchers.IO) {
                readLoop(BufferedInputStream(p.inputStream))
            }

            val initParams = JSONObject().apply {
                put("processId", android.os.Process.myPid())
                put("rootUri", "file://${projectDir.absolutePath}")
                put("capabilities", JSONObject().apply {
                    put("textDocument", JSONObject().apply {
                        put("completion", JSONObject().apply {
                            put("completionItem", JSONObject().apply {
                                put("snippetSupport", false)
                            })
                        })
                    })
                })
            }
            val resp = sendRequest("initialize", initParams)
            if (resp != null) {
                sendNotification("initialized", JSONObject())
                isReady = true
                true
            } else {
                false
            }
        } catch (_: Throwable) {
            false
        }
    }

    fun didOpenOrChange(file: File, text: String) {
        if (!isReady) return
        val uri = "file://${file.absolutePath}"
        val prevVer = openedFiles[uri]
        if (prevVer == null) {
            openedFiles[uri] = 1
            val langId = if (file.name.endsWith(".c")) "c" else "cpp"
            val params = JSONObject().apply {
                put("textDocument", JSONObject().apply {
                    put("uri", uri)
                    put("languageId", langId)
                    put("version", 1)
                    put("text", text)
                })
            }
            sendNotification("textDocument/didOpen", params)
        } else {
            val nextVer = prevVer + 1
            openedFiles[uri] = nextVer
            val params = JSONObject().apply {
                put("textDocument", JSONObject().apply {
                    put("uri", uri)
                    put("version", nextVer)
                })
                put("contentChanges", JSONArray().apply {
                    put(JSONObject().apply { put("text", text) })
                })
            }
            sendNotification("textDocument/didChange", params)
        }
    }

    suspend fun complete(file: File, line0: Int, col0: Int): List<CompletionItem> = withContext(Dispatchers.IO) {
        if (!isReady) return@withContext emptyList()
        val params = JSONObject().apply {
            put("textDocument", JSONObject().apply { put("uri", "file://${file.absolutePath}") })
            put("position", JSONObject().apply {
                put("line", line0.coerceAtLeast(0))
                put("character", col0.coerceAtLeast(0))
            })
        }
        val resp = withTimeoutOrNull(1800L) { sendRequest("textDocument/completion", params) }
            ?: return@withContext emptyList()
        val result = resp.opt("result") ?: return@withContext emptyList()
        val arr = when (result) {
            is JSONArray -> result
            is JSONObject -> result.optJSONArray("items") ?: JSONArray()
            else -> JSONArray()
        }
        val out = mutableListOf<CompletionItem>()
        for (i in 0 until arr.length().coerceAtMost(20)) {
            val it = arr.optJSONObject(i) ?: continue
            val label = it.optString("label").trim()
            if (label.isEmpty()) continue
            val insert = it.optString("insertText").ifEmpty {
                it.optJSONObject("textEdit")?.optString("newText") ?: label
            }
            out.add(
                CompletionItem(
                    label = label,
                    insertText = insert,
                    detail = it.optString("detail", ""),
                    kind = it.optInt("kind", 1)
                )
            )
        }
        out
    }

    suspend fun definition(file: File, line0: Int, col0: Int): Pair<File, Int>? = withContext(Dispatchers.IO) {
        if (!isReady) return@withContext null
        val params = JSONObject().apply {
            put("textDocument", JSONObject().apply { put("uri", "file://${file.absolutePath}") })
            put("position", JSONObject().apply {
                put("line", line0.coerceAtLeast(0))
                put("character", col0.coerceAtLeast(0))
            })
        }
        val resp = withTimeoutOrNull(1800L) { sendRequest("textDocument/definition", params) }
            ?: return@withContext null
        val result = resp.opt("result") ?: return@withContext null
        val loc = when (result) {
            is JSONArray -> result.optJSONObject(0)
            is JSONObject -> result
            else -> null
        } ?: return@withContext null
        val uri = loc.optString("uri").ifEmpty { loc.optString("targetUri") }
        val range = loc.optJSONObject("range") ?: loc.optJSONObject("targetRange")
        val targetLine = (range?.optJSONObject("start")?.optInt("line", 0) ?: 0) + 1
        if (uri.startsWith("file://")) {
            File(uri.removePrefix("file://")) to targetLine
        } else null
    }

    fun stop() {
        isReady = false
        openedFiles.clear()
        readerJob?.cancel()
        readerJob = null
        try { proc?.destroyForcibly() } catch (_: Throwable) {}
        proc = null
        outStream = null
        pending.values.forEach { it.complete(null) }
        pending.clear()
    }

    private suspend fun sendRequest(method: String, params: JSONObject): JSONObject? {
        val id = nextId.getAndIncrement()
        val deferred = CompletableDeferred<JSONObject?>()
        pending[id] = deferred
        val msg = JSONObject().apply {
            put("jsonrpc", "2.0")
            put("id", id)
            put("method", method)
            put("params", params)
        }
        sendRaw(msg.toString())
        return deferred.await()
    }

    private fun sendNotification(method: String, params: JSONObject) {
        val msg = JSONObject().apply {
            put("jsonrpc", "2.0")
            put("method", method)
            put("params", params)
        }
        sendRaw(msg.toString())
    }

    private fun sendRaw(json: String) {
        val body = json.toByteArray(Charsets.UTF_8)
        val header = "Content-Length: ${body.size}\r\n\r\n".toByteArray(Charsets.US_ASCII)
        synchronized(writeLock) {
            try {
                outStream?.write(header)
                outStream?.write(body)
                outStream?.flush()
            } catch (_: Throwable) {}
        }
    }

    private fun readLoop(ins: BufferedInputStream) {
        try {
            while (true) {
                var contentLength = -1
                while (true) {
                    val line = readHeaderLine(ins) ?: return
                    if (line.isEmpty()) break
                    if (line.startsWith("Content-Length:", ignoreCase = true)) {
                        contentLength = line.substringAfter(":").trim().toIntOrNull() ?: -1
                    }
                }
                if (contentLength <= 0) continue
                val buf = ByteArray(contentLength)
                var read = 0
                while (read < contentLength) {
                    val n = ins.read(buf, read, contentLength - read)
                    if (n < 0) return
                    read += n
                }
                val obj = JSONObject(String(buf, Charsets.UTF_8))
                if (obj.has("id") && !obj.has("method")) {
                    val id = obj.optInt("id", -1)
                    pending.remove(id)?.complete(obj)
                } else if (obj.optString("method") == "textDocument/publishDiagnostics") {
                    handleDiagnostics(obj.optJSONObject("params") ?: continue)
                }
            }
        } catch (_: Throwable) {
            isReady = false
        }
    }

    private fun readHeaderLine(ins: BufferedInputStream): String? {
        val sb = StringBuilder()
        while (true) {
            val b = ins.read()
            if (b < 0) return null
            if (b == '\n'.code) {
                if (sb.isNotEmpty() && sb.last() == '\r') sb.deleteCharAt(sb.length - 1)
                return sb.toString()
            }
            sb.append(b.toChar())
        }
    }

    private fun handleDiagnostics(params: JSONObject) {
        val uri = params.optString("uri")
        val fileName = File(uri.removePrefix("file://")).name
        val arr = params.optJSONArray("diagnostics") ?: JSONArray()
        val list = mutableListOf<DiagnosticItem>()
        for (i in 0 until arr.length()) {
            val d = arr.optJSONObject(i) ?: continue
            val range = d.optJSONObject("range")?.optJSONObject("start")
            val line = (range?.optInt("line", 0) ?: 0) + 1
            val col = (range?.optInt("character", 0) ?: 0) + 1
            val sev = when (d.optInt("severity", 1)) {
                1 -> "error"
                2 -> "warning"
                else -> "note"
            }
            list.add(DiagnosticItem(fileName, line, col, sev, d.optString("message", "")))
        }
        onDiagnostics(fileName, list)
    }
}
