package br.ajudafamilia

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject

class AppsNovos(private val ctx: Context) {
    private val p = ctx.getSharedPreferences("apps", Context.MODE_PRIVATE)
    private val pm = ctx.packageManager

    @Synchronized
    fun avisos(): JSONArray {
        val todos = runCatching { JSONArray(p.getString("avisos", "[]")) }.getOrDefault(JSONArray())
        return JSONArray(List(todos.length()) { todos.getJSONObject(it) }.filter { instalado(it.getString("pkg")) })
    }

    @Synchronized
    fun confiar(pkg: String) {
        val a = avisos()
        gravar(List(a.length()) { a.getJSONObject(it) }.filter { it.getString("pkg") != pkg })
    }

    @Synchronized
    fun conferir(quietos: Boolean): List<JSONObject> {
        val desde = p.getLong("desde", 0)
        val agora = System.currentTimeMillis()
        @Suppress("DEPRECATION")
        val novos = pm.getInstalledPackages(0).filter { it.firstInstallTime > desde }.mapNotNull { i ->
            val app = i.applicationInfo ?: return@mapNotNull null
            if (app.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0) return@mapNotNull null
            if (i.packageName.startsWith("br.ajudafamilia")) return@mapNotNull null
            val nome = app.loadLabel(pm).toString()
            val motivo = when {
                remoto(i.packageName, nome) -> "remoto"
                desde > 0 && deFora(i) -> "fora"
                else -> return@mapNotNull null
            }
            JSONObject().put("pkg", i.packageName).put("nome", nome.take(60)).put("motivo", motivo).put("em", i.firstInstallTime)
        }
        p.edit().putLong("desde", agora).apply()
        if (novos.isEmpty() || quietos) return emptyList()
        val a = avisos()
        val pacotes = novos.map { it.getString("pkg") }
        gravar(novos + List(a.length()) { a.getJSONObject(it) }.filter { it.getString("pkg") !in pacotes })
        return novos
    }

    private fun gravar(l: List<JSONObject>) = p.edit().putString("avisos", JSONArray(l.take(20)).toString()).apply()
    private fun instalado(pkg: String) = runCatching { pm.getPackageInfo(pkg, 0) }.isSuccess

    @SuppressLint("NewApi")
    private fun deFora(i: PackageInfo): Boolean {
        val origem = if (Build.VERSION.SDK_INT >= 30) runCatching { pm.getInstallSourceInfo(i.packageName) }.getOrNull() else null
        @Suppress("DEPRECATION")
        val quem = if (Build.VERSION.SDK_INT >= 30) origem?.installingPackageName else runCatching { pm.getInstallerPackageName(i.packageName) }.getOrNull()
        val arquivo = Build.VERSION.SDK_INT >= 33 && origem?.packageSource in
            setOf(PackageInstaller.PACKAGE_SOURCE_LOCAL_FILE, PackageInstaller.PACKAGE_SOURCE_DOWNLOADED_FILE)
        val doSistema = quem != null && runCatching { pm.getApplicationInfo(quem, 0).flags and ApplicationInfo.FLAG_SYSTEM != 0 }.getOrDefault(false)
        return arquivo || foraDaLoja(quem, doSistema)
    }

    companion object {
        private val REMOTOS = setOf(
            "com.anydesk.anydeskandroid", "com.teamviewer.quicksupport.market", "com.teamviewer.host.market",
            "com.teamviewer.teamviewer.market.mobile", "com.carriez.flutter_hbb", "com.sand.airdroid", "com.sand.airmirror", "com.sand.airsos",
            "com.google.chromeremotedesktop", "com.splashtop.sos", "com.splashtop.streamer.addon.knox", "com.logmein.rescuemobile",
            "com.zoho.assist", "com.zoho.assist.agent", "com.rsupport.rs.activity.rsupport", "net.christianbeier.droidvnc_ng",
            "com.remotepc.host", "com.apowersoft.mirror", "com.koushikdutta.vysor",
        )
        private val NOMES = Regex("anydesk|teamviewer|quick ?support|rustdesk|air ?droid|air ?mirror|ultraviewer|hoptodesk|supremo ?control|\\bvnc\\b|" +
            "remote (support|control|desktop|assist)|(acesso|suporte|controle|assist[eê]ncia) remot[oa]", RegexOption.IGNORE_CASE)
        private val LOJAS = setOf("com.android.vending", "com.sec.android.app.samsungapps", "com.xiaomi.mipicks", "com.xiaomi.market",
            "com.huawei.appmarket", "com.hihonor.appmarket", "com.heytap.market", "com.oppo.market", "com.vivo.appstore", "com.amazon.venezia", "org.fdroid.fdroid")

        fun remoto(pkg: String, nome: String) = pkg in REMOTOS || NOMES.containsMatchIn(nome)

        fun foraDaLoja(quem: String?, doSistema: Boolean) = when {
            quem == null || quem == "com.android.shell" || quem.contains("packageinstaller") -> true
            quem in LOJAS -> false
            else -> !doSistema
        }
    }
}
