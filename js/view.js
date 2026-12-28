// La foto en pantalla con sus gestos, como EditorView en Android:
// acercar con dos dedos o la rueda, deslizar ↔ para cambiar el valor y ↕ para elegir el ajuste,
// comparar con la línea, mantener presionado para ver la original, recorte, viñeta, pincel y segunda foto.

export const MODE_FRAME = 0, MODE_CROP = 1, MODE_MASK = 2, MODE_DX = 3;
export const DX_MOVE = 0, DX_ERASE = 1, DX_RESTORE = 2;

const GREEN = '#7cff00', MAG = '#ff1fd0', TEXT = '#f4fff6';
const G_NONE = 0, G_ZOOM = 1, G_SPLIT = 2, G_BRUSH = 3, G_DX = 4, G_CROP = 5, G_PENDING = 6, G_ADJ = 7, G_PICK = 8, G_POINT = 9, G_VIG = 10, G_PAN = 11, G_CORNER = 12;
export const CW = 1080, CH = 1920;   // lienzo 9:16 (como Session.CW/CH en Android)

const mul = (m, n) => [m[0] * n[0] + m[2] * n[1], m[1] * n[0] + m[3] * n[1], m[0] * n[2] + m[2] * n[3], m[1] * n[2] + m[3] * n[3],
  m[0] * n[4] + m[2] * n[5] + m[4], m[1] * n[4] + m[3] * n[5] + m[5]];
const inv = (m) => { const d = m[0] * m[3] - m[1] * m[2]; return [m[3] / d, -m[1] / d, -m[2] / d, m[0] / d, (m[2] * m[5] - m[3] * m[4]) / d, (m[1] * m[4] - m[0] * m[5]) / d]; };
const ap = (m, x, y) => [m[0] * x + m[2] * y + m[4], m[1] * x + m[3] * y + m[5]];
const clamp = (v, a, b) => v < a ? a : (v > b ? b : v);
/** Java {a,b,c,d,e,f} (x' = a·x + b·y + c) → lienzo [a, b, c, d, e, f] (x' = a·x + c·y + e). */
export const fromJava = (g, o = 0) => [g[o], g[o + 3], g[o + 1], g[o + 4], g[o + 2], g[o + 5]];
/** Lienzo [a, b, c, d, e, f]: foto bw×bh con centro (0..1), escala (ancho / ancho del espacio) y giro → espacio w×h (Session.dxMatrix). */
export function place(cx, cy, scale, angle, bw, bh, w, h) {
  const s = scale * w / bw, a = angle * Math.PI / 180, c = Math.cos(a) * s, sn = Math.sin(a) * s;
  return [c, sn, -sn, c, cx * w - (c * bw / 2 - sn * bh / 2), cy * h - (sn * bw / 2 + c * bh / 2)];
}
export { mul, inv, ap };

export class PhotoView {
  constructor(canvas, app) {
    this.c = canvas; this.x = canvas.getContext('2d'); this.app = app;
    this.mode = MODE_FRAME;
    this.zs = 1; this.tx = 0; this.ty = 0;
    this.compare = false; this.splitX = 0.5; this.holdOriginal = false;
    this.showMask = true; this.brushTool = false; this.brushAdd = true; this.brushRadius = 36; this.brushOpacity = 100;
    this.dxTool = DX_MOVE;
    this.pointPick = null; this.vigEdit = null; this.tapAnyMode = false;
    this.adjs = []; this.adjIndex = 0; this.showHint = false;
    this.frame = null; this.processed = null; this.orig = null; this.maskCanvas = null;
    this.gesture = G_NONE; this.pointers = new Map(); this.cursor = null;
    this.topAligned = true;
    this.lastTap = 0;
    this.bind();
    new ResizeObserver(() => this.resize()).observe(canvas.parentElement);
  }

  get s() { return this.app.session; }

  resize() {
    const r = this.c.parentElement.getBoundingClientRect(), dpr = Math.min(3, devicePixelRatio || 1);
    this.W = r.width; this.H = r.height; this.dpr = dpr;
    this.c.width = Math.max(1, Math.round(r.width * dpr)); this.c.height = Math.max(1, Math.round(r.height * dpr));
    this.c.style.width = r.width + 'px'; this.c.style.height = r.height + 'px';
    this.draw();
  }

  setMode(m) {
    if (m === this.mode) return;
    const cv = this.s && this.s.canvas();
    if (this.mode !== MODE_CROP || cv) this.zoomMemo = this.captureZoom();
    this.mode = m;
    this.zs = 1; this.tx = 0; this.ty = 0;
    if ((m !== MODE_CROP || cv) && this.zoomMemo) this.restoreZoom(this.zoomMemo);
    this.draw();
  }

  resetZoom() { this.zs = 1; this.tx = 0; this.ty = 0; this.draw(); }

  // ---------------------------------------------------------------- tamaños y matrices

  contentSize(m = this.mode) {
    const s = this.s; if (!s) return [1, 1];
    if (s.canvas()) return [CW, CH];   // el lienzo: el mismo tamaño en todas las pestañas
    if (m === MODE_CROP) return s.rotatedSize();
    if (m === MODE_FRAME) return s.frameSize();
    return [s.pw, s.ph];
  }

  fitFor(m = this.mode) {
    const [cw, ch] = this.contentSize(m);
    const crop = m === MODE_CROP && !this.s.canvas(), pad = crop ? 24 : 6;
    const f = Math.min((this.W - 2 * pad) / cw, (this.H - 2 * pad) / ch);
    const y = this.topAligned && !crop ? pad : (this.H - ch * f) / 2;
    return [f, (this.W - cw * f) / 2, y];
  }

  /** contenido lógico → pantalla (px CSS). */
  zf() { const [f, x, y] = this.fitFor(); return [f * this.zs, 0, 0, f * this.zs, x * this.zs + this.tx, y * this.zs + this.ty]; }
  viewScale() { return this.fitFor()[0] * this.zs; }
  toLogical(px, py) { return ap(inv(this.zf()), px, py); }

