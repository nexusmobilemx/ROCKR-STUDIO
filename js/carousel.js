// Carrusel 3:4 para Instagram, como CarouselActivity/CarouselView/CarouselDraw en Android.
// Un lienzo continuo de N slides de 1080 × 1440 con fotos como capas: mover, escalar, girar,
// recortar, zonas ("Ocupa"), fusión, pincel, capas, fondo, look, ajustes, FX, vista IG y guardado.
import * as G from './engine.js';

const SW = 1080, SH = 1440, MAX_SLIDES = 20, MAX_SPAN = 3;
const BLEND_NAMES = ['Normal', 'Trama', 'Multiplicar', 'Superponer', 'Luz suave', 'Aclarar', 'Oscurecer', 'Diferencia'];
const BLEND_OPS = ['source-over', 'screen', 'multiply', 'overlay', 'soft-light', 'lighten', 'darken', 'difference'];
const ADJ_NAMES = ['Exposición', 'Contraste', 'Altas luces', 'Sombras', 'Blancos', 'Negros', 'Temperatura', 'Tinte', 'Vibrancia', 'Saturación'];
const LOOK_NAMES = ['Original', 'Teal & orange', 'B/N de concierto', 'Película cálida', 'Neón nocturno', 'Frío desaturado', 'Naranja oscuro'];
const BG_COLORS = [0xFF000000, 0xFFFFFFFF, 0xFF141414, 0xFF7CFF00, 0xFFFF1FD0];
const BG_NAMES = ['Negro', 'Blanco', 'Gris oscuro', 'Verde neón', 'Magenta'];
const FX_NAMES = ['Glow', 'Halación', 'Destellos', 'Destello', 'Movimiento', 'RGB', 'Fugas', 'Neblina'];
const FX_KEYS = ['glow', 'halation', 'stars', 'flare', 'motion', 'rgbSplit', 'leak', 'haze'];
const FX_ALL = ['glow', 'glowSize', 'halation', 'stars', 'starLength', 'starPoints', 'flare', 'flareX', 'flareY', 'flareColor',
  'motion', 'motionType', 'motionAngle', 'motionCx', 'motionCy', 'motionSubject', 'fxProtect', 'rgbSplit', 'leak', 'leakStyle', 'haze', 'hazeColor'];
const FX_RESET = { glow: 0, glowSize: 50, halation: 0, stars: 0, starLength: 50, starPoints: 1, flare: 0, flareX: 0.5, flareY: 0.3, flareColor: 0,
  motion: 0, motionType: 0, motionAngle: 0, motionCx: 0.5, motionCy: 0.5, motionSubject: 0, fxProtect: 0, rgbSplit: 0, leak: 0, leakStyle: 0, haze: 0, hazeColor: 0 };
const STAR_NAMES = ['4 puntas', '6 puntas', '8 puntas'], FLARE_NAMES = ['Azul', 'Cálido'];
const LEAK_NAMES = ['Cálida', 'Roja', 'Ámbar', 'Magenta'], HAZE_NAMES = ['Humo blanco', 'Azul', 'Magenta', 'Ámbar'];
const MOTION_OPTS = ['Zoom', 'Giro', 'Horizontal', 'Diagonal', 'Vertical'];
const GREEN = '#7cff00', MAG = '#ff1fd0', TEXT = '#f4fff6', MUTED = '#9aa69d';

const clamp = (v, a, b) => v < a ? a : (v > b ? b : v);
const $ = s => document.querySelector(s);
const el = (tag, cls, text) => { const e = document.createElement(tag); if (cls) e.className = cls; if (text != null) e.textContent = text; return e; };
const anyAdj = a => !!a && a.some(v => Math.abs(v) > 0.01);
const adjKey = a => a.map(v => Math.round(v * 10)).join(',');
const adjText = a => anyAdj(a) ? a.map(v => +v.toFixed(2)).join(',') : '';
const usesFx = f => FX_KEYS.some(k => f[k] > 0);
const fxText = f => FX_ALL.map(k => k + '=' + (+f[k] || 0)).join(';');
const css = argb => '#' + ((argb >>> 0) & 0xFFFFFF).toString(16).padStart(6, '0');

// ------------------------------------------------------------------ modelo (core/Carousel.java)

function newLayer(src, pw, ph) {
  return { src, pw, ph, c0x: 0, c0y: 0, c1x: pw, c1y: ph, scale: 1, x: 0, y: 0, angle: 0, zoneStart: 0, zoneSpan: 0,
    blend: 0, opacity: 1, mask: null, maskW: 0, maskH: 0, maskVersion: 0, adj: null, locked: false };
}
const copyLayer = l => Object.assign({}, l, { mask: l.mask ? l.mask.slice() : null, adj: l.adj ? l.adj.slice() : null });
const frameW = l => (l.c1x - l.c0x) * l.scale, frameH = l => (l.c1y - l.c0y) * l.scale;
const zone = l => l.zoneSpan <= 0 ? null : [l.zoneStart * SW, 0, (l.zoneStart + l.zoneSpan) * SW, SH];
function corners(l) {
  const hw = frameW(l) / 2, hh = frameH(l) / 2, a = l.angle * Math.PI / 180, co = Math.cos(a), si = Math.sin(a);
  const lx = [-hw, hw, hw, -hw], ly = [-hh, -hh, hh, hh], out = [];
  for (let i = 0; i < 4; i++) out.push(l.x + lx[i] * co - ly[i] * si, l.y + lx[i] * si + ly[i] * co);
  return out;
}
function bounds(l) {
  const c = corners(l); let L = c[0], T = c[1], R = c[0], B = c[1];
  for (let i = 1; i < 4; i++) { L = Math.min(L, c[2 * i]); R = Math.max(R, c[2 * i]); T = Math.min(T, c[2 * i + 1]); B = Math.max(B, c[2 * i + 1]); }
  return [L, T, R, B];
}
function visibleBounds(l) { const b = bounds(l), z = zone(l); return z ? [Math.max(b[0], z[0]), Math.max(b[1], z[1]), Math.min(b[2], z[2]), Math.min(b[3], z[3])] : b; }
function toLocal(l, px, py) { const a = -l.angle * Math.PI / 180, dx = px - l.x, dy = py - l.y, co = Math.cos(a), si = Math.sin(a); return [dx * co - dy * si, dx * si + dy * co]; }
function contains(l, px, py) {
  const z = zone(l); if (z && (px < z[0] || px > z[2] || py < z[1] || py > z[3])) return false;
  const p = toLocal(l, px, py); return Math.abs(p[0]) <= frameW(l) / 2 && Math.abs(p[1]) <= frameH(l) / 2;
}
function insideFrame(l, px, py) { const p = toLocal(l, px, py); return Math.abs(p[0]) <= frameW(l) / 2 && Math.abs(p[1]) <= frameH(l) / 2; }
function moveLocal(l, lx, ly) { const a = l.angle * Math.PI / 180, co = Math.cos(a), si = Math.sin(a); l.x += lx * co - ly * si; l.y += lx * si + ly * co; }
function cropEdge(l, side, deltaLocal) {
  const d = deltaLocal / l.scale, min = 24 / l.scale;
  if (side === 0) { const n = clamp(l.c0x + d, 0, l.c1x - min); moveLocal(l, (n - l.c0x) * l.scale / 2, 0); l.c0x = n; }
  else if (side === 2) { const n = clamp(l.c1x + d, l.c0x + min, l.pw); moveLocal(l, (n - l.c1x) * l.scale / 2, 0); l.c1x = n; }
  else if (side === 1) { const n = clamp(l.c0y + d, 0, l.c1y - min); moveLocal(l, 0, (n - l.c0y) * l.scale / 2); l.c0y = n; }
  else { const n = clamp(l.c1y + d, l.c0y + min, l.ph); moveLocal(l, 0, (n - l.c1y) * l.scale / 2); l.c1y = n; }
}
function panContent(l, dxc, dyc) {
  const a = -l.angle * Math.PI / 180, co = Math.cos(a), si = Math.sin(a);
  const lx = dxc * co - dyc * si, ly = dxc * si + dyc * co, sx = -lx / l.scale, sy = -ly / l.scale;
  const w = l.c1x - l.c0x, h = l.c1y - l.c0y, n0x = clamp(l.c0x + sx, 0, l.pw - w), n0y = clamp(l.c0y + sy, 0, l.ph - h);
  l.c0x = n0x; l.c1x = n0x + w; l.c0y = n0y; l.c1y = n0y + h;
}
function ensureMask(l) {
  if (l.mask) return;
  const k = 512 / Math.max(l.pw, l.ph);
  l.maskW = Math.max(8, Math.round(l.pw * k)); l.maskH = Math.max(8, Math.round(l.ph * k));
  l.mask = new Uint8Array(l.maskW * l.maskH).fill(255);
}
const smooth = (a, b, x) => { const t = clamp((x - a) / (b - a), 0, 1); return t * t * (3 - 2 * t); };
function dab(l, cx, cy, radius, add, strength) {
  const w = l.maskW, h = l.maskH, a = l.mask;
  const x0 = Math.max(0, Math.floor(cx - radius - 1)), x1 = Math.min(w - 1, Math.floor(cx + radius + 1));
  const y0 = Math.max(0, Math.floor(cy - radius - 1)), y1 = Math.min(h - 1, Math.floor(cy + radius + 1)), inner = radius * 0.45;
  for (let y = y0; y <= y1; y++) for (let x = x0; x <= x1; x++) {
    const dx = x + 0.5 - cx, dy = y + 0.5 - cy, d = Math.sqrt(dx * dx + dy * dy);
    if (d > radius) continue;
    const t = (d <= inner ? 1 : 1 - smooth(inner, radius, d)) * strength, i = y * w + x, cur = a[i], target = add ? 255 : 0;
    a[i] = Math.round(cur + (target - cur) * t);
  }
}
function brushLayer(l, px, py, rCanvas, restore) {
  ensureMask(l);
  const p = toLocal(l, px, py), fx = p[0] / l.scale + (l.c0x + l.c1x) / 2, fy = p[1] / l.scale + (l.c0y + l.c1y) / 2;
  dab(l, fx * l.maskW / l.pw, fy * l.maskH / l.ph, Math.max(1, rCanvas / l.scale * l.maskW / l.pw), restore, 0.6);
  l.maskVersion++;
}
const hasMaskEdits = l => !!l.mask && l.mask.some(b => b !== 255);

