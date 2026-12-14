package com.cforge.ide.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Real Unix PTY process wrapper over JNI (libcforge_pty.so).
 * Supports custom argv[0] (critical for clang++ / ld.lld), interactive stdin,
 * ANSI escape sequences, and clean process-group termination.
 */
class PtyProcess private constructor(
    private var masterFd: Int,
    val pid: Int
) {
    @Volatile
    var isAlive: Boolean = true
        private set

    fun writeInput(text: String) {
        val fd = masterFd
        if (fd >= 0 && isAlive) {
            nativeWrite(fd, text.toByteArray(Charsets.UTF_8))
        }
    }

    fun sendCtrlC() {
        val fd = masterFd
        if (fd >= 0 && isAlive) {
            nativeWrite(fd, byteArrayOf(3))
        }
    }

    suspend fun readLoop(onChunk: (String) -> Unit): Int = withContext(Dispatchers.IO) {
        val buf = ByteArray(4096)
        try {
            while (true) {
                val fd = masterFd
                if (fd < 0) break
                val n = nativeRead(fd, buf)
                if (n <= 0) break
                onChunk(String(buf, 0, n, Charsets.UTF_8))
            }
        } finally {
            isAlive = false
            val fd = masterFd
            masterFd = -1
            if (fd >= 0) nativeClose(fd)
        }
        nativeWaitFor(pid)
    }

    fun kill() {
        isAlive = false
        nativeKill(pid)
        val fd = masterFd
        masterFd = -1
        if (fd >= 0) nativeClose(fd)
    }

    companion object {
        init {
            System.loadLibrary("cforge_pty")
        }

        fun spawn(
            cmd: String,
            args: List<String>,
            env: Map<String, String>,
            cwd: String,
            rows: Int = 28,
            cols: Int = 90
        ): PtyProcess? {
            val envArr = env.entries.map { "${it.key}=${it.value}" }.toTypedArray()
            val pair = nativeSpawn(cmd, args.toTypedArray(), envArr, cwd, rows, cols) ?: return null
            return PtyProcess(pair[0], pair[1])
        }

        @JvmStatic
        private external fun nativeSpawn(
            cmd: String,
            args: Array<String>,
            env: Array<String>,
            cwd: String,
            rows: Int,
            cols: Int
        ): IntArray?

        @JvmStatic
        private external fun nativeRead(fd: Int, buf: ByteArray): Int

        @JvmStatic
        private external fun nativeWrite(fd: Int, data: ByteArray): Int

        @JvmStatic
        private external fun nativeClose(fd: Int)

        @JvmStatic
        private external fun nativeWaitFor(pid: Int): Int

        @JvmStatic
        private external fun nativeKill(pid: Int)
    }
}
