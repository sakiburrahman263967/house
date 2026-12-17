package com.sakib.mymoviehouse.viewmodel

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.sakib.mymoviehouse.data.local.PrefsStore
import com.sakib.mymoviehouse.data.model.AddonScanStatus
import com.sakib.mymoviehouse.data.model.AzNudePageDetail
import com.sakib.mymoviehouse.data.model.AzNudeVideoClip
import com.sakib.mymoviehouse.data.model.CastMember
import com.sakib.mymoviehouse.data.model.Episode
import com.sakib.mymoviehouse.data.model.Meta
import com.sakib.mymoviehouse.data.model.PersonCreditsResponse
import com.sakib.mymoviehouse.data.model.PersonInfo
import com.sakib.mymoviehouse.data.model.SubtitleTrack
import com.sakib.mymoviehouse.data.model.TrailerSource
import com.sakib.mymoviehouse.data.model.mergeCastLists
import com.sakib.mymoviehouse.data.remote.ApiErrorParser
import com.sakib.mymoviehouse.data.remote.HttpClients
import com.sakib.mymoviehouse.data.remote.ResolvedStream
import com.sakib.mymoviehouse.data.remote.ResolvedTrailer
import com.sakib.mymoviehouse.data.remote.StreamUrlResolver
import com.sakib.mymoviehouse.data.remote.YouTubioClient
import com.sakib.mymoviehouse.data.repository.HomeRepository
import com.sakib.mymoviehouse.download.BatchPlanner
import com.sakib.mymoviehouse.download.DownloadEngine
import com.sakib.mymoviehouse.download.DownloadManager
import com.sakib.mymoviehouse.download.EpisodeFetchInfo
import com.sakib.mymoviehouse.download.SaveLocationType
import com.sakib.mymoviehouse.download.SizeRangeReducer
import com.sakib.mymoviehouse.util.AppLogger
import com.sakib.mymoviehouse.util.NetworkUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean

data class DetailUiState(
    val meta: Meta? = null,
    val isMetaLoading: Boolean = true,
    val metaError: String? = null,
    val isSavedInWatchlist: Boolean = false,
    val selectedSeason: Int? = null,
    val episodes: List<Episode> = emptyList(),
    val isEpisodesLoading: Boolean = false,
    val episodesError: String? = null,
    val selectedEpisodeId: String? = null,
    val selectedEpisodeLabel: String? = null,
    val streams: List<ResolvedStream> = emptyList(),
    val selectedStreamUrl: String? = null,
    val isResourcesBoxExpanded: Boolean = true,
    val addonStatuses: List<AddonScanStatus> = emptyList(),
    val selectedAddonFilterId: String? = null,
    val showAddonFilterModal: Boolean = false,
    val showAllStreams: Boolean = true,
    val subtitles: List<SubtitleTrack> = emptyList(),
    val selectedSubtitle: SubtitleTrack? = null,
    val isStreamsLoading: Boolean = false,
    val streamsError: String? = null,
    val similar: List<Meta> = emptyList(),
    val selectedActor: CastMember? = null,
    val actorCredits: PersonCreditsResponse? = null,
    val isActorLoading: Boolean = false,
    val azNudeDetail: AzNudePageDetail? = null,
    val isAzNudeLoading: Boolean = false,
    val resolvingClipId: String? = null,
    val azClipError: String? = null,
    // Dedicated Trailer Card State (on-demand only; never autoplays hero top on load)
    val isTrailerSectionOpen: Boolean = false,
    val userRequestedTrailerPlay: Boolean = false,
    val trailerYtId: String? = null,
    val trailerTitle: String? = null,
    val trailerDirectUrl: String? = null,
    val trailerDirectHeaders: Map<String, String> = emptyMap(),
    val isTrailerLoading: Boolean = false,
    val isTrailerMuted: Boolean = PrefsStore.isTrailerSoundMuted(),
    val isTrailerPlaying: Boolean = false,
    val hasTrailerEnded: Boolean = false,
    val trailerReloadNonce: Int = 0,
    // Trailer Debug Telemetry & Fallback
    val trailerManifestStatus: String = "idle",
    val trailerSearchCount: Int = 0,
    val trailerStreamResult: String = "idle",
    val trailerPlayerState: String = "idle",
    val lastTrailerErrorCode: Int? = null,
    val trailerFallbackUrl: String? = null,
) {
    val filteredStreams: List<ResolvedStream>
        get() {
            val base = if (selectedAddonFilterId.isNullOrBlank()) {
                streams
            } else {
                streams.filter {
                    it.addonId.equals(selectedAddonFilterId, true) ||
                        it.addonLabel.contains(selectedAddonFilterId, true)
                }
            }
            return if (showAllStreams) base else base.take(10)
        }

    val totalFilteredCount: Int
        get() = if (selectedAddonFilterId.isNullOrBlank()) {
            streams.size
        } else {
            streams.count {
                it.addonId.equals(selectedAddonFilterId, true) ||
                    it.addonLabel.contains(selectedAddonFilterId, true)
            }
        }
}

class DetailViewModel(private val repository: HomeRepository = HomeRepository()) : ViewModel() {

    private val _uiState = MutableStateFlow(DetailUiState())
    val uiState: StateFlow<DetailUiState> = _uiState.asStateFlow()

    val trailerDebugEnabled: StateFlow<Boolean> = PrefsStore.trailerDebugEnabled

    private var currentType: String = "movie"
    private var currentId: String = ""
    private var trailerJob: Job? = null
    private var lastTrailerQueryKey: String? = null
    private var lastTrailerTitleKey: String? = null
    private var backupTrailers: List<ResolvedTrailer> = emptyList()
    private var bestFallbackTrailerUrl: String? = null
    private var triedYouTubioFallback: Boolean = false
    private val failedTrailerYtIds = mutableSetOf<String>()
    private var streamsJob: Job? = null
    private var episodesJob: Job? = null
    private var seasonPrefetchJob: Job? = null
    private var castEnrichJob: Job? = null
    private var allowTrailerAutoplay: Boolean = true

