package com.cforge.ide.core

import java.io.File

data class CMakeTarget(
    val name: String,
    val sources: List<File>,
    val cppStandard: String = "c++17",
    val defines: List<String> = emptyList(),
    val includeDirs: List<File> = emptyList()
)

/**
 * CMakeLists.txt parser supporting:
 * - set(CMAKE_CXX_STANDARD 17/20/23)
 * - set(VAR src1.cpp src2.cpp ...) and ${VAR} expansion
 * - file(GLOB ...) / file(GLOB_RECURSE ...)
 * - add_library(libName [STATIC|SHARED|OBJECT] ...) + target_link_libraries(exe libName)
 * - add_executable(targetName ...), include_directories(...), target_include_directories(...),
 *   add_compile_definitions(...), target_compile_definitions(...)
 */
object CMakeParser {
    private val ADD_EXE_REGEX = Regex("""add_executable\s*\(\s*([^\s\)]+)\s+([^\)]+)\)""", RegexOption.IGNORE_CASE)
    private val ADD_LIB_REGEX = Regex("""add_library\s*\(\s*([^\s\)]+)\s+([^\)]+)\)""", RegexOption.IGNORE_CASE)
    private val LINK_LIB_REGEX = Regex("""target_link_libraries\s*\(\s*([^\s\)]+)\s+([^\)]+)\)""", RegexOption.IGNORE_CASE)
    private val SET_REGEX = Regex("""set\s*\(\s*([A-Za-z0-9_]+)\s+([^\)]+)\)""", RegexOption.IGNORE_CASE)
    private val GLOB_REGEX = Regex("""file\s*\(\s*(GLOB_RECURSE|GLOB)\s+([A-Za-z0-9_]+)\s+([^\)]+)\)""", RegexOption.IGNORE_CASE)
    private val STD_REGEX = Regex("""set\s*\(\s*CMAKE_CXX_STANDARD\s+(\d+)\s*\)""", RegexOption.IGNORE_CASE)
    private val DEF_REGEX = Regex("""(?:add_compile_definitions|target_compile_definitions)\s*\(\s*([^\)]+)\)""", RegexOption.IGNORE_CASE)
    private val INC_REGEX = Regex("""(?:include_directories|target_include_directories)\s*\(\s*([^\)]+)\)""", RegexOption.IGNORE_CASE)

    private val SRC_EXTS = setOf("cpp", "c", "cc", "cxx")
    private val KEYWORDS = setOf("PRIVATE", "PUBLIC", "INTERFACE", "STATIC", "SHARED", "OBJECT", "CONFIGURE_DEPENDS")