  captureZoom() {
    const s = this.s;
    if (!s || (this.zs === 1 && this.tx === 0 && this.ty === 0) || !this.W) return null;
    let [lx, ly] = this.toLogical(this.W / 2, this.H / 2);
    let per = this.viewScale();
    if (this.mode === MODE_FRAME && !s.canvas()) {
      const m = s.frameMatrix();
      [lx, ly] = ap(inv(m), lx, ly);
      per *= Math.hypot(m[0], m[1]);
    }
    return [lx, ly, per];
  }

  restoreZoom(memo) {
    const s = this.s; if (!s || !this.W) return;
    let [lx, ly, per] = memo;
    if (this.mode === MODE_FRAME && !s.canvas()) {
      const m = s.frameMatrix();
      [lx, ly] = ap(m, lx, ly);
      per /= Math.hypot(m[0], m[1]);
    }
    const [f, fx, fy] = this.fitFor();
    const zs = clamp(per / f, 0.3, 8);
    if (Math.abs(zs - 1) < 0.01) return;
    const qx = fx + lx * f, qy = fy + ly * f;
    this.zs = zs; this.tx = this.W / 2 - zs * qx; this.ty = this.H / 2 - zs * qy;
  }

  adjustable() {
    if (!this.adjs.length) return false;
    if (this.mode === MODE_FRAME) return !this.compare && !this.pointPick;
    return this.mode === MODE_MASK && !this.brushTool;
  }

  setAdjusters(list, index) {
    this.adjs = list || [];
    this.adjIndex = clamp(index, 0, Math.max(0, this.adjs.length - 1));
    this.draw();
  }

  /** Máscara del sujeto en verde: bytes 0..255 de w×h de la foto que se ajusta; m = esa foto → espacio de mezcla. */
  setMaskBytes(bytes, w, h, m) {
    if (!bytes || !bytes.length) { this.maskCanvas = null; this.draw(); return; }
    this.maskMatrix = m || [1, 0, 0, 1, 0, 0];
    if (!this.maskCanvas || this.maskCanvas.width !== w || this.maskCanvas.height !== h) {
      this.maskCanvas = document.createElement('canvas'); this.maskCanvas.width = w; this.maskCanvas.height = h;
    }
    const x = this.maskCanvas.getContext('2d'), img = x.createImageData(w, h), v = new Uint32Array(img.data.buffer);
    for (let i = 0; i < bytes.length; i++) v[i] = ((bytes[i] * 0.55) << 24) | 0x0000FF7C;   // verde con transparencia
    x.putImageData(img, 0, 0);
    this.draw();
  }

  // ---------------------------------------------------------------- dibujar

  currentBitmap() {
    if (this.s && this.s.canvas() && this.frame) return this.holdOriginal && this.orig ? this.orig : this.frame;
    if (this.mode === MODE_FRAME) return this.holdOriginal && this.orig ? this.orig : this.frame;
    return this.processed;
  }

  /** bitmap → contenido lógico */
  contentMatrix(bmp) {
    const s = this.s, [cw, ch] = this.contentSize();
    if (this.mode === MODE_CROP && !s.canvas()) {
      return mul(s.canvasMatrix(), [s.pw / bmp.width, 0, 0, s.ph / bmp.height, 0, 0]);
    }
    return [cw / bmp.width, 0, 0, ch / bmp.height, 0, 0];
  }

  draw() {
    if (this.raf) return;
    this.raf = requestAnimationFrame(() => { this.raf = 0; this.paint(); });
  }

  paint() {
    const x = this.x, d = this.dpr || 1;
    x.setTransform(1, 0, 0, 1, 0, 0);
    x.clearRect(0, 0, this.c.width, this.c.height);
    const bmp = this.currentBitmap();
    if (!bmp || !this.s) return;
    const [cw, ch] = this.contentSize();
    const zf = this.zf();
    const view = mul(zf, this.contentMatrix(bmp));
    x.imageSmoothingEnabled = true; x.imageSmoothingQuality = 'high';
    x.setTransform(d * view[0], d * view[1], d * view[2], d * view[3], d * view[4], d * view[5]);
    x.drawImage(bmp, 0, 0);
    // comparar: la original a la izquierda de la línea
    if (this.mode === MODE_FRAME && this.compare && this.orig) {
      const r = this.imgRect();
      const sx = r[0] + this.splitX * r[2];
      x.save();
      x.setTransform(d, 0, 0, d, 0, 0);
      x.beginPath(); x.rect(r[0], r[1], sx - r[0], r[3]); x.clip();
      const ov = mul(zf, [cw / this.orig.width, 0, 0, ch / this.orig.height, 0, 0]);
      x.setTransform(d * ov[0], d * ov[1], d * ov[2], d * ov[3], d * ov[4], d * ov[5]);
      x.drawImage(this.orig, 0, 0);
      x.restore();
      x.setTransform(d, 0, 0, d, 0, 0);
      x.fillStyle = GREEN; x.shadowColor = GREEN; x.shadowBlur = 10;
      x.fillRect(sx - 1, r[1], 2, r[3]); x.shadowBlur = 0;
      x.beginPath(); x.arc(sx, r[1] + r[3] / 2, 16, 0, 7); x.fill();
      x.fillStyle = '#071000'; x.font = '900 15px Inter, system-ui, sans-serif'; x.textAlign = 'center'; x.textBaseline = 'middle';
      x.fillText('⇆', sx, r[1] + r[3] / 2 + 1);
      this.tag('ANTES', Math.max(r[0] + 8, sx - 76), r[1] + 10, false);
      this.tag('DESPUÉS', Math.min(r[0] + r[2] - 88, sx + 10), r[1] + 10, true);
    }
    x.setTransform(d, 0, 0, d, 0, 0);
    if (this.mode === MODE_FRAME && this.holdOriginal) this.tag('ORIGINAL', this.W / 2 - 38, 12, false);
    if (this.mode === MODE_MASK && this.showMask && this.maskCanvas) {
      const mv = mul(zf, this.maskMatrix || [cw / this.maskCanvas.width, 0, 0, ch / this.maskCanvas.height, 0, 0]);
      x.setTransform(d * mv[0], d * mv[1], d * mv[2], d * mv[3], d * mv[4], d * mv[5]);
      x.drawImage(this.maskCanvas, 0, 0);
      x.setTransform(d, 0, 0, d, 0, 0);
    }
    if (this.mode === MODE_CROP && !this.s.canvas()) this.drawCrop();
    if (((this.mode === MODE_MASK && this.brushTool) || (this.mode === MODE_DX && this.dxTool !== DX_MOVE)) && this.cursor) {
      x.strokeStyle = MAG; x.lineWidth = 2; x.setLineDash([5, 4]);
      x.beginPath(); x.arc(this.cursor[0], this.cursor[1], this.brushRadius, 0, 7); x.stroke(); x.setLineDash([]);
    }
    if (this.s.canvas() && !this.compare && !this.holdOriginal) this.drawReelGuides();
    if (this.mode === MODE_DX && this.dxTool === DX_MOVE && this.hasMovable()) this.drawLayerBox();
    if (this.mode === MODE_FRAME && this.vigEdit && !this.compare) this.drawVig();
    if (this.pointPick && !this.compare && (this.mode === MODE_FRAME || (this.tapAnyMode && this.mode !== MODE_CROP))) this.drawPoint();
    if (this.gesture === G_PICK) this.drawPickList();
    else if (this.adjustable() && !this.holdOriginal) this.drawPill();
  }

