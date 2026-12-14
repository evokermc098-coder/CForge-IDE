package com.cforge.ide.core

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class VcsStatusItem(
    val fileName: String,
    val status: String // "M" modified | "A" added | "D" deleted
)

data class VcsCommit(
    val hash: String,
    val branch: String,
    val message: String,
    val timestamp: Long,
    val fileCount: Int
)

data class HistorySnapshot(
    val id: String,
    val fileName: String,
    val reason: String,
    val timestamp: Long,
    val content: String
)

/**
 * Pure-Kotlin Git-style Version Control + JetBrains Local History engine.
 * Zero GPL binary dependencies; stores snapshots in <projectDir>/.cforge_vcs/.
 */
class VcsManager(private val projectDir: File) {
    private val vcsDir = File(projectDir, ".cforge_vcs")
    private val commitsDir = File(vcsDir, "commits")
    private val historyDir = File(vcsDir, "local_history")
    private val metaFile = File(vcsDir, "meta.json")
    private val timeFmt = SimpleDateFormat("HH:mm:ss dd/MM", Locale.getDefault())

    private fun ensureInit() {
        if (!vcsDir.exists()) vcsDir.mkdirs()
        if (!commitsDir.exists()) commitsDir.mkdirs()
        if (!historyDir.exists()) historyDir.mkdirs()
        if (!metaFile.exists()) {
            val initMeta = JSONObject().apply {
                put("currentBranch", "main")
                put("branches", JSONObject().put("main", ""))
                put("commits", JSONArray())
            }
            metaFile.writeText(initMeta.toString(2))
        }
    }

    private fun loadMeta(): JSONObject {
        ensureInit()
        return try { JSONObject(metaFile.readText()) } catch (_: Throwable) {
            JSONObject().apply {
                put("currentBranch", "main")
                put("branches", JSONObject().put("main", ""))
                put("commits", JSONArray())
            }
        }
    }

    private fun saveMeta(meta: JSONObject) {
        ensureInit()
        metaFile.writeText(meta.toString(2))
    }

    private fun trackedWorkingFiles(): Map<String, File> {
        return projectDir.listFiles()
            ?.filter { it.isFile && !it.name.startsWith(".") && it.name != "compile_commands.json" }
            ?.sortedBy { it.name }
            ?.associateBy { it.name }
            .orEmpty()
    }

    fun currentBranch(): String = loadMeta().optString("currentBranch", "main")

    fun listBranches(): List<String> {
        val b = loadMeta().optJSONObject("branches") ?: return listOf("main")
        val out = mutableListOf<String>()
        val keys = b.keys()
        while (keys.hasNext()) out.add(keys.next())
        return out.sorted()
    }

    private fun headHash(meta: JSONObject = loadMeta()): String {
        val br = meta.optString("currentBranch", "main")
        return meta.optJSONObject("branches")?.optString(br, "") ?: ""
    }

    private fun loadSnapshot(hash: String): Map<String, String> {
        if (hash.isBlank()) return emptyMap()
        val f = File(commitsDir, "$hash.json")
        if (!f.exists()) return emptyMap()
        return try {
            val obj = JSONObject(f.readText())
            val map = mutableMapOf<String, String>()
            val it = obj.keys()
            while (it.hasNext()) {
                val k = it.next()
                map[k] = obj.optString(k, "")
            }
            map
        } catch (_: Throwable) {
            emptyMap()
        }
    }

    fun status(): List<VcsStatusItem> {
        val working = trackedWorkingFiles()
        val head = loadSnapshot(headHash())
        val out = mutableListOf<VcsStatusItem>()
        for ((name, file) in working) {
            val cur = file.readText()
            when {
                name !in head -> out.add(VcsStatusItem(name, "A"))
                head[name] != cur -> out.add(VcsStatusItem(name, "M"))
            }
        }
        for (name in head.keys) {
            if (name !in working) out.add(VcsStatusItem(name, "D"))
        }
        return out.sortedBy { it.fileName }
    }

    fun diffFile(fileName: String): List<DiffLine> {
        val head = loadSnapshot(headHash())
        val oldText = head[fileName] ?: ""
        val f = File(projectDir, fileName)
        val newText = if (f.exists()) f.readText() else ""
        return McpManager.computeSimpleDiff(oldText, newText)
    }

