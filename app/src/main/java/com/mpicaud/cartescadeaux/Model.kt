package com.mpicaud.cartescadeaux

import com.google.zxing.BarcodeFormat
import org.json.JSONArray
import org.json.JSONObject
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.util.UUID

/**
 * Achat : montant en centimes. L'identifiant évite de le compter deux fois à la synchro.
 * by : personne qui a payé avec la carte.
 */
data class Expense(
    val date: LocalDate, val cents: Long, val id: String = UUID.randomUUID().toString(), val by: String = ""
)

/**
 * Le solde n'est pas stocké : il vaut credit moins les achats. Deux achats faits chacun de leur
 * côté sur deux appareils sont ainsi tous les deux déduits après fusion.
 *
 * stamps : date (ms) de dernière modification de chaque champ ; le plus récent l'emporte.
 */
data class Card(
    val id: String = UUID.randomUUID().toString(),
    val shop: String,
    val code: String,
    val format: BarcodeFormat,
    val pin: String = "",
    /** Personne qui a acheté la carte. */
    val buyer: String = "",
    val credit: Long? = null,
    val expiry: LocalDate? = null,
    val note: String = "",
    val archived: Boolean = false,
    val expenses: List<Expense> = emptyList(),
    val stamps: Map<String, Long> = emptyMap(),
) {
    private val spent get() = expenses.sumOf { it.cents }
    /** Négatif si la carte a été utilisée au-delà de son montant sur deux appareils hors ligne. */
    val balance: Long? get() = credit?.minus(spent)

    fun withBalance(b: Long?) = copy(credit = b?.plus(spent))

    fun spend(cents: Long, date: LocalDate, by: String = ""): Card {
        val b = requireNotNull(balance)
        require(cents in 1..b)
        return copy(expenses = expenses + Expense(date, cents, by = by))
    }

    /** Date les champs qui diffèrent de old (tous pour une nouvelle carte). */
    fun stamped(old: Card?, now: Long): Card {
        val t = maxOf(now, (old?.stamps?.values?.maxOrNull() ?: 0) + 1)
        val changed = FIELDS.filter { old == null || it.value(this) != it.value(old) }.associate { it.key to t }
        return copy(stamps = (old?.stamps ?: mapOf(ALIVE to t)) + changed)
    }

    fun revived(now: Long) = copy(stamps = stamps + (ALIVE to now))

    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("shop", shop).put("code", code).put("format", format.name)
        .put("pin", pin).put("buyer", buyer).put("note", note).put("archived", archived)
        .also { o ->
            credit?.let { o.put("credit", it) }
            expiry?.let { o.put("expiry", it.toString()) }
            val a = JSONArray()
            expenses.forEach {
                a.put(JSONObject().put("id", it.id).put("date", it.date.toString()).put("cents", it.cents)
                    .put("by", it.by))
            }
            o.put("expenses", a).put("stamps", stamps.toJson())
        }

    private class Field(val key: String, val value: (Card) -> Any?, val take: (Card, Card) -> Card)

    companion object {
        /** Date d'ajout ou de restauration, comparée à celle d'une éventuelle suppression. */
        const val ALIVE = "alive"

        private val FIELDS = listOf(
            Field("shop", { it.shop }) { a, b -> a.copy(shop = b.shop) },
            Field("code", { it.code to it.format }) { a, b -> a.copy(code = b.code, format = b.format) },
            Field("pin", { it.pin }) { a, b -> a.copy(pin = b.pin) },
            Field("buyer", { it.buyer }) { a, b -> a.copy(buyer = b.buyer) },
            Field("credit", { it.credit }) { a, b -> a.copy(credit = b.credit) },
            Field("expiry", { it.expiry }) { a, b -> a.copy(expiry = b.expiry) },
            Field("note", { it.note }) { a, b -> a.copy(note = b.note) },
            Field("archived", { it.archived }) { a, b -> a.copy(archived = b.archived) },
        )

        /** Même résultat quel que soit l'appareil qui fusionne : merge(a, b) == merge(b, a). */
        fun merge(a: Card, b: Card): Card {
            require(a.id == b.id)
            var out = a
            for (f in FIELDS) {
                val ta = a.stamps[f.key] ?: 0
                val tb = b.stamps[f.key] ?: 0
                if (tb > ta || tb == ta && f.value(b).toString() > f.value(a).toString()) out = f.take(out, b)
            }
            return out.copy(expenses = a.expenses + b.expenses, stamps = maxOfEach(a.stamps, b.stamps)).tidy()
        }

        fun fromJson(o: JSONObject): Card {
            val a = o.getJSONArray("expenses")
            val expenses = (0 until a.length()).map {
                val e = a.getJSONObject(it)
                val date = e.getString("date")
                val cents = e.getLong("cents")
                // Format 1 : achats sans identifiant ; on en déduit un, identique sur les deux appareils.
                val id = if (e.has("id")) e.getString("id") else "v1-$it-$date-$cents"
                Expense(LocalDate.parse(date), cents, id, e.optString("by", ""))
            }
            return Card(
                id = o.getString("id"),
                shop = o.getString("shop"),
                code = o.getString("code"),
                format = BarcodeFormat.valueOf(o.getString("format")),
                pin = o.getString("pin"),
                buyer = o.optString("buyer", ""), // absent des versions précédentes
                credit = when {
                    o.has("credit") -> o.getLong("credit")
                    o.has("balance") -> o.getLong("balance") + expenses.sumOf { it.cents } // format 1
                    else -> null
                },
                expiry = if (o.has("expiry")) LocalDate.parse(o.getString("expiry")) else null,
                note = o.getString("note"),
                archived = o.getBoolean("archived"),
                expenses = expenses,
                stamps = longs(o.optJSONObject("stamps")),
            ).tidy()
        }
    }

    /** Un achat renvoyé sans nom par une version précédente ne doit pas effacer le nom connu. */
    fun tidy() = copy(
        expenses = expenses.sortedWith(compareBy<Expense>({ it.date }, { it.id }).thenByDescending { it.by })
            .distinctBy { it.id }
    )
}

