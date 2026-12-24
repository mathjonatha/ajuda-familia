package br.ajudafamilia

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.accessibilityservice.GestureDescription.StrokeDescription
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.PointF
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.util.DisplayMetrics
import android.util.Log
import android.view.Display
import android.view.Gravity
import android.view.KeyEvent
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import br.ajudafamilia.ui.Tela
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.concurrent.Executors
import kotlin.math.hypot
import kotlin.math.max

class ServicoAcesso : AccessibilityService() {
    private val h = Handler(Looper.getMainLooper())
    private val fila = Executors.newSingleThreadExecutor()
    private var camada: CamadaDesenho? = null
    private var fotos: ((ByteArray) -> Unit)? = null
    private var ladoFoto = 1280
    private var esperaFoto = 340L
    private var seqFoto = 0
    private val fotosNoAr = ArrayDeque<Pair<Int, Long>>()
    private var esperarFotos = false
    private var nivelFoto = 0
    private var fotoAnterior = 0

    override fun onServiceConnected() {
        instancia = this
        ServicoConexao.iniciar(this)
        ligarConexao(null)
        ServicoConexao.instancia?.enviarEstado()
        Tela.atualizar()
    }

    private val acoes = ArrayList<String?>()
    private var ligada = false
    private val conexao = object : ServiceConnection {
        override fun onServiceConnected(n: ComponentName?, b: IBinder?) {
            val s = ServicoConexao.instancia ?: return
            acoes.toList().also { acoes.clear() }.ifEmpty { listOf(null) }.forEach(s::executar)
            runCatching { s.ajustarAviso() }
        }
        override fun onServiceDisconnected(n: ComponentName?) {}
    }

    fun ligarConexao(acao: String?) {
        if (acao != null) acoes += acao
        if (ligada) { conexao.onServiceConnected(null, null); return }
        ligada = bindService(Intent(this, ServicoConexao::class.java), conexao, Context.BIND_AUTO_CREATE)
    }

