package com.mpicaud.cartescadeaux

import java.text.Normalizer
import java.time.LocalDate
import java.time.YearMonth

/** Ce que le texte d'un bon laisse reconnaître ; null = non trouvé ou trop incertain. */
data class Voucher(
    val shop: String? = null,
    val amount: Long? = null,
    val expiry: LocalDate? = null,
    val pin: String? = null,
    val code: String? = null,
) {
    fun orElse(o: Voucher) = Voucher(shop ?: o.shop, amount ?: o.amount, expiry ?: o.expiry, pin ?: o.pin, code ?: o.code)
}

/** Analyse du texte d'un PDF. Aucune dépendance à Android : testable sur PC. */
object VoucherText {
    /**
     * page : texte de la page du code ; all : tout le document (complète ce que la page ne dit pas).
     * scanned : contenu du code-barres, s'il a été lu.
     * heading : texte au-dessus des cartes, où se trouvent les titres de colonnes d'un tableau.
     */
    fun analyse(
        page: String, all: String, fileName: String, scanned: String?, knownShops: List<String>,
        today: LocalDate = LocalDate.now(), heading: String = "",
    ): Voucher {
        fun one(raw: String): Voucher {
            val t = Text(raw)
            val code = scanned ?: code(t)
            return Voucher(shop(t, fileName, knownShops), amount(t), expiry(t, today), pin(t, code, fold(heading)), code.takeIf { scanned == null })
        }
        val first = one(page)
        return if (all == page) first else first.orElse(one(all))
    }

    /** Un code trouvé dans un document qui en contient plusieurs. page : indice à partir de 0. */
    class Item(val page: Int, val code: String)

    /** Numéros de carte écrits dans le texte, pour les PDF sans code-barres. */
    fun codesInText(pages: List<String>): List<Item> =
        pages.flatMapIndexed { n, p -> codes(Text(p)).distinct().map { Item(n, it) }.toList() }.distinctBy { it.code }

    /**
     * Une fiche par code. Le montant et la clé ne viennent que du bloc de texte propre à la carte :
     * si on ne sait pas délimiter les blocs d'une page, ils restent vides plutôt que faux.
     */
    fun several(
        items: List<Item>, pages: List<String>, fileName: String, knownShops: List<String>,
        today: LocalDate = LocalDate.now(),
    ): List<Voucher> {
        val own = items.map { item ->
            val page = pages.getOrElse(item.page) { "" }
            val same = items.filter { it.page == item.page }.map { it.code }
            val split = if (same.size == 1) mapOf(item.code to page) else blocks(page, same)
            val block = split?.get(item.code)
            if (block == null) Voucher()
            else analyse(block, block, fileName, item.code, knownShops, today, split[HEADING] ?: "")
        }
        // Informations communes, écrites une seule fois : utilisées seulement si aucune carte n'a la sienne.
        val whole = pages.joinToString("\n").let { analyse(it, it, fileName, items.firstOrNull()?.code, knownShops, today) }
        val located = items.groupBy { it.page }.all { (p, l) -> l.size == 1 || blocks(pages.getOrElse(p) { "" }, l.map { it.code }) != null }
        val common = Voucher(
            shop = whole.shop.takeIf { own.all { it.shop == null } },
            expiry = whole.expiry.takeIf { located && own.all { it.expiry == null } },
            amount = whole.amount.takeIf { located && own.all { it.amount == null } },
        )
        return own.map { it.orElse(common) }
    }

    private const val HEADING = ""

