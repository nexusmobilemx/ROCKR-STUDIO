// Rockr Studio web: el motor corre aquí, fuera de la página, para que la pantalla no se trabe.
// engine.js es el mismo código Java de la app de Android, compilado a JavaScript (ver java/LEEME.md).
import * as E from './engine.js';

const MAX_EXPORT_PX = 16000000;   // Safari en iPhone no deja lienzos de más de ~16.7 MP
let full = null, fullW = 0, fullH = 0;    // foto original orientada (ImageBitmap)
let pw = 0, ph = 0, dw = 0, dh = 0;
let baseRGBA = null;                       // vista previa sin editar, para comparar
const dxBmps = new Map(); let dxNext = 0;   // fotos de las capas (originales), por número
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

const CW = 1080, CH = 1920;              // lienzo 9:16 de la vista previa (Session.CW/CH en Android)
const SAVE_W = 2160, SAVE_H = 3840;      // el lienzo se guarda al doble
let previewLong = 2048;

/** Matriz de lienzo [a, b, c, d, e, f]: foto bw×bh con centro (0..1), escala (ancho / ancho del espacio) y giro → espacio w×h. */
function place(cx, cy, scale, angle, bw, bh, w, h) {
  const s = scale * w / bw, a = angle * Math.PI / 180, c = Math.cos(a) * s, sn = Math.sin(a) * s;
  return [c, sn, -sn, c, cx * w - (c * bw / 2 - sn * bh / 2), cy * h - (sn * bw / 2 + c * bh / 2)];
}
function dxState() {
  return { params: E.getParams(), order: Array.from(E.dxOrder()), count: E.dxCount(), srcs: Array.from(E.dxSrcList()), dims: photoDims };
}
const photoDims = {};
/** Una foto escalada a lo largo lw (o su tamaño si es menor) como ARGB. */
function pixelsOf(bmp, long) {
  const k = Math.min(1, long / Math.max(bmp.width, bmp.height));
  const w = Math.max(1, Math.round(bmp.width * k)), h = Math.max(1, Math.round(bmp.height * k));
  const [, x] = canvas(w, h); x.imageSmoothingQuality = 'high'; x.drawImage(bmp, 0, 0, w, h);
  return [toARGB(x.getImageData(0, 0, w, h).data), w, h];
}

/** Dibuja una imagen ARGB (w×h) transformada en un cuadro fw×fh. */
function transform(argb, w, h, m, fw, fh) {
  const [s, sx] = canvas(w, h); sx.putImageData(toRGBA(argb, w, h), 0, 0);
  const [f, fx] = canvas(fw, fh);
  fx.imageSmoothingQuality = 'high';
  fx.setTransform(m[0], m[3], m[1], m[4], m[2], m[5]);
  fx.drawImage(s, 0, 0);
  return [f, fx];
}
function bitmapOf(argb, w, h) { const [c, x] = canvas(w, h); x.putImageData(toRGBA(argb, w, h), 0, 0); return c.transferToImageBitmap(); }

