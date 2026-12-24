use serde::Serialize;
use std::{path::{Path, PathBuf}, sync::atomic::{AtomicBool, Ordering}, time::Duration};
use tokio::process::Command;

const PACOTE: &str = "br.ajudafamilia";

#[derive(Serialize)]
pub struct Usb {
    pub serial: String,
    pub modelo: String,
    pub estado: String,
}

static INICIEI: AtomicBool = AtomicBool::new(false);

fn anotar_servico() {
    let porta = std::net::SocketAddr::from(([127, 0, 0, 1], 5037));
    if std::net::TcpStream::connect_timeout(&porta, Duration::from_millis(200)).is_err() {
        INICIEI.store(true, Ordering::Relaxed);
    }
}

pub fn encerrar(exe: &Path) {
    if INICIEI.load(Ordering::Relaxed) {
        let mut c = std::process::Command::new(exe);
        c.arg("kill-server");
        #[cfg(windows)]
        std::os::windows::process::CommandExt::creation_flags(&mut c, 0x0800_0000);
        let _ = c.status();
    }
}

pub struct Adb {
    pub exe: PathBuf,
    pub serial: String,
}

async fn rodar(exe: &Path, args: &[&str], limite: u64) -> Result<String, String> {
    let mut c = Command::new(exe);
    c.args(args).kill_on_drop(true);
    #[cfg(windows)]
    c.creation_flags(0x0800_0000);
    let s = tokio::time::timeout(Duration::from_secs(limite), c.output()).await
        .map_err(|_| "O celular demorou demais para responder".to_string())?
        .map_err(|e| format!("Não consegui executar o adb: {e}"))?;
    let texto = format!("{}{}", String::from_utf8_lossy(&s.stdout), String::from_utf8_lossy(&s.stderr)).trim().to_string();
    if s.status.success() { Ok(texto) } else { Err(texto) }
}

pub async fn listar(exe: &Path) -> Result<Vec<Usb>, String> {
    anotar_servico();
    let t = rodar(exe, &["devices", "-l"], 20).await?;
    Ok(t.lines().skip_while(|l| !l.starts_with("List of")).skip(1).filter_map(|l| {
        let mut p = l.split_whitespace();
        let (serial, estado) = (p.next()?.to_string(), p.next()?.to_string());
        let modelo = p.find_map(|x| x.strip_prefix("model:")).unwrap_or("Celular").replace('_', " ");
        Some(Usb { serial, modelo, estado })
    }).collect())
}

impl Adb {
    async fn adb(&self, args: &[&str], limite: u64) -> Result<String, String> {
        let mut a = vec!["-s", &self.serial];
        a.extend(args);
        rodar(&self.exe, &a, limite).await
    }
    async fn shell(&self, c: &str) -> Result<String, String> {
        let r = self.adb(&["shell", c], 30).await?;
        if r.contains("Exception") || r.starts_with("Error") { Err(r.lines().next().unwrap_or("").into()) } else { Ok(r) }
    }

