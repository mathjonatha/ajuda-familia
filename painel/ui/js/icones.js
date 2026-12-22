const T = {
  controlar: 'M9 11V5.5a1.5 1.5 0 0 1 3 0V11m0-.5a1.5 1.5 0 0 1 3 0V12m0-.5a1.5 1.5 0 0 1 3 0V16a5 5 0 0 1-5 5h-1.5a5 5 0 0 1-4-2L4.6 14.7a1.5 1.5 0 0 1 2.3-1.9L9 15',
  ponteiro: 'M5 3l14 8-6.2 1.8L9.5 19z',
  seta: 'M5 19L19 5M9.5 5H19v9.5',
  circulo: 'M12 4a8 8 0 1 0 0 16 8 8 0 0 0 0-16z',
  retangulo: 'M6 5h12a2 2 0 0 1 2 2v10a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2V7a2 2 0 0 1 2-2z',
  caneta: 'M4 20l1-4.5L16.5 4a2.1 2.1 0 0 1 3 3L8 18.8z',
  destaque: 'M12 9.5a2.5 2.5 0 1 0 0 5 2.5 2.5 0 0 0 0-5zM12 3v2.5M12 18.5V21M3 12h2.5M18.5 12H21',
  numero: 'M12 4a8 8 0 1 0 0 16 8 8 0 0 0 0-16zM10.5 9.8L12.3 8.5V15.5',
  texto: 'M5 7V5h14v2M12 5v14M9.5 19h5',
  some: 'M12 5a8 8 0 1 0 0 16 8 8 0 0 0 0-16zM12 9v4l2.5 1.5M9.5 2.5h5',
  desfazer: 'M8 5L4 9l4 4M4 9h10a5.5 5.5 0 0 1 0 11h-3',
  limpar: 'M4 7h16M9.5 7V4.5h5V7M6.5 7l1 13h9l1-13M10.5 11v5M13.5 11v5',
  voltar: 'M15 5l-7 7 7 7', inicio: 'M12 5.5a6.5 6.5 0 1 0 0 13 6.5 6.5 0 0 0 0-13z', recentes: 'M7 6.5h10a.5.5 0 0 1 .5.5v10a.5.5 0 0 1-.5.5H7a.5.5 0 0 1-.5-.5V7a.5.5 0 0 1 .5-.5z',
  mais: 'M12 5.5v.01M12 12v.01M12 18.5v.01', adicionar: 'M12 5v14M5 12h14',
  ajustes: 'M4 7h9M17 7h3M4 17h3M11 17h9M15 4.5a2.5 2.5 0 1 0 0 5 2.5 2.5 0 0 0 0-5zM9 14.5a2.5 2.5 0 1 0 0 5 2.5 2.5 0 0 0 0-5z',
  coracao: 'M12 20C5.5 15.5 3.5 12.4 3.5 9.2A4.7 4.7 0 0 1 12 6.4a4.7 4.7 0 0 1 8.5 2.8c0 3.2-2 6.3-8.5 10.8z',
  minimizar: 'M6 12h12', maximizar: 'M7 6.5h10a.5.5 0 0 1 .5.5v10a.5.5 0 0 1-.5.5H7a.5.5 0 0 1-.5-.5V7a.5.5 0 0 1 .5-.5z', fechar: 'M6.5 6.5l11 11M17.5 6.5l-11 11',
  tela: 'M4 5h16v11H4zM9 20h6M12 16v4', certo: 'M5 12.5l4.5 4.5L19 7.5', errado: 'M6.5 6.5l11 11M17.5 6.5l-11 11',
};
export function icone(nome, tam = 20) {
  const s = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
  for (const [k, v] of Object.entries({ viewBox: '0 0 24 24', width: tam, height: tam, fill: 'none', stroke: 'currentColor', 'stroke-width': nome === 'mais' ? 3 : 1.75, 'stroke-linecap': 'round', 'stroke-linejoin': 'round', 'aria-hidden': 'true' })) s.setAttribute(k, v);
  const p = document.createElementNS(s.namespaceURI, 'path');
  p.setAttribute('d', T[nome]);
  s.append(p);
  return s;
}
export function porIcones(raiz = document) {
  raiz.querySelectorAll('[data-icone]').forEach((e) => { e.prepend(icone(e.dataset.icone)); e.removeAttribute('data-icone'); });
}
