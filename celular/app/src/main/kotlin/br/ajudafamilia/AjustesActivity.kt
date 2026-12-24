package br.ajudafamilia

import android.app.AlertDialog
import android.text.format.DateUtils
import android.widget.LinearLayout
import br.ajudafamilia.ui.barra
import br.ajudafamilia.ui.botaoLeve
import br.ajudafamilia.ui.folga
import br.ajudafamilia.ui.linhaSituacao
import br.ajudafamilia.ui.paragrafo
import br.ajudafamilia.ui.rotulo

class AjustesActivity : TelaPais() {
    override fun LinearLayout.montar() {
        val tela = this@AjustesActivity
        barra("Ajustes", voltar = { finish() })
        rotulo("Permissões")
        Permissoes.passos(tela).forEach { p ->
            linhaSituacao(p.nome, p.ok, if (p.ok) null else ({ p.abrir(tela) }))
        }
        val direta = Permissoes.capturaDireta(tela)
        linhaSituacao(if (direta) "Mostrar a tela sem perguntar" else "Mostrar a tela sem perguntar\nLibere pelo cabo USB, no painel", direta)
        if (BotaoInicial.podeFixar(tela)) {
            rotulo("Atalho")
            botaoLeve("Colocar “Pedir ajuda” na tela inicial") { BotaoInicial.fixar(tela) }
        }
        val ajudas = Historico(tela).lista().take(5)
        if (ajudas.isNotEmpty()) {
            rotulo("Últimas ajudas")
            ajudas.forEach { a ->
                val quando = DateUtils.formatDateTime(tela, a.optLong("em"),
                    DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_NO_YEAR)
                val minutos = (a.optLong("fim") - a.optLong("em") + 59_999) / 60_000
                paragrafo("${a.optString("nome")}, $quando" + if (minutos > 0) ", $minutos min" else "")
            }
        }
        folga()
        if (cfg.pareado) {
            rotulo("Quem ajuda: ${cfg.familiar}")
            botaoLeve("Trocar o computador da família") {
                confirmar("Trocar o computador?", "${cfg.familiar} perde o acesso, e será preciso um convite novo para ligar outro computador.",
                    "Não, manter", "Trocar", "Sim, trocar") { cfg.desparear() }
            }
            if (cfg.permitida) botaoLeve("Desligar a ajuda da família", perigo = true) {
                confirmar("Desligar a ajuda?", "${cfg.familiar} não vai mais conseguir ver nem consertar este celular de longe.",
                    "Não, manter ligada", "Desligar", "Sim, desligar") { cfg.permitida = false }
            }
            else paragrafo("A ajuda está desligada. Para ligar, volte à tela inicial.")
        }
        rotulo("Versão ${packageManager.getPackageInfo(packageName, 0).versionName}")
    }

    private fun confirmar(titulo: String, aviso: String, manter: String, fazer: String, certeza: String, acao: () -> Unit) {
        AlertDialog.Builder(this).setTitle(titulo).setMessage(aviso)
            .setPositiveButton(manter, null)
            .setNegativeButton(fazer) { _, _ ->
                AlertDialog.Builder(this).setTitle("Tem certeza mesmo?")
                    .setMessage("Se você não sabe por que está vendo esta pergunta, toque em “$manter”.")
                    .setPositiveButton(manter, null)
                    .setNeutralButton(certeza) { _, _ ->
                        acao()
                        ServicoConexao.iniciar(this)
                        BotaoInicial.atualizar(this)
                        finish()
                    }.show()
            }.show()
    }
}
