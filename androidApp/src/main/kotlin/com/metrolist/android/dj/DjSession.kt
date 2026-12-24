// SPDX-License-Identifier: GPL-3.0-only
// Seed-based radio and artist spreading adapted from Pablo Soage's Rustify v5.7.0-beta.
// https://github.com/PabloSoage/Rustify/blob/v5.7.0-beta/sharedUi/src/commonMain/kotlin/com/varuna/rustify/dj/DjEngine.kt
package com.metrolist.android.dj

import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.db.entities.PlaylistSongMap
import com.metrolist.shared.db.entities.toSongItem
import com.metrolist.shared.db.hasCompleteStoredSongs
import com.metrolist.shared.db.historySong
import com.metrolist.shared.db.upsertHistorySong
import com.metrolist.shared.db.visibleHistoryPage
import com.metrolist.shared.db.withDatabaseTransaction
import com.metrolist.shared.db.wrappedStatisticsSnapshot
import com.metrolist.shared.model.ArtistItem
import com.metrolist.shared.model.HistorySortMode
import com.metrolist.shared.model.SearchFilter
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.SortDirection
import com.metrolist.shared.model.isPodcast
import com.metrolist.shared.model.withDownloadsPlayable
import com.metrolist.shared.playlist.PlaylistChanges
import com.metrolist.shared.playlist.createStoredLocalPlaylist
import com.metrolist.shared.settings.BlockedContent
import com.metrolist.shared.state.GlobalYouTubeRepository
import java.util.Calendar
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

private val artistSeparator = Regex(" (?:de|por|by) ")

internal enum class DjMood { Personal, Chill, Party }

internal data class DjSession(
    val songs: List<SongItem>,
    val historyOnly: Boolean = false,
    val savePlaylist: Boolean = false,
    val artistSuggestion: String? = null,
    val usedGemini: Boolean = false,
)

internal class DjPlanner(private val database: MusicDatabase) {
    suspend fun prepareRequest(
        request: String,
        current: SongItem?,
        online: Boolean,
        apiKey: String? = null,
        onCloudUnavailable: () -> Unit = {},
    ): DjSession {
        val phrase = request.trim().take(240)
        if (phrase.none(Char::isLetterOrDigit)) return DjSession(emptyList())
        val playlistContents = djPlaylistContents(phrase)
        val localSteps = localDjPlan(playlistContents ?: phrase)
        val directHistory = localSteps.any { it.source == DjSource.History }
        val cloudPlan = if (apiKey != null && online && !directHistory &&
            localSteps.any { it.source == DjSource.SongOrArtist || it.source == DjSource.Mood }
        ) {
            val response = DjGemini.interpret(apiKey, "$DJ_CLOUD_INSTRUCTIONS\nRequest: ${playlistContents ?: phrase}")
            if (response == null) onCloudUnavailable()
            if (response.equals("NONE", ignoreCase = true)) return DjSession(emptyList())
            response?.let { readGeminiDjPlan(it, localSteps) }
        } else null
        val steps = cloudPlan ?: localSteps
        val session = execute(steps, current, online, savingPlaylist = playlistContents != null)
        val history = steps.singleOrNull()?.history
        val suggestion = history?.takeIf { it.byArtist && session.songs.isEmpty() }
            ?.let { attempt(null) { suggestHistoryArtist(it) } }
        return session.copy(savePlaylist = playlistContents != null, artistSuggestion = suggestion, usedGemini = cloudPlan != null)
    }

    suspend fun savePlaylist(name: String, songs: List<SongItem>) {
        require(songs.isNotEmpty())
        val id = database.withDatabaseTransaction {
            val playlist = createStoredLocalPlaylist(database, name).getOrThrow()
            val dao = database.dao()
            songs.forEachIndexed { index, song ->
                dao.upsertHistorySong(song)
                dao.insert(PlaylistSongMap(playlistId = playlist.id, songId = song.id, position = index))
            }
            playlist.id
        }
        PlaylistChanges.notifyChanged(id)
    }

