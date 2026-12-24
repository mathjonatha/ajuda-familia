package br.ajudafamilia

import org.junit.Assert.*
import org.junit.Test

class AppsNovosTest {
    @Test fun reconheceAcessoRemoto() {
        assertTrue(AppsNovos.remoto("com.anydesk.anydeskandroid", "x"))
        for (n in listOf("AnyDesk", "TeamViewer QuickSupport", "RustDesk", "Suporte Remoto", "Assistência remota", "bVNC Free VNC")) assertTrue(n, AppsNovos.remoto("a.b", n))
        for (n in listOf("WhatsApp", "Controle remoto TV".replace("Controle remoto", "Remoto"), "Supreme Duelist", "Banco do Brasil", "Google Fotos")) assertFalse(n, AppsNovos.remoto("a.b", n))
    }

    @Test fun reconheceForaDaLoja() {
        for (q in listOf(null, "com.android.shell", "com.google.android.packageinstaller", "com.miui.packageinstaller")) assertTrue(AppsNovos.foraDaLoja(q, true))
        assertTrue(AppsNovos.foraDaLoja("com.whatsapp", false))
        assertFalse(AppsNovos.foraDaLoja("com.android.vending", true))
        assertFalse(AppsNovos.foraDaLoja("com.xiaomi.discover", true))
        assertFalse(AppsNovos.foraDaLoja("org.fdroid.fdroid", false))
    }
}
