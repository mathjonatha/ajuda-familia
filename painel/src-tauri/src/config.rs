use base64::{engine::general_purpose::URL_SAFE_NO_PAD as B64, Engine};
use serde::{Deserialize, Serialize};
use std::path::{Path, PathBuf};

#[derive(Clone, Default, Serialize, Deserialize)]
#[serde(default)]
pub struct Config {
    pub servidor: String,
    pub token: String,
    pub familiar: String,
    pub aparelhos: Vec<Aparelho>,
    pub familia: Option<Aparelho>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub copia: Option<String>,
    #[serde(skip_serializing_if = "Vec::is_empty")]
    pub apagar: Vec<String>,
}

#[derive(Clone, Serialize, Deserialize)]
pub struct Aparelho {
    pub id: String,
    pub nome: String,
    pub chave: String,
}

impl Aparelho {
    pub fn novo(nome: String) -> Self {
        let id = crate::cripto::aleatorio::<16>().iter().map(|b| format!("{b:02x}")).collect();
        Self { id, nome, chave: B64.encode(crate::cripto::aleatorio::<32>()) }
    }
    pub fn bytes_chave(&self) -> Option<[u8; 32]> {
        B64.decode(&self.chave).ok()?.try_into().ok()
    }
}

impl Config {
    pub fn trocar_copia(&mut self, nova: String) {
        self.apagar.retain(|x| *x != nova);
        if let Some(velha) = self.copia.replace(nova.clone()).filter(|v| *v != nova) { self.apagar.push(velha) }
    }
}

pub fn endereco(s: &str) -> String {
    let s = s.trim().trim_end_matches('/').to_lowercase();
    let s = s.strip_prefix("https://").unwrap_or(&s);
    if s.is_empty() || s.contains("://") { s.into() } else { format!("wss://{s}") }
}

pub fn servidor_valido(s: &str) -> bool {
    let local = ["ws://127.0.0.1:", "ws://localhost:"].iter().any(|p| {
        s.strip_prefix(p).is_some_and(|porta| porta.parse::<u16>().is_ok())
    });
    local || s.strip_prefix("wss://").is_some_and(|h| !h.is_empty() && !h.contains(['/', ' ', '?', '#', '@']))
}

fn arquivo(pasta: &Path) -> PathBuf {
    pasta.join("config.bin")
}

pub fn ler(pasta: &Path) -> Result<Config, String> {
    match std::fs::read(arquivo(pasta)) {
        Err(e) if e.kind() == std::io::ErrorKind::NotFound => Ok(Config::default()),
        Err(e) => Err(e.to_string()),
        Ok(b) => serde_json::from_slice(&dpapi(&b, false)?).map_err(|e| e.to_string()),
    }
}

pub fn gravar(pasta: &Path, c: &Config) -> Result<(), String> {
    std::fs::create_dir_all(pasta).map_err(|e| e.to_string())?;
    let cifrado = dpapi(&serde_json::to_vec(c).unwrap(), true)?;
    let tmp = pasta.join("config.tmp");
    std::fs::write(&tmp, cifrado).and_then(|_| std::fs::rename(&tmp, arquivo(pasta))).map_err(|e| e.to_string())
}

fn dpapi(dados: &[u8], proteger: bool) -> Result<Vec<u8>, String> {
    use std::ptr::{null, null_mut};
    use windows_sys::Win32::{Foundation::LocalFree, Security::Cryptography::*};
    let entrada = CRYPT_INTEGER_BLOB { cbData: dados.len() as u32, pbData: dados.as_ptr() as *mut u8 };
    let mut saida = CRYPT_INTEGER_BLOB { cbData: 0, pbData: null_mut() };
    unsafe {
        let ok = if proteger {
            CryptProtectData(&entrada, null(), null(), null(), null(), CRYPTPROTECT_UI_FORBIDDEN, &mut saida)
        } else {
            CryptUnprotectData(&entrada, null_mut(), null(), null(), null(), CRYPTPROTECT_UI_FORBIDDEN, &mut saida)
        };
        if ok == 0 {
            return Err(format!("Windows não abriu a configuração: {}", std::io::Error::last_os_error()));
        }
        let v = std::slice::from_raw_parts(saida.pbData, saida.cbData as usize).to_vec();
        LocalFree(saida.pbData as _);
        Ok(v)
    }
}

#[cfg(test)]
mod testes {
    use super::*;
    #[test]
    fn grava_cifrado_e_le_de_volta() {
        let p = std::env::temp_dir().join(format!("ajuda-teste-{}", std::process::id()));
        let c = Config { token: "segredo-visivel".into(), aparelhos: vec![Aparelho::novo("Mãe".into())], ..Default::default() };
        gravar(&p, &c).unwrap();
        let bruto = std::fs::read(arquivo(&p)).unwrap();
        assert!(!bruto.windows(15).any(|j| j == b"segredo-visivel"));
        let l = ler(&p).unwrap();
        assert_eq!(l.aparelhos[0].nome, "Mãe");
        assert!(l.aparelhos[0].bytes_chave().is_some());
        std::fs::remove_dir_all(p).unwrap();
    }
    #[test]
    fn enderecos() {
        for d in ["ajuda.exemplo.com", " https://Ajuda.exemplo.com/ ", "wss://ajuda.exemplo.com"] { assert_eq!(endereco(d), "wss://ajuda.exemplo.com") }
        assert_eq!(endereco(""), "");
        for ok in ["wss://ajuda.exemplo.com", "ws://127.0.0.1:8787"] { assert!(servidor_valido(ok)) }
        for ruim in ["ws://exemplo.com", "https://a.com", "wss://", "ws://127.0.0.1:x", "wss://a.com/x"] { assert!(!servidor_valido(ruim)) }
    }
}
