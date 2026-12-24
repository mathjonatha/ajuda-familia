package br.ajudafamilia.painel

import android.content.Context
import org.json.JSONObject

class Alerta(val chave: String, val texto: String, val app: String? = null, val nomeApp: String = "")

object Alertas {
    const val SUMIDO = 12 * 3600_000L
    private const val BATERIA = "bateria"

    fun achar(e: JSONObject, ativos: Set<String> = emptySet()): List<Alerta> = buildList {
        val bat = e.optInt("bateria", -1)
        if (bat >= 0 && !e.optBoolean("carregando") && bat <= (if (BATERIA in ativos) 20 else 15)) add(Alerta(BATERIA, "Bateria em $bat%, fora da tomada"))
        val livre = e.optDouble("livre_gb", 99.0)
        if (livre < 2) add(Alerta("espaco", "Memória quase cheia: ${"%.1f".format(livre).replace('.', ',')} GB livres"))
        val faltam = e.optJSONArray("faltam")
        val nomes = List(faltam?.length() ?: 0) { faltam!!.getString(it) }
        if (nomes.isNotEmpty()) add(Alerta("permissao:" + nomes.joinToString("|"), "Permissão desligada: ${nomes.joinToString(", ")}"))
        else if (!e.optBoolean("acessibilidade", true)) add(Alerta("permissao:acesso", "Tocar e desenhar está desligado"))
        val apps = e.optJSONArray("apps")
        for (i in 0 until (apps?.length() ?: 0)) apps!!.getJSONObject(i).let { a ->
            val nome = a.optString("nome")
            add(Alerta("app:${a.getString("pkg")}:${a.optLong("em")}", if (a.optString("motivo") == "remoto")
                "Instalaram “$nome”, que deixa outra pessoa mexer no celular" else "Instalaram “$nome”, que não veio da loja", a.getString("pkg"), nome))
        }
    }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("alertas", Context.MODE_PRIVATE)
    private val antes = HashMap<String, Set<String>>()

    fun ativos(ctx: Context, id: String): Set<String> = prefs(ctx).getStringSet("a_$id", null)?.toSet() ?: emptySet()
    fun vistoEm(ctx: Context, id: String) = prefs(ctx).getLong("v_$id", 0)

    fun conferir(ctx: Context, id: String, e: JSONObject): Pair<List<Alerta>, Set<String>> {
        val velhos = ativos(ctx, id)
        val agora = achar(e, velhos)
        val firmes = agora.filter { it.chave in velhos || it.app != null || it.chave in antes[id].orEmpty() }
        antes[id] = agora.map { it.chave }.toSet()
        prefs(ctx).edit().putLong("v_$id", System.currentTimeMillis()).putStringSet("a_$id", firmes.map { it.chave }.toSet()).apply()
        return firmes.filter { it.chave !in velhos } to velhos - agora.map { it.chave }.toSet()
    }

    fun sumiu(ctx: Context, id: String): Boolean {
        val visto = vistoEm(ctx, id)
        if (visto == 0L || System.currentTimeMillis() - visto < SUMIDO || "sumido" in ativos(ctx, id)) return false
        prefs(ctx).edit().putStringSet("a_$id", ativos(ctx, id) + "sumido").apply()
        return true
    }

    fun esquecer(ctx: Context, id: String) = prefs(ctx).edit().remove("a_$id").remove("v_$id").apply()
}