  imgRect() {
    const [cw, ch] = this.contentSize(), zf = this.zf();
    const [x0, y0] = ap(zf, 0, 0), [x1, y1] = ap(zf, cw, ch);
    return [x0, y0, x1 - x0, y1 - y0];
  }

  tag(t, px, py, green) {
    const x = this.x;
    x.font = '800 11px Inter, system-ui, sans-serif'; x.textAlign = 'left'; x.textBaseline = 'middle';
    const w = x.measureText(t).width + 14;
    x.fillStyle = 'rgba(0,0,0,.72)'; this.rr(px, py, w, 22, 8); x.fill();
    x.fillStyle = green ? GREEN : TEXT; x.fillText(t, px + 7, py + 11.5);
  }

  rr(px, py, w, h, r) { const x = this.x; x.beginPath(); x.roundRect ? x.roundRect(px, py, w, h, r) : x.rect(px, py, w, h); }

  valueText(a) { const v = Math.round(a.get()); return (a.min < 0 && v > 0 ? '+' : '') + v; }

  drawPill() {
    const a = this.adjs[this.adjIndex]; if (!a) return;
    const x = this.x, active = this.gesture === G_ADJ;
    const fs = active ? 15 : 13;
    x.font = `700 ${fs}px Inter, system-ui, sans-serif`;
    const nw = x.measureText(a.name).width;
    x.font = `900 ${fs}px Inter, system-ui, sans-serif`;
    const val = this.valueText(a), vw = x.measureText(val).width;
    const w = nw + 10 + vw + 28, h = active ? 46 : 40, px = (this.W - w) / 2, py = 10;
    x.fillStyle = active ? 'rgba(5,8,7,.9)' : 'rgba(5,8,7,.7)'; this.rr(px, py, w, h, h / 2); x.fill();
    x.textBaseline = 'alphabetic'; x.textAlign = 'left';
    const base = py + h / 2 + fs * 0.35 - 4;
    x.font = `700 ${fs}px Inter, system-ui, sans-serif`; x.fillStyle = TEXT; x.fillText(a.name, px + 14, base);
    x.font = `900 ${fs}px Inter, system-ui, sans-serif`; x.fillStyle = GREEN; x.fillText(val, px + 14 + nw + 10, base);
    const bl = px + 14, br = px + w - 14, by = py + h - 9;
    x.fillStyle = '#1c2b21'; x.fillRect(bl, by, br - bl, 2);
    const frac = (a.get() - a.min) / (a.max - a.min), zero = a.min < 0 ? -a.min / (a.max - a.min) : 0;
    x.fillStyle = GREEN; x.fillRect(bl + Math.min(zero, frac) * (br - bl), by, Math.abs(frac - zero) * (br - bl), 2);
    if (this.showHint && !active) {
      const hint = this.app.wide ? 'Arrastra ↕ para elegir ajuste · ↔ para cambiar el valor' : '↕ elige ajuste · ↔ cambia el valor';
      x.font = '400 12px Inter, system-ui, sans-serif';
      const hw = x.measureText(hint).width + 20;
      x.fillStyle = 'rgba(5,8,7,.6)'; this.rr((this.W - hw) / 2, py + h + 8, hw, 26, 13); x.fill();
      x.fillStyle = '#dfe9e2'; x.fillText(hint, (this.W - hw) / 2 + 10, py + h + 25);
    }
  }

  drawPickList() {
    const x = this.x;
    x.fillStyle = 'rgba(0,0,0,.6)'; x.fillRect(0, 0, this.W, this.H);
    const itemH = 46, cy = this.H / 2, w = Math.min(this.W - 40, 280), px = (this.W - w) / 2;
    for (let i = 0; i < this.adjs.length; i++) {
      const y = cy + (i - this.pickSel) * itemH;
      if (y < -itemH || y > this.H + itemH) continue;
      const a = this.adjs[i], on = i === this.pickSel, alpha = Math.max(0.25, 1 - Math.abs(i - this.pickSel) * 0.18);
      if (on) { x.fillStyle = GREEN; this.rr(px, y - itemH / 2 + 4, w, itemH - 8, 20); x.fill(); }
      x.globalAlpha = on ? 1 : alpha;
      x.textBaseline = 'middle'; x.textAlign = 'left';
      x.font = '700 16px Inter, system-ui, sans-serif'; x.fillStyle = on ? '#071000' : TEXT; x.fillText(a.name, px + 18, y);
      x.font = '900 14px Inter, system-ui, sans-serif'; x.fillStyle = on ? '#071000' : GREEN; x.textAlign = 'right';
      x.fillText(this.valueText(a), px + w - 18, y);
      x.globalAlpha = 1;
    }
  }

