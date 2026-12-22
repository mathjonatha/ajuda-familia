package br.ajudafamilia

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.util.Log
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.ResponseBody
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import kotlin.concurrent.thread

class VersaoNova(val codigo: Int, val arquivo: String, val sha256: String, val tamanho: Long)

object Atualizador {
    private const val LIMITE = 60L * 1024 * 1024
    internal const val SILENCIOSO = "silencioso"
    private val http by lazy { OkHttpClient() }
    @Volatile private var ocupado = false

    var aoAvisar: ((String, String) -> Unit)? = null
    var abridor: () -> Context? = { null }

    private fun arquivo(ctx: Context) = File(ctx.cacheDir, "atualizacao.apk")
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("atualizador", Context.MODE_PRIVATE)

    private fun <T> pegar(servidor: String, token: String, nome: String, usar: (ResponseBody) -> T): T {
        require(Regex("[A-Za-z0-9._-]+").matches(nome)) { "Nome de arquivo inválido" }
        val base = servidor.replaceFirst("wss://", "https://").replaceFirst("ws://", "http://")
        val pedido = Request.Builder().url("$base/atualizacoes/$nome").header("Authorization", "Bearer $token").build()
        return http.newCall(pedido).execute().use { r ->
            check(r.isSuccessful) { "O servidor respondeu ${r.code}" }
            usar(r.body)
        }
    }

    fun consultar(servidor: String, token: String): Map<String, VersaoNova> {
        val j = JSONObject(pegar(servidor, token, "versoes.json") { it.string() })
        return j.keys().asSequence().associateWith { k ->
            j.getJSONObject(k).run { VersaoNova(getInt("codigo"), getString("arquivo"), getString("sha256"), getLong("tamanho")) }
        }
    }

    fun atualizar(ctx: Context, servidor: String, token: String, qual: String) {
        if (ocupado) return
        ocupado = true
        thread(name = "atualizacao") {
            try {
                val v = consultar(servidor, token)[qual] ?: error("Nenhuma versão publicada")
                @Suppress("DEPRECATION")
                check(v.codigo > ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionCode) { "Já está na versão mais nova" }
                baixar(ctx, servidor, token, v)
                aoAvisar?.invoke("instalando", "")
                instalar(ctx, silencioso = !prefs(ctx).getBoolean("perguntar", false))
            } catch (e: Exception) {
                Log.e("Atualizador", "não atualizou", e)
                aoAvisar?.invoke("falhou", e.message ?: "Sem conexão")
            } finally {
                ocupado = false
            }
        }
    }

    private fun baixar(ctx: Context, servidor: String, token: String, v: VersaoNova) {
        require(v.tamanho in 1..LIMITE) { "Arquivo grande demais" }
        val resumo = MessageDigest.getInstance("SHA-256")
        var total = 0L
        pegar(servidor, token, v.arquivo) { corpo ->
            arquivo(ctx).outputStream().use { saida ->
                val b = ByteArray(32 * 1024)
                val entrada = corpo.byteStream()
                while (true) {
                    val n = entrada.read(b)
                    if (n < 0) break
                    total += n
                    check(total <= v.tamanho) { "Atualização maior que o anunciado" }
                    resumo.update(b, 0, n)
                    saida.write(b, 0, n)
                }
            }
        }
        check(resumo.digest().joinToString("") { "%02x".format(it) } == v.sha256) { "A atualização chegou com defeito" }
    }

    private fun instalar(ctx: Context, silencioso: Boolean) {
        val apk = arquivo(ctx)
        val pi = ctx.packageManager.packageInstaller
        val p = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        p.setAppPackageName(ctx.packageName)
        p.setSize(apk.length())
        if (Build.VERSION.SDK_INT >= 31) p.setRequireUserAction(
            if (silencioso) PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED else PackageInstaller.SessionParams.USER_ACTION_REQUIRED)
        val id = pi.createSession(p)
        pi.openSession(id).use { s ->
            s.openWrite("app", 0, apk.length()).use { o -> apk.inputStream().use { it.copyTo(o) }; s.fsync(o) }
            val mut = if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
            s.commit(PendingIntent.getBroadcast(ctx, id,
                Intent(ctx, ResultadoInstalacao::class.java).putExtra(SILENCIOSO, silencioso),
                mut or PendingIntent.FLAG_UPDATE_CURRENT).intentSender)
        }
    }

    internal fun tentarPerguntando(ctx: Context): Boolean = runCatching {
        prefs(ctx).edit().putBoolean("perguntar", true).apply()
        instalar(ctx, silencioso = false)
    }.isSuccess
}

class ResultadoInstalacao : BroadcastReceiver() {
    override fun onReceive(ctx: Context, i: Intent) {
        when (i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_SUCCESS -> Unit
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirmar = i.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
                Atualizador.aoAvisar?.invoke("confirmar", "")
                runCatching { (Atualizador.abridor() ?: ctx).startActivity(confirmar.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            }
            else -> {
                val motivo = i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "O Android recusou"
                if (!(i.getBooleanExtra(Atualizador.SILENCIOSO, false) && Atualizador.tentarPerguntando(ctx)))
                    Atualizador.aoAvisar?.invoke("falhou", motivo)
            }
        }
    }
}
