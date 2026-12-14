package com.cforge.ide.core

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.File

data class DebugVariable(
    val type: String,
    val name: String,
    val value: String
)

data class DebugFrame(
    val index: Int,
    val func: String,
    val file: String?,
    val line: Int?
)

/**
 * Interactive LLVM 21 LLDB Debugger controller over Unix PTY with structured Variables & Call Stack parsing.
 */
class LldbDebugger(private val toolchain: ToolchainManager) {
    private var proc: PtyProcess? = null

    val isRunning: Boolean get() = proc?.isAlive == true

    private val FRAME_LOC_REGEX = Regex("""at\s+([^\s:]+):(\d+)""")
    private val VAR_LINE_REGEX = Regex("""^\(([^)]+)\)\s+([A-Za-z_][A-Za-z0-9_]*)\s*=\s*(.+)$""")
    private val BT_LINE_REGEX = Regex("""^\s*\*?\s*frame\s+#(\d+):\s+0x[0-9a-fA-F]+\s+([^\s]+)(?:\s+at\s+([^\s:]+):(\d+))?""")

    fun startSession(
        binary: File,
        projectDir: File,
        breakpoints: Map<String, Set<Int>>, // fileName -> 1-based line numbers
        stopOnMainIfEmpty: Boolean = false,
        extraEnvRaw: String = "",
        programArgs: List<String> = emptyList(),
        scope: CoroutineScope,
        onOutput: (String) -> Unit,
        onStopLocation: (fileName: String?, line: Int?) -> Unit,
        onVariables: (List<DebugVariable>) -> Unit = {},
        onFrames: (List<DebugFrame>) -> Unit = {},
        onExit: (Int) -> Unit
    ): Boolean {
        stop()
        val lldbBin = toolchain.lldbBin
        if (!lldbBin.exists()) {
            onOutput("LLDB binary not found at ${lldbBin.absolutePath}\n")
            return false
        }

        val args = mutableListOf(
            "lldb",
            "--no-lldbinit",
            "--no-use-colors",
            "--script-language", "none",
            "-o", "settings set auto-confirm true"
        )
        var hasAnyBp = false
        for ((fileName, lines) in breakpoints) {
            for (ln in lines.sorted()) {
                args += listOf("-o", "breakpoint set --file $fileName --line $ln")
                hasAnyBp = true
            }
        }
        if (!hasAnyBp && stopOnMainIfEmpty) {
            args += listOf("-o", "breakpoint set --name main")
        }
        val runCmd = if (programArgs.isEmpty()) "run" else "run " + programArgs.joinToString(" ")
        args += listOf("-o", runCmd, binary.absolutePath)

        val p = PtyProcess.spawn(
            cmd = lldbBin.absolutePath,
            args = args,
            env = toolchain.baseEnv(extraEnvRaw),
            cwd = projectDir.absolutePath
        ) ?: return false

        proc = p
        var ready = false
        val varsBuffer = mutableListOf<DebugVariable>()
        val framesBuffer = mutableListOf<DebugFrame>()
        val lineBuf = StringBuilder()

        scope.launch(Dispatchers.Main) {
            val code = p.readLoop { chunk ->
                val display = if (ready) {
                    chunk
                } else {
                    val idx = chunk.indexOf("(lldb)")
                    if (idx >= 0) {
                        ready = true
                        chunk.substring(idx)
                    } else {
                        ""
                    }
                }
                if (display.isNotEmpty()) {
                    onOutput(display)
                    val m = FRAME_LOC_REGEX.find(display)
                    if (m != null) {
                        val fn = File(m.groupValues[1]).name
                        val ln = m.groupValues[2].toIntOrNull()
                        onStopLocation(fn, ln)
                    }

                    lineBuf.append(display)
                    val lines = lineBuf.toString().split('\n')
                    lineBuf.clear()
                    if (!display.endsWith('\n')) lineBuf.append(lines.last())
                    val completeLines = if (display.endsWith('\n')) lines else lines.dropLast(1)

                    var varsUpdated = false
                    var framesUpdated = false
                    for (rawLine in completeLines) {
                        val ln = rawLine.trim().replace("\r", "")
                        if (ln.startsWith("(lldb) frame variable")) {
                            varsBuffer.clear()
                        } else if (ln.startsWith("(lldb) bt")) {
                            framesBuffer.clear()
                        }
                        val vm = VAR_LINE_REGEX.matchEntire(ln)
                        if (vm != null) {
                            varsBuffer.add(DebugVariable(vm.groupValues[1], vm.groupValues[2], vm.groupValues[3]))
                            varsUpdated = true
                        }
                        val fm = BT_LINE_REGEX.find(ln)
                        if (fm != null) {
                            val fIdx = fm.groupValues[1].toIntOrNull() ?: 0
                            if (fIdx == 0) framesBuffer.clear()
                            framesBuffer.add(
                                DebugFrame(
                                    index = fIdx,
                                    func = fm.groupValues[2],
                                    file = fm.groupValues[3].takeIf { it.isNotBlank() }?.let { File(it).name },
                                    line = fm.groupValues[4].toIntOrNull()
                                )
                            )
                            framesUpdated = true
                        }
                    }
                    if (varsUpdated) onVariables(varsBuffer.toList())
                    if (framesUpdated) onFrames(framesBuffer.toList())
                }
            }
            proc = null
            onStopLocation(null, null)
            onExit(code)
        }
        return true
    }

    fun sendCommand(cmd: String) {
        proc?.writeInput(cmd.trimEnd() + "\n")
    }

    fun resume() = sendCommand("continue")
    fun stepOver() = sendCommand("next")
    fun stepInto() = sendCommand("step")
    fun stepOut() = sendCommand("finish")
    fun printLocals() = sendCommand("frame variable")
    fun printBacktrace() = sendCommand("bt")
    fun evaluate(expr: String) {
        val clean = expr.trim()
        if (clean.isNotEmpty()) sendCommand("expression -- $clean")
    }

    fun stop() {
        proc?.kill()
        proc = null
    }
}
