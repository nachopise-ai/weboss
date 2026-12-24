package com.metrolist.android.dj

internal const val DJ_CLOUD_INSTRUCTIONS = """Interpret the music request. Return up to 5 lines in order: source|count|collection|query|offline.
S=exact title (or title by artist), A=exact artist, M=genre/mood search, H=listening history, P=saved playlist, D=downloads, R=recap, L=liked songs.
Count is 1–18; use 1 for one track. For P, collection is the playlist name; for R, the year or blank; otherwise leave collection blank.
Query names the title, artist or mood; leave blank when unfiltered. For H use only the song or artist as query, not the rest of the sentence.
Offline is 1 to require a download, 0 otherwise. Keep all explicit titles, artists, numbers, and sources. Do not invent titles or artists.
Return only the lines, or NONE if this is not a music request."""

internal fun readGeminiDjPlan(output: String, localSteps: List<DjMusicStep>): List<DjMusicStep>? {
    val lines = output.lineSequence().map(String::trim).filter(String::isNotEmpty).toList()
    if (lines.size !in 1..5) return null
    val steps = lines.map { line ->
        val fields = line.split('|').map(String::trim)
        if (fields.size != 5 || fields.any { it.length > 100 }) return null
        val (code, count, collection, query, offline) = fields
        val source = when (code.uppercase()) {
            "S" -> DjSource.SongOrArtist
            "A" -> DjSource.Artist
            "M" -> DjSource.Mood
            "H" -> DjSource.History
            "P" -> DjSource.Playlist
            "D" -> DjSource.Downloads
            "R" -> DjSource.Recap
            "L" -> DjSource.Likes
            else -> return null
        }
        val limit = count.toIntOrNull()?.takeIf { it in 1..18 } ?: return null
        if (offline != "0" && offline != "1") return null
        val cleanQuery = normalizeDjWords(query)
        if (source in setOf(DjSource.SongOrArtist, DjSource.Artist, DjSource.Mood) && cleanQuery.isEmpty()) return null
        val history = if (source == DjSource.History) {
            DjHistoryRequest(cleanQuery, djLookupTerm(cleanQuery, query), byArtist = false, single = limit == 1)
        } else null
        DjMusicStep(
            source = source,
            limit = limit,
            query = when (source) {
                DjSource.Playlist, DjSource.Recap -> normalizeDjWords(collection)
                else -> cleanQuery
            },
            artist = if (source == DjSource.Downloads) cleanQuery else "",
            downloadedOnly = offline == "1" || source == DjSource.Downloads,
            history = history,
        )
    }
    val knownSources = localSteps.filter { it.source in setOf(DjSource.History, DjSource.Playlist, DjSource.Downloads, DjSource.Recap, DjSource.Likes) }
    return steps.distinct().takeIf { plan ->
        knownSources.all { known ->
            plan.any { it.source == known.source && it.query == known.query && it.history?.target == known.history?.target }
        } && (!localSteps.any(DjMusicStep::downloadedOnly) || plan.all(DjMusicStep::downloadedOnly))
    }
}
