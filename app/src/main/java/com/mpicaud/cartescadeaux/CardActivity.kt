package com.mpicaud.cartescadeaux

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Color
import android.os.Bundle
import android.os.PersistableBundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import java.time.LocalDate

/** Luminosité maximale et écran maintenu allumé, pour la lecture en caisse. */
private fun BaseActivity.brightScreen() {
    window.attributes = window.attributes.apply { screenBrightness = 1f }
    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
}

class CardActivity : BaseActivity() {
    private var pinVisible = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        brightScreen()
    }

    override fun onPause() {
        super.onPause()
        pinVisible = false
    }

    override fun onReady() {
        val c = Store.get(this, intent.getStringExtra("id")) ?: return finish()
        render(c)
    }

    override fun onSynced(cardsChanged: Boolean) {
        if (cardsChanged) onReady()
    }

    private fun copy(label: String, value: String) {
        val clip = ClipData.newPlainText(label, value)
        clip.description.extras = PersistableBundle().apply {
            putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
        }
        getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
        toast("$label copié")
    }

    private fun block() = column().apply {
        background = rounded(getColor(R.color.surface))
        setPadding(dp(16), dp(14), dp(16), dp(14))
    }

    private fun render(c: Card) {
        val body = column().apply { setPadding(dp(16), 0, dp(16), dp(24)) }

        val code = BarcodeView(this)
        code.show(c.code, c.format)
        body.add(column().apply {
            background = rounded(Color.WHITE)
            setPadding(dp(8), dp(16), dp(8), dp(12))
            add(code, h = dp(if (Codes.is2D(c.format)) 260 else 130))
            add(text(c.code, 17f).apply {
                setTextColor(Color.BLACK)
                gravity = Gravity.CENTER
                setPadding(dp(8), dp(12), dp(8), 0)
                maxLines = 3
            })
            add(text("Toucher pour agrandir", 13f).apply {
                setTextColor(0xFF5F6B70.toInt())
                gravity = Gravity.CENTER
            }, top = 4)
            setOnClickListener {
                startActivity(Intent(this@CardActivity, FullscreenActivity::class.java).putExtra("id", c.id))
            }
        })

        if (c.pin.isNotEmpty()) body.add(block().apply {
            add(text("Clé de validation", 14f, R.color.ink_soft))
            add(row().apply {
                add(text(if (pinVisible) c.pin else "•".repeat(6), 26f, bold = true).apply {
                    letterSpacing = 0.12f
                    contentDescription = if (pinVisible) c.pin else "Clé masquée"
                }, 0, weight = 1f)
                add(button(if (pinVisible) "Masquer" else "Afficher") { pinVisible = !pinVisible; render(c) }, WRAP)
            }, top = 4)
        }, top = 12)

        body.add(row().apply {
            add(button("Copier le code") { copy("Code", c.code) }, 0, weight = 1f)
            if (c.pin.isNotEmpty())
                add(button("Copier la clé") { copy("Clé", c.pin) }, 0, weight = 1f, start = 12)
        }, top = 12)

        body.add(block().apply {
            add(text("Solde", 14f, R.color.ink_soft))
            add(text(c.balance?.let(Money::format) ?: "Non renseigné", 26f, bold = true), top = 2)
            if ((c.balance ?: 0) < 0) add(text(
                "Les achats dépassent le montant de la carte. Vérifiez le solde réel, puis corrigez-le avec « Modifier ».",
                15f, R.color.danger), top = 4)
            c.expiry?.let { val (s, col) = expiryLabel(it); add(text(s, 15f, col), top = 4) }
            if (c.buyer.isNotEmpty()) add(text("Achetée par ${c.buyer}", 15f, R.color.ink_soft), top = 4)
            c.expenses.asReversed().take(10).forEach {
                add(row().apply {
                    val who = if (it.by.isEmpty()) "" else " · ${it.by}"
                    add(text(it.date.fr() + who, 15f, R.color.ink_soft), 0, weight = 1f)
                    add(text("−" + Money.format(it.cents), 15f), WRAP)
                }, top = 8)
            }
            if ((c.balance ?: 0) > 0)
                add(button("Enregistrer un achat", true) { spend(c) }, top = 14)
        }, top = 12)

        if (c.note.isNotEmpty()) body.add(block().apply {
            add(text("Note", 14f, R.color.ink_soft))
            add(text(c.note).apply { setTextIsSelectable(true) }, top = 2)
        }, top = 12)

        body.add(row().apply {
            add(button(if (c.archived) "Désarchiver" else "Archiver") {
                Store.update(this@CardActivity, c, c.copy(archived = !c.archived))
                finish()
            }, 0, weight = 1f)
            add(button("Supprimer") {
                confirm("Supprimer la carte ${c.shop} ?", "Le code et la clé seront effacés définitivement.", "Supprimer") {
                    Store.delete(this@CardActivity, c.id)
                    finish()
                }
            }.apply { setTextColor(getColor(R.color.danger)) }, 0, weight = 1f, start = 12)
        }, top = 12)

        val edit = button("Modifier") {
            startActivity(Intent(this, EditActivity::class.java).putExtra("id", c.id))
        }
        setScreen(column().apply {
            add(header(c.shop, edit))
            add(ScrollView(this@CardActivity).apply { addView(body) }, h = 0, weight = 1f)
        })
    }

    /** Ce qui est tapé dans from remplit to : dépense + nouveau solde = solde actuel. */
    private fun link(from: EditText, to: EditText, balance: Long) = from.addTextChangedListener(object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
        override fun afterTextChanged(s: Editable?) {
            if (!from.hasFocus()) return // rempli par l'autre champ, pas par l'utilisateur
            val v = Money.parse(s.toString())
            from.error = if (v != null && v > balance) "Supérieur au solde actuel" else null
            to.error = null
            to.setText(if (v == null || v > balance) "" else Money.plain(balance - v))
        }
    })

    private fun spend(c: Card) {
        val balance = c.balance ?: return
        fun money(value: String) = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT
            setRawInputType(InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL)
            setSelectAllOnFocus(true)
            setText(value)
        }
        val f = money(Money.plain(balance))
        val rest = money(Money.plain(0))
        link(f, rest, balance)
        link(rest, f, balance)
        val who = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
            setText(userName(this@CardActivity))
        }
        ask(
            "Enregistrer un achat", "Solde actuel : ${Money.format(balance)}. Remplissez la dépense ou le nouveau solde.",
            "Enregistrer", listOf(f, rest, who), f, listOf("Dépense", "Nouveau solde", "Payé par (facultatif)")
        ) {
            val m = Money.parse(f.text.toString())
            when {
                m == null -> "Indiquez la dépense ou le nouveau solde"
                m == 0L -> "La dépense est nulle"
                m > balance -> "Supérieur au solde"
                else -> {
                    val by = who.text.toString().trim()
                    // Le premier nom saisi devient celui de l'appareil ; ensuite, il se change dans le menu.
                    if (userName(this).isEmpty()) setUserName(this, by)
                    val n = c.spend(m, LocalDate.now(), by)
                    Store.update(this, c, n)
                    onReady()
                    if (n.balance == 0L) confirm("La carte est vide", "L'archiver ?", "Archiver") {
                        Store.update(this, n, n.copy(archived = true))
                        finish()
                    }
                    null
                }
            }
        }
    }
}

/** Code seul, fond blanc. Les codes-barres sont affichés en paysage pour des barres plus larges. */
class FullscreenActivity : BaseActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        brightScreen()
    }

    override fun onReady() {
        val c = Store.get(this, intent.getStringExtra("id")) ?: return finish()
        requestedOrientation = if (Codes.is2D(c.format)) ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        else ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        val code = BarcodeView(this).apply { show(c.code, c.format) }
        setScreen(column().apply {
            setBackgroundColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(24), dp(8), dp(24))
            add(code, h = 0, weight = 1f)
            add(text(c.code, 20f).apply {
                setTextColor(Color.BLACK)
                gravity = Gravity.CENTER
            }, top = 12)
            contentDescription = "Toucher pour fermer"
            setOnClickListener { finish() }
        })
    }
}
