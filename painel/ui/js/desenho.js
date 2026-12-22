import { $, app, mandar, transmitindo } from './nucleo.js';
import { cor as botaoCor, el, ferramenta as botaoFerramenta, marcar } from './componentes.js';

const FERRAMENTAS = [
  ['controlar', 'Controlar', 'Toques, arrastos e teclado vão para o celular'],
  ['ponteiro', 'Ponteiro', 'Uma bolinha vermelha segue o mouse na tela deles'],
  ['seta', 'Seta', 'Arraste até o ponto que quer mostrar'],
  ['circulo', 'Círculo', 'Arraste em volta do que quer mostrar'],
  ['retangulo', 'Quadro', 'Arraste em volta do que quer mostrar'],
  ['caneta', 'Caneta', 'Desenho livre'],
  ['destaque', 'Alvo', 'Um clique põe um alvo piscando: “toque aqui”'],
  ['numero', 'Passos', 'Cada clique põe o próximo número: 1, 2, 3'],
  ['texto', 'Texto', 'Clique onde o texto deve aparecer'],
];
const CORES = [['#E5242B', 'Vermelho'], ['#1565D8', 'Azul'], ['#0B8F4D', 'Verde'], ['#F2A93B', 'Amarelo'], ['#8E24AA', 'Roxo'], ['#111111', 'Preto']];
let atual = 'controlar', cor = CORES[0][0], some = false, numero = 1, traco = null, ultimoEnvio = 0;
const mold = $('moldura');

for (const [id, nome, dica] of FERRAMENTAS) {
  const b = botaoFerramenta(id, nome, dica, () => {
    if (atual === 'ponteiro') mandar({ t: 'ponteiro' });
    atual = id;
    marcar($('ferramentas'), b);
    mold.style.cursor = id === 'controlar' ? 'default' : 'crosshair';
  }, id === atual);
  b.dataset.f = id;
  $('ferramentas').append(b);
}
for (const [c, nome] of CORES) {
  const b = botaoCor(c, nome, () => { cor = c; marcar($('cores'), b); }, c === cor);
  $('cores').append(b);
}
const bSome = botaoFerramenta('some', 'Somem sós', 'Os próximos desenhos somem sozinhos em 6 segundos', () => { some = !some; bSome.setAttribute('aria-pressed', some); }, false);
$('desenhos').append(bSome,
  botaoFerramenta('desfazer', 'Desfazer', 'Tira o último desenho', () => mandar({ t: 'desfazer' })),
  botaoFerramenta('limpar', 'Limpar', 'Tira todos os desenhos e o recado', () => { numero = 1; mandar({ t: 'limpar' }); }));

export function recomecar() { numero = 1; traco = null; limparRascunho(); }

const pos = (e) => {
  const r = mold.getBoundingClientRect();
  const f = (v) => Math.round(Math.min(1, Math.max(0, v)) * 1e4) / 1e4;
  return [f((e.clientX - r.left) / r.width), f((e.clientY - r.top) / r.height)];
};
const novo = (tipo, pts, texto = '') => ({ id: crypto.randomUUID(), tipo, cor, esp: 6, pts, texto });
const mandarDesenho = (d, fim) => mandar({ t: 'desenho', ...d, fim, dura: some ? 6 : 0 });

mold.addEventListener('contextmenu', (e) => e.preventDefault());
mold.addEventListener('pointerdown', (e) => {
  $('vista').focus();
  if (!transmitindo(app.atual)) return;
  if (e.button === 2) { mandar({ t: 'tecla', k: 'voltar' }); return; }
  if (e.button === 1) { e.preventDefault(); mandar({ t: 'tecla', k: 'inicio' }); return; }
  const p = pos(e);
  if (atual === 'ponteiro') return;
  if (atual === 'destaque') return void mandarDesenho(novo('destaque', [p]), true);
  if (atual === 'numero') return void mandarDesenho(novo('numero', [p], String(numero++)), true);
  if (atual === 'texto') { e.preventDefault(); escrever(p); return; }
  mold.setPointerCapture(e.pointerId);
  traco = atual === 'controlar' ? { gesto: [[...p, 0]], t0: performance.now() } : { d: novo(atual, [p, p]) };
});
mold.addEventListener('pointermove', (e) => {
  const agora = performance.now();
  if (atual === 'ponteiro' && transmitindo(app.atual)) {
    if (agora - ultimoEnvio < 40) return;
    ultimoEnvio = agora;
    const [x, y] = pos(e);
    mandar({ t: 'ponteiro', x, y });
    return;
  }
  if (!traco) return;
  const p = pos(e);
  if (traco.gesto) {
    if (traco.gesto.length < 400) traco.gesto.push([...p, Math.round(agora - traco.t0)]);
    rascunhar({ tipo: 'caneta', cor: '#FFFFFF88', pts: traco.gesto });
    return;
  }
  const d = traco.d;
  if (d.tipo === 'caneta') { if (d.pts.length < 1500) d.pts.push(p); } else d.pts[1] = p;
  rascunhar(d);
  if (agora - ultimoEnvio > 60) { ultimoEnvio = agora; mandarDesenho(d, false); }
});
mold.addEventListener('pointerleave', () => { if (atual === 'ponteiro') mandar({ t: 'ponteiro' }); });
mold.addEventListener('pointerup', (e) => {
  if (!traco) return;
  const t = traco; traco = null;
  if (t.gesto) {
    t.gesto.push([...pos(e), Math.round(performance.now() - t.t0)]);
    mandar({ t: 'gesto', pts: t.gesto });
    limparRascunho();
  } else {
    t.d.pts[t.d.tipo === 'caneta' ? t.d.pts.length : 1] = pos(e);
    mandarDesenho(t.d, true);
    setTimeout(() => { if (!traco) limparRascunho(); }, 350);
  }
});
mold.addEventListener('pointercancel', recomecarTraco);
function recomecarTraco() { traco = null; limparRascunho(); }

