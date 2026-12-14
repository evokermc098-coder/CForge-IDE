package com.cforge.ide.core

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipInputStream

data class DiagnosticItem(
    val file: String,
    val line: Int,
    val column: Int,
    val severity: String, // "error" | "warning" | "note"
    val message: String
)

data class BuildResult(
    val success: Boolean,
    val outputBinary: File?,
    val log: String,
    val diagnostics: List<DiagnosticItem>,
    val durationMs: Long
)

class ToolchainManager(private val context: Context) {
    private val sysrootDir = File(context.filesDir, "sysroot")
    private val sysrootStamp = File(sysrootDir, ".v3_ready")
    val cmakeShareDir = File(context.filesDir, "cmake_share")
    private val cmakeShareStamp = File(cmakeShareDir, ".v1_ready")
    val binDir = File(context.filesDir, "bin")
    val buildDir = File(context.filesDir, "build_out")
    val packagesIncludeDir = File(context.filesDir, "packages/include")
    val cmakeToolchainFile: File get() = File(sysrootDir, "cforge_toolchain.cmake")

    val nativeLibDir: String get() = context.applicationInfo.nativeLibraryDir
    val clangBin: File get() = File(nativeLibDir, "libclang_bin.so")
    val lldBin: File get() = File(nativeLibDir, "liblld_bin.so")
    val clangdBin: File get() = File(nativeLibDir, "libclangd_bin.so")
    val lldbBin: File get() = File(nativeLibDir, "liblldb_bin.so")
    val lldbServerBin: File get() = File(nativeLibDir, "liblldb_server.so")
    val cmakeBin: File get() = File(nativeLibDir, "libcmake_bin.so")
    val ninjaBin: File get() = File(nativeLibDir, "libninja_bin.so")
    val framebufferFile: File get() = File(context.cacheDir, "cforge_fb.bin")
    val eventFile: File get() = File(context.cacheDir, "cforge_events.bin")

    suspend fun ensureSysroot(onStatus: (String) -> Unit): Boolean = withContext(Dispatchers.IO) {
        try {
            if (!sysrootStamp.exists()) {
                onStatus("Extracting arm64-v8a C/C++ sysroot, libunwind & Desktop shims...")
                if (sysrootDir.exists()) sysrootDir.deleteRecursively()
                sysrootDir.mkdirs()
                extractZipAsset("sysroot.zip", sysrootDir)
                sysrootStamp.writeText("ok")
            }
            if (!cmakeShareStamp.exists()) {
                onStatus("Extracting CMake 4.5 modules...")
                if (cmakeShareDir.exists()) cmakeShareDir.deleteRecursively()
                cmakeShareDir.mkdirs()
                extractZipAsset("cmake_share.zip", cmakeShareDir)
                cmakeShareStamp.writeText("ok")
            }
            ensureCliWrappersAndToolchain()
            onStatus("Toolchain ready (Clang 21 + CMake 4.5 + Ninja + LLDB 21).")
            true
        } catch (e: Exception) {
            onStatus("Toolchain init failed: ${e.message}")
            false
        }
    }