    fun load(
        type: String,
        id: String,
        initialPreview: Meta? = null,
        isDataSaver: Boolean = false,
    ) {
        if (currentType == type && currentId == id && _uiState.value.meta != null) return
        currentType = type
        currentId = id
        trailerJob?.cancel()
        lastTrailerQueryKey = null
        lastTrailerTitleKey = null
        backupTrailers = emptyList()
        bestFallbackTrailerUrl = null
        triedYouTubioFallback = false
        failedTrailerYtIds.clear()
        streamsJob?.cancel()
        episodesJob?.cancel()
        castEnrichJob?.cancel()
        allowTrailerAutoplay = !isDataSaver && PrefsStore.isAutoplayTrailers()

        val normPreview = initialPreview?.withNormalizedFallbackFields()
        repository.rememberPreviewMeta(id, normPreview)
        val isAzNude = id.startsWith("cs:aznude:")
        val isInitSeries = type.equals("series", true) || type.equals("tv", true)
        _uiState.value = DetailUiState(
            meta = normPreview,
            isMetaLoading = true,
            isSavedInWatchlist = PrefsStore.isInWatchlist(id),
            isStreamsLoading = !isInitSeries,
            isAzNudeLoading = isAzNude,
            isTrailerMuted = PrefsStore.isTrailerSoundMuted(),
            isTrailerSectionOpen = false,
            userRequestedTrailerPlay = false,
            isTrailerPlaying = false,
            isResourcesBoxExpanded = true,
        )

        viewModelScope.launch {
            val similarDeferred = async {
                runCatching { repository.fetchSimilar(type, id) }.getOrDefault(emptyList())
            }
            val azNudeDeferred = async {
                if (isAzNude) runCatching { repository.fetchAzNudeDetail(id) }.getOrNull() else null
            }

            val firstPartialDelivered = AtomicBoolean(false)
            val movieStreamsStarted = AtomicBoolean(false)

            var fetchError: String? = null
            val loadedMeta = try {
                repository.fetchMetaProgressive(type, id, forceRefresh = false) { partialMeta ->
                    withContext(Dispatchers.Main.immediate) {
                        val mergedPartial = mergeMetaWithPreview(partialMeta, normPreview)
                        val resolvedPartialType = mergedPartial.type.ifBlank { type }
                        currentType = resolvedPartialType
                        val isSeriesNow = resolvedPartialType.equals("series", true) ||
                            resolvedPartialType.equals("tv", true)
                        firstPartialDelivered.compareAndSet(false, true)
                        _uiState.value = _uiState.value.copy(
                            meta = mergedPartial,
                            isMetaLoading = false,
                            metaError = null,
                            isSavedInWatchlist = PrefsStore.isInWatchlist(mergedPartial.id.ifBlank { id }),
                            isStreamsLoading = if (isSeriesNow) false else _uiState.value.isStreamsLoading,
                        )
                        if (!isSeriesNow && movieStreamsStarted.compareAndSet(false, true)) {
                            loadStreams(resolvedPartialType, mergedPartial.id.ifBlank { id }, label = null)
                        }
                        if (_uiState.value.isTrailerSectionOpen &&
                            _uiState.value.userRequestedTrailerPlay &&
                            _uiState.value.trailerYtId.isNullOrBlank() &&
                            _uiState.value.trailerDirectUrl.isNullOrBlank() &&
                            trailerJob?.isActive != true &&
                            mergedPartial.validTitleOrNull != null
                        ) {
                            scheduleTrailerFetch(
                                title = mergedPartial.displayTitle,
                                year = mergedPartial.displayYear,
                                seasonNumber = if (isSeriesNow) (_uiState.value.selectedSeason ?: 1) else null,
                                forceIfUnresolved = true,
                                userTriggered = true,
                            )
                        }
                    }
                }
            } catch (e: Exception) {
                fetchError = ApiErrorParser.format(e, "Metadata error")
                normPreview
            }

            val similarItems = similarDeferred.await()
            val azDetail = azNudeDeferred.await()

            if (loadedMeta == null) {
                val trailerPendingNoTitle = _uiState.value.isTrailerSectionOpen &&
                    _uiState.value.isTrailerLoading &&
                    _uiState.value.meta?.validTitleOrNull == null
                _uiState.value = _uiState.value.copy(
                    isMetaLoading = false,
                    metaError = fetchError ?: "Details not found for this title.",
                    similar = similarItems,
                    azNudeDetail = azDetail,
                    isAzNudeLoading = false,
                    isTrailerLoading = if (trailerPendingNoTitle) false else _uiState.value.isTrailerLoading,
                    trailerPlayerState = if (trailerPendingNoTitle) "Trailer not available" else _uiState.value.trailerPlayerState,
                )
                return@launch
            }

            val mergedLoadedMeta = mergeMetaWithPreview(loadedMeta, normPreview)
            val resolvedType = mergedLoadedMeta.type.ifBlank { type }
            currentType = resolvedType
            val isSeriesLoaded = resolvedType.equals("series", true) || resolvedType.equals("tv", true)

            _uiState.value = _uiState.value.copy(
                meta = mergedLoadedMeta,
                isMetaLoading = false,
                metaError = null,
                isSavedInWatchlist = PrefsStore.isInWatchlist(mergedLoadedMeta.id.ifBlank { id }),
                similar = similarItems,
                azNudeDetail = azDetail,
                isAzNudeLoading = false,
                isStreamsLoading = if (isSeriesLoaded) false else _uiState.value.isStreamsLoading,
            )

            scheduleCastPhotoEnrichment(
                targetId = id,
                meta = mergedLoadedMeta,
                isSeries = isSeriesLoaded,
            )

            if (_uiState.value.isTrailerSectionOpen &&
                _uiState.value.userRequestedTrailerPlay &&
                _uiState.value.trailerYtId.isNullOrBlank() &&
                _uiState.value.trailerDirectUrl.isNullOrBlank() &&
                trailerJob?.isActive != true
            ) {
                scheduleTrailerFetch(
                    title = mergedLoadedMeta.displayTitle,
                    year = mergedLoadedMeta.displayYear,
                    seasonNumber = if (isSeriesLoaded) (_uiState.value.selectedSeason ?: 1) else null,
                    forceIfUnresolved = true,
                    userTriggered = true,
                )
            }

            if (isSeriesLoaded) {
                // Series flow: wait for explicit season tap -> episode tap before loading streams,
                // while preserving selection if user already tapped a season during progressive upgrade.
                val existingSeason = _uiState.value.selectedSeason
                if (existingSeason == null) {
                    _uiState.value = _uiState.value.copy(
                        selectedSeason = null,
                        episodes = emptyList(),
                        isEpisodesLoading = false,
                        episodesError = null,
                        selectedEpisodeId = null,
                        selectedEpisodeLabel = null,
                        streams = emptyList(),
                        selectedStreamUrl = null,
                        addonStatuses = emptyList(),
                        selectedAddonFilterId = null,
                        subtitles = emptyList(),
                        selectedSubtitle = null,
                        isStreamsLoading = false,
                        streamsError = null,
                    )
                } else {
                    val newVideoCount = mergedLoadedMeta.safeVideos.count { (it.season ?: 1) == existingSeason }
                    val needsUpgrade = newVideoCount > _uiState.value.episodes.size
                    val idleAndEmpty = !_uiState.value.isEpisodesLoading && _uiState.value.episodes.isEmpty()
                    if (needsUpgrade || idleAndEmpty) {
                        selectSeason(existingSeason)
                    }
                }
            } else if (movieStreamsStarted.compareAndSet(false, true)) {
                loadStreams(resolvedType, mergedLoadedMeta.id.ifBlank { id }, label = null)
            }
        }
    }

    private fun mergeMetaWithPreview(incoming: Meta, preview: Meta?): Meta {
        val normIncoming = incoming.withNormalizedFallbackFields()
        if (preview == null) return normIncoming
        val normPreview = preview.withNormalizedFallbackFields()
        val resolvedTitle = normIncoming.validTitleOrNull ?: normPreview.validTitleOrNull
        val resolvedPoster = normIncoming.bestPoster ?: normPreview.bestPoster
        val resolvedBackdrop = normIncoming.bestBackdrop ?: normPreview.bestBackdrop
        return normIncoming.copy(
            imdbId = normIncoming.imdbId?.takeIf { it.isNotBlank() } ?: normPreview.imdbId,
            tmdbId = normIncoming.tmdbId ?: normPreview.tmdbId,
            name = resolvedTitle ?: normIncoming.name,
            title = normIncoming.title?.takeIf { it.isNotBlank() && !it.equals("Untitled", ignoreCase = true) }
                ?: resolvedTitle
                ?: normIncoming.title,
            poster = resolvedPoster ?: normIncoming.poster,
            background = resolvedBackdrop ?: normIncoming.background,
            description = normIncoming.description?.takeIf { it.isNotBlank() } ?: normPreview.description,
            cast = mergeCastLists(normIncoming.safeCast, normPreview.safeCast),
            director = normIncoming.safeDirector.ifEmpty { normPreview.safeDirector },
            genres = normIncoming.safeGenres.ifEmpty { normPreview.safeGenres },
        )
    }

    private fun scheduleCastPhotoEnrichment(targetId: String, meta: Meta, isSeries: Boolean) {
        if (targetId.startsWith("cs:aznude:")) return
        val cast = meta.safeCast
        if (cast.isEmpty() || cast.none { it.bestPhoto.isNullOrBlank() }) return
        castEnrichJob?.cancel()
        val imdbId = meta.imdbId?.takeIf { it.isNotBlank() } ?: meta.id.substringBefore(":")
        castEnrichJob = viewModelScope.launch {
            val enriched = try {
                repository.enrichCastPhotos(cast = cast, imdbId = imdbId, isSeries = isSeries)
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Exception) {
                return@launch
            }
            if (currentId != targetId) return@launch
            val currentMeta = _uiState.value.meta ?: return@launch
            val mergedCast = mergeCastLists(currentMeta.safeCast, enriched)
            if (mergedCast != currentMeta.safeCast) {
                _uiState.value = _uiState.value.copy(meta = currentMeta.copy(cast = mergedCast))
            }
        }
    }

