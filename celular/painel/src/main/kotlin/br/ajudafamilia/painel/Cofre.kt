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

class Dados(val servidor: String, val token: String, val familiar: String, val aparelhos: List<Aparelho>,
    val familia: Aparelho?)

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
        }
        gravar(ctx, novo.toString())
    }

    fun convite(d: Dados, a: Aparelho): String = Uri.Builder().scheme("ajudafamilia").authority("parear")
        .appendQueryParameter("s", d.servidor).appendQueryParameter("i", a.id)
        .appendQueryParameter("k", Base64.encodeToString(a.chave, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING))
        .appendQueryParameter("t", d.token).appendQueryParameter("n", d.familiar).build().toString()

    fun apagar(ctx: Context) { prefs(ctx).edit().clear().commit() }

    fun doCodigo(uri: Uri?): String? = runCatching {
        if (uri?.scheme != "ajudapainel" || uri.host != "importar") return null
        val t = String(Base64.decode(uri.getQueryParameter("d"), Base64.URL_SAFE))
        val d = interpretar(t)
        val seguro = d.servidor.startsWith("wss://") || Regex("ws://(127\\.0\\.0\\.1|localhost)(:\\d+)?").matches(d.servidor)
        val ok = seguro && d.token.isNotEmpty() && d.aparelhos.isNotEmpty() &&
            d.aparelhos.all { Regex("[0-9a-f]{32}").matches(it.id) && it.chave.size == 32 }
        if (ok) t else null
    }.getOrNull()

    fun interpretar(t: String): Dados {
        val j = JSONObject(t)
        val a: JSONArray = j.getJSONArray("a")
        return Dados(j.getString("s"), j.getString("t"), j.optString("f"), List(a.length()) {
            a.getJSONObject(it).run { Aparelho(getString("i"), getString("n"), Base64.decode(getString("k"), Base64.URL_SAFE)) }
        }, j.optJSONObject("g")?.run { Aparelho(getString("i"), "Família", Base64.decode(getString("k"), Base64.URL_SAFE)) })
    }
}
