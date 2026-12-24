mod adb;
mod alertas;
mod aviso;
mod config;
mod conexao;
mod copia;
mod cripto;
mod familia;
mod tranca;
mod voz;

use config::{Aparelho, Config};
use conexao::Ligacao;
use serde::Serialize;
use serde_json::{json, Value};
use std::{collections::HashMap, path::PathBuf, sync::{atomic::{AtomicBool, Ordering::Relaxed}, Mutex}};
use tauri_plugin_autostart::{MacosLauncher, ManagerExt};
use tauri_plugin_updater::UpdaterExt;
use tokio::sync::watch;
use tauri::{
    ipc::{Channel, InvokeResponseBody},
    menu::{Menu, MenuItem},
    path::BaseDirectory,
    tray::{MouseButton, TrayIconBuilder, TrayIconEvent},
    AppHandle, Emitter, Manager, State, WindowEvent,
};

struct Estado {
    pasta: PathBuf,
    cfg: Mutex<Config>,
    ligacoes: Mutex<HashMap<String, Ligacao>>,
    mudou: watch::Sender<()>,
    copia_em_dia: AtomicBool,
    aberta: AtomicBool,
    pedindo: AtomicBool,
}

type Resp<T> = Result<T, String>;

impl Estado {
    fn mudar<T>(&self, f: impl FnOnce(&mut Config) -> Resp<T>) -> Resp<T> {
        let mut atual = self.cfg.lock().unwrap();
        let mut nova = atual.clone();
        let r = f(&mut nova)?;
        config::gravar(&self.pasta, &nova)?;
        *atual = nova;
        self.mudou.send_replace(());
        Ok(r)
    }
    fn aparelho(&self, id: &str) -> Resp<(Config, Aparelho)> {
        let c = self.cfg.lock().unwrap().clone();
        let a = c.aparelhos.iter().find(|a| a.id == id).cloned().ok_or("Celular não encontrado")?;
        Ok((c, a))
    }
}

fn ligar(app: &AppHandle, id: &str) -> Resp<()> {
    let e = app.state::<Estado>();
    let (c, a) = e.aparelho(id)?;
    let mut l = e.ligacoes.lock().unwrap();
    l.remove(id);
    if config::servidor_valido(&c.servidor) {
        l.insert(id.into(), conexao::ligar(app.clone(), &c, &a));
    }
    Ok(())
}

fn ligar_todos(app: &AppHandle) {
    let ids: Vec<_> = app.state::<Estado>().cfg.lock().unwrap().aparelhos.iter().map(|a| a.id.clone()).collect();
    for id in ids {
        let _ = ligar(app, &id);
    }
}

#[derive(Serialize)]
struct Resumo {
    servidor: String,
    token: String,
    familiar: String,
    aparelhos: Vec<Value>,
    inicia_com_windows: bool,
    versao: String,
    tem_copia: bool,
    copia_em_dia: bool,
    aberta: bool,
}

const ADB: &str = "adb/adb.exe";

