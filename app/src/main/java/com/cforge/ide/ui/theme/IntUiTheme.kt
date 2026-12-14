package com.cforge.ide.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import com.cforge.ide.R
import org.json.JSONObject

data class IntUiPalette(
    val name: String,
    val editorBg: Color,
    val panelBg: Color,
    val stripeBg: Color,
    val tabSelectedBg: Color,
    val tabHoverBg: Color,
    val border: Color,
    val divider: Color,
    val activeLineBg: Color,
    val gutterText: Color,
    val gutterActiveText: Color,
    val textPrimary: Color,
    val textBright: Color,
    val textMuted: Color,
    val accentBlue: Color,
    val selectionBg: Color,
    val runGreen: Color,
    val stopRed: Color,
    val warnYellow: Color,
    val errorRed: Color,
    val synKeyword: Color,
    val synType: Color,
    val synString: Color,
    val synNumber: Color,
    val synComment: Color,
    val synPreproc: Color,
    val synFunction: Color,
    val synStdNamespace: Color
)

object BuiltInPalettes {
    val IntUiDark = IntUiPalette(
        name = "Int UI Dark",
        editorBg = Color(0xFF1E1F22),
        panelBg = Color(0xFF2B2D30),
        stripeBg = Color(0xFF2B2D30),
        tabSelectedBg = Color(0xFF1E1F22),
        tabHoverBg = Color(0xFF393B40),
        border = Color(0xFF393B40),
        divider = Color(0xFF323438),
        activeLineBg = Color(0xFF26282E),
        gutterText = Color(0xFF4B5059),
        gutterActiveText = Color(0xFFA1A3AB),
        textPrimary = Color(0xFFBCBEC4),
        textBright = Color(0xFFDFE1E5),
        textMuted = Color(0xFF868A91),
        accentBlue = Color(0xFF3574F0),
        selectionBg = Color(0xFF2E436E),
        runGreen = Color(0xFF57965C),
        stopRed = Color(0xFFC94F4F),
        warnYellow = Color(0xFFE5C07B),
        errorRed = Color(0xFFF75464),
        synKeyword = Color(0xFFCF8E6D),
        synType = Color(0xFFCF8E6D),
        synString = Color(0xFF6AAB73),
        synNumber = Color(0xFF2AACB8),
        synComment = Color(0xFF7A7E85),
        synPreproc = Color(0xFFB3AE60),
        synFunction = Color(0xFF56A8F5),
        synStdNamespace = Color(0xFFC77DBB)
    )

    val DarculaClassic = IntUiPalette(
        name = "Darcula Classic",
        editorBg = Color(0xFF2B2B2B),
        panelBg = Color(0xFF3C3F41),
        stripeBg = Color(0xFF3C3F41),
        tabSelectedBg = Color(0xFF2B2B2B),
        tabHoverBg = Color(0xFF4E5254),
        border = Color(0xFF515151),
        divider = Color(0xFF45494A),
        activeLineBg = Color(0xFF323232),
        gutterText = Color(0xFF606366),
        gutterActiveText = Color(0xFFA4A3A3),
        textPrimary = Color(0xFFA9B7C6),
        textBright = Color(0xFFBBBBBB),
        textMuted = Color(0xFF808080),
        accentBlue = Color(0xFF4B6EAF),
        selectionBg = Color(0xFF214283),
        runGreen = Color(0xFF499C54),
        stopRed = Color(0xFFC75450),
        warnYellow = Color(0xFFBBB529),
        errorRed = Color(0xFFBC3F3C),
        synKeyword = Color(0xFFCC7832),
        synType = Color(0xFFCC7832),
        synString = Color(0xFF6A8759),
        synNumber = Color(0xFF6897BB),
        synComment = Color(0xFF808080),
        synPreproc = Color(0xFFBBB529),
        synFunction = Color(0xFFFFC66D),
        synStdNamespace = Color(0xFF9876AA)
    )

    val HighContrast = IntUiPalette(
        name = "High Contrast",
        editorBg = Color(0xFF000000),
        panelBg = Color(0xFF131314),
        stripeBg = Color(0xFF0D0E10),
        tabSelectedBg = Color(0xFF000000),
        tabHoverBg = Color(0xFF26282E),
        border = Color(0xFF5A5D63),
        divider = Color(0xFF3A3D42),
        activeLineBg = Color(0xFF1A1D24),
        gutterText = Color(0xFF7A7E85),
        gutterActiveText = Color(0xFFFFFFFF),
        textPrimary = Color(0xFFEBEBEB),
        textBright = Color(0xFFFFFFFF),
        textMuted = Color(0xFFAAB0B8),
        accentBlue = Color(0xFF548AF7),
        selectionBg = Color(0xFF1F4B99),
        runGreen = Color(0xFF56D364),
        stopRed = Color(0xFFFF6B6B),
        warnYellow = Color(0xFFFFD166),
        errorRed = Color(0xFFFF5555),
        synKeyword = Color(0xFFFF9E64),
        synType = Color(0xFFFF9E64),
        synString = Color(0xFF73E2A7),
        synNumber = Color(0xFF33D6FF),
        synComment = Color(0xFF94A3B8),
        synPreproc = Color(0xFFE9D86B),
        synFunction = Color(0xFF7DCFFF),
        synStdNamespace = Color(0xFFDD99FF)
    )

