package br.ajudafamilia.painel

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PointF
import android.graphics.SurfaceTexture
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.RippleDrawable
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.text.TextUtils
import android.util.Base64
import android.view.Gravity
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import br.ajudafamilia.ChaveVoz
import br.ajudafamilia.Conversa
import br.ajudafamilia.comum.R
import br.ajudafamilia.painel.R as P
import org.json.JSONObject

class AjudaActivity : Activity(), Ligacao.Ouvinte, TextureView.SurfaceTextureListener {
    private var ligacao: Ligacao? = null
    private var decod: Decodificador? = null
    private var superficie: Surface? = null
    private lateinit var palco: FrameLayout
    private lateinit var moldura: FrameLayout
    private lateinit var imagem: TextureView
    private lateinit var foto: ImageView
    private lateinit var prancheta: Prancheta
    private lateinit var espera: TextView
    private lateinit var trilho: View
    private lateinit var lado: View
    private lateinit var embaixo: View
    private val marcadas = ArrayList<Pair<String, LinearLayout>>()
    private val bolinhas = ArrayList<Pair<String, View>>()
    private val extras = ArrayList<View>()
    private lateinit var titulo: TextView
    private var larg = 9
    private var alt = 20
    private var assistindo = false
    private lateinit var btVoz: Button
    private lateinit var btMudo: Button
    private var chaveVoz: ChaveVoz? = null
    private var conversa: Conversa? = null
    private var parada: AlertDialog? = null
    private val h = Handler(Looper.getMainLooper())
    private val semResposta = Runnable { if (conversa == null) { ligacao?.enviar("voz", "on" to false); calar("O celular não respondeu à conversa") } }
    private val dp by lazy { resources.displayMetrics.density }

    override fun onCreate(estado: Bundle?) {
        super.onCreate(estado)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or (if (resources.getBoolean(P.bool.protegido)) WindowManager.LayoutParams.FLAG_SECURE else 0))
        montar()
        escolher(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        parar()
        escolher(intent)
    }

    private fun escolher(i: Intent) {
        val id = i.getStringExtra("id")
        Chamada.parar()
        ligacao = ServicoPainel.ligacoes.firstOrNull { it.aparelho.id == id }
        if (ligacao == null) { finish(); return }
        titulo.text = ligacao!!.aparelho.nome
        prancheta.recomecar()
    }

    override fun onResume() {
        super.onResume()
        if (Tranca.conferir(this)) comecar()
    }

    override fun onStart() {
        super.onStart()
        ServicoPainel.ouvinte = this
    }

    override fun onStop() {
        parar()
        if (ServicoPainel.ouvinte === this) ServicoPainel.ouvinte = null
        super.onStop()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (!Tranca.resposta(requestCode, resultCode)) finish()
    }

    private fun comecar() {
        val l = ligacao ?: return
        val s = superficie ?: return
        if (assistindo || !Tranca.aberta || l.estado == null) return
        assistindo = true
        ServicoPainel.atendido(this, l.aparelho.id)
        espera.text = "Abrindo a tela…"
        espera.visibility = View.VISIBLE
        val d = Decodificador(s, { w, a -> runOnUiThread { larg = w; alt = a; ajustar(); espera.visibility = View.GONE } },
            { f -> runOnUiThread { foto.setImageBitmap(f) } }, { l.enviar("quadro_chave") })
        decod = d
        l.aoQuadro = { d.quadro(it) }
        l.enviar("iniciar", "lado" to 1280, "bits" to 1_800_000)
    }

    private fun parar() {
        calar(null)
        parada?.dismiss()
        ligacao?.aoQuadro = null
        if (assistindo) ligacao?.enviar("parar")
        assistindo = false
        decod?.fechar()
        decod = null
    }

    override fun mudou(l: Ligacao) {
        if (l !== ligacao) return
        if (l.estado == null) {
            parar()
            espera.text = l.problema
            espera.visibility = View.VISIBLE
        } else comecar()
    }

