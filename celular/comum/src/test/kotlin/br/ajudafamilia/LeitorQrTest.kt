package br.ajudafamilia

import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LeitorQrTest {
    private val texto = "ajudapainel://importar?d=" + "aB3_-9xZ".repeat(140)

    @Test fun leCodigoDensoEmQualquerRotacao() {
        val l = 1920; val a = 1080
        val qr = QRCodeWriter().encode(texto, BarcodeFormat.QR_CODE, 900, 900)
        for (giro in 0..3) {
            val y = ByteArray(l * a) { 190.toByte() }
            for (i in 0 until 900) for (j in 0 until 900) {
                val preto = when (giro) { 0 -> qr[i, j]; 1 -> qr[j, 899 - i]; 2 -> qr[899 - i, 899 - j]; else -> qr[899 - j, i] }
                y[(j + 90) * l + i + 500] = if (preto) 40 else 210.toByte()
            }
            assertEquals(texto, LeitorQr.ler(y, l, a))
        }
    }

    @Test fun imagemSemCodigoNaoDaErro() = assertNull(LeitorQr.ler(ByteArray(640 * 480) { (it * 31).toByte() }, 640, 480))
}