class Model {
  constructor() { this.slides = 4; this.background = 0xFF000000; this.look = 0; this.lookAmount = 80; this.layers = []; this.fx = Object.assign({}, FX_RESET); this.adj = new Array(10).fill(0); }
  canvasW() { return this.slides * SW; }
  copy() { const c = new Model(); Object.assign(c, this, { layers: this.layers.map(copyLayer), fx: Object.assign({}, this.fx), adj: this.adj.slice() }); return c; }
  slideAt(x) { return clamp(Math.floor(x / SW), 0, this.slides - 1); }
  followZone(l) { if (l.zoneSpan <= 0) return; l.zoneSpan = Math.min(l.zoneSpan, this.slides); l.zoneStart = clamp(Math.round(l.x / SW - l.zoneSpan / 2), 0, this.slides - l.zoneSpan); }
  fillsZone(l) {
    let z = zone(l); if (!z) { const s = this.slideAt(l.x); z = [s * SW, 0, (s + 1) * SW, SH]; }
    const b = bounds(l); return l.angle % 360 === 0 && b[0] <= z[0] + 2 && b[1] <= z[1] + 2 && b[2] >= z[2] - 2 && b[3] >= z[3] - 2;
  }
  setSpan(l, span) { const filled = this.fillsZone(l); if (span <= 0) { l.zoneSpan = 0; return; } l.zoneSpan = Math.min(span, MAX_SPAN, this.slides); this.followZone(l); if (filled) this.fillZone(l); }
  fillZone(l) {
    if (l.zoneSpan <= 0) { const s = this.slideAt(l.x); fillRect(l, s * SW, 0, SW, SH); return; }
    this.followZone(l); const st = l.zoneStart, sp = l.zoneSpan; fillRect(l, st * SW, 0, sp * SW, SH); l.zoneStart = st; l.zoneSpan = sp;
  }
  fitInZone(l) {
    if (l.zoneSpan <= 0) { const keep = l.zoneSpan; this.fitInSlide(l); l.zoneSpan = keep; return; }
    this.followZone(l); const zw = l.zoneSpan * SW;
    Object.assign(l, { c0x: 0, c0y: 0, c1x: l.pw, c1y: l.ph, scale: Math.min(zw / l.pw, SH / l.ph), x: l.zoneStart * SW + zw / 2, y: SH / 2, angle: 0 });
  }
  fitInSlide(l) {
    const s = this.slideAt(l.x);
    Object.assign(l, { c0x: 0, c0y: 0, c1x: l.pw, c1y: l.ph, scale: Math.min(SW / l.pw, SH / l.ph), x: s * SW + SW / 2, y: SH / 2, angle: 0, zoneStart: s, zoneSpan: 1 });
  }
  initialLayout(mode) {
    const L = this.layers;
    if (mode === 1 && L.length) {
      fillRect(L[0], 0, 0, this.canvasW(), SH); L[0].zoneSpan = this.slides <= MAX_SPAN ? this.slides : 0; L[0].zoneStart = 0;
      for (let i = 1; i < L.length; i++) { const l = L[i]; this.fitInSlide(l); l.scale *= 0.6; l.x = (i % this.slides) * SW + SW / 2; l.zoneStart = i % this.slides; }
    } else if (mode === 0) {
      L.forEach((l, i) => fillSlide(l, Math.min(i, this.slides - 1)));
    } else {
      L.forEach((l, i) => { this.fitInSlide(l); l.scale *= 0.7; l.x = (i % this.slides) * SW + SW / 2; l.y = SH / 2 + Math.floor(i / this.slides) * 60; l.zoneStart = i % this.slides; });
    }
  }
  hit(px, py) { for (let i = this.layers.length - 1; i >= 0; i--) if (contains(this.layers[i], px, py)) return i; return -1; }
  addSlide() { if (this.slides >= MAX_SLIDES) return false; this.slides++; return true; }
  removeSlide(s) {
    if (this.slides <= 1) return false;
    for (let i = this.layers.length - 1; i >= 0; i--) {
      const l = this.layers[i], at = Math.floor(l.x / SW);
      if (at === s) { this.layers.splice(i, 1); continue; }
      if (l.x >= (s + 1) * SW) l.x -= SW;
      if (l.zoneSpan > 0) { if (l.zoneStart > s) l.zoneStart--; else if (s < l.zoneStart + l.zoneSpan) l.zoneSpan = Math.max(1, l.zoneSpan - 1); }
    }
    this.slides--;
    for (const l of this.layers) if (l.zoneSpan > 0) { l.zoneSpan = Math.min(l.zoneSpan, this.slides); l.zoneStart = clamp(l.zoneStart, 0, this.slides - l.zoneSpan); }
    return true;
  }
  swapSlides(a, b) {
    if (a === b || a < 0 || b < 0 || a >= this.slides || b >= this.slides) return;
    for (const l of this.layers) {
      const at = Math.floor(l.x / SW), sh = at === a ? b - a : (at === b ? a - b : 0);
      if (!sh) continue; l.x += sh * SW;
      if (l.zoneSpan > 0) l.zoneStart = clamp(l.zoneStart + sh, 0, this.slides - l.zoneSpan);
    }
  }
  snap(l, thr) {
    const s = { dx: 0, dy: 0, gx: NaN, gy: NaN }, b = bounds(l), cx = (b[0] + b[2]) / 2, cy = (b[1] + b[3]) / 2;
    let best = thr;
    for (let k = 0; k <= this.slides * 2; k++) { const line = k * SW / 2; for (const c of [b[0], b[2], cx]) { const d = line - c; if (Math.abs(d) < best) { best = Math.abs(d); s.dx = d; s.gx = line; } } }
    best = thr;
    for (const line of [0, SH / 2, SH]) for (const c of [b[1], b[3], cy]) { const d = line - c; if (Math.abs(d) < best) { best = Math.abs(d); s.dy = d; s.gy = line; } }
    return s;
  }
}
function fillRect(l, rx, ry, rw, rh) {
  const target = rw / rh, photo = l.pw / l.ph;
  let cw, ch; if (photo > target) { ch = l.ph; cw = ch * target; } else { cw = l.pw; ch = cw / target; }
  const cx = clamp((l.c0x + l.c1x) / 2, cw / 2, l.pw - cw / 2), cy = clamp((l.c0y + l.c1y) / 2, ch / 2, l.ph - ch / 2);
  Object.assign(l, { c0x: cx - cw / 2, c1x: cx + cw / 2, c0y: cy - ch / 2, c1y: cy + ch / 2, scale: rw / cw, x: rx + rw / 2, y: ry + rh / 2, angle: 0 });
}
function fillSlide(l, s) { fillRect(l, s * SW, 0, SW, SH); l.zoneStart = s; l.zoneSpan = 1; }

// ------------------------------------------------------------------ dibujar (CarouselDraw.java)

const maskCache = new WeakMap();
function maskCanvas(l) {
  if (!l.mask) return null;
  let e = maskCache.get(l.mask);
  if (e && e.v === l.maskVersion) return e.c;
  const c = e ? e.c : document.createElement('canvas');
  c.width = l.maskW; c.height = l.maskH;
  const x = c.getContext('2d'), img = x.createImageData(l.maskW, l.maskH), v = new Uint32Array(img.data.buffer);
  for (let i = 0; i < l.mask.length; i++) v[i] = l.mask[i] << 24;
  x.putImageData(img, 0, 0);
  maskCache.set(l.mask, { v: l.maskVersion, c });
  return c;
}
let tmp = null;
function tmpCanvas(w, h) { if (!tmp) tmp = document.createElement('canvas'); tmp.width = w; tmp.height = h; return tmp; }

/** Una capa recortada a su marco y (si zoneClip) a su zona, con fusión, opacidad y pincel. x ya está en px del lienzo. */
function drawLayer(x, l, bmp, alpha = 1, clip = true, zoneClip = true) {
  if (!bmp) return;
  const s = l.scale, ccx = (l.c0x + l.c1x) / 2, ccy = (l.c0y + l.c1y) / 2, hw = frameW(l) / 2, hh = frameH(l) / 2;
  x.save();
  const z = zoneClip ? zone(l) : null;
  if (z) { x.beginPath(); x.rect(z[0], z[1], z[2] - z[0], z[3] - z[1]); x.clip(); }
  x.translate(l.x, l.y); x.rotate(l.angle * Math.PI / 180);
  if (clip) { x.beginPath(); x.rect(-hw, -hh, 2 * hw, 2 * hh); x.clip(); }
  const dx = -ccx * s, dy = -ccy * s, dw = l.pw * s, dh = l.ph * s;
  const special = alpha === 1 && (l.blend !== 0 || l.opacity < 0.999 || l.mask);
  x.imageSmoothingEnabled = true; x.imageSmoothingQuality = 'high';
  if (!special) { x.globalAlpha = alpha; x.drawImage(bmp, dx, dy, dw, dh); }
  else {
    const m = x.getTransform(), sc = Math.hypot(m.a, m.b);
    const r = clip ? [-hw, -hh, 2 * hw, 2 * hh] : [dx, dy, dw, dh];
    const k = Math.min(1, 4096 / Math.max(r[2] * sc, r[3] * sc, 1)), ts = sc * k;
    const tw = Math.max(1, Math.ceil(r[2] * ts)), th = Math.max(1, Math.ceil(r[3] * ts));
    const t = tmpCanvas(tw, th), tx = t.getContext('2d');
    tx.setTransform(ts, 0, 0, ts, -r[0] * ts, -r[1] * ts);
    tx.imageSmoothingQuality = 'high';
    tx.drawImage(bmp, dx, dy, dw, dh);
    const mc = maskCanvas(l);
    if (mc) { tx.globalCompositeOperation = 'destination-in'; tx.drawImage(mc, dx, dy, dw, dh); tx.globalCompositeOperation = 'source-over'; }
    x.globalAlpha = clamp(l.opacity, 0, 1);
    x.globalCompositeOperation = BLEND_OPS[l.blend] || 'source-over';
    x.drawImage(t, r[0], r[1], r[2], r[3]);
  }
  x.restore();
}

/** Una franja del lienzo [left, left+width) a s px por px del lienzo, en un lienzo nuevo. */
function region(c, left, width, s, src, bg) {
  const w = Math.max(1, Math.round(width * s)), h = Math.max(1, Math.round(SH * s));
  const cv = document.createElement('canvas'); cv.width = w; cv.height = h;
  const x = cv.getContext('2d', { willReadFrequently: true });
  x.fillStyle = css(bg); x.fillRect(0, 0, w, h);
  x.scale(s, s); x.translate(-left, 0);
  x.beginPath(); x.rect(left, 0, width, SH); x.clip();
  const right = left + width;
  for (const l of c.layers) {
    const b = visibleBounds(l);
    if (b[2] < left || b[0] > right || b[2] <= b[0]) continue;
    drawLayer(x, l, src(l));
  }
  return cv;
}

// ------------------------------------------------------------------ guardar para retomar (IndexedDB)

const DB = {
  open() {
    if (this.p) return this.p;
    this.p = new Promise((res, rej) => {
      const r = indexedDB.open('rockr-carrusel', 1);
      r.onupgradeneeded = () => { r.result.createObjectStore('photos'); r.result.createObjectStore('state'); };
      r.onsuccess = () => res(r.result); r.onerror = () => rej(r.error);
    });
    return this.p;
  },
  async run(store, mode, fn) {
    const db = await this.open();
    return new Promise((res, rej) => { const t = db.transaction(store, mode), r = fn(t.objectStore(store)); t.oncomplete = () => res(r && r.result); t.onerror = () => rej(t.error); });
  },
  put(store, key, v) { return this.run(store, 'readwrite', s => s.put(v, key)); },
  get(store, key) { return this.run(store, 'readonly', s => s.get(key)); },
  clear() { return Promise.all([this.run('photos', 'readwrite', s => s.clear()), this.run('state', 'readwrite', s => s.clear())]); }
};
export async function carouselSaved() { try { return !!(await DB.get('state', 'current')); } catch (e) { return false; } }

// ------------------------------------------------------------------ pantalla

let C = null;   // la pantalla del carrusel (una sola)
export function openCarousel(app, files) {
  if (!C) C = new CarouselScreen(app);
  C.start(files);
}

class CarouselScreen {
  constructor(app) {
    this.app = app; this.call = null;
    this.root = $('#carousel');
    this.raw = new Map(); this.rawData = new Map(); this.blobs = new Map();
    this.adjRaw = new Map(); this.shown = new Map(); this.bg = 0xFF000000;
    this.history = []; this.histPos = -1;
    this.selected = -1; this.panel = -1; this.cropMode = false; this.brushMode = 0;
    this.adjAll = true; this.adjIndex = 0; this.fxSel = 0; this.fxPick = 0;
    this.vs = 1; this.ox = 0; this.oy = 0; this.fitted = false;
    this.gesture = 0; this.pointers = new Map(); this.guideX = NaN; this.guideY = NaN;
    this.fxBitmap = null; this.fxValid = false; this.gradeGen = 0; this.fxGen = 0;
    this.build();
  }

  build() {
    const r = this.root;
    r.innerHTML = `
      <header class="top">
        <button type="button" class="ib" data-a="home" aria-label="Inicio"><svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M15 5l-7 7 7 7"/></svg></button>
        <a class="igLink brand small" target="_blank" rel="noopener" href="https://www.instagram.com/rockrphoto/"><img src="img/logo.png" alt="rockrphoto" class="logo"></a>
        <canvas class="cMap" aria-label="Mapa del carrusel"></canvas>
        <button type="button" class="ib" data-a="undo" aria-label="Deshacer"><svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M9 14 4 9l5-5"/><path d="M4 9h11a5 5 0 0 1 0 10h-3"/></svg></button>
        <button type="button" class="ib" data-a="redo" aria-label="Rehacer"><svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="m15 14 5-5-5-5"/><path d="M20 9H9a5 5 0 0 0 0 10h3"/></svg></button>
        <button type="button" class="chip" data-a="ig">VISTA IG</button>
        <button type="button" class="ib" data-a="menu" aria-label="Más opciones"><svg viewBox="0 0 24 24" fill="currentColor"><circle cx="5" cy="12" r="2"/><circle cx="12" cy="12" r="2"/><circle cx="19" cy="12" r="2"/></svg></button>
      </header>
      <div class="cWork">
        <div class="stage cStage"><canvas class="cView"></canvas></div>
        <div class="cSide" hidden><div class="ptitle small cTitle"></div><div class="cPanel panel"></div></div>
      </div>
      <nav class="cBar">
        <button type="button" class="tool addPhoto" data-a="add">＋ FOTO</button>
        <div class="cActions"></div>
        <span class="grow"></span>
        <button type="button" class="tool save" data-a="save">GUARDAR</button>
      </nav>
      <input type="file" class="cFile" accept="image/*" multiple hidden>`;
    this.cv = r.querySelector('.cView'); this.x = this.cv.getContext('2d');
    this.map = r.querySelector('.cMap'); this.mx = this.map.getContext('2d');
    this.side = r.querySelector('.cSide'); this.panelEl = r.querySelector('.cPanel'); this.titleEl = r.querySelector('.cTitle');
    this.actions = r.querySelector('.cActions');
    this.file = r.querySelector('.cFile');
    this.file.addEventListener('change', () => { const f = [...this.file.files]; this.file.value = ''; if (f.length) this.addFiles(f); });
    r.querySelectorAll('[data-a]').forEach(b => b.addEventListener('click', () => this.act(b.dataset.a)));
    const st = r.querySelector('.cStage');
    new ResizeObserver(() => this.resize()).observe(st);
    this.bindTouch();
    this.bindMap();
    addEventListener('keydown', e => {
      if (this.root.hidden || e.target.closest('input[type=text],textarea')) return;
      const k = e.key.toLowerCase(), mod = e.ctrlKey || e.metaKey;
      if (mod && k === 'z') { e.preventDefault(); e.shiftKey ? this.redo() : this.undo(); }
      else if (mod && k === 'y') { e.preventDefault(); this.redo(); }
      else if (mod && k === 's') { e.preventDefault(); this.save(); }
      else if ((k === 'delete' || k === 'backspace') && this.sel() && !this.sel().locked) { e.preventDefault(); this.removeSelected(); }
      else if (k === 'escape') { if (this.panel >= 0) this.setPanel(-1); else if (this.selected >= 0) this.select(-1); }
    });
  }

