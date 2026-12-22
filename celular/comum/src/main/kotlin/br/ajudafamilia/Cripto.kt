package br.ajudafamilia

import java.nio.ByteBuffer
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

class Cripto(
    private val chave: ByteArray,
    private val souPainel: Boolean = false,
    private val meuNonce: ByteArray = ByteArray(16).also { SecureRandom().nextBytes(it) },
) {
    private var chaveEnvio: SecretKeySpec? = null
    private var chaveRecebe: SecretKeySpec? = null
    private var enviados = 0L
    private var ultimoRecebido = 0L
    private val nonces = HashSet<ByteBuffer>()

    val pronta get() = chaveEnvio != null

    fun ola(): ByteArray = byteArrayOf(OLA) + meuNonce

    @Synchronized
    fun receberOla(msg: ByteArray): Boolean {
        if (msg.size != 17 || msg[0] != OLA) return false
        val outro = msg.copyOfRange(1, 17)
        if (!nonces.add(ByteBuffer.wrap(outro))) return false
        val sal = if (souPainel) meuNonce + outro else outro + meuNonce
        val prk = hmac(sal, chave)
        val doPainel = SecretKeySpec(hmac(prk, "painel->aparelho".toByteArray() + 1), "AES")
        val doAparelho = SecretKeySpec(hmac(prk, "aparelho->painel".toByteArray() + 1), "AES")
        chaveEnvio = if (souPainel) doPainel else doAparelho
        chaveRecebe = if (souPainel) doAparelho else doPainel
        ultimoRecebido = 0
        return true
    }

    @Synchronized
    fun cifrar(claro: ByteArray): ByteArray? {
        val k = chaveEnvio ?: return null
        val n = ++enviados
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, k, GCMParameterSpec(128, nonce(n)))
        val saida = ByteArray(9 + claro.size + 16)
        ByteBuffer.wrap(saida).put(CIFRADA).putLong(n)
        c.doFinal(claro, 0, claro.size, saida, 9)
        return saida
    }

    @Synchronized
    fun decifrar(msg: ByteArray): ByteArray? {
        val k = chaveRecebe ?: return null
        if (msg.size < 25 || msg[0] != CIFRADA) return null
        val n = ByteBuffer.wrap(msg, 1, 8).long
        if (n <= ultimoRecebido) return null
        return try {
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, k, GCMParameterSpec(128, nonce(n)))
            c.doFinal(msg, 9, msg.size - 9).also { ultimoRecebido = n }
        } catch (_: AEADBadTagException) {
            null
        }
    }

    private fun nonce(n: Long) = ByteBuffer.allocate(12).putInt(0).putLong(n).array()

    private fun hmac(k: ByteArray, dados: ByteArray): ByteArray =
        Mac.getInstance("HmacSHA256").run { init(SecretKeySpec(k, "HmacSHA256")); doFinal(dados) }

    companion object {
        const val OLA: Byte = 1
        const val CIFRADA: Byte = 2
    }
}
