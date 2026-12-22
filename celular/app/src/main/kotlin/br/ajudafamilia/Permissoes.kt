package br.ajudafamilia

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AppOpsManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.os.Process
import android.provider.Settings

class Passo(
    val id: String, val nome: String, val como: String, val ok: Boolean, val janela: Boolean = false,
    val alternativa: Pair<String, (Activity) -> Unit>? = null, val abrir: (Activity) -> Unit,
)

object Permissoes {
    fun faltam(ctx: Context) = passos(ctx).any { !it.ok }

    @SuppressLint("BatteryLife")
    fun passos(ctx: Context): List<Passo> {
        val cfg = Config(ctx)
        val pacote = Uri.parse("package:${ctx.packageName}")
        return buildList {
            if (Build.VERSION.SDK_INT >= 33) add(Passo("avisos", "Mostrar avisos",
                "O celular avisa quando alguém da família estiver ajudando.\n\nToque em Permitir.",
                ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED, janela = true,
            ) { a ->
                if (cfg.visto("avisos_caixa") && !a.shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS))
                    a.ir(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, a.packageName))
                else a.requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
                cfg.marcarVisto("avisos_caixa")
            })
            add(Passo("bateria", "Funcionar com a tela apagada",
                "Sem isto, o Android fecha o app para economizar bateria.\n\nToque em Permitir.",
                ctx.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName), janela = true,
            ) {
                val pedido = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, pacote)
                it.ir(Intent(pedido).setClassName("com.android.settings", "com.android.settings.fuelgauge.RequestIgnoreBatteryOptimizations"),
                    pedido, Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) })
            add(Passo("acesso", "Tocar e desenhar na tela",
                "Na próxima tela, procure “Ajuda da Família” (costuma ficar dentro de “Apps baixados”), " +
                    "ligue a chave e confirme." + if (Build.VERSION.SDK_INT >= 33)
                    "\n\nSe aparecer “Configuração restrita”, abra os dados do app pelo botão abaixo, toque nos três pontinhos e em " +
                        "“Permitir configurações restritas”. Depois tente de novo." else "",
                ServicoAcesso.instancia != null,
                alternativa = if (Build.VERSION.SDK_INT >= 33) "Abrir dados do app" to { a: Activity ->
                    a.ir(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pacote)) } else null,
            ) { a ->
                val eu = ComponentName(a, ServicoAcesso::class.java).flattenToString()
                a.ir(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                    .putExtra(":settings:fragment_args_key", eu)
                    .putExtra(":settings:show_fragment_args", Bundle().apply { putString(":settings:fragment_args_key", eu) }))
            })
            add(Passo("sobrepor", "Abrir por cima de outros apps",
                "Permite abrir a tela para a família sem ninguém tocar no celular.\n\nProcure “Ajuda da Família” e ligue a chave.",
                Settings.canDrawOverlays(ctx),
            ) { it.ir(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, pacote), Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION)) })
            if (xiaomi(ctx)) add(Passo("segundo_plano", "Abrir janelas em segundo plano",
                "Na próxima tela, toque em “Outras permissões” e ligue “Abrir novas janelas enquanto está em segundo plano”.",
                opXiaomi(ctx, 10021) ?: cfg.visto("segundo_plano"),
            ) { a ->
                cfg.marcarVisto("segundo_plano")
                a.ir(Intent("miui.intent.action.APP_PERM_EDITOR").putExtra("extra_pkgname", a.packageName),
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pacote))
            })
            telaInicioAutomatico(ctx)?.let { i -> add(Passo("inicio", "Iniciar sozinho",
                "Assim o celular continua disponível depois de desligar e ligar.\n\nProcure “Ajuda da Família” e ligue a chave.",
                (if (xiaomi(ctx)) opXiaomi(ctx, 10008) else null) ?: cfg.visto("inicio"),
            ) { a -> cfg.marcarVisto("inicio"); a.ir(i, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pacote)) }) }
            if (Build.VERSION.SDK_INT >= 26) add(Passo("atualizar", "Receber atualizações",
                "Permite que a família melhore este app de longe.\n\nLigue a chave “Permitir desta fonte”.",
                ctx.packageManager.canRequestPackageInstalls(),
            ) { it.ir(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, pacote)) })
            if (Build.VERSION.SDK_INT < 34) add(Passo("tela", "Mostrar a tela",
                "Permite que a família veja a tela durante a ajuda.\n\n" + (if (Build.VERSION.SDK_INT < 29)
                    "Marque “Não mostrar novamente” e toque em Iniciar agora." else "Toque em Iniciar agora."),
                capturaDireta(ctx) || cfg.visto("tela"),
            ) { a -> cfg.marcarVisto("tela"); a.startActivity(Intent(a, PedirCapturaActivity::class.java)) })
        }
    }

    @Suppress("DEPRECATION")
    fun capturaDireta(ctx: Context) = runCatching {
        ctx.getSystemService(AppOpsManager::class.java)
            .checkOpNoThrow("android:project_media", Process.myUid(), ctx.packageName) == AppOpsManager.MODE_ALLOWED
    }.getOrDefault(false)

    private fun Activity.ir(vararg opcoes: Intent) {
        for (i in listOf(*opcoes, Intent(Settings.ACTION_SETTINGS))) if (runCatching { startActivity(i) }.isSuccess) return
    }

    private fun xiaomi(ctx: Context) =
        Intent("miui.intent.action.APP_PERM_EDITOR").resolveActivity(ctx.packageManager) != null

    private fun opXiaomi(ctx: Context, op: Int): Boolean? = runCatching {
        val m = AppOpsManager::class.java.getMethod("checkOpNoThrow", Int::class.java, Int::class.java, String::class.java)
        m.invoke(ctx.getSystemService(AppOpsManager::class.java), op, Process.myUid(), ctx.packageName) == AppOpsManager.MODE_ALLOWED
    }.getOrNull()

    private fun telaInicioAutomatico(ctx: Context) = listOf(
        "com.miui.securitycenter" to "com.miui.permcenter.autostart.AutoStartManagementActivity",
        "com.huawei.systemmanager" to "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
        "com.hihonor.systemmanager" to "com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
        "com.coloros.safecenter" to "com.coloros.safecenter.startupapp.StartupAppListActivity",
        "com.oplus.safecenter" to "com.oplus.safecenter.startupapp.StartupAppListActivity",
        "com.vivo.permissionmanager" to "com.vivo.permissionmanager.activity.BgStartUpManagerActivity",
        "com.transsion.phonemanager" to "com.itel.autobootmanager.activity.AutoBootMgrActivity",
    ).map { Intent().setComponent(ComponentName(it.first, it.second)) }
        .firstOrNull { it.resolveActivity(ctx.packageManager) != null }
}