  call_(cmd, args, transfer) { return this.app.call(cmd, args, transfer); }
  toast(m) { this.app.toast(m); }

  // ---------------------------------------------------------------- inicio

  async start(files) {
    const app = this.app;
    $('#home').hidden = true; $('#editor').hidden = true; this.root.hidden = false;
    this.raw.clear(); this.rawData.clear(); this.blobs.clear(); this.adjRaw.clear(); this.shown.clear();
    this.history = []; this.histPos = -1; this.selected = -1; this.cropMode = false; this.brushMode = 0; this.fitted = false;
    this.fxBitmap = null; this.fxValid = false; this.setPanel(-1);
    app.busyNote('Preparando el carrusel…');
    let m;
    try {
      if (!files) {
        const st = await DB.get('state', 'current');
        if (!st) throw new Error('No encontré el carrusel guardado.');
        m = this.fromJson(st);
        for (const l of m.layers) if (!this.blobs.has(l.src)) this.blobs.set(l.src, await DB.get('photos', l.src));
      } else {
        await DB.clear().catch(() => { });
        m = new Model();
        m.slides = +$('#carSlides').value || 4;
        const mode = [...document.querySelectorAll('#carLayout button')].findIndex(b => b.classList.contains('on'));
        for (const f of files) { const l = await this.measure(f); if (l) m.layers.push(l); }
        m.initialLayout(Math.max(0, mode));
      }
      this.previewLong = m.layers.length <= 6 ? 1280 : (m.layers.length <= 12 ? 960 : 720);
      for (const l of m.layers) await this.loadPreview(l.src);
    } catch (e) {
      app.busyNote(null); this.root.hidden = true; $('#home').hidden = false;
      this.toast(e.message || 'No pude abrir el carrusel.');
      return;
    }
    app.busyNote(null);
    this.c = m;
    this.regrade();
    this.commit();
    this.rebuildBar();
    this.resize();
    if (!m.layers.length) setTimeout(() => this.file.click(), 200);
  }

  async measure(file) {
    try {
      const id = 'f' + Date.now().toString(36) + Math.random().toString(36).slice(2, 7);
      const bmp = await createImageBitmap(file, { imageOrientation: 'from-image' });
      const l = newLayer(id, bmp.width, bmp.height);
      bmp.close();
      this.blobs.set(id, file);
      DB.put('photos', id, file).catch(() => { });
      return l;
    } catch (e) { return null; }
  }

  async loadPreview(src) {
    if (this.raw.has(src)) return;
    const blob = this.blobs.get(src); if (!blob) return;
    const bmp = await createImageBitmap(blob, { imageOrientation: 'from-image' });
    const k = Math.min(1, this.previewLong / Math.max(bmp.width, bmp.height));
    const w = Math.max(1, Math.round(bmp.width * k)), h = Math.max(1, Math.round(bmp.height * k));
    const c = document.createElement('canvas'); c.width = w; c.height = h;
    const x = c.getContext('2d', { willReadFrequently: true }); x.imageSmoothingQuality = 'high'; x.drawImage(bmp, 0, 0, w, h);
    bmp.close();
    this.raw.set(src, c);
  }

  imageData(cnv) { return cnv.getContext('2d', { willReadFrequently: true }).getImageData(0, 0, cnv.width, cnv.height); }

  async grade(cnv, look, amount, adj, fx) {
    const d = this.imageData(cnv);
    const bmp = await this.call_('carGrade', { buf: d.data.buffer, w: d.width, h: d.height, look, amount, adj, fx: fx || '' }, [d.data.buffer]);
    return bmp;
  }

  // ---------------------------------------------------------------- vistas previas con ajustes y look

  key(l) { return anyAdj(l.adj) ? l.src + '|' + adjKey(l.adj) : l.src; }
  find(m, l) { return m.get(this.key(l)) || m.get(l.src) || this.raw.get(l.src); }

  async regrade(live) {
    const c = this.c, gen = ++this.gradeGen;
    const anyLayer = c.layers.some(l => anyAdj(l.adj));
    if (c.look === 0 && !anyAdj(c.adj) && !anyLayer) {
      this.adjRaw = new Map(this.raw); this.shown = new Map(this.raw); this.gradeSig = null; this.bg = c.background;
      this.draw(); if (!live) this.requestFx();
      return;
    }
    const snap = c.copy(), before = this.adjRaw, shownBefore = this.shown;
    const sig = snap.look + '/' + snap.lookAmount + '/' + adjKey(snap.adj), sameSig = sig === this.gradeSig;
    try {
      const per = new Map();
      for (const l of snap.layers) {
        const k = this.key(l); if (per.has(k)) continue;
        const b = this.raw.get(l.src); if (!b) continue;
        if (!anyAdj(l.adj)) { per.set(k, b); continue; }
        const old = before.get(k); if (old && old !== b) { per.set(k, old); continue; }
        per.set(k, await this.grade(b, 0, 0, adjText(l.adj)));
        if (gen !== this.gradeGen) return;
      }
      const out = new Map(); let gbg = snap.background;
      if (snap.look > 0 || anyAdj(snap.adj)) {
        for (const [k, v] of per) {
          const had = sameSig ? shownBefore.get(k) : null;
          out.set(k, had && before.get(k) === v && had !== v ? had : await this.grade(v instanceof HTMLCanvasElement ? v : toCanvas(v), snap.look, snap.lookAmount, adjText(snap.adj)));
          if (gen !== this.gradeGen) return;
        }
        gbg = await this.call_('carColor', { look: snap.look, amount: snap.lookAmount, adj: adjText(snap.adj), bg: snap.background | 0 });
      } else for (const [k, v] of per) out.set(k, v);
      if (gen !== this.gradeGen) return;
      this.adjRaw = per; this.shown = out; this.gradeSig = sig; this.bg = gbg >>> 0;
      this.draw();
      if (live) { if (usesFx(this.c.fx)) this.requestFx(true); else { this.fxBitmap = null; this.fxValid = false; } return; }
      if (!usesFx(this.c.fx)) { this.fxBitmap = null; this.fxValid = false; }
      if (this.panel === P_LAYERS) this.rebuild();
      this.fxKeep = true; this.requestFx();
    } catch (e) { console.error(e); this.toast('No pude aplicar los ajustes.'); }
  }

  // ---------------------------------------------------------------- FX en todo el lienzo

  fxScale(c) { return Math.min(600, Math.sqrt(1600000 / (c.slides * 0.75))) / SH; }

  rawCanvas(c, sc, src) { return region(c, 0, c.canvasW(), sc, l => this.find(src, l), c.background); }

  /** Aplana el lienzo y le aplica look, ajustes generales y FX en el trabajador. live = mientras deslizas (más chico). */
  async requestFx(live) {
    const c = this.c; if (!c) return;
    const keep = live || this.fxKeep; this.fxKeep = false;
    const useFx = usesFx(c.fx);
    if (!useFx && !live) { this.fxGen++; this.fxBitmap = null; this.fxValid = false; this.draw(); return; }
    if (!keep) this.fxValid = false;
    const sc = live ? this.fxScale(c) * 0.55 : this.fxScale(c);
    this.fxReq = { snap: c.copy(), sc, live, useFx, cnv: this.rawCanvas(c, sc, this.adjRaw), gen: ++this.fxGen };
    if (this.fxBusy) return;
    this.fxBusy = true;
    while (this.fxReq) {
      const r = this.fxReq; this.fxReq = null;
      try {
        const d = this.imageData(r.cnv), s = r.snap, adj = adjText(s.adj);
        let bmp;
        if (!r.useFx) bmp = await this.call_('carGrade', { buf: d.data.buffer, w: d.width, h: d.height, look: s.look, amount: s.lookAmount, adj, fx: '' }, [d.data.buffer]);
        else {
          const sig = s.slides + '|' + d.width + '|' + ['glow', 'glowSize', 'halation', 'stars', 'starPoints', 'motion', 'motionType', 'motionAngle', 'motionCx', 'motionCy'].map(k => k.startsWith('motion') || k.endsWith('Size') || k.endsWith('Points') ? s.fx[k] : s.fx[k] > 0).join(',');
          if (!(r.live && sig === this.auxSig)) {
            const d2 = this.imageData(r.cnv);
            await this.call_('carMaps', { buf: d2.data.buffer, w: d2.width, h: d2.height, fx: fxText(s.fx), slides: s.slides }, [d2.data.buffer]);
            this.auxSig = sig;
          }
          bmp = await this.call_('carFx', { buf: d.data.buffer, w: d.width, h: d.height, look: s.look, amount: s.lookAmount, adj, fx: fxText(s.fx), x0: 0, scale: 1 / r.sc, canvasW: s.canvasW() }, [d.data.buffer]);
        }
        if (r.gen === this.fxGen) { if (this.fxBitmap && this.fxBitmap.close) this.fxBitmap.close(); this.fxBitmap = bmp; this.fxValid = true; this.draw(); }
        else bmp.close();
      } catch (e) { console.error(e); this.fxBitmap = null; this.toast('No pude aplicar los FX.'); }
    }
    this.fxBusy = false;
  }

  // ---------------------------------------------------------------- historial

  commit() {
    const snap = this.c.copy();
    this.history.length = this.histPos + 1;
    this.history.push(snap);
    if (this.history.length > 50) this.history.shift();
    this.histPos = this.history.length - 1;
    this.updateUndo();
    clearTimeout(this.saveT); this.saveT = setTimeout(() => DB.put('state', 'current', this.toJson(snap)).catch(() => { }), 400);
    this.requestFx();
    this.draw(); this.drawMap();
  }

  updateUndo() {
    this.root.querySelector('[data-a=undo]').disabled = this.histPos <= 0;
    this.root.querySelector('[data-a=redo]').disabled = this.histPos >= this.history.length - 1;
  }

  restore(s) {
    const c = this.c;
    const lookChanged = s.look !== c.look || s.lookAmount !== c.lookAmount || s.background !== c.background || adjKey(s.adj) !== adjKey(c.adj)
      || s.layers.length !== c.layers.length || s.layers.some((l, i) => l.src !== c.layers[i].src || adjKey(l.adj || []) !== adjKey(c.layers[i].adj || []));
    this.c = s.copy();
    if (this.selected >= this.c.layers.length) this.selected = -1;
    if (lookChanged) this.regrade();
    this.updateUndo();
    DB.put('state', 'current', this.toJson(this.c)).catch(() => { });
    this.rebuild(); this.rebuildBar(); this.requestFx(); this.draw(); this.drawMap();
  }
  undo() { if (this.histPos > 0) this.restore(this.history[--this.histPos]); }
  redo() { if (this.histPos < this.history.length - 1) this.restore(this.history[++this.histPos]); }

  toJson(c) {
    return { slides: c.slides, bg: c.background, look: c.look, lookAmount: c.lookAmount, fx: Object.assign({}, c.fx), adj: c.adj.slice(),
      layers: c.layers.map(l => Object.assign({}, l, { mask: l.mask && hasMaskEdits(l) ? l.mask.slice() : null, adj: anyAdj(l.adj) ? l.adj.slice() : null })) };
  }
  fromJson(o) {
    const c = new Model();
    Object.assign(c, { slides: o.slides, background: o.bg, look: o.look, lookAmount: o.lookAmount });
    Object.assign(c.fx, o.fx || {}); if (o.adj) c.adj = o.adj.slice();
    c.layers = o.layers.map(j => Object.assign(newLayer(j.src, j.pw, j.ph), j, { mask: j.mask ? new Uint8Array(j.mask) : null }));
    return c;
  }

  // ---------------------------------------------------------------- acciones

  sel() { return this.c && this.selected >= 0 && this.selected < this.c.layers.length ? this.c.layers[this.selected] : null; }

  select(i) {
    this.selected = i; this.cropMode = false;
    if (i < 0) { this.brushMode = 0; if (this.panel === P_FUSION) this.setPanel(-1); }
    this.rebuildBar(); this.rebuild(); this.draw(); this.drawMap();
  }

  act(a) {
    if (!this.c && a !== 'home') return;
    if (a === 'home') { this.root.hidden = true; this.app.showHome(); this.toast('El carrusel queda guardado para retomarlo.'); }
    else if (a === 'undo') this.undo();
    else if (a === 'redo') this.redo();
    else if (a === 'ig') this.igPreview();
    else if (a === 'menu') this.menu();
    else if (a === 'add') this.file.click();
    else if (a === 'save') this.save();
  }

  menu() {
    this.app.dialog('Carrusel', 'Cada slide es 3:4 (1080 × 1440), listo para Instagram.', [
      ['Ver como en Instagram', false, () => this.igPreview()],
      ['Empezar otro carrusel', false, () => this.app.dialog('¿Empezar otro carrusel?', 'Este carrusel se borra de esta página. Lo que ya guardaste se queda.', [
        ['EMPEZAR OTRO', true, async () => { await DB.clear().catch(() => { }); this.root.hidden = true; this.app.setHomeMode(1); this.app.showHome(); }],
        ['CANCELAR', false, null]])],
      ['Volver a editar fotos', false, () => { this.root.hidden = true; this.app.setHomeMode(0); this.app.showHome(); }],
      ['Cerrar', true, null]
    ]);
  }

  addSlide() {
    if (this.c.addSlide()) { this.commit(); this.scrollToSlide(this.c.slides - 1); if (this.panel === P_SLIDES) this.rebuild(); }
    else this.toast('Instagram permite hasta 20 slides.');
  }

