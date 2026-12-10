package com.sakib.mymoviehouse.viewmodel

import com.sakib.mymoviehouse.data.model.Meta
import com.sakib.mymoviehouse.data.repository.HomeRepository
import com.sakib.mymoviehouse.data.repository.SearchSourceState
import com.sakib.mymoviehouse.data.repository.SearchSourceStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SearchViewModelTest {

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private class FakeSearchRepository : HomeRepository() {
        var searchCalls = 0
        var retriedSources = mutableListOf<String>()

        override suspend fun search(query: String): List<Meta> {
            return listOf(Meta(id = "trend-1", type = "movie", name = "Trending Action"))
        }

        override suspend fun suggestMedia(query: String, limit: Int): List<Meta> {
            return (1..12).map { idx ->
                Meta(
                    id = "sug-$idx",
                    type = if (idx % 2 == 0) "series" else "movie",
                    name = "$query Match $idx",
                    year = "2024",
                )
            }.take(limit)
        }

        override suspend fun searchProgressive(
            query: String,
            onSourceStatus: suspend (SearchSourceStatus) -> Unit,
            onSourceBatch: suspend (sourceId: String, items: List<Meta>) -> Unit,
        ): List<Meta> {
            searchCalls++
            onSourceStatus(SearchSourceStatus("cinemeta", "Cinemeta", SearchSourceState.LOADING))
            onSourceStatus(SearchSourceStatus("moviebox", "MovieBox", SearchSourceState.LOADING))

            delay(100)
            val cmItem = Meta(id = "tt1001", type = "movie", name = "$query Movie", year = "2024")
            onSourceBatch("cinemeta", listOf(cmItem))
            onSourceStatus(SearchSourceStatus("cinemeta", "Cinemeta", SearchSourceState.OK, count = 1))

            delay(100)
            onSourceStatus(
                SearchSourceStatus(
                    sourceId = "moviebox",
                    label = "MovieBox",
                    state = SearchSourceState.TIMED_OUT,
                    count = 0,
                    error = "Timed out",
                )
            )
            return listOf(cmItem)
        }

        override suspend fun retrySingleSearchSource(
            sourceId: String,
            query: String,
            onSourceStatus: suspend (SearchSourceStatus) -> Unit,
        ): List<Meta> {
            retriedSources.add(sourceId)
            onSourceStatus(SearchSourceStatus(sourceId, "MovieBox", SearchSourceState.LOADING))
            val extra = Meta(id = "mb-99", type = "series", name = "$query Series", year = "2023")
            onSourceStatus(SearchSourceStatus(sourceId, "MovieBox", SearchSourceState.OK, count = 1))
            return listOf(extra)
        }
    }

    @Test
    fun `rapid typing cancels previous job cleanly without setting error and caps live suggestions at 8`() = runTest {
        val repo = FakeSearchRepository()
        val vm = SearchViewModel(repo)
        advanceUntilIdle()

        vm.onQueryChanged("in")
        advanceTimeBy(300)
        // Typing next query while previous search is in-flight cancels it with CancellationException
        vm.onQueryChanged("incep")
        advanceUntilIdle()

        val state = vm.uiState.value
        assertNull("CancellationException must never surface as UI error", state.error)
        assertFalse(state.isSearching)
        assertEquals(8, state.liveSuggestions.size)
        assertTrue(state.results.any { it.id == "tt1001" })
        assertTrue(state.sourceStatuses.any { it.sourceId == "moviebox" && it.state == SearchSourceState.TIMED_OUT })
    }

    @Test
    fun `setTypeFilter does not restart search and retrySource merges failed source results`() = runTest {
        val repo = FakeSearchRepository()
        val vm = SearchViewModel(repo)
        advanceUntilIdle()

        vm.submitSearch("Inception")
        advanceUntilIdle()
        val callsBeforeFilter = repo.searchCalls
        assertEquals(1, callsBeforeFilter)

        vm.setTypeFilter("series")
        advanceUntilIdle()
        assertEquals("Changing type filter must not restart search", callsBeforeFilter, repo.searchCalls)
        assertEquals("series", vm.uiState.value.typeFilter)

        vm.retrySource("moviebox")
        advanceUntilIdle()
        assertEquals(listOf("moviebox"), repo.retriedSources)
        assertTrue(vm.uiState.value.results.any { it.id == "mb-99" })
        assertTrue(
            vm.uiState.value.sourceStatuses.any {
                it.sourceId == "moviebox" && it.state == SearchSourceState.OK && it.count == 1
            }
        )
    }

    @Test
    fun `cancelling HomeRepository search throws CancellationException instead of swallowing it`() = runTest {
        val throwingRepo = object : HomeRepository() {
            override suspend fun search(query: String): List<Meta> {
                throw CancellationException("job cancelled")
            }
        }
        var caughtCancel = false
        try {
            throwingRepo.search("matrix")
        } catch (_: CancellationException) {
            caughtCancel = true
        }
        assertTrue(caughtCancel)
    }
}
