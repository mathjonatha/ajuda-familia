package br.ajudafamilia

import java.math.BigInteger
import java.nio.ByteBuffer
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

class ChaveVoz(private val par: KeyPair = KeyPairGenerator.getInstance("EC").run {
    initialize(ECGenParameterSpec("secp256r1")); generateKeyPair()
}) {
    val publica: ByteArray = (par.public as ECPublicKey).w.let { byteArrayOf(4) + fixo(it.affineX) + fixo(it.affineY) }

    fun combinar(outra: ByteArray, chave: ByteArray, souPainel: Boolean): CifraVoz? = runCatching {
        check(outra.size == 65 && outra[0] == 4.toByte())
        val ponto = ECPoint(BigInteger(1, outra.copyOfRange(1, 33)), BigInteger(1, outra.copyOfRange(33, 65)))
        val deLa = KeyFactory.getInstance("EC").generatePublic(ECPublicKeySpec(ponto, (par.public as ECPublicKey).params))
        val segredo = KeyAgreement.getInstance("ECDH").run { init(par.private); doPhase(deLa, true); generateSecret() }
        val sal = if (souPainel) publica + outra else outra + publica
        val prk = hmac(sal, segredo + chave)
        val doPainel = hmac(prk, "voz painel->aparelho".toByteArray() + 1)
        val doAparelho = hmac(prk, "voz aparelho->painel".toByteArray() + 1)
        if (souPainel) CifraVoz(doPainel, doAparelho) else CifraVoz(doAparelho, doPainel)
    }.getOrNull()

    private fun hmac(k: ByteArray, dados: ByteArray) =
        Mac.getInstance("HmacSHA256").run { init(SecretKeySpec(k, "HmacSHA256")); doFinal(dados) }

    private fun fixo(n: BigInteger): ByteArray = n.toByteArray().let { b ->
        if (b.size >= 32) b.copyOfRange(b.size - 32, b.size) else ByteArray(32 - b.size) + b
    }
}

class CifraVoz(envio: ByteArray, recebe: ByteArray) {
    private val chaveEnvio = SecretKeySpec(envio, "AES")
    private val chaveRecebe = SecretKeySpec(recebe, "AES")
    private var enviados = 0
    private var ultimo = 0

    private fun nonce(n: Int) = GCMParameterSpec(128, ByteBuffer.allocate(12).putLong(0).putInt(n).array())

    @Synchronized
    fun cifrar(som: ByteArray): ByteArray {
        val n = ++enviados
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, chaveEnvio, nonce(n)) }
        return ByteBuffer.allocate(5).put(Quadro.VOZ.code.toByte()).putInt(n).array() + c.doFinal(som)
    }

    @Synchronized
    fun decifrar(m: ByteArray): ByteArray? = runCatching {
        check(m.size > 21 && m[0] == Quadro.VOZ.code.toByte())
        val n = ByteBuffer.wrap(m).getInt(1)
        check(n > ultimo)
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, chaveRecebe, nonce(n)) }
        c.doFinal(m, 5, m.size - 5).also { ultimo = n }
    }.getOrNull()
}
