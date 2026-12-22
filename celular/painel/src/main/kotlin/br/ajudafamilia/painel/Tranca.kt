package br.ajudafamilia.painel

import android.app.Activity
import android.app.KeyguardManager
import android.os.SystemClock

object Tranca {
    private const val CODIGO = 77
    private const val VALIDADE = 5 * 60_000L
    private var liberadaEm = 0L
    private var pedindo = false

    val aberta get() = liberadaEm > 0 && SystemClock.elapsedRealtime() - liberadaEm < VALIDADE

    @Suppress("DEPRECATION")
    fun conferir(a: Activity): Boolean {
        if (aberta) { usar(); return true }
        if (pedindo) return false
        val i = a.getSystemService(KeyguardManager::class.java)
            .createConfirmDeviceCredentialIntent("Painel da Família", "Confirme que é você")
        if (i == null) { usar(); return true }
        pedindo = true
        a.startActivityForResult(i, CODIGO)
        return false
    }

    fun resposta(codigo: Int, resultado: Int): Boolean {
        if (codigo != CODIGO) return true
        pedindo = false
        if (resultado == Activity.RESULT_OK) usar()
        return resultado == Activity.RESULT_OK
    }

    fun usar() { liberadaEm = SystemClock.elapsedRealtime() }
}
