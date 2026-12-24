package com.mpicaud.cartescadeaux

import com.google.zxing.BarcodeFormat
import com.google.zxing.MultiFormatReader
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.BitMatrix
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import org.json.JSONObject
import java.time.LocalDate

class CoreTest {
    private val samples = mapOf(
        BarcodeFormat.CODE_128 to "6035710123456789012", BarcodeFormat.EAN_13 to "3760123456784",
        BarcodeFormat.QR_CODE to "https://exemple.fr/c/AB12-é", BarcodeFormat.EAN_8 to "96385074",
        BarcodeFormat.UPC_A to "036000291452", BarcodeFormat.CODE_39 to "CARTE-1234",
        BarcodeFormat.CODE_93 to "CARTE1234", BarcodeFormat.ITF to "12345678901234",
        BarcodeFormat.CODABAR to "1234567890", BarcodeFormat.DATA_MATRIX to "ABC123456789",
        BarcodeFormat.AZTEC to "ABC123456789", BarcodeFormat.PDF_417 to "ABC123456789",
    )

    /** Même rendu que BarcodeView : facteur entier, marge blanche. Renvoie (gris, largeur, hauteur). */
    private fun render(m: BitMatrix, oneD: Boolean): Triple<ByteArray, Int, Int> {
        val s = 4; val pad = 40
        val w = m.width * s + 2 * pad
        val h = (if (oneD) 200 else m.height * s) + 2 * pad
        val px = ByteArray(w * h) { -1 }
        for (y in pad until h - pad) for (x in pad until w - pad)
            if (m.get((x - pad) / s, if (oneD) 0 else (y - pad) / s)) px[y * w + x] = 0
        return Triple(px, w, h)
    }

    @Test fun chaqueFormatEstRelisible() {
        assertEquals(Codes.FORMATS.toSet(), samples.keys)
        for ((f, text) in samples) {
            val (px, w, h) = render(Codes.encode(text, f), !Codes.is2D(f))
            assertEquals("$f", Scanned(text, f), Codes.decodeFrame(px, w, h, MultiFormatReader()))
        }
    }

    @Test fun imageCapteurTournee() {
        val (px, w, h) = render(Codes.encode("6035710123456789012", BarcodeFormat.CODE_128), true)
        // Capteur à 90° : l'image arrive tournée, trois rotations la simulent, la quatrième la redresse.
        var cur = px; var cw = w; var ch = h
        repeat(3) { val d = ByteArray(cur.size); Codes.rotate90(cur, cw, ch, d); cur = d; val t = cw; cw = ch; ch = t }
        val up = ByteArray(cur.size); Codes.rotate90(cur, cw, ch, up)
        assertEquals("6035710123456789012", Codes.decodeFrame(up, ch, cw, MultiFormatReader())?.text)
        org.junit.Assert.assertArrayEquals(px, up)
    }

    @Test fun plusieursCodesDansUneImage() {
        val (a, aw, ah) = render(Codes.encode("6035710123456789012", BarcodeFormat.CODE_128), true)
        val (b, bw, bh) = render(Codes.encode("https://exemple.fr", BarcodeFormat.QR_CODE), false)
        val w = maxOf(aw, bw); val h = ah + bh + 100
        val px = IntArray(w * h) { -1 }
        for (y in 0 until ah) for (x in 0 until aw) if (a[y * aw + x].toInt() == 0) px[y * w + x] = 0xFF000000.toInt()
        for (y in 0 until bh) for (x in 0 until bw) if (b[y * bw + x].toInt() == 0) px[(y + ah + 100) * w + x] = 0xFF000000.toInt()
        assertEquals(setOf("6035710123456789012", "https://exemple.fr"),
            Codes.decodeAll(RGBLuminanceSource(w, h, px)).map { it.text }.toSet())
    }

    @Test fun formats() {
        assertEquals(BarcodeFormat.EAN_13, Codes.guess("3760123456784"))
        assertEquals(BarcodeFormat.CODE_128, Codes.guess("3760123456785"))
        assertNotNull(Codes.problem("3760123456785", BarcodeFormat.EAN_13))
        assertNotNull(Codes.problem("123", BarcodeFormat.ITF))
        assertNotNull(Codes.problem("été", BarcodeFormat.CODE_128))
        assertNull(Codes.problem("AB-12", BarcodeFormat.CODE_128))
    }

    @Test fun montants() {
        assertEquals(2550L, Money.parse("25,5")); assertEquals(2500L, Money.parse("25 €"))
        assertEquals(125005L, Money.parse("1 250.05")); assertEquals(2500L, Money.parse("25,"))
        for (bad in listOf("", "abc", "-5", "1,234", "1.2.3")) assertNull(bad, Money.parse(bad))
        assertEquals("−1,50\u00a0€", Money.format(-150))
        assertEquals("25,05\u00a0€", Money.format(2505))
    }

    private val jour = LocalDate.of(2026, 12, 24)
    private fun carte(shop: String = "Fnac", credit: Long? = 5000) =
        Card(shop = shop, code = "1", format = BarcodeFormat.QR_CODE, pin = "0042", credit = credit)
    private fun relu(s: State) = State.fromJson(JSONObject(s.toJson().toString()))

