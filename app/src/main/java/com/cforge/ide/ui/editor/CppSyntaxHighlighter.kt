package com.cforge.ide.ui.editor

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import com.cforge.ide.ui.theme.IntUiColors

object CppSyntaxHighlighter {
    private val KEYWORDS = setOf(
        "alignas", "alignof", "and", "asm", "auto", "bool", "break", "case", "catch",
        "char", "char8_t", "char16_t", "char32_t", "class", "concept", "const",
        "consteval", "constexpr", "constinit", "continue", "co_await", "co_return",
        "co_yield", "decltype", "default", "delete", "do", "double", "dynamic_cast",
        "else", "enum", "explicit", "export", "extern", "false", "float", "for",
        "friend", "goto", "if", "inline", "int", "long", "mutable", "namespace",
        "new", "noexcept", "nullptr", "operator", "override", "private", "protected",
        "public", "register", "reinterpret_cast", "requires", "return", "short",
        "signed", "sizeof", "static", "static_assert", "static_cast", "struct",
        "switch", "template", "this", "throw", "true", "try", "typedef", "typeid",
        "typename", "union", "unsigned", "using", "virtual", "void", "volatile",
        "wchar_t", "while", "size_t", "int8_t", "int16_t", "int32_t", "int64_t",
        "uint8_t", "uint16_t", "uint32_t", "uint64_t"
    )

    private val STD_NAMES = setOf(
        "std", "cout", "cin", "cerr", "endl", "string", "vector", "map", "set",
        "unordered_map", "pair", "unique_ptr", "shared_ptr", "printf", "scanf"
    )

    fun highlight(code: String): AnnotatedString = buildAnnotatedString {
        append(code)
        val n = code.length
        var i = 0
        while (i < n) {
            val ch = code[i]
            // Line comment
            if (ch == '/' && i + 1 < n && code[i + 1] == '/') {
                val start = i
                while (i < n && code[i] != '\n') i++
                addStyle(SpanStyle(color = IntUiColors.SynComment, fontStyle = FontStyle.Italic), start, i)
                continue
            }
            // Block comment
            if (ch == '/' && i + 1 < n && code[i + 1] == '*') {
                val start = i
                i += 2
                while (i + 1 < n && !(code[i] == '*' && code[i + 1] == '/')) i++
                i = (i + 2).coerceAtMost(n)
                addStyle(SpanStyle(color = IntUiColors.SynComment, fontStyle = FontStyle.Italic), start, i)
                continue
            }
            // Preprocessor directive
            if (ch == '#') {
                val start = i
                i++
                while (i < n && (code[i].isLetter() || code[i] == '_')) i++
                addStyle(SpanStyle(color = IntUiColors.SynPreproc, fontWeight = FontWeight.Medium), start, i)
                // Highlight <header.h> after #include
                val restStart = i
                while (i < n && (code[i] == ' ' || code[i] == '\t')) i++
                if (i < n && code[i] == '<') {
                    val hStart = i
                    while (i < n && code[i] != '>' && code[i] != '\n') i++
                    if (i < n && code[i] == '>') i++
                    addStyle(SpanStyle(color = IntUiColors.SynString), hStart, i)
                } else {
                    i = restStart
                }
                continue
            }
            // String or char literal
            if (ch == '"' || ch == '\'') {
                val start = i
                val quote = ch
                i++
                while (i < n && code[i] != quote && code[i] != '\n') {
                    if (code[i] == '\\' && i + 1 < n) i += 2 else i++
                }
                if (i < n && code[i] == quote) i++
                addStyle(SpanStyle(color = IntUiColors.SynString), start, i)
                continue
            }
            // Numbers
            if (ch.isDigit() && (i == 0 || !code[i - 1].isLetterOrDigit() && code[i - 1] != '_')) {
                val start = i
                while (i < n && (code[i].isLetterOrDigit() || code[i] == '.' || code[i] == '_')) i++
                addStyle(SpanStyle(color = IntUiColors.SynNumber), start, i)
                continue
            }
            // Identifiers / keywords / functions
            if (ch.isLetter() || ch == '_') {
                val start = i
                while (i < n && (code[i].isLetterOrDigit() || code[i] == '_')) i++
                val word = code.substring(start, i)
                var j = i
                while (j < n && code[j] == ' ') j++
                when {
                    word in KEYWORDS -> addStyle(
                        SpanStyle(color = IntUiColors.SynKeyword, fontWeight = FontWeight.Medium),
                        start, i
                    )
                    word in STD_NAMES -> addStyle(
                        SpanStyle(color = IntUiColors.SynStdNamespace),
                        start, i
                    )
                    j < n && code[j] == '(' -> addStyle(
                        SpanStyle(color = IntUiColors.SynFunction),
                        start, i
                    )
                }
                continue
            }
            i++
        }
    }
}
