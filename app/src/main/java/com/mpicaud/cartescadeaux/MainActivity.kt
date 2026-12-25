package com.mpicaud.cartescadeaux

import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.ListView
import android.widget.PopupMenu
import android.widget.TextView
import org.json.JSONObject
import java.time.LocalDate
import javax.crypto.AEADBadTagException
import kotlin.concurrent.thread

class MainActivity : BaseActivity() {
    private lateinit var search: EditText
    private lateinit var total: TextView
    private lateinit var empty: TextView
    private lateinit var syncError: TextView
    private var syncPassword: String? = null
    private var showArchived = false
    private var shown: List<Card> = emptyList()
    private var exportPassword: String? = null

    private val adapter = object : BaseAdapter() {
        override fun getCount() = shown.size
        override fun getItem(position: Int) = shown[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View = item(shown[position])
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        search = EditText(this).apply {
            hint = "Rechercher une enseigne, un acheteur"
            isSingleLine = true
            textSize = 16f
            setTextColor(getColor(R.color.ink))
            setHintTextColor(getColor(R.color.ink_soft))
            background = rounded(getColor(R.color.surface), 24)
            setPadding(dp(20), dp(12), dp(20), dp(12))
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) = refresh()
            })
        }
        total = text("", 15f, R.color.ink_soft)
        syncError = text("", 14f, R.color.danger).apply { setPadding(dp(20), dp(4), dp(20), dp(4)) }
        empty = text("", 16f, R.color.ink_soft).apply {
            gravity = Gravity.CENTER
            setPadding(dp(40), 0, dp(40), dp(40))
        }
        val list = ListView(this).apply {
            divider = null
            clipToPadding = false
            setPadding(dp(16), dp(4), dp(16), dp(8))
            selector = android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
            adapter = this@MainActivity.adapter
        }
        val more = text("⋮", 26f, R.color.accent).apply {
            gravity = Gravity.CENTER
            contentDescription = "Menu"
            background = pressable(Color.TRANSPARENT, 24)
            setOnClickListener { menu(this) }
        }
        setScreen(column().apply {
            add(row().apply {
                setPadding(dp(20), dp(12), dp(8), dp(4))
                add(column().apply {
                    add(text("Cartes cadeaux", 26f, bold = true))
                    add(total)
                }, 0, weight = 1f)
                add(more, dp(48), dp(48))
            })
            add(syncError)
            add(column().apply {
                setPadding(dp(16), dp(8), dp(16), dp(8))
                add(search)
            })
            add(list, h = 0, weight = 1f)
            add(empty, h = 0, weight = 1f)
            list.emptyView = empty
            add(row().apply {
                setPadding(dp(16), dp(8), dp(16), dp(12))
                add(button("Saisir") { edit("") }, 0, weight = 1f)
                add(button("Scanner") { edit("scan") }, 0, weight = 1f, start = 8)
                add(button("PDF", true) { edit("fichier") }, 0, weight = 1f, start = 8)
            })
        })
    }

    private fun edit(source: String) =
        startActivity(Intent(this, EditActivity::class.java).putExtra("source", source))

    override fun onReady() = refresh()
    override fun onSynced(cardsChanged: Boolean) = refresh()

    private fun refresh() {
        val problem = if (Sync.enabled(this)) Sync.error else null
        syncError.text = problem ?: ""
        syncError.visibility = if (problem == null) View.GONE else View.VISIBLE
        val cards = try {
            Store.all(this)
        } catch (e: Exception) {
            shown = emptyList()
            adapter.notifyDataSetChanged()
            total.text = ""
            empty.text = "Les cartes enregistrées n'ont pas pu être déchiffrées. Le fichier est conservé. " +
                "Redémarrez le téléphone ; si cela persiste, menu ⋮ puis « Restaurer une sauvegarde »."
            return
        }
        val q = search.text.toString().trim()
        shown = cards.filter { it.archived == showArchived }
            .filter { it.shop.contains(q, true) || it.buyer.contains(q, true) || it.note.contains(q, true) }
            .sortedWith(compareBy({ it.expiry ?: LocalDate.MAX }, { it.shop.lowercase() }))
        val sum = shown.sumOf { maxOf(0, it.balance ?: 0) }
        total.text = when {
            showArchived -> "Cartes archivées : ${shown.size}"
            shown.isEmpty() -> ""
            else -> "${shown.size} carte${if (shown.size > 1) "s" else ""} · ${Money.format(sum)} disponibles"
        }
        empty.text = when {
            q.isNotEmpty() -> "Aucune carte ne correspond à « $q »."
            showArchived -> "Aucune carte archivée."
            else -> "Aucune carte pour l'instant.\nOuvrez un PDF ou partagez-le depuis votre messagerie, " +
                "ou scannez une carte."
        }
        adapter.notifyDataSetChanged()
    }

    private fun item(c: Card): View {
        val inner = row().apply {
            background = pressable(getColor(R.color.surface))
            setPadding(dp(14), dp(14), dp(16), dp(14))
            add(shopTile(c.shop), dp(44), dp(44))
            add(column().apply {
                add(text(c.shop, 17f, bold = true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
                val (s, color) = c.expiry?.let { expiryLabel(it) } ?: ("Sans date limite" to R.color.ink_soft)
                add(text(s, 14f, color), top = 2)
                if (c.buyer.isNotEmpty()) add(text("Achetée par ${c.buyer}", 14f, R.color.ink_soft).apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                }, top = 2)
            }, 0, weight = 1f, start = 14)
            c.balance?.let { add(text(Money.format(it), 18f, bold = true), WRAP, start = 12) }
            setOnClickListener {
                startActivity(Intent(this@MainActivity, CardActivity::class.java).putExtra("id", c.id))
            }
        }
        return column().apply {
            setPadding(0, dp(4), 0, dp(4))
            add(inner)
        }
    }

    private fun menu(anchor: View) = PopupMenu(this, anchor).apply {
        menu.add(0, 1, 0, if (showArchived) "Cartes en cours" else "Cartes archivées")
        menu.add(0, 2, 1, "Exporter une sauvegarde")
        menu.add(0, 3, 2, "Restaurer une sauvegarde")
        menu.add(0, 5, 3, "Synchronisation")
        menu.add(0, 6, 4, "Nom sur cet appareil")
        menu.add(0, 4, 5, "Verrouillage par empreinte").apply {
            isCheckable = true
            isChecked = lockEnabled(this@MainActivity)
        }
        menu.add(0, 7, 6, "À propos")
        setOnMenuItemClickListener {
            when (it.itemId) {
                1 -> { showArchived = !showArchived; refresh() }
                2 -> askExport()
                3 -> pick(Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*"), IMPORT)
                5 -> syncMenu()
                6 -> askName()
                7 -> about()
                4 -> setLockEnabled(this@MainActivity, !it.isChecked)
            }
            true
        }
        show()
    }

    private fun pick(i: Intent, code: Int) =
        startActivityForResult(i.addCategory(Intent.CATEGORY_OPENABLE), code)

    private fun passwordField(h: String) = EditText(this).apply {
        hint = h
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
    }

    private fun askExport() {
        val a = passwordField("Mot de passe (8 caractères minimum)")
        val b = passwordField("Confirmer le mot de passe")
        ask(
            "Exporter une sauvegarde",
            "Le fichier est chiffré. Sans ce mot de passe, il sera impossible de le relire.",
            "Continuer", listOf(a, b)
        ) {
            val p = a.text.toString()
            when {
                p.length < 8 -> "8 caractères minimum"
                p != b.text.toString() -> "Les mots de passe sont différents"
                else -> {
                    exportPassword = p
                    pick(
                        Intent(Intent.ACTION_CREATE_DOCUMENT).setType("application/octet-stream")
                            .putExtra(Intent.EXTRA_TITLE, "cartes-cadeaux-${LocalDate.now()}.ccb"), EXPORT
                    )
                    null
                }
            }
        }
    }

    @Deprecated("API Activity")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        val uri = data?.data
        if (resultCode != RESULT_OK || uri == null) return
        when (requestCode) {
            EXPORT -> export(uri)
            IMPORT -> import(uri)
            FOLDER -> enableSync(uri)
        }
    }

    private fun about() {
        val version = packageManager.getPackageInfo(packageName, 0).versionName
        AlertDialog.Builder(this).setIcon(R.mipmap.ic_launcher).setTitle("Cartes cadeaux $version")
            .setMessage(
                "© 2026 Mickaël Picaud\n\n" +
                    "Logiciel libre sous licence GNU GPL version 3, fourni sans aucune garantie.\n\n" +
                    "Lecture et dessin des codes : ZXing, licence Apache 2.0.\n\n" +
                    "Code source :\n$GITHUB"
            )
            .setPositiveButton("Fermer", null)
            .setNegativeButton("GitHub") { _, _ -> browse(GITHUB) }
            .setNeutralButton("Versions") { _, _ -> browse("$GITHUB/releases") }
            .show()
    }

    /** C'est le navigateur qui se connecte : l'application n'a toujours pas besoin d'Internet. */
    private fun browse(url: String) = try {
        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    } catch (e: ActivityNotFoundException) {
        toast("Aucun navigateur installé.")
    }

    private fun askName() {
        val f = EditText(this).apply {
            hint = "Prénom ou nom"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
            setText(userName(this@MainActivity))
        }
        ask("Nom sur cet appareil", "Il est proposé pour les achats enregistrés ici.", "Enregistrer", listOf(f)) {
            setUserName(this, f.text.toString())
            null
        }
    }

    private fun syncMenu() {
        if (Sync.enabled(this)) {
            AlertDialog.Builder(this).setTitle("Synchronisation active")
                .setMessage(Sync.error ?: Sync.status)
                .setPositiveButton("Synchroniser") { _, _ -> Sync.request(this) }
                .setNegativeButton("Arrêter") { _, _ ->
                    confirm("Arrêter la synchronisation ?", "Les cartes restent sur cet appareil et sur l'autre.", "Arrêter") {
                        Sync.disable(this)
                        refresh()
                    }
                }
                .setNeutralButton("Fermer", null).show()
            return
        }
        val a = passwordField("Mot de passe (8 caractères minimum)")
        val b = passwordField("Confirmer le mot de passe")
        ask(
            "Activer la synchronisation",
            "Utilisez le même mot de passe sur tous vos appareils. Vous choisirez ensuite le dossier partagé, " +
                "par exemple avec Syncthing.",
            "Choisir le dossier", listOf(a, b)
        ) {
            val p = a.text.toString()
            when {
                p.length < 8 -> "8 caractères minimum"
                p != b.text.toString() -> "Les mots de passe sont différents"
                else -> {
                    syncPassword = p
                    startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), FOLDER)
                    null
                }
            }
        }
    }

    private fun enableSync(tree: Uri) {
        val p = syncPassword
        syncPassword = null
        if (p == null) return toast("Activation interrompue : recommencez.")
        background("Activation…", {
            Sync.enable(applicationContext, tree, p) ?: "Synchronisation activée."
        }) { "Activation impossible : ${it.message}" }
    }

    private fun export(uri: Uri) {
        val p = exportPassword
        exportPassword = null
        if (p == null) return toast("Export interrompu : recommencez.")
        background("Chiffrement…", {
            val cards = Store.all(this)
            val json = State(cards).toJson().put("logos", JSONObject(Logos.export(this)))
            val data = Backup.seal(json.toString(), p)
            contentResolver.openOutputStream(uri, "wt")!!.use { it.write(data) }
            "${cards.size} carte(s) sauvegardée(s)."
        }) { "L'export a échoué : ${it.message}" }
    }

    private fun import(uri: Uri) {
        val f = passwordField("Mot de passe de la sauvegarde")
        ask(
            "Restaurer une sauvegarde",
            "Les cartes absentes seront ajoutées. Celles déjà présentes ne changent pas.",
            "Restaurer", listOf(f)
        ) {
            val p = f.text.toString()
            background("Déchiffrement…", {
                val data = contentResolver.openInputStream(uri)!!.use { it.readBytes() }
                val o = JSONObject(Backup.open(data, p))
                Logos.restore(this, o.optJSONObject("logos"))
                val n = Store.restore(this, State.fromJson(o).cards)
                "$n carte(s) ajoutée(s)."
            }) {
                when (it) {
                    is AEADBadTagException -> "Mot de passe incorrect, ou fichier abîmé."
                    is IllegalArgumentException -> "Ce fichier n'est pas une sauvegarde de l'application."
                    else -> "La restauration a échoué : ${it.message}"
                }
            }
            null
        }
    }

    private fun background(wait: String, work: () -> String, failure: (Exception) -> String) {
        val d = AlertDialog.Builder(this).setMessage(wait).setCancelable(false).show()
        thread {
            val msg = try { work() } catch (e: Exception) { failure(e) }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                d.dismiss()
                toast(msg)
                refresh()
            }
        }
    }

    private companion object {
        const val GITHUB = "https://github.com/Micka41/cartes-cadeaux"
        const val EXPORT = 1
        const val IMPORT = 2
        const val FOLDER = 3
    }
}
