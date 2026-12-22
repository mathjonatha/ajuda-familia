const j = window.__TAURI__.window.getCurrentWindow();
document.querySelectorAll('[data-janela]').forEach((b) => (b.onclick = () => j[b.dataset.janela]()));
