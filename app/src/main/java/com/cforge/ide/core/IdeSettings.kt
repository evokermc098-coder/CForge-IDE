package com.cforge.ide.core

import android.content.Context

data class IdeSettings(
    // Appearance & Behavior
    val colorScheme: String = "Int UI Dark",
    val customThemeJson: String = """{"name":"Nord Dark","editorBg":"#1B1F27","panelBg":"#232834","accentBlue":"#5E81AC","synKeyword":"#81A1C1","synString":"#A3BE8C","synFunction":"#88C0D0"}""",
    val compactUi: Boolean = false,
    val autoSaveOnRun: Boolean = true,
    // Editor -> General, Font, Code Style, LSP
    val editorFontSize: Int = 13,
    val editorLineSpacing: Int = 7,
    val tabSize: Int = 4,
    val useTabCharacter: Boolean = false,
    val autoCloseBrackets: Boolean = true,
    val autoIndent: Boolean = true,
    val softWrap: Boolean = false,
    val showLineNumbers: Boolean = true,
    val highlightActiveLine: Boolean = true,
    val showQuickSymbolBar: Boolean = true,
    val pinchToZoomFont: Boolean = true,
    val lspAutoTrigger: Boolean = true,
    val lspDebounceMs: Int = 350,
    // Build, Execution, Deployment
    val cppStandard: String = "c++17",
    val cStandard: String = "c17",
    val optLevel: String = "-O2", // used in Release mode (-O0,-O1,-O2,-O3,-Os)
    val warningsAsErrors: Boolean = false,
    val extraCompilerFlags: String = "",
    val extraLinkerFlags: String = "",
    val programArgs: String = "",
    val programEnvVars: String = "", // KEY=VAL;KEY2=VAL2
    val lldbStopOnMain: Boolean = false,
    // Tools -> Terminal & AI
    val terminalFontSize: Int = 12,
    val terminalShellPath: String = "/system/bin/sh",
    val terminalStartDir: String = "Project",
    val terminalScrollbackLines: Int = 2000,
    val terminalAutoScroll: Boolean = true,
    val terminalStartupCmd: String = "",
    val aptMirror: String = "Cloudflare",
    val aiMaxToolRounds: Int = 6
)

class IdeSettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("cforge_ide_settings", Context.MODE_PRIVATE)

    fun load(): IdeSettings = IdeSettings(
        colorScheme = prefs.getString("color_scheme", "Int UI Dark") ?: "Int UI Dark",
        customThemeJson = prefs.getString("custom_theme_json", IdeSettings().customThemeJson)
            ?: IdeSettings().customThemeJson,
        compactUi = prefs.getBoolean("compact_ui", false),
        autoSaveOnRun = prefs.getBoolean("auto_save_on_run", true),
        editorFontSize = prefs.getInt("editor_font_size", 13).coerceIn(8, 26),
        editorLineSpacing = prefs.getInt("editor_line_spacing", 7).coerceIn(4, 14),
        tabSize = prefs.getInt("tab_size", 4).let { if (it in listOf(2, 4, 8)) it else 4 },
        useTabCharacter = prefs.getBoolean("use_tab_char", false),
        autoCloseBrackets = prefs.getBoolean("auto_close_brackets", true),
        autoIndent = prefs.getBoolean("auto_indent", true),
        softWrap = prefs.getBoolean("soft_wrap", false),
        showLineNumbers = prefs.getBoolean("show_line_numbers", true),
        highlightActiveLine = prefs.getBoolean("highlight_active_line", true),
        showQuickSymbolBar = prefs.getBoolean("show_quick_symbol_bar", true),
        pinchToZoomFont = prefs.getBoolean("pinch_to_zoom_font", true),
        lspAutoTrigger = prefs.getBoolean("lsp_auto_trigger", true),
        lspDebounceMs = prefs.getInt("lsp_debounce_ms", 350).coerceIn(150, 800),
        cppStandard = prefs.getString("cpp_standard", "c++17") ?: "c++17",
        cStandard = prefs.getString("c_standard", "c17") ?: "c17",
        optLevel = prefs.getString("opt_level", "-O2") ?: "-O2",
        warningsAsErrors = prefs.getBoolean("warnings_as_errors", false),
        extraCompilerFlags = prefs.getString("extra_compiler_flags", "") ?: "",
        extraLinkerFlags = prefs.getString("extra_linker_flags", "") ?: "",
        programArgs = prefs.getString("program_args", "") ?: "",
        programEnvVars = prefs.getString("program_env_vars", "") ?: "",
        lldbStopOnMain = prefs.getBoolean("lldb_stop_on_main", false),
        terminalFontSize = prefs.getInt("terminal_font_size", 12).coerceIn(8, 22),
        terminalShellPath = prefs.getString("terminal_shell_path", "/system/bin/sh") ?: "/system/bin/sh",
        terminalStartDir = prefs.getString("terminal_start_dir", "Project") ?: "Project",
        terminalScrollbackLines = prefs.getInt("terminal_scrollback_lines", 2000).coerceIn(500, 10000),
        terminalAutoScroll = prefs.getBoolean("terminal_auto_scroll", true),
        terminalStartupCmd = prefs.getString("terminal_startup_cmd", "") ?: "",
        aptMirror = prefs.getString("apt_mirror", "Cloudflare") ?: "Cloudflare",
        aiMaxToolRounds = prefs.getInt("ai_max_tool_rounds", 6).coerceIn(1, 12)
    )

    fun save(s: IdeSettings) {
        prefs.edit()
            .putString("color_scheme", s.colorScheme)
            .putString("custom_theme_json", s.customThemeJson)
            .putBoolean("compact_ui", s.compactUi)
            .putBoolean("auto_save_on_run", s.autoSaveOnRun)
            .putInt("editor_font_size", s.editorFontSize.coerceIn(8, 26))
            .putInt("editor_line_spacing", s.editorLineSpacing.coerceIn(4, 14))
            .putInt("tab_size", s.tabSize)
            .putBoolean("use_tab_char", s.useTabCharacter)
            .putBoolean("auto_close_brackets", s.autoCloseBrackets)
            .putBoolean("auto_indent", s.autoIndent)
            .putBoolean("soft_wrap", s.softWrap)
            .putBoolean("show_line_numbers", s.showLineNumbers)
            .putBoolean("highlight_active_line", s.highlightActiveLine)
            .putBoolean("show_quick_symbol_bar", s.showQuickSymbolBar)
            .putBoolean("pinch_to_zoom_font", s.pinchToZoomFont)
            .putBoolean("lsp_auto_trigger", s.lspAutoTrigger)
            .putInt("lsp_debounce_ms", s.lspDebounceMs.coerceIn(150, 800))
            .putString("cpp_standard", s.cppStandard)
            .putString("c_standard", s.cStandard)
            .putString("opt_level", s.optLevel)
            .putBoolean("warnings_as_errors", s.warningsAsErrors)
            .putString("extra_compiler_flags", s.extraCompilerFlags.trim())
            .putString("extra_linker_flags", s.extraLinkerFlags.trim())
            .putString("program_args", s.programArgs.trim())
            .putString("program_env_vars", s.programEnvVars.trim())
            .putBoolean("lldb_stop_on_main", s.lldbStopOnMain)
            .putInt("terminal_font_size", s.terminalFontSize.coerceIn(8, 22))
            .putString("terminal_shell_path", s.terminalShellPath.trim().ifEmpty { "/system/bin/sh" })
            .putString("terminal_start_dir", s.terminalStartDir)
            .putInt("terminal_scrollback_lines", s.terminalScrollbackLines.coerceIn(500, 10000))
            .putBoolean("terminal_auto_scroll", s.terminalAutoScroll)
            .putString("terminal_startup_cmd", s.terminalStartupCmd.trim())
            .putString("apt_mirror", s.aptMirror)
            .putInt("ai_max_tool_rounds", s.aiMaxToolRounds.coerceIn(1, 12))
            .apply()
    }
}
