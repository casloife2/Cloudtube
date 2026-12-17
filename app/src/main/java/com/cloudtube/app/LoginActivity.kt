package com.cloudtube.app

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.animation.OvershootInterpolator
import android.widget.GridLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat

/** Tela de acesso: pede a senha só na primeira vez. */
class LoginActivity : AppCompatActivity() {

    private val pin = StringBuilder()
    private lateinit var dots: LinearLayout
    private lateinit var error: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContentView(R.layout.activity_login)

        val root = findViewById<View>(R.id.root)
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(bars.left + dp(24), bars.top + dp(32), bars.right + dp(24), bars.bottom + dp(32))
            WindowInsetsCompat.CONSUMED
        }

        dots = findViewById(R.id.dots)
        error = findViewById(R.id.error)
        repeat(PASSWORD.length) {
            dots.addView(View(this).apply {
                setBackgroundResource(R.drawable.pin_dot_empty)
                layoutParams = LinearLayout.LayoutParams(dp(18), dp(18)).apply {
                    marginStart = dp(10); marginEnd = dp(10)
                }
            })
        }
        buildKeypad(findViewById(R.id.keypad))

        findViewById<View>(R.id.logo).apply {
            scaleX = 0.6f; scaleY = 0.6f; alpha = 0f
            animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(600)
                .setInterpolator(OvershootInterpolator()).start()
        }
    }

    private fun buildKeypad(grid: GridLayout) {
        val keys = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "", "0", "⌫")
        keys.forEachIndexed { i, key ->
            val size = dp(76)
            val lp = GridLayout.LayoutParams().apply {
                width = size; height = size
                setMargins(dp(10), dp(8), dp(10), dp(8))
            }
            val view: View = when (key) {
                "" -> View(this)
                "⌫" -> ImageButton(this).apply {
                    setImageResource(R.drawable.ic_back)
                    setColorFilter(getColor(R.color.text))
                    setBackgroundResource(R.drawable.bg_key)
                    contentDescription = "Apagar"
                    setOnClickListener { backspace() }
                }
                else -> TextView(this).apply {
                    text = key
                    textSize = 28f
                    setTextColor(getColor(R.color.text))
                    gravity = Gravity.CENTER
                    isFocusable = true
                    isClickable = true
                    setBackgroundResource(R.drawable.bg_key)
                    setOnClickListener { type(key) }
                }
            }
            grid.addView(view, lp)
            if (i == 0) view.post { view.requestFocus() }
        }
    }

    private fun type(digit: String) {
        if (pin.length >= PASSWORD.length) return
        error.text = " "
        pin.append(digit)
        updateDots()
        if (pin.length == PASSWORD.length) dots.postDelayed({ check() }, 150)
    }

    private fun backspace() {
        if (pin.isNotEmpty()) pin.deleteCharAt(pin.length - 1)
        updateDots()
    }

    private fun updateDots() {
        for (i in 0 until dots.childCount) {
            val v = dots.getChildAt(i)
            val full = i < pin.length
            v.setBackgroundResource(if (full) R.drawable.pin_dot_full else R.drawable.pin_dot_empty)
            if (full && i == pin.length - 1) {
                v.scaleX = 1.4f; v.scaleY = 1.4f
                v.animate().scaleX(1f).scaleY(1f).setDuration(150).start()
            }
        }
    }

    private fun check() {
        if (pin.toString() == PASSWORD) {
            getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_UNLOCKED, true).apply()
            startActivity(Intent(this, MainActivity::class.java))
            overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
            finish()
        } else {
            error.text = "Senha incorreta. Tente de novo."
            vibrate()
            dots.animate().translationX(dp(14).toFloat()).setDuration(50).withEndAction {
                dots.animate().translationX(-dp(14).toFloat()).setDuration(50).withEndAction {
                    dots.animate().translationX(dp(8).toFloat()).setDuration(50).withEndAction {
                        dots.animate().translationX(0f).setDuration(50).start()
                    }.start()
                }.start()
            }.start()
            pin.clear()
            dots.postDelayed({ updateDots() }, 200)
        }
    }

    @Suppress("DEPRECATION")
    private fun vibrate() {
        val v = getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator ?: return
        if (Build.VERSION.SDK_INT >= 26) v.vibrate(VibrationEffect.createOneShot(120, VibrationEffect.DEFAULT_AMPLITUDE))
        else v.vibrate(120)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        // Teclado físico / controle com números
        if (keyCode in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9) {
            type((keyCode - KeyEvent.KEYCODE_0).toString()); return true
        }
        if (keyCode == KeyEvent.KEYCODE_DEL) {
            backspace(); return true
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    companion object {
        private const val PASSWORD = "1234"
        const val PREFS = "access"
        const val KEY_UNLOCKED = "unlocked"

        fun isUnlocked(context: Context) =
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_UNLOCKED, false)
    }
}
