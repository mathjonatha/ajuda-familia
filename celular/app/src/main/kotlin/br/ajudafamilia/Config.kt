package br.ajudafamilia

import android.content.Context
import android.net.Uri
import android.util.Base64

class Config(ctx: Context) {
    private val p = ctx.getSharedPreferences("config", Context.MODE_PRIVATE)

    val servidor get() = p.getString("servidor", "")!!
    val id get() = p.getString("id", "")!!
    val token get() = p.getString("token", "")!!
    var familiar
        get() = p.getString("familiar", "Sua família")!!
        set(v) = p.edit().putString("familiar", v).apply()
    val chave: ByteArray get() = Base64.decode(p.getString("chave", ""), Base64.URL_SAFE)
    val pareado get() = id.isNotEmpty()

    var permitida
        get() = p.getBoolean("permitida", true)
        set(v) = p.edit().putBoolean("permitida", v).apply()

    var pedidoEm
        get() = p.getLong("pedido_em", 0).takeIf { it > 0 && System.currentTimeMillis() - it < 24 * 3600_000L } ?: 0L
        set(v) = p.edit().putLong("pedido_em", v).remove("recusaram").apply()
    val recusaram: Set<String> get() = p.getStringSet("recusaram", null)?.toSet() ?: emptySet()
    fun recusou(nome: String) = p.edit().putStringSet("recusaram", recusaram + nome).apply()

    var preparado
        get() = p.getBoolean("preparado", false)
        set(v) = p.edit().putBoolean("preparado", v).apply()

    fun visto(passo: String) = p.getBoolean("visto_$passo", false)
    fun marcarVisto(passo: String) = p.edit().putBoolean("visto_$passo", true).apply()

    fun mesmoPainel(c: Convite) = pareado && c.id == id && Base64.decode(c.chave, Base64.URL_SAFE).contentEquals(chave)

    fun desparear() {
        p.edit().remove("servidor").remove("id").remove("chave").remove("token").remove("familiar").commit()
    }

    fun parear(c: Convite) = p.edit()
        .putBoolean("permitida", true).remove("pedido_em")
        .putString("servidor", c.servidor).putString("id", c.id).putString("chave", c.chave)
        .putString("token", c.token).putString("familiar", c.familiar).commit()
}

data class Convite(
    val servidor: String, val id: String, val chave: String, val token: String, val familiar: String,
) {
    companion object {
        fun ler(uri: Uri?): Convite? {
            if (uri?.scheme != "ajudafamilia" || uri.host != "parear") return null
            val c = Convite(
                servidor = uri.getQueryParameter("s").orEmpty().trimEnd('/'),
                id = uri.getQueryParameter("i").orEmpty(),
                chave = uri.getQueryParameter("k").orEmpty(),
                token = uri.getQueryParameter("t").orEmpty(),
                familiar = uri.getQueryParameter("n").orEmpty().take(40).ifBlank { "Sua família" },
            )
            val tamanho = runCatching { Base64.decode(c.chave, Base64.URL_SAFE).size }.getOrDefault(0)
            val seguro = c.servidor.startsWith("wss://") ||
                Regex("ws://(127\\.0\\.0\\.1|localhost)(:\\d+)?").matches(c.servidor)
            val ok = seguro && Regex("[0-9a-f]{32}").matches(c.id) && tamanho == 32 && c.token.isNotEmpty()
            return if (ok) c else null
        }
    }
}
