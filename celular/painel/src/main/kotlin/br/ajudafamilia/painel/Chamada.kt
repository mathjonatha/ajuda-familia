package br.ajudafamilia.painel

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.util.Log

object Chamada {
    private const val DURA = 60_000L
    private val h = Handler(Looper.getMainLooper())
    private var som: MediaPlayer? = null
    private var vibra: Vibrator? = null
    private val fim = Runnable { parar() }

    @Suppress("DEPRECATION")
    fun tocar(ctx: Context) {
        parar()
        val uso = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
        som = runCatching {
            MediaPlayer().apply {
                setAudioAttributes(uso)
                setDataSource(ctx, RingtoneManager.getActualDefaultRingtoneUri(ctx, RingtoneManager.TYPE_RINGTONE)
                    ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM))
                isLooping = true
                prepare()
                start()
            }
        }.onFailure { Log.w("Chamada", "sem som", it) }.getOrNull()
        val ritmo = longArrayOf(0, 500, 250, 500, 1200)
        vibra = ctx.getSystemService(Vibrator::class.java)?.takeIf { it.hasVibrator() }?.also {
            if (Build.VERSION.SDK_INT >= 26) it.vibrate(VibrationEffect.createWaveform(ritmo, 0), uso) else it.vibrate(ritmo, 0, uso)
        }
        h.postDelayed(fim, DURA)
    }

    fun parar() {
        h.removeCallbacks(fim)
        som?.runCatching { stop(); release() }
        som = null
        vibra?.cancel()
        vibra = null
    }
}