    @Test fun sauvegardeEtDepense() {
        val c = carte("Été").copy(expiry = LocalDate.of(2027, 3, 1)).spend(1250, jour)
        assertEquals(3750L, c.balance)
        assertEquals(1000L, c.withBalance(1000).balance)
        assertThrows(IllegalArgumentException::class.java) { c.spend(3751, jour) }
        val s = State().update(null, c, 10).update(null, carte("B", null), 20).delete("x", 30)
        val file = Backup.seal(s.toJson().toString(), "secret-é")
        assertEquals(s, State.fromJson(JSONObject(Backup.open(file, "secret-é"))))
        assertThrows(javax.crypto.AEADBadTagException::class.java) { Backup.open(file, "faux") }
    }

    @Test fun lectureDuFormat1() {
        val v1 = """{"version":1,"cards":[{"id":"a","shop":"Fnac","code":"1","format":"EAN_13","pin":"","note":"",
            "archived":false,"balance":3000,"expenses":[{"date":"2026-12-24","cents":2000}]}]}"""
        val s = State.fromJson(JSONObject(v1))
        assertEquals(3000L, s.cards[0].balance)
        assertEquals("", s.cards[0].buyer)
        assertEquals(s, s.merge(State.fromJson(JSONObject(v1))))
        assertEquals(s, relu(s))
    }

    @Test fun deuxAchatsHorsLigneSontDeduits() {
        val c = carte()
        val base = State().update(null, c, 1)
        val v = base.cards[0]
        val a = base.update(v, v.spend(1000, jour), 100)
        val b = base.update(v, v.spend(1000, jour), 100)
        assertEquals(3000L, a.merge(b).cards[0].balance)
        assertEquals(a.merge(b), b.merge(a))
        assertEquals(a.merge(b), a.merge(b).merge(b))
    }

    @Test fun nomDuPayeurConserve() {
        val base = State().update(null, carte(), 1)
        val v = base.cards[0]
        val a = base.update(v, v.spend(1000, jour, "Léa"), 100)
        val b = base.update(v, v.spend(500, jour, "Tom"), 100)
        val m = a.merge(b)
        assertEquals(setOf("Léa" to 1000L, "Tom" to 500L), m.cards[0].expenses.map { it.by to it.cents }.toSet())
        assertEquals(m, relu(m))
        // Appareil resté à une version sans nom : il renvoie le même achat sans « by ».
        val ancien = State(m.cards.map { c -> c.copy(expenses = c.expenses.map { it.copy(by = "") }) }, m.deleted)
        assertEquals(m, m.merge(ancien)); assertEquals(m, ancien.merge(m))
    }

    @Test fun champsDifferentsTousConserves() {
        val base = State().update(null, carte(), 1)
        val v = base.cards[0]
        val a = base.update(v, v.copy(note = "cadeau", buyer = "Léa"), 100)
        val b = base.update(v, v.copy(archived = true).withBalance(4000), 200)
        val m = a.merge(b).cards[0]
        assertEquals("Léa", m.buyer); assertEquals("Léa", relu(a).cards[0].buyer)
        assertEquals("cadeau", m.note); assertEquals(4000L, m.balance); assertEquals(true, m.archived)
    }

    @Test fun achatRecuPendantUneModification() {
        val base = State().update(null, carte(), 1)
        val ouvert = base.cards[0]
        val recu = base.update(ouvert, ouvert.spend(500, jour), 50)
        val apres = recu.update(ouvert, ouvert.copy(note = "x").withBalance(4800), 60).cards[0]
        assertEquals(4300L, apres.balance); assertEquals("x", apres.note)
    }

    @Test fun suppressionEtRestauration() {
        val base = State().update(null, carte(), 1)
        val v = base.cards[0]
        val a = base.delete(v.id, 100)
        val b = base.update(v, v.copy(note = "x"), 200)
        assertEquals(0, a.merge(b).cards.size); assertEquals(a.merge(b), b.merge(a))
        val r = a.restore(listOf(v), 300)
        assertEquals(1, r.merge(a.merge(b)).cards.size)
        assertEquals(1, a.merge(b).merge(r).cards.size)
    }

    /** Trois appareils modifiés au hasard, horloges décalées, synchros partielles : tout doit converger. */
    @Test fun convergence() {
        val rnd = java.util.Random(41)
        repeat(300) {
            val d = Array(3) { State() }
            repeat(40) { n ->
                val i = rnd.nextInt(3)
                val s = d[i]
                val now = 1000L + n + i * 7
                val c = if (s.cards.isEmpty()) null else s.cards[rnd.nextInt(s.cards.size)]
                d[i] = when {
                    c == null || rnd.nextInt(8) == 0 -> s.update(null, carte("s$n"), now)
                    rnd.nextInt(12) == 0 -> s.delete(c.id, now)
                    rnd.nextInt(3) == 0 -> s.update(c, c.copy(note = "n$n"), now)
                    rnd.nextInt(3) == 0 -> s.update(c, c.withBalance(rnd.nextInt(9000).toLong()), now)
                    rnd.nextInt(3) == 0 -> s.merge(relu(d[rnd.nextInt(3)]))
                    (c.balance ?: 0) >= 100 -> s.update(c, c.spend(100, jour), now)
                    else -> s
                }
            }
            val x = d[0].merge(d[1]).merge(d[2])
            assertEquals(x, d[2].merge(d[0].merge(d[1])))
            assertEquals(x, d[1].merge(relu(d[2])).merge(d[0]))
            assertEquals(x, x.merge(x)); assertEquals(x, relu(x))
            for (c in x.cards) assertEquals(c.credit!! - c.expenses.sumOf { it.cents }, c.balance)
        }
    }
}
