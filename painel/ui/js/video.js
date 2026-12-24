import { $, app, mandar } from './nucleo.js';
import * as voz from './voz.js';

const tela = $('video').getContext('2d', { desynchronized: true });
let decod = null, esperandoChave = true;

export function zerar() {
  if (decod && decod.state !== 'closed') decod.close();
  decod = null;
  esperandoChave = true;
}
export function apagar() {
  tela.clearRect(0, 0, $('video').width, $('video').height);
  $('espera').hidden = false;
}

function pintar(img, w, h) {
  const c = $('video');
  if (c.width !== w || c.height !== h) { c.width = w; c.height = h; ajustar(); }
  tela.drawImage(img, 0, 0, w, h);
  $('espera').hidden = true;
}

function nomeCodec(b) {
  for (let i = 0; i + 6 < b.length; i++)
    if (b[i] === 0 && b[i + 1] === 0 && b[i + 2] === 1 && (b[i + 3] & 31) === 7)
      return 'avc1.' + [b[i + 4], b[i + 5], b[i + 6]].map((v) => v.toString(16).padStart(2, '0')).join('');
  return null;
}

export function quadro(dono, buf) {
  if (dono !== app.atual) return;
  const v = new DataView(buf);
  if (v.getUint8(0) === 65) return voz.tocar(dono, new Uint8Array(buf, 1));
  const tipo = v.getUint8(0), chave = v.getUint8(1) === 1, w = v.getUint16(10), h = v.getUint16(12);
  const dados = new Uint8Array(buf, 14);
  if (tipo === 73) {
    createImageBitmap(new Blob([dados], { type: 'image/jpeg' })).then((i) => {
      if (dono === app.atual && dono.modo !== 'video') pintar(i, w, h);
      i.close();
    }).catch(() => {});
    return;
  }
  if (chave) {
    const codec = nomeCodec(dados);
    if (codec && (!decod || decod.state === 'closed' || decod.codec !== codec || decod.w !== w || decod.h !== h)) {
      zerar();
      decod = new VideoDecoder({
        output: (f) => { pintar(f, w, h); f.close(); },
        error: (e) => { console.warn(e); zerar(); mandar({ t: 'quadro_chave' }); },
      });
      Object.assign(decod, { codec, w, h });
      decod.configure({ codec, optimizeForLatency: true });
    }
    if (decod) esperandoChave = false;
  } else if (!esperandoChave && decod?.decodeQueueSize > 12) {
    esperandoChave = true;
    mandar({ t: 'quadro_chave' });
  }
  if (esperandoChave || !decod) return;
  decod.decode(new EncodedVideoChunk({ type: chave ? 'key' : 'delta', timestamp: v.getUint32(2) * 1000, data: dados }));
}

export function ajustar() {
  const p = $('vista'), c = $('video'), r = $('rascunho');
  const e = Math.min((p.clientWidth - 32) / c.width, (p.clientHeight - 24) / c.height);
  if (!(e > 0)) return;
  const w = Math.round(c.width * e), h = Math.round(c.height * e);
  $('moldura').style.width = w + 'px'; $('moldura').style.height = h + 'px';
  r.width = w * devicePixelRatio; r.height = h * devicePixelRatio;
}
new ResizeObserver(ajustar).observe($('vista'));
