package com.cforge.ide.core

import android.content.Context
import android.system.Os
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.tukaani.xz.XZInputStream
import java.io.BufferedInputStream
import java.io.BufferedReader
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.GZIPInputStream

data class AptPackage(
    val name: String,
    val version: String,
    val filename: String,
    val size: Long,
    val depends: List<String>,
    val description: String
)

/**
 * Pure-Kotlin Termux APT repository client (0% GPL).
 * Connects directly to https://packages.termux.dev/apt/termux-main/ (aarch64),
 * resolves Depends recursively, extracts .deb (ar + data.tar.xz/gz) into filesDir/usr,
 * and manages installed package manifests.
 */
class TermuxAptClient(context: Context) {

    val usrDir = File(context.filesDir, "usr")
    private val cacheDir = File(context.cacheDir, "apt_cache")
    private val infoDir = File(usrDir, "var/lib/dpkg/info")
    private val indexGzFile = File(usrDir, "var/lib/apt/Packages.gz")
    private val etagFile = File(usrDir, "var/lib/apt/Packages.etag")

    private var preferredMirror: String = "Cloudflare"

    fun setPreferredMirror(name: String) {
        preferredMirror = name
    }

    private fun orderedMirrors(): List<String> {
        val cf = "https://packages-cf.termux.dev/apt/termux-main"
        val fcix = "https://mirror.fcix.net/termux/termux-main"
        val ustc = "https://mirrors.ustc.edu.cn/termux/apt/termux-main"
        return when (preferredMirror) {
            "FCIX" -> listOf(fcix, cf, ustc)
            "USTC" -> listOf(ustc, cf, fcix)
            else -> listOf(cf, fcix, ustc)
        }
    }

    private var cachedIndex: Map<String, AptPackage>? = null

    init {
        usrDir.mkdirs()
        File(usrDir, "bin").mkdirs()
        File(usrDir, "lib").mkdirs()
        infoDir.mkdirs()
        indexGzFile.parentFile?.mkdirs()
        cacheDir.mkdirs()
    }

    fun isInstalled(pkgName: String): Boolean = File(infoDir, "$pkgName.ver").exists()

    fun listInstalled(): List<Pair<String, String>> {
        val files = infoDir.listFiles { f -> f.name.endsWith(".ver") } ?: return emptyList()
        return files.map { f ->
            f.name.removeSuffix(".ver") to f.readText().trim()
        }.sortedBy { it.first }
    }

    suspend fun updateIndex(onLog: (String) -> Unit = {}): Result<Int> = withContext(Dispatchers.IO) {
        var lastErr: Throwable? = null
        val t0 = System.currentTimeMillis()
        for (mirror in orderedMirrors()) {
            try {
                val host = mirror.removePrefix("https://").substringBefore("/")
                onLog("Updating index ($host)...")
                val gzUrl = "$mirror/dists/stable/main/binary-aarch64/Packages.gz"
                val prevEtag = if (indexGzFile.exists() && etagFile.exists()) etagFile.readText().trim() else null
                val conn = openConn(gzUrl, prevEtag)
                val code = conn.responseCode
                if (code == 304 && indexGzFile.exists()) {
                    conn.disconnect()
                    val map = loadIndex()
                    val dt = (System.currentTimeMillis() - t0) / 1000.0
                    onLog("Index already up to date (${map.size} ARM64 packages, ${"%.2f".format(dt)}s).")
                    return@withContext Result.success(map.size)
                }
                if (code !in 200..299) {
                    conn.disconnect()
                    throw IllegalStateException("HTTP $code from $host")
                }
                val newEtag = conn.getHeaderField("ETag")
                val gzBytes = conn.inputStream.use { rawIn ->
                    val baos = ByteArrayOutputStream(800 * 1024)
                    val buf = ByteArray(32768)
                    while (true) {
                        val r = rawIn.read(buf)
                        if (r <= 0) break
                        baos.write(buf, 0, r)
                    }
                    baos.toByteArray()
                }
                conn.disconnect()
                indexGzFile.parentFile?.mkdirs()
                FileOutputStream(indexGzFile).use { it.write(gzBytes) }
                if (!newEtag.isNullOrBlank()) etagFile.writeText(newEtag)
                cachedIndex = parseIndexStream(GZIPInputStream(ByteArrayInputStream(gzBytes)))
                val map = cachedIndex!!
                val dt = (System.currentTimeMillis() - t0) / 1000.0
                onLog("Updated ${map.size} ARM64 packages (${gzBytes.size / 1024} KB in ${"%.2f".format(dt)}s).")
                return@withContext Result.success(map.size)
            } catch (t: Throwable) {
                lastErr = t
                onLog("Mirror failed (${t.message}), trying next...")
            }
        }
        Result.failure(lastErr ?: IllegalStateException("Failed to fetch Termux repo index"))
    }

