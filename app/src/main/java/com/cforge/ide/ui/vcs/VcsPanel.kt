package com.cforge.ide.ui.vcs

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cforge.ide.core.*
import com.cforge.ide.ui.theme.IntUiColors
import com.cforge.ide.ui.theme.JetBrainsMono

private enum class VcsSubTab(val label: String) {
    CHANGES("Changes"),
    LOG("Log"),
    BRANCHES("Branches"),
    HISTORY("Local History")
}

@Composable
fun VcsPanel(
    vcs: VcsManager,
    activeFileName: String?,
    refreshTick: Int,
    onRefreshFiles: () -> Unit,
    onRestoreFileContent: (fileName: String, content: String) -> Unit,
    onStatusMessage: (String) -> Unit
) {
    var subTab by remember { mutableStateOf(VcsSubTab.CHANGES) }
    var localTick by remember { mutableIntStateOf(0) }
    var commitMsg by remember { mutableStateOf("") }
    var newBranchName by remember { mutableStateOf("") }
    var selectedDiffFile by remember { mutableStateOf<String?>(null) }

    val statusItems = remember(vcs, refreshTick, localTick) { vcs.status() }
    val commits = remember(vcs, refreshTick, localTick) { vcs.listCommits() }
    val currentBranch = remember(vcs, refreshTick, localTick) { vcs.currentBranch() }
    val branches = remember(vcs, refreshTick, localTick) { vcs.listBranches() }
    val historyList = remember(vcs, activeFileName, refreshTick, localTick) {
        if (activeFileName != null) vcs.listLocalHistory(activeFileName) else emptyList()
    }

    Column(modifier = Modifier.fillMaxSize().background(IntUiColors.EditorBg)) {
        // Sub-tab bar + branch badge
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(28.dp)
                .background(IntUiColors.PanelBg)
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "⎇ $currentBranch",
                color = IntUiColors.AccentBlue,
                fontFamily = JetBrainsMono,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(end = 8.dp)
            )
            for (t in VcsSubTab.entries) {
                val sel = subTab == t
                val badge = if (t == VcsSubTab.CHANGES && statusItems.isNotEmpty()) " (${statusItems.size})" else ""
                Box(
                    modifier = Modifier
                        .padding(end = 5.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(if (sel) IntUiColors.SelectionBg else Color.Transparent)
                        .clickable { subTab = t }
                        .padding(horizontal = 7.dp, vertical = 2.dp)
                ) {
                    Text("${t.label}$badge", color = if (sel) IntUiColors.TextBright else IntUiColors.TextMuted, fontSize = 11.sp)
                }
            }
        }
        HorizontalDivider(color = IntUiColors.Divider, thickness = 1.dp)

        when (subTab) {
            VcsSubTab.CHANGES -> {
                Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    LazyColumn(modifier = Modifier.weight(1f).fillMaxHeight().padding(6.dp)) {
                        if (statusItems.isEmpty()) {
                            item {
                                Text("Working tree clean (no uncommitted changes).", color = IntUiColors.TextMuted, fontSize = 11.5.sp, modifier = Modifier.padding(6.dp))
                            }
                        } else {
                            items(statusItems) { item ->
                                val col = when (item.status) {
                                    "A" -> IntUiColors.RunGreen
                                    "D" -> IntUiColors.ErrorRed
                                    else -> IntUiColors.AccentBlue
                                }
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(if (selectedDiffFile == item.fileName) IntUiColors.SelectionBg else Color.Transparent)
                                        .clickable { selectedDiffFile = if (selectedDiffFile == item.fileName) null else item.fileName }
                                        .padding(horizontal = 6.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(item.status, color = col, fontFamily = JetBrainsMono, fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(18.dp))
                                    Text(item.fileName, color = IntUiColors.TextBright, fontFamily = JetBrainsMono, fontSize = 11.5.sp, modifier = Modifier.weight(1f))
                                    if (item.status == "M") {
                                        Text(
                                            "Rollback",
                                            color = IntUiColors.ErrorRed,
                                            fontSize = 10.5.sp,
                                            modifier = Modifier.clickable {
                                                val restored = vcs.rollbackFile(item.fileName)
                                                if (restored != null) {
                                                    onRestoreFileContent(item.fileName, restored)
                                                    localTick++
                                                    onStatusMessage("Rolled back ${item.fileName} to HEAD")
                                                }
                                            }.padding(horizontal = 4.dp)
                                        )
                                    }
                                }
                                if (selectedDiffFile == item.fileName) {
                                    val diffs = vcs.diffFile(item.fileName).filter { it.prefix != ' ' }.take(12)
                                    Column(modifier = Modifier.fillMaxWidth().padding(start = 16.dp, bottom = 4.dp)) {
                                        for (d in diffs) {
                                            val bg = if (d.prefix == '+') Color(0xFF1C3322) else Color(0xFF3B2024)
                                            val fg = if (d.prefix == '+') Color(0xFF81C784) else Color(0xFFE57373)
                                            Text("${d.prefix} ${d.text}", color = fg, fontFamily = JetBrainsMono, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.fillMaxWidth().background(bg).padding(horizontal = 4.dp))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                HorizontalDivider(color = IntUiColors.Divider, thickness = 1.dp)
                Row(
                    modifier = Modifier.fillMaxWidth().height(34.dp).background(IntUiColors.PanelBg).padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    BasicTextField(
                        value = commitMsg,
                        onValueChange = { commitMsg = it },
                        singleLine = true,
                        textStyle = TextStyle(color = IntUiColors.TextBright, fontFamily = JetBrainsMono, fontSize = 11.5.sp),
                        cursorBrush = SolidColor(IntUiColors.AccentBlue),
                        modifier = Modifier.weight(1f),
                        decorationBox = { inner ->
                            if (commitMsg.isEmpty()) Text("Commit message...", color = IntUiColors.TextMuted, fontSize = 11.5.sp)
                            inner()
                        }
                    )
                    Text(
                        "Commit",
                        color = IntUiColors.RunGreen,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.clickable {
                            val res = vcs.commit(commitMsg)
                            res.onSuccess { c ->
                                commitMsg = ""
                                selectedDiffFile = null
                                localTick++
                                onStatusMessage("Committed [${c.hash}] on ${c.branch}")
                            }.onFailure { e -> onStatusMessage(e.message ?: "Commit failed") }
                        }.padding(horizontal = 6.dp)
                    )
                }
            }

            VcsSubTab.LOG -> {
                LazyColumn(modifier = Modifier.fillMaxSize().padding(8.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    if (commits.isEmpty()) {
                        item { Text("No commits yet. Commit changes in the Changes tab.", color = IntUiColors.TextMuted, fontSize = 11.5.sp) }
                    } else {
                        items(commits) { c ->
                            Row(
                                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp)).background(IntUiColors.PanelBg).padding(7.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(c.hash, color = IntUiColors.WarnYellow, fontFamily = JetBrainsMono, fontSize = 11.sp, modifier = Modifier.width(64.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(c.message, color = IntUiColors.TextBright, fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text("${c.branch} • ${c.fileCount} files • ${vcs.formatTime(c.timestamp)}", color = IntUiColors.TextMuted, fontSize = 10.sp)
                                }
                            }
                        }
                    }
                }
            }

            VcsSubTab.BRANCHES -> {
                Column(modifier = Modifier.fillMaxSize().padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier.weight(1f).height(28.dp).clip(RoundedCornerShape(4.dp)).background(IntUiColors.PanelBg).border(1.dp, Color(0xFF4E5157), RoundedCornerShape(4.dp)).padding(horizontal = 8.dp),
                            contentAlignment = Alignment.CenterStart
                        ) {
                            BasicTextField(
                                value = newBranchName,
                                onValueChange = { newBranchName = it },
                                singleLine = true,
                                textStyle = TextStyle(color = IntUiColors.TextBright, fontFamily = JetBrainsMono, fontSize = 11.5.sp),
                                cursorBrush = SolidColor(IntUiColors.AccentBlue),
                                modifier = Modifier.fillMaxWidth(),
                                decorationBox = { inner ->
                                    if (newBranchName.isEmpty()) Text("New branch name...", color = IntUiColors.TextMuted, fontSize = 11.sp)
                                    inner()
                                }
                            )
                        }
                        Spacer(Modifier.width(6.dp))
                        Text(
                            "+ Create",
                            color = IntUiColors.AccentBlue,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.clickable {
                                if (vcs.createBranch(newBranchName)) {
                                    onStatusMessage("Switched to new branch '$newBranchName'")
                                    newBranchName = ""
                                    localTick++
                                }
                            }.padding(horizontal = 6.dp)
                        )
                    }
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        items(branches) { b ->
                            val isCur = b == currentBranch
                            Row(
                                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp)).background(if (isCur) IntUiColors.SelectionBg else IntUiColors.PanelBg).clickable {
                                    if (!isCur && vcs.switchBranch(b)) {
                                        onRefreshFiles()
                                        localTick++
                                        onStatusMessage("Switched branch -> $b")
                                    }
                                }.padding(horizontal = 8.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(if (isCur) "● $b (active)" else "○ $b", color = if (isCur) IntUiColors.TextBright else IntUiColors.TextPrimary, fontFamily = JetBrainsMono, fontSize = 11.5.sp)
                            }
                        }
                    }
                }
            }

            VcsSubTab.HISTORY -> {
                LazyColumn(modifier = Modifier.fillMaxSize().padding(8.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    if (historyList.isEmpty()) {
                        item {
                            Text(
                                "Local History for ${activeFileName ?: "(no file)"} is empty. Snapshots are recorded automatically on Save & AI Diff Apply.",
                                color = IntUiColors.TextMuted,
                                fontSize = 11.5.sp
                            )
                        }
                    } else {
                        items(historyList) { snap ->
                            Row(
                                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp)).background(IntUiColors.PanelBg).padding(horizontal = 8.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("${snap.reason} • ${vcs.formatTime(snap.timestamp)}", color = IntUiColors.TextBright, fontSize = 11.5.sp)
                                    Text("${snap.content.length} chars", color = IntUiColors.TextMuted, fontFamily = JetBrainsMono, fontSize = 10.sp)
                                }
                                Text(
                                    "Restore",
                                    color = IntUiColors.AccentBlue,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.clickable {
                                        onRestoreFileContent(snap.fileName, snap.content)
                                        onStatusMessage("Restored ${snap.fileName} from Local History")
                                    }.padding(horizontal = 6.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
