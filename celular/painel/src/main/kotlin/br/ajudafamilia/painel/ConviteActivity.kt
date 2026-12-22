package br.ajudafamilia.painel

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager
import android.widget.ImageView
import android.widget.LinearLayout
import br.ajudafamilia.LeitorQr
import br.ajudafamilia.comum.R
import br.ajudafamilia.ui.Tela
import br.ajudafamilia.ui.barra
import br.ajudafamilia.ui.botaoCheio
import br.ajudafamilia.ui.folga
import br.ajudafamilia.ui.paragrafo
import br.ajudafamilia.ui.titulo
import br.ajudafamilia.painel.R as P

class ConviteActivity : Tela() {
    private var celular = ""

    override fun onCreate(estado: Bundle?) {
        super.onCreate(estado)
        celular = intent.getStringExtra("id").orEmpty()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (resources.getBoolean(P.bool.protegido)) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        window.attributes = window.attributes.apply { screenBrightness = 1f }
    }

    override fun onResume() {
        super.onResume()
        if (!Tranca.aberta) finish() else Tranca.usar()
    }

    override fun LinearLayout.montar() {
        val meio = Gravity.CENTER_HORIZONTAL
        val dados = Cofre.ler(this@ConviteActivity)
        val a = dados?.aparelhos?.find { it.id == celular }
        barra("Ligar celular", voltar = { finish() })
        if (!Tranca.aberta || a == null) return
        folga()
        if (celular !in Cofre.esperando(this@ConviteActivity)) {
            titulo("${a.nome} está ligado", R.color.verde, meio)
            paragrafo("Este celular já aparece na lista e pode pedir ajuda. Ele também entra sozinho no computador.", meio)
            botaoCheio("Pronto") { finish() }
        } else {
            titulo("Leia no celular de ${a.nome}", alinhar = meio)
            paragrafo("No app Ajuda da Família, libere as permissões e toque em “Ler código”.", meio)
            val lado = minOf(resources.displayMetrics.widthPixels * 7 / 10, resources.displayMetrics.heightPixels / 2)
            addView(ImageView(context).apply {
                setImageBitmap(LeitorQr.desenhar(Cofre.convite(dados, a), lado))
                contentDescription = "Código para ligar o celular de ${a.nome}"
            }, LinearLayout.LayoutParams(lado, WRAP_CONTENT).apply {
                gravity = meio; topMargin = resources.getDimensionPixelSize(R.dimen.espaco_g)
            })
            paragrafo("Esperando a leitura…", meio)
        }
        folga()
    }

    companion object {
        fun abrir(de: Activity, id: String) = de.startActivity(Intent(de, ConviteActivity::class.java).putExtra("id", id))
    }
}
