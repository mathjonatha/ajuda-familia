use crate::{config::{Aparelho, Config}, cripto::{Cripto, OLA}};
use futures_util::{SinkExt, StreamExt};
use serde_json::{json, Value};
use std::{sync::{Arc, Mutex}, time::Duration};
use tauri::{ipc::{Channel, InvokeResponseBody}, AppHandle, Emitter};
use tokio::{sync::mpsc, time::timeout};
use tokio_tungstenite::{connect_async, tungstenite::{self, client::IntoClientRequest, Message}};

pub type CanalVideo = Arc<Mutex<Option<Channel<InvokeResponseBody>>>>;

pub struct Ligacao {
    pub tx: mpsc::UnboundedSender<Value>,
    pub video: CanalVideo,
    tarefa: tauri::async_runtime::JoinHandle<()>,
}
impl Drop for Ligacao {
    fn drop(&mut self) {
        self.tarefa.abort();
    }
}

enum Fim {
    Caiu(String),
    Recusado(&'static str),
}

pub fn ligar(app: AppHandle, cfg: &Config, ap: &Aparelho) -> Ligacao {
    let (tx, mut rx) = mpsc::unbounded_channel();
    let video: CanalVideo = Arc::default();
    let (url, token) = (format!("{}/ws/painel/{}", cfg.servidor, ap.id), cfg.token.clone());
    let (id, chave, v) = (ap.id.clone(), ap.bytes_chave(), video.clone());
    let familiar = cfg.familiar.clone();
    let tarefa = tauri::async_runtime::spawn(async move {
        let Some(chave) = chave else { return };
        let mut falhas = 0u32;
        loop {
            avisar(&app, &id, json!({ "ligacao": "conectando" }));
            let mut entrou = false;
            match sessao(&app, &id, &url, &token, &familiar, chave, &mut rx, &v, &mut entrou).await {
                Fim::Recusado(m) => {
                    avisar(&app, &id, json!({ "ligacao": "recusada", "erro": m }));
                    return;
                }
                Fim::Caiu(m) => avisar(&app, &id, json!({ "ligacao": "caiu", "erro": m })),
            }
            falhas = if entrou { 0 } else { (falhas + 1).min(5) };
            tokio::time::sleep(Duration::from_secs(1 << falhas)).await;
        }
    });
    Ligacao { tx, video, tarefa }
}

fn avisar(app: &AppHandle, id: &str, dados: Value) {
    let _ = app.emit("aparelho", json!({ "id": id, "dados": dados }));
}

#[allow(clippy::too_many_arguments)]
async fn sessao(
    app: &AppHandle, id: &str, url: &str, token: &str, familiar: &str, chave: [u8; 32],
    rx: &mut mpsc::UnboundedReceiver<Value>, video: &CanalVideo, entrou: &mut bool,
) -> Fim {
    let Ok(mut pedido) = url.into_client_request() else { return Fim::Recusado("Endereço do servidor inválido") };
    let Ok(aut) = format!("Bearer {token}").parse() else { return Fim::Recusado("Senha do servidor inválida") };
    pedido.headers_mut().insert("Authorization", aut);
    let ws = match timeout(Duration::from_secs(15), connect_async(pedido)).await {
        Err(_) => return Fim::Caiu("O servidor não respondeu".into()),
        Ok(Err(tungstenite::Error::Http(r))) if r.status() == 401 => {
            return Fim::Recusado("O servidor recusou a senha. Confira nas configurações.")
        }
        Ok(Err(e)) => return Fim::Caiu(e.to_string()),
        Ok(Ok((ws, _))) => ws,
    };
    *entrou = true;
    let (mut saida, mut entrada) = ws.split();
    let mut cripto: Option<Cripto> = None;
    while rx.try_recv().is_ok() {}

    macro_rules! mandar {
        ($m:expr) => {
            match timeout(Duration::from_secs(20), saida.send(Message::binary($m))).await {
                Ok(Ok(())) => {}
                _ => return Fim::Caiu("A conexão com o servidor caiu".into()),
            }
        };
    }
    macro_rules! mandar_json {
        ($v:expr) => {
            if let Some(m) = cripto.as_mut().and_then(|c| c.cifrar(format!("J{}", $v).as_bytes())) { mandar!(m) }
        };
    }

    loop {
        let msg = tokio::select! {
            v = rx.recv() => match v {
                Some(v) => { mandar_json!(v); continue }
                None => return Fim::Recusado("encerrada"),
            },
            m = timeout(Duration::from_secs(140), entrada.next()) => match m {
                Ok(Some(Ok(m))) => m,
                _ => return Fim::Caiu("A conexão com o servidor caiu".into()),
            },
        };
        match msg {
            Message::Text(t) => {
                let par = serde_json::from_str::<Value>(&t).ok().and_then(|v| v["par"].as_bool()).unwrap_or(false);
                cripto = par.then(|| Cripto::novo(chave));
                if let Some(m) = cripto.as_ref().map(Cripto::ola) { mandar!(m) }
                avisar(app, id, json!({ "ligacao": if par { "conectando" } else { "ausente" } }));
            }
            Message::Binary(b) => {
                let Some(c) = cripto.as_mut() else { continue };
                if b.first() == Some(&OLA) {
                    if c.receber_ola(&b) { mandar_json!(json!({ "t": "ola", "nome": familiar })) }
                    continue;
                }
                let Some(claro) = c.decifrar(&b) else { continue };
                match claro.first() {
                    Some(b'J') => {
                        if let Ok(v) = serde_json::from_slice::<Value>(&claro[1..]) { receber(app, id, v) }
                    }
                    Some(b'V' | b'I') if claro.len() > 14 => {
                        if claro[0] == b'V' {
                            let seq = u32::from_be_bytes(claro[2..6].try_into().unwrap());
                            mandar_json!(json!({ "t": "ack", "seq": seq }));
                        }
                        if let Some(canal) = &*video.lock().unwrap() {
                            let _ = canal.send(InvokeResponseBody::Raw(claro));
                        }
                    }
                    _ => {}
                }
            }
            Message::Close(Some(f)) if u16::from(f.code) == 4001 => {
                return Fim::Recusado("Outro computador assumiu este celular. Clique em Reconectar para voltar.")
            }
            Message::Close(_) => return Fim::Caiu("O servidor encerrou a conexão".into()),
            _ => {}
        }
    }
}

fn receber(app: &AppHandle, id: &str, v: Value) {
    if v["t"] == "atendido" { crate::pedido_atendido(app, id) }
    if v["t"] == "ajuda" {
        crate::avisar_pedido(app, id);
    }
    avisar(app, id, if v["t"] == "estado" { json!({ "ligacao": "pronta", "msg": v }) } else { json!({ "msg": v }) });
}