    fun parseTargets(projectDir: File): List<CMakeTarget> {
        val cmakeFile = File(projectDir, "CMakeLists.txt")
        if (!cmakeFile.exists()) return emptyList()
        val raw = cmakeFile.readText()
            .lines()
            .joinToString("\n") { line ->
                val hash = line.indexOf('#')
                if (hash >= 0) line.substring(0, hash) else line
            }

        val stdNum = STD_REGEX.find(raw)?.groupValues?.get(1) ?: "17"
        val cppStd = "c++$stdNum"

        // 1. Collect set(VAR ...) and file(GLOB / GLOB_RECURSE VAR ...)
        val vars = mutableMapOf<String, List<String>>()
        for (m in SET_REGEX.findAll(raw)) {
            val varName = m.groupValues[1].trim()
            if (varName.equals("CMAKE_CXX_STANDARD", true)) continue
            val vals = m.groupValues[2].trim().split(Regex("""\s+""")).map { it.trim('"', '\'') }.filter { it.isNotBlank() }
            vars[varName] = vals
        }
        for (m in GLOB_REGEX.findAll(raw)) {
            val isRecurse = m.groupValues[1].equals("GLOB_RECURSE", true)
            val varName = m.groupValues[2].trim()
            val patterns = m.groupValues[3].trim().split(Regex("""\s+"""))
                .map { it.trim('"', '\'') }
                .filter { it.isNotBlank() && it.uppercase() !in KEYWORDS }
            val matched = mutableListOf<String>()
            for (pat in patterns) {
                matched += expandGlob(projectDir, pat, isRecurse)
            }
            vars[varName] = matched.distinct()
        }

        fun expandTokens(body: String): List<String> {
            val rawTokens = body.trim().split(Regex("""\s+""")).map { it.trim('"', '\'') }.filter { it.isNotBlank() }
            val out = mutableListOf<String>()
            for (tok in rawTokens) {
                if (tok.uppercase() in KEYWORDS) continue
                val varMatch = Regex("""^\$\{([A-Za-z0-9_]+)\}$""").matchEntire(tok)
                if (varMatch != null) {
                    out += vars[varMatch.groupValues[1]].orEmpty()
                } else {
                    out += tok
                }
            }
            return out
        }

        // 2. Collect add_library sources
        val libSources = mutableMapOf<String, List<File>>()
        for (m in ADD_LIB_REGEX.findAll(raw)) {
            val libName = m.groupValues[1].trim()
            val files = expandTokens(m.groupValues[2])
                .map { File(projectDir, it) }
                .filter { it.exists() && it.isFile && it.extension.lowercase() in SRC_EXTS }
            if (files.isNotEmpty()) libSources[libName] = files
        }

        // 3. Collect target_link_libraries(exe lib1 lib2)
        val linkedLibs = mutableMapOf<String, MutableList<String>>()
        for (m in LINK_LIB_REGEX.findAll(raw)) {
            val tgt = m.groupValues[1].trim()
            val libs = expandTokens(m.groupValues[2])
            linkedLibs.getOrPut(tgt) { mutableListOf() }.addAll(libs)
        }

        val defines = DEF_REGEX.findAll(raw)
            .flatMap { expandTokens(it.groupValues[1]) }
            .filter { !it.contains('/') && it.none { c -> c == '.' } }
            .distinct()
            .toList()

        val incDirs = INC_REGEX.findAll(raw)
            .flatMap { expandTokens(it.groupValues[1]) }
            .map { File(projectDir, it) }
            .filter { it.exists() && it.isDirectory }
            .distinctBy { it.canonicalPath }
            .toList()

        val targets = mutableListOf<CMakeTarget>()
        for (m in ADD_EXE_REGEX.findAll(raw)) {
            val targetName = m.groupValues[1].trim()
            val files = expandTokens(m.groupValues[2])
                .map { File(projectDir, it) }
                .filter { it.exists() && it.isFile && it.extension.lowercase() in SRC_EXTS }
                .toMutableList()
            for (lib in linkedLibs[targetName].orEmpty()) {
                libSources[lib]?.let { files += it }
            }
            val dedup = files.distinctBy { it.canonicalPath }
            if (dedup.isNotEmpty()) {
                targets.add(CMakeTarget(targetName, dedup, cppStd, defines, incDirs))
            }
        }
        return targets
    }

    private fun expandGlob(root: File, pattern: String, recursive: Boolean): List<String> {
        val norm = pattern.replace('\\', '/').removePrefix("./")
        val sb = StringBuilder("^")
        var i = 0
        while (i < norm.length) {
            when {
                norm.startsWith("**/", i) -> { sb.append("(.*/)?"); i += 3 }
                norm[i] == '*' -> { sb.append("[^/]*"); i++ }
                norm[i] == '?' -> { sb.append("."); i++ }
                else -> { sb.append(Regex.escape(norm[i].toString())); i++ }
            }
        }
        sb.append("$")
        val rx = Regex(sb.toString())
        val rootPath = root.canonicalPath
        val walk = if (recursive || norm.contains("/")) root.walkTopDown().maxDepth(if (recursive) 6 else 3) else root.walkTopDown().maxDepth(1)
        return walk
            .filter { it.isFile }
            .map { it.canonicalPath.removePrefix(rootPath).removePrefix(File.separator).replace('\\', '/') }
            .filter { rx.matches(it) }
            .toList()
    }
}
