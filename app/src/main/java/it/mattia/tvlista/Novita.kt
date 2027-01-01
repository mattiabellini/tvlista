package it.mattia.tvlista

/**
 * Le novità mostrate nel popup alla prima apertura dopo un aggiornamento.
 * A ogni versione pubblicata aggiungere in cima una voce con il nuovo versionCode.
 */
object Novita {
    private val voci = listOf(
        23 to listOf(
            "Dopo ogni aggiornamento compare questa finestra con le novità",
            "Nuove categorie nei film: Al Bano Carrisi, Gianni Morandi, Little Tony",
            "Corretto il blocco dell'app quando si aprivano queste categorie"
        )
    )

    /** Testo con le novità uscite dopo la versione [vista]; vuoto se non ce ne sono. */
    fun dopo(vista: Int): String = voci.filter { it.first > vista }.flatMap { it.second }.joinToString("\n\n") { "•  $it" }
}
