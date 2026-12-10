package com.sakib.mymoviehouse.viewmodel

import com.sakib.mymoviehouse.data.model.AddonScanStatus
import com.sakib.mymoviehouse.data.model.Episode
import com.sakib.mymoviehouse.data.model.Meta
import com.sakib.mymoviehouse.data.model.Season
import com.sakib.mymoviehouse.data.model.Stream
import com.sakib.mymoviehouse.data.model.SubtitleTrack
import com.sakib.mymoviehouse.data.model.Video
import com.sakib.mymoviehouse.data.repository.HomeRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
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
class DetailViewModelSeriesFlowTest {

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private class FakeHomeRepository(
        private val metaByKey: Map<String, Meta>,
        private val seasonEpisodesByKey: Map<Pair<String, Int>, List<Episode>> = emptyMap(),
        private val delayByStreamId: Map<String, Long> = emptyMap(),
        private val streamsById: Map<String, List<Stream>> = emptyMap(),
    ) : HomeRepository() {

        val fetchMetaCalls = mutableListOf<Pair<String, String>>()
        val streamRequestIds = mutableListOf<String>()
        val cancelledStreamRequestIds = mutableListOf<String>()

        override suspend fun fetchMeta(type: String, id: String): Meta {
            fetchMetaCalls.add(type to id)
            return metaByKey["$type:$id"] ?: metaByKey[id]
                ?: Meta(id = id, type = type, name = "Test Title")
        }

        override suspend fun fetchMetaProgressive(
            type: String,
            id: String,
            forceRefresh: Boolean,
            onPartial: suspend (Meta) -> Unit,
        ): Meta {
            val loaded = fetchMeta(type, id)
            onPartial(loaded)
            return loaded
        }

        override suspend fun fetchSimilar(type: String, id: String): List<Meta> = emptyList()

        override suspend fun fetchSeasonEpisodes(
            id: String,
            seasonNumber: Int,
            imdbId: String?,
        ): List<Episode> = seasonEpisodesByKey[id to seasonNumber].orEmpty()

        override suspend fun fetchSubtitles(
            type: String,
            id: String,
            meta: Meta?,
        ): List<SubtitleTrack> = emptyList()

        override suspend fun fetchStreamsStreaming(
            type: String,
            id: String,
            meta: Meta?,
            onStreamsBatch: (suspend (List<Stream>) -> Unit)?,
            onAddonStatus: suspend (AddonScanStatus) -> Unit,
        ): List<Stream> {
            streamRequestIds.add(id)
            val delayMs = delayByStreamId[id] ?: 0L
            if (delayMs > 0L) {
                try {
                    delay(delayMs)
                } catch (ce: CancellationException) {
                    cancelledStreamRequestIds.add(id)
                    throw ce
                }
            }
            val list = streamsById[id].orEmpty()
            onAddonStatus(
                AddonScanStatus(
                    id = "torrentio",
                    name = "Torrentio",
                    status = if (list.isNotEmpty()) "ok" else "empty",
                    count = list.size,
                )
            )
            if (list.isNotEmpty()) {
                onStreamsBatch?.invoke(list)
            }
            return list
        }
    }

    private fun sampleSeriesMeta(): Meta = Meta(
        id = "tt100",
        imdbId = "tt100",
        type = "series",
        name = "Sample Series",
        seasons = listOf(
            Season(seasonNumber = 0, name = "Specials", episodeCount = 1),
            Season(seasonNumber = 1, name = "Season 1", episodeCount = 2),
            Season(seasonNumber = 2, name = "Season 2", episodeCount = 1),
        ),
        videos = listOf(
            Video(id = "tt100:1:1", season = 1, episode = 1, title = "Pilot"),
            Video(id = "kitsu:99:2", season = 1, episode = 2, title = "Second Step"),
            Video(id = "tt100:2:1", season = 2, episode = 1, title = "Season Two Premiere"),
            Video(id = "tt100:0:1", season = 0, episode = 1, title = "Holiday Special"),
        ),
    )

