use crate::{alertas, config::{Aparelho, Config}, cripto::{Cripto, OLA}, voz::{self, VOZ}};
use base64::{engine::general_purpose::STANDARD as B64, Engine};
use futures_util::{SinkExt, StreamExt};
use serde_json::{json, Value};
use std::{sync::{Arc, Mutex}, time::Duration};
use tauri::{ipc::{Channel, InvokeResponseBody}, AppHandle, Emitter, Manager};
use tokio::{sync::mpsc, time::timeout};
use tokio_tungstenite::{connect_async_with_config, tungstenite::{self, client::IntoClientRequest, Message}};

pub type CanalVideo = Arc<Mutex<Option<Channel<InvokeResponseBody>>>>;

pub struct Ligacao {
    pub tx: mpsc::UnboundedSender<Value>,
    pub video: CanalVideo,
    pub som: mpsc::Sender<Vec<u8>>,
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
    let (som, mut rx_som) = mpsc::channel(8);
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
            match sessao(&app, &id, &url, &token, &familiar, chave, &mut rx, &mut rx_som, &v, &mut entrou).await {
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
    Ligacao { tx, video, som, tarefa }
}

fn avisar(app: &AppHandle, id: &str, dados: Value) {
    let _ = app.emit("aparelho", json!({ "id": id, "dados": dados }));
}

#[allow(clippy::too_many_arguments)]
async fn sessao(
    app: &AppHandle, id: &str, url: &str, token: &str, familiar: &str, chave: [u8; 32],
    rx: &mut mpsc::UnboundedReceiver<Value>, rx_som: &mut mpsc::Receiver<Vec<u8>>, video: &CanalVideo, entrou: &mut bool,
) -> Fim {
    let Ok(mut pedido) = url.into_client_request() else { return Fim::Recusado("Endereço do servidor inválido") };
    let Ok(aut) = format!("Bearer {token}").parse() else { return Fim::Recusado("Senha do servidor inválida") };
    pedido.headers_mut().insert("Authorization", aut);
    let ws = match timeout(Duration::from_secs(15), connect_async_with_config(pedido, None, true)).await {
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
    let mut minha_voz: Option<voz::Minha> = None;
    let mut cifra_voz: Option<voz::Cifra> = None;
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
                Some(mut v) => {
                    if v["t"] == "voz" {
                        cifra_voz = None;
                        minha_voz = (v["on"] == true).then(voz::Minha::nova);
                        if let Some(m) = &minha_voz { v["pub"] = B64.encode(m.publica()).into() }
                    }
                    if v["t"] == "parar" { (minha_voz, cifra_voz) = (None, None) }
                    mandar_json!(v);
                    continue
                }
                None => return Fim::Recusado("encerrada"),
            },
            Some(s) = rx_som.recv() => {
                if let Some(m) = cifra_voz.as_mut().and_then(|c| c.cifrar(&s)).and_then(|m| cripto.as_mut()?.cifrar(&m)) { mandar!(m) }
                continue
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
                (minha_voz, cifra_voz) = (None, None);
                app.state::<alertas::Vigia>().ausente(id, !par);
                if let Some(m) = cripto.as_ref().map(Cripto::ola) { mandar!(m) }
                avisar(app, id, json!({ "ligacao": if par { "conectando" } else { "ausente" }, "visto": app.state::<alertas::Vigia>().visto(id) }));
            }
            Message::Binary(b) => {
                let Some(c) = cripto.as_mut() else { continue };
                if b.first() == Some(&OLA) {
                    if c.receber_ola(&b) { mandar_json!(json!({ "t": "ola", "nome": familiar, "onde": "computador" })) }
                    continue;
                }
                let Some(claro) = c.decifrar(&b) else { continue };
                match claro.first() {
                    Some(b'J') => {
                        let Ok(mut v) = serde_json::from_slice::<Value>(&claro[1..]) else { continue };
                        if v["t"] == "voz" && v["fase"] == "ligada" {
                            let dela = v["pub"].as_str().and_then(|p| B64.decode(p).ok()).unwrap_or_default();
                            cifra_voz = minha_voz.as_ref().and_then(|m| m.combinar(&dela, &chave, true));
                            if cifra_voz.is_none() {
                                mandar_json!(json!({ "t": "voz", "on": false }));
                                v = json!({ "t": "voz", "fase": "desligada", "motivo": "A conversa não pôde ser protegida" });
                            }
                        }
                        if v["t"] == "voz" && v["fase"] == "desligada" { (minha_voz, cifra_voz) = (None, None) }
                        for r in receber(app, id, v) { mandar_json!(r) }
                    }
                    Some(b'V' | b'I') if claro.len() > 14 => {
                        let seq = u32::from_be_bytes(claro[2..6].try_into().unwrap());
                        mandar_json!(json!({ "t": if claro[0] == b'V' { "ack" } else { "visto" }, "seq": seq }));
                        if let Some(canal) = &*video.lock().unwrap() {
                            let _ = canal.send(InvokeResponseBody::Raw(claro));
                        }
                    }
                    Some(&VOZ) => {
                        let Some(som) = cifra_voz.as_mut().and_then(|c| c.decifrar(&claro)) else { continue };
                        if let Some(canal) = &*video.lock().unwrap() {
                            let _ = canal.send(InvokeResponseBody::Raw([&[VOZ][..], &som].concat()));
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

fn receber(app: &AppHandle, id: &str, v: Value) -> Vec<Value> {
    let mut respostas = vec![];
    if v["t"] == "atendido" { crate::pedido_atendido(app, id) }
    if v["t"] == "ajuda" {
        let quando = v["quando"].as_u64().unwrap_or(0);
        respostas.push(json!({ "t": "recebi", "quando": quando }));
        if !crate::avisar_pedido(app, id, quando) {
            respostas.push(json!({ "t": "recusar", "quando": quando }));
            return respostas;
        }
    }
    avisar(app, id, if v["t"] == "estado" { json!({ "ligacao": "pronta", "alertas": alertas::estado(app, id, &v), "msg": v }) } else { json!({ "msg": v }) });
    respostas
}
