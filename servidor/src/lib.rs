use std::{
    collections::HashMap,
    sync::{
        atomic::{AtomicU32, Ordering},
        Arc, Mutex,
    },
    time::Duration,
};

use axum::{
    body::Bytes,
    extract::{
        ws::{CloseFrame, Message, WebSocket},
        Path, State, WebSocketUpgrade,
    },
    http::{header::AUTHORIZATION, HeaderMap, StatusCode},
    response::{IntoResponse, Response},
    routing::get,
    Router,
};
use futures_util::{SinkExt, StreamExt};
use tokio::sync::mpsc;

pub const FECHADO_SUBSTITUIDO: u16 = 4001;
const TAMANHO_MAXIMO: usize = 4 * 1024 * 1024;
const FILA: usize = 128;
const PAINEIS_MAXIMO: usize = 8;
const INTERVALO_PING: Duration = Duration::from_secs(45);
const SILENCIO_MAXIMO: Duration = Duration::from_secs(140);
const ENVIO_MAXIMO: Duration = Duration::from_secs(20);

#[derive(Clone, Copy, PartialEq)]
enum Papel {
    Aparelho,
    Painel,
}

struct Ponta {
    numero: u32,
    tx: mpsc::Sender<Message>,
}

#[derive(Default)]
struct Sala {
    aparelho: Option<Ponta>,
    paineis: Vec<Ponta>,
}

impl Sala {
    fn tem(&self, papel: Papel, numero: u32) -> bool {
        match papel {
            Papel::Aparelho => self.aparelho.as_ref().is_some_and(|p| p.numero == numero),
            Papel::Painel => self.paineis.iter().any(|p| p.numero == numero),
        }
    }

    fn ao_aparelho(&mut self, msg: Message) -> bool {
        let ok = self.aparelho.as_ref().is_some_and(|p| p.tx.try_send(msg).is_ok());
        if !ok {
            self.aparelho = None;
        }
        ok
    }

    fn aos_paineis(&mut self, presente: bool) {
        self.paineis.retain(|p| p.tx.try_send(aviso_par(presente, None)).is_ok());
    }
}

struct Estado {
    token: String,
    salas: Mutex<HashMap<String, Sala>>,
    contador: AtomicU32,
}

pub fn rotas(token: String) -> Router {
    let estado = Arc::new(Estado {
        token,
        salas: Mutex::default(),
        contador: AtomicU32::new(1),
    });
    Router::new()
        .route("/saude", get(|| async { "ok" }))
        .route("/ws/{papel}/{id}", get(entrar))
        .with_state(estado)
}

fn iguais(a: &[u8], b: &[u8]) -> bool {
    a.len() == b.len() && a.iter().zip(b).fold(0u8, |d, (x, y)| d | (x ^ y)) == 0
}

async fn entrar(
    State(estado): State<Arc<Estado>>,
    Path((papel, id)): Path<(String, String)>,
    cabecalhos: HeaderMap,
    ws: WebSocketUpgrade,
) -> Response {
    let token = cabecalhos
        .get(AUTHORIZATION)
        .and_then(|v| v.to_str().ok())
        .and_then(|v| v.strip_prefix("Bearer "))
        .unwrap_or("");
    if !iguais(token.as_bytes(), estado.token.as_bytes()) {
        return StatusCode::UNAUTHORIZED.into_response();
    }
    let papel = match papel.as_str() {
        "aparelho" => Papel::Aparelho,
        "painel" => Papel::Painel,
        _ => return StatusCode::NOT_FOUND.into_response(),
    };
    if id.len() != 32 || !id.bytes().all(|b| b.is_ascii_hexdigit()) {
        return StatusCode::BAD_REQUEST.into_response();
    }
    ws.max_message_size(TAMANHO_MAXIMO)
        .max_frame_size(TAMANHO_MAXIMO)
        .on_upgrade(move |socket| atender(estado, papel, id, socket))
}

