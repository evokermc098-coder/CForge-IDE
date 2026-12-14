package com.cforge.ide.ui.terminal

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import com.cforge.ide.ui.theme.IntUiColors

/**
 * Lightweight ANSI SGR escape sequence renderer for PTY terminal output.
 */
object AnsiRenderer {
    private val ESC_REGEX = Regex("""\u001B\[([0-9;?]*)([A-Za-z])""")

    fun render(raw: String): AnnotatedString = buildAnnotatedString {
        var curColor: Color = IntUiColors.TextPrimary
        var curBold = false
        var lastIdx = 0

        for (m in ESC_REGEX.findAll(raw)) {
            if (m.range.first > lastIdx) {
                val chunk = raw.substring(lastIdx, m.range.first).replace("\r", "")
                if (chunk.isNotEmpty()) {
                    pushStyle(SpanStyle(color = curColor, fontWeight = if (curBold) FontWeight.Bold else FontWeight.Normal))
                    append(chunk)
                    pop()
                }
            }
            val cmd = m.groupValues[2]
            if (cmd == "m") {
                val codes = m.groupValues[1].split(";").mapNotNull { it.toIntOrNull() }
                if (codes.isEmpty() || 0 in codes) {
                    curColor = IntUiColors.TextPrimary
                    curBold = false
                }
                for (c in codes) {
                    when (c) {
                        1 -> curBold = true
                        30, 90 -> curColor = Color(0xFF7A7E85)
                        31, 91 -> curColor = IntUiColors.ErrorRed
                        32, 92 -> curColor = Color(0xFF6AAB73)
                        33, 93 -> curColor = IntUiColors.WarnYellow
                        34, 94 -> curColor = IntUiColors.SynFunction
                        35, 95 -> curColor = IntUiColors.SynStdNamespace
                        36, 96 -> curColor = IntUiColors.SynNumber
                        37, 97 -> curColor = IntUiColors.TextBright
                    }
                }
            }
            lastIdx = m.range.last + 1
        }
        if (lastIdx < raw.length) {
            val tail = raw.substring(lastIdx).replace("\r", "")
            if (tail.isNotEmpty()) {
                pushStyle(SpanStyle(color = curColor, fontWeight = if (curBold) FontWeight.Bold else FontWeight.Normal))
                append(tail)
                pop()
            }
        }
    }
}
