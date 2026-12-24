import { $, app, dizer, emAjuda, invoke, listen, mandar, online } from './nucleo.js';
import { botao, el, passo } from './componentes.js';

let recarregar, escolher, atualizar, reconectar;
export function ligarJanelas(f) { ({ recarregar, escolher, atualizar, reconectar } = f); }
const erroEm = (id, e) => { $(id).querySelector('.erro').textContent = e ? String(e) : ''; };

export function configurar(motivo) {
  const f = $('fConfig'), c = app.cfg;
  for (const k of ['familiar', 'servidor', 'token']) f[k].value = c[k];
  f.inicia_com_windows.checked = c.servidor ? c.inicia_com_windows : true;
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

const LETRAS = 'abcdefghjkmnpqrstuvwxyz23456789';
function senhaNova() {
  let s = '';
  while (s.length < 20) for (const b of crypto.getRandomValues(new Uint8Array(32))) if (b < 248 && s.length < 20) s += LETRAS[b % 31];
  return s.match(/.{4}/g).join('-');
}
export async function senha() {
  $('dConfig').close();
  if (!app.cfg.servidor) return configurar('Primeiro informe o servidor.');
  await recarregar();
  const { tem_copia, copia_em_dia } = app.cfg;
  $('fSenha').reset(); erroEm('dSenha');
  $('sSenha').value = senhaNova();
  $('sEstado').textContent = !tem_copia ? 'Ainda não há uma senha.'
    : `${copia_em_dia ? 'A cópia está em dia.' : 'A última mudança ainda não chegou ao servidor. O painel continua tentando.'} Já existe uma senha: usar outra faz a anterior parar de funcionar.`;
  $('dSenha').showModal();
}
$('btCopiar').onclick = async () => {
  try { await navigator.clipboard.writeText($('sSenha').value); $('btCopiar').textContent = 'Copiada'; setTimeout(() => ($('btCopiar').textContent = 'Copiar'), 2000); }
  catch { erroEm('dSenha', 'Não consegui copiar.'); }
};
$('fSenha').onsubmit = async (e) => {
  e.preventDefault(); erroEm('dSenha');
  $('btGuardar').disabled = true;
  try {
    await invoke('criar_copia', { senha: $('sSenha').value });
    $('dSenha').close();
    dizer('Senha da família criada. A cópia já está no servidor.');
  } catch (x) { erroEm('dSenha', x); }
  $('btGuardar').disabled = false;
  await recarregar();
};
$('dSenha').addEventListener('close', () => { $('sSenha').value = ''; });

export function voltar() { $('fVoltar').reset(); erroEm('dVoltar'); $('dVoltar').showModal(); }
$('fVoltar').onsubmit = async (e) => {
  e.preventDefault(); erroEm('dVoltar');
  const f = e.target;
  $('btVoltar').disabled = true;
  try {
    const n = await invoke('recuperar', { servidor: f.servidor.value, senha: f.senha.value });
    f.reset();
    await recarregar();
    await invoke('conectar', { id: null });
    $('dVoltar').close();
    dizer(n === 1 ? '1 celular voltou.' : `${n} celulares voltaram.`);
  } catch (x) { erroEm('dVoltar', x); }
  $('btVoltar').disabled = false;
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

export function historico() {
  if (!((app.atual.estado?.nivel ?? 0) >= 2)) return dizer('Atualize o app do celular deles para ver as ajudas.');
  mandar({ t: 'historico' });
}
export function mostrarHistorico(nome, l) {
  $('tHistorico').textContent = `Últimas ajudas: ${nome}`;
  $('historico').replaceChildren(...l.map((x) => {
    const min = x.fim > x.em ? Math.ceil((x.fim - x.em) / 60000) : 0;
    const extra = [min && `${min} min`, x.voz && 'com conversa', x.pediu > 0 && 'pediram ajuda'].filter(Boolean).join(' · ');
    return el('li', {}, el('b', { textContent: x.nome }), el('span', { textContent: new Date(x.em).toLocaleString('pt-BR', { dateStyle: 'short', timeStyle: 'short' }) }), extra && el('small', { textContent: extra }));
  }));
  if (!l.length) $('historico').textContent = 'Nenhuma ajuda desde que o app foi atualizado.';
  $('dHistorico').showModal();
}

export function verApp(a, alerta, abrir) {
  $('tApp').textContent = alerta.nome;
  $('appTexto').textContent = `${alerta.texto}. Converse com ${a.nome}: se alguém pediu isso por telefone ou mensagem, pode ser golpe.`;
  $('btAppOk').onclick = () => { mandar({ t: 'app_ok', pkg: alerta.app }); $('dApp').close(); };
  $('btAppTirar').onclick = () => { mandar({ t: 'app_tirar', pkg: alerta.app }); $('dApp').close(); if (!emAjuda(a)) abrir(); };
  $('dApp').showModal();
}

let saindo;
export function remover() {
  saindo = app.atual;
  $('tRemover').textContent = `Remover “${saindo.nome}”?`;
  $('fRemover').reset(); erroEm('dRemover');
  $('rCampo').hidden = !app.cfg.tem_copia;
  $('fRemover').senha.required = app.cfg.tem_copia;
  $('dRemover').showModal();
}
$('fRemover').onsubmit = async (e) => {
  e.preventDefault(); erroEm('dRemover');
  $('btRemover').disabled = true;
  try {
    await invoke('remover', { id: saindo.id, senha: e.target.senha.value });
    $('dRemover').close();
    await recarregar();
  } catch (x) { erroEm('dRemover', x); }
  $('btRemover').disabled = false;
};
