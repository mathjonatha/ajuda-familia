package br.ajudafamilia

import android.Manifest
import android.app.Activity
import android.app.AlarmManager
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.Ringtone
import android.media.RingtoneManager
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.BatteryManager
import android.os.Binder
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.StatFs
import android.os.SystemClock
import android.provider.Settings
import android.util.Base64
import android.util.Log
import android.widget.Toast
import br.ajudafamilia.ui.Tela
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString
import org.json.JSONArray
import org.json.JSONObject
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.thread

class ServicoConexao : Service() {
    private val h = Handler(Looper.getMainLooper())
    private val http = Rede.cliente()
    lateinit var cfg: Config
        private set

    private var ws: WebSocket? = null
    private val sessoes = ConcurrentHashMap<Int, Cripto>()
    private val nomes = HashMap<Int, String>()
    private val ondes = HashMap<Int, String>()
    @Volatile private var ativo = 0
    private var tentativas = 0
    private var transmissor: Transmissor? = null
    private var projecao: MediaProjection? = null
    private var qualidade = Qualidade(1280, 1_800_000)
    private var modo = "parado"
    private var despertador: PowerManager.WakeLock? = null
    private var toque: Ringtone? = null

    var conectado = false
        private set
    private val chegou = LinkedHashSet<String>()
    val chegouEm: List<String> get() = chegou.toList()
    private var semServidorDesde = SystemClock.elapsedRealtime()
    val demorando get() = !conectado && SystemClock.elapsedRealtime() - semServidorDesde > 20_000
    val ajudando get() = modo != "parado"
    val ajudante get() = nomes[ativo] ?: cfg.familiar
    private var avisouParada = false
    private val paradaMin by lazy { resources.getInteger(R.integer.parada_min) }
    private lateinit var historico: Historico
    private lateinit var apps: AppsNovos
    @Volatile private var conversa: Conversa? = null
    private var vozPedida: JSONObject? = null
    val conversando get() = conversa != null

    override fun onBind(intent: Intent?): IBinder = Binder()

    override fun onCreate() {
        super.onCreate()
        instancia = this
        cfg = Config(this)
        historico = Historico(this)
        apps = AppsNovos(this)
        Atualizador.aoAvisar = ::avisarAtualizacao
        Atualizador.abridor = { ServicoAcesso.instancia }
        if (Build.VERSION.SDK_INT >= 26) getSystemService(NotificationManager::class.java).createNotificationChannels(listOf(
            NotificationChannel(CANAL_PRONTO, "Pronto para ajudar", NotificationManager.IMPORTANCE_LOW),
            NotificationChannel(CANAL_AJUDA, "Ajuda em andamento", NotificationManager.IMPORTANCE_HIGH),
            NotificationChannel(CANAL_CUIDADO, "Cuidado com golpes", NotificationManager.IMPORTANCE_HIGH),
        ))
        registerReceiver(aoInstalar, IntentFilter(Intent.ACTION_PACKAGE_ADDED).apply {
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addDataScheme("package")
        })
        getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(rede)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        runCatching { primeiroPlano(false) }.onFailure { Log.w(TAG, "primeiro plano", it) }
        executar(intent?.action)
        if (ServicoAcesso.instancia == null && cfg.pareado && cfg.permitida) return START_STICKY
        ajustarAviso()
        stopSelf()
        return START_NOT_STICKY
    }

    fun executar(acao: String?) {
        when (acao) {
            ENCERRAR -> pararTransmissao("O celular encerrou a ajuda")
            RECONECTAR -> desconectar()
            PEDIR -> pedirAjuda()
            CANCELAR -> { cfg.pedidoEm = 0; chegou.clear(); enviarTodos(JSONObject().put("t", "atendido")); Tela.atualizar() }
            CALAR -> pararConversa("A conversa foi desligada no celular")
        }
        if (!cfg.pareado || !cfg.permitida) {
            pararTransmissao("A ajuda foi desligada no celular")
            desconectar()
            getSystemService(AlarmManager::class.java).cancel(vigia())
            return
        }
        ServicoAcesso.religarSePreciso(this)
        agendarVigia()
        conferirApps()
        if (ws == null) conectar()
    }

    fun ajustarAviso(captura: Boolean = false) {
        if (ajudando || ServicoAcesso.instancia == null) primeiroPlano(captura)
        else stopForeground(STOP_FOREGROUND_REMOVE)
    }

