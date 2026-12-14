package com.cforge.ide.ui.settings

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.cforge.ide.R
import com.cforge.ide.core.*
import com.cforge.ide.ui.theme.BuiltInPalettes
import com.cforge.ide.ui.theme.IntUiColors
import com.cforge.ide.ui.theme.JetBrainsMono
import kotlinx.coroutines.launch

private enum class SettingsPage(
    val group: String,
    val title: String,
    val breadcrumb: String,
    val keywords: String
) {
    APPEARANCE("Appearance", "Appearance", "Appearance & Color Scheme", "theme color scheme darcula contrast json compact autosave"),
    EDITOR_GENERAL("Editor", "General", "Editor > General", "soft wrap line numbers highlight gutter symbol bar indent brackets"),
    EDITOR_FONT("Editor", "Font", "Editor > Font", "font size spacing jetbrains mono preview"),
    EDITOR_CODE_STYLE("Editor", "Code Style", "Editor > Code Style", "tab indent spaces"),
    EDITOR_LSP("Editor", "Clangd LSP", "Editor > Clangd LSP", "lsp autocomplete clangd trigger debounce restart"),
    BUILD_TOOLCHAINS("Build", "Toolchains", "Build > Toolchains", "clang lld clangd lldb ndk arm64"),
    BUILD_COMPILER("Build", "Compiler", "Build > Compiler", "c++17 c++20 c++23 c11 c17 debug release o2 o3 werror flags cache clean"),
    BUILD_RUN("Build", "Run / Env", "Build > Run Arguments & Environment", "args argv env environment variables"),
    BUILD_DEBUGGER("Build", "Debugger", "Build > Debugger (LLDB)", "lldb breakpoint main"),
    PLUGINS_PACKAGES("Plugins", "Packages", "Plugins > C/C++ Packages", "package library json stb doctest picosha2 download github"),
    PLUGINS_SNIPPETS("Plugins", "Snippets", "Plugins > Code Snippets", "snippet live template prefix"),
    TOOLS_AI("Tools", "AI Assistant", "Tools > AI Assistant", "gemini openai deepseek ollama api key model rounds"),
    TOOLS_MCP("Tools", "MCP Servers", "Tools > MCP Servers", "mcp remote http sse bearer tools"),
    TOOLS_TERMINAL("Tools", "Terminal", "Tools > Terminal & Keymap", "shell sh pty font shortcuts keymap"),
    ABOUT("About", "About", "About & Open-Source Licenses", "version license apache mit bsd lgpl")
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun IdeSettingsDialog(
    initialIde: IdeSettings,
    initialAi: AiSettings,
    debugBuildMode: Boolean,
    toolchain: ToolchainManager,
    packageManager: PackageManager,
    snippetManager: SnippetManager,
    initialSection: String = "Editor",
    mcpStatusText: String,
    lspReady: Boolean,
    onToggleDebugMode: (Boolean) -> Unit,
    onCleanBuildCache: () -> String,
    onRestartLsp: () -> Unit,
    onPackagesChanged: () -> Unit,
    onSnippetsChanged: (List<CodeSnippet>) -> Unit,
    onTestMcp: (url: String, token: String) -> Unit,
    onApply: (IdeSettings, AiSettings) -> Unit,
    onDismiss: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var searchQuery by remember { mutableStateOf("") }
    var activePage by remember {
        mutableStateOf(
            when (initialSection) {
                "AI & MCP" -> SettingsPage.TOOLS_AI
                "MCP" -> SettingsPage.TOOLS_MCP
                "Packages" -> SettingsPage.PLUGINS_PACKAGES
                "Build" -> SettingsPage.BUILD_COMPILER
                "About" -> SettingsPage.ABOUT
                else -> SettingsPage.APPEARANCE
            }
        )
    }

    var ide by remember { mutableStateOf(initialIde) }
    var ai by remember { mutableStateOf(initialAi) }
    var isDebug by remember { mutableStateOf(debugBuildMode) }
    var cleanMsg by remember { mutableStateOf("") }
    var themeJsonMsg by remember { mutableStateOf("") }

    // Packages state
    var pkgRefreshTick by remember { mutableIntStateOf(0) }
    var pkgBusyId by remember { mutableStateOf<String?>(null) }
    var pkgMsg by remember { mutableStateOf("") }

    // Snippets state
    var snippets by remember { mutableStateOf(snippetManager.loadAll()) }
    var newSnipPrefix by remember { mutableStateOf("") }
    var newSnipTitle by remember { mutableStateOf("") }
    var newSnipBody by remember { mutableStateOf("") }

    val hasChanges = ide != initialIde || ai != initialAi || isDebug != debugBuildMode

    val filteredPages = remember(searchQuery) {
        val q = searchQuery.trim().lowercase()
        if (q.isEmpty()) SettingsPage.entries
        else SettingsPage.entries.filter {
            it.title.lowercase().contains(q) || it.group.lowercase().contains(q) || it.keywords.contains(q)
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(6.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(IntUiColors.EditorBg)
                .border(1.dp, Color(0xFF43454A), RoundedCornerShape(8.dp))
        ) {
            // === HEADER BAR ===
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(40.dp)
                    .background(IntUiColors.PanelBg)
                    .padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_expui_settings),
                    contentDescription = null,
                    tint = Color.Unspecified,
                    modifier = Modifier.size(15.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text("Settings", color = IntUiColors.TextBright, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.width(10.dp))
                IntUiSearchField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = "Search settings...",
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(10.dp))
                Icon(
                    painter = painterResource(R.drawable.ic_expui_close),
                    contentDescription = "Close",
                    tint = Color.Unspecified,
                    modifier = Modifier.size(15.dp).clickable { onDismiss() }
                )
            }

            HorizontalDivider(color = IntUiColors.Border, thickness = 1.dp)

            // === TWO-PANE BODY ===
            Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
                // LEFT TREE (compact 108dp for portrait phones)
                Column(
                    modifier = Modifier
                        .width(108.dp)
                        .fillMaxHeight()
                        .background(IntUiColors.PanelBg)
                        .verticalScroll(rememberScrollState())
                        .padding(vertical = 4.dp)
                ) {
                    var lastGroup = ""
                    for (page in filteredPages) {
                        if (page.group != lastGroup && page.group != page.title) {
                            lastGroup = page.group
                            Text(
                                text = page.group,
                                color = IntUiColors.TextMuted,
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(start = 8.dp, top = 7.dp, bottom = 2.dp)
                            )
                        }
                        val selected = page == activePage
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(27.dp)
                                .background(if (selected) IntUiColors.SelectionBg else Color.Transparent)
                                .clickable { activePage = page },
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .width(2.5.dp)
                                    .fillMaxHeight()
                                    .background(if (selected) IntUiColors.AccentBlue else Color.Transparent)
                            )
                            Text(
                                text = page.title,
                                color = if (selected) IntUiColors.TextBright else IntUiColors.TextPrimary,
                                fontSize = 11.sp,
                                fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(
                                    start = if (page.group == page.title) 7.dp else 12.dp,
                                    end = 4.dp
                                )
                            )
                        }
                    }
                }

                VerticalDivider(color = IntUiColors.Border, thickness = 1.dp)

                // RIGHT DETAIL PANE
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .background(IntUiColors.EditorBg)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 11.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(activePage.breadcrumb, color = IntUiColors.TextBright, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    HorizontalDivider(color = IntUiColors.Divider, thickness = 1.dp)

                    when (activePage) {
                        SettingsPage.APPEARANCE -> {
                            IntUiSection("Color Scheme")
                            IntUiSegmented("Theme", BuiltInPalettes.allNames, ide.colorScheme) {
                                ide = ide.copy(colorScheme = it)
                                IntUiColors.applyScheme(it, ide.customThemeJson)
                            }
                            if (ide.colorScheme == "Custom JSON") {
                                IntUiTextField(
                                    label = "Custom Theme JSON Plugin",
                                    value = ide.customThemeJson,
                                    onValueChange = { ide = ide.copy(customThemeJson = it) },
                                    placeholder = """{"editorBg":"#1B1F27","panelBg":"#232834","accentBlue":"#5E81AC"}""",
                                    singleLine = false
                                )
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    IntUiButton("Preview JSON Theme", primary = false) {
                                        val res = BuiltInPalettes.fromJson(ide.customThemeJson)
                                        themeJsonMsg = res.fold(
                                            onSuccess = { p -> IntUiColors.activePalette = p; "Applied '${p.name}'" },
                                            onFailure = { e -> "Invalid JSON: ${e.message}" }
                                        )
                                    }
                                }
                                if (themeJsonMsg.isNotEmpty()) {
                                    Text(themeJsonMsg, color = IntUiColors.TextMuted, fontSize = 10.5.sp, fontFamily = JetBrainsMono)
                                }
                            }
                            IntUiSection("UI Density & Saving")
                            IntUiCheckbox("Compact Mode (tighter toolbar & tabs)", ide.compactUi) {
                                ide = ide.copy(compactUi = it)
                            }
                            IntUiCheckbox("Auto-save modified files before Build / Run", ide.autoSaveOnRun) {
                                ide = ide.copy(autoSaveOnRun = it)
                            }
                        }

                        SettingsPage.EDITOR_GENERAL -> {
                            IntUiSection("Soft Wraps & Smart Editing")
                            IntUiCheckbox("Soft-wrap lines (Cắt dòng tự động)", ide.softWrap) {
                                ide = ide.copy(softWrap = it)
                            }
                            IntUiCheckbox("Auto-indent on Enter", ide.autoIndent) {
                                ide = ide.copy(autoIndent = it)
                            }
                            IntUiCheckbox("Auto-close brackets & quotes ({}, (), \"\")", ide.autoCloseBrackets) {
                                ide = ide.copy(autoCloseBrackets = it)
                            }
                            IntUiSection("Gutter & Appearance")
                            IntUiCheckbox("Show line numbers & breakpoint gutter", ide.showLineNumbers) {
                                ide = ide.copy(showLineNumbers = it)
                            }
                            IntUiCheckbox("Highlight active line in gutter", ide.highlightActiveLine) {
                                ide = ide.copy(highlightActiveLine = it)
                            }
                            IntUiCheckbox("Show Quick Symbol & Action Bar", ide.showQuickSymbolBar) {
                                ide = ide.copy(showQuickSymbolBar = it)
                            }
                            IntUiCheckbox("Pinch to zoom font size (Editor & Terminal)", ide.pinchToZoomFont) {
                                ide = ide.copy(pinchToZoomFont = it)
                            }
                        }

                        SettingsPage.EDITOR_FONT -> {
                            IntUiSection("Typography")
                            Text("Font: JetBrains Mono (SIL OFL-1.1)", color = IntUiColors.TextPrimary, fontSize = 11.5.sp)
                            IntUiStepper("Font Size", ide.editorFontSize, "sp", 8..26) {
                                ide = ide.copy(editorFontSize = it)
                            }
                            IntUiStepper("Line Height Extra", ide.editorLineSpacing, "sp", 4..14) {
                                ide = ide.copy(editorLineSpacing = it)
                            }
                            IntUiSection("Live Preview")
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(Color(0xFF16171A))
                                    .border(1.dp, IntUiColors.Border, RoundedCornerShape(4.dp))
                                    .padding(8.dp)
                            ) {
                                Text(
                                    text = "#include <iostream>\nint main() {\n    std::cout << \"CForge\" << '\\n';\n}",
                                    color = IntUiColors.TextPrimary,
                                    fontFamily = JetBrainsMono,
                                    fontSize = ide.editorFontSize.sp,
                                    lineHeight = (ide.editorFontSize + ide.editorLineSpacing).sp
                                )
                            }
                        }

                        SettingsPage.EDITOR_CODE_STYLE -> {
                            IntUiSection("Tabs and Indents")
                            IntUiSegmented("Tab size", listOf("2", "4", "8"), ide.tabSize.toString()) {
                                ide = ide.copy(tabSize = it.toInt())
                            }
                            IntUiCheckbox("Use tab character (\\t) instead of spaces", ide.useTabCharacter) {
                                ide = ide.copy(useTabCharacter = it)
                            }
                        }

                        SettingsPage.EDITOR_LSP -> {
                            IntUiSection("Clangd 21 Language Server")
                            Text(
                                text = if (lspReady) "Status: Running (compile_commands.json active)" else "Status: Initializing / Stopped",
                                color = if (lspReady) IntUiColors.RunGreen else IntUiColors.WarnYellow,
                                fontFamily = JetBrainsMono,
                                fontSize = 11.sp
                            )
                            IntUiCheckbox("Auto-trigger completion on '.', '::', '->'", ide.lspAutoTrigger) {
                                ide = ide.copy(lspAutoTrigger = it)
                            }
                            IntUiStepper("Sync Delay", ide.lspDebounceMs, "ms", 150..800, step = 50) {
                                ide = ide.copy(lspDebounceMs = it)
                            }
                            IntUiButton("Restart clangd Server", primary = false) {
                                onRestartLsp()
                            }
                        }

                        SettingsPage.BUILD_TOOLCHAINS -> {
                            IntUiSection("Standalone ARM64 Binaries")
                            ToolchainCheckRow("Clang 21 Compiler", toolchain.clangBin.exists(), toolchain.clangBin.name)
                            ToolchainCheckRow("LLD 21 Linker", toolchain.lldBin.exists(), toolchain.lldBin.name)
                            ToolchainCheckRow("clangd 21 LSP", toolchain.clangdBin.exists(), toolchain.clangdBin.name)
                            ToolchainCheckRow("LLDB 21 Debugger", toolchain.lldbBin.exists(), toolchain.lldbBin.name)
                            ToolchainCheckRow("lldb-server", toolchain.lldbServerBin.exists(), toolchain.lldbServerBin.name)
                            ToolchainCheckRow("CMake 4.5 Build System", toolchain.cmakeBin.exists(), toolchain.cmakeBin.name)
                            ToolchainCheckRow("Ninja 1.13 Build Tool", toolchain.ninjaBin.exists(), toolchain.ninjaBin.name)
                            IntUiSection("Sysroot & Desktop Shims")
                            Text(
                                "NDK r27 (aarch64-linux-android29)\n<conio.h>  <windows.h>  <ncurses.h>  <SDL2/SDL.h> (Touch)",
                                color = IntUiColors.TextMuted,
                                fontFamily = JetBrainsMono,
                                fontSize = 10.5.sp,
                                lineHeight = 15.sp
                            )
                        }

                        SettingsPage.BUILD_COMPILER -> {
                            IntUiSection("Standards & Optimization")
                            IntUiSegmented("C++ Standard", listOf("c++11", "c++14", "c++17", "c++20", "c++23"), ide.cppStandard) {
                                ide = ide.copy(cppStandard = it)
                            }
                            IntUiSegmented("C Standard", listOf("c11", "c17"), ide.cStandard) {
                                ide = ide.copy(cStandard = it)
                            }
                            IntUiSegmented("Build Profile", listOf("Debug (-g)", "Release"), if (isDebug) "Debug (-g)" else "Release") {
                                isDebug = it.startsWith("Debug")
                            }
                            IntUiSegmented("Release Opt Level", listOf("-O0", "-O1", "-O2", "-O3", "-Os"), ide.optLevel) {
                                ide = ide.copy(optLevel = it)
                            }
                            IntUiCheckbox("Treat warnings as errors (-Werror)", ide.warningsAsErrors) {
                                ide = ide.copy(warningsAsErrors = it)
                            }
                            IntUiTextField("Extra Compiler Flags", ide.extraCompilerFlags, { ide = ide.copy(extraCompilerFlags = it) }, "e.g. -Wextra -Wno-unused")
                            IntUiTextField("Extra Linker Flags", ide.extraLinkerFlags, { ide = ide.copy(extraLinkerFlags = it) }, "e.g. -s")
                            IntUiSection("Incremental Cache")
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IntUiButton("Clean Build Cache (.o)", primary = false) { cleanMsg = onCleanBuildCache() }
                                if (cleanMsg.isNotEmpty()) {
                                    Spacer(Modifier.width(8.dp))
                                    Text(cleanMsg, color = IntUiColors.RunGreen, fontSize = 10.5.sp, fontFamily = JetBrainsMono)
                                }
                            }
                        }

                        SettingsPage.BUILD_RUN -> {
                            IntUiSection("Execution Configuration")
                            IntUiTextField(
                                label = "Program CLI Arguments (argv)",
                                value = ide.programArgs,
                                onValueChange = { ide = ide.copy(programArgs = it) },
                                placeholder = "e.g. --verbose input.txt"
                            )
                            IntUiTextField(
                                label = "Environment Variables (KEY=VAL;KEY2=VAL2)",
                                value = ide.programEnvVars,
                                onValueChange = { ide = ide.copy(programEnvVars = it) },
                                placeholder = "e.g. DEBUG=1;MODE=fast"
                            )
                        }

                        SettingsPage.BUILD_DEBUGGER -> {
                            IntUiSection("LLDB 21 Options")
                            IntUiCheckbox("Stop at main() if no breakpoints are set", ide.lldbStopOnMain) {
                                ide = ide.copy(lldbStopOnMain = it)
                            }
                            Text(
                                "Visual Debugger parses `frame variable` and `bt` into clickable Variables & Call Stack tables.",
                                color = IntUiColors.TextMuted,
                                fontSize = 11.sp,
                                lineHeight = 15.sp
                            )
                        }

                        SettingsPage.PLUGINS_PACKAGES -> {
                            IntUiSection("On-Demand C/C++ Packages (Upstream GitHub)")
                            Text(
                                "Installed into filesDir/packages/include and auto-added to Clang + clangd LSP.",
                                color = IntUiColors.TextMuted,
                                fontSize = 10.5.sp
                            )
                            if (pkgMsg.isNotEmpty()) {
                                Text(pkgMsg, color = IntUiColors.AccentBlue, fontFamily = JetBrainsMono, fontSize = 10.5.sp)
                            }
                            key(pkgRefreshTick) {
                                for (pkg in packageManager.catalog) {
                                    val installed = packageManager.isInstalled(pkg)
                                    val busy = pkgBusyId == pkg.id
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(4.dp))
                                            .background(IntUiColors.PanelBg)
                                            .border(1.dp, IntUiColors.Border, RoundedCornerShape(4.dp))
                                            .padding(8.dp)
                                    ) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text("${pkg.name}  [${pkg.license}]", color = IntUiColors.TextBright, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                                                Text("${pkg.includeHeader} — ${pkg.description}", color = IntUiColors.TextMuted, fontSize = 10.sp)
                                            }
                                            Spacer(Modifier.width(6.dp))
                                            IntUiButton(
                                                label = when {
                                                    busy -> "..."
                                                    installed -> "Remove"
                                                    else -> "Install"
                                                },
                                                primary = !installed,
                                                enabled = !busy
                                            ) {
                                                if (installed) {
                                                    packageManager.uninstall(pkg)
                                                    pkgRefreshTick++
                                                    pkgMsg = "Removed ${pkg.name}"
                                                    onPackagesChanged()
                                                } else {
                                                    pkgBusyId = pkg.id
                                                    pkgMsg = "Downloading ${pkg.name}..."
                                                    scope.launch {
                                                        val r = packageManager.install(pkg)
                                                        pkgBusyId = null
                                                        pkgRefreshTick++
                                                        pkgMsg = r.fold(
                                                            onSuccess = { sz -> onPackagesChanged(); "Installed ${pkg.name} (${sz / 1024} KB)" },
                                                            onFailure = { e -> "Failed ${pkg.name}: ${e.message}" }
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        SettingsPage.PLUGINS_SNIPPETS -> {
                            IntUiSection("Live Templates (Insert via Editor ⋮ Menu)")
                            for (sn in snippets) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(IntUiColors.PanelBg)
                                        .padding(horizontal = 8.dp, vertical = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(sn.prefix, color = IntUiColors.SynKeyword, fontFamily = JetBrainsMono, fontSize = 11.sp, modifier = Modifier.width(56.dp))
                                    Text(sn.title, color = IntUiColors.TextPrimary, fontSize = 11.sp, modifier = Modifier.weight(1f))
                                    Text(
                                        "✕",
                                        color = IntUiColors.ErrorRed,
                                        fontSize = 11.sp,
                                        modifier = Modifier.clickable {
                                            snippets = snippetManager.deleteSnippet(sn.prefix)
                                            onSnippetsChanged(snippets)
                                        }.padding(horizontal = 4.dp)
                                    )
                                }
                            }
                            IntUiSection("Add Custom Snippet")
                            IntUiTextField("Prefix", newSnipPrefix, { newSnipPrefix = it }, "e.g. dijkstra")
                            IntUiTextField("Title", newSnipTitle, { newSnipTitle = it }, "e.g. Dijkstra Template")
                            IntUiTextField("Code Body", newSnipBody, { newSnipBody = it }, "C++ snippet code...", singleLine = false)
                            IntUiButton("Add Snippet", primary = false) {
                                if (newSnipPrefix.isNotBlank() && newSnipBody.isNotBlank()) {
                                    snippets = snippetManager.addSnippet(
                                        CodeSnippet(newSnipPrefix.trim(), newSnipTitle.ifBlank { newSnipPrefix }.trim(), newSnipBody)
                                    )
                                    onSnippetsChanged(snippets)
                                    newSnipPrefix = ""; newSnipTitle = ""; newSnipBody = ""
                                }
                            }
                        }

                        SettingsPage.TOOLS_AI -> {
                            IntUiSection("Provider Preset")
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                for ((pName, pUrl, pModel) in AiAgentClient.PROVIDER_PRESETS) {
                                    val sel = ai.provider == pName
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(4.dp))
                                            .background(if (sel) IntUiColors.SelectionBg else IntUiColors.PanelBg)
                                            .border(1.dp, if (sel) IntUiColors.AccentBlue else Color(0xFF4E5157), RoundedCornerShape(4.dp))
                                            .clickable { ai = ai.copy(provider = pName, baseUrl = pUrl, model = pModel) }
                                            .padding(horizontal = 8.dp, vertical = 4.dp)
                                    ) {
                                        Text(pName, color = if (sel) IntUiColors.TextBright else IntUiColors.TextPrimary, fontSize = 11.sp)
                                    }
                                }
                            }
                            IntUiTextField("Chat Completions URL", ai.baseUrl, { ai = ai.copy(baseUrl = it) }, "https://.../chat/completions")
                            IntUiTextField("Model ID", ai.model, { ai = ai.copy(model = it) }, "gemini-2.5-flash")
                            IntUiTextField("API Key (optional for Ollama LAN)", ai.apiKey, { ai = ai.copy(apiKey = it) }, "Enter API key", masked = true)
                            IntUiStepper("Max Tool Rounds", ide.aiMaxToolRounds, "", 1..12) {
                                ide = ide.copy(aiMaxToolRounds = it)
                            }
                        }

                        SettingsPage.TOOLS_MCP -> {
                            IntUiSection("Built-in IDE MCP Tools")
                            Text(
                                "• list_files  • read_file  • propose_edit (Diff)\n• build_project  • run_binary  • get_diagnostics",
                                color = IntUiColors.RunGreen,
                                fontFamily = JetBrainsMono,
                                fontSize = 10.5.sp,
                                lineHeight = 16.sp
                            )
                            IntUiSection("Remote MCP Server (HTTP / SSE)")
                            IntUiTextField("Endpoint URL", ai.mcpUrl, { ai = ai.copy(mcpUrl = it) }, "http://192.168.1.x:3000/mcp")
                            IntUiTextField("Bearer Token (optional)", ai.mcpToken, { ai = ai.copy(mcpToken = it) }, "Optional token", masked = true)
                            IntUiButton("Test & Discover Tools", primary = false) {
                                onTestMcp(ai.mcpUrl, ai.mcpToken)
                            }
                            if (mcpStatusText.isNotEmpty()) {
                                Text(mcpStatusText, color = IntUiColors.TextMuted, fontFamily = JetBrainsMono, fontSize = 10.5.sp)
                            }
                        }

                        SettingsPage.TOOLS_TERMINAL -> {
                            IntUiSection("Shell & Environment")
                            IntUiTextField(
                                label = "Shell Path (e.g. /system/bin/sh or bash)",
                                value = ide.terminalShellPath,
                                onValueChange = { ide = ide.copy(terminalShellPath = it) },
                                placeholder = "/system/bin/sh"
                            )
                            IntUiSegmented(
                                label = "Start Directory",
                                options = listOf("Project", "Home"),
                                selected = ide.terminalStartDir
                            ) { ide = ide.copy(terminalStartDir = it) }
                            IntUiTextField(
                                label = "Startup Command (optional)",
                                value = ide.terminalStartupCmd,
                                onValueChange = { ide = ide.copy(terminalStartupCmd = it) },
                                placeholder = "e.g. fastfetch"
                            )
                            IntUiSection("Display & Behavior")
                            IntUiStepper("Console Font Size", ide.terminalFontSize, "sp", 8..22) {
                                ide = ide.copy(terminalFontSize = it)
                            }
                            IntUiSegmented(
                                label = "Scrollback Lines",
                                options = listOf("500", "2000", "5000", "10000"),
                                selected = ide.terminalScrollbackLines.toString()
                            ) { ide = ide.copy(terminalScrollbackLines = it.toIntOrNull() ?: 2000) }
                            IntUiCheckbox("Auto-scroll to bottom on output", ide.terminalAutoScroll) {
                                ide = ide.copy(terminalAutoScroll = it)
                            }
                            IntUiCheckbox("Pinch to zoom font size (Editor & Terminal)", ide.pinchToZoomFont) {
                                ide = ide.copy(pinchToZoomFont = it)
                            }
                            IntUiSection("Package Manager (Termux APT)")
                            IntUiSegmented(
                                label = "APT Mirror",
                                options = listOf("Cloudflare", "FCIX", "USTC"),
                                selected = ide.aptMirror
                            ) { ide = ide.copy(aptMirror = it) }
                            IntUiSection("Hardware Keyboard Shortcuts (CLion)")
                            Text(
                                "Ctrl+S  Save All         Ctrl+F  Find/Replace\nCtrl+D  Duplicate Line   Ctrl+Y  Delete Line\nCtrl+/  Toggle Comment   Ctrl+B  Go to Def\nCtrl+Z / Ctrl+Shift+Z    Undo / Redo\nCtrl+Alt+L  Reformat     F9 / Shift+F10  Build / Run",
                                color = IntUiColors.TextMuted,
                                fontFamily = JetBrainsMono,
                                fontSize = 10.sp,
                                lineHeight = 15.sp
                            )
                        }

                        SettingsPage.ABOUT -> {
                            IntUiSection("CForge IDE")
                            Text(
                                "Version 1.0 (ARM64 Standalone)\nZero-Root, Zero-Termux Native C/C++ IDE.",
                                color = IntUiColors.TextPrimary,
                                fontSize = 11.5.sp,
                                lineHeight = 16.sp
                            )
                            IntUiSection("Open-Source Licenses")
                            Text(
                                "• LLVM / Clang / LLD / clangd / LLDB 21 — Apache-2.0 w/ LLVM Exception\n• CMake 4.5 (BSD-3), Ninja 1.13 (Apache-2.0), Eclipse JGit (EDL-1.0 / BSD-3)\n• Android NDK r27 Sysroot — Apache-2.0 / BSD / MIT\n• JetBrains ExpUI Icons (Apache-2.0) & JetBrains Mono Font (SIL OFL-1.1)\n• OpenSSL 4 (Apache-2.0), libcurl (MIT), libarchive (BSD-2), libuv/expat/jsoncpp/nghttp2/nghttp3/ngtcp2 (MIT), libssh2/libedit/zstd (BSD-3), rhash/lzma (0BSD), Python 3.14 (PSF-2.0), libiconv (LGPL-2.1 dynamic .so)",
                                color = IntUiColors.TextMuted,
                                fontSize = 10.5.sp,
                                lineHeight = 15.sp
                            )
                        }
                    }
                }
            }

            HorizontalDivider(color = IntUiColors.Border, thickness = 1.dp)

            // === FOOTER BAR (Cancel | Apply | OK) ===
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp)
                    .background(IntUiColors.PanelBg)
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.End
            ) {
                IntUiButton("Cancel", primary = false) {
                    IntUiColors.applyScheme(initialIde.colorScheme, initialIde.customThemeJson)
                    onDismiss()
                }
                Spacer(Modifier.width(8.dp))
                IntUiButton("Apply", primary = false, enabled = hasChanges) {
                    onToggleDebugMode(isDebug)
                    onApply(ide, ai)
                }
                Spacer(Modifier.width(8.dp))
                IntUiButton("OK", primary = true) {
                    onToggleDebugMode(isDebug)
                    onApply(ide, ai)
                    onDismiss()
                }
            }
        }
    }
}

