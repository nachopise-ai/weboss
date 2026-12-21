package com.metrolist.android.dj

import android.os.Build
import android.util.Log
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.prompt.Generation
import com.google.mlkit.genai.prompt.GenerativeModel
import com.google.mlkit.genai.prompt.ModelPreference
import com.google.mlkit.genai.prompt.TextPart
import com.google.mlkit.genai.prompt.generateContentRequest
import com.google.mlkit.genai.prompt.generationConfig
import com.google.mlkit.genai.prompt.modelConfig
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.db.entities.toSongItem
import com.metrolist.shared.db.historySong
import com.metrolist.shared.db.hasCompleteStoredSongs
import com.metrolist.shared.db.visibleHistoryPage
import com.metrolist.shared.db.wrappedStatisticsSnapshot
import com.metrolist.shared.model.HistorySortMode
import com.metrolist.shared.model.SearchFilter
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.SortDirection
import com.metrolist.shared.model.isPodcast
import com.metrolist.shared.model.withDownloadsPlayable
import com.metrolist.shared.settings.BlockedContent
import com.metrolist.shared.state.GlobalYouTubeRepository
import java.util.Calendar
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

internal enum class DjMood(val catalogQuery: String, val description: String) {
    Personal("popular songs", "a varied mix based on the listener's taste"),
    Chill("chill lofi relaxing songs", "a mellow, relaxed mix"),
    Party("dance party pop songs", "an energetic dance mix"),
}

internal enum class DjModel { Local, Nano, Cloud }

internal data class DjSession(
    val songs: List<SongItem>,
    val model: DjModel = DjModel.Local,
    val historyOnly: Boolean = false,
)

internal class DjPlanner(private val database: MusicDatabase) {
    suspend fun modelStatus(): Int = withModel(FeatureStatus.UNAVAILABLE) { _, status -> status }

    suspend fun downloadModel(): Boolean =
        withModel(false) { model, status ->
            if (status == FeatureStatus.AVAILABLE) return@withModel true
            if (status == FeatureStatus.UNAVAILABLE) return@withModel false
            model.download().collect {}
            model.checkStatus() == FeatureStatus.AVAILABLE
        }

    suspend fun prepareRequest(request: String, apiKey: String?, onCloudUnavailable: () -> Unit): DjSession {
        val phrase = request.trim().take(240)
        if (phrase.none(Char::isLetterOrDigit)) return DjSession(emptyList())
        val mentioned = mentionedDjSources(phrase)
        if (mentioned == setOf(DjSource.History) && fallbackDjQueries(phrase).size == 1) {
            readDjHistoryRequest(phrase)?.let {
                return DjSession(loadHistory(it, if (it.single) 1 else 18), historyOnly = true)
            }
        }
        directDjStep(phrase, mentioned)?.let { return executePlan(listOf(it), DjModel.Local) }

        val response = apiKey?.let {
            DjGemini.interpret(it, "$DJ_PLAN_INSTRUCTIONS\nRequest: $phrase", maxOutputTokens = if (mentioned.size >= 3) 144 else 96)
        }
        if (response.equals("NONE", ignoreCase = true)) return DjSession(emptyList())
        val plan = readDjPlan(response, mentioned)
        if (plan != null) return executePlan(plan, DjModel.Cloud)
        if (apiKey != null && response == null) onCloudUnavailable()
        if (mentioned.isNotEmpty()) return DjSession(emptyList(), historyOnly = mentioned == setOf(DjSource.History))

        val queries = fallbackDjQueries(phrase)
        val limit = when {
            queries.size > 1 -> 6
            isSingleDjSong(phrase) -> 1
            else -> 18
        }
        return executePlan(queries.map { DjMusicStep(DjSource.Catalog, limit, query = it) }, DjModel.Local)
    }

