package br.ajudafamilia

import android.app.Activity
import android.content.Intent
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle

class PedirCapturaActivity : Activity() {
    override fun onCreate(estado: Bundle?) {
        super.onCreate(estado)
        if (estado != null) return
        val mpm = getSystemService(MediaProjectionManager::class.java)
        val pedido = if (Build.VERSION.SDK_INT >= 34)
            mpm.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
        else mpm.createScreenCaptureIntent()
        runCatching { startActivityForResult(pedido, 1) }.onFailure { finish() }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (resultCode == RESULT_OK && Build.VERSION.SDK_INT < 34) ServicoConexao.consentimento = data
        ServicoConexao.instancia?.capturaRespondida(resultCode, data)
        finish()
    }
}