// === PIXEL-PERFECT JETBRAINS INT UI CONTROLS ===

@Composable
private fun IntUiSection(title: String) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(top = 2.dp)) {
        Text(title, color = IntUiColors.TextBright, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.width(8.dp))
        HorizontalDivider(color = IntUiColors.Divider, thickness = 1.dp, modifier = Modifier.weight(1f))
    }
}

/**
 * JetBrains Int UI Checkbox with razor-sharp vector Canvas checkmark (zero font-baseline drift).
 */
@Composable
private fun IntUiCheckbox(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(16.dp)
                .clip(RoundedCornerShape(3.dp))
                .background(if (checked) IntUiColors.AccentBlue else IntUiColors.PanelBg)
                .border(
                    width = 1.dp,
                    color = if (checked) IntUiColors.AccentBlue else Color(0xFF5A5D63),
                    shape = RoundedCornerShape(3.dp)
                ),
            contentAlignment = Alignment.Center
        ) {
            if (checked) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val w = size.width
                    val h = size.height
                    val path = Path().apply {
                        moveTo(w * 0.22f, h * 0.52f)
                        lineTo(w * 0.43f, h * 0.72f)
                        lineTo(w * 0.78f, h * 0.30f)
                    }
                    drawPath(
                        path = path,
                        color = Color.White,
                        style = Stroke(
                            width = 1.9.dp.toPx(),
                            cap = StrokeCap.Round,
                            join = StrokeJoin.Round
                        )
                    )
                }
            }
        }
        Spacer(Modifier.width(9.dp))
        Text(label, color = IntUiColors.TextPrimary, fontSize = 11.5.sp, lineHeight = 15.sp, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun IntUiSearchField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier
) {
    var focused by remember { mutableStateOf(false) }
    Row(
        modifier = modifier
            .height(26.dp)
            .clip(RoundedCornerShape(4.dp))
            .background(IntUiColors.EditorBg)
            .border(
                width = if (focused) 1.5.dp else 1.dp,
                color = if (focused) IntUiColors.AccentBlue else Color(0xFF4E5157),
                shape = RoundedCornerShape(4.dp)
            )
            .padding(horizontal = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(painter = painterResource(R.drawable.ic_expui_search), contentDescription = null, tint = Color.Unspecified, modifier = Modifier.size(13.dp))
        Spacer(Modifier.width(5.dp))
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            textStyle = TextStyle(color = IntUiColors.TextBright, fontSize = 11.5.sp),
            cursorBrush = SolidColor(IntUiColors.AccentBlue),
            modifier = Modifier.weight(1f).onFocusChanged { focused = it.isFocused },
            decorationBox = { inner ->
                if (value.isEmpty()) Text(placeholder, color = IntUiColors.TextMuted, fontSize = 11.sp)
                inner()
            }
        )
    }
}

