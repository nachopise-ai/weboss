// SPDX-License-Identifier: GPL-3.0-only
// Mood keywords and seed rules adapted from Pablo Soage's Rustify v5.7.0-beta.
// https://github.com/PabloSoage/Rustify/blob/v5.7.0-beta/shared/src/commonMain/kotlin/com/varuna/rustify/dj/HeuristicDjProvider.kt
package com.metrolist.android.dj

internal enum class DjSource { SongOrArtist, Artist, Radio, History, Playlist, Downloads, Recap, Likes, Mood, Personal }

internal data class DjMusicStep(
    val source: DjSource,
    val limit: Int = 18,
    val query: String = "",
    val artist: String = "",
    val downloadedOnly: Boolean = false,
    val history: DjHistoryRequest? = null,
)

internal enum class DjVibe(val search: String, val cues: Regex, val offlineGenres: Regex) {
    Focus("focus instrumental music", Regex("""\b(?:estudi\w*|concentr\w*|trabaj\w*|study|focus)\b"""), Regex("ambient|classical|instrumental|lo fi|piano")),
    Workout("workout high energy music", Regex("""\b(?:gym|entren\w*|correr|running|workout)\b"""), Regex("dance|metal|techno|electronic|hip hop")),
    Chill("chill relaxing music", Regex("""\b(?:tranquil\w*|chill|relax\w*|calma|suave)\b"""), Regex("ambient|acoustic|chill|jazz|lo fi|piano")),
    Party("party dance music", Regex("""\b(?:energia|energy|fiesta|party|baila\w*|dance)\b"""), Regex("dance|disco|house|party|reggaeton")),
    Sad("sad songs", Regex("""\b(?:triste\w*|sad|melanc\w*|lluvia|rain)\b"""), Regex("sad|melancol")),
    Happy("happy upbeat music", Regex("""\b(?:feliz|happy|alegr\w*|buen rollo|good vibes)\b"""), Regex("happy|upbeat")),
}

private val sequence = Regex("""(?i)\s*,?\s*(?:;|\b(?:y luego|y despu[eé]s|luego|despu[eé]s|and then|then)\b)\s*""")
private val offlineSuffix = Regex(""" (?:que (?:esten|este|tenga|tengas) descargad[oa]s?|solo descargad[oa]s?|sin conexion|offline)$""")
private val spanishNumbers = listOf("una", "dos", "tres", "cuatro", "cinco", "seis", "siete", "ocho", "nueve", "diez", "once", "doce", "trece", "catorce", "quince", "dieciseis", "diecisiete", "dieciocho", "diecinueve", "veinte")
private val englishNumbers = listOf("one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten")
private val number = (listOf("\\d{1,2}") + spanishNumbers + englishNumbers).joinToString("|")
private val numberPrefix = Regex("""^($number) (?:(?:canciones|temas|songs|tracks) |(?=de |del |from |by ))""")
private val createPlaylist = Regex(
    """^(?:(?:oye|por favor|please|dj) )*(?:(?:puedes|me puedes) )?(?:(?:hazme|haz|hacer|creame|crea|crear|guardame|guarda|preparame|prepara) (?:(?:una|la) )?(?:playlist|lista(?: de reproduccion)?)|(?:make|create|save) (?:me )?(?:a )?playlist)(?: (?:de|con|with|from|of))? (.+)$""",
)
private val latest = Regex(
    """^(?:(?:de )?(?:las |los |mis |the |my )?)?(?:(?:ultim[oa]s?|last|latest|most recent)(?: ($number))?|($number) ultim[oa]s?)(?: (?:canciones|temas|pistas|songs|tracks))?(?: (.+))?$""",
)
private val playlistName = Regex("""^(?:(?:algo|una cancion|un tema|canciones) )?(?:de )?(?:(?:mi|la) (?:playlist|lista(?: de reproduccion)?)|my playlist)(?: (.+))?$""")
private val downloads = Regex("""^(?:(?:algo|una cancion|un tema|canciones|temas) )?(?:de )?(?:(?:mis|las|los|my) )?(?:descargas|descargad[oa]s?|downloads|downloaded(?: songs| tracks)?)(?: (?:de|by) (.+))?$""")
private val recap = Regex("""^(?:algo de )?(?:(?:mi|my|el) )?(?:recap|wrapped|resumen musical)(?: (?:de |del )?((?:19|20)\d{2}))?$""")
private val likes = Regex("""^(?:algo de )?(?:mis favoritas|mis me gusta|las que me gustan|my likes|my liked songs)$""")
private val namedArtist = Regex("""^(?:(?:una cancion|una pista|un tema|una|canciones|temas|algo) (?:del artista|del|de)|del|de|(?:a song|a track|something|songs|tracks) by|by) (.+)$""")
private val moreBy = Regex("""^(?:mas de|more of) (.+)$""")
private val similar = Regex("""^(?:algo )?(?:parecid[oa] a|similar a|como|like|similar to) (.+)$""")
private val songPrefix = Regex("""^(?:una cancion|la cancion|un tema|el tema|una pista|a song|the song|a track|the track) """)
private val vague = Regex("""\b(?:algo|musica|something|music|mix|mezcla)\b""")
private val personal = Regex("""^(?:para mi|for me|mi mezcla|my mix|sorprendeme|surprise me|lo de siempre|algo nuevo|descubre musica|discover)$""")
private val newMusic = Regex("""\b(?:nuevo|nueva|novedades|descubre|discover|something new)\b""")
private val genre = Regex("""^(?:metal|heavy metal|rock|pop|jazz|rap|reggaeton|electronica|clasica|lo fi|hip hop)(?: .+)?$""")