    private suspend fun executePlan(steps: List<DjMusicStep>, model: DjModel): DjSession = coroutineScope {
        val repository = GlobalYouTubeRepository.instance
        val blocked = BlockedContent.snapshot()
        val downloads = if (steps.any { it.downloadedOnly || it.source == DjSource.Downloads }) {
            async {
                attempt(emptyList()) { database.dao().downloadedSongsByCreateDateAsc().first().asReversed().map { it.toSongItem() } }
            }
        } else null
        val results = steps.map { step ->
            async {
                withTimeoutOrNull(8_000) {
                    attempt(emptyList<SongItem>()) {
                        val requireDownloads = step.downloadedOnly || step.source == DjSource.Downloads
                        val downloaded = if (requireDownloads) downloads?.await().orEmpty() else emptyList()
                        val downloadIds = if (requireDownloads) downloaded.mapTo(hashSetOf(), SongItem::id) else null
                        fun playable(song: SongItem) =
                            (downloadIds == null || song.id in downloadIds) &&
                                !song.isPodcast && (!song.isUnavailable || downloadIds != null) && !blocked.isBlocked(song)
                        val candidates = when (step.source) {
                            DjSource.Catalog -> if (requireDownloads) downloaded else {
                                val results = repository.searchFiltered(step.query, SearchFilter.SONG, recordSearchHistory = false)
                                    .items.filterIsInstance<SongItem>()
                                val name = normalizeDjWords(step.query)
                                results.filter { song ->
                                    normalizeDjWords(song.title) == name || song.artists.any { normalizeDjWords(it.name) == name }
                                }.ifEmpty { results }
                            }
                            DjSource.History -> {
                                val target = normalizeDjWords(step.query)
                                loadHistory(DjHistoryRequest(target, djLookupTerm(target, step.query), false, step.limit == 1), step.limit, ::playable)
                            }
                            DjSource.Playlist -> loadPlaylist(step.collection)
                            DjSource.Downloads -> downloaded
                            DjSource.Recap -> loadRecap(step.collection)
                            DjSource.Likes -> database.dao().likedSongsByCreateDateAsc().first().asReversed().map { it.toSongItem() }
                        }
                        val filter = normalizeDjWords(step.query)
                        candidates.asSequence().filter(::playable).filter { song ->
                            (step.source == DjSource.Catalog && !requireDownloads) || step.source == DjSource.History || filter.isEmpty() ||
                                (listOf(song.title) + song.artists.map { it.name }).any {
                                    " ${normalizeDjWords(it)} ".contains(" $filter ")
                                }
                        }.distinctBy(SongItem::id).take(step.limit).toList().withDownloadsPlayable(downloadIds.orEmpty())
                    }
                }.orEmpty()
            }
        }.awaitAll()
        val seen = mutableSetOf<String>()
        val songs = mutableListOf<SongItem>()
        results.forEachIndexed { index, section ->
            val laterSections = results.drop(index + 1).count { it.isNotEmpty() }
            songs += section.asSequence().filter { seen.add(it.id) }
                .take((24 - songs.size - laterSections).coerceAtLeast(0)).toList()
        }
        DjSession(songs, model, historyOnly = steps.isNotEmpty() && steps.all { it.source == DjSource.History })
    }

    private suspend fun loadHistory(
        request: DjHistoryRequest,
        limit: Int,
        allowed: (SongItem) -> Boolean = { !it.isUnavailable },
    ): List<SongItem> {
        val blocked = BlockedContent.snapshot()
        fun eligible(song: SongItem) = !song.isPodcast && !blocked.isBlocked(song) && allowed(song)
        val candidates = database.visibleHistoryPage(
            limit = 100,
            offset = 0,
            query = request.lookupTerm,
            sortMode = HistorySortMode.NEWEST,
            direction = SortDirection.DESCENDING,
            catalogArtistIds = true,
        )
        val songs = mutableListOf<SongItem>()
        for (entry in candidates) {
            if (!request.matches(entry.title, entry.artistNames ?: entry.artists.split(", "))) continue
            val song = database.historySong(entry.id) ?: continue
            if (eligible(song)) songs += song
            if (songs.size >= limit) break
        }
        val repository = GlobalYouTubeRepository.instance
        if (songs.isEmpty() && repository.isHistorySyncEnabled()) {
            val synced = withTimeoutOrNull(5_000) {
                attempt(emptyList()) { repository.getHistory().map { it.song } }
            }.orEmpty()
            songs += synced.asSequence()
                .filter { request.matches(it.title, it.artists.map { artist -> artist.name }) && eligible(it) }
                .distinctBy(SongItem::id)
                .take(limit)
                .toList()
        }
        return songs
    }

