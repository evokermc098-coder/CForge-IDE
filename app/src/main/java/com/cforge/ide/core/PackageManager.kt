package com.cforge.ide.core

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

data class CppPackage(
    val id: String,
    val name: String,
    val license: String,
    val includeHeader: String,
    val description: String,
    val downloadUrl: String,
    val targetRelativePath: String
)

/**
 * On-demand C/C++ Single-Header Package Manager.
 * Downloads permissive open-source headers directly from official upstream repos into filesDir/packages/include/.
 */
class PackageManager(context: Context) {
    val includeRoot = File(context.filesDir, "packages/include")

    val catalog: List<CppPackage> = listOf(
        CppPackage(
            id = "nlohmann_json",
            name = "nlohmann/json",
            license = "MIT",
            includeHeader = "<nlohmann/json.hpp>",
            description = "Modern C++ JSON parser & serializer",
            downloadUrl = "https://github.com/nlohmann/json/releases/latest/download/json.hpp",
            targetRelativePath = "nlohmann/json.hpp"
        ),
        CppPackage(
            id = "miniaudio",
            name = "miniaudio",
            license = "MIT-0 / PD",
            includeHeader = "<miniaudio.h>",
            description = "Single-file audio playback & capture library (AAudio/OpenSLES)",
            downloadUrl = "https://raw.githubusercontent.com/mackron/miniaudio/master/miniaudio.h",
            targetRelativePath = "miniaudio.h"
        ),
        CppPackage(
            id = "httplib",
            name = "cpp-httplib",
            license = "MIT",
            includeHeader = "<httplib.h>",
            description = "Header-only C++ HTTP/REST client & server",
            downloadUrl = "https://raw.githubusercontent.com/yhirose/cpp-httplib/master/httplib.h",
            targetRelativePath = "httplib.h"
        ),
        CppPackage(
            id = "stb_image",
            name = "stb_image",
            license = "MIT / PD",
            includeHeader = "<stb_image.h>",
            description = "PNG/JPG/BMP image loader (single header)",
            downloadUrl = "https://raw.githubusercontent.com/nothings/stb/master/stb_image.h",
            targetRelativePath = "stb_image.h"
        ),
        CppPackage(
            id = "stb_image_write",
            name = "stb_image_write",
            license = "MIT / PD",
            includeHeader = "<stb_image_write.h>",
            description = "PNG/JPG/BMP image writer (single header)",
            downloadUrl = "https://raw.githubusercontent.com/nothings/stb/master/stb_image_write.h",
            targetRelativePath = "stb_image_write.h"
        ),
        CppPackage(
            id = "doctest",
            name = "doctest",
            license = "MIT",
            includeHeader = "<doctest/doctest.h>",
            description = "Fast C++11/17 unit testing framework",
            downloadUrl = "https://raw.githubusercontent.com/doctest/doctest/master/doctest/doctest.h",
            targetRelativePath = "doctest/doctest.h"
        ),
        CppPackage(
            id = "picosha2",
            name = "PicoSHA2",
            license = "MIT",
            includeHeader = "<picosha2.h>",
            description = "Header-only SHA-256 hash generator",
            downloadUrl = "https://raw.githubusercontent.com/okdshin/PicoSHA2/master/picosha2.h",
            targetRelativePath = "picosha2.h"
        ),
        CppPackage(
            id = "tinyexpr",
            name = "TinyExpr",
            license = "zlib",
            includeHeader = "<tinyexpr.h>",
            description = "Recursive descent math expression parser",
            downloadUrl = "https://raw.githubusercontent.com/codeplea/tinyexpr/master/tinyexpr.h",
            targetRelativePath = "tinyexpr.h"
        )
    )

    fun isInstalled(pkg: CppPackage): Boolean {
        val f = File(includeRoot, pkg.targetRelativePath)
        return f.exists() && f.length() > 100
    }

    suspend fun install(pkg: CppPackage): Result<Long> = withContext(Dispatchers.IO) {
        try {
            val dest = File(includeRoot, pkg.targetRelativePath)
            dest.parentFile?.mkdirs()
            val conn = (URL(pkg.downloadUrl).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = true
                connectTimeout = 15_000
                readTimeout = 30_000
                setRequestProperty("User-Agent", "CForge-IDE/1.0")
            }
            val code = conn.responseCode
            if (code !in 200..299) {
                conn.disconnect()
                return@withContext Result.failure(RuntimeException("HTTP $code"))
            }
            val bytes = conn.inputStream.use { it.readBytes() }
            conn.disconnect()
            if (bytes.size < 100) return@withContext Result.failure(RuntimeException("Downloaded file too small"))
            dest.writeBytes(bytes)
            Result.success(bytes.size.toLong())
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    fun uninstall(pkg: CppPackage): Boolean {
        val f = File(includeRoot, pkg.targetRelativePath)
        return if (f.exists()) f.delete() else false
    }
}
