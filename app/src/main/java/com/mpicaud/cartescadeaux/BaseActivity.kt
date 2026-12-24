package com.mpicaud.cartescadeaux

import android.app.Activity
import android.content.Context
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_WEAK
import android.hardware.biometrics.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import android.hardware.biometrics.BiometricPrompt
import android.os.Bundle
import android.os.CancellationSignal
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.FrameLayout

/** Marges système, verrouillage par empreinte et blocage des captures d'écran. */
abstract class BaseActivity : Activity() {
    private lateinit var root: FrameLayout
    private lateinit var gate: View
    private var content: View? = null
    private var prompting = false

    /** Appelé quand l'écran est visible et déverrouillé. */
    protected open fun onReady() {}

    /** Appelé après une synchro qui a changé des cartes, ou dont l'état a changé. */
    protected open fun onSynced(cardsChanged: Boolean) {}

    private var visible = false
    private val synced: (Boolean) -> Unit = { onSynced(it) }

    /** L'autre appareil peut livrer son fichier à tout moment : on regarde régulièrement. */
    private val tick = object : Runnable {
        override fun run() {
            Sync.request(this@BaseActivity)
            root.postDelayed(this, POLL_MS)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        window.setDecorFitsSystemWindows(false)
        root = FrameLayout(this).apply {
            setBackgroundColor(getColor(R.color.ground))
            setOnApplyWindowInsetsListener { v, i ->
                val b = i.getInsets(
                    WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime()
                )
                v.setPadding(b.left, b.top, b.right, b.bottom)
                WindowInsets.CONSUMED
            }
        }
        gate = column().apply {
            gravity = Gravity.CENTER
            setPadding(dp(32), 0, dp(32), 0)
            add(text("Cartes verrouillées", 22f, bold = true), WRAP)
            add(button("Déverrouiller", true) { prompt() }, WRAP, top = 20)
            visibility = View.GONE
        }
        root.addView(gate, FrameLayout.LayoutParams(MATCH, MATCH))
        setContentView(root)
    }

    protected fun setScreen(v: View) {
        content?.let(root::removeView)
        content = v
        v.visibility = if (gate.visibility == View.VISIBLE) View.INVISIBLE else View.VISIBLE
        root.addView(v, 0, FrameLayout.LayoutParams(MATCH, MATCH))
    }

    override fun onStart() {
        super.onStart()
        if (started++ == 0 && SystemClock.elapsedRealtime() - leftAt > GRACE_MS) unlocked = false
    }

    override fun onStop() {
        super.onStop()
        if (--started == 0) leftAt = SystemClock.elapsedRealtime()
    }

    override fun onResume() {
        super.onResume()
        visible = true
        if (unlocked || !lockEnabled(this) || !canLock(this)) {
            open()
        } else {
            gate.visibility = View.VISIBLE
            content?.visibility = View.INVISIBLE
            if (!prompting) prompt()
        }
    }

    private fun open() {
        gate.visibility = View.GONE
        content?.visibility = View.VISIBLE
        onReady()
        root.removeCallbacks(tick)
        if (visible && !isFinishing) {
            Sync.listener = synced
            root.post(tick)
        }
    }

    override fun onPause() {
        super.onPause()
        visible = false
        root.removeCallbacks(tick)
        if (Sync.listener === synced) Sync.listener = null
    }

    private fun prompt() {
        prompting = true
        BiometricPrompt.Builder(this)
            .setTitle("Cartes cadeaux")
            .setSubtitle("Déverrouillez pour voir vos cartes")
            .setAllowedAuthenticators(BIOMETRIC_WEAK or DEVICE_CREDENTIAL)
            .setConfirmationRequired(false)
            .build()
            .authenticate(CancellationSignal(), mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) {
                    prompting = false
                    unlocked = true
                    if (!isDestroyed) open()
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) {
                    prompting = false // le bouton « Déverrouiller » reste affiché
                }
            })
    }

    companion object {
        private const val GRACE_MS = 60_000L
        private const val POLL_MS = 15_000L
        private var started = 0
        private var leftAt = 0L
        private var unlocked = false

        private fun prefs(c: Context) = c.getSharedPreferences("reglages", Context.MODE_PRIVATE)
        fun lockEnabled(c: Context) = prefs(c).getBoolean("verrou", true)
        fun setLockEnabled(c: Context, on: Boolean) = prefs(c).edit().putBoolean("verrou", on).apply()

        /** Nom proposé pour les achats faits sur cet appareil. */
        fun userName(c: Context): String = prefs(c).getString("nom", "") ?: ""
        fun setUserName(c: Context, name: String) = prefs(c).edit().putString("nom", name.trim()).apply()

        /** Faux si le téléphone n'a ni empreinte ni code de verrouillage. */
        fun canLock(c: Context) = c.getSystemService(BiometricManager::class.java)
            .canAuthenticate(BIOMETRIC_WEAK or DEVICE_CREDENTIAL) == BiometricManager.BIOMETRIC_SUCCESS
    }
}
