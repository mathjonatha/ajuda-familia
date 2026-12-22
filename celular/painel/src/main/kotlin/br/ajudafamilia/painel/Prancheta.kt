package br.ajudafamilia.painel

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.view.MotionEvent
import android.view.View
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import kotlin.math.abs
import kotlin.math.hypot

@SuppressLint("ViewConstructor")
class Prancheta(ctx: Context, private val enviar: (JSONObject) -> Unit, private val pedirTexto: (PointF) -> Unit) : View(ctx) {
    var ferramenta = "controlar"
    var cor = "#E5242B"
    private var numero = 1
    private val pts = ArrayList<PointF>()
    private val tempos = ArrayList<Long>()
    private var id = ""
    private var ultimo = 0L
    private var distancia = 0f
    private var dois = false
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
        strokeWidth = 4 * resources.displayMetrics.density
    }

    fun recomecar() { numero = 1; limpar() }
    private fun limpar() { pts.clear(); tempos.clear(); invalidate() }

    private fun ponto(x: Float, y: Float) = PointF((x / width).coerceIn(0f, 1f), (y / height).coerceIn(0f, 1f))
    private fun par(q: PointF) = JSONArray().put(q.x.toDouble()).put(q.y.toDouble())

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        Tranca.usar()
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { limpar(); dois = false; id = UUID.randomUUID().toString(); somar(e.x, e.y, e.eventTime) }
            MotionEvent.ACTION_POINTER_DOWN -> if (e.pointerCount == 2 && ferramenta == "controlar") { dois = true; distancia = vao(e); limpar() }
            MotionEvent.ACTION_MOVE -> if (!dois) {
                repeat(e.historySize) { somar(e.getHistoricalX(it), e.getHistoricalY(it), e.getHistoricalEventTime(it)) }
                somar(e.x, e.y, e.eventTime)
                if (ferramenta in TRACOS && e.eventTime - ultimo > 60) { ultimo = e.eventTime; desenho(false) }
            }
            MotionEvent.ACTION_POINTER_UP -> if (dois && e.pointerCount == 2) {
                val fator = vao(e) / distancia.coerceAtLeast(1f)
                val c = ponto((e.getX(0) + e.getX(1)) / 2, (e.getY(0) + e.getY(1)) / 2)
                if (abs(fator - 1) > 0.15f) enviar(JSONObject().put("t", "pinca").put("x", c.x.toDouble()).put("y", c.y.toDouble()).put("fator", fator.toDouble()))
            }
            MotionEvent.ACTION_UP -> if (!dois) { somar(e.x, e.y, e.eventTime); soltar() }
            MotionEvent.ACTION_CANCEL -> limpar()
        }
        return true
    }

    private fun vao(e: MotionEvent) = hypot(e.getX(0) - e.getX(1), e.getY(0) - e.getY(1))
    private fun somar(x: Float, y: Float, t: Long) { if (pts.size < 1500) { pts += ponto(x, y); tempos += t; invalidate() } }

    private fun soltar() {
        when (ferramenta) {
            "controlar" -> {
                val a = JSONArray()
                pts.forEachIndexed { i, q -> a.put(par(q).put(tempos[i] - tempos[0])) }
                enviar(JSONObject().put("t", "gesto").put("pts", a))
            }
            "texto" -> pedirTexto(pts.last())
            "numero" -> marca("numero", pts.last(), (numero++).toString())
            "destaque" -> marca("destaque", pts.last(), "")
            else -> desenho(true)
        }
        postDelayed({ limpar() }, if (ferramenta in TRACOS) 350 else 0)
    }

    private fun desenho(fim: Boolean) {
        val a = JSONArray()
        (if (ferramenta == "caneta") pts else listOf(pts.first(), pts.last())).forEach { a.put(par(it)) }
        mandar(ferramenta, a, "", fim)
    }
    fun marca(tipo: String, onde: PointF, texto: String) = mandar(tipo, JSONArray().put(par(onde)), texto, true, UUID.randomUUID().toString())
    private fun mandar(tipo: String, a: JSONArray, texto: String, fim: Boolean, qual: String = id) =
        enviar(JSONObject().put("t", "desenho").put("id", qual).put("tipo", tipo).put("cor", cor).put("esp", 6)
            .put("pts", a).put("texto", texto).put("fim", fim).put("dura", 0))

    override fun onDraw(c: Canvas) {
        if (pts.size < 2) return
        p.color = if (ferramenta == "controlar") 0x88FFFFFF.toInt() else Color.parseColor(cor)
        val a = pts.first()
        val b = pts.last()
        fun x(q: PointF) = q.x * width
        fun y(q: PointF) = q.y * height
        when (ferramenta) {
            "controlar", "caneta" -> c.drawPath(Path().apply { moveTo(x(a), y(a)); pts.forEach { lineTo(x(it), y(it)) } }, p)
            "seta" -> c.drawLine(x(a), y(a), x(b), y(b), p)
            "circulo" -> c.drawOval(minOf(x(a), x(b)), minOf(y(a), y(b)), maxOf(x(a), x(b)), maxOf(y(a), y(b)), p)
            "retangulo" -> c.drawRect(minOf(x(a), x(b)), minOf(y(a), y(b)), maxOf(x(a), x(b)), maxOf(y(a), y(b)), p)
        }
    }

    private companion object { val TRACOS = setOf("seta", "circulo", "retangulo", "caneta") }
}