internal fun localDjPlan(phrase: String): List<DjMusicStep> =
    sequence.split(phrase.trim(), limit = 5).map { part -> localDjStep(part) ?: return emptyList() }

internal fun djPlaylistContents(phrase: String): String? =
    createPlaylist.matchEntire(normalizeDjWords(phrase))?.groupValues?.get(1)

private fun djCount(value: String): Int? =
    value.toIntOrNull() ?: spanishNumbers.indexOf(value).takeIf { it >= 0 }?.plus(1)
        ?: englishNumbers.indexOf(value).takeIf { it >= 0 }?.plus(1)

private fun localDjStep(phrase: String): DjMusicStep? {
    val normalized = normalizeDjWords(phrase)
    val offline = offlineSuffix.containsMatchIn(normalized)
    val command = normalized.replace(offlineSuffix, "").replace(djPlayPrefix, "").trim()
    if (command.isBlank()) return null
    latest.matchEntire(command)?.let { match ->
        val (standardCount, reversedCount, filter) = match.destructured
        val limit = (djCount(standardCount.ifEmpty { reversedCount }) ?: 18).coerceIn(1, 24)
        val history = readDjHistoryRequest("$filter de mi historial")?.let {
            it.copy(lookupTerm = djLookupTerm(it.target, phrase))
        } ?: return null
        return DjMusicStep(DjSource.History, limit, downloadedOnly = offline, history = history)
    }
    val count = numberPrefix.find(command)?.groupValues?.get(1)?.let(::djCount)
    val limit = count?.coerceIn(1, 24) ?: if (isSingleDjSong(phrase)) 1 else 18
    val body = command.replace(numberPrefix, "")
    val history = readDjHistoryRequest(body)?.let {
        it.copy(lookupTerm = djLookupTerm(it.target, phrase))
    }
    if (history != null) return DjMusicStep(DjSource.History, limit, downloadedOnly = offline, history = history)
    val parsed = when {
        playlistName.matches(body) -> DjMusicStep(DjSource.Playlist, limit, playlistName.matchEntire(body)!!.groupValues[1])
        downloads.matches(body) -> DjMusicStep(DjSource.Downloads, limit, artist = downloads.matchEntire(body)!!.groupValues[1])
        recap.matches(body) -> DjMusicStep(DjSource.Recap, limit, recap.matchEntire(body)!!.groupValues[1])
        likes.matches(body) -> DjMusicStep(DjSource.Likes, limit)
        personal.matches(body) -> DjMusicStep(DjSource.Personal, limit, query = if (newMusic.containsMatchIn(body)) "discover" else "")
        similar.matches(body) -> DjMusicStep(DjSource.Radio, limit, similar.matchEntire(body)!!.groupValues[1])
        moreBy.matches(body) -> DjMusicStep(DjSource.Artist, limit, moreBy.matchEntire(body)!!.groupValues[1])
        namedArtist.matches(body) && !genre.matches(namedArtist.matchEntire(body)!!.groupValues[1]) ->
            DjMusicStep(DjSource.Artist, limit, namedArtist.matchEntire(body)!!.groupValues[1])
        else -> {
            val vibe = DjVibe.entries.firstOrNull { it.cues.containsMatchIn(body) }
            val genreQuery = body.removePrefix("musica ").removePrefix("algo de ").removePrefix("una cancion de ")
            when {
                genre.matches(genreQuery) -> DjMusicStep(DjSource.Mood, limit, genreQuery)
                vibe != null && (vague.containsMatchIn(body) || body == vibe.name.lowercase() || body in setOf("relax", "fiesta", "tranquilo", "entrenar")) ->
                    DjMusicStep(DjSource.Mood, limit, vibe.search)
                else -> DjMusicStep(DjSource.SongOrArtist, limit, body.replace(songPrefix, ""))
            }
        }
    }
    return parsed.copy(downloadedOnly = offline || parsed.source == DjSource.Downloads)
}