  emptySlide(s) {
    const left = s * SW, right = left + SW;
    return !this.c.layers.some(l => { const b = visibleBounds(l); return b[2] > left + 2 && b[0] < right - 2 && b[2] > b[0]; });
  }

  async addFiles(files) {
    this.app.busyNote('Agregando fotos…');
    const ls = [];
    for (const f of files) { const l = await this.measure(f); if (!l) continue; await this.loadPreview(l.src); ls.push(l); }
    this.app.busyNote(null);
    if (!ls.length) { this.toast('No pude abrir esas fotos.'); return; }
    const c = this.c, vis = this.visibleSlide();
    let start = vis;
    for (let k = vis; k < c.slides; k++) if (this.emptySlide(k)) { start = k; break; }
    ls.forEach((l, i) => { let s = start + i; while (s >= c.slides && c.addSlide()) { } fillSlide(l, Math.min(c.slides - 1, s)); c.layers.push(l); });
    this.selected = c.layers.length - 1;
    this.scrollToSlide(c.layers[this.selected].zoneStart);
    this.regrade(); this.commit(); this.rebuild(); this.rebuildBar();
  }

  removeSelected() {
    this.c.layers.splice(this.selected, 1); this.selected = -1; this.cropMode = false; this.brushMode = 0;
    if (this.panel === P_FUSION) this.setPanel(-1);
    this.commit(); this.rebuildBar(); this.rebuild();
  }

  // ---------------------------------------------------------------- barra de abajo

  action(ico, label, on, fn) {
    const b = el('button', 'tool cAct' + (on ? ' on' : ''));
    b.type = 'button';
    b.append(el('span', 'ico', ico), el('span', 'lbl', label));
    b.addEventListener('click', fn);
    this.actions.appendChild(b);
  }

  rebuildBar() {
    const c = this.c; if (!c) return;
    this.actions.replaceChildren();
    const l = this.sel();
    if (!l) {
      this.action('▭', 'Agregar slide', false, () => this.addSlide());
      this.action('⇄', 'Ordenar slides', this.panel === P_SLIDES, () => this.togglePanel(P_SLIDES));
      this.action('◐', 'Look', this.panel === P_LOOK || c.look > 0, () => this.togglePanel(P_LOOK));
      this.action('☀', 'Ajustes', this.panel === P_ADJ || anyAdj(c.adj), () => { this.adjAll = true; this.togglePanel(P_ADJ); });
      this.action('■', 'Fondo', this.panel === P_BG, () => this.togglePanel(P_BG));
      this.action('⇅', 'Capas', this.panel === P_LAYERS, () => this.togglePanel(P_LAYERS));
      this.action('✦', 'FX', this.panel === P_FX || usesFx(c.fx), () => this.togglePanel(P_FX));
      return;
    }
    this.action(l.locked ? '🔒' : '🔓', l.locked ? 'Bloqueada' : 'Bloquear', l.locked, () => {
      l.locked = !l.locked;
      if (l.locked) { this.cropMode = false; this.brushMode = 0; if (this.panel === P_FUSION || (this.panel === P_ADJ && !this.adjAll)) this.setPanel(-1); this.toast('Foto bloqueada: ya no se mueve ni se edita hasta quitar el candado.'); }
      this.commit(); this.rebuildBar(); this.rebuild();
    });
    if (l.locked) { this.action('⇅', 'Capas', this.panel === P_LAYERS, () => this.togglePanel(P_LAYERS)); return; }
    this.action('▣', 'Llenar', c.fillsZone(l), () => { c.fillZone(l); this.cropMode = false; this.commit(); this.rebuildBar(); });
    this.action('⊡', 'Encajar', false, () => { c.fitInZone(l); this.cropMode = false; this.commit(); this.rebuildBar(); });
    this.action('✂', 'Recortar', this.cropMode, () => {
      this.cropMode = !this.cropMode;
      if (this.cropMode) { this.brushMode = 0; if (this.panel === P_FUSION) this.rebuild(); this.toast(this.app.wide ? 'Arrastra los puntos de los bordes; arrastra adentro para mover la foto en su marco.' : 'Arrastra los puntos de los bordes; un dedo dentro mueve la foto en su marco.'); }
      this.draw(); this.rebuildBar();
    });
    this.action('☀', 'Ajustes', this.panel === P_ADJ || anyAdj(l.adj), () => { if (this.panel === P_ADJ && this.adjAll) { this.adjAll = false; this.rebuild(); } else { this.adjAll = false; this.togglePanel(P_ADJ); } });
    this.action('◑', 'Fusión', this.panel === P_FUSION || l.blend !== 0 || l.opacity < 0.999, () => this.togglePanel(P_FUSION));
    this.action('⇅', 'Capas', this.panel === P_LAYERS, () => this.togglePanel(P_LAYERS));
    this.action('✦', 'FX', this.panel === P_FX || usesFx(c.fx), () => this.togglePanel(P_FX));
    this.action('⟲', 'Enderezar', false, () => { l.angle = 0; c.followZone(l); this.commit(); });
    this.action('⧉', 'Duplicar', false, () => {
      const d = copyLayer(l);
      if (d.zoneSpan > 0 && d.zoneStart + d.zoneSpan < c.slides) { d.x += d.zoneSpan * SW; c.followZone(d); } else { d.x += 60; d.y += 60; }
      c.layers.splice(this.selected + 1, 0, d); this.selected++; this.commit(); this.rebuildBar(); this.rebuild();
    });
    this.action('✕', 'Quitar', false, () => this.removeSelected());
  }

  togglePanel(k) { this.setPanel(this.panel === k ? -1 : k); }

  setPanel(k) {
    this.panel = k;
    if (k !== P_FUSION && this.brushMode) this.brushMode = 0;
    if (k !== P_FX && this.fxPick) this.setFxPick(0);
    this.pad = k === P_ADJ ? this.adjPad() : (k === P_FX ? this.fxPadDef() : null);
    if (this.pad) this.cropMode = false;
    this.side.hidden = k < 0;
    if (k >= 0) { this.titleEl.textContent = PANEL_TITLES[k]; this.rebuild(); }
    this.rebuildBar();
    this.draw();
  }

  // ---------------------------------------------------------------- paneles

  chip(row, text, on, magenta, fn) {
    const b = el('button', 'chip' + (on ? (magenta ? ' onm' : ' on') : ''), text); b.type = 'button';
    if (fn) b.addEventListener('click', fn); else b.disabled = true;
    row.appendChild(b); return b;
  }
  row() { const r = el('div', 'row'); this.panelEl.appendChild(r); return r; }
  label(row, t) { row.appendChild(el('span', 'rlabel', t)); }

  /** Deslizador como los del editor. onChange mientras se mueve, onCommit al soltar. */
  slider(row, name, min, max, def, get, onChange, onCommit) {
    const w = el('div', 'ms'), lab = el('button', 'msl', name), inp = el('input'), val = el('span', 'msv');
    lab.type = 'button'; inp.type = 'range'; inp.min = min; inp.max = max; inp.step = 1; inp.setAttribute('aria-label', name);
    const show = () => {
      const v = get(); inp.value = v;
      const a = (v - min) / (max - min) * 100, z = min < 0 ? (-min) / (max - min) * 100 : 0;
      inp.style.setProperty('--a', Math.min(a, z) + '%'); inp.style.setProperty('--b', Math.max(a, z) + '%');
      val.textContent = (min < 0 && v > 0 ? '+' : '') + Math.round(v);
    };
    inp.addEventListener('input', () => { onChange(+inp.value); show(); });
    inp.addEventListener('change', () => { onCommit(+inp.value); show(); });
    lab.addEventListener('dblclick', () => { onChange(def); onCommit(def); show(); });
    w.append(lab, inp, val); row.appendChild(w); show();
    this.sliderShows.push(show);
    return w;
  }

  rebuild() {
    if (!this.c || this.panel < 0) return;
    this.panelEl.replaceChildren(); this.sliderShows = [];
    [this.buildFusion, this.buildSlides, this.buildLayers, this.buildBackground, this.buildLook, this.buildFx, this.buildAdjust][this.panel].call(this);
  }
  syncSliders() { for (const s of this.sliderShows || []) s(); }

  buildFusion() {
    const l = this.sel(), r = this.row();
    if (!l) { this.label(r, 'Elige una foto en el lienzo'); return; }
    BLEND_NAMES.forEach((n, i) => this.chip(r, n, l.blend === i, true, () => { l.blend = i; this.commit(); this.rebuild(); this.rebuildBar(); }));
    this.slider(this.row(), 'Opacidad', 0, 100, 100, () => Math.round(l.opacity * 100), v => { l.opacity = v / 100; this.fxValid = false; this.draw(); }, v => { l.opacity = v / 100; this.commit(); this.rebuildBar(); });
    const r2 = this.row();
    this.chip(r2, '✥ Mover', this.brushMode === 0, false, () => { this.brushMode = 0; this.draw(); this.rebuild(); });
    this.chip(r2, '⌫ Borrar', this.brushMode === 1, false, () => {
      if (this.brushMode !== 1) this.toast(this.app.wide ? 'Pincel: pinta para borrar la foto de arriba. La rueda acerca.' : 'Pincel: pinta para borrar la foto de arriba. Dos dedos acercan.');
      this.brushMode = 1; this.cropMode = false; this.draw(); this.rebuild(); this.rebuildBar();
    });
    this.chip(r2, '↺ Recuperar', this.brushMode === 2, false, () => { this.brushMode = 2; this.cropMode = false; this.draw(); this.rebuild(); this.rebuildBar(); });
    if (l.mask) this.chip(r2, 'Quitar pincel', false, false, () => { l.mask = null; l.maskVersion++; this.commit(); this.rebuild(); });
  }

  buildSlides() {
    const vis = this.visibleSlide(), c = this.c, r = this.row();
    this.label(r, 'Slide ' + (vis + 1) + ' de ' + c.slides);
    this.chip(r, '◀ Mover', false, false, () => { if (vis > 0) { c.swapSlides(vis, vis - 1); this.scrollToSlide(vis - 1); this.commit(); this.rebuild(); } });
    this.chip(r, 'Mover ▶', false, false, () => { if (vis < c.slides - 1) { c.swapSlides(vis, vis + 1); this.scrollToSlide(vis + 1); this.commit(); this.rebuild(); } });
    this.chip(r, '+ Slide', false, false, () => this.addSlide());
    this.chip(r, 'Quitar slide ' + (vis + 1), false, false, () => {
      if (c.slides <= 1) return;
      this.app.dialog('¿Quitar el slide ' + (vis + 1) + '?', 'Se quitan también las fotos que tienen su centro en ese slide, y lo de la derecha se recorre.', [
        ['QUITAR', true, () => { c.removeSlide(vis); this.selected = -1; this.commit(); this.rebuild(); this.rebuildBar(); }], ['CANCELAR', false, null]]);
    });
  }

  buildLayers() {
    const c = this.c, r = this.row();
    if (!c.layers.length) { this.label(r, 'Todavía no hay fotos'); return; }
    this.label(r, 'Atrás');
    c.layers.forEach((l, i) => {
      const b = el('button', 'cThumb' + (i === this.selected ? ' on' : ''));
      b.type = 'button'; b.setAttribute('aria-label', 'Foto ' + (i + 1));
      const src = this.find(this.shown, l);
      if (src) { const t = document.createElement('canvas'); t.width = 60; t.height = 60; const tx = t.getContext('2d'); const s = Math.max(60 / src.width, 60 / src.height); tx.drawImage(src, (60 - src.width * s) / 2, (60 - src.height * s) / 2, src.width * s, src.height * s); b.style.backgroundImage = `url(${t.toDataURL('image/jpeg', 0.7)})`; }
      if (l.locked) b.appendChild(el('span', null, '🔒'));
      b.addEventListener('click', () => { this.selected = i; const vb = visibleBounds(l); this.centerOn((vb[0] + vb[2]) / 2); this.rebuild(); this.rebuildBar(); this.draw(); this.drawMap(); });
      r.appendChild(b);
    });
    this.label(r, 'Frente');
    const l = this.sel();
    if (l && !l.locked) {
      this.chip(r, '↓ Atrás', false, false, () => { const i = this.selected; if (i > 0) { c.layers.splice(i - 1, 0, c.layers.splice(i, 1)[0]); this.selected = i - 1; this.commit(); this.rebuild(); this.rebuildBar(); } });
      this.chip(r, '↑ Al frente', false, false, () => { const i = this.selected; if (i < c.layers.length - 1) { c.layers.splice(i + 1, 0, c.layers.splice(i, 1)[0]); this.selected = i + 1; this.commit(); this.rebuild(); this.rebuildBar(); } });
    }
  }

  buildBackground() {
    const r = this.row();
    BG_COLORS.forEach((col, i) => this.chip(r, BG_NAMES[i], (this.c.background >>> 0) === (col >>> 0), false, () => { this.c.background = col; this.regrade(); this.commit(); this.rebuild(); }));
  }

  buildLook() {
    const c = this.c, r = this.row();
    LOOK_NAMES.forEach((n, i) => this.chip(r, n, c.look === i, true, () => { c.look = i; this.regrade(); this.commit(); this.rebuild(); this.rebuildBar(); }));
    if (c.look > 0) this.slider(this.row(), 'Intensidad', 0, 100, 80, () => c.lookAmount, v => { c.lookAmount = v; this.liveGlobal(); }, v => { c.lookAmount = v; this.regrade(); this.commit(); });
  }