@Composable
private fun IntUiTextField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    masked: Boolean = false,
    singleLine: Boolean = true
) {
    var focused by remember { mutableStateOf(false) }
    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(label, color = IntUiColors.TextMuted, fontSize = 10.5.sp)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = if (singleLine) 30.dp else 64.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(IntUiColors.PanelBg)
                .border(
                    width = if (focused) 1.5.dp else 1.dp,
                    color = if (focused) IntUiColors.AccentBlue else Color(0xFF4E5157),
                    shape = RoundedCornerShape(4.dp)
                )
                .padding(horizontal = 8.dp, vertical = 6.dp),
            contentAlignment = if (singleLine) Alignment.CenterStart else Alignment.TopStart
        ) {
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = singleLine,
                visualTransformation = if (masked) PasswordVisualTransformation() else VisualTransformation.None,
                textStyle = TextStyle(color = IntUiColors.TextBright, fontFamily = JetBrainsMono, fontSize = 11.5.sp),
                cursorBrush = SolidColor(IntUiColors.AccentBlue),
                modifier = Modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused },
                decorationBox = { inner ->
                    if (value.isEmpty()) Text(placeholder, color = IntUiColors.TextMuted, fontSize = 11.sp)
                    inner()
                }
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun IntUiSegmented(label: String, options: List<String>, selected: String, onSelect: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, color = IntUiColors.TextMuted, fontSize = 10.5.sp)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            for (opt in options) {
                val sel = opt == selected
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(if (sel) IntUiColors.AccentBlue else IntUiColors.PanelBg)
                        .border(1.dp, if (sel) IntUiColors.AccentBlue else Color(0xFF4E5157), RoundedCornerShape(4.dp))
                        .clickable { onSelect(opt) }
                        .padding(horizontal = 9.dp, vertical = 4.dp)
                ) {
                    Text(
                        opt,
                        color = if (sel) Color.White else IntUiColors.TextPrimary,
                        fontSize = 11.sp,
                        fontFamily = JetBrainsMono,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }
    }
}