    override fun onDestroy() {
        runCatching { getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(rede) }
        runCatching { unregisterReceiver(aoInstalar) }
        h.removeCallbacksAndMessages(null)
        pararTransmissao(null)
        desconectar()
        instancia = null
        super.onDestroy()
    }

    private val rede = object : ConnectivityManager.NetworkCallback() {
        private var atual: Network? = null
        override fun onAvailable(n: Network) { h.post { entrou(n) } }
        private fun entrou(n: Network) {
            val trocou = atual != null && atual != n
            atual = n
            tentativas = 0
            if (trocou) desconectar()
            if (ws == null) conectar()
        }
        override fun onLost(n: Network) { h.post { if (atual == n) { atual = null; desconectar() } } }
    }

    private fun conectar() {
        h.removeCallbacks(reconexao)
        if (!cfg.pareado || !cfg.permitida || ws != null) return
        val pedido = runCatching {
            Request.Builder().url("${cfg.servidor}/ws/aparelho/${cfg.id}")
                .header("Authorization", "Bearer ${cfg.token}").build()
        }.getOrElse { Log.e(TAG, "endereço inválido", it); return }
        ws = http.newWebSocket(pedido, Ouvinte())
    }

    private val reconexao = Runnable { conectar() }

    private fun desconectar() {
        val antigo = ws ?: return
        ws = null
        antigo.cancel()
        aoCair()
    }

    private fun aoCair() {
        if (conectado) semServidorDesde = SystemClock.elapsedRealtime()
        conectado = false
        sessoes.clear()
        h.removeCallbacks(redesenhar)
        h.postDelayed(redesenhar, 21_000)
        pararTransmissao(null)
        Tela.atualizar()
    }

    private val redesenhar = Runnable { Tela.atualizar() }

    fun temInternet(): Boolean {
        val cm = getSystemService(ConnectivityManager::class.java)
        return cm.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
    }

