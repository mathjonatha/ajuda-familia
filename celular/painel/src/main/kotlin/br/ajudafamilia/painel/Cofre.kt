package br.ajudafamilia.painel

import android.content.Context
import android.net.Uri
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class Aparelho(val id: String, var nome: String, val chave: ByteArray)

class Dados(val servidor: String, val token: String,
    val familiar: String, val aparelhos: List<Aparelho>,
    val familia: Aparelho?,
    val nome: String = familiar) {
    var onde = "celular"
}

object Cofre {
    private const val NOME = "painel"

    private fun chave(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(NOME, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(NOME, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
            generateKey()
        }
    }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("cofre", Context.MODE_PRIVATE)

    private fun abrir(ctx: Context): String? {
        val b = Base64.decode(prefs(ctx).getString("dados", null) ?: return null, Base64.NO_WRAP)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, chave(), GCMParameterSpec(128, b, 0, 12))
        return String(c.doFinal(b, 12, b.size - 12))
    }

    fun ler(ctx: Context): Dados? = runCatching { abrir(ctx)?.let(::interpretar) }.getOrNull()
        ?.apply { if (ctx.resources.configuration.smallestScreenWidthDp >= 600) onde = "tablet" }

    fun mudarNome(ctx: Context, nome: String) = gravar(ctx, JSONObject(abrir(ctx)!!).put("eu", nome).toString())