    /** Découpe une page en un bloc par code (plus ce qui précède, sous HEADING), ou null si un code n'y est pas écrit une seule fois. */
    private fun blocks(page: String, codes: List<String>): Map<String, String>? {
        val clean = Text(page).clean
        val at = codes.map { c ->
            val plain = c.filter { it.isLetterOrDigit() }
            if (plain.isEmpty() || plain.length > 60) return null
            c to (spaced(plain).findAll(clean).toList().singleOrNull()?.range?.first ?: return null)
        }.sortedBy { it.second }
        // Une ligne répétée avant chaque code (« Carte cadeau 50 € ») marque le début des blocs.
        val lines = ArrayList<Pair<Int, String>>()
        var pos = 0
        for (l in clean.split('\n')) {
            if (l.any { it.isLetter() }) lines += pos to masked(l)
            pos += l.length + 1
        }
        val starts = lines.groupBy({ it.second }, { it.first }).values.filter { s ->
            s.size == at.size && s.indices.all { i -> s[i] <= at[i].second && (i == 0 || s[i] > at[i - 1].second) }
        }.minByOrNull { it.first() } ?: at.map { clean.lastIndexOf('\n', it.second) + 1 }
        if (starts.distinct().size != at.size) return null
        return at.indices.associate { i -> at[i].first to clean.substring(starts[i], starts.getOrElse(i + 1) { clean.length }) } +
            (HEADING to clean.substring(0, starts[0]))
    }

    private fun spaced(plain: String) =
        Regex("(?<![A-Za-z0-9])" + plain.toList().joinToString("[ -]?") { Regex.escape(it.toString()) } + "(?![A-Za-z0-9])")

    /** Texte nettoyé, et sa version sans accents ni majuscules, de même longueur. */
    private class Text(raw: String) {
        val clean = raw.replace("\r\n", "\n").replace('\r', '\n')
            .map { if (it != '\n' && (it.isWhitespace() || it in "\u00a0\u202f\u2009")) ' ' else if (it in "’‘`´") '\'' else it }
            .filter { it == '\n' || it >= ' ' && it !in "\u00ad\u200b\ufeff\ufffe\uffff" }
            .joinToString("").replace(Regex(" {2,}"), " ").replace(Regex(" ?\n ?"), "\n")
        val folded = fold(clean)
    }

    private fun fold(s: String): String {
        val b = StringBuilder(s.length)
        for (c in s) b.append(if (c.code < 128) c.lowercaseChar() else Normalizer.normalize(c.toString(), Normalizer.Form.NFD)[0].lowercaseChar())
        return b.toString()
    }

    // ---- Date limite ----

    private const val MONTHS = "janvier|fevrier|mars|avril|mai|juin|juillet|aout|septembre|octobre|novembre|decembre"
    private val MONTH_LIST = MONTHS.split("|")
    private val DAY_NUM = Regex("""(?<![\d/.-])(\d{1,2}) ?[/.-] ?(\d{1,2}) ?[/.-] ?(\d{4}|\d{2})(?!\d)""")
    private val DAY_ISO = Regex("""(?<![\d/.-])(\d{4})-(\d{2})-(\d{2})(?!\d)""")
    private val DAY_WORD = Regex("""(?<!\d)(\d{1,2})(?:er)? ($MONTHS) (\d{4})(?!\d)""")
    private val MONTH_NUM = Regex("""(?<![\d/.-])(\d{1,2}) ?/ ?(\d{4})(?!\d)""")
    private val MONTH_WORD = Regex("""(?<!\d )(?<!\der )\b($MONTHS) (\d{4})(?!\d)""")
    private val LIMIT = Regex("""valable|valide|validite|expir|date limite|echeance|avant le|jusqu|utilisable|a utiliser""")
    private val NOT_LIMIT = Regex("""emis\b|emission|achat|achete|commande|cree|creation|edite|edition|activation|active le|naissance|imprime|facture|envoye""")

    private class Day(val at: IntRange, val date: LocalDate, val wholeMonth: Boolean)

