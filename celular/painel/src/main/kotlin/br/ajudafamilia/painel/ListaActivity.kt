package br.ajudafamilia.painel

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlertDialog
import android.app.NotificationManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.Gravity
import android.text.InputFilter
import android.text.InputType
import android.text.format.DateUtils
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.Toast
import br.ajudafamilia.Atualizador
import br.ajudafamilia.LeitorActivity
import br.ajudafamilia.comum.R
import br.ajudafamilia.ui.Tela
import br.ajudafamilia.ui.alerta
import br.ajudafamilia.ui.barra
import br.ajudafamilia.ui.botaoCheio
import br.ajudafamilia.ui.botaoLeve
import br.ajudafamilia.ui.cartao
import br.ajudafamilia.ui.folga
import br.ajudafamilia.ui.paragrafo
import br.ajudafamilia.ui.rotulo
import br.ajudafamilia.ui.titulo
import org.json.JSONObject
import kotlin.concurrent.thread

class ListaActivity : Tela() {
    private var codigo: String? = null
    private var foiLigarInicio = false

    override fun onCreate(estado: Bundle?) {
        super.onCreate(estado)
        if (estado == null) codigo = ler(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        codigo = ler(intent) ?: codigo
    }

    private fun ler(i: Intent?): String? {
        if (i?.data == null) return null
        val c = Cofre.doCodigo(i.data)
        i.data = null
        if (c == null) AlertDialog.Builder(this).setTitle("Código inválido").setMessage("Mostre outro código no painel do computador.")
            .setPositiveButton("Entendi", null).show()
        return c
    }

    override fun onResume() {
        super.onResume()
        if (!Tranca.conferir(this)) return
        codigo?.let { c ->
            codigo = null
            val nomes = Cofre.interpretar(c).aparelhos.joinToString(", ") { it.nome }
            AlertDialog.Builder(this).setTitle("Ajudar por este celular?")
                .setMessage("Celulares: $nomes\n\nO que já estiver ligado aqui será substituído.")
                .setPositiveButton("Ligar") { _, _ ->
                    Cofre.trocar(this, c)
                    if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
                    ServicoPainel.iniciar(this, ServicoPainel.RECARREGAR)
                    redesenhar()
                    meuNome()
                }.setNegativeButton("Cancelar", null).show()
        }
        ServicoPainel.iniciar(this, if (foiLigarInicio) ServicoPainel.RECARREGAR else null)
        foiLigarInicio = false
        ServicoPainel.verVersoes(this)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode == LeitorActivity.CODIGO) codigo = ler(data) ?: codigo
        else if (!Tranca.resposta(requestCode, resultCode)) finish()
    }

    private fun lerCodigo() = LeitorActivity.abrir(this, "ajudapainel://",
        "No computador: Configurações, “Ajudar também pelo meu celular”.")

    private fun adicionar() {
        val nome = EditText(this).apply {
            hint = "Mãe"; textSize = 20f
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
            filters = arrayOf(InputFilter.LengthFilter(40))
        }
        val m = resources.getDimensionPixelSize(R.dimen.espaco_g)
        AlertDialog.Builder(this).setTitle("De quem é o celular?")
            .setView(FrameLayout(this).apply { setPadding(m, m / 2, m, 0); addView(nome) })
            .setPositiveButton("Continuar") { _, _ ->
                val n = nome.text.toString().trim()
                if (n.isEmpty()) Toast.makeText(this, "Dê um nome ao celular.", Toast.LENGTH_LONG).show()
                else {
                    val id = Cofre.adicionar(this, n)
                    ServicoPainel.iniciar(this, ServicoPainel.RECARREGAR)
                    ConviteActivity.abrir(this, id)
                }
            }.setNegativeButton("Cancelar", null).show()
        nome.requestFocus()
    }

    private fun campo(dica: String, valor: String = "") = EditText(this).apply {
        hint = dica; textSize = 18f; setText(valor)
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
    }

