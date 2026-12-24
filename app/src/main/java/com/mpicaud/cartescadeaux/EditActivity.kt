package com.mpicaud.cartescadeaux

import android.app.AlertDialog
import android.app.DatePickerDialog
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.AutoCompleteTextView
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import com.google.zxing.BarcodeFormat
import java.time.LocalDate
import kotlin.concurrent.thread

class EditActivity : BaseActivity() {
    private var original: Card? = null
    private var known: List<Card> = emptyList()
    private var built = false
    private var expiry: LocalDate? = null

    /** Vrai dès que le format vient d'un scan ou d'un choix explicite : on n'y touche plus. */
    private var formatFixed = false

    /** Logo choisi ou retiré à l'écran ; appliqué seulement à l'enregistrement. */
    private var newLogo: Bitmap? = null
    private var logoRemoved = false
    private lateinit var tile: FrameLayout
    private lateinit var removeLogo: View

    private lateinit var shop: AutoCompleteTextView
    private lateinit var code: EditText
    private lateinit var format: Spinner
    private lateinit var preview: BarcodeView
    private lateinit var problem: TextView
    private lateinit var pin: EditText
    private lateinit var buyer: AutoCompleteTextView
    private lateinit var amount: EditText
    private lateinit var date: TextView
    private lateinit var note: EditText

    override fun onReady() {
        if (built) return
        built = true
        known = try {
            Store.all(this)
        } catch (e: Exception) {
            toast("Les cartes enregistrées sont illisibles : ajout impossible.")
            return finish()
        }
        original = Store.get(this, intent.getStringExtra("id"))
        build()
        original?.let(::fill)
        preview()
        showLogo()
        if (intent.action == Intent.ACTION_SEND) {
            val uri = intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
            if (uri != null) readFile(uri) else toast("Aucun fichier reçu.")
        } else if (intent.getBooleanExtra("scan", false)) scan()
    }

    private fun <T : EditText> style(v: T, h: String, type: Int): T = v.apply {
        hint = h
        inputType = type
        textSize = 17f
        setTextColor(getColor(R.color.ink))
        setHintTextColor(getColor(R.color.ink_soft))
        background = rounded(getColor(R.color.surface), 12)
        setPadding(dp(16), dp(14), dp(16), dp(14))
    }

    private fun LinearLayout.field(label: String, v: View) {
        add(text(label, 14f, R.color.ink_soft), top = 16)
        add(v, top = 6)
    }