    private inner class Ouvinte : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            h.post { if (webSocket === ws) { conectado = true; tentativas = 0; Tela.atualizar() } }
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            val j = runCatching { JSONObject(text) }.getOrNull() ?: return
            val n = j.optInt("n")
            if (j.optBoolean("par")) {
                val c = Cripto(cfg.chave)
                sessoes[n] = c
                webSocket.send(endereco(n, c.ola()))
            } else sessoes.remove(n)
            h.post { if (webSocket === ws && ativo == n) pararTransmissao(null) }
        }

        override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
            if (bytes.size < 5) return
            val n = bytes.asByteBuffer().int
            val c = sessoes[n] ?: return
            val m = bytes.substring(4).toByteArray()
            if (m[0] == Cripto.OLA) { c.receberOla(m); return }
            val claro = c.decifrar(m) ?: return
            if (claro.isEmpty()) return
            if (claro[0] == Quadro.VOZ.code.toByte()) { if (n == ativo) conversa?.receber(claro); return }
            if (claro[0] != 'J'.code.toByte()) return
            val json = runCatching { JSONObject(String(claro, 1, claro.size - 1)) }.getOrNull() ?: return
            if (json.optString("t") == "ack") { if (n == ativo) transmissor?.confirmar(json.optInt("seq")); return }
            h.post {
                if (webSocket === ws) runCatching { comando(n, json) }.onFailure {
                    Log.e(TAG, "comando ${json.optString("t")}", it)
                    enviar(n, JSONObject().put("t", "erro").put("msg", it.message ?: "Falha no celular"))
                }
            }
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null); caiu(webSocket) }
        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            Log.w(TAG, "conexão: ${t.message} ${response?.code ?: ""}")
            caiu(webSocket)
        }

        private fun caiu(w: WebSocket) = h.post {
            if (w !== ws) return@post
            ws = null
            aoCair()
            val espera = minOf(60_000L, 2000L shl minOf(tentativas++, 5))
            h.removeCallbacks(reconexao)
            h.postDelayed(reconexao, espera)
        }
    }

    private val instalacaoParada = Runnable { avisarAtualizacao("confirmar", "") }

    private fun avisarAtualizacao(fase: String, msg: String) {
        h.removeCallbacks(instalacaoParada)
        if (fase == "instalando") h.postDelayed(instalacaoParada, 15_000)
        enviarTodos(JSONObject().put("t", "atualizacao").put("fase", fase).put("msg", msg))
    }

    private fun endereco(n: Int, m: ByteArray) = ByteBuffer.allocate(4 + m.size).putInt(n).put(m).array().toByteString()

    private fun enviarBytes(n: Int, claro: ByteArray): Boolean {
        val c = sessoes[n] ?: return false
        return synchronized(c) { c.cifrar(claro)?.let { ws?.send(endereco(n, it)) } ?: false }
    }

    private fun enviar(n: Int, j: JSONObject) = enviarBytes(n, byteArrayOf('J'.code.toByte()) + j.toString().toByteArray())

    private fun enviarTodos(j: JSONObject) = sessoes.keys.map { enviar(it, j) }.any { it }

    private fun comando(n: Int, j: JSONObject) {
        val acesso = ServicoAcesso.instancia
        val t = j.getString("t")
        if (ajudando && n == ativo && t !in SEM_USO) usou()
        when (t) {
            "ola" -> {
                val onde = j.optString("onde").takeIf { it in setOf("computador", "celular", "tablet") }
                if (onde != null) ondes[n] = onde else ondes.remove(n)
                j.optString("nome").trim().take(40).takeIf { it.isNotEmpty() }?.let { nome ->
                    nomes[n] = nome
                    if ((onde == null || onde == "computador") && nome != cfg.familiar) { cfg.familiar = nome; Tela.atualizar() }
                }
                enviarEstado(n)
                enviarPedido(n)
            }
            "recebi" -> if (cfg.pedidoEm > 0 && j.optLong("quando") == cfg.pedidoEm) {
                val primeiro = chegou.isEmpty()
                if (chegou.add("${ondes[n] ?: "aparelho"} de ${nomes[n] ?: cfg.familiar}")) Tela.atualizar()
                if (primeiro) dizer("O aviso chegou no ${chegou.first()}.")
            }
            "recusar" -> if (cfg.pedidoEm > 0 && j.optLong("quando") == cfg.pedidoEm) {
                val nome = nomes[n] ?: cfg.familiar
                cfg.recusou(nome)
                chegou.removeAll { it.endsWith(" de $nome") }
                nomes.filterValues { it == nome }.keys.forEach { enviar(it, JSONObject().put("t", "atendido")) }
                dizer("$nome não pode agora. Se tiver pressa, telefone.")
                Tela.atualizar()
            }
            "visto" -> if (n == ativo) acesso?.fotoVista(j.optInt("seq"))
            "voz" -> if (n == ativo && ajudando) { if (j.optBoolean("on")) iniciarConversa(j) else pararConversa(null) }
            "continuar" -> {}
            "historico" -> enviar(n, JSONObject().put("t", "historico").put("lista", JSONArray(historico.lista())))
            "app_ok" -> { apps.confiar(j.getString("pkg")); avisos().cancel(j.getString("pkg").hashCode()); enviarEstado() }
            "app_tirar" -> (acesso ?: this).startActivity(
                Intent(Intent.ACTION_DELETE, Uri.fromParts("package", j.getString("pkg"), null)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            "iniciar" -> {
                qualidade = Qualidade(
                    j.optInt("lado", 1280).coerceIn(480, 1920),
                    j.optInt("bits", 1_800_000).coerceIn(150_000, 8_000_000),
                )
                if (ajudando && ativo != n) pararTransmissao("A ajuda continua em outro aparelho")
                ativo = n
                if (!ajudando) historico.comecou(ajudante, cfg.pedidoEm)
                usou()
                cfg.pedidoEm = 0
                chegou.clear()
                enviarTodos(JSONObject().put("t", "atendido"))
                iniciarTransmissao()
            }
            "parar" -> if (n == ativo) pararTransmissao("Ajuda encerrada")
            "quadro_chave" -> if (n == ativo) transmissor?.quadroChave()
            "estado" -> enviarEstado(n)
            "atualizar" -> Atualizador.atualizar(applicationContext, cfg.servidor, cfg.token, "app")
            "volume" -> {
                val am = getSystemService(AudioManager::class.java)
                val fluxo = if (j.optString("tipo") == "toque") AudioManager.STREAM_RING else AudioManager.STREAM_MUSIC
                am.setStreamVolume(fluxo, am.getStreamMaxVolume(fluxo) * j.getInt("pct").coerceIn(0, 100) / 100, AudioManager.FLAG_SHOW_UI)
            }
            "tocar" -> tocar(j.getBoolean("on"))
            "apps" -> listarApps(n)
            "abrir" -> {
                val i = packageManager.getLaunchIntentForPackage(j.getString("pkg")) ?: error("App não encontrado")
                (acesso ?: this).startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            "ajustes" -> {
                val acao = when (j.getString("qual")) {
                    "wifi" -> Settings.ACTION_WIFI_SETTINGS
                    "som" -> Settings.ACTION_SOUND_SETTINGS
                    "tela" -> Settings.ACTION_DISPLAY_SETTINGS
                    "armazenamento" -> Settings.ACTION_INTERNAL_STORAGE_SETTINGS
                    "apps" -> Settings.ACTION_APPLICATION_SETTINGS
                    else -> Settings.ACTION_SETTINGS
                }
                (acesso ?: this).startActivity(Intent(acao).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            else -> {
                if (!ajudando || n != ativo) return
                (acesso ?: error("A acessibilidade está desligada no celular")).comando(t, j)
            }
        }
    }

    private fun pedirAjuda() {
        cfg.pedidoEm = System.currentTimeMillis()
        chegou.clear()
        val foi = sessoes.keys.map(::enviarPedido).any { it }
        dizer(if (foi) "Pedindo ajuda…" else "O pedido está guardado e vai sozinho quando a família se conectar. Se tiver pressa, telefone.")
        h.removeCallbacks(conferirPedido)
        h.postDelayed(conferirPedido, 10_000)
        Tela.atualizar()
    }

    private val conferirPedido = Runnable {
        if (cfg.pedidoEm > 0 && chegou.isEmpty() && cfg.recusaram.isEmpty() && sessoes.isNotEmpty() && !ajudando) { desconectar(); conectar() }
    }

    private fun enviarPedido(n: Int): Boolean {
        val quando = cfg.pedidoEm
        if (quando == 0L || nomes[n] in cfg.recusaram) { enviar(n, JSONObject().put("t", "atendido")); return false }
        return enviar(n, JSONObject().put("t", "ajuda").put("quando", quando))
    }

    private fun dizer(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    fun enviarEstado(para: Int? = null) {
        val bat = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val nivel = (bat?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1) * 100 /
            (bat?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100)
        val cm = getSystemService(ConnectivityManager::class.java)
        val cap = cm.getNetworkCapabilities(cm.activeNetwork)
        val disco = StatFs(Environment.getDataDirectory().path)
        val estado = JSONObject()
            .put("t", "estado")
            .put("modelo", "${Build.MANUFACTURER} ${Build.MODEL}")
            .put("android", Build.VERSION.RELEASE)
            .put("versao", @Suppress("DEPRECATION") packageManager.getPackageInfo(packageName, 0).versionCode)
            .put("bateria", nivel)
            .put("carregando", (bat?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0)
            .put("rede", when {
                cap == null -> "sem rede"
                cap.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
                cap.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Dados móveis"
                else -> "Outra"
            })
            .put("livre_gb", disco.availableBytes / 1_000_000_000.0)
            .put("bloqueado", getSystemService(KeyguardManager::class.java).isKeyguardLocked)
            .put("acessibilidade", ServicoAcesso.instancia != null)
            .put("captura_direta", Permissoes.capturaDireta(this))
            .put("modo", modo)
            .put("nivel", 2)
            .put("faltam", JSONArray(Permissoes.passos(this).filter { !it.ok }.map { it.nome }))
            .put("apps", apps.avisos())
        if (para != null) enviar(para, estado) else enviarTodos(estado)
        h.removeCallbacks(estadoPeriodico)
        h.postDelayed(estadoPeriodico, 60_000)
    }
    private val estadoPeriodico = Runnable { if (sessoes.isNotEmpty()) enviarEstado() }

    private fun listarApps(n: Int) {
        val pm = packageManager
        val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val lista = pm.queryIntentActivities(i, 0)
            .map { it.activityInfo.packageName to it.loadLabel(pm).toString() }
            .distinctBy { it.first }.sortedBy { it.second.lowercase() }
        val a = JSONArray()
        lista.forEach { a.put(JSONObject().put("pkg", it.first).put("nome", it.second)) }
        enviar(n, JSONObject().put("t", "apps").put("lista", a))
    }

    private fun tocar(ligar: Boolean) {
        h.removeCallbacks(pararToque)
        toque?.stop()
        toque = null
        if (!ligar) return
        toque = RingtoneManager.getRingtone(this, RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE))?.apply {
            audioAttributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build()
            if (Build.VERSION.SDK_INT >= 28) isLooping = true
            play()
        }
        h.postDelayed(pararToque, 30_000)
    }
    private val pararToque = Runnable { tocar(false) }

    private fun iniciarTransmissao() {
        limparTransmissao()
        @Suppress("DEPRECATION")
        getSystemService(PowerManager::class.java).newWakeLock(
            PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP, "ajuda:acordar",
        ).acquire(5000)
        despertador = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ajuda:sessao").apply { acquire(4 * 3600_000L) }
        ServicoAcesso.instancia?.mostrarCamada(ajudante)
        mudarModo("fotos")
        runCatching { ajustarAviso() }.onFailure { Log.w(TAG, "aviso da ajuda", it) }
        ServicoAcesso.instancia?.iniciarFotos(qualidade.lado, ativo in ondes, ::enviarQuadro)
        pedirCaptura()
    }

    fun tentarVideo() {
        val agora = SystemClock.elapsedRealtime()
        if (modo != "fotos" || !Permissoes.capturaDireta(this) || agora - ultimaTentativa < 5000) return
        ultimaTentativa = agora
        pedirCaptura()
    }
    private var ultimaTentativa = 0L

    private fun pedirCaptura() {
        consentimento?.let { capturaRespondida(Activity.RESULT_OK, it); return }
        val ctx: Context = ServicoAcesso.instancia ?: this
        runCatching {
            ctx.startActivity(Intent(this, PedirCapturaActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION))
        }.onFailure { Log.w(TAG, "pedido de captura", it) }
    }

    private fun enviarQuadro(b: ByteArray) { enviarBytes(ativo, b) }

    fun capturaRespondida(codigo: Int, dados: Intent?) {
        if (!ajudando) return
        if (codigo != Activity.RESULT_OK || dados == null) {
            if (ServicoAcesso.instancia == null) pararTransmissao("A captura da tela foi recusada no celular")
            return
        }
        runCatching {
            ajustarAviso(captura = true)
            val p = getSystemService(MediaProjectionManager::class.java).getMediaProjection(codigo, dados.clone() as Intent)
                ?: error("sem projeção")
            projecao = p
            p.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() { if (projecao === p) aoPerderVideo("sistema") }
            }, h)
            transmissor = Transmissor(this, p, qualidade, ::enviarQuadro) { m -> h.post { if (projecao === p) aoPerderVideo(m) } }
                .also { it.iniciar(); if (conversando) it.conversa(true) }
            ServicoAcesso.instancia?.pararFotos()
            mudarModo("video")
        }.onFailure { consentimento = null; aoPerderVideo(it.message ?: "falha") }
    }

    private fun aoPerderVideo(motivo: String) {
        Log.w(TAG, "vídeo interrompido: $motivo")
        projecao = null
        transmissor?.parar()
        transmissor = null
        if (!ajudando) return
        val acesso = ServicoAcesso.instancia
        if (acesso == null) { pararTransmissao("O Android interrompeu a captura"); return }
        mudarModo("fotos")
        acesso.iniciarFotos(qualidade.lado, ativo in ondes, ::enviarQuadro)
        h.removeCallbacks(voltarVideo)
        h.postDelayed(voltarVideo, 3000)
    }

    private val voltarVideo = object : Runnable {
        override fun run() {
            if (modo != "fotos") return
            if (getSystemService(KeyguardManager::class.java).isKeyguardLocked) h.postDelayed(this, 2000)
            else if (Permissoes.capturaDireta(this@ServicoConexao)) pedirCaptura()
        }
    }

    private fun limparTransmissao() {
        h.removeCallbacks(voltarVideo)
        projecao = null
        transmissor?.parar()
        transmissor = null
        ServicoAcesso.instancia?.pararFotos()
        despertador?.let { if (it.isHeld) it.release() }
        despertador = null
    }

    fun pararTransmissao(motivo: String?) {
        if (!ajudando) return
        h.removeCallbacks(conferirUso)
        pararConversa(null)
        historico.terminou()
        limparTransmissao()
        ServicoAcesso.instancia?.esconderCamada()
        mudarModo("parado", motivo)
        runCatching { ajustarAviso() }
    }

    private fun mudarModo(novo: String, motivo: String? = null) {
        modo = novo
        enviar(ativo, JSONObject().put("t", "transmissao").put("modo", novo).put("motivo", motivo ?: ""))
        Tela.atualizar()
    }

    private fun usou() {
        avisouParada = false
        h.removeCallbacks(conferirUso)
        h.postDelayed(conferirUso, (paradaMin - 1) * 60_000L)
    }

    private val conferirUso = object : Runnable {
        override fun run() {
            if (!ajudando) return
            if (conversando) { usou(); return }
            if (avisouParada) { pararTransmissao("A ajuda encerrou depois de $paradaMin minutos sem uso"); return }
            avisouParada = true
            enviar(ativo, JSONObject().put("t", "parada_em").put("seg", 60))
            h.postDelayed(this, 60_000)
        }
    }

    private fun iniciarConversa(j: JSONObject) {
        pararConversa(null)
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            vozPedida = j
            enviar(ativo, JSONObject().put("t", "voz").put("fase", "permissao"))
            (ServicoAcesso.instancia ?: this).startActivity(Intent(this, PedirMicrofoneActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        }
        val minha = ChaveVoz()
        val cifra = minha.combinar(Base64.decode(j.getString("pub"), Base64.DEFAULT), cfg.chave, souPainel = false) ?: error("A conversa não pôde ser protegida")
        val n = ativo
        val c = Conversa(this, cifra, enviar = { som ->
            if ((ws?.queueSize() ?: 0) < 64_000) enviarBytes(n, som)
        }, aoParar = ::pararConversa)
        conversa = c
        runCatching { ajustarAviso() }.onFailure { Log.w(TAG, "aviso da conversa", it) }
        runCatching { c.iniciar() }.onFailure {
            Log.w(TAG, "conversa", it)
            pararConversa(it.message ?: "O microfone não abriu")
            return
        }
        enviar(n, JSONObject().put("t", "voz").put("fase", "ligada").put("pub", Base64.encodeToString(minha.publica, Base64.NO_WRAP)))
        historico.conversou()
        transmissor?.conversa(true)
        ServicoAcesso.instancia?.ouvindo(true)
        Tela.atualizar()
    }

    fun microfoneRespondido(sim: Boolean) {
        val j = vozPedida ?: return
        vozPedida = null
        if (!ajudando) return
        if (sim) iniciarConversa(j) else enviar(ativo, JSONObject().put("t", "voz").put("fase", "desligada").put("motivo", "O microfone não foi liberado no celular"))
    }

    private fun pararConversa(motivo: String?) {
        vozPedida = null
        val c = conversa ?: return
        conversa = null
        c.parar()
        transmissor?.conversa(false)
        ServicoAcesso.instancia?.ouvindo(false)
        enviar(ativo, JSONObject().put("t", "voz").put("fase", "desligada").put("motivo", motivo ?: ""))
        if (ajudando) runCatching { ajustarAviso() }
        Tela.atualizar()
    }

    private val aoInstalar = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context, i: Intent) {
            if (i.getBooleanExtra(Intent.EXTRA_REPLACING, false)) return
            if (i.action == Intent.ACTION_PACKAGE_ADDED) conferirApps()
            else { i.data?.schemeSpecificPart?.let { avisos().cancel(it.hashCode()) }; if (sessoes.isNotEmpty()) enviarEstado() }
        }
    }

    private fun conferirApps() {
        val quietos = ajudando
        thread(name = "apps") {
            val novos = runCatching { apps.conferir(quietos) }.onFailure { Log.w(TAG, "apps", it) }.getOrDefault(emptyList())
            if (novos.isNotEmpty()) h.post { novos.forEach(::avisarApp); if (sessoes.isNotEmpty()) enviarEstado() }
        }
    }

    private fun avisos() = getSystemService(NotificationManager::class.java)

    private fun avisarApp(a: JSONObject) {
        val texto = if (a.getString("motivo") == "remoto") "Com ele, outra pessoa pode mexer no seu celular. Se alguém pediu para instalar por telefone ou mensagem, pode ser golpe: desligue e peça ajuda à família."
            else "Ele não veio da loja de apps. Se alguém mandou por telefone ou mensagem, pode ser golpe: não abra e peça ajuda à família."
        @Suppress("DEPRECATION")
        val n = (if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CANAL_CUIDADO) else Notification.Builder(this).setPriority(Notification.PRIORITY_HIGH))
            .setSmallIcon(R.drawable.ic_aviso).setColor(getColor(R.color.vermelho))
            .setContentTitle("Foi você que instalou “${a.getString("nome")}”?").setContentText(texto)
            .setStyle(Notification.BigTextStyle().bigText(texto)).setAutoCancel(true)
            .setContentIntent(PendingIntent.getActivity(this, 6, Intent(this, PrincipalActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
            .addAction(Notification.Action.Builder(null, "PEDIR AJUDA", intencao(this, PEDIR, 3)).build())
        avisos().notify(a.getString("pkg").hashCode(), n.build())
    }

    private fun primeiroPlano(captura: Boolean) {
        val abrir = PendingIntent.getActivity(this, 0, Intent(this, PrincipalActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        @Suppress("DEPRECATION")
        val n = (if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, if (ajudando) CANAL_AJUDA else CANAL_PRONTO)
            else Notification.Builder(this).setPriority(if (ajudando) Notification.PRIORITY_HIGH else Notification.PRIORITY_LOW))
            .setSmallIcon(R.drawable.ic_aviso)
            .setContentTitle(if (ajudando) "$ajudante está ajudando" else "Ajuda da Família")
            .setContentText(if (conversando) "Sua tela está sendo vista e o microfone está ligado" else if (ajudando) "Sua tela está sendo vista" else "Pronto para receber ajuda")
            .setContentIntent(abrir).setOngoing(true).setOnlyAlertOnce(true).setShowWhen(false)
            .setColor(getColor(R.color.verde)).setCategory(Notification.CATEGORY_SERVICE)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
        if (ajudando) {
            n.addAction(Notification.Action.Builder(null, "ENCERRAR AJUDA", intencao(this, ENCERRAR, 1)).build())
            if (conversando) n.addAction(Notification.Action.Builder(null, "DESLIGAR A CONVERSA", intencao(this, CALAR, 7)).build())
        } else {
            n.addAction(Notification.Action.Builder(null, "PEDIR AJUDA", intencao(this, PEDIR, 3)).build())
        }
        val tela = if (captura || transmissor != null) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION else 0
        val voz = if (conversando && Build.VERSION.SDK_INT >= 30) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0
        val base = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        if (Build.VERSION.SDK_INT < 29) startForeground(1, n.build())
        else runCatching { startForeground(1, n.build(), base or tela or voz) }.onFailure {
            if (voz == 0) throw it
            startForeground(1, n.build(), base or tela)
        }
    }

    private fun vigia() = intencao(this, null, 2)

    private fun agendarVigia() = getSystemService(AlarmManager::class.java).setAndAllowWhileIdle(
        AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + 600_000, vigia())

    companion object {
        private const val TAG = "AjudaConexao"
        private const val CANAL_PRONTO = "pronto"
        private const val CANAL_AJUDA = "ajuda"
        private const val CANAL_CUIDADO = "cuidado"
        private val SEM_USO = setOf("ola", "estado", "quadro_chave", "visto", "recebi")
        const val PEDIR = "pedir"
        const val CANCELAR = "cancelar"
        const val CALAR = "calar"
        const val ENCERRAR = "encerrar"
        const val RECONECTAR = "reconectar"
        var instancia: ServicoConexao? = null
            private set

        var consentimento: Intent? = null

        fun intencao(ctx: Context, acao: String?, codigo: Int): PendingIntent = PendingIntent.getBroadcast(
            ctx, codigo, Intent(ctx, AcoesReceiver::class.java).setAction(acao), PendingIntent.FLAG_IMMUTABLE)

        fun iniciar(ctx: Context, acao: String? = null) {
            val c = Config(ctx)
            val viva = instancia
            if (viva == null && (!c.pareado || !c.permitida)) return
            val acesso = ServicoAcesso.instancia
            if (acesso != null) {
                if (viva != null) viva.executar(acao) else acesso.ligarConexao(acao)
                return
            }
            val i = Intent(ctx, ServicoConexao::class.java).setAction(acao)
            runCatching { if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i) }
                .onFailure { Log.w(TAG, "não iniciou", it) }
        }
    }
}
