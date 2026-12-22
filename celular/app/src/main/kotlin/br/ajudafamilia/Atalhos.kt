package br.ajudafamilia

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.RemoteViews

class BlocoRapido : TileService() {
    override fun onStartListening() {
        qsTile?.apply { state = Tile.STATE_INACTIVE; updateTile() }
    }
    override fun onClick() = ServicoConexao.iniciar(this, ServicoConexao.PEDIR)
}

class BotaoInicial : AppWidgetProvider() {
    override fun onUpdate(ctx: Context, gerente: AppWidgetManager, ids: IntArray) {
        val acao = if (Config(ctx).run { pareado && permitida }) ServicoConexao.intencao(ctx, ServicoConexao.PEDIR, 4)
        else PendingIntent.getActivity(ctx, 5, Intent(ctx, PrincipalActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val v = RemoteViews(ctx.packageName, R.layout.widget)
        v.setOnClickPendingIntent(android.R.id.background, acao)
        gerente.updateAppWidget(ids, v)
    }

    companion object {
        private fun eu(ctx: Context) = ComponentName(ctx, BotaoInicial::class.java)

        fun atualizar(ctx: Context) {
            val g = AppWidgetManager.getInstance(ctx) ?: return
            val ids = g.getAppWidgetIds(eu(ctx))
            if (ids.isNotEmpty()) BotaoInicial().onUpdate(ctx, g, ids)
        }
        fun podeFixar(ctx: Context) = Build.VERSION.SDK_INT >= 26 &&
            AppWidgetManager.getInstance(ctx)?.run { isRequestPinAppWidgetSupported && getAppWidgetIds(eu(ctx)).isEmpty() } == true
        fun fixar(ctx: Context) {
            if (Build.VERSION.SDK_INT >= 26) AppWidgetManager.getInstance(ctx).requestPinAppWidget(eu(ctx), null, null)
        }
    }
}
