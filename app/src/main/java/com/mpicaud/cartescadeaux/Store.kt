package com.mpicaud.cartescadeaux

import android.content.Context
import org.json.JSONObject
import java.io.File

/** Les cartes du téléphone. Chaque modification déclenche une synchro si elle est activée. */
object Store {
    private var cache: State? = null

    private fun file(c: Context) = File(c.filesDir, "cartes.enc")

    /** Lève une exception si le fichier existe mais est illisible : on ne l'écrase alors jamais. */
    @Synchronized
    fun state(c: Context): State =
        cache ?: (Vault.read(file(c))?.let { State.fromJson(JSONObject(it)) } ?: State()).also { cache = it }

    @Synchronized
    private fun write(c: Context, s: State) {
        Vault.write(file(c), s.toJson().toString())
        cache = s
    }

    fun all(c: Context): List<Card> = state(c).cards
    fun get(c: Context, id: String?): Card? = state(c).find(id)

    /** old : la carte telle qu'elle était affichée, ou null pour un ajout. */
    @Synchronized
    fun update(c: Context, old: Card?, new: Card) {
        write(c, state(c).update(old, new, System.currentTimeMillis()))
        Sync.request(c)
    }

    @Synchronized
    fun addAll(c: Context, cards: List<Card>) {
        val now = System.currentTimeMillis()
        write(c, cards.fold(state(c)) { s, card -> s.update(null, card, now) })
        Sync.request(c)
    }

    @Synchronized
    fun delete(c: Context, id: String) {
        write(c, state(c).delete(id, System.currentTimeMillis()))
        Sync.request(c)
    }

    /** Ajoute les cartes absentes ; celles déjà présentes ne changent pas. */
    @Synchronized
    fun restore(c: Context, incoming: List<Card>): Int {
        val current = try {
            state(c)
        } catch (e: Exception) {
            file(c).copyTo(File(c.filesDir, "cartes.illisible.${System.currentTimeMillis()}"))
            State()
        }
        val next = current.restore(incoming, System.currentTimeMillis())
        write(c, next)
        Sync.request(c)
        return next.cards.size - current.cards.size
    }

    /** Fusionne ce qui vient de l'autre appareil. Renvoie vrai si quelque chose a changé. */
    @Synchronized
    fun absorb(c: Context, remote: State): Boolean {
        val current = state(c)
        val next = current.merge(remote)
        if (next == current) return false
        write(c, next)
        return true
    }
}
