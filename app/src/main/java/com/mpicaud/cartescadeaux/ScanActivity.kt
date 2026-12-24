@file:Suppress("DEPRECATION")

package com.mpicaud.cartescadeaux

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.ImageFormat
import android.hardware.Camera
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.view.Gravity
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.FrameLayout
import com.google.zxing.MultiFormatReader

/**
 * Scan en direct. L'ancienne API Camera suffit pour lire un code et évite toute bibliothèque
 * supplémentaire ; tout le traitement reste sur le téléphone.
 */
class ScanActivity : BaseActivity(), SurfaceHolder.Callback {
    private lateinit var surface: RatioSurface
    private var ready = false
    private var surfaceOk = false
    private var asked = false

    private var worker: HandlerThread? = null
    private var handler: Handler? = null

    // Utilisés uniquement sur le thread « scan »
    private var camera: Camera? = null
    private var torch = false
    private var rotation = 90
    private var w = 0
    private var h = 0
    private var frame = 0
    private var turned = ByteArray(0)
    private val reader = MultiFormatReader()

    @Volatile private var done = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        surface = RatioSurface(this)
        surface.holder.addCallback(this)
        setScreen(FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            addView(surface, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.CENTER))
            addView(text("Placez le code au centre, à 15 ou 20 cm", 16f).apply {
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                background = rounded(0x99000000.toInt(), 20)
                setPadding(dp(16), dp(10), dp(16), dp(10))
            }, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = dp(16) })
            addView(row().apply {
                add(button("Annuler") { finish() }, 0, weight = 1f)
                add(button("Lampe") { toggleTorch() }, 0, weight = 1f, start = 12)
            }, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.BOTTOM).apply { setMargins(dp(16), 0, dp(16), dp(16)) })
        })
        window.insetsController?.setSystemBarsAppearance(0, WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS)
        (surface.parent.parent as View).setBackgroundColor(Color.BLACK)
    }

    override fun onReady() {
        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            ready = true
            startIfPossible()
        } else if (!asked) {
            asked = true
            requestPermissions(arrayOf(Manifest.permission.CAMERA), 1)
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        if (grantResults.firstOrNull() != PackageManager.PERMISSION_GRANTED) {
            toast("Autorisez l'appareil photo dans les paramètres de l'application pour scanner.")
            finish()
        }
        // Si l'accès est accordé, onResume puis onReady démarrent la caméra.
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        surfaceOk = true
        startIfPossible()
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {}

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        surfaceOk = false
        stop()
    }

    override fun onPause() {
        super.onPause()
        ready = false
        stop()
    }

    private fun startIfPossible() {
        if (!ready || !surfaceOk || worker != null) return
        val t = HandlerThread("scan").apply { start() }
        worker = t
        handler = Handler(t.looper).apply { post { openCamera() } }
    }

    private fun stop() {
        val t = worker ?: return
        handler?.post {
            camera?.run {
                setPreviewCallbackWithBuffer(null)
                stopPreview()
                release()
            }
            camera = null
        }
        t.quitSafely()
        t.join(2000) // la surface ne doit pas disparaître avant la libération de la caméra
        worker = null
        handler = null
    }

    private fun openCamera() {
        try {
            val id = (0 until Camera.getNumberOfCameras()).first {
                info(it).facing == Camera.CameraInfo.CAMERA_FACING_BACK
            }
            val cam = Camera.open(id)
            camera = cam
            rotation = info(id).orientation
            val p = cam.parameters
            val sizes = p.supportedPreviewSizes
            val size = sizes.filter { it.width <= 1920 && it.height <= 1080 }.maxByOrNull { it.width * it.height } ?: sizes[0]
            w = size.width
            h = size.height
            p.setPreviewSize(w, h)
            p.previewFormat = ImageFormat.NV21
            val focus = p.supportedFocusModes
            if (Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE in focus)
                p.focusMode = Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE
            else if (Camera.Parameters.FOCUS_MODE_AUTO in focus)
                p.focusMode = Camera.Parameters.FOCUS_MODE_AUTO
            // Zoom x2 : on tient la carte plus loin, au-delà de la distance minimale de mise au point.
            if (p.isZoomSupported) p.zoom = p.zoomRatios.indexOfFirst { it >= 200 }.coerceAtLeast(0)
            cam.parameters = p
            cam.setDisplayOrientation(rotation)
            cam.setPreviewDisplay(surface.holder)
            turned = ByteArray(w * h)
            val bytes = w * h * ImageFormat.getBitsPerPixel(ImageFormat.NV21) / 8
            repeat(2) { cam.addCallbackBuffer(ByteArray(bytes)) }
            cam.setPreviewCallbackWithBuffer { data, c ->
                if (!done) analyse(data)
                c.addCallbackBuffer(data)
            }
            cam.startPreview()
            val ratio = if (rotation % 180 == 90) w.toFloat() / h else h.toFloat() / w
            runOnUiThread { surface.setRatio(ratio) }
        } catch (e: Exception) {
            runOnUiThread {
                toast("L'appareil photo n'est pas disponible.")
                finish()
            }
        }
    }

    private fun info(id: Int) = Camera.CameraInfo().also { Camera.getCameraInfo(id, it) }

    /** Alterne image redressée et image brute, pour lire un code présenté dans les deux sens. */
    private fun analyse(data: ByteArray) {
        val r = if (frame++ % 3 != 2) {
            Codes.rotate90(data, w, h, turned)
            Codes.decodeFrame(turned, h, w, reader)
        } else Codes.decodeFrame(data, w, h, reader)
        if (r == null || r.text.isBlank()) return
        done = true
        runOnUiThread {
            setResult(RESULT_OK, Intent().putExtra("text", r.text).putExtra("format", r.format.name))
            finish()
        }
    }

    private fun toggleTorch() {
        handler?.post {
            val cam = camera ?: return@post
            try {
                val p = cam.parameters
                p.flashMode = if (torch) Camera.Parameters.FLASH_MODE_OFF else Camera.Parameters.FLASH_MODE_TORCH
                cam.parameters = p
                torch = !torch
            } catch (e: RuntimeException) {
                runOnUiThread { toast("Lampe non disponible") }
            }
        }
    }
}

/** Aperçu sur toute la largeur, hauteur calculée pour ne pas déformer l'image. */
class RatioSurface(context: Context) : SurfaceView(context) {
    private var ratio = 16f / 9f

    fun setRatio(r: Float) {
        if (r == ratio) return
        ratio = r
        requestLayout()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = View.MeasureSpec.getSize(widthMeasureSpec)
        setMeasuredDimension(w, (w * ratio).toInt())
    }
}