const H = {
  async open({ blob, previewLong: pl }) {
    previewLong = pl;
    if (full) full.close();
    full = await createImageBitmap(blob, { imageOrientation: 'from-image' });
    fullW = full.width; fullH = full.height;
    const s = Math.min(1, pl / Math.max(fullW, fullH));
    pw = Math.max(1, Math.round(fullW * s)); ph = Math.max(1, Math.round(fullH * s));
    const [, x] = canvas(pw, ph);
    x.imageSmoothingQuality = 'high';
    x.drawImage(full, 0, 0, pw, ph);
    const data = x.getImageData(0, 0, pw, ph).data;
    baseRGBA = new Uint8ClampedArray(data);
    E.open(toARGB(data), pw, ph);
    dw = E.draftW(); dh = E.draftH();
    for (const b of dxBmps.values()) b.close(); dxBmps.clear(); for (const k in photoDims) delete photoDims[k]; origKey = ''; origFrame = null;
    return { pw, ph, dw, dh, fullW, fullH, params: E.getParams(), defaults: E.defaults() };
  },

  /** Vista previa: la foto (o el lienzo 9:16) editada sin recortar, para Recorte, Sujeto y Capas, y el cuadro final. */
  render({ params, draft, wantOrig }) {
    E.setParams(params);
    const cv = E.isCanvasNow();
    const proc = E.render(!!draft, !!wantOrig && cv);
    const w = cv ? (draft ? CW / 2 : CW) : (draft ? dw : pw), h = cv ? (draft ? CH / 2 : CH) : (draft ? dh : ph);
    const rp = E.renderParams();
    const g = E.frameGeom(rp, w, h);
    const fw = g[0], fh = g[1];
    let fr;
    if (E.isIdentity(rp)) fr = proc;
    else { const [, fx] = transform(proc, w, h, g.slice(2), fw, fh); fr = toARGB(fx.getImageData(0, 0, fw, fh).data); }
    if (E.needsFrame()) fr = E.frame(fr, fw, fh, w, h);
    const out = { frame: bitmapOf(fr, fw, fh), processed: bitmapOf(proc, w, h), w, h, fw, fh, draft, canvas: cv };
    const transfer = [out.frame, out.processed];
    if (wantOrig) {
      if (cv) {
        const o = E.origPixels();
        if (o.length === w * h) out.orig = bitmapOf(o, w, h);
      } else {
        const gg = E.frameGeom(params, pw, ph);
        const [bc, bx] = canvas(pw, ph); bx.putImageData(new ImageData(new Uint8ClampedArray(baseRGBA), pw, ph), 0, 0);
        const [o, ox] = canvas(gg[0], gg[1]);
        ox.imageSmoothingQuality = 'high';
        ox.setTransform(gg[2], gg[5], gg[3], gg[6], gg[4], gg[7]);
        ox.drawImage(bc, 0, 0);
        out.orig = o.transferToImageBitmap();
      }
    }
    if (out.orig) transfer.push(out.orig);
    return [out, transfer];
  },

  autoLight({ params }) { E.setParams(params); return E.autoLight(); },
  pushUndo({ params }) { E.setParams(params); E.pushUndo(); return { canUndo: E.canUndo(), canRedo: E.canRedo() }; },
  undo() { const p = E.undo(); return { params: p, canUndo: E.canUndo(), canRedo: E.canRedo() }; },
  redo() { const p = E.redo(); return { params: p, canUndo: E.canUndo(), canRedo: E.canRedo() }; },

  // Máscaras: la del sujeto es de la foto que se ajusta (base o capa); el borrador vive en el espacio de mezcla
  beginStroke({ which, params }) { if (params) E.setParams(params); E.beginStroke(which); },
  dabs({ which, list, add, op }) { for (let i = 0; i < list.length; i += 3) E.dab(which, list[i], list[i + 1], list[i + 2], add, op); },
  mask({ which, params }) {
    if (params) E.setParams(params);
    const b = E.maskBytes(which);
    const out = new Uint8Array(b.length); out.set(new Uint8Array(b.buffer, b.byteOffset, b.length));
    const d = which === 1 ? E.dxMaskDims() : E.ownerDims();
    return [{ bytes: out, w: d[0], h: d[1], m: which === 1 ? null : Array.from(E.ownerToSpace()) }, [out.buffer]];
  },
  hasSubject({ params, ofBase }) { if (params) E.setParams(params); return E.hasSubject(!!ofBase); },
  invertSubject({ params }) { if (params) E.setParams(params); E.invertSubject(); },
  clearSubject({ params }) { if (params) E.setParams(params); E.clearSubject(); },
  clearAll() { E.clearAll(); },
  newSubject({ params }) { if (params) E.setParams(params); E.clearSubject(); E.beginStroke(0); },
  async detectTap({ tx, ty, forBase, params }) {
    if (params) E.setParams(params);
    if (!E.netReady()) {
      if (!netLoading) netLoading = fetch(new URL('../model/magic.rseg', import.meta.url)).then(r => {
        if (!r.ok) throw new Error('no pude bajar la IA (' + r.status + ')');
        return r.arrayBuffer();
      }).then(b => { const err = E.loadNet(new Int8Array(b)); if (err) throw new Error(err); });
      try { await netLoading; } catch (e) { netLoading = null; return { ok: false, why: e.message }; }
    }
    const ok = E.detectTap(tx, ty, !!forBase);
    return { ok, why: ok ? '' : 'no encontré nada ahí' };
  },

  // Capas (como Android 2.8): hasta 4 fotos encima de la base. Las fotos se quedan guardadas para deshacer.
  async setDx({ blob, add, params }) {
    if (params) E.setParams(params);
    const bmp = await createImageBitmap(blob, { imageOrientation: 'from-image' });
    const id = ++dxNext; dxBmps.set(id, bmp);
    const [px, w, h] = pixelsOf(bmp, previewLong);
    E.addPhoto(id, px, w, h); photoDims[id] = [w, h];
    if (add && E.dxCount() > 0) E.addDx(id); else E.setDxSelected(id);
    return dxState();
  },
  dxInfo({ params }) { if (params) E.setParams(params); return dxState(); },
  selectLayer({ params, idx }) { E.setParams(params); E.selectLayer(idx); return dxState(); },
  setPerPhoto({ params, on }) { E.setParams(params); E.setPerPhoto(!!on); return dxState(); },
  canvasFit({ params }) { E.setParams(params); E.ensureCanvasFit(); return dxState(); },
  fitBase({ params, fill }) { E.setParams(params); E.ensureCanvasFit(); E.fitBase(!!fill); return dxState(); },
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

  /** Copia a tamaño completo, por franjas, con el mismo motor (como Exporter en Android 2.8). Devuelve un JPG. */
  async exportJpg({ params, id }) {
    E.setParams(params);
    const prog = (pct, what) => postMessage({ progress: id, pct, what });
    prog(3, 'Leyendo la foto');
    E.exportBegin();
    const cv = E.isCanvasNow(), P = parse(E.getParams());
    let SW, SH, reduced = false;
    if (cv) { SW = SAVE_W; SH = SAVE_H; }
    else {
      const s = Math.min(1, Math.sqrt(MAX_EXPORT_PX / (fullW * fullH)));
      SW = Math.round(fullW * s); SH = Math.round(fullH * s); reduced = s < 1;
    }
    // 1. La base, con sus propios ajustes si los tiene (Ajustes por foto)
    let bw = SW, bh = SH;
    if (cv) {
      const need = Math.max(1, (P.cvScale > 0 ? P.cvScale : 1) * SW);
      const k = Math.min(1, need / fullW, Math.sqrt(MAX_EXPORT_PX / (fullW * fullH)));
      bw = Math.max(1, Math.round(fullW * k)); bh = Math.max(1, Math.round(fullH * k));
    }
    let [bc, bx] = canvas(bw, bh);
    bx.imageSmoothingQuality = 'high'; bx.drawImage(full, 0, 0, bw, bh);
    if (E.exportHasBaseAdj()) {
      E.exportPrep(1, 0, bw, bh);
      [bc, bx] = await processWhole(bc, bx, bw, bh, prog, 4, 14, 'Ajustando la base');
    }
    let sc = bc, sx = bx;
    if (cv) {
      prog(15, 'Acomodando el lienzo');
      [sc, sx] = canvas(SW, SH);
      sx.fillStyle = '#000'; sx.fillRect(0, 0, SW, SH);
      sx.imageSmoothingQuality = 'high';
      sx.setTransform(...place(P.cvCx, P.cvCy, P.cvScale > 0 ? P.cvScale : 1, P.cvAngle, bw, bh, SW, SH));
      sx.drawImage(bc, 0, 0);
      sx.setTransform(1, 0, 0, 1, 0, 0);
      bc.width = bc.height = 1;
    }
    // 2. Las capas, de abajo hacia arriba: cada una con sus ajustes y luego mezclada por franjas
    const n = E.exportLayerCount(), CB = Math.max(64, Math.floor(1200000 / SW));
    for (let li = 0; li < n; li++) {
      const bmp = dxBmps.get(E.exportLayerSrc(li)); if (!bmp) continue;
      const g = E.exportLayerGeom(li);
      const lw = Math.max(1, Math.round(Math.min(bmp.width, 4096, Math.max(1, g[2] * SW)))), lh = Math.max(1, Math.round(bmp.height * lw / bmp.width));
      let [lc, lx] = canvas(lw, lh);
      lx.imageSmoothingQuality = 'high'; lx.drawImage(bmp, 0, 0, lw, lh);
      const label = n > 1 ? 'Foto ' + (li + 2) + ' de ' + (n + 1) : 'Foto encima';
      if (E.exportLayerHasAdj(li)) { E.exportPrep(2, li, lw, lh); [lc, lx] = await processWhole(lc, lx, lw, lh, prog, 16, 16, label); }
      const m = place(g[0], g[1], g[2], g[3], lw, lh, SW, SH);
      const [dc, dxx] = canvas(SW, CB);
      dxx.imageSmoothingQuality = 'high';
      for (let y0 = 0; y0 < SH; y0 += CB) {
        const rows = Math.min(CB, SH - y0);
        dxx.setTransform(1, 0, 0, 1, 0, 0); dxx.clearRect(0, 0, SW, CB);
        dxx.setTransform(m[0], m[1], m[2], m[3], m[4], m[5] - y0);
        dxx.drawImage(lc, 0, 0);
        const base = toARGB(sx.getImageData(0, y0, SW, rows).data), dx = toARGB(dxx.getImageData(0, 0, SW, rows).data);
        sx.putImageData(toRGBA(E.exportComposite(li, base, dx, SW, rows, y0, SH), SW, rows), 0, y0);
        await 0;
      }
      lc.width = lc.height = 1; dc.width = dc.height = 1;
      prog(18, label);
    }
    // 3. Los ajustes de todo, el recorte (no en el lienzo) y los efectos del cuadro
    const gp = E.exportPrep(0, 0, SW, SH);
    await stage1Bands(sx, SW, SH, prog, 20, 68, 'Aplicando la edición');
    let frameC = sc, frameX = sx, fw = SW, fh = SH;
    if (!E.isIdentity(gp)) {
      prog(70, 'Recortando');
      const g = E.frameGeom(gp, SW, SH);
      fw = g[0]; fh = g[1];
      [frameC, frameX] = canvas(fw, fh);
      frameX.imageSmoothingQuality = 'high';
      frameX.setTransform(g[2], g[5], g[3], g[6], g[4], g[7]);
      frameX.drawImage(sc, 0, 0);
      frameX.setTransform(1, 0, 0, 1, 0, 0);
      sc.width = sc.height = 1;
    }
    [frameC, frameX] = await framePasses(frameC, frameX, fw, fh, prog, 72, 90);
    prog(92, 'Guardando');
    const blob = await frameC.convertToBlob({ type: 'image/jpeg', quality: 0.95 });
    return { blob, w: fw, h: fh, reduced, canvas: cv };
  }
};

