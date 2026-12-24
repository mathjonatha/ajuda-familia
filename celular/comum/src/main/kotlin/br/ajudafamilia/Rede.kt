package br.ajudafamilia

import okhttp3.OkHttpClient
import java.net.InetAddress
import java.net.Socket
import java.util.concurrent.TimeUnit
import javax.net.SocketFactory

object Rede {
    fun cliente(): OkHttpClient = OkHttpClient.Builder()
        .socketFactory(SemEspera)
        .pingInterval(50, TimeUnit.SECONDS)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.SECONDS)
        .build()

    private object SemEspera : SocketFactory() {
        private val base = getDefault()
        private fun Socket.pronto() = apply { tcpNoDelay = true }
        override fun createSocket(): Socket = base.createSocket().pronto()
        override fun createSocket(host: String?, porta: Int): Socket = base.createSocket(host, porta).pronto()
        override fun createSocket(host: String?, porta: Int, daqui: InetAddress?, portaDaqui: Int): Socket = base.createSocket(host, porta, daqui, portaDaqui).pronto()
        override fun createSocket(host: InetAddress?, porta: Int): Socket = base.createSocket(host, porta).pronto()
        override fun createSocket(host: InetAddress?, porta: Int, daqui: InetAddress?, portaDaqui: Int): Socket = base.createSocket(host, porta, daqui, portaDaqui).pronto()
    }
}
