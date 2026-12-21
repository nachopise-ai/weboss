package com.metrolist.android.dj

internal enum class DjSource(val code: String) {
    Catalog("C"),
    History("H"),
    Playlist("P"),
    Downloads("D"),
    Recap("R"),
    Likes("L"),
}

internal data class DjMusicStep(
    val source: DjSource,
    val limit: Int,
    val collection: String = "",
    val query: String = "",
    val downloadedOnly: Boolean = false,
)

internal const val DJ_PLAN_INSTRUCTIONS = """Make a music playback plan. Return up to 5 lines, in playback order, as source|count|collection|query|offline.
C=YouTube Music search, H=already heard, P=saved playlist, D=downloaded music, R=Wrapped/Recap, L=liked tracks.
Count is 1 for one song, otherwise 1–18. Collection is the exact playlist name for P (blank to search saved playlists) or year for R, blank otherwise. Query is a short song title, artist name or catalog search; leave it blank when unfiltered. Offline is 1 to require a download, 0 otherwise. Apply it to the relevant source instead of adding a separate D line when the user wants an intersection. Keep artist names, titles and numbers. Output only the lines, or NONE for a nonmusic request."""

private val playlistMention = Regex("""\b(?:mis? (?:playlists?|listas?(?: de reproduccion)?)|(?:de la|en la) (?:playlist|lista)|my playlists?)\b""")
private val downloadsMention = Regex("""\b(?:descargad[ao]s?|descargas|sin conexion|downloaded|downloads|offline)\b""")
private val recapMention = Regex("""\b(?:recap|wrapped|resumen (?:musical|del ano|anual))\b""")
private val likesMention = Regex("""\b(?:mis favoritas|mis me gusta|las que me gustan|my likes|my liked songs)\b""")
private val directPlaylist = Regex("""^(?:ponme |pon |reproduce |quiero escuchar |play )?(?:mi playlist |mi lista(?: de reproduccion)? |my playlist )(.+)$""", RegexOption.IGNORE_CASE)
private val directCatalog = Regex("""^(?:ponme |pon |reproduce |play )([\p{L}\p{N} .'-]{1,48})$""", RegexOption.IGNORE_CASE)
private val directDownloadFilter = Regex("""^(?:ponme |pon |reproduce |play )?(?:mis |una cancion |un tema |algo )?(?:canciones |temas )?descargad[ao]s? de (.+)$""")
private val yearNumber = Regex("""\b(?:19|20)\d{2}\b""")
private val compoundRequest = Regex("""\b(?:luego|despues|ademas|then|and also|mezcla|combina|mix|combine|que sean|solo las|de las)\b""")

internal fun mentionedDjSources(phrase: String): Set<DjSource> {
    val text = normalizeDjWords(phrase)
    return buildSet {
        if (readDjHistoryRequest(phrase) != null) add(DjSource.History)
        if (playlistMention.containsMatchIn(text)) add(DjSource.Playlist)
        if (downloadsMention.containsMatchIn(text)) add(DjSource.Downloads)
        if (recapMention.containsMatchIn(text)) add(DjSource.Recap)
        if (likesMention.containsMatchIn(text)) add(DjSource.Likes)
    }
}

internal fun directDjStep(phrase: String, sources: Set<DjSource>): DjMusicStep? {
    if (sources.size > 1 || compoundRequest.containsMatchIn(normalizeDjWords(phrase))) return null
    val limit = if (isSingleDjSong(phrase)) 1 else 12
    return when (sources.singleOrNull()) {
        DjSource.Playlist -> directPlaylist.matchEntire(phrase.trim())?.groupValues?.get(1)
            ?.trim(' ', '"', '\'')?.takeIf(String::isNotBlank)
            ?.let { DjMusicStep(DjSource.Playlist, limit, collection = it) }
        DjSource.Downloads -> {
            val text = normalizeDjWords(phrase)
            val filter = directDownloadFilter.matchEntire(text)?.groupValues?.get(1)
            when {
                filter != null -> DjMusicStep(DjSource.Downloads, limit, query = filter)
                Regex("""^(?:(?:pon|ponme|reproduce|play) )?(?:(?:mis|las|los|my) )?(?:(?:canciones|temas|songs|tracks) )?(?:descargas|descargadas|descargados|downloads|downloaded(?: songs| tracks)?)$""")
                    .matches(text) -> DjMusicStep(DjSource.Downloads, limit)
                else -> null
            }
        }
        DjSource.Recap -> if (Regex("""^(?:(?:pon|ponme|reproduce|play) )?(?:(?:mi|my) )?(?:recap|wrapped|resumen musical)(?: (?:de |del )?(?:19|20)\d{2})?$""").matches(normalizeDjWords(phrase))) {
            DjMusicStep(DjSource.Recap, limit, collection = yearNumber.find(phrase)?.value.orEmpty())
        } else null
        DjSource.Likes -> if (Regex("""^(?:(?:pon|ponme|reproduce|play) )?(?:mis favoritas|mis me gusta|las que me gustan|my likes|my liked songs)$""").matches(normalizeDjWords(phrase))) {
            DjMusicStep(DjSource.Likes, limit)
        } else null
        null -> directCatalog.matchEntire(phrase.trim())?.groupValues?.get(1)
            ?.takeUnless { Regex("""\b(?:algo|para|sin|excepto|canciones|temas|tracks|songs|una cancion|un tema|a song|something|without|for)\b""").containsMatchIn(normalizeDjWords(it)) }
            ?.let { DjMusicStep(DjSource.Catalog, limit, query = it) }
        else -> null
    }
}

internal fun readDjPlan(output: String?, mentioned: Set<DjSource>): List<DjMusicStep>? {
    val lines = output?.lineSequence()?.map(String::trim)?.filter(String::isNotEmpty)?.toList() ?: return null
    if (lines.size !in 1..5) return null
    val steps = lines.map { line ->
        val fields = line.split('|').map(String::trim)
        if (fields.size != 5 || fields.any { it.length > 100 }) return null
        val source = DjSource.entries.firstOrNull { it.code == fields[0].uppercase() } ?: return null
        val limit = fields[1].toIntOrNull()?.takeIf { it in 1..18 } ?: return null
        val collection = fields[2]
        val query = fields[3]
        val offline = fields[4]
        if (offline != "0" && offline != "1") return null
        when (source) {
            DjSource.Playlist -> Unit
            DjSource.Recap -> if (collection.isNotEmpty() && !yearNumber.matches(collection)) return null
            DjSource.Catalog -> if (collection.isNotEmpty() || query.isEmpty()) return null
            else -> if (collection.isNotEmpty()) return null
        }
        DjMusicStep(source, limit, collection, query, offline == "1")
    }.distinct()
    return steps.takeIf {
        mentioned.all { source ->
            steps.any { it.source == source || (source == DjSource.Downloads && it.downloadedOnly) }
        }
    }
}