/** Etapa 1 por franjas sobre todo el lienzo x (con una fila extra arriba y abajo), con lo que preparó exportPrep. */
async function stage1Bands(x, W, Hh, prog, p0, p1, what) {
  const BAND = Math.max(64, Math.floor(1200000 / W));
  bandOut = [];
  for (let y0 = 0; y0 < Hh; y0 += BAND) {
    const rows = Math.min(BAND, Hh - y0);
    const m0 = y0 > 0 ? 1 : 0, m1 = y0 + rows < Hh ? 1 : 0, from = y0 - m0, rowsIn = rows + m0 + m1;
    const raw = toARGB(x.getImageData(0, from, W, rowsIn).data);
    bandOut.push([y0, rows, E.exportBand(raw, W, rowsIn, m0, m1, from, Hh)]);
    if (bandOut.length > 1) flush(x, W, true);
    prog(p0 + Math.round((p1 - p0) * (y0 + rows) / Hh), what);
    await 0;
  }
  flush(x, W, false);
}

/** Aberración RGB, enfoque y efectos del cuadro (grano, viñeta, barras…), por franjas. */
async function framePasses(frameC, frameX, fw, fh, prog, p0, p1) {
  const FB = Math.max(64, Math.floor(1200000 / fw));
  for (const [kind, label] of [['rgb', 'Aberración RGB'], ['sharp', 'Enfoque']]) {
    const mg = kind === 'rgb' ? E.rgbMargin(fw, fh) : E.sharpMargin(fw, fh);
    if (!mg) continue;
    prog(p0, label);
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
      prog(p0 + Math.round((p1 - p0) * (y0 + rows) / fh), 'Grano y textura');
      await 0;
    }
  }
  return [frameC, frameX];
}

/** Una foto suelta con sus propios ajustes (Ajustes por foto): etapa 1 y efectos de cuadro, sin recorte. */
async function processWhole(c, x, W, Hh, prog, p0, p1, what) {
  await stage1Bands(x, W, Hh, prog, p0, p1, what);
  return framePasses(c, x, W, Hh, () => { }, p1, p1);
}

let bandOut = [];
/** Escribe las franjas ya procesadas; con keepLast deja la última (la siguiente necesita su fila de margen sin editar). */
function flush(x, W, keepLast) {
  const keep = keepLast ? 1 : 0;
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
