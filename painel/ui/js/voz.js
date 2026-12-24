import { $, app, dizer, invoke, mandar } from './nucleo.js';

const TAXA = 48000;
let c = null;

function pintar() {
  $('btVoz').textContent = !c ? 'Conversar' : c.cod ? 'Desligar a voz' : 'Chamando…';
  $('btVoz').setAttribute('aria-pressed', !!c?.cod);
  $('btMudo').hidden = !c?.cod;
  $('btMudo').textContent = c?.mudo ? 'Voltar a falar' : 'Ficar mudo';
}

function soltar(x) {
  clearTimeout(x.relogio);
  x.fluxo?.getTracks().forEach((t) => t.stop());
  for (const k of [x.cod, x.decod]) if (k && k.state !== 'closed') k.close();
  x.ctx?.close();
}

export function calar(motivo) {
  if (!c) return;
  const x = c; c = null;
  soltar(x);
  pintar();
  if (motivo) dizer(motivo);
}
const desistir = (motivo) => { if (c) { mandar({ t: 'voz', on: false }); calar(motivo); } };
const esperar = (ms) => { clearTimeout(c.relogio); c.relogio = setTimeout(() => desistir('O celular não respondeu à conversa.'), ms); };

async function chamar() {
  const a = app.atual;
  if (!((a.estado?.nivel ?? 0) >= 2)) return dizer('Atualize o app do celular deles para conversar.');
  const x = c = { id: a.id, mudo: false };
  pintar();
  try {
    x.fluxo = await navigator.mediaDevices.getUserMedia({ audio: { channelCount: 1, echoCancellation: true, noiseSuppression: true, autoGainControl: true } });
    x.ctx = new AudioContext({ sampleRate: TAXA, latencyHint: 'interactive' });
    await x.ctx.audioWorklet.addModule('js/voz-worklet.js');
  } catch (e) {
    if (c === x) calar(e.name === 'NotFoundError' ? 'Nenhum microfone neste computador.' : 'O Windows não liberou o microfone. Confira em Configurações, Privacidade, Microfone.');
    else soltar(x);
    return;
  }
  if (c !== x) return soltar(x);
  mandar({ t: 'voz', on: true });
  esperar(8000);
}

function comecar() {
  const x = c;
  if (!x || x.cod) return;
  clearTimeout(x.relogio);
  const falhou = (e) => { console.warn(e); if (c === x) desistir('A conversa parou por um erro de som.'); };
  x.cod = new AudioEncoder({
    output: (p) => { const b = new Uint8Array(p.byteLength); p.copyTo(b); invoke('voz_enviar', b, { headers: { id: x.id } }).catch(() => {}); },
    error: falhou,
  });
  x.cod.configure({ codec: 'opus', sampleRate: TAXA, numberOfChannels: 1, bitrate: 24000, opus: { application: 'voip', frameDuration: 40000 } });
  x.decod = new AudioDecoder({
    output: (d) => { const f = new Float32Array(d.numberOfFrames); d.copyTo(f, { planeIndex: 0, format: 'f32-planar' }); d.close(); x.fala.port.postMessage(f, [f.buffer]); },
    error: falhou,
  });
  x.decod.configure({ codec: 'opus', sampleRate: TAXA, numberOfChannels: 1 });
  x.fala = new AudioWorkletNode(x.ctx, 'voz-fala', { numberOfInputs: 0, outputChannelCount: [2] });
  x.fala.connect(x.ctx.destination);
  x.ouve = new AudioWorkletNode(x.ctx, 'voz-ouve', { numberOfOutputs: 0, channelCount: 1, channelCountMode: 'explicit' });
  let tempo = 0;
  x.ouve.port.onmessage = ({ data }) => {
    if (c !== x || x.mudo) return;
    const d = new AudioData({ format: 'f32-planar', sampleRate: TAXA, numberOfFrames: data.length, numberOfChannels: 1, timestamp: tempo, data });
    tempo += 40000;
    x.cod.encode(d); d.close();
  };
  x.ctx.createMediaStreamSource(x.fluxo).connect(x.ouve);
  x.fluxo.getAudioTracks()[0].onended = () => { if (c === x) desistir('O microfone foi desligado.'); };
  pintar();
}

let ordem = 0;
export function tocar(dono, dados) {
  if (dono.id !== c?.id || c.decod?.state !== 'configured') return;
  c.decod.decode(new EncodedAudioChunk({ type: 'key', timestamp: (ordem++) * 40000, data: dados }));
}

export function receber(m) {
  if (!c) return;
  if (m.fase === 'ligada') comecar();
  if (m.fase === 'desligada') calar(m.motivo || 'Conversa desligada.');
  if (m.fase === 'permissao') { esperar(60000); dizer('O Android está perguntando no celular deles se pode usar o microfone. Toque em “Durante o uso do app” na imagem.'); }
}

$('btVoz').onclick = () => { if (c) desistir(); else chamar(); };
$('btMudo').onclick = () => { c.mudo = !c.mudo; pintar(); };
