package com.cforge.ide.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.eclipse.jgit.api.Git
import org.eclipse.jgit.lib.ProgressMonitor
import org.eclipse.jgit.transport.UsernamePasswordCredentialsProvider
import java.io.File

/**
 * Pure-JVM Git client powered by Eclipse JGit (EDL-1.0 / BSD-3-Clause, zero GPL).
 * Supports real HTTPS Clone, Pull, Push, Commit, and Status directly inside Android sandbox.
 */
object JGitClient {

    fun isGitRepo(dir: File): Boolean = File(dir, ".git").exists()

    fun remoteUrl(dir: File): String? {
        if (!isGitRepo(dir)) return null
        return try {
            Git.open(dir).use { git ->
                git.repository.config.getString("remote", "origin", "url")
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun creds(username: String, token: String): UsernamePasswordCredentialsProvider? {
        val t = token.trim()
        if (t.isEmpty()) return null
        val u = username.trim().ifEmpty { "token" }
        return UsernamePasswordCredentialsProvider(u, t)
    }

    suspend fun cloneRepo(
        url: String,
        projectsRoot: File,
        folderName: String = "",
        username: String = "",
        token: String = "",
        onProgress: (String) -> Unit = {}
    ): Result<File> = withContext(Dispatchers.IO) {
        try {
            val cleanUrl = url.trim()
            if (cleanUrl.isEmpty()) return@withContext Result.failure(IllegalArgumentException("Repository URL is empty"))
            val derived = folderName.trim().ifEmpty {
                cleanUrl.substringAfterLast('/').removeSuffix(".git")
            }.replace(Regex("[^A-Za-z0-9_-]"), "_").ifBlank { "ClonedRepo" }

            projectsRoot.mkdirs()
            var dest = File(projectsRoot, derived)
            if (dest.exists()) dest = File(projectsRoot, "${derived}_${System.currentTimeMillis() % 1000}")

            val cmd = Git.cloneRepository()
                .setURI(cleanUrl)
                .setDirectory(dest)
                .setProgressMonitor(object : ProgressMonitor {
                    override fun start(totalTasks: Int) {}
                    override fun beginTask(title: String?, totalWork: Int) {
                        if (!title.isNullOrBlank()) onProgress("Git: $title")
                    }
                    override fun update(completed: Int) {}
                    override fun endTask() {}
                    override fun isCancelled(): Boolean = false
                })
            creds(username, token)?.let { cmd.setCredentialsProvider(it) }
            cmd.call().close()
            Result.success(dest)
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    suspend fun pull(
        repoDir: File,
        username: String = "",
        token: String = ""
    ): Result<String> = withContext(Dispatchers.IO) {
        if (!isGitRepo(repoDir)) return@withContext Result.failure(IllegalStateException("Not a .git repository. Use Clone from GitHub first."))
        try {
            Git.open(repoDir).use { git ->
                val cmd = git.pull()
                creds(username, token)?.let { cmd.setCredentialsProvider(it) }
                val res = cmd.call()
                val msg = if (res.isSuccessful) {
                    "Pull OK (${res.mergeResult?.mergeStatus ?: "up-to-date"})"
                } else {
                    "Pull finished with issues: ${res.mergeResult?.mergeStatus}"
                }
                Result.success(msg)
            }
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    suspend fun commitAll(
        repoDir: File,
        message: String,
        authorName: String = "CForge User",
        authorEmail: String = "user@cforge.local"
    ): Result<String> = withContext(Dispatchers.IO) {
        if (!isGitRepo(repoDir)) return@withContext Result.failure(IllegalStateException("Not a .git repository"))
        try {
            Git.open(repoDir).use { git ->
                git.add().addFilepattern(".").call()
                val rev = git.commit()
                    .setMessage(message.trim().ifEmpty { "Update from CForge IDE" })
                    .setAuthor(authorName, authorEmail)
                    .setCommitter(authorName, authorEmail)
                    .call()
                Result.success("Committed ${rev.name.take(7)}: ${rev.shortMessage}")
            }
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    suspend fun push(
        repoDir: File,
        username: String = "",
        token: String = ""
    ): Result<String> = withContext(Dispatchers.IO) {
        if (!isGitRepo(repoDir)) return@withContext Result.failure(IllegalStateException("Not a .git repository"))
        try {
            Git.open(repoDir).use { git ->
                val cmd = git.push()
                creds(username, token)?.let { cmd.setCredentialsProvider(it) }
                val results = cmd.call()
                val summary = results.flatMap { it.remoteUpdates }.joinToString("; ") { "${it.remoteName}: ${it.status}" }
                Result.success(if (summary.isBlank()) "Push completed" else "Push: $summary")
            }
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    suspend fun statusSummary(repoDir: File): Result<String> = withContext(Dispatchers.IO) {
        if (!isGitRepo(repoDir)) return@withContext Result.failure(IllegalStateException("Not a .git repository"))
        try {
            Git.open(repoDir).use { git ->
                val st = git.status().call()
                val branch = git.repository.branch
                val sb = StringBuilder("On branch $branch\n")
                if (st.isClean) {
                    sb.append("nothing to commit, working tree clean")
                } else {
                    for (f in st.modified) sb.append("  M  $f\n")
                    for (f in st.added) sb.append("  A  $f\n")
                    for (f in st.untracked) sb.append("  ?? $f\n")
                    for (f in st.removed + st.missing) sb.append("  D  $f\n")
                }
                Result.success(sb.toString().trim())
            }
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }
}