    suspend fun prepare(mood: DjMood, current: SongItem?, online: Boolean): DjSession {
        val step = when (mood) {
            DjMood.Personal -> DjMusicStep(DjSource.Personal, limit = 24)
            DjMood.Chill -> DjMusicStep(DjSource.Mood, limit = 24, query = DjVibe.Chill.search)
            DjMood.Party -> DjMusicStep(DjSource.Mood, limit = 24, query = DjVibe.Party.search)
        }
        return execute(listOf(step), current, online)
    }

    private suspend fun execute(
        steps: List<DjMusicStep>,
        current: SongItem?,
        online: Boolean,
        savingPlaylist: Boolean = false,
    ): DjSession = coroutineScope {
        val blocked = BlockedContent.snapshot()
        val downloads = if (!online || steps.any { it.downloadedOnly }) async {
            database.dao().downloadedSongsByCreateDateAsc().first().asReversed().map { it.toSongItem() }
        } else null

        val sections = steps.map { step ->
            async {
                withTimeoutOrNull(12_000) {
                    attempt(emptyList<SongItem>()) {
                        val offlineOnly = !online || step.downloadedOnly
                        val local = if (offlineOnly) downloads?.await().orEmpty() else emptyList()
                        val ids = local.mapTo(hashSetOf(), SongItem::id)
                        fun playable(song: SongItem) = !song.isPodcast && !blocked.isBlocked(song) &&
                            if (step.downloadedOnly || (offlineOnly && !savingPlaylist)) {
                                song.id in ids
                            } else {
                                !song.isUnavailable || song.id in ids
                            }
                        val candidates = when (step.source) {
                            DjSource.SongOrArtist -> resolveExact(step, offlineOnly, local, ::playable)
                            DjSource.Artist -> resolveArtist(step.query, offlineOnly, local, ::playable)
                            DjSource.Radio -> {
                                val anchor = resolveExact(step, offlineOnly, local, ::playable).firstOrNull()
                                if (anchor == null) emptyList() else if (offlineOnly) {
                                    val genre = normalizeDjWords(anchor.genre.orEmpty())
                                    local.filter { it.id != anchor.id && (it.hasArtist(anchor.artists.firstOrNull()?.name.orEmpty()) ||
                                        (genre.isNotEmpty() && normalizeDjWords(it.genre.orEmpty()) == genre)) }
                                } else mixRadio(anchor)
                            }
                            DjSource.History -> loadHistory(checkNotNull(step.history), step.limit, !offlineOnly, ::playable)
                            DjSource.Playlist -> loadPlaylist(step.query, !offlineOnly)
                            DjSource.Downloads -> if (step.artist.isEmpty()) local else local.filter { it.hasArtist(step.artist) }
                            DjSource.Recap -> loadRecap(step.query)
                            DjSource.Likes -> database.dao().likedSongsByCreateDateAsc().first().asReversed().map { it.toSongItem() }
                            DjSource.Mood -> moodMix(step.query, offlineOnly, local, ::playable)
                            DjSource.Personal -> personalMix(current, offlineOnly, local, step.query == "discover", ::playable)
                        }
                        val valid = candidates.filter(::playable).distinctBy(SongItem::id)
                        val ordered = if (step.source in setOf(DjSource.Radio, DjSource.Mood, DjSource.Personal)) {
                            spreadDjArtists(valid) { it.artists.firstOrNull()?.let { artist -> artist.id ?: normalizeDjWords(artist.name) } }
                        } else {
                            valid
                        }
                        ordered.take(step.limit).withDownloadsPlayable(ids)
                    }
                }.orEmpty()
            }
        }.awaitAll()
        val seen = mutableSetOf<String>()
        val queue = mutableListOf<SongItem>()
        sections.forEachIndexed { index, songs ->
            val reserve = sections.drop(index + 1).count { it.isNotEmpty() }
            queue += songs.asSequence().filter { seen.add(it.id) }.take((24 - queue.size - reserve).coerceAtLeast(0)).toList()
        }
        val historyOnly = steps.isNotEmpty() && steps.all { it.source == DjSource.History }
        DjSession(queue, historyOnly)
    }

