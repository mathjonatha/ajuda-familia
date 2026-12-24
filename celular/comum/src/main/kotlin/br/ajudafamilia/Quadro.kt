package br.ajudafamilia

import java.nio.ByteBuffer

object Quadro {
    const val VIDEO = 'V'
    const val FOTO = 'I'
    const val VOZ = 'A'
    const val TAMANHO = 14
    fun escrever(b: ByteBuffer, tipo: Char, chave: Boolean, seq: Int, ms: Long, w: Int, h: Int) {
        b.put(tipo.code.toByte()).put(if (chave) 1 else 0).putInt(seq).putInt(ms.toInt())
            .putShort(w.toShort()).putShort(h.toShort())
    }
}