fn aviso_par(presente: bool, painel: Option<u32>) -> Message {
    Message::Text(match painel {
        Some(n) => format!("{{\"par\":{presente},\"n\":{n}}}"),
        None => format!("{{\"par\":{presente}}}"),
    }.into())
}

async fn atender(estado: Arc<Estado>, papel: Papel, id: String, socket: WebSocket) {
    let numero = estado.contador.fetch_add(1, Ordering::Relaxed);
    let (tx, mut rx) = mpsc::channel::<Message>(FILA);
    let (mut saida, mut entrada) = socket.split();

    {
        let mut salas = estado.salas.lock().unwrap();
        let sala = salas.entry(id.clone()).or_default();
        match papel {
            Papel::Aparelho => {
                if let Some(antigo) = sala.aparelho.replace(Ponta { numero, tx }) {
                    let _ = antigo.tx.try_send(Message::Close(Some(CloseFrame {
                        code: FECHADO_SUBSTITUIDO,
                        reason: "substituido".into(),
                    })));
                }
                sala.aos_paineis(true);
                let numeros: Vec<u32> = sala.paineis.iter().map(|p| p.numero).collect();
                for n in numeros {
                    sala.ao_aparelho(aviso_par(true, Some(n)));
                }
            }
            Papel::Painel => {
                if sala.paineis.len() >= PAINEIS_MAXIMO {
                    return;
                }
                let ha = sala.ao_aparelho(aviso_par(true, Some(numero)));
                let _ = tx.try_send(aviso_par(ha, None));
                sala.paineis.push(Ponta { numero, tx });
            }
        }
    }

    let escritor = async move {
        let mut ping = tokio::time::interval(INTERVALO_PING);
        ping.tick().await;
        loop {
            let msg = tokio::select! {
                m = rx.recv() => match m { Some(m) => m, None => break },
                _ = ping.tick() => Message::Ping(Default::default()),
            };
            let fim = matches!(msg, Message::Close(_));
            match tokio::time::timeout(ENVIO_MAXIMO, saida.send(msg)).await {
                Ok(Ok(())) if !fim => {}
                _ => break,
            }
        }
        let _ = tokio::time::timeout(Duration::from_secs(2), saida.close()).await;
    };

    let leitor = async {
        while let Ok(Some(Ok(msg))) = tokio::time::timeout(SILENCIO_MAXIMO, entrada.next()).await {
            match msg {
                Message::Binary(b) => {
                    let (destino, msg) = {
                        let salas = estado.salas.lock().unwrap();
                        let Some(sala) = salas.get(&id) else { break };
                        if !sala.tem(papel, numero) {
                            break;
                        }
                        match papel {
                            Papel::Painel => (
                                sala.aparelho.as_ref().map(|p| p.tx.clone()),
                                Bytes::from([&numero.to_be_bytes()[..], &b].concat()),
                            ),
                            Papel::Aparelho => {
                                let Some(n) = b.first_chunk::<4>().map(|n| u32::from_be_bytes(*n)) else { break };
                                (sala.paineis.iter().find(|p| p.numero == n).map(|p| p.tx.clone()), b.slice(4..))
                            }
                        }
                    };
                    if let Some(d) = destino {
                        let _ = d.send_timeout(Message::Binary(msg), ENVIO_MAXIMO).await;
                    }
                }
                Message::Text(_) => {
                    break;
                }
                Message::Close(_) => break,
                _ => {}
            }
        }
    };

    tokio::select! { _ = escritor => {}, _ = leitor => {} }

    let mut salas = estado.salas.lock().unwrap();
    if let Some(sala) = salas.get_mut(&id) {
        if sala.tem(papel, numero) {
            match papel {
                Papel::Aparelho => {
                    sala.aparelho = None;
                    sala.aos_paineis(false);
                }
                Papel::Painel => {
                    sala.paineis.retain(|p| p.numero != numero);
                    sala.ao_aparelho(aviso_par(false, Some(numero)));
                }
            }
        }
        if sala.aparelho.is_none() && sala.paineis.is_empty() {
            salas.remove(&id);
        }
    }
}
