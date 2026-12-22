package br.ajudafamilia

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class InicioReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = ServicoConexao.iniciar(context)
}

class AcoesReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = ServicoConexao.iniciar(context, intent.action)
}