    fun openAndPlayTrailerSection(forceRefetch: Boolean = false) {
        val currentMeta = _uiState.value.meta
        val cleanTitle = currentMeta?.displayTitle?.trim().orEmpty()
        val isSeries = currentType.equals("series", true) || currentType.equals("tv", true)
        val hasResolvedSource = !_uiState.value.trailerYtId.isNullOrBlank() || !_uiState.value.trailerDirectUrl.isNullOrBlank()

        if (hasResolvedSource && !forceRefetch) {
            if (_uiState.value.hasTrailerEnded) {
                reloadTrailer()
                return
            }
            _uiState.value = _uiState.value.copy(
                isTrailerSectionOpen = true,
                userRequestedTrailerPlay = true,
                hasTrailerEnded = false,
                isTrailerPlaying = true,
                trailerPlayerState = if (_uiState.value.isTrailerMuted) "playing/muted" else "playing/unmuted",
            )
            return
        }

        if (forceRefetch) {
            failedTrailerYtIds.clear()
        }
        triedYouTubioFallback = false
            _uiState.value = _uiState.value.copy(
                isTrailerSectionOpen = true,
                userRequestedTrailerPlay = true,
                hasTrailerEnded = false,
                isTrailerPlaying = false,
                trailerReloadNonce = _uiState.value.trailerReloadNonce + 1,
            )
        scheduleTrailerFetch(
            title = cleanTitle,
            year = currentMeta?.displayYear,
            seasonNumber = if (isSeries) (_uiState.value.selectedSeason ?: 1) else null,
            forceIfUnresolved = true,
            userTriggered = true,
            forceRefresh = forceRefetch,
        )
    }

    fun reloadTrailer() {
        val cur = _uiState.value
        val existingYtId = cur.trailerYtId?.takeIf { it.isNotBlank() }
        if (existingYtId == null) {
            openAndPlayTrailerSection(forceRefetch = true)
            return
        }
        trailerJob?.cancel()
        failedTrailerYtIds.remove(existingYtId)
        _uiState.value = cur.copy(
            isTrailerSectionOpen = true,
            userRequestedTrailerPlay = true,
            hasTrailerEnded = false,
            isTrailerPlaying = false,
            isTrailerLoading = true,
            trailerDirectUrl = null,
            trailerDirectHeaders = emptyMap(),
            trailerReloadNonce = cur.trailerReloadNonce + 1,
            trailerPlayerState = "reloading",
        )
        trailerJob = viewModelScope.launch {
            val freshDirect = withTimeoutOrNull(4_500L) {
                try {
                    YouTubioClient.resolveDirectTrailerStream(existingYtId)
                } catch (ce: CancellationException) {
                    throw ce
                } catch (t: Throwable) {
                    null
                }
            }
            val now = _uiState.value
            val shouldPlay = now.isTrailerSectionOpen && now.userRequestedTrailerPlay
            _uiState.value = now.copy(
                trailerDirectUrl = freshDirect?.url,
                trailerDirectHeaders = freshDirect?.headers.orEmpty(),
                isTrailerLoading = false,
                hasTrailerEnded = false,
                isTrailerPlaying = shouldPlay,
                trailerStreamResult = if (freshDirect != null) "direct_mp4" else now.trailerStreamResult,
                trailerPlayerState = when {
                    !shouldPlay -> "paused"
                    now.isTrailerMuted -> "playing/muted"
                    else -> "playing/unmuted"
                },
            )
        }
    }

    fun toggleTrailerPlayPause() {
        val hasSource = !_uiState.value.trailerYtId.isNullOrBlank() || !_uiState.value.trailerDirectUrl.isNullOrBlank()
        if (!hasSource) {
            openAndPlayTrailerSection(forceRefetch = true)
            return
        }
        val nextPlaying = !_uiState.value.isTrailerPlaying
        _uiState.value = _uiState.value.copy(
            isTrailerSectionOpen = true,
            userRequestedTrailerPlay = nextPlaying,
            hasTrailerEnded = false,
            isTrailerPlaying = nextPlaying,
            trailerPlayerState = when {
                !nextPlaying -> "paused"
                _uiState.value.isTrailerMuted -> "playing/muted"
                else -> "playing/unmuted"
            },
        )
    }

    fun collapseTrailerSection() {
        trailerJob?.cancel()
        _uiState.value = _uiState.value.copy(
            isTrailerSectionOpen = false,
            userRequestedTrailerPlay = false,
            isTrailerLoading = false,
            isTrailerPlaying = false,
            trailerPlayerState = "idle",
        )
    }

