@file:Suppress("DEPRECATION")

package br.ajudafamilia

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.SurfaceTexture
import android.hardware.Camera
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.ViewOutlineProvider
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import br.ajudafamilia.comum.R
import br.ajudafamilia.ui.barra
import br.ajudafamilia.ui.botaoCheio
import br.ajudafamilia.ui.folga
import br.ajudafamilia.ui.paragrafo
import br.ajudafamilia.ui.titulo

class LeitorActivity : Activity(), TextureView.SurfaceTextureListener {
    private lateinit var corpo: LinearLayout
    private var aviso: TextView? = null
    private var imagem: TextureView? = null
    private var linha: HandlerThread? = null
    private var fundo: Handler? = null
    private var camera: Camera? = null
    @Volatile private var ativa = false
    private var avisadoEm = 0L

    private val permitida get() = checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    override fun onCreate(estado: Bundle?) {
        super.onCreate(estado)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val m = resources.getDimensionPixelSize(R.dimen.espaco_g)
        corpo = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(m, m / 2, m, m) }
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
            corpo.setOnApplyWindowInsetsListener { v, i ->
                val b = i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                v.setPadding(b.left + m, b.top + m / 2, b.right + m, b.bottom + m)
                i
            }
        }
        setContentView(corpo)
        if (estado == null && !permitida) requestPermissions(arrayOf(Manifest.permission.CAMERA), 1)
    }

    override fun onResume() {
        super.onResume()
        corpo.removeAllViews()
        corpo.barra("Ler código", voltar = { finish() })
        if (permitida) comCamera() else semCamera("Falta liberar a câmera",
            "Ela só é usada para ler o código do computador.", "Liberar a câmera") {
            if (shouldShowRequestPermissionRationale(Manifest.permission.CAMERA)) requestPermissions(arrayOf(Manifest.permission.CAMERA), 1)
            else startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        }
    }

    override fun onPause() {
        ativa = false
        fundo?.post { fechar() }
        linha?.quitSafely()
        linha = null; fundo = null; imagem = null; aviso = null
        super.onPause()
    }

    private fun semCamera(oque: String, detalhe: String, botao: String, acao: () -> Unit) = corpo.run {
        folga()
        titulo(oque, alinhar = Gravity.CENTER_HORIZONTAL)
        paragrafo(detalhe, Gravity.CENTER_HORIZONTAL)
        botaoCheio(botao, acao).layoutParams = LinearLayout.LayoutParams(
            minOf(resources.displayMetrics.widthPixels * 9 / 10, (640 * resources.displayMetrics.density).toInt()), WRAP_CONTENT).apply {
            gravity = Gravity.CENTER_HORIZONTAL; topMargin = resources.getDimensionPixelSize(R.dimen.espaco_g)
        }
        folga()
    }

    private fun comCamera() {
        val quadro = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(v: View, o: Outline) =
                    o.setRoundRect(0, 0, v.width, v.height, resources.getDimension(R.dimen.canto_grande))
            }
        }
        val t = TextureView(this).also { it.surfaceTextureListener = this }
        imagem = t
        quadro.addView(t, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        quadro.addView(Mira(this), FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        corpo.addView(quadro, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f)
            .apply { topMargin = resources.getDimensionPixelSize(R.dimen.espaco_p) })
        aviso = corpo.paragrafo(intent.getStringExtra(DICA).orEmpty(), Gravity.CENTER_HORIZONTAL)
            .also { it.accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
        linha = HandlerThread("camera").apply { start(); fundo = Handler(looper) }
        ativa = true
    }

    override fun onSurfaceTextureAvailable(s: SurfaceTexture, l: Int, a: Int) {
        val giro = when (windowManager.defaultDisplay.rotation) {
            Surface.ROTATION_90 -> 90; Surface.ROTATION_180 -> 180; Surface.ROTATION_270 -> 270; else -> 0
        }
        fundo?.post {
            if (!ativa) return@post
            runCatching { abrir(s, giro) }.onFailure {
                fechar()
                runOnUiThread { if (ativa) {
                    ativa = false
                    corpo.removeAllViews()
                    corpo.barra("Ler código", voltar = { finish() })
                    semCamera("A câmera não abriu", "Feche outros apps que estejam usando a câmera e tente de novo.", "Tentar de novo") { recreate() }
                } }
            }
        }
    }

    override fun onSurfaceTextureSizeChanged(s: SurfaceTexture, l: Int, a: Int) {}
    override fun onSurfaceTextureUpdated(s: SurfaceTexture) {}
    override fun onSurfaceTextureDestroyed(s: SurfaceTexture) = true

    private fun abrir(s: SurfaceTexture, giro: Int) {
        val info = Camera.CameraInfo()
        val todas = (0 until Camera.getNumberOfCameras()).toList()
        fun frontal(i: Int): Boolean { Camera.getCameraInfo(i, info); return info.facing == Camera.CameraInfo.CAMERA_FACING_FRONT }
        val qual = todas.firstOrNull { !frontal(it) } ?: todas.first()
        val frente = frontal(qual)
        val c = Camera.open(qual)
        camera = c

        val p = c.parameters
        val tam = p.supportedPreviewSizes.filter { it.width <= 1920 && it.height <= 1088 }.maxByOrNull { it.width * it.height }
            ?: p.previewSize
        p.setPreviewSize(tam.width, tam.height)
        p.previewFormat = ImageFormat.NV21
        val focos = p.supportedFocusModes.orEmpty()
        val foco = listOf(Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE, Camera.Parameters.FOCUS_MODE_CONTINUOUS_VIDEO,
            Camera.Parameters.FOCUS_MODE_AUTO).firstOrNull { it in focos }
        if (foco != null) p.focusMode = foco
        c.parameters = p

        val rotacao = if (frente) (360 - (info.orientation + giro) % 360) % 360 else (info.orientation - giro + 360) % 360
        c.setDisplayOrientation(rotacao)
        c.setPreviewTexture(s)
        val (l, a) = if (rotacao % 180 == 0) tam.width to tam.height else tam.height to tam.width
        runOnUiThread { encaixar(l, a) }

        var focadoEm = 0L
        c.setPreviewCallbackWithBuffer { dados, cam ->
            if (!ativa || dados == null) return@setPreviewCallbackWithBuffer
            LeitorQr.ler(dados, tam.width, tam.height)?.let { t -> runOnUiThread { achou(t) } }
            val agora = SystemClock.elapsedRealtime()
            if (foco == Camera.Parameters.FOCUS_MODE_AUTO && agora - focadoEm > 2500) {
                focadoEm = agora
                runCatching { cam.autoFocus { _, _ -> } }
            }
            cam.addCallbackBuffer(dados)
        }
        repeat(2) { c.addCallbackBuffer(ByteArray(tam.width * tam.height * 3 / 2)) }
        c.startPreview()
    }

    private fun fechar() {
        camera?.run { runCatching { setPreviewCallbackWithBuffer(null); stopPreview() }; release() }
        camera = null
    }

    private fun encaixar(l: Int, a: Int) {
        val v = imagem ?: return
        val escala = maxOf(v.width / l.toFloat(), v.height / a.toFloat())
        v.setTransform(Matrix().apply { setScale(l * escala / v.width, a * escala / v.height, v.width / 2f, v.height / 2f) })
    }

    private fun achou(texto: String) {
        if (!ativa) return
        if (texto.startsWith(intent.getStringExtra(INICIO) ?: return)) {
            ativa = false
            corpo.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            setResult(RESULT_OK, Intent().setData(Uri.parse(texto)))
            finish()
        } else if (SystemClock.elapsedRealtime() - avisadoEm > 3000) {
            avisadoEm = SystemClock.elapsedRealtime()
            aviso?.text = "Este código é de outra coisa. ${intent.getStringExtra(DICA)}"
        }
    }

    private class Mira(ctx: Context) : View(ctx) {
        private val d = resources.displayMetrics.density
        private val traco = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE; style = Paint.Style.STROKE; strokeWidth = 5 * d; strokeCap = Paint.Cap.ROUND
        }

        override fun onDraw(c: Canvas) {
            val lado = minOf(width, height) * 0.72f
            val x = (width - lado) / 2; val y = (height - lado) / 2
            val r = 40 * d; val b = 28 * d
            for (i in 0..3) {
                c.save()
                c.rotate(90f * i, width / 2f, height / 2f)
                c.drawArc(x, y, x + 2 * b, y + 2 * b, 180f, 90f, false, traco)
                c.drawLine(x, y + b, x, y + r + b, traco)
                c.drawLine(x + b, y, x + b + r, y, traco)
                c.restore()
            }
        }
    }

    companion object {
        const val CODIGO = 91
        private const val INICIO = "inicio"
        private const val DICA = "dica"

        fun abrir(de: Activity, inicio: String, dica: String) = de.startActivityForResult(
            Intent(de, LeitorActivity::class.java).putExtra(INICIO, inicio).putExtra(DICA, dica), CODIGO)
    }
}
