package br.ajudafamilia.ui

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import br.ajudafamilia.comum.R

private val MEDIA = Typeface.create("sans-serif-medium", Typeface.NORMAL)

private fun View.dim(id: Int) = resources.getDimensionPixelSize(id)
private fun View.cor(id: Int) = context.getColor(id)

private fun LinearLayout.texto(s: String, tam: Float, cor: Int, fonte: Typeface, acima: Int, alinhar: Int) =
    TextView(context).also {
        it.text = s
        it.textSize = tam
        it.setTextColor(cor(cor))
        it.typeface = fonte
        it.gravity = alinhar
        it.setLineSpacing(0f, 1.12f)
        addView(it, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dim(acima) })
    }

fun LinearLayout.titulo(s: String, cor: Int = R.color.tinta, alinhar: Int = Gravity.START) =
    texto(s, 28f, cor, MEDIA, R.dimen.espaco_m, alinhar).also { if (Build.VERSION.SDK_INT >= 28) it.isAccessibilityHeading = true }

fun LinearLayout.paragrafo(s: String, alinhar: Int = Gravity.START) =
    texto(s, 20f, R.color.suave, Typeface.DEFAULT, R.dimen.espaco_m, alinhar)

fun LinearLayout.rotulo(s: String) = texto(s, 16f, R.color.suave, MEDIA, R.dimen.espaco_g, Gravity.START)

fun LinearLayout.folga() = addView(View(context), LinearLayout.LayoutParams(0, 0, 1f))

private fun LinearLayout.botao(s: String, tam: Float, letra: Int, fundo: Int, borda: Int?, altura: Int, canto: Int, acao: () -> Unit) =
    Button(context).also {
        val r = dim(canto).toFloat()
        it.text = s
        it.isAllCaps = false
        it.typeface = MEDIA
        it.setTextColor(cor(letra))
        it.stateListAnimator = null
        it.minHeight = dim(altura)
        it.maxLines = 3
        val p = dim(R.dimen.espaco_m)
        it.setPadding(p, p / 2, p, p / 2)
        val forma = GradientDrawable().apply {
            setColor(cor(fundo)); cornerRadius = r
            if (borda != null) setStroke(dim(R.dimen.espaco_p) / 6, cor(borda))
        }
        it.background = RippleDrawable(ColorStateList.valueOf(if (borda == null) 0x44FFFFFF else 0x220B6B57), forma, null)
        it.setTextSize(TypedValue.COMPLEX_UNIT_SP, tam)
        it.setOnClickListener { acao() }
        addView(it, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dim(R.dimen.espaco_m) })
    }

fun LinearLayout.botaoGigante(s: String, perigo: Boolean = false, acao: () -> Unit) =
    botao(s, 34f, android.R.color.white, if (perigo) R.color.vermelho else R.color.verde, null, R.dimen.botao_ajuda, R.dimen.canto_grande, acao)

fun LinearLayout.botaoCheio(s: String, acao: () -> Unit) =
    botao(s, 20f, android.R.color.white, R.color.verde, null, R.dimen.toque, R.dimen.canto, acao)

fun LinearLayout.botaoLeve(s: String, perigo: Boolean = false, acao: () -> Unit) =
    botao(s, 18f, if (perigo) R.color.vermelho else R.color.tinta, R.color.superficie, R.color.risco, R.dimen.toque, R.dimen.canto, acao)

