package com.pata.android.feature.tasks

import com.pata.android.core.contract.FakeVaultEngine
import com.pata.android.core.model.TaskStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.LocalDate

@OptIn(ExperimentalCoroutinesApi::class)
class TasksViewModelTest {
    private val fixedToday: LocalDate = LocalDate.of(2026, 12, 8)

    @Before
    fun setUpMainDispatcher() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After
    fun resetMainDispatcher() {
        Dispatchers.resetMain()
    }

    @Test
    fun quickCreatesTaskUsingTrailingTagsOnly() = runTest {
        val engine = FakeVaultEngine(seedSampleData = false)
        val viewModel = TasksViewModel(engine) { fixedToday }

        assertTrue(viewModel.createQuickTask("研究 C# 接口 #技术 #Pata #pata"))

        val task = engine.tasks.value.single()
        assertEquals("研究 C# 接口", task.title)
        assertEquals(listOf("技术", "Pata"), task.tags)
        assertTrue(viewModel.uiState.value.visibleTasks.any { it.id == task.id })
    }


    @Test
    fun quickCreateRejectsInputContainingOnlyTags() = runTest {
        val engine = FakeVaultEngine(seedSampleData = false)
        val viewModel = TasksViewModel(engine) { fixedToday }

        assertFalse(viewModel.createQuickTask("#工作 #架构"))
        assertTrue(engine.tasks.value.isEmpty())
    }

    @Test
    fun filtersByStatusTagAndDueState() = runTest {
        val engine = FakeVaultEngine(seedSampleData = false)
        val dueToday = engine.createTask(title = "今日截止", due = fixedToday, tags = listOf("工作")).getOrThrow()
        val overdue = engine.createTask(title = "已经逾期", due = fixedToday.minusDays(1), tags = listOf("工作")).getOrThrow()
        val noDue = engine.createTask(title = "无到期", tags = listOf("个人")).getOrThrow()
        val done = engine.createTask(title = "已完成", due = fixedToday.minusDays(2), tags = listOf("工作")).getOrThrow()
        engine.setTaskStatus(done.id, TaskStatus.DONE).getOrThrow()

        val viewModel = TasksViewModel(engine) { fixedToday }
        viewModel.refresh()
        assertEquals(4, viewModel.uiState.value.visibleTasks.size)

        viewModel.setStatusFilter(TaskListStatusFilter.TODO)
        assertEquals(setOf(dueToday.id, overdue.id, noDue.id), viewModel.uiState.value.visibleTasks.map { it.id }.toSet())

        viewModel.setStatusFilter(TaskListStatusFilter.DONE)
        assertEquals(listOf(done.id), viewModel.uiState.value.visibleTasks.map { it.id })

        viewModel.setStatusFilter(TaskListStatusFilter.ALL)
        viewModel.setDueFilter(TaskDueFilter.TODAY)
        assertEquals(listOf(dueToday.id), viewModel.uiState.value.visibleTasks.map { it.id })

        viewModel.setDueFilter(TaskDueFilter.OVERDUE)
        assertEquals(listOf(overdue.id), viewModel.uiState.value.visibleTasks.map { it.id })

        viewModel.setDueFilter(TaskDueFilter.NO_DUE)
        assertEquals(listOf(noDue.id), viewModel.uiState.value.visibleTasks.map { it.id })

        viewModel.setDueFilter(TaskDueFilter.ALL)
        viewModel.setSelectedTag("个人")
        assertEquals(listOf(noDue.id), viewModel.uiState.value.visibleTasks.map { it.id })
    }

    @Test
    fun togglesCompletionAndTodayMembership() = runTest {
        val engine = FakeVaultEngine(seedSampleData = false)
        val task = engine.createTask(title = "切换状态").getOrThrow()
        val viewModel = TasksViewModel(engine) { fixedToday }
        viewModel.refresh()

        assertTrue(viewModel.toggleTaskInToday(task.id))
        assertTrue(engine.getDayPlan(fixedToday).taskIds.contains(task.id))
        assertTrue(viewModel.uiState.value.todayPlanTaskIds.contains(task.id))

        assertTrue(viewModel.toggleTaskCompletion(task.id))
        assertEquals(TaskStatus.DONE, engine.getTask(task.id)?.status)

        assertTrue(viewModel.toggleTaskInToday(task.id))
        assertFalse(engine.getDayPlan(fixedToday).taskIds.contains(task.id))
        assertFalse(viewModel.uiState.value.todayPlanTaskIds.contains(task.id))
    }
}
