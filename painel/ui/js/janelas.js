import { $, app, dizer, invoke, listen, mandar, online } from './nucleo.js';
import { botao, passo } from './componentes.js';

let recarregar, escolher, atualizar, reconectar;
export function ligarJanelas(f) { ({ recarregar, escolher, atualizar, reconectar } = f); }
const erroEm = (id, e) => { $(id).querySelector('.erro').textContent = e ? String(e) : ''; };

export function configurar(motivo) {
  const f = $('fConfig'), c = app.cfg;
  for (const k of ['familiar', 'servidor', 'token']) f[k].value = c[k];
  f.inicia_com_windows.checked = c.servidor ? c.inicia_com_windows : true;
  $('versao').textContent = `Versão ${c.versao}`;
  erroEm('dConfig', motivo);
  $('dConfig').showModal();
}
$('btGerar').onclick = async () => {
  const s = [...crypto.getRandomValues(new Uint8Array(24))].map((b) => b.toString(16).padStart(2, '0')).join('');
  $('fConfig').token.value = s;
  try { await navigator.clipboard.writeText(s); dizer('Senha copiada. Use a mesma no servidor.'); } catch { dizer('Senha gerada, mas não consegui copiar.'); }
};
$('fConfig').onsubmit = async (e) => {
  e.preventDefault();
  try {
    const f = e.target;
    await invoke('salvar_config', { servidor: f.servidor.value, token: f.token.value, familiar: f.familiar.value, iniciaComWindows: f.inicia_com_windows.checked });
    await recarregar();
    $('dConfig').close();
  } catch (x) { erroEm('dConfig', x); }
};

export function adicionar() {
  if (!app.cfg.servidor) return configurar('Primeiro informe o servidor.');
  $('fNovo').reset(); erroEm('dNovo'); $('dNovo').showModal();
}
$('fNovo').onsubmit = async (e) => {
  e.preventDefault();
  try {
    const id = await invoke('adicionar', { nome: e.target.nome.value });
    await recarregar();
    $('dNovo').close();
    escolher(app.aparelhos.get(id));
    preparar();
  } catch (x) { erroEm('dNovo', x); }
};

export function editar() {
  const a = app.atual, e = a.estado, novo = app.versoes?.app?.codigo ?? 0;
  $('eNome').value = a.nome;
  $('eDados').textContent = e ? `${e.modelo} · Android ${e.android} · app versão ${e.versao}` : 'Este celular ainda não se conectou.';
  document.querySelector('[data-editar=atualizar]').disabled = !online(a) || e.versao >= novo;
  erroEm('dEditar');
  $('dEditar').showModal();
}
$('fEditar').onsubmit = async (e) => {
  e.preventDefault();
  try {
    await invoke('renomear', { id: app.atual.id, nome: e.target.nome.value });
    await recarregar();
    $('dEditar').close();
    dizer('Nome salvo.');
  } catch (x) { erroEm('dEditar', x); }
};
document.querySelectorAll('[data-editar]').forEach((b) => (b.onclick = () => {
  $('dEditar').close();
  ({ reconectar, atualizar, preparar, remover })[b.dataset.editar]();
}));

export async function preparar() {
  $('passos').replaceChildren(); erroEm('dPreparar'); $('qr').replaceChildren();
  $('dPreparar').querySelector('details').open = false;
  $('dPreparar').showModal();
  procurarUsb();
  const svg = await invoke('convite', { id: app.atual.id }).catch((e) => { erroEm('dPreparar', e); return ''; });
  if (svg) desenharQr($('qr'), svg);
}
function desenharQr(onde, svg) {
  onde.replaceChildren(document.importNode(new DOMParser().parseFromString(svg, 'image/svg+xml').documentElement, true));
}
async function procurarUsb() {
  erroEm('dPreparar');
  $('btPreparar').disabled = true;
  try {
    const l = await invoke('usb_listar');
    $('usb').replaceChildren(...l.map((u) => {
      const falta = { unauthorized: ' (aceite a depuração na tela dele)', offline: ' (desconectado)' }[u.estado] ?? '';
      return Object.assign(new Option(u.modelo + falta, u.serial), { disabled: u.estado !== 'device' });
    }));
    if (!l.length) $('usb').add(new Option('Nenhum celular no cabo', ''));
    $('btPreparar').disabled = !l.some((u) => u.estado === 'device');
  } catch (e) { erroEm('dPreparar', e); }
}
$('btUsb').onclick = procurarUsb;
$('btPreparar').onclick = async () => {
  const b = $('btPreparar');
  $('passos').replaceChildren(); erroEm('dPreparar');
  b.disabled = true; b.textContent = 'Preparando…';
  try { await invoke('usb_preparar', { id: app.atual.id, serial: $('usb').value }); }
  catch (e) { erroEm('dPreparar', e); }
  b.disabled = false; b.textContent = 'Instalar e preparar';
};
listen('preparo', ({ payload: p }) => $('passos').append(passo(p.nome, p.ok, p.erro)));

export async function levar() {
  $('dConfig').close();
  $('qrPainel').replaceChildren(); $('qrPainel').hidden = true; $('btMostrarQr').hidden = false; erroEm('dLevar');
  $('dLevar').showModal();
}
$('btMostrarQr').onclick = async () => {
  try {
    desenharQr($('qrPainel'), await invoke('convite_painel'));
    $('qrPainel').hidden = false; $('btMostrarQr').hidden = true;
  } catch (e) { erroEm('dLevar', e); }
};
$('dLevar').addEventListener('close', () => $('qrPainel').replaceChildren());

let lista = [];
export function abrirApps() {
  lista = []; $('buscaApp').value = ''; $('apps').textContent = 'Lendo a lista…';
  $('dApps').showModal();
  mandar({ t: 'apps' });
}
export function listarApps(l) { lista = l; filtrar(); }
const simples = (s) => s.normalize('NFD').replace(/\p{M}/gu, '').toLowerCase();
function filtrar() {
  const q = simples($('buscaApp').value);
  $('apps').replaceChildren(...lista.filter((a) => simples(a.nome).includes(q)).map((a) =>
    botao(a.nome, () => { mandar({ t: 'abrir', pkg: a.pkg }); $('dApps').close(); }, { estilo: 'limpo' })));
}
$('buscaApp').oninput = filtrar;

export function remover() {
  $('tRemover').textContent = `Remover “${app.atual.nome}”?`;
  $('dRemover').returnValue = ''; $('dRemover').showModal();
}
$('dRemover').addEventListener('close', async () => {
  if ($('dRemover').returnValue !== 'sim') return;
  await invoke('remover', { id: app.atual.id }).catch(dizer);
  await recarregar();
});
