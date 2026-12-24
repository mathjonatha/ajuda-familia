use crate::{config::{servidor_valido, Config}, cripto::aleatorio, Estado};
use aes_gcm::{aead::{Aead, KeyInit, Payload}, Aes256Gcm};
use argon2::{Algorithm, Argon2, Params, Version};
use base64::{engine::general_purpose::URL_SAFE_NO_PAD as B64, Engine};
use reqwest::{Client, Method, RequestBuilder, StatusCode};
use std::{sync::atomic::Ordering::Relaxed, time::Duration};
use tauri::{AppHandle, Manager};
use tokio::{sync::watch, time::timeout};

pub const SENHA_MINIMA: usize = 16;
const FORMATO: u8 = 1;

pub struct Segredo([u8; 64]);

impl Segredo {
    pub fn ler(t: &str) -> Option<Self> {
        Some(Self(B64.decode(t).ok()?.try_into().ok()?))
    }
    pub fn texto(&self) -> String {
        B64.encode(self.0)
    }
    fn nome(&self) -> String {
        self.0[..32].iter().map(|b| format!("{b:02x}")).collect()
    }
    fn cifra(&self) -> Aes256Gcm {
        let k: [u8; 32] = self.0[32..].try_into().unwrap();
        Aes256Gcm::new(&k.into())
    }
}

fn simples(senha: &str) -> String {
    senha.to_lowercase().chars().filter(|c| !c.is_whitespace() && *c != '-').collect()
}

pub async fn derivar(servidor: &str, senha: &str) -> Result<Segredo, String> {
    let (sal, senha) = (format!("ajuda-da-familia/copia/{servidor}"), simples(senha));
    if senha.chars().count() < SENHA_MINIMA {
        return Err(format!("A senha da família tem pelo menos {SENHA_MINIMA} letras e números."));
    }
    tauri::async_runtime::spawn_blocking(move || {
        let mut s = [0; 64];
        let p = Params::new(64 * 1024, 3, 1, Some(64)).unwrap();
        Argon2::new(Algorithm::Argon2id, Version::V0x13, p).hash_password_into(senha.as_bytes(), sal.as_bytes(), &mut s)
            .map(|_| Segredo(s)).map_err(|e| e.to_string())
    }).await.map_err(|e| e.to_string())?
}

fn fechar(c: &Config, s: &Segredo) -> Vec<u8> {
    let claro = serde_json::to_vec(&Config { copia: None, apagar: vec![], ..c.clone() }).unwrap();
    let nonce = aleatorio::<12>();
    let corpo = s.cifra().encrypt(&nonce.into(), Payload { msg: &claro, aad: &[FORMATO] }).expect("cabe na memória");
    [&[FORMATO][..], &nonce, &corpo].concat()
}

fn abrir(b: &[u8], s: &Segredo) -> Option<Config> {
    let (&FORMATO, resto) = b.split_first()? else { return None };
    let (nonce, corpo) = resto.split_first_chunk::<12>()?;
    let claro = s.cifra().decrypt(&(*nonce).into(), Payload { msg: corpo, aad: &[FORMATO] }).ok()?;
    let mut c: Config = serde_json::from_slice(&claro).ok()?;
    let inteira = servidor_valido(&c.servidor) && c.familia.is_some() && c.aparelhos.iter().chain(&c.familia).all(|a| a.bytes_chave().is_some());
    c.copia = Some(s.texto());
    inteira.then_some(c)
}

fn pedido(metodo: Method, servidor: &str, s: &Segredo) -> RequestBuilder {
    let base = servidor.replacen("ws", "http", 1);
    Client::new().request(metodo, format!("{base}/copia/{}", s.nome())).timeout(Duration::from_secs(20))
}

fn recusa(s: StatusCode) -> String {
    match s {
        StatusCode::UNAUTHORIZED | StatusCode::FORBIDDEN => "O servidor recusou a senha do servidor.".into(),
        StatusCode::TOO_MANY_REQUESTS => "Muitas tentativas seguidas. Espere um minuto e tente de novo.".into(),
        s => format!("O servidor não guardou a cópia (código {}).", s.as_u16()),
    }
}

const SEM_RESPOSTA: &str = "O servidor não respondeu. Confira o endereço e a internet.";

pub async fn guardar(c: &Config, s: &Segredo) -> Result<(), String> {
    let r = pedido(Method::PUT, &c.servidor, s).bearer_auth(&c.token).body(fechar(c, s)).send().await.map_err(|_| SEM_RESPOSTA)?;
    if r.status().is_success() { Ok(()) } else { Err(recusa(r.status())) }
}