  cropRect() {
    const p = this.s.p, r = this.imgRect();
    return [r[0] + p.cropL * r[2], r[1] + p.cropT * r[3], r[0] + p.cropR * r[2], r[1] + p.cropB * r[3]];
  }

  drawCrop() {
    const x = this.x, [l, t, r, b] = this.cropRect();
    x.fillStyle = 'rgba(0,0,0,.6)';
    x.fillRect(0, 0, this.W, t); x.fillRect(0, b, this.W, this.H - b); x.fillRect(0, t, l, b - t); x.fillRect(r, t, this.W - r, b - t);
    x.strokeStyle = 'rgba(255,255,255,.45)'; x.lineWidth = 1;
    for (let i = 1; i <= 2; i++) {
      const gx = l + (r - l) * i / 3, gy = t + (b - t) * i / 3;
      x.beginPath(); x.moveTo(gx, t); x.lineTo(gx, b); x.moveTo(l, gy); x.lineTo(r, gy); x.stroke();
    }
    x.strokeStyle = TEXT; x.lineWidth = 1.5; x.strokeRect(l, t, r - l, b - t);
    x.fillStyle = GREEN; const k = 18, w = 4;
    for (const [cx, cy, sx, sy] of [[l, t, 1, 1], [r, t, -1, 1], [l, b, 1, -1], [r, b, -1, -1]]) {
      x.fillRect(Math.min(cx, cx + sx * k), Math.min(cy, cy + sy * w), k, w);
      x.fillRect(Math.min(cx, cx + sx * w), Math.min(cy, cy + sy * k), w, k);
    }
  }

  /**
   * Lienzo 9:16: zona segura de Reels de Instagram (solo en pantalla), como Android 2.8. En el lienzo de 1080 × 1920 la
   * app tapa arriba 270 px, abajo 420 px y la columna de botones de la derecha (140 px). El borde del lienzo va en verde.
   */
  drawReelGuides() {
    const W = CW, H = CH, m = this.zf();
    const x = this.x, poly = (l, t, r, b) => { const q = [ap(m, l, t), ap(m, r, t), ap(m, r, b), ap(m, l, b)]; x.beginPath(); x.moveTo(...q[0]); for (let i = 1; i < 4; i++) x.lineTo(...q[i]); x.closePath(); };
    poly(0, 0, W, H); x.strokeStyle = GREEN; x.lineWidth = 1.6; x.stroke();
    const top = H * 270 / 1920, bottom = H * 420 / 1920, right = W * 140 / 1080;
    x.fillStyle = 'rgba(0,0,0,.25)';
    poly(0, 0, W, top); x.fill(); poly(0, H - bottom, W, H); x.fill(); poly(W - right, H * 0.45, W, H - bottom); x.fill();
    poly(W * 0.04, top, W - right, H - bottom);
    x.strokeStyle = 'rgba(255,255,255,.67)'; x.lineWidth = 1.2; x.setLineDash([5, 4]); x.stroke(); x.setLineDash([]);
    const lp = ap(m, W * 0.04, top);
    x.font = '700 10px Inter, system-ui, sans-serif'; x.fillStyle = 'rgba(255,255,255,.8)'; x.textAlign = 'left'; x.textBaseline = 'alphabetic';
    x.fillText('ZONA SEGURA REEL', lp[0] + 6, lp[1] + 14);
  }

  // Capas: la foto elegida (o la base en el lienzo) con su recuadro magenta y esquinas para cambiar el tamaño

  /** ¿Hay una foto que se pueda mover con el dedo? En el lienzo, la base también. */
  hasMovable() {
    const s = this.s; if (!s) return false;
    if (s.p.layerSel === 1 && s.hasDx()) return true;
    return s.canvas() && !s.p.layerSel;
  }

  movingBase() { const s = this.s; return s.canvas() && (!s.p.layerSel || !s.hasDx()); }

  layerT() { const p = this.s.p; return this.movingBase() ? [p.cvCx, p.cvCy, p.cvScale > 0 ? p.cvScale : 1, p.cvAngle] : [p.dxCx, p.dxCy, p.dxScale, p.dxAngle]; }

  setLayerT(cx, cy, sc, ang) {
    const p = this.s.p;
    if (this.movingBase()) { p.cvCx = cx; p.cvCy = cy; p.cvScale = sc; p.cvAngle = ang; }
    else { p.dxCx = cx; p.dxCy = cy; p.dxScale = sc; p.dxAngle = ang; }
  }

  /** Esquinas de la foto elegida en pantalla (4 puntos) y su centro. */
  layerCorners() {
    const s = this.s, [sw, sh] = s.spaceSize();
    let bw, bh;
    if (this.movingBase()) { bw = s.pw; bh = s.ph; } else { [bw, bh] = s.dxDims(); }
    const t = this.layerT(), m = mul(this.zf(), place(t[0], t[1], t[2], t[3], bw, bh, sw, sh));
    return [ap(m, 0, 0), ap(m, bw, 0), ap(m, bw, bh), ap(m, 0, bh), ap(m, bw / 2, bh / 2)];
  }

  drawLayerBox() {
    const q = this.layerCorners(), x = this.x;
    x.strokeStyle = MAG; x.lineWidth = 2;
    x.beginPath(); x.moveTo(...q[0]); for (let k = 1; k < 4; k++) x.lineTo(...q[k]); x.closePath(); x.stroke();
    for (let k = 0; k < 4; k++) {
      x.beginPath(); x.arc(q[k][0], q[k][1], 9, 0, 7);
      x.fillStyle = '#fff'; x.fill(); x.strokeStyle = MAG; x.lineWidth = 2.5; x.stroke();
    }
  }