    val allNames = listOf("Int UI Dark", "Darcula Classic", "High Contrast", "Custom JSON")

    fun parseHex(hex: String?, fallback: Color): Color {
        if (hex.isNullOrBlank()) return fallback
        return try {
            val clean = hex.trim().removePrefix("#")
            val argb = when (clean.length) {
                6 -> 0xFF000000L or clean.toLong(16)
                8 -> clean.toLong(16)
                else -> return fallback
            }
            Color(argb)
        } catch (_: Throwable) {
            fallback
        }
    }

    fun fromJson(jsonText: String): Result<IntUiPalette> = try {
        val o = JSONObject(jsonText)
        val b = IntUiDark
        Result.success(
            b.copy(
                name = o.optString("name", "Custom JSON"),
                editorBg = parseHex(o.optString("editorBg"), b.editorBg),
                panelBg = parseHex(o.optString("panelBg"), b.panelBg),
                stripeBg = parseHex(o.optString("stripeBg", o.optString("panelBg")), b.stripeBg),
                tabSelectedBg = parseHex(o.optString("editorBg"), b.tabSelectedBg),
                border = parseHex(o.optString("border"), b.border),
                accentBlue = parseHex(o.optString("accentBlue"), b.accentBlue),
                textPrimary = parseHex(o.optString("textPrimary"), b.textPrimary),
                textBright = parseHex(o.optString("textBright"), b.textBright),
                synKeyword = parseHex(o.optString("synKeyword"), b.synKeyword),
                synString = parseHex(o.optString("synString"), b.synString),
                synFunction = parseHex(o.optString("synFunction"), b.synFunction)
            )
        )
    } catch (t: Throwable) {
        Result.failure(t)
    }
}

/**
 * Reactive JetBrains Int UI Color Tokens — changing `activePalette` recomposes the entire IDE immediately.
 */
object IntUiColors {
    var activePalette by mutableStateOf(BuiltInPalettes.IntUiDark)

    fun applyScheme(schemeName: String, customJson: String = "") {
        activePalette = when (schemeName) {
            "Darcula Classic" -> BuiltInPalettes.DarculaClassic
            "High Contrast" -> BuiltInPalettes.HighContrast
            "Custom JSON" -> BuiltInPalettes.fromJson(customJson).getOrDefault(BuiltInPalettes.IntUiDark)
            else -> BuiltInPalettes.IntUiDark
        }
    }

    val EditorBg get() = activePalette.editorBg
    val PanelBg get() = activePalette.panelBg
    val StripeBg get() = activePalette.stripeBg
    val TabSelectedBg get() = activePalette.tabSelectedBg
    val TabHoverBg get() = activePalette.tabHoverBg
    val Border get() = activePalette.border
    val Divider get() = activePalette.divider
    val ActiveLineBg get() = activePalette.activeLineBg
    val GutterText get() = activePalette.gutterText
    val GutterActiveText get() = activePalette.gutterActiveText
    val TextPrimary get() = activePalette.textPrimary
    val TextBright get() = activePalette.textBright
    val TextMuted get() = activePalette.textMuted
    val AccentBlue get() = activePalette.accentBlue
    val SelectionBg get() = activePalette.selectionBg
    val RunGreen get() = activePalette.runGreen
    val StopRed get() = activePalette.stopRed
    val WarnYellow get() = activePalette.warnYellow
    val ErrorRed get() = activePalette.errorRed
    val SynKeyword get() = activePalette.synKeyword
    val SynType get() = activePalette.synType
    val SynString get() = activePalette.synString
    val SynNumber get() = activePalette.synNumber
    val SynComment get() = activePalette.synComment
    val SynPreproc get() = activePalette.synPreproc
    val SynFunction get() = activePalette.synFunction
    val SynStdNamespace get() = activePalette.synStdNamespace
}

val JetBrainsMono = FontFamily(
    Font(R.font.jetbrains_mono_regular, FontWeight.Normal),
    Font(R.font.jetbrains_mono_medium, FontWeight.Medium),
    Font(R.font.jetbrains_mono_bold, FontWeight.Bold),
)

@Composable
fun IntUiTheme(content: @Composable () -> Unit) {
    val p = IntUiColors.activePalette
    val scheme = darkColorScheme(
        primary = p.accentBlue,
        background = p.editorBg,
        surface = p.panelBg,
        onBackground = p.textPrimary,
        onSurface = p.textPrimary,
        outline = p.border,
        error = p.errorRed,
    )
    MaterialTheme(
        colorScheme = scheme,
        content = content
    )
}
