use aes_gcm::{aead::{Aead, KeyInit}, Aes256Gcm};
use hkdf::Hkdf;
use p256::{ecdh::diffie_hellman, elliptic_curve::sec1::ToEncodedPoint, PublicKey, SecretKey};
use sha2::Sha256;

pub const VOZ: u8 = b'A';

pub struct Minha(SecretKey);

impl Minha {
    pub fn nova() -> Self {
        loop {
            if let Ok(s) = SecretKey::from_slice(&crate::cripto::aleatorio::<32>()) { return Self(s) }
        }
    }
    pub fn publica(&self) -> Vec<u8> {
        self.0.public_key().to_encoded_point(false).as_bytes().to_vec()
    }
    pub fn combinar(&self, outra: &[u8], chave: &[u8; 32], painel: bool) -> Option<Cifra> {
        if outra.len() != 65 || outra[0] != 4 { return None }
        let dela = PublicKey::from_sec1_bytes(outra).ok()?;
        let segredo = diffie_hellman(self.0.to_nonzero_scalar(), dela.as_affine());
        let minha = self.publica();
        let sal = if painel { [&minha[..], outra] } else { [outra, &minha[..]] }.concat();
        let hk = Hkdf::<Sha256>::new(Some(&sal), &[&segredo.raw_secret_bytes()[..], chave].concat());
        let derivar = |info: &str| {
            let mut k = [0u8; 32];
            hk.expand(info.as_bytes(), &mut k).unwrap();
            Aes256Gcm::new(&k.into())
        };
        let (p, a) = (derivar("voz painel->aparelho"), derivar("voz aparelho->painel"));
        let (envio, recebe) = if painel { (p, a) } else { (a, p) };
        Some(Cifra { envio, recebe, enviados: 0, ultimo: 0 })
    }
}

pub struct Cifra {
    envio: Aes256Gcm,
    recebe: Aes256Gcm,
    enviados: u32,
    ultimo: u32,
}

fn nonce(n: u32) -> [u8; 12] {
    let mut b = [0u8; 12];
    b[8..].copy_from_slice(&n.to_be_bytes());
    b
}

impl Cifra {
    pub fn cifrar(&mut self, som: &[u8]) -> Option<Vec<u8>> {
        self.enviados = self.enviados.checked_add(1)?;
        let corpo = self.envio.encrypt(&nonce(self.enviados).into(), som).ok()?;
        Some([&[VOZ][..], &self.enviados.to_be_bytes(), &corpo].concat())
    }
    pub fn decifrar(&mut self, m: &[u8]) -> Option<Vec<u8>> {
        if m.len() < 22 || m[0] != VOZ { return None }
        let n = u32::from_be_bytes(m[1..5].try_into().unwrap());
        if n <= self.ultimo { return None }
        let som = self.recebe.decrypt(&nonce(n).into(), &m[5..]).ok()?;
        self.ultimo = n;
        Some(som)
    }
}

#[cfg(test)]
mod testes {
    use super::*;

    #[test]
    fn vetor_comum() {
        let chave: [u8; 32] = std::array::from_fn(|i| i as u8);
        let hex = |b: &[u8]| b.iter().map(|b| format!("{b:02x}")).collect::<String>();
        let fixa = |b: u8| Minha(SecretKey::from_slice(&[b; 32]).unwrap());
        let (p, a) = (fixa(0x11), fixa(0x22));
        assert_eq!(hex(&p.publica()), "040217e617f0b6443928278f96999e69a23a4f2c152bdf6d6cdf66e5b80282d4ed194a7debcb97712d2dda3ca85aa8765a56f45fc758599652f2897c65306e5794");
        let mut fala = p.combinar(&a.publica(), &chave, true).unwrap();
        let mut ouve = a.combinar(&p.publica(), &chave, false).unwrap();
        let m = fala.cifrar(b"ajuda").unwrap();
        assert_eq!(hex(&m), "410000000173262a5cebbd5d77a0352b247fed9e548a0aa46cad");
        assert_eq!(ouve.decifrar(&m).unwrap(), b"ajuda");
        assert!(ouve.decifrar(&m).is_none());
    }

    #[test]
    fn recusa_chave_errada_e_ponto_invalido() {
        let (p, a, chave) = (Minha::nova(), Minha::nova(), [7u8; 32]);
        let m = p.combinar(&a.publica(), &chave, true).unwrap().cifrar(b"oi").unwrap();
        assert!(a.combinar(&p.publica(), &[8; 32], false).unwrap().decifrar(&m).is_none());
        assert!(a.combinar(&Minha::nova().publica(), &chave, false).unwrap().decifrar(&m).is_none());
        assert!(p.combinar(&[4; 65], &chave, true).is_none());
        assert!(p.combinar(b"curta", &chave, true).is_none());
    }
}
