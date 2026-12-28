// Rockr Studio web: el motor corre aquí, fuera de la página, para que la pantalla no se trabe.
// engine.js es el mismo código Java de la app de Android, compilado a JavaScript (ver java/LEEME.md).
import * as E from './engine.js';

const MAX_EXPORT_PX = 16000000;   // Safari en iPhone no deja lienzos de más de ~16.7 MP
let full = null, fullW = 0, fullH = 0;    // foto original orientada (ImageBitmap)
let pw = 0, ph = 0, dw = 0, dh = 0;
let baseRGBA = null;                       // vista previa sin editar, para comparar
const dxBmps = new Map(); let dxNext = 0;   // fotos de doble exposición, por número
let origKey = '', origFrame = null;
let netLoading = null;

// ARGB (Java) <-> RGBA (lienzo, memoria little-endian = ABGR)
function toARGB(u8) {
  const n = u8.length >> 2, out = new Int32Array(n), v = new Uint32Array(u8.buffer, u8.byteOffset, n);
  for (let i = 0; i < n; i++) { const p = v[i]; out[i] = (p & 0xFF00FF00) | ((p >>> 16) & 0xFF) | ((p & 0xFF) << 16); }
  return out;
}
function toRGBA(argb, w, h) {
  const img = new ImageData(w, h), v = new Uint32Array(img.data.buffer);
  for (let i = 0, n = w * h; i < n; i++) { const p = argb[i]; v[i] = (p & 0xFF00FF00) | ((p >>> 16) & 0xFF) | ((p & 0xFF) << 16); }
  return img;
}
function canvas(w, h) { const c = new OffscreenCanvas(w, h); return [c, c.getContext('2d', { willReadFrequently: true })]; }
function parse(s) { const o = {}; for (const kv of s.split(';')) { const i = kv.indexOf('='); if (i > 0) { const v = kv.slice(i + 1); o[kv.slice(0, i)] = /^-?[0-9.eE+-]+$/.test(v) ? Number(v) : v; } } return o; }
function text(o) { return Object.entries(o).map(([k, v]) => k + '=' + (typeof v === 'boolean' ? (v ? 1 : 0) : v)).join(';'); }

/** Coloca una foto encima sobre un lienzo de w×h, como Session.dxMatrix en Android. g = {cx, cy, scale, angle}. */
function dxMatrix(g, bw, bh, w, h) {
  const s = g.scale * w / bw, a = g.angle * Math.PI / 180, c = Math.cos(a) * s, sn = Math.sin(a) * s;
  // T(cx,cy) · R · S · T(-bw/2,-bh/2)
  return [c, sn, -sn, c, g.cx * w - (c * bw / 2 - sn * bh / 2), g.cy * h - (sn * bw / 2 + c * bh / 2)];
}
function dxLayer(bmp, g, w, h) {
  const [c, x] = canvas(w, h);
  x.imageSmoothingQuality = 'high';
  x.setTransform(...dxMatrix(g, bmp.width, bmp.height, w, h));
  x.drawImage(bmp, 0, 0);
  return toARGB(x.getImageData(0, 0, w, h).data);
}
/** Las capas de params.dxMore: "on,fusión,opacidad,dentro,cx,cy,escala,giro,z|…" */
function moreGeoms(p) {
  if (!p.dxMore || typeof p.dxMore !== 'string') return [];
  return p.dxMore.split('|').map(t => { const f = t.split(',').map(Number); return { cx: f[4], cy: f[5], scale: f[6], angle: f[7] }; });
}
/** Que el motor tenga cada foto encima colocada donde va (solo se redibuja la que se movió). */
function syncDx(p) {
  const srcs = E.dxSrcList(), geoms = [{ cx: p.dxCx, cy: p.dxCy, scale: p.dxScale, angle: p.dxAngle }, ...moreGeoms(p)];
  for (let i = 0; i < srcs.length; i++) {
    const src = srcs[i], g = geoms[i], bmp = dxBmps.get(src);
    if (src < 0 || !g || !bmp) continue;
    const k = [g.cx, g.cy, g.scale, g.angle, pw].join(':');
    if (E.dxPixelsKey(src) === k) continue;
    E.setDxPixels(src, k, dxLayer(bmp, g, pw, ph), dxLayer(bmp, g, dw, dh));
  }
}
function dxState() { return { params: E.getParams(), order: Array.from(E.dxOrder()), count: E.dxCount() }; }

/** Dibuja una imagen ARGB (w×h) transformada en un cuadro fw×fh. */
function transform(argb, w, h, m, fw, fh) {
  const [s, sx] = canvas(w, h); sx.putImageData(toRGBA(argb, w, h), 0, 0);
  const [f, fx] = canvas(fw, fh);
  fx.imageSmoothingQuality = 'high';
  fx.setTransform(m[0], m[3], m[1], m[4], m[2], m[5]);
  fx.drawImage(s, 0, 0);
  return [f, fx];
}

