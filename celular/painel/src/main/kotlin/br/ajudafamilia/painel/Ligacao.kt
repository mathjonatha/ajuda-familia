package br.ajudafamilia.painel

import android.os.Handler
import android.os.Looper
import br.ajudafamilia.Cripto
import br.ajudafamilia.Quadro
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString
import org.json.JSONObject
import java.nio.ByteBuffer
import java.util.concurrent.TimeUnit

class Ligacao(private val dados: Dados, val aparelho: Aparelho, private val ouvinte: Ouvinte) {
    interface Ouvinte {
        fun mudou(l: Ligacao)
        fun mensagem(l: Ligacao, m: JSONObject)
    }

    private val h = Handler(Looper.getMainLooper())
    private var ws: WebSocket? = null
    @Volatile private var cripto: Cripto? = null
    private var falhas = 0
    private var encerrada = false

    var estado: JSONObject? = null
        private set
    var problema = "Conectando…"
        private set
    @Volatile var aoQuadro: ((ByteArray) -> Unit)? = null

    fun conectar() {
        h.removeCallbacksAndMessages(null)
        if (encerrada || ws != null) return
        val pedido = runCatching {
            Request.Builder().url("${dados.servidor}/ws/painel/${aparelho.id}").header("Authorization", "Bearer ${dados.token}").build()
        }.getOrElse { problema = "Endereço inválido"; return }
        ws = HTTP.newWebSocket(pedido, Rede())
    }

    fun serve(d: Dados, a: Aparelho) = !encerrada && d.servidor == dados.servidor && d.token == dados.token &&
        d.familiar == dados.familiar && a.id == aparelho.id && a.chave.contentEquals(aparelho.chave)

    fun encerrar() {
        encerrada = true
        estado = null
        problema = "Este celular foi removido no computador"
        h.removeCallbacksAndMessages(null)
        ws?.close(1000, null)
        ws = null
    }

    fun reanimar() { falhas = 0; if (ws == null) conectar() else if (estado == null) { ws?.cancel(); ws = null; conectar() } }

    fun enviar(j: JSONObject): Boolean {
        val c = cripto ?: return false
        return synchronized(c) {
            c.cifrar(byteArrayOf('J'.code.toByte()) + j.toString().toByteArray())?.let { ws?.send(it.toByteString()) } ?: false
        }
    }
    fun enviar(t: String, vararg campos: Pair<String, Any>) =
        enviar(JSONObject().put("t", t).apply { campos.forEach { put(it.first, it.second) } })

    private inner class Rede : WebSocketListener() {
        override fun onMessage(webSocket: WebSocket, text: String) {
            val par = runCatching { JSONObject(text).getBoolean("par") }.getOrNull() ?: return
            cripto = if (par) Cripto(aparelho.chave, souPainel = true).also { webSocket.send(it.ola().toByteString()) } else null
            naVez(webSocket) { falhas = 0; estado = null; problema = if (par) "Conectando…" else "Sem conexão"; ouvinte.mudou(this@Ligacao) }
        }

        override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
            val c = cripto ?: return
            val m = bytes.toByteArray()
            if (m.isEmpty()) return
            if (m[0] == Cripto.OLA) { if (c.receberOla(m)) enviar("ola", "nome" to dados.familiar); return }
            val claro = c.decifrar(m) ?: return
            when (claro.firstOrNull()?.toInt()?.toChar()) {
                'J' -> {
                    val j = runCatching { JSONObject(String(claro, 1, claro.size - 1)) }.getOrNull() ?: return
                    naVez(webSocket) {
                        if (j.optString("t") == "estado") { estado = j; ouvinte.mudou(this@Ligacao) }
                        ouvinte.mensagem(this@Ligacao, j)
                    }
                }
                Quadro.VIDEO, Quadro.FOTO -> if (claro.size > Quadro.TAMANHO) {
                    if (claro[0].toInt().toChar() == Quadro.VIDEO) enviar("ack", "seq" to ByteBuffer.wrap(claro).getInt(2))
                    aoQuadro?.invoke(claro)
                }
                else -> {}
            }
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null); caiu(webSocket, "Conexão perdida") }
        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) =
            caiu(webSocket, if (response?.code == 401) "Senha recusada: leia o código do computador de novo" else "Sem internet ou servidor fora do ar")

        private fun naVez(w: WebSocket, f: () -> Unit) { h.post { if (w === ws) f() } }
        private fun caiu(w: WebSocket, motivo: String) = naVez(w) {
            ws = null; cripto = null; estado = null; problema = motivo
            ouvinte.mudou(this@Ligacao)
            h.postDelayed({ conectar() }, minOf(60_000L, 2000L shl minOf(falhas++, 5)))
        }
    }

    private companion object {
        val HTTP = OkHttpClient.Builder().pingInterval(50, TimeUnit.SECONDS).readTimeout(0, TimeUnit.SECONDS).build()
    }
}
