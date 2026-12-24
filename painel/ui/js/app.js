import { $, app, Channel, dizer, emAjuda, invoke, listen, mandar, online, transmitindo } from './nucleo.js';
import { porIcones } from './icones.js';
import { aparelho, botao, dados as colunas, elo, faixa, itemCelular } from './componentes.js';
import * as video from './video.js';
import * as voz from './voz.js';
import { recomecar } from './desenho.js';
import * as janelas from './janelas.js';
import './janela.js';
import './nativo.js';

porIcones();
janelas.ligarJanelas({ recarregar: carregar, escolher, atualizar, reconectar: () => reconectar() });

function frase(a) {
  if (a.pede) return 'Pediu ajuda';
  if (transmitindo(a)) return 'Tela aberta';
  return { pronta: 'Disponível', ausente: 'Sem conexão', conectando: 'Conectando…', caiu: 'Servidor fora do ar', recusada: 'Parado' }[a.ligacao] ?? 'Sem servidor';
}

function quando(ms) {
  const d = new Date(ms), dia = (x) => new Date(x).setHours(0, 0, 0, 0), dias = Math.round((dia(Date.now()) - dia(ms)) / 864e5);
  const hora = d.toLocaleTimeString('pt-BR', { hour: '2-digit', minute: '2-digit' });
  return `${dias === 0 ? 'hoje' : dias === 1 ? 'ontem' : d.toLocaleDateString('pt-BR', { day: '2-digit', month: '2-digit' })} às ${hora}`;
}

function mostrar() {
  const { aparelhos, atual: a } = app;
  $('vazia').hidden = aparelhos.size > 0;
  $('lista').hidden = !aparelhos.size;
  $('lista').replaceChildren(...[...aparelhos.values()].map((x) => itemCelular({
    nome: x.nome, frase: frase(x), atual: x === a,
    carga: online(x) && x.estado ? `${x.estado.bateria}%` : '',
    ponto: x.pede ? 'pede' : online(x) ? (x.alertas?.length ? 'cuidado' : 'on') : '',
  }, () => escolher(x))));

  const vendo = emAjuda(a), e = a?.estado;
  $('btMais').hidden = !a || !online(a);
  $('btEditar').hidden = !a || vendo;
  $('trabalho').hidden = !vendo;
  $('inicio').hidden = vendo;
  $('qualidade').hidden = $('btEncerrar').hidden = $('btVoz').hidden = !vendo;
  $('parada').hidden = !vendo || !a.parada;
  $('nome').textContent = a?.nome ?? '';
  $('situacao').textContent = online(a) && e ? e.modelo : '';
  $('modoFotos').hidden = a?.modo !== 'fotos';
  if (!vendo) inicio(a, e);
}

function inicio(a, e) {
  const h = document.createElement('h2'), p = document.createElement('p'), heroi = document.createElement('div');
  heroi.className = 'heroi';
  const partes = [];
  if (!a) {
    h.textContent = 'Vamos ligar o primeiro celular';
    p.textContent = 'Conecte o celular no cabo USB. O painel instala o app e deixa tudo pronto.';
    heroi.append(aparelho(0, 'apagado'), h, p, botao('Adicionar celular', janelas.adicionar, { estilo: 'cheio grande', img: 'adicionar' }),
      elo('Já tenho a senha da família', janelas.voltar));
  } else if (!online(a)) {
    h.textContent = { conectando: 'Conectando…', ausente: 'Celular sem conexão', recusada: 'Conexão parada' }[a.ligacao] ?? 'Servidor fora do ar';
    p.textContent = a.erro || (a.ligacao !== 'ausente' ? '' : a.visto ? `Visto por último ${quando(a.visto)}. Ele volta sozinho quando tiver internet.`
      : 'Ele aparece aqui assim que tiver internet. Se nunca foi preparado, ligue o cabo USB.');
    heroi.append(aparelho(0, 'apagado'), h, p, a.ligacao === 'ausente' ? botao('Preparar pelo cabo', janelas.preparar, { estilo: 'grande' })
      : botao('Tentar de novo', reconectar, { estilo: 'grande' }));
  } else {
    h.textContent = a.pede ? `${a.nome} pediu ajuda` : 'Tudo pronto para ajudar';
    p.textContent = 'Um aviso aparece na tela deles enquanto você ajuda.';
    heroi.append(aparelho(e.bateria, a.pede ? 'pede' : ''), h, p, botao(a.pede ? 'Ajudar' : 'Ver a tela', () => abrir(), { estilo: 'cheio grande', img: 'tela' }));
    if (!e.acessibilidade) heroi.append(faixa('Tocar e desenhar está desligado no celular.', botao('Preparar', janelas.preparar)));
    else if (!e.captura_direta) heroi.append(faixa('O Android ainda pergunta antes de mostrar a tela.', botao('Resolver pelo cabo', janelas.preparar)));
    else if (!app.cfg.tem_copia) heroi.append(faixa('Se este computador quebrar, os celulares se perdem.', botao('Criar senha', janelas.senha)));
    const alertas = (a.alertas ?? []).filter((x) => x.app || !/^(bateria|espaco)$/.test(x.chave) && e.acessibilidade);
    for (const x of alertas.slice(0, 3)) heroi.append(faixa(x.texto, x.app ? botao('Ver', () => janelas.verApp(a, x, abrir)) : null));
    const nova = e.versao < (app.versoes?.app?.codigo ?? 0);
    partes.push(colunas([
      ['Bateria', `${e.bateria}%`, e.carregando ? 'Carregando' : e.bateria < 20 ? 'Precisa carregar' : 'Fora da tomada'],
      ['Internet', e.rede, e.bloqueado ? 'Tela bloqueada' : 'Tela desbloqueada'],
      ['Espaço livre', `${e.livre_gb.toFixed(1).replace('.', ',')} GB`, e.livre_gb < 2 ? 'Quase cheio' : `Android ${e.android}`],
      ['App', `Versão ${e.versao}`, a.atualizando ? 'Atualizando…' : nova ? elo('Atualizar agora', atualizar) : 'Atualizado'],
    ]));
  }
  p.hidden = !p.textContent;
  $('inicio').replaceChildren(heroi, ...partes);
}

