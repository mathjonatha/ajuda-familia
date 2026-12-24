package br.ajudafamilia.painel

import android.animation.ValueAnimator
import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.text.format.DateUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import br.ajudafamilia.comum.R
import br.ajudafamilia.ui.botaoChamada
import java.text.DateFormat
import java.util.Date
import kotlin.math.PI
import kotlin.math.sin
import br.ajudafamilia.painel.R as P

class PedidoActivity : Activity() {
    private var id = ""
    private var quando = 0L

    override fun onCreate(estado: Bundle?) {
        super.onCreate(estado)
        if (Build.VERSION.SDK_INT >= 27) { setShowWhenLocked(true); setTurnScreenOn(true) }
        @Suppress("DEPRECATION")
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or (if (Build.VERSION.SDK_INT < 27)
            WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON else 0))
        montar(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        montar(intent)
    }

    override fun onStart() {
        super.onStart()
        aberta = this
        ServicoPainel.faixa(this, id, mostrar = false)
    }

    override fun onStop() {
        if (aberta === this) aberta = null
        ServicoPainel.faixa(this, id, mostrar = true)
        super.onStop()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() = recusar()

    private fun montar(i: Intent) {
        id = i.getStringExtra("id").orEmpty()
        val nome = ServicoPainel.ligacoes.firstOrNull { it.aparelho.id == id }?.aparelho?.nome
        if (nome == null || id !in ServicoPainel.pedidos) { finish(); return }
        val d = resources.displayMetrics.density
        fun px(v: Int) = (v * d).toInt()
        val raiz = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
        val folga = maxOf(px(24), (resources.displayMetrics.widthPixels - px(520)) / 2)
        raiz.setPadding(folga, px(40), folga, px(32))
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
            raiz.setOnApplyWindowInsetsListener { v, ins ->
                val b = ins.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                v.setPadding(folga, b.top + px(16), folga, b.bottom + px(24)); ins
            }
        }
        raiz.addView(Coracao(this), LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        fun texto(t: String, tam: Float, cor: Int, forte: Boolean) = raiz.addView(TextView(this).apply {
            text = t; textSize = tam; setTextColor(cor); gravity = Gravity.CENTER
            if (forte) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = px(8) })
        texto("$nome precisa de ajuda", 30f, Color.WHITE, true)
        quando = i.getLongExtra("quando", System.currentTimeMillis())
        val dia = if (DateUtils.isToday(quando)) DateFormat.getTimeInstance(DateFormat.SHORT) else DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
        val hora = dia.format(Date(quando))
        texto("Tocou em “Pedir ajuda” ${if (DateUtils.isToday(quando)) "às" else "em"} $hora", 18f, getColor(P.color.palco_suave), false)

        val botoes = LinearLayout(this)
        botoes.botaoChamada("Agora não", Color.WHITE, getColor(P.color.palco_controle)) { recusar() }
        botoes.botaoChamada("Ajudar", getColor(P.color.sobre_ativo), getColor(P.color.ativo)) { ajudar() }
        raiz.addView(botoes, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = px(28) })
        setContentView(raiz)
    }

    private fun recusar() {
        ServicoPainel.recusar(this, id)
        finish()
    }

    private fun ajudar() {
        Chamada.parar()
        val kg = getSystemService(KeyguardManager::class.java)
        if (Build.VERSION.SDK_INT >= 26 && kg.isKeyguardLocked) {
            val protegido = kg.isDeviceSecure
            kg.requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
                override fun onDismissSucceeded() {
                    if (protegido) Tranca.usar()
                    abrir()
                }
            })
        } else abrir()
    }

    private fun abrir() {
        startActivity(Intent(this, AjudaActivity::class.java).putExtra("id", id))
        finish()
    }

    private class Coracao(ctx: Context) : View(ctx) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val figura = ctx.getDrawable(R.drawable.ic_aviso)!!.mutate().apply { setTint(ctx.getColor(R.color.tinta)) }
        private var t = 0f
        private val anima = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 2400; repeatCount = ValueAnimator.INFINITE; interpolator = null
            addUpdateListener { t = it.animatedFraction; invalidate() }
        }
        override fun onAttachedToWindow() { super.onAttachedToWindow(); anima.start() }
        override fun onDetachedFromWindow() { anima.cancel(); super.onDetachedFromWindow() }

        override fun onDraw(c: Canvas) {
            val cx = width / 2f
            val cy = height / 2f
            val r = minOf(width, height) * 0.17f
            p.color = context.getColor(R.color.ambar)
            p.style = Paint.Style.STROKE
            p.strokeWidth = r * 0.06f
            for (i in 0..2) {
                val f = (t + i / 3f) % 1f
                p.alpha = (230 * (1 - f) * (1 - f)).toInt()
                c.drawCircle(cx, cy, r * (1 + 1.7f * f), p)
            }
            val b = (t * 2) % 1f
            val e = 1 + if (b < 0.3f) 0.12f * sin(b / 0.3f * PI).toFloat() else 0f
            p.style = Paint.Style.FILL
            p.alpha = 255
            c.drawCircle(cx, cy, r * e, p)
            val m = (r * 0.52f * e).toInt()
            figura.setBounds(cx.toInt() - m, cy.toInt() - m, cx.toInt() + m, cy.toInt() + m)
            figura.draw(c)
        }
    }

    companion object {
        private var aberta: PedidoActivity? = null
        fun fechar(id: String) { aberta?.let { if (it.id == id) it.finish() } }
    }
}