    fun gravar(ctx: Context, json: String) {
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, chave()) }
        prefs(ctx).edit().putString("dados", Base64.encodeToString(c.iv + c.doFinal(json.toByteArray()), Base64.NO_WRAP)).commit()
    }

    fun sincronizar(ctx: Context, m: JSONObject): Boolean = runCatching {
        val j = JSONObject(abrir(ctx) ?: return false)
        val antes = j.toString()
        val lista = m.getJSONArray("a")
        val vieram = lista.itens().map { it.getString("i") }.toSet()
        val faltam = j.optJSONArray("p").itens().filter { it.getString("i") !in vieram }
        faltam.forEach { lista.put(it) }
        j.put("a", lista).put("f", m.optString("f")).put("p", JSONArray(faltam))
        val daqui = j.opt("cp") as? String
        val deLa = m.opt("c") as? String
        if (daqui == null) j.put("c", deLa) else if (daqui == deLa) j.remove("cp")
        if (j.toString() == antes) return false
        interpretar(j.toString())
        gravar(ctx, j.toString())
        true
    }.getOrDefault(false)

    private fun JSONArray?.itens() = List(this?.length() ?: 0) { this!!.getJSONObject(it) }

    fun adicionar(ctx: Context, nome: String): String {
        val j = JSONObject(abrir(ctx)!!)
        val s = SecureRandom()
        val id = ByteArray(16).also(s::nextBytes).joinToString("") { "%02x".format(it) }
        val a = JSONObject().put("i", id).put("n", nome)
            .put("k", Base64.encodeToString(ByteArray(32).also(s::nextBytes), Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING))
        j.getJSONArray("a").put(a)
        j.put("p", JSONArray(j.optJSONArray("p").itens() + a))
        j.put("e", JSONArray(j.optJSONArray("e").textos() + id))
        gravar(ctx, j.toString())
        return id
    }

    private fun JSONArray?.textos() = List(this?.length() ?: 0) { this!!.getString(it) }

    fun pendentes(ctx: Context) = runCatching { JSONObject(abrir(ctx)!!).optJSONArray("p").itens() }.getOrDefault(emptyList())

    fun esperando(ctx: Context) = runCatching { JSONObject(abrir(ctx)!!).optJSONArray("e").textos().toSet() }.getOrDefault(emptySet())

    fun chegou(ctx: Context, id: String) {
        val j = JSONObject(abrir(ctx) ?: return)
        gravar(ctx, j.put("e", JSONArray(j.optJSONArray("e").textos() - id)).toString())
    }

    fun trocar(ctx: Context, json: String) {
        val novo = JSONObject(json)
        val velho = runCatching { JSONObject(abrir(ctx)!!) }.getOrNull()
        val sala = novo.optJSONObject("g")?.optString("i")
        if (sala != null && velho?.optJSONObject("g")?.optString("i") == sala) {
            val a = novo.getJSONArray("a")
            val vieram = a.itens().map { it.getString("i") }.toSet()
            val faltam = velho.optJSONArray("p").itens().filter { it.getString("i") !in vieram }
            faltam.forEach { a.put(it) }
            novo.put("p", JSONArray(faltam)).put("e", velho.optJSONArray("e") ?: JSONArray())
            (velho.opt("cp") as? String)?.let { novo.put("c", it).put("cp", it) }
        }
        (velho?.opt("eu") as? String)?.let { novo.put("eu", it) }
        gravar(ctx, novo.toString())
    }

    private const val LIMPO = Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING

    fun segredo(ctx: Context): ByteArray? = runCatching {
        (JSONObject(abrir(ctx)!!).opt("c") as? String)?.let { Base64.decode(it, LIMPO) }
    }.getOrNull()

    fun senhaPendente(ctx: Context): String? = runCatching { JSONObject(abrir(ctx)!!).opt("cp") as? String }.getOrNull()

    fun trocarSenha(ctx: Context, senha: String) {
        val d = ler(ctx)!!
        val sala = checkNotNull(d.familia) { "Leia o código do computador mais uma vez antes de criar a senha." }
        val novo = Copia.derivar(d.servidor, senha)
        val velho = segredo(ctx)
        fun item(a: Aparelho) = JSONObject().put("id", a.id).put("nome", a.nome).put("chave", Base64.encodeToString(a.chave, LIMPO))
        Copia.guardar(d, novo, JSONObject().put("servidor", d.servidor).put("token", d.token).put("familiar", d.familiar)
            .put("aparelhos", JSONArray(d.aparelhos.map(::item))).put("familia", item(sala)).toString().toByteArray())
        val t = Base64.encodeToString(novo, LIMPO)
        gravar(ctx, JSONObject(abrir(ctx)!!).put("c", t).put("cp", t).toString())
        if (velho != null && !velho.contentEquals(novo)) runCatching { Copia.apagar(d, velho) }
    }

    fun entrar(ctx: Context, endereco: String, senha: String) {
        val servidor = Copia.endereco(endereco)
        check(servidorValido(servidor)) { "Confira o endereço do servidor." }
        val s = Copia.derivar(servidor, senha)
        val c = JSONObject(String(Copia.buscar(servidor, s)))
        fun item(a: JSONObject) = JSONObject().put("i", a.getString("id")).put("n", a.getString("nome")).put("k", a.getString("chave"))
        val j = JSONObject().put("s", servidor).put("t", c.getString("token")).put("f", c.optString("familiar"))
            .put("a", JSONArray(c.getJSONArray("aparelhos").itens().map(::item))).put("g", item(c.getJSONObject("familia")))
            .put("c", Base64.encodeToString(s, LIMPO)).toString()
        interpretar(j)
        gravar(ctx, j)
    }

    fun tirarPendente(ctx: Context, id: String): Boolean {
        val j = JSONObject(abrir(ctx)!!)
        if (j.optJSONArray("p").itens().none { it.getString("i") == id }) return false
        for (k in listOf("a", "p")) j.put(k, JSONArray(j.getJSONArray(k).itens().filter { it.getString("i") != id }))
        gravar(ctx, j.put("e", JSONArray(j.optJSONArray("e").textos() - id)).toString())
        return true
    }

    private fun servidorValido(s: String) = Regex("wss://[^/ ?#@]+|ws://(127\\.0\\.0\\.1|localhost)(:\\d+)?").matches(s)

    fun convite(d: Dados, a: Aparelho): String = Uri.Builder().scheme("ajudafamilia").authority("parear")
        .appendQueryParameter("s", d.servidor).appendQueryParameter("i", a.id)
        .appendQueryParameter("k", Base64.encodeToString(a.chave, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING))
        .appendQueryParameter("t", d.token).appendQueryParameter("n", d.familiar).build().toString()

    fun apagar(ctx: Context) { prefs(ctx).edit().clear().commit() }

    fun doCodigo(uri: Uri?): String? = runCatching {
        if (uri?.scheme != "ajudapainel" || uri.host != "importar") return null
        val t = String(Base64.decode(uri.getQueryParameter("d"), Base64.URL_SAFE))
        val d = interpretar(t)
        val ok = servidorValido(d.servidor) && d.token.isNotEmpty() && d.aparelhos.isNotEmpty() &&
            d.aparelhos.all { Regex("[0-9a-f]{32}").matches(it.id) && it.chave.size == 32 }
        if (ok) t else null
    }.getOrNull()

    fun interpretar(t: String): Dados {
        val j = JSONObject(t)
        val a: JSONArray = j.getJSONArray("a")
        return Dados(j.getString("s"), j.getString("t"), j.optString("f"), List(a.length()) {
            a.getJSONObject(it).run { Aparelho(getString("i"), getString("n"), Base64.decode(getString("k"), Base64.URL_SAFE)) }
        }, j.optJSONObject("g")?.run { Aparelho(getString("i"), "Família", Base64.decode(getString("k"), Base64.URL_SAFE)) },
            j.optString("eu").ifBlank { j.optString("f") })
    }
}
