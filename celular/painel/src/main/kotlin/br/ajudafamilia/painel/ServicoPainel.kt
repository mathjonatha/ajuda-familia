package br.ajudafamilia.painel

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.widget.Toast
import br.ajudafamilia.Atualizador
import br.ajudafamilia.Fabricante
import br.ajudafamilia.VersaoNova
import br.ajudafamilia.comum.R
import br.ajudafamilia.ui.Tela
import org.json.JSONObject
import kotlin.concurrent.thread

class ServicoPainel : Service(), Ligacao.Ouvinte {
    private val h = Handler(Looper.getMainLooper())
    private val avisos by lazy { getSystemService(NotificationManager::class.java) }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= 26) {
            avisos.createNotificationChannel(NotificationChannel("ligado", "Pronto para ajudar", NotificationManager.IMPORTANCE_MIN))
            avisos.createNotificationChannel(NotificationChannel("chamada", "Pedidos de ajuda", NotificationManager.IMPORTANCE_HIGH).apply {
                setSound(null, null)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            })
            avisos.createNotificationChannel(NotificationChannel("alertas", "Cuidados com os celulares", NotificationManager.IMPORTANCE_DEFAULT))
            avisos.deleteNotificationChannel("pedido")
        }
        avisos.cancel(PARADO)
        h.postDelayed(sumidos, 3 * 60_000)
        getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(rede)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val n = nova("ligado").setContentTitle("Painel da Família")
            .setContentText(if (faltaInicio(this) == null) "Avisa quando alguém pedir ajuda" else "Pode parar de receber pedidos. Toque para arrumar.")
            .setContentIntent(abrir(ListaActivity::class.java, null, 0)).setOngoing(true).setShowWhen(false).build()
        runCatching {
            if (Build.VERSION.SDK_INT >= 34) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) else startForeground(1, n)
        }
        if ((ligacoes.isEmpty() && familia == null) || intent?.action == RECARREGAR) carregar()
        if (ligacoes.isEmpty() && familia == null) { stopSelf(); return START_NOT_STICKY }
        agendarVigia(this, 15 * 60_000)
        return START_STICKY
    }

    override fun onTaskRemoved(i: Intent?) = agendarVigia(this, 5_000)

    private val sumidos = object : Runnable {
        override fun run() {
            ligacoes.forEach { l ->
                val fora = l.ausenteDesde > 0 && SystemClock.elapsedRealtime() - l.ausenteDesde > 2 * 60_000
                if (fora && Alertas.sumiu(this@ServicoPainel, l.aparelho.id))
                    alertar(l, Alerta("sumido", "Sem dar notícia há mais de 12 horas. Pode estar desligado ou sem internet"))
            }
            h.postDelayed(this, 10 * 60_000)
        }
    }

    private fun alertar(l: Ligacao, a: Alerta) = avisos.notify((l.aparelho.id + a.chave).hashCode(), nova("alertas")
        .setContentTitle("Celular de ${l.aparelho.nome}").setContentText(a.texto).setStyle(Notification.BigTextStyle().bigText(a.texto))
        .setContentIntent(abrir(ListaActivity::class.java, null, 0)).setAutoCancel(true).build())

    private fun carregar() {
        val d = Cofre.ler(this)
        esperando = Cofre.esperando(this)
        val antigas = ligacoes.associateBy { it.aparelho.id }.toMutableMap()
        ligacoes = d?.aparelhos.orEmpty().map { a ->
            antigas[a.id]?.takeIf { it.serve(d!!, a) }?.also { it.aparelho.nome = a.nome; antigas -= a.id }
                ?: Ligacao(d!!, a, this).also { it.conectar() }
        }
        antigas.values.forEach { it.encerrar(); Alertas.esquecer(this, it.aparelho.id); atendido(this, it.aparelho.id); ouvinte?.mudou(it) }
        val sala = d?.familia
        if (sala == null || familia?.serve(d, sala) != true) {
            familia?.encerrar()
            familia = sala?.let { Ligacao(d, it, sincronia).also(Ligacao::conectar) }
        }
        enviarNovos()
        Tela.atualizar()
    }

    private val sincronia = object : Ligacao.Ouvinte {
        override fun mudou(l: Ligacao) { enviados.clear() }
        override fun mensagem(l: Ligacao, m: JSONObject) {
            if (m.optString("t") != "lista") return
            if (Cofre.sincronizar(this@ServicoPainel, m)) carregar() else enviarNovos()
        }
    }

    private val enviados = HashSet<String>()
    private fun enviarNovos() {
        val f = familia ?: return
        Cofre.pendentes(this).forEach { a ->
            val id = a.getString("i")
            if (id !in enviados && f.enviar("adicionar", "a" to a)) enviados += id
        }
        Cofre.senhaPendente(this)?.let { if (it !in enviados && f.enviar("senha", "c" to it)) enviados += it }
    }

    override fun onDestroy() {
        h.removeCallbacksAndMessages(null)
        runCatching { getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(rede) }
        (ligacoes + listOfNotNull(familia)).forEach { it.encerrar() }
        ligacoes = emptyList()
        familia = null
        super.onDestroy()
    }

    private val rede = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(n: Network) { h.post { (ligacoes + listOfNotNull(familia)).forEach { it.reanimar() } } }
    }

    override fun mudou(l: Ligacao) {
        if (l.estado != null && l.aparelho.id in esperando) {
            Cofre.chegou(this, l.aparelho.id)
            esperando = esperando - l.aparelho.id
        }
        Tela.atualizar()
        ouvinte?.mudou(l)
    }

    override fun mensagem(l: Ligacao, m: JSONObject) {
        if (m.optString("t") == "atualizacao") Toast.makeText(this, when (m.optString("fase")) {
            "instalando" -> "O celular baixou a versão nova e está instalando."
            "confirmar" -> "O celular está esperando uma confirmação. Peça para tocarem em Atualizar."
            else -> "A atualização falhou: ${m.optString("msg")}"
        }, Toast.LENGTH_LONG).show()
        if (m.optString("t") == "estado") {
            val (novos, foram) = Alertas.conferir(this, l.aparelho.id, m)
            novos.forEach { alertar(l, it) }
            foram.forEach { avisos.cancel((l.aparelho.id + it).hashCode()) }
        }
        if (m.optString("t") == "historico") aoHistorico?.invoke(l, m)
        if (m.optString("t") == "ajuda") {
            val id = l.aparelho.id
            val quando = m.optLong("quando", System.currentTimeMillis())
            l.enviar("recebi", "quando" to quando)
            if (recusados[id] == quando) l.enviar("recusar", "quando" to quando)
            else if (pedidos.put(id, quando) != quando) { avisar(l, quando); Tela.atualizar() }
        }
        if (m.optString("t") == "atendido") { atendido(this, l.aparelho.id); Tela.atualizar() }
        ouvinte?.mensagem(l, m)
    }

    private fun avisar(l: Ligacao, quando: Long) {
        val id = l.aparelho.id
        val tela = Intent(this, PedidoActivity::class.java).putExtra("id", id).putExtra("quando", quando)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_USER_ACTION)
        val cheia = PendingIntent.getActivity(this, id.hashCode() + 1, tela, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val nao = PendingIntent.getBroadcast(this, id.hashCode(), Intent(this, RecusarReceiver::class.java).putExtra("id", id),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = nova("chamada").setContentTitle("${l.aparelho.nome} precisa de ajuda").setContentText("Toque para ajudar")
            .setContentIntent(cheia).setOngoing(true).setCategory(Notification.CATEGORY_CALL)
            .setVisibility(Notification.VISIBILITY_PUBLIC).setFullScreenIntent(cheia, true)
            .addAction(Notification.Action.Builder(null, "AGORA NÃO", nao).build())
            .addAction(Notification.Action.Builder(null, "AJUDAR", abrir(AjudaActivity::class.java, id, id.hashCode())).build())
        @Suppress("DEPRECATION")
        if (Build.VERSION.SDK_INT < 26) n.setPriority(Notification.PRIORITY_MAX)
        Chamada.tocar(this)
        faixas[id] = n.setOnlyAlertOnce(true).build()
        faixa(this, id, mostrar = true)
        if (Settings.canDrawOverlays(this)) runCatching { startActivity(tela) }
    }

    @Suppress("DEPRECATION")
    private fun nova(canal: String) = (if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, canal) else Notification.Builder(this))
        .setSmallIcon(R.drawable.ic_aviso).setColor(getColor(R.color.verde))

    private fun abrir(tela: Class<*>, id: String?, codigo: Int) = PendingIntent.getActivity(this, codigo,
        Intent(this, tela).putExtra("id", id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    companion object {
        const val RECARREGAR = "recarregar"
        var ligacoes = emptyList<Ligacao>()
            private set
        private var familia: Ligacao? = null
        val pedidos = HashMap<String, Long>()
        private val recusados = HashMap<String, Long>()
        var aoHistorico: ((Ligacao, JSONObject) -> Unit)? = null
        const val PARADO = 2

        fun remover(id: String) = familia?.enviar("remover", "i" to id) ?: false
        var esperando = emptySet<String>()
            private set
        var ouvinte: Ligacao.Ouvinte? = null

        var versoes = emptyMap<String, VersaoNova>()
            private set

        fun verVersoes(ctx: Context) {
            val d = Cofre.ler(ctx) ?: return
            thread {
                runCatching { Atualizador.consultar(d.servidor, d.token) }.onSuccess { versoes = it; Tela.atualizar() }
            }
        }

        fun avisoFixo(ctx: Context) = Build.VERSION.SDK_INT >= 26 &&
            ctx.getSystemService(NotificationManager::class.java).run {
                areNotificationsEnabled() && (getNotificationChannel("ligado")?.importance ?: 0) != NotificationManager.IMPORTANCE_NONE
            }

        private val faixas = HashMap<String, Notification>()

        fun faixa(ctx: Context, id: String, mostrar: Boolean) {
            val gerente = ctx.getSystemService(NotificationManager::class.java)
            val n = faixas[id]
            if (mostrar && n != null && id in pedidos) gerente.notify(id.hashCode(), n) else gerente.cancel(id.hashCode())
        }

        fun atendido(ctx: Context, id: String) {
            if (pedidos.remove(id) != null && pedidos.isEmpty()) Chamada.parar()
            faixas -= id
            PedidoActivity.fechar(id)
            ctx.getSystemService(NotificationManager::class.java).cancel(id.hashCode())
        }

        fun recusar(ctx: Context, id: String) {
            pedidos[id]?.let { quando ->
                recusados[id] = quando
                ligacoes.firstOrNull { it.aparelho.id == id }?.enviar("recusar", "quando" to quando)
            }
            atendido(ctx, id)
        }

        fun agendarVigia(ctx: Context, em: Long) = ctx.getSystemService(AlarmManager::class.java).setAndAllowWhileIdle(
            AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + em,
            PendingIntent.getBroadcast(ctx, 3, Intent(ctx, InicioReceiver::class.java), PendingIntent.FLAG_IMMUTABLE))

        private fun avisarParado(ctx: Context) {
            val g = ctx.getSystemService(NotificationManager::class.java)
            @Suppress("DEPRECATION")
            val n = if (Build.VERSION.SDK_INT >= 26) {
                g.createNotificationChannel(NotificationChannel("alertas", "Cuidados com os celulares", NotificationManager.IMPORTANCE_DEFAULT))
                Notification.Builder(ctx, "alertas")
            } else Notification.Builder(ctx)
            g.notify(PARADO, n.setSmallIcon(R.drawable.ic_aviso).setColor(ctx.getColor(R.color.vermelho))
                .setContentTitle("O Painel parou de receber pedidos").setContentText("Toque para voltar a receber.").setAutoCancel(true)
                .setContentIntent(PendingIntent.getActivity(ctx, 0, Intent(ctx, ListaActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)).build())
        }

        fun iniciar(ctx: Context, acao: String? = null) {
            if (acao == null && ligacoes.isNotEmpty()) return
            if (Cofre.ler(ctx) == null) return
            val i = Intent(ctx, ServicoPainel::class.java).setAction(acao)
            runCatching { if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i) }
                .onFailure { avisarParado(ctx) }
        }
        fun faltaInicio(ctx: Context) = Fabricante.faltaInicio(ctx, telas(ctx).getBoolean("inicio", false))
        fun telaInicioAberta(ctx: Context) = telas(ctx).edit().putBoolean("inicio", true).apply()
        private fun telas(ctx: Context) = ctx.getSharedPreferences("telas", Context.MODE_PRIVATE)

        fun parar(ctx: Context) {
            ctx.getSystemService(AlarmManager::class.java).cancel(
                PendingIntent.getBroadcast(ctx, 3, Intent(ctx, InicioReceiver::class.java), PendingIntent.FLAG_IMMUTABLE))
            ctx.stopService(Intent(ctx, ServicoPainel::class.java))
        }
    }
}

class RecusarReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, i: Intent) = ServicoPainel.recusar(ctx, i.getStringExtra("id").orEmpty())
}

class InicioReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, i: Intent) {
        ServicoPainel.iniciar(ctx)
        if (Cofre.ler(ctx) != null) ServicoPainel.agendarVigia(ctx, 15 * 60_000)
    }
}
