package br.ajudafamilia

import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.widget.LinearLayout
import br.ajudafamilia.ui.barra
import br.ajudafamilia.ui.botaoCheio
import br.ajudafamilia.ui.botaoGigante
import br.ajudafamilia.ui.botaoLeve
import br.ajudafamilia.ui.folga
import br.ajudafamilia.ui.paragrafo
import br.ajudafamilia.ui.titulo

class PrincipalActivity : TelaPais() {
    private var dialogo: AlertDialog? = null

    override fun onCreate(estado: Bundle?) {
        super.onCreate(estado)
        if (estado == null) convite(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        convite(intent)
    }

    override fun onResume() {
        super.onResume()
        ServicoConexao.iniciar(this)
        ServicoConexao.instancia?.tentarVideo()
        pedirPermissoes()
    }

    private fun pedirPermissoes() {
        if (cfg.preparado || dialogo?.isShowing == true) return
        if (!Permissoes.faltam(this)) { cfg.preparado = true; return }
        startActivity(Intent(this, PreparoActivity::class.java))
    }

    private fun convite(i: Intent?) {
        if (i?.data == null) return
        val c = Convite.ler(i.data)
        i.data = null
        dialogo?.dismiss()
        val d = AlertDialog.Builder(this)
        if (c == null) {
            d.setTitle("Convite inválido").setMessage("Gere outro convite no painel do computador.")
                .setPositiveButton("Entendi", null)
        } else if (cfg.mesmoPainel(c)) {
            parear(c)
            return
        } else if (cfg.pareado) {
            d.setTitle("Convite recusado")
                .setMessage("Este celular já está ligado a ${cfg.familiar}. Ninguém mais pode se ligar a ele por um convite.\n\n" +
                    "Se você não sabe de onde veio isto, está tudo bem: nada mudou.")
                .setPositiveButton("Entendi", null)
        } else {
            d.setTitle("Permitir ajuda à distância?")
                .setMessage("Quem vai ajudar: ${c.familiar}\n\nEssa pessoa poderá ver e controlar este celular sem pedir " +
                    "de novo a cada vez. Um aviso aparece na tela durante a ajuda.\n\n" +
                    "Só aceite se foi alguém da sua família que preparou este convite.")
                .setPositiveButton("Permitir") { _, _ -> parear(c); redesenhar() }
                .setNegativeButton("Não", null)
        }
        dialogo = d.setOnDismissListener { dialogo = null; if (!isFinishing) pedirPermissoes() }.show()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode == LeitorActivity.CODIGO) convite(data)
    }

    private fun parear(c: Convite) {
        cfg.parear(c)
        BotaoInicial.atualizar(this)
        ServicoConexao.iniciar(this, ServicoConexao.RECONECTAR)
    }

    override fun LinearLayout.montar() {
        val s = ServicoConexao.instancia
        val meio = Gravity.CENTER_HORIZONTAL
        barra("Ajuda da Família", ajustes = { startActivity(Intent(this@PrincipalActivity, AjustesActivity::class.java)) })
        folga()
        when {
            !cfg.pareado -> {
                titulo("Falta ligar à família", alinhar = meio)
                paragrafo("Peça ajuda a quem cuida deste celular. É só ler o código que aparece no computador dessa pessoa.", meio)
                botaoCheio("Ler código") {
                    LeitorActivity.abrir(this@PrincipalActivity, "ajudafamilia://", "No computador: Preparar o celular, “Fazer sem cabo”.")
                }
            }
            !cfg.permitida -> {
                titulo("A ajuda está desligada", R.color.ambar_escuro, meio)
                paragrafo("Ninguém consegue ver nem mexer neste celular.", meio)
                botaoCheio("Ligar a ajuda") {
                    cfg.permitida = true
                    BotaoInicial.atualizar(this@PrincipalActivity)
                    ServicoConexao.iniciar(this@PrincipalActivity)
                    redesenhar()
                }
            }
            s?.ajudando == true -> {
                titulo("${s.ajudante} está ajudando agora", R.color.ambar_escuro, meio)
                botaoGigante("Encerrar ajuda", perigo = true) {
                    ServicoConexao.iniciar(this@PrincipalActivity, ServicoConexao.ENCERRAR)
                }
                if (s.conversando) botaoLeve("Desligar só a conversa") {
                    ServicoConexao.iniciar(this@PrincipalActivity, ServicoConexao.CALAR)
                }
            }
            else -> {
                val pediu = cfg.pedidoEm > 0
                val conectado = s?.conectado == true
                val internet = s?.temInternet() ?: true
                val chegou = s?.chegouEm.orEmpty()
                val negou = cfg.recusaram.sorted()
                val (nome, texto) = when {
                    pediu && chegou.isNotEmpty() -> "Pedido enviado" to "O aviso chegou no ${chegou.joinToString(" e no ")}. É só esperar.\nSe tiver pressa, telefone."
                    pediu && negou.size == 1 -> "${negou[0]} não pode agora" to "${negou[0]} viu o seu pedido.\nSe tiver pressa, telefone."
                    pediu && negou.isNotEmpty() -> "${negou.dropLast(1).joinToString(", ")} e ${negou.last()} não podem agora" to "Eles viram o seu pedido.\nSe tiver pressa, telefone."
                    pediu && !internet -> "Sem internet" to "O pedido está guardado e vai sozinho quando a internet voltar.\nSe tiver pressa, telefone."
                    pediu -> "Pedido guardado" to "Ainda não chegou a ninguém da família. O celular continua tentando sozinho.\nSe tiver pressa, telefone."
                    conectado -> "Tudo pronto" to "Toque no botão verde quando precisar."
                    !internet -> "Sem internet" to "Confira o Wi-Fi ou os dados móveis."
                    s?.demorando == true -> "Serviço fora do ar" to "Sua internet está funcionando. Não precisa mexer em nada: volta sozinho.\nSe precisar de ajuda agora, telefone."
                    else -> "Conectando…" to "Só um instante."
                }
                val cor = when {
                    if (pediu) chegou.isNotEmpty() else conectado -> R.color.verde
                    pediu && internet || nome == "Conectando…" -> R.color.ambar_escuro
                    else -> R.color.vermelho
                }
                titulo(nome, cor, meio)
                botaoGigante(if (pediu) "Pedir de novo" else "Pedir ajuda") {
                    ServicoConexao.iniciar(this@PrincipalActivity, ServicoConexao.PEDIR)
                }
                paragrafo(texto, meio)
                if (pediu) botaoLeve("Já resolvi, cancelar o pedido") {
                    ServicoConexao.iniciar(this@PrincipalActivity, ServicoConexao.CANCELAR)
                }
            }
        }
        folga()
        if (cfg.preparado && cfg.pareado && Permissoes.faltam(this@PrincipalActivity))
            botaoLeve("Falta uma permissão. Toque para arrumar.") {
                startActivity(Intent(this@PrincipalActivity, PreparoActivity::class.java))
            }
    }
}
