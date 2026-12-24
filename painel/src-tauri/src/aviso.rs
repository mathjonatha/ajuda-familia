use serde::Serialize;
use std::{collections::HashMap, sync::{atomic::{AtomicU32, Ordering}, Mutex}, time::Duration};
use tauri::{AppHandle, Emitter, LogicalPosition, Manager, WebviewUrl, WebviewWindowBuilder};
use tauri_plugin_notification::NotificationExt;

const LARGURA: f64 = 420.0;
const ALTURA: f64 = 300.0;
static VEZ: AtomicU32 = AtomicU32::new(0);

#[derive(Clone, Serialize)]
pub struct Pedido {
    pub id: String,
    pub nome: String,
    pub quando: u64,
}

#[derive(Default)]
pub struct Atual(pub Mutex<Option<Pedido>>);

#[derive(Default)]
pub struct Pedidos(pub Mutex<HashMap<String, (u64, bool)>>);

pub fn mostrar(app: &AppHandle, p: Pedido) {
    let vez = VEZ.fetch_add(1, Ordering::SeqCst) + 1;
    let _ = app.notification().builder().title(format!("{} pediu ajuda", p.nome)).body("Abra o painel para ver a tela.").silent().show();
    *app.state::<Atual>().0.lock().unwrap() = Some(p.clone());
    let app = app.clone();
    std::thread::spawn(move || {
        if let Some(j) = app.get_webview_window("aviso") {
            posicionar(&app, &j);
            let _ = j.show();
            let _ = app.emit_to("aviso", "pedido", &p);
        } else if let Err(e) = criar(&app) {
            eprintln!("aviso: {e}");
        }
        for _ in 0..3 {
            if VEZ.load(Ordering::SeqCst) != vez { return }
            som();
            std::thread::sleep(Duration::from_secs(4));
        }
    });
}

pub fn fechar(app: &AppHandle) {
    VEZ.fetch_add(1, Ordering::SeqCst);
    *app.state::<Atual>().0.lock().unwrap() = None;
    if let Some(j) = app.get_webview_window("aviso") {
        let _ = j.hide();
    }
}

fn posicionar(app: &AppHandle, j: &tauri::WebviewWindow) {
    if let Some(p) = lugar(app) {
        let _ = j.set_position(p);
    }
}

fn lugar(app: &AppHandle) -> Option<LogicalPosition<f64>> {
    let m = app.primary_monitor().ok()??;
    let (a, e) = (m.work_area(), m.scale_factor());
    let (p, t) = (a.position.to_logical::<f64>(e), a.size.to_logical::<f64>(e));
    Some(LogicalPosition::new(p.x + t.width - LARGURA, p.y + t.height - ALTURA))
}

fn criar(app: &AppHandle) -> tauri::Result<()> {
    let j = WebviewWindowBuilder::new(app, "aviso", WebviewUrl::App("aviso.html".into()))
        .title("Pedido de ajuda")
        .inner_size(LARGURA, ALTURA)
        .decorations(false).transparent(true).shadow(false).resizable(false)
        .skip_taskbar(true).always_on_top(true).focused(false).visible(false)
        .build()?;
    posicionar(app, &j);
    j.show()
}

fn som() {
    use windows_sys::Win32::Media::Audio::{PlaySoundW, SND_ALIAS, SND_ASYNC};
    let nome: Vec<u16> = "Notification.Reminder\0".encode_utf16().collect();
    unsafe { PlaySoundW(nome.as_ptr(), std::ptr::null_mut(), SND_ALIAS | SND_ASYNC) };
}