    private fun sampleStream(url: String): Stream = Stream(
        url = url,
        rawUrl = url,
        name = "Torrentio 1080p",
        title = "Sample.1080p.WEB-DL.mkv",
        quality = "1080p",
        size = "1.2 GB",
        addonId = "torrentio",
        addonName = "Torrentio",
    )

    @Test
    fun `series open loads seasons cleanly and sends zero stream requests`() = runTest(testDispatcher) {
        val repo = FakeHomeRepository(
            metaByKey = mapOf("series:tt100" to sampleSeriesMeta()),
        )
        val vm = DetailViewModel(repo)

        vm.load("series", "tt100", isDataSaver = true)
        advanceUntilIdle()

        val state = vm.uiState.value
        assertEquals(1, repo.fetchMetaCalls.size)
        assertTrue(repo.streamRequestIds.isEmpty())
        assertNull(state.selectedSeason)
        assertNull(state.selectedEpisodeId)
        assertTrue(state.episodes.isEmpty())
        assertTrue(state.streams.isEmpty())
        assertFalse(state.isStreamsLoading)
    }

    @Test
    fun `selecting season shows episodes without triggering stream requests`() = runTest(testDispatcher) {
        val repo = FakeHomeRepository(
            metaByKey = mapOf("series:tt100" to sampleSeriesMeta()),
        )
        val vm = DetailViewModel(repo)

        vm.load("series", "tt100", isDataSaver = true)
        advanceUntilIdle()

        vm.selectSeason(1)
        advanceUntilIdle()

        val state = vm.uiState.value
        assertEquals(1, state.selectedSeason)
        assertEquals(listOf(1, 2), state.episodes.map { it.episodeNumber })
        assertNull(state.selectedEpisodeId)
        assertTrue(state.streams.isEmpty())
        assertFalse(state.isStreamsLoading)
        assertTrue(repo.streamRequestIds.isEmpty())
    }

    @Test
    fun `selecting episode requests streams using exact meta Video id`() = runTest(testDispatcher) {
        val ep2Stream = sampleStream("https://cdn.example.com/ep2.mkv")
        val repo = FakeHomeRepository(
            metaByKey = mapOf("series:tt100" to sampleSeriesMeta()),
            streamsById = mapOf("kitsu:99:2" to listOf(ep2Stream)),
        )
        val vm = DetailViewModel(repo)

        vm.load("series", "tt100", isDataSaver = true)
        advanceUntilIdle()
        vm.selectSeason(1)
        advanceUntilIdle()

        val ep2 = vm.uiState.value.episodes.first { it.episodeNumber == 2 }
        vm.selectEpisode(ep2)
        advanceUntilIdle()

        val state = vm.uiState.value
        assertEquals(listOf("kitsu:99:2"), repo.streamRequestIds)
        assertEquals("kitsu:99:2", state.selectedEpisodeId)
        assertEquals(1, state.streams.size)
        assertEquals("https://cdn.example.com/ep2.mkv", state.streams.first().playableUrl)
        assertFalse(state.isStreamsLoading)
    }

    @Test
    fun `changing season clears selected episode and resources`() = runTest(testDispatcher) {
        val ep2Stream = sampleStream("https://cdn.example.com/ep2.mkv")
        val repo = FakeHomeRepository(
            metaByKey = mapOf("series:tt100" to sampleSeriesMeta()),
            streamsById = mapOf("kitsu:99:2" to listOf(ep2Stream)),
        )
        val vm = DetailViewModel(repo)

        vm.load("series", "tt100", isDataSaver = true)
        advanceUntilIdle()
        vm.selectSeason(1)
        advanceUntilIdle()
        vm.selectEpisode(vm.uiState.value.episodes.first { it.episodeNumber == 2 })
        advanceUntilIdle()
        assertEquals(1, vm.uiState.value.streams.size)

        vm.selectSeason(2)
        advanceUntilIdle()

        val state = vm.uiState.value
        assertEquals(2, state.selectedSeason)
        assertNull(state.selectedEpisodeId)
        assertNull(state.selectedEpisodeLabel)
        assertTrue(state.streams.isEmpty())
        assertNull(state.selectedStreamUrl)
        assertTrue(state.addonStatuses.isEmpty())
        assertFalse(state.isStreamsLoading)
        assertEquals(listOf("tt100:2:1"), state.episodes.map { it.id })
        assertEquals(1, repo.streamRequestIds.size)
    }

