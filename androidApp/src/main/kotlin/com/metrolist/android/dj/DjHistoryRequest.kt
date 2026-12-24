package com.metrolist.android.dj

import java.text.Normalizer

private const val spanishListening =
    """(?:(?:he|habia|haya) (?:(?:escuchado|oido|reproducido)|estado escuchando)|(?:estaba|estuve) escuchando|escuche|oi|escuchaba)"""
private val historyReference = Regex(
    """\b(?:(?:de (?:las?|los?) que |que )?(?:yo )?(?:ya )?$spanishListening(?: antes| ultimamente| hace poco| estos dias| recientemente)?|""" +
        """(?:de |en |del )?(?:mi |el )?historial(?: de (?:escucha|reproduccion))?|""" +
        """(?:from |in )?my(?: listening)? history|(?:that )?i (?:ve |have )?(?:already )?(?:listened to|heard|played)(?: before)?)\b""",
)
private val unheardReference = Regex(
    """\b(?:(?:no|nunca) $spanishListening|i (?:haven t|have not|(?:ve |have )?never) (?:listened to|heard|played))\b""",
)
internal val djPlayPrefix = Regex("""^(?:(?:oye|por favor|please|dj) )*(?:(?:puedes|me puedes) )?(?:ponme|pon|poner|reproduce|reproducir|busca|quiero escuchar|me apetece escuchar|play|find|put on|(?:hazme|dame)(?= (?:una cancion|un tema|una de|una del|algo)\b)) """)
private val artistPrefix = Regex(
    """^(?:(?:una cancion|un tema|una pista|alguna cancion|canciones|temas|algo|una) (?:del artista|del|de)|del|de|(?:a song|a track|one song|something|songs|tracks) by|by) """,
)
private val filler = Regex("""^(?:(?:una cancion|la cancion|un tema|el tema|una pista|alguna cancion|canciones|temas|algo|una|a song|the song|a track|the track|one song|songs|tracks|something)(?: |$))""")
private val singleSong = Regex("""\b(?:una cancion|la cancion|un tema|el tema|una pista|alguna cancion|a song|the song|a track|the track|one song)\b""")
private val marks = Regex("\\p{M}+")
private val wordSeparators = Regex("[^\\p{L}\\p{N}]+")
private val words = Regex("[\\p{L}\\p{M}\\p{N}]+")

internal data class DjHistoryRequest(val target: String, val lookupTerm: String, val byArtist: Boolean, val single: Boolean) {
    fun matches(title: String, artists: List<String>): Boolean {
        if (target.isEmpty()) return true
        if (artists.any { normalizeDjWords(it) == target }) return true
        return !byArtist && normalizeDjWords(title) == target
    }
}

internal fun readDjHistoryRequest(phrase: String): DjHistoryRequest? {
    val normalized = normalizeDjWords(phrase)
    if (!historyReference.containsMatchIn(normalized) || unheardReference.containsMatchIn(normalized)) return null
    val command = normalizeDjWords(historyReference.replace(normalized, " ")).replace(djPlayPrefix, "").trim()
    val byArtist = artistPrefix.containsMatchIn(command)
    val target = (if (byArtist) command.replace(artistPrefix, "") else command.replace(filler, "")).trim()
    return DjHistoryRequest(target, djLookupTerm(target, phrase), byArtist, isSingleDjSong(phrase))
}

internal fun djLookupTerm(target: String, original: String): String {
    val token = target.split(' ').maxWithOrNull(compareBy<String> { it.all(Char::isDigit) }.thenBy(String::length)).orEmpty()
    return words.findAll(original).firstOrNull { normalizeDjWords(it.value) == token }?.value ?: token
}

internal fun isSingleDjSong(phrase: String): Boolean = normalizeDjWords(phrase).let {
    singleSong.containsMatchIn(it) || Regex("""^una(?:$| d(?:e|el) )""").containsMatchIn(it.replace(djPlayPrefix, ""))
}

internal fun normalizeDjWords(value: String): String =
    Normalizer.normalize(value, Normalizer.Form.NFD)
        .replace(marks, "")
        .lowercase()
        .replace(wordSeparators, " ")
        .trim()