    private fun extractZipAsset(assetName: String, destDir: File) {
        context.assets.open(assetName).use { raw ->
            ZipInputStream(raw.buffered()).use { zis ->
                val buf = ByteArray(32768)
                var entry = zis.nextEntry
                while (entry != null) {
                    val outFile = File(destDir, entry.name)
                    if (entry.isDirectory) {
                        outFile.mkdirs()
                    } else {
                        outFile.parentFile?.mkdirs()
                        FileOutputStream(outFile).use { fos ->
                            var r = zis.read(buf)
                            while (r != -1) {
                                fos.write(buf, 0, r)
                                r = zis.read(buf)
                            }
                        }
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }
        }
    }

    fun ensureCliWrappersAndToolchain() {
        binDir.mkdirs()
        packagesIncludeDir.mkdirs()
        val nd = nativeLibDir
        val sys = sysrootDir.absolutePath
        val pkgInc = packagesIncludeDir.absolutePath
        val lib29 = "$sys/usr/lib/aarch64-linux-android/29"
        val libArch = "$sys/usr/lib/aarch64-linux-android"
        val cachePath = context.cacheDir.absolutePath

        fun writeExec(name: String, content: String) {
            val f = File(binDir, name)
            f.writeText(content.replace("\r\n", "\n"))
            f.setExecutable(true, false)
        }

        fun makeClangWrapper(isCpp: Boolean): String {
            val modeFlag = if (isCpp) "-x c++ -std=c++17 -nostdinc++ -isystem \"$sys/usr/include/c++/v1\"" else ""
            val cppLibs = if (isCpp) "\"$libArch/libc++_static.a\" \"$libArch/libc++abi.a\" \"$libArch/libunwind.a\"" else ""
            return """#!/system/bin/sh
ND="$nd"
SYS="$sys"
export LD_LIBRARY_PATH="${'$'}ND"
export TMPDIR="${'$'}{TMPDIR:-$cachePath}"
COMPILE_ONLY=0
OUT_BIN="a.out"
SRCS=""
OBJS=""
CFLAGS=""
LFLAGS=""
EXPECT_O=0
for arg in "${'$'}@"; do
  if [ "${'$'}EXPECT_O" = "1" ]; then
    OUT_BIN="${'$'}arg"
    EXPECT_O=0
    continue
  fi
  case "${'$'}arg" in
    -c|-E|-S|--version|-v|-dM|-M|-MM) COMPILE_ONLY=1 ;;
    -o) EXPECT_O=1 ;;
    *.o|*.a) OBJS="${'$'}OBJS \"${'$'}arg\"" ;;
    *.cpp|*.cc|*.cxx|*.c) SRCS="${'$'}SRCS \"${'$'}arg\"" ;;
    -l*|-L*|-Wl,*) LFLAGS="${'$'}LFLAGS \"${'$'}arg\"" ;;
    *) CFLAGS="${'$'}CFLAGS \"${'$'}arg\"" ;;
  esac
done
BASE_INC="--target=aarch64-linux-android29 -fPIE -nostdinc -isystem \"$sys/include/compat\" -isystem \"$pkgInc\" $modeFlag -isystem \"$sys/clang_include\" -isystem \"$sys/usr/include\" -isystem \"$sys/usr/include/aarch64-linux-android\""
if [ "${'$'}COMPILE_ONLY" = "1" ]; then
  exec "${'$'}ND/libclang_bin.so" --target=aarch64-linux-android29 -fPIE -nostdinc -isystem "$sys/include/compat" -isystem "$pkgInc" ${if (isCpp) "-nostdinc++ -isystem \"$sys/usr/include/c++/v1\"" else ""} -isystem "$sys/clang_include" -isystem "$sys/usr/include" -isystem "$sys/usr/include/aarch64-linux-android" "${'$'}@"
fi
TMP_OBJS=""
if [ -n "${'$'}SRCS" ]; then
  IDX=0
  eval "set -- ${'$'}SRCS"
  for s in "${'$'}@"; do
    IDX=$((IDX + 1))
    TO="${'$'}TMPDIR/cforge_cli_${'$'}${'$'}_${'$'}IDX.o"
    eval "\"${'$'}ND/libclang_bin.so\" ${'$'}BASE_INC ${'$'}CFLAGS -c \"${'$'}s\" -o \"${'$'}TO\"" || exit $?
    TMP_OBJS="${'$'}TMP_OBJS \"${'$'}TO\""
  done
fi
eval "\"${'$'}ND/liblld_bin.so\" -flavor gnu -pie -z nocopyreloc --eh-frame-hdr -m aarch64linux -dynamic-linker /system/bin/linker64 -o \"${'$'}OUT_BIN\" \"$lib29/crtbegin_dynamic.o\" ${'$'}OBJS ${'$'}TMP_OBJS -L\"$lib29\" -L\"$libArch\" $cppLibs \"$libArch/libclang_rt.builtins-aarch64-android.a\" ${'$'}LFLAGS -lc -lm -ldl \"$lib29/crtend_android.o\""
RC=$?
if [ -n "${'$'}TMP_OBJS" ]; then
  eval "rm -f ${'$'}TMP_OBJS"
fi
[ "${'$'}RC" = "0" ] && chmod 755 "${'$'}OUT_BIN"
exit ${'$'}RC
"""
        }

        writeExec("clang++", makeClangWrapper(true))
        writeExec("clang", makeClangWrapper(false))
        writeExec("ld.lld", "#!/system/bin/sh\nexport LD_LIBRARY_PATH=\"$nd\"\nexec \"$nd/liblld_bin.so\" -flavor gnu \"\$@\"\n")
        writeExec("ninja", "#!/system/bin/sh\nexport LD_LIBRARY_PATH=\"$nd\"\nexec \"$nd/libninja_bin.so\" \"\$@\"\n")

        // Create symlink layout files/share/cmake-4.5 & files/bin/cmake_real so CMake resolves CMAKE_ROOT natively via argv[0]
        val shareDir = File(context.filesDir, "share").apply { mkdirs() }
        val cmakeShareLink = File(shareDir, "cmake-4.5")
        val cmakeRealLink = File(binDir, "cmake_real")
        try {
            cmakeShareLink.delete()
            android.system.Os.symlink(cmakeShareDir.absolutePath, cmakeShareLink.absolutePath)
        } catch (_: Throwable) {}
        try {
            cmakeRealLink.delete()
            android.system.Os.symlink(cmakeBin.absolutePath, cmakeRealLink.absolutePath)
        } catch (_: Throwable) {}

        writeExec(
            "cmake",
            """#!/system/bin/sh
export LD_LIBRARY_PATH="$nd"
export PREFIX="$sys/usr"
IS_ACTION=0
HAS_TC=0
HAS_GEN=0
for a in "${'$'}@"; do
  case "${'$'}a" in
    --build|--install|--version|--help|-E|-P|--open|--find-package) IS_ACTION=1 ;;
    -DCMAKE_TOOLCHAIN_FILE=*) HAS_TC=1 ;;
    -G*) HAS_GEN=1 ;;
  esac
done
if [ "${'$'}IS_ACTION" = "0" ]; then
  EXTRA=""
  [ "${'$'}HAS_TC" = "0" ] && EXTRA="${'$'}EXTRA -DCMAKE_TOOLCHAIN_FILE=${cmakeToolchainFile.absolutePath}"
  [ "${'$'}HAS_GEN" = "0" ] && EXTRA="${'$'}EXTRA -G Ninja"
  exec "${cmakeRealLink.absolutePath}" ${'$'}EXTRA "${'$'}@"
fi
exec "${cmakeRealLink.absolutePath}" "${'$'}@"
"""
        )
        writeExec("lldb", "#!/system/bin/sh\nexport LD_LIBRARY_PATH=\"$nd\"\nexport LLDB_DEBUGSERVER_PATH=\"$nd/liblldb_server.so\"\nexec \"$nd/liblldb_bin.so\" --no-lldbinit --script-language none \"\$@\"\n")

        cmakeToolchainFile.writeText(
            """set(CMAKE_SYSTEM_NAME Linux)
set(CMAKE_SYSTEM_PROCESSOR aarch64)
set(CMAKE_C_COMPILER "${binDir.absolutePath}/clang" CACHE FILEPATH "" FORCE)
set(CMAKE_CXX_COMPILER "${binDir.absolutePath}/clang++" CACHE FILEPATH "" FORCE)
set(CMAKE_MAKE_PROGRAM "${binDir.absolutePath}/ninja" CACHE FILEPATH "" FORCE)
set(CMAKE_C_COMPILER_WORKS TRUE)
set(CMAKE_CXX_COMPILER_WORKS TRUE)
set(CMAKE_TRY_COMPILE_TARGET_TYPE STATIC_LIBRARY)
set(CMAKE_EXPORT_COMPILE_COMMANDS ON)
"""
        )
    }

    fun baseEnv(extraEnvRaw: String = ""): Map<String, String> {
        val usrDir = File(context.filesDir, "usr")
        val m = mutableMapOf(
            "LD_LIBRARY_PATH" to "${usrDir.absolutePath}/lib:$nativeLibDir",
            "PATH" to "${binDir.absolutePath}:${usrDir.absolutePath}/bin:$nativeLibDir:/system/bin:/system/xbin",
            "PREFIX" to usrDir.absolutePath,
            "XDG_DATA_DIRS" to "${usrDir.absolutePath}/share",
            "XDG_CONFIG_HOME" to File(context.filesDir, ".config").absolutePath,
            "TMPDIR" to context.cacheDir.absolutePath,
            "HOME" to context.filesDir.absolutePath,
            "TERM" to "xterm-256color",
            "CC" to "${binDir.absolutePath}/clang",
            "CXX" to "${binDir.absolutePath}/clang++",
            "CMAKE_ROOT" to cmakeShareDir.absolutePath,
            "CFORGE_TOOLCHAIN_FILE" to cmakeToolchainFile.absolutePath,
            "CFORGE_FB_FILE" to framebufferFile.absolutePath,
            "CFORGE_EVENT_FILE" to eventFile.absolutePath,
            "LLDB_DEBUGSERVER_PATH" to lldbServerBin.absolutePath
        )
        if (extraEnvRaw.isNotBlank()) {
            for (pair in extraEnvRaw.split(';', '\n')) {
                val eq = pair.indexOf('=')
                if (eq > 0) {
                    val k = pair.substring(0, eq).trim()
                    val v = pair.substring(eq + 1).trim()
                    if (k.isNotEmpty()) m[k] = v
                }
            }
        }
        return m
    }

    fun compileFlagsFor(
        file: File,
        projectDir: File,
        cppStandard: String = "c++17",
        cStandard: String = "c17",
        debugMode: Boolean = true,
        optLevel: String = "-O2",
        warningsAsErrors: Boolean = false,
        defines: List<String> = emptyList(),
        extraIncludes: List<File> = emptyList(),
        extraFlags: List<String> = emptyList()
    ): List<String> {
        val isCpp = !file.name.endsWith(".c", ignoreCase = true)
        val usrInc = File(sysrootDir, "usr/include").absolutePath
        val cppInc = File(sysrootDir, "usr/include/c++/v1").absolutePath
        val archInc = File(sysrootDir, "usr/include/aarch64-linux-android").absolutePath
        val compatInc = File(sysrootDir, "include/compat").absolutePath
        val clangInc = File(sysrootDir, "clang_include").absolutePath

        val args = mutableListOf(
            if (isCpp) "clang++" else "clang",
            "--target=aarch64-linux-android29",
            "-fPIE",
            if (debugMode) "-g" else optLevel,
            if (debugMode) "-O0" else "-DNDEBUG",
            "-Wall",
            "-fno-color-diagnostics",
            "-nostdinc",
            "-I", projectDir.absolutePath,
            "-isystem", compatInc
        )
        if (warningsAsErrors) args += "-Werror"
        if (packagesIncludeDir.exists()) args += listOf("-isystem", packagesIncludeDir.absolutePath)
        for (d in defines) args += "-D$d"
        for (inc in extraIncludes) args += listOf("-I", inc.absolutePath)
        if (isCpp) {
            args += listOf("-std=$cppStandard", "-nostdinc++", "-isystem", cppInc)
        } else {
            args += "-std=$cStandard"
        }
        args += listOf("-isystem", clangInc, "-isystem", usrInc, "-isystem", archInc)
        for (ef in extraFlags) if (ef.isNotBlank()) args += ef
        return args
    }

    fun writeCompileCommands(projectDir: File, files: List<File>, cppStandard: String = "c++17") {
        try {
            val arr = JSONArray()
            for (f in files) {
                if (!f.isFile) continue
                if (!(f.name.endsWith(".cpp") || f.name.endsWith(".c") || f.name.endsWith(".h") || f.name.endsWith(".hpp"))) continue
                val cmdArgs = compileFlagsFor(f, projectDir, cppStandard) + listOf("-c", f.absolutePath)
                arr.put(JSONObject().apply {
                    put("directory", projectDir.absolutePath)
                    put("file", f.absolutePath)
                    put("arguments", JSONArray(cmdArgs))
                })
            }
            File(projectDir, "compile_commands.json").writeText(arr.toString(2))
        } catch (_: Throwable) {}
    }

    suspend fun buildSources(
        sourceFiles: List<File>,
        projectDir: File,
        cppStandard: String = "c++17",
        cStandard: String = "c17",
        debugMode: Boolean = true,
        optLevel: String = "-O2",
        warningsAsErrors: Boolean = false,
        defines: List<String> = emptyList(),
        extraIncludes: List<File> = emptyList(),
        extraCompilerFlags: List<String> = emptyList(),
        extraLinkerFlags: List<String> = emptyList(),
        onLog: (String) -> Unit
    ): BuildResult = withContext(Dispatchers.IO) {
        val t0 = System.currentTimeMillis()
        if (!sysrootStamp.exists()) {
            val ok = ensureSysroot(onLog)
            if (!ok) return@withContext BuildResult(false, null, "Sysroot not ready", emptyList(), 0)
        }
        if (!clangBin.exists() || !lldBin.exists()) {
            val msg = "Toolchain binaries missing in $nativeLibDir"
            onLog(msg)
            return@withContext BuildResult(false, null, msg, emptyList(), 0)
        }

        buildDir.mkdirs()
        if (framebufferFile.exists()) framebufferFile.delete()
        val objFiles = mutableListOf<File>()
        val fullLog = StringBuilder()
        val libArch = File(sysrootDir, "usr/lib/aarch64-linux-android").absolutePath
        val libApi29 = File(sysrootDir, "usr/lib/aarch64-linux-android/29").absolutePath

        // Incremental build: track newest header timestamp & flag signature
        val headerDirs = listOf(projectDir) + extraIncludes
        val newestHeaderMtime = headerDirs
            .filter { it.isDirectory }
            .flatMap { dir -> dir.listFiles()?.toList().orEmpty() }
            .filter { it.isFile && (it.name.endsWith(".h", true) || it.name.endsWith(".hpp", true)) }
            .maxOfOrNull { it.lastModified() } ?: 0L
        val flagsHash = Integer.toHexString(
            listOf(
                cppStandard, cStandard, debugMode.toString(), optLevel, warningsAsErrors.toString(),
                defines.joinToString(","),
                extraIncludes.joinToString(",") { it.absolutePath },
                extraCompilerFlags.joinToString(" ")
            ).hashCode()
        )

        var isCppProject = false
        var allCached = true
        for (src in sourceFiles) {
            val isCpp = !src.name.endsWith(".c", ignoreCase = true)
            if (isCpp) isCppProject = true
            val safeName = src.name.replace(Regex("[^A-Za-z0-9_]"), "_")
            val obj = File(buildDir, "${safeName}_${flagsHash}.o")
            val requiredMtime = maxOf(src.lastModified(), newestHeaderMtime)

            if (obj.exists() && obj.length() > 0 && obj.lastModified() >= requiredMtime) {
                onLog("> [cached] ${src.name} (${obj.name})")
                objFiles.add(obj)
                continue
            }
            allCached = false
            if (obj.exists()) obj.delete()

            val args = compileFlagsFor(
                src, projectDir, cppStandard, cStandard, debugMode, optLevel, warningsAsErrors, defines, extraIncludes, extraCompilerFlags
            ) + listOf(
                "-c", src.absolutePath, "-o", obj.absolutePath
            )

            onLog("> ${args[0]} -c ${src.name}")
            val proc = PtyProcess.spawn(clangBin.absolutePath, args, baseEnv(), projectDir.absolutePath)
                ?: return@withContext BuildResult(false, null, "Failed to spawn clang", emptyList(), System.currentTimeMillis() - t0)

            val code = proc.readLoop { chunk ->
                fullLog.append(chunk)
                onLog(chunk)
            }
            if (code != 0 || !obj.exists()) {
                val diags = parseDiagnostics(fullLog.toString())
                return@withContext BuildResult(false, null, fullLog.toString(), diags, System.currentTimeMillis() - t0)
            }
            objFiles.add(obj)
        }

        val outBin = File(buildDir, "cforge_app")
        val linkStampFile = File(buildDir, ".last_link_key")
        val linkKey = objFiles.joinToString(",") { "${it.name}:${it.lastModified()}" } + "|$isCppProject|${extraLinkerFlags.joinToString(" ")}"
        if (allCached && outBin.exists() && linkStampFile.exists() && linkStampFile.readText() == linkKey) {
            val elapsed = System.currentTimeMillis() - t0
            onLog("\u001B[32mBuild up-to-date (cached) in ${elapsed}ms.\u001B[0m")
            return@withContext BuildResult(true, outBin, fullLog.toString(), emptyList(), elapsed)
        }

        if (outBin.exists()) outBin.delete()

        val linkArgs = mutableListOf(
            "ld.lld",
            "--color-diagnostics=never",
            "-pie",
            "-z", "nocopyreloc",
            "--eh-frame-hdr",
            "-m", "aarch64linux",
            "-dynamic-linker", "/system/bin/linker64",
            "-o", outBin.absolutePath,
            "$libApi29/crtbegin_dynamic.o"
        )
        for (o in objFiles) linkArgs.add(o.absolutePath)
        linkArgs += listOf("-L$libApi29", "-L$libArch")
        if (isCppProject) {
            linkArgs += listOf(
                "$libArch/libc++_static.a",
                "$libArch/libc++abi.a",
                "$libArch/libunwind.a"
            )
        }
        for (lf in extraLinkerFlags) if (lf.isNotBlank()) linkArgs += lf
        linkArgs += listOf(
            "$libArch/libclang_rt.builtins-aarch64-android.a",
            "-lc", "-lm", "-ldl",
            "$libApi29/crtend_android.o"
        )

        onLog("> ld.lld -> ${outBin.name}")
        val linkProc = PtyProcess.spawn(lldBin.absolutePath, linkArgs, baseEnv(), projectDir.absolutePath)
            ?: return@withContext BuildResult(false, null, "Failed to spawn lld", emptyList(), System.currentTimeMillis() - t0)

        val linkCode = linkProc.readLoop { chunk ->
            fullLog.append(chunk)
            onLog(chunk)
        }
        val elapsed = System.currentTimeMillis() - t0
        val diags = parseDiagnostics(fullLog.toString())
        if (linkCode != 0 || !outBin.exists()) {
            return@withContext BuildResult(false, null, fullLog.toString(), diags, elapsed)
        }
        outBin.setExecutable(true, false)
        linkStampFile.writeText(linkKey)
        onLog("\u001B[32mBuild succeeded in ${elapsed}ms.\u001B[0m")
        BuildResult(true, outBin, fullLog.toString(), diags, elapsed)
    }

    private fun parseDiagnostics(log: String): List<DiagnosticItem> {
        val regex = Regex("""([^\s:]+):(\d+):(\d+):\s*(error|warning|note):\s*(.+)""")
        val out = mutableListOf<DiagnosticItem>()
        for (line in log.lines()) {
            val m = regex.find(line.trim()) ?: continue
            out.add(
                DiagnosticItem(
                    file = File(m.groupValues[1]).name,
                    line = m.groupValues[2].toIntOrNull() ?: 1,
                    column = m.groupValues[3].toIntOrNull() ?: 1,
                    severity = m.groupValues[4],
                    message = m.groupValues[5].trim()
                )
            )
        }
        return out
    }
}
