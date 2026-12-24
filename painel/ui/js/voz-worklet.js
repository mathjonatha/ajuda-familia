const PEDACO = 1920;

registerProcessor('voz-ouve', class extends AudioWorkletProcessor {
  constructor() { super(); this.b = new Float32Array(PEDACO); this.n = 0; }
  process([entrada]) {
    const canal = entrada[0];
    if (!canal) return true;
    for (const v of canal) {
      this.b[this.n++] = v;
      if (this.n === PEDACO) { this.port.postMessage(this.b, [this.b.buffer]); this.b = new Float32Array(PEDACO); this.n = 0; }
    }
    return true;
  }
});

registerProcessor('voz-fala', class extends AudioWorkletProcessor {
  constructor() {
    super();
    this.fila = []; this.pos = 0; this.juntar = true;
    this.port.onmessage = ({ data }) => {
      if (this.fila.length >= 8) { this.fila.splice(0, this.fila.length - 2); this.pos = 0; }
      this.fila.push(data);
      if (this.fila.length >= 2) this.juntar = false;
    };
  }
  process(_, [saida]) {
    const canal = saida[0];
    for (let i = 0; i < canal.length && !this.juntar; i++) {
      canal[i] = this.fila[0][this.pos++];
      if (this.pos === this.fila[0].length) { this.fila.shift(); this.pos = 0; this.juntar = !this.fila.length; }
    }
    for (let c = 1; c < saida.length; c++) saida[c].set(canal);
    return true;
  }
});
