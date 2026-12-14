package com.cforge.ide.ui.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cforge.ide.core.CodeSnippet
import com.cforge.ide.core.CompletionItem
import com.cforge.ide.core.DiagnosticItem
import com.cforge.ide.ui.pinchToZoomFont
import com.cforge.ide.ui.theme.IntUiColors
import com.cforge.ide.ui.theme.JetBrainsMono

private val QUICK_SYMBOLS = listOf("Menu", "↶", "↷", "Auto", "Def", "Tab", "{", "}", "(", ")", ";", "<", ">", "#", "&", "*", "\"", "//", "->")

@Composable
fun CodeEditorView(
    text: String,
    diagnostics: List<DiagnosticItem>,
    completions: List<CompletionItem>,
    breakpoints: Set<Int>,
    debugLine: Int?,
    showFindBar: Boolean,
    editorFontSize: Int = 13,
    editorLineSpacing: Int = 7,
    tabSize: Int = 4,
    useTabCharacter: Boolean = false,
    autoCloseBrackets: Boolean = true,
    autoIndent: Boolean = true,
    softWrap: Boolean = false,
    showLineNumbers: Boolean = true,
    highlightActiveLine: Boolean = true,
    lspAutoTrigger: Boolean = true,
    showQuickSymbolBar: Boolean = true,
    pinchToZoomFont: Boolean = true,
    snippets: List<CodeSnippet> = emptyList(),
    onEditorFontSizeChange: (Int) -> Unit = {},
    onToggleSoftWrap: () -> Unit = {},
    onSaveShortcut: () -> Unit = {},
    onFindShortcut: () -> Unit = {},
    onBuildShortcut: () -> Unit = {},
    onRunShortcut: () -> Unit = {},
    onCloseFindBar: () -> Unit,
    onToggleBreakpoint: (line: Int) -> Unit,
    onTextChange: (String) -> Unit,
    onCursorChange: (line: Int, col: Int) -> Unit,
    onRequestComplete: (line0: Int, col0: Int) -> Unit,
    onRequestDefinition: (line0: Int, col0: Int) -> Unit,
    onDismissCompletions: () -> Unit,
    modifier: Modifier = Modifier
) {
    val clipboard = LocalClipboardManager.current
    val density = LocalDensity.current
    var tfv by remember { mutableStateOf(TextFieldValue(text)) }
    var textLayout by remember { mutableStateOf<TextLayoutResult?>(null) }
    val undoStack = remember { mutableStateListOf<TextFieldValue>() }
    val redoStack = remember { mutableStateListOf<TextFieldValue>() }
    var showContextMenu by remember { mutableStateOf(false) }
    var showSnippetsMenu by remember { mutableStateOf(false) }

    LaunchedEffect(text) {
        if (tfv.text != text) {
            tfv = TextFieldValue(text, selection = TextRange(tfv.selection.start.coerceIn(0, text.length)))
        }
    }

    val indentUnit = remember(tabSize, useTabCharacter) {
        if (useTabCharacter) "\t" else " ".repeat(tabSize)
    }

    fun commitEdit(next: TextFieldValue) {
        if (next.text != tfv.text) {
            if (undoStack.size >= 40) undoStack.removeAt(0)
            undoStack.add(tfv)
            redoStack.clear()
        }
        tfv = next
        onTextChange(next.text)
    }

    fun doUndo() {
        if (undoStack.isNotEmpty()) {
            redoStack.add(tfv)
            val prev = undoStack.removeAt(undoStack.lastIndex)
            tfv = prev
            onTextChange(prev.text)
        }
    }

    fun doRedo() {
        if (redoStack.isNotEmpty()) {
            undoStack.add(tfv)
            val next = redoStack.removeAt(redoStack.lastIndex)
            tfv = next
            onTextChange(next.text)
        }
    }

    // Current line bounds helper
    fun currentLineBounds(): Pair<Int, Int> {
        val t = tfv.text
        val pos = tfv.selection.start.coerceIn(0, t.length)
        var start = pos
        while (start > 0 && t[start - 1] != '\n') start--
        var end = pos
        while (end < t.length && t[end] != '\n') end++
        return start to end
    }

    fun cutCurrentLine() {
        val t = tfv.text
        val (s, e) = currentLineBounds()
        val lineText = t.substring(s, e)
        clipboard.setText(AnnotatedString(lineText + "\n"))
        val removeEnd = if (e < t.length && t[e] == '\n') e + 1 else e
        val removeStart = if (removeEnd == t.length && s > 0 && t[s - 1] == '\n') s - 1 else s
        val updated = t.removeRange(removeStart, removeEnd)
        commitEdit(TextFieldValue(updated, TextRange(removeStart.coerceIn(0, updated.length))))
    }

    fun copyCurrentLine() {
        val (s, e) = currentLineBounds()
        clipboard.setText(AnnotatedString(tfv.text.substring(s, e)))
    }

    fun duplicateCurrentLine() {
        val t = tfv.text
        val (s, e) = currentLineBounds()
        val lineText = t.substring(s, e)
        val updated = t.substring(0, e) + "\n" + lineText + t.substring(e)
        commitEdit(TextFieldValue(updated, TextRange((e + 1 + lineText.length).coerceIn(0, updated.length))))
    }

    fun deleteCurrentLine() {
        val t = tfv.text
        val (s, e) = currentLineBounds()
        val removeEnd = if (e < t.length && t[e] == '\n') e + 1 else e
        val removeStart = if (removeEnd == t.length && s > 0 && t[s - 1] == '\n') s - 1 else s
        val updated = t.removeRange(removeStart, removeEnd)
        commitEdit(TextFieldValue(updated, TextRange(removeStart.coerceIn(0, updated.length))))
    }

    fun toggleLineComment() {
        val t = tfv.text
        val (s, e) = currentLineBounds()
        val line = t.substring(s, e)
        val trimmed = line.trimStart()
        val leadLen = line.length - trimmed.length
        val newLine = if (trimmed.startsWith("// ")) {
            line.substring(0, leadLen) + trimmed.removePrefix("// ")
        } else if (trimmed.startsWith("//")) {
            line.substring(0, leadLen) + trimmed.removePrefix("//")
        } else {
            line.substring(0, leadLen) + "// " + trimmed
        }
        val updated = t.substring(0, s) + newLine + t.substring(e)
        commitEdit(TextFieldValue(updated, TextRange((s + newLine.length).coerceIn(0, updated.length))))
    }

    fun indentCurrentLine(unindent: Boolean) {
        val t = tfv.text
        val (s, e) = currentLineBounds()
        val line = t.substring(s, e)
        val newLine = if (!unindent) {
            indentUnit + line
        } else {
            when {
                line.startsWith("\t") -> line.drop(1)
                line.startsWith(" ".repeat(tabSize)) -> line.drop(tabSize)
                else -> line.trimStart(' ')
            }
        }
        val updated = t.substring(0, s) + newLine + t.substring(e)
        commitEdit(TextFieldValue(updated, TextRange((s + newLine.length).coerceIn(0, updated.length))))
    }

    var findQuery by remember { mutableStateOf("") }
    var replaceQuery by remember { mutableStateOf("") }
    var findIndex by remember { mutableIntStateOf(0) }
    val findMatches = remember(tfv.text, findQuery) {
        if (findQuery.isEmpty()) emptyList()
        else {
            val out = mutableListOf<Int>()
            var idx = tfv.text.indexOf(findQuery, 0, ignoreCase = true)
            while (idx >= 0) {
                out.add(idx)
                idx = tfv.text.indexOf(findQuery, idx + findQuery.length, ignoreCase = true)
            }
            out
        }
    }

    val vScroll = rememberScrollState()
    val hScroll = rememberScrollState()
    val lineStarts = remember(tfv.text) {
        val starts = mutableListOf(0)
        for (i in tfv.text.indices) {
            if (tfv.text[i] == '\n') starts.add(i + 1)
        }
        starts
    }
    val lineCount = lineStarts.size
    val diagByLine = remember(diagnostics) { diagnostics.groupBy { it.line } }

    val (activeLine, activeCol) = remember(tfv.text, tfv.selection) {
        val pos = tfv.selection.start.coerceIn(0, tfv.text.length)
        var ln = 1
        var lastNl = -1
        for (i in 0 until pos) {
            if (tfv.text[i] == '\n') {
                ln++
                lastNl = i
            }
        }
        ln to (pos - lastNl)
    }

    LaunchedEffect(activeLine, activeCol) {
        onCursorChange(activeLine, activeCol)
    }

    val syntaxTransform = remember {
        VisualTransformation { annotated ->
            TransformedText(CppSyntaxHighlighter.highlight(annotated.text), OffsetMapping.Identity)
        }
    }

    fun applyCompletion(item: CompletionItem) {
        val pos = tfv.selection.start.coerceIn(0, tfv.text.length)
        var wordStart = pos
        while (wordStart > 0 && (tfv.text[wordStart - 1].isLetterOrDigit() || tfv.text[wordStart - 1] == '_')) {
            wordStart--
        }
        val updated = tfv.text.substring(0, wordStart) + item.insertText + tfv.text.substring(pos)
        val newPos = wordStart + item.insertText.length
        commitEdit(TextFieldValue(updated, TextRange(newPos)))
        onDismissCompletions()
    }

    Column(
        modifier = modifier
            .background(IntUiColors.EditorBg)
            .onPreviewKeyEvent { ev ->
                if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when {
                    ev.isCtrlPressed && ev.isAltPressed && ev.key == Key.L -> {
                        val formatted = reformatCppCode(tfv.text, indentUnit)
                        if (formatted != tfv.text) commitEdit(TextFieldValue(formatted, TextRange(tfv.selection.start.coerceIn(0, formatted.length))))
                        true
                    }
                    ev.isCtrlPressed && ev.isShiftPressed && ev.key == Key.Z -> { doRedo(); true }
                    ev.isCtrlPressed && ev.key == Key.Z -> { doUndo(); true }
                    ev.isCtrlPressed && ev.key == Key.S -> { onSaveShortcut(); true }
                    ev.isCtrlPressed && ev.key == Key.F -> { onFindShortcut(); true }
                    ev.isCtrlPressed && ev.key == Key.D -> { duplicateCurrentLine(); true }
                    ev.isCtrlPressed && ev.key == Key.Y -> { deleteCurrentLine(); true }
                    ev.isCtrlPressed && ev.key == Key.Slash -> { toggleLineComment(); true }
                    ev.isCtrlPressed && ev.key == Key.B -> { onRequestDefinition(activeLine - 1, activeCol - 1); true }
                    ev.isShiftPressed && ev.key == Key.F10 -> { onRunShortcut(); true }
                    ev.key == Key.F9 -> { onBuildShortcut(); true }
                    else -> false
                }
            }
    ) {
        // Find & Replace Bar (Int UI)
        if (showFindBar) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(IntUiColors.PanelBg)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text("Find: ", color = IntUiColors.TextMuted, fontSize = 11.sp, modifier = Modifier.width(46.dp))
                    BasicTextField(
                        value = findQuery,
                        onValueChange = { findQuery = it; findIndex = 0 },
                        singleLine = true,
                        textStyle = TextStyle(color = IntUiColors.TextBright, fontFamily = JetBrainsMono, fontSize = 11.5.sp),
                        cursorBrush = SolidColor(IntUiColors.AccentBlue),
                        modifier = Modifier
                            .weight(1f)
                            .background(IntUiColors.EditorBg, RoundedCornerShape(4.dp))
                            .border(1.dp, Color(0xFF4E5157), RoundedCornerShape(4.dp))
                            .padding(horizontal = 6.dp, vertical = 3.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = if (findMatches.isEmpty()) "0/0" else "${(findIndex % findMatches.size) + 1}/${findMatches.size}",
                        color = IntUiColors.TextMuted,
                        fontFamily = JetBrainsMono,
                        fontSize = 10.5.sp
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "Next",
                        color = IntUiColors.AccentBlue,
                        fontSize = 11.sp,
                        modifier = Modifier.clickable {
                            if (findMatches.isNotEmpty()) {
                                val idx = findMatches[findIndex % findMatches.size]
                                tfv = tfv.copy(selection = TextRange(idx, idx + findQuery.length))
                                findIndex = (findIndex + 1) % findMatches.size
                            }
                        }.padding(horizontal = 4.dp)
                    )
                    Text(
                        text = "✕",
                        color = IntUiColors.TextMuted,
                        fontSize = 12.sp,
                        modifier = Modifier.clickable { onCloseFindBar() }.padding(horizontal = 4.dp)
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text("Repl: ", color = IntUiColors.TextMuted, fontSize = 11.sp, modifier = Modifier.width(46.dp))
                    BasicTextField(
                        value = replaceQuery,
                        onValueChange = { replaceQuery = it },
                        singleLine = true,
                        textStyle = TextStyle(color = IntUiColors.TextBright, fontFamily = JetBrainsMono, fontSize = 11.5.sp),
                        cursorBrush = SolidColor(IntUiColors.AccentBlue),
                        modifier = Modifier
                            .weight(1f)
                            .background(IntUiColors.EditorBg, RoundedCornerShape(4.dp))
                            .border(1.dp, Color(0xFF4E5157), RoundedCornerShape(4.dp))
                            .padding(horizontal = 6.dp, vertical = 3.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "Replace",
                        color = IntUiColors.RunGreen,
                        fontSize = 11.sp,
                        modifier = Modifier.clickable {
                            if (findQuery.isNotEmpty() && findMatches.isNotEmpty()) {
                                val idx = findMatches[findIndex % findMatches.size]
                                val updated = tfv.text.substring(0, idx) + replaceQuery + tfv.text.substring(idx + findQuery.length)
                                commitEdit(TextFieldValue(updated, TextRange(idx + replaceQuery.length)))
                            }
                        }.padding(horizontal = 4.dp)
                    )
                    Text(
                        text = "All",
                        color = IntUiColors.AccentBlue,
                        fontSize = 11.sp,
                        modifier = Modifier.clickable {
                            if (findQuery.isNotEmpty()) {
                                val updated = tfv.text.replace(findQuery, replaceQuery, ignoreCase = true)
                                if (updated != tfv.text) commitEdit(TextFieldValue(updated, TextRange(0)))
                            }
                        }.padding(horizontal = 4.dp)
                    )
                }
            }
            HorizontalDivider(color = IntUiColors.Border, thickness = 1.dp)
        }

        val latestEditorFontSize by rememberUpdatedState(editorFontSize)
        val latestOnFontSizeChange by rememberUpdatedState(onEditorFontSizeChange)
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .pinchToZoomFont(
                    enabled = pinchToZoomFont,
                    getSize = { latestEditorFontSize },
                    minSize = 8,
                    maxSize = 26,
                    onSizeChange = { latestOnFontSizeChange(it) }
                )
        ) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(vScroll)
            ) {
                val codeLineHeight = (editorFontSize + editorLineSpacing).sp
                // Gutter: tap any line to toggle red Breakpoint dot (exact Soft-Wrap height sync via TextLayoutResult)
                if (showLineNumbers) {
                    val layout = textLayout
                    Column(
                        modifier = Modifier
                            .width(50.dp)
                            .background(IntUiColors.EditorBg)
                            .padding(top = 8.dp, bottom = 24.dp, end = 6.dp),
                        horizontalAlignment = Alignment.End
                    ) {
                        for (idx in 0 until lineCount) {
                            val ln = idx + 1
                            val hasBp = ln in breakpoints
                            val isDbg = ln == debugLine
                            val lineDiags = diagByLine[ln]
                            val hasErr = lineDiags?.any { it.severity == "error" } == true
                            val hasWarn = !hasErr && lineDiags?.any { it.severity == "warning" } == true
                            val rowHeightMod = if (layout != null && tfv.text.length == layout.layoutInput.text.length) {
                                val sOff = lineStarts[idx].coerceIn(0, tfv.text.length)
                                val eOff = if (idx + 1 < lineCount) (lineStarts[idx + 1] - 1).coerceIn(sOff, tfv.text.length) else tfv.text.length
                                val vStart = layout.getLineForOffset(sOff)
                                val vEnd = layout.getLineForOffset(eOff)
                                val pxH = (layout.getLineBottom(vEnd) - layout.getLineTop(vStart)).coerceAtLeast(1f)
                                Modifier.height(with(density) { pxH.toDp() })
                            } else {
                                Modifier
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .then(rowHeightMod)
                                    .background(
                                        when {
                                            isDbg -> Color(0xFF214283)
                                            highlightActiveLine && ln == activeLine -> IntUiColors.ActiveLineBg
                                            else -> Color.Transparent
                                        }
                                    )
                                    .clickable { onToggleBreakpoint(ln) }
                                    .padding(start = 4.dp),
                                verticalAlignment = Alignment.Top,
                                horizontalArrangement = Arrangement.End
                            ) {
                                when {
                                    hasBp -> Text("●", fontSize = 10.sp, lineHeight = codeLineHeight, color = Color(0xFFDB5860), modifier = Modifier.padding(end = 3.dp))
                                    hasErr -> Text("●", fontSize = 7.sp, lineHeight = codeLineHeight, color = IntUiColors.ErrorRed, modifier = Modifier.padding(end = 3.dp))
                                    hasWarn -> Text("●", fontSize = 7.sp, lineHeight = codeLineHeight, color = IntUiColors.WarnYellow, modifier = Modifier.padding(end = 3.dp))
                                }
                                Text(
                                    text = ln.toString(),
                                    fontFamily = JetBrainsMono,
                                    fontSize = editorFontSize.sp,
                                    lineHeight = codeLineHeight,
                                    color = when {
                                        isDbg -> Color.White
                                        hasBp -> Color(0xFFDB5860)
                                        hasErr -> IntUiColors.ErrorRed
                                        ln == activeLine -> IntUiColors.GutterActiveText
                                        else -> IntUiColors.GutterText
                                    }
                                )
                            }
                        }
                    }

                    Box(
                        modifier = Modifier
                            .width(1.dp)
                            .fillMaxHeight()
                            .background(IntUiColors.Divider)
                    )
                }

                // Code canvas (supports both Soft-Wrap and Horizontal Scroll)
                val canvasModifier = if (softWrap) {
                    Modifier
                        .weight(1f)
                        .padding(start = 10.dp, top = 8.dp, end = 10.dp, bottom = 24.dp)
                } else {
                    Modifier
                        .weight(1f)
                        .horizontalScroll(hScroll)
                        .padding(start = 10.dp, top = 8.dp, end = 32.dp, bottom = 24.dp)
                }

                Box(
                    modifier = canvasModifier.drawBehind {
                        val lay = textLayout
                        if (highlightActiveLine && lay != null && tfv.text.length == lay.layoutInput.text.length) {
                            val idx = (activeLine - 1).coerceIn(0, lineCount - 1)
                            val sOff = lineStarts[idx].coerceIn(0, tfv.text.length)
                            val eOff = if (idx + 1 < lineCount) (lineStarts[idx + 1] - 1).coerceIn(sOff, tfv.text.length) else tfv.text.length
                            val top = lay.getLineTop(lay.getLineForOffset(sOff))
                            val bot = lay.getLineBottom(lay.getLineForOffset(eOff))
                            drawRect(
                                color = IntUiColors.ActiveLineBg,
                                topLeft = Offset(-10.dp.toPx(), top),
                                size = Size(size.width + 42.dp.toPx(), bot - top)
                            )
                        }
                    },
                    contentAlignment = Alignment.TopStart
                ) {
                    BasicTextField(
                        value = tfv,
                        onValueChange = { next ->
                            val prevText = tfv.text
                            var finalNext = next
                            // Auto-indent on Enter
                            if (autoIndent && next.text.length == prevText.length + 1) {
                                val pos = next.selection.start
                                if (pos > 0 && next.text[pos - 1] == '\n') {
                                    var prevLineStart = pos - 2
                                    while (prevLineStart >= 0 && next.text[prevLineStart] != '\n') prevLineStart--
                                    val prevLine = next.text.substring(prevLineStart + 1, pos - 1)
                                    val leading = prevLine.takeWhile { it == ' ' || it == '\t' }
                                    val extra = if (prevLine.trimEnd().endsWith("{") || prevLine.trimEnd().endsWith(":")) indentUnit else ""
                                    val ins = leading + extra
                                    if (ins.isNotEmpty()) {
                                        val updated = next.text.substring(0, pos) + ins + next.text.substring(pos)
                                        finalNext = TextFieldValue(updated, TextRange(pos + ins.length))
                                    }
                                }
                            }
                            if (finalNext.text != prevText) {
                                commitEdit(finalNext)
                                val curPos = finalNext.selection.start
                                if (lspAutoTrigger && curPos > 0 && finalNext.text.length > prevText.length) {
                                    val typed = finalNext.text[curPos - 1]
                                    if (typed == '.' || typed == ':' || typed == '>') {
                                        var l = 0
                                        var nl = -1
                                        for (i in 0 until curPos) {
                                            if (finalNext.text[i] == '\n') { l++; nl = i }
                                        }
                                        onRequestComplete(l, curPos - nl - 1)
                                    } else if (typed == ' ' || typed == ';' || typed == '\n') {
                                        onDismissCompletions()
                                    }
                                }
                            } else {
                                tfv = finalNext
                            }
                        },
                        textStyle = TextStyle(
                            fontFamily = JetBrainsMono,
                            fontSize = editorFontSize.sp,
                            lineHeight = codeLineHeight,
                            color = IntUiColors.TextPrimary
                        ),
                        cursorBrush = SolidColor(IntUiColors.AccentBlue),
                        visualTransformation = syntaxTransform,
                        onTextLayout = { textLayout = it },
                        modifier = if (softWrap) Modifier.fillMaxWidth() else Modifier.defaultMinSize(minWidth = 320.dp)
                    )
                }
            }

            // JetBrains Int UI Autocomplete Popup
            if (completions.isNotEmpty()) {
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(start = 54.dp, bottom = 6.dp, end = 12.dp)
                        .widthIn(min = 210.dp, max = 320.dp)
                        .heightIn(max = 175.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(IntUiColors.PanelBg)
                        .border(1.dp, IntUiColors.AccentBlue, RoundedCornerShape(6.dp))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Color(0xFF23252A))
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("clangd LSP", color = IntUiColors.AccentBlue, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        Text("Esc", color = IntUiColors.TextMuted, fontSize = 10.sp, modifier = Modifier.clickable { onDismissCompletions() })
                    }
                    LazyColumn {
                        items(completions) { item ->
                            val (badge, badgeColor) = kindBadge(item.kind)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { applyCompletion(item) }
                                    .padding(horizontal = 8.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(16.dp)
                                        .clip(RoundedCornerShape(3.dp))
                                        .background(badgeColor.copy(alpha = 0.22f)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(badge, color = badgeColor, fontSize = 10.sp, fontWeight = FontWeight.Bold, fontFamily = JetBrainsMono)
                                }
                                Spacer(Modifier.width(7.dp))
                                Text(
                                    text = item.label,
                                    color = IntUiColors.TextBright,
                                    fontFamily = JetBrainsMono,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                if (item.detail.isNotEmpty()) {
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        text = item.detail,
                                        color = IntUiColors.TextMuted,
                                        fontFamily = JetBrainsMono,
                                        fontSize = 10.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        if (showQuickSymbolBar) {
            // Quick C++ symbol bar + Simulated Right-Click Context Menu + Undo/Redo + Auto + Def
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(32.dp)
                    .background(IntUiColors.PanelBg)
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                for (sym in QUICK_SYMBOLS) {
                    val isMenu = sym == "Menu"
                    val isAction = sym == "Auto" || sym == "Def" || isMenu
                    Box {
                        Box(
                            modifier = Modifier
                                .height(24.dp)
                                .padding(horizontal = 2.dp)
                                .clip(RoundedCornerShape(4.dp))
                                .background(
                                    when {
                                        isMenu -> Color(0xFF393B40)
                                        isAction -> IntUiColors.AccentBlue.copy(alpha = 0.28f)
                                        else -> IntUiColors.TabHoverBg
                                    }
                                )
                                .clickable {
                                    when (sym) {
                                        "Menu" -> showContextMenu = true
                                        "↶" -> doUndo()
                                        "↷" -> doRedo()
                                        "Auto" -> onRequestComplete(activeLine - 1, activeCol - 1)
                                        "Def" -> onRequestDefinition(activeLine - 1, activeCol - 1)
                                        else -> {
                                            val insert = when {
                                                sym == "Tab" -> indentUnit
                                                autoCloseBrackets && sym == "{" -> "{}"
                                                autoCloseBrackets && sym == "(" -> "()"
                                                autoCloseBrackets && sym == "\"" -> "\"\""
                                                else -> sym
                                            }
                                            val s = tfv.selection.start.coerceIn(0, tfv.text.length)
                                            val e = tfv.selection.end.coerceIn(0, tfv.text.length)
                                            val updated = tfv.text.substring(0, s) + insert + tfv.text.substring(e)
                                            val cursorDelta = if (autoCloseBrackets && sym in listOf("{", "(", "\"")) 1 else insert.length
                                            commitEdit(TextFieldValue(updated, TextRange(s + cursorDelta)))
                                        }
                                    }
                                }
                                .padding(horizontal = 8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            if (sym == "↶" || sym == "↷") {
                                val iconColor = if ((sym == "↶" && undoStack.isEmpty()) || (sym == "↷" && redoStack.isEmpty())) {
                                    IntUiColors.TextMuted
                                } else {
                                    IntUiColors.TextBright
                                }
                                Canvas(modifier = Modifier.size(13.dp)) {
                                    val s = 1.35.dp.toPx()
                                    if (sym == "↶") {
                                        // Centered Undo vector arrow
                                        drawLine(iconColor, Offset(size.width * 0.22f, size.height * 0.38f), Offset(size.width * 0.60f, size.height * 0.38f), s, StrokeCap.Round)
                                        drawArc(
                                            color = iconColor,
                                            startAngle = -90f,
                                            sweepAngle = 180f,
                                            useCenter = false,
                                            topLeft = Offset(size.width * 0.42f, size.height * 0.38f),
                                            size = Size(size.width * 0.36f, size.height * 0.36f),
                                            style = Stroke(width = s, cap = StrokeCap.Round)
                                        )
                                        drawLine(iconColor, Offset(size.width * 0.60f, size.height * 0.74f), Offset(size.width * 0.42f, size.height * 0.74f), s, StrokeCap.Round)
                                        drawLine(iconColor, Offset(size.width * 0.22f, size.height * 0.38f), Offset(size.width * 0.38f, size.height * 0.22f), s, StrokeCap.Round)
                                        drawLine(iconColor, Offset(size.width * 0.22f, size.height * 0.38f), Offset(size.width * 0.38f, size.height * 0.54f), s, StrokeCap.Round)
                                    } else {
                                        // Centered Redo vector arrow (exact mirror)
                                        drawLine(iconColor, Offset(size.width * 0.78f, size.height * 0.38f), Offset(size.width * 0.40f, size.height * 0.38f), s, StrokeCap.Round)
                                        drawArc(
                                            color = iconColor,
                                            startAngle = 90f,
                                            sweepAngle = 180f,
                                            useCenter = false,
                                            topLeft = Offset(size.width * 0.22f, size.height * 0.38f),
                                            size = Size(size.width * 0.36f, size.height * 0.36f),
                                            style = Stroke(width = s, cap = StrokeCap.Round)
                                        )
                                        drawLine(iconColor, Offset(size.width * 0.40f, size.height * 0.74f), Offset(size.width * 0.58f, size.height * 0.74f), s, StrokeCap.Round)
                                        drawLine(iconColor, Offset(size.width * 0.78f, size.height * 0.38f), Offset(size.width * 0.62f, size.height * 0.22f), s, StrokeCap.Round)
                                        drawLine(iconColor, Offset(size.width * 0.78f, size.height * 0.38f), Offset(size.width * 0.62f, size.height * 0.54f), s, StrokeCap.Round)
                                    }
                                }
                            } else {
                                Text(
                                    text = if (isMenu) "⋮ Menu" else sym,
                                    fontFamily = JetBrainsMono,
                                    fontSize = 11.5.sp,
                                    maxLines = 1,
                                    softWrap = false,
                                    color = when {
                                        isMenu -> IntUiColors.TextBright
                                        isAction -> Color(0xFF8AB4F8)
                                        else -> IntUiColors.TextBright
                                    }
                                )
                            }
                        }

                        // Simulated Right-Click Editor Context Menu (CLion Desktop actions)
                        if (isMenu) {
                            DropdownMenu(
                                expanded = showContextMenu,
                                onDismissRequest = { showContextMenu = false },
                                containerColor = IntUiColors.PanelBg
                            ) {
                                ContextMenuEntry("Cut Line", "Ctrl+X") { showContextMenu = false; cutCurrentLine() }
                                ContextMenuEntry("Copy Line", "Ctrl+C") { showContextMenu = false; copyCurrentLine() }
                                ContextMenuEntry("Duplicate Line", "Ctrl+D") { showContextMenu = false; duplicateCurrentLine() }
                                ContextMenuEntry("Delete Line", "Ctrl+Y") { showContextMenu = false; deleteCurrentLine() }
                                HorizontalDivider(color = IntUiColors.Divider)
                                ContextMenuEntry("Toggle Comment (//)", "Ctrl+/") { showContextMenu = false; toggleLineComment() }
                                ContextMenuEntry("Indent Line", "Tab") { showContextMenu = false; indentCurrentLine(false) }
                                ContextMenuEntry("Unindent Line", "Shift+Tab") { showContextMenu = false; indentCurrentLine(true) }
                                ContextMenuEntry("Reformat Code", "Ctrl+Alt+L") {
                                    showContextMenu = false
                                    val formatted = reformatCppCode(tfv.text, indentUnit)
                                    if (formatted != tfv.text) {
                                        commitEdit(TextFieldValue(formatted, TextRange(tfv.selection.start.coerceIn(0, formatted.length))))
                                    }
                                }
                                HorizontalDivider(color = IntUiColors.Divider)
                                ContextMenuEntry("Go to Definition", "Ctrl+B") {
                                    showContextMenu = false
                                    onRequestDefinition(activeLine - 1, activeCol - 1)
                                }
                                ContextMenuEntry(if (softWrap) "Soft-Wrap Lines ✓" else "Soft-Wrap Lines", "") {
                                    showContextMenu = false
                                    onToggleSoftWrap()
                                }
                                if (snippets.isNotEmpty()) {
                                    ContextMenuEntry("Insert Snippet ▸", "") {
                                        showContextMenu = false
                                        showSnippetsMenu = true
                                    }
                                }
                            }
                            DropdownMenu(
                                expanded = showSnippetsMenu,
                                onDismissRequest = { showSnippetsMenu = false },
                                containerColor = IntUiColors.PanelBg
                            ) {
                                for (sn in snippets) {
                                    ContextMenuEntry(sn.title, sn.prefix) {
                                        showSnippetsMenu = false
                                        val s = tfv.selection.start.coerceIn(0, tfv.text.length)
                                        val e = tfv.selection.end.coerceIn(0, tfv.text.length)
                                        val updated = tfv.text.substring(0, s) + sn.body + tfv.text.substring(e)
                                        commitEdit(TextFieldValue(updated, TextRange(s + sn.body.length)))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ContextMenuEntry(label: String, shortcut: String, onClick: () -> Unit) {
    DropdownMenuItem(
        text = {
            Row(modifier = Modifier.width(200.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(label, color = IntUiColors.TextBright, fontSize = 12.sp, modifier = Modifier.weight(1f))
                if (shortcut.isNotEmpty()) {
                    Text(shortcut, color = IntUiColors.TextMuted, fontFamily = JetBrainsMono, fontSize = 10.sp)
                }
            }
        },
        onClick = onClick
    )
}

private fun reformatCppCode(code: String, indentUnit: String): String {
    val sb = StringBuilder()
    var level = 0
    val lines = code.lines()
    for (i in lines.indices) {
        val trimmed = lines[i].trim()
        if (trimmed.isEmpty()) {
            if (i < lines.lastIndex) sb.append('\n')
            continue
        }
        val startsClosing = trimmed.startsWith("}")
        val effectiveLevel = if (startsClosing) (level - 1).coerceAtLeast(0) else level
        if (!trimmed.startsWith("#")) {
            sb.append(indentUnit.repeat(effectiveLevel))
        }
        sb.append(trimmed)
        if (i < lines.lastIndex) sb.append('\n')

        val opens = trimmed.count { it == '{' }
        val closes = trimmed.count { it == '}' }
        level = (level + opens - closes).coerceAtLeast(0)
    }
    return sb.toString()
}

private fun kindBadge(kind: Int): Pair<String, Color> = when (kind) {
    2, 3, 4 -> "f" to IntUiColors.SynFunction
    5, 6 -> "v" to IntUiColors.SynStdNamespace
    7, 8, 22 -> "C" to IntUiColors.SynPreproc
    14 -> "K" to IntUiColors.SynKeyword
    15 -> "S" to IntUiColors.SynString
    else -> "m" to IntUiColors.TextMuted
}
