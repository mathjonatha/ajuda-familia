package br.ajudafamilia

import android.app.AppOpsManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Process

object Fabricante {
    const val INICIO_XIAOMI = 10008
    const val JANELAS_XIAOMI = 10021

    fun xiaomi(ctx: Context) =
        Intent("miui.intent.action.APP_PERM_EDITOR").resolveActivity(ctx.packageManager) != null

    fun opXiaomi(ctx: Context, op: Int): Boolean? = runCatching {
        val m = AppOpsManager::class.java.getMethod("checkOpNoThrow", Int::class.java, Int::class.java, String::class.java)
        m.invoke(ctx.getSystemService(AppOpsManager::class.java), op, Process.myUid(), ctx.packageName) == AppOpsManager.MODE_ALLOWED
    }.getOrNull()

    fun faltaInicio(ctx: Context, jaAbriu: Boolean): Intent? {
        val ligado = (if (xiaomi(ctx)) opXiaomi(ctx, INICIO_XIAOMI) else null) ?: jaAbriu
        return if (ligado) null else inicioAutomatico(ctx)
    }

    fun inicioAutomatico(ctx: Context) = listOf(
        "com.miui.securitycenter" to "com.miui.permcenter.autostart.AutoStartManagementActivity",
        "com.huawei.systemmanager" to "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
        "com.hihonor.systemmanager" to "com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
        "com.coloros.safecenter" to "com.coloros.safecenter.startupapp.StartupAppListActivity",
        "com.oplus.safecenter" to "com.oplus.safecenter.startupapp.StartupAppListActivity",
        "com.vivo.permissionmanager" to "com.vivo.permissionmanager.activity.BgStartUpManagerActivity",
        "com.transsion.phonemanager" to "com.itel.autobootmanager.activity.AutoBootMgrActivity",
    ).map { Intent().setComponent(ComponentName(it.first, it.second)) }
        .firstOrNull { ctx.packageManager.resolveActivity(it, 0) != null }
}