  /** ¿Tocó una esquina de la foto elegida? */
  cornerAt(px, py) {
    const q = this.layerCorners();
    for (let k = 0; k < 4; k++) if (Math.hypot(px - q[k][0], py - q[k][1]) < 26) {
      this.cornerC = q[4]; this.cornerD0 = Math.hypot(px - q[4][0], py - q[4][1]); this.cornerS0 = this.layerT()[2];
      return this.cornerD0 > 1;
    }
    return false;
  }

  moveCorner(px, py) {
    const t = this.layerT(), d = Math.hypot(px - this.cornerC[0], py - this.cornerC[1]);
    this.setLayerT(t[0], t[1], clamp(this.cornerS0 * d / this.cornerD0, 0.05, 10), t[3]);
    this.app.onDxChanged(false);
  }

  // Viñeta: punto verde = centro, blancos = abrir o cerrar, magenta = girar
  vigScreen() {
    const [cw, ch] = this.contentSize(), g = this.vigEdit.get(cw, ch), zf = this.zf();
    const cx = g[0] * cw, cy = g[1] * ch, ax = g[2] * cw, ay = g[3] * ch, an = g[4] * Math.PI / 180;
    const cs = Math.cos(an), sn = Math.sin(an);
    const c = ap(zf, cx, cy), r = ap(zf, cx + ax * cs, cy + ax * sn), t = ap(zf, cx + ay * sn, cy - ay * cs);
    const sc = this.viewScale();
    const k = (ax * sc + 34) / (ax * sc || 1);
    const rot = [c[0] + (r[0] - c[0]) * k, c[1] + (r[1] - c[1]) * k];
    return { c, r, t, rot, rx: ax * sc, ry: ay * sc, deg: g[4], canTurn: g[5] !== 0 };
  }

  drawVig() {
    const x = this.x, v = this.vigScreen();
    x.save(); x.shadowColor = '#000'; x.shadowBlur = 3;
    x.strokeStyle = 'rgba(255,255,255,.87)'; x.lineWidth = 1.6;
    x.beginPath(); x.ellipse(v.c[0], v.c[1], Math.max(1, v.rx), Math.max(1, v.ry), v.deg * Math.PI / 180, 0, 7); x.stroke();
    if (v.canTurn) { x.lineWidth = 1.2; x.beginPath(); x.moveTo(v.r[0], v.r[1]); x.lineTo(v.rot[0], v.rot[1]); x.stroke(); }
    x.fillStyle = GREEN; x.beginPath(); x.arc(v.c[0], v.c[1], 8, 0, 7); x.fill();
    x.fillStyle = '#fff'; x.beginPath(); x.arc(v.r[0], v.r[1], 7, 0, 7); x.fill(); x.beginPath(); x.arc(v.t[0], v.t[1], 7, 0, 7); x.fill();
    if (v.canTurn) {
      x.fillStyle = MAG; x.beginPath(); x.arc(v.rot[0], v.rot[1], 9, 0, 7); x.fill();
      x.shadowBlur = 0; x.strokeStyle = '#fff'; x.lineWidth = 1.6;
      x.beginPath(); x.arc(v.rot[0], v.rot[1], 4.5, -60 * Math.PI / 180, 220 * Math.PI / 180); x.stroke();
    }
    x.restore();
  }

  vigHit(px, py) {
    const v = this.vigScreen(), pts = [v.c, v.r, v.t]; if (v.canTurn) pts.push(v.rot);
    let best = -1, bd = 26;
    pts.forEach((p, k) => { const d = Math.hypot(px - p[0], py - p[1]); if (d < bd) { bd = d; best = k; } });
    return best;
  }

  moveVig(px, py, commit) {
    const [cw, ch] = this.contentSize();
    const [lx, ly] = this.toLogical(px, py);
    const nx = lx / cw, ny = ly / ch, g = this.vigEdit.get(cw, ch);
    if (this.vigWhich === 0) { this.vigEdit.setCenter(clamp(nx, 0, 1), clamp(ny, 0, 1), commit); return; }
    const a = g[4] * Math.PI / 180, cs = Math.cos(a), sn = Math.sin(a);
    const dx = (nx - g[0]) * cw, dy = (ny - g[1]) * ch;
    if (this.vigWhich === 3) {
      let deg = Math.atan2(dy, dx) * 180 / Math.PI;
      while (deg > 90) deg -= 180; while (deg < -90) deg += 180;
      if (Math.abs(deg) < 3) deg = 0;
      this.vigEdit.setAngle(deg, commit);
    } else if (this.vigWhich === 1) {
      this.vigEdit.setAxis(true, Math.max(0.02, Math.abs(dx * cs + dy * sn) / cw), cw, ch, commit);
    } else {
      this.vigEdit.setAxis(false, Math.max(0.02, Math.abs(dx * sn - dy * cs) / ch), cw, ch, commit);
    }
  }

  drawPoint() {
    const pt = this.pointPick.get(); if (!pt) return;
    const [cw, ch] = this.contentSize(), [vx, vy] = ap(this.zf(), pt[0] * cw, pt[1] * ch), x = this.x;
    x.save(); x.strokeStyle = MAG; x.lineWidth = 2.5; x.shadowColor = '#000'; x.shadowBlur = 4;
    x.beginPath(); x.arc(vx, vy, 18, 0, 7);
    x.moveTo(vx - 28, vy); x.lineTo(vx - 8, vy); x.moveTo(vx + 8, vy); x.lineTo(vx + 28, vy);
    x.moveTo(vx, vy - 28); x.lineTo(vx, vy - 8); x.moveTo(vx, vy + 8); x.lineTo(vx, vy + 28); x.stroke(); x.restore();
    const hint = this.app.wide ? 'Haz clic o arrastra para colocarlo' : 'Toca o arrastra para colocarlo';
    x.font = '700 12px Inter, system-ui, sans-serif';
    const tw = x.measureText(hint).width + 24;
    x.fillStyle = 'rgba(5,8,7,.85)'; this.rr((this.W - tw) / 2, 10, tw, 32, 16); x.fill();
    x.fillStyle = TEXT; x.textAlign = 'left'; x.textBaseline = 'middle'; x.fillText(hint, (this.W - tw) / 2 + 12, 26);
  }