    override fun onDestroy() {
        pararFotos()
        esconderCamada()
        if (instancia === this) instancia = null
        if (ligada) { unbindService(conexao); ligada = false }
        ServicoConexao.iniciar(applicationContext)
        fila.shutdown()
        Tela.atualizar()
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    @Suppress("DEPRECATION")
    private fun tela(): PointF {
        val m = DisplayMetrics()
        getSystemService(WindowManager::class.java).defaultDisplay.getRealMetrics(m)
        return PointF(m.widthPixels.toFloat(), m.heightPixels.toFloat())
    }

    fun comando(t: String, j: JSONObject) {
        when (t) {
            "gesto" -> gesto(j.getJSONArray("pts"))
            "pinca" -> pinca(j.getDouble("x"), j.getDouble("y"), j.getDouble("fator"))
            "tecla" -> tecla(j.getString("k"))
            "texto" -> digitar(j.getString("s"))
            else -> camada?.comando(t, j)
        }
    }

    private fun gesto(pts: JSONArray) {
        if (pts.length() == 0) return
        val tam = tela()
        class P(val x: Float, val y: Float, val t: Long)
        val l = List(pts.length()) {
            val p = pts.getJSONArray(it)
            P((p.getDouble(0).coerceIn(0.0, 1.0) * (tam.x - 1)).toFloat(),
                (p.getDouble(1).coerceIn(0.0, 1.0) * (tam.y - 1)).toFloat(), p.getLong(2))
        }
        val inicio = l.first()
        val total = l.last().t - inicio.t
        val folga = 8 * resources.displayMetrics.density
        val i = l.indexOfFirst { hypot(it.x - inicio.x, it.y - inicio.y) > folga }
        val ponto = Path().apply { moveTo(inicio.x, inicio.y) }
        if (i < 0) {
            despachar(StrokeDescription(ponto, 0, total.coerceIn(60, 3000)))
            return
        }
        val caminho = Path().apply {
            moveTo(inicio.x, inicio.y)
            l.drop(i).forEach { lineTo(it.x, it.y) }
        }
        val parado = l[max(0, i - 1)].t - inicio.t
        val arrasto = (l.last().t - l[max(0, i - 1)].t).coerceIn(60, 5000)
        if (parado < 400 || Build.VERSION.SDK_INT < 26) {
            despachar(StrokeDescription(caminho, 0, arrasto))
        } else {
            val segura = StrokeDescription(ponto, 0, parado.coerceAtMost(2000), true)
            despachar(segura) { despachar(segura.continueStroke(caminho, 0, arrasto, false)) }
        }
    }

    private fun pinca(x: Double, y: Double, fator: Double) {
        val tam = tela()
        val cx = (x * tam.x).toFloat()
        val cy = (y * tam.y).toFloat()
        val perto = tam.x * 0.08f
        val longe = tam.x * 0.22f
        val (de, ate) = if (fator > 1) perto to longe else longe to perto
        fun dedo(s: Int) = StrokeDescription(Path().apply {
            moveTo((cx + s * de).coerceIn(0f, tam.x - 1), cy)
            lineTo((cx + s * ate).coerceIn(0f, tam.x - 1), cy)
        }, 0, 220)
        dispatchGesture(GestureDescription.Builder().addStroke(dedo(-1)).addStroke(dedo(1)).build(), null, null)
    }

    private fun despachar(s: StrokeDescription, depois: (() -> Unit)? = null) {
        dispatchGesture(GestureDescription.Builder().addStroke(s).build(), object : GestureResultCallback() {
            override fun onCompleted(g: GestureDescription?) { depois?.invoke() }
        }, h)
    }

    @Suppress("DEPRECATION")
    private fun tecla(k: String) {
        val am = getSystemService(AudioManager::class.java)
        when (k) {
            "voltar" -> performGlobalAction(GLOBAL_ACTION_BACK)
            "inicio" -> performGlobalAction(GLOBAL_ACTION_HOME)
            "recentes" -> performGlobalAction(GLOBAL_ACTION_RECENTS)
            "notificacoes" -> performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
            "ajustes_rapidos" -> performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS)
            "bloquear" -> if (Build.VERSION.SDK_INT >= 28) performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)
            "acordar" -> getSystemService(PowerManager::class.java).newWakeLock(
                PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP, "ajuda:tela").acquire(3000)
            "vol+" -> am.adjustSuggestedStreamVolume(AudioManager.ADJUST_RAISE, AudioManager.USE_DEFAULT_STREAM_TYPE, AudioManager.FLAG_SHOW_UI)
            "vol-" -> am.adjustSuggestedStreamVolume(AudioManager.ADJUST_LOWER, AudioManager.USE_DEFAULT_STREAM_TYPE, AudioManager.FLAG_SHOW_UI)
            "apagar" -> apagar()
            "enter" -> enter()
            "esquerda" -> evento(KeyEvent.KEYCODE_DPAD_LEFT)
            "direita" -> evento(KeyEvent.KEYCODE_DPAD_RIGHT)
        }
    }

    private fun entrada() =
        if (Build.VERSION.SDK_INT >= 33) inputMethod?.takeIf { it.currentInputStarted }?.currentInputConnection else null

    private fun evento(cod: Int): Boolean {
        if (Build.VERSION.SDK_INT < 33) return false
        val c = entrada() ?: return false
        val t = SystemClock.uptimeMillis()
        c.sendKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_DOWN, cod, 0))
        c.sendKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_UP, cod, 0))
        return true
    }

    private fun campo(): AccessibilityNodeInfo? =
        findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.takeIf { it.isEditable }

    private fun digitar(s: String) {
        if (Build.VERSION.SDK_INT >= 33) {
            val c = entrada()
            if (c != null) { c.commitText(s, 1, null); return }
        }
        editar { txt, ini, fim -> txt.replaceRange(ini, fim, s) to ini + s.length }
    }

    private fun apagar() {
        if (evento(KeyEvent.KEYCODE_DEL)) return
        editar { txt, ini, fim ->
            val de = if (ini == fim) max(0, ini - 1) else ini
            txt.removeRange(de, fim) to de
        }
    }

    private fun enter() {
        if (Build.VERSION.SDK_INT >= 33) {
            val ed = inputMethod?.currentInputEditorInfo
            val acao = (ed?.imeOptions ?: 0) and 0xFF
            val c = entrada()
            if (c != null && acao in 2..6 && (ed!!.imeOptions and 0x40000000) == 0) { c.performEditorAction(acao); return }
            if (evento(KeyEvent.KEYCODE_ENTER)) return
        }
        val n = campo() ?: error("Toque primeiro num campo de texto")
        if (Build.VERSION.SDK_INT < 30 || !n.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)) digitar("\n")
    }

    private fun editar(f: (String, Int, Int) -> Pair<String, Int>) {
        val n = campo() ?: error("Toque primeiro num campo de texto")
        val txt = if (Build.VERSION.SDK_INT >= 26 && n.isShowingHintText) "" else n.text?.toString().orEmpty()
        val a = n.textSelectionStart.let { if (it in 0..txt.length) it else txt.length }
        val b = n.textSelectionEnd.let { if (it in 0..txt.length) it else txt.length }
        val (novo, cursor) = f(txt, minOf(a, b), maxOf(a, b))
        n.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, novo)
        })
        n.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, Bundle().apply {
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, cursor)
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, cursor)
        })
    }

    fun iniciarFotos(lado: Int, confirma: Boolean, enviar: (ByteArray) -> Unit) {
        pararFotos()
        if (Build.VERSION.SDK_INT < 30) return
        esperarFotos = confirma
        nivelFoto = 0
        fila.execute { fotoAnterior = 0 }
        ladoFoto = lado.coerceAtMost(1280)
        fotos = enviar
        h.post(tirarFoto)
    }

    fun pararFotos() {
        fotos = null
        fotosNoAr.clear()
        h.removeCallbacks(tirarFoto)
    }

    fun fotoVista(seq: Int) {
        val enviada = fotosNoAr.firstOrNull { it.first == seq } ?: return
        val demora = SystemClock.elapsedRealtime() - enviada.second
        val cheia = fotosNoAr.size >= 2
        while (fotosNoAr.isNotEmpty() && fotosNoAr.first().first <= seq) fotosNoAr.removeFirst()
        nivelFoto = (nivelFoto + if (demora > 1200) 1 else if (demora < 450) -1 else 0).coerceIn(0, NIVEIS.lastIndex)
        if (cheia && fotos != null) { h.removeCallbacks(tirarFoto); h.post(tirarFoto) }
    }

    private val tirarFoto = object : Runnable {
        override fun run() {
            if (fotos == null || Build.VERSION.SDK_INT < 30) return
            if (esperarFotos && fotosNoAr.size >= 2) {
                val falta = 5000 - (SystemClock.elapsedRealtime() - fotosNoAr.first().second)
                if (falta > 0) { h.postDelayed(this, falta); return }
                fotosNoAr.clear()
                nivelFoto = NIVEIS.lastIndex
            }
            val (lado, nitidez) = NIVEIS[nivelFoto]
            takeScreenshot(Display.DEFAULT_DISPLAY, fila, object : TakeScreenshotCallback {
                override fun onSuccess(r: ScreenshotResult) {
                    runCatching {
                        val hb = r.hardwareBuffer
                        val original = Bitmap.wrapHardwareBuffer(hb, r.colorSpace)!!
                        val esc = minOf(1f, minOf(ladoFoto, lado).toFloat() / max(original.width, original.height))
                        val comum = original.copy(Bitmap.Config.ARGB_8888, false)
                        hb.close()
                        val m = Bitmap.createScaledBitmap(comum, (comum.width * esc).toInt(), (comum.height * esc).toInt(), true)
                        val jpg = ByteArrayOutputStream().also { m.compress(Bitmap.CompressFormat.JPEG, nitidez, it) }.toByteArray()
                        val igual = jpg.contentHashCode() == fotoAnterior
                        fotoAnterior = jpg.contentHashCode()
                        if (!igual) {
                            val seq = ++seqFoto
                            val agora = SystemClock.elapsedRealtime()
                            val b = ByteBuffer.allocate(Quadro.TAMANHO + jpg.size)
                            Quadro.escrever(b, Quadro.FOTO, true, seq, agora, m.width, m.height)
                            h.post { fotos?.let { f -> fotosNoAr.addLast(seq to agora); f(b.put(jpg).array()) } }
                        }
                    }.onFailure { Log.w("AjudaAcesso", "foto", it) }
                    proxima()
                }
                override fun onFailure(e: Int) {
                    if (e == ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT) esperaFoto = minOf(1100, esperaFoto + 50)
                    proxima()
                }
            })
        }
    }

    private fun proxima() { h.post { if (fotos != null) { h.removeCallbacks(tirarFoto); h.postDelayed(tirarFoto, esperaFoto) } } }

    fun ouvindo(sim: Boolean) { camada?.ouvindo = sim }

    fun mostrarCamada(familiar: String) {
        if (camada != null) return
        val v = CamadaDesenho(this, familiar)
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            title = "Ajuda da Família"
            if (Build.VERSION.SDK_INT >= 30) {
                setFitInsetsTypes(0)
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            } else if (Build.VERSION.SDK_INT >= 28) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        runCatching { getSystemService(WindowManager::class.java).addView(v, lp); camada = v }
            .onFailure { Log.e("AjudaAcesso", "camada", it) }
    }

    fun esconderCamada() {
        camada?.let { runCatching { getSystemService(WindowManager::class.java).removeViewImmediate(it) } }
        camada = null
    }

    companion object {
        private val NIVEIS = listOf(1280 to 55, 960 to 45, 720 to 35)

        var instancia: ServicoAcesso? = null
            private set

        fun religarSePreciso(ctx: Context) {
            if (instancia != null) return
            if (ctx.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) != PackageManager.PERMISSION_GRANTED) return
            val eu = ComponentName(ctx, ServicoAcesso::class.java).flattenToString()
            val r = ctx.contentResolver
            val chave = Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            val outros = Settings.Secure.getString(r, chave).orEmpty().split(':')
                .filter { it.isNotBlank() && it != "null" && ComponentName.unflattenFromString(it)?.packageName != ctx.packageName }
            runCatching {
                Settings.Secure.putString(r, chave, (outros + eu).joinToString(":"))
                Settings.Secure.putInt(r, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
            }
        }
    }
}
