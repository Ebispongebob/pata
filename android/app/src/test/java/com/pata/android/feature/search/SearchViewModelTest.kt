package com.pata.android.feature.search

import com.pata.android.core.contract.FakeVaultEngine
import com.pata.android.core.model.EntityType
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream

@OptIn(ExperimentalCoroutinesApi::class)
class SearchViewModelTest {

    @Test
    fun restoresLastSearchQueryAndRunsSearch() = runTest {
        val engine = FakeVaultEngine(seedSampleData = false)
        engine.createTask(title = "整理 Android 架构方案", tags = listOf("Pata"))
        val store = InMemorySearchQueryStore(initialQuery = "架构")
        val viewModel = SearchViewModel(
            vaultEngine = engine,
            queryStore = store,
            dispatcher = StandardTestDispatcher(testScheduler)
        )

        runCurrent()

        val state = viewModel.uiState.value
        assertEquals("架构", state.query)
        assertFalse(state.isRestoringQuery)
        assertEquals(1, state.visibleResults.size)
        assertEquals(EntityType.TASK, state.visibleResults.first().type)
    }

    @Test
    fun debouncedMixedSearchPersistsQueryAndFiltersByType() = runTest {
        val engine = FakeVaultEngine(seedSampleData = false)
        val note = engine.createNote(
            title = "架构设计笔记",
            body = "记录搜索架构。",
            tags = listOf("设计")
        ).getOrThrow()
        val task = engine.createTask(
            title = "实现全局架构搜索",
            description = "覆盖任务与笔记架构",
            tags = listOf("Pata")
        ).getOrThrow()
        engine.appendTaskActivity(
            taskId = task.id,
            body = "今天确认架构搜索范围",
            tags = listOf("搜索")
        ).getOrThrow()
        val draft = engine.createDraft("架构草稿：待整理的搜索想法").getOrThrow()
        val transcript = engine.createAudioTranscriptNote(
            title = "架构访谈逐字稿",
            audioVaultRelativePath = "files/architecture.mp3"
        ).getOrThrow()
        engine.importFile(
            fileName = "架构图.pdf",
            inputStream = ByteArrayInputStream(byteArrayOf(1, 2, 3))
        ).getOrThrow()

        val store = InMemorySearchQueryStore()
        val viewModel = SearchViewModel(
            vaultEngine = engine,
            queryStore = store,
            dispatcher = StandardTestDispatcher(testScheduler)
        )
        runCurrent()

        viewModel.onQueryChange("架构")
        runCurrent()
        assertTrue(store.writtenQueries.isEmpty())
        advanceTimeBy(249)
        runCurrent()
        assertTrue(store.writtenQueries.isEmpty())
        advanceTimeBy(1)
        runCurrent()

        var state = viewModel.uiState.value
        assertEquals("架构", store.writtenQueries.last())
        assertTrue(state.visibleResults.size >= 4)
        assertTrue(state.visibleResults.any { it.type == EntityType.TASK })
        assertTrue(state.visibleResults.any { it.type == EntityType.NOTE && it.id == note.id })
        assertTrue(state.visibleResults.any { it.type == EntityType.NOTE && it.id == draft.id && it.isDraft })
        assertTrue(state.visibleResults.any { it.type == EntityType.NOTE && it.id == transcript.id })
        assertTrue(state.visibleResults.any { it.type == EntityType.ACTIVITY })
        assertTrue(state.visibleResults.any { it.type == EntityType.FILE })

        viewModel.selectFilter(SearchTypeFilter.NOTE)
        state = viewModel.uiState.value
        assertEquals(3, state.visibleResults.size)
        assertTrue(state.visibleResults.all { it.type == EntityType.NOTE })

        viewModel.selectFilter(SearchTypeFilter.ACTIVITY)
        state = viewModel.uiState.value
        assertTrue(state.visibleResults.isNotEmpty())
        assertTrue(state.visibleResults.all { it.type == EntityType.ACTIVITY })

        viewModel.selectFilter(SearchTypeFilter.FILE)
        state = viewModel.uiState.value
        assertEquals(1, state.visibleResults.size)
        assertEquals("架构图.pdf", state.visibleResults.first().title)
    }

    @Test
    fun emptyAndNoMatchStatesAreExplicitAndClearResetsQuery() = runTest {
        val engine = FakeVaultEngine(seedSampleData = false)
        engine.createTask(title = "已有任务")
        val store = InMemorySearchQueryStore()
        val viewModel = SearchViewModel(
            vaultEngine = engine,
            queryStore = store,
            dispatcher = StandardTestDispatcher(testScheduler)
        )
        runCurrent()

        assertFalse(viewModel.uiState.value.hasQuery)
        assertTrue(viewModel.uiState.value.visibleResults.isEmpty())

        viewModel.onQueryChange("不存在的关键词")
        advanceUntilIdle()
        assertTrue(viewModel.uiState.value.hasNoMatches)

        viewModel.clearQuery()
        advanceUntilIdle()
        val cleared = viewModel.uiState.value
        assertEquals("", cleared.query)
        assertFalse(cleared.hasQuery)
        assertTrue(cleared.visibleResults.isEmpty())
        assertEquals("", store.writtenQueries.last())
    }
}

private class InMemorySearchQueryStore(
    initialQuery: String? = null
) : SearchQueryStore {
    private var storedQuery: String? = initialQuery
    val writtenQueries = mutableListOf<String>()

    override suspend fun readLastQuery(): String? = storedQuery

    override suspend fun writeLastQuery(query: String) {
        storedQuery = query
        writtenQueries.add(query)
    }
}
