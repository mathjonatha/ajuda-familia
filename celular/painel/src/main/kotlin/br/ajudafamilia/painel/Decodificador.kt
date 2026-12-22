package br.ajudafamilia.painel

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaCodec
import android.media.MediaFormat
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.Surface
import br.ajudafamilia.Quadro
import java.nio.ByteBuffer

class Decodificador(
    private val superficie: Surface,
    private val aoTamanho: (Int, Int) -> Unit,
    private val aoFoto: (Bitmap?) -> Unit,
    private val pedirChave: () -> Unit,
) {
    private val thread = HandlerThread("tela").apply { start() }
    private val h = Handler(thread.looper)
    private var codec: MediaCodec? = null
    private val livres = ArrayDeque<Int>()
    private val espera = ArrayDeque<Pair<ByteArray, Boolean>>()
    private var larg = 0
    private var alt = 0
    private var precisaChave = true

    fun quadro(b: ByteArray) = h.post { runCatching { tratar(b) }.onFailure { Log.w("Decodificador", it); reiniciar() } }

    fun fechar() {
        h.post { soltar(); thread.quitSafely() }
        thread.join(800)
    }

    private fun tratar(b: ByteArray) {
        val c = ByteBuffer.wrap(b)
        val video = c.get(0).toInt().toChar() == Quadro.VIDEO
        val chave = c.get(1).toInt() == 1
        val w = c.getShort(10).toInt()
        val a = c.getShort(12).toInt()
        if (w != larg || a != alt) { larg = w; alt = a; soltar(); aoTamanho(w, a) }
        if (!video) { foto(b); return }
        if (codec == null) {
            if (!chave) return
            abrir()
        }
        if (precisaChave && !chave) return
        precisaChave = false
        if (espera.size > 20) { espera.clear(); precisaChave = true; pedirChave(); return }
        espera.addLast(b to chave)
        alimentar()
    }

    private fun abrir() {
        val f = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, larg, alt)
        if (Build.VERSION.SDK_INT >= 30) f.setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
        val c = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        codec = c
        c.setCallback(object : MediaCodec.Callback() {
            override fun onInputBufferAvailable(mc: MediaCodec, i: Int) { h.post { if (mc === codec) { livres.addLast(i); alimentar() } } }
            private var primeiro = true
            override fun onOutputBufferAvailable(mc: MediaCodec, i: Int, info: MediaCodec.BufferInfo) {
                runCatching { mc.releaseOutputBuffer(i, true) }
                if (primeiro) { primeiro = false; aoFoto(null) }
            }
            override fun onOutputFormatChanged(mc: MediaCodec, f: MediaFormat) {}
            override fun onError(mc: MediaCodec, e: MediaCodec.CodecException) { h.post { if (mc === codec) reiniciar() } }
        })
        c.configure(f, superficie, null, 0)
        c.start()
    }

    private fun alimentar() {
        val c = codec ?: return
        while (livres.isNotEmpty() && espera.isNotEmpty()) {
            val i = livres.removeFirst()
            val (b, chave) = espera.removeFirst()
            val n = b.size - Quadro.TAMANHO
            c.getInputBuffer(i)!!.apply { clear(); put(b, Quadro.TAMANHO, n) }
            c.queueInputBuffer(i, 0, n, System.nanoTime() / 1000, if (chave) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
        }
    }

    private fun foto(b: ByteArray) {
        soltar()
        BitmapFactory.decodeByteArray(b, Quadro.TAMANHO, b.size - Quadro.TAMANHO)?.let(aoFoto)
    }

    private fun reiniciar() { soltar(); pedirChave() }

    private fun soltar() {
        val c = codec
        codec = null
        livres.clear(); espera.clear(); precisaChave = true
        runCatching { c?.stop() }
        runCatching { c?.release() }
    }
}