    @Test
    fun `changing episode cancels previous slow stream request and loads new episode`() = runTest(testDispatcher) {
        val repo = FakeHomeRepository(
            metaByKey = mapOf("series:tt100" to sampleSeriesMeta()),
            delayByStreamId = mapOf("tt100:1:1" to 5_000L),
            streamsById = mapOf(
                "tt100:1:1" to listOf(sampleStream("https://cdn.example.com/ep1.mkv")),
                "kitsu:99:2" to listOf(sampleStream("https://cdn.example.com/ep2.mkv")),
            ),
        )
        val vm = DetailViewModel(repo)

        vm.load("series", "tt100", isDataSaver = true)
        advanceUntilIdle()
        vm.selectSeason(1)
        advanceUntilIdle()

        val ep1 = vm.uiState.value.episodes.first { it.episodeNumber == 1 }
        val ep2 = vm.uiState.value.episodes.first { it.episodeNumber == 2 }

        vm.selectEpisode(ep1)
        runCurrent()
        assertTrue(vm.uiState.value.isStreamsLoading)

        vm.selectEpisode(ep2)
        advanceUntilIdle()

        val state = vm.uiState.value
        assertTrue(repo.cancelledStreamRequestIds.contains("tt100:1:1"))
        assertEquals("kitsu:99:2", state.selectedEpisodeId)
        assertEquals(listOf("https://cdn.example.com/ep2.mkv"), state.streams.map { it.playableUrl })
        assertFalse(state.isStreamsLoading)
    }

    @Test
    fun `movie open still loads streams immediately`() = runTest(testDispatcher) {
        val movieMeta = Meta(id = "tt200", imdbId = "tt200", type = "movie", name = "Sample Movie")
        val movieStream = sampleStream("https://cdn.example.com/movie.mkv")
        val repo = FakeHomeRepository(
            metaByKey = mapOf("movie:tt200" to movieMeta),
            streamsById = mapOf("tt200" to listOf(movieStream)),
        )
        val vm = DetailViewModel(repo)

        vm.load("movie", "tt200", isDataSaver = true)
        advanceUntilIdle()

        val state = vm.uiState.value
        assertEquals(listOf("tt200"), repo.streamRequestIds)
        assertEquals(1, state.streams.size)
        assertEquals("https://cdn.example.com/movie.mkv", state.streams.first().playableUrl)
        assertFalse(state.isStreamsLoading)
    }

    @Test
    fun `selecting season with partial local episodes upgrades via repository`() = runTest(testDispatcher) {
        val partialMeta = Meta(
            id = "tt5753856",
            imdbId = "tt5753856",
            type = "series",
            name = "Dark",
            seasons = listOf(
                Season(seasonNumber = 1, name = "Season 1", episodeCount = 3),
            ),
            videos = listOf(
                Video(id = "tt5753856:1:1", season = 1, episode = 1, title = "Secrets"),
            ),
        )
        val fullSeason1 = listOf(
            Episode(id = "tt5753856:1:1", episodeNumber = 1, seasonNumber = 1, name = "Secrets"),
            Episode(id = "tt5753856:1:2", episodeNumber = 2, seasonNumber = 1, name = "Lies"),
            Episode(id = "tt5753856:1:3", episodeNumber = 3, seasonNumber = 1, name = "Past and Present"),
        )
        val repo = FakeHomeRepository(
            metaByKey = mapOf("series:tt5753856" to partialMeta),
            seasonEpisodesByKey = mapOf(("tt5753856" to 1) to fullSeason1),
        )
        val vm = DetailViewModel(repo)

        vm.load("series", "tt5753856", isDataSaver = true)
        advanceUntilIdle()

        vm.selectSeason(1)
        advanceUntilIdle()

        val state = vm.uiState.value
        assertEquals(1, state.selectedSeason)
        assertEquals(listOf(1, 2, 3), state.episodes.map { it.episodeNumber })
        assertFalse(state.isEpisodesLoading)
    }

