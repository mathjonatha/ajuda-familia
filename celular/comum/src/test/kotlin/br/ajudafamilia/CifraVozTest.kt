package br.ajudafamilia

import org.junit.Assert.*
import org.junit.Test
import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPrivateKeySpec
import java.security.spec.ECPublicKeySpec

class CifraVozTest {
    private val chave = ByteArray(32) { it.toByte() }
    private fun bytes(s: String) = s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    private fun fixa(privada: Int, publica: String): ChaveVoz {
        val regras = (KeyPairGenerator.getInstance("EC").run { initialize(ECGenParameterSpec("secp256r1")); generateKeyPair() }.public as ECPublicKey).params
        val f = KeyFactory.getInstance("EC")
        val ponto = ECPoint(BigInteger(publica.substring(2, 66), 16), BigInteger(publica.substring(66), 16))
        return ChaveVoz(KeyPair(f.generatePublic(ECPublicKeySpec(ponto, regras)),
            f.generatePrivate(ECPrivateKeySpec(BigInteger(1, ByteArray(32) { privada.toByte() }), regras))))
    }

    @Test fun vetorComum() {
        val p = fixa(0x11, PAINEL)
        val a = fixa(0x22, APARELHO)
        assertArrayEquals(bytes(PAINEL), p.publica)
        val dela = p.combinar(a.publica, chave, true)!!.cifrar("ajuda".toByteArray())
        assertArrayEquals(bytes(VETOR), dela)
        assertArrayEquals("ajuda".toByteArray(), a.combinar(p.publica, chave, false)!!.decifrar(dela))
    }

    @Test fun recusaRepeticaoChaveErradaEPontoInvalido() {
        val p = ChaveVoz()
        val a = ChaveVoz()
        val fala = p.combinar(a.publica, chave, true)!!
        val ouve = a.combinar(p.publica, chave, false)!!
        val m = fala.cifrar(byteArrayOf(1, 2, 3))
        assertNotNull(ouve.decifrar(m)); assertNull(ouve.decifrar(m))
        val torto = fala.cifrar(byteArrayOf(1)).also { it[it.size - 1] = (it[it.size - 1] + 1).toByte() }
        assertNull(ouve.decifrar(torto))
        assertNull(a.combinar(p.publica, ByteArray(32), false)!!.decifrar(fala.cifrar(byteArrayOf(1))))
        assertNull(p.combinar(ByteArray(10), chave, true))
        assertNull(p.combinar(byteArrayOf(4) + ByteArray(64) { 7 }, chave, true))
    }

    private companion object {
        const val PAINEL = "040217e617f0b6443928278f96999e69a23a4f2c152bdf6d6cdf66e5b80282d4ed194a7debcb97712d2dda3ca85aa8765a56f45fc758599652f2897c65306e5794"
        const val APARELHO = "04d65a93977caa3d1b081852ff57a79e465f1660577304baead505dd3a48589cf350185e895372df6221ea3a137557e473fddb6755f05bd507c3c533fce9c91285"
        const val VETOR = "410000000173262a5cebbd5d77a0352b247fed9e548a0aa46cad"
    }
}
