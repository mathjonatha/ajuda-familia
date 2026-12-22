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
                titulo("${cfg.familiar} está ajudando agora", R.color.ambar_escuro, meio)
                botaoGigante("Encerrar ajuda", perigo = true) {
                    ServicoConexao.iniciar(this@PrincipalActivity, ServicoConexao.ENCERRAR)
                }
            }
            else -> {
                val esperando = s?.pedidoEnviado == true
                titulo(when {
                    esperando -> "Pedido enviado"
                    s?.conectado == true -> "Tudo pronto"
                    else -> "Sem internet"
                }, if (esperando || s?.conectado == true) R.color.verde else R.color.vermelho, meio)
                botaoGigante(if (esperando) "Pedir de novo" else "Pedir ajuda") {
                    ServicoConexao.iniciar(this@PrincipalActivity, ServicoConexao.PEDIR)
                }
                paragrafo(when {
                    esperando -> "É só esperar. ${cfg.familiar} já recebeu o aviso."
                    s?.conectado == true -> "Toque no botão verde quando precisar."
                    else -> "Confira o Wi-Fi ou os dados móveis."
                }, meio)
            }
        }
        folga()
        if (cfg.preparado && cfg.pareado && Permissoes.faltam(this@PrincipalActivity))
            botaoLeve("Uma permissão foi desligada. Toque para arrumar.") {
                startActivity(Intent(this@PrincipalActivity, PreparoActivity::class.java))
            }
    }
}