    private suspend fun resolveExact(
        step: DjMusicStep,
        offline: Boolean,
        local: List<SongItem>,
        playable: (SongItem) -> Boolean,
    ): List<SongItem> {
        val candidates = (if (offline) local else attempt(emptyList()) { searchSongs(step.query) }).filter(playable)
        candidates.firstOrNull { it.hasTitle(step.query) }?.let { return listOf(it) }
        for (separator in artistSeparator.findAll(step.query)) {
            val title = step.query.substring(0, separator.range.first)
            val artist = step.query.substring(separator.range.last + 1)
            candidates.firstOrNull { it.hasTitle(title) && it.hasArtist(artist) }?.let { return listOf(it) }
        }
        return candidates.filter { it.hasArtist(step.query) }.ifEmpty {
            resolveArtist(step.query, offline, local, playable)
        }
    }

    private suspend fun resolveArtist(
        name: String,
        offline: Boolean,
        local: List<SongItem>,
        playable: (SongItem) -> Boolean,
    ): List<SongItem> {
        if (offline) return local.filter { it.hasArtist(name) }
        val repo = GlobalYouTubeRepository.instance
        val artist = attempt(null) {
            repo.searchFiltered(name, SearchFilter.ARTIST, recordSearchHistory = false)
                .items.filterIsInstance<ArtistItem>().firstOrNull { normalizeDjWords(it.title) == name }
        }
        val top = if (artist == null) emptyList() else attempt(emptyList()) { repo.getArtistSongs(artist.id) }
        return top.filter { playable(it) && it.hasArtist(name) }
            .ifEmpty { searchSongs(name).filter { it.hasArtist(name) } }
    }

    private suspend fun moodMix(
        query: String,
        offline: Boolean,
        local: List<SongItem>,
        playable: (SongItem) -> Boolean,
    ): List<SongItem> {
        if (offline) {
            val vibe = DjVibe.entries.firstOrNull { it.search == query }
            return local.filter {
                val genre = normalizeDjWords(it.genre.orEmpty())
                vibe?.offlineGenres?.containsMatchIn(genre) ?: (genre.isNotEmpty() && query.startsWith(genre))
            }
        }
        val seeds = searchSongs(query).filter(playable)
        val seed = seeds.firstOrNull() ?: return emptyList()
        return seeds.take(3) + mixRadio(seed) + seeds
    }

    private suspend fun personalMix(
        current: SongItem?,
        offline: Boolean,
        local: List<SongItem>,
        discover: Boolean,
        playable: (SongItem) -> Boolean,
    ): List<SongItem> {
        val dao = database.dao()
        val recent = System.currentTimeMillis() - 30L * 24 * 60 * 60 * 1_000
        val played = dao.mostPlayedSongs(recent, limit = 24).first().map { it.toSongItem() }
        val liked = dao.likedSongsByCreateDateAsc().first().asReversed().take(24).map { it.toSongItem() }
        val familiar = (played + liked).filter(playable).distinctBy(SongItem::id)
        if (offline) {
            val familiarIds = familiar.mapTo(hashSetOf(), SongItem::id)
            return if (discover) local.filterNot { it.id in familiarIds } else familiar + local
        }
        val seeds = (listOfNotNull(current) + familiar).filter { playable(it) && !it.isLocal && !it.isUploaded }
            .distinctBy { it.artists.firstOrNull()?.id ?: it.artists.firstOrNull()?.name ?: it.id }
            .take(3)
        val radio = coroutineScope { seeds.map { async { mixRadio(it) } }.awaitAll() }
            .flatMap { it.take(12) }
        if (discover) {
            val familiarIds = (played + liked).mapTo(hashSetOf(), SongItem::id)
            return radio.filterNot { it.id in familiarIds || it.id == current?.id }
        }
        return (familiar.take(3) + radio + familiar).filterNot { it.id == current?.id }
    }

    private suspend fun searchSongs(query: String): List<SongItem> =
        GlobalYouTubeRepository.instance.searchFiltered(query, SearchFilter.SONG, recordSearchHistory = false)
            .items.filterIsInstance<SongItem>()