    fun commit(message: String): Result<VcsCommit> {
        val cleanMsg = message.trim()
        if (cleanMsg.isEmpty()) return Result.failure(IllegalArgumentException("Commit message is empty"))
        val working = trackedWorkingFiles()
        val snap = JSONObject()
        val digest = MessageDigest.getInstance("SHA-1")
        digest.update(cleanMsg.toByteArray())
        digest.update(System.currentTimeMillis().toString().toByteArray())
        for ((name, f) in working) {
            val txt = f.readText()
            snap.put(name, txt)
            digest.update(name.toByteArray())
            digest.update(txt.toByteArray())
        }
        val hash = digest.digest().take(4).joinToString("") { "%02x".format(it) }
        ensureInit()
        File(commitsDir, "$hash.json").writeText(snap.toString())

        val meta = loadMeta()
        val br = meta.optString("currentBranch", "main")
        val branches = meta.optJSONObject("branches") ?: JSONObject()
        branches.put(br, hash)
        meta.put("branches", branches)

        val commits = meta.optJSONArray("commits") ?: JSONArray()
        val now = System.currentTimeMillis()
        commits.put(JSONObject().apply {
            put("hash", hash)
            put("branch", br)
            put("message", cleanMsg)
            put("timestamp", now)
            put("fileCount", working.size)
        })
        meta.put("commits", commits)
        saveMeta(meta)
        return Result.success(VcsCommit(hash, br, cleanMsg, now, working.size))
    }

    fun listCommits(): List<VcsCommit> {
        val arr = loadMeta().optJSONArray("commits") ?: return emptyList()
        val out = mutableListOf<VcsCommit>()
        for (i in arr.length() - 1 downTo 0) {
            val o = arr.optJSONObject(i) ?: continue
            out.add(
                VcsCommit(
                    hash = o.optString("hash", ""),
                    branch = o.optString("branch", "main"),
                    message = o.optString("message", ""),
                    timestamp = o.optLong("timestamp", 0L),
                    fileCount = o.optInt("fileCount", 0)
                )
            )
        }
        return out
    }

    fun createBranch(branchName: String): Boolean {
        val clean = branchName.trim().replace(Regex("[^A-Za-z0-9_/-]"), "")
        if (clean.isEmpty()) return false
        val meta = loadMeta()
        val branches = meta.optJSONObject("branches") ?: JSONObject()
        if (branches.has(clean)) return false
        branches.put(clean, headHash(meta))
        meta.put("branches", branches)
        meta.put("currentBranch", clean)
        saveMeta(meta)
        return true
    }

    fun switchBranch(branchName: String): Boolean {
        val meta = loadMeta()
        val branches = meta.optJSONObject("branches") ?: return false
        if (!branches.has(branchName)) return false
        val targetHash = branches.optString(branchName, "")
        meta.put("currentBranch", branchName)
        saveMeta(meta)
        if (targetHash.isNotBlank()) {
            val snap = loadSnapshot(targetHash)
            for ((name, content) in snap) {
                File(projectDir, name).writeText(content)
            }
        }
        return true
    }

    fun rollbackFile(fileName: String): String? {
        val head = loadSnapshot(headHash())
        val prev = head[fileName] ?: return null
        File(projectDir, fileName).writeText(prev)
        return prev
    }

    fun recordLocalHistory(file: File, reason: String) {
        if (!file.exists() || !file.isFile) return
        ensureInit()
        val content = try { file.readText() } catch (_: Throwable) { return }
        val histFile = File(historyDir, "${file.name}.json")
        val arr = if (histFile.exists()) {
            try { JSONArray(histFile.readText()) } catch (_: Throwable) { JSONArray() }
        } else JSONArray()
        // Avoid duplicate consecutive snapshot
        if (arr.length() > 0 && arr.optJSONObject(arr.length() - 1)?.optString("content") == content) return
        arr.put(JSONObject().apply {
            put("id", "lh_${System.currentTimeMillis()}")
            put("fileName", file.name)
            put("reason", reason)
            put("timestamp", System.currentTimeMillis())
            put("content", content)
        })
        // Keep last 20 snapshots per file
        val trimmed = JSONArray()
        val start = (arr.length() - 20).coerceAtLeast(0)
        for (i in start until arr.length()) trimmed.put(arr.get(i))
        histFile.writeText(trimmed.toString())
    }

    fun listLocalHistory(fileName: String): List<HistorySnapshot> {
        ensureInit()
        val histFile = File(historyDir, "$fileName.json")
        if (!histFile.exists()) return emptyList()
        val arr = try { JSONArray(histFile.readText()) } catch (_: Throwable) { return emptyList() }
        val out = mutableListOf<HistorySnapshot>()
        for (i in arr.length() - 1 downTo 0) {
            val o = arr.optJSONObject(i) ?: continue
            out.add(
                HistorySnapshot(
                    id = o.optString("id", ""),
                    fileName = o.optString("fileName", fileName),
                    reason = o.optString("reason", "Save"),
                    timestamp = o.optLong("timestamp", 0L),
                    content = o.optString("content", "")
                )
            )
        }
        return out
    }

    fun formatTime(ts: Long): String = if (ts <= 0L) "" else timeFmt.format(Date(ts))
}