fun LinearLayout.barra(titulo: String, voltar: (() -> Unit)? = null, ajustes: (() -> Unit)? = null) {
    val linha = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; minimumHeight = dim(R.dimen.toque) }
    fun icone(img: Int, nome: String, acao: () -> Unit) = ImageButton(context).apply {
        setImageResource(img)
        contentDescription = nome
        background = RippleDrawable(ColorStateList.valueOf(0x220B6B57), null, null)
        setOnClickListener { acao() }
        linha.addView(this, LinearLayout.LayoutParams(dim(R.dimen.toque), dim(R.dimen.toque)))
    }
    voltar?.let { icone(R.drawable.ic_voltar, "Voltar", it) }
    linha.addView(TextView(context).apply {
        text = titulo; textSize = 20f; typeface = MEDIA; setTextColor(cor(R.color.tinta))
    }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
    ajustes?.let { icone(R.drawable.ic_ajustes, "Ajustes", it) }
    addView(linha, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
}

fun LinearLayout.linhaSituacao(nome: String, ok: Boolean, acao: (() -> Unit)? = null) {
    val p = dim(R.dimen.espaco_m)
    val linha = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dim(R.dimen.toque)
        setPadding(p, p / 2, p, p / 2)
        val forma = GradientDrawable().apply { setColor(cor(R.color.superficie)); cornerRadius = dim(R.dimen.canto).toFloat() }
        background = if (acao != null) RippleDrawable(ColorStateList.valueOf(0x220B6B57), forma, null) else forma
        if (acao != null) setOnClickListener { acao() }
    }
    linha.addView(TextView(context).apply {
        text = if (ok || acao == null) nome else "$nome\nToque para liberar"
        textSize = 18f; setTextColor(cor(R.color.tinta))
    }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
    linha.addView(ImageView(context).apply {
        setImageResource(if (ok) R.drawable.ic_certo else R.drawable.ic_falta)
        contentDescription = if (ok) "Liberado" else "Falta liberar"
    })
    addView(linha, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dim(R.dimen.espaco_p) })
}

fun LinearLayout.progresso(feitos: Int, total: Int) {
    val g = dim(R.dimen.espaco_p)
    val linha = LinearLayout(context).apply { contentDescription = "Passo ${feitos + 1} de $total" }
    repeat(total) { i ->
        linha.addView(View(context).apply {
            background = GradientDrawable().apply {
                cornerRadius = g.toFloat()
                setColor(cor(if (i <= feitos) R.color.verde else R.color.risco))
            }
        }, LinearLayout.LayoutParams(0, g * 3 / 4, 1f).apply { if (i > 0) marginStart = g / 2 })
    }
    addView(linha, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = g })
}

fun LinearLayout.cartao(nome: String, detalhe: String, cor: Int, acao: (() -> Unit)?) {
    val p = dim(R.dimen.espaco_m)
    val linha = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(p, p, p, p)
        val forma = GradientDrawable().apply { setColor(cor(R.color.superficie)); cornerRadius = dim(R.dimen.canto).toFloat() }
        background = if (acao != null) RippleDrawable(ColorStateList.valueOf(0x220B6B57), forma, null) else forma
        if (acao != null) setOnClickListener { acao() }
    }
    val g = dim(R.dimen.espaco_p) * 3 / 2
    linha.addView(View(context).apply {
        background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(cor(cor)) }
    }, LinearLayout.LayoutParams(g, g).apply { marginEnd = p })
    val textos = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    textos.addView(TextView(context).apply { text = nome; textSize = 20f; typeface = MEDIA; setTextColor(cor(R.color.tinta)) })
    textos.addView(TextView(context).apply { text = detalhe; textSize = 16f; setTextColor(cor(R.color.suave)) })
    linha.addView(textos, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
    addView(linha, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dim(R.dimen.espaco_p) })
}

fun LinearLayout.alerta(s: String, acao: (() -> Unit)? = null) {
    val p = dim(R.dimen.espaco_m)
    addView(TextView(context).apply {
        text = if (acao == null) s else "$s\nToque para resolver"
        textSize = 16f; setTextColor(cor(R.color.ambar_escuro)); setPadding(p, p / 2, p, p / 2)
        if (acao != null) {
            minHeight = dim(R.dimen.toque); gravity = Gravity.CENTER_VERTICAL
            background = RippleDrawable(ColorStateList.valueOf(0x220B6B57), null, GradientDrawable().apply { setColor(-1); cornerRadius = dim(R.dimen.canto).toFloat() })
            setOnClickListener { acao() }
        }
    }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
}

fun LinearLayout.botaoChamada(s: String, letra: Int, fundo: Int, acao: () -> Unit) {
    val g = dim(R.dimen.espaco_p)
    addView(Button(context).apply {
        text = s; textSize = 22f; isAllCaps = false; typeface = MEDIA; setTextColor(letra)
        stateListAnimator = null
        background = RippleDrawable(ColorStateList.valueOf(0x33FFFFFF),
            GradientDrawable().apply { setColor(fundo); cornerRadius = dim(R.dimen.canto).toFloat() }, null)
        setOnClickListener { acao() }
    }, LinearLayout.LayoutParams(0, dim(R.dimen.toque) * 4 / 3, 1f).apply { marginStart = g; marginEnd = g })
}
