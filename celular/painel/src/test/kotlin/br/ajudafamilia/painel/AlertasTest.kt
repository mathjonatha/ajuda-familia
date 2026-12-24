package br.ajudafamilia.painel

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class AlertasTest {
    private fun chaves(j: String, ativos: Set<String> = emptySet()) = Alertas.achar(JSONObject(j), ativos).map { it.chave }

    @Test fun achaSoOQuePrecisa() {
        assertEquals(emptyList<String>(), chaves("""{"bateria":80,"livre_gb":20,"acessibilidade":true,"faltam":[],"apps":[]}"""))
        assertEquals(emptyList<String>(), chaves("""{"bateria":5,"carregando":true,"livre_gb":20}"""))
        assertEquals(emptyList<String>(), chaves("""{"bateria":-1}"""))
        assertEquals(listOf("bateria", "espaco"), chaves("""{"bateria":15,"livre_gb":1.4}"""))
        assertEquals(emptyList<String>(), chaves("""{"bateria":18}"""))
        assertEquals(listOf("bateria"), chaves("""{"bateria":18}""", setOf("bateria")))
        assertEquals(listOf("permissao:acesso"), chaves("""{"acessibilidade":false}"""))
        assertEquals(listOf("permissao:A|B"), chaves("""{"faltam":["A","B"],"acessibilidade":false}"""))
        assertEquals(listOf("app:x.y:7"), chaves("""{"apps":[{"pkg":"x.y","nome":"AnyDesk","motivo":"remoto","em":7}]}"""))
    }
}