  liveGlobal() {
    const now = performance.now(); if (now - (this.lastLive || 0) < 70) return; this.lastLive = now;
    if (this.c.layers.length) this.requestFx(true);
  }

  buildAdjust() {
    const c = this.c, l = this.sel();
    if (l && l.locked && !this.adjAll) this.adjAll = true;
    const all = this.adjAll || !l, r = this.row();
    if (l && !l.locked) this.chip(r, 'Esta foto', !all, true, () => { this.adjAll = false; this.rebuild(); this.draw(); });
    this.chip(r, 'Todo el carrusel', all, true, () => { this.adjAll = true; this.rebuild(); this.draw(); });
    if (!all) this.chip(r, 'Copiar a todas', false, false, () => {
      for (const o of c.layers) if (o !== l) o.adj = anyAdj(l.adj) ? l.adj.slice() : null;
      this.regrade(); this.commit(); this.toast('Los ajustes de esta foto quedaron en todas.');
    });
    this.chip(r, 'Restablecer', false, false, () => { if (all) c.adj.fill(0); else l.adj = null; this.regrade(); this.commit(); this.rebuildBar(); this.rebuild(); });
    const i = this.adjIndex, p = this.pad;
    this.slider(this.row(), ADJ_NAMES[i], -100, 100, 0, () => p.get(i), v => { p.set(i, v); p.onAdjust(false); this.draw(); }, v => { p.set(i, v); p.onAdjust(true); });
    this.panelEl.appendChild(el('div', 'note', this.app.wide ? 'Sobre el lienzo: arrastra ↕ para elegir el ajuste y ↔ para cambiarlo, o haz clic en la columna.' : 'Sobre el lienzo: ↕ elige el ajuste · ↔ cambia el valor.'));
  }

  adjPad() {
    const self = this;
    const all = () => self.adjAll || !self.sel();
    const cur = () => { const l = self.sel(); return all() ? self.c.adj : (l && l.adj ? l.adj : null); };
    return {
      count: () => 10, name: i => ADJ_NAMES[i], min: () => -100, max: () => 100, lightEnd: i => i === 5,
      get: i => { const a = cur(); return a ? a[i] : 0; },
      set: (i, v) => {
        const l = self.sel(); if (!all() && l && l.locked) return;
        let a; if (all()) a = self.c.adj; else if (l) { if (!l.adj) l.adj = new Array(10).fill(0); a = l.adj; }
        if (a) a[i] = v;
      },
      index: () => self.adjIndex,
      onIndex: i => { self.adjIndex = i; self.rebuild(); },
      onAdjust: commit => {
        if (commit) { self.fxKeep = true; self.regrade(); self.commit(); self.rebuildBar(); self.syncSliders(); return; }
        self.syncSliders();
        const now = performance.now(); if (now - (self.lastLive || 0) < 70) return; self.lastLive = now;
        if (!self.c.layers.length) return;
        if (all()) self.requestFx(true); else self.regrade(true);
      },
      onTapLayer: idx => { if (all()) return; if (idx !== self.selected) { self.selected = idx; self.rebuild(); self.rebuildBar(); self.draw(); self.drawMap(); } }
    };
  }

  fxPadDef() {
    const self = this, f = () => self.c.fx;
    return {
      count: () => 8, name: i => FX_NAMES[i], min: () => 0, max: () => 100, lightEnd: () => false,
      get: i => f()[FX_KEYS[i]], set: (i, v) => { f()[FX_KEYS[i]] = v; },
      index: () => self.fxSel,
      onIndex: i => { self.fxSel = i; if (self.fxPick && !(i === 3 || i === 4)) self.setFxPick(0); self.rebuild(); },
      onAdjust: commit => {
        if (commit) { self.fxKeep = true; self.commit(); self.rebuild(); self.rebuildBar(); return; }
        self.syncSliders();
        const now = performance.now(); if (now - (self.lastLive || 0) < 70) return; self.lastLive = now;
        if (self.c.layers.length) self.requestFx(true);
      },
      onTapLayer: () => { }
    };
  }

  motionOpt(p) { if (p.motionType === 0) return 0; if (p.motionType === 2) return 1; const a = Math.abs(p.motionAngle); return a < 22 ? 2 : (a < 67 ? 3 : 4); }
  fxOption(p, i) {
    if (i === 0) return ['Glow chico', 'Glow medio', 'Glow grande'][p.glowSize < 35 ? 0 : (p.glowSize < 70 ? 1 : 2)];
    if (i === 2) return STAR_NAMES[clamp(p.starPoints, 0, 2)];
    if (i === 3) return FLARE_NAMES[clamp(p.flareColor, 0, 1)];
    if (i === 4) return MOTION_OPTS[this.motionOpt(p)];
    if (i === 6) return LEAK_NAMES[clamp(p.leakStyle, 0, 3)];
    if (i === 7) return HAZE_NAMES[clamp(p.hazeColor, 0, 3)];
    return null;
  }
  nextFxOption(p, i) {
    if (i === 0) { const k = p.glowSize < 35 ? 0 : (p.glowSize < 70 ? 1 : 2); p.glowSize = [20, 50, 85][(k + 1) % 3]; }
    else if (i === 2) p.starPoints = (p.starPoints + 1) % 3;
    else if (i === 3) p.flareColor = (p.flareColor + 1) % 2;
    else if (i === 4) {
      const o = (this.motionOpt(p) + 1) % MOTION_OPTS.length;
      if (o === 0) p.motionType = 0; else if (o === 1) p.motionType = 2; else { p.motionType = 1; p.motionAngle = o === 2 ? 0 : (o === 3 ? -45 : 90); }
      if (p.motionType === 1 && this.fxPick === 2) this.setFxPick(0);
    }
    else if (i === 6) p.leakStyle = (p.leakStyle + 1) % 4;
    else if (i === 7) p.hazeColor = (p.hazeColor + 1) % 4;
  }

  buildFx() {
    const p = this.c.fx, i = this.fxSel, pad = this.pad, r = this.row();
    this.slider(this.row(), FX_NAMES[i], 0, 100, 0, () => p[FX_KEYS[i]], v => { pad.set(i, v); pad.onAdjust(false); this.draw(); }, v => { pad.set(i, v); pad.onAdjust(true); });
    const opt = this.fxOption(p, i);
    if (opt) this.chip(r, opt + ' ›', false, false, () => { this.nextFxOption(p, i); this.commit(); this.rebuild(); });
    if (i === 3 || (i === 4 && p.motionType !== 1)) {
      const which = i === 3 ? 1 : 2;
      this.chip(r, this.fxPick === which ? (this.app.wide ? '✓ Haz clic en el lienzo' : '✓ Toca el lienzo') : '◎ Colocar', this.fxPick === which, true, () => {
        if (which === 1 && this.fxPick !== 1 && p.flare === 0) { p.flare = 60; this.commit(); }
        this.setFxPick(this.fxPick === which ? 0 : which); this.rebuild();
      });
    }
    this.chip(r, 'Quitar FX', false, false, () => { Object.assign(p, FX_RESET); this.setFxPick(0); this.commit(); this.rebuild(); this.rebuildBar(); });
    this.panelEl.appendChild(el('div', 'note', 'Sobre el lienzo: ↕ elige el efecto · ↔ cambia la cantidad.'));
  }

  setFxPick(which) {
    this.fxPick = which;
    if (!which) { this.pointPick = null; this.draw(); return; }
    this.pointPick = {
      get: () => { const p = this.c.fx; return this.fxPick === 1 ? [p.flareX, p.flareY] : [p.motionCx, p.motionCy]; },
      set: (nx, ny, commit) => { const p = this.c.fx; if (this.fxPick === 1) { p.flareX = nx; p.flareY = ny; } else { p.motionCx = nx; p.motionCy = ny; } if (commit) this.commit(); }
    };
    this.toast(which === 1 ? 'Toca o arrastra en el lienzo dónde va el destello.' : 'Toca o arrastra en el lienzo el centro del movimiento.');
    this.draw();
  }

  // ---------------------------------------------------------------- vista del lienzo (CarouselView)

  resize() {
    const p = this.cv.parentElement.getBoundingClientRect(), d = Math.min(3, devicePixelRatio || 1);
    this.W = p.width; this.H = p.height; this.dpr = d;
    this.cv.width = Math.max(1, Math.round(p.width * d)); this.cv.height = Math.max(1, Math.round(p.height * d));
    this.cv.style.width = p.width + 'px'; this.cv.style.height = p.height + 'px';
    const mr = this.map.getBoundingClientRect();
    this.map.width = Math.max(1, Math.round(mr.width * d)); this.map.height = Math.max(1, Math.round(mr.height * d));
    const keep = this.fitted ? this.visibleSlide() : 0;
    this.fitted = false;
    if (this.c) { this.fit(); if (keep) this.scrollToSlide(keep); }
    this.draw(); this.drawMap();
  }

  fit() {
    const h = this.H - 24;
    this.vs = Math.max(0.01, h / SH); this.oy = (this.H - SH * this.vs) / 2; this.ox = 16; this.fitted = true; this.clampView();
  }
  clampView() {
    if (!this.c) return;
    const w = this.c.canvasW() * this.vs, margin = this.W * 0.35, minOx = this.W - w - margin, maxOx = margin;
    if (minOx > maxOx) { this.ox = (this.W - w) / 2; return; }
    this.ox = clamp(this.ox, minOx, maxOx);
  }
  visibleSlide() { return this.c ? this.c.slideAt((this.W / 2 - this.ox) / this.vs) : 0; }
  centerOn(x) { if (!this.c || !this.fitted) return; this.ox = this.W / 2 - x * this.vs; this.clampView(); this.draw(); this.drawMap(); }
  scrollToSlide(s) { this.centerOn(s * SW + SW / 2); }
  cx(sx) { return (sx - this.ox) / this.vs; }
  cy(sy) { return (sy - this.oy) / this.vs; }

  draw() { if (this.raf || this.root.hidden) return; this.raf = requestAnimationFrame(() => { this.raf = 0; this.paint(); }); }

  paint() {
    const c = this.c, x = this.x, d = this.dpr || 1;
    x.setTransform(1, 0, 0, 1, 0, 0); x.clearRect(0, 0, this.cv.width, this.cv.height);
    if (!c) return;
    if (!this.fitted) this.fit();
    const cw = c.canvasW(), vs = this.vs, ox = this.ox, oy = this.oy;
    x.setTransform(d * vs, 0, 0, d * vs, d * ox, d * oy);
    x.fillStyle = css(this.bg); x.fillRect(0, 0, cw, SH);
    x.save(); x.beginPath(); x.rect(0, 0, cw, SH); x.clip();
    const moving = [G_MOVE, G_TRANSFORM, G_EDGE, G_PAN_CONTENT, G_BRUSH, G_CORNER].includes(this.gesture);
    if (this.fxBitmap && this.fxValid && !moving) { x.imageSmoothingQuality = 'high'; x.drawImage(this.fxBitmap, 0, 0, cw, SH); }
    else for (const l of c.layers) drawLayer(x, l, this.find(this.shown, l));
    x.restore();
    const l = this.sel();
    if (l && !this.brushMode && (l.zoneSpan > 0 || this.cropMode)) drawLayer(x, l, this.find(this.shown, l), 0.22, !this.cropMode, false);
    // fuera del lienzo, oscuro
    x.setTransform(d, 0, 0, d, 0, 0);
    const left = ox, top = oy, right = ox + cw * vs, bottom = oy + SH * vs;
    x.fillStyle = 'rgba(2,4,3,.69)';
    x.fillRect(0, 0, this.W, top); x.fillRect(0, bottom, this.W, this.H - bottom); x.fillRect(0, top, left, bottom - top); x.fillRect(right, top, this.W - right, bottom - top);
    // cortes y números
    x.strokeStyle = 'rgba(124,255,0,.6)'; x.lineWidth = 1.2; x.setLineDash([6, 5]);
    for (let s = 1; s < c.slides; s++) { const sx = ox + s * SW * vs; x.beginPath(); x.moveTo(sx, top); x.lineTo(sx, bottom); x.stroke(); }
    x.setLineDash([]);
    x.font = '900 11px Inter, system-ui, sans-serif'; x.fillStyle = '#ddeee2'; x.textAlign = 'left'; x.textBaseline = 'alphabetic';
    x.shadowColor = '#000'; x.shadowBlur = 3;
    for (let s = 0; s < c.slides; s++) x.fillText(String(s + 1), ox + s * SW * vs + 6, top + 14);
    x.shadowBlur = 0;
    if (!c.layers.length) { x.font = '700 14px Inter, system-ui, sans-serif'; x.fillStyle = MUTED; x.textAlign = 'center'; x.fillText('Toca + FOTO para empezar', this.W / 2, this.H / 2); }
    this.pillShown = false;
    if (l) this.drawSelection(l, top, bottom);
    this.drawLocks();
    x.strokeStyle = GREEN; x.lineWidth = 1.5; x.shadowColor = GREEN; x.shadowBlur = 4;
    if (!isNaN(this.guideX)) { const gx = ox + this.guideX * vs; x.beginPath(); x.moveTo(gx, top); x.lineTo(gx, bottom); x.stroke(); }
    if (!isNaN(this.guideY)) { const gy = oy + this.guideY * vs; x.beginPath(); x.moveTo(left, gy); x.lineTo(right, gy); x.stroke(); }
    x.shadowBlur = 0;
    if (this.brushMode && this.cursor && l) { x.strokeStyle = '#fff'; x.lineWidth = 1.5; x.shadowColor = '#000'; x.shadowBlur = 3; x.beginPath(); x.arc(this.cursor[0], this.cursor[1], 22, 0, 7); x.stroke(); x.shadowBlur = 0; }
    if (this.pointPick) {
      const pt = this.pointPick.get(), px = ox + pt[0] * cw * vs, py = oy + pt[1] * SH * vs;
      x.strokeStyle = MAG; x.lineWidth = 2; x.beginPath(); x.arc(px, py, 16, 0, 7); x.stroke();
      x.beginPath(); x.moveTo(px - 26, py); x.lineTo(px - 8, py); x.moveTo(px + 8, py); x.lineTo(px + 26, py); x.moveTo(px, py - 26); x.lineTo(px, py - 8); x.moveTo(px, py + 8); x.lineTo(px, py + 26); x.stroke();
    }
    if (this.pad) this.drawPad();
  }

