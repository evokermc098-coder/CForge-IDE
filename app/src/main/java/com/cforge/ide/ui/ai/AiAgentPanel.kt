package com.cforge.ide.ui.ai

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cforge.ide.core.*
import com.cforge.ide.ui.editor.CppSyntaxHighlighter
import com.cforge.ide.ui.theme.IntUiColors
import com.cforge.ide.ui.theme.JetBrainsMono

private sealed interface MsgSegment {
    data class Prose(val text: String) : MsgSegment
    data class Code(val lang: String, val code: String) : MsgSegment
}

private fun parseMessageSegments(raw: String): List<MsgSegment> {
    val out = mutableListOf<MsgSegment>()
    val regex = Regex("""```([A-Za-z0-9_+-]*)\n([\s\S]*?)```""")
    var cursor = 0
    for (m in regex.findAll(raw)) {
        if (m.range.first > cursor) {
            val prose = raw.substring(cursor, m.range.first).trim()
            if (prose.isNotEmpty()) out.add(MsgSegment.Prose(prose))
        }
        val lang = m.groupValues[1].ifBlank { "cpp" }
        val code = m.groupValues[2].trimEnd()
        if (code.isNotEmpty()) out.add(MsgSegment.Code(lang, code))
        cursor = m.range.last + 1
    }
    if (cursor < raw.length) {
        val tail = raw.substring(cursor).trim()
        if (tail.isNotEmpty()) out.add(MsgSegment.Prose(tail))
    }
    return out
}

