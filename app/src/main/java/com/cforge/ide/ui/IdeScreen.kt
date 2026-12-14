package com.cforge.ide.ui

import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cforge.ide.R
import com.cforge.ide.core.*
import com.cforge.ide.ui.ai.AiAgentPanel
import com.cforge.ide.ui.editor.CodeEditorView
import com.cforge.ide.ui.settings.IdeSettingsDialog
import com.cforge.ide.ui.terminal.AnsiRenderer
import com.cforge.ide.ui.theme.IntUiColors
import com.cforge.ide.ui.theme.JetBrainsMono
import com.cforge.ide.ui.vcs.VcsPanel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

private enum class BottomTab { RUN, DEBUG, AI, VCS, TERMINAL, DISPLAY, BUILD, PROBLEMS }
private enum class DebugSubView { CONSOLE, VARIABLES, STACK }

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun IdeScreen(
    projectManager: ProjectManager,
    toolchain: ToolchainManager
) {
    val scope = rememberCoroutineScope()
    var projectDir by remember { mutableStateOf(projectManager.ensureDefaultProject()) }
    var availableProjects by remember { mutableStateOf(projectManager.listProjects()) }
    var showProjectSwitcher by remember { mutableStateOf(false) }
    var showNewProjectDialog by remember { mutableStateOf(false) }
    var showCloneDialog by remember { mutableStateOf(false) }
    var cloneUrl by remember { mutableStateOf("") }
    var cloneUser by remember { mutableStateOf("") }
    var cloneToken by remember { mutableStateOf("") }
    var isCloning by remember { mutableStateOf(false) }
    var showDeleteProjectDialog by remember { mutableStateOf(false) }
    var shellHistory by remember { mutableStateOf<List<String>>(emptyList()) }
    var shellHistoryIdx by remember { mutableIntStateOf(-1) }
    var terminalExpanded by remember { mutableStateOf(false) }
    var newProjectName by remember { mutableStateOf("") }
    var newProjectTemplate by remember { mutableStateOf("C++17 Console") }

    var projectFiles by remember { mutableStateOf(projectManager.listFiles(projectDir)) }
    var cmakeTargets by remember { mutableStateOf(CMakeParser.parseTargets(projectDir)) }
    var selectedConfig by remember { mutableStateOf("Current File") }
    var debugBuildMode by remember { mutableStateOf(true) }
    var showConfigMenu by remember { mutableStateOf(false) }

    var openTabs by remember {
        val mainFile = File(projectDir, "main.cpp")
        mutableStateOf(if (mainFile.exists()) listOf(mainFile) else projectFiles.take(1))
    }
    var activeFile by remember { mutableStateOf(openTabs.firstOrNull()) }
    var editorContents by remember { mutableStateOf(openTabs.associateWith { it.readText() }) }
    var dirtyFiles by remember { mutableStateOf(setOf<File>()) }
    var cursorLine by remember { mutableIntStateOf(1) }
    var cursorCol by remember { mutableIntStateOf(1) }

    var breakpoints by remember { mutableStateOf<Map<String, Set<Int>>>(emptyMap()) }
    var debugStopFile by remember { mutableStateOf<String?>(null) }
    var debugStopLine by remember { mutableIntStateOf(-1) }
    var debugState by remember { mutableStateOf("Idle") }
    var termTaskStatus by remember { mutableStateOf<String?>(null) }
    var debugVars by remember { mutableStateOf<List<DebugVariable>>(emptyList()) }
    var debugFrames by remember { mutableStateOf<List<DebugFrame>>(emptyList()) }
    var debugSubView by remember { mutableStateOf(DebugSubView.CONSOLE) }
    var vcsRefreshTick by remember { mutableIntStateOf(0) }

    var showProjectPanel by remember { mutableStateOf(false) }
    var showFindBar by remember { mutableStateOf(false) }
    var showBottomPanel by remember { mutableStateOf(true) }
    var bottomTab by remember { mutableStateOf(BottomTab.RUN) }

    var runOutput by remember { mutableStateOf("") }
    var debugOutput by remember { mutableStateOf("Tap Debug (bug icon) after setting breakpoints in the line gutter.\n") }
    var shellOutput by remember { mutableStateOf("") }
    var buildOutput by remember { mutableStateOf("Ready. Clang 21 + LLD + clangd LSP + LLDB 21 + SDL2.\n") }
    var buildDiagnostics by remember { mutableStateOf<List<DiagnosticItem>>(emptyList()) }
    var lspDiagMap by remember { mutableStateOf<Map<String, List<DiagnosticItem>>>(emptyMap()) }
    var completions by remember { mutableStateOf<List<CompletionItem>>(emptyList()) }
    var lspReady by remember { mutableStateOf(false) }
    var fbBitmap by remember { mutableStateOf<ImageBitmap?>(null) }

    var statusText by remember { mutableStateOf("Initializing sysroot...") }
    var isBuilding by remember { mutableStateOf(false) }
    var activeProc by remember { mutableStateOf<PtyProcess?>(null) }
    var shellProc by remember { mutableStateOf<PtyProcess?>(null) }
    var stdinInput by remember { mutableStateOf("") }
    var debugCmdInput by remember { mutableStateOf("") }
    var shellCmdInput by remember { mutableStateOf("") }
    var showNewFileDialog by remember { mutableStateOf(false) }
    var newFileName by remember { mutableStateOf("") }
    var renameTargetFile by remember { mutableStateOf<File?>(null) }
    var renameInput by remember { mutableStateOf("") }
    var contextMenuFile by remember { mutableStateOf<File?>(null) }
    var contextMenuTab by remember { mutableStateOf<File?>(null) }
    val clipboard = LocalClipboardManager.current
    var lspSyncJob by remember { mutableStateOf<Job?>(null) }

    val context = LocalContext.current
    val termuxApt = remember { TermuxAptClient(context) }
    val debugger = remember { LldbDebugger(toolchain) }
    val ideSettingsStore = remember { IdeSettingsStore(context) }
    var ideSettings by remember { mutableStateOf(ideSettingsStore.load()) }
    val packageManager = remember { PackageManager(context) }
    val snippetManager = remember { SnippetManager(context) }
    var snippets by remember { mutableStateOf(snippetManager.loadAll()) }
    val vcsManager = remember(projectDir) { VcsManager(projectDir) }
    val aiClient = remember { AiAgentClient(context) }
    var aiSettings by remember { mutableStateOf(aiClient.loadSettings()) }
    var showIdeSettings by remember { mutableStateOf(false) }
    var settingsInitialTab by remember { mutableStateOf("Appearance") }
    var aiMessages by remember { mutableStateOf<List<AgentChatMessage>>(emptyList()) }
    var pendingDiffs by remember { mutableStateOf<List<PendingDiff>>(emptyList()) }
    var aiPromptInput by remember { mutableStateOf("") }
    var aiStreamingText by remember { mutableStateOf("") }
    var aiLiveStatus by remember { mutableStateOf("") }
    var aiAgentMode by remember { mutableStateOf(true) }
    var aiAutoApply by remember { mutableStateOf(false) }
    var aiPanelExpanded by remember { mutableStateOf(false) }
    var aiBusy by remember { mutableStateOf(false) }
    var aiJob by remember { mutableStateOf<Job?>(null) }
    var mcpStatusText by remember { mutableStateOf("8 built-in IDE MCP tools active.") }
    var remoteToolCount by remember { mutableIntStateOf(0) }

    val lspClient = remember {
        ClangdLspClient(toolchain) { fileName, items ->
            scope.launch(Dispatchers.Main) { lspDiagMap = lspDiagMap + (fileName to items) }
        }
    }

    val allDiagnostics = remember(buildDiagnostics, lspDiagMap) {
        val lspAll = lspDiagMap.values.flatten()
        if (lspAll.isNotEmpty()) lspAll else buildDiagnostics
    }

    val mcpManager = remember(projectDir) {
        McpManager(
            toolchain = toolchain,
            projectDir = projectDir,
            getDiagnostics = { allDiagnostics },
            getActiveSettings = { ideSettings },
            onProposeDiff = { diff ->
                scope.launch(Dispatchers.Main) {
                    pendingDiffs = pendingDiffs + diff
                }
            },
            onAutoAppliedEdit = { target, newContent, summary ->
                scope.launch(Dispatchers.Main) {
                    target.parentFile?.mkdirs()
                    if (target.exists()) vcsManager.recordLocalHistory(target, "Before AI Auto-Apply")
                    target.writeText(newContent)
                    projectFiles = projectManager.listFiles(projectDir)
                    editorContents = editorContents + (target to newContent)
                    dirtyFiles = dirtyFiles - target
                    toolchain.writeCompileCommands(projectDir, projectFiles, ideSettings.cppStandard)
                    if (lspReady) lspClient.didOpenOrChange(target, newContent)
                    vcsRefreshTick++
                    statusText = "AI applied: $summary (${target.name})"
                }
            }
        ).also {
            if (aiSettings.mcpUrl.isNotBlank()) {
                it.configureRemote(aiSettings.mcpUrl, aiSettings.mcpToken)
            }
        }
    }
    LaunchedEffect(aiAutoApply, mcpManager) {
        mcpManager.autoApplyEdits = aiAutoApply
    }

    DisposableEffect(Unit) {
        onDispose {
            activeProc?.kill()
            shellProc?.kill()
            debugger.stop()
            lspClient.stop()
            aiJob?.cancel()
        }
    }
    val activeFileDiags = remember(activeFile, allDiagnostics) {
        val name = activeFile?.name ?: return@remember emptyList()
        allDiagnostics.filter { it.file == name }
    }

    LaunchedEffect(Unit) {
        IntUiColors.applyScheme(ideSettings.colorScheme, ideSettings.customThemeJson)
        termuxApt.setPreferredMirror(ideSettings.aptMirror)
        val ok = toolchain.ensureSysroot { msg ->
            statusText = msg
            buildOutput += "$msg\n"
        }
        if (ok) {
            toolchain.writeCompileCommands(projectDir, projectFiles, ideSettings.cppStandard)
            statusText = "Starting clangd LSP..."
            val started = lspClient.start(projectDir, scope)
            lspReady = started
            if (started) {
                activeFile?.let { f -> lspClient.didOpenOrChange(f, editorContents[f] ?: "") }
                statusText = "Clang 21 + clangd + LLDB ready"
            } else {
                statusText = "Clang 21 + LLDB ready"
            }
        }
    }

    fun appendShellOutput(chunk: String) {
        val combined = shellOutput + chunk
        val maxLines = ideSettings.terminalScrollbackLines.coerceIn(500, 10000)
        val lines = combined.lines()
        shellOutput = if (lines.size > maxLines) lines.takeLast(maxLines).joinToString("\n") else combined
    }

    fun startOrRestartShell(clearFirst: Boolean = false) {
        shellProc?.kill()
        shellProc = null
        val configuredShell = ideSettings.terminalShellPath.trim().ifEmpty { "/system/bin/sh" }
        val resolvedShell = when {
            File(configuredShell).canExecute() -> configuredShell
            File(termuxApt.usrDir, "bin/$configuredShell").canExecute() -> File(termuxApt.usrDir, "bin/$configuredShell").absolutePath
            else -> "/system/bin/sh"
        }
        val startCwd = if (ideSettings.terminalStartDir == "Home") context.filesDir.absolutePath else projectDir.absolutePath
        val sp = PtyProcess.spawn(
            cmd = resolvedShell,
            args = listOf(File(resolvedShell).name),
            env = toolchain.baseEnv(),
            cwd = startCwd
        )
        shellProc = sp
        if (sp != null) {
            if (clearFirst || shellOutput.isEmpty()) {
                shellOutput = "\u001B[1;36mCForge Dev Shell\u001B[0m (\u001B[32m${projectDir.name}\u001B[0m | ${File(resolvedShell).name})\n\u001B[90mTools: clang++, clang, cmake, ninja, lldb, git, pkg  |  type 'help'\u001B[0m\n"
            }
            if (ideSettings.terminalStartupCmd.isNotBlank()) {
                sp.writeInput(ideSettings.terminalStartupCmd.trim() + "\n")
            }
            scope.launch(Dispatchers.Main) {
                sp.readLoop { chunk -> appendShellOutput(chunk) }
                shellProc = null
            }
        }
    }

    // Start interactive shell when Terminal tab is opened
    LaunchedEffect(bottomTab) {
        if (bottomTab == BottomTab.TERMINAL && shellProc == null) {
            startOrRestartShell(clearFirst = false)
        }
    }

    // Live SDL2 framebuffer watcher
    LaunchedEffect(activeProc) {
        val proc = activeProc ?: return@LaunchedEffect
        var lastMod = 0L
        while (proc.isAlive) {
            val f = toolchain.framebufferFile
            if (f.exists() && f.lastModified() != lastMod) {
                lastMod = f.lastModified()
                val bmp = withContext(Dispatchers.IO) { readFramebuffer(f) }
                if (bmp != null) {
                    fbBitmap = bmp.asImageBitmap()
                    if (bottomTab != BottomTab.DISPLAY) bottomTab = BottomTab.DISPLAY
                }
            }
            delay(20L)
        }
        val f = toolchain.framebufferFile
        if (f.exists() && f.lastModified() != lastMod) {
            val bmp = withContext(Dispatchers.IO) { readFramebuffer(f) }
            if (bmp != null) fbBitmap = bmp.asImageBitmap()
        }
    }

    fun saveAll() {
        for (f in dirtyFiles) {
            editorContents[f]?.let {
                vcsManager.recordLocalHistory(f, "Save")
                f.writeText(it)
            }
        }
        dirtyFiles = emptySet()
        cmakeTargets = CMakeParser.parseTargets(projectDir)
        vcsRefreshTick++
    }

    fun switchProject(targetDir: File) {
        saveAll()
        activeProc?.kill(); activeProc = null
        debugger.stop()
        projectDir = targetDir
        availableProjects = projectManager.listProjects()
        val files = projectManager.listFiles(targetDir)
        projectFiles = files
        cmakeTargets = CMakeParser.parseTargets(targetDir)
        selectedConfig = "Current File"
        val first = File(targetDir, "main.cpp").takeIf { it.exists() }
            ?: File(targetDir, "main.c").takeIf { it.exists() }
            ?: files.firstOrNull()
        openTabs = if (first != null) listOf(first) else emptyList()
        activeFile = first
        editorContents = openTabs.associateWith { it.readText() }
        dirtyFiles = emptySet()
        breakpoints = emptyMap()
        lspDiagMap = emptyMap()
        buildDiagnostics = emptyList()
        vcsRefreshTick++
        scope.launch {
            toolchain.writeCompileCommands(targetDir, files, ideSettings.cppStandard)
            lspClient.stop()
            val started = lspClient.start(targetDir, scope)
            lspReady = started
            if (started && first != null) lspClient.didOpenOrChange(first, editorContents[first] ?: "")
            statusText = "Opened project: ${targetDir.name}"
        }
    }

    fun openFile(f: File) {
        if (f.isDirectory) return
        if (f !in openTabs) openTabs = openTabs + f
        val txt = editorContents[f] ?: f.readText().also { editorContents = editorContents + (f to it) }
        activeFile = f
        completions = emptyList()
        if (lspReady) lspClient.didOpenOrChange(f, txt)
    }

    // === SAF LAUNCHERS (Import Files, Open External Folder, Import Zip, Export Zip) ===
    val importFilesLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            scope.launch {
                val res = ProjectIoManager.importFiles(context, uris, projectDir)
                res.onSuccess { added ->
                    projectFiles = projectManager.listFiles(projectDir)
                    cmakeTargets = CMakeParser.parseTargets(projectDir)
                    toolchain.writeCompileCommands(projectDir, projectFiles, ideSettings.cppStandard)
                    added.firstOrNull()?.let { openFile(it) }
                    vcsRefreshTick++
                    statusText = "Imported ${added.size} file(s) into ${projectDir.name}"
                }.onFailure { err ->
                    statusText = "Import failed: ${err.message}"
                }
            }
        }
    }

    val openFolderLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        if (treeUri != null) {
            statusText = "Importing external folder..."
            scope.launch {
                val res = ProjectIoManager.importFolderProject(context, treeUri, projectManager.projectsRoot)
                res.onSuccess { newDir -> switchProject(newDir) }
                    .onFailure { err -> statusText = "Open folder failed: ${err.message}" }
            }
        }
    }

    val importZipLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { zipUri ->
        if (zipUri != null) {
            statusText = "Extracting zip project..."
            scope.launch {
                val res = ProjectIoManager.importZipProject(context, zipUri, projectManager.projectsRoot)
                res.onSuccess { newDir -> switchProject(newDir) }
                    .onFailure { err -> statusText = "Import zip failed: ${err.message}" }
            }
        }
    }

    val exportZipLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/zip")
    ) { destUri ->
        if (destUri != null) {
            saveAll()
            statusText = "Exporting ${projectDir.name}.zip..."
            scope.launch {
                val res = ProjectIoManager.exportProjectToZip(context, projectDir, destUri)
                res.onSuccess { count -> statusText = "Exported ${projectDir.name}.zip ($count files)" }
                    .onFailure { err -> statusText = "Export failed: ${err.message}" }
            }
        }
    }

    fun resolveBuildTarget(): Triple<List<File>, String, CMakeTarget?> {
        val cmakeMatch = cmakeTargets.firstOrNull { it.name == selectedConfig }
        if (cmakeMatch != null) {
            return Triple(cmakeMatch.sources, cmakeMatch.cppStandard, cmakeMatch)
        }
        val cur = activeFile
        val curText = cur?.let { editorContents[it] } ?: ""
        val sources = if (cur != null && (cur.name.endsWith(".cpp") || cur.name.endsWith(".c")) && curText.contains("main(")) {
            listOf(cur)
        } else {
            projectManager.listFiles(projectDir)
                .filter { it.isFile && (it.name.endsWith(".cpp") || it.name.endsWith(".c")) }
        }
        return Triple(sources, ideSettings.cppStandard, null)
    }

    fun runBuild(mode: String) { // "build" | "run" | "debug"
        if (isBuilding) return
        if (ideSettings.autoSaveOnRun) saveAll()
        activeProc?.kill(); activeProc = null
        debugger.stop()
        debugStopFile = null; debugStopLine = -1
        debugVars = emptyList(); debugFrames = emptyList()
        fbBitmap = null
        if (toolchain.eventFile.exists()) toolchain.eventFile.delete()
        isBuilding = true
        showBottomPanel = true
        bottomTab = BottomTab.BUILD
        buildOutput = ""
        buildDiagnostics = emptyList()
        statusText = "Building (${if (mode == "debug" || debugBuildMode) "Debug -g" else "Release ${ideSettings.optLevel}"})..."

        scope.launch {
            val (sources, std, cmakeTgt) = resolveBuildTarget()
            val useDebug = (mode == "debug") || debugBuildMode
            val extraCFlags = ideSettings.extraCompilerFlags.split(Regex("\\s+")).filter { it.isNotBlank() }
            val extraLFlags = ideSettings.extraLinkerFlags.split(Regex("\\s+")).filter { it.isNotBlank() }
            val result = toolchain.buildSources(
                sourceFiles = sources,
                projectDir = projectDir,
                cppStandard = std,
                cStandard = ideSettings.cStandard,
                debugMode = useDebug,
                optLevel = ideSettings.optLevel,
                warningsAsErrors = ideSettings.warningsAsErrors,
                defines = cmakeTgt?.defines ?: emptyList(),
                extraIncludes = cmakeTgt?.includeDirs ?: emptyList(),
                extraCompilerFlags = extraCFlags,
                extraLinkerFlags = extraLFlags,
                onLog = { chunk -> buildOutput += chunk + "\n" }
            )
            buildDiagnostics = result.diagnostics
            isBuilding = false
            if (!result.success || result.outputBinary == null) {
                statusText = "Build failed (${result.diagnostics.count { it.severity == "error" }} errors)"
                if (result.diagnostics.isNotEmpty()) bottomTab = BottomTab.PROBLEMS
                return@launch
            }
            statusText = "Built in ${result.durationMs}ms"
            val progArgs = ideSettings.programArgs.split(Regex("\\s+")).filter { it.isNotBlank() }
            if (mode == "run") {
                bottomTab = BottomTab.RUN
                val label = cmakeTgt?.name ?: sources.first().nameWithoutExtension
                runOutput = "\u001B[90m$ ./$label ${progArgs.joinToString(" ")}\u001B[0m\n"
                statusText = "Running $label..."
                val proc = PtyProcess.spawn(
                    cmd = result.outputBinary.absolutePath,
                    args = listOf(result.outputBinary.absolutePath) + progArgs,
                    env = toolchain.baseEnv(ideSettings.programEnvVars),
                    cwd = projectDir.absolutePath
                )
                activeProc = proc
                if (proc == null) {
                    runOutput += "\u001B[31mFailed to spawn binary.\u001B[0m\n"
                    statusText = "Run failed"
                } else {
                    val code = proc.readLoop { chunk -> runOutput += chunk }
                    runOutput += "\n\u001B[90mProcess finished with exit code $code\u001B[0m\n"
                    activeProc = null
                    statusText = "Exited ($code)"
                }
            } else if (mode == "debug") {
                bottomTab = BottomTab.DEBUG
                debugSubView = DebugSubView.CONSOLE
                debugState = "Starting..."
                debugOutput = "\u001B[36m[LLDB 21] Starting debug session...\u001B[0m\n"
                statusText = "Debugging (LLDB)..."
                val bps = if (breakpoints.isNotEmpty() || ideSettings.lldbStopOnMain) {
                    breakpoints
                } else {
                    val fn = sources.first().name
                    mapOf(fn to setOf(8))
                }
                debugger.startSession(
                    binary = result.outputBinary,
                    projectDir = projectDir,
                    breakpoints = bps,
                    stopOnMainIfEmpty = ideSettings.lldbStopOnMain,
                    extraEnvRaw = ideSettings.programEnvVars,
                    programArgs = progArgs,
                    scope = scope,
                    onOutput = { chunk ->
                        debugOutput += chunk
                        if (debugState == "Starting..." && chunk.contains("Process")) debugState = "Running"
                    },
                    onStopLocation = { fn, ln ->
                        debugStopFile = fn
                        debugStopLine = ln ?: -1
                        if (fn != null && ln != null) {
                            debugState = "Paused $fn:$ln"
                            statusText = "Paused at $fn:$ln"
                        }
                    },
                    onVariables = { vars -> debugVars = vars },
                    onFrames = { frames -> debugFrames = frames },
                    onExit = { code ->
                        debugOutput += "\n\u001B[90m[LLDB] Session ended ($code)\u001B[0m\n"
                        statusText = "Debug ended ($code)"
                        debugState = "Ended ($code)"
                        debugStopFile = null; debugStopLine = -1
                    }
                )
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(IntUiColors.EditorBg)
            .systemBarsPadding()
            .imePadding()
    ) {
        // === 1. TOP MAIN TOOLBAR (CLion Desktop) ===
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(if (ideSettings.compactUi) 36.dp else 42.dp)
                .background(IntUiColors.PanelBg)
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(if (showProjectSwitcher) IntUiColors.TabHoverBg else Color.Transparent)
                        .clickable { showProjectSwitcher = true }
                        .padding(horizontal = 5.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_expui_project),
                        contentDescription = "Project",
                        tint = Color.Unspecified,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = "${projectDir.name} ▾",
                        color = IntUiColors.TextBright,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                DropdownMenu(
                    expanded = showProjectSwitcher,
                    onDismissRequest = { showProjectSwitcher = false },
                    containerColor = IntUiColors.PanelBg
                ) {
                    DropdownMenuItem(
                        text = { Text("+ New Project...", color = IntUiColors.RunGreen, fontSize = 12.sp, fontWeight = FontWeight.SemiBold) },
                        onClick = { showProjectSwitcher = false; showNewProjectDialog = true }
                    )
                    DropdownMenuItem(
                        text = { Text("Clone from GitHub (Git)...", color = IntUiColors.SynFunction, fontSize = 12.sp, fontWeight = FontWeight.Medium) },
                        onClick = { showProjectSwitcher = false; showCloneDialog = true }
                    )
                    DropdownMenuItem(
                        text = { Text("Open Folder as Project...", color = IntUiColors.TextBright, fontSize = 12.sp) },
                        onClick = { showProjectSwitcher = false; openFolderLauncher.launch(null) }
                    )
                    DropdownMenuItem(
                        text = { Text("Import Project (.zip)...", color = IntUiColors.TextBright, fontSize = 12.sp) },
                        onClick = { showProjectSwitcher = false; importZipLauncher.launch(arrayOf("application/zip", "application/octet-stream", "*/*")) }
                    )
                    DropdownMenuItem(
                        text = { Text("Import File(s) into Project...", color = IntUiColors.TextBright, fontSize = 12.sp) },
                        onClick = { showProjectSwitcher = false; importFilesLauncher.launch(arrayOf("*/*")) }
                    )
                    DropdownMenuItem(
                        text = { Text("Export Project (.zip)...", color = IntUiColors.AccentBlue, fontSize = 12.sp, fontWeight = FontWeight.Medium) },
                        onClick = { showProjectSwitcher = false; exportZipLauncher.launch("${projectDir.name}.zip") }
                    )
                    HorizontalDivider(color = IntUiColors.Divider)
                    for (proj in availableProjects) {
                        val isCur = proj.canonicalPath == projectDir.canonicalPath
                        DropdownMenuItem(
                            text = { Text(if (isCur) "● ${proj.name}" else "  ${proj.name}", color = if (isCur) IntUiColors.AccentBlue else IntUiColors.TextBright, fontSize = 12.sp) },
                            onClick = { showProjectSwitcher = false; if (!isCur) switchProject(proj) }
                        )
                    }
                    if (availableProjects.size > 1) {
                        HorizontalDivider(color = IntUiColors.Divider)
                        DropdownMenuItem(
                            text = { Text("Delete '${projectDir.name}'...", color = IntUiColors.ErrorRed, fontSize = 12.sp) },
                            onClick = { showProjectSwitcher = false; showDeleteProjectDialog = true }
                        )
                    }
                }
            }

            Spacer(Modifier.width(6.dp))

            // Run Configuration Dropdown Pill (CMake targets + Debug/Release)
            Box {
                val pillLabel = if (selectedConfig == "Current File") "File" else selectedConfig
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(IntUiColors.EditorBg)
                        .border(1.dp, IntUiColors.Border, RoundedCornerShape(6.dp))
                        .clickable { showConfigMenu = true }
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "$pillLabel|${if (debugBuildMode) "Dbg" else "Rel"}",
                        color = IntUiColors.TextPrimary,
                        fontSize = 10.sp,
                        fontFamily = JetBrainsMono,
                        maxLines = 1
                    )
                }
                DropdownMenu(
                    expanded = showConfigMenu,
                    onDismissRequest = { showConfigMenu = false },
                    containerColor = IntUiColors.PanelBg
                ) {
                    DropdownMenuItem(
                        text = { Text("Current File", color = IntUiColors.TextBright, fontSize = 12.sp) },
                        onClick = { selectedConfig = "Current File"; showConfigMenu = false }
                    )
                    for (t in cmakeTargets) {
                        DropdownMenuItem(
                            text = { Text("CMake: ${t.name}", color = IntUiColors.TextBright, fontSize = 12.sp) },
                            onClick = { selectedConfig = t.name; showConfigMenu = false }
                        )
                    }
                    HorizontalDivider(color = IntUiColors.Divider)
                    DropdownMenuItem(
                        text = {
                            Text(
                                if (debugBuildMode) "Mode: Debug (-g -O0) ✓" else "Mode: Release (-O2) ✓",
                                color = IntUiColors.AccentBlue,
                                fontSize = 12.sp
                            )
                        },
                        onClick = { debugBuildMode = !debugBuildMode; showConfigMenu = false }
                    )
                }
            }

            Spacer(Modifier.width(4.dp))
            ToolbarIconButton(R.drawable.ic_expui_build, "Build", enabled = !isBuilding) { runBuild("build") }
            ToolbarIconButton(R.drawable.ic_expui_run, "Run", enabled = !isBuilding) { runBuild("run") }
            ToolbarIconButton(R.drawable.ic_expui_debug, "Debug", enabled = !isBuilding) { runBuild("debug") }
            ToolbarIconButton(R.drawable.ic_expui_stop, "Stop", enabled = activeProc != null || debugger.isRunning) {
                activeProc?.kill(); activeProc = null
                debugger.stop(); debugStopFile = null; debugStopLine = -1
                statusText = "Stopped"
            }
            ToolbarIconButton(R.drawable.ic_expui_search, "Find", enabled = true) { showFindBar = !showFindBar }
            ToolbarIconButton(R.drawable.ic_expui_save, "Save", enabled = dirtyFiles.isNotEmpty()) {
                saveAll(); statusText = "Saved"
            }
            ToolbarIconButton(R.drawable.ic_expui_settings, "IDE Settings", enabled = true) {
                settingsInitialTab = "Editor"
                showIdeSettings = true
            }
        }

        HorizontalDivider(color = IntUiColors.Border, thickness = 1.dp)

        // === 2. MAIN WORKSPACE ===
        Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
            // Left Tool Window Stripe
            Column(
                modifier = Modifier
                    .width(38.dp)
                    .fillMaxHeight()
                    .background(IntUiColors.StripeBg)
                    .padding(vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                StripeButton(R.drawable.ic_expui_project, "Project", showProjectPanel) { showProjectPanel = !showProjectPanel }
                Spacer(Modifier.height(6.dp))
                StripeButton(R.drawable.ic_expui_run_tw, "Run", showBottomPanel && bottomTab == BottomTab.RUN) {
                    if (showBottomPanel && bottomTab == BottomTab.RUN) showBottomPanel = false else { showBottomPanel = true; bottomTab = BottomTab.RUN }
                }
                Spacer(Modifier.height(6.dp))
                StripeButton(R.drawable.ic_expui_debug, "Debug", showBottomPanel && bottomTab == BottomTab.DEBUG) {
                    if (showBottomPanel && bottomTab == BottomTab.DEBUG) showBottomPanel = false else { showBottomPanel = true; bottomTab = BottomTab.DEBUG }
                }
                Spacer(Modifier.height(6.dp))
                StripeButton(R.drawable.ic_expui_terminal, "Terminal", showBottomPanel && bottomTab == BottomTab.TERMINAL) {
                    if (showBottomPanel && bottomTab == BottomTab.TERMINAL) showBottomPanel = false else { showBottomPanel = true; bottomTab = BottomTab.TERMINAL }
                }
                Spacer(Modifier.height(6.dp))
                StripeButton(R.drawable.ic_expui_build, "Build", showBottomPanel && bottomTab == BottomTab.BUILD) {
                    if (showBottomPanel && bottomTab == BottomTab.BUILD) showBottomPanel = false else { showBottomPanel = true; bottomTab = BottomTab.BUILD }
                }
                Spacer(Modifier.height(6.dp))
                StripeButton(R.drawable.ic_expui_problems, "Problems", showBottomPanel && bottomTab == BottomTab.PROBLEMS) {
                    if (showBottomPanel && bottomTab == BottomTab.PROBLEMS) showBottomPanel = false else { showBottomPanel = true; bottomTab = BottomTab.PROBLEMS }
                }
                Spacer(Modifier.weight(1f))
                StripeButton(R.drawable.ic_expui_settings, "IDE Settings", showIdeSettings) {
                    settingsInitialTab = "Editor"
                    showIdeSettings = true
                }
            }

            VerticalDivider(color = IntUiColors.Border, thickness = 1.dp)

            if (showProjectPanel) {
                Column(
                    modifier = Modifier.width(206.dp).fillMaxHeight().background(IntUiColors.PanelBg)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().height(32.dp).padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Project", color = IntUiColors.TextBright, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        Text(
                            "Imp",
                            color = IntUiColors.AccentBlue,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier
                                .clip(RoundedCornerShape(3.dp))
                                .background(IntUiColors.EditorBg)
                                .clickable { importFilesLauncher.launch(arrayOf("*/*")) }
                                .padding(horizontal = 5.dp, vertical = 2.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            "Exp",
                            color = IntUiColors.RunGreen,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier
                                .clip(RoundedCornerShape(3.dp))
                                .background(IntUiColors.EditorBg)
                                .clickable { exportZipLauncher.launch("${projectDir.name}.zip") }
                                .padding(horizontal = 5.dp, vertical = 2.dp)
                        )
                        Spacer(Modifier.width(5.dp))
                        Icon(
                            painter = painterResource(R.drawable.ic_expui_add),
                            contentDescription = "New File",
                            tint = Color.Unspecified,
                            modifier = Modifier.size(16.dp).clickable { showNewFileDialog = true }
                        )
                    }
                    HorizontalDivider(color = IntUiColors.Divider, thickness = 1.dp)
                    // Workspace location & quick Open/Import actions strip
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Color(0xFF23252A))
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "📁 ${projectDir.name}",
                            color = IntUiColors.TextMuted,
                            fontFamily = JetBrainsMono,
                            fontSize = 10.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            "Open",
                            color = IntUiColors.AccentBlue,
                            fontSize = 10.sp,
                            modifier = Modifier.clickable { openFolderLauncher.launch(null) }.padding(horizontal = 4.dp)
                        )
                    }
                    HorizontalDivider(color = IntUiColors.Divider, thickness = 1.dp)
                    LazyColumn(modifier = Modifier.fillMaxSize().padding(vertical = 4.dp)) {
                        items(projectFiles) { file ->
                            val isSelected = file == activeFile
                            val relLabel = projectManager.relativePath(projectDir, file)
                            Box {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(if (isSelected) IntUiColors.SelectionBg else Color.Transparent)
                                        .combinedClickable(
                                            onClick = { openFile(file) },
                                            onLongClick = { contextMenuFile = file }
                                        )
                                        .padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(painter = painterResource(fileIconFor(file)), contentDescription = null, tint = Color.Unspecified, modifier = Modifier.size(15.dp))
                                    Spacer(Modifier.width(7.dp))
                                    Text(relLabel, color = if (isSelected) IntUiColors.TextBright else IntUiColors.TextPrimary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                    Text(
                                        "⋮",
                                        color = IntUiColors.TextMuted,
                                        fontSize = 13.sp,
                                        modifier = Modifier.clickable { contextMenuFile = file }.padding(horizontal = 4.dp)
                                    )
                                }
                                // Simulated Right-Click Project File Context Menu
                                DropdownMenu(
                                    expanded = contextMenuFile == file,
                                    onDismissRequest = { contextMenuFile = null },
                                    containerColor = IntUiColors.PanelBg
                                ) {
                                    DropdownMenuItem(
                                        text = { Text("Rename...", color = IntUiColors.TextBright, fontSize = 12.sp) },
                                        onClick = {
                                            contextMenuFile = null
                                            renameTargetFile = file
                                            renameInput = file.name
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Duplicate", color = IntUiColors.TextBright, fontSize = 12.sp) },
                                        onClick = {
                                            contextMenuFile = null
                                            val ext = if (file.extension.isNotEmpty()) ".${file.extension}" else ""
                                            val copyFile = File(projectDir, "${file.nameWithoutExtension}_copy$ext")
                                            copyFile.writeText(editorContents[file] ?: file.readText())
                                            projectFiles = projectManager.listFiles(projectDir)
                                            toolchain.writeCompileCommands(projectDir, projectFiles, ideSettings.cppStandard)
                                            openFile(copyFile)
                                            statusText = "Duplicated -> ${copyFile.name}"
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Copy Path", color = IntUiColors.TextBright, fontSize = 12.sp) },
                                        onClick = {
                                            contextMenuFile = null
                                            clipboard.setText(AnnotatedString(file.absolutePath))
                                            statusText = "Copied path: ${file.name}"
                                        }
                                    )
                                    HorizontalDivider(color = IntUiColors.Divider)
                                    DropdownMenuItem(
                                        text = { Text("Delete", color = IntUiColors.ErrorRed, fontSize = 12.sp) },
                                        onClick = {
                                            contextMenuFile = null
                                            file.delete()
                                            openTabs = openTabs - file
                                            dirtyFiles = dirtyFiles - file
                                            editorContents = editorContents - file
                                            if (activeFile == file) activeFile = openTabs.lastOrNull()
                                            projectFiles = projectManager.listFiles(projectDir)
                                            toolchain.writeCompileCommands(projectDir, projectFiles, ideSettings.cppStandard)
                                            statusText = "Deleted ${file.name}"
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
                VerticalDivider(color = IntUiColors.Border, thickness = 1.dp)
            }

            Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
                // Tabs (Long-press any tab for CLion Context Menu)
                Row(
                    modifier = Modifier.fillMaxWidth().height(if (ideSettings.compactUi) 30.dp else 34.dp).background(IntUiColors.PanelBg).horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    for (tab in openTabs) {
                        val isActive = tab == activeFile
                        val isDirty = tab in dirtyFiles
                        Box {
                            Column(
                                modifier = Modifier
                                    .fillMaxHeight()
                                    .background(if (isActive) IntUiColors.TabSelectedBg else IntUiColors.PanelBg)
                                    .combinedClickable(
                                        onClick = { openFile(tab) },
                                        onLongClick = { contextMenuTab = tab }
                                    )
                            ) {
                                Row(modifier = Modifier.weight(1f).padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Icon(painter = painterResource(fileIconFor(tab)), contentDescription = null, tint = Color.Unspecified, modifier = Modifier.size(14.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(if (isDirty) "${tab.name} *" else tab.name, color = if (isActive) IntUiColors.TextBright else IntUiColors.TextMuted, fontSize = 12.sp)
                                    Spacer(Modifier.width(8.dp))
                                    Icon(
                                        painter = painterResource(R.drawable.ic_expui_close),
                                        contentDescription = "Close",
                                        tint = Color.Unspecified,
                                        modifier = Modifier.size(12.dp).clickable {
                                            openTabs = openTabs - tab
                                            if (activeFile == tab) activeFile = openTabs.lastOrNull()
                                        }
                                    )
                                }
                                Box(modifier = Modifier.fillMaxWidth().height(2.dp).background(if (isActive) IntUiColors.AccentBlue else Color.Transparent))
                            }
                            // Simulated Right-Click Tab Context Menu (CLion style)
                            DropdownMenu(
                                expanded = contextMenuTab == tab,
                                onDismissRequest = { contextMenuTab = null },
                                containerColor = IntUiColors.PanelBg
                            ) {
                                DropdownMenuItem(
                                    text = { Text("Close", color = IntUiColors.TextBright, fontSize = 12.sp) },
                                    onClick = {
                                        contextMenuTab = null
                                        openTabs = openTabs - tab
                                        if (activeFile == tab) activeFile = openTabs.lastOrNull()
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Close Other Tabs", color = IntUiColors.TextBright, fontSize = 12.sp) },
                                    onClick = {
                                        contextMenuTab = null
                                        openTabs = listOf(tab)
                                        activeFile = tab
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Close Unmodified Tabs", color = IntUiColors.TextBright, fontSize = 12.sp) },
                                    onClick = {
                                        contextMenuTab = null
                                        openTabs = openTabs.filter { it in dirtyFiles || it == tab }
                                        if (activeFile !in openTabs) activeFile = openTabs.lastOrNull()
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Close All Tabs", color = IntUiColors.ErrorRed, fontSize = 12.sp) },
                                    onClick = {
                                        contextMenuTab = null
                                        openTabs = emptyList()
                                        activeFile = null
                                    }
                                )
                                HorizontalDivider(color = IntUiColors.Divider)
                                DropdownMenuItem(
                                    text = { Text("Copy File Path", color = IntUiColors.TextBright, fontSize = 12.sp) },
                                    onClick = {
                                        contextMenuTab = null
                                        clipboard.setText(AnnotatedString(tab.absolutePath))
                                        statusText = "Copied path: ${tab.name}"
                                    }
                                )
                            }
                        }
                    }
                }
                HorizontalDivider(color = IntUiColors.Border, thickness = 1.dp)

                val cur = activeFile
                if (cur != null) {
                    val fileBps = breakpoints[cur.name] ?: emptySet()
                    val curDbgLn = if (debugStopFile == cur.name && debugStopLine > 0) debugStopLine else null
                    CodeEditorView(
                        text = editorContents[cur] ?: "",
                        diagnostics = activeFileDiags,
                        completions = completions,
                        breakpoints = fileBps,
                        debugLine = curDbgLn,
                        showFindBar = showFindBar,
                        editorFontSize = ideSettings.editorFontSize,
                        editorLineSpacing = ideSettings.editorLineSpacing,
                        tabSize = ideSettings.tabSize,
                        useTabCharacter = ideSettings.useTabCharacter,
                        autoCloseBrackets = ideSettings.autoCloseBrackets,
                        autoIndent = ideSettings.autoIndent,
                        softWrap = ideSettings.softWrap,
                        showLineNumbers = ideSettings.showLineNumbers,
                        highlightActiveLine = ideSettings.highlightActiveLine,
                        lspAutoTrigger = ideSettings.lspAutoTrigger,
                        showQuickSymbolBar = ideSettings.showQuickSymbolBar,
                        pinchToZoomFont = ideSettings.pinchToZoomFont,
                        snippets = snippets,
                        onEditorFontSizeChange = { nextSize ->
                            val next = ideSettings.copy(editorFontSize = nextSize)
                            ideSettings = next
                            ideSettingsStore.save(next)
                            statusText = "Editor font: ${nextSize}sp"
                        },
                        onToggleSoftWrap = {
                            val next = ideSettings.copy(softWrap = !ideSettings.softWrap)
                            ideSettings = next
                            ideSettingsStore.save(next)
                            statusText = if (next.softWrap) "Soft-Wrap enabled" else "Soft-Wrap disabled"
                        },
                        onSaveShortcut = { saveAll(); statusText = "Saved (Ctrl+S)" },
                        onFindShortcut = { showFindBar = !showFindBar },
                        onBuildShortcut = { runBuild("build") },
                        onRunShortcut = { runBuild("run") },
                        onCloseFindBar = { showFindBar = false },
                        onToggleBreakpoint = { ln ->
                            val next = if (ln in fileBps) fileBps - ln else fileBps + ln
                            breakpoints = if (next.isEmpty()) breakpoints - cur.name else breakpoints + (cur.name to next)
                            statusText = if (ln in next) "Breakpoint set at ${cur.name}:$ln" else "Breakpoint removed"
                        },
                        onTextChange = { updated ->
                            editorContents = editorContents + (cur to updated)
                            dirtyFiles = dirtyFiles + cur
                            if (lspReady) {
                                lspSyncJob?.cancel()
                                lspSyncJob = scope.launch {
                                    delay(ideSettings.lspDebounceMs.toLong())
                                    lspClient.didOpenOrChange(cur, updated)
                                }
                            }
                        },
                        onCursorChange = { ln, col -> cursorLine = ln; cursorCol = col },
                        onRequestComplete = { l0, c0 ->
                            if (lspReady) {
                                scope.launch {
                                    lspClient.didOpenOrChange(cur, editorContents[cur] ?: "")
                                    completions = lspClient.complete(cur, l0, c0)
                                }
                            }
                        },
                        onRequestDefinition = { l0, c0 ->
                            if (lspReady) {
                                scope.launch {
                                    val target = lspClient.definition(cur, l0, c0)
                                    if (target != null && target.first.exists()) {
                                        openFile(target.first)
                                        statusText = "Jumped to ${target.first.name}:${target.second}"
                                    } else {
                                        statusText = "No definition found"
                                    }
                                }
                            }
                        },
                        onDismissCompletions = { completions = emptyList() },
                        modifier = Modifier.weight(1f).fillMaxWidth()
                    )
                } else {
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Text("Open a C/C++ file from Project Explorer", color = IntUiColors.TextMuted, fontSize = 13.sp)
                    }
                }
            }
        }

        // === 3. BOTTOM TOOL WINDOW ===
        if (showBottomPanel) {
            HorizontalDivider(color = IntUiColors.Border, thickness = 1.dp)
            val isBottomExpanded = aiPanelExpanded || terminalExpanded
            val panelHeightMod = if (isBottomExpanded) {
                Modifier.fillMaxWidth().fillMaxHeight(0.72f)
            } else {
                Modifier.fillMaxWidth().height(235.dp)
            }
            Column(modifier = panelHeightMod.background(IntUiColors.PanelBg)) {
                Row(
                    modifier = Modifier.fillMaxWidth().height(30.dp).padding(horizontal = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier.weight(1f).fillMaxHeight().horizontalScroll(rememberScrollState()),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        BottomTabChip("Run", bottomTab == BottomTab.RUN) { bottomTab = BottomTab.RUN }
                        BottomTabChip("Debug", bottomTab == BottomTab.DEBUG) { bottomTab = BottomTab.DEBUG }
                        BottomTabChip("AI Agent", bottomTab == BottomTab.AI) { bottomTab = BottomTab.AI }
                        BottomTabChip("Git", bottomTab == BottomTab.VCS) { bottomTab = BottomTab.VCS; vcsRefreshTick++ }
                        BottomTabChip("Terminal", bottomTab == BottomTab.TERMINAL) { bottomTab = BottomTab.TERMINAL }
                        BottomTabChip(if (fbBitmap != null) "Display ●" else "Display", bottomTab == BottomTab.DISPLAY) { bottomTab = BottomTab.DISPLAY }
                        BottomTabChip("Build", bottomTab == BottomTab.BUILD) { bottomTab = BottomTab.BUILD }
                        val errCount = allDiagnostics.count { it.severity == "error" }
                        BottomTabChip(if (errCount > 0) "Problems ($errCount)" else "Problems", bottomTab == BottomTab.PROBLEMS) { bottomTab = BottomTab.PROBLEMS }
                    }
                    Spacer(Modifier.width(4.dp))
                    Box(
                        modifier = Modifier
                            .size(24.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .clickable {
                                val next = !isBottomExpanded
                                aiPanelExpanded = next
                                terminalExpanded = next
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        val iconTint = if (isBottomExpanded) IntUiColors.AccentBlue else IntUiColors.TextMuted
                        Canvas(modifier = Modifier.size(12.dp)) {
                            val stroke = 1.15.dp.toPx()
                            if (isBottomExpanded) {
                                // Centered collapse chevron down (matches ic_expui_close weight)
                                drawLine(iconTint, Offset(size.width * 0.18f, size.height * 0.36f), Offset(size.width * 0.50f, size.height * 0.64f), stroke, StrokeCap.Round)
                                drawLine(iconTint, Offset(size.width * 0.50f, size.height * 0.64f), Offset(size.width * 0.82f, size.height * 0.36f), stroke, StrokeCap.Round)
                            } else {
                                // Centered expand chevron up (matches ic_expui_close weight)
                                drawLine(iconTint, Offset(size.width * 0.18f, size.height * 0.64f), Offset(size.width * 0.50f, size.height * 0.36f), stroke, StrokeCap.Round)
                                drawLine(iconTint, Offset(size.width * 0.50f, size.height * 0.36f), Offset(size.width * 0.82f, size.height * 0.64f), stroke, StrokeCap.Round)
                            }
                        }
                    }
                    Spacer(Modifier.width(2.dp))
                    Box(
                        modifier = Modifier.size(24.dp).clip(RoundedCornerShape(4.dp)).clickable { showBottomPanel = false },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(painter = painterResource(R.drawable.ic_expui_close), contentDescription = "Hide", tint = Color.Unspecified, modifier = Modifier.size(13.dp))
                    }
                }
                HorizontalDivider(color = IntUiColors.Divider, thickness = 1.dp)

                val latestTermFontSize by rememberUpdatedState(ideSettings.terminalFontSize)
                val termPinchMod = Modifier.pinchToZoomFont(
                    enabled = ideSettings.pinchToZoomFont,
                    getSize = { latestTermFontSize },
                    minSize = 8,
                    maxSize = 22,
                    onSizeChange = { nextSize ->
                        val next = ideSettings.copy(terminalFontSize = nextSize)
                        ideSettings = next
                        ideSettingsStore.save(next)
                        statusText = "Terminal font: ${nextSize}sp"
                    }
                )

                when (bottomTab) {
                    BottomTab.RUN -> {
                        val termScroll = rememberScrollState()
                        LaunchedEffect(runOutput) { termScroll.scrollTo(termScroll.maxValue) }
                        Box(modifier = Modifier.weight(1f).fillMaxWidth().then(termPinchMod).background(IntUiColors.EditorBg).verticalScroll(termScroll).padding(8.dp)) {
                            Text(AnsiRenderer.render(runOutput.ifEmpty { "Tap ▶ Run to compile and execute." }), fontFamily = JetBrainsMono, fontSize = ideSettings.terminalFontSize.sp, lineHeight = (ideSettings.terminalFontSize + 5).sp)
                        }
                        InputBar(stdinInput, { stdinInput = it }, "> ", "Send",
                            onSend = { activeProc?.writeInput(stdinInput + "\n"); stdinInput = "" },
                            onCtrlC = { activeProc?.sendCtrlC() }
                        )
                    }

                    BottomTab.DEBUG -> {
                        Row(
                            modifier = Modifier.fillMaxWidth().height(28.dp).background(IntUiColors.PanelBg).horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            val dbgDotColor = when {
                                debugState.startsWith("Paused") -> IntUiColors.WarnYellow
                                debugState == "Running" -> IntUiColors.RunGreen
                                debugState == "Starting..." -> IntUiColors.AccentBlue
                                else -> IntUiColors.TextMuted
                            }
                            Text(
                                text = "● $debugState",
                                color = dbgDotColor,
                                fontSize = 10.5.sp,
                                fontFamily = JetBrainsMono,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(end = 8.dp)
                            )
                            DebugChip("Resume", IntUiColors.RunGreen) { debugState = "Running"; debugger.resume() }
                            DebugChip("Over", IntUiColors.AccentBlue) { debugState = "Running"; debugger.stepOver() }
                            DebugChip("Into", IntUiColors.AccentBlue) { debugState = "Running"; debugger.stepInto() }
                            DebugChip("Locals", IntUiColors.SynPreproc) { debugger.printLocals(); debugSubView = DebugSubView.VARIABLES }
                            DebugChip("Stack", IntUiColors.SynStdNamespace) { debugger.printBacktrace(); debugSubView = DebugSubView.STACK }
                            DebugChip("Console", if (debugSubView == DebugSubView.CONSOLE) IntUiColors.TextBright else IntUiColors.TextMuted) { debugSubView = DebugSubView.CONSOLE }
                        }
                        HorizontalDivider(color = IntUiColors.Divider, thickness = 1.dp)
                        when (debugSubView) {
                            DebugSubView.VARIABLES -> {
                                LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth().background(IntUiColors.EditorBg).padding(6.dp)) {
                                    if (debugVars.isEmpty()) {
                                        item { Text("No variables captured yet. Pause at a breakpoint and tap Locals.", color = IntUiColors.TextMuted, fontSize = 11.5.sp, modifier = Modifier.padding(6.dp)) }
                                    } else {
                                        items(debugVars) { v ->
                                            Row(modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp, horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                                Text(v.name, color = IntUiColors.SynStdNamespace, fontFamily = JetBrainsMono, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                                                Text(" : ${v.type} = ", color = IntUiColors.TextMuted, fontFamily = JetBrainsMono, fontSize = 10.5.sp)
                                                Text(v.value, color = IntUiColors.SynString, fontFamily = JetBrainsMono, fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            }
                                        }
                                    }
                                }
                            }
                            DebugSubView.STACK -> {
                                LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth().background(IntUiColors.EditorBg).padding(6.dp)) {
                                    if (debugFrames.isEmpty()) {
                                        item { Text("No stack frames captured yet. Tap Stack when paused.", color = IntUiColors.TextMuted, fontSize = 11.5.sp, modifier = Modifier.padding(6.dp)) }
                                    } else {
                                        items(debugFrames) { fr ->
                                            Row(
                                                modifier = Modifier.fillMaxWidth().clickable {
                                                    if (fr.file != null) {
                                                        val f = File(projectDir, fr.file)
                                                        if (f.exists()) {
                                                            openFile(f)
                                                            if (fr.line != null) { debugStopFile = fr.file; debugStopLine = fr.line }
                                                            statusText = "Frame #${fr.index}: ${fr.file}:${fr.line ?: 1}"
                                                        }
                                                    }
                                                }.padding(vertical = 4.dp, horizontal = 6.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Text("#${fr.index}", color = IntUiColors.WarnYellow, fontFamily = JetBrainsMono, fontSize = 11.sp, modifier = Modifier.width(28.dp))
                                                Text(fr.func, color = IntUiColors.SynFunction, fontFamily = JetBrainsMono, fontSize = 11.5.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                if (fr.file != null) {
                                                    Text("${fr.file}:${fr.line ?: ""}", color = IntUiColors.TextMuted, fontFamily = JetBrainsMono, fontSize = 10.5.sp)
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                            DebugSubView.CONSOLE -> {
                                val dbgScroll = rememberScrollState()
                                LaunchedEffect(debugOutput) { dbgScroll.scrollTo(dbgScroll.maxValue) }
                                Box(modifier = Modifier.weight(1f).fillMaxWidth().then(termPinchMod).background(IntUiColors.EditorBg).verticalScroll(dbgScroll).padding(8.dp)) {
                                    Text(AnsiRenderer.render(debugOutput), fontFamily = JetBrainsMono, fontSize = ideSettings.terminalFontSize.sp, lineHeight = (ideSettings.terminalFontSize + 5).sp)
                                }
                            }
                        }
                        InputBar(debugCmdInput, { debugCmdInput = it }, "(lldb) ", "Exec",
                            onSend = {
                                val cmd = debugCmdInput.trim()
                                if (cmd.isNotEmpty()) {
                                    debugOutput += "\u001B[90m(lldb) $cmd\u001B[0m\n"
                                    if (cmd.startsWith("=") || cmd.startsWith("eval ")) {
                                        debugger.evaluate(cmd.removePrefix("=").removePrefix("eval "))
                                    } else {
                                        debugger.sendCommand(cmd)
                                    }
                                }
                                debugCmdInput = ""
                            },
                            onCtrlC = { debugger.stop(); debugState = "Stopped" }
                        )
                    }

                    BottomTab.AI -> {
                        AiAgentPanel(
                            messages = aiMessages,
                            pendingDiffs = pendingDiffs,
                            streamingText = aiStreamingText,
                            liveStatus = aiLiveStatus,
                            isBusy = aiBusy,
                            isConfigured = aiClient.isConfigured(aiSettings),
                            modelLabel = aiSettings.model.ifBlank { aiSettings.provider },
                            activeFileName = activeFile?.name,
                            agentMode = aiAgentMode,
                            autoApplyEdits = aiAutoApply,
                            isExpanded = aiPanelExpanded,
                            promptInput = aiPromptInput,
                            toolCount = mcpManager.builtInTools().size + remoteToolCount,
                            onPromptChange = { aiPromptInput = it },
                            onToggleAgentMode = { aiAgentMode = it },
                            onToggleAutoApply = { aiAutoApply = it },
                            onToggleExpand = { aiPanelExpanded = !aiPanelExpanded },
                            onSendPrompt = { q ->
                                saveAll()
                                val userMsg = AgentChatMessage("usr_${System.currentTimeMillis()}", "user", q)
                                val hist = aiMessages
                                aiMessages = aiMessages + userMsg
                                aiStreamingText = ""
                                aiLiveStatus = "Connecting..."
                                aiBusy = true
                                aiJob = scope.launch {
                                    aiClient.runAgentTurn(
                                        settings = aiSettings,
                                        userPrompt = q,
                                        agentMode = aiAgentMode,
                                        activeFileName = activeFile?.name,
                                        activeFileContent = activeFile?.let { editorContents[it] },
                                        projectFileNames = projectFiles.map { projectManager.relativePath(projectDir, it) },
                                        diagnostics = allDiagnostics,
                                        cppStandard = ideSettings.cppStandard,
                                        history = hist,
                                        mcp = mcpManager,
                                        maxRounds = ideSettings.aiMaxToolRounds,
                                        onStatus = { st -> scope.launch(Dispatchers.Main) { aiLiveStatus = st } },
                                        onStreamDelta = { _, partial -> scope.launch(Dispatchers.Main) { aiStreamingText = partial } },
                                        onEvent = { ev ->
                                            scope.launch(Dispatchers.Main) {
                                                aiStreamingText = ""
                                                aiMessages = aiMessages + ev
                                            }
                                        }
                                    )
                                    withContext(Dispatchers.Main) {
                                        aiStreamingText = ""
                                        aiLiveStatus = ""
                                        aiBusy = false
                                    }
                                }
                            },
                            onStop = {
                                aiJob?.cancel()
                                aiStreamingText = ""
                                aiLiveStatus = ""
                                aiBusy = false
                            },
                            onApplyDiff = { diff ->
                                val target = File(projectDir, diff.fileName)
                                target.parentFile?.mkdirs()
                                if (target.exists()) vcsManager.recordLocalHistory(target, "Before AI Diff")
                                target.writeText(diff.newContent)
                                projectFiles = projectManager.listFiles(projectDir)
                                editorContents = editorContents + (target to diff.newContent)
                                dirtyFiles = dirtyFiles - target
                                openFile(target)
                                toolchain.writeCompileCommands(projectDir, projectFiles, ideSettings.cppStandard)
                                if (lspReady) lspClient.didOpenOrChange(target, diff.newContent)
                                pendingDiffs = pendingDiffs.map { if (it.id == diff.id) it.copy(status = "applied") else it }
                                vcsRefreshTick++
                                statusText = "Applied AI diff to ${diff.fileName}"
                            },
                            onRejectDiff = { diff ->
                                pendingDiffs = pendingDiffs.map { if (it.id == diff.id) it.copy(status = "rejected") else it }
                            },
                            onInsertCode = { code ->
                                val target = activeFile
                                if (target != null) {
                                    val prev = editorContents[target] ?: ""
                                    val next = if (prev.endsWith("\n") || prev.isEmpty()) prev + code else "$prev\n$code"
                                    editorContents = editorContents + (target to next)
                                    dirtyFiles = dirtyFiles + target
                                    if (lspReady) lspClient.didOpenOrChange(target, next)
                                    statusText = "Inserted AI snippet into ${target.name}"
                                }
                            },
                            onOpenSettings = {
                                settingsInitialTab = "AI & MCP"
                                showIdeSettings = true
                            },
                            onClearChat = {
                                aiMessages = emptyList()
                                pendingDiffs = emptyList()
                                aiStreamingText = ""
                            }
                        )
                    }

                    BottomTab.VCS -> {
                        VcsPanel(
                            vcs = vcsManager,
                            activeFileName = activeFile?.name,
                            refreshTick = vcsRefreshTick,
                            onRefreshFiles = {
                                projectFiles = projectManager.listFiles(projectDir)
                                editorContents = openTabs.filter { it.exists() }.associateWith { it.readText() }
                                dirtyFiles = emptySet()
                            },
                            onRestoreFileContent = { fn, content ->
                                val f = File(projectDir, fn)
                                f.writeText(content)
                                editorContents = editorContents + (f to content)
                                dirtyFiles = dirtyFiles - f
                                openFile(f)
                                if (lspReady) lspClient.didOpenOrChange(f, content)
                                vcsRefreshTick++
                            },
                            onStatusMessage = { statusText = it }
                        )
                    }

                    BottomTab.TERMINAL -> {
                        Row(
                            modifier = Modifier.fillMaxWidth().height(26.dp).background(IntUiColors.PanelBg).padding(horizontal = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            val tLabel = termTaskStatus ?: if (shellProc != null) "Ready" else "Off"
                            val tColor = when {
                                termTaskStatus != null -> IntUiColors.WarnYellow
                                shellProc != null -> IntUiColors.RunGreen
                                else -> IntUiColors.ErrorRed
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.widthIn(max = 124.dp).padding(end = 6.dp)
                            ) {
                                Box(
                                    modifier = Modifier.size(6.dp).clip(RoundedCornerShape(3.dp)).background(tColor)
                                )
                                Spacer(Modifier.width(5.dp))
                                Text(
                                    text = tLabel,
                                    color = tColor,
                                    style = TextStyle(
                                        fontSize = 10.5.sp,
                                        fontFamily = JetBrainsMono,
                                        fontWeight = FontWeight.SemiBold,
                                        platformStyle = PlatformTextStyle(includeFontPadding = false)
                                    ),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            TermVectorIconBtn(onClick = {
                                if (shellHistory.isNotEmpty()) {
                                    val nextIdx = if (shellHistoryIdx < 0) shellHistory.lastIndex else (shellHistoryIdx - 1).coerceAtLeast(0)
                                    shellHistoryIdx = nextIdx
                                    shellCmdInput = shellHistory[nextIdx]
                                }
                            }) {
                                // Centered Up Arrow
                                val c = IntUiColors.TextMuted
                                val s = 1.3.dp.toPx()
                                drawLine(c, Offset(size.width * 0.50f, size.height * 0.22f), Offset(size.width * 0.50f, size.height * 0.78f), s, StrokeCap.Round)
                                drawLine(c, Offset(size.width * 0.26f, size.height * 0.44f), Offset(size.width * 0.50f, size.height * 0.22f), s, StrokeCap.Round)
                                drawLine(c, Offset(size.width * 0.74f, size.height * 0.44f), Offset(size.width * 0.50f, size.height * 0.22f), s, StrokeCap.Round)
                            }
                            TermVectorIconBtn(onClick = {
                                if (shellHistory.isNotEmpty() && shellHistoryIdx >= 0) {
                                    if (shellHistoryIdx < shellHistory.lastIndex) {
                                        shellHistoryIdx++
                                        shellCmdInput = shellHistory[shellHistoryIdx]
                                    } else {
                                        shellHistoryIdx = -1
                                        shellCmdInput = ""
                                    }
                                }
                            }) {
                                // Centered Down Arrow
                                val c = IntUiColors.TextMuted
                                val s = 1.3.dp.toPx()
                                drawLine(c, Offset(size.width * 0.50f, size.height * 0.22f), Offset(size.width * 0.50f, size.height * 0.78f), s, StrokeCap.Round)
                                drawLine(c, Offset(size.width * 0.26f, size.height * 0.56f), Offset(size.width * 0.50f, size.height * 0.78f), s, StrokeCap.Round)
                                drawLine(c, Offset(size.width * 0.74f, size.height * 0.56f), Offset(size.width * 0.50f, size.height * 0.78f), s, StrokeCap.Round)
                            }
                            TermFlatBtn("cmake") { shellCmdInput = "cmake -B build && cmake --build build" }
                            TermFlatBtn("pkg") { shellCmdInput = "pkg search " }
                            Spacer(Modifier.weight(1f))
                            TermVectorIconBtn(onClick = { startOrRestartShell(clearFirst = true) }) {
                                // Centered Restart circular arrow (arc ends exactly at arrowhead tip)
                                val c = IntUiColors.TextMuted
                                val s = 1.25.dp.toPx()
                                val inset = size.width * 0.20f
                                val arcSize = androidx.compose.ui.geometry.Size(size.width - inset * 2, size.height - inset * 2)
                                drawArc(c, startAngle = 35f, sweepAngle = 285f, useCenter = false, topLeft = Offset(inset, inset), size = arcSize, style = Stroke(width = s, cap = StrokeCap.Round))
                                val tip = Offset(size.width * 0.73f, size.height * 0.31f)
                                drawLine(c, tip, Offset(size.width * 0.76f, size.height * 0.13f), s, StrokeCap.Round)
                                drawLine(c, tip, Offset(size.width * 0.55f, size.height * 0.31f), s, StrokeCap.Round)
                            }
                            TermFlatBtn("Clear") { shellOutput = "" }
                        }
                        HorizontalDivider(color = IntUiColors.Divider, thickness = 1.dp)
                        val shScroll = rememberScrollState()
                        LaunchedEffect(shellOutput, ideSettings.terminalAutoScroll) {
                            if (ideSettings.terminalAutoScroll) shScroll.scrollTo(shScroll.maxValue)
                        }
                        Box(modifier = Modifier.weight(1f).fillMaxWidth().then(termPinchMod).background(IntUiColors.EditorBg).verticalScroll(shScroll).padding(8.dp)) {
                            Text(AnsiRenderer.render(shellOutput), fontFamily = JetBrainsMono, fontSize = ideSettings.terminalFontSize.sp, lineHeight = (ideSettings.terminalFontSize + 5).sp)
                        }
                        InputBar(shellCmdInput, { shellCmdInput = it }, "$ ", "Run",
                            onSend = {
                                val cmd = shellCmdInput.trim()
                                shellCmdInput = ""
                                if (cmd.isEmpty()) return@InputBar
                                shellHistory = (shellHistory.filterNot { it == cmd } + cmd).takeLast(50)
                                shellHistoryIdx = -1
                                when {
                                    cmd == "clear" -> { shellOutput = "" }
                                    cmd == "help" -> {
                                        shellOutput += "\u001B[36m$ help\u001B[0m\n" +
                                            "  clang++ main.cpp -O2 -o app && ./app\n" +
                                            "  cmake -B build && cmake --build build\n" +
                                            "  ninja / lldb <bin>\n" +
                                            "  pkg update | pkg search <q> | pkg install <name> | pkg remove <name> | pkg list\n" +
                                            "  git clone <url> | git status | git commit -m \"msg\" | git pull | git push\n" +
                                            "  clear\n"
                                    }
                                    cmd.startsWith("pkg ") || cmd == "pkg" -> {
                                        shellOutput += "\u001B[90m$ $cmd\u001B[0m\n"
                                        val parts = cmd.split(Regex("\\s+"))
                                        val sub = parts.getOrNull(1) ?: "list"
                                        val arg = parts.getOrNull(2).orEmpty()
                                        when (sub) {
                                            "update", "up" -> {
                                                termTaskStatus = "Updating..."
                                                scope.launch {
                                                    val r = termuxApt.updateIndex { line ->
                                                        scope.launch(Dispatchers.Main) { appendShellOutput("$line\n") }
                                                    }
                                                    withContext(Dispatchers.Main) {
                                                        termTaskStatus = null
                                                        r.onFailure { e -> appendShellOutput("\u001B[31mUpdate failed: ${e.message}\u001B[0m\n") }
                                                    }
                                                }
                                            }
                                            "list", "list-installed" -> {
                                                val aptInstalled = termuxApt.listInstalled()
                                                if (aptInstalled.isNotEmpty()) {
                                                    shellOutput += "\u001B[36m[Termux APT Installed (${aptInstalled.size})]\u001B[0m\n"
                                                    for ((n, v) in aptInstalled) {
                                                        shellOutput += "  ${n.padEnd(18)} \u001B[32m$v\u001B[0m\n"
                                                    }
                                                }
                                                shellOutput += "\u001B[36m[C/C++ Header Libraries]\u001B[0m\n"
                                                for (p in packageManager.catalog) {
                                                    val st = if (packageManager.isInstalled(p)) "\u001B[32m[installed]\u001B[0m" else "[available]"
                                                    shellOutput += "  ${p.id.padEnd(18)} $st  ${p.includeHeader}\n"
                                                }
                                                shellOutput += "Tip: run 'pkg search <name>' or 'pkg install <name>' for 2000+ Termux ARM64 packages.\n"
                                            }
                                            "search", "s" -> {
                                                scope.launch {
                                                    val r = termuxApt.search(arg)
                                                    withContext(Dispatchers.Main) {
                                                        r.onSuccess { list ->
                                                            if (list.isEmpty()) {
                                                                shellOutput += "No packages matching '$arg'.\n"
                                                            } else {
                                                                for (p in list) {
                                                                    val mark = if (termuxApt.isInstalled(p.name)) " \u001B[32m[installed]\u001B[0m" else ""
                                                                    shellOutput += "  \u001B[36m${p.name}\u001B[0m/${p.version}$mark - ${p.description}\n"
                                                                }
                                                            }
                                                        }.onFailure { e ->
                                                            shellOutput += "\u001B[31mSearch failed: ${e.message}\u001B[0m\n"
                                                        }
                                                    }
                                                }
                                            }
                                            "install", "i" -> {
                                                if (arg.isBlank()) {
                                                    shellOutput += "Usage: pkg install <package>\n"
                                                } else {
                                                    val cppPkg = packageManager.catalog.firstOrNull { it.id.equals(arg, true) || it.name.equals(arg, true) }
                                                    if (cppPkg != null) {
                                                        shellOutput += "Downloading ${cppPkg.name}...\n"
                                                        scope.launch {
                                                            val r = packageManager.install(cppPkg)
                                                            withContext(Dispatchers.Main) {
                                                                r.onSuccess { sz ->
                                                                    toolchain.writeCompileCommands(projectDir, projectFiles, ideSettings.cppStandard)
                                                                    shellOutput += "\u001B[32mInstalled ${cppPkg.name} (${sz / 1024} KB) -> ${cppPkg.includeHeader}\u001B[0m\n"
                                                                }.onFailure { e ->
                                                                    shellOutput += "\u001B[31mInstall failed: ${e.message}\u001B[0m\n"
                                                                }
                                                            }
                                                        }
                                                    } else {
                                                        termTaskStatus = "Installing $arg..."
                                                        scope.launch {
                                                            val r = termuxApt.install(arg) { line ->
                                                                scope.launch(Dispatchers.Main) { appendShellOutput("$line\n") }
                                                            }
                                                            withContext(Dispatchers.Main) {
                                                                termTaskStatus = null
                                                                r.onSuccess { cnt ->
                                                                    if (cnt > 0) appendShellOutput("\u001B[32mDone! Installed '$arg' ($cnt pkg). Run '$arg' now.\u001B[0m\n")
                                                                }.onFailure { e ->
                                                                    appendShellOutput("\u001B[31mInstall failed: ${e.message}\u001B[0m\n")
                                                                }
                                                            }
                                                        }
                                                    }
                                                }
                                            }
                                            "remove", "rm", "uninstall" -> {
                                                val cppPkg = packageManager.catalog.firstOrNull { it.id.equals(arg, true) || it.name.equals(arg, true) }
                                                if (cppPkg != null && packageManager.uninstall(cppPkg)) {
                                                    shellOutput += "Removed ${cppPkg.name}\n"
                                                } else {
                                                    scope.launch {
                                                        val r = termuxApt.remove(arg)
                                                        withContext(Dispatchers.Main) {
                                                            r.onSuccess { n -> shellOutput += "Removed '$arg' ($n files).\n" }
                                                                .onFailure { e -> shellOutput += "\u001B[31m${e.message}\u001B[0m\n" }
                                                        }
                                                    }
                                                }
                                            }
                                            else -> shellOutput += "Usage: pkg update | pkg search <q> | pkg install <name> | pkg remove <name> | pkg list\n"
                                        }
                                    }
                                    cmd.startsWith("git ") -> {
                                        appendShellOutput("\u001B[90m$ $cmd\u001B[0m\n")
                                        val parts = cmd.split(Regex("\\s+"))
                                        val sub = parts.getOrNull(1).orEmpty()
                                        termTaskStatus = "git $sub..."
                                        scope.launch {
                                            val out = when (sub) {
                                                "clone" -> {
                                                    val url = parts.getOrNull(2).orEmpty()
                                                    val dirArg = parts.getOrNull(3).orEmpty()
                                                    val r = JGitClient.cloneRepo(url, projectManager.projectsRoot, dirArg, cloneUser, cloneToken) { p ->
                                                        scope.launch(Dispatchers.Main) { appendShellOutput("$p\n") }
                                                    }
                                                    r.fold(
                                                        onSuccess = { cloned ->
                                                            withContext(Dispatchers.Main) { switchProject(cloned) }
                                                            "\u001B[32mCloned & opened '${cloned.name}'!\u001B[0m"
                                                        },
                                                        onFailure = { e -> "\u001B[31mClone failed: ${e.message}\u001B[0m" }
                                                    )
                                                }
                                                "status" -> JGitClient.statusSummary(projectDir).getOrElse { e -> e.message ?: "Error" }
                                                "pull" -> JGitClient.pull(projectDir, cloneUser, cloneToken).fold(
                                                    onSuccess = { msg ->
                                                        withContext(Dispatchers.Main) {
                                                            projectFiles = projectManager.listFiles(projectDir)
                                                            vcsRefreshTick++
                                                        }
                                                        "\u001B[32m$msg\u001B[0m"
                                                    },
                                                    onFailure = { e -> "\u001B[31m${e.message}\u001B[0m" }
                                                )
                                                "push" -> JGitClient.push(projectDir, cloneUser, cloneToken).fold(
                                                    onSuccess = { "\u001B[32m$it\u001B[0m" },
                                                    onFailure = { "\u001B[31m${it.message}\u001B[0m" }
                                                )
                                                "commit" -> {
                                                    val msgIdx = cmd.indexOf("-m")
                                                    val msg = if (msgIdx >= 0) cmd.substring(msgIdx + 2).trim().trim('"', '\'') else "Commit from CForge"
                                                    JGitClient.commitAll(projectDir, msg).fold(
                                                        onSuccess = { "\u001B[32m$it\u001B[0m" },
                                                        onFailure = { "\u001B[31m${it.message}\u001B[0m" }
                                                    )
                                                }
                                                else -> "Supported git commands: clone, status, commit -m \"msg\", pull, push"
                                            }
                                            withContext(Dispatchers.Main) {
                                                termTaskStatus = null
                                                appendShellOutput("$out\n")
                                            }
                                        }
                                    }
                                    else -> {
                                        shellProc?.writeInput(cmd + "\n")
                                    }
                                }
                            },
                            onCtrlC = { shellProc?.sendCtrlC() }
                        )
                    }

                    BottomTab.DISPLAY -> {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color(0xFF141518))
                                .pointerInput(fbBitmap) {
                                    awaitEachGesture {
                                        val down = awaitFirstDown(requireUnconsumed = false)
                                        val imgW = fbBitmap?.width ?: 360
                                        val imgH = fbBitmap?.height ?: 200
                                        fun pushTouch(type: Int, px: Float, py: Float) {
                                            val sx = ((px / size.width.coerceAtLeast(1)) * imgW).toInt().coerceIn(0, imgW - 1)
                                            val sy = ((py / size.height.coerceAtLeast(1)) * imgH).toInt().coerceIn(0, imgH - 1)
                                            appendSdlTouchEvent(toolchain.eventFile, type, sx, sy)
                                        }
                                        pushTouch(0x401, down.position.x, down.position.y)
                                        do {
                                            val ev = awaitPointerEvent()
                                            val change = ev.changes.firstOrNull() ?: break
                                            if (change.pressed) {
                                                pushTouch(0x400, change.position.x, change.position.y)
                                            } else {
                                                pushTouch(0x402, change.position.x, change.position.y)
                                            }
                                        } while (ev.changes.any { it.pressed })
                                    }
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            val img = fbBitmap
                            if (img != null) {
                                Image(bitmap = img, contentDescription = "SDL2 Interactive Output", contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize().padding(4.dp))
                            } else {
                                Text("No graphics frame yet. Run sdl_demo.cpp or create an 'SDL2 Touch Game' project!", color = IntUiColors.TextMuted, fontSize = 11.5.sp)
                            }
                        }
                    }

                    BottomTab.BUILD -> {
                        val bScroll = rememberScrollState()
                        LaunchedEffect(buildOutput) { bScroll.scrollTo(bScroll.maxValue) }
                        Box(modifier = Modifier.fillMaxSize().background(IntUiColors.EditorBg).verticalScroll(bScroll).padding(8.dp)) {
                            Text(AnsiRenderer.render(buildOutput), fontFamily = JetBrainsMono, fontSize = 11.5.sp, lineHeight = 16.sp)
                        }
                    }

                    BottomTab.PROBLEMS -> {
                        if (allDiagnostics.isEmpty()) {
                            Box(Modifier.fillMaxSize().background(IntUiColors.EditorBg), contentAlignment = Alignment.Center) {
                                Text("No problems found", color = IntUiColors.TextMuted, fontSize = 12.sp)
                            }
                        } else {
                            LazyColumn(modifier = Modifier.fillMaxSize().background(IntUiColors.EditorBg).padding(6.dp)) {
                                items(allDiagnostics) { d ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth().clickable {
                                            val f = File(projectDir, d.file)
                                            if (f.exists()) openFile(f)
                                        }.padding(vertical = 3.dp)
                                    ) {
                                        Text(if (d.severity == "error") "● " else "▲ ", color = if (d.severity == "error") IntUiColors.ErrorRed else IntUiColors.WarnYellow, fontSize = 12.sp)
                                        Text("${d.file}:${d.line}:${d.column} — ${d.message}", color = IntUiColors.TextPrimary, fontFamily = JetBrainsMono, fontSize = 11.5.sp)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // === 4. STATUS BAR ===
        HorizontalDivider(color = IntUiColors.Border, thickness = 1.dp)
        Row(
            modifier = Modifier.fillMaxWidth().height(24.dp).background(IntUiColors.PanelBg).padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(statusText, color = IntUiColors.TextMuted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(12.dp))
            Text(
                text = (if (lspReady) "LSP ●  " else "") + "Ln $cursorLine, Col $cursorCol  |  ${ideSettings.cppStandard.uppercase()}",
                color = if (lspReady) IntUiColors.RunGreen else IntUiColors.TextMuted,
                fontSize = 11.sp,
                fontFamily = JetBrainsMono,
                maxLines = 1,
                softWrap = false
            )
        }
    }

    if (showNewFileDialog) {
        AlertDialog(
            onDismissRequest = { showNewFileDialog = false },
            containerColor = IntUiColors.PanelBg,
            title = { Text("New C/C++ File", color = IntUiColors.TextBright, fontSize = 15.sp) },
            text = {
                OutlinedTextField(
                    value = newFileName,
                    onValueChange = { newFileName = it },
                    placeholder = { Text("e.g. app.cpp or helper.h", color = IntUiColors.TextMuted) },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val clean = newFileName.trim()
                    if (clean.isNotEmpty()) {
                        val created = projectManager.createFile(projectDir, clean)
                        projectFiles = projectManager.listFiles(projectDir)
                        toolchain.writeCompileCommands(projectDir, projectFiles)
                        openFile(created)
                        newFileName = ""
                    }
                    showNewFileDialog = false
                }) { Text("Create", color = IntUiColors.AccentBlue) }
            },
            dismissButton = {
                TextButton(onClick = { showNewFileDialog = false }) { Text("Cancel", color = IntUiColors.TextMuted) }
            }
        )
    }

    val targetRename = renameTargetFile
    if (targetRename != null) {
        AlertDialog(
            onDismissRequest = { renameTargetFile = null },
            containerColor = IntUiColors.PanelBg,
            title = { Text("Rename File", color = IntUiColors.TextBright, fontSize = 14.sp) },
            text = {
                OutlinedTextField(
                    value = renameInput,
                    onValueChange = { renameInput = it },
                    singleLine = true,
                    textStyle = TextStyle(color = IntUiColors.TextBright, fontFamily = JetBrainsMono, fontSize = 12.sp)
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val clean = renameInput.trim()
                    if (clean.isNotEmpty() && clean != targetRename.name && !clean.contains("/") && !clean.contains("..")) {
                        val dest = File(targetRename.parentFile, clean)
                        val content = editorContents[targetRename] ?: targetRename.readText()
                        if (targetRename.renameTo(dest)) {
                            openTabs = openTabs.map { if (it == targetRename) dest else it }
                            if (activeFile == targetRename) activeFile = dest
                            editorContents = (editorContents - targetRename) + (dest to content)
                            dirtyFiles = if (targetRename in dirtyFiles) (dirtyFiles - targetRename) + dest else dirtyFiles
                            projectFiles = projectManager.listFiles(projectDir)
                            toolchain.writeCompileCommands(projectDir, projectFiles, ideSettings.cppStandard)
                            statusText = "Renamed -> ${dest.name}"
                        }
                    }
                    renameTargetFile = null
                }) { Text("Rename", color = IntUiColors.AccentBlue) }
            },
            dismissButton = {
                TextButton(onClick = { renameTargetFile = null }) { Text("Cancel", color = IntUiColors.TextMuted) }
            }
        )
    }

    if (showNewProjectDialog) {
        AlertDialog(
            onDismissRequest = { showNewProjectDialog = false },
            containerColor = IntUiColors.PanelBg,
            title = { Text("New C/C++ Project", color = IntUiColors.TextBright, fontSize = 14.sp, fontWeight = FontWeight.SemiBold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = newProjectName,
                        onValueChange = { newProjectName = it },
                        placeholder = { Text("e.g. TouchGame", color = IntUiColors.TextMuted) },
                        singleLine = true,
                        textStyle = TextStyle(color = IntUiColors.TextBright, fontFamily = JetBrainsMono, fontSize = 12.sp)
                    )
                    Text("Template", color = IntUiColors.TextMuted, fontSize = 11.sp)
                    for (tpl in listOf("C++17 Console", "C17 Standard", "SDL2 Touch Game")) {
                        val sel = newProjectTemplate == tpl
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(4.dp))
                                .background(if (sel) IntUiColors.SelectionBg else IntUiColors.EditorBg)
                                .border(1.dp, if (sel) IntUiColors.AccentBlue else IntUiColors.Border, RoundedCornerShape(4.dp))
                                .clickable { newProjectTemplate = tpl }
                                .padding(horizontal = 8.dp, vertical = 6.dp)
                        ) {
                            Text(if (sel) "● $tpl" else "○ $tpl", color = IntUiColors.TextBright, fontSize = 11.5.sp)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val created = projectManager.createProject(newProjectName, newProjectTemplate)
                    newProjectName = ""
                    showNewProjectDialog = false
                    switchProject(created)
                }) { Text("Create", color = IntUiColors.AccentBlue) }
            },
            dismissButton = {
                TextButton(onClick = { showNewProjectDialog = false }) { Text("Cancel", color = IntUiColors.TextMuted) }
            }
        )
    }

    if (showCloneDialog) {
        AlertDialog(
            onDismissRequest = { if (!isCloning) showCloneDialog = false },
            containerColor = IntUiColors.PanelBg,
            title = { Text("Clone Git Repository (JGit)", color = IntUiColors.TextBright, fontSize = 14.sp, fontWeight = FontWeight.SemiBold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = cloneUrl,
                        onValueChange = { cloneUrl = it },
                        label = { Text("HTTPS Repo URL", fontSize = 11.sp) },
                        placeholder = { Text("https://github.com/user/repo.git", color = IntUiColors.TextMuted, fontSize = 11.sp) },
                        singleLine = true,
                        textStyle = TextStyle(color = IntUiColors.TextBright, fontFamily = JetBrainsMono, fontSize = 12.sp)
                    )
                    OutlinedTextField(
                        value = cloneUser,
                        onValueChange = { cloneUser = it },
                        label = { Text("Username (optional for public)", fontSize = 11.sp) },
                        singleLine = true,
                        textStyle = TextStyle(color = IntUiColors.TextBright, fontSize = 12.sp)
                    )
                    OutlinedTextField(
                        value = cloneToken,
                        onValueChange = { cloneToken = it },
                        label = { Text("GitHub PAT / Token (optional)", fontSize = 11.sp) },
                        singleLine = true,
                        textStyle = TextStyle(color = IntUiColors.TextBright, fontSize = 12.sp)
                    )
                    if (isCloning) {
                        Text(statusText, color = IntUiColors.AccentBlue, fontFamily = JetBrainsMono, fontSize = 11.sp)
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = !isCloning && cloneUrl.isNotBlank(), onClick = {
                    isCloning = true
                    statusText = "Cloning ${cloneUrl.trim()}..."
                    scope.launch {
                        val res = JGitClient.cloneRepo(cloneUrl, projectManager.projectsRoot, "", cloneUser, cloneToken) { prog ->
                            scope.launch(Dispatchers.Main) { statusText = prog }
                        }
                        withContext(Dispatchers.Main) {
                            isCloning = false
                            res.onSuccess { clonedDir ->
                                showCloneDialog = false
                                cloneUrl = ""
                                switchProject(clonedDir)
                            }.onFailure { err ->
                                statusText = "Clone failed: ${err.message}"
                            }
                        }
                    }
                }) { Text(if (isCloning) "Cloning..." else "Clone", color = IntUiColors.AccentBlue) }
            },
            dismissButton = {
                TextButton(enabled = !isCloning, onClick = { showCloneDialog = false }) { Text("Cancel", color = IntUiColors.TextMuted) }
            }
        )
    }

    if (showDeleteProjectDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteProjectDialog = false },
            containerColor = IntUiColors.PanelBg,
            title = { Text("Delete Project", color = IntUiColors.TextBright, fontSize = 14.sp, fontWeight = FontWeight.SemiBold) },
            text = { Text("Delete '${projectDir.name}' and all its files permanently?", color = IntUiColors.TextPrimary, fontSize = 12.sp) },
            confirmButton = {
                TextButton(onClick = {
                    val toDelete = projectDir
                    showDeleteProjectDialog = false
                    val others = availableProjects.filter { it.canonicalPath != toDelete.canonicalPath }
                    if (others.isNotEmpty() && projectManager.deleteProject(toDelete)) {
                        switchProject(others.first())
                    }
                }) { Text("Delete", color = IntUiColors.ErrorRed) }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteProjectDialog = false }) { Text("Cancel", color = IntUiColors.TextMuted) }
            }
        )
    }

    if (showIdeSettings) {
        IdeSettingsDialog(
            initialIde = ideSettings,
            initialAi = aiSettings,
            debugBuildMode = debugBuildMode,
            toolchain = toolchain,
            packageManager = packageManager,
            snippetManager = snippetManager,
            initialSection = settingsInitialTab,
            mcpStatusText = mcpStatusText,
            lspReady = lspReady,
            onToggleDebugMode = { debugBuildMode = it },
            onCleanBuildCache = {
                val deleted = toolchain.buildDir.listFiles()?.count {
                    (it.name.endsWith(".o") || it.name == ".last_link_key") && it.delete()
                } ?: 0
                "Cleaned $deleted cached file(s)."
            },
            onRestartLsp = {
                scope.launch {
                    lspClient.stop()
                    lspReady = false
                    toolchain.writeCompileCommands(projectDir, projectFiles, ideSettings.cppStandard)
                    val ok = lspClient.start(projectDir, scope)
                    lspReady = ok
                    activeFile?.let { f -> if (ok) lspClient.didOpenOrChange(f, editorContents[f] ?: "") }
                    statusText = if (ok) "clangd LSP restarted" else "clangd restart failed"
                }
            },
            onPackagesChanged = {
                toolchain.writeCompileCommands(projectDir, projectFiles, ideSettings.cppStandard)
            },
            onSnippetsChanged = { updated -> snippets = updated },
            onTestMcp = { url, token ->
                mcpStatusText = "Connecting to $url..."
                mcpManager.configureRemote(url, token)
                scope.launch {
                    val res = mcpManager.connectAndDiscoverRemote()
                    withContext(Dispatchers.Main) {
                        res.onSuccess { list ->
                            remoteToolCount = list.size
                            mcpStatusText = "Connected! Discovered ${list.size} remote tools: ${list.joinToString(", ") { it.name }}"
                        }.onFailure { err ->
                            remoteToolCount = 0
                            mcpStatusText = "MCP connect failed: ${err.message}"
                        }
                    }
                }
            },
            onApply = { updatedIde, updatedAi ->
                val stdChanged = updatedIde.cppStandard != ideSettings.cppStandard
                ideSettings = updatedIde
                ideSettingsStore.save(updatedIde)
                IntUiColors.applyScheme(updatedIde.colorScheme, updatedIde.customThemeJson)
                termuxApt.setPreferredMirror(updatedIde.aptMirror)
                aiSettings = updatedAi
                aiClient.saveSettings(updatedAi)
                mcpManager.configureRemote(updatedAi.mcpUrl, updatedAi.mcpToken)
                if (stdChanged) {
                    toolchain.writeCompileCommands(projectDir, projectFiles, updatedIde.cppStandard)
                }
                statusText = "Applied Settings (${updatedIde.colorScheme}, ${updatedIde.cppStandard.uppercase()})"
            },
            onDismiss = { showIdeSettings = false }
        )
    }
}

@Composable
private fun InputBar(
    value: String,
    onChange: (String) -> Unit,
    prompt: String,
    sendLabel: String,
    onSend: () -> Unit,
    onCtrlC: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth().height(34.dp).background(IntUiColors.PanelBg).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(prompt, color = IntUiColors.RunGreen, fontFamily = JetBrainsMono, fontSize = 12.sp)
        BasicTextField(
            value = value,
            onValueChange = onChange,
            singleLine = true,
            textStyle = TextStyle(color = IntUiColors.TextBright, fontFamily = JetBrainsMono, fontSize = 12.sp),
            cursorBrush = SolidColor(IntUiColors.AccentBlue),
            modifier = Modifier.weight(1f)
        )
        Box(
            modifier = Modifier.size(26.dp).clip(RoundedCornerShape(4.dp)).clickable(onClick = onSend),
            contentAlignment = Alignment.Center
        ) {
            Icon(painter = painterResource(R.drawable.ic_expui_run), contentDescription = sendLabel, tint = IntUiColors.RunGreen, modifier = Modifier.size(14.dp))
        }
        Spacer(Modifier.width(4.dp))
        Box(
            modifier = Modifier.size(26.dp).clip(RoundedCornerShape(4.dp)).clickable(onClick = onCtrlC),
            contentAlignment = Alignment.Center
        ) {
            Icon(painter = painterResource(R.drawable.ic_expui_stop), contentDescription = "Ctrl+C / Stop", tint = IntUiColors.StopRed, modifier = Modifier.size(13.dp))
        }
    }
}

@Composable
private fun TermVectorIconBtn(
    onClick: () -> Unit,
    drawIcon: androidx.compose.ui.graphics.drawscope.DrawScope.() -> Unit
) {
    Box(
        modifier = Modifier
            .size(24.dp, 22.dp)
            .clip(RoundedCornerShape(4.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.size(12.dp), onDraw = drawIcon)
    }
}

@Composable
private fun TermFlatBtn(label: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .height(22.dp)
            .padding(horizontal = 2.dp)
            .clip(RoundedCornerShape(4.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 5.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = IntUiColors.TextMuted,
            style = TextStyle(
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                platformStyle = PlatformTextStyle(includeFontPadding = false)
            )
        )
    }
}

@Composable
private fun DebugChip(label: String, color: Color, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .padding(end = 5.dp)
            .clip(RoundedCornerShape(4.dp))
            .background(color.copy(alpha = 0.22f))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 3.dp)
    ) {
        Text(label, color = color, fontSize = 11.sp, fontWeight = FontWeight.Medium)
    }
}

private fun readFramebuffer(file: File): Bitmap? {
    return try {
        val bytes = file.readBytes()
        if (bytes.size < 8) return null
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val w = bb.int
        val h = bb.int
        if (w <= 0 || h <= 0 || w > 1920 || h > 1920) return null
        val expected = 8 + w * h * 4
        if (bytes.size < expected) return null
        val pixels = IntArray(w * h)
        bb.asIntBuffer().get(pixels)
        Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
    } catch (_: Throwable) {
        null
    }
}

@Composable
private fun ToolbarIconButton(iconRes: Int, desc: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier.size(28.dp).clip(RoundedCornerShape(5.dp)).clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(painter = painterResource(iconRes), contentDescription = desc, tint = if (enabled) Color.Unspecified else IntUiColors.GutterText, modifier = Modifier.size(16.dp))
    }
}

@Composable
private fun StripeButton(iconRes: Int, desc: String, active: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier.size(28.dp).clip(RoundedCornerShape(6.dp)).background(if (active) IntUiColors.AccentBlue.copy(alpha = 0.25f) else Color.Transparent).clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(painter = painterResource(iconRes), contentDescription = desc, tint = Color.Unspecified, modifier = Modifier.size(18.dp))
    }
}

@Composable
private fun BottomTabChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Column(
        modifier = Modifier.width(IntrinsicSize.Max).fillMaxHeight().clickable(onClick = onClick).padding(horizontal = 7.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
            Text(
                label,
                color = if (selected) IntUiColors.TextBright else IntUiColors.TextMuted,
                fontSize = 11.5.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
                softWrap = false
            )
        }
        Box(modifier = Modifier.fillMaxWidth().height(2.dp).background(if (selected) IntUiColors.AccentBlue else Color.Transparent))
    }
}

private fun fileIconFor(f: File): Int = when {
    f.isDirectory -> R.drawable.ic_expui_folder
    f.name.endsWith(".cpp") || f.name.endsWith(".cc") || f.name.endsWith(".cxx") -> R.drawable.ic_expui_cpp_file
    f.name.endsWith(".c") -> R.drawable.ic_expui_c_file
    f.name.endsWith(".h") || f.name.endsWith(".hpp") -> R.drawable.ic_expui_h_file
    else -> R.drawable.ic_expui_file
}

private fun appendSdlTouchEvent(eventFile: File, type: Int, x: Int, y: Int) {
    try {
        val buf = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN)
        buf.putInt(type).putInt(x).putInt(y)
        FileOutputStream(eventFile, true).use { it.write(buf.array()) }
    } catch (_: Throwable) {}
}