function atualizar() {
  const a = app.atual;
  a.atualizando = true;
  mandar({ t: 'atualizar' });
  dizer('O celular vai baixar a versão nova.');
  mostrar();
}

function escolher(a) {
  if (a === app.atual) return;
  if (emAjuda(app.atual)) encerrar();
  app.atual = a;
  mostrar();
}

listen('aparelho', ({ payload: { id, dados } }) => {
  const a = app.aparelhos.get(id);
  if (!a) return;
  if (dados.ligacao) {
    const caiu = online(a) && dados.ligacao !== 'pronta';
    a.ligacao = dados.ligacao;
    a.erro = dados.erro ?? '';
    if (dados.visto) a.visto = dados.visto;
    if (caiu) {
      a.reabrir = emAjuda(a);
      a.modo = 'parado'; a.abrindo = a.parada = false;
      if (a === app.atual) voz.calar(a.reabrir ? 'A conversa caiu junto com a conexão.' : '');
    }
  }
  if (dados.alertas) a.alertas = dados.alertas;
  if (dados.msg) receber(a, dados.msg);
  mostrar();
});

function receber(a, m) {
  const daVez = a === app.atual;
  switch (m.t) {
    case 'estado':
      if (a.atualizando && a.estado?.versao < m.versao) { a.atualizando = false; dizer(`${a.nome} atualizado para a versão ${m.versao}.`); }
      a.estado = m;
      if (a.reabrir && daVez) { a.reabrir = false; abrir(); }
      break;
    case 'transmissao':
      a.modo = m.modo;
      a.abrindo = false;
      if (daVez && m.modo === 'video') video.zerar();
      if (m.modo === 'parado') { a.parada = false; if (daVez) voz.calar(); }
      if (daVez && m.modo === 'parado' && m.motivo) dizer(m.motivo);
      break;
    case 'ajuda':
      a.pede = true;
      if (!emAjuda(app.atual)) escolher(a);
      break;
    case 'atendido': a.pede = false; break;
    case 'atualizacao':
      a.atualizando = m.fase === 'instalando' || m.fase === 'confirmar';
      dizer({ instalando: 'O celular baixou a versão nova e está instalando.', confirmar: 'O celular está esperando uma confirmação do Android ou do Play Protect. Essa janela é protegida e pode não aparecer na sua imagem: peça para tocarem em Atualizar.' }[m.fase] ?? `A atualização falhou: ${m.msg}`);
      break;
    case 'voz': if (daVez) voz.receber(m); break;
    case 'parada_em':
      a.parada = true;
      setTimeout(() => { a.parada = false; mostrar(); }, m.seg * 1000);
      break;
    case 'historico': if (daVez) janelas.mostrarHistorico(a.nome, m.lista); break;
    case 'apps': if (daVez) janelas.listarApps(m.lista); break;
    case 'erro': if (daVez) dizer(m.msg); break;
  }
}