    @Test
    fun `meta with blank title and missing poster preserves initialPreview title and image`() = runTest(testDispatcher) {
        val sparseAddonMeta = Meta(
            id = "custom_1",
            type = "movie",
            name = "",
            title = null,
            poster = null,
        )
        val preview = Meta(
            id = "custom_1",
            type = "movie",
            originalName = "Dark: Special",
            image = "https://cdn.example.com/dark_poster.jpg",
        )
        val repo = FakeHomeRepository(
            metaByKey = mapOf("movie:custom_1" to sparseAddonMeta),
        )
        val vm = DetailViewModel(repo)

        vm.load("movie", "custom_1", initialPreview = preview, isDataSaver = true)
        advanceUntilIdle()

        val meta = vm.uiState.value.meta
        assertEquals("Dark: Special", meta?.displayTitle)
        assertEquals("https://cdn.example.com/dark_poster.jpg", meta?.bestPoster)
    }

    @Test
    fun `selecting season when no episodes load sets visible episodesError`() = runTest(testDispatcher) {
        val emptyEpisodesSeries = Meta(
            id = "tt5753856",
            imdbId = "tt5753856",
            type = "series",
            name = "Dark",
            seasons = listOf(Season(seasonNumber = 1, name = "Season 1", episodeCount = 10)),
            videos = emptyList(),
        )
        val repo = FakeHomeRepository(
            metaByKey = mapOf("series:tt5753856" to emptyEpisodesSeries),
        )
        val vm = DetailViewModel(repo)

        vm.load("series", "tt5753856", isDataSaver = true)
        advanceUntilIdle()

        vm.selectSeason(1)
        advanceUntilIdle()

        val state = vm.uiState.value
        assertEquals(1, state.selectedSeason)
        assertTrue(state.episodes.isEmpty())
        assertFalse(state.isEpisodesLoading)
        assertTrue(!state.episodesError.isNullOrBlank())
    }

    @Test
    fun `trailer resolves from addon meta trailers without TMDB and sets paused or playing`() = runTest(testDispatcher) {
        val metaWithTrailer = Meta(
            id = "tt300",
            imdbId = "tt300",
            type = "movie",
            name = "Inception",
            trailers = listOf(com.sakib.mymoviehouse.data.model.TrailerSource(source = "Yo9LWa0Y-6g", type = "Trailer")),
        )
        val repo = FakeHomeRepository(metaByKey = mapOf("movie:tt300" to metaWithTrailer))
        val vm = DetailViewModel(repo)

        vm.load("movie", "tt300", isDataSaver = true)
        advanceUntilIdle()
        vm.openAndPlayTrailerSection()
        advanceUntilIdle()

        val state = vm.uiState.value
        assertFalse(state.isTrailerLoading)
        assertEquals("Yo9LWa0Y-6g", state.trailerYtId)
        assertTrue(state.isTrailerPlaying)
    }

    @Test
    fun `trailer request on untitled meta immediately resets loading and reports unavailable`() = runTest(testDispatcher) {
        val blankMeta = Meta(id = "custom_blank", type = "movie", name = "")
        val repo = FakeHomeRepository(metaByKey = mapOf("movie:custom_blank" to blankMeta))
        val vm = DetailViewModel(repo)

        vm.load("movie", "custom_blank", isDataSaver = true)
        advanceUntilIdle()
        vm.openAndPlayTrailerSection()
        advanceUntilIdle()

        val state = vm.uiState.value
        assertFalse(state.isTrailerLoading)
        assertFalse(state.isTrailerPlaying)
        assertEquals("Trailer not available", state.trailerPlayerState)
    }
}
