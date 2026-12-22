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
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.Toast
import br.ajudafamilia.Atualizador
import br.ajudafamilia.LeitorActivity
import br.ajudafamilia.comum.R
import br.ajudafamilia.ui.Tela
import br.ajudafamilia.ui.barra
import br.ajudafamilia.ui.botaoCheio
import br.ajudafamilia.ui.botaoLeve
import br.ajudafamilia.ui.cartao
import br.ajudafamilia.ui.folga
import br.ajudafamilia.ui.paragrafo
import br.ajudafamilia.ui.titulo

class ListaActivity : Tela() {
    private var codigo: String? = null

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
                }.setNegativeButton("Cancelar", null).show()
        }
        ServicoPainel.iniciar(this)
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

    private fun telaCheia(): Intent? {
        val pacote = Uri.parse("package:$packageName")
        return when {
            !Settings.canDrawOverlays(this) -> Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, pacote)
            Build.VERSION.SDK_INT >= 34 && !getSystemService(NotificationManager::class.java).canUseFullScreenIntent() ->
                Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, pacote)
            else -> null
        }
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
        barra("Painel da Família")
        if (!Tranca.aberta) return
        if (Cofre.ler(tela) == null) {
            folga()
            titulo("Ligue ao seu computador", alinhar = Gravity.CENTER_HORIZONTAL)
            paragrafo("No painel do Windows, abra Configurações, “Ajudar também pelo meu celular”. Depois, leia aqui o código que aparecer.",
                Gravity.CENTER_HORIZONTAL)
            botaoCheio("Ler código") { lerCodigo() }
            folga()
            return
        }
        ServicoPainel.ligacoes.forEach { l ->
            val e = l.estado
            val pede = l.aparelho.id in ServicoPainel.pedidos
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
        }
        val semSala = Cofre.ler(tela)?.familia == null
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
        if (!semSala) botaoLeve("Ler código de novo") { lerCodigo() }
        botaoLeve("Tirar os celulares deste aparelho") {
            AlertDialog.Builder(tela).setTitle("Tirar os celulares?")
                .setMessage("Para ajudar de novo por aqui será preciso ler o código no computador.")
                .setPositiveButton("Manter", null)
                .setNegativeButton("Tirar") { _, _ -> Cofre.apagar(tela); ServicoPainel.parar(tela); redesenhar() }.show()
        }
    }
}