  drawSelection(l, top, bottom) {
    const x = this.x, vs = this.vs, ox = this.ox, oy = this.oy, z = zone(l);
    if (z) {
      const zl = ox + z[0] * vs, zr = ox + z[2] * vs;
      x.strokeStyle = GREEN; x.lineWidth = 2.2; x.shadowColor = GREEN; x.shadowBlur = 6; x.strokeRect(zl, top, zr - zl, bottom - top); x.shadowBlur = 0;
      const tag = 'OCUPA ' + l.zoneSpan + (l.zoneSpan === 1 ? ' SLIDE' : ' SLIDES');
      x.font = '900 9.5px Inter, system-ui, sans-serif';
      const tw = x.measureText(tag).width + 14, th = 17;
      const tx = Math.max(Math.max(zl, 0), Math.min(zr, this.W) - tw);
      x.fillStyle = GREEN; x.fillRect(tx, top, tw, th); x.fillStyle = '#071000'; x.textAlign = 'left'; x.fillText(tag, tx + 7, top + 12);
    }
    const k = corners(l);
    x.beginPath();
    for (let i = 0; i < 4; i++) { const px = ox + k[2 * i] * vs, py = oy + k[2 * i + 1] * vs; i ? x.lineTo(px, py) : x.moveTo(px, py); }
    x.closePath();
    x.strokeStyle = z && !this.cropMode ? 'rgba(255,31,208,.6)' : MAG; x.lineWidth = z && !this.cropMode ? 1.3 : 2;
    if (z && !this.cropMode) x.setLineDash([5, 4]);
    x.stroke(); x.setLineDash([]);
    if (!this.brushMode && !this.pad && !l.locked) {
      for (let i = 0; i < 4; i++) {
        let px, py;
        if (this.cropMode) { px = ox + (k[2 * i] + k[(2 * i + 2) % 8]) / 2 * vs; py = oy + (k[2 * i + 1] + k[(2 * i + 3) % 8]) / 2 * vs; }
        else { px = ox + k[2 * i] * vs; py = oy + k[2 * i + 1] * vs; }
        x.fillStyle = '#fff'; x.beginPath(); x.arc(px, py, 9, 0, 7); x.fill(); x.strokeStyle = MAG; x.lineWidth = 2; x.stroke();
      }
    }
    if (!this.pad && !l.locked && !this.cropMode && !this.brushMode && ![G_MOVE, G_TRANSFORM, G_CORNER].includes(this.gesture)) this.drawPill(l, bottom);
  }

  drawPill(l, bottom) {
    const x = this.x, v = visibleBounds(l), vs = this.vs, ox = this.ox;
    let vl = Math.max(0, ox + v[0] * vs), vr = Math.min(this.W, ox + v[2] * vs);
    if (vr - vl < 20) { const b = bounds(l); vl = Math.max(0, ox + b[0] * vs); vr = Math.min(this.W, ox + b[2] * vs); }
    x.font = '700 9.5px Inter, system-ui, sans-serif';
    const segW = 34, segLibre = 50, h = 32, pad = 4, labelW = x.measureText('OCUPA').width + 16, w = labelW + segW * 3 + segLibre + pad;
    const cx = clamp((vl + vr) / 2, w / 2 + 6, this.W - w / 2 - 6);
    const b = Math.min(this.H - 6, Math.min(bottom, this.oy + v[3] * vs) - 10), t = b - h;
    this.pillRect = [cx - w / 2, t, w, h];
    x.fillStyle = 'rgba(12,20,16,.96)'; x.shadowColor = 'rgba(0,0,0,.8)'; x.shadowBlur = 8;
    x.beginPath(); x.roundRect(cx - w / 2, t, w, h, h / 2); x.fill(); x.shadowBlur = 0;
    x.strokeStyle = MAG; x.lineWidth = 1.2; x.stroke();
    x.fillStyle = MUTED; x.textAlign = 'left'; x.fillText('OCUPA', cx - w / 2 + 11, t + h / 2 + 3.5);
    let sx = cx - w / 2 + labelW;
    this.spanRects = [];
    const labels = ['1', '2', '3', 'Libre'], values = [1, 2, 3, 0];
    for (let i = 0; i < 4; i++) {
      const sw = i === 3 ? segLibre : segW, r = [sx, t + pad, sw - 2, h - 2 * pad];
      this.spanRects.push(r);
      const on = l.zoneSpan === values[i], possible = values[i] <= this.c.slides;
      if (on) { x.fillStyle = MAG; x.beginPath(); x.roundRect(r[0], r[1], r[2], r[3], r[3] / 2); x.fill(); }
      x.font = '900 12px Inter, system-ui, sans-serif'; x.textAlign = 'center';
      x.fillStyle = on ? '#1a0014' : (possible ? TEXT : '#4a5a4f');
      x.fillText(labels[i], r[0] + r[2] / 2, t + h / 2 + 4.2);
      sx += sw;
    }
    this.pillShown = true;
  }

  drawLocks() {
    const x = this.x;
    this.c.layers.forEach((l, i) => {
      if (!l.locked) return;
      const b = visibleBounds(l), r = 10, px = this.ox + b[0] * this.vs + r + 6, py = this.oy + b[1] * this.vs + r + 6;
      x.fillStyle = 'rgba(5,8,7,.9)'; x.beginPath(); x.arc(px, py, r, 0, 7); x.fill();
      x.font = '11px system-ui'; x.textAlign = 'center'; x.fillStyle = i === this.selected ? MAG : GREEN; x.fillText('🔒', px, py + 4);
    });
  }

  drawPad() {
    const x = this.x, p = this.pad, n = p.count(), w = 112, right = this.W, idx = p.index();
    const rowH = clamp((this.H - 10) / n, 16, 30), top0 = 6;
    this.padRect = [right - w, 0, w, Math.min(this.H - 4, top0 + rowH * n + 6)]; this.padRowH = rowH; this.padTop = top0;
    x.fillStyle = 'rgba(5,8,7,.85)'; x.fillRect(right - w, 0, w, this.padRect[3]);
    x.strokeStyle = '#203328'; x.lineWidth = 1; x.beginPath(); x.moveTo(right - w, 0); x.lineTo(right - w, this.padRect[3]); x.stroke();
    let ts = Math.min(11, rowH * 0.46);
    x.font = `900 ${ts}px Inter, system-ui, sans-serif`;
    let need = 0; for (let i = 0; i < n; i++) need = Math.max(need, x.measureText(p.name(i)).width); need += x.measureText('+100').width + 24;
    if (need > w) ts *= w / need;
    for (let i = 0; i < n; i++) {
      const t = top0 + i * rowH, on = i === idx;
      if (on) { x.fillStyle = GREEN; x.beginPath(); x.roundRect(right - w + 4, t + 1.5, w - 8, rowH - 3, 8); x.fill(); }
      const base = t + rowH / 2 + ts * 0.36;
      x.font = `${on ? 900 : 700} ${ts}px Inter, system-ui, sans-serif`; x.textAlign = 'left'; x.fillStyle = on ? '#071000' : '#dfe9e2';
      x.fillText(p.name(i), right - w + 9, base);
      const v = Math.round(p.get(i));
      x.font = `900 ${ts}px Inter, system-ui, sans-serif`; x.textAlign = 'right'; x.fillStyle = on ? '#071000' : (v ? GREEN : '#5c6e62');
      x.fillText((v > 0 && p.min(i) < 0 ? '+' : '') + v, right - 9, base);
      if (p.lightEnd(i) && !on && i + 1 !== idx) { x.strokeStyle = '#203328'; x.beginPath(); x.moveTo(right - w + 10, t + rowH); x.lineTo(right - 10, t + rowH); x.stroke(); }
    }
    if (this.gesture === G_ADJ || this.gesture === G_PICK || this.padHint) {
      const cxm = (this.W - w) / 2, v = Math.round(p.get(idx));
      const t1 = this.gesture === G_ADJ || this.gesture === G_PICK ? p.name(idx) : (this.app.wide ? 'Arrastra ↕ para elegir · ↔ para cambiar el valor' : '↕ elige ajuste · ↔ cambia el valor');
      const t2 = this.gesture === G_ADJ || this.gesture === G_PICK ? (v > 0 && p.min(idx) < 0 ? '+' : '') + v : '';
      x.font = '700 14px Inter, system-ui, sans-serif'; const w1 = x.measureText(t1).width;
      x.font = '900 14px Inter, system-ui, sans-serif'; const w2 = t2 ? 10 + x.measureText(t2).width : 0;
      const tw = w1 + w2, h = 36, rl = cxm - tw / 2 - 16;
      x.fillStyle = 'rgba(5,8,7,.9)'; x.beginPath(); x.roundRect(rl, 10, tw + 32, h, h / 2); x.fill();
      x.textAlign = 'left'; x.font = '700 14px Inter, system-ui, sans-serif'; x.fillStyle = TEXT; x.fillText(t1, rl + 16, 10 + h / 2 + 5);
      if (t2) { x.font = '900 14px Inter, system-ui, sans-serif'; x.fillStyle = GREEN; x.fillText(t2, rl + 16 + w1 + 10, 10 + h / 2 + 5); }
    }
  }

  // ---------------------------------------------------------------- gestos

  bindTouch() {
    const c = this.cv;
    c.addEventListener('pointerdown', e => this.down(e));
    c.addEventListener('pointermove', e => this.move(e));
    c.addEventListener('pointerup', e => this.up(e));
    c.addEventListener('pointercancel', e => this.up(e, true));
    c.addEventListener('pointerleave', () => { if (this.cursor) { this.cursor = null; this.draw(); } });
    c.addEventListener('wheel', e => {
      e.preventDefault(); if (!this.c) return;
      if (e.ctrlKey || e.metaKey || !e.shiftKey && Math.abs(e.deltaY) > Math.abs(e.deltaX) && (e.ctrlKey || this.app.wide)) {
        const r = c.getBoundingClientRect(), mx = e.clientX - r.left, at = (mx - this.ox) / this.vs;
        this.vs = clamp(this.vs * Math.exp(-e.deltaY * 0.0015), this.H * 0.25 / SH, this.H * 3 / SH);
        this.ox = mx - at * this.vs; this.oy = (this.H - SH * this.vs) / 2;
      } else this.ox -= (e.deltaX || e.deltaY);
      this.clampView(); this.draw(); this.drawMap();
    }, { passive: false });
    c.addEventListener('dblclick', e => { const l = this.sel(); if (l && !l.locked && !this.pad) { this.c.fillZone(l); this.commit(); this.rebuildBar(); } });
  }

  pos(e) { const r = this.cv.getBoundingClientRect(); return [e.clientX - r.left, e.clientY - r.top]; }

  down(e) {
    if (!this.c) return;
    this.cv.setPointerCapture(e.pointerId);
    const [x, y] = this.pos(e);
    this.pointers.set(e.pointerId, [x, y]);
    if (this.pointers.size === 2) { this.secondDown(); return; }
    if (this.pointers.size > 2) return;
    this.lastX = x; this.lastY = y; this.downX = x; this.downY = y; this.moved = false; this.gesture = G_NONE;
    const cur = this.sel(), c = this.c;
    if (e.button === 1 || (e.button === 0 && e.altKey)) { this.gesture = G_PAN_VIEW; this.startOx = this.ox; return; }
    if (this.pointPick) { this.gesture = G_POINT; this.point(x, y, false); return; }
    if (this.pad) { this.gesture = G_PENDING; this.draw(); return; }
    if (cur && this.pillShown && this.pillRect && x >= this.pillRect[0] && x <= this.pillRect[0] + this.pillRect[2] && y >= this.pillRect[1] && y <= this.pillRect[1] + this.pillRect[3]) {
      const values = [1, 2, 3, 0];
      this.spanRects.forEach((r, i) => { if (r[0] - 2 <= x && x <= r[0] + r[2] + 2) { const v = values[i]; if (v <= c.slides && v !== cur.zoneSpan) { c.setSpan(cur, v); this.commit(); this.rebuildBar(); } } });
      this.gesture = G_TAPPED; this.draw(); return;
    }
    this.tapAction = -2;
    const locked = cur && cur.locked;
    if (this.brushMode && cur && !locked) { this.gesture = G_BRUSH; this.brushPt = null; this.paintAt(x, y); return; }
    if (this.cropMode && cur && !locked) {
      const ed = this.edgeAt(cur, x, y);
      if (ed >= 0) { this.gesture = G_EDGE; this.edge = ed; return; }
      if (insideFrame(cur, this.cx(x), this.cy(y))) { this.gesture = G_PAN_CONTENT; return; }
    }
    if (cur && !locked && !this.cropMode && !this.brushMode) {
      const ci = this.cornerAt(cur, x, y);
      if (ci >= 0) { this.startCorner(cur, ci); this.gesture = G_CORNER; this.draw(); return; }
    }
    const inCur = cur && (contains(cur, this.cx(x), this.cy(y)) || insideFrame(cur, this.cx(x), this.cy(y)));
    if (inCur && !locked) {
      this.startX = cur.x; this.startY = cur.y;
      this.gesture = this.cropMode ? G_PAN_CONTENT : G_MOVE;
      if (!this.cropMode) this.tapAction = -1;
    } else {
      const hit = c.hit(this.cx(x), this.cy(y));
      this.tapAction = inCur ? -1 : (hit >= 0 ? hit : (this.selected >= 0 ? -1 : -2));
      this.gesture = G_PAN_VIEW; this.startOx = this.ox;
    }
    this.draw();
  }