    private fun scheduleTrailerFetch(
        title: String,
        year: String?,
        seasonNumber: Int?,
        forceIfUnresolved: Boolean = false,
        userTriggered: Boolean = false,
        forceRefresh: Boolean = false,
    ) {
        if (!userTriggered && (!allowTrailerAutoplay || !PrefsStore.isAutoplayTrailers())) {
            AppLogger.trailer("skip scheduleTrailerFetch autoplay disabled")
            _uiState.value = _uiState.value.copy(isTrailerLoading = false, isTrailerPlaying = false)
            return
        }
        val cleanTitle = title.trim()
        if (cleanTitle.isBlank() || cleanTitle.equals("Untitled", ignoreCase = true)) {
            val waitingOnMeta = userTriggered && _uiState.value.isMetaLoading
            _uiState.value = _uiState.value.copy(
                isTrailerLoading = waitingOnMeta,
                isTrailerPlaying = false,
                trailerYtId = null,
                trailerDirectUrl = null,
                trailerDirectHeaders = emptyMap(),
                trailerPlayerState = if (waitingOnMeta) "loading" else "Trailer not available",
            )
            return
        }

        val hasResolvedSource = !_uiState.value.trailerYtId.isNullOrBlank() || !_uiState.value.trailerDirectUrl.isNullOrBlank()
        if (hasResolvedSource && !forceIfUnresolved) {
            AppLogger.trailer("keep existing trailer ytId=${_uiState.value.trailerYtId} title='$cleanTitle'")
            return
        }

        val normalizedTitleKey = cleanTitle.lowercase()
        val queryKey = "${normalizedTitleKey}_${year?.take(4).orEmpty()}_${seasonNumber ?: 0}"
        if (!forceIfUnresolved && trailerJob?.isActive == true && lastTrailerTitleKey == normalizedTitleKey) {
            AppLogger.trailer("skip redundant trailer restart while in-flight title='$cleanTitle'")
            return
        }
        if (!forceIfUnresolved && queryKey == lastTrailerQueryKey && _uiState.value.isTrailerLoading) {
            return
        }

        lastTrailerQueryKey = queryKey
        lastTrailerTitleKey = normalizedTitleKey
        trailerJob?.cancel()
        _uiState.value = _uiState.value.copy(
            isTrailerLoading = true,
            trailerPlayerState = "loading",
        )
        trailerJob = viewModelScope.launch {
            var completedUpdate = false
            try {
                if (!userTriggered) delay(350)
                val currentMeta = _uiState.value.meta
                AppLogger.trailer("fetching trailer title='$cleanTitle' id=${currentMeta?.imdbId ?: currentId} year=${year?.take(4)} season=$seasonNumber")

                val metaCandidates = extractMetaTrailerFallbacks(currentMeta?.safeTrailers.orEmpty(), cleanTitle)
                    .filter { it.ytId !in failedTrailerYtIds }
                // Priority 1: addon meta already has a trailer — resolve it
                // immediately without waiting on the network (YouTubio) call.
                val timedOutcome = if (metaCandidates.isNotEmpty()) {
                    metaCandidates to null
                } else {
                    triedYouTubioFallback = true
                    withTimeoutOrNull(12_500L) {
                        // Priority 2: YouTubio addon search (title + "official trailer")
                        // Priority 3: YouTube search fallback for titles without IMDb ID
                        val ytOutcome = try {
                            YouTubioClient.resolveTrailerWithDiagnostics(
                                title = cleanTitle,
                                year = year,
                                seasonNumber = seasonNumber,
                                forceRefresh = forceRefresh,
                            )
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (t: Throwable) {
                            null
                        }
                        metaCandidates to ytOutcome
                    }
                }

                val exactCandidates = timedOutcome?.first ?: metaCandidates
                val ytOutcome = timedOutcome?.second
                val ytCandidate = ytOutcome?.trailer?.takeIf { it.ytId !in failedTrailerYtIds }
                val diag = ytOutcome?.diagnostics

                val allCandidates = (exactCandidates + listOfNotNull(ytCandidate))
                    .distinctBy { it.ytId.ifBlank { it.streamUrl.orEmpty() } }

                val rawResolved = allCandidates.firstOrNull()
                // Publish the resolved trailer immediately. Upgrading to a
                // direct mp4 URL needs a network call and must not block
                // playback state; it is resolved in the background below.
                val resolvedDirectStream = rawResolved?.let { cand ->
                    cand.streamUrl?.takeIf { it.startsWith("http") }?.let { existingUrl ->
                        com.sakib.mymoviehouse.data.remote.DirectTrailerStream(existingUrl, cand.streamHeaders)
                    }
                }
                val resolved = rawResolved?.copy(
                    streamUrl = resolvedDirectStream?.url,
                    streamHeaders = resolvedDirectStream?.headers.orEmpty(),
                )
                backupTrailers = if (allCandidates.size > 1) allCandidates.drop(1) else emptyList()
                val extUrl = resolved?.ytId?.takeIf { it.isNotBlank() }?.let { "https://www.youtube.com/watch?v=$it" }
                    ?: resolved?.streamUrl
                bestFallbackTrailerUrl = extUrl
                val timedOut = timedOutcome == null && resolved == null
                val manifestLabel = diag?.manifestStatus ?: if (exactCandidates.isNotEmpty()) "addon_meta" else if (timedOut) "timeout" else "unknown"
                val itemCount = diag?.searchItemCount ?: exactCandidates.size
                val streamRes = when {
                    resolvedDirectStream != null -> "direct_mp4"
                    diag?.streamRequestResult != null -> diag.streamRequestResult
                    resolved != null -> "addon_meta"
                    timedOut -> "timeout"
                    else -> "none"
                }
                val shouldStartPlaying = resolved != null && _uiState.value.isTrailerSectionOpen && _uiState.value.userRequestedTrailerPlay
                AppLogger.trailer("resolved title='$cleanTitle' manifest=$manifestLabel items=$itemCount ytId=${resolved?.ytId} stream=$streamRes backups=${backupTrailers.size}")
                _uiState.value = _uiState.value.copy(
                    trailerYtId = resolved?.ytId,
                    trailerTitle = resolved?.title,
                    trailerDirectUrl = resolved?.streamUrl,
                    trailerDirectHeaders = resolved?.streamHeaders.orEmpty(),
                    isTrailerLoading = false,
                    isTrailerPlaying = shouldStartPlaying,
                    hasTrailerEnded = false,
                    trailerManifestStatus = manifestLabel,
                    trailerSearchCount = itemCount,
                    trailerStreamResult = streamRes,
                    trailerPlayerState = when {
                        resolved == null -> "Trailer not available"
                        !shouldStartPlaying -> "paused"
                        _uiState.value.isTrailerMuted -> "playing/muted"
                        else -> "playing/unmuted"
                    },
                    lastTrailerErrorCode = null,
                    trailerFallbackUrl = extUrl,
                )
                completedUpdate = true
                val ytToUpgrade = resolved?.ytId?.takeIf { it.isNotBlank() && resolvedDirectStream == null }
                if (ytToUpgrade != null) {
                    launch {
                        val freshDirect = withTimeoutOrNull(4_500L) {
                            try {
                                YouTubioClient.resolveDirectTrailerStream(ytToUpgrade)
                            } catch (ce: CancellationException) {
                                throw ce
                            } catch (t: Throwable) {
                                null
                            }
                        }
                        if (freshDirect != null && _uiState.value.trailerYtId == ytToUpgrade) {
                            _uiState.value = _uiState.value.copy(
                                trailerDirectUrl = freshDirect.url,
                                trailerDirectHeaders = freshDirect.headers,
                                trailerStreamResult = "direct_mp4",
                            )
                        }
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                AppLogger.trailer("scheduleTrailerFetch failed: ${t.message}")
            } finally {
                if (!completedUpdate) {
                    _uiState.value = _uiState.value.copy(
                        isTrailerLoading = false,
                        isTrailerPlaying = false,
                        trailerYtId = null,
                        trailerDirectUrl = null,
                        trailerDirectHeaders = emptyMap(),
                        trailerPlayerState = "Trailer not available",
                    )
                }
            }
        }
    }

    private fun extractMetaTrailerFallbacks(
        trailers: List<TrailerSource>,
        title: String,
    ): List<ResolvedTrailer> {
        val preferred = trailers
            .filter { !it.source.isNullOrBlank() || !it.ytId.isNullOrBlank() || !it.url.isNullOrBlank() }
            .sortedByDescending { if (it.type.equals("Trailer", ignoreCase = true)) 1 else 0 }
        val out = mutableListOf<ResolvedTrailer>()
        for (item in preferred) {
            // Check ytId field first (Cinemeta trailers use this), then url, then source
            val ytIdCandidate = item.ytId?.trim().orEmpty()
                .ifBlank { item.url?.trim().orEmpty() }
                .ifBlank { item.source?.trim().orEmpty() }
            val ytId = when {
                ytIdCandidate.matches(Regex("^[a-zA-Z0-9_-]{6,20}$")) -> ytIdCandidate
                ytIdCandidate.contains("v=") -> ytIdCandidate.substringAfter("v=").substringBefore("&").trim()
                ytIdCandidate.contains("youtu.be/") -> ytIdCandidate.substringAfter("youtu.be/").substringBefore("?").trim()
                ytIdCandidate.contains("youtube.com/embed/") -> ytIdCandidate.substringAfter("embed/").substringBefore("?").trim()
                else -> ""
            }
            if (ytId.matches(Regex("^[a-zA-Z0-9_-]{6,20}$"))) {
                out.add(ResolvedTrailer(ytId = ytId, title = "$title Official Trailer", streamUrl = null))
            }
        }
        return out.distinctBy { it.ytId }
    }

    fun toggleTrailerMute() {
        val nextMuted = !_uiState.value.isTrailerMuted
        PrefsStore.setTrailerSoundMuted(nextMuted)
        AppLogger.trailer("toggleTrailerMute -> muted=$nextMuted")
        val nextState = if (_uiState.value.isTrailerPlaying) {
            if (nextMuted) "playing/muted" else "playing/unmuted"
        } else {
            _uiState.value.trailerPlayerState
        }
        _uiState.value = _uiState.value.copy(
            isTrailerMuted = nextMuted,
            trailerPlayerState = nextState,
        )
    }

    fun pauseTrailer() {
        trailerJob?.cancel()
        if (_uiState.value.isTrailerPlaying) {
            AppLogger.trailer("pauseTrailer")
            _uiState.value = _uiState.value.copy(isTrailerPlaying = false, trailerPlayerState = "paused")
        }
    }

    fun onLifecycleResume(isDataSaver: Boolean) {
        allowTrailerAutoplay = !isDataSaver && PrefsStore.isAutoplayTrailers()
        _uiState.value = _uiState.value.copy(isTrailerMuted = PrefsStore.isTrailerSoundMuted())
        if (_uiState.value.isTrailerSectionOpen && _uiState.value.userRequestedTrailerPlay) {
            resumeTrailerIfReady()
        } else if (!_uiState.value.isTrailerSectionOpen) {
            _uiState.value = _uiState.value.copy(isTrailerPlaying = false)
        }
    }

    fun resumeTrailerIfReady() {
        if (!_uiState.value.isTrailerSectionOpen || !_uiState.value.userRequestedTrailerPlay || _uiState.value.hasTrailerEnded) return
        val hasSource = !_uiState.value.trailerYtId.isNullOrBlank() || !_uiState.value.trailerDirectUrl.isNullOrBlank()
        if (hasSource) {
            AppLogger.trailer("resumeTrailerIfReady")
            _uiState.value = _uiState.value.copy(
                isTrailerPlaying = true,
                trailerPlayerState = if (_uiState.value.isTrailerMuted) "playing/muted" else "playing/unmuted",
            )
        }
    }

    fun stopTrailer() {
        trailerJob?.cancel()
        _uiState.value = _uiState.value.copy(
            trailerYtId = null,
            trailerDirectUrl = null,
            isTrailerLoading = false,
            isTrailerPlaying = false,
            userRequestedTrailerPlay = false,
        )
    }

    fun onTrailerEnded() {
        AppLogger.trailer("onTrailerEnded")
        _uiState.value = _uiState.value.copy(
            isTrailerPlaying = false,
            userRequestedTrailerPlay = false,
            hasTrailerEnded = true,
            trailerPlayerState = "ended",
        )
    }

    fun onTrailerStatusUpdate(status: String) {
        _uiState.value = _uiState.value.copy(trailerPlayerState = status)
    }

    fun onTrailerErrorCode(code: Int?, reason: String) {
        AppLogger.trailer("onTrailerErrorCode code=$code reason=$reason ytId=${_uiState.value.trailerYtId}")
        _uiState.value = _uiState.value.copy(
            lastTrailerErrorCode = code ?: _uiState.value.lastTrailerErrorCode,
            trailerPlayerState = if (code != null) "err:$code" else reason,
        )
    }

    fun onTrailerError() {
        val current = _uiState.value
        if (!current.trailerDirectUrl.isNullOrBlank() && !current.trailerYtId.isNullOrBlank()) {
            AppLogger.trailer("Direct trailer failed; retrying the same video through YouTube player")
            _uiState.value = current.copy(
                trailerDirectUrl = null,
                trailerDirectHeaders = emptyMap(),
                isTrailerLoading = false,
                isTrailerPlaying = true,
                hasTrailerEnded = false,
                trailerReloadNonce = current.trailerReloadNonce + 1,
                trailerPlayerState = "retrying with YouTube player",
            )
            return
        }
        current.trailerYtId?.takeIf { it.isNotBlank() }?.let { failedTrailerYtIds.add(it) }
        val nextBackup = backupTrailers.firstOrNull { it.ytId !in failedTrailerYtIds }
        if (nextBackup != null) {
            backupTrailers = backupTrailers.filterNot { it.ytId == nextBackup.ytId }
            val backupExt = nextBackup.ytId.takeIf { it.isNotBlank() }?.let { "https://www.youtube.com/watch?v=$it" }
                ?: nextBackup.streamUrl
                ?: bestFallbackTrailerUrl
            bestFallbackTrailerUrl = backupExt
            AppLogger.trailer("onTrailerError -> trying backup trailer ytId=${nextBackup.ytId}")
            _uiState.value = _uiState.value.copy(
                trailerYtId = nextBackup.ytId,
                trailerTitle = nextBackup.title,
                trailerDirectUrl = nextBackup.streamUrl,
                trailerDirectHeaders = nextBackup.streamHeaders,
                isTrailerLoading = false,
                isTrailerPlaying = true,
                hasTrailerEnded = false,
                trailerPlayerState = if (_uiState.value.isTrailerMuted) "playing/muted" else "playing/unmuted",
                trailerFallbackUrl = backupExt,
            )
            return
        }
        val cleanTitle = current.meta?.displayTitle?.trim().orEmpty()
        if (!triedYouTubioFallback && cleanTitle.isNotBlank() && !cleanTitle.equals("Untitled", ignoreCase = true)) {
            triedYouTubioFallback = true
            val isSeries = currentType.equals("series", true) || currentType.equals("tv", true)
            val seasonNum = if (isSeries) (current.selectedSeason ?: 1) else null
            AppLogger.trailer("onTrailerError -> Cinemeta trailer failed; querying YouTubio/YouTube fallback for '$cleanTitle'")
            trailerJob?.cancel()
            _uiState.value = current.copy(
                trailerYtId = null,
                trailerDirectUrl = null,
                trailerDirectHeaders = emptyMap(),
                isTrailerLoading = true,
                isTrailerPlaying = false,
                trailerPlayerState = "Searching YouTube trailer...",
            )
            trailerJob = viewModelScope.launch {
                val ytOutcome = withTimeoutOrNull(12_500L) {
                    try {
                        YouTubioClient.resolveTrailerWithDiagnostics(
                            title = cleanTitle,
                            year = current.meta?.displayYear,
                            seasonNumber = seasonNum,
                            forceRefresh = true,
                        )
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (t: Throwable) {
                        null
                    }
                }
                val candidate = ytOutcome?.trailer?.takeIf { it.ytId !in failedTrailerYtIds }
                val extUrl = candidate?.ytId?.takeIf { it.isNotBlank() }?.let { "https://www.youtube.com/watch?v=$it" }
                    ?: candidate?.streamUrl
                    ?: bestFallbackTrailerUrl
                if (extUrl != null) bestFallbackTrailerUrl = extUrl
                val shouldPlay = candidate != null && _uiState.value.isTrailerSectionOpen && _uiState.value.userRequestedTrailerPlay
                _uiState.value = _uiState.value.copy(
                    trailerYtId = candidate?.ytId,
                    trailerTitle = candidate?.title,
                    trailerDirectUrl = candidate?.streamUrl,
                    trailerDirectHeaders = candidate?.streamHeaders.orEmpty(),
                    isTrailerLoading = false,
                    isTrailerPlaying = shouldPlay,
                    hasTrailerEnded = false,
                    trailerManifestStatus = ytOutcome?.diagnostics?.manifestStatus ?: _uiState.value.trailerManifestStatus,
                    trailerSearchCount = ytOutcome?.diagnostics?.searchItemCount ?: _uiState.value.trailerSearchCount,
                    trailerStreamResult = ytOutcome?.diagnostics?.streamRequestResult ?: _uiState.value.trailerStreamResult,
                    trailerPlayerState = when {
                        candidate == null -> "Trailer not available"
                        !shouldPlay -> "paused"
                        _uiState.value.isTrailerMuted -> "playing/muted"
                        else -> "playing/unmuted"
                    },
                    trailerFallbackUrl = extUrl,
                )
            }
            return
        }
        AppLogger.trailer("onTrailerError -> fallback to static backdrop extAvailable=${bestFallbackTrailerUrl != null}")
        _uiState.value = _uiState.value.copy(
            trailerYtId = null,
            trailerDirectUrl = null,
            trailerDirectHeaders = emptyMap(),
            isTrailerLoading = false,
            isTrailerPlaying = false,
            trailerPlayerState = "Trailer not available",
            trailerFallbackUrl = bestFallbackTrailerUrl,
        )
    }

    fun toggleResourcesBoxExpanded() {
        _uiState.value = _uiState.value.copy(
            isResourcesBoxExpanded = !_uiState.value.isResourcesBoxExpanded
        )
    }

    fun selectStream(stream: ResolvedStream) {
        val sorted = StreamUrlResolver.sortStreamsForResourceBox(
            list = _uiState.value.streams,
            selectedUrl = stream.playableUrl,
        )
        _uiState.value = _uiState.value.copy(
            selectedStreamUrl = stream.playableUrl,
            streams = sorted,
        )
    }

    fun retryFailedSource(sourceId: String) {
        val isSeries = currentType.equals("series", true) || currentType.equals("tv", true)
        if (isSeries && _uiState.value.selectedEpisodeId.isNullOrBlank()) return
        val targetId = _uiState.value.selectedEpisodeId
            ?: _uiState.value.meta?.id?.ifBlank { currentId }
            ?: currentId
        viewModelScope.launch {
            repository.retrySingleStreamSource(
                sourceId = sourceId,
                type = currentType,
                id = targetId,
                meta = _uiState.value.meta,
                onStreamsBatch = { batch ->
                    val resolvedBatch = batch.mapNotNull { StreamUrlResolver.resolve(it) }
                    if (resolvedBatch.isNotEmpty()) {
                        val merged = (_uiState.value.streams + resolvedBatch)
                        val autoPick = _uiState.value.selectedStreamUrl
                            ?: pickPreferredStreamUrl(merged, isSeries)
                        val sorted = StreamUrlResolver.sortStreamsForResourceBox(merged, autoPick)
                        AppLogger.streams("retryFailedSource batch=${resolvedBatch.size} total=${sorted.size}")
                        _uiState.value = _uiState.value.copy(
                            streams = sorted,
                            selectedStreamUrl = autoPick,
                            streamsError = null,
                        )
                    }
                },
                onAddonStatus = { status ->
                    val currentList = _uiState.value.addonStatuses.toMutableList()
                    val idx = currentList.indexOfFirst { it.id == status.id }
                    if (idx >= 0) currentList[idx] = status else currentList.add(status)
                    val nextErr = if (status.status == "error" && _uiState.value.streams.isEmpty()) {
                        status.error
                    } else if (status.status == "ok") {
                        null
                    } else {
                        _uiState.value.streamsError
                    }
                    _uiState.value = _uiState.value.copy(
                        addonStatuses = currentList,
                        streamsError = nextErr,
                    )
                },
            )
        }
    }

    fun resolveAndPlayAzNudeClip(
        clip: AzNudeVideoClip,
        onReady: (primary: ResolvedStream, all: List<ResolvedStream>, playTitle: String) -> Unit,
    ) {
        if (clip.pageUrl.isBlank()) return
        val clipKey = clip.id.ifBlank { clip.pageUrl }
        _uiState.value = _uiState.value.copy(resolvingClipId = clipKey, azClipError = null)
        viewModelScope.launch {
            val raw = runCatching { repository.resolveAzNudeClipStreams(clip.pageUrl) }.getOrDefault(emptyList())
            val resolved = StreamUrlResolver.sortStreams(raw.mapNotNull { StreamUrlResolver.resolve(it) }.filter { it.isPlayable })
            _uiState.value = _uiState.value.copy(
                resolvingClipId = null,
                azClipError = if (resolved.isEmpty()) "Could not find the video file on this page" else null,
            )
            val first = resolved.firstOrNull()
            if (first != null) {
                val titleStr = listOfNotNull(
                    clip.celebName?.takeIf { it.isNotBlank() },
                    clip.movieTitle?.takeIf { it.isNotBlank() && it != clip.celebName },
                ).joinToString(" • ").ifBlank { clip.title }
                onReady(first, resolved, titleStr)
            }
        }
    }

    suspend fun resolveAzNudeClipForDownload(clip: AzNudeVideoClip): com.sakib.mymoviehouse.download.AzNudeClipPlan {
        val raw = runCatching { repository.resolveAzNudeClipStreams(clip.pageUrl) }.getOrDefault(emptyList())
        val resolved = raw.mapNotNull { StreamUrlResolver.resolve(it) }.filter { it.isPlayable }
        return com.sakib.mymoviehouse.download.AzNudeBatchPlanner.buildClipPlan(
            clip = clip,
            resolvedStreams = resolved,
            preferredQuality = PrefsStore.downloadQuality.value,
        )
    }

    suspend fun resolveAzNudeBatchForDownload(
        clips: List<AzNudeVideoClip>,
    ): List<com.sakib.mymoviehouse.download.AzNudeClipPlan> {
        return com.sakib.mymoviehouse.download.AzNudeBatchPlanner.resolveBatchPlans(
            clips = clips,
            preferredQuality = PrefsStore.downloadQuality.value,
        ) { clip ->
            val raw = runCatching { repository.resolveAzNudeClipStreams(clip.pageUrl) }.getOrDefault(emptyList())
            raw.mapNotNull { StreamUrlResolver.resolve(it) }.filter { it.isPlayable }
        }
    }

    fun downloadAzNudeClip(context: Context, clip: AzNudeVideoClip) {
        if (clip.pageUrl.isBlank()) return
        val clipKey = clip.id.ifBlank { clip.pageUrl }
        val label = clip.title.ifBlank { clip.movieTitle ?: "Clip" }
        android.widget.Toast.makeText(context, "Preparing download: $label", android.widget.Toast.LENGTH_SHORT).show()
        _uiState.value = _uiState.value.copy(resolvingClipId = clipKey, azClipError = null)
        viewModelScope.launch {
            val plan = resolveAzNudeClipForDownload(clip)
            val chosen = plan.chosenStream
            if (!plan.isDownloadable || chosen == null) {
                val errMsg = plan.statusNote ?: "No downloadable link found"
                android.widget.Toast.makeText(context, errMsg, android.widget.Toast.LENGTH_LONG).show()
                _uiState.value = _uiState.value.copy(
                    resolvingClipId = null,
                    azClipError = plan.statusNote,
                )
                return@launch
            }
            val item = DownloadManager.buildDownloadItem(
                context = context,
                stream = chosen,
                title = clip.title.ifBlank { clip.movieTitle ?: "AzNude Clip" },
                type = "movie",
                posterUrl = clip.thumbUrl,
                forceUniqueFilename = true,
                originalPageUrl = clip.pageUrl,
            )
            DownloadManager.enqueueDownload(context, item)
            android.widget.Toast.makeText(context, "Download started: ${item.title}", android.widget.Toast.LENGTH_SHORT).show()
            _uiState.value = _uiState.value.copy(resolvingClipId = null, azClipError = null)
        }
    }

    fun enqueueAzNudeBatchPlans(
        context: Context,
        plans: List<com.sakib.mymoviehouse.download.AzNudeClipPlan>,
    ): Int {
        var queued = 0
        plans.forEach { plan ->
            val stream = plan.chosenStream
            if (plan.isDownloadable && stream != null) {
                val dlItem = DownloadManager.buildDownloadItem(
                    context = context,
                    stream = stream,
                    title = plan.clip.title.ifBlank { plan.clip.movieTitle ?: "AzNude Clip" },
                    type = "movie",
                    posterUrl = plan.clip.thumbUrl,
                    forceUniqueFilename = true,
                    originalPageUrl = plan.clip.pageUrl,
                )
                DownloadManager.enqueueDownload(context, dlItem)
                queued++
            }
        }
        if (queued == 0) {
            _uiState.value = _uiState.value.copy(
                azClipError = plans.firstOrNull()?.statusNote ?: "Page, not a video file",
            )
        }
        return queued
    }

    fun toggleWatchlist() {
        val meta = _uiState.value.meta ?: return
        val normalized = meta.copy(
            id = meta.id.ifBlank { currentId },
            type = meta.type.ifBlank { currentType },
        )
        val saved = PrefsStore.toggleWatchlist(normalized)
        _uiState.value = _uiState.value.copy(isSavedInWatchlist = saved)
    }

    fun selectSeason(seasonNumber: Int, forceRefresh: Boolean = false) {
        val currentMeta = _uiState.value.meta
        val metaId = currentMeta?.id?.ifBlank { currentId } ?: currentId
        val streamBase = currentMeta?.imdbId?.takeIf { it.startsWith("tt", ignoreCase = true) } ?: metaId
        streamsJob?.cancel()
        episodesJob?.cancel()
        seasonPrefetchJob?.cancel()

        val localEps = currentMeta?.safeVideos
            ?.filter { (it.season ?: 1) == seasonNumber }
            ?.mapIndexed { idx, v ->
                val epNum = v.episode ?: v.number ?: (idx + 1)
                Episode(
                    id = v.id?.takeIf { it.isNotBlank() } ?: "$streamBase:$seasonNumber:$epNum",
                    episodeNumber = epNum,
                    seasonNumber = v.season ?: seasonNumber,
                    name = v.title?.takeIf { it.isNotBlank() }
                        ?: v.name?.takeIf { it.isNotBlank() }
                        ?: "Episode $epNum",
                    overview = v.overview ?: "",
                    stillPath = v.thumbnail ?: currentMeta.bestPoster,
                    airDate = v.released?.take(10) ?: "",
                )
            }
            ?.distinctBy { it.episodeNumber }
            ?.sortedBy { it.episodeNumber }
            .orEmpty()

        val clearedBase = _uiState.value.copy(
            selectedSeason = seasonNumber,
            episodesError = null,
            selectedEpisodeId = null,
            selectedEpisodeLabel = null,
            streams = emptyList(),
            selectedStreamUrl = null,
            addonStatuses = emptyList(),
            selectedAddonFilterId = null,
            showAddonFilterModal = false,
            subtitles = emptyList(),
            selectedSubtitle = null,
            isStreamsLoading = false,
            streamsError = null,
        )

        val expectedSeasonCount = currentMeta?.safeSeasons
            ?.firstOrNull { it.seasonNumber == seasonNumber }
            ?.episodeCount
            ?: 0

        if (!forceRefresh && localEps.isNotEmpty() && (expectedSeasonCount <= 1 || localEps.size >= expectedSeasonCount)) {
            _uiState.value = clearedBase.copy(
                isEpisodesLoading = false,
                episodes = localEps,
                episodesError = null,
            )
            maybePrefetchFirstEpisodeStreams(seasonNumber, localEps.firstOrNull(), currentMeta)
            return
        }

        _uiState.value = clearedBase.copy(
            isEpisodesLoading = true,
            episodes = localEps,
            episodesError = null,
        )

        episodesJob = viewModelScope.launch {
            var errorMsg: String? = null
            val eps = try {
                withTimeout(18_000L) {
                    if (forceRefresh) {
                        repository.refreshSeasonEpisodes(
                            id = metaId,
                            seasonNumber = seasonNumber,
                            imdbId = currentMeta?.imdbId,
                        )
                    } else {
                        repository.fetchSeasonEpisodes(
                            id = metaId,
                            seasonNumber = seasonNumber,
                            imdbId = currentMeta?.imdbId,
                        )
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                errorMsg = ApiErrorParser.format(e, "Failed to load episodes for Season $seasonNumber.")
                emptyList()
            }

            val finalEps = if (eps.size >= localEps.size && eps.isNotEmpty()) eps else localEps
            val finalError = if (finalEps.isEmpty()) {
                errorMsg ?: "Could not load episodes for Season $seasonNumber. Check your internet or addons and tap Retry."
            } else {
                null
            }
            if (_uiState.value.selectedSeason == seasonNumber) {
                _uiState.value = _uiState.value.copy(
                    episodes = finalEps,
                    isEpisodesLoading = false,
                    episodesError = finalError,
                )
                maybePrefetchFirstEpisodeStreams(seasonNumber, finalEps.firstOrNull(), currentMeta)
            }
        }
    }

    private fun maybePrefetchFirstEpisodeStreams(
        seasonNumber: Int,
        firstEp: Episode?,
        meta: Meta?,
    ) {
        if (firstEp == null) return
        if (!PrefsStore.prefetchStreamsOnSeason.value || !NetworkUtils.isPrefetchAllowed()) return
        val metaId = meta?.id?.ifBlank { currentId } ?: currentId
        val streamBase = meta?.imdbId?.takeIf { it.startsWith("tt", ignoreCase = true) } ?: metaId
        val epStreamId = firstEp.id.takeIf { it.isNotBlank() }
            ?: "$streamBase:${firstEp.seasonNumber}:${firstEp.episodeNumber}"
        seasonPrefetchJob = viewModelScope.launch(Dispatchers.IO) {
            delay(250)
            if (_uiState.value.selectedSeason != seasonNumber || _uiState.value.selectedEpisodeId != null) {
                return@launch
            }
            repository.prefetchStreams("series", epStreamId, meta)
        }
    }

    suspend fun fetchEpisodesForBatchSeason(seasonNumber: Int): List<Episode> {
        val currentMeta = _uiState.value.meta
        val metaId = currentMeta?.id?.ifBlank { currentId } ?: currentId
        val streamBase = currentMeta?.imdbId?.takeIf { it.startsWith("tt", ignoreCase = true) } ?: metaId
        val localEps = currentMeta?.safeVideos
            ?.filter { (it.season ?: 1) == seasonNumber }
            ?.mapIndexed { idx, v ->
                val epNum = v.episode ?: v.number ?: (idx + 1)
                Episode(
                    id = v.id?.takeIf { it.isNotBlank() } ?: "$streamBase:$seasonNumber:$epNum",
                    episodeNumber = epNum,
                    seasonNumber = v.season ?: seasonNumber,
                    name = v.title?.takeIf { it.isNotBlank() }
                        ?: v.name?.takeIf { it.isNotBlank() }
                        ?: "Episode $epNum",
                    overview = v.overview ?: "",
                    stillPath = v.thumbnail ?: currentMeta.bestPoster,
                    airDate = v.released?.take(10) ?: "",
                )
            }
            ?.distinctBy { it.episodeNumber }
            ?.sortedBy { it.episodeNumber }
            .orEmpty()
        if (localEps.isNotEmpty()) return localEps
        return runCatching {
            repository.fetchSeasonEpisodes(
                id = metaId,
                seasonNumber = seasonNumber,
                imdbId = currentMeta?.imdbId,
            )
        }.getOrDefault(emptyList())
    }

    fun selectEpisode(episode: Episode) {
        val currentMeta = _uiState.value.meta
        val metaId = currentMeta?.id?.ifBlank { currentId } ?: currentId
        val streamBase = currentMeta?.imdbId?.takeIf { it.startsWith("tt", ignoreCase = true) } ?: metaId
        val streamId = episode.id.takeIf { it.isNotBlank() }
            ?: "$streamBase:${episode.seasonNumber}:${episode.episodeNumber}"
        val label = "S${episode.seasonNumber}E${episode.episodeNumber} • ${episode.name}"
        loadStreams("series", streamId, label = label)
    }

    fun refreshStreams() {
        val isSeries = currentType.equals("series", true) || currentType.equals("tv", true)
        if (isSeries && _uiState.value.selectedEpisodeId.isNullOrBlank()) return
        val targetId = _uiState.value.selectedEpisodeId
            ?: _uiState.value.meta?.id?.ifBlank { currentId }
            ?: currentId
        loadStreams(
            type = currentType,
            streamId = targetId,
            label = _uiState.value.selectedEpisodeLabel,
            forceRefresh = true,
        )
    }

    fun toggleShowAllStreams() {
        _uiState.value = _uiState.value.copy(showAllStreams = !_uiState.value.showAllStreams)
    }

    fun selectAddonFilter(addonId: String?) {
        _uiState.value = _uiState.value.copy(
            selectedAddonFilterId = if (_uiState.value.selectedAddonFilterId == addonId) null else addonId,
            showAddonFilterModal = false,
        )
    }

    fun openAddonFilterModal() {
        _uiState.value = _uiState.value.copy(showAddonFilterModal = true)
    }

    fun closeAddonFilterModal() {
        _uiState.value = _uiState.value.copy(showAddonFilterModal = false)
    }

    fun selectSubtitle(sub: SubtitleTrack?) {
        _uiState.value = _uiState.value.copy(selectedSubtitle = sub)
    }

    suspend fun verifyStreamBeforeStart(
        stream: ResolvedStream,
        forDownload: Boolean = false,
        targetIdOverride: String? = null,
    ): ResolvedStream? {
        if (!stream.fromStaleCache || stream.isEmbed) return stream
        val healthy = HttpClients.checkStreamUrlHealthy(stream.playableUrl, stream.headers)
        if (healthy) return stream

        val targetId = targetIdOverride
            ?: _uiState.value.selectedEpisodeId
            ?: _uiState.value.meta?.id?.ifBlank { currentId }
            ?: currentId
        val freshRaw = runCatching {
            repository.refreshStreamsStreaming(
                type = currentType,
                id = targetId,
                meta = _uiState.value.meta,
                onAddonStatus = {},
            )
        }.getOrDefault(emptyList())
        val freshResolved = freshRaw.mapNotNull { StreamUrlResolver.resolve(it) }
        if (freshResolved.isEmpty()) return null

        val sorted = StreamUrlResolver.sortStreamsForResourceBox(freshResolved, null)
        withContext(Dispatchers.Main.immediate) {
            _uiState.value = _uiState.value.copy(
                streams = sorted,
                selectedStreamUrl = sorted.firstOrNull { it.isPlayable }?.playableUrl,
            )
        }
        return if (forDownload) {
            sorted.firstOrNull { it.addonId == stream.addonId && it.isPlayable && it.isDownloadable && !it.isEmbed }
                ?: sorted.firstOrNull { it.isPlayable && it.isDownloadable && !it.isEmbed }
        } else {
            sorted.firstOrNull { it.addonId == stream.addonId && it.isPlayable }
                ?: sorted.firstOrNull { it.isPlayable }
        }
    }

    private fun pickPreferredStreamUrl(
        streams: List<ResolvedStream>,
        isSeries: Boolean,
    ): String? {
        val mode = com.sakib.mymoviehouse.playback.PlaybackMode.fromPref(PrefsStore.playbackMode.value)
        val prefQ = PrefsStore.preferredQuality.value
        val prefLang = PrefsStore.preferredAudio.value
        val picked = DownloadEngine.pickFastestStreamingSource(
            streams = streams,
            mode = mode,
            preferredQuality = prefQ,
            preferredLanguage = prefLang,
            isSeries = isSeries,
        )
        if (picked != null) {
            AppLogger.streams(
                "detail-autopick mode=${mode.prefValue} host=${picked.host} tier=${picked.tier.label} " +
                    "latMs=${picked.effectiveLatencyMs} bytes=${picked.estimatedBytes} reason=${picked.reason}",
            )
            return picked.stream.playableUrl
        }
        return StreamUrlResolver.sortStreamsForResourceBox(streams, null).firstOrNull { it.isPlayable }?.playableUrl
    }

    suspend fun fetchSourcesForBatchPreview(
        episodes: List<Episode>,
        onEpisodeLoaded: (episodeId: String, info: EpisodeFetchInfo, completed: Int, total: Int) -> Unit,
    ): Map<String, EpisodeFetchInfo> {
        return BatchPlanner.fetchSourcesWithStatus(
            episodes = episodes,
            meta = _uiState.value.meta,
            repository = repository,
            concurrency = 3,
            timeoutMs = 25_000L,
            slowThresholdMs = 8_000L,
            onEpisodeLoaded = onEpisodeLoaded,
        )
    }

    suspend fun fetchStreamsForSingleEpisode(episode: Episode): List<ResolvedStream> {
        val res = BatchPlanner.fetchSourcesWithStatus(
            episodes = listOf(episode),
            meta = _uiState.value.meta,
            repository = repository,
            concurrency = 1,
            timeoutMs = 8000L,
        )
        return res[episode.id]?.streams.orEmpty()
    }

    fun enqueueSeasonBatchDownloads(
        context: Context,
        episodes: List<Episode>,
        targetQuality: String,
        targetLanguage: String,
        minGb: Double = 0.7,
        maxGb: Double = 3.0,
        strictSize: Boolean = false,
        limitEnabled: Boolean = true,
        initialStreamsByEp: Map<String, List<ResolvedStream>> = emptyMap(),
        initialFetchStates: Map<String, EpisodeFetchInfo> = emptyMap(),
        saveLocationType: SaveLocationType? = null,
        saveTreeUri: String? = null,
    ) {
        if (episodes.isEmpty()) {
            DownloadManager.emitSnackbar("No episodes selected for download")
            return
        }
        val appCtx = context.applicationContext
        val meta = _uiState.value.meta
        val seriesTitle = meta?.displayTitle ?: "Series"
        val spec = SizeRangeReducer.SizeRangeSpec(
            quality = SizeRangeReducer.canonicalQualityKey(targetQuality),
            minMb = (minGb * 1024.0).toInt().coerceAtLeast(100),
            maxMb = (maxGb * 1024.0).toInt().coerceAtLeast(200),
            strictSize = strictSize,
            limitEnabled = limitEnabled,
        )
        PrefsStore.setSizeRangeSpec(spec, isSeries = true)
        AppLogger.dl("series-dl: hop=1 enqueueSeasonBatchDownloads -> appScope title='$seriesTitle' eps=${episodes.size} q=$targetQuality lang=$targetLanguage")

        DownloadManager.enqueueBatch(
            context = appCtx,
            episodes = episodes,
            meta = meta,
            seriesTitle = seriesTitle,
            repository = repository,
            targetQuality = targetQuality,
            targetLanguage = targetLanguage,
            sizeRangeSpec = spec,
            initialStreamsByEp = initialStreamsByEp,
            initialFetchStates = initialFetchStates,
            saveLocationType = saveLocationType,
            saveTreeUri = saveTreeUri,
            verifyFn = { stream, ep ->
                val streamBase = meta?.imdbId?.takeIf { it.startsWith("tt", ignoreCase = true) }
                    ?: meta?.id?.ifBlank { currentId }
                    ?: currentId
                val epTargetId = ep.id.takeIf { it.isNotBlank() }
                    ?: "$streamBase:${ep.seasonNumber}:${ep.episodeNumber}"
                verifyStreamBeforeStart(stream, forDownload = true, targetIdOverride = epTargetId)
            },
        )
    }

    fun openActorCredits(actor: CastMember) {
        _uiState.value = _uiState.value.copy(
            selectedActor = actor,
            isActorLoading = true,
            actorCredits = null,
        )
        viewModelScope.launch {
            val result = try {
                repository.fetchPersonCredits(actor.name)
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Exception) {
                PersonCreditsResponse(
                    person = PersonInfo(
                        name = actor.name,
                        photo = actor.bestPhoto,
                    ),
                    cast = emptyList(),
                )
            }
            _uiState.value = _uiState.value.copy(
                actorCredits = result,
                isActorLoading = false,
            )
        }
    }

    fun closeActorModal() {
        _uiState.value = _uiState.value.copy(
            selectedActor = null,
            actorCredits = null,
            isActorLoading = false,
        )
    }

    private fun loadStreams(
        type: String,
        streamId: String,
        label: String?,
        forceRefresh: Boolean = false,
    ) {
        streamsJob?.cancel()
        _uiState.value = _uiState.value.copy(
            selectedEpisodeId = streamId,
            selectedEpisodeLabel = label,
            isStreamsLoading = true,
            streamsError = null,
            streams = emptyList(),
            selectedStreamUrl = null,
            addonStatuses = emptyList(),
            selectedAddonFilterId = null,
            showAllStreams = true,
            subtitles = emptyList(),
            selectedSubtitle = null,
        )

        streamsJob = viewModelScope.launch {
            val subsDeferred = async {
                try {
                    repository.fetchSubtitles(type, streamId, meta = _uiState.value.meta)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    emptyList()
                }
            }
            try {
                val isSeriesTarget = type.equals("series", ignoreCase = true) || type.equals("tv", ignoreCase = true)
                val onBatchCallback: suspend (List<com.sakib.mymoviehouse.data.model.Stream>) -> Unit = { batch ->
                    val resolvedBatch = batch.mapNotNull { StreamUrlResolver.resolve(it) }
                    if (resolvedBatch.isNotEmpty()) {
                        val merged = (_uiState.value.streams + resolvedBatch)
                        val autoPick = _uiState.value.selectedStreamUrl
                            ?: pickPreferredStreamUrl(merged, isSeriesTarget)
                        val sorted = StreamUrlResolver.sortStreamsForResourceBox(merged, autoPick)
                        AppLogger.streams("onStreamsBatch raw=${batch.size} resolved=${resolvedBatch.size} displayed=${sorted.size}")
                        _uiState.value = _uiState.value.copy(
                            streams = sorted,
                            selectedStreamUrl = autoPick,
                        )
                    }
                }
                val onStatusCallback: suspend (AddonScanStatus) -> Unit = { status ->
                    val currentList = _uiState.value.addonStatuses.toMutableList()
                    val idx = currentList.indexOfFirst { it.id == status.id }
                    if (idx >= 0) currentList[idx] = status else currentList.add(status)
                    _uiState.value = _uiState.value.copy(addonStatuses = currentList)
                }
                val rawStreams = if (forceRefresh) {
                    repository.refreshStreamsStreaming(
                        type = type,
                        id = streamId,
                        meta = _uiState.value.meta,
                        onStreamsBatch = onBatchCallback,
                        onAddonStatus = onStatusCallback,
                    )
                } else {
                    repository.fetchStreamsStreaming(
                        type = type,
                        id = streamId,
                        meta = _uiState.value.meta,
                        onStreamsBatch = onBatchCallback,
                        onAddonStatus = onStatusCallback,
                    )
                }

                val allResolved = _uiState.value.streams + rawStreams.mapNotNull { StreamUrlResolver.resolve(it) }
                val finalSelected = _uiState.value.selectedStreamUrl
                    ?: pickPreferredStreamUrl(allResolved, isSeriesTarget)
                val sortedFinal = StreamUrlResolver.sortStreamsForResourceBox(allResolved, finalSelected)
                AppLogger.streams("loadStreams complete id=$streamId raw=${rawStreams.size} totalDisplayed=${sortedFinal.size} playable=${sortedFinal.count { it.isPlayable }}")
                val subs = subsDeferred.await()
                val firstErrorReason = if (sortedFinal.isEmpty()) {
                    _uiState.value.addonStatuses.firstOrNull { it.status == "error" && !it.error.isNullOrBlank() }?.error
                } else null
                _uiState.value = _uiState.value.copy(
                    streams = sortedFinal,
                    selectedStreamUrl = finalSelected,
                    subtitles = subs,
                    selectedSubtitle = subs.firstOrNull { it.name.contains("english", true) } ?: subs.firstOrNull(),
                    isStreamsLoading = false,
                    streamsError = firstErrorReason,
                )
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLogger.streamsError("loadStreams failed id=$streamId", e)
                _uiState.value = _uiState.value.copy(
                    isStreamsLoading = false,
                    streamsError = ApiErrorParser.format(e, "Streams error"),
                )
            }
        }
    }

    override fun onCleared() {
        castEnrichJob?.cancel()
        trailerJob?.cancel()
        streamsJob?.cancel()
        episodesJob?.cancel()
        seasonPrefetchJob?.cancel()
        super.onCleared()
    }
}
