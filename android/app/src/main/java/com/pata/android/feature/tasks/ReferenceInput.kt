package com.pata.android.feature.tasks

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.InsertDriveFile
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.pata.android.core.contract.VaultEngine
import com.pata.android.core.model.EntityType
import com.pata.android.core.model.FileResource
import com.pata.android.core.model.LinkCandidate
import kotlinx.coroutines.launch

/**
 * Task / Activity 纯文本输入框：输入 `[[` 时锚定展示 Note + files/ 附件候选。
 * Note 候选插入 `[[名称]]` 并维护当前作用域 note_refs；File 候选插入标准相对 Markdown 链接。
 */
@Composable
fun ReferenceInputField(
    text: String,
    onTextChange: (String) -> Unit,
    noteRefs: Map<String, String>,
    onNoteRefsChange: (Map<String, String>) -> Unit,
    vaultEngine: VaultEngine,
    hostType: EntityType,
    hostId: String,
    placeholder: String,
    modifier: Modifier = Modifier,
    minLines: Int = 2,
    maxLines: Int = 6,
    enabled: Boolean = true
) {
    var fieldValue by remember {
        mutableStateOf(TextFieldValue(text = text, selection = TextRange(text.length)))
    }
    var candidates by remember { mutableStateOf<List<LinkCandidate>>(emptyList()) }
    var candidatesVisible by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(text) {
        if (text != fieldValue.text) {
            fieldValue = TextFieldValue(text = text, selection = TextRange(text.length))
        }
    }

    val completion = if (fieldValue.selection.collapsed) {
        findWikiCompletion(fieldValue.text, fieldValue.selection.min)
    } else {
        null
    }

    LaunchedEffect(completion?.start, completion?.end, completion?.query) {
        if (completion == null) {
            candidates = emptyList()
            candidatesVisible = false
        } else {
            candidates = try {
                vaultEngine.queryLinkCandidates(completion.query).take(8)
            } catch (_: Throwable) {
                emptyList()
            }
            candidatesVisible = true
        }
    }

    fun applyCandidate(candidate: LinkCandidate) {
        val activeCompletion = completion ?: return
        scope.launch {
            val insertion = when (candidate) {
                is LinkCandidate.NoteCandidate -> "[[${noteCandidateInsertName(candidate)}]]"
                is LinkCandidate.FileCandidate -> {
                    val resource = vaultEngine.files.value.firstOrNull { it.path == candidate.relativePath }
                        ?: FileResource(
                            path = candidate.relativePath,
                            name = candidate.displayName,
                            ext = candidate.ext,
                            size = 0L,
                            modTimeMillis = System.currentTimeMillis()
                        )
                    try {
                        vaultEngine.buildRelativeFileMarkdownLink(hostType, hostId, resource).getOrNull()
                    } catch (_: Throwable) {
                        null
                    } ?: "[${candidate.displayName}](../${candidate.relativePath})"
                }
            }
            val replaced = replaceWikiCompletion(fieldValue.text, activeCompletion, insertion)
            val updatedValue = TextFieldValue(replaced.text, selection = TextRange(replaced.cursor))
            fieldValue = updatedValue
            onTextChange(replaced.text)
            if (candidate is LinkCandidate.NoteCandidate) {
                val insertName = noteCandidateInsertName(candidate)
                onNoteRefsChange(pruneNoteRefs(replaced.text, noteRefs + (insertName to candidate.noteId)))
            } else {
                onNoteRefsChange(pruneNoteRefs(replaced.text, noteRefs))
            }
            candidates = emptyList()
            candidatesVisible = false
        }
    }

    Column(modifier = modifier) {
        OutlinedTextField(
            value = fieldValue,
            onValueChange = { newValue ->
                val previousText = fieldValue.text
                fieldValue = newValue
                if (newValue.text != previousText || newValue.text != text) {
                    onTextChange(newValue.text)
                    onNoteRefsChange(pruneNoteRefs(newValue.text, noteRefs))
                }
            },
            modifier = Modifier.fillMaxWidth(),
            placeholder = { Text(placeholder) },
            minLines = minLines,
            maxLines = maxLines,
            enabled = enabled,
            textStyle = MaterialTheme.typography.bodyLarge
        )

        if (candidatesVisible && completion != null) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp),
                shape = MaterialTheme.shapes.medium,
                tonalElevation = 3.dp,
                shadowElevation = 4.dp
            ) {
                if (candidates.isEmpty()) {
                    Text(
                        text = if (completion.query.isBlank()) "暂无可引用的笔记或附件" else "没有匹配「${completion.query}」的笔记或附件",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                    )
                } else {
                    LazyColumn(modifier = Modifier.heightIn(max = 232.dp)) {
                        items(candidates, key = {
                            when (it) {
                                is LinkCandidate.NoteCandidate -> "note-${it.noteId}"
                                is LinkCandidate.FileCandidate -> "file-${it.relativePath}"
                            }
                        }) { candidate ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { applyCandidate(candidate) }
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                val isNote = candidate is LinkCandidate.NoteCandidate
                                Icon(
                                    imageVector = if (isNote) Icons.Outlined.Description else Icons.AutoMirrored.Outlined.InsertDriveFile,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                    tint = if (isNote) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = candidate.displayName,
                                        style = MaterialTheme.typography.bodyMedium,
                                        maxLines = 1
                                    )
                                    Text(
                                        text = if (isNote) "笔记" else "附件 · ${candidate.relativePath.removePrefix("files/")}",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