    private suspend fun mixRadio(seed: SongItem): List<SongItem> =
        withTimeoutOrNull(6_000) { attempt(emptyList()) { GlobalYouTubeRepository.instance.startRadio(seed.id) } }.orEmpty()

    private suspend fun loadHistory(
        request: DjHistoryRequest,
        limit: Int,
        online: Boolean,
        playable: (SongItem) -> Boolean,
    ): List<SongItem> {
        val rows = database.visibleHistoryPage(
            limit = 100, offset = 0, query = request.lookupTerm, sortMode = HistorySortMode.NEWEST,
            direction = SortDirection.DESCENDING, catalogArtistIds = true,
        )
        val songs = mutableListOf<SongItem>()
        for (row in rows) {
            if (!request.matches(row.title, row.artistNames ?: row.artists.split(", "))) continue
            val song = database.historySong(row.id) ?: continue
            if (playable(song)) songs += song
            if (songs.size == limit) break
        }
        val repo = GlobalYouTubeRepository.instance
        if (songs.isNotEmpty() || !online || !repo.isHistorySyncEnabled()) return songs
        return withTimeoutOrNull(5_000) {
            attempt(emptyList()) {
                repo.getHistory().map { it.song }.filter { request.matches(it.title, it.artists.map { artist -> artist.name }) && playable(it) }
                    .distinctBy(SongItem::id).take(limit)
            }
        }.orEmpty()
    }

    private suspend fun suggestHistoryArtist(request: DjHistoryRequest): String? {
        val number = request.lookupTerm.takeIf { it.isNotEmpty() && it.all(Char::isDigit) } ?: return null
        return database.visibleHistoryPage(
            limit = 100, offset = 0, query = number, sortMode = HistorySortMode.NEWEST,
            direction = SortDirection.DESCENDING, catalogArtistIds = true,
        ).flatMap { it.artistNames ?: it.artists.split(", ") }
            .filter { number in normalizeDjWords(it).split(' ') && normalizeDjWords(it) != request.target }
            .distinctBy(::normalizeDjWords)
            .singleOrNull()
    }

    private suspend fun loadPlaylist(name: String, online: Boolean): List<SongItem> {
        val dao = database.dao()
        val playlists = dao.playlistsByUpdatedDateAsc().first().asReversed()
        val match = playlists.firstOrNull { normalizeDjWords(it.title) == name }?.playlist ?: return emptyList()
        val saved = dao.playlistSongs(match.id).first().filter { it.songs.isNotEmpty() }.map { it.toSongItem() }
        val browseId = match.browseId ?: return saved
        if (!online || match.hasCompleteStoredSongs(saved)) return saved
        return attempt(saved) {
            GlobalYouTubeRepository.instance.getPlaylist(browseId).values.flatten().filterIsInstance<SongItem>().ifEmpty { saved }
        }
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
        return database.wrappedStatisticsSnapshot(since, minOf(range.timeInMillis - 1, now.timeInMillis)).songItems
    }
}

private fun SongItem.hasArtist(name: String): Boolean =
    name.isNotEmpty() && (artists + canonicalArtists.orEmpty()).any { normalizeDjWords(it.name) == name }

private fun SongItem.hasTitle(name: String): Boolean =
    normalizeDjWords(title) == name || canonicalTitle?.let { normalizeDjWords(it) == name } == true

internal fun <T> spreadDjArtists(tracks: List<T>, artist: (T) -> String?): List<T> {
    val groups = tracks.groupBy { artist(it) }.mapValues { (_, items) -> ArrayDeque(items) }.toMutableMap()
    return buildList {
        while (groups.isNotEmpty()) {
            val batches = groups.entries.iterator()
            while (batches.hasNext()) {
                val batch = batches.next().value
                add(batch.removeFirst())
                if (batch.isEmpty()) batches.remove()
            }
        }
    }
}

private suspend fun <T> attempt(fallback: T, action: suspend () -> T): T =
    try {
        action()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        fallback
    }