const H = {
  async open({ blob, previewLong }) {
    if (full) full.close();
    full = await createImageBitmap(blob, { imageOrientation: 'from-image' });
    fullW = full.width; fullH = full.height;
    const s = Math.min(1, previewLong / Math.max(fullW, fullH));
    pw = Math.max(1, Math.round(fullW * s)); ph = Math.max(1, Math.round(fullH * s));
    const [, x] = canvas(pw, ph);
    x.imageSmoothingQuality = 'high';
    x.drawImage(full, 0, 0, pw, ph);
    const data = x.getImageData(0, 0, pw, ph).data;
    baseRGBA = new Uint8ClampedArray(data);
    E.open(toARGB(data), pw, ph);
    dw = E.draftW(); dh = E.draftH();
    for (const b of dxBmps.values()) b.close(); dxBmps.clear(); origKey = ''; origFrame = null;
    return { pw, ph, dw, dh, fullW, fullH, params: E.getParams(), defaults: E.defaults() };
  },

  /** Vista previa: la foto editada sin recortar (para Recorte, Sujeto y Doble) y el cuadro final. */
  render({ params, draft, wantOrig }) {
    E.setParams(params);
    const p = parse(params);
    syncDx(p);
    const w = draft ? dw : pw, h = draft ? dh : ph;
    const proc = E.stage1(draft);
    const g = E.frameGeom(params, w, h);
    const fw = g[0], fh = g[1];
    let fr;
    if (E.isIdentity(params)) {
      fr = proc;
    } else {
      const [, fx] = transform(proc, w, h, g.slice(2), fw, fh);
      fr = toARGB(fx.getImageData(0, 0, fw, fh).data);
    }
    if (E.needsFrame()) fr = E.frame(fr, fw, fh, w, h);
    const [fc, fx2] = canvas(fw, fh); fx2.putImageData(toRGBA(fr, fw, fh), 0, 0);
    const [pc, px2] = canvas(w, h); px2.putImageData(toRGBA(proc, w, h), 0, 0);
    const out = { frame: fc.transferToImageBitmap(), processed: pc.transferToImageBitmap(), w, h, fw, fh, draft };
    const transfer = [out.frame, out.processed];
    if (wantOrig) {
      const ok = [p.rot90, p.straighten, p.cropL, p.cropT, p.cropR, p.cropB].join(':');
      if (ok !== origKey || !origFrame) {
        const gg = E.frameGeom(params, pw, ph);
        const [b, bx] = canvas(pw, ph); bx.putImageData(new ImageData(new Uint8ClampedArray(baseRGBA), pw, ph), 0, 0);
        const [o, ox] = canvas(gg[0], gg[1]);
        ox.imageSmoothingQuality = 'high';
        ox.setTransform(gg[2], gg[5], gg[3], gg[6], gg[4], gg[7]);
        ox.drawImage(b, 0, 0);
        origFrame = o.transferToImageBitmap(); origKey = ok;
        out.orig = origFrame; origFrame = null; origKey = '';   // se transfiere; la siguiente se vuelve a hacer
      }
    }
    if (out.orig) transfer.push(out.orig);
    return [out, transfer];
  },

  autoLight({ params }) { E.setParams(params); return E.autoLight(); },
  pushUndo({ params }) { E.setParams(params); E.pushUndo(); return { canUndo: E.canUndo(), canRedo: E.canRedo() }; },
  undo() { const p = E.undo(); return { params: p, canUndo: E.canUndo(), canRedo: E.canRedo() }; },
  redo() { const p = E.redo(); return { params: p, canUndo: E.canUndo(), canRedo: E.canRedo() }; },

  // Máscaras
  beginStroke({ which }) { E.beginStroke(which); },
  dabs({ which, list, add, op }) { for (let i = 0; i < list.length; i += 3) E.dab(which, list[i], list[i + 1], list[i + 2], add, op); },
  mask({ which, params }) {
    if (params) E.setParams(params);
    const b = E.maskBytes(which);
    const out = new Uint8Array(b.length); out.set(new Uint8Array(b.buffer, b.byteOffset, b.length));
    return [out, [out.buffer]];
  },
  hasSubject() { return E.hasSubject(); },
  invertSubject() { E.invertSubject(); },
  clearSubject() { E.clearSubject(); },
  newSubject() { E.clearSubject(); E.beginStroke(0); },
  async detectTap({ tx, ty }) {
    if (!E.netReady()) {
      if (!netLoading) netLoading = fetch(new URL('../model/magic.rseg', import.meta.url)).then(r => {
        if (!r.ok) throw new Error('no pude bajar la IA (' + r.status + ')');
        return r.arrayBuffer();
      }).then(b => { const err = E.loadNet(new Int8Array(b)); if (err) throw new Error(err); });
      try { await netLoading; } catch (e) { netLoading = null; return { ok: false, why: e.message }; }
    }
    const ok = E.detectTap(tx, ty);
    return { ok, why: ok ? '' : 'no encontré nada ahí' };
  },

  // Doble exposición: hasta 4 fotos encima de la base. Las fotos se quedan guardadas para deshacer.
  async setDx({ blob, add }) {
    const bmp = await createImageBitmap(blob, { imageOrientation: 'from-image' });
    const id = ++dxNext; dxBmps.set(id, bmp);
    if (add && E.dxCount() > 0) E.addDx(id, bmp.width, bmp.height); else E.setDx(id, bmp.width, bmp.height);
    return dxState();
  },
  dxInfo({ params }) { if (params) E.setParams(params); return dxState(); },
  selectDx({ params, k }) { E.setParams(params); E.selectDx(k); return dxState(); },
  moveDx({ params, dir }) { E.setParams(params); E.moveDx(dir); return dxState(); },
  removeDx({ params }) { E.setParams(params); E.removeDx(); return dxState(); },
  /** Miniatura de la foto src (para la fila de capas). */
  dxThumb({ src }) {
    const b = src === 0 ? full : dxBmps.get(src); if (!b) return null;
    const k = 64 / Math.max(b.width, b.height), [c, x] = canvas(Math.max(1, Math.round(b.width * k)), Math.max(1, Math.round(b.height * k)));
    x.drawImage(b, 0, 0, c.width, c.height);
    const t = c.transferToImageBitmap(); return [t, [t]];
  },
  dxSrcs() { return Array.from(E.dxSrcList()); },

  // Carrusel: ajustes, look y FX sobre píxeles que manda la página (no usa el estado del editor)
  carGrade({ buf, w, h, look, amount, adj, fx }) {
    const out = E.carGrade(toARGB(new Uint8Array(buf)), w, h, look, amount, adj || '', fx || '');
    const [c, x] = canvas(w, h); x.putImageData(toRGBA(out, w, h), 0, 0);
    const b = c.transferToImageBitmap(); return [b, [b]];
  },
  carColor({ look, amount, adj, bg }) { return E.carColor(look, amount, adj || '', bg | 0) >>> 0; },
  carMaps({ buf, w, h, fx, slides }) { E.carMaps(toARGB(new Uint8Array(buf)), w, h, fx, slides); },
  carShift({ look, amount, adj, fx, scale }) { return E.carShift(look, amount, adj || '', fx || '', scale); },
  carFx({ buf, w, h, look, amount, adj, fx, x0, scale, canvasW }) {
    const out = E.carFx(toARGB(new Uint8Array(buf)), w, h, look, amount, adj || '', fx, x0, scale, canvasW);
    const [c, x] = canvas(w, h); x.putImageData(toRGBA(out, w, h), 0, 0);
    const b = c.transferToImageBitmap(); return [b, [b]];
  },

  /** Copia a tamaño completo, por franjas, con el mismo motor. Devuelve un JPG. */
  async exportJpg({ params, id }) {
    E.setParams(params);
    const p = parse(params);
    syncDx(p);
    const prog = (pct, what) => postMessage({ progress: id, pct, what });
    prog(4, 'Leyendo la foto');
    const s = Math.min(1, Math.sqrt(MAX_EXPORT_PX / (fullW * fullH)));
    const W = Math.round(fullW * s), Hh = Math.round(fullH * s);
    const [fc, fx] = canvas(W, Hh);
    fx.imageSmoothingQuality = 'high';
    fx.drawImage(full, 0, 0, W, Hh);
    E.exportBegin(W, Hh);
    // 1. Doble exposición: cada capa se mezcla sobre la foto completa, de abajo hacia arriba, una a la vez
    const n = E.exportLayerCount(), CB = Math.max(64, Math.floor(1200000 / W));
    for (let li = 0; li < n; li++) {
      const bmp = dxBmps.get(E.exportLayerSrc(li)); if (!bmp) continue;
      const g = E.exportLayerGeom(li), m = dxMatrix({ cx: g[0], cy: g[1], scale: g[2], angle: g[3] }, bmp.width, bmp.height, W, Hh);
      const [bc, bx] = canvas(W, CB);
      bx.imageSmoothingQuality = 'high';
      for (let y0 = 0; y0 < Hh; y0 += CB) {
        const rows = Math.min(CB, Hh - y0);
        bx.setTransform(1, 0, 0, 1, 0, 0); bx.clearRect(0, 0, W, CB);
        bx.setTransform(m[0], m[1], m[2], m[3], m[4], m[5] - y0);
        bx.drawImage(bmp, 0, 0);
        const base = toARGB(fx.getImageData(0, y0, W, rows).data), dx = toARGB(bx.getImageData(0, 0, W, rows).data);
        fx.putImageData(toRGBA(E.exportComposite(li, base, dx, W, rows, y0, Hh), W, rows), 0, y0);
        await 0;
      }
      prog(8, n > 1 ? 'Doble exposición ' + (li + 1) + ' de ' + n : 'Doble exposición');
    }
    // 2. Etapa 1 por franjas (con una fila extra arriba y abajo)
    const BAND = Math.max(64, Math.floor(1200000 / W));
    for (let y0 = 0; y0 < Hh; y0 += BAND) {
      const rows = Math.min(BAND, Hh - y0);
      const m0 = y0 > 0 ? 1 : 0, m1 = y0 + rows < Hh ? 1 : 0, from = y0 - m0, rowsIn = rows + m0 + m1;
      const raw = toARGB(fx.getImageData(0, from, W, rowsIn).data);
      const out = E.exportBand(raw, W, rowsIn, m0, m1, from, Hh);
      bandOut.push([y0, rows, out]);
      if (bandOut.length > 1) flush(fx, W);
      prog(8 + Math.round(60 * (y0 + rows) / Hh), 'Aplicando la edición');
      await 0;
    }
    flush(fx, W);
    // Recorte y enderezado
    let frameC = fc, frameX = fx, fw = W, fh = Hh;
    if (!E.isIdentity(params)) {
      prog(70, 'Recortando');
      const g = E.frameGeom(params, W, Hh);
      fw = g[0]; fh = g[1];
      [frameC, frameX] = canvas(fw, fh);
      frameX.imageSmoothingQuality = 'high';
      frameX.setTransform(g[2], g[5], g[3], g[6], g[4], g[7]);
      frameX.drawImage(fc, 0, 0);
      frameX.setTransform(1, 0, 0, 1, 0, 0);
      fc.width = fc.height = 1;
    }
    const FB = Math.max(64, Math.floor(1200000 / fw));
    for (const [kind, label, pct] of [['rgb', 'Aberración RGB', 72], ['sharp', 'Enfoque', 76]]) {
      const mg = kind === 'rgb' ? E.rgbMargin(fw, fh) : E.sharpMargin(fw, fh);
      if (!mg) continue;
      prog(pct, label);
      const [dc, dxx] = canvas(fw, fh);
      for (let y0 = 0; y0 < fh; y0 += FB) {
        const rows = Math.min(FB, fh - y0), s0 = Math.max(0, y0 - mg), s1 = Math.min(fh, y0 + rows + mg);
        const src = toARGB(frameX.getImageData(0, s0, fw, s1 - s0).data);
        const dst = kind === 'rgb' ? E.exportRgb(src, s0, s1 - s0, fw, fh, y0, rows) : E.exportSharp(src, s0, s1 - s0, fw, fh, y0, rows);
        dxx.putImageData(toRGBA(dst, fw, rows), 0, y0);
        await 0;
      }
      frameC.width = frameC.height = 1;
      frameC = dc; frameX = dxx;
    }
    if (E.exportHasFrame()) {
      for (let y0 = 0; y0 < fh; y0 += FB) {
        const rows = Math.min(FB, fh - y0);
        const band = toARGB(frameX.getImageData(0, y0, fw, rows).data);
        frameX.putImageData(toRGBA(E.exportFrame(band, fw, fh, y0, rows), fw, rows), 0, y0);
        prog(80 + Math.round(10 * (y0 + rows) / fh), 'Grano y textura');
        await 0;
      }
    }
    prog(92, 'Guardando');
    const blob = await frameC.convertToBlob({ type: 'image/jpeg', quality: 0.95 });
    return { blob, w: fw, h: fh, reduced: s < 1 };
  }
};

let bandOut = [];
function flush(x, W) {
  // escribe las franjas ya procesadas salvo la última (la siguiente necesita su fila de margen sin editar)
  const keep = bandOut.length && arguments.length && bandOut.length > 1 ? 1 : 0;
  while (bandOut.length > keep) {
    const [y0, rows, out] = bandOut.shift();
    x.putImageData(toRGBA(out, W, rows), 0, y0);
  }
}

// Los mensajes se atienden en orden, uno por uno: el guardado no se mezcla con una vista previa.
let queue = Promise.resolve();
onmessage = (e) => { queue = queue.then(() => handle(e)); };
async function handle(e) {
  const { id, cmd, args } = e.data;
  try {
    let r = await H[cmd](args || {});
    let transfer = [];
    if (Array.isArray(r) && r.length === 2 && Array.isArray(r[1])) { transfer = r[1]; r = r[0]; }
    postMessage({ id, result: r }, transfer);
  } catch (err) {
    postMessage({ id, error: String(err && err.message || err) });
  }
}
postMessage({ ready: true });
