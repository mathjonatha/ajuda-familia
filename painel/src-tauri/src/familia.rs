use crate::{config::{self, Aparelho, Config}, copia::Segredo, cripto::{Cripto, OLA}, Estado};
use futures_util::{SinkExt, StreamExt};
use serde_json::{json, Value};
use std::{collections::HashMap, time::Duration};
use tauri::{AppHandle, Manager};
use tokio::{sync::watch, time::timeout};
use tokio_tungstenite::{connect_async_with_config, tungstenite::{client::IntoClientRequest, Message}};

fn atual(app: &AppHandle) -> Config {
    app.state::<Estado>().cfg.lock().unwrap().clone()
}

pub fn lista(c: &Config) -> Vec<Value> {
    c.aparelhos.iter().map(|a| json!({ "i": a.id, "n": a.nome, "k": a.chave })).collect()
}

enum Recado {
    Adicionar(Aparelho),
    Remover(String),
    Senha(String),
}

fn recado(claro: &[u8]) -> Option<Recado> {
    let v: Value = serde_json::from_slice(claro.strip_prefix(b"J")?).ok()?;
    match v["t"].as_str()? {
        "adicionar" => novo(&v).map(Recado::Adicionar),
        "remover" => Some(Recado::Remover(v["i"].as_str()?.into())),
        "senha" => Segredo::ler(v["c"].as_str()?).map(|s| Recado::Senha(s.texto())),
        _ => None,
    }
}

fn novo(v: &Value) -> Option<Aparelho> {
    let campo = |k: &str| v["a"][k].as_str().map(|s| s.trim().to_string());
    let a = Aparelho { id: campo("i")?, nome: campo("n")?, chave: campo("k")? };
    let id_ok = a.id.len() == 32 && a.id.bytes().all(|b| matches!(b, b'0'..=b'9' | b'a'..=b'f'));
    (id_ok && !a.nome.is_empty() && a.nome.chars().count() <= 40 && a.bytes_chave().is_some()).then_some(a)
}

pub fn manter(app: AppHandle, mut mudou: watch::Receiver<()>) {
    tauri::async_runtime::spawn(async move {
        loop {
            let c = atual(&app);
            match &c.familia {
                Some(f) if config::servidor_valido(&c.servidor) => {
                    sessao(&app, &c, f, &mut mudou).await;
                    tokio::time::sleep(Duration::from_secs(5)).await;
                }
                _ => if mudou.changed().await.is_err() { return },
            }
        }
    });
}

async fn sessao(app: &AppHandle, c: &Config, f: &Aparelho, mudou: &mut watch::Receiver<()>) -> Option<()> {
    let chave = f.bytes_chave()?;
    let mut pedido = format!("{}/ws/aparelho/{}", c.servidor, f.id).into_client_request().ok()?;
    pedido.headers_mut().insert("Authorization", format!("Bearer {}", c.token).parse().ok()?);
    let (ws, _) = timeout(Duration::from_secs(15), connect_async_with_config(pedido, None, true)).await.ok()?.ok()?;
    let (mut saida, mut entrada) = ws.split();
    let mut sessoes: HashMap<[u8; 4], Cripto> = HashMap::new();
    let texto = |c: &Config| format!("J{}", json!({ "t": "lista", "f": c.familiar, "a": lista(c), "c": c.copia }));

    loop {
        tokio::select! {
            r = mudou.changed() => {
                r.ok()?;
                let nova = atual(app);
                let outra = nova.familia.as_ref().map(|x| &x.id) != Some(&f.id);
                if outra || nova.servidor != c.servidor || nova.token != c.token { return None }
                let t = texto(&nova);
                for (n, s) in &mut sessoes {
                    if let Some(m) = s.cifrar(t.as_bytes()) { saida.send(Message::binary([&n[..], &m].concat())).await.ok()? }
                }
            }
            m = timeout(Duration::from_secs(140), entrada.next()) => match m.ok()??.ok()? {
                Message::Text(t) => {
                    let v: Value = serde_json::from_str(&t).ok()?;
                    let n = (v["n"].as_u64()? as u32).to_be_bytes();
                    if v["par"] == true {
                        let s = Cripto::aparelho(chave);
                        saida.send(Message::binary([&n[..], &s.ola()].concat())).await.ok()?;
                        sessoes.insert(n, s);
                    } else {
                        sessoes.remove(&n);
                    }
                }
                Message::Binary(b) => {
                    let Some((n, corpo)) = b.split_first_chunk::<4>() else { continue };
                    let Some(s) = sessoes.get_mut(n) else { continue };
                    if corpo.first() == Some(&OLA) { s.receber_ola(corpo); continue }
                    let Some(claro) = s.decifrar(corpo) else { continue };
                    match recado(&claro) {
                        Some(Recado::Adicionar(a)) => crate::receber_novo(app, a),
                        Some(Recado::Remover(id)) => crate::receber_remocao(app, &id),
                        Some(Recado::Senha(s)) => crate::receber_senha(app, s),
                        None => {}
                    }
                    if let Some(m) = s.cifrar(texto(&atual(app)).as_bytes()) {
                        saida.send(Message::binary([&n[..], &m].concat())).await.ok()?;
                    }
                }
                Message::Close(_) => return None,
                _ => {}
            },
        }
    }
}

#[cfg(test)]
mod testes {
    use super::*;
    #[test]
    fn so_aceita_celular_novo_bem_formado() {
        let a = Aparelho::novo("Avó".into());
        let msg = |i: &str, n: &str, k: &str| format!("J{}", json!({ "t": "adicionar", "a": { "i": i, "n": n, "k": k } })).into_bytes();
        let novo = |b: &[u8]| match recado(b) { Some(Recado::Adicionar(a)) => Some(a), _ => None };
        assert!(recado(b"J{\"t\":\"senha\",\"c\":\"curta\"}").is_none());
        let lido = novo(&msg(&a.id, "Avó", &a.chave)).unwrap();
        assert_eq!((lido.id, lido.nome, lido.chave), (a.id.clone(), a.nome.clone(), a.chave.clone()));
        assert!(novo(&msg("../x", "Avó", &a.chave)).is_none());
        assert!(novo(&msg(&a.id, " ", &a.chave)).is_none());
        assert!(novo(&msg(&a.id, &"x".repeat(41), &a.chave)).is_none());
        assert!(novo(&msg(&a.id, "Avó", "curta")).is_none());
        assert!(novo(b"J{\"t\":\"ola\",\"nome\":\"Tablet\"}").is_none());
    }
}