    override fun mensagem(l: Ligacao, m: JSONObject) {
        if (l !== ligacao) return
        when (m.optString("t")) {
            "transmissao" -> if (m.optString("modo") == "parado" && assistindo) {
                Toast.makeText(this, m.optString("motivo").ifEmpty { "Ajuda encerrada" }, Toast.LENGTH_LONG).show()
                assistindo = false
                finish()
            }
            "voz" -> when (m.optString("fase")) {
                "permissao" -> {
                    h.removeCallbacks(semResposta); h.postDelayed(semResposta, 60_000)
                    Toast.makeText(this, "O Android está perguntando no celular deles se pode usar o microfone. Toque em “Durante o uso do app” na imagem.", Toast.LENGTH_LONG).show()
                }
                "ligada" -> conversar(m)
                "desligada" -> if (chaveVoz != null) calar(m.optString("motivo").ifEmpty { "Conversa desligada" })
            }
            "parada_em" -> perguntarParada()
            "erro" -> Toast.makeText(this, m.optString("msg"), Toast.LENGTH_LONG).show()
            "apps" -> mostrarApps(m)
        }
    }

    private fun alternarVoz() {
        if (chaveVoz != null) { ligacao?.enviar("voz", "on" to false); calar(null); return }
        val l = ligacao ?: return
        if (!assistindo) return
        if ((l.estado?.optInt("nivel") ?: 0) < 2) { Toast.makeText(this, "Atualize o app do celular deles para conversar.", Toast.LENGTH_LONG).show(); return }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 9); return
        }
        val c = ChaveVoz()
        chaveVoz = c
        btVoz.text = "Chamando…"
        l.enviar("voz", "on" to true, "pub" to Base64.encodeToString(c.publica, Base64.NO_WRAP))
        h.postDelayed(semResposta, 8000)
    }

    override fun onRequestPermissionsResult(codigo: Int, quais: Array<out String>, respostas: IntArray) {
        if (codigo != 9) return
        if (respostas.firstOrNull() == PackageManager.PERMISSION_GRANTED) alternarVoz()
        else Toast.makeText(this, "Sem o microfone não dá para conversar. Libere em Ajustes, Apps, Painel da Família.", Toast.LENGTH_LONG).show()
    }

    private fun conversar(m: JSONObject) {
        val l = ligacao ?: return
        val minha = chaveVoz ?: return
        if (conversa != null) return
        h.removeCallbacks(semResposta)
        val cifra = minha.combinar(Base64.decode(m.getString("pub"), Base64.DEFAULT), l.aparelho.chave, souPainel = true)
        val c = cifra?.let { Conversa(this, it, l::enviarSom) { motivo -> l.enviar("voz", "on" to false); calar(motivo) } }
        val erro = if (c == null) "A conversa não pôde ser protegida" else runCatching { c.iniciar() }.exceptionOrNull()?.let { it.message ?: "O microfone não abriu" }
        if (erro != null) { l.enviar("voz", "on" to false); calar(erro); return }
        conversa = c
        l.aoSom = c!!::receber
        volumeControlStream = AudioManager.STREAM_VOICE_CALL
        btVoz.text = "Desligar voz"
        btMudo.text = "Ficar mudo"
        btMudo.visibility = View.VISIBLE
    }

    private fun calar(motivo: String?) {
        h.removeCallbacks(semResposta)
        ligacao?.aoSom = null
        conversa?.parar()
        conversa = null
        chaveVoz = null
        volumeControlStream = AudioManager.USE_DEFAULT_STREAM_TYPE
        btVoz.text = "Conversar"
        btMudo.visibility = View.GONE
        if (motivo != null) Toast.makeText(this, motivo, Toast.LENGTH_LONG).show()
    }

    private fun perguntarParada() {
        parada?.dismiss()
        parada = AlertDialog.Builder(this).setTitle("Ainda está ajudando?").setMessage("Sem uso, a ajuda encerra em 1 minuto.")
            .setPositiveButton("Continuar") { _, _ -> ligacao?.enviar("continuar") }.setNegativeButton("Encerrar") { _, _ -> finish() }.show()
    }

    override fun onSurfaceTextureAvailable(t: SurfaceTexture, w: Int, a: Int) { superficie = Surface(t); comecar() }
    override fun onSurfaceTextureSizeChanged(t: SurfaceTexture, w: Int, a: Int) {}
    override fun onSurfaceTextureDestroyed(t: SurfaceTexture): Boolean { parar(); superficie?.release(); superficie = null; return true }
    override fun onSurfaceTextureUpdated(t: SurfaceTexture) {}

    private fun ajustar() {
        val m = 8 * dp
        val e = minOf((palco.width - 2 * m) / larg, (palco.height - m) / alt)
        if (e <= 0) return
        val w = (larg * e).toInt()
        val a = (alt * e).toInt()
        val lp = moldura.layoutParams
        if (lp.width != w || lp.height != a) { lp.width = w; lp.height = a; moldura.post { moldura.layoutParams = lp } }
    }

    private fun montar() {
        val raiz = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val topo = linha().apply { setPadding(px(20), px(6), px(12), px(6)) }
        titulo = TextView(this).apply { textSize = 18f; maxLines = 1; ellipsize = TextUtils.TruncateAt.END; setTextColor(Color.WHITE) }
        topo.addView(titulo, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        btMudo = botao("Ficar mudo") { conversa?.let { it.mudo = !it.mudo; btMudo.text = if (it.mudo) "Voltar a falar" else "Ficar mudo" } }.apply { visibility = View.GONE }
        btVoz = botao("Conversar") { alternarVoz() }
        for (b in listOf(btMudo, btVoz)) topo.addView(b, LinearLayout.LayoutParams(WRAP_CONTENT, px(40)).apply { marginEnd = px(8) })
        topo.addView(botao("Encerrar", cheio = R.color.vermelho) { finish() }, LinearLayout.LayoutParams(WRAP_CONTENT, px(40)))
        raiz.addView(topo)

        imagem = TextureView(this).apply { surfaceTextureListener = this@AjudaActivity }
        foto = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_XY }
        prancheta = Prancheta(this, { ligacao?.enviar(it) }, ::pedirTexto)
        moldura = FrameLayout(this).apply { clipToOutline = true; background = forma(Color.BLACK, 14) }
        listOf(imagem, foto, prancheta).forEach { moldura.addView(it, MATCH_PARENT, MATCH_PARENT) }
        espera = TextView(this).apply { textSize = 17f; setTextColor(Color.WHITE); gravity = Gravity.CENTER }
        palco = FrameLayout(this)
        palco.addView(moldura, FrameLayout.LayoutParams(px(180), px(400), Gravity.CENTER))
        palco.addView(espera, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.CENTER))
        palco.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> ajustar() }

        val centro = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = forma(getColor(P.color.palco_fundo), 18) }
        centro.addView(palco, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        centro.addView(navegacao())
        trilho = rolagem(ferramentas(emPe = false))
        lado = rolagem(comandos())
        val meio = LinearLayout(this)
        meio.addView(trilho, LinearLayout.LayoutParams(px(156), MATCH_PARENT))
        meio.addView(centro, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f).apply { setMargins(px(8), 0, px(8), px(8)) })
        meio.addView(lado, LinearLayout.LayoutParams(px(248), MATCH_PARENT))
        raiz.addView(meio, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        embaixo = ferramentas(emPe = true)
        raiz.addView(embaixo, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
            raiz.setOnApplyWindowInsetsListener { v, i ->
                val b = i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime())
                v.setPadding(b.left, b.top, b.right, b.bottom); i
            }
        }
        setContentView(raiz)
        arrumar(resources.configuration)
    }

    override fun onConfigurationChanged(nova: Configuration) {
        super.onConfigurationChanged(nova)
        arrumar(nova)
    }

    private fun arrumar(c: Configuration) {
        val deitado = c.screenWidthDp > c.screenHeightDp
        trilho.visibility = if (deitado) View.VISIBLE else View.GONE
        lado.visibility = if (deitado && c.screenWidthDp >= 840) View.VISIBLE else View.GONE
        embaixo.visibility = if (deitado) View.GONE else View.VISIBLE
        extras.forEach { it.visibility = if (lado.visibility == View.VISIBLE) View.GONE else View.VISIBLE }
    }

    private fun ferramentas(emPe: Boolean): View {
        val caixa = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(px(8), px(4), px(8), px(8))
        }
        val itens = FERRAMENTAS.map { (id, nome, img) ->
            ferramenta(nome, img) { usar(id) }.also { marcadas += id to it }
        }
        val acoes = listOf(
            ferramenta("Desfazer", P.drawable.f_desfazer) { ligacao?.enviar("desfazer") },
            ferramenta("Limpar", P.drawable.f_limpar) { prancheta.recomecar(); ligacao?.enviar("limpar") },
        )
        if (emPe) {
            val modos = linha().apply { gravity = Gravity.CENTER; itens.forEach { addView(it, px(68), px(56)) } }
            caixa.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; isFillViewport = true; addView(modos) },
                LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            caixa.addView(linha().apply {
                gravity = Gravity.CENTER
                CORES.forEach { (nome, c) -> addView(bolinha(nome, c), px(36), px(38)) }
                addView(risco(), LinearLayout.LayoutParams(px(1), px(30)).apply { setMargins(px(6), 0, px(2), 0) })
                acoes.forEach { addView(it, px(62), px(54)) }
            })
        } else {
            fun pares(l: List<View>) = l.chunked(2).forEach { dupla ->
                caixa.addView(linha().apply { dupla.forEach { addView(it, px(68), px(58)) } }, px(136), WRAP_CONTENT)
            }
            fun divisa() = caixa.addView(risco(), LinearLayout.LayoutParams(px(128), px(1)).apply { setMargins(0, px(10), 0, px(10)) })
            pares(itens)
            divisa()
            CORES.chunked(3).forEach { tres ->
                caixa.addView(linha().apply { gravity = Gravity.CENTER; tres.forEach { (nome, c) -> addView(bolinha(nome, c), px(42), px(38)) } })
            }
            divisa()
            pares(acoes)
        }
        usar(prancheta.ferramenta)
        pintar(prancheta.cor)
        return caixa
    }

    private fun usar(id: String) {
        prancheta.ferramenta = id
        marcadas.forEach { (i, v) ->
            val sim = i == id
            v.isSelected = sim
            v.background = if (sim) forma(getColor(P.color.ativo), 12) else null
            val c = if (sim) getColor(P.color.sobre_ativo) else Color.WHITE
            (v.getChildAt(0) as ImageView).imageTintList = ColorStateList.valueOf(c)
            (v.getChildAt(1) as TextView).setTextColor(c)
        }
    }

    private fun pintar(cor: String) {
        prancheta.cor = cor
        bolinhas.forEach { (c, v) ->
            v.isSelected = c == cor
            v.background = if (c == cor) GradientDrawable().apply { shape = GradientDrawable.OVAL; setStroke(px(2), Color.WHITE) }
                .let { InsetDrawable(it, (v.tag as Int)) } else null
        }
    }

    private fun ferramenta(nome: String, img: Int, acao: () -> Unit) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        contentDescription = nome
        isFocusable = true
        addView(ImageView(context).apply { setImageResource(img) }, px(22), px(22))
        addView(TextView(context).apply { text = nome; textSize = 12f; gravity = Gravity.CENTER; setTextColor(Color.WHITE); maxLines = 1; setPadding(0, px(3), 0, 0) })
        setOnClickListener { acao() }
    }

    private fun bolinha(nome: String, cor: String): View = FrameLayout(this).apply {
        contentDescription = nome
        tag = px(5)
        addView(View(context).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL; setColor(Color.parseColor(cor)); setStroke(px(1), 0x59FFFFFF)
            }
        }, FrameLayout.LayoutParams(px(18), px(18), Gravity.CENTER))
        setOnClickListener { pintar(cor) }
        bolinhas += cor to this
    }

    private fun navegacao(): View = linha().apply {
        gravity = Gravity.CENTER
        setPadding(px(6), px(4), px(6), px(6))
        fun item(nome: String, img: Int, acao: (View) -> Unit) = LinearLayout(context).apply {
            gravity = Gravity.CENTER
            isFocusable = true
            addView(ImageView(context).apply { setImageResource(img) }, px(20), px(20))
            addView(TextView(context).apply { text = nome; textSize = 14f; setTextColor(Color.WHITE); maxLines = 1; setPadding(px(6), 0, 0, 0) })
            setPadding(px(9), 0, px(9), 0)
            setOnClickListener { acao(it) }
        }.also { addView(it, WRAP_CONTENT, px(46)) }
        item("Voltar", P.drawable.f_voltar) { ligacao?.enviar("tecla", "k" to "voltar") }
        item("Início", P.drawable.f_inicio) { ligacao?.enviar("tecla", "k" to "inicio") }
        item("Recentes", P.drawable.f_recentes) { ligacao?.enviar("tecla", "k" to "recentes") }
        extras += item("Mais", P.drawable.f_mais) { mais(it) }
    }

    private fun comandos(): View {
        val caixa = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(px(4), px(4), px(12), px(12)) }
        fun rotulo(t: String) = caixa.addView(TextView(this).apply { text = t; textSize = 13f; setTextColor(getColor(P.color.palco_suave)) },
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = px(14); bottomMargin = px(6) })
        fun par(vararg b: Pair<String, () -> Unit>) = caixa.addView(linha().apply {
            b.forEachIndexed { i, (nome, f) -> addView(botao(nome) { f() }, LinearLayout.LayoutParams(0, px(44), 1f).apply { if (i > 0) marginStart = px(8) }) }
        }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = px(8) })
        fun campo(dica: String, linhas: Int) = EditText(this).apply {
            hint = dica; textSize = 15f; setTextColor(Color.WHITE); setHintTextColor(getColor(P.color.palco_suave))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = linhas; maxLines = 4; gravity = Gravity.TOP or Gravity.START
            background = forma(getColor(P.color.palco_controle), 10).apply { setStroke(px(1), getColor(P.color.palco_risco)) }
            setPadding(px(12), px(10), px(12), px(10))
            caixa.addView(this, MATCH_PARENT, WRAP_CONTENT)
        }
        fun tecla(k: String): () -> Unit = { ligacao?.enviar("tecla", "k" to k) }

        rotulo("Atalhos")
        par("Avisos" to tecla("notificacoes"), "Painel" to tecla("ajustes_rapidos"))
        par("Volume −" to tecla("vol-"), "Volume +" to tecla("vol+"))
        par("Acender" to tecla("acordar"), "Abrir app" to { ligacao?.enviar("apps") })
        rotulo("Digitar no campo aberto")
        val texto = campo("Escreva aqui", 1)
        par("Digitar" to { if (texto.text.isNotEmpty()) ligacao?.enviar("texto", "s" to texto.text.toString()); texto.text.clear() })
        par("Apagar" to tecla("apagar"), "Enter" to tecla("enter"))
        rotulo("Recado grande na tela")
        val recado = campo("Toque onde está a seta", 2)
        par("Mostrar" to { ligacao?.enviar("aviso", "s" to recado.text.toString()) }, "Tirar" to { ligacao?.enviar("aviso", "s" to "") })
        return caixa
    }

    private fun mais(ancora: View) = PopupMenu(this, ancora).apply {
        val itens = listOf<Pair<String, () -> Unit>>(
            "Digitar no campo aberto…" to ::digitar,
            "Apagar uma letra" to { ligacao?.enviar("tecla", "k" to "apagar") },
            "Enter" to { ligacao?.enviar("tecla", "k" to "enter") },
            "Acender a tela" to { ligacao?.enviar("tecla", "k" to "acordar") },
            "Ver os avisos" to { ligacao?.enviar("tecla", "k" to "notificacoes") },
            "Aumentar o volume" to { ligacao?.enviar("tecla", "k" to "vol+") },
            "Diminuir o volume" to { ligacao?.enviar("tecla", "k" to "vol-") },
            "Abrir um app…" to { ligacao?.enviar("apps") },
            "Recado grande na tela…" to { perguntar("Recado grande na tela", "Mostrar") { ligacao?.enviar("aviso", "s" to it) } },
            "Tirar o recado" to { ligacao?.enviar("aviso", "s" to "") },
        )
        itens.forEachIndexed { i, x -> menu.add(0, i, i, x.first) }
        setOnMenuItemClickListener { itens[it.itemId].second(); true }
        show()
    }

    private fun digitar() = perguntar("Digitar no campo aberto", "Digitar") { ligacao?.enviar("texto", "s" to it) }
    private fun pedirTexto(onde: PointF) = perguntar("Escrever na tela", "Escrever") { prancheta.marca("texto", onde, it) }

    private fun perguntar(titulo: String, fazer: String, usar: (String) -> Unit) {
        val campo = EditText(this).apply { inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_MULTI_LINE }
        val caixa = FrameLayout(this).apply { setPadding(px(20), px(8), px(20), 0); addView(campo) }
        val d = AlertDialog.Builder(this).setTitle(titulo).setView(caixa)
            .setPositiveButton(fazer) { _, _ -> campo.text.toString().takeIf { it.isNotBlank() }?.let(usar) }
            .setNegativeButton("Cancelar", null).create()
        @Suppress("DEPRECATION")
        d.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        d.show()
        campo.requestFocus()
    }

    private fun mostrarApps(m: JSONObject) {
        val a = m.getJSONArray("lista")
        val l = List(a.length()) { a.getJSONObject(it) }
        AlertDialog.Builder(this).setTitle("Abrir um app")
            .setItems(l.map { it.getString("nome") }.toTypedArray()) { _, i -> ligacao?.enviar("abrir", "pkg" to l[i].getString("pkg")) }.show()
    }

    private fun px(v: Int) = (v * dp).toInt()
    private fun linha() = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
    private fun forma(c: Int, raio: Int) = GradientDrawable().apply { setColor(c); cornerRadius = raio * dp }
    private fun risco() = View(this).apply { setBackgroundColor(getColor(P.color.palco_risco)) }
    private fun rolagem(v: View) = ScrollView(this).apply { isVerticalScrollBarEnabled = false; isFillViewport = false; addView(v) }
    private fun botao(nome: String, cheio: Int? = null, acao: (View) -> Unit) = Button(this).apply {
        text = nome; isAllCaps = false; textSize = 14f; maxLines = 1
        minWidth = 0; minimumWidth = 0; minHeight = 0; minimumHeight = 0
        stateListAnimator = null
        val f = forma(getColor(cheio ?: P.color.palco_controle), 10)
        if (cheio == null) f.setStroke(px(1), getColor(P.color.palco_risco))
        background = RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), f, null)
        setTextColor(Color.WHITE)
        setPadding(px(14), 0, px(14), 0)
        setOnClickListener { acao(it) }
    }

    private companion object {
        val FERRAMENTAS = listOf(
            Triple("controlar", "Controlar", P.drawable.f_controlar), Triple("seta", "Seta", P.drawable.f_seta),
            Triple("circulo", "Círculo", P.drawable.f_circulo), Triple("retangulo", "Quadro", P.drawable.f_retangulo),
            Triple("caneta", "Caneta", P.drawable.f_caneta), Triple("destaque", "Alvo", P.drawable.f_destaque),
            Triple("numero", "Passos", P.drawable.f_numero), Triple("texto", "Texto", P.drawable.f_texto),
        )
        val CORES = listOf("Vermelho" to "#E5242B", "Azul" to "#1565D8", "Verde" to "#0B8F4D", "Amarelo" to "#F2A93B", "Roxo" to "#8E24AA", "Preto" to "#111111")
    }
}
