package com.mpicaud.cartescadeaux

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Paint
import android.net.Uri
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.Base64

/** Un logo par enseigne, partagé par toutes ses cartes. Image carrée en PNG, dans le stockage privé. */
object Logos {
    const val SIZE = 192
    private val KEY = Regex("[0-9a-f]{64}")
    private val cache = HashMap<String, Bitmap?>()

    private fun dir(c: Context) = File(c.filesDir, "logos")
    private fun file(c: Context, key: String) = File(dir(c), "$key.png")

    private fun key(shop: String) = MessageDigest.getInstance("SHA-256")
        .digest(shop.trim().lowercase().toByteArray()).joinToString("") { "%02x".format(it) }

    @Synchronized
    fun get(c: Context, shop: String): Bitmap? {
        val k = key(shop)
        if (k !in cache) cache[k] = BitmapFactory.decodeFile(file(c, k).path)
        return cache[k]
    }

    /** Date de choix ou de retrait de chaque logo, pour la synchro. */
    private fun stamps(c: Context) = c.getSharedPreferences("logos", Context.MODE_PRIVATE)

    /** png null : logo retiré. */
    private fun put(c: Context, key: String, png: ByteArray?, stamp: Long) {
        if (png == null) file(c, key).delete() else {
            dir(c).mkdirs()
            Vault.writeAtomic(file(c, key), png)
        }
        stamps(c).edit().putLong(key, stamp).commit()
        cache.remove(key)
    }

    private fun next(c: Context, key: String) = maxOf(System.currentTimeMillis(), stamps(c).getLong(key, 0) + 1)

    @Synchronized
    fun set(c: Context, shop: String, logo: Bitmap) {
        val out = ByteArrayOutputStream()
        logo.compress(Bitmap.CompressFormat.PNG, 100, out)
        val k = key(shop)
        put(c, k, out.toByteArray(), next(c, k))
    }

    @Synchronized
    fun remove(c: Context, shop: String) {
        val k = key(shop)
        put(c, k, null, next(c, k))
    }

    /** Pour la sauvegarde : clé de l'enseigne -> PNG en base64. */
    @Synchronized
    fun export(c: Context): Map<String, String> = dir(c).listFiles().orEmpty()
        .filter { it.extension == "png" }
        .associate { it.nameWithoutExtension to Base64.getEncoder().encodeToString(it.readBytes()) }

    /** Ajoute les logos absents d'une sauvegarde, sans remplacer ceux du téléphone. */
    @Synchronized
    fun restore(c: Context, logos: JSONObject?) = logos?.keys()?.forEach { k ->
        if (KEY.matches(k) && !file(c, k).exists()) put(c, k, Base64.getDecoder().decode(logos.getString(k)), next(c, k))
    } ?: Unit

    /** Pour la synchro : { clé: { t, png } }, sans png si le logo a été retiré. */
    @Synchronized
    fun snapshot(c: Context): JSONObject {
        val files = export(c)
        val s = stamps(c)
        return JSONObject().also { o ->
            (files.keys + s.all.keys).sorted().forEach { k ->
                o.put(k, JSONObject().put("t", s.getLong(k, 0)).also { v -> files[k]?.let { v.put("png", it) } })
            }
        }
    }

    /** Le choix le plus récent l'emporte. */
    @Synchronized
    fun absorb(c: Context, remote: JSONObject): Boolean {
        val mine = export(c)
        var changed = false
        for (k in remote.keys()) {
            if (!KEY.matches(k)) continue
            val o = remote.getJSONObject(k)
            val t = o.getLong("t")
            val png = if (o.has("png")) o.getString("png") else ""
            val local = stamps(c).getLong(k, 0)
            if (t > local || t == local && png > (mine[k] ?: "")) {
                put(c, k, if (png.isEmpty()) null else Base64.getDecoder().decode(png), t)
                changed = true
            }
        }
        return changed
    }

    fun load(c: Context, uri: Uri): Bitmap =
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(c.contentResolver, uri)) { d, info, _ ->
            d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val big = maxOf(info.size.width, info.size.height)
            if (big > 2000) d.setTargetSize(
                maxOf(1, info.size.width * 2000 / big), maxOf(1, info.size.height * 2000 / big)
            )
        }
}

/** Cadre carré : on déplace l'image au doigt et on zoome à deux doigts ; le carré visible est gardé. */
class CropView(context: Context, private val image: Bitmap) : View(context) {
    private val m = Matrix()
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private var scale = 1f
    private var fit = 1f

    private val zoom = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            val next = (scale * detector.scaleFactor).coerceIn(fit * 0.5f, fit * 20f)
            m.postScale(next / scale, next / scale, detector.focusX, detector.focusY)
            scale = next
            keepVisible()
            return true
        }
    })
    private val drag = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true
        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, distanceX: Float, distanceY: Float): Boolean {
            m.postTranslate(-distanceX, -distanceY)
            keepVisible()
            return true
        }
    })

    init {
        contentDescription = "Recadrage du logo"
    }

    /** Le centre du cadre reste toujours sur l'image : elle ne peut pas être perdue hors du cadre. */
    private fun keepVisible() {
        val v = FloatArray(9).also(m::getValues)
        val c = width / 2f
        val x = v[Matrix.MTRANS_X].coerceIn(c - image.width * scale, c)
        val y = v[Matrix.MTRANS_Y].coerceIn(c - image.height * scale, c)
        m.postTranslate(x - v[Matrix.MTRANS_X], y - v[Matrix.MTRANS_Y])
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        var side = MeasureSpec.getSize(widthMeasureSpec)
        if (MeasureSpec.getMode(heightMeasureSpec) != MeasureSpec.UNSPECIFIED)
            side = minOf(side, MeasureSpec.getSize(heightMeasureSpec))
        setMeasuredDimension(side, side)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        if (w == 0) return
        fit = w.toFloat() / maxOf(image.width, image.height)
        scale = fit
        m.setScale(fit, fit)
        m.postTranslate((w - image.width * fit) / 2, (w - image.height * fit) / 2)
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(Color.WHITE)
        canvas.clipRect(0, 0, width, height)
        canvas.drawBitmap(image, m, paint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        parent.requestDisallowInterceptTouchEvent(true)
        zoom.onTouchEvent(event)
        if (!zoom.isInProgress) drag.onTouchEvent(event)
        return true
    }

    fun result(): Bitmap {
        val out = Bitmap.createBitmap(Logos.SIZE, Logos.SIZE, Bitmap.Config.ARGB_8888)
        val k = Logos.SIZE.toFloat() / width
        Canvas(out).apply { scale(k, k) }.let(::draw)
        return out
    }
}
