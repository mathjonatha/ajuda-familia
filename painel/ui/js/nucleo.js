export const { invoke, Channel } = window.__TAURI__.core;
export const { listen } = window.__TAURI__.event;
export const $ = (id) => document.getElementById(id);

export const app = {
  aparelhos: new Map(),
  atual: null,
  cfg: null,
  versoes: null,
};
export const online = (a) => a?.ligacao === 'pronta';
export const transmitindo = (a) => a?.modo === 'video' || a?.modo === 'fotos';
export const emAjuda = (a) => !!a && (a.abrindo || transmitindo(a));

let relogio;
export function dizer(t) {
  $('recado').textContent = String(t);
  clearTimeout(relogio);
  relogio = setTimeout(() => ($('recado').textContent = ''), 6000);
}
export const mandar = (msg) => app.atual && invoke('enviar', { id: app.atual.id, msg }).catch(dizer);
