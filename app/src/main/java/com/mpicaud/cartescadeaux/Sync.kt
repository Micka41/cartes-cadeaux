package com.mpicaud.cartescadeaux

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import org.json.JSONObject
import java.io.File
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Base64
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Synchro par dossier partagé (Syncthing ou équivalent). Chaque appareil n'écrit que son propre
 * fichier et lit ceux des autres : l'outil de synchro n'a donc jamais de conflit à gérer.
 */
object Sync {
    private val NAME = Regex("""cartes-([0-9a-f]{8})\.sync""")
    private const val RW = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION

    private class Config(val tree: Uri, val password: String, val device: String, val salt: ByteArray)
    private class Doc(val uri: Uri, val name: String, val signature: String)

    private val executor = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val pending = AtomicBoolean(false)

    // Utilisés uniquement dans l'executor
    private val seen = HashMap<String, String>()
    private var written: String? = null

    /** Écran visible : appelé sur le thread principal après une synchro, avec vrai si des cartes ont changé. */
    var listener: ((Boolean) -> Unit)? = null

    /** Dernier problème rencontré, null si tout va bien. */
    @Volatile var error: String? = null
        private set
    @Volatile var status: String = "Pas encore synchronisé."
        private set

    private fun file(c: Context) = File(c.filesDir, "synchro.enc")
    fun enabled(c: Context) = file(c).exists()

    private fun config(c: Context): Config? {
        val o = JSONObject(Vault.read(file(c)) ?: return null)
        return Config(
            Uri.parse(o.getString("tree")), o.getString("password"),
            o.getString("device"), Base64.getDecoder().decode(o.getString("salt"))
        )
    }

    fun request(c: Context) {
        val app = c.applicationContext
        if (!enabled(app) || !pending.compareAndSet(false, true)) return
        executor.execute {
            pending.set(false)
            val before = error
            val changed = try {
                run(app)
            } catch (e: SecurityException) {
                error = "Synchro : l'accès au dossier a été perdu. Arrêtez la synchro puis réactivez-la."
                false
            } catch (e: Exception) {
                error = "Synchro impossible : ${e.message ?: e.javaClass.simpleName}"
                false
            }
            if (changed || before != error) main.post { listener?.invoke(changed) }
        }
    }

    /** Active la synchro. Appelé hors du thread principal ; renvoie un message d'erreur ou null. */
    fun enable(c: Context, tree: Uri, password: String): String? {
        c.contentResolver.takePersistableUriPermission(tree, RW)
        for (d in list(c, tree)) try {
            Backup.open(read(c, d), password)
        } catch (e: Exception) {
            return "Le fichier de l'autre appareil est illisible : mot de passe différent, ou transfert en cours."
        }
        val o = JSONObject().put("tree", tree.toString()).put("password", password)
            .put("device", Backup.newSalt().take(4).joinToString("") { "%02x".format(it) })
            .put("salt", Base64.getEncoder().encodeToString(Backup.newSalt()))
        executor.submit {
            seen.clear()
            written = null
            Vault.write(file(c), o.toString())
        }.get()
        request(c)
        return null
    }

    /** Les cartes restent sur les deux appareils, et les fichiers restent dans le dossier. */
    fun disable(c: Context) {
        val app = c.applicationContext
        val tree = try { config(app)?.tree } catch (e: Exception) { null }
        file(app).delete()
        error = null
        try {
            tree?.let { app.contentResolver.releasePersistableUriPermission(it, RW) }
        } catch (e: SecurityException) {
            // l'accès était déjà retiré
        }
    }

    private fun run(c: Context): Boolean {
        val cfg = config(c) ?: return false
        val own = "cartes-${cfg.device}.sync"
        val docs = list(c, cfg.tree)
        var changed = false
        var unreadable = false
        for (d in docs) {
            if (d.name == own || seen[d.name] == d.signature) continue
            val o = try {
                JSONObject(Backup.open(read(c, d), cfg.password))
            } catch (e: Exception) {
                unreadable = true // souvent un transfert en cours : nouvel essai au prochain passage
                continue
            }
            if (Store.absorb(c, State.fromJson(o))) changed = true
            if (Logos.absorb(c, o.getJSONObject("logos"))) changed = true
            seen[d.name] = d.signature
        }

        val json = Store.state(c).toJson().put("logos", Logos.snapshot(c)).toString()
        val mine = docs.find { it.name == own }
        if (mine == null || json != written) {
            val uri = mine?.uri ?: DocumentsContract.createDocument(
                c.contentResolver,
                DocumentsContract.buildDocumentUriUsingTree(cfg.tree, DocumentsContract.getTreeDocumentId(cfg.tree)),
                "application/octet-stream", own
            ) ?: error("création du fichier refusée")
            val same = written == null && mine != null &&
                try { Backup.open(read(c, mine), cfg.password) == json } catch (e: Exception) { false }
            if (!same) c.contentResolver.openOutputStream(uri, "wt")!!.use {
                it.write(Backup.seal(json, cfg.password, cfg.salt))
            }
            written = json
        }

        error = if (unreadable)
            "Synchro : fichier de l'autre appareil illisible (transfert en cours ou mot de passe différent)." else null
        val others = docs.count { it.name != own }
        status = "Dernière vérification à ${LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm"))}. " +
            if (others == 0) "Aucun autre appareil trouvé dans le dossier." else "Autres appareils trouvés : $others."
        return changed
    }

    private fun read(c: Context, d: Doc) = c.contentResolver.openInputStream(d.uri)!!.use { it.readBytes() }

    private fun list(c: Context, tree: Uri): List<Doc> {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val cols = arrayOf(
            Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_LAST_MODIFIED, Document.COLUMN_SIZE
        )
        val cursor = c.contentResolver.query(children, cols, null, null, null) ?: error("dossier introuvable")
        return cursor.use {
            val out = ArrayList<Doc>()
            while (it.moveToNext()) {
                val name = it.getString(1) ?: continue
                if (NAME.matches(name)) out += Doc(
                    DocumentsContract.buildDocumentUriUsingTree(tree, it.getString(0)), name,
                    "${it.getLong(2)}:${it.getLong(3)}"
                )
            }
            out
        }
    }
}