pub async fn apagar(c: &Config, s: &Segredo) -> Result<(), String> {
    let r = pedido(Method::DELETE, &c.servidor, s).bearer_auth(&c.token).send().await.map_err(|_| SEM_RESPOSTA)?;
    if r.status().is_success() || r.status() == StatusCode::NOT_FOUND { Ok(()) } else { Err(recusa(r.status())) }
}

pub async fn buscar(servidor: &str, s: &Segredo) -> Result<Config, String> {
    let r = pedido(Method::GET, servidor, s).send().await.map_err(|_| SEM_RESPOSTA)?;
    match r.status() {
        StatusCode::OK => {}
        StatusCode::TOO_MANY_REQUESTS => return Err(recusa(r.status())),
        _ => return Err("Nenhuma família encontrada. Confira o endereço e a senha da família.".into()),
    }
    let mut c = abrir(&r.bytes().await.map_err(|_| SEM_RESPOSTA)?, s).ok_or("A cópia no servidor está danificada.")?;
    c.servidor = servidor.into();
    Ok(c)
}

pub fn manter(app: AppHandle, mut mudou: watch::Receiver<()>) {
    tauri::async_runtime::spawn(async move {
        let mut guardada = Vec::new();
        loop {
            mudou.borrow_and_update();
            let e = app.state::<Estado>();
            let c = e.cfg.lock().unwrap().clone();
            let agora = serde_json::to_vec(&c).unwrap();
            let mut falta = false;
            if let Some(s) = c.copia.as_deref().and_then(Segredo::ler) {
                if agora != guardada {
                    e.copia_em_dia.store(false, Relaxed);
                    falta = guardar(&c, &s).await.is_err();
                    if !falta { guardada = agora }
                }
                e.copia_em_dia.store(!falta, Relaxed);
                if !falta && !c.apagar.is_empty() {
                    let mut foram = vec![];
                    for v in &c.apagar {
                        let ok = match Segredo::ler(v) { Some(s) => apagar(&c, &s).await.is_ok(), None => true };
                        if ok { foram.push(v.clone()) } else { falta = true }
                    }
                    if !foram.is_empty() { let _ = e.mudar(|n| { n.apagar.retain(|v| !foram.contains(v)); Ok(()) }); }
                }
            }
            let fim = if falta {
                timeout(Duration::from_secs(60), mudou.changed()).await.is_ok_and(|r| r.is_err())
            } else {
                mudou.changed().await.is_err()
            };
            if fim { return }
        }
    });
}

#[cfg(test)]
mod testes {
    use super::*;
    use crate::config::Aparelho;

    #[tokio::test]
    async fn so_a_senha_certa_abre() {
        let sv = "wss://ajuda.exemplo.com";
        let c = Config { servidor: sv.into(), token: "segredo-visivel".into(), aparelhos: vec![Aparelho::novo("Mãe".into())],
            familia: Some(Aparelho::novo("Família".into())), ..Default::default() };
        let s = derivar(sv, "abcd-efgh-jkmn-pqrs").await.unwrap();
        let b = fechar(&c, &s);
        assert!(!b.windows(15).any(|j| j == b"segredo-visivel"));
        let igual = derivar(sv, " ABCD efgh JKMN pqrs").await.unwrap();
        let l = abrir(&b, &igual).unwrap();
        assert_eq!((&l.aparelhos[0].nome, &l.aparelhos[0].chave, &l.token), (&c.aparelhos[0].nome, &c.aparelhos[0].chave, &c.token));
        assert_eq!(l.copia, Some(s.texto()));

        for (sv, senha) in [(sv, "abcd-efgh-jkmn-pqrt"), ("wss://outro.com", "abcd-efgh-jkmn-pqrs")] {
            let outro = derivar(sv, senha).await.unwrap();
            assert_ne!(outro.nome(), s.nome());
            assert!(abrir(&b, &outro).is_none());
        }
        assert_eq!(s.nome(), "a28b95a5a4c0496479c945bf83eae63098ae37ea21d86c965cc9b092f6eb62ad");
        assert_eq!(B64.encode(s.cifra().encrypt(&[7; 12].into(), Payload { msg: b"ajuda", aad: &[FORMATO] }).unwrap()), "0a769v7F1iMPfHYy-bOrtx6mCUcU");
        let mut torto = b.clone();
        *torto.last_mut().unwrap() ^= 1;
        assert!(abrir(&torto, &s).is_none());
        assert!(derivar(sv, "curta-demais").await.is_err());
    }
}