    private fun loadIndex(): Map<String, AptPackage> {
        cachedIndex?.let { return it }
        if (!indexGzFile.exists()) return emptyMap()
        val map = GZIPInputStream(BufferedInputStream(FileInputStream(indexGzFile), 32768)).use {
            parseIndexStream(it)
        }
        cachedIndex = map
        return map
    }

    private fun parseIndexStream(ins: InputStream): Map<String, AptPackage> {
        val result = LinkedHashMap<String, AptPackage>(3072)
        BufferedReader(InputStreamReader(ins, Charsets.UTF_8), 65536).use { br ->
            var name = ""
            var version = ""
            var filename = ""
            var size = 0L
            var depends = emptyList<String>()
            var desc = ""

            fun flush() {
                if (name.isNotEmpty() && filename.isNotEmpty()) {
                    result[name] = AptPackage(name, version, filename, size, depends, desc)
                }
                name = ""; version = ""; filename = ""; size = 0L; depends = emptyList(); desc = ""
            }

            while (true) {
                val line = br.readLine() ?: break
                if (line.isEmpty()) {
                    flush()
                    continue
                }
                when {
                    line.startsWith("Package: ") -> name = line.substring(9).trim()
                    line.startsWith("Version: ") -> version = line.substring(9).trim()
                    line.startsWith("Filename: ") -> filename = line.substring(10).trim()
                    line.startsWith("Size: ") -> size = line.substring(6).trim().toLongOrNull() ?: 0L
                    line.startsWith("Depends: ") -> {
                        depends = line.substring(9).split(",").mapNotNull { part ->
                            val firstAlt = part.substringBefore("|").trim()
                            val pkg = firstAlt.substringBefore(" ").substringBefore("(").trim()
                            pkg.takeIf { it.isNotEmpty() }
                        }
                    }
                    line.startsWith("Description: ") -> desc = line.substring(13).trim()
                }
            }
            flush()
        }
        return result
    }

    suspend fun search(query: String, limit: Int = 30): Result<List<AptPackage>> = withContext(Dispatchers.IO) {
        if (!indexGzFile.exists()) {
            val upd = updateIndex()
            if (upd.isFailure) return@withContext Result.failure(upd.exceptionOrNull()!!)
        }
        val q = query.trim().lowercase()
        val map = loadIndex()
        val matches = map.values.filter {
            q.isEmpty() || it.name.lowercase().contains(q) || it.description.lowercase().contains(q)
        }.sortedWith(compareBy<AptPackage> { !it.name.equals(q, true) }.thenBy { !it.name.startsWith(q, true) }.thenBy { it.name })
            .take(limit)
        Result.success(matches)
    }