  secondDown() {
    const [a, b] = [...this.pointers.values()];
    this.startSpan = Math.hypot(a[0] - b[0], a[1] - b[1]); this.startTouchAngle = Math.atan2(b[1] - a[1], b[0] - a[0]) * 180 / Math.PI;
    this.startMidX = (a[0] + b[0]) / 2; this.startMidY = (a[1] + b[1]) / 2;
    if (this.gesture === G_ADJ && this.pad) this.pad.onAdjust(true);
    if (this.gesture === G_BRUSH) this.commit();
    this.tapAction = -2;
    const l = this.sel();
    if (l && !this.cropMode && !this.brushMode && !this.pad && !l.locked) {
      this.startX = l.x; this.startY = l.y; this.startScale = l.scale; this.startAngle = l.angle; this.gesture = G_TRANSFORM;
    } else { this.startVs = this.vs; this.startOx = this.ox; this.gesture = G_ZOOM_VIEW; }
  }

  move(e) {
    const [x, y] = this.pos(e);
    if (this.brushMode && this.sel()) { this.cursor = [x, y]; if (!this.pointers.size) this.draw(); }
    if (!this.pointers.has(e.pointerId)) return;
    this.pointers.set(e.pointerId, [x, y]);
    if (!this.c) return;
    if (this.pointers.size >= 2) {
      if (this.gesture === G_TRANSFORM) this.transform(); else if (this.gesture === G_ZOOM_VIEW) this.zoomView();
      this.draw(); return;
    }
    if (Math.abs(x - this.downX) > 4 || Math.abs(y - this.downY) > 4) this.moved = true;
    const g = this.gesture, l = this.sel();
    if (g === G_MOVE && this.moved) this.moveLayer(x, y);
    else if (g === G_CORNER) this.resizeCorner(x, y);
    else if (g === G_PAN_VIEW) { this.ox = this.startOx + (x - this.downX); this.clampView(); this.drawMap(); }
    else if (g === G_EDGE) this.dragEdge(x, y);
    else if (g === G_BRUSH) this.paintAt(x, y);
    else if (g === G_POINT) this.point(x, y, false);
    else if (g === G_PENDING) this.decideSwipe(x, y);
    else if (g === G_ADJ) this.moveAdj(x);
    else if (g === G_PICK) this.movePick(y);
    else if (g === G_PAN_CONTENT && this.moved && l) { panContent(l, (x - this.lastX) / this.vs, (y - this.lastY) / this.vs); this.changed(false); }
    this.lastX = x; this.lastY = y;
    this.draw();
  }

  up(e, cancel) {
    if (!this.pointers.has(e.pointerId)) return;
    this.pointers.delete(e.pointerId);
    const [x, y] = this.pos(e);
    if (this.pointers.size === 1 && (this.gesture === G_TRANSFORM || this.gesture === G_ZOOM_VIEW)) {
      if (this.gesture === G_TRANSFORM) this.changed(true);
      this.gesture = G_NONE; return;
    }
    if (this.pointers.size) return;
    const g = this.gesture;
    if (g === G_TRANSFORM) { this.gesture = G_NONE; this.changed(true); return; }
    if (g === G_ZOOM_VIEW) { this.gesture = G_NONE; return; }
    if (g === G_POINT) { this.point(x, y, true); this.gesture = G_NONE; this.draw(); return; }
    if (this.pad) {
      if (g === G_ADJ) this.pad.onAdjust(true);
      else if (g === G_PENDING && !cancel) {
        const pr = this.padRect;
        if (pr && x >= pr[0] && y <= pr[3]) {
          const row = Math.floor((y - this.padTop) / this.padRowH);
          if (row >= 0 && row < this.pad.count() && row !== this.pad.index()) this.pad.onIndex(row);
        } else { const hit = this.c.hit(this.cx(x), this.cy(y)); if (hit >= 0) this.pad.onTapLayer(hit); }
      }
      this.gesture = G_NONE; this.draw(); return;
    }
    const changed = (g === G_MOVE && this.moved) || g === G_EDGE || (g === G_PAN_CONTENT && this.moved) || g === G_BRUSH || (g === G_CORNER && this.moved);
    if (!this.moved && !cancel && (g === G_PAN_VIEW || g === G_MOVE) && this.tapAction !== -2) {
      if (this.tapAction === -1) this.select(-1);
      else if (this.tapAction >= 0 && this.tapAction < this.c.layers.length) this.select(this.tapAction);
    }
    this.tapAction = -2; this.gesture = G_NONE; this.guideX = NaN; this.guideY = NaN; this.brushPt = null;
    if (changed) { this.commit(); this.rebuildBar(); if (g === G_BRUSH && this.panel === P_FUSION) this.rebuild(); }
    this.draw();
  }

  changed(commit) { if (!commit) this.fxValid = false; this.drawMap(); if (commit) { this.commit(); this.rebuildBar(); } }

  decideSwipe(x, y) {
    const dx = x - this.downX, dy = y - this.downY;
    if (Math.abs(dx) < 10 && Math.abs(dy) < 10) return;
    if (Math.abs(dx) > Math.abs(dy)) { this.gesture = G_ADJ; this.downX = x; this.adjStart = this.pad.get(this.pad.index()); }
    else { this.gesture = G_PICK; this.downY = y; this.pickStart = this.pad.index(); }
    this.padHint = false;
  }
  moveAdj(x) {
    const p = this.pad, i = p.index(), lo = p.min(i), hi = p.max(i);
    const v = clamp(Math.round(this.adjStart + (x - this.downX) / (this.W * 0.8) * (hi - lo)), lo, hi);
    if (v !== p.get(i)) { p.set(i, v); p.onAdjust(false); }
  }
  movePick(y) {
    const i = clamp(this.pickStart + Math.round((this.downY - y) / 34), 0, this.pad.count() - 1);
    if (i !== this.pad.index()) this.pad.onIndex(i);
  }
  point(x, y, commit) {
    if (!this.pointPick) return;
    this.pointPick.set(clamp(this.cx(x) / this.c.canvasW(), 0, 1), clamp(this.cy(y) / SH, 0, 1), commit);
    if (!commit) { const n = performance.now(); if (n - (this.lastLive || 0) > 90) { this.lastLive = n; this.requestFx(true); } }
    this.draw();
  }
  paintAt(x, y) {
    const l = this.sel(); if (!l) return;
    const r = 22 / this.vs, restore = this.brushMode === 2;
    if (!this.brushPt) brushLayer(l, this.cx(x), this.cy(y), r, restore);
    else {
      const [bx, by] = this.brushPt, steps = Math.max(1, Math.floor(Math.hypot(x - bx, y - by) / (22 * 0.35)));
      for (let i = 1; i <= steps; i++) { const t = i / steps; brushLayer(l, this.cx(bx + (x - bx) * t), this.cy(by + (y - by) * t), r, restore); }
    }
    this.brushPt = [x, y]; this.cursor = [x, y];
    this.changed(false);
  }
  moveLayer(x, y) {
    const l = this.sel(), c = this.c;
    l.x = this.startX + (x - this.downX) / this.vs; l.y = this.startY + (y - this.downY) / this.vs;
    const s = c.snap(l, 10 / this.vs);
    l.x += s.dx; l.y += s.dy;
    c.followZone(l);
    this.guideX = s.gx; this.guideY = s.gy;
    this.changed(false);
  }
  transform() {
    const l = this.sel(), [a, b] = [...this.pointers.values()];
    const sp = Math.hypot(a[0] - b[0], a[1] - b[1]);
    if (this.startSpan > 0) l.scale = Math.max(0.01, this.startScale * sp / this.startSpan);
    let ang = this.startAngle + (Math.atan2(b[1] - a[1], b[0] - a[0]) * 180 / Math.PI - this.startTouchAngle);
    const snapped = Math.round(ang / 90) * 90; if (Math.abs(ang - snapped) < 3) ang = snapped;
    l.angle = ang;
    const mx = (a[0] + b[0]) / 2, my = (a[1] + b[1]) / 2;
    l.x = this.startX + (mx - this.startMidX) / this.vs; l.y = this.startY + (my - this.startMidY) / this.vs;
    this.c.followZone(l);
    this.changed(false);
  }
  zoomView() {
    const [a, b] = [...this.pointers.values()], sp = Math.hypot(a[0] - b[0], a[1] - b[1]);
    const k = this.startSpan > 0 ? sp / this.startSpan : 1;
    const nv = clamp(this.startVs * k, this.H * 0.25 / SH, this.H * 3 / SH), mx = (a[0] + b[0]) / 2, at = (this.startMidX - this.startOx) / this.startVs;
    this.vs = nv; this.ox = mx - at * nv; this.oy = (this.H - SH * nv) / 2; this.clampView(); this.drawMap();
  }
  dragEdge(x, y) {
    const l = this.sel(), dxc = (x - this.lastX) / this.vs, dyc = (y - this.lastY) / this.vs, a = -l.angle * Math.PI / 180;
    const lx = dxc * Math.cos(a) - dyc * Math.sin(a), ly = dxc * Math.sin(a) + dyc * Math.cos(a);
    cropEdge(l, this.edge, (this.edge === 0 || this.edge === 2) ? lx : ly);
    this.changed(false);
  }
  edgeAt(l, x, y) {
    const k = corners(l), side = [1, 2, 3, 0]; let best = -1, bd = 26;
    for (let i = 0; i < 4; i++) {
      const mx = this.ox + (k[2 * i] + k[(2 * i + 2) % 8]) / 2 * this.vs, my = this.oy + (k[2 * i + 1] + k[(2 * i + 3) % 8]) / 2 * this.vs, d = Math.hypot(x - mx, y - my);
      if (d < bd) { bd = d; best = side[i]; }
    }
    return best;
  }
  cornerAt(l, x, y) {
    const k = corners(l); let best = -1, bd = 24;
    for (let i = 0; i < 4; i++) { const d = Math.hypot(x - (this.ox + k[2 * i] * this.vs), y - (this.oy + k[2 * i + 1] * this.vs)); if (d < bd) { bd = d; best = i; } }
    return best;
  }
  startCorner(l, i) {
    const k = corners(l), o = (i + 2) % 4;
    this.cornerOx = k[2 * o]; this.cornerOy = k[2 * o + 1]; this.cornerDx = k[2 * i] - this.cornerOx; this.cornerDy = k[2 * i + 1] - this.cornerOy; this.startScale = l.scale;
  }
  resizeCorner(x, y) {
    const l = this.sel(); if (!l) return;
    const px = this.cx(x) - this.cornerOx, py = this.cy(y) - this.cornerOy, dd = this.cornerDx ** 2 + this.cornerDy ** 2;
    if (dd < 1) return;
    const k = Math.max(40 / Math.sqrt(dd), (px * this.cornerDx + py * this.cornerDy) / dd);
    l.scale = Math.max(0.01, this.startScale * k);
    l.x = this.cornerOx + this.cornerDx * k / 2; l.y = this.cornerOy + this.cornerDy * k / 2;
    this.c.followZone(l);
    this.changed(false);
  }

  // ---------------------------------------------------------------- minimapa (CarouselMap)

  bindMap() {
    const m = this.map;
    const go = e => {
      if (!this.c) return;
      const r = m.getBoundingClientRect(), x = e.clientX - r.left, g = this.mapGeom;
      if (!g) return;
      if (x > g.addX) { if (e.type === 'pointerdown') this.addSlide(); return; }
      this.centerOn((x - g.x0) / g.s);
    };
    m.addEventListener('pointerdown', e => { m.setPointerCapture(e.pointerId); this.mapDrag = true; go(e); });
    m.addEventListener('pointermove', e => { if (this.mapDrag) go(e); });
    m.addEventListener('pointerup', () => { this.mapDrag = false; });
  }

