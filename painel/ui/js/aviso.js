import { porIcones } from './icones.js';
import './nativo.js';
const { invoke } = window.__TAURI__.core;
const { listen } = window.__TAURI__.event;
const cartao = document.querySelector('.cartao');
let atual = null;
porIcones();

function mostrar(p) {
  if (!p) return;
  atual = p;
  document.getElementById('titulo').textContent = `${p.nome} precisa de ajuda`;
  const d = new Date(p.quando || Date.now()), dias = Math.round((new Date().setHours(0, 0, 0, 0) - new Date(d).setHours(0, 0, 0, 0)) / 864e5);
  const dia = dias < 1 ? '' : dias === 1 ? 'ontem ' : `em ${d.toLocaleDateString('pt-BR', { day: '2-digit', month: '2-digit' })} `;
  document.querySelector('time').textContent = `${dia}às ${d.toLocaleTimeString('pt-BR', { hour: '2-digit', minute: '2-digit' })}`;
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
