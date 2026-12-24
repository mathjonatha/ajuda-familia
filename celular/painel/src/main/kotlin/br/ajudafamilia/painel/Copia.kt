package br.ajudafamilia.painel

import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.bouncycastle.crypto.generators.Argon2BytesGenerator
import org.bouncycastle.crypto.params.Argon2Parameters
import java.security.SecureRandom
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

object Copia {
    const val SENHA_MINIMA = 16
    private const val FORMATO: Byte = 1
    private const val LETRAS = "abcdefghjkmnpqrstuvwxyz23456789"
    private val http by lazy { OkHttpClient.Builder().callTimeout(20, TimeUnit.SECONDS).build() }

    fun senhaNova(): String {
        val s = SecureRandom()
        return List(20) { LETRAS[s.nextInt(LETRAS.length)] }.chunked(4).joinToString("-") { it.joinToString("") }
    }

    fun simples(senha: String) = senha.lowercase().filterNot { it.isWhitespace() || it == '-' }

    fun endereco(s: String): String {
        val t = s.trim().trimEnd('/').lowercase().removePrefix("https://")
        return if (t.isEmpty() || "://" in t) t else "wss://$t"
    }

    fun derivar(servidor: String, senha: String): ByteArray {
        val p = Argon2Parameters.Builder(Argon2Parameters.ARGON2_id).withVersion(Argon2Parameters.ARGON2_VERSION_13)
            .withMemoryAsKB(64 * 1024).withIterations(3).withParallelism(1)
            .withSalt("ajuda-da-familia/copia/$servidor".toByteArray()).build()
        return ByteArray(64).also { Argon2BytesGenerator().apply { init(p) }.generateBytes(simples(senha).toByteArray(), it) }
    }

    fun nome(segredo: ByteArray) = segredo.take(32).joinToString("") { "%02x".format(it) }

    private fun cifra(modo: Int, segredo: ByteArray, nonce: ByteArray) = Cipher.getInstance("AES/GCM/NoPadding").apply {
        init(modo, SecretKeySpec(segredo, 32, 32, "AES"), GCMParameterSpec(128, nonce))
        updateAAD(byteArrayOf(FORMATO))
    }

    fun fechar(claro: ByteArray, segredo: ByteArray, nonce: ByteArray = ByteArray(12).also(SecureRandom()::nextBytes)) =
        byteArrayOf(FORMATO) + nonce + cifra(Cipher.ENCRYPT_MODE, segredo, nonce).doFinal(claro)

    fun abrir(b: ByteArray, segredo: ByteArray): ByteArray? = runCatching {
        check(b[0] == FORMATO)
        cifra(Cipher.DECRYPT_MODE, segredo, b.copyOfRange(1, 13)).doFinal(b, 13, b.size - 13)
    }.getOrNull()

    private fun pedido(servidor: String, segredo: ByteArray, token: String? = null) = Request.Builder()
        .url("${servidor.replaceFirst("ws", "http")}/copia/${nome(segredo)}")
        .apply { token?.let { header("Authorization", "Bearer $it") } }

    private fun codigo(r: Request) = http.newCall(r).execute().use { it.code }

    fun guardar(d: Dados, segredo: ByteArray, claro: ByteArray) {
        val c = codigo(pedido(d.servidor, segredo, d.token).put(fechar(claro, segredo).toRequestBody()).build())
        check(c in 200..299) { "O servidor não guardou a cópia (código $c)." }
    }

    fun apagar(d: Dados, segredo: ByteArray) { codigo(pedido(d.servidor, segredo, d.token).delete().build()) }

    fun buscar(servidor: String, segredo: ByteArray): ByteArray = http.newCall(pedido(servidor, segredo).build()).execute().use { r ->
        check(r.code != 429) { "Muitas tentativas seguidas. Espere um minuto e tente de novo." }
        check(r.isSuccessful) { "Nenhuma família encontrada. Confira o endereço e a senha da família." }
        checkNotNull(abrir(r.body.bytes(), segredo)) { "A cópia no servidor está danificada." }
    }
}