  drawMap() {
    if (this.mapRaf || this.root.hidden) return;
    this.mapRaf = requestAnimationFrame(() => {
      this.mapRaf = 0;
      const m = this.map, x = this.mx, d = this.dpr || 1, c = this.c;
      const W = m.width / d, H = m.height / d;
      x.setTransform(1, 0, 0, 1, 0, 0); x.clearRect(0, 0, m.width, m.height);
      if (!c || W < 40) return;
      x.setTransform(d, 0, 0, d, 0, 0);
      const addW = c.slides < MAX_SLIDES ? 26 : 0, h = H - 8, s = Math.min(h / SH, (W - addW - 8) / c.canvasW());
      const x0 = 4, y0 = (H - SH * s) / 2;
      this.mapGeom = { x0, s, addX: W - addW };
      x.save(); x.translate(x0, y0); x.scale(s, s);
      x.fillStyle = css(this.bg); x.fillRect(0, 0, c.canvasW(), SH);
      x.beginPath(); x.rect(0, 0, c.canvasW(), SH); x.clip();
      for (const l of c.layers) drawLayer(x, l, this.find(this.shown, l));
      x.restore();
      x.strokeStyle = 'rgba(124,255,0,.35)'; x.lineWidth = 1;
      for (let i = 1; i < c.slides; i++) { const sx = x0 + i * SW * s; x.beginPath(); x.moveTo(sx, y0); x.lineTo(sx, y0 + SH * s); x.stroke(); }
      const vl = clamp(this.cx(0), 0, c.canvasW()), vr = clamp(this.cx(this.W), 0, c.canvasW());
      x.strokeStyle = GREEN; x.lineWidth = 2; x.strokeRect(x0 + vl * s, y0 - 1, (vr - vl) * s, SH * s + 2);
      if (addW) { x.fillStyle = GREEN; x.font = '900 18px Inter, system-ui, sans-serif'; x.textAlign = 'center'; x.textBaseline = 'middle'; x.fillText('+', W - addW / 2, H / 2 + 1); x.textBaseline = 'alphabetic'; }
    });
  }

  // ---------------------------------------------------------------- slides finales (vista IG y guardar)

  /**
   * Un slide como al guardar: ajustes de cada foto, luego look, ajustes generales y FX.
   * k = px de salida por px del lienzo (1 al guardar). src(l) da la foto ya con sus ajustes.
   */
  async renderSlide(s, i, k, src, fxReady) {
    const fx = usesFx(s.fx), adj = adjText(s.adj), look = s.look > 0 || anyAdj(s.adj);
    if (fx) {
      const shift = await this.call_('carShift', { look: s.look, amount: s.lookAmount, adj, fx: fxText(s.fx), scale: 1 / k });
      const mm = Math.ceil(shift / k) + 2, left = i * SW - mm;
      const reg = region(s, left, SW + 2 * mm, k, src, s.background), d = this.imageData(reg);
      const bmp = await this.call_('carFx', { buf: d.data.buffer, w: d.width, h: d.height, look: s.look, amount: s.lookAmount, adj, fx: fxText(s.fx), x0: left, scale: 1 / k, canvasW: s.canvasW() }, [d.data.buffer]);
      const out = document.createElement('canvas'); out.width = Math.round(SW * k); out.height = Math.round(SH * k);
      out.getContext('2d').drawImage(bmp, Math.round(mm * k), 0, out.width, out.height, 0, 0, out.width, out.height);
      bmp.close();
      return out;
    }
    const reg = region(s, i * SW, SW, k, src, s.background);
    if (!look) return reg;
    const d = this.imageData(reg);
    const bmp = await this.call_('carGrade', { buf: d.data.buffer, w: d.width, h: d.height, look: s.look, amount: s.lookAmount, adj, fx: '' }, [d.data.buffer]);
    reg.getContext('2d').drawImage(bmp, 0, 0); bmp.close();
    return reg;
  }

  /** Mapas de los FX desde el lienzo aplanado (la misma imagen que se ve en pantalla). */
  async prepareFxMaps(s) {
    if (!usesFx(s.fx)) return;
    const d = this.imageData(this.rawCanvas(s, this.fxScale(s), this.adjRaw));
    await this.call_('carMaps', { buf: d.data.buffer, w: d.width, h: d.height, fx: fxText(s.fx), slides: s.slides }, [d.data.buffer]);
    this.auxSig = null;
  }

  async igPreview() {
    const s = this.c.copy();
    const box = el('div', 'modal igModal');
    box.innerHTML = `<div class="igCard"><div class="igHead"><span class="igAv"></span><b>rockrphoto</b><span class="grow"></span><button type="button" class="ib igX" aria-label="Cerrar">✕</button></div>
      <div class="igFrame"><canvas></canvas><span class="igCount"></span><button type="button" class="igNav prev" aria-label="Anterior">‹</button><button type="button" class="igNav next" aria-label="Siguiente">›</button></div>
      <div class="igDots"></div><p class="hint">Desliza como en el feed</p></div>`;
    document.body.appendChild(box);
    const cnv = box.querySelector('canvas'), cx = cnv.getContext('2d'), slides = new Array(s.slides).fill(null);
    let at = 0, open = true;
    const show = () => {
      const b = slides[at];
      cnv.width = 720; cnv.height = 960;
      if (b) cx.drawImage(b, 0, 0, 720, 960); else { cx.fillStyle = '#000'; cx.fillRect(0, 0, 720, 960); }
      box.querySelector('.igCount').textContent = (at + 1) + '/' + slides.length;
      const dots = box.querySelector('.igDots'); dots.replaceChildren();
      for (let i = 0; i < slides.length; i++) dots.appendChild(el('span', i === at ? 'on' : ''));
    };
    const close = () => { open = false; box.remove(); };
    box.querySelector('.igX').addEventListener('click', close);
    box.addEventListener('click', e => { if (e.target === box) close(); });
    const go = dl => { at = clamp(at + dl, 0, slides.length - 1); show(); };
    box.querySelector('.prev').addEventListener('click', () => go(-1));
    box.querySelector('.next').addEventListener('click', () => go(1));
    let sx = null;
    const fr = box.querySelector('.igFrame');
    fr.addEventListener('pointerdown', e => { sx = e.clientX; });
    fr.addEventListener('pointerup', e => { if (sx == null) return; const m = e.clientX - sx; sx = null; if (m < -40) go(1); else if (m > 40) go(-1); });
    box.tabIndex = -1; box.focus();
    box.addEventListener('keydown', e => { if (e.key === 'ArrowRight') go(1); else if (e.key === 'ArrowLeft') go(-1); else if (e.key === 'Escape') close(); });
    // rápido: lo que se ve en el lienzo
    const k = 720 / SW;
    for (let i = 0; i < s.slides; i++) {
      if (this.fxBitmap && this.fxValid && usesFx(s.fx)) {
        const fb = this.fxBitmap, sw = fb.width / s.slides, t = document.createElement('canvas'); t.width = 720; t.height = 960;
        t.getContext('2d').drawImage(fb, i * sw, 0, sw, fb.height, 0, 0, 720, 960); slides[i] = t;
      } else slides[i] = region(s, i * SW, SW, k, l => this.find(this.shown, l), this.bg);
    }
    show();
    // exacto: como al guardar
    try {
      await this.prepareFxMaps(s);
      for (let i = 0; i < s.slides && open; i++) {
        slides[i] = await this.renderSlide(s, i, k, l => this.find(this.adjRaw, l));
        if (at === i) show();
      }
    } catch (e) { console.error(e); }
  }

  async fullSource(s) {
    const cache = new Map(), need = new Map();
    for (const l of s.layers) { const k = this.key(l); need.set(k, Math.max(need.get(k) || 0, l.scale)); }
    return {
      async get(l, self) {
        const k = self.key(l);
        if (cache.has(k)) return cache.get(k);
        const blob = self.blobs.get(l.src) || await DB.get('photos', l.src);
        if (!blob) return self.find(self.adjRaw, l);
        const bmp = await createImageBitmap(blob, { imageOrientation: 'from-image' });
        const sc = Math.min(1, need.get(k) * 1.05);   // no más grande de lo que se usa
        const w = Math.max(1, Math.round(bmp.width * sc)), h = Math.max(1, Math.round(bmp.height * sc));
        let cnv = document.createElement('canvas'); cnv.width = w; cnv.height = h;
        const x = cnv.getContext('2d', { willReadFrequently: true }); x.imageSmoothingQuality = 'high'; x.drawImage(bmp, 0, 0, w, h);
        bmp.close();
        if (anyAdj(l.adj)) { const g = await self.grade(cnv, 0, 0, adjText(l.adj)); x.drawImage(g, 0, 0); g.close(); }
        cache.set(k, cnv);
        return cnv;
      },
      drop(keep) { for (const k of [...cache.keys()]) if (!keep.has(k)) { const c = cache.get(k); c.width = c.height = 1; cache.delete(k); } }
    };
  }

  async save() {
    if (!this.c || this.saving) return;
    const s = this.c.copy();
    if (!s.layers.length) { this.toast('Agrega fotos primero.'); return; }
    this.saving = true;
    const d = $('#saveDlg');
    $('#saveTitle').textContent = 'Guardando carrusel'; $('#saveStatus').textContent = 'Preparando…';
    $('#saveBar').style.width = '0%'; $('#saveDone').hidden = true; $('#saveBarBox').hidden = false; $('#saveClose').hidden = true;
    d.hidden = false;
    const files = [];
    try {
      await this.prepareFxMaps(s);
      const src = await this.fullSource(s);
      const stamp = new Date(), tag = stamp.getFullYear() + '-' + String(stamp.getMonth() + 1).padStart(2, '0') + '-' + String(stamp.getDate()).padStart(2, '0') + '-' + String(stamp.getHours()).padStart(2, '0') + String(stamp.getMinutes()).padStart(2, '0');
      for (let i = 0; i < s.slides; i++) {
        $('#saveStatus').textContent = 'Slide ' + (i + 1) + ' de ' + s.slides + '…';
        $('#saveBar').style.width = Math.round(5 + 90 * i / s.slides) + '%';
        const left = i * SW - 40, right = left + SW + 80, keep = new Set(), map = new Map();
        for (const l of s.layers) { const b = bounds(l); if (b[2] >= left && b[0] <= right) { keep.add(this.key(l)); map.set(l, await src.get(l, this)); } }
        src.drop(keep);
        const out = await this.renderSlide(s, i, 1, l => map.get(l) || null);
        const blob = await new Promise(r => out.toBlob(r, 'image/jpeg', 0.95));
        out.width = out.height = 1;
        files.push(new File([blob], `carrusel-${tag}-${String(i + 1).padStart(2, '0')}.jpg`, { type: 'image/jpeg' }));
      }
      src.drop(new Set());
      this.showSaved(files);
    } catch (e) {
      console.error(e);
      $('#saveTitle').textContent = 'No se pudo guardar';
      $('#saveStatus').textContent = 'Algo falló al guardar. Cierra otras pestañas e inténtalo de nuevo, o prueba con menos slides.';
      $('#saveClose').hidden = false; $('#saveBarBox').hidden = true;
    }
    this.saving = false;
  }

  showSaved(files) {
    $('#saveTitle').textContent = 'Carrusel listo';
    $('#saveStatus').textContent = files.length + (files.length === 1 ? ' foto' : ' fotos') + ' de 1080 × 1440, en orden';
    $('#saveBarBox').hidden = true; $('#saveDone').hidden = false; $('#saveClose').hidden = false;
    const url = URL.createObjectURL(files[0]);
    $('#saveImg').src = url;
    const can = navigator.canShare && navigator.canShare({ files });
    const share = $('#saveShare');
    share.hidden = !can;
    share.onclick = async () => { try { await navigator.share({ files }); } catch (e) { } };
    const dl = $('#saveDownload');
    dl.removeAttribute('href'); dl.textContent = files.length > 1 ? 'DESCARGAR LAS ' + files.length : 'DESCARGAR';
    dl.onclick = async ev => {
      ev.preventDefault();
      for (const f of files) {
        const a = document.createElement('a'); a.href = URL.createObjectURL(f); a.download = f.name; document.body.appendChild(a); a.click(); a.remove();
        await new Promise(r => setTimeout(r, 450));
      }
    };
    $('#saveHint').hidden = !/iPhone|iPad|iPod/.test(navigator.userAgent);
    // el diálogo lo comparte el editor: al cerrarlo, el botón de descarga vuelve a ser normal
    $('#saveClose').onclick = $('#closeSaveX').onclick = () => { d2(); };
    const d2 = () => { $('#saveDlg').hidden = true; dl.onclick = null; share.onclick = null; dl.textContent = 'DESCARGAR'; $('#saveClose').onclick = $('#closeSaveX').onclick = () => { $('#saveDlg').hidden = true; }; };
  }
}

function toCanvas(b) { const c = document.createElement('canvas'); c.width = b.width; c.height = b.height; c.getContext('2d').drawImage(b, 0, 0); return c; }

const P_FUSION = 0, P_SLIDES = 1, P_LAYERS = 2, P_BG = 3, P_LOOK = 4, P_FX = 5, P_ADJ = 6;
const PANEL_TITLES = ['FUSIÓN', 'SLIDES', 'CAPAS', 'FONDO', 'LOOK', 'FX', 'AJUSTES'];
const G_NONE = 0, G_MOVE = 1, G_PAN_VIEW = 2, G_TRANSFORM = 3, G_ZOOM_VIEW = 4, G_EDGE = 5, G_PAN_CONTENT = 6, G_BRUSH = 7, G_TAPPED = 8,
  G_POINT = 9, G_PENDING = 10, G_ADJ = 11, G_PICK = 12, G_CORNER = 13;