    private suspend fun loadPlaylist(name: String): List<SongItem> {
        val normalized = normalizeDjWords(name)
        val dao = database.dao()
        val playlists = dao.playlistsByUpdatedDateAsc().first().asReversed()
        if (normalized.isEmpty()) {
            return buildList {
                for (playlist in playlists) {
                    addAll(dao.playlistSongs(playlist.id).first().filter { it.songs.isNotEmpty() }.map { it.toSongItem() })
                }
            }
        }
        val playlist = playlists.firstOrNull { normalizeDjWords(it.title) == normalized }?.playlist ?: return emptyList()
        val saved = dao.playlistSongs(playlist.id).first().filter { it.songs.isNotEmpty() }.map { it.toSongItem() }
        if (playlist.hasCompleteStoredSongs(saved)) return saved
        val browseId = playlist.browseId ?: return saved
        return GlobalYouTubeRepository.instance.getPlaylist(browseId).values.flatten().filterIsInstance<SongItem>().ifEmpty { saved }
    }

    private suspend fun loadRecap(yearText: String): List<SongItem> {
        val now = Calendar.getInstance()
        val currentYear = now.get(Calendar.YEAR)
        val year = yearText.toIntOrNull() ?: currentYear
        if (year !in 1900..currentYear) return emptyList()
        val range = Calendar.getInstance().apply {
            clear()
            set(year, Calendar.JANUARY, 1)
        }
        val since = range.timeInMillis
        range.add(Calendar.YEAR, 1)
        val until = minOf(range.timeInMillis - 1, now.timeInMillis)
        return database.wrappedStatisticsSnapshot(since, until).songItems
    }

    suspend fun prepare(mood: DjMood, current: SongItem?): DjSession {
        val repository = GlobalYouTubeRepository.instance
        val blocked = BlockedContent.snapshot()
        fun eligible(song: SongItem) = !song.isPodcast && !song.isUnavailable && !blocked.isBlocked(song)

        val favorites = if (mood == DjMood.Personal) {
            database.dao().likedSongsByCreateDateAsc().first().asReversed().asSequence()
                .map { it.toSongItem() }.filter(::eligible).take(16).toList()
        } else {
            emptyList()
        }
        val history = if (mood == DjMood.Personal) {
            val monthAgo = System.currentTimeMillis() - 30L * 24 * 60 * 60 * 1_000
            database.dao().mostPlayedSongs(monthAgo, limit = 12).first().map { it.toSongItem() }.filter(::eligible)
        } else {
            emptyList()
        }
        val personal = (favorites + history).distinctBy(SongItem::id)
        val seed = if (mood == DjMood.Personal) current?.takeIf(::eligible) ?: personal.firstOrNull() else null
        val related: List<SongItem> = if (seed != null && !seed.isLocal && !seed.isUploaded) {
            withTimeoutOrNull(7_000) { attempt(emptyList()) { repository.startRadio(seed.id) } }.orEmpty()
        } else {
            emptyList()
        }
        val available = (related + personal).filter(::eligible).distinctBy(SongItem::id)
        val discovery: List<SongItem> = if (available.size < 6) {
            withTimeoutOrNull(7_000) {
                attempt(emptyList()) {
                    repository.searchFiltered(mood.catalogQuery, SearchFilter.SONG).items.filterIsInstance<SongItem>()
                }
            }.orEmpty()
        } else {
            emptyList()
        }
        val candidates = (available + discovery).filter(::eligible).distinctBy(SongItem::id)
            .sortedBy { it.id == current?.id }.take(24)
        if (candidates.size < 4) return DjSession(candidates)

        val order: List<Int> = withTimeoutOrNull(9_000) {
            withModel(emptyList()) { model, status ->
                if (status != FeatureStatus.AVAILABLE) return@withModel emptyList()
                val prompt = buildString {
                    appendLine("Pick and order 12 tracks for ${mood.description}. Vary adjacent artists.")
                    appendLine("Return only a comma-separated list of track numbers, no prose. Use each number at most once.")
                    candidates.forEachIndexed { index, song ->
                        val title = song.title.replace(Regex("[\\r\\n]+"), " ").take(75)
                        val artist = song.artists.firstOrNull()?.name.orEmpty().replace(Regex("[\\r\\n]+"), " ").take(45)
                        appendLine("${index + 1}. $title / $artist")
                    }
                }
                val request = generateContentRequest(TextPart(prompt)) {
                    maxOutputTokens = 48
                    temperature = 0.2f
                    enableThinking = false
                }
                val result = model.generateContent(request).candidates.firstOrNull()?.text.orEmpty()
                readDjTrackOrder(result, candidates.size)
            }
        }.orEmpty()
        if (order.size < 4) return DjSession(candidates)
        return DjSession((order.map(candidates::get) + candidates).distinctBy(SongItem::id), DjModel.Nano)
    }

