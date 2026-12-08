package com.pata.android.feature.tasks

import com.pata.android.core.contract.FakeVaultEngine
import com.pata.android.core.model.TaskStatus
import com.pata.android.core.model.TimelineItem
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class TaskInspectorViewModelTest {

    @Test
    fun savesDescriptionDueTagsAndScopedNoteRefs() = runTest {
        val engine = FakeVaultEngine(seedSampleData = false)
        val note = engine.createNote(title = "技术方案", body = "正文").getOrThrow()
        val task = engine.createTask(title = "实现同步", tags = listOf("Pata")).getOrThrow()
        val viewModel = TaskInspectorViewModel(task.id, engine) { LocalDate.of(2026, 12, 8) }
        viewModel.loadTask()

        viewModel.updateTitleDraft("实现 Vault 同步")
        viewModel.updateDescriptionDraft(
            "第一行\n参考 [[技术方案]]",
            mapOf("技术方案" to note.id)
        )
        viewModel.updateDueDraft("2026-12-31")
        viewModel.addTag("同步")

        assertTrue(viewModel.saveTask())

        val saved = engine.getTask(task.id)!!
        assertEquals("实现 Vault 同步", saved.title)
        assertEquals("第一行\n参考 [[技术方案]]", saved.description)
        assertEquals(mapOf("技术方案" to note.id), saved.noteRefs)
        assertEquals(LocalDate.of(2026, 12, 31), saved.due)
        assertEquals(listOf("Pata", "同步"), saved.tags)
        assertFalse(viewModel.uiState.value.isDirty)
        assertTrue(viewModel.uiState.value.timeline.first() is TimelineItem.TaskCreated)
    }

    @Test
    fun fileConflictKeepsLocalDraftUntilRetrySucceeds() = runTest {
        val engine = MutableVaultEngine(FakeVaultEngine(seedSampleData = false))
        val task = engine.createTask(title = "原始标题", description = "原始描述").getOrThrow()
        val viewModel = TaskInspectorViewModel(task.id, engine)
        viewModel.loadTask()

        engine.conflictOnTaskUpdate = true
        viewModel.updateTitleDraft("本地未保存标题")
        viewModel.updateDescriptionDraft("本地未保存描述")

        assertFalse(viewModel.saveTask())
        assertNotNull(viewModel.uiState.value.conflictError)
        assertTrue(viewModel.uiState.value.isDirty)
        assertEquals("本地未保存标题", viewModel.uiState.value.titleDraft)
        assertEquals("本地未保存描述", viewModel.uiState.value.descriptionDraft)
        assertEquals("原始标题", engine.getTask(task.id)?.title)

        engine.conflictOnTaskUpdate = false
        assertTrue(viewModel.saveTask())
        assertNull(viewModel.uiState.value.conflictError)
        assertEquals("本地未保存标题", engine.getTask(task.id)?.title)
        assertEquals("本地未保存描述", engine.getTask(task.id)?.description)
    }

    @Test
    fun createsEditsAndDeletesTaskActivityWithTrailingTagsAndNoteRefs() = runTest {
        val engine = FakeVaultEngine(seedSampleData = false)
        val note = engine.createNote(title = "架构设计", body = "正文").getOrThrow()
        val task = engine.createTask(title = "实现 Activity", tags = listOf("Pata")).getOrThrow()
        val viewModel = TaskInspectorViewModel(task.id, engine)
        viewModel.loadTask()
        val refs = mapOf("架构设计" to note.id)

        assertTrue(viewModel.submitTaskActivity("完成初稿，参考 [[架构设计]] #设计", refs))
        val created = engine.getTask(task.id)!!.activities.single()
        assertEquals("完成初稿，参考 [[架构设计]]", created.body)
        assertEquals(listOf("设计"), created.tags)
        assertEquals(refs, created.noteRefs)
        val activityItem = viewModel.uiState.value.timeline.filterIsInstance<TimelineItem.TaskActivityItem>().single()
        assertEquals(listOf("设计", "Pata"), activityItem.effectiveTags)

        assertTrue(viewModel.updateTaskActivity(created, "更新进展，参考 [[架构设计]] #复盘", refs))
        val updated = engine.getTask(task.id)!!.activities.single()
        assertEquals("更新进展，参考 [[架构设计]]", updated.body)
        assertEquals(listOf("复盘"), updated.tags)
        assertEquals(refs, updated.noteRefs)

        assertTrue(viewModel.deleteActivity(created.id))
        assertTrue(engine.getTask(task.id)!!.activities.isEmpty())
    }

    @Test
    fun toggleStatusPreservesUnsavedPropertyDraft() = runTest {
        val engine = FakeVaultEngine(seedSampleData = false)
        val task = engine.createTask(title = "保留草稿").getOrThrow()
        val viewModel = TaskInspectorViewModel(task.id, engine)
        viewModel.loadTask()
        viewModel.updateDescriptionDraft("尚未保存的描述")

        assertTrue(viewModel.toggleStatus())

        assertEquals(TaskStatus.DONE, engine.getTask(task.id)?.status)
        assertTrue(viewModel.uiState.value.isDirty)
        assertEquals("尚未保存的描述", viewModel.uiState.value.descriptionDraft)
    }

    @Test
    fun deleteTaskSurfacesFailedPlanCleanupAndRetryClearsIt() = runTest {
        val failedDate = LocalDate.of(2026, 12, 7)
        val engine = MutableVaultEngine(FakeVaultEngine(seedSampleData = false))
        val task = engine.createTask(title = "删除我").getOrThrow()
        engine.failedCleanupDates = mapOf(failedDate to "simulated write failure")
        val viewModel = TaskInspectorViewModel(task.id, engine) { failedDate }
        viewModel.loadTask()

        assertTrue(viewModel.deleteTask())
        assertTrue(viewModel.uiState.value.deleted)
        assertEquals(mapOf(failedDate to "simulated write failure"), viewModel.uiState.value.failedPlanCleanups)

        assertTrue(viewModel.retryFailedPlanCleanup())
        assertTrue(viewModel.uiState.value.failedPlanCleanups.isEmpty())
    }

    @Test
    fun invalidDueDoesNotOverwriteTask() = runTest {
        val engine = FakeVaultEngine(seedSampleData = false)
        val task = engine.createTask(title = "校验日期").getOrThrow()
        val viewModel = TaskInspectorViewModel(task.id, engine)
        viewModel.loadTask()
        viewModel.updateDueDraft("2026/12/31")

        assertFalse(viewModel.saveTask())
        assertNull(engine.getTask(task.id)?.due)
        assertTrue(viewModel.uiState.value.isDirty)
        assertEquals("截止日期需为 YYYY-MM-DD", viewModel.uiState.value.errorMessage)
    }
}
