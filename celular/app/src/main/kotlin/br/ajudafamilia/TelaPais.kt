package br.ajudafamilia

import br.ajudafamilia.ui.Tela

abstract class TelaPais : Tela() {
    protected val cfg by lazy { Config(this) }
}