    private suspend fun <T> withModel(
        fallback: T,
        action: suspend (GenerativeModel, Int) -> T,
    ): T {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return fallback
        return attempt(fallback) {
            val fast = attempt<GenerativeModel?>(null) {
                Generation.getClient(generationConfig {
                    modelConfig = modelConfig { preference = ModelPreference.FAST }
                })
            }
            if (fast != null) {
                try {
                    val status = attempt(FeatureStatus.UNAVAILABLE) { fast.checkStatus() }
                    if (status != FeatureStatus.UNAVAILABLE) return@attempt action(fast, status)
                } finally {
                    fast.close()
                }
            }
            val standard = Generation.getClient()
            try {
                val status = standard.checkStatus()
                if (status == FeatureStatus.UNAVAILABLE) Log.d("WeBossDj", "AICore reports the stable model unavailable")
                action(standard, status)
            } finally {
                standard.close()
            }
        }
    }
}

internal fun fallbackDjQueries(request: String): List<String> {
    val sequence = Regex("(?i)\\s*,?\\s*(?:;|\\by\\s+luego\\b|\\by\\s+despu[eé]s\\b|\\band\\s+then\\b|\\bluego\\b|\\bdespu[eé]s\\b|\\bthen\\b)\\s*,?\\s*")
    val prefix = Regex("(?i)^\\s*(?:(?:por favor|please)[, ]+)?(?:pon|p[oó]nme|reproduce|play|busca|quiero escuchar|me apetece escuchar)\\s+")
    val requests = sequence.split(request.trim(), limit = 3)
        .map { it.replace(prefix, "").trim(' ', ',', '.', '!', '¡', '?', '¿').take(100) }
        .filter { it.any(Char::isLetterOrDigit) }
    val first = requests.firstOrNull() ?: return emptyList()
    return requests.mapIndexed { index, part ->
        if (index > 0 && part.matches(Regex("(?i)(?:algo\\s+)?(?:m[aá]s\\s+)?(?:tranquil[oa]|suave|mellow|calm)"))) {
            "$first mellow".take(100)
        } else {
            part
        }
    }
}

internal fun readDjTrackOrder(output: String, trackCount: Int): List<Int> {
    val order = output.trim().removeSurrounding("[", "]")
    if (!order.matches(Regex("[0-9]+(?:[\\s,]+[0-9]+)*"))) return emptyList()
    return order.split(Regex("[\\s,]+")).mapNotNull { it.toIntOrNull()?.minus(1) }
        .filter { it in 0 until trackCount }.distinct()
}

private suspend fun <T> attempt(fallback: T, action: suspend () -> T): T =
    try {
        action()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        fallback
    }