    private fun perguntar(titulo: String, texto: String, ok: String, vararg campos: EditText, feito: () -> Unit) {
        val m = resources.getDimensionPixelSize(R.dimen.espaco_g)
        AlertDialog.Builder(this).setTitle(titulo).setMessage(texto)
            .setView(LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(m, m / 2, m, 0)
                campos.forEach { addView(it) }
            })
            .setPositiveButton(ok) { _, _ -> feito() }.setNegativeButton("Cancelar", null).create().apply {
                if (resources.getBoolean(br.ajudafamilia.painel.R.bool.protegido)) window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }.show()
    }

    private fun demorado(fazer: () -> Unit, pronto: () -> Unit) {
        val espera = AlertDialog.Builder(this).setMessage("Um instante…").setCancelable(false).show()
        thread {
            val r = runCatching(fazer)
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                espera.dismiss()
                val e = r.exceptionOrNull()
                if (e == null) pronto() else AlertDialog.Builder(this).setTitle("Não deu certo")
                    .setMessage(if (e is IllegalStateException) e.message else "O servidor não respondeu. Confira o endereço e a internet.")
                    .setPositiveButton("Entendi", null).show()
            }
        }
    }

    private fun curta(senha: String) = (Copia.simples(senha).length < Copia.SENHA_MINIMA).also {
        if (it) Toast.makeText(this, "A senha da família tem pelo menos ${Copia.SENHA_MINIMA} letras e números.", Toast.LENGTH_LONG).show()
    }

    private fun entrarComSenha() {
        val servidor = campo("ajuda.seudominio.com")
        val senha = campo("Senha da família")
        perguntar("Entrar com a senha", "Informe o endereço do servidor e a senha da família. Os celulares aparecem aqui sozinhos.", "Entrar", servidor, senha) {
            val (s, p) = servidor.text.toString() to senha.text.toString()
            if (!curta(p)) demorado({ Cofre.entrar(applicationContext, s, p) }) {
                if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
                ServicoPainel.iniciar(this, ServicoPainel.RECARREGAR)
                redesenhar()
                meuNome()
            }
        }
    }

    private fun meuNome() {
        val d = Cofre.ler(this) ?: return
        val nome = EditText(this).apply {
            textSize = 20f; setText(d.nome); selectAll()
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
            filters = arrayOf(InputFilter.LengthFilter(40))
        }
        perguntar("Quem usa este aparelho?", "É o nome que aparece na tela dos pais enquanto você ajuda por aqui.", "Salvar", nome) {
            val n = nome.text.toString().trim()
            if (n.isNotEmpty() && n != d.nome) { Cofre.mudarNome(this, n); ServicoPainel.iniciar(this, ServicoPainel.RECARREGAR) }
        }
    }

    private fun ultimasAjudas() {
        val vivos = ServicoPainel.ligacoes.filter { (it.estado?.optInt("nivel") ?: 0) >= 2 }
        if (vivos.isEmpty()) return Toast.makeText(this, "O celular precisa estar conectado e com o app atualizado.", Toast.LENGTH_LONG).show()
        fun pedir(l: Ligacao) {
            ServicoPainel.aoHistorico = { de, m -> if (de === l) { ServicoPainel.aoHistorico = null; if (!isDestroyed) mostrarAjudas(l, m) } }
            l.enviar("historico")
        }
        if (vivos.size == 1) return pedir(vivos[0])
        AlertDialog.Builder(this).setTitle("Últimas ajudas de quem?").setItems(vivos.map { it.aparelho.nome }.toTypedArray()) { _, i -> pedir(vivos[i]) }.show()
    }

    private fun mostrarAjudas(l: Ligacao, m: JSONObject) {
        val a = m.getJSONArray("lista")
        fun data(ms: Long) = DateUtils.formatDateTime(this, ms, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_NUMERIC_DATE)
        val linhas = List(a.length()) { a.getJSONObject(it) }.map { x ->
            val minutos = (x.optLong("fim") - x.optLong("em") + 59_999) / 60_000
            listOfNotNull("${data(x.optLong("em"))} · ${x.optString("nome")}", if (minutos > 0) "$minutos min" else null,
                if (x.optBoolean("voz")) "com conversa" else null, if (x.optLong("pediu") > 0) "pediu ajuda" else null).joinToString(" · ")
        }
        AlertDialog.Builder(this).setTitle("Últimas ajudas: ${l.aparelho.nome}")
            .setMessage(linhas.joinToString("\n\n").ifEmpty { "Nenhuma ajuda desde que o app foi atualizado." }).setPositiveButton("Fechar", null).show()
    }

    private fun resolver(l: Ligacao, a: Alerta) {
        val pkg = a.app ?: return
        AlertDialog.Builder(this).setTitle(a.nomeApp).setMessage("${a.texto}.\n\nConverse com ${l.aparelho.nome}: se alguém pediu isso por telefone ou mensagem, pode ser golpe.")
            .setPositiveButton("Desinstalar") { _, _ ->
                l.enviar("app_tirar", "pkg" to pkg)
                startActivity(Intent(this, AjudaActivity::class.java).putExtra("id", l.aparelho.id))
            }
            .setNeutralButton("É de confiança") { _, _ -> l.enviar("app_ok", "pkg" to pkg) }
            .setNegativeButton("Fechar", null).show()
    }

    private fun trocarSenha() {
        val senha = campo("Senha da família", Copia.senhaNova())
        val ja = if (Cofre.segredo(this) != null) "\n\nJá existe uma senha: usar outra faz a anterior parar de funcionar." else ""
        perguntar("Senha da família", "Ela recupera os celulares numa instalação nova, entra em outro aparelho e é pedida para apagar um celular da lista. " +
            "Anote em lugar seguro: quem tiver esta senha controla os celulares, e ninguém consegue recuperá-la.$ja", "Já anotei, usar", senha) {
            val p = senha.text.toString()
            if (!curta(p)) demorado({ Cofre.trocarSenha(applicationContext, p) }) {
                ServicoPainel.iniciar(this, ServicoPainel.RECARREGAR)
                Toast.makeText(this, "Senha da família salva.", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun apagarCelular() {
        val certa = Cofre.segredo(this)
        val d = Cofre.ler(this) ?: return
        if (certa == null) return AlertDialog.Builder(this).setTitle("Crie a senha da família")
            .setMessage("Ela é pedida para apagar um celular da lista.")
            .setPositiveButton("Criar") { _, _ -> trocarSenha() }.setNegativeButton("Cancelar", null).show().let {}
        AlertDialog.Builder(this).setTitle("Apagar qual celular?").setItems(d.aparelhos.map { it.nome }.toTypedArray()) { _, i ->
            val a = d.aparelhos[i]
            val senha = campo("Senha da família")
            perguntar("Apagar “${a.nome}”?", "Ele sai deste aparelho, do computador e dos outros. Para voltar, será preciso ligar de novo.", "Apagar", senha) {
                val p = senha.text.toString()
                demorado({
                    check(Copia.derivar(d.servidor, p).contentEquals(certa)) { "Esta não é a senha da família." }
                }) {
                    if (Cofre.tirarPendente(this, a.id)) ServicoPainel.iniciar(this, ServicoPainel.RECARREGAR)
                    else Toast.makeText(this, if (ServicoPainel.remover(a.id)) "Celular apagado." else "Para apagar, o painel do computador precisa estar aberto.", Toast.LENGTH_LONG).show()
                }
            }
        }.setNegativeButton("Cancelar", null).show()
    }

    private fun tirarDaqui() {
        AlertDialog.Builder(this).setTitle("Tirar os celulares deste aparelho?")
            .setMessage("Eles continuam no computador. Para ajudar de novo por aqui, leia o código ou entre com a senha da família.")
            .setPositiveButton("Manter", null)
            .setNegativeButton("Tirar") { _, _ -> Cofre.apagar(this); ServicoPainel.parar(this); redesenhar() }.show()
    }

    private fun opcoes() {
        val itens = listOf<Pair<String, () -> Unit>>(
            "Meu nome neste aparelho" to ::meuNome,
            "Últimas ajudas" to ::ultimasAjudas,
            "Senha da família" to ::trocarSenha,
            "Apagar um celular da lista" to ::apagarCelular,
            "Ler código de novo" to ::lerCodigo,
            "Tirar os celulares deste aparelho" to ::tirarDaqui,
        )
        AlertDialog.Builder(this).setTitle("Opções").setItems(itens.map { it.first }.toTypedArray()) { _, i -> itens[i].second() }.show()
    }

    private fun telaCheia(): Intent? {
        val pacote = Uri.parse("package:$packageName")
        return when {
            !Settings.canDrawOverlays(this) -> Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, pacote)
            Build.VERSION.SDK_INT >= 34 && !getSystemService(NotificationManager::class.java).canUseFullScreenIntent() ->
                Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, pacote)
            else -> null
        }
    }

    private fun ligarInicio(tela: Intent) {
        Toast.makeText(this, "Ligue a chave para o Painel da Família.", Toast.LENGTH_LONG).show()
        ServicoPainel.telaInicioAberta(this)
        foiLigarInicio = true
        runCatching { startActivity(tela) }
    }

    private fun atualizar() {
        if (Build.VERSION.SDK_INT >= 26 && !packageManager.canRequestPackageInstalls()) {
            Toast.makeText(this, "Ligue a chave “Permitir desta fonte” e toque em Atualizar de novo.", Toast.LENGTH_LONG).show()
            startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
            return
        }
        val d = Cofre.ler(this) ?: return
        Atualizador.abridor = { this }
        Atualizador.aoAvisar = { fase, msg -> runOnUiThread {
            Toast.makeText(this, if (fase == "falhou") "Não atualizou: $msg" else "Instalando a versão nova…", Toast.LENGTH_LONG).show()
        } }
        Atualizador.atualizar(applicationContext, d.servidor, d.token, "painel")
    }

    @SuppressLint("BatteryLife")
    override fun LinearLayout.montar() {
        val tela = this@ListaActivity
        val dados = if (Tranca.aberta) Cofre.ler(tela) else null
        barra("Painel da Família", ajustes = if (dados == null) null else ::opcoes)
        if (!Tranca.aberta) return
        if (dados == null) {
            folga()
            titulo("Ligue ao seu computador", alinhar = Gravity.CENTER_HORIZONTAL)
            paragrafo("No painel do Windows, abra Configurações, “Ajudar também pelo meu celular”. Depois, leia aqui o código que aparecer.",
                Gravity.CENTER_HORIZONTAL)
            botaoCheio("Ler código") { lerCodigo() }
            botaoLeve("Entrar com a senha da família") { entrarComSenha() }
            folga()
            return
        }
        ServicoPainel.faltaInicio(tela)?.let { i -> alerta("Este aparelho pode parar de receber os pedidos de ajuda") { ligarInicio(i) } }
        ServicoPainel.ligacoes.forEach { l ->
            val e = l.estado
            val pede = l.aparelho.id in ServicoPainel.pedidos.keys
            val falta = e == null && l.aparelho.id in ServicoPainel.esperando
            cartao(
                nome = l.aparelho.nome,
                detalhe = when {
                    pede -> "Pediu ajuda"
                    e != null -> "Bateria ${e.optInt("bateria")}% · ${e.optString("rede")}"
                    falta -> "Falta ler o código. Toque para mostrar."
                    else -> l.problema
                },
                cor = if (pede) R.color.ambar else if (e != null) R.color.verde else R.color.risco,
                acao = if (falta) ({ ConviteActivity.abrir(tela, l.aparelho.id) }) else if (e == null) null else ({
                    startActivity(Intent(tela, AjudaActivity::class.java).putExtra("id", l.aparelho.id))
                }),
            )
            val ativos = Alertas.ativos(tela, l.aparelho.id)
            if (e != null) Alertas.achar(e, ativos).filter { it.chave in ativos }.forEach { a -> alerta(a.texto, if (a.app != null) ({ resolver(l, a) }) else null) }
            else Alertas.vistoEm(tela, l.aparelho.id).takeIf { it > 0 && l.ausenteDesde > 0 }
                ?.let { alerta("Visto por último ${DateUtils.getRelativeTimeSpanString(it).toString().lowercase()}") }
        }
        val semSala = dados.familia == null
        if (semSala) {
            paragrafo("Para receber sozinho os celulares novos, leia o código do computador mais uma vez.")
            botaoCheio("Ler código") { lerCodigo() }
        }
        folga()
        ServicoPainel.ligacoes.filter { (it.estado?.optInt("versao") ?: Int.MAX_VALUE) < (ServicoPainel.versoes["app"]?.codigo ?: 0) }.forEach { l ->
            botaoLeve("Atualizar o app de ${l.aparelho.nome}") {
                l.enviar("atualizar")
                Toast.makeText(tela, "Pedido enviado. O celular vai baixar a versão nova.", Toast.LENGTH_LONG).show()
            }
        }
        @Suppress("DEPRECATION")
        if ((ServicoPainel.versoes["painel"]?.codigo ?: 0) > packageManager.getPackageInfo(packageName, 0).versionCode)
            botaoCheio("Atualizar este Painel") { atualizar() }
        telaCheia()?.let { ajuste -> botaoCheio("Tocar como uma ligação") {
            Toast.makeText(tela, "Ligue a chave para o Painel da Família.", Toast.LENGTH_LONG).show()
            runCatching { startActivity(ajuste) }
        } }
        if (ServicoPainel.avisoFixo(tela)) botaoLeve("Tirar o aviso fixo da barra") {
            AlertDialog.Builder(tela).setTitle("Tirar o aviso fixo")
                .setMessage("Na próxima tela, desligue a chave “Permitir notificações” de “Pronto para ajudar”.\n\nO Painel continua recebendo os pedidos de ajuda normalmente.")
                .setPositiveButton("Abrir") { _, _ -> if (Build.VERSION.SDK_INT >= 26) startActivity(
                    Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName).putExtra(Settings.EXTRA_CHANNEL_ID, "ligado")) }
                .setNegativeButton("Cancelar", null).show()
        }
        if (!getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName))
            botaoCheio("Receber pedidos com a tela apagada") {
                val i = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))
                runCatching { startActivity(Intent(i).setClassName("com.android.settings", "com.android.settings.fuelgauge.RequestIgnoreBatteryOptimizations")) }
                    .recoverCatching { startActivity(i) }
            }
        if (!semSala) botaoLeve("Adicionar celular") { adicionar() }
        rotulo("Versão ${packageManager.getPackageInfo(packageName, 0).versionName}")
    }
}
