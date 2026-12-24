package br.ajudafamilia.painel

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class CopiaTest {
    private val sv = "wss://ajuda.exemplo.com"
    private val s = Copia.derivar(sv, " ABCD efgh-JKMN pqrs")

    @Test fun vetorComum() {
        assertEquals("a28b95a5a4c0496479c945bf83eae63098ae37ea21d86c965cc9b092f6eb62ad", Copia.nome(s))
        val b = Copia.fechar("ajuda".toByteArray(), s, ByteArray(12) { 7 })
        assertEquals("0a769v7F1iMPfHYy-bOrtx6mCUcU", Base64.getUrlEncoder().withoutPadding().encodeToString(b.copyOfRange(13, b.size)))
        assertArrayEquals("ajuda".toByteArray(), Copia.abrir(b, s))
    }

    @Test fun soASenhaCertaAbre() {
        val b = Copia.fechar("ajuda".toByteArray(), s)
        assertNull(Copia.abrir(b, Copia.derivar(sv, "abcd-efgh-jkmn-pqrt")))
        assertNull(Copia.abrir(b.also { it[b.size - 1] = (it[b.size - 1] + 1).toByte() }, s))
        assertNull(Copia.abrir(ByteArray(3), s))
    }

    @Test fun enderecoESenhaNova() {
        for (d in listOf("ajuda.exemplo.com", " https://Ajuda.exemplo.com/ ", sv)) assertEquals(sv, Copia.endereco(d))
        assertTrue(Regex("([a-z2-9]{4}-){4}[a-z2-9]{4}").matches(Copia.senhaNova()))
    }
}