let rolagem = 0, rolando = false;
mold.addEventListener('wheel', (e) => {
  e.preventDefault();
  if (!transmitindo(app.atual) || rolando) { rolagem += e.deltaY; return; }
  const [x, y] = pos(e);
  rolando = true;
  setTimeout(() => { rolando = false; }, 260);
  if (e.ctrlKey) { mandar({ t: 'pinca', x, y, fator: e.deltaY < 0 ? 2 : .5 }); rolagem = 0; return; }
  const d = Math.max(-.45, Math.min(.45, (rolagem + e.deltaY) / 700));
  rolagem = 0;
  const y0 = Math.min(.85, Math.max(.15, y)), y1 = Math.min(.93, Math.max(.07, y0 - d));
  mandar({ t: 'gesto', pts: [[x, y0, 0], [x, (y0 + y1) / 2, 110], [x, y1, 220]] });
}, { passive: false });

const rasc = $('rascunho').getContext('2d');
function limparRascunho() { rasc.clearRect(0, 0, rasc.canvas.width, rasc.canvas.height); }
function rascunhar({ tipo, cor, pts }) {
  limparRascunho();
  const W = rasc.canvas.width, H = rasc.canvas.height, [ax, ay] = pts[0], [bx, by] = pts.at(-1);
  rasc.strokeStyle = cor; rasc.lineWidth = W / 60; rasc.lineCap = rasc.lineJoin = 'round';
  rasc.beginPath();
  if (tipo === 'caneta') pts.forEach(([x, y], i) => rasc[i ? 'lineTo' : 'moveTo'](x * W, y * H));
  else if (tipo === 'circulo') rasc.ellipse((ax + bx) / 2 * W, (ay + by) / 2 * H, Math.abs(bx - ax) / 2 * W, Math.abs(by - ay) / 2 * H, 0, 0, 7);
  else if (tipo === 'retangulo') rasc.rect(ax * W, ay * H, (bx - ax) * W, (by - ay) * H);
  else {
    const g = Math.atan2((by - ay) * H, (bx - ax) * W), n = Math.min(W / 13, Math.hypot((bx - ax) * W, (by - ay) * H) * .6);
    rasc.moveTo(ax * W, ay * H); rasc.lineTo(bx * W, by * H);
    for (const q of [2.6, -2.6]) { rasc.moveTo(bx * W, by * H); rasc.lineTo(bx * W + n * Math.cos(g + q), by * H + n * Math.sin(g + q)); }
  }
  rasc.stroke();
}

function escrever(p) {
  mold.querySelector('input')?.remove();
  const i = el('input', { className: 'entrada', placeholder: 'Escreva e tecle Enter', aria: { label: 'Texto para escrever na tela' } });
  i.style.left = Math.min(p[0], .55) * 100 + '%';
  i.style.top = Math.min(p[1], .94) * 100 + '%';
  i.addEventListener('pointerdown', (e) => e.stopPropagation());
  i.addEventListener('keydown', (e) => {
    e.stopPropagation();
    if (e.key === 'Enter' && i.value.trim()) mandarDesenho(novo('texto', [p], i.value.trim()), true);
    if (e.key === 'Enter' || e.key === 'Escape') { i.remove(); $('vista').focus(); }
  });
  mold.append(i);
  i.focus();
}

const ESPECIAIS = { Enter: 'enter', Backspace: 'apagar', Escape: 'voltar', ArrowLeft: 'esquerda', ArrowRight: 'direita' };
$('vista').addEventListener('keydown', (e) => {
  if (atual !== 'controlar' || !transmitindo(app.atual) || (e.ctrlKey && !e.altKey) || e.metaKey) return;
  if (ESPECIAIS[e.key]) mandar({ t: 'tecla', k: ESPECIAIS[e.key] });
  else if ([...e.key].length === 1) mandar({ t: 'texto', s: e.key });
  else return;
  e.preventDefault();
});
document.addEventListener('paste', (e) => {
  if (document.activeElement !== $('vista') || !transmitindo(app.atual)) return;
  const s = e.clipboardData.getData('text');
  if (s) mandar({ t: 'texto', s: s.slice(0, 5000) });
});
