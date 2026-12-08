package com.pata.android.feature.today

import com.pata.android.core.contract.FakeVaultEngine
import com.pata.android.core.model.TaskStatus
import com.pata.android.core.model.TimelineItem
import com.pata.android.feature.tasks.MutableVaultEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.LocalDate

@OptIn(ExperimentalCoroutinesApi::class)
class TodayViewModelTest {
    @Before
    fun setUpMainDispatcher() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After
    fun resetMainDispatcher() {
        Dispatchers.resetMain()
    }

    @Test
    fun loadsPlanInSavedOrderAndMergesTimelineDescending() = runTest {
        val engine = FakeVaultEngine(seedSampleData = false)
        val date = LocalDate.now()
        val first = engine.createTask(title = "整理需求").getOrThrow()
        val second = engine.createTask(title = "写设计稿").getOrThrow()
        engine.updateDayPlanTaskIds(date, listOf(second.id, first.id)).getOrThrow()
        engine.appendDayActivity(date = date, body = "昨天补充了一条独立记录", tags = listOf("随记")).getOrThrow()
        engine.setTaskStatus(first.id, TaskStatus.DONE).getOrThrow()

        val viewModel = TodayViewModel(engine)
        viewModel.loadDate(date)

        val state = viewModel.uiState.value
        assertEquals(listOf(second.id, first.id), state.planTasks.map { it.id })
        assertTrue(state.timeline.any { it is TimelineItem.DayActivityItem })
        assertTrue(state.timeline.any { it is TimelineItem.TaskStatusChanged })
        val expectedOrder = state.timeline.sortedWith(
            compareByDescending<TimelineItem> { it.at }.thenBy { it.id }
        )
        assertEquals(expectedOrder.map { it.id }, state.timeline.map { it.id })
    }


    @Test
    fun loadsHistoricalPlanWithoutRewritingSavedOrder() = runTest {
        val engine = FakeVaultEngine(seedSampleData = false)
        val date = LocalDate.now().minusDays(3)
        val first = engine.createTask(title = "历史第一件事").getOrThrow()
        val second = engine.createTask(title = "历史第二件事").getOrThrow()
        engine.updateDayPlanTaskIds(date, listOf(second.id, first.id)).getOrThrow()

        val viewModel = TodayViewModel(engine)
        viewModel.loadDate(date)

        assertEquals(date, viewModel.uiState.value.dayPlan.date)
        assertEquals(listOf(second.id, first.id), viewModel.uiState.value.planTasks.map { it.id })
        assertEquals(listOf(second.id, first.id), engine.getDayPlan(date).taskIds)
    }

    @Test
    fun movesAndRemovesPlanTasksPersistently() = runTest {
        val engine = FakeVaultEngine(seedSampleData = false)
        val date = LocalDate.now()
        val first = engine.createTask(title = "第一件事").getOrThrow()
        val second = engine.createTask(title = "第二件事").getOrThrow()
        val third = engine.createTask(title = "第三件事").getOrThrow()
        engine.updateDayPlanTaskIds(date, listOf(first.id, second.id, third.id)).getOrThrow()
        val viewModel = TodayViewModel(engine)
        viewModel.loadDate(date)

        assertTrue(viewModel.movePlanTask(third.id, -1))
        assertEquals(
            listOf(first.id, third.id, second.id),
            engine.getDayPlan(date).taskIds
        )

        assertTrue(viewModel.removeTaskFromPlan(first.id))
        assertEquals(listOf(third.id, second.id), engine.getDayPlan(date).taskIds)
    }

    @Test
    fun quickCreatesTaskWithTrailingTagsAndAddsItToSelectedDate() = runTest {
        val engine = FakeVaultEngine(seedSampleData = false)
        val date = LocalDate.now().plusDays(1)
        val viewModel = TodayViewModel(engine)
        viewModel.loadDate(date)

        assertTrue(viewModel.createTaskAndAddToPlan("完成资源管理设计 #工作 #架构 #工作"))

        val task = engine.tasks.value.single()
        assertEquals("完成资源管理设计", task.title)
        assertEquals(listOf("工作", "架构"), task.tags)
        assertEquals(listOf(task.id), engine.getDayPlan(date).taskIds)
        assertEquals(null, task.due)
    }

    @Test
    fun keepsCreatedTaskIdAndRetriesWhenPlanWriteFails() = runTest {
        val engine = MutableVaultEngine(FakeVaultEngine(seedSampleData = false))
        val date = LocalDate.now()
        val viewModel = TodayViewModel(engine)
        viewModel.loadDate(date)
        engine.failDayPlanUpdates = true

        assertFalse(viewModel.createTaskAndAddToPlan("恢复计划写入 #工作"))
        val pendingId = viewModel.uiState.value.pendingUnplannedTaskId
        assertNotNull(pendingId)
        assertEquals(1, engine.tasks.value.size)

        engine.failDayPlanUpdates = false
        assertTrue(viewModel.retryAddPendingTask())
        assertEquals(listOf(pendingId), engine.getDayPlan(date).taskIds)
        assertEquals(1, engine.tasks.value.size)
    }

    @Test
    fun createsEditsAndDeletesIndependentDayActivityWithTagsAndScopedNoteRefs() = runTest {
        val engine = FakeVaultEngine(seedSampleData = false)
        val date = LocalDate.now().minusDays(2)
        val note = engine.createNote(title = "设计方案", body = "正文").getOrThrow()
        val viewModel = TodayViewModel(engine)
        viewModel.loadDate(date)

        val refs = mapOf("设计方案" to note.id)
        assertTrue(viewModel.submitDayActivity("研究 [[设计方案]] #设计", refs))
        val created = engine.getDayPlan(date).activities.single()
        assertEquals(date, created.at.toLocalDate())
        assertEquals("研究 [[设计方案]]", created.body)
        assertEquals(listOf("设计"), created.tags)
        assertEquals(refs, created.noteRefs)

        assertTrue(viewModel.updateActivity(created, "更新 [[设计方案]] #复盘", refs))
        val updated = engine.getDayPlan(date).activities.single()
        assertEquals("更新 [[设计方案]]", updated.body)
        assertEquals(listOf("复盘"), updated.tags)
        assertEquals(refs, updated.noteRefs)

        assertTrue(viewModel.deleteActivity(created.id))
        assertTrue(engine.getDayPlan(date).activities.isEmpty())
    }
}
