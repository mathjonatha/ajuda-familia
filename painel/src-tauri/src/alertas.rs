use serde::{Deserialize, Serialize};
use serde_json::Value;
use std::{collections::{HashMap, HashSet}, path::PathBuf, sync::Mutex, time::{Duration, Instant, SystemTime, UNIX_EPOCH}};
use tauri::{AppHandle, Manager};
use tauri_plugin_notification::NotificationExt;

const SUMIDO: u64 = 12 * 3600 * 1000;

#[derive(Clone, Debug, PartialEq, Serialize)]
pub struct Alerta {
    pub chave: String,
    pub texto: String,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub app: Option<String>,
    pub nome: String,
}

fn novo(chave: impl Into<String>, texto: String) -> Alerta {
    Alerta { chave: chave.into(), texto, app: None, nome: String::new() }
}

pub fn achar(e: &Value, ativos: &HashSet<String>) -> Vec<Alerta> {
    let mut l = vec![];
    let limite = if ativos.contains("bateria") { 20 } else { 15 };
    if let Some(b) = e["bateria"].as_i64().filter(|b| (0..=limite).contains(b) && e["carregando"] != true) {
        l.push(novo("bateria", format!("Bateria em {b}%, fora da tomada")));
    }
    if let Some(g) = e["livre_gb"].as_f64().filter(|g| *g < 2.0) {
        l.push(novo("espaco", format!("Memória quase cheia: {} GB livres", format!("{g:.1}").replace('.', ","))));
    }
    let faltam: Vec<&str> = e["faltam"].as_array().into_iter().flatten().filter_map(Value::as_str).collect();
    if !faltam.is_empty() {
        l.push(novo(format!("permissao:{}", faltam.join("|")), format!("Permissão desligada: {}", faltam.join(", "))));
    } else if e["acessibilidade"] == false {
        l.push(novo("permissao:acesso", "Tocar e desenhar está desligado".into()));
    }
    for a in e["apps"].as_array().into_iter().flatten() {
        let (Some(pkg), nome) = (a["pkg"].as_str(), a["nome"].as_str().unwrap_or("")) else { continue };
        let texto = if a["motivo"] == "remoto" { format!("Instalaram “{nome}”, que deixa outra pessoa mexer no celular") }
            else { format!("Instalaram “{nome}”, que não veio da loja") };
        l.push(Alerta { chave: format!("app:{pkg}:{}", a["em"]), texto, app: Some(pkg.into()), nome: nome.into() });
    }
    l
}

#[derive(Default, Serialize, Deserialize)]
#[serde(default)]
struct Ficha {
    visto: u64,
    ativos: HashSet<String>,
    #[serde(skip)]
    antes: HashSet<String>,
    #[serde(skip)]
    ausente: Option<Instant>,
}

pub struct Vigia {
    arquivo: PathBuf,
    fichas: Mutex<HashMap<String, Ficha>>,
}

fn agora() -> u64 {
    SystemTime::now().duration_since(UNIX_EPOCH).unwrap_or_default().as_millis() as u64
}

impl Vigia {
    pub fn abrir(pasta: &std::path::Path) -> Self {
        let arquivo = pasta.join("alertas.json");
        let fichas = std::fs::read(&arquivo).ok().and_then(|b| serde_json::from_slice(&b).ok()).unwrap_or_default();
        Self { arquivo, fichas: Mutex::new(fichas) }
    }
    fn gravar(&self, f: &HashMap<String, Ficha>) {
        let _ = std::fs::write(&self.arquivo, serde_json::to_vec(f).unwrap());
    }

    fn conferir(&self, id: &str, e: &Value) -> (Vec<Alerta>, Vec<Alerta>) {
        let mut fichas = self.fichas.lock().unwrap();
        let f = fichas.entry(id.into()).or_default();
        let agora_ha = achar(e, &f.ativos);
        let firmes: Vec<_> = agora_ha.iter().filter(|a| a.app.is_some() || f.ativos.contains(&a.chave) || f.antes.contains(&a.chave)).cloned().collect();
        let novos = firmes.iter().filter(|a| !f.ativos.contains(&a.chave)).cloned().collect();
        f.antes = agora_ha.into_iter().map(|a| a.chave).collect();
        f.ativos = firmes.iter().map(|a| a.chave.clone()).collect();
        f.visto = agora();
        f.ausente = None;
        self.gravar(&fichas);
        (firmes, novos)
    }

