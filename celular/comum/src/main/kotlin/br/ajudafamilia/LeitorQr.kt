package br.ajudafamilia

import android.graphics.Bitmap
import android.graphics.Color
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import com.google.zxing.qrcode.QRCodeWriter

object LeitorQr {
    private val dicas = mapOf(DecodeHintType.TRY_HARDER to true)

    fun ler(claro: ByteArray, largura: Int, altura: Int): String? = try {
        val fonte = PlanarYUVLuminanceSource(claro, largura, altura, 0, 0, largura, altura, false)
        QRCodeReader().decode(BinaryBitmap(HybridBinarizer(fonte)), dicas).text
    } catch (_: ReaderException) { null }

    fun desenhar(texto: String, lado: Int): Bitmap {
        val q = QRCodeWriter().encode(texto, BarcodeFormat.QR_CODE, lado, lado)
        val cores = IntArray(lado * lado) { if (q[it % lado, it / lado]) Color.BLACK else Color.WHITE }
        return Bitmap.createBitmap(cores, lado, lado, Bitmap.Config.ARGB_8888)
    }
}