    private fun build() {
        val plain = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        shop = style(AutoCompleteTextView(this), "Ex. Fnac, Decathlon", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS)
        shop.threshold = 1
        shop.setAdapter(ArrayAdapter(this, android.R.layout.simple_list_item_1,
            known.map { it.shop }.distinctBy { it.lowercase() }.sorted()))
        code = style(EditText(this), "Numéro contenu dans le code", plain or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD)
        pin = style(EditText(this), "PIN, clé, code à gratter…", plain or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD)
        buyer = style(AutoCompleteTextView(this), "Prénom ou nom", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS)
        buyer.threshold = 1
        buyer.setAdapter(ArrayAdapter(this, android.R.layout.simple_list_item_1,
            known.map { it.buyer }.filter { it.isNotEmpty() }.distinctBy { it.lowercase() }.sorted()))
        amount = style(EditText(this), "Ex. 50 ou 25,50", InputType.TYPE_CLASS_TEXT)
        amount.setRawInputType(InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL)
        note = style(EditText(this), "Offerte par…, conditions…",
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES)
        date = text("Aucune", 17f).apply {
            background = pressable(getColor(R.color.surface), 12)
            setPadding(dp(16), dp(14), dp(16), dp(14))
            setOnClickListener { pickDate() }
        }
        format = Spinner(this).apply {
            adapter = ArrayAdapter(this@EditActivity, android.R.layout.simple_spinner_dropdown_item, Codes.LABELS.values.toList())
            // Un appui sur la liste = choix explicite, même si la valeur ne change pas.
            setOnTouchListener { v, e ->
                if (e.action == android.view.MotionEvent.ACTION_UP) formatFixed = true
                false
            }
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) = preview()
                override fun onNothingSelected(p: AdapterView<*>?) {}
            }
        }
        val watcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                suggestFormat()
                preview()
                showLogo()
            }
        }
        code.addTextChangedListener(watcher)
        shop.addTextChangedListener(watcher)
        preview = BarcodeView(this)
        tile = FrameLayout(this)
        removeLogo = button("Retirer") { newLogo = null; logoRemoved = true; showLogo() }
        problem = text("", 14f, R.color.danger)

        val body = column().apply {
            setPadding(dp(16), 0, dp(16), dp(24))
            add(row().apply {
                add(button("Scanner", true) { scan() }, 0, weight = 1f)
                add(button("Image ou PDF") { pickFile() }, 0, weight = 1f, start = 12)
            }, top = 4)
            field("Enseigne", shop)
            add(row().apply {
                add(tile, dp(52), dp(52))
                add(button("Choisir un logo") { pickLogo() }, 0, weight = 1f, start = 12)
                add(removeLogo, WRAP, start = 8)
            }, top = 10)
            field("Code de la carte", code)
            field("Type de code", column().apply {
                background = rounded(getColor(R.color.surface), 12)
                setPadding(dp(4), dp(4), dp(4), dp(4))
                add(format, h = dp(48))
            })
            add(problem, top = 8)
            add(column().apply {
                background = rounded(Color.WHITE)
                setPadding(dp(8), dp(12), dp(8), dp(12))
                add(preview, h = dp(120))
            }, top = 8)
            field("Clé de validation (facultatif)", pin)
            field(if (original == null) "Montant (facultatif)" else "Solde restant (facultatif)", amount)
            field("Date limite (facultatif)", date)
            field("Acheteur de la carte (facultatif)", buyer)
            field("Note (facultatif)", note)
        }
        setScreen(column().apply {
            add(header(if (original == null) "Nouvelle carte" else "Modifier la carte",
                button("Enregistrer", true) { save() }))
            add(ScrollView(this@EditActivity).apply {
                isFillViewport = true
                addView(body)
            }, h = 0, weight = 1f)
        })
    }

    private fun fill(c: Card) {
        formatFixed = true
        shop.setText(c.shop, false)
        code.setText(c.code)
        select(c.format)
        pin.setText(c.pin)
        buyer.setText(c.buyer, false)
        c.balance?.let { amount.setText(Money.plain(maxOf(0, it))) }
        setDate(c.expiry)
        note.setText(c.note)
    }

    private fun selected(): BarcodeFormat = Codes.FORMATS[format.selectedItemPosition.coerceAtLeast(0)]
    private fun select(f: BarcodeFormat) = format.setSelection(Codes.FORMATS.indexOf(f))

    /** Même type de code que la dernière carte de l'enseigne, sinon déduit du numéro. */
    private fun suggestFormat() {
        if (formatFixed) return
        val s = shop.text.toString().trim()
        val t = code.text.toString().trim()
        val same = known.lastOrNull { it.shop.equals(s, true) }?.format
        select(same?.takeIf { t.isEmpty() || Codes.problem(t, it) == null } ?: Codes.guess(t))
    }

    private fun preview() {
        val t = code.text.toString().trim()
        val err = if (t.isEmpty()) null else Codes.problem(t, selected())
        problem.text = err ?: ""
        problem.visibility = if (err == null) View.GONE else View.VISIBLE
        (preview.parent as View).visibility = if (t.isEmpty() || err != null) View.GONE else View.VISIBLE
        if (t.isNotEmpty() && err == null) preview.show(t, selected())
    }

    private fun showLogo() {
        val s = shop.text.toString()
        val logo = newLogo ?: if (logoRemoved) null else Logos.get(this, s)
        tile.removeAllViews()
        tile.addView(shopTile(s, logo), FrameLayout.LayoutParams(MATCH, MATCH))
        removeLogo.visibility = if (logo == null) View.GONE else View.VISIBLE
    }

    private fun pickLogo() = startActivityForResult(
        Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*"), LOGO
    )

    private fun cropLogo(uri: Uri) {
        thread {
            val image = try { Logos.load(this, uri) } catch (e: Exception) { null }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                if (image == null) return@runOnUiThread toast("Cette image n'a pas pu être ouverte.")
                val crop = CropView(this, image)
                AlertDialog.Builder(this).setTitle("Cadrer le logo")
                    .setMessage("Déplacez l'image, zoomez avec deux doigts.")
                    .setView(crop)
                    .setPositiveButton("Utiliser") { _, _ ->
                        newLogo = crop.result()
                        logoRemoved = false
                        showLogo()
                    }
                    .setNegativeButton("Annuler", null).show()
            }
        }
    }

    private fun setDate(d: LocalDate?) {
        expiry = d
        date.text = d?.fr() ?: "Aucune"
    }

    private fun pickDate() {
        val d = expiry ?: LocalDate.now().plusYears(1)
        DatePickerDialog(this, { _, y, m, j -> setDate(LocalDate.of(y, m + 1, j)) }, d.year, d.monthValue - 1, d.dayOfMonth)
            .apply { setButton(AlertDialog.BUTTON_NEUTRAL, "Aucune date") { _, _ -> setDate(null) } }
            .show()
    }

    private fun save() {
        val s = shop.text.toString().trim()
        val t = code.text.toString().trim()
        val a = amount.text.toString().trim()
        val cents = if (a.isEmpty()) null else Money.parse(a)
        when {
            s.isEmpty() -> { shop.error = "Indiquez l'enseigne"; shop.requestFocus(); return }
            t.isEmpty() -> { code.error = "Scannez ou saisissez le code"; code.requestFocus(); return }
            Codes.problem(t, selected()) != null -> return toast(Codes.problem(t, selected())!!)
            a.isNotEmpty() && cents == null -> { amount.error = "Montant non valide"; amount.requestFocus(); return }
        }
        val base = original ?: Card(shop = s, code = t, format = selected())
        val card = base.copy(
            shop = s, code = t, format = selected(), pin = pin.text.toString().trim(),
            buyer = buyer.text.toString().trim(),
            expiry = expiry, note = note.text.toString().trim()
        ).withBalance(cents)
        val twin = known.find { it.id != card.id && it.code == t }
        if (twin == null) store(card)
        else confirm("Ce code existe déjà", "Il est enregistré pour ${twin.shop}.", "Enregistrer quand même") { store(card) }
    }

    private fun store(card: Card) = try {
        newLogo?.let { Logos.set(this, card.shop, it) } ?: if (logoRemoved) Logos.remove(this, card.shop) else Unit
        Store.update(this, original, card)
        finish()
    } catch (e: Exception) {
        toast("Enregistrement impossible : ${e.message}")
    }

    private fun scan() = startActivityForResult(Intent(this, ScanActivity::class.java), SCAN)

    private fun pickFile() = startActivityForResult(
        Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
            .putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("image/*", "application/pdf")), FILE
    )

    @Deprecated("API Activity")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (resultCode != RESULT_OK || data == null || !built) return
        when (requestCode) {
            SCAN -> apply(Scanned(data.getStringExtra("text")!!, BarcodeFormat.valueOf(data.getStringExtra("format")!!)))
            FILE -> data.data?.let(::readFile)
            LOGO -> data.data?.let(::cropLogo)
        }
    }

    private fun apply(s: Scanned) {
        formatFixed = true
        code.setText(s.text)
        select(s.format)
        preview()
    }

    private fun readFile(uri: Uri) {
        val wait = AlertDialog.Builder(this).setMessage("Recherche du code…").setCancelable(false).show()
        thread {
            val found = try { FileReader.read(this, uri) } catch (e: Exception) { null }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                wait.dismiss()
                when {
                    found == null -> toast("Ce fichier n'a pas pu être ouvert.")
                    found.isEmpty() -> toast("Aucun code trouvé. Recadrez l'image sur le code, ou saisissez le numéro.")
                    found.size == 1 -> apply(found[0])
                    else -> AlertDialog.Builder(this).setTitle("Plusieurs codes trouvés")
                        .setItems(found.map { "${Codes.LABELS[it.format]}\n${it.text.take(60)}" }.toTypedArray()) { _, i -> apply(found[i]) }
                        .show()
                }
            }
        }
    }

    private companion object {
        const val SCAN = 1
        const val FILE = 2
        const val LOGO = 3
    }
}
