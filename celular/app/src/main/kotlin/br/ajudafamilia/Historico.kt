package br.ajudafamilia

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

class Historico(ctx: Context) {
    private val p = ctx.getSharedPreferences("historico", Context.MODE_PRIVATE)
    private var atual: JSONObject? = null

    fun lista(): List<JSONObject> = runCatching {
        JSONArray(p.getString("ajudas", "[]")).let { a -> List(a.length()) { a.getJSONObject(it) } }
    }.getOrDefault(emptyList())

    fun comecou(nome: String, pediu: Long) {
        atual = JSONObject().put("em", System.currentTimeMillis()).put("nome", nome).put("pediu", pediu).put("voz", false).put("fim", 0L)
        gravar()
    }

    fun conversou() { atual?.put("voz", true); gravar() }

    fun terminou() {
        atual?.put("fim", System.currentTimeMillis())
        gravar()
        atual = null
    }

    private fun gravar() {
        val a = atual ?: return
        val outras = lista().filter { it.optLong("em") != a.getLong("em") }
        p.edit().putString("ajudas", JSONArray((listOf(a) + outras).take(50)).toString()).apply()
    }
}
