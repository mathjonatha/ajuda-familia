import { icone } from './icones.js';

export function el(tag, props = {}, ...filhos) {
  const { aria = {}, dados = {}, ...resto } = props;
  const e = Object.assign(document.createElement(tag), resto);
  for (const [k, v] of Object.entries(aria)) e.setAttribute('aria-' + k, v);
  Object.assign(e.dataset, dados);
  e.append(...filhos.filter((f) => f != null));
  return e;
}

export const botao = (texto, onclick, { estilo = '', img, dica = '', dados } = {}) =>
  el('button', { type: 'button', className: `bt ${estilo}`, onclick, title: dica, dados }, img ? icone(img) : null, texto);

export const ferramenta = (img, texto, dica, onclick, ligada) =>
  el('button', { type: 'button', className: 'ferramenta', title: dica, onclick, aria: ligada === undefined ? {} : { pressed: ligada } }, icone(img), texto);

export const cor = (valor, nome, onclick, ligada) => {
  const b = el('button', { type: 'button', className: 'cor', title: nome, onclick, aria: { label: nome, pressed: ligada } });
  b.style.setProperty('--c', valor);
  return b;
};
export const marcar = (grupo, b) => grupo.querySelectorAll('button').forEach((x) => x.setAttribute('aria-pressed', x === b));

export const itemCelular = ({ nome, frase, carga, ponto, atual }, onclick) =>
  el('li', {}, el('button', { type: 'button', className: 'celular', onclick, aria: { current: atual } },
    el('span', { className: `ponto ${ponto}` }),
    el('span', {}, el('b', { textContent: nome }), el('small', { textContent: frase })),
    el('span', { className: 'carga', textContent: carga })));

export const dados = (colunas) => el('dl', { className: 'dados' }, ...colunas.map(([t, d, extra]) =>
  el('div', {}, el('dt', { textContent: t }), el('dd', { textContent: d }),
    typeof extra === 'string' ? el('dd', { className: 'nota', textContent: extra }) : extra)));

export const elo = (texto, onclick) => el('button', { type: 'button', className: 'elo', textContent: texto, onclick });

export function aparelho(carga, estado = '') {
  const e = el('div', { className: `aparelho ${estado}`, aria: { hidden: true } }, icone('coracao', 46));
  e.style.setProperty('--carga', `${carga ?? 0}%`);
  return e;
}

export const faixa = (texto, acao) => el('div', { className: 'faixa' }, el('span', { textContent: texto }), acao);

export const passo = (nome, ok, erro) =>
  el('li', { className: ok ? '' : 'nao' }, icone(ok ? 'certo' : 'errado', 18), el('span', { textContent: nome }), erro ? el('small', { textContent: erro }) : null);