    pub async fn preparar(
        &self, apk: &Path, link: &str, servidor: &str, passo: impl Fn(&str, &Result<String, String>),
    ) -> Result<(), String> {
        let r = self.adb(&["install", "-r", &apk.to_string_lossy()], 180).await
            .and_then(|t| if t.contains("Success") { Ok(String::new()) } else { Err(t) })
            .or_else(|e| if e.contains("VERSION_DOWNGRADE") { Ok(String::new()) } else { Err(e) })
            .map_err(|e| if e.contains("UPDATE_INCOMPATIBLE") {
                "Já existe neste celular um app com o mesmo nome e outra assinatura. Desinstale-o no celular e tente de novo.".into()
            } else if e.contains("USER_RESTRICTED") {
                "O celular bloqueou a instalação. Aceite o aviso na tela dele; em Xiaomi, ligue também \"Instalar via USB\" nas opções do desenvolvedor.".into()
            } else { e });
        passo("Instalar ou atualizar o app", &r);
        r?;

        let r = self.acessibilidade().await;
        passo("Ligar toque e desenho (acessibilidade)", &r);
        let mut falhou = r.is_err();
        for (nome, comando) in [
            ("Religar sozinho se o sistema desligar", format!("pm grant {PACOTE} android.permission.WRITE_SECURE_SETTINGS")),
            ("Funcionar com a tela apagada", format!("dumpsys deviceidle whitelist +{PACOTE}")),
        ] {
            let r = self.shell(&comando).await;
            falhou |= r.is_err();
            passo(nome, &r);
        }
        let ops = [
            ("PROJECT_MEDIA", "Mostrar a tela sem perguntar"),
            ("SYSTEM_ALERT_WINDOW", "Abrir por cima de outros apps"),
            ("RUN_ANY_IN_BACKGROUND", "Continuar em segundo plano"),
            ("REQUEST_INSTALL_PACKAGES", "Receber atualizações de longe"),
        ];
        let _ = self.shell(&format!("pm grant {PACOTE} android.permission.POST_NOTIFICATIONS")).await;
        let _ = self.shell(&format!("pm grant {PACOTE} android.permission.RECORD_AUDIO")).await;
        let negadas = self.liberar(&ops.iter().map(|o| o.0).collect::<Vec<_>>()).await;
        for (op, nome) in &ops {
            let r = if negadas.contains(op) { Err("O celular não manteve esta permissão".to_string()) } else { Ok(String::new()) };
            falhou |= r.is_err();
            passo(nome, &r);
        }
        if let Some(porta) = servidor.strip_prefix("ws://").and_then(|h| h.rsplit(':').next()) {
            let p = format!("tcp:{porta}");
            let r = self.adb(&["reverse", &p, &p], 20).await;
            passo("Ligação de teste pelo cabo", &r);
            r?;
        }
        let r = self.shell(&format!("am start -a android.intent.action.VIEW -d '{link}' -p {PACOTE}")).await;
        passo("Enviar o convite. No celular, toque em Permitir e siga o que o app pedir", &r);
        r?;
        if !falhou { return Ok(()) }
        let xiaomi = self.shell("getprop ro.miui.ui.version.name").await.is_ok_and(|v| !v.is_empty());
        Err(if xiaomi { "Alguma permissão não foi aceita. Nas opções do desenvolvedor, ligue \"Depuração USB (configurações de segurança)\" e repita." }
            else { "Alguma permissão não foi aceita. Clique em Instalar e preparar de novo; se continuar, o app no celular mostra o que falta." }.into())
    }

    async fn liberar<'a>(&self, ops: &[&'a str]) -> Vec<&'a str> {
        let (mut negadas, mut certas) = (ops.to_vec(), 0);
        for _ in 0..12 {
            for op in &negadas {
                let _ = self.shell(&format!("appops set {PACOTE} {op} allow")).await;
            }
            tokio::time::sleep(Duration::from_millis(1200)).await;
            negadas.clear();
            for op in ops {
                let ok = self.shell(&format!("appops get {PACOTE} {op}")).await
                    .is_ok_and(|t| t.contains("allow"));
                if !ok { negadas.push(op) }
            }
            certas = if negadas.is_empty() { certas + 1 } else { 0 };
            if certas == 3 { break }
        }
        negadas
    }

    async fn acessibilidade(&self) -> Result<String, String> {
        let eu = format!("{PACOTE}/{PACOTE}.ServicoAcesso");
        let mut certas = 0;
        for _ in 0..15 {
            let atual = self.shell("settings get secure enabled_accessibility_services").await?;
            if !atual.contains(&eu) {
                let mut l: Vec<&str> = atual.split(':').filter(|s| !s.is_empty() && *s != "null" && !s.starts_with(&format!("{PACOTE}/"))).collect();
                l.push(&eu);
                self.shell(&format!("settings put secure enabled_accessibility_services '{}'", l.join(":"))).await?;
            }
            self.shell("settings put secure accessibility_enabled 1").await?;
            tokio::time::sleep(Duration::from_millis(700)).await;
            let ativo = self.adb(&["shell", &format!("dumpsys activity services {PACOTE}/.ServicoAcesso")], 20).await
                .is_ok_and(|t| t.contains("ConnectionRecord"));
            certas = if ativo { certas + 1 } else { 0 };
            if certas == 2 { return Ok(String::new()) }
        }
        Err("O celular não aceitou ligar sozinho. Abra o app nele e siga o passo “Tocar e desenhar na tela”".into())
    }
}