    private fun days(f: String): List<Day> {
        val out = ArrayList<Day>()
        fun add(m: MatchResult, y: Int, mo: Int, d: Int?) {
            val year = if (y < 100) 2000 + y else y
            if (year !in 2015..2070 || out.any { it.at.first <= m.range.last && m.range.first <= it.at.last }) return
            val date = try {
                if (d == null) YearMonth.of(year, mo).atEndOfMonth() else LocalDate.of(year, mo, d)
            } catch (e: java.time.DateTimeException) {
                return
            }
            out += Day(m.range, date, d == null)
        }
        fun MatchResult.n(i: Int) = groupValues[i].toInt()
        DAY_NUM.findAll(f).forEach { add(it, it.n(3), it.n(2), it.n(1)) }
        DAY_ISO.findAll(f).forEach { add(it, it.n(1), it.n(2), it.n(3)) }
        DAY_WORD.findAll(f).forEach { add(it, it.n(3), MONTH_LIST.indexOf(it.groupValues[2]) + 1, it.n(1)) }
        MONTH_NUM.findAll(f).forEach { add(it, it.n(2), it.n(1), null) }
        MONTH_WORD.findAll(f).forEach { add(it, it.n(2), MONTH_LIST.indexOf(it.groupValues[1]) + 1, null) }
        return out.sortedBy { it.at.first }
    }

    private fun expiry(t: Text, today: LocalDate): LocalDate? {
        val f = t.folded
        val all = days(f)
        // Distance au libellé « valable, expire… » le plus proche ; null si aucun ou si un autre libellé est plus près.
        val near = arrayOfNulls<Int>(all.size)
        val excluded = BooleanArray(all.size)
        all.forEachIndexed { i, d ->
            val prevEnd = if (i == 0) 0 else all[i - 1].at.last + 1
            val from = maxOf(prevEnd, d.at.first - 90)
            val before = f.substring(from, d.at.first)
            val yes = LIMIT.findAll(before).lastOrNull()?.range?.last ?: -1
            val no = NOT_LIMIT.findAll(before).lastOrNull()?.range?.last ?: -1
            when {
                // « du 01/01/2026 au 31/12/2027 » : la seconde date hérite du libellé de la première.
                i > 0 && Regex("""\s*(et )?(au|jusqu'au|-|–|a)\s*""").matches(before) && (near[i - 1] != null) -> {
                    near[i] = near[i - 1]
                    near[i - 1] = null
                    excluded[i - 1] = true
                }
                no > yes -> excluded[i] = true
                yes >= 0 -> near[i] = before.length - yes
            }
        }
        all.indices.filter { near[it] != null }.minWithOrNull(compareBy({ near[it] }, { -all[it].date.toEpochDay() }))
            ?.let { return all[it].date }
        return all.indices.filter { !excluded[it] && !all[it].wholeMonth && all[it].date > today }
            .map { all[it].date }.distinct().singleOrNull()
    }

    // ---- Montant ----

    private val AMOUNT = Regex("""(?<![\d.,])(\d{1,3}(?:[ .]\d{3})+|\d{1,5})(?:[.,](\d{1,2}))? ?(?:€|eur\b|euros?\b)(\d{2}(?!\d))?""")
    private val AMOUNT_BEFORE = Regex("""(?:€|\beur) ?(\d{1,5})(?:[.,](\d{1,2}))?(?![\d.,]*\d)""")
    private val STRONG = Regex("""montant|valeur|solde|credit""")
    private val WEAK = Regex("""cadeau|bon d'achat|carte|cheque|\bbon\b""")
    private val NOT_BEFORE = Regex("""minim|a partir|\bdes\b|frais|capital|tva|livraison|maxim|inferieur|superieur|plafond|tranche|total|remise|prix|paye|regle|facture""")
    private val NOT_AFTER = Regex("""^ ?(/|par |la |ttc|ht\b|minim|d'achats?\b|de frais|de remise|offert)""")

