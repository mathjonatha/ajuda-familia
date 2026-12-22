package br.ajudafamilia.ui

import android.app.Activity
import android.os.Build
import android.os.Bundle
import android.view.WindowInsets
import android.widget.LinearLayout
import android.widget.ScrollView
import br.ajudafamilia.comum.R

abstract class Tela : Activity() {
    protected lateinit var corpo: LinearLayout
        private set

    protected abstract fun LinearLayout.montar()

    override fun onCreate(estado: Bundle?) {
        super.onCreate(estado)
        val borda = resources.getDimensionPixelSize(R.dimen.espaco_g)
        val sobra = ((resources.configuration.screenWidthDp - 640) / 2 * resources.displayMetrics.density).toInt()
        val m = maxOf(borda, sobra)
        corpo = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(m, borda / 2, m, borda) }
        val rolagem = ScrollView(this).apply { isFillViewport = true; addView(corpo) }
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
            rolagem.setOnApplyWindowInsetsListener { _, i ->
                val b = i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                corpo.setPadding(b.left + m, b.top + borda / 2, b.right + m, b.bottom + borda)
                i
            }
        }
        setContentView(rolagem)
    }

    override fun onResume() {
        super.onResume()
        aberta = this
        redesenhar()
    }

    override fun onPause() {
        if (aberta === this) aberta = null
        super.onPause()
    }

    protected fun redesenhar() {
        corpo.removeAllViews()
        corpo.montar()
    }

    companion object {
        private var aberta: Tela? = null

        fun atualizar() { aberta?.let { t -> t.runOnUiThread { if (aberta === t) t.redesenhar() } } }
    }
}