    suspend fun install(
        pkgName: String,
        onLog: (String) -> Unit
    ): Result<Int> = withContext(Dispatchers.IO) {
        try {
            if (!indexGzFile.exists()) {
                val upd = updateIndex(onLog)
                if (upd.isFailure) return@withContext Result.failure(upd.exceptionOrNull()!!)
            }
            val index = loadIndex()
            if (!index.containsKey(pkgName)) {
                return@withContext Result.failure(IllegalArgumentException("Package '$pkgName' not found in Termux ARM64 repo. Run 'pkg search $pkgName'."))
            }

            // Skip base Android/Termux virtuals or already-bundled bionic libs that would break or aren't needed
            val skipBase = setOf("termux-exec", "termux-tools", "termux-licenses", "debianutils", "dash", "bash")

            // Topological dependency resolution (DFS)
            val toInstall = ArrayList<AptPackage>()
            val visited = HashSet<String>()
            fun resolve(name: String) {
                if (!visited.add(name)) return
                if (name in skipBase || isInstalled(name)) return
                val pkg = index[name] ?: return
                for (dep in pkg.depends) {
                    resolve(dep)
                }
                toInstall.add(pkg)
            }
            resolve(pkgName)

            if (toInstall.isEmpty()) {
                onLog("'$pkgName' is already installed.")
                return@withContext Result.success(0)
            }

            val totalKb = toInstall.sumOf { it.size } / 1024
            onLog("Installing ${toInstall.size} package(s) (~${totalKb} KB): ${toInstall.joinToString(" ") { it.name }}")

            for ((i, pkg) in toInstall.withIndex()) {
                onLog("[${i + 1}/${toInstall.size}] Downloading ${pkg.name} (${pkg.version})...")
                val debFile = downloadDeb(pkg)
                onLog("[${i + 1}/${toInstall.size}] Extracting ${pkg.name}...")
                val installedPaths = extractDeb(debFile)
                debFile.delete()
                File(infoDir, "${pkg.name}.list").writeText(installedPaths.joinToString("\n"))
                File(infoDir, "${pkg.name}.ver").writeText(pkg.version)
            }

            Result.success(toInstall.size)
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    suspend fun remove(pkgName: String): Result<Int> = withContext(Dispatchers.IO) {
        val listFile = File(infoDir, "$pkgName.list")
        val verFile = File(infoDir, "$pkgName.ver")
        if (!verFile.exists()) {
            return@withContext Result.failure(IllegalArgumentException("Package '$pkgName' is not installed."))
        }
        var removed = 0
        if (listFile.exists()) {
            val lines = listFile.readLines().reversed()
            for (rel in lines) {
                if (rel.isBlank()) continue
                val f = File(usrDir, rel)
                if (!f.isDirectory && f.delete()) removed++
            }
            listFile.delete()
        }
        verFile.delete()
        Result.success(removed)
    }

    private fun downloadDeb(pkg: AptPackage): File {
        var lastErr: Throwable? = null
        val outFile = File(cacheDir, "${pkg.name}.deb")
        for (mirror in orderedMirrors()) {
            try {
                val conn = openConn("$mirror/${pkg.filename}")
                if (conn.responseCode in 200..299) {
                    conn.inputStream.use { input ->
                        FileOutputStream(outFile).use { out -> input.copyTo(out, 32768) }
                    }
                    conn.disconnect()
                    return outFile
                }
                conn.disconnect()
            } catch (t: Throwable) {
                lastErr = t
            }
        }
        throw lastErr ?: IllegalStateException("Failed to download ${pkg.filename}")
    }

    private fun extractDeb(debFile: File): List<String> {
        FileInputStream(debFile).use { fis ->
            val bis = BufferedInputStream(fis, 65536)
            val magic = ByteArray(8)
            readFully(bis, magic)
            if (String(magic, Charsets.US_ASCII) != "!<arch>\n") {
                throw IllegalStateException("Invalid .deb ar magic")
            }
            val hdr = ByteArray(60)
            while (true) {
                val r = readUpTo(bis, hdr)
                if (r < 60) break
                val memberName = String(hdr, 0, 16, Charsets.US_ASCII).trim().trimEnd('/')
                val sizeStr = String(hdr, 48, 10, Charsets.US_ASCII).trim()
                val memberSize = sizeStr.toLongOrNull() ?: break

                if (memberName.startsWith("data.tar")) {
                    val limited = BoundedInputStream(bis, memberSize)
                    val tarIn: InputStream = when {
                        memberName.endsWith(".xz") -> XZInputStream(limited)
                        memberName.endsWith(".gz") -> GZIPInputStream(limited)
                        else -> limited
                    }
                    return extractTar(tarIn)
                } else {
                    skipFully(bis, memberSize + (memberSize and 1L))
                }
            }
        }
        throw IllegalStateException("No data.tar.* member found in .deb")
    }

    private fun extractTar(tarIn: InputStream): List<String> {
        val installed = ArrayList<String>()
        val hdr = ByteArray(512)
        val termuxPrefix = "data/data/com.termux/files/usr/"
        var gnuLongName: String? = null
        var gnuLongLink: String? = null
        var paxPath: String? = null
        var paxLink: String? = null

        while (true) {
            val n = readUpTo(tarIn, hdr)
            if (n < 512) break
            if (hdr.all { it == 0.toByte() }) break

            val typeFlag = hdr[156].toInt().toChar()
            val size = parseTarSize(hdr, 124, 12)
            val mode = parseOctal(hdr, 100, 8).toInt()

            if (typeFlag == 'L' || typeFlag == 'K') {
                val data = readExactBytes(tarIn, size)
                val str = String(data, Charsets.UTF_8).trimEnd('\u0000')
                if (typeFlag == 'L') gnuLongName = str else gnuLongLink = str
                skipTarPadding(tarIn, size)
                continue
            }
            if (typeFlag == 'x' || typeFlag == 'g') {
                val data = readExactBytes(tarIn, size)
                if (typeFlag == 'x') {
                    val text = String(data, Charsets.UTF_8)
                    for (line in text.lineSequence()) {
                        val sp = line.indexOf(' ')
                        if (sp > 0) {
                            val kv = line.substring(sp + 1)
                            if (kv.startsWith("path=")) paxPath = kv.removePrefix("path=")
                            else if (kv.startsWith("linkpath=")) paxLink = kv.removePrefix("linkpath=")
                        }
                    }
                }
                skipTarPadding(tarIn, size)
                continue
            }

            val rawName = paxPath ?: gnuLongName ?: buildTarName(hdr)
            val rawLink = paxLink ?: gnuLongLink ?: readCString(hdr, 157, 100)
            gnuLongName = null; gnuLongLink = null; paxPath = null; paxLink = null

            val clean = rawName.removePrefix("./").removePrefix("/")
            val rel = if (clean.startsWith(termuxPrefix)) {
                clean.removePrefix(termuxPrefix)
            } else if (clean == "data/data/com.termux/files/usr" || clean.startsWith("data/data/com.termux/files/")) {
                skipTarData(tarIn, size)
                continue
            } else {
                clean
            }

            if (rel.isEmpty() || rel.contains("..")) {
                skipTarData(tarIn, size)
                continue
            }

            val dest = File(usrDir, rel)
            when (typeFlag) {
                '5' -> {
                    dest.mkdirs()
                    skipTarData(tarIn, size)
                }
                '2' -> {
                    dest.parentFile?.mkdirs()
                    dest.delete()
                    val fixedTarget = rawLink.replace("/data/data/com.termux/files/usr", usrDir.absolutePath)
                    try {
                        Os.symlink(fixedTarget, dest.absolutePath)
                        installed.add(rel)
                    } catch (_: Throwable) {}
                    skipTarData(tarIn, size)
                }
                '1' -> {
                    dest.parentFile?.mkdirs()
                    dest.delete()
                    val cleanLink = rawLink.removePrefix("./").removePrefix("/").removePrefix(termuxPrefix)
                    val src = File(usrDir, cleanLink)
                    if (src.exists()) {
                        try {
                            Os.link(src.absolutePath, dest.absolutePath)
                            installed.add(rel)
                        } catch (_: Throwable) {
                            src.copyTo(dest, overwrite = true)
                            dest.setExecutable(src.canExecute(), false)
                            installed.add(rel)
                        }
                    }
                    skipTarData(tarIn, size)
                }
                '0', '\u0000' -> {
                    dest.parentFile?.mkdirs()
                    dest.delete()
                    if (size <= 256 * 1024 && (rel.startsWith("bin/") || rel.startsWith("libexec/"))) {
                        val bytes = readExactBytes(tarIn, size)
                        val patched = patchShebangIfScript(bytes)
                        FileOutputStream(dest).use { it.write(patched) }
                    } else {
                        FileOutputStream(dest).use { out ->
                            copyExact(tarIn, out, size)
                        }
                    }
                    skipTarPadding(tarIn, size)
                    if ((mode and 0x49) != 0 || rel.startsWith("bin/") || rel.startsWith("libexec/")) {
                        dest.setExecutable(true, false)
                    }
                    installed.add(rel)
                }
                else -> {
                    skipTarData(tarIn, size)
                }
            }
        }
        return installed
    }

    private fun patchShebangIfScript(bytes: ByteArray): ByteArray {
        if (bytes.size < 4 || bytes[0] != '#'.code.toByte() || bytes[1] != '!'.code.toByte()) return bytes
        val nl = bytes.indexOf('\n'.code.toByte())
        val firstLineEnd = if (nl in 2..256) nl else return bytes
        val firstLine = String(bytes, 0, firstLineEnd, Charsets.UTF_8)
        if (!firstLine.contains("/data/data/com.termux/files/usr")) return bytes
        val newFirst = if (firstLine.trim() == "#!/data/data/com.termux/files/usr/bin/sh") {
            "#!/system/bin/sh"
        } else {
            firstLine.replace("/data/data/com.termux/files/usr", usrDir.absolutePath)
        }
        val out = ByteArrayOutputStream(bytes.size + 32)
        out.write(newFirst.toByteArray(Charsets.UTF_8))
        out.write(bytes, firstLineEnd, bytes.size - firstLineEnd)
        return out.toByteArray()
    }

    private fun openConn(urlStr: String, ifNoneMatch: String? = null): HttpURLConnection {
        var current = urlStr
        repeat(5) {
            val conn = (URL(current).openConnection() as HttpURLConnection)
            conn.connectTimeout = 6000
            conn.readTimeout = 20000
            conn.instanceFollowRedirects = false
            conn.setRequestProperty("User-Agent", "Termux-APT/1.0")
            conn.setRequestProperty("Accept-Encoding", "identity")
            if (!ifNoneMatch.isNullOrBlank()) {
                conn.setRequestProperty("If-None-Match", ifNoneMatch)
            }
            val code = conn.responseCode
            if (code in listOf(301, 302, 303, 307, 308)) {
                val loc = conn.getHeaderField("Location")
                conn.disconnect()
                if (loc.isNullOrBlank()) return conn
                current = URL(URL(current), loc).toString()
            } else {
                return conn
            }
        }
        throw IllegalStateException("Too many redirects for $urlStr")
    }

    private fun buildTarName(hdr: ByteArray): String {
        val name = readCString(hdr, 0, 100)
        val prefix = readCString(hdr, 345, 155)
        return if (prefix.isNotEmpty()) "$prefix/$name" else name
    }

    private fun readCString(buf: ByteArray, off: Int, len: Int): String {
        var end = off
        val max = off + len
        while (end < max && buf[end] != 0.toByte()) end++
        return String(buf, off, end - off, Charsets.UTF_8)
    }

    private fun parseOctal(buf: ByteArray, off: Int, len: Int): Long {
        var res = 0L
        val end = off + len
        var i = off
        while (i < end && (buf[i] == ' '.code.toByte() || buf[i] == 0.toByte())) i++
        while (i < end && buf[i] in '0'.code.toByte()..'7'.code.toByte()) {
            res = (res shl 3) or (buf[i] - '0'.code.toByte()).toLong()
            i++
        }
        return res
    }

    private fun parseTarSize(buf: ByteArray, off: Int, len: Int): Long {
        if ((buf[off].toInt() and 0x80) != 0) {
            var res = 0L
            for (i in 1 until len) {
                res = (res shl 8) or (buf[off + i].toInt() and 0xFF).toLong()
            }
            return res
        }
        return parseOctal(buf, off, len)
    }

    private fun readUpTo(ins: InputStream, buf: ByteArray): Int {
        var total = 0
        while (total < buf.size) {
            val r = ins.read(buf, total, buf.size - total)
            if (r <= 0) break
            total += r
        }
        return total
    }

    private fun readFully(ins: InputStream, buf: ByteArray) {
        if (readUpTo(ins, buf) < buf.size) throw IllegalStateException("Unexpected EOF")
    }

    private fun readExactBytes(ins: InputStream, size: Long): ByteArray {
        val arr = ByteArray(size.toInt())
        readFully(ins, arr)
        return arr
    }

    private fun copyExact(ins: InputStream, out: FileOutputStream, size: Long) {
        val buf = ByteArray(16384)
        var rem = size
        while (rem > 0) {
            val toRead = minOf(buf.size.toLong(), rem).toInt()
            val r = ins.read(buf, 0, toRead)
            if (r <= 0) break
            out.write(buf, 0, r)
            rem -= r
        }
    }

    private fun skipFully(ins: InputStream, count: Long) {
        var rem = count
        val scratch = ByteArray(8192)
        while (rem > 0) {
            val r = ins.read(scratch, 0, minOf(scratch.size.toLong(), rem).toInt())
            if (r <= 0) break
            rem -= r
        }
    }

    private fun skipTarPadding(ins: InputStream, size: Long) {
        val rem = (512L - (size % 512L)) % 512L
        if (rem > 0) skipFully(ins, rem)
    }

    private fun skipTarData(ins: InputStream, size: Long) {
        if (size > 0) {
            skipFully(ins, size)
            skipTarPadding(ins, size)
        }
    }

    private class BoundedInputStream(private val ins: InputStream, private var remaining: Long) : InputStream() {
        override fun read(): Int {
            if (remaining <= 0) return -1
            val b = ins.read()
            if (b >= 0) remaining--
            return b
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (remaining <= 0) return -1
            val toRead = minOf(len.toLong(), remaining).toInt()
            val r = ins.read(b, off, toRead)
            if (r > 0) remaining -= r
            return r
        }
    }
}
