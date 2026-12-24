use crate::Estado;
use std::sync::atomic::Ordering::SeqCst;
use tauri::{AppHandle, Emitter, Manager};
use windows::{
    core::{factory, Error, HSTRING, PCWSTR, PWSTR},
    Security::Credentials::UI::{UserConsentVerificationResult as Resultado, UserConsentVerifier, UserConsentVerifierAvailability},
    Win32::{
        Foundation::{CloseHandle, ERROR_ACCOUNT_RESTRICTION, HANDLE, HWND},
        Security::{
            Credentials::{CredUIPromptForWindowsCredentialsW, CredUnPackAuthenticationBufferW, CREDUIWIN_ENUMERATE_CURRENT_USER, CREDUI_INFOW, CRED_PACK_PROTECTED_CREDENTIALS},
            EqualSid, GetTokenInformation, LogonUserW, TokenUser, LOGON32_LOGON_INTERACTIVE, LOGON32_PROVIDER_DEFAULT, TOKEN_QUERY, TOKEN_USER,
        },
        System::{Com::CoTaskMemFree, Threading::{GetCurrentProcess, OpenProcessToken}, WinRT::IUserConsentVerifierInterop},
    },
};

pub fn aberta(e: &Estado) -> Result<(), String> {
    if e.aberta.load(SeqCst) { Ok(()) } else { Err("Abra o painel com a senha do Windows.".into()) }
}

pub fn fechar(app: &AppHandle) {
    app.state::<Estado>().aberta.store(false, SeqCst);
    let _ = app.emit_to("main", "trancada", ());
}

pub fn abrir(app: &AppHandle) {
    let e = app.state::<Estado>();
    if e.aberta.load(SeqCst) || e.pedindo.swap(true, SeqCst) { return }
    let app = app.clone();
    tauri::async_runtime::spawn(async move {
        let ok = confirmar(&app, "Confirme que é você para abrir o painel").await;
        let e = app.state::<Estado>();
        e.pedindo.store(false, SeqCst);
        if ok && app.get_webview_window("main").is_some_and(|j| j.is_visible().unwrap_or(false)) {
            e.aberta.store(true, SeqCst);
            let _ = app.emit_to("main", "aberta", ());
        }
    });
}

pub async fn confirmar(app: &AppHandle, motivo: &'static str) -> bool {
    #[cfg(debug_assertions)]
    if std::env::var_os("AJUDA_SEM_TRANCA").is_some() { return true }
    let Some(janela) = app.get_webview_window("main").and_then(|j| j.hwnd().ok()).map(|h| h.0 as isize) else { return false };
    tauri::async_runtime::spawn_blocking(move || {
        let hello = UserConsentVerifier::CheckAvailabilityAsync().and_then(|o| o.join());
        if hello == Ok(UserConsentVerifierAvailability::Available) {
            return verificar(janela, motivo).is_ok_and(|r| r == Resultado::Verified);
        }
        senha(janela, motivo).unwrap_or(false)
    }).await.unwrap_or(false)
}

fn verificar(janela: isize, motivo: &str) -> windows::core::Result<Resultado> {
    let v = factory::<UserConsentVerifier, IUserConsentVerifierInterop>()?;
    let o: windows_future::IAsyncOperation<Resultado> = unsafe { v.RequestVerificationForWindowAsync(HWND(janela as _), &HSTRING::from(motivo))? };
    o.join()
}

fn largo(s: &str) -> Vec<u16> { s.encode_utf16().chain([0]).collect() }

fn senha(janela: isize, motivo: &str) -> windows::core::Result<bool> {
    let titulo = largo("Ajuda da Família");
    let mut erro = 0;
    for vez in 0..3 {
        let texto = largo(if vez == 0 { motivo } else { "A senha não confere. Tente de novo." });
        let info = CREDUI_INFOW { cbSize: size_of::<CREDUI_INFOW>() as u32, hwndParent: HWND(janela as _), pszMessageText: PCWSTR(texto.as_ptr()),
            pszCaptionText: PCWSTR(titulo.as_ptr()), ..Default::default() };
        let (mut pacote, mut dados, mut tam) = (0u32, std::ptr::null_mut(), 0u32);
        let (mut conta, mut dominio, mut segredo) = ([0u16; 514], [0u16; 338], [0u16; 257]);
        let (mut nc, mut nd, mut ns) = (conta.len() as u32, dominio.len() as u32, segredo.len() as u32);
        let lido = unsafe {
            if CredUIPromptForWindowsCredentialsW(Some(&info), erro, &mut pacote, None, 0, &mut dados, &mut tam, None, CREDUIWIN_ENUMERATE_CURRENT_USER) != 0 {
                return Ok(false);
            }
            let r = CredUnPackAuthenticationBufferW(CRED_PACK_PROTECTED_CREDENTIALS, dados, tam, Some(PWSTR(conta.as_mut_ptr())), &mut nc,
                Some(PWSTR(dominio.as_mut_ptr())), Some(&mut nd), Some(PWSTR(segredo.as_mut_ptr())), &mut ns);
            zerar(std::slice::from_raw_parts_mut(dados as *mut u8, tam as usize));
            CoTaskMemFree(Some(dados));
            r
        };
        let ok = lido.and_then(|_| entrar(&conta, &dominio, &segredo));
        zerar(&mut segredo);
        match ok {
            Ok(certa) => return Ok(certa),
            Err(e) => erro = (e.code().0 & 0xFFFF) as u32,
        }
    }
    Ok(false)
}

fn zerar<T: Default>(m: &mut [T]) {
    for x in m { unsafe { std::ptr::write_volatile(x, T::default()) } }
}

fn entrar(conta: &[u16], dominio: &[u16], senha: &[u16]) -> windows::core::Result<bool> {
    let fim = conta.iter().position(|&c| c == 0).unwrap_or(0);
    let (dom, nome) = match conta[..fim].iter().position(|&c| c == b'\\' as u16) {
        Some(i) => ([&conta[..i], &[0]].concat(), &conta[i + 1..]),
        None => (dominio.to_vec(), conta),
    };
    let dom = if dom[0] == 0 { PCWSTR::null() } else { PCWSTR(dom.as_ptr()) };
    unsafe {
        let mut dela = HANDLE::default();
        if let Err(e) = LogonUserW(PCWSTR(nome.as_ptr()), dom, PCWSTR(senha.as_ptr()), LOGON32_LOGON_INTERACTIVE, LOGON32_PROVIDER_DEFAULT, &mut dela) {
            return if senha[0] == 0 && e == Error::from(ERROR_ACCOUNT_RESTRICTION) { Ok(true) } else { Err(e) };
        }
        let mut minha = HANDLE::default();
        let r = OpenProcessToken(GetCurrentProcess(), TOKEN_QUERY, &mut minha).and_then(|_| {
            let (a, b) = (pessoa(dela)?, pessoa(minha)?);
            Ok(EqualSid((*(a.as_ptr() as *const TOKEN_USER)).User.Sid, (*(b.as_ptr() as *const TOKEN_USER)).User.Sid).is_ok())
        });
        let _ = CloseHandle(dela);
        let _ = CloseHandle(minha);
        r
    }
}

fn pessoa(token: HANDLE) -> windows::core::Result<Vec<u64>> {
    let (mut b, mut n) = (vec![0u64; 32], 0);
    unsafe { GetTokenInformation(token, TokenUser, Some(b.as_mut_ptr() as _), 256, &mut n)? }
    Ok(b)
}