let demora;
async function abrir(vez = 1) {
  const a = app.atual;
  if (!a) return;
  clearTimeout(demora);
  demora = setTimeout(() => {
    if (!a.abrindo || a !== app.atual) return;
    if (vez < 3) return void abrir(vez + 1);
    encerrar();
    dizer('O celular não respondeu. Tente de novo em instantes.');
  }, 9000);
  invoke('fechar_pedido', { id: a.id });
  a.pede = false; a.abrindo = true;
  video.zerar(); video.apagar();
  mostrar(); video.ajustar(); recomecar();
  const canal = new Channel();
  canal.onmessage = (b) => video.quadro(a, b instanceof ArrayBuffer ? b : new Uint8Array(b).buffer);
  const [lado, bits] = $('qualidade').value.split(',').map(Number);
  try {
    await invoke('assistir', { id: a.id, canal });
    await invoke('enviar', { id: a.id, msg: { t: 'iniciar', lado, bits } });
    $('vista').focus();
  } catch (e) { a.abrindo = false; dizer(e); mostrar(); }
}
function encerrar() {
  voz.calar();
  mandar({ t: 'parar' });
  Object.assign(app.atual, { modo: 'parado', abrindo: false, reabrir: false, parada: false });
  video.zerar();
  mostrar();
}
const reconectar = () => invoke('conectar', { id: app.atual.id }).catch(dizer);
$('btContinuar').onclick = () => { app.atual.parada = false; mandar({ t: 'continuar' }); mostrar(); };
$('btEncerrar').onclick = () => encerrar();
$('qualidade').onchange = () => { if (transmitindo(app.atual)) abrir(); };
let aoAbrir = null;
listen('atender', ({ payload: id }) => { if (app.cfg?.aberta) atender(id); else aoAbrir = id; });
function atender(id) {
  const a = app.aparelhos.get(id);
  if (!a) return;
  escolher(a);
  if (online(a) && !emAjuda(a)) abrir();
}
listen('escondida', () => { if (emAjuda(app.atual)) encerrar(); });

function trancar(sim) {
  document.body.classList.toggle('trancado', sim);
  if (sim) document.querySelectorAll('dialog[open]').forEach((d) => d.close());
}
listen('trancada', () => { app.cfg.aberta = false; aoAbrir = null; trancar(true); });
listen('aberta', async () => {
  await carregar();
  if (aoAbrir) { const id = aoAbrir; aoAbrir = null; atender(id); }
});
$('btDestrancar').onclick = () => invoke('destrancar');

document.querySelectorAll('[data-tecla]').forEach((b) => (b.onclick = () => mandar({ t: 'tecla', k: b.dataset.tecla })));
$('fTexto').onsubmit = (e) => {
  e.preventDefault();
  if ($('texto').value) mandar({ t: 'texto', s: $('texto').value });
  $('texto').value = '';
};
$('fAviso').onsubmit = (e) => { e.preventDefault(); mandar({ t: 'aviso', s: $('aviso').value.trim() }); };
$('btTirarAviso').onclick = () => mandar({ t: 'aviso', s: '' });
$('btAdicionar').onclick = janelas.adicionar;
$('btConfig').onclick = () => janelas.configurar();
$('btLevar').onclick = janelas.levar;
$('btSenha').onclick = janelas.senha;
$('btEditar').onclick = janelas.editar;

let tocando = 0;
function tocar(b) {
  clearTimeout(tocando);
  const ligar = !tocando;
  mandar({ t: 'tocar', on: ligar });
  b.textContent = ligar ? 'Parar de tocar' : 'Tocar alto para achar o celular';
  tocando = ligar ? setTimeout(() => { tocando = 0; b.textContent = 'Tocar alto para achar o celular'; }, 30000) : 0;
}
$('menuMais').addEventListener('click', ({ target: b }) => {
  if (b.tagName !== 'BUTTON') return;
  $('menuMais').hidePopover();
  if (b.dataset.ajuste) return void mandar({ t: 'ajustes', qual: b.dataset.ajuste });
  ({
    tocar: () => tocar(b),
    volume: () => { mandar({ t: 'volume', tipo: 'toque', pct: 100 }); mandar({ t: 'volume', tipo: 'midia', pct: 100 }); },
    apps: janelas.abrirApps,
    historico: janelas.historico,
  })[b.dataset.acao]();
});

async function carregar() {
  app.cfg = await invoke('carregar');
  trancar(!app.cfg.aberta);
  $('versao').textContent = `Versão ${app.cfg.versao}`;
  const ids = new Set(app.cfg.aparelhos.map((a) => a.id));
  for (const id of app.aparelhos.keys()) if (!ids.has(id)) app.aparelhos.delete(id);
  for (const a of app.cfg.aparelhos) {
    const ja = app.aparelhos.get(a.id);
    if (ja) ja.nome = a.nome; else app.aparelhos.set(a.id, a);
  }
  if (!app.aparelhos.has(app.atual?.id)) app.atual = app.aparelhos.values().next().value ?? null;
  mostrar();
}
await carregar();
await invoke('conectar', { id: null });
listen('lista', async ({ payload: id }) => {
  await carregar();
  if (!id) return dizer('Um celular foi removido pelo Painel do celular ou tablet.');
  await invoke('conectar', { id });
  dizer(`${app.aparelhos.get(id)?.nome} foi adicionado pelo Painel do celular ou tablet.`);
});

async function verVersoes() {
  app.versoes = await invoke('versoes').catch(() => app.versoes);
  const v = await invoke('painel_novo').catch(() => null);
  $('btPainelNovo').hidden = !v;
  mostrar();
}
$('btPainelNovo').onclick = async () => {
  $('btPainelNovo').disabled = true;
  dizer('Baixando a versão nova. O painel fecha e abre de novo sozinho.');
  await invoke('atualizar_painel').catch(dizer);
  $('btPainelNovo').disabled = false;
};
verVersoes();
setInterval(verVersoes, 30 * 60_000);
