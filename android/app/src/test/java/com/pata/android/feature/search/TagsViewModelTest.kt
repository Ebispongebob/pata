package com.pata.android.feature.search

import com.pata.android.core.contract.FakeVaultEngine
import com.pata.android.core.model.TimelineItem
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

@OptIn(ExperimentalCoroutinesApi::class)
class TagsViewModelTest {

    @Test
    fun overviewAggregatesCaseInsensitivelyAndPreservesFirstDisplayName() = runTest {
        val engine = FakeVaultEngine(seedSampleData = false)
        val task = engine.createTask(title = "同步协议", tags = listOf("Pata")).getOrThrow()
        engine.appendTaskActivity(taskId = task.id, body = "任务内记录", tags = listOf("设计"))
        engine.createNote(title = "协议笔记", tags = listOf("pata"))
        engine.appendDayActivity(date = LocalDate.now(), body = "独立记录", tags = listOf("PATA"))

        val viewModel = TagsViewModel(
            vaultEngine = engine,
            dispatcher = StandardTestDispatcher(testScheduler)
        )
        runCurrent()

        val state = viewModel.uiState.value
        val pata = state.tags.firstOrNull { it.name.equals("Pata", ignoreCase = true) }
        requireNotNull(pata)
        assertEquals("Pata", pata.name)
        assertEquals(1, pata.taskCount)
        assertEquals(1, pata.noteCount)
        assertEquals(2, pata.activityCount)
        assertEquals(4, pata.totalCount)
    }

    @Test
    fun selectingTagGroupsTasksNotesAndActivities() = runTest {
        val engine = FakeVaultEngine(seedSampleData = false)
        val task = engine.createTask(title = "同步协议", tags = listOf("Pata")).getOrThrow()
        engine.appendTaskActivity(taskId = task.id, body = "任务内记录", tags = listOf("设计"))
        engine.createNote(title = "协议笔记", tags = listOf("pata"))
        engine.appendDayActivity(date = LocalDate.now(), body = "独立记录", tags = listOf("PATA"))

        val viewModel = TagsViewModel(
            vaultEngine = engine,
            dispatcher = StandardTestDispatcher(testScheduler)
        )
        runCurrent()
        viewModel.selectTag("pata")
        runCurrent()

        val aggregate = viewModel.uiState.value.aggregate
        requireNotNull(aggregate)
        assertEquals(1, aggregate.tasks.size)
        assertEquals("同步协议", aggregate.tasks.first().title)
        assertEquals(1, aggregate.notes.size)
        assertEquals("协议笔记", aggregate.notes.first().title)
        assertEquals(2, aggregate.activities.size)
        assertTrue(aggregate.activities.any { it is TimelineItem.TaskActivityItem })
        assertTrue(aggregate.activities.any { it is TimelineItem.DayActivityItem })
    }

    @Test
    fun sortModesOrderByCountThenNameOrAlphabetically() = runTest {
        val engine = FakeVaultEngine(seedSampleData = false)
        engine.createTask(title = "任务一", tags = listOf("zeta"))
        engine.createTask(title = "任务二", tags = listOf("zeta"))
        engine.createNote(title = "笔记一", tags = listOf("alpha"))

        val viewModel = TagsViewModel(
            vaultEngine = engine,
            dispatcher = StandardTestDispatcher(testScheduler)
        )
        runCurrent()

        assertEquals(listOf("zeta", "alpha"), viewModel.uiState.value.tags.map { it.name })

        viewModel.setSortMode(TagSortMode.NAME)
        assertEquals(listOf("alpha", "zeta"), viewModel.uiState.value.tags.map { it.name })

        viewModel.setSortMode(TagSortMode.COUNT)
        assertEquals(listOf("zeta", "alpha"), viewModel.uiState.value.tags.map { it.name })
    }
}
