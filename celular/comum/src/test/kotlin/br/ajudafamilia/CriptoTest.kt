package br.ajudafamilia

import org.junit.Assert.*
import org.junit.Test

class CriptoTest {
    private val chave = ByteArray(32) { it.toByte() }
    private val nA = ByteArray(16) { 0xA0.toByte() }
    private val nP = ByteArray(16) { 0xB0.toByte() }
    private fun par(): Pair<Cripto, Cripto> {
        val a = Cripto(chave, false, nA)
        val p = Cripto(chave, true, nP)
        assertTrue(a.receberOla(p.ola())); assertTrue(p.receberOla(a.ola()))
        return a to p
    }

    @Test fun idaEVolta() {
        val (a, p) = par()
        assertArrayEquals("oi".toByteArray(), p.decifrar(a.cifrar("oi".toByteArray())!!))
        assertArrayEquals("tchau".toByteArray(), a.decifrar(p.cifrar("tchau".toByteArray())!!))
    }

    @Test fun vetorComum() {
        val (_, p) = par()
        assertEquals(VETOR, p.cifrar("ajuda".toByteArray())!!.joinToString("") { "%02x".format(it) })
    }

    @Test fun recusaRepeticaoEChaveErrada() {
        val (a, p) = par()
        val m = p.cifrar(byteArrayOf(1))!!
        assertNotNull(a.decifrar(m)); assertNull(a.decifrar(m))
        assertFalse(a.receberOla(p.ola()))
        val intruso = Cripto(ByteArray(32), true)
        a.receberOla(intruso.ola()); intruso.receberOla(a.ola())
        assertNull(a.decifrar(intruso.cifrar(byteArrayOf(1))!!))
    }

    companion object { const val VETOR = "0200000000000000014c60d740bd68790a03ec7645401b3363335b6a79c6" }
}
