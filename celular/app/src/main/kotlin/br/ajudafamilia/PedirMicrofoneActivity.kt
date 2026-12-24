package br.ajudafamilia

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Bundle

class PedirMicrofoneActivity : Activity() {
    override fun onCreate(estado: Bundle?) {
        super.onCreate(estado)
        if (estado == null) requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
    }

    override fun onRequestPermissionsResult(codigo: Int, quais: Array<out String>, respostas: IntArray) {
        ServicoConexao.instancia?.microfoneRespondido(respostas.firstOrNull() == PackageManager.PERMISSION_GRANTED)
        finish()
    }
}