  setPoint(px, py, commit) {
    const [cw, ch] = this.contentSize(), [lx, ly] = this.toLogical(px, py);
    this.pointPick.set(clamp(lx / cw, 0, 1), clamp(ly / ch, 0, 1), commit);
    this.draw();
  }

  // ---------------------------------------------------------------- gestos

  bind() {
    const c = this.c;
    c.addEventListener('pointerdown', e => this.down(e));
    c.addEventListener('pointermove', e => this.move(e));
    c.addEventListener('pointerup', e => this.up(e));
    c.addEventListener('pointercancel', e => this.up(e, true));
    c.addEventListener('pointerleave', () => { if (!this.pointers.size) { this.cursor = null; this.draw(); } });
    c.addEventListener('contextmenu', e => e.preventDefault());
    c.addEventListener('wheel', e => this.wheel(e), { passive: false });
  }

  pos(e) { const r = this.c.getBoundingClientRect(); return [e.clientX - r.left, e.clientY - r.top]; }

  down(e) {
    if (!this.s || !this.currentBitmap()) return;
    this.c.setPointerCapture(e.pointerId);
    const [px, py] = this.pos(e);
    this.pointers.set(e.pointerId, [px, py]);
    this.cursor = [px, py];
    const now = performance.now();
    if (this.pointers.size === 1) {
      // doble toque: regresa la foto a su lugar
      if (now - this.lastTap < 300 && Math.hypot(px - this.lastTapX, py - this.lastTapY) < 30 && (this.mode !== MODE_CROP || this.s.canvas()) && !this.brushTool && !(this.mode === MODE_DX)) {
        this.resetZoom(); this.lastTap = 0; this.gesture = G_NONE; return;
      }
      this.lastTap = now; this.lastTapX = px; this.lastTapY = py;
      this.downX = px; this.downY = py; this.lastX = px; this.lastY = py;
      this.gesture = G_NONE;
      // botón central o Alt: mover la foto acercada
      if (e.button === 1 || (e.altKey && e.pointerType === 'mouse')) { this.gesture = G_PAN; this.panStart = [this.tx, this.ty]; return; }
      const vh = (this.mode === MODE_FRAME && !this.compare && this.vigEdit && !this.pointPick) ? this.vigHit(px, py) : -1;
      if (this.mode === MODE_FRAME && this.compare) { this.gesture = G_SPLIT; this.moveSplit(px); }
      else if (vh >= 0) { this.gesture = G_VIG; this.vigWhich = vh; }
      else if (this.pointPick && (this.mode === MODE_FRAME || (this.tapAnyMode && this.mode !== MODE_CROP))) { this.gesture = G_POINT; this.setPoint(px, py, false); }
      else if ((this.mode === MODE_MASK && this.brushTool) || (this.mode === MODE_DX && this.dxTool !== DX_MOVE)) { this.gesture = G_BRUSH; this.brushAt(px, py, true); }
      else if (this.mode === MODE_DX && this.dxTool === DX_MOVE && this.hasMovable() && this.cornerAt(px, py)) { this.gesture = G_CORNER; }
      else if (this.mode === MODE_DX && this.dxTool === DX_MOVE && this.hasMovable()) { this.gesture = G_DX; this.startDx(); }
      else if (this.mode === MODE_CROP && !this.s.canvas()) this.startCrop(px, py);
      else if (this.adjustable()) { this.gesture = G_PENDING; }
      clearTimeout(this.holdT);
      if (this.mode === MODE_FRAME && !this.compare && (this.gesture === G_NONE || this.gesture === G_PENDING)) {
        this.holdT = setTimeout(() => {
          if (this.gesture === G_NONE || this.gesture === G_PENDING) { this.holdOriginal = true; this.app.wantOriginal(); this.draw(); }
        }, 450);
      }
    } else if (this.pointers.size === 2) {
      clearTimeout(this.holdT);
      if (this.gesture === G_ADJ) this.app.onAdjust(true);
      if (this.gesture === G_BRUSH) this.app.onBrush(false, true);
      if (this.gesture === G_CORNER) this.app.onDxChanged(true);
      if (this.mode === MODE_DX && this.dxTool === DX_MOVE && this.hasMovable()) { this.gesture = G_DX; this.startDx(); }
      else if (this.mode !== MODE_CROP || this.s.canvas()) { this.gesture = G_ZOOM; this.startZoom(); }
      this.holdOriginal = false; this.cursor = null;
    }
    this.draw();
  }

  move(e) {
    const [px, py] = this.pos(e);
    if (!this.pointers.has(e.pointerId)) {   // ratón sin presionar: solo el círculo del pincel
      this.cursor = [px, py];
      if ((this.mode === MODE_MASK && this.brushTool) || (this.mode === MODE_DX && this.dxTool !== DX_MOVE)) this.draw();
      return;
    }
    this.pointers.set(e.pointerId, [px, py]);
    this.cursor = [px, py];
    const g = this.gesture;
    if (g === G_ZOOM && this.pointers.size >= 2) this.moveZoom();
    else if (g === G_PAN) { this.tx = this.panStart[0] + px - this.downX; this.ty = this.panStart[1] + py - this.downY; }
    else if (g === G_SPLIT) this.moveSplit(px);
    else if (g === G_BRUSH) this.brushAt(px, py, false);
    else if (g === G_DX) this.moveDx();
    else if (g === G_CORNER) this.moveCorner(px, py);
    else if (g === G_CROP) this.moveCrop(px, py);
    else if (g === G_PENDING) this.decideSwipe(px, py);
    else if (g === G_ADJ) this.moveAdj(px);
    else if (g === G_PICK) this.movePick(py);
    else if (g === G_POINT) this.setPoint(px, py, false);
    else if (g === G_VIG) this.moveVig(px, py, false);
    if (Math.hypot(px - this.downX, py - this.downY) > 10) clearTimeout(this.holdT);
    this.draw();
  }

