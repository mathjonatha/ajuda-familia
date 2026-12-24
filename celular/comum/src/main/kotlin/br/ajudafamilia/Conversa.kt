package br.ajudafamilia

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.ToneGenerator
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.util.Log
import io.github.jaredmdobson.concentus.OpusApplication
import io.github.jaredmdobson.concentus.OpusDecoder
import io.github.jaredmdobson.concentus.OpusEncoder
import kotlin.concurrent.thread

class Conversa(ctx: Context, private val cifra: CifraVoz, private val enviar: (ByteArray) -> Unit, private val aoParar: (String) -> Unit) {
    private val am = ctx.getSystemService(AudioManager::class.java)
    private val h = Handler(Looper.getMainLooper())
    private val trava = Object()
    private val fila = ArrayDeque<ByteArray>()
    @Volatile private var viva = false
    @Volatile var mudo = false
    private var foco: AudioFocusRequest? = null
    private val aoFoco = AudioManager.OnAudioFocusChangeListener {
        if (it == AudioManager.AUDIOFOCUS_LOSS || it == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) cair("A conversa parou porque o celular passou a usar o som em outra coisa")
    }

    @SuppressLint("MissingPermission")
    fun iniciar() {
        check(am.mode != AudioManager.MODE_IN_CALL && am.mode != AudioManager.MODE_RINGTONE) { "O celular está em uma ligação" }
        viva = true
        try {
            pedirFoco()
            am.mode = AudioManager.MODE_IN_COMMUNICATION
            vivaVoz()
            val canal = AudioFormat.CHANNEL_IN_MONO
            val rec = AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, TAXA, canal, AudioFormat.ENCODING_PCM_16BIT,
                maxOf(AudioRecord.getMinBufferSize(TAXA, canal, AudioFormat.ENCODING_PCM_16BIT), QUADRO * 4))
            if (rec.state != AudioRecord.STATE_INITIALIZED) { rec.release(); error("O microfone não abriu") }
            rec.startRecording()
            if (rec.recordingState != AudioRecord.RECORDSTATE_RECORDING) { rec.release(); error("Outro app está usando o microfone") }
            thread(name = "voz-ouve") { ouvir(rec) }
            thread(name = "voz-fala") { runCatching(::falar).onFailure { Log.w(TAG, "alto-falante", it); cair("O alto-falante não abriu") } }
        } catch (e: Exception) {
            parar()
            throw e
        }
        runCatching {
            val t = ToneGenerator(AudioManager.STREAM_VOICE_CALL, 80)
            t.startTone(ToneGenerator.TONE_PROP_ACK, 300)
            h.postDelayed({ t.release() }, 600)
        }
    }

    fun parar() {
        viva = false
        synchronized(trava) { fila.clear(); trava.notifyAll() }
        if (Build.VERSION.SDK_INT >= 31) am.clearCommunicationDevice()
        else @Suppress("DEPRECATION") { am.isSpeakerphoneOn = false }
        am.mode = AudioManager.MODE_NORMAL
        if (Build.VERSION.SDK_INT >= 26) foco?.let(am::abandonAudioFocusRequest)
        else @Suppress("DEPRECATION") am.abandonAudioFocus(aoFoco)
        foco = null
    }

    private fun cair(motivo: String) { h.post { if (viva) { parar(); aoParar(motivo) } } }

    fun receber(m: ByteArray) {
        if (!viva) return
        val som = cifra.decifrar(m) ?: return
        synchronized(trava) {
            if (fila.size >= 8) while (fila.size > 2) fila.removeFirst()
            fila.addLast(som)
            trava.notifyAll()
        }
    }

    private fun pedirFoco() {
        if (Build.VERSION.SDK_INT >= 26) foco = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
            .setAudioAttributes(USO).setOnAudioFocusChangeListener(aoFoco, h).build().also(am::requestAudioFocus)
        else @Suppress("DEPRECATION") am.requestAudioFocus(aoFoco, AudioManager.STREAM_VOICE_CALL, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
    }

    private fun vivaVoz() {
        if (Build.VERSION.SDK_INT >= 31) {
            val ha = am.availableCommunicationDevices
            val fones = setOf(AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_USB_HEADSET)
            (ha.firstOrNull { it.type in fones } ?: ha.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER })?.let(am::setCommunicationDevice)
        } else @Suppress("DEPRECATION") { am.isSpeakerphoneOn = !am.isWiredHeadsetOn }
        val alto = am.getStreamMaxVolume(AudioManager.STREAM_VOICE_CALL) * 3 / 4
        if (am.getStreamVolume(AudioManager.STREAM_VOICE_CALL) < alto) runCatching { am.setStreamVolume(AudioManager.STREAM_VOICE_CALL, alto, 0) }
    }

    private fun ouvir(rec: AudioRecord) {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        val eco = if (AcousticEchoCanceler.isAvailable()) AcousticEchoCanceler.create(rec.audioSessionId)?.apply { enabled = true } else null
        val ruido = if (NoiseSuppressor.isAvailable()) NoiseSuppressor.create(rec.audioSessionId)?.apply { enabled = true } else null
        try {
            val opus = OpusEncoder(TAXA, 1, OpusApplication.OPUS_APPLICATION_VOIP).apply { bitrate = 24_000; complexity = 4; useDTX = false }
            val pcm = ShortArray(QUADRO)
            val saida = ByteArray(1000)
            var quadros = 0
            while (viva) {
                var n = 0
                while (n < QUADRO) {
                    val l = rec.read(pcm, n, QUADRO - n)
                    if (l <= 0) { if (viva) cair("O microfone parou"); return }
                    n += l
                }
                if (++quadros == 40 && Build.VERSION.SDK_INT >= 29 && rec.activeRecordingConfiguration?.isClientSilenced == true)
                    return cair("O Android não liberou o microfone. Abra o app Ajuda da Família no celular e tente de novo")
                if (!viva || mudo) continue
                val t = opus.encode(pcm, 0, QUADRO, saida, 0, saida.size)
                if (t > 0) enviar(cifra.cifrar(saida.copyOf(t)))
            }
        } catch (e: Exception) {
            Log.w(TAG, "microfone", e)
            cair("O microfone parou")
        } finally {
            eco?.release(); ruido?.release()
            runCatching { rec.stop() }
            rec.release()
        }
    }

    private fun falar() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        val formato = AudioFormat.Builder().setSampleRate(TAXA).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()
        val saida = AudioTrack.Builder().setAudioAttributes(USO).setAudioFormat(formato).setTransferMode(AudioTrack.MODE_STREAM)
            .setBufferSizeInBytes(maxOf(AudioTrack.getMinBufferSize(TAXA, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT), QUADRO * 4)).build()
        try {
            saida.play()
            val opus = OpusDecoder(TAXA, 1)
            val pcm = ShortArray(TAXA * 120 / 1000)
            var juntar = true
            while (viva) {
                val m = synchronized(trava) {
                    while (viva && fila.size < (if (juntar) 2 else 1)) {
                        val antes = fila.size
                        trava.wait(120)
                        if (fila.isEmpty()) juntar = true else if (fila.size == antes) break
                    }
                    fila.removeFirstOrNull()
                } ?: continue
                juntar = false
                val n = runCatching { opus.decode(m, 0, m.size, pcm, 0, pcm.size, false) }.getOrDefault(0)
                if (n > 0 && saida.write(pcm, 0, n) < 0) error("sem saída")
            }
        } finally {
            runCatching { saida.pause(); saida.flush() }
            saida.release()
        }
    }

    private companion object {
        const val TAG = "Conversa"
        const val TAXA = 16_000
        const val QUADRO = TAXA * 40 / 1000
        val USO: AudioAttributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
    }
}
