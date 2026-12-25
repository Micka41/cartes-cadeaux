package com.mpicaud.cartescadeaux

import android.app.AlertDialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.google.zxing.BarcodeFormat
import com.google.zxing.common.BitMatrix
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

private val FR: DateTimeFormatter = DateTimeFormatter.ofPattern("dd/MM/yyyy")
fun LocalDate.fr(): String = format(FR)

fun Context.dp(n: Int) = (n * resources.displayMetrics.density + 0.5f).toInt()
fun Context.toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

fun Context.rounded(color: Int, radius: Int = 16) = GradientDrawable().apply {
    setColor(color)
    cornerRadius = dp(radius).toFloat()
}

fun Context.pressable(color: Int, radius: Int = 16) =
    RippleDrawable(ColorStateList.valueOf(getColor(R.color.ripple)), rounded(color, radius), null)

fun Context.text(s: CharSequence, size: Float = 16f, color: Int = R.color.ink, bold: Boolean = false) =
    TextView(this).apply {
        text = s
        textSize = size
        setTextColor(getColor(color))
        if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }

fun Context.button(s: String, primary: Boolean = false, onClick: () -> Unit) = Button(this).apply {
    text = s
    isAllCaps = false
    textSize = 16f
    stateListAnimator = null
    minHeight = dp(52)
    setPadding(dp(16), 0, dp(16), 0)
    setTextColor(getColor(if (primary) R.color.on_accent else R.color.accent))
    background = pressable(getColor(if (primary) R.color.accent else R.color.accent_soft), 26)
    setOnClickListener { onClick() }
}

fun Context.column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
fun Context.row() = LinearLayout(this).apply {
    orientation = LinearLayout.HORIZONTAL
    gravity = Gravity.CENTER_VERTICAL
}

fun LinearLayout.add(v: View, w: Int = MATCH, h: Int = WRAP, weight: Float = 0f, top: Int = 0, start: Int = 0) {
    addView(v, LinearLayout.LayoutParams(w, h, weight).apply {
        topMargin = context.dp(top)
        marginStart = context.dp(start)
    })
}

/** Titre d'écran avec retour, et action facultative à droite. */
fun BaseActivity.header(title: String, action: View? = null): View = row().apply {
    setPadding(dp(4), dp(8), dp(12), dp(8))
    add(text("‹", 34f, R.color.accent).apply {
        gravity = Gravity.CENTER
        contentDescription = "Retour"
        background = pressable(Color.TRANSPARENT, 24)
        setOnClickListener { finish() }
    }, dp(48), dp(48))
    add(text(title, 20f, bold = true).apply { maxLines = 1 }, 0, weight = 1f, start = 4)
    action?.let { add(it, WRAP) }
}

fun Context.confirm(title: String, message: String?, ok: String, onOk: () -> Unit) {
    AlertDialog.Builder(this).setTitle(title).setMessage(message)
        .setPositiveButton(ok) { _, _ -> onOk() }
        .setNegativeButton("Annuler", null).show()
}

/** Boîte de saisie qui reste ouverte tant que onOk renvoie un message d'erreur. */
fun Context.ask(title: String, message: String?, ok: String, fields: List<EditText>, errorOn: EditText = fields.last(), labels: List<String> = emptyList(), onOk: () -> String?) {
    val box = column().apply {
        setPadding(dp(24), dp(8), dp(24), 0)
        fields.forEachIndexed { i, f ->
            labels.getOrNull(i)?.let { add(text(it, 14f, R.color.ink_soft), top = 10) }
            add(f, top = 4)
        }
    }
    val d = AlertDialog.Builder(this).setTitle(title).setMessage(message)
        .setView(ScrollView(this).apply { addView(box) }) // reste accessible clavier ouvert
        .setPositiveButton(ok, null).setNegativeButton("Annuler", null).create()
    d.setOnShowListener {
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val err = onOk()
            if (err == null) d.dismiss() else errorOn.error = err
        }
    }
    d.show()
}

/** Texte et couleur de l'échéance. */
fun expiryLabel(d: LocalDate, today: LocalDate = LocalDate.now()): Pair<String, Int> {
    val n = ChronoUnit.DAYS.between(today, d)
    return when {
        n < 0 -> "Expirée le ${d.fr()}" to R.color.danger
        n == 0L -> "Expire aujourd'hui" to R.color.danger
        n == 1L -> "Expire demain" to R.color.danger
        n <= 30 -> "Expire dans $n jours" to R.color.warning
        else -> "Expire le ${d.fr()}" to R.color.ink_soft
    }
}

private val TILES = intArrayOf(
    0xFF0B6E5F.toInt(), 0xFF8A3B5C.toInt(), 0xFF3557A5.toInt(), 0xFFA3541B.toInt(),
    0xFF5B4B9E.toInt(), 0xFF2F6F3E.toInt(), 0xFFA13636.toInt(), 0xFF28657F.toInt()
)

/** Logo de l'enseigne s'il existe, sinon son initiale sur une couleur. */
fun Context.shopTile(shop: String, logo: Bitmap? = Logos.get(this, shop)): View =
    if (logo == null) initialTile(shop) else ImageView(this).apply {
        setImageBitmap(logo)
        scaleType = ImageView.ScaleType.FIT_CENTER
        background = rounded(Color.WHITE, 12)
        clipToOutline = true
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

private fun Context.initialTile(shop: String) = TextView(this).apply {
    text = shop.trim().take(1).uppercase()
    textSize = 20f
    gravity = Gravity.CENTER
    typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    setTextColor(Color.WHITE)
    background = rounded(TILES[Math.floorMod(shop.trim().lowercase().hashCode(), TILES.size)], 12)
    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
}

/** Dessine le code en noir sur blanc, net : chaque module fait un nombre entier de pixels. */
class BarcodeView(context: Context) : View(context) {
    private var matrix2: BitMatrix? = null
    private var oneD = false
    private val black = Paint().apply { color = Color.BLACK; isAntiAlias = false }

    fun show(text: String, format: BarcodeFormat): Boolean {
        oneD = !Codes.is2D(format)
        matrix2 = try {
            Codes.encode(text, format)
        } catch (e: Exception) {
            null
        }
        contentDescription = Codes.LABELS[format]
        invalidate()
        return matrix2 != null
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(Color.WHITE)
        val m = matrix2 ?: return
        val s = if (oneD) width / m.width else minOf(width / m.width, height / m.height)
        if (s < 1) return // trop dense pour cette largeur : la vue plein écran prend le relais
        val left = (width - m.width * s) / 2
        val rows = if (oneD) 1 else m.height
        val rh = if (oneD) height else s
        val top = if (oneD) 0 else (height - m.height * s) / 2
        for (y in 0 until rows) {
            var x = 0
            while (x < m.width) {
                if (!m.get(x, y)) { x++; continue }
                val x0 = x
                while (x < m.width && m.get(x, y)) x++
                canvas.drawRect(
                    (left + x0 * s).toFloat(), (top + y * rh).toFloat(),
                    (left + x * s).toFloat(), (top + (y + 1) * rh).toFloat(), black
                )
            }
        }
    }
}