@Composable
private fun IntUiStepper(
    label: String,
    value: Int,
    unit: String,
    range: IntRange,
    step: Int = 1,
    onChange: (Int) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            color = IntUiColors.TextPrimary,
            fontSize = 11.5.sp,
            modifier = Modifier.weight(1f).padding(end = 8.dp)
        )
        Row(
            modifier = Modifier
                .height(28.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(IntUiColors.PanelBg)
                .border(1.dp, Color(0xFF4E5157), RoundedCornerShape(4.dp)),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .clickable(enabled = value > range.first) { onChange((value - step).coerceAtLeast(range.first)) }
                    .padding(horizontal = 9.dp),
                contentAlignment = Alignment.Center
            ) {
                Text("−", color = if (value > range.first) IntUiColors.TextBright else IntUiColors.TextMuted, fontSize = 13.sp, maxLines = 1, softWrap = false)
            }
            VerticalDivider(color = IntUiColors.Border, thickness = 1.dp)
            Text(
                text = "$value$unit",
                color = IntUiColors.TextBright,
                fontFamily = JetBrainsMono,
                fontSize = 11.sp,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.padding(horizontal = 8.dp)
            )
            VerticalDivider(color = IntUiColors.Border, thickness = 1.dp)
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .clickable(enabled = value < range.last) { onChange((value + step).coerceAtMost(range.last)) }
                    .padding(horizontal = 9.dp),
                contentAlignment = Alignment.Center
            ) {
                Text("+", color = if (value < range.last) IntUiColors.TextBright else IntUiColors.TextMuted, fontSize = 13.sp, maxLines = 1, softWrap = false)
            }
        }
    }
}

