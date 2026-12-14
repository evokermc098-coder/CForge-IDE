package com.cforge.ide.core

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class CodeSnippet(
    val prefix: String,
    val title: String,
    val body: String
)

/**
 * Built-in + user-customizable C/C++ Live Templates (Snippets), stored in filesDir/plugins/snippets.json.
 */
class SnippetManager(context: Context) {
    private val file = File(context.filesDir, "plugins/snippets.json")

    private val defaults = listOf(
        CodeSnippet("main", "C++17 main()", "#include <iostream>\n\nint main() {\n    std::cout << \"Hello!\\n\";\n    return 0;\n}\n"),
        CodeSnippet("fori", "Indexed for-loop", "for (size_t i = 0; i < n; ++i) {\n    \n}"),
        CodeSnippet("class", "C++ Class", "class MyClass {\npublic:\n    MyClass() = default;\n    ~MyClass() = default;\nprivate:\n    int value_ = 0;\n};"),
        CodeSnippet("thread", "std::thread worker", "std::thread t([&]() {\n    \n});\nt.join();"),
        CodeSnippet("try", "try / catch block", "try {\n    \n} catch (const std::exception& e) {\n    std::cerr << e.what() << '\\n';\n}"),
        CodeSnippet("sdl", "SDL2 Touch Loop", "SDL_Event ev;\nwhile (SDL_PollEvent(&ev)) {\n    if (ev.type == SDL_MOUSEMOTION || ev.type == SDL_MOUSEBUTTONDOWN) {\n        int tx = ev.motion.x, ty = ev.motion.y;\n    }\n}")
    )

    fun loadAll(): List<CodeSnippet> {
        if (!file.exists()) return defaults
        return try {
            val arr = JSONArray(file.readText())
            val out = mutableListOf<CodeSnippet>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                out.add(CodeSnippet(o.optString("prefix"), o.optString("title"), o.optString("body")))
            }
            if (out.isEmpty()) defaults else out
        } catch (_: Throwable) {
            defaults
        }
    }

    fun addSnippet(snippet: CodeSnippet): List<CodeSnippet> {
        val current = loadAll().filterNot { it.prefix == snippet.prefix } + snippet
        saveAll(current)
        return current
    }

    fun deleteSnippet(prefix: String): List<CodeSnippet> {
        val current = loadAll().filterNot { it.prefix == prefix }
        saveAll(current)
        return current
    }

    private fun saveAll(list: List<CodeSnippet>) {
        file.parentFile?.mkdirs()
        val arr = JSONArray()
        for (s in list) {
            arr.put(JSONObject().apply {
                put("prefix", s.prefix)
                put("title", s.title)
                put("body", s.body)
            })
        }
        file.writeText(arr.toString(2))
    }
}
