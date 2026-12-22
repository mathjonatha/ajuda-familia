use aes_gcm::{aead::{Aead, KeyInit}, Aes256Gcm, Nonce};
use hkdf::Hkdf;
use sha2::Sha256;
use std::collections::HashSet;

pub const OLA: u8 = 1;
const CIFRADA: u8 = 2;

pub fn aleatorio<const N: usize>() -> [u8; N] {
    let mut b = [0; N];
    getrandom::fill(&mut b).expect("gerador do sistema");
    b
}

pub struct Cripto {
    chave: [u8; 32],
    painel: bool,
    nonce: [u8; 16],
    envio: Option<Aes256Gcm>,
    recebe: Option<Aes256Gcm>,
    enviados: u64,
    ultimo: u64,
    vistos: HashSet<[u8; 16]>,
}

impl Cripto {
    pub fn novo(chave: [u8; 32]) -> Self {
        Self::com(chave, true, aleatorio())
    }
    pub fn aparelho(chave: [u8; 32]) -> Self {
        Self::com(chave, false, aleatorio())
    }
    fn com(chave: [u8; 32], painel: bool, nonce: [u8; 16]) -> Self {
        Self { chave, painel, nonce, envio: None, recebe: None, enviados: 0, ultimo: 0, vistos: HashSet::new() }
    }
    pub fn ola(&self) -> Vec<u8> {
        [&[OLA][..], &self.nonce].concat()
    }
    pub fn receber_ola(&mut self, msg: &[u8]) -> bool {
        let Some((&OLA, resto)) = msg.split_first() else { return false };
        let Ok(outro) = <[u8; 16]>::try_from(resto) else { return false };
        if !self.vistos.insert(outro) {
            return false;
        }
        let sal = if self.painel { [self.nonce, outro] } else { [outro, self.nonce] }.concat();
        let hk = Hkdf::<Sha256>::new(Some(&sal), &self.chave);
        let derivar = |info: &str| {
            let mut k = [0u8; 32];
            hk.expand(info.as_bytes(), &mut k).unwrap();
            Aes256Gcm::new(&k.into())
        };
        let (p, a) = (derivar("painel->aparelho"), derivar("aparelho->painel"));
        let (e, r) = if self.painel { (p, a) } else { (a, p) };
        self.envio = Some(e);
        self.recebe = Some(r);
        self.ultimo = 0;
        true
    }
    pub fn cifrar(&mut self, claro: &[u8]) -> Option<Vec<u8>> {
        let c = self.envio.as_ref()?;
        self.enviados += 1;
        let corpo = c.encrypt(&nonce(self.enviados), claro).ok()?;
        Some([&[CIFRADA][..], &self.enviados.to_be_bytes(), &corpo].concat())
    }
    pub fn decifrar(&mut self, msg: &[u8]) -> Option<Vec<u8>> {
        if msg.len() < 25 || msg[0] != CIFRADA {
            return None;
        }
        let n = u64::from_be_bytes(msg[1..9].try_into().unwrap());
        if n <= self.ultimo {
            return None;
        }
        let claro = self.recebe.as_ref()?.decrypt(&nonce(n), &msg[9..]).ok()?;
        self.ultimo = n;
        Some(claro)
    }
}

fn nonce(n: u64) -> Nonce<aes_gcm::aead::consts::U12> {
    let mut b = [0u8; 12];
    b[4..].copy_from_slice(&n.to_be_bytes());
    b.into()
}

#[cfg(test)]
mod testes {
    use super::*;

    fn par() -> (Cripto, Cripto) {
        let chave = std::array::from_fn(|i| i as u8);
        let mut a = Cripto::com(chave, false, [0xA0; 16]);
        let mut p = Cripto::com(chave, true, [0xB0; 16]);
        assert!(a.receber_ola(&p.ola()) && p.receber_ola(&a.ola()));
        (a, p)
    }

    #[test]
    fn ida_e_volta_e_replay() {
        let (mut a, mut p) = par();
        let m = p.cifrar(b"oi").unwrap();
        assert_eq!(a.decifrar(&m).unwrap(), b"oi");
        assert!(a.decifrar(&m).is_none());
        assert!(!a.receber_ola(&p.ola()));
        let mut torto = a.cifrar(b"tchau").unwrap();
        *torto.last_mut().unwrap() ^= 1;
        assert!(p.decifrar(&torto).is_none());
    }

    #[test]
    fn vetor_comum() {
        let hex: String = par().1.cifrar(b"ajuda").unwrap().iter().map(|b| format!("{b:02x}")).collect();
        assert_eq!(hex, "0200000000000000014c60d740bd68790a03ec7645401b3363335b6a79c6");
    }
}