  up(e, cancel) {
    if (!this.pointers.has(e.pointerId)) return;
    const [px, py] = this.pos(e);
    this.pointers.delete(e.pointerId);
    if (this.pointers.size === 1) {
      if (this.gesture === G_DX) { const [q] = this.pointers.values(); this.downX = q[0]; this.downY = q[1]; this.startDx(true); }
      else if (this.gesture === G_ZOOM) this.gesture = G_NONE;
      return;
    }
    if (this.pointers.size > 1) return;
    clearTimeout(this.holdT);
    const g = this.gesture;
    if (g === G_BRUSH) this.app.onBrush(false, true);
    if (g === G_DX || g === G_CORNER) this.app.onDxChanged(true);
    if (g === G_CROP) this.app.onCropChanged(true);
    if (g === G_ADJ) this.app.onAdjust(true);
    if (g === G_POINT && !cancel) this.setPoint(px, py, true);
    if (g === G_VIG) this.moveVig(px, py, true);
    if (g === G_PICK) { this.adjIndex = this.pickSel; this.app.onPick(this.pickSel); }
    this.gesture = G_NONE;
    if (this.holdOriginal) { this.holdOriginal = false; }
    if (e.pointerType !== 'mouse') this.cursor = null;
    this.draw();
  }

  wheel(e) {
    if (!this.s || (this.mode === MODE_CROP && !this.s.canvas())) return;
    e.preventDefault();
    const [px, py] = this.pos(e);
    const k = Math.exp(-e.deltaY * (e.ctrlKey ? 0.01 : 0.0015));
    const target = clamp(this.zs * k, 0.3, 8), kk = target / this.zs;
    this.tx = px - (px - this.tx) * kk; this.ty = py - (py - this.ty) * kk; this.zs = target;
    this.draw();
  }

  decideSwipe(px, py) {
    const dx = px - this.downX, dy = py - this.downY;
    if (Math.abs(dx) < 10 && Math.abs(dy) < 10) return;
    if (this.holdOriginal) return;
    if (Math.abs(dx) > Math.abs(dy)) {
      this.gesture = G_ADJ; this.downX = px; this.adjStart = this.adjs[this.adjIndex].get();
    } else {
      this.gesture = G_PICK; this.downY = py; this.pickStart = this.adjIndex; this.pickSel = this.adjIndex;
    }
    if (this.showHint) { this.showHint = false; this.app.hintSeen(); }
  }

  moveAdj(px) {
    const a = this.adjs[this.adjIndex], range = a.max - a.min;
    let v = this.adjStart + (px - this.downX) / (this.W * 0.9) * range;
    v = clamp(Math.round(v), a.min, a.max);
    if (v !== a.get()) {
      const old = a.get();
      if (((old < 0 && v >= 0) || (old > 0 && v <= 0) || v === a.min || v === a.max) && navigator.vibrate) navigator.vibrate(8);
      a.set(v); this.app.onAdjust(false);
    }
  }

  movePick(py) {
    const sel = clamp(this.pickStart + Math.round((this.downY - py) / 46), 0, this.adjs.length - 1);
    if (sel !== this.pickSel) { this.pickSel = sel; if (navigator.vibrate) navigator.vibrate(6); }
  }

  moveSplit(px) { const r = this.imgRect(); this.splitX = clamp((px - r[0]) / r[2], 0, 1); }

  startZoom() {
    const [a, b] = [...this.pointers.values()];
    this.z0 = [this.zs, this.tx, this.ty]; this.span0 = Math.hypot(a[0] - b[0], a[1] - b[1]);
    this.mid0 = [(a[0] + b[0]) / 2, (a[1] + b[1]) / 2];
  }

  moveZoom() {
    const [a, b] = [...this.pointers.values()];
    const sp = Math.hypot(a[0] - b[0], a[1] - b[1]), mx = (a[0] + b[0]) / 2, my = (a[1] + b[1]) / 2;
    const [zs0, tx0, ty0] = this.z0;
    const target = clamp(zs0 * (this.span0 > 0 ? sp / this.span0 : 1), 0.3, 8), k = target / zs0;
    this.zs = target;
    this.tx = this.mid0[0] - (this.mid0[0] - tx0) * k + (mx - this.mid0[0]);
    this.ty = this.mid0[1] - (this.mid0[1] - ty0) * k + (my - this.mid0[1]);
  }

  // Pincel: el sujeto se pinta en píxeles de la foto que se ajusta; el borrador de la capa, en el espacio de mezcla
  brushAt(px, py, start) {
    const s = this.s;
    let [lx, ly] = this.toLogical(px, py);
    let rad = this.brushRadius / this.viewScale();
    const which = this.mode === MODE_MASK ? 0 : 1;
    if (which === 0) {
      const m = s.ownerToSpace();
      [lx, ly] = ap(inv(m), lx, ly);
      rad /= Math.hypot(m[0], m[1]);
    } else {
      const [cw] = s.spaceSize(), [mw, mh] = s.dxMaskDims(), [, ch] = s.spaceSize();
      lx *= mw / cw; ly *= mh / ch; rad *= mw / cw;
    }
    const add = this.mode === MODE_MASK ? this.brushAdd : this.dxTool === DX_RESTORE;
    const op = this.mode === MODE_MASK ? clamp(this.brushOpacity / 100, 0.01, 1) : 1;
    const list = [];
    if (start) list.push(lx, ly, rad);
    else {
      const dx = lx - this.lastBX, dy = ly - this.lastBY, d = Math.hypot(dx, dy);
      const steps = Math.max(1, Math.floor(d / Math.max(1, rad * 0.3)));
      for (let i = 1; i <= steps; i++) list.push(this.lastBX + dx * i / steps, this.lastBY + dy * i / steps, rad);
    }
    this.lastBX = lx; this.lastBY = ly;
    this.app.brush(which, start, list, add, op);
  }

