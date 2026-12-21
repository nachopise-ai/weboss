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
import com.metrolist.shared.model.SearchFilter
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.isPodcast
import com.metrolist.shared.settings.BlockedContent
import com.metrolist.shared.state.GlobalYouTubeRepository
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

internal data class DjSession(val songs: List<SongItem>, val model: DjModel = DjModel.Local)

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
        val prompt = """
            You plan a music queue using searches, not track IDs. Convert the listener's
            request below to 1 to 3 short search queries in the requested order, one
            per line, without numbering, markdown, or prose. Keep genres, artists, eras,
            and mood changes. Reply NO_MUSIC if the request is unrelated to music playback.
            Listener request:
            $phrase
        """.trimIndent()
        val cloud = apiKey?.let { DjGemini.interpret(it, prompt) }
        if (cloud.equals("NO_MUSIC", ignoreCase = true)) return DjSession(emptyList())
        val cloudQueries = readDjQueries(cloud)
        if (apiKey != null && cloudQueries == null) onCloudUnavailable()
        val nano = if (cloudQueries == null) withTimeoutOrNull(8_000) {
            withModel<String?>(null) { model, status ->
                if (status != FeatureStatus.AVAILABLE) return@withModel null
                val input = generateContentRequest(TextPart(prompt)) {
                    maxOutputTokens = 64
                    temperature = 0.1f
                    enableThinking = false
                }
                model.generateContent(input).candidates.firstOrNull()?.text?.trim()
            }
        } else null
        if (nano.equals("NO_MUSIC", ignoreCase = true)) return DjSession(emptyList())
        val nanoQueries = readDjQueries(nano)
        val steps = cloudQueries ?: nanoQueries ?: fallbackDjQueries(phrase)
        val repository = GlobalYouTubeRepository.instance
        val blocked = BlockedContent.snapshot()
        val results = coroutineScope {
            steps.map { query ->
                async {
                    withTimeoutOrNull(8_000) {
                        attempt(emptyList<SongItem>()) {
                            repository.searchFiltered(query, SearchFilter.SONG, recordSearchHistory = false)
                                .items.filterIsInstance<SongItem>()
                                .filter { !it.isPodcast && !it.isUnavailable && !blocked.isBlocked(it) }
                        }
                    }.orEmpty()
                }
            }.awaitAll()
        }
        val seen = mutableSetOf<String>()
        val limit = if (steps.size == 1) 18 else 6
        val songs = results.flatMap { section ->
            section.asSequence().filter { seen.add(it.id) }.take(limit).toList()
        }
        val model = when {
            cloudQueries != null -> DjModel.Cloud
            nanoQueries != null -> DjModel.Nano
            else -> DjModel.Local
        }
        return DjSession(songs, model)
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

internal fun readDjQueries(output: String?): List<String>? =
    output?.lineSequence()?.map(String::trim)?.filter(String::isNotEmpty)?.toList()?.takeIf { lines ->
        lines.size in 1..3 && lines.all { it.length <= 100 && it.any(Char::isLetterOrDigit) && '`' !in it }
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
