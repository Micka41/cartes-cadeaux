package com.mpicaud.cartescadeaux

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

/** Textes tels que PDFium (le moteur d'Android) les extrait de PDF d'exemple. */
class VoucherTextTest {
    private fun lire(t: String, scan: String? = null, nom: String = "", connues: List<String> = emptyList(), tout: String = t) =
        VoucherText.analyse(t, tout, nom, scan, connues, LocalDate.of(2026, 12, 24))
    private fun d(y: Int, m: Int, j: Int) = LocalDate.of(y, m, j)

    @Test fun simple() = assertEquals(
        Voucher("Fnac", 5000, d(2027, 12, 31), "4821"),
        lire("""Votre e-carte cadeau Fnac
            |D'une valeur de 50,00 €
            |Numéro de carte : 6035 7101 2345 6789
            |Code PIN : 4821
            |Valable jusqu'au 31/12/2027
            |Commande du 24/12/2026 - Fnac Darty Participations, SAS au capital de 325 031 €""".trimMargin(), "6035710123456789"))

    @Test fun colonnes() = assertEquals(
        Voucher("Decathlon", 2500, d(2028, 3, 1), "A7F39K"),
        lire("""DECATHLON
            |Montant Clé de validation
            |25 € A7F39K
            |Date d'émission : 01/12/2026
            |Date d'expiration : 1er mars 2028
            |Utilisable dans les magasins Decathlon. Frais de livraison offerts dès 60 € d'achat.""".trimMargin(), "98412345670011223"))

    @Test fun tableau() = assertEquals(
        Voucher("Leroy Merlin", 10000, d(2028, 6, 15), "7788"),
        lire("""Leroy Merlin - Carte Cadeau
            |Numéro Code PIN Montant Expiration
            |9250012345678901234 7788 100,00 € 15/06/2028""".trimMargin(), "9250012345678901234"))

    @Test fun sansCodeBarresEtListeDePartenaires() {
        val p1 = """Carte cadeau ILLICADO
            |Valeur : 30 €
            |Numéro de la carte :
            |9250 1111 2222 3333 444
            |Cryptogramme (4 chiffres) : 0912
            |Validité : du 24/12/2026 au 23/12/2027""".trimMargin()
        val p2 = """Enseignes partenaires : Fnac, Darty, Boulanger, Decathlon, Sephora, Zara, Celio
            |Service client 0,15 €/min. Achat minimum de 10 €. Mise à jour le 02/01/2026""".trimMargin()
        assertEquals(Voucher("Illicado", 3000, d(2027, 12, 23), "0912", "9250111122223333444"), lire(p1, tout = p1 + "\n" + p2))
        assertNull(lire(p2).shop); assertNull(lire(p2).amount); assertNull(lire(p2).expiry)
    }

    @Test fun valeursEmpilees() = assertEquals(
        Voucher(null, 1550, d(2027, 6, 30), "4821", "12345678901"),
        lire("Numéro de carte\nCode PIN\n12345678901\n4821\nSolde\n15,50 €\nExpire fin 06/2027"))

    @Test fun phrasesSansValeur() {
        val v = lire("""Votre code PIN est sous la zone à gratter.
            |Conservez votre code de sécurité jusqu'au paiement.
            |Commande n° 20261224 du 24/12/2026. Total payé : 47,50 €
            |Carte utilisable au printemps.""".trimMargin(), "111122223333")
        assertEquals(Voucher(), v)
    }

    @Test fun prudence() {
        assertNull("deux montants sans libellé", lire("20 €\n50 €").amount)
        assertEquals("date passée mais libellée", d(2026, 1, 31), lire("Expire le 31/01/2026").expiry)
        assertNull("la clé n'est pas la fin du code", lire("Code PIN\n3333", "111122223333").pin)
        assertEquals("Ma Boutique", lire("Bon Ma Boutique", connues = listOf("Ma Boutique")).shop)
        assertEquals("Fnac", lire("Votre bon", nom = "Carte_Fnac_50.pdf").shop)
        assertEquals("Boutique du lac", lire("www.boutique-du-lac.fr").shop)
        assertEquals(125000L, lire("Montant : 1 250 €").amount)
    }

    @Test fun masque() {
        val m = VoucherText.masked("Clé : A7F39K, 6035 7101, le 31/12/2027 a@b.fr https://x.fr/abc")
        assertEquals("Clé : X9X99X, 9999 9999, le 99/99/9999 adresse@masquee https://lien-masque", m)
        assertFalse(m.contains("A7F"))
    }

    private fun plusieurs(pages: List<String>, vararg codes: Pair<Int, String>) = VoucherText.several(
        codes.map { VoucherText.Item(it.first, it.second) }, pages, "", emptyList(), LocalDate.of(2026, 12, 24))

    @Test fun uneCarteParPage() = assertEquals(
        listOf(Voucher("Fnac", 2000, d(2027, 12, 31), "1111"), Voucher("Decathlon", 5000, d(2027, 12, 31), null)),
        plusieurs(listOf("Carte Fnac\nMontant : 20 €\nCode PIN : 1111", "Carte Decathlon\nMontant : 50 €",
            "Cartes valables jusqu'au 31/12/2027"), 0 to "60350001", 1 to "60350002"))

    @Test fun plusieursCartesParPage() {
        val t = """Vos cartes cadeaux Sephora
            |Carte n° 1
            |Valeur : 20 €
            |6035 0001 1111
            |Code PIN : 4821
            |Carte n° 2
            |Valeur : 30 €
            |6035 0002 2222
            |Code PIN : 9137
            |Carte n° 3
            |Valeur : 20 €
            |6035 0003 3333
            |Valable jusqu'au 31/12/2027""".trimMargin()
        val ok = plusieurs(listOf(t), 0 to "603500033333", 0 to "603500011111", 0 to "603500022222")
        assertEquals(listOf(null, "4821", "9137"), ok.map { it.pin })
        assertEquals(listOf(2000L, 2000L, 3000L), ok.map { it.amount })
        assertEquals(listOf("Sephora", "Sephora", "Sephora"), ok.map { it.shop })
        assertEquals(listOf(d(2027, 12, 31), null, null), ok.map { it.expiry })
        // Codes qui ne sont pas écrits dans la page : aucune clé ni aucun montant attribué au hasard.
        val r = plusieurs(listOf(t), 0 to "999900001111", 0 to "999900002222")
        assertEquals(listOf(null, null), r.map { it.pin }); assertEquals(listOf(null, null), r.map { it.amount })
    }

    @Test fun lignesDeTableau() {
        val t = "Fnac\nNuméro Code PIN Montant\n603500011111 4821 20 €\n603500022222 9137 30 €"
        val r = plusieurs(listOf(t), 0 to "603500011111", 0 to "603500022222")
        assertEquals(listOf(2000L, 3000L), r.map { it.amount })
        assertEquals(listOf("4821", "9137"), r.map { it.pin })
    }

    @Test fun numerosSansCodeBarres() = assertEquals(
        listOf("603500011111", "603500022222"),
        VoucherText.codesInText(listOf("Numéro de carte : 6035 0001 1111", "Numéro de carte : 6035 0002 2222")).map { it.code })
}
