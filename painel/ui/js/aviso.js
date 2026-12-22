import { porIcones } from './icones.js';
const { invoke } = window.__TAURI__.core;
const { listen } = window.__TAURI__.event;
const cartao = document.querySelector('.cartao');
let atual = null;
porIcones();

function mostrar(p) {
  if (!p) return;
  atual = p;
  document.getElementById('titulo').textContent = `${p.nome} precisa de ajuda`;
  document.querySelector('time').textContent = new Date().toLocaleTimeString('pt-BR', { hour: '2-digit', minute: '2-digit' });
  cartao.classList.remove('sai');
  cartao.hidden = true;
  void cartao.offsetWidth;
  cartao.hidden = false;
}
async function responder(atender) {
  cartao.classList.add('sai');
  await Promise.all(cartao.getAnimations().map((a) => a.finished)).catch(() => {});
  cartao.hidden = true;
  invoke('responder_pedido', { id: atual.id, atender });
}
document.getElementById('ver').onclick = () => responder(true);
document.getElementById('depois').onclick = () => responder(false);
await listen('pedido', ({ payload }) => mostrar(payload));
mostrar(await invoke('pedido_atual'));