    private fun amount(t: Text): Long? {
        val f = t.folded
        val hits = AMOUNT.findAll(f).toList().ifEmpty { AMOUNT_BEFORE.findAll(f).toList() }
        val scores = HashMap<Long, Int>()
        for (m in hits) {
            val whole = m.groupValues[1].filter { it.isDigit() }.toLong()
            val cents = (m.groupValues[2].ifEmpty { m.groupValues.getOrElse(3) { "" } }).padEnd(2, '0').toLong()
            val v = whole * 100 + cents
            val lineStart = f.lastIndexOf('\n', m.range.first - 1).let { if (m.range.first == 0) 0 else it + 1 }
            val line = f.substring(maxOf(lineStart, m.range.first - 60), m.range.first)
            val rest = f.substring(m.range.last + 1).substringBefore('\n')
            if (v == 0L || NOT_BEFORE.containsMatchIn(line) || NOT_AFTER.containsMatchIn(rest)) continue
            val alone = line.isBlank() && rest.isBlank()
            val above = if (line.isNotBlank() || lineStart < 2) "" else f.substring(0, lineStart - 1).substringAfterLast('\n')
            if (alone && NOT_BEFORE.containsMatchIn(above)) continue
            val score = when {
                STRONG.containsMatchIn(line) || STRONG.containsMatchIn(above) -> 100
                WEAK.containsMatchIn(line) || WEAK.containsMatchIn(above) -> 50
                alone -> 40
                else -> 10
            }
            // La répétition départage à libellé égal, sans jamais passer devant un meilleur libellé.
            val old = scores[v] ?: 0
            scores[v] = maxOf(old / 10 * 10, score) + minOf(9, old % 10 + 1)
        }
        val best = scores.values.maxOrNull() ?: return null
        return scores.filterValues { it == best }.keys.singleOrNull()
    }

    // ---- Clé et numéro ----

    private val PIN_LABEL = Regex(
        """code pin|\bpin\b|\bcle(?:f)? (?:de |d')?(?:validation|securite|controle|activation|verification|web)|""" +
            """code (?:de |d'|a )?(?:validation|securite|controle|secret|confidentiel|verification|activation|gratter)|""" +
            """cryptogramme|\bcvv\b|\bcvc\b|\bclef?\b|mot de passe"""
    )
    private val PIN_VALUE = Regex("""\d{2,4}(?: \d{2,4}){1,2}(?![\w/.,€-]| ?€| ?eur)|(?=[A-Za-z]*\d)[A-Za-z0-9]{3,12}(?![\w/€-]|[.,]\d| ?€| ?eur)""")
    private val CODE_LABEL = Regex(
        """(?:numero|n[°ºo]|n\.) ?(?:de )?(?:la |votre |l')?(?:e-?)?(?:carte|cheque|bon|code)(?:[ -]cadeau)?(?: d'achat)?|""" +
            """code (?:de la |de votre |du )?(?:e-?carte|carte|cadeau|barres?|avantage|cheque|bon)(?:[ -]cadeau)?"""
    )
    private val CODE_VALUE = Regex("""[A-Z0-9]{2,6}(?:[ -][A-Z0-9]{2,6}){1,7}(?![\w/€]|[.,]\d| ?€)|[A-Z0-9]{6,40}(?![\w/€]|[.,]\d| ?€)""")
    private val BETWEEN = Regex("""^ ?(?:\([^)\n]*\))? ?(?:est|n[°ºo])? ?[:=\-–]* ?""")

    /** Valeur sur la ligne du libellé, sinon seule sur l'une des trois lignes suivantes. */
    private fun labelled(t: Text, label: Regex, value: Regex, ok: (String) -> Boolean): Sequence<String> = sequence {
        for (m in label.findAll(t.folded)) {
            val rest = t.clean.substring(m.range.last + 1)
            val line = rest.substringBefore('\n')
            val start = BETWEEN.find(line)?.range?.last?.plus(1) ?: 0
            val here = value.matchAt(line, start)?.value?.let(::squeeze)?.takeIf(ok)
            if (here != null) { yield(here); continue }
            val side = column(t, m, rest, value)?.let(::squeeze)?.takeIf(ok)
            if (side != null) { yield(side); continue }
            if (line.substring(start).isNotBlank()) continue
            rest.substringAfter('\n', "").lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.take(3)
                .firstOrNull { l -> value.matchEntire(l) != null && ok(squeeze(l)) }?.let { yield(squeeze(it)) }
        }
    }

    private val OTHER_LABEL = Regex("""montant|valeur|solde|expir|validite|\bdate|numero|n[°ºo]\b|\bcode|\bcle\b|\bpin\b""")

