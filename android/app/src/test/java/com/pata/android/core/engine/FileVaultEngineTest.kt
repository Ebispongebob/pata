package com.pata.android.core.engine

import com.pata.android.core.model.Activity
import com.pata.android.core.model.EntityType
import com.pata.android.core.model.LinkCandidate
import com.pata.android.core.model.SOURCE_AGENT
import com.pata.android.core.model.TaskStatus
import com.pata.android.core.model.VaultException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.file.Files
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset

class FileVaultEngineTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun newVaultDir(): File = tempFolder.newFolder("vault-${System.nanoTime()}")

    @Test
    fun yamlUnknownFieldsAndAgentSourceRoundTripAndDoingNormalization() = runTest {
        val vaultDir = newVaultDir()
        val tasksDir = File(vaultDir, "tasks").apply { mkdirs() }
        val taskFile = File(tasksDir, "legacy_t-01legacy000000000000000001.md")
        taskFile.writeText(
            """
            ---
            type: task
            id: t-01legacy000000000000000001
            title: 历史任务
            description: 测试描述
            status: doing
            completed_at: null
            due: 2026-10-20
            tags:
              - Pata
            created_at: 2026-10-15T09:00:00+08:00
            created_by: agent
            updated_at: 2026-10-15T09:30:00+08:00
            custom_priority: 42
            custom_meta:
              owner: macos
              flags:
                - alpha
                - beta
            ---

            <!-- pata:activity
            id: a-01legacy000000000000000001
            at: 2026-10-15T10:30:00+08:00
            by: agent
            tags:
              - 设计
            custom_act_field: keep-me
            -->
            由 Agent 记录的进展
            <!-- /pata:activity -->
            """.trimIndent() + "\n"
        )

        val engine = FileVaultEngine()
        val health = engine.openVault(vaultDir.absolutePath).getOrThrow()
        assertFalse(health.hasIssues)

        val loaded = engine.getTask("t-01legacy000000000000000001")!!
        assertEquals(TaskStatus.TODO, loaded.status) // doing -> todo 规整
        assertEquals(SOURCE_AGENT, loaded.createdBy)
        assertTrue(loaded.extra.containsKey("custom_priority"))
        assertTrue(loaded.extra.containsKey("custom_meta"))
        assertEquals(1, loaded.activities.size)
        assertEquals(SOURCE_AGENT, loaded.activities[0].by)
        assertTrue(loaded.activities[0].extra.containsKey("custom_act_field"))

        // 重复设置为相同状态 TODO 不追加 status_events
        val sameStatus = engine.setTaskStatus(loaded.id, TaskStatus.TODO).getOrThrow()
        assertTrue(sameStatus.statusEvents.isEmpty())

        // 切换到 DONE 追加 1 条 completed 事件且 Android GUI 省略 by
        val doneTask = engine.setTaskStatus(loaded.id, TaskStatus.DONE).getOrThrow()
        assertEquals(TaskStatus.DONE, doneTask.status)
        assertNotNull(doneTask.completedAt)
        assertEquals(1, doneTask.statusEvents.size)
        assertNull(doneTask.statusEvents[0].by)
        assertEquals(SOURCE_AGENT, doneTask.createdBy) // 修改既有任务保留原 created_by

        // 重新扫描验证所有未知字段与原来源完整落盘保留
        engine.rescan().getOrThrow()
        val reloaded = engine.getTask(loaded.id)!!
        assertEquals(SOURCE_AGENT, reloaded.createdBy)
        assertEquals(SOURCE_AGENT, reloaded.activities[0].by)
        assertTrue(reloaded.extra["custom_priority"]?.contains("42") == true)
        assertTrue(reloaded.extra["custom_meta"]?.contains("macos") == true)
        assertTrue(reloaded.activities[0].extra["custom_act_field"]?.contains("keep-me") == true)
    }

    @Test
    fun activityMarkerEscapingSurvivesMultipleRoundTripsLosslessly() {
        val trickyBody = listOf(
            "普通文本",
            "<!-- pata:activity",
            "  <!-- pata:activity",
            "\\<!-- pata:activity",
            "\\\\  <!-- /pata:activity -->",
            "<!-- /pata:activity -->",
            "结束行"
        ).joinToString("\n")

        val original = Activity(
            id = "a-01escape000000000000000001",
            at = OffsetDateTime.of(2026, 10, 15, 14, 20, 0, 0, ZoneOffset.ofHours(8)),
            tags = listOf("转义"),
            body = trickyBody
        )

        var serialized = ActivityCodec.formatActivities(listOf(original))
        repeat(4) {
            val parsed = ActivityCodec.parseActivities(serialized, "test.md")
            assertEquals(1, parsed.size)
            assertEquals(trickyBody, parsed[0].body)
            assertEquals(original.tags, parsed[0].tags)
            serialized = ActivityCodec.formatActivities(parsed)
        }
    }

    @Test
    fun corruptedFilesAreIsolatedAndRejectStructuredWritesWithoutOverwriting() = runTest {
        val vaultDir = newVaultDir()
        File(vaultDir, "tasks").mkdirs()
        File(vaultDir, "plans").mkdirs()

        // 1. 损坏文件：非法 created_by
        val badSourceFile = File(vaultDir, "tasks/bad_source.md")
        badSourceFile.writeText(
            """
            ---
            type: task
            id: t-01badsrc000000000000000001
            title: 非法来源
            status: todo
            created_by: hacker
            created_at: 2026-10-15T09:00:00+08:00
            updated_at: 2026-10-15T09:00:00+08:00
            ---
            """.trimIndent() + "\n"
        )

        // 2. 损坏文件：未闭合 Activity 块的 DayPlan
        val badPlanDate = LocalDate.of(2026, 10, 15)
        val badPlanFile = File(vaultDir, "plans/2026-10-15.md")
        val originalBadPlanContent = """
            ---
            type: day_plan
            date: 2026-10-15
            task_ids: []
            ---

            <!-- pata:activity
            id: a-01unclosed000000000000001
            at: 2026-10-15T11:00:00+08:00
            -->
            缺少结束标记
        """.trimIndent() + "\n"
        badPlanFile.writeText(originalBadPlanContent)

        // 3. 损坏文件：同一文件内重复 Activity ID
        val dupActFile = File(vaultDir, "tasks/dup_act.md")
        dupActFile.writeText(
            """
            ---
            type: task
            id: t-01dupact000000000000000001
            title: 重复活动ID
            status: todo
            created_at: 2026-10-15T09:00:00+08:00
            updated_at: 2026-10-15T09:00:00+08:00
            ---

            <!-- pata:activity
            id: a-01same00000000000000000001
            at: 2026-10-15T10:00:00+08:00
            -->
            第一条
            <!-- /pata:activity -->

            <!-- pata:activity
            id: a-01same00000000000000000001
            at: 2026-10-15T11:00:00+08:00
            -->
            第二条
            <!-- /pata:activity -->
            """.trimIndent() + "\n"
        )

        val engine = FileVaultEngine()
        val health = engine.openVault(vaultDir.absolutePath).getOrThrow()
        assertTrue(health.hasIssues)
        assertEquals(3, health.parseErrors.size)

        // 尝试向损坏的 DayPlan 写入，必须拒绝且磁盘原文件不被覆盖
        val writeRes = engine.updateDayPlanTaskIds(badPlanDate, listOf("t-xxx"))
        assertTrue(writeRes.isFailure)
        assertTrue(writeRes.exceptionOrNull() is VaultException.ParseError)
        assertEquals(originalBadPlanContent, badPlanFile.readText())

        // 其他健康文件正常可用
        val healthyTask = engine.createTask(title = "正常任务").getOrThrow()
        assertNotNull(engine.getTask(healthyTask.id))
    }

    @Test
    fun externalModificationTriggersFileConflictWithoutOverwriting() = runTest {
        val vaultDir = newVaultDir()
        val engine = FileVaultEngine()
        engine.openVault(vaultDir.absolutePath).getOrThrow()

        val note = engine.createNote(title = "并发笔记", body = "初始内容").getOrThrow()
        val noteFile = File(note.baseline!!.path)

        // 模拟外部编辑器修改磁盘文件
        val externalContent = noteFile.readText().replace("初始内容", "外部已修改的内容")
        noteFile.writeText(externalContent)

        val updateRes = engine.updateNote(
            noteId = note.id,
            title = "并发笔记",
            body = "客户端旧草稿",
            tags = emptyList()
        )
        assertTrue(updateRes.isFailure)
        assertTrue(updateRes.exceptionOrNull() is VaultException.FileConflict)
        // 外部内容绝不被覆盖
        assertEquals(externalContent, noteFile.readText())
    }

    @Test
    fun deleteTaskCleansDayPlanTaskIdsPreservesActivitiesAndReportsFailedCleanups() = runTest {
        val vaultDir = newVaultDir()
        val engine = FileVaultEngine()
        engine.openVault(vaultDir.absolutePath).getOrThrow()

        val day1 = LocalDate.of(2026, 10, 15)
        val day2 = LocalDate.of(2026, 10, 16)
        val task = engine.createTask(title = "待删除任务", planDate = day1).getOrThrow()
        engine.updateDayPlanTaskIds(day2, listOf(task.id)).getOrThrow()
        val independentAct = engine.appendDayActivity(day1, "保留独立记录", tags = listOf("随记")).getOrThrow()

        // 制造 day2 的外部并发冲突，使 day2 清理失败并回报 failedPlanCleanups
        val day2File = File(vaultDir, "plans/2026-10-16.md")
        day2File.writeText(day2File.readText() + "\n")

        val deleteResult = engine.deleteTask(task.id).getOrThrow()
        assertEquals(task.id, deleteResult.deletedTaskId)
        assertEquals(listOf(day1), deleteResult.cleanedPlanDates)
        assertTrue(deleteResult.failedPlanCleanups.containsKey(day2))

        // day1 的 task_ids 已清理，独立 Activity 完好保留
        val plan1 = engine.getDayPlan(day1)
        assertTrue(plan1.taskIds.isEmpty())
        assertEquals(1, plan1.activities.size)
        assertEquals(independentAct.id, plan1.activities[0].id)

        // 重扫后可通过 repairDanglingDayPlanRefs 幂等修复 day2 悬空引用
        val healthAfter = engine.rescan().getOrThrow()
        assertTrue(healthAfter.danglingRefs.any { it.targetId == task.id })
        val repaired = engine.repairDanglingDayPlanRefs().getOrThrow()
        assertEquals(1, repaired)
        assertTrue(engine.getDayPlan(day2).taskIds.isEmpty())
    }

    @Test
    fun boundNoteRefNeverFallsBackWhenDeletedAndBacklinksDeduplicate() = runTest {
        val vaultDir = newVaultDir()
        val engine = FileVaultEngine()
        engine.openVault(vaultDir.absolutePath).getOrThrow()

        val target = engine.createNote(title = "架构文档", body = "主体内容").getOrThrow()
        val targetRelName = File(target.baseline!!.path).name

        // 另一篇 Note 通过标准 Markdown 相对链接引用 target，同时包含代码块与图片干扰项
        val refNote = engine.createNote(
            title = "总览",
            body = """
                参考 [架构文档](./$targetRelName)。
                忽略行内代码 `[忽略](./$targetRelName)` 和图片 ![img](./$targetRelName) 以及 [外链](https://example.com)。
                ```
                [代码块内忽略](./$targetRelName)
                ```
            """.trimIndent()
        ).getOrThrow()

        // Task 通过 note_ids、description 和多条 Activity 多次引用同一 target，被引用来源必须去重为 1 条 Task
        val task = engine.createTask(
            title = "实现引擎",
            description = "详见 [[架构文档]]",
            noteIds = listOf(target.id),
            noteRefs = mapOf("架构文档" to target.id)
        ).getOrThrow()
        engine.appendTaskActivity(
            taskId = task.id,
            body = "再次参考 [[架构文档]]",
            noteRefs = mapOf("架构文档" to target.id)
        ).getOrThrow()

        val backlinks = engine.getNoteBacklinks(target.id)
        assertEquals(2, backlinks.size)
        assertTrue(backlinks.any { it.type == EntityType.NOTE && it.id == refNote.id })
        assertTrue(backlinks.any { it.type == EntityType.TASK && it.id == task.id })

        // 删除 target 并创建同名新笔记：已绑定 note_refs 必须返回 null，严禁同名接管
        engine.deleteNote(target.id).getOrThrow()
        val sameTitleNewNote = engine.createNote(title = "架构文档", body = "同名新笔记").getOrThrow()

        assertNull(engine.resolveNoteRef("架构文档", task.noteRefs))
        // 未绑定时可唯一匹配同名正式笔记
        assertEquals(sameTitleNewNote.id, engine.resolveNoteRef("架构文档", emptyMap())?.id)
    }

    @Test
    fun tagsInheritanceCaseInsensitiveAndGlobalSearch() = runTest {
        val vaultDir = newVaultDir()
        val engine = FileVaultEngine()
        engine.openVault(vaultDir.absolutePath).getOrThrow()

        val task = engine.createTask(title = "同步方案", tags = listOf("Pata")).getOrThrow()
        engine.appendTaskActivity(task.id, "对齐 YAML 协议", tags = listOf("Design")).getOrThrow()
        engine.appendDayActivity(LocalDate.of(2026, 10, 15), "独立日志", tags = listOf("pata", "Daily")).getOrThrow()
        engine.createNote(title = "设计笔记", body = "包含关键检索词 AlphaBeta", tags = listOf("PATA")).getOrThrow()
        val draft = engine.createDraft("草稿正文包含 AlphaBeta").getOrThrow()
        engine.importFile("AlphaBeta报告.pdf", ByteArrayInputStream("pdf".toByteArray())).getOrThrow()

        val overview = engine.getTagOverview()
        val pataSummary = overview.first { it.key == "pata" }
        assertEquals("Pata", pataSummary.name) // 保留首次展示写法
        assertEquals(1, pataSummary.taskCount)
        assertEquals(1, pataSummary.noteCount)
        assertEquals(2, pataSummary.activityCount) // Task Activity 继承 Pata + Today Activity 自带 pata

        val byTag = engine.listByTag("PATA")
        assertEquals(1, byTag.tasks.size)
        assertEquals(1, byTag.notes.size)
        assertEquals(2, byTag.activities.size)

        // 全局搜索覆盖 Note + 草稿 + File 文件名
        val searchResults = engine.searchAll("alphabeta")
        assertTrue(searchResults.any { it.type == EntityType.NOTE && !it.isDraft })
        assertTrue(searchResults.any { it.type == EntityType.NOTE && it.isDraft && it.id == draft.id })
        assertTrue(searchResults.any { it.type == EntityType.FILE && it.title == "AlphaBeta报告.pdf" })
    }

    @Test
    fun draftPromotesInPlacePreservingPathBodyAndTrailingWhitespace() = runTest {
        val vaultDir = newVaultDir()
        val engine = FileVaultEngine()
        engine.openVault(vaultDir.absolutePath).getOrThrow()

        val bodyWithTrailingSpaces = "第一行\n第二行带末尾空格   \n\n"
        val draft = engine.createDraft(bodyWithTrailingSpaces).getOrThrow()
        val originalPath = draft.baseline!!.path

        assertTrue(draft.draft)
        assertTrue(engine.queryLinkCandidates("").isEmpty())

        // 重扫验证草稿正文末尾空白无损保留
        engine.rescan().getOrThrow()
        assertEquals(bodyWithTrailingSpaces, engine.getNote(draft.id)!!.body)

        val promoted = engine.promoteDraftToNote(
            noteId = draft.id,
            title = "正式标题",
            tags = listOf("复盘"),
            notebook = "工作"
        ).getOrThrow()

        assertFalse(promoted.draft)
        assertEquals(draft.id, promoted.id)
        assertEquals(originalPath, promoted.baseline!!.path) // 原地转正不改路径
        assertEquals(draft.createdAt, promoted.createdAt)
        assertEquals(bodyWithTrailingSpaces, promoted.body)

        // 转正后进入 [[ 候选
        val candidates = engine.queryLinkCandidates("正式")
        assertEquals(1, candidates.size)
        assertTrue(candidates[0] is LinkCandidate.NoteCandidate)

        // 不可重复转正
        assertTrue(engine.promoteDraftToNote(promoted.id, "再转一次").isFailure)
    }

    @Test
    fun readOnlyTranscriptProtectsBodyWhileAllowingMetadataAndTranscriptReplacement() = runTest {
        val vaultDir = newVaultDir()
        val engine = FileVaultEngine()
        engine.openVault(vaultDir.absolutePath).getOrThrow()

        val mp3 = engine.importFile("meeting.mp3", ByteArrayInputStream(byteArrayOf(1, 2, 3))).getOrThrow()
        val transcriptNote = engine.createAudioTranscriptNote(
            title = "周会录音",
            audioVaultRelativePath = mp3.path
        ).getOrThrow()
        assertTrue(transcriptNote.isReadOnlyTranscript)

        val written = engine.writeTranscriptBody(
            noteId = transcriptNote.id,
            transcriptBody = "[00:00:01.000](#t=00:00:01.000) 说话人 1\n\n开会了。"
        ).getOrThrow()

        // 尝试修改正文必须抛出 ReadOnlyTranscript
        val tamperRes = engine.updateNote(
            noteId = transcriptNote.id,
            title = "新标题",
            body = "试图篡改正文",
            tags = listOf("会议")
        )
        assertTrue(tamperRes.isFailure)
        assertTrue(tamperRes.exceptionOrNull() is VaultException.ReadOnlyTranscript)

        // 保持正文不变，允许修改标题与标签
        val metaRes = engine.updateNote(
            noteId = transcriptNote.id,
            title = "技术周会",
            body = written.body,
            tags = listOf("会议")
        ).getOrThrow()
        assertEquals("技术周会", metaRes.title)
        assertEquals(listOf("会议"), metaRes.tags)
        assertEquals(written.body, metaRes.body)

        // 普通 Note 即使含 MP3 链接也保持可编辑
        val normalNote = engine.createNote(title = "普通笔记", body = "[录音](../files/meeting.mp3)").getOrThrow()
        assertFalse(normalNote.isReadOnlyTranscript)
        val editedNormal = engine.updateNote(normalNote.id, "普通笔记", "已编辑正文", emptyList()).getOrThrow()
        assertEquals("已编辑正文", editedNormal.body)
    }

    @Test
    fun pathEscapeAndSymlinkEscapeAreBlockedAndImportDeduplicatesNames() = runTest {
        val vaultDir = newVaultDir()
        val outsideFile = tempFolder.newFile("secret.txt").apply { writeText("outside") }

        val engine = FileVaultEngine()
        engine.openVault(vaultDir.absolutePath).getOrThrow()

        // 阻止 ../ 越界
        val escapeResult = runCatching {
            FileSafety.safeResolveVaultPath(vaultDir, "../secret.txt")
        }
        assertTrue(escapeResult.exceptionOrNull() is VaultException.PathEscape)

        // 阻止符号链接逃逸
        val symlinkPath = File(vaultDir, "files/escape_link.txt").toPath()
        Files.createSymbolicLink(symlinkPath, outsideFile.toPath())
        val symlinkResult = runCatching {
            FileSafety.safeResolveVaultPath(vaultDir, "files/escape_link.txt")
        }
        assertTrue(symlinkResult.exceptionOrNull() is VaultException.PathEscape)

        // importFile 拒绝路径分隔符并支持同名安全去重
        assertTrue(engine.importFile("../evil.pdf", ByteArrayInputStream("x".toByteArray())).isFailure)
        val first = engine.importFile("晋升 答辩(终版).pdf", ByteArrayInputStream("v1".toByteArray())).getOrThrow()
        val second = engine.importFile("晋升 答辩(终版).pdf", ByteArrayInputStream("v2".toByteArray())).getOrThrow()
        assertEquals("files/晋升 答辩(终版).pdf", first.path)
        assertEquals("files/晋升 答辩(终版)-1.pdf", second.path)

        // 生成标准 Markdown 相对链接并正确 URL 转义空格与括号
        val note = engine.createNote(title = "答辩笔记").getOrThrow()
        val mdLink = engine.buildRelativeFileMarkdownLink(EntityType.NOTE, note.id, first).getOrThrow()
        assertEquals("[晋升 答辩(终版).pdf](../files/晋升%20答辩%28终版%29.pdf)", mdLink)
    }

    @Test
    fun notebooksPersistInCatalogAndRenameDeleteWithoutMovingNoteFiles() = runTest {
        val vaultDir = newVaultDir()
        val engine = FileVaultEngine()
        engine.openVault(vaultDir.absolutePath).getOrThrow()

        assertTrue(engine.createNotebook("全部笔记").isFailure) // 保留名拒绝
        assertTrue(engine.createNotebook("工作/子目录").isFailure) // 禁止路径分隔符

        engine.createNotebook("研究").getOrThrow()
        val note = engine.createNote(title = "调研", notebook = "研究").getOrThrow()
        val originalPath = note.baseline!!.path

        engine.renameNotebook("研究", "深度研究").getOrThrow()
        val renamedNote = engine.getNote(note.id)!!
        assertEquals("深度研究", renamedNote.notebook)
        assertEquals(originalPath, renamedNote.baseline!!.path)

        engine.deleteNotebook("深度研究").getOrThrow()
        val uncategorized = engine.getNote(note.id)!!
        assertNull(uncategorized.notebook)
        assertEquals(originalPath, uncategorized.baseline!!.path)
        assertTrue(File(vaultDir, ".pata/notebooks.json").exists())
    }
}
