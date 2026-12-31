package it.mattia.tvlista

/**
 * Categorie di attori aggiunte dall'app (il fornitore non le ha).
 * I film si riconoscono dal titolo nell'elenco film, così restano anche se il fornitore cambia i numeri.
 * "titolo|anno" = vale solo per il film di quell'anno.
 */
object Attori {
    private const val PREFIX = "__att:"

    private val film = linkedMapOf(
        "Al Bano Carrisi" to listOf(
            "Nel sole|1967", "L'oro del mondo", "Il ragazzo che sorride", "Il suo nome è Donna Rosa",
            "Pensando a te", "Mezzanotte d'amore", "Angeli senza paradiso|1970", "Champagne in paradiso"
        ),
        "Gianni Morandi" to listOf(
            "In ginocchio da te", "Non son degno di te", "Se non avessi più te", "Mi vedrai tornare",
            "Per amore... per magia...", "Chimera|1968", "Faccia da schiaffi", "Le castagne sono buone",
            "Il provinciale|1971", "La cosa buffa", "Questo pazzo, pazzo mondo della canzone"
        ),
        "Little Tony" to listOf(
            "Cuore matto... matto da legare", "Peggio per me... meglio per te", "Riderà! - Cuore matto",
            "Zum Zum Zum - La canzone che mi passa per la testa", "Zum Zum Zum n.2 - Sarà capitato anche a voi",
            "W le donne|1970", "5 marines per 100 ragazze", "Marinai in coperta",
            "Canzoni, bulli e pupe", "Che femmina... e che dollari!", "Pesci d'oro e bikini d'argento",
            "I Teddy boys della canzone"
        )
    )

    private val year = Regex("\\((\\d{4})\\)")

    private fun norm(s: String): String =
        java.text.Normalizer.normalize(s.replace(year, " "), java.text.Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "").lowercase()
            .split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }.joinToString(" ")

    /**
     * Categorie del fornitore in cui stanno questi film. Si leggono solo queste: l'elenco completo
     * (quasi 100.000 voci) fa chiudere l'app sulle TV.
     */
    val sources = listOf("Anni '60", "Anni '70")

    fun isVirtual(c: Cat) = c.id.startsWith(PREFIX)

    /** Mette i nuovi nomi in ordine alfabetico tra gli attori del fornitore (da "Adam Sandler" fino alle regie). */
    fun addTo(cats: List<Cat>): List<Cat> {
        val out = ArrayList(cats)
        for (name in film.keys) {
            if (out.any { it.name.equals(name, true) }) continue
            val start = out.indexOfFirst { it.name.equals("Adam Sandler", true) }
            var at = if (start < 0) out.size else start
            while (at < out.size && !out[at].name.startsWith("Regia") && !out[at].name.startsWith("XXX") &&
                out[at].name.compareTo(name, true) < 0) at++
            out.add(at, Cat(PREFIX + name, name))
        }
        return out
    }

    /** I film dell'attore presi dall'elenco dato, una sola volta ciascuno. */
    fun pick(c: Cat, all: List<Item>): List<Item> {
        val wanted = film[c.name].orEmpty().map {
            norm(it.substringBefore('|')) to it.substringAfter('|', "")
        }
        return all.filter { item ->
            val n = norm(item.name)
            val y = year.find(item.name)?.groupValues?.get(1) ?: ""
            wanted.any { (t, wy) -> t == n && (wy.isEmpty() || wy == y) }
        }.distinctBy { norm(it.name) }.sortedBy { year.find(it.name)?.value ?: "" }
    }
}