    pub fn ausente(&self, id: &str, sim: bool) {
        self.fichas.lock().unwrap().entry(id.into()).or_default().ausente = sim.then(Instant::now);
    }
    pub fn visto(&self, id: &str) -> u64 {
        self.fichas.lock().unwrap().get(id).map_or(0, |f| f.visto)
    }
    pub fn esquecer(&self, id: &str) {
        let mut f = self.fichas.lock().unwrap();
        f.remove(id);
        self.gravar(&f);
    }

    fn sumidos(&self) -> Vec<String> {
        let mut fichas = self.fichas.lock().unwrap();
        let ids: Vec<_> = fichas.iter_mut().filter_map(|(id, f)| {
            let fora = f.ausente.is_some_and(|d| d.elapsed() > Duration::from_secs(120));
            (fora && f.visto > 0 && agora().saturating_sub(f.visto) > SUMIDO && f.ativos.insert("sumido".into())).then(|| id.clone())
        }).collect();
        if !ids.is_empty() { self.gravar(&fichas) }
        ids
    }
}

fn avisar(app: &AppHandle, id: &str, texto: &str) {
    if let Ok((_, a)) = app.state::<crate::Estado>().aparelho(id) {
        let _ = app.notification().builder().title(format!("Celular de {}", a.nome)).body(texto).show();
    }
}

pub fn estado(app: &AppHandle, id: &str, e: &Value) -> Vec<Alerta> {
    let (todos, novos) = app.state::<Vigia>().conferir(id, e);
    for a in novos { avisar(app, id, &a.texto) }
    todos
}

pub fn vigiar(app: AppHandle) {
    tauri::async_runtime::spawn(async move {
        loop {
            tokio::time::sleep(Duration::from_secs(300)).await;
            for id in app.state::<Vigia>().sumidos() {
                avisar(&app, &id, "Sem dar notícia há mais de 12 horas. Pode estar desligado ou sem internet");
            }
        }
    });
}

#[cfg(test)]
mod testes {
    use super::*;
    use serde_json::json;

    fn chaves(e: Value, ativos: &[&str]) -> Vec<String> {
        achar(&e, &ativos.iter().map(|s| s.to_string()).collect()).into_iter().map(|a| a.chave).collect()
    }

    #[test]
    fn acha_so_o_que_precisa() {
        let nada: Vec<String> = vec![];
        assert_eq!(chaves(json!({"bateria":80,"livre_gb":20,"acessibilidade":true,"faltam":[],"apps":[]}), &[]), nada);
        assert_eq!(chaves(json!({"bateria":5,"carregando":true}), &[]), nada);
        assert_eq!(chaves(json!({"bateria":-1}), &[]), nada);
        assert_eq!(chaves(json!({"bateria":15,"livre_gb":1.4}), &[]), ["bateria", "espaco"]);
        assert_eq!(chaves(json!({"bateria":18}), &[]), nada);
        assert_eq!(chaves(json!({"bateria":18}), &["bateria"]), ["bateria"]);
        assert_eq!(chaves(json!({"acessibilidade":false}), &[]), ["permissao:acesso"]);
        assert_eq!(chaves(json!({"faltam":["A","B"],"acessibilidade":false}), &[]), ["permissao:A|B"]);
        assert_eq!(chaves(json!({"apps":[{"pkg":"x.y","nome":"AnyDesk","motivo":"remoto","em":7}]}), &[]), ["app:x.y:7"]);
    }

    #[test]
    fn avisa_uma_vez_e_esquece_quando_resolve() {
        let p = std::env::temp_dir().join(format!("ajuda-alertas-{}", std::process::id()));
        std::fs::create_dir_all(&p).unwrap();
        let v = Vigia::abrir(&p);
        let (baixa, cheia) = (json!({"bateria":10}), json!({"bateria":90}));
        assert!(v.conferir("a", &baixa).1.is_empty());
        assert_eq!(v.conferir("a", &baixa).1.len(), 1);
        assert_eq!((v.conferir("a", &baixa).1.len(), v.conferir("a", &baixa).0.len()), (0, 1));
        assert!(Vigia::abrir(&p).conferir("a", &baixa).1.is_empty());
        v.conferir("a", &cheia);
        assert!(v.conferir("a", &cheia).0.is_empty());
        assert!(v.sumidos().is_empty());
        std::fs::remove_dir_all(p).unwrap();
    }
}
