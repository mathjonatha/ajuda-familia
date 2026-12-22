package br.ajudafamilia

import android.content.Intent
import android.widget.LinearLayout
import br.ajudafamilia.ui.barra
import br.ajudafamilia.ui.botaoCheio
import br.ajudafamilia.ui.botaoLeve
import br.ajudafamilia.ui.folga
import br.ajudafamilia.ui.paragrafo
import br.ajudafamilia.ui.progresso
import br.ajudafamilia.ui.titulo

class PreparoActivity : TelaPais() {
    private val abertos = HashSet<String>()

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() { finishAffinity() }

    override fun onRequestPermissionsResult(codigo: Int, quais: Array<out String>, respostas: IntArray) = redesenhar()
    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) = Unit

    override fun LinearLayout.montar() {
        val tela = this@PreparoActivity
        val todos = Permissoes.passos(tela)
        val atual = todos.firstOrNull { !it.ok }
        if (atual == null) { cfg.preparado = true; finish(); return }
        barra("Preparar o celular")
        progresso(todos.count { it.ok }, todos.size)
        folga()
        titulo(atual.nome)
        paragrafo(atual.como)
        folga()
        botaoCheio("Liberar") { abrir(atual) }
        atual.alternativa?.let { (nome, acao) -> botaoLeve(nome) { acao(tela) } }
        if (atual.janela && atual.id !in abertos) abrir(atual)
    }

    private fun abrir(p: Passo) {
        abertos += p.id
        p.abrir(this)
    }
}
