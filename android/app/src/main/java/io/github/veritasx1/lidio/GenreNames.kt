package io.github.veritasx1.lidio

import io.github.veritasx1.lidio.i18n.I18n

/** Genres stay English in the files (card aa4935bb); LiDio shows them in its language – the same tables as
 *  Ubuntu's genres.py. German tags (other people's files) count as their English genre. */
object GenreNames {
    private val DE = mapOf("rock" to "Rock", "pop" to "Pop", "hip-hop" to "Hip-Hop", "hip hop" to "Hip-Hop", "rap" to "Rap", "electronic" to "Elektronisch", "dance" to "Dance", "classical" to "Klassik", "jazz" to "Jazz", "blues" to "Blues", "country" to "Country", "folk" to "Folk", "metal" to "Metal", "punk" to "Punk", "alternative" to "Alternative", "indie" to "Indie", "soul" to "Soul", "r&b" to "R&B", "reggae" to "Reggae", "soundtrack" to "Soundtrack", "world" to "Weltmusik", "latin" to "Latin", "children's music" to "Kindermusik", "christmas" to "Weihnachten", "easy listening" to "Easy Listening", "ambient" to "Ambient", "german pop" to "Deutsch-Pop", "schlager" to "Schlager", "singer/songwriter" to "Singer/Songwriter", "comedy" to "Comedy", "spoken word" to "Hörbuch & Wort", "new age" to "New Age", "funk" to "Funk", "disco" to "Disco", "techno" to "Techno", "house" to "House", "trance" to "Trance", "chanson" to "Chanson", "oldies" to "Oldies", "instrumental" to "Instrumental", "lounge" to "Lounge", "chill out" to "Chill-out")
    private val FR = mapOf("electronic" to "Électronique", "classical" to "Classique", "world" to "Musiques du monde", "children's music" to "Musique pour enfants", "christmas" to "Noël", "german pop" to "Pop allemande", "spoken word" to "Livres audio", "soundtrack" to "Bande originale", "singer/songwriter" to "Auteur-compositeur", "chanson" to "Chanson française", "alternative" to "Alternatif")
    private val EN = mapOf("rock" to "Rock", "pop" to "Pop", "hip-hop" to "Hip-Hop", "hip hop" to "Hip-Hop", "rap" to "Rap", "electronic" to "Electronic", "dance" to "Dance", "classical" to "Classical", "jazz" to "Jazz", "blues" to "Blues", "country" to "Country", "folk" to "Folk", "metal" to "Metal", "punk" to "Punk", "alternative" to "Alternative", "indie" to "Indie", "soul" to "Soul", "r&b" to "R&B", "reggae" to "Reggae", "soundtrack" to "Soundtrack", "world" to "World", "latin" to "Latin", "children's music" to "Children's Music", "christmas" to "Christmas", "easy listening" to "Easy Listening", "ambient" to "Ambient", "german pop" to "German Pop", "schlager" to "Schlager", "singer/songwriter" to "Singer/Songwriter", "comedy" to "Comedy", "spoken word" to "Spoken Word", "new age" to "New Age", "funk" to "Funk", "disco" to "Disco", "techno" to "Techno", "house" to "House", "trance" to "Trance", "chanson" to "Chanson", "oldies" to "Oldies", "instrumental" to "Instrumental", "lounge" to "Lounge", "chill out" to "Chill-out")
    private val FROM_DE = DE.entries.filter { it.value.lowercase() != it.key }.associate { it.value.lowercase() to it.key }

    fun local(name: String?): String {
        val raw = name?.trim() ?: ""
        val key = raw.lowercase().let { FROM_DE[it] ?: it }
        return when (I18n.language()) {
            "de" -> DE[key]
            "fr" -> FR[key] ?: EN[key]
            else -> EN[key]
        } ?: raw
    }
}
