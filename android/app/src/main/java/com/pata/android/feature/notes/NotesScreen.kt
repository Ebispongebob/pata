package com.pata.android.feature.notes

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.pata.android.core.contract.AsrEngine
import com.pata.android.core.contract.AudioPlayer
import com.pata.android.core.contract.SettingsStore
import com.pata.android.core.contract.VaultEngine

/**
 * Notes 主视图占位实现（归后续 feature-notes 战线完善，覆盖草稿/正式笔记/单层笔记本/逐字稿只读与播放）。
 */
@Composable
fun NotesScreen(
    vaultEngine: VaultEngine,
    asrEngine: AsrEngine,
    audioPlayer: AudioPlayer,
    settingsStore: SettingsStore,
    selectedNoteId: String?,
    onSelectNote: (String?) -> Unit,
    onOpenTaskInspector: (String) -> Unit,
    onOpenSettingsForAsrKey: () -> Unit,
    onShowMessage: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val notes by vaultEngine.notes.collectAsState()
    val drafts = notes.filter { it.draft }
    val formalNotes = notes.filter { !it.draft }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = "Notes",
            style = MaterialTheme.typography.headlineSmall
        )
        Text(
            text = "草稿 ${drafts.size} 篇 · 正式笔记 ${formalNotes.size} 篇（占位视图）",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        notes.forEach { note ->
            Card(
                onClick = { onSelectNote(note.id) },
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    val heading = if (note.draft) {
                        "[草稿] ${note.body.lineSequence().firstOrNull().orEmpty().take(36)}"
                    } else {
                        note.title
                    }
                    Text(text = heading, style = MaterialTheme.typography.titleMedium)
                    if (note.isReadOnlyTranscript) {
                        Text(
                            text = "语音逐字稿（只读正文）",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }
        }
    }
}