@Composable
fun AiAgentPanel(
    messages: List<AgentChatMessage>,
    pendingDiffs: List<PendingDiff>,
    streamingText: String,
    liveStatus: String,
    isBusy: Boolean,
    isConfigured: Boolean,
    modelLabel: String,
    activeFileName: String?,
    agentMode: Boolean,
    autoApplyEdits: Boolean,
    isExpanded: Boolean,
    promptInput: String,
    toolCount: Int,
    onPromptChange: (String) -> Unit,
    onToggleAgentMode: (Boolean) -> Unit,
    onToggleAutoApply: (Boolean) -> Unit,
    onToggleExpand: () -> Unit,
    onSendPrompt: (String) -> Unit,
    onStop: () -> Unit,
    onApplyDiff: (PendingDiff) -> Unit,
    onRejectDiff: (PendingDiff) -> Unit,
    onInsertCode: (String) -> Unit,
    onOpenSettings: () -> Unit,
    onClearChat: () -> Unit
) {
    val clipboard = LocalClipboardManager.current
    val listState = rememberLazyListState()
    var composerFocused by remember { mutableStateOf(false) }

    LaunchedEffect(messages.size, pendingDiffs.size, streamingText.length) {
        val total = messages.size + pendingDiffs.size + (if (streamingText.isNotEmpty()) 1 else 0)
        if (total > 0) listState.animateScrollToItem(total - 1)
    }

    Column(modifier = Modifier.fillMaxSize().background(IntUiColors.EditorBg)) {
        // === JETBRAINS AI ASSISTANT HEADER BAR (Unified 24.dp height across every control) ===
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(34.dp)
                .background(IntUiColors.PanelBg)
                .padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Mode Switch: Agent vs Ask (24.dp exact height)
                Row(
                    modifier = Modifier
                        .height(24.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(IntUiColors.EditorBg)
                        .border(1.dp, IntUiColors.Border, RoundedCornerShape(4.dp)),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    ModeSegment("Agent", agentMode) { onToggleAgentMode(true) }
                    ModeSegment("Ask", !agentMode) { onToggleAgentMode(false) }
                }

                Spacer(Modifier.width(5.dp))

                if (agentMode) {
                    Box(
                        modifier = Modifier
                            .height(24.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(if (autoApplyEdits) Color(0xFF1F3624) else IntUiColors.EditorBg)
                            .border(
                                1.dp,
                                if (autoApplyEdits) IntUiColors.RunGreen else IntUiColors.Border,
                                RoundedCornerShape(4.dp)
                            )
                            .clickable { onToggleAutoApply(!autoApplyEdits) }
                            .padding(horizontal = 7.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = if (autoApplyEdits) "Auto ✓" else "Review",
                            color = if (autoApplyEdits) IntUiColors.RunGreen else IntUiColors.TextMuted,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                    Spacer(Modifier.width(5.dp))
                }

                // Model / API Key Status Pill (24.dp exact height, clean ellipsis)
                Box(
                    modifier = Modifier
                        .height(24.dp)
                        .widthIn(max = 155.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(if (isConfigured) IntUiColors.EditorBg else Color(0xFF3B2E1E))
                        .border(
                            1.dp,
                            if (isConfigured) IntUiColors.Border else IntUiColors.WarnYellow,
                            RoundedCornerShape(4.dp)
                        )
                        .clickable { onOpenSettings() }
                        .padding(horizontal = 7.dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    Text(
                        text = if (isConfigured) "$modelLabel • MCP $toolCount" else "Set API Key",
                        color = if (isConfigured) IntUiColors.TextBright else IntUiColors.WarnYellow,
                        fontFamily = JetBrainsMono,
                        fontSize = 10.sp,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Spacer(Modifier.width(6.dp))

            if (messages.isNotEmpty() && !isBusy) {
                HeaderTinyBtn("Clear", IntUiColors.TextMuted) { onClearChat() }
            }
        }
        HorizontalDivider(color = IntUiColors.Divider, thickness = 1.dp)

        // === CONVERSATION + LIVE TOOL STREAM ===
        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 7.dp),
            modifier = Modifier.weight(1f).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            if (messages.isEmpty() && pendingDiffs.isEmpty() && streamingText.isEmpty()) {
                item {
                    EmptyAiCard(
                        isConfigured = isConfigured,
                        activeFileName = activeFileName,
                        toolCount = toolCount,
                        modelLabel = modelLabel,
                        onOpenSettings = onOpenSettings,
                        onPrompt = onSendPrompt
                    )
                }
            }

            items(messages, key = { it.id }) { msg ->
                when (msg.role) {
                    "user" -> {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(6.dp))
                                .background(IntUiColors.SelectionBg.copy(alpha = 0.72f))
                                .border(1.dp, IntUiColors.AccentBlue.copy(alpha = 0.5f), RoundedCornerShape(6.dp))
                                .padding(horizontal = 10.dp, vertical = 8.dp)
                        ) {
                            Text(
                                text = androidx.compose.ui.text.buildAnnotatedString {
                                    pushStyle(
                                        androidx.compose.ui.text.SpanStyle(
                                            color = IntUiColors.AccentBlue,
                                            fontWeight = FontWeight.Bold
                                        )
                                    )
                                    append("You  ")
                                    pop()
                                    append(msg.content)
                                },
                                color = IntUiColors.TextBright,
                                fontSize = 12.sp,
                                lineHeight = 17.sp
                            )
                        }
                    }

                    "tool" -> {
                        CollapsibleToolCard(msg)
                    }

                    "error" -> {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(5.dp))
                                .background(Color(0xFF3A2024))
                                .border(1.dp, IntUiColors.ErrorRed, RoundedCornerShape(5.dp))
                                .padding(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(msg.content, color = IntUiColors.ErrorRed, fontSize = 11.5.sp, lineHeight = 15.sp)
                            if (!isConfigured) {
                                Text(
                                    "Open Settings → AI Assistant",
                                    color = IntUiColors.AccentBlue,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.clickable { onOpenSettings() }
                                )
                            }
                        }
                    }

                    else -> {
                        RichAssistantCard(
                            rawText = msg.content,
                            onCopy = { code -> clipboard.setText(AnnotatedString(code)) },
                            onInsert = onInsertCode
                        )
                    }
                }
            }

            if (streamingText.isNotEmpty()) {
                item(key = "streaming_bubble") {
                    RichAssistantCard(
                        rawText = streamingText,
                        onCopy = { code -> clipboard.setText(AnnotatedString(code)) },
                        onInsert = onInsertCode
                    )
                }
            }

            items(pendingDiffs, key = { it.id }) { diff ->
                DiffCard(
                    diff = diff,
                    onApply = { onApplyDiff(diff) },
                    onReject = { onRejectDiff(diff) }
                )
            }

            if (isBusy) {
                item(key = "live_status") {
                    Text(
                        text = "● ${liveStatus.ifEmpty { "Working..." }}",
                        color = IntUiColors.AccentBlue,
                        fontFamily = JetBrainsMono,
                        fontSize = 10.5.sp,
                        modifier = Modifier.padding(vertical = 2.dp)
                    )
                }
            }
        }

        // === MULTI-LINE JETBRAINS COMPOSER ===
        HorizontalDivider(color = IntUiColors.Divider, thickness = 1.dp)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(IntUiColors.PanelBg)
                .padding(horizontal = 8.dp, vertical = 5.dp),
            verticalAlignment = Alignment.Bottom
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 32.dp, max = 88.dp)
                    .clip(RoundedCornerShape(5.dp))
                    .background(IntUiColors.EditorBg)
                    .border(
                        width = if (composerFocused) 1.5.dp else 1.dp,
                        color = if (composerFocused) IntUiColors.AccentBlue else Color(0xFF4E5157),
                        shape = RoundedCornerShape(5.dp)
                    )
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                BasicTextField(
                    value = promptInput,
                    onValueChange = onPromptChange,
                    maxLines = 4,
                    enabled = !isBusy,
                    textStyle = TextStyle(color = IntUiColors.TextBright, fontSize = 12.sp, lineHeight = 16.sp),
                    cursorBrush = SolidColor(IntUiColors.AccentBlue),
                    modifier = Modifier.fillMaxWidth().onFocusChanged { composerFocused = it.isFocused },
                    decorationBox = { inner ->
                        if (promptInput.isEmpty()) {
                            val hint = if (activeFileName != null) {
                                "Ask about $activeFileName or tell Agent what to build..."
                            } else {
                                "Ask CForge AI to write, build, or debug C++..."
                            }
                            Text(hint, color = IntUiColors.TextMuted, fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        inner()
                    }
                )
            }

            Spacer(Modifier.width(7.dp))

            if (isBusy) {
                Box(
                    modifier = Modifier
                        .height(32.dp)
                        .clip(RoundedCornerShape(5.dp))
                        .background(Color(0xFF3A2024))
                        .border(1.dp, IntUiColors.StopRed, RoundedCornerShape(5.dp))
                        .clickable { onStop() }
                        .padding(horizontal = 11.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text("Stop", color = IntUiColors.StopRed, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                }
            } else {
                val canSend = promptInput.isNotBlank()
                Box(
                    modifier = Modifier
                        .height(32.dp)
                        .clip(RoundedCornerShape(5.dp))
                        .background(if (canSend) IntUiColors.AccentBlue else Color(0xFF393B40))
                        .clickable(enabled = canSend) {
                            val q = promptInput.trim()
                            if (q.isNotEmpty()) {
                                onPromptChange("")
                                onSendPrompt(q)
                            }
                        }
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text("Send", color = if (canSend) Color.White else IntUiColors.TextMuted, fontSize = 11.5.sp, fontWeight = FontWeight.Medium)
                }
            }
        }
    }
}

@Composable
private fun EmptyAiCard(
    isConfigured: Boolean,
    activeFileName: String?,
    toolCount: Int,
    modelLabel: String,
    onOpenSettings: () -> Unit,
    onPrompt: (String) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(6.dp))
            .background(IntUiColors.PanelBg)
            .border(1.dp, IntUiColors.Border, RoundedCornerShape(6.dp))
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("CForge AI Assistant", color = IntUiColors.TextBright, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            Text(
                text = if (activeFileName != null) "Context: $activeFileName" else "$toolCount MCP tools",
                color = IntUiColors.RunGreen,
                fontFamily = JetBrainsMono,
                fontSize = 10.sp
            )
        }
        if (!isConfigured) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(4.dp))
                    .background(Color(0xFF352A1B))
                    .border(1.dp, IntUiColors.WarnYellow, RoundedCornerShape(4.dp))
                    .clickable { onOpenSettings() }
                    .padding(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "Chưa cấu hình API Key ($modelLabel). Chạm vào đây để nhập key Gemini / OpenAI / Claude / DeepSeek hoặc dùng Ollama LAN.",
                    color = IntUiColors.WarnYellow,
                    fontSize = 11.sp,
                    lineHeight = 15.sp
                )
            }
        }
        Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            StarterAction("Fix Errors", "Inspect diagnostics via get_diagnostics, read the failing file, fix it with propose_edit, and verify with build_project.") { onPrompt(it) }
            StarterAction("Explain File", "Explain what the active file does concisely and note any bugs or memory issues.") { onPrompt(it) }
            StarterAction("Build & Test", "Run build_project and run_binary, then report exact output and performance.") { onPrompt(it) }
            StarterAction("Debug Crash", "Build in debug mode and run lldb_inspect to inspect variables and stacktrace.") { onPrompt(it) }
        }
    }
}