private fun Map<String, Long>.toJson() = JSONObject().also { o -> toSortedMap().forEach { (k, v) -> o.put(k, v) } }
private fun longs(o: JSONObject?): Map<String, Long> =
    o?.keys()?.asSequence()?.associateWith { o.getLong(it) } ?: emptyMap()

private fun maxOfEach(a: Map<String, Long>, b: Map<String, Long>) =
    (a.keys + b.keys).associateWith { maxOf(a[it] ?: 0, b[it] ?: 0) }

/** Toutes les cartes, et la date de suppression de celles qui ont été effacées. */
data class State(val cards: List<Card> = emptyList(), val deleted: Map<String, Long> = emptyMap()) {
    fun find(id: String?) = cards.find { it.id == id }

    /**
     * Enregistre le passage de old à new. Seules les différences comptent : un achat reçu de
     * l'autre appareil pendant que la carte était ouverte à l'écran n'est pas perdu.
     */
    fun update(old: Card?, new: Card, now: Long): State {
        val current = find(new.id)
        val known = listOfNotNull(old, current).flatMap { it.stamps.values }.maxOrNull() ?: 0
        val t = maxOf(now, known + 1, (deleted[new.id] ?: 0) + 1)
        var card = new.stamped(old, t).tidy()
        card = if (current != null) Card.merge(current, card) else card.revived(t)
        return copy(cards = (cards.filter { it.id != new.id } + card).sortedBy { it.id })
    }

    fun delete(id: String, now: Long): State {
        val alive = find(id)?.stamps?.get(Card.ALIVE) ?: 0
        return State(cards.filter { it.id != id }, deleted + (id to maxOf(now, alive + 1)))
    }

    /** Ajoute les cartes d'une sauvegarde qui sont absentes, même si elles avaient été supprimées. */
    fun restore(incoming: List<Card>, now: Long): State {
        val added = incoming.distinctBy { it.id }.filter { find(it.id) == null }
            .map { it.revived(maxOf(now, (deleted[it.id] ?: 0) + 1)) }
        return copy(cards = (cards + added).sortedBy { it.id })
    }

    fun merge(o: State): State {
        val dead = maxOfEach(deleted, o.deleted)
        val mine = cards.associateBy { it.id }
        val theirs = o.cards.associateBy { it.id }
        val all = (mine.keys + theirs.keys).sorted().map { id ->
            val a = mine[id]
            val b = theirs[id]
            if (a != null && b != null) Card.merge(a, b) else (a ?: b)!!
        }
        return State(all.filter { c -> dead[c.id]?.let { (c.stamps[Card.ALIVE] ?: 0) > it } ?: true }, dead)
    }

    fun toJson(): JSONObject = JSONObject().put("version", 2)
        .put("cards", JSONArray().also { a -> cards.forEach { a.put(it.toJson()) } })
        .put("deleted", deleted.toJson())

    companion object {
        /** Lit aussi le format 1 (sans suppressions ni dates). */
        fun fromJson(o: JSONObject): State {
            val a = o.getJSONArray("cards")
            return State(
                (0 until a.length()).map { Card.fromJson(a.getJSONObject(it)) }.sortedBy { it.id },
                longs(o.optJSONObject("deleted"))
            )
        }
    }
}

object Money {
    /** "25", "25,50", "1 250.5 €" -> centimes ; null si illisible. */
    fun parse(s: String): Long? {
        val t = s.filterNot { it.isWhitespace() || it == '\u00a0' || it == '\u202f' || it == '€' }.replace(',', '.')
        if (!Regex("""\d{1,7}(\.\d{0,2})?""").matches(t)) return null
        return BigDecimal(t.trimEnd('.')).movePointRight(2).setScale(0, RoundingMode.UNNECESSARY).toLong()
    }

    fun plain(cents: Long): String {
        val a = Math.abs(cents)
        return (if (cents < 0) "−" else "") + "%d,%02d".format(a / 100, a % 100)
    }

    fun format(cents: Long) = plain(cents) + "\u00a0€"
}
