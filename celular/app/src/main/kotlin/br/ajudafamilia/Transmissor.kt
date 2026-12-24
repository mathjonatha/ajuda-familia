package br.ajudafamilia

import android.content.Context
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.projection.MediaProjection
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import android.view.Display
import android.view.Surface
import java.nio.ByteBuffer
import kotlin.math.max
import kotlin.math.roundToInt

class Qualidade(val lado: Int, val bits: Int)

class Transmissor(
    private val ctx: Context,
    private val projecao: MediaProjection,
    private val qualidade: Qualidade,
    private val enviar: (ByteArray) -> Unit,
    private val aoFalhar: (String) -> Unit,
) {
    private val thread = HandlerThread("video").apply { start() }
    private val h = Handler(thread.looper)
    private val dm = ctx.getSystemService(DisplayManager::class.java)
    private var codec: MediaCodec? = null
    private var superficie: Surface? = null
    private var tela: VirtualDisplay? = null
    private var cabecalho = ByteArray(0)
    private var larguraTela = 0
    private var alturaTela = 0
    private var parado = false

    private var seq = 0
    private var confirmado = 0
    private val enviadosEm = ArrayDeque<Pair<Int, Long>>()
    private var descartando = false
    private var taxa = qualidade.bits
    private var ultimaPerda = 0L
    private var limite = qualidade.bits
    private var conversando = false

    private val aoMudarTela = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(id: Int) {}
        override fun onDisplayRemoved(id: Int) {}
        override fun onDisplayChanged(id: Int) {
            if (id != Display.DEFAULT_DISPLAY) return
            conferirTela.run()
            h.removeCallbacks(conferirTela)
            h.postDelayed(conferirTela, 500)
        }
    }

    private val conferirTela = Runnable {
        val (l, a) = tamanhoReal()
        if (!parado && codec != null && (l != larguraTela || a != alturaTela)) tentar { configurar() }
    }

    fun iniciar() = h.post {
        dm.registerDisplayListener(aoMudarTela, h)
        tentar { configurar() }
        h.postDelayed(::ajustarTaxa, 3000)
    }

    fun parar() {
        h.post {
            parado = true
            dm.unregisterDisplayListener(aoMudarTela)
            h.removeCallbacksAndMessages(null)
            soltarCodec()
            tela?.release()
            tela = null
            runCatching { projecao.stop() }
            thread.quitSafely()
        }
    }

    fun confirmar(n: Int) = h.post {
        confirmado = max(confirmado, n)
        while (enviadosEm.isNotEmpty() && enviadosEm.first().first <= confirmado) enviadosEm.removeFirst()
        if (descartando && enviadosEm.size <= 2) pedirChave()
    }

    fun conversa(sim: Boolean) = h.post {
        conversando = sim
        limite = if (sim) minOf(qualidade.bits, 900_000) else qualidade.bits
        if (taxa > limite) { taxa = limite; parametro(MediaCodec.PARAMETER_KEY_VIDEO_BITRATE, taxa) }
    }

    fun quadroChave() = h.post { pedirChave() }

    private fun pedirChave() {
        parametro(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0)
    }

    private fun parametro(nome: String, valor: Int) {
        runCatching { codec?.setParameters(Bundle().apply { putInt(nome, valor) }) }
    }

    private inline fun tentar(acao: () -> Unit) {
        try {
            acao()
        } catch (e: Exception) {
            Log.e(TAG, "falha no vídeo", e)
            if (!parado) aoFalhar(e.message ?: e.javaClass.simpleName)
        }
    }

    private fun tamanhoReal(): Pair<Int, Int> {
        val d = dm.getDisplay(Display.DEFAULT_DISPLAY)
        val m = d.mode
        val deitado = d.rotation == Surface.ROTATION_90 || d.rotation == Surface.ROTATION_270
        return if (deitado) m.physicalHeight to m.physicalWidth else m.physicalWidth to m.physicalHeight
    }

    private fun configurar() {
        val (l, a) = tamanhoReal()
        larguraTela = l
        alturaTela = a
        val escala = minOf(1.0, qualidade.lado.toDouble() / max(l, a))
        val w = max(16, (l * escala / 16).roundToInt() * 16)
        val alt = max(16, (a * escala / 16).roundToInt() * 16)

        val formato = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, alt).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, taxa)
            setInteger(MediaFormat.KEY_FRAME_RATE, 30)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 10)
            setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 100_000)
            setFloat("max-fps-to-encoder", 30f)
            setInteger(MediaFormat.KEY_PRIORITY, 0)
            setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0)
            if (Build.VERSION.SDK_INT >= 30) setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
        }
        soltarCodec()
        val c = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        codec = c
        c.setCallback(object : MediaCodec.Callback() {
            override fun onInputBufferAvailable(mc: MediaCodec, i: Int) {}
            override fun onOutputFormatChanged(mc: MediaCodec, f: MediaFormat) {}
            override fun onError(mc: MediaCodec, e: MediaCodec.CodecException) {
                if (mc === codec && !parado) aoFalhar(e.diagnosticInfo)
            }
            override fun onOutputBufferAvailable(mc: MediaCodec, i: Int, info: MediaCodec.BufferInfo) {
                if (mc !== codec) return
                runCatching {
                    mc.getOutputBuffer(i)?.let { quadro(it, info, w, alt) }
                    mc.releaseOutputBuffer(i, false)
                }
            }
        }, h)
        c.configure(formato, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        val s = c.createInputSurface()
        superficie = s
        val dpi = ctx.resources.displayMetrics.densityDpi
        tela?.apply { resize(w, alt, dpi); surface = s } ?: run {
            tela = projecao.createVirtualDisplay(
                "ajuda", w, alt, dpi, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, s, null, h,
            )
        }
        c.start()
    }

    private fun soltarCodec() {
        runCatching { tela?.surface = null }
        val c = codec
        codec = null
        runCatching { c?.stop() }
        runCatching { c?.release() }
        superficie?.release()
        superficie = null
    }

    private fun quadro(b: ByteBuffer, info: MediaCodec.BufferInfo, w: Int, alt: Int) {
        if (info.size == 0) return
        b.position(info.offset).limit(info.offset + info.size)
        if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) {
            cabecalho = ByteArray(info.size).also { b.get(it) }
            return
        }
        val chave = info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0
        val agora = SystemClock.elapsedRealtime()
        val atraso = enviadosEm.firstOrNull()?.let { agora - it.second } ?: 0
        if (!descartando && enviadosEm.size > (if (conversando) 4 else 6) && atraso > (if (conversando) 500 else 900)) {
            descartando = true
            ultimaPerda = agora
            taxa = max(180_000, (taxa * 0.6).toInt())
            parametro(MediaCodec.PARAMETER_KEY_VIDEO_BITRATE, taxa)
        }
        if (descartando) {
            if (!chave || enviadosEm.size > 2) return
            descartando = false
        }
        val prefixo = if (chave) cabecalho else SEM_CABECALHO
        val pacote = ByteBuffer.allocate(Quadro.TAMANHO + prefixo.size + info.size)
        Quadro.escrever(pacote, Quadro.VIDEO, chave, ++seq, agora, w, alt)
        pacote.put(prefixo).put(b)
        enviadosEm.addLast(seq to agora)
        enviar(pacote.array())
    }

    private fun ajustarTaxa() {
        if (parado) return
        if (SystemClock.elapsedRealtime() - ultimaPerda > 6000 && taxa < limite) {
            taxa = minOf(limite, (taxa * 1.25).toInt())
            parametro(MediaCodec.PARAMETER_KEY_VIDEO_BITRATE, taxa)
        }
        h.postDelayed(::ajustarTaxa, 3000)
    }

    private companion object {
        const val TAG = "Transmissor"
        val SEM_CABECALHO = ByteArray(0)
    }
}