@Composable
private fun IntUiButton(label: String, primary: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    val bg = when {
        !enabled -> IntUiColors.PanelBg
        primary -> IntUiColors.AccentBlue
        else -> Color(0xFF393B40)
    }
    val border = when {
        primary && enabled -> IntUiColors.AccentBlue
        else -> Color(0xFF4E5157)
    }
    val fg = when {
        !enabled -> IntUiColors.TextMuted
        primary -> Color.White
        else -> IntUiColors.TextBright
    }
    Box(
        modifier = Modifier
            .height(28.dp)
            .clip(RoundedCornerShape(4.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(4.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(label, color = fg, fontSize = 11.5.sp, fontWeight = if (primary) FontWeight.Medium else FontWeight.Normal, maxLines = 1, softWrap = false)
    }
}

@Composable
private fun ToolchainCheckRow(label: String, ok: Boolean, binName: String) {
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 1.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            if (ok) "✓" else "✕",
            color = if (ok) IntUiColors.RunGreen else IntUiColors.ErrorRed,
            fontWeight = FontWeight.Bold,
            fontSize = 12.sp,
            modifier = Modifier.width(16.dp)
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(label, color = IntUiColors.TextPrimary, fontSize = 11.5.sp)
            Text(binName, color = IntUiColors.TextMuted, fontFamily = JetBrainsMono, fontSize = 10.sp)
        }
    }
}