fn recurso(app: &AppHandle, nome: &str) -> Resp<PathBuf> {
    let p = app.path().resolve(format!("recursos/{nome}"), BaseDirectory::Resource).map_err(|e| e.to_string())?;
    Ok(PathBuf::from(p.to_string_lossy().trim_start_matches(r"\\?\")))
}

fn atualizacao(app: &AppHandle, nome: &str) -> Resp<(String, String)> {
    let e = app.state::<Estado>();
    let c = e.cfg.lock().unwrap();
    let base = c.servidor.replacen("wss://", "https://", 1).replacen("ws://", "http://", 1);
    if base.is_empty() { return Err("Configure o servidor primeiro.".into()) }
    Ok((format!("{base}/atualizacoes/{nome}"), format!("Bearer {}", c.token)))
}

#[tauri::command]
async fn versoes(app: AppHandle) -> Resp<Value> {
    let (url, aut) = atualizacao(&app, "versoes.json")?;
    let r = reqwest::Client::new().get(url).header("Authorization", aut).timeout(std::time::Duration::from_secs(15)).send().await
        .and_then(|r| r.error_for_status()).map_err(|e| e.to_string())?;
    r.json().await.map_err(|e| e.to_string())
}

async fn procurar_painel(app: &AppHandle) -> Resp<Option<tauri_plugin_updater::Update>> {
    let (url, aut) = atualizacao(app, "windows.json")?;
    app.updater_builder()
        .endpoints(vec![url.parse().map_err(|_| "Endereço inválido")?]).map_err(|e| e.to_string())?
        .header("Authorization", aut).map_err(|e| e.to_string())?
        .build().map_err(|e| e.to_string())?
        .check().await.map_err(|e| e.to_string())
}

#[tauri::command]
async fn painel_novo(app: AppHandle) -> Resp<Option<String>> {
    Ok(procurar_painel(&app).await?.map(|u| u.version))
}

#[tauri::command]
async fn atualizar_painel(app: AppHandle) -> Resp<()> {
    let u = procurar_painel(&app).await?.ok_or("Este painel já está na versão mais nova.")?;
    let pacote = u.download(|_, _| {}, || {}).await.map_err(|e| e.to_string())?;
    if let Ok(exe) = recurso(&app, ADB) { adb::encerrar(&exe) }
    u.install(pacote).map_err(|e| e.to_string())
}

#[tauri::command]
fn carregar(app: AppHandle, e: State<Estado>) -> Resumo {
    let c = e.cfg.lock().unwrap().clone();
    let aberta = tranca::aberta(&e).is_ok();
    Resumo {
        aberta,
        versao: app.package_info().version.to_string(),
        tem_copia: c.copia.is_some(),
        copia_em_dia: e.copia_em_dia.load(Relaxed),
        inicia_com_windows: app.autolaunch().is_enabled().unwrap_or(false),
        aparelhos: c.aparelhos.iter().map(|a| json!({ "id": a.id, "nome": a.nome })).collect(),
        servidor: c.servidor, token: if aberta { c.token } else { String::new() }, familiar: c.familiar,
    }
}

#[tauri::command]
async fn conectar(app: AppHandle, id: Option<String>) -> Resp<()> {
    match id {
        Some(id) => ligar(&app, &id),
        None => { ligar_todos(&app); Ok(()) }
    }
}

#[tauri::command]
async fn salvar_config(app: AppHandle, servidor: String, token: String, familiar: String, inicia_com_windows: bool) -> Resp<()> {
    tranca::aberta(&app.state::<Estado>())?;
    let servidor = config::endereco(&servidor);
    if !config::servidor_valido(&servidor) {
        return Err("Use um endereço wss://seu-dominio (ou ws://127.0.0.1:8787 para testar pelo cabo).".into());
    }
    if token.trim().len() < 24 {
        return Err("A senha do servidor precisa de pelo menos 24 caracteres.".into());
    }
    app.state::<Estado>().mudar(|c| {
        if c.servidor != servidor { c.copia = None; c.apagar.clear() }
        c.servidor = servidor;
        c.token = token.trim().into();
        c.familiar = familiar.trim().into();
        Ok(())
    })?;
    ligar_todos(&app);
    let a = app.autolaunch();
    if a.is_enabled().unwrap_or(false) != inicia_com_windows {
        if inicia_com_windows { a.enable() } else { a.disable() }.map_err(|e| e.to_string())?;
    }
    Ok(())
}

#[tauri::command]
async fn criar_copia(app: AppHandle, senha: String) -> Resp<()> {
    let e = app.state::<Estado>();
    tranca::aberta(&e)?;
    if !tranca::confirmar(&app, "Confirme que é você para mudar a senha da família").await {
        return Err("A senha não mudou: o Windows não confirmou que é você.".into());
    }
    let c = e.cfg.lock().unwrap().clone();
    if !config::servidor_valido(&c.servidor) { return Err("Configure o servidor primeiro.".into()) }
    let segredo = copia::derivar(&c.servidor, &senha).await?;
    copia::guardar(&c, &segredo).await?;
    e.mudar(|n| {
        if n.servidor != c.servidor { return Err("O servidor mudou. Tente de novo.".into()) }
        n.trocar_copia(segredo.texto());
        Ok(())
    })
}

#[tauri::command]
async fn recuperar(app: AppHandle, servidor: String, senha: String) -> Resp<usize> {
    tranca::aberta(&app.state::<Estado>())?;
    let servidor = config::endereco(&servidor);
    if !config::servidor_valido(&servidor) { return Err("Confira o endereço do servidor.".into()) }
    let nova = copia::buscar(&servidor, &copia::derivar(&servidor, &senha).await?).await?;
    let n = nova.aparelhos.len();
    app.state::<Estado>().mudar(|c| {
        if !c.aparelhos.is_empty() { return Err("Este computador já tem celulares. A recuperação é para uma instalação nova.".into()) }
        *c = nova;
        Ok(())
    })?;
    Ok(n)
}

pub(crate) fn avisar_pedido(app: &AppHandle, id: &str, quando: u64) -> bool {
    let antes = {
        let p = app.state::<aviso::Pedidos>();
        let mut p = p.0.lock().unwrap();
        match p.get(id) {
            Some(&(q, recusado)) if q == quando => Some(recusado),
            _ => { p.insert(id.into(), (quando, false)); None }
        }
    };
    if antes == Some(true) { return false }
    if antes.is_none() {
        if let Ok((_, a)) = app.state::<Estado>().aparelho(id) {
            aviso::mostrar(app, aviso::Pedido { id: a.id, nome: a.nome, quando });
        }
    }
    true
}

pub(crate) fn pedido_atendido(app: &AppHandle, id: &str) {
    app.state::<aviso::Pedidos>().0.lock().unwrap().retain(|k, p| k != id || p.1);
    if aviso_de(app, id) { aviso::fechar(app); chamar_proximo(app) }
}

fn aviso_de(app: &AppHandle, id: &str) -> bool {
    app.state::<aviso::Atual>().0.lock().unwrap().as_ref().is_some_and(|p| p.id == id)
}

fn chamar_proximo(app: &AppHandle) {
    let mut espera: Vec<_> = app.state::<aviso::Pedidos>().0.lock().unwrap().iter()
        .filter(|(_, p)| !p.1).map(|(id, p)| (p.0, id.clone())).collect();
    espera.sort();
    if let Some((quando, a)) = espera.into_iter().find_map(|(q, id)| app.state::<Estado>().aparelho(&id).ok().map(|(_, a)| (q, a))) {
        aviso::mostrar(app, aviso::Pedido { id: a.id, nome: a.nome, quando });
    }
}

#[tauri::command]
fn pedido_atual(p: State<aviso::Atual>) -> Option<aviso::Pedido> {
    p.0.lock().unwrap().clone()
}

#[tauri::command]
async fn responder_pedido(app: AppHandle, id: String, atender: bool) {
    aviso::fechar(&app);
    if atender {
        mostrar(&app);
        let _ = app.emit_to("main", "atender", id);
        return;
    }
    let quando = app.state::<aviso::Pedidos>().0.lock().unwrap().get_mut(&id).map(|p| { p.1 = true; p.0 });
    if let (Some(q), Some(l)) = (quando, app.state::<Estado>().ligacoes.lock().unwrap().get(&id)) {
        let _ = l.tx.send(json!({ "t": "recusar", "quando": q }));
    }
    let _ = app.emit("aparelho", json!({ "id": id, "dados": { "msg": { "t": "atendido" } } }));
    chamar_proximo(&app);
}

#[tauri::command]
fn fechar_pedido(app: AppHandle, id: String) {
    if aviso_de(&app, &id) { aviso::fechar(&app) }
    pedido_atendido(&app, &id)
}

#[tauri::command]
fn voz_enviar(e: State<Estado>, pedido: tauri::ipc::Request<'_>) -> Resp<()> {
    tranca::aberta(&e)?;
    let id = pedido.headers().get("id").and_then(|v| v.to_str().ok()).ok_or("Sem celular")?;
    let tauri::ipc::InvokeBody::Raw(som) = pedido.body() else { return Err("Formato inesperado".into()) };
    if let Some(l) = e.ligacoes.lock().unwrap().get(id) { let _ = l.som.try_send(som.clone()); }
    Ok(())
}

#[tauri::command]
fn convite_painel(e: State<Estado>) -> Resp<String> {
    tranca::aberta(&e)?;
    use base64::{engine::general_purpose::URL_SAFE_NO_PAD, Engine};
    let c = e.cfg.lock().unwrap().clone();
    if c.aparelhos.is_empty() { return Err("Adicione um celular primeiro.".into()) }
    let sala = c.familia.as_ref().map(|f| json!({ "i": f.id, "k": f.chave }));
    let d = URL_SAFE_NO_PAD.encode(json!({ "s": c.servidor, "t": c.token, "f": c.familiar, "a": familia::lista(&c), "g": sala, "c": c.copia }).to_string());
    qr(&format!("ajudapainel://importar?d={d}"))
}

fn qr(texto: &str) -> Resp<String> {
    let q = qrcode::QrCode::with_error_correction_level(texto, qrcode::EcLevel::L).map_err(|_| "Há celulares demais para um código só.")?;
    Ok(q.render::<qrcode::render::svg::Color>().min_dimensions(300, 300).build())
}

#[tauri::command]
async fn adicionar(app: AppHandle, nome: String) -> Resp<String> {
    tranca::aberta(&app.state::<Estado>())?;
    let nome = nome.trim().to_string();
    if nome.is_empty() { return Err("Dê um nome ao celular.".into()) }
    let id = app.state::<Estado>().mudar(|c| {
        if !config::servidor_valido(&c.servidor) { return Err("Configure o servidor primeiro.".into()) }
        let a = Aparelho::novo(nome);
        let id = a.id.clone();
        c.aparelhos.push(a);
        Ok(id)
    })?;
    ligar(&app, &id)?;
    Ok(id)
}

pub(crate) fn receber_novo(app: &AppHandle, a: Aparelho) {
    let id = a.id.clone();
    let r = app.state::<Estado>().mudar(|c| {
        if c.aparelhos.iter().any(|x| x.id == a.id) { return Err(String::new()) }
        c.aparelhos.push(a);
        Ok(())
    });
    if r.is_ok() {
        let _ = app.emit("lista", id);
    }
}

#[tauri::command]
fn renomear(e: State<Estado>, id: String, nome: String) -> Resp<()> {
    tranca::aberta(&e)?;
    let nome = nome.trim().to_string();
    if nome.is_empty() { return Err("Dê um nome ao celular.".into()) }
    e.mudar(|c| {
        c.aparelhos.iter_mut().find(|a| a.id == id).ok_or("Celular não encontrado")?.nome = nome;
        Ok(())
    })
}

#[tauri::command]
async fn remover(app: AppHandle, e: State<'_, Estado>, id: String, senha: String) -> Resp<()> {
    tranca::aberta(&e)?;
    let c = e.cfg.lock().unwrap().clone();
    if let Some(certa) = &c.copia {
        if copia::derivar(&c.servidor, &senha).await.ok().map(|s| s.texto()).as_ref() != Some(certa) {
            return Err("Esta não é a senha da família.".into());
        }
    }
    tirar(&e, &id)?;
    app.state::<alertas::Vigia>().esquecer(&id);
    Ok(())
}

fn tirar(e: &Estado, id: &str) -> Resp<()> {
    e.mudar(|c| { c.aparelhos.retain(|a| a.id != id); Ok(()) })?;
    e.ligacoes.lock().unwrap().remove(id);
    Ok(())
}

pub(crate) fn receber_remocao(app: &AppHandle, id: &str) {
    let e = app.state::<Estado>();
    if e.aparelho(id).is_ok() && tirar(&e, id).is_ok() {
        app.state::<alertas::Vigia>().esquecer(id);
        pedido_atendido(app, id);
        let _ = app.emit("lista", ());
    }
}

pub(crate) fn receber_senha(app: &AppHandle, nova: String) {
    let _ = app.state::<Estado>().mudar(|c| {
        if c.copia.as_ref() == Some(&nova) { return Err(String::new()) }
        c.trocar_copia(nova);
        Ok(())
    });
}

fn link(c: &Config, a: &Aparelho) -> String {
    let cod = |s: &str| s.bytes().map(|b| match b {
        b'a'..=b'z' | b'A'..=b'Z' | b'0'..=b'9' | b'-' | b'_' | b'.' => (b as char).to_string(),
        _ => format!("%{b:02X}"),
    }).collect::<String>();
    format!("ajudafamilia://parear?s={}&i={}&k={}&t={}&n={}", cod(&c.servidor), a.id, a.chave, cod(&c.token), cod(&c.familiar))
}

#[tauri::command]
fn convite(e: State<Estado>, id: String) -> Resp<String> {
    tranca::aberta(&e)?;
    let (c, a) = e.aparelho(&id)?;
    qr(&link(&c, &a))
}

#[tauri::command]
fn enviar(e: State<Estado>, id: String, msg: Value) -> Resp<()> {
    if msg["t"] != "parar" { tranca::aberta(&e)? }
    e.ligacoes.lock().unwrap().get(&id).and_then(|l| l.tx.send(msg).ok()).ok_or("Sem ligação com este celular".into())
}

#[tauri::command]
fn assistir(e: State<Estado>, id: String, canal: Channel<InvokeResponseBody>) -> Resp<()> {
    tranca::aberta(&e)?;
    let l = e.ligacoes.lock().unwrap();
    *l.get(&id).ok_or("Sem ligação com este celular")?.video.lock().unwrap() = Some(canal);
    Ok(())
}

#[tauri::command]
async fn usb_listar(app: AppHandle) -> Resp<Vec<adb::Usb>> {
    adb::listar(&recurso(&app, ADB)?).await
}

#[tauri::command]
async fn usb_preparar(app: AppHandle, e: State<'_, Estado>, id: String, serial: String) -> Resp<()> {
    tranca::aberta(&e)?;
    let exe = recurso(&app, ADB)?;
    let (c, a) = e.aparelho(&id)?;
    let apk = recurso(&app, "ajuda-da-familia.apk")?;
    if !apk.is_file() { return Err(format!("O app do celular não está em {}", apk.display())) }
    adb::Adb { exe, serial }.preparar(&apk, &link(&c, &a), &c.servidor, |nome, r| {
        let _ = app.emit("preparo", json!({ "nome": nome, "ok": r.is_ok(), "erro": r.as_ref().err() }));
    }).await
}

#[tauri::command]
fn destrancar(app: AppHandle) { tranca::abrir(&app) }

fn mostrar(app: &AppHandle) {
    if let Some(j) = app.get_webview_window("main") {
        let _ = j.show();
        let _ = j.unminimize();
        let _ = j.set_focus();
        tranca::abrir(app);
    }
}

pub fn executar() {
    tauri::Builder::default()
        .plugin(tauri_plugin_single_instance::init(|app, _, _| mostrar(app)))
        .plugin(tauri_plugin_notification::init())
        .plugin(tauri_plugin_updater::Builder::new().build())
        .plugin(tauri_plugin_autostart::init(MacosLauncher::LaunchAgent, Some(vec!["--escondido"])))
        .setup(|app| {
            app.manage(aviso::Atual::default());
            app.manage(aviso::Pedidos::default());
            let pasta = app.path().app_config_dir()?;
            app.manage(alertas::Vigia::abrir(&pasta));
            let mut cfg = config::ler(&pasta)?;
            if cfg.familia.is_none() {
                cfg.familia = Some(Aparelho::novo("Família".into()));
                config::gravar(&pasta, &cfg)?;
            }
            let (mudou, ouvinte) = watch::channel(());
            app.manage(Estado { pasta, cfg: Mutex::new(cfg), ligacoes: Mutex::default(), mudou, copia_em_dia: AtomicBool::new(false), aberta: AtomicBool::new(false), pedindo: AtomicBool::new(false) });
            alertas::vigiar(app.handle().clone());
            copia::manter(app.handle().clone(), ouvinte.clone());
            familia::manter(app.handle().clone(), ouvinte);
            let abrir = MenuItem::with_id(app, "abrir", "Abrir", true, None::<&str>)?;
            let sair = MenuItem::with_id(app, "sair", "Sair", true, None::<&str>)?;
            TrayIconBuilder::new()
                .icon(app.default_window_icon().unwrap().clone())
                .tooltip("Ajuda da Família")
                .menu(&Menu::with_items(app, &[&abrir, &sair])?)
                .show_menu_on_left_click(false)
                .on_menu_event(|app, ev| match ev.id.as_ref() {
                    "abrir" => mostrar(app),
                    "sair" => {
                        if let Ok(exe) = recurso(app, ADB) { adb::encerrar(&exe) }
                        app.exit(0)
                    }
                    _ => {}
                })
                .on_tray_icon_event(|t, ev| {
                    if let TrayIconEvent::Click { button: MouseButton::Left, .. } = ev { mostrar(t.app_handle()) }
                })
                .build(app)?;
            if !std::env::args().any(|a| a == "--escondido") { mostrar(app.handle()) }
            Ok(())
        })
        .on_window_event(|j, ev| {
            if j.label() != "main" { return }
            if let WindowEvent::CloseRequested { api, .. } = ev {
                api.prevent_close();
                let _ = j.hide();
                let _ = j.emit("escondida", ());
                tranca::fechar(j.app_handle());
            }
        })
        .invoke_handler(tauri::generate_handler![
            carregar, conectar, salvar_config, adicionar, remover, convite, enviar, assistir, usb_listar, usb_preparar,
            renomear, versoes, painel_novo, atualizar_painel, pedido_atual, responder_pedido, fechar_pedido, voz_enviar, convite_painel,
            criar_copia, recuperar, destrancar
        ])
        .run(tauri::generate_context!())
        .expect("falha ao abrir o painel");
}
