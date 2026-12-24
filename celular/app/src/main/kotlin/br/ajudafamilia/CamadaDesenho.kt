package br.ajudafamilia

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.RectF
import android.graphics.Typeface
import android.os.SystemClock
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.util.DisplayMetrics
import android.view.View
import android.view.WindowManager
import org.json.JSONObject
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

class CamadaDesenho(ctx: Context, private val familiar: String) : View(ctx) {
    private class Desenho(
        val id: String, val tipo: String, val cor: Int, val esp: Float,
        val pts: List<PointF>, val texto: String, val some: Long,
    )

    private val d = resources.displayMetrics.density
    private val desenhos = LinkedHashMap<String, Desenho>()
    private var ponteiro: PointF? = null
    private var aviso = ""
    var ouvindo = false
        set(v) { field = v; invalidate() }
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val pt = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.DEFAULT_BOLD }
    private val canto = IntArray(2)
    private var larg = 1f
    private var alt = 1f

    fun comando(t: String, j: JSONObject) {
        when (t) {
            "desenho" -> {
                val a = j.getJSONArray("pts")
                val dura = j.optDouble("dura", 0.0)
                val id = j.getString("id")
                if (id !in desenhos && desenhos.size >= 200) return
                desenhos[id] = Desenho(
                    id, j.getString("tipo"),
                    runCatching { Color.parseColor(j.optString("cor")) }.getOrDefault(Color.RED),
                    j.optDouble("esp", 6.0).toFloat().coerceIn(1f, 40f) * d,
                    List(minOf(a.length(), 2000)) { a.getJSONArray(it).run { PointF(getDouble(0).toFloat(), getDouble(1).toFloat()) } },
                    j.optString("texto").take(300),
                    if (j.optBoolean("fim") && dura > 0) SystemClock.uptimeMillis() + (dura * 1000).toLong() else 0,
                )
            }
            "desfazer" -> desenhos.keys.lastOrNull()?.let { desenhos.remove(it) }
            "limpar" -> { desenhos.clear(); aviso = "" }
            "ponteiro" -> ponteiro = if (j.has("x")) PointF(j.getDouble("x").toFloat(), j.getDouble("y").toFloat()) else null
            "aviso" -> aviso = j.optString("s").take(400)
        }
        invalidate()
    }

    private fun x(v: PointF) = v.x * larg - canto[0]
    private fun y(v: PointF) = v.y * alt - canto[1]

    @Suppress("DEPRECATION")
    override fun onDraw(c: Canvas) {
        getLocationOnScreen(canto)
        val m = DisplayMetrics()
        context.getSystemService(WindowManager::class.java).defaultDisplay.getRealMetrics(m)
        larg = m.widthPixels.toFloat()
        alt = m.heightPixels.toFloat()

        val agora = SystemClock.uptimeMillis()
        desenhos.values.removeAll { it.some in 1..agora }
        var animar = false
        for (s in desenhos.values) {
            if (s.pts.isEmpty()) continue
            val pulso = s.tipo == "destaque"
            animar = animar || pulso
            desenhar(c, s, Color.WHITE, s.esp + 4 * d, agora)
            desenhar(c, s, s.cor, s.esp, agora)
        }
        ponteiro?.let {
            p.style = Paint.Style.FILL
            p.color = 0x55E5242B; c.drawCircle(x(it), y(it), 22 * d, p)
            p.color = Color.WHITE; c.drawCircle(x(it), y(it), 9 * d, p)
            p.color = 0xFFE5242B.toInt(); c.drawCircle(x(it), y(it), 6.5f * d, p)
        }
        faixa(c)
        if (aviso.isNotBlank()) cartao(c)
        if (animar) postInvalidateOnAnimation()
        else desenhos.values.filter { it.some > 0 }.minOfOrNull { it.some }?.let { postInvalidateDelayed(it - agora + 5) }
    }

    private fun desenhar(c: Canvas, s: Desenho, cor: Int, esp: Float, agora: Long) {
        p.style = Paint.Style.STROKE
        p.strokeWidth = esp
        p.color = cor
        val a = s.pts.first()
        val b = s.pts.last()
        when (s.tipo) {
            "caneta" -> {
                val path = Path().apply { moveTo(x(a), y(a)); s.pts.forEach { lineTo(x(it), y(it)) } }
                if (s.pts.size == 1) c.drawPoint(x(a), y(a), p) else c.drawPath(path, p)
            }
            "linha" -> c.drawLine(x(a), y(a), x(b), y(b), p)
            "seta" -> {
                c.drawLine(x(a), y(a), x(b), y(b), p)
                val ang = atan2(y(b) - y(a), x(b) - x(a))
                val tam = minOf(s.esp * 4.5f, hypot(x(b) - x(a), y(b) - y(a)) * 0.6f)
                for (g in listOf(2.6f, -2.6f)) c.drawLine(x(b), y(b), x(b) + tam * cos(ang + g), y(b) + tam * sin(ang + g), p)
            }
            "circulo" -> c.drawOval(caixa(a, b), p)
            "retangulo" -> c.drawRoundRect(caixa(a, b), 10 * d, 10 * d, p)
            "destaque" -> {
                val f = (agora % 1100) / 1100f
                p.alpha = (255 * (1 - f * 0.75f)).toInt()
                c.drawCircle(x(a), y(a), (24 + 26 * f) * d, p)
                p.alpha = 255
            }
            "numero" -> {
                p.style = Paint.Style.FILL
                c.drawCircle(x(a), y(a), 18 * d + (esp - s.esp) / 2, p)
                if (cor == s.cor) {
                    pt.color = Color.WHITE; pt.style = Paint.Style.FILL
                    pt.textSize = 21 * d; pt.textAlign = Paint.Align.CENTER
                    c.drawText(s.texto, x(a), y(a) + 7.5f * d, pt)
                }
            }
            "texto" -> {
                pt.textSize = 24 * d; pt.textAlign = Paint.Align.LEFT
                val fundo = cor != s.cor || s.cor == Color.WHITE
                pt.style = if (fundo) Paint.Style.FILL_AND_STROKE else Paint.Style.FILL
                pt.strokeWidth = 5 * d
                pt.color = if (s.cor == Color.WHITE) Color.BLACK else cor
                val l = StaticLayout.Builder.obtain(s.texto, 0, s.texto.length, pt,
                    (larg - canto[0] - x(a) - 8 * d).toInt().coerceAtLeast((90 * d).toInt())).build()
                c.save(); c.translate(x(a), y(a)); l.draw(c)
                if (s.cor == Color.WHITE && cor == s.cor) { pt.style = Paint.Style.FILL; pt.color = Color.WHITE; l.draw(c) }
                c.restore()
            }
        }
    }

    private fun caixa(a: PointF, b: PointF) =
        RectF(minOf(x(a), x(b)), minOf(y(a), y(b)), maxOf(x(a), x(b)), maxOf(y(a), y(b)))

    private fun faixa(c: Canvas) {
        p.style = Paint.Style.STROKE; p.color = context.getColor(R.color.ambar); p.strokeWidth = 6 * d
        c.drawRect(-canto[0].toFloat(), -canto[1].toFloat(), larg - canto[0], alt - canto[1], p)
        pt.textSize = 13 * d; pt.style = Paint.Style.FILL; pt.textAlign = Paint.Align.CENTER
        val s = if (ouvindo) "$familiar está ajudando e ouvindo" else "$familiar está ajudando"
        val meio = larg / 2 - canto[0]
        val w = pt.measureText(s) / 2 + 14 * d
        val topo = alt - canto[1] - 27 * d
        p.style = Paint.Style.FILL
        c.drawRoundRect(meio - w, topo, meio + w, topo + 24 * d, 12 * d, 12 * d, p)
        pt.color = context.getColor(R.color.tinta)
        c.drawText(s, meio, topo + 16.5f * d, pt)
    }

    private fun cartao(c: Canvas) {
        pt.textSize = 26 * d; pt.style = Paint.Style.FILL; pt.textAlign = Paint.Align.LEFT; pt.color = Color.WHITE
        val w = larg - 72 * d
        val l = StaticLayout.Builder.obtain(aviso, 0, aviso.length, pt, w.toInt())
            .setAlignment(Layout.Alignment.ALIGN_CENTER).build()
        val x0 = 36 * d - canto[0]
        val y0 = alt * 0.10f - canto[1]
        p.style = Paint.Style.FILL; p.color = 0xF20B3F35.toInt()
        c.drawRoundRect(x0 - 16 * d, y0 - 18 * d, x0 + w + 16 * d, y0 + l.height + 18 * d, 18 * d, 18 * d, p)
        c.save(); c.translate(x0, y0); l.draw(c); c.restore()
    }
}