@Composable
private fun StarterAction(title: String, prompt: String, onSelect: (String) -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(4.dp))
            .background(IntUiColors.EditorBg)
            .border(1.dp, Color(0xFF4E5157), RoundedCornerShape(4.dp))
            .clickable { onSelect(prompt) }
            .padding(horizontal = 9.dp, vertical = 5.dp)
    ) {
        Text(title, color = IntUiColors.TextBright, fontSize = 11.sp)
    }
}

@Composable
private fun RichAssistantCard(
    rawText: String,
    onCopy: (String) -> Unit,
    onInsert: (String) -> Unit
) {
    val segments = remember(rawText) { parseMessageSegments(rawText) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(6.dp))
            .background(IntUiColors.PanelBg)
            .padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        for (seg in segments) {
            when (seg) {
                is MsgSegment.Prose -> {
                    Text(seg.text, color = IntUiColors.TextPrimary, fontSize = 12.sp, lineHeight = 17.sp)
                }
                is MsgSegment.Code -> {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(5.dp))
                            .background(Color(0xFF141518))
                            .border(1.dp, IntUiColors.Border, RoundedCornerShape(5.dp))
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(Color(0xFF23252A))
                                .padding(horizontal = 8.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(seg.lang, color = IntUiColors.TextMuted, fontFamily = JetBrainsMono, fontSize = 10.sp, modifier = Modifier.weight(1f))
                            Text(
                                "Copy",
                                color = IntUiColors.TextBright,
                                fontSize = 10.sp,
                                modifier = Modifier.clickable { onCopy(seg.code) }.padding(horizontal = 6.dp)
                            )
                            Text(
                                "Insert",
                                color = IntUiColors.AccentBlue,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.clickable { onInsert(seg.code) }.padding(horizontal = 4.dp)
                            )
                        }
                        Box(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(8.dp)) {
                            Text(
                                text = CppSyntaxHighlighter.highlight(seg.code),
                                fontFamily = JetBrainsMono,
                                fontSize = 11.sp,
                                lineHeight = 16.sp
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CollapsibleToolCard(msg: AgentChatMessage) {
    var expanded by remember { mutableStateOf(false) }
    val ok = !msg.content.startsWith("Error") && !msg.content.startsWith("Tool error") && !msg.content.contains("BUILD FAILED")
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(4.dp))
            .background(Color(0xFF23252A))
            .border(1.dp, IntUiColors.Border, RoundedCornerShape(4.dp))
            .clickable { expanded = !expanded }
            .padding(horizontal = 8.dp, vertical = 5.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = if (ok) "✓" else "!",
                color = if (ok) IntUiColors.RunGreen else IntUiColors.WarnYellow,
                fontWeight = FontWeight.Bold,
                fontSize = 11.sp,
                modifier = Modifier.width(14.dp)
            )
            Text(
                text = msg.toolName ?: "tool",
                color = IntUiColors.SynPreproc,
                fontFamily = JetBrainsMono,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f)
            )
            if (msg.durationMs != null) {
                Text("${msg.durationMs}ms  ", color = IntUiColors.TextMuted, fontFamily = JetBrainsMono, fontSize = 10.sp)
            }
            Text(if (expanded) "▾" else "▸", color = IntUiColors.TextMuted, fontSize = 11.sp)
        }
        if (expanded) {
            Spacer(Modifier.height(4.dp))
            Text(
                msg.content.take(1500),
                color = IntUiColors.TextMuted,
                fontFamily = JetBrainsMono,
                fontSize = 10.sp,
                lineHeight = 14.sp
            )
        }
    }
}

@Composable
private fun DiffCard(
    diff: PendingDiff,
    onApply: () -> Unit,
    onReject: () -> Unit
) {
    val adds = remember(diff.lines) { diff.lines.count { it.prefix == '+' } }
    val dels = remember(diff.lines) { diff.lines.count { it.prefix == '-' } }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(6.dp))
            .background(Color(0xFF1A1C20))
            .border(1.dp, IntUiColors.AccentBlue, RoundedCornerShape(6.dp))
            .padding(8.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text(
                "${diff.fileName}  (+$adds / -$dels)",
                color = IntUiColors.TextBright,
                fontFamily = JetBrainsMono,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            when (diff.status) {
                "applied" -> Text("APPLIED ✓", color = IntUiColors.RunGreen, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold)
                "rejected" -> Text("REJECTED", color = IntUiColors.TextMuted, fontSize = 10.5.sp)
                else -> {
                    Text(
                        "Apply",
                        color = IntUiColors.RunGreen,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(Color(0xFF1F3624))
                            .clickable { onApply() }
                            .padding(horizontal = 8.dp, vertical = 2.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        "Reject",
                        color = IntUiColors.ErrorRed,
                        fontSize = 11.sp,
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(Color(0xFF3A2024))
                            .clickable { onReject() }
                            .padding(horizontal = 8.dp, vertical = 2.dp)
                    )
                }
            }
        }
        Text(diff.summary, color = IntUiColors.TextMuted, fontSize = 10.5.sp, modifier = Modifier.padding(top = 2.dp, bottom = 4.dp))

        val changedLines = diff.lines.filter { it.prefix != ' ' }.take(14)
        for (ln in changedLines) {
            val bg = if (ln.prefix == '+') Color(0xFF1C3322) else Color(0xFF3B2024)
            val fg = if (ln.prefix == '+') Color(0xFF81C784) else Color(0xFFE57373)
            Text(
                text = "${ln.prefix} ${ln.text}",
                color = fg,
                fontFamily = JetBrainsMono,
                fontSize = 10.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth().background(bg).padding(horizontal = 4.dp, vertical = 1.dp)
            )
        }
        if (adds + dels > 14) {
            Text("... ${adds + dels - 14} more changed lines ...", color = IntUiColors.TextMuted, fontSize = 10.sp)
        }
    }
}

@Composable
private fun ModeSegment(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxHeight()
            .background(if (selected) IntUiColors.AccentBlue else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label,
            color = if (selected) Color.White else IntUiColors.TextMuted,
            fontSize = 10.5.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            softWrap = false
        )
    }
}

@Composable
private fun HeaderTinyBtn(label: String, color: Color, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .height(24.dp)
            .clip(RoundedCornerShape(4.dp))
            .background(IntUiColors.EditorBg)
            .border(1.dp, IntUiColors.Border, RoundedCornerShape(4.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 7.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(label, color = color, fontSize = 10.5.sp, fontWeight = FontWeight.Medium, maxLines = 1, softWrap = false)
    }
}