    /** Libellés côte à côte (« Montant  Clé ») et valeurs dessous : on lit la colonne du bord concerné. */
    private fun column(t: Text, label: MatchResult, rest: String, value: Regex): String? {
        val before = t.folded.substring(0, label.range.first).substringAfterLast('\n').trim()
        val after = fold(rest.substringBefore('\n')).trim(' ', ':')
        val below = rest.substringAfter('\n', "").substringBefore('\n').trim()
        if (before.length + after.length > 60) return null
        return when {
            before.isNotEmpty() && after.isEmpty() && OTHER_LABEL.containsMatchIn(before) ->
                value.matchEntire(below.substringAfterLast(' '))?.value
            before.isEmpty() && after.isNotEmpty() && OTHER_LABEL.containsMatchIn(after) ->
                value.matchAt(below, 0)?.value
            else -> null
        }
    }

    private fun squeeze(s: String) = s.replace(" ", "")

    private fun code(t: Text): String? = codes(t).firstOrNull()

    private fun codes(t: Text) = labelled(t, CODE_LABEL, CODE_VALUE) { v ->
        v.count { it.isDigit() } >= 4 && v.count { it.isLetterOrDigit() } >= 6 && days(v).isEmpty()
    }

    private fun pin(t: Text, code: String?, heading: String): String? {
        val plain = code?.filter { it.isLetterOrDigit() }
        fun ok(v: String) = v.any { it.isDigit() } && (plain == null || !plain.contains(v) || v.length < 5 && !plain.endsWith(v))
        labelled(t, PIN_LABEL, PIN_VALUE, ::ok).firstOrNull()?.let { return it }
        // Tableau : « Numéro  Code PIN  Montant » puis, dessous, les valeurs sur une même ligne.
        if (plain.isNullOrEmpty() || plain.length > 60 || !PIN_LABEL.containsMatchIn(heading + "\n" + t.folded)) return null
        val spaced = plain.toList().joinToString("[ -]?") { Regex.escape(it.toString()) }
        val m = Regex("""$spaced ?[|;]? ?""").find(t.clean) ?: return null
        return PIN_VALUE.matchAt(t.clean, m.range.last + 1)?.value?.let(::squeeze)?.takeIf(::ok)
    }

    // ---- Enseigne ----

    private val SHOPS = """
        Fnac|Darty|Decathlon|Carrefour|Auchan|E.Leclerc|Leclerc|Intermarché|Super U|Hyper U|Système U|Monoprix|Franprix|Casino|Cora|Lidl|Aldi|
        Leroy Merlin|Castorama|Brico Dépôt|Bricomarché|Mr Bricolage|Bricorama|Weldom|Truffaut|Jardiland|Gamm vert|Botanic|
        Boulanger|Electro Dépôt|LDLC|Cdiscount|Amazon|Rakuten|Micromania|Apple|Google Play|PlayStation|Xbox|Nintendo|Steam|Netflix|Spotify|Deezer|
        Ikea|Conforama|Maisons du Monde|Alinéa|La Redoute|Habitat|GiFi|Centrakor|La Foir'Fouille|Zôdio|Alice Délice|Nature & Découvertes|Cultura|
        Sephora|Marionnaud|Nocibé|Yves Rocher|L'Occitane|Rituals|Kiko|Adopt|
        Zara|H&M|Kiabi|Celio|Jules|Brice|Camaïeu|Promod|Etam|Undiz|Pimkie|Bershka|Uniqlo|C&A|Gémo|La Halle|Zalando|Vertbaudet|Okaïdi|Orchestra|
        Jacadi|Petit Bateau|Du Pareil au Même|Galeries Lafayette|Printemps|BHV|Zadig & Voltaire|Devred|Armand Thiery|Bonobo|Cache Cache|
        Intersport|Go Sport|Sport 2000|Foot Locker|Courir|Nike|Adidas|JD Sports|Eram|San Marina|Minelli|Sarenza|Chaussea|
        King Jouet|JouéClub|La Grande Récré|Picwictoys|Toys R Us|Lego|Oxybul|Fnac Spectacles|
        Pathé|Gaumont|UGC|CGR|Kinepolis|Disneyland|Parc Astérix|Puy du Fou|Zoo de Beauval|
        Airbnb|Booking|SNCF|Uber Eats|Uber|Deliveroo|Air France|Pierre & Vacances|Center Parcs|Accor|
        TotalEnergies|Norauto|Feu Vert|Midas|Buffalo Grill|Courtepaille|Hippopotamus|McDonald's|Burger King|KFC|Starbucks|Flunch|Léon|
        Picard|Grand Frais|Nicolas|Nespresso|Jeff de Bruges|De Neuville|Interflora|Histoire d'Or|Swarovski|Pandora|Marc Orian|
        Smartbox|Wonderbox|Vivabox|Illicado|Kadéos|Cadhoc|Tir Groupé|Chèque Lire|Chèque Culture|Chèque Cadhoc|Up Cadhoc
    """.replace(Regex("\\s*\n\\s*"), "").split("|")