  startDx(single) {
    this.dx0 = this.layerT();
    const pts = [...this.pointers.values()];
    if (!single && pts.length >= 2) {
      const [a, b] = pts;
      this.span0 = Math.hypot(a[0] - b[0], a[1] - b[1]); this.ang0 = Math.atan2(b[1] - a[1], b[0] - a[0]) * 180 / Math.PI;
      this.mid0 = [(a[0] + b[0]) / 2, (a[1] + b[1]) / 2];
    } else {
      this.span0 = 0; const q = pts[0] || [this.downX, this.downY]; this.mid0 = [q[0], q[1]];
    }
  }

  moveDx() {
    const sc = this.viewScale(), pts = [...this.pointers.values()];
    let mx, my, scale = this.dx0[2], ang = this.dx0[3];
    if (pts.length >= 2 && this.span0 > 0) {
      const [a, b] = pts;
      mx = (a[0] + b[0]) / 2; my = (a[1] + b[1]) / 2;
      scale = clamp(this.dx0[2] * Math.hypot(a[0] - b[0], a[1] - b[1]) / this.span0, 0.05, 10);
      ang = this.dx0[3] + (Math.atan2(b[1] - a[1], b[0] - a[0]) * 180 / Math.PI - this.ang0);
      if (Math.abs(ang - Math.round(ang / 90) * 90) < 2.5) ang = Math.round(ang / 90) * 90;   // imán en 0°, 90°…
    } else { [mx, my] = pts[0]; }
    const [sw, sh] = this.s.spaceSize();
    this.setLayerT(this.dx0[0] + (mx - this.mid0[0]) / sc / sw, this.dx0[1] + (my - this.mid0[1]) / sc / sh, scale, ang);
    this.app.onDxChanged(false);
  }

  /** Con el ratón: rueda + Mayús escala la segunda foto, rueda + Ctrl la gira. */
  dxWheel(e) { }

  startCrop(px, py) {
    const [l, t, r, b] = this.cropRect(), tol = 28;
    let h = 0;
    const nearL = Math.abs(px - l) < tol, nearR = Math.abs(px - r) < tol, nearT = Math.abs(py - t) < tol, nearB = Math.abs(py - b) < tol;
    const inY = py > t - tol && py < b + tol, inX = px > l - tol && px < r + tol;
    if (nearL && inY) h |= 1; if (nearR && inY) h |= 4; if (nearT && inX) h |= 2; if (nearB && inX) h |= 8;
    if ((h & 5) === 5) h &= Math.abs(px - l) < Math.abs(px - r) ? ~4 : ~1;
    if ((h & 10) === 10) h &= Math.abs(py - t) < Math.abs(py - b) ? ~8 : ~2;
    if (h === 0 && px > l && px < r && py > t && py < b) h = 16;
    this.cropHandle = h;
    if (!h) return;
    this.gesture = G_CROP;
    const p = this.s.p;
    this.crop0 = [p.cropL, p.cropT, p.cropR, p.cropB];
  }

  moveCrop(px, py) {
    const ir = this.imgRect(), [cw, ch] = this.contentSize();
    const dx = (px - this.downX) / ir[2], dy = (py - this.downY) / ir[3];
    const p = this.s.p, H = this.cropHandle, min = 0.06;
    let [l, t, r, b] = this.crop0;
    if (H === 16) {
      const w = r - l, hh = b - t;
      l = clamp(l + dx, 0, 1 - w); t = clamp(t + dy, 0, 1 - hh); r = l + w; b = t + hh;
    } else {
      if (H & 1) l = clamp(l + dx, 0, r - min);
      if (H & 4) r = clamp(r + dx, l + min, 1);
      if (H & 2) t = clamp(t + dy, 0, b - min);
      if (H & 8) b = clamp(b + dy, t + min, 1);
      const ratio = this.s.ratioFor(cw, ch);
      if (ratio > 0) {
        let wpx = (r - l) * cw, hpx = (b - t) * ch;
        const horiz = (H & 5) !== 0, vert = (H & 10) !== 0;
        if (horiz && !vert) hpx = wpx / ratio;
        else if (vert && !horiz) wpx = hpx * ratio;
        else { if (wpx / hpx > ratio) wpx = hpx * ratio; else hpx = wpx / ratio; }
        let nw = Math.min(1, wpx / cw), nh = Math.min(1, hpx / ch);
        if (nw * cw / ratio > ch + 0.5) { nh = 1; nw = ch * ratio / cw; }
        if (nh * ch * ratio > cw + 0.5) { nw = 1; nh = cw / ratio / ch; }
        nw = clamp(nw, min, 1); nh = clamp(nh, min, 1);
        if (H & 1) l = r - nw; else if (H & 4) r = l + nw; else { const cx = (this.crop0[0] + this.crop0[2]) / 2; l = cx - nw / 2; r = cx + nw / 2; }
        if (H & 2) t = b - nh; else if (H & 8) b = t + nh; else { const cy = (this.crop0[1] + this.crop0[3]) / 2; t = cy - nh / 2; b = cy + nh / 2; }
        if (l < 0) { r -= l; l = 0; } if (r > 1) { l -= r - 1; r = 1; }
        if (t < 0) { b -= t; t = 0; } if (b > 1) { t -= b - 1; b = 1; }
        l = Math.max(0, l); t = Math.max(0, t);
      }
    }
    p.cropL = l; p.cropT = t; p.cropR = r; p.cropB = b;
    this.app.onCropChanged(false);
  }
}