    /** Mots courants : reconnus seulement s'ils sont écrits comme un nom (majuscule), jamais « au printemps ». */
    private val COMMON = setOf("Printemps", "Courir", "Jules", "Brice", "Habitat", "Apple", "Casino", "Steam", "Picard", "Nicolas", "Léon", "Adopt", "Midas", "Nature & Découvertes", "Orchestra")
    /** Cartes acceptées dans plusieurs enseignes : leur nom passe avant la liste des magasins partenaires. */
    private val MULTI = setOf("Illicado", "Kadéos", "Cadhoc", "Tir Groupé", "Chèque Lire", "Chèque Culture", "Up Cadhoc", "Chèque Cadhoc")
    private val SITE = Regex("""\bwww\.([a-z0-9-]{3,30})\.(?:fr|com|net|eu)\b""")

    private fun words(s: String) = " " + fold(s).replace(Regex("[^a-z0-9]+"), " ").trim() + " "

    private fun shop(t: Text, fileName: String, known: List<String>): String? {
        val body = words(t.clean)
        val file = words(fileName)
        val names = LinkedHashMap<String, String>()
        (known + SHOPS).forEach { n -> words(n).let { if (it.length >= 4) names.putIfAbsent(it, n.trim()) } }
        val mine = known.map(::words).toSet()

        class Hit(val key: String, val name: String, val score: Int, val at: Int)
        val hits = names.mapNotNull { (key, name) ->
            var n = 0
            var at = body.indexOf(key)
            val first = if (at < 0) Int.MAX_VALUE else at
            while (at >= 0) { n++; at = body.indexOf(key, at + key.length - 1) }
            if (name in COMMON && !Regex("""(?<![\p{L}\d])(?:${Regex.escape(name)}|${Regex.escape(name.uppercase())})(?![\p{L}\d])""").containsMatchIn(t.clean)) n = 0
            val inFile = key in file
            if (n == 0 && !inFile) null
            else Hit(key, name, minOf(n, 10) + (if (inFile) 20 else 0) + (if (key in mine) 2 else 0) + (if (name in MULTI) 5 else 0), first)
        }.let { l -> l.filter { h -> l.none { it !== h && h.key.trim() in it.key && it.score >= h.score } } } // « Fnac » dans « Fnac Spectacles »
        val best = hits.maxOfOrNull { it.score }
        if (best != null) {
            val top = hits.filter { it.score == best }
            // Liste de partenaires citée une fois chacun : on ne devine pas.
            return if (top.size > 2) null else top.minByOrNull { it.at }!!.name
        }
        return SITE.findAll(t.folded).map { it.groupValues[1] }.distinct().singleOrNull()
            ?.replace('-', ' ')?.replaceFirstChar { it.uppercaseChar() }
    }

    /** Garde la mise en page et les libellés, sans les numéros : pour signaler un PDF mal lu. */
    fun masked(text: String) = text
        .replace(Regex("""\S+@\S+"""), "adresse@masquee")
        .replace(Regex("""https?://\S+"""), "https://lien-masque")
        .replace(Regex("""[\p{L}\d]*\d[\p{L}\d]*""")) { m -> m.value.map { if (it.isDigit()) '9' else 'X' }.joinToString("") }
}
