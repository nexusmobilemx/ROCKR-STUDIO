// Rockr Studio web by @rockrphoto: inicio, editor y guardado. Las mismas herramientas que la app de Android.
import * as G from './engine.js';
import { PhotoView, MODE_FRAME, MODE_CROP, MODE_MASK, MODE_DX, DX_MOVE, DX_ERASE, DX_RESTORE, fromJava, place, inv, ap, CW, CH } from './view.js';
import { withExif } from './exif.js';
import { openCarousel, carouselSaved } from './carousel.js';

export const VERSION = '1.2';
/** La vista de PC (panel a la derecha) espera el visto bueno de César sobre la maqueta; mientras, PC usa el acomodo del celular. */
const PC_LAYOUT = false;
const $ = s => document.querySelector(s);
const el = (tag, cls, text) => { const e = document.createElement(tag); if (cls) e.className = cls; if (text != null) e.textContent = text; return e; };
const clamp = (v, a, b) => v < a ? a : (v > b ? b : v);
const parse = s => { const o = {}; for (const kv of s.split(';')) { const i = kv.indexOf('='); if (i > 0) { const v = kv.slice(i + 1); o[kv.slice(0, i)] = /^-?[0-9.eE+-]+$/.test(v) ? Number(v) : v; } } return o; };
const text = o => Object.entries(o).map(([k, v]) => k + '=' + (typeof v === 'boolean' ? (v ? 1 : 0) : v)).join(';');
const store = { get(k) { try { return localStorage.getItem(k); } catch (e) { return null; } }, set(k, v) { try { localStorage.setItem(k, v); } catch (e) { } } };

// ------------------------------------------------------------------ motor (Web Worker)

export const worker = new Worker(new URL('./worker.js', import.meta.url), { type: 'module' });
let seq = 0; const waiting = new Map(), progress = new Map();
worker.onmessage = (e) => {
  const d = e.data;
  if (d.ready) return;
  if (d.progress != null) { const f = progress.get(d.progress); if (f) f(d.pct, d.what); return; }
  const w = waiting.get(d.id); if (!w) return;
  waiting.delete(d.id);
  if (d.error) w.reject(new Error(d.error)); else w.resolve(d.result);
};
export function call(cmd, args, transfer, onProgress) {
  return new Promise((resolve, reject) => {
    const id = ++seq; waiting.set(id, { resolve, reject });
    if (onProgress) { progress.set(id, onProgress); args = Object.assign({ id }, args); }
    worker.postMessage({ id, cmd, args }, transfer || []);
  });
}

// ------------------------------------------------------------------ la foto abierta

const LOOK_NAMES = ['Original', 'Teal & orange', 'B/N de concierto', 'Película cálida', 'Neón nocturno', 'Frío desaturado', 'Naranja oscuro'];
const ASPECT_NAMES = ['Libre', 'Original', '1:1', '4:5', '3:4', '2:3', '9:16', 'Cine 1:2.39'];
const ASPECT_NAMES_H = ['Libre', 'Original', '1:1', '5:4', '4:3', '3:2', '16:9', 'Cine 2.39:1'];
const BLEND_NAMES = ['Normal', 'Trama', 'Multiplicar', 'Superponer', 'Luz suave', 'Aclarar', 'Oscurecer', 'Diferencia'];
const TEXTURE_NAMES = ['Ninguna', 'Polvo', 'Rayones', 'Papel'];
const STAR_NAMES = ['4 puntas', '6 puntas', '8 puntas'], FLARE_NAMES = ['Azul', 'Cálido'], MOTION_NAMES = ['Zoom', 'Dirección', 'Giro'];
const LEAK_NAMES = ['Cálida', 'Roja', 'Ámbar', 'Magenta'], HAZE_NAMES = ['Humo blanco', 'Azul', 'Magenta', 'Ámbar'];
const REEL_ASPECT = 6;   // 9:16 vertical: el lienzo, con las guías de la zona segura de Reels
const MAX_DX = 4;

class Session {
  constructor(info, file) {
    Object.assign(this, info);
    this.file = file; this.name = file.name || 'foto.jpg';
    this.p = parse(info.params);
    this.defaults = parse(info.defaults);
    this.hasSubject = false; this.baseHasSubject = false; this.dxCount = 0; this.dxOrder = []; this.dxSrcs = []; this.dims = {};
  }
  text() { return text(this.p); }
  /** Lienzo 9:16: el recorte 9:16 vertical; la base y las capas se acomodan libres sobre negro (Android 2.8). */
  canvas() { return this.p.aspect === REEL_ASPECT && !this.p.aspectLandscape; }
  spaceSize() { return this.canvas() ? [CW, CH] : [this.pw, this.ph]; }
  hasDx() { return !!this.p.dxOn && this.dxSrcs.length > 0 && this.dxSrcs[0] >= 0; }
  dxDims() { return this.dims[this.dxSrcs[0]] || [this.pw, this.ph]; }
  /** ¿Los botones (y Sujeto) trabajan sobre la capa elegida? (Ajustes por foto) */
  onDxLayer() { return !!this.p.perPhoto && this.p.layerSel === 1 && this.hasDx(); }
  ownerDims() { return this.onDxLayer() ? this.dxDims() : [this.pw, this.ph]; }
  baseToSpace() {
    const [w, h] = this.spaceSize(), p = this.p;
    return this.canvas() ? place(p.cvCx, p.cvCy, p.cvScale > 0 ? p.cvScale : 1, p.cvAngle, this.pw, this.ph, w, h) : [1, 0, 0, 1, 0, 0];
  }
  /** La foto que se ajusta (píxeles de su máscara) → espacio de mezcla. */
  ownerToSpace() {
    if (!this.onDxLayer()) return this.baseToSpace();
    const [w, h] = this.spaceSize(), [bw, bh] = this.dxDims(), p = this.p;
    return place(p.dxCx, p.dxCy, p.dxScale, p.dxAngle, bw, bh, w, h);
  }
  dxMaskDims() { return this.canvas() ? [CW / 2, CH / 2] : [this.pw, this.ph]; }
  layerNum() { const i = this.dxOrder.indexOf(-1); return (i < 0 ? 0 : i) + 2; }
  geom() {
    if (this.canvas()) { this._gk = ''; this._g = this._c = [CW, CH, 1, 0, 0, 0, 1, 0]; return; }
    const t = this.text(); if (t !== this._gk) { this._gk = t; this._g = G.frameGeom(t, this.pw, this.ph); this._c = G.canvasGeom(t, this.pw, this.ph); } }
  frameSize() { this.geom(); return [this._g[0], this._g[1]]; }
  frameMatrix() { this.geom(); return fromJava(this._g, 2); }
  canvasMatrix() { this.geom(); return fromJava(this._c, 2); }
  rotatedSize() { return (this.p.rot90 & 1) ? [this.ph, this.pw] : [this.pw, this.ph]; }
  ratioFor(cw, ch) { return G.ratioFor(this.p.aspect, !!this.p.aspectLandscape, cw, ch); }
  fitCrop() { this.p = parse(G.fitCrop(this.text(), this.pw, this.ph)); }
  usesLocal() { const p = this.p; return ['exposure', 'contrast', 'saturation', 'temperature', 'blur'].some(k => p['subject.' + k] || p['background.' + k]); }
  usesFx() { const p = this.p; return p.glow > 0 || p.halation > 0 || p.stars > 0 || p.flare > 0 || p.motion > 0 || p.rgbSplit > 0 || p.leak > 0 || p.haze > 0; }
}

// la edición anterior (como LastEdit en Android): todo menos recorte, lienzo, sujeto/fondo y capas
const LAST_SKIP = /^(rot90|straighten|aspect|aspectLandscape|crop[LTRB]|dx.*|cv.*|perPhoto|layerSel|adjGlobal|adjBase|adjDx|subject\..*|background\..*)$/;
const LastEdit = {
  exists: () => !!store.get('rockr.lastEdit'),
  save(p) { const o = {}; for (const k in p) if (!LAST_SKIP.test(k)) o[k] = p[k]; store.set('rockr.lastEdit', JSON.stringify(o)); },
  apply(p) { try { const o = JSON.parse(store.get('rockr.lastEdit')); if (!o) return false; for (const k in o) if (!LAST_SKIP.test(k)) p[k] = o[k]; return true; } catch (e) { return false; } }
};

// ------------------------------------------------------------------ aplicación

const TABS = ['Looks', 'Luz', 'Color', 'Efectos', 'Recorte', 'Sujeto', 'Capas', 'FX'];
const RAIL_ORDER = [6, 0, 1, 2, 3, 4, 5, 7];   // Capas arriba de la columna (Android 2.8)
const LIGHT = [['exposure', 'Exposición'], ['contrast', 'Contraste'], ['highlights', 'Altas luces'], ['shadows', 'Sombras'], ['whites', 'Blancos'], ['blacks', 'Negros']];
const COLOR = [['temperature', 'Temperatura'], ['tint', 'Tinte'], ['vibrance', 'Vibrancia'], ['saturation', 'Saturación']];
const EFF_NAMES = ['Claridad', 'Nitidez', 'Enfoque', 'Ruido', 'Viñeta', 'Mate', 'Grano', 'Textura', 'Barras'];
const EFF_KEYS = ['clarity', 'sharpen', 'hpAmount', 'noise', 'vignette', 'matte', 'grainAmount', 'textureAmount', 'bars'];
const EFF_MIN = [-100, 0, 0, 0, -100, 0, 0, 0, 0];
const SUBJ = [['exposure', 'Exposición'], ['contrast', 'Contraste'], ['saturation', 'Saturación'], ['temperature', 'Temperatura'], ['blur', 'Desenfoque']];
const FX_NAMES = ['Glow', 'Halación', 'Destellos', 'Destello', 'Movimiento', 'RGB', 'Fugas', 'Neblina'];
const FX_KEYS = ['glow', 'halation', 'stars', 'flare', 'motion', 'rgbSplit', 'leak', 'haze'];

const ICONS = {
  brushAdd: '<path d="M4 20c2.5 0 4-1.5 4-3.5S6.5 13 5 15c-1 1.3-1 3-1 5Z"/><path d="m8 15 9-9a2 2 0 0 1 3 3l-9 9"/><path d="M17 17h5M19.5 14.5v5"/>',
  brushSub: '<path d="M4 20c2.5 0 4-1.5 4-3.5S6.5 13 5 15c-1 1.3-1 3-1 5Z"/><path d="m8 15 9-9a2 2 0 0 1 3 3l-9 9"/><path d="M17 17h5"/>',
  person: '<circle cx="12" cy="7.5" r="3.5"/><path d="M5 20c.8-4 3.6-6 7-6s6.2 2 7 6"/>',
  portrait: '<rect x="7" y="3.5" width="10" height="17" rx="1.5"/>',
  landscape: '<rect x="3.5" y="7" width="17" height="10" rx="1.5"/>',
  reset: '<path d="M4 12a8 8 0 1 0 2.3-5.7"/><path d="M4 4v4h4"/>',
  mask: '<circle cx="12" cy="12" r="8"/><path d="M12 4a8 8 0 0 1 0 16Z" fill="currentColor"/>',
  maskOff: '<circle cx="12" cy="12" r="8"/><path d="m5 5 14 14"/>'
};

class App {
  constructor() {
    this.session = null; this.tab = 0; this.subSel = new Array(8).fill(0); this.adjIdx = new Array(8).fill(0);
    this.editingSubject = true; this.fxPick = 0; this.vigPick = false;
    this.tapWaiting = false; this.detecting = false; this.tapThen = null; this.tapAuto = false;
    this.busy = false; this.pending = false; this.draftWanted = false; this.origWanted = false;
    this.homeMode = 0; this.panelOpen = true; this.call = call;
    this.view = new PhotoView($('#view'), this);
    this.wide = false;
    this.layout();
    addEventListener('resize', () => this.layout());
    this.bindHome(); this.bindEditor(); this.bindKeys();
  }

  layout() {
    const wide = PC_LAYOUT && innerWidth >= 900 && innerWidth >= innerHeight * 0.95;
    if (wide !== this.wide || this._laidOut !== true) {
      this.wide = wide; this._laidOut = true;
      document.body.classList.toggle('wide', wide);
      this.view.topAligned = !wide;
      this.panelEl = wide ? $('#sidePanel') : $('#panel');
      ($('#panel')).replaceChildren(); ($('#sidePanel')).replaceChildren();
      if (this.session) this.buildPanel();
    }
  }

  toast(msg) {
    const t = $('#toast'); t.textContent = msg; t.classList.add('on');
    clearTimeout(this._toastT); this._toastT = setTimeout(() => t.classList.remove('on'), 2600);
  }

  // ---------------------------------------------------------------- inicio

  bindHome() {
    document.querySelectorAll('.verNum').forEach(e => { e.textContent = VERSION; });
    document.querySelectorAll('#modeSeg button').forEach((b, i) => b.addEventListener('click', () => this.setHomeMode(i)));
    const pick = $('#homeFile');
    pick.addEventListener('change', () => { const f = [...pick.files]; pick.value = ''; this.filesChosen(f); });
    const drop = $('#drop');
    drop.addEventListener('dragover', e => { e.preventDefault(); drop.classList.add('over'); });
    drop.addEventListener('dragleave', () => drop.classList.remove('over'));
    drop.addEventListener('drop', e => { e.preventDefault(); drop.classList.remove('over'); this.filesChosen([...e.dataTransfer.files].filter(f => f.type.startsWith('image/'))); });
    $('#carResume').addEventListener('click', () => openCarousel(this, null));
    const lay = [...document.querySelectorAll('#carLayout button')];
    lay.forEach((b, i) => b.addEventListener('click', () => { lay.forEach(o => o.classList.toggle('on', o === b)); $('#carBlank').hidden = i !== 2; $('#drop').hidden = i === 2; }));
    const sl = $('#carSlides'); sl.addEventListener('input', () => { $('#carSlidesVal').textContent = sl.value; });
    $('#carBlank').addEventListener('click', () => openCarousel(this, []));
    this.setHomeMode(0);
  }

  setHomeMode(m) {
    this.homeMode = m;
    document.querySelectorAll('#modeSeg button').forEach((b, i) => b.classList.toggle('on', i === m));
    $('#homeFile').multiple = m === 1;
    $('#dropTitle').textContent = m === 1 ? 'Elige las fotos del carrusel' : 'Elige una foto';
    $('#dropNote').textContent = m === 1 ? 'Elígelas en el orden que quieres. Cada slide es 3:4 (1080 × 1440).'
      : 'De tu galería, la cámara o tus archivos. Tu foto se edita en tu equipo y no se sube a ningún lado.';
    $('#carPanel').hidden = m !== 1;
    const blank = m === 1 && document.querySelector('#carLayout button:nth-child(3)').classList.contains('on');
    $('#carBlank').hidden = !blank; $('#drop').hidden = blank;
    carouselSaved().then(has => { $('#carResume').hidden = !(m === 1 && has); });
  }

  filesChosen(files) {
    if (!files.length) return;
    if (this.homeMode === 1) { openCarousel(this, files); return; }
    this.openPhoto(files[0]);
  }

  showHome() {
    this.session = null;
    $('#editor').hidden = true; $('#carousel').hidden = true; $('#home').hidden = false;
    this.setHomeMode(this.homeMode);
  }

  async openPhoto(file) {
    $('#loadErr').hidden = true;
    this.busyNote('Abriendo la foto…');
    try {
      const screenLong = Math.max(screen.width, screen.height) * Math.min(3, devicePixelRatio || 1);
      const previewLong = Math.round(clamp(screenLong, 1440, 2048));
      const info = await call('open', { blob: file, previewLong });
      this.session = new Session(info, file);
    } catch (e) {
      this.busyNote(null);
      $('#loadErr').textContent = 'No pude abrir esa foto. Prueba con un JPG o una foto de tu galería.';
      $('#loadErr').hidden = false;
      return;
    }
    this.busyNote(null);
    this.subSel.fill(0); this.adjIdx.fill(0); this.editingSubject = true; this.thumbs = new Map();
    this.view.brushTool = false; this.view.compare = false; this.view.showMask = true; this.view.dxTool = DX_MOVE;
    this.view.maskCanvas = null; this.view.frame = this.view.processed = this.view.orig = null;
    this.view.showHint = !store.get('rockr.hintSeen');
    this.setFxPick(0); this.setVigPick(false); this.endTapWait();
    $('#home').hidden = true; $('#carousel').hidden = true; $('#editor').hidden = false;
    $('#cmpBtn').classList.remove('on');
    this.tab = -1; this.selectTab(0);
    this.view.resize(); this.view.resetZoom();
    this.updateUndo(true, false);
    this.requestRender(false);
  }

  busyNote(msg) { const b = $('#busy'); b.hidden = !msg; if (msg) $('#busyText').textContent = msg; }

  // ---------------------------------------------------------------- editor

  bindEditor() {
    $('#undoBtn').addEventListener('click', () => this.history('undo'));
    $('#redoBtn').addEventListener('click', () => this.history('redo'));
    $('#cmpBtn').addEventListener('click', () => this.toggleCompare());
    $('#moreBtn').addEventListener('click', () => this.showMenu());
    document.querySelectorAll('.saveBtn').forEach(b => b.addEventListener('click', () => this.save()));
    $('#openOther').addEventListener('click', () => this.confirmLeave(() => this.showHome()));
    $('#toCarousel').addEventListener('click', () => this.confirmLeave(() => { this.setHomeMode(1); this.showHome(); }));
    $('#lastEditTop').addEventListener('click', () => this.applyLastEdit());
    const rail = $('#rail'), grid = $('#toolGrid');
    RAIL_ORDER.forEach(i => {
      const t = TABS[i];
      for (const host of [rail, grid]) {
        const b = el('button', 'tool', t); b.dataset.tab = i;
        b.addEventListener('click', () => this.selectTab(i));
        host.appendChild(b);
      }
    });
    const save = el('button', 'tool save saveBtn', 'GUARDAR'); save.addEventListener('click', () => this.save()); rail.appendChild(save);
    $('#editFile').addEventListener('change', e => { const f = e.target.files[0]; e.target.value = ''; if (f) this.dxChosen(f, this.dxAdding); });
    addEventListener('beforeunload', e => { if (this.session && this.dirty) { e.preventDefault(); e.returnValue = ''; } });
  }

  bindKeys() {
    addEventListener('keydown', e => {
      if (!this.session || $('#editor').hidden || e.target.closest('input[type=text],textarea')) return;
      const k = e.key.toLowerCase(), mod = e.ctrlKey || e.metaKey;
      if (mod && k === 'z') { e.preventDefault(); this.history(e.shiftKey ? 'redo' : 'undo'); }
      else if (mod && k === 'y') { e.preventDefault(); this.history('redo'); }
      else if (mod && k === 's') { e.preventDefault(); this.save(); }
      else if (k === ' ' && !e.repeat && this.view.mode === MODE_FRAME) { e.preventDefault(); this.view.holdOriginal = true; this.wantOriginal(); this.view.draw(); }
    });
    addEventListener('keyup', e => { if (e.key === ' ' && this.view.holdOriginal) { this.view.holdOriginal = false; this.view.draw(); } });
  }

  confirmLeave(go) {
    if (!this.dirty) { go(); return; }
    this.dialog('¿Salir de esta foto?', 'Lo que no guardaste se pierde.', [['SALIR', true, go], ['SEGUIR EDITANDO', false, null]]);
  }

  dialog(title, msg, buttons) {
    const d = $('#dialog');
    $('#dlgTitle').textContent = title; $('#dlgText').textContent = msg;
    const box = $('#dlgButtons'); box.replaceChildren();
    for (const [label, primary, fn] of buttons) {
      const b = el('button', primary ? 'dbtn primary' : 'dbtn', label);
      b.addEventListener('click', () => { d.hidden = true; if (fn) fn(); });
      box.appendChild(b);
    }
    d.hidden = false;
  }

  showMenu() {
    this.dialog('Rockr Studio by @rockrphoto', 'Versión web ' + VERSION + '. Edición cinemática sobre JPG, con el mismo motor que la app de Android.', [
      ['Abrir otra foto', false, () => this.confirmLeave(() => this.showHome())],
      ['Restablecer todo', false, async () => {
        const s = this.session;
        for (let i = 0; i < 6 && s.dxCount > 0; i++) this.dxApply(await call('removeDx', { params: s.text() }));
        await call('clearAll'); s.hasSubject = false; s.baseHasSubject = false;
        s.p = Object.assign({}, s.defaults); s.p.aspectLandscape = s.pw > s.ph ? 1 : 0; s.dxSrcs = [];
        this.view.maskCanvas = null; this.committed(); this.buildPanel();
      }],
      ['Cerrar', true, null]
    ]);
  }

  toggleCompare() {
    if (this.view.mode !== MODE_FRAME) this.selectTab(0);
    this.view.compare = !this.view.compare;
    $('#cmpBtn').classList.toggle('on', this.view.compare);
    if (this.view.compare) this.wantOriginal();
    this.view.draw();
  }

  wantOriginal() { if (!this.view.orig || this._origKey !== this.geomKey()) { this.origWanted = true; this.requestRender(false); } }
  geomKey() {
    const s = this.session, p = s.p;
    if (s.canvas()) return ['cv', p.cvCx, p.cvCy, p.cvScale, p.cvAngle, p.dxOn, p.dxCx, p.dxCy, p.dxScale, p.dxAngle, p.dxOpacity, p.dxBlend, p.dxZ, p.dxMore, s.dxCount].join(':');
    return [p.rot90, p.straighten, p.cropL, p.cropT, p.cropR, p.cropB, p.aspect].join(':');
  }

  hintSeen() { store.set('rockr.hintSeen', '1'); }

  async history(which) {
    if (!this.session) return;
    const r = await call(which);
    this.session.p = parse(r.params);
    await this.refreshDx(); await this.refreshSubjects();
    this.updateUndo(r.canUndo, r.canRedo);
    this.refreshMask(); this.buildPanel(); this.requestRender(false);
  }

  updateUndo(u, r) { for (const b of document.querySelectorAll('.undoB')) b.disabled = !u; for (const b of document.querySelectorAll('.redoB')) b.disabled = !r; }

  /** Un cambio terminado: se guarda para deshacer y se vuelve a calcular. */
  async committed() {
    this.dirty = true;
    this.requestRender(false);
    const r = await call('pushUndo', { params: this.session.text() });
    this.updateUndo(r.canUndo, r.canRedo);
  }

  requestRender(draft) {
    if (!this.session) return;
    this.draftWanted = draft;
    if (this.busy) { this.pending = true; return; }
    this.busy = true;
    this.renderLoop();
  }

  async renderLoop() {
    while (true) {
      this.pending = false;
      const s = this.session; if (!s) break;
      const wantOrig = this.origWanted; this.origWanted = false;
      const gk = this.geomKey();
      try {
        const r = await call('render', { params: s.text(), draft: this.draftWanted, wantOrig });
        if (this.session !== s) { r.frame.close(); r.processed.close(); break; }
        const v = this.view;
        if (v.frame) v.frame.close(); if (v.processed) v.processed.close();
        v.frame = r.frame; v.processed = r.processed;
        if (r.orig) { if (v.orig) v.orig.close(); v.orig = r.orig; this._origKey = gk; }
        else if (this._origKey !== gk && (v.compare || v.holdOriginal)) this.origWanted = true;
        v.draw();
      } catch (e) { console.error(e); }
      if (!this.pending && !this.origWanted) break;
    }
    this.busy = false;
  }

  /** Máscara del sujeto en verde: con el pincel se ve exacta; si no, como se aplica (Suavizar y Borde). */
  async refreshMask() {
    const s = this.session;
    if (!s || !s.hasSubject) { this.view.setMaskBytes(null); return; }
    if (this._maskBusy) { this._maskAgain = true; return; }
    this._maskBusy = true;
    do {
      this._maskAgain = false;
      const b = await call('mask', { which: this.view.brushTool ? 2 : 0, params: s.text() });
      if (this.session === s) this.view.setMaskBytes(b.bytes, b.w, b.h, b.m);
    } while (this._maskAgain);
    this._maskBusy = false;
  }

  brush(which, start, list, add, op) {
    const s = this.session;
    if (start) { worker.postMessage({ id: 0, cmd: 'beginStroke', args: { which, params: s.text() } }); if (which === 0) { s.hasSubject = true; if (!s.onDxLayer()) s.baseHasSubject = true; } }
    worker.postMessage({ id: 0, cmd: 'dabs', args: { which, list, add, op } });
    if (which === 0) this.refreshMask();
    if (this.view.mode === MODE_DX || s.usesLocal() || s.p.dxInside || s.p.perPhoto) this.requestRender(true);
  }

  onBrush(start, end) { if (end) { this.committed(); if (this.view.mode === MODE_MASK) this.refreshMask(); } }
  onDxChanged(commit) { this.requestRender(!commit); if (commit) this.committed(); }
  onCropChanged(commit) { this.view.draw(); if (commit) this.committed(); }
  onAdjust(commit) {
    this.syncSliders();
    if (commit) this.committed(); else this.requestRender(true);
  }
  onPick(index) {
    if ([0, 1, 2, 3, 5, 7].includes(this.tab)) { this.selectSub(this.tab, index); return; }
    this.adjIdx[this.tab] = index; this.buildPanel();
  }

  selectTab(i) {
    if (i === this.tab && !this.wide) { this.setPanelOpen(!this.panelOpen); return; }
    this.tab = i;
    document.querySelectorAll('.tool[data-tab]').forEach(b => b.classList.toggle('on', +b.dataset.tab === i));
    if (this.fxPick) this.setFxPick(0);
    const mode = (i <= 3 || i === 7) ? MODE_FRAME : (i === 4 ? MODE_CROP : (i === 5 ? MODE_MASK : MODE_DX));
    if (mode !== MODE_FRAME && this.view.compare) { this.view.compare = false; $('#cmpBtn').classList.remove('on'); }
    this.view.setMode(mode);
    if (mode === MODE_MASK) this.refreshMask();
    this.buildPanel();
    this.setPanelOpen(true);
    this.requestRender(false);
    const s = this.session;
    if (i === 5 && !s.hasSubject && !this.detecting && !this.tapWaiting) { this.detect(null); this.tapAuto = true; }
    else if (i !== 5 && this.tapAuto && this.tapWaiting && !this.tapThen) this.endTapWait();
    if (i !== 5) this.tapAuto = false;
  }

  setPanelOpen(open) { this.panelOpen = open; $('#sheet').classList.toggle('closed', !open); }

  // ---------------------------------------------------------------- paneles

  buildPanel() {
    const s = this.session; if (!s) return;
    const host = this.panelEl; host.replaceChildren();
    this.adjList = []; this.sliders = []; this.subRow = null; this.view.vigEdit = null;
    if (this.vigPick && (this.tab !== 3 || this.subSel[3] !== 4)) this.setVigPick(false);
    const per = !!s.p.perPhoto && this.tab !== 6 && this.tab !== 4, who = s.onDxLayer() ? 'Foto ' + s.layerNum() : 'Base';
    if (this.wide) host.appendChild(el('div', 'ptitle', TABS[this.tab] + (per ? ' · ' + who.toUpperCase() : '')));
    if (per) host.appendChild(el('div', 'who', 'Ajustando: ' + who + ' · cámbiala en Capas'));
    document.querySelectorAll('.tool[data-tab="6"]').forEach(b => b.classList.toggle('mag', !!s.p.perPhoto));
    [this.buildLooks, this.buildLight, this.buildColor, this.buildEffects, this.buildCrop, this.buildSubject, this.buildDouble, this.buildFx][this.tab].call(this);
    this.view.setAdjusters(this.adjList.slice(), Math.min(this.adjIdx[this.tab], Math.max(0, this.adjList.length - 1)));
    this.syncSliders();
    $('#lastEditTop').hidden = !LastEdit.exists();
  }

  rebuild() { this.buildPanel(); }

  row(cls) { const r = el('div', 'row' + (cls ? ' ' + cls : '')); this.panelEl.appendChild(r); return r; }
  rowFit() { return this.row('fit'); }
  note(t) { const n = el('div', 'note', t); this.panelEl.appendChild(n); return n; }

  chip(row, label, on, magenta, fn, cls) {
    const b = el('button', 'chip' + (on ? (magenta ? ' onm' : ' on') : '') + (cls ? ' ' + cls : ''), label);
    if (fn) b.addEventListener('click', fn); else b.disabled = true;
    row.appendChild(b); return b;
  }

  iconChip(row, kind, on, magenta, fn, title) {
    const b = el('button', 'chip icon' + (on ? (magenta ? ' onm' : ' on') : '') + (kind === 'reset' ? ' reset' : ''));
    b.innerHTML = `<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">${ICONS[kind]}</svg>`;
    b.setAttribute('aria-label', title || kind); b.title = title || '';
    b.addEventListener('click', fn); row.appendChild(b); return b;
  }

  /** Ajuste que también se mueve deslizando sobre la foto. */
  adj(name, min, max, get, set) { this.adjList.push({ name, min, max, get, set }); return this.adjList.length - 1; }

  /** Deslizador con nombre y valor. opts: def, render (vuelve a calcular), commit, adjIndex, half, onCommit. */
  slider(row, name, min, max, get, set, opts = {}) {
    const def = opts.def ?? (min < 0 ? 0 : min);
    const w = el('div', 'ms' + (opts.half ? ' half' : '') + (opts.list ? ' list' : ''));
    const lab = el('button', 'msl', name); lab.type = 'button'; lab.title = 'Doble clic: regresar';
    const inp = el('input'); inp.type = 'range'; inp.min = min; inp.max = max; inp.step = opts.step || 1; inp.setAttribute('aria-label', name);
    const val = el('span', 'msv');
    const show = () => {
      const v = get(); inp.value = v;
      const a = (v - min) / (max - min) * 100, z = min < 0 ? (-min) / (max - min) * 100 : 0;
      inp.style.setProperty('--a', Math.min(a, z) + '%'); inp.style.setProperty('--b', Math.max(a, z) + '%');
      val.textContent = (min < 0 && v > 0 ? '+' : '') + Math.round(v);
    };
    const render = opts.render !== false;
    inp.addEventListener('input', () => {
      set(+inp.value); show();
      if (opts.adjIndex != null && opts.adjIndex >= 0) this.selectAdj(opts.adjIndex);
      if (opts.onChange) opts.onChange(+inp.value);
      else if (render) this.requestRender(true);
      this.view.draw();
    });
    inp.addEventListener('change', () => { set(+inp.value); if (opts.onCommit) opts.onCommit(+inp.value); else if (render) this.committed(); this.view.draw(); });
    lab.addEventListener('dblclick', () => { set(def); show(); if (opts.onCommit) opts.onCommit(def); else if (render) this.committed(); this.view.draw(); });
    lab.addEventListener('click', () => { if (opts.adjIndex != null && opts.adjIndex >= 0) { this.selectAdj(opts.adjIndex, true); } });
    w.append(lab, inp, val); row.appendChild(w);
    show();
    this.sliders.push({ show, adjIndex: opts.adjIndex, w });
    return w;
  }

  selectAdj(i, byClick) {
    if (this.adjIdx[this.tab] === i) return;
    this.adjIdx[this.tab] = i;
    if ([1, 2, 3, 5, 7].includes(this.tab)) { this.subSel[this.tab] = i; if (byClick || !this.wide) { this.buildPanel(); return; } }
    this.view.setAdjusters(this.adjList.slice(), i); this.syncSliders();
  }

  syncSliders() {
    const sel = this.adjIdx[this.tab];
    for (const s of this.sliders) { s.show(); s.w.classList.toggle('hl', this.wide && s.adjIndex === sel); }
    this.view.draw();
  }

  /** Botón de opción (looks, proporciones…). */
  sub(label, on, fn) {
    if (!this.subRow) this.subRow = this.row();
    return this.chip(this.subRow, label, on, true, fn);
  }

  selectSub(t, idx) {
    const p = this.session.p;
    if (t === 0 && p.look !== idx) { p.look = idx; if (idx > 0 && p.lookAmount < 1) p.lookAmount = 80; this.committed(); }
    this.subSel[t] = idx; this.adjIdx[t] = idx;
    if (t === 7) { if (this.fxPick === 1 && idx !== 3) this.setFxPick(0); if (this.fxPick === 2 && idx !== 4) this.setFxPick(0); }
    this.buildPanel();
  }

  // Looks ------------------------------------------------------------
  buildLooks() {
    const p = this.session.p;
    LOOK_NAMES.forEach((n, i) => this.sub(n, p.look === i, () => {
      if (p.look === i) return;
      p.look = i; if (i > 0 && p.lookAmount < 1) p.lookAmount = 80;
      this.adjIdx[0] = i; this.committed(); this.buildPanel();
    }));
    if (LastEdit.exists() && !this.wide) this.chip(this.subRow, '↺ Edición anterior', false, false, () => this.applyLastEdit());
    LOOK_NAMES.forEach((n, i) => this.adj(n, 0, 100, () => (p.look === i && i > 0 ? p.lookAmount : 0), v => { if (i === 0) return; p.look = i; p.lookAmount = v; }));
    this.adjIdx[0] = p.look; this.subSel[0] = p.look;
    if (p.look > 0) {
      if (this.wide) this.slider(this.row(), 'Intensidad', 0, 100, () => p.lookAmount, v => { p.lookAmount = v; }, { def: 80, adjIndex: p.look });
      if (p.look === 6) {
        const r = this.row();
        this.slider(r, 'Tono', -100, 100, () => p.orangeHue, v => { p.orangeHue = v; }, { half: true });
        this.slider(r, 'Amplitud', -100, 100, () => p.orangeWidth, v => { p.orangeWidth = v; }, { half: true });
      }
    }
    if (this.wide) this.note('Arrastra sobre la foto: ↕ cambia de look y ↔ su intensidad.');
  }

  applyLastEdit() {
    if (!this.session) return;
    if (LastEdit.apply(this.session.p)) { this.committed(); this.buildPanel(); this.toast('Apliqué la edición de tu última foto guardada'); }
  }

  // Luz y color -----------------------------------------------------
  sliderTab(list, after) {
    const p = this.session.p;
    const sel = Math.min(this.subSel[this.tab], list.length - 1);
    list.forEach(([k, n]) => this.adj(n, -100, 100, () => p[k], v => { p[k] = v; }));
    this.adjIdx[this.tab] = sel;
    if (this.wide) list.forEach(([k, n], i) => this.slider(this.row(), n, -100, 100, () => p[k], v => { p[k] = v; }, { adjIndex: i, list: true }));
    else this.slider(this.row(), list[sel][1], -100, 100, () => p[list[sel][0]], v => { p[list[sel][0]] = v; }, { adjIndex: sel });
    if (after) after();
  }

  buildLight() {
    const p = this.session.p;
    this.sliderTab(LIGHT, () => {
      const r = this.row();
      this.chip(r, '✦ AUTO', false, true, async () => {
        const t = await call('autoLight', { params: this.session.text() });
        this.session.p = parse(t); this.committed(); this.buildPanel(); this.toast('Luz ajustada automáticamente');
      }, 'auto');
      this.chip(r, 'Restablecer luz', false, false, () => { for (const [k] of LIGHT) p[k] = 0; this.committed(); this.buildPanel(); });
    });
  }

  buildColor() {
    const p = this.session.p;
    this.sliderTab(COLOR, () => {
      const r = this.row();
      this.chip(r, 'Restablecer color', false, false, () => { for (const [k] of COLOR) p[k] = 0; this.committed(); this.buildPanel(); });
    });
  }

  // Efectos ------------------------------------------------------------
  effGet(i) { const p = this.session.p; if (i === 7) return p.texture > 0 ? p.textureAmount : 0; return p[EFF_KEYS[i]]; }
  effSet(i, v) { const p = this.session.p; if (i === 8) p.bars = clamp(Math.round(v), 0, 2); else p[EFF_KEYS[i]] = v; }

  buildEffects() {
    const p = this.session.p;
    for (let i = 0; i < 9; i++) this.adj(EFF_NAMES[i], EFF_MIN[i], i === 8 ? 2 : 100, () => this.effGet(i), v => this.effSet(i, v));
    const sel = Math.min(this.subSel[3], 8);
    this.adjIdx[3] = sel;
    let last = null;
    if (this.wide) {
      for (let i = 0; i < 8; i++) this.slider(this.row(), EFF_NAMES[i], EFF_MIN[i], 100, () => this.effGet(i), v => this.effSet(i, v), { adjIndex: i, list: true });
    } else if (sel < 8) {
      this.slider(this.row(), EFF_NAMES[sel], EFF_MIN[sel], 100, () => this.effGet(sel), v => this.effSet(sel, v), { adjIndex: sel });
    }
    if (sel === 2) {
      const r = this.row();
      this.slider(r, 'Radio', 1, 10, () => p.hpRadius, v => { p.hpRadius = Math.round(v); }, { half: true, def: 3 });
      this.chip(r, 'Suave', !p.hpStrong, false, () => { p.hpStrong = 0; this.committed(); this.buildPanel(); });
      this.chip(r, 'Fuerte', !!p.hpStrong, false, () => { p.hpStrong = 1; this.committed(); this.buildPanel(); });
      this.iconChip(r, 'person', !!p.hpSubject, false, () => {
        p.hpSubject = p.hpSubject ? 0 : 1;
        if (p.hpSubject && !this.session.hasSubject) this.detect(() => { if (this.tab === 3) this.buildPanel(); }); else this.committed();
        this.buildPanel();
      }, 'Solo al sujeto');
      last = r;
    } else if (sel === 4) {
      const r = this.row();
      this.slider(r, 'Rango', 0, 100, () => p.vigSize, v => { p.vigSize = v; }, { half: true, def: 50 });
      this.slider(r, 'Suavidad', 0, 100, () => p.vigFeather, v => { p.vigFeather = v; }, { half: true, def: 50 });
      const r2 = this.row();
      this.chip(r2, this.vigPick ? (this.wide ? '✓ Haz clic en la foto' : '✓ Toca la foto') : 'Centro', this.vigPick, false, () => { this.setVigPick(!this.vigPick); this.buildPanel(); });
      this.chip(r2, 'Círculo', p.vigShape === 0, true, () => { p.vigShape = 0; this.committed(); this.buildPanel(); });
      this.chip(r2, 'Elipse', p.vigShape === 1, true, () => { p.vigShape = 1; this.committed(); this.buildPanel(); });
      this.chip(r2, 'Oscura', p.vignette <= 0, false, () => { p.vignette = p.vignette === 0 ? -50 : -Math.abs(p.vignette); this.committed(); this.buildPanel(); });
      this.chip(r2, 'Clara', p.vignette > 0, false, () => { p.vignette = p.vignette === 0 ? 50 : Math.abs(p.vignette); this.committed(); this.buildPanel(); });
      last = r2;
      this.view.vigEdit = this.vigEdit();
    } else if (sel === 6) {
      const r = this.row();
      this.slider(r, 'Tamaño', 0, 100, () => p.grainSize, v => { p.grainSize = v; }, { half: true, def: 30 });
      this.slider(r, 'Aspereza', 0, 100, () => p.grainRough, v => { p.grainRough = v; }, { half: true, def: 40 });
    } else if (sel === 7) {
      const r = this.row();
      TEXTURE_NAMES.forEach((n, i) => this.chip(r, n, p.texture === i, false, () => { p.texture = i; this.committed(); this.buildPanel(); }));
      last = r;
    }
    if (sel === 8 || this.wide) {
      const r = this.row();
      if (this.wide) r.appendChild(el('span', 'rlabel', 'Barras'));
      ['Sin barras', '2.39:1', '1.85:1'].forEach((n, i) => this.chip(r, n, p.bars === i, false, () => { p.bars = i; this.committed(); this.buildPanel(); }));
      if (!last || this.wide) last = r;
    }
    if (!last) last = this.row();
    this.iconChip(last, 'reset', false, false, () => {
      Object.assign(p, { clarity: 0, sharpen: 0, noise: 0, vignette: 0, matte: 0, grainAmount: 0, grainSize: 30, grainRough: 40, texture: 0, textureAmount: 50, bars: 0,
        vigCx: 0.5, vigCy: 0.5, vigSize: 50, vigRatio: 1, vigFeather: 50, vigShape: 1, vigAngle: 0, hpAmount: 0, hpRadius: 3, hpStrong: 0, hpSubject: 0 });
      this.setVigPick(false); this.committed(); this.buildPanel();
    }, 'Restablecer efectos');
    if (this.wide) this.note('Elige un efecto en la lista para ver sus opciones. La viñeta se mueve con sus puntos sobre la foto.');
  }

  setVigPick(on) {
    this.vigPick = on;
    const s = this.session;
    if (on) {
      if (this.fxPick) this.setFxPick(0);
      this.view.pointPick = {
        get: () => [s.p.vigCx, s.p.vigCy],
        set: (nx, ny, commit) => { s.p.vigCx = nx; s.p.vigCy = ny; if (commit) this.committed(); else this.requestRender(true); }
      };
    } else if (!this.fxPick && !this.tapWaiting) this.view.pointPick = null;
    this.view.draw();
  }

  vigEdit() {
    const s = this.session;
    const axes = (p, fw, fh) => { const a = 0.15 + 0.6 * clamp(p.vigSize / 100, 0, 1); if (p.vigShape === 0) { const r = a * Math.min(fw, fh); return [r / fw, r / fh]; } return [a, a * p.vigRatio]; };
    return {
      get: (fw, fh) => { const p = s.p, a = axes(p, fw, fh); return [p.vigCx, p.vigCy, a[0], a[1], p.vigShape === 0 ? 0 : p.vigAngle, p.vigShape]; },
      setAngle: (deg, commit) => { const p = s.p; if (p.vigShape === 0) return; p.vigAngle = deg; if (commit) { this.committed(); this.buildPanel(); } else this.requestRender(true); },
      setCenter: (nx, ny, commit) => { s.p.vigCx = nx; s.p.vigCy = ny; if (commit) this.committed(); else this.requestRender(true); },
      setAxis: (horizontal, semi, fw, fh, commit) => {
        const p = s.p, shortSide = Math.min(fw, fh), aNow = 0.15 + 0.6 * p.vigSize / 100;
        if (p.vigShape === 0) { const a = semi * (horizontal ? fw : fh) / shortSide; p.vigSize = clamp((a - 0.15) / 0.6 * 100, 0, 100); }
        else if (horizontal) p.vigSize = clamp((semi - 0.15) / 0.6 * 100, 0, 100);
        else p.vigRatio = clamp(semi / Math.max(0.05, aNow), 0.25, 4);
        if (commit) { this.committed(); this.buildPanel(); } else this.requestRender(true);
      }
    };
  }

  // Recorte ------------------------------------------------------------
  buildCrop() {
    const s = this.session, p = s.p;
    if (s.canvas()) { this.buildCanvasCrop(); return; }
    const a = this.adj('Enderezar', -45, 45, () => p.straighten, v => { p.straighten = v; });
    this.slider(this.row(), 'Enderezar', -45, 45, () => p.straighten, v => { p.straighten = v; }, { adjIndex: a, render: false, onChange: () => this.view.draw(), onCommit: () => this.committed() });
    const r = this.row();
    this.iconChip(r, 'portrait', !p.aspectLandscape, false, () => this.setAspect(p.aspect, false), 'Vertical');
    this.iconChip(r, 'landscape', !!p.aspectLandscape, false, () => this.setAspect(p.aspect, true), 'Horizontal');
    this.chip(r, '90°', false, false, () => { p.rot90 = (p.rot90 + 1) & 3; s.fitCrop(); this.committed(); this.view.draw(); });
    this.iconChip(r, 'reset', false, false, () => {
      Object.assign(p, { rot90: 0, straighten: 0, aspect: 0, aspectLandscape: s.pw > s.ph ? 1 : 0, cropL: 0, cropT: 0, cropR: 1, cropB: 1 });
      this.committed(); this.buildPanel();
    }, 'Restablecer recorte');
    const pr = this.rowFit();
    ASPECT_NAMES.forEach((_, i) => {
      let n = (p.aspectLandscape ? ASPECT_NAMES_H : ASPECT_NAMES)[i];
      if (i === 1) n = 'Orig.'; else if (n.startsWith('Cine')) n = 'Cine';
      this.chip(pr, n, p.aspect === i, true, () => this.setAspect(i, !!p.aspectLandscape));
    });
    if (this.wide) this.note('Arrastra las esquinas o los lados del recuadro; arrastra adentro para moverlo.');
  }

  /** Cambia la proporción; al entrar o salir del lienzo 9:16 la vista se acomoda de nuevo (Android 2.8). */
  async setAspect(idx, landscape) {
    const s = this.session, p = s.p, was = s.canvas();
    p.aspect = idx; p.aspectLandscape = landscape ? 1 : 0;
    s.fitCrop();
    if (s.canvas()) this.dxApply(await call('canvasFit', { params: s.text() }));
    if (was !== s.canvas()) {
      const m = this.view.mode; this.view.mode = -1; this.view.setMode(m); this.view.resetZoom();
      this.toast(s.canvas() ? 'Lienzo 9:16: acomoda las fotos en Capas' : 'Recorte normal');
    }
    this.committed(); this.refreshMask(); this.view.draw(); this.buildPanel();
  }

  /** Recorte con el lienzo 9:16: solo la proporción (las fotos se acomodan en Capas). */
  buildCanvasCrop() {
    const p = this.session.p;
    const r = this.row();
    const port = this.iconChip(r, 'portrait', true, false, () => { }, 'Vertical'); port.disabled = true;
    this.iconChip(r, 'landscape', false, false, () => this.setAspect(p.aspect, true), 'Horizontal');
    this.chip(r, 'Acomodar en Capas', false, false, () => this.selectTab(6));
    const pr = this.rowFit();
    ASPECT_NAMES.forEach((_, i) => {
      let n = ASPECT_NAMES[i];
      if (i === 1) n = 'Orig.'; else if (n.startsWith('Cine')) n = 'Cine';
      this.chip(pr, n, p.aspect === i, true, () => this.setAspect(i, false));
    });
    this.note('Lienzo 9:16 con fondo negro: la base y las fotos encima se acomodan libres en Capas. Se guarda a 2160 × 3840.');
  }

  // Sujeto y fondo ---------------------------------------------------
  buildSubject() {
    const s = this.session, p = s.p, v = this.view;
    if (!s.hasSubject) {
      const r = this.row();
      this.chip(r, this.detecting ? 'Buscando al músico…' : (this.tapWaiting ? (this.wide ? '✓ Haz clic en el músico' : '✓ Toca al músico') : (this.wide ? 'Señalar al músico' : 'Tocar al músico')), true, false, () => this.detect(null));
      this.chip(r, 'Pintarlo a mano', false, false, async () => {
        await call('newSubject', { params: s.text() }); s.hasSubject = true; if (!s.onDxLayer()) s.baseHasSubject = true;
        v.brushTool = true; v.brushAdd = true; this.endTapWait(); this.refreshMask(); this.buildPanel();
      });
      if (this.wide) this.note('La IA recorta al músico con todo e instrumento, en tu equipo y sin internet. Puede tardar unos segundos.');
      return;
    }
    const L = this.editingSubject ? 'subject.' : 'background.';
    SUBJ.forEach(([k, n], i) => this.adj(n, i === 4 ? 0 : -100, 100, () => p[(this.editingSubject ? 'subject.' : 'background.') + k], val => { p[(this.editingSubject ? 'subject.' : 'background.') + k] = val; }));
    const sel = Math.min(this.subSel[5], 4);
    this.adjIdx[5] = sel;
    const maskOpts = (key) => ({ onChange: val => { p[key] = val; this.requestRender(true); }, onCommit: val => { p[key] = val; this.committed(); this.refreshMask(); } });
    this.slider(this.row(), 'Suavizar', 0, 100, () => p.subFeather, val => { p.subFeather = val; }, maskOpts('subFeather'));
    this.slider(this.row(), 'Borde', -100, 100, () => p.subEdge, val => { p.subEdge = val; }, maskOpts('subEdge'));
    if (this.wide) SUBJ.forEach(([k, n], i) => this.slider(this.row(), n, i === 4 ? 0 : -100, 100, () => p[L + k], val => { p[L + k] = val; }, { adjIndex: i, list: true }));
    else this.slider(this.row(), SUBJ[sel][1], sel === 4 ? 0 : -100, 100, () => p[L + SUBJ[sel][0]], val => { p[L + SUBJ[sel][0]] = val; }, { adjIndex: sel });
    const r2 = this.row();
    this.chip(r2, 'Sujeto', this.editingSubject, true, () => { this.editingSubject = true; this.buildPanel(); });
    this.chip(r2, 'Fondo', !this.editingSubject, true, () => { this.editingSubject = false; this.buildPanel(); });
    this.iconChip(r2, 'brushAdd', v.brushTool && v.brushAdd, false, () => {
      if (v.brushTool && v.brushAdd) v.brushTool = false; else { v.brushTool = true; v.brushAdd = true; v.showMask = true; }
      this.refreshMask(); this.buildPanel();
    }, 'Pincel: agregar al sujeto');
    this.iconChip(r2, 'brushSub', v.brushTool && !v.brushAdd, false, () => {
      if (v.brushTool && !v.brushAdd) v.brushTool = false; else { v.brushTool = true; v.brushAdd = false; v.showMask = true; }
      this.refreshMask(); this.buildPanel();
    }, 'Pincel: quitar del sujeto');
    this.iconChip(r2, v.showMask ? 'mask' : 'maskOff', v.showMask, false, () => { v.showMask = !v.showMask; v.draw(); this.buildPanel(); }, 'Mostrar el verde');
    if (v.brushTool) {
      const rb = this.row();
      this.slider(rb, 'Tamaño', 8, 120, () => v.brushRadius, val => { v.brushRadius = val; }, { half: true, render: false, def: 36 });
      this.slider(rb, 'Opacidad', 5, 100, () => v.brushOpacity, val => { v.brushOpacity = val; }, { half: true, render: false, def: 100 });
    }
    const r3 = this.row();
    this.chip(r3, 'Invertir', false, false, async () => { await call('invertSubject', { params: s.text() }); this.refreshMask(); this.committed(); });
    this.chip(r3, this.detecting ? 'Buscando…' : (this.tapWaiting ? (this.wide ? '✓ Haz clic en el músico' : '✓ Toca al músico') : (this.wide ? 'Señalar al músico' : 'Tocar al músico')), this.tapWaiting, false,
      () => { if (this.tapWaiting) { this.endTapWait(); this.buildPanel(); } else this.detect(null); });
    if (this.wide) this.note(v.brushTool ? 'Pinta sobre la foto; la rueda acerca. Toca otra vez el pincel para dejar de pintar.' : 'Elige Sujeto o Fondo y mueve sus ajustes.');
  }

  /** Espera un toque sobre el músico; forBase = el sujeto de la base (para «Dentro del sujeto» en Capas). */
  detect(then, forBase = false) {
    if (this.detecting) return;
    this.tapThen = then; this.tapWaiting = true; this.tapForBase = forBase;
    if (this.fxPick) this.setFxPick(0);
    if (this.vigPick) this.setVigPick(false);
    this.view.tapAnyMode = true;
    this.view.pointPick = { get: () => null, set: (nx, ny, commit) => { if (!commit || !this.tapWaiting) return; const src = this.tapToOwner(nx, ny, this.tapForBase); this.runTapDetect(src[0], src[1], this.tapForBase); } };
    this.toast(this.wide ? 'Haz clic sobre el músico en la foto' : 'Toca al músico en la foto');
    if (this.tab === 5) this.buildPanel();
    this.view.draw();
  }

  endTapWait() {
    this.tapWaiting = false; this.view.tapAnyMode = false;
    if (!this.fxPick && !this.vigPick) this.view.pointPick = null;
    this.view.draw();
  }

  /** Un toque (0..1 de lo que se ve) → 0..1 del espacio de mezcla (la foto base, o el lienzo 9:16). */
  tapToSource(nx, ny) {
    const s = this.session, [sw, sh] = s.spaceSize();
    if (this.view.mode !== MODE_FRAME || s.canvas()) return [nx, ny];
    const [fw, fh] = s.frameSize(), m = s.frameMatrix();
    const d = m[0] * m[3] - m[1] * m[2], fx = nx * fw - m[4], fy = ny * fh - m[5];
    const sx = (m[3] * fx - m[2] * fy) / d, sy = (-m[1] * fx + m[0] * fy) / d;
    return [clamp(sx / sw, 0, 1), clamp(sy / sh, 0, 1)];
  }

  /** Un toque → 0..1 de la foto que se ajusta (o de la base), para la IA del sujeto (contentToOwnerNorm en Android). */
  tapToOwner(nx, ny, forBase) {
    const s = this.session, [sw, sh] = s.spaceSize(), q = this.tapToSource(nx, ny);
    const onDx = !forBase && s.onDxLayer();
    const m = onDx ? s.ownerToSpace() : s.baseToSpace(), [ow, oh] = onDx ? s.dxDims() : [s.pw, s.ph];
    const o = ap(inv(m), q[0] * sw, q[1] * sh);
    return [clamp(o[0] / ow, 0, 1), clamp(o[1] / oh, 0, 1)];
  }

  async runTapDetect(tx, ty, forBase) {
    const then = this.tapThen, s = this.session;
    this.endTapWait();
    this.detecting = true;
    if (this.tab === 5) this.buildPanel();
    this.toast('Buscando al músico…');
    this.busyNote('Buscando al músico… La primera vez baja la IA (6 MB) y puede tardar unos segundos.');
    let r;
    try { r = await call('detectTap', { tx, ty, forBase: !!forBase, params: s.text() }); } catch (e) { r = { ok: false, why: e.message }; }
    this.busyNote(null);
    this.detecting = false;
    if (s !== this.session) return;
    if (!r.ok) { this.toast('No pude seleccionarlo (' + r.why + '). Toca otra vez sobre el músico'); this.detect(then, forBase); return; }
    if (forBase || !s.onDxLayer()) s.baseHasSubject = true;
    if (!forBase || !s.onDxLayer()) s.hasSubject = true;
    this.toast('Músico seleccionado');
    this.view.showMask = true;
    this.refreshMask(); this.committed();
    if (this.tab === 5 || this.tab === 6) this.buildPanel();
    if (then) then();
  }

  // FX ------------------------------------------------------------
  setFxPick(which) {
    this.fxPick = which;
    const s = this.session;
    if (!which) { if (!this.vigPick && !this.tapWaiting) this.view.pointPick = null; this.view.draw(); return; }
    this.view.pointPick = {
      get: () => {
        const p = s.p;
        if (this.fxPick === 1) return [p.flareX, p.flareY];
        const m = s.frameMatrix(), [fw, fh] = s.frameSize(), [sw, sh] = s.spaceSize(), sx = p.motionCx * sw, sy = p.motionCy * sh;
        return [(m[0] * sx + m[2] * sy + m[4]) / fw, (m[1] * sx + m[3] * sy + m[5]) / fh];
      },
      set: (nx, ny, commit) => {
        const p = s.p;
        if (this.fxPick === 1) { p.flareX = nx; p.flareY = ny; }
        else { const src = this.tapToSource(nx, ny); p.motionCx = src[0]; p.motionCy = src[1]; }
        if (commit) this.committed(); else this.requestRender(true);
      }
    };
    this.view.draw();
  }

  fxProtected(sel) { const p = this.session.p; return sel === 4 ? !!p.motionSubject : (p.fxProtect & (1 << sel)) !== 0; }

  protectChip(row, sel) {
    const p = this.session.p, on = this.fxProtected(sel);
    this.chip(row, on ? '✓ Sujeto sin FX' : 'Sujeto sin FX', on, true, () => {
      if (sel === 4) p.motionSubject = on ? 0 : 1; else p.fxProtect ^= (1 << sel);
      if (!on && !this.session.hasSubject) this.detect(() => { if (this.tab === 7) this.buildPanel(); }); else this.committed();
      this.buildPanel();
    });
  }

  buildFx() {
    const p = this.session.p;
    FX_KEYS.forEach((k, i) => this.adj(FX_NAMES[i], 0, 100, () => p[k], v => { p[k] = v; }));
    const sel = Math.min(this.subSel[7], 7);
    this.adjIdx[7] = sel;
    if (this.wide) FX_KEYS.forEach((k, i) => this.slider(this.row(), (p[k] > 0 ? '● ' : '') + FX_NAMES[i], 0, 100, () => p[k], v => { p[k] = v; }, { adjIndex: i, list: true }));
    else this.slider(this.row(), FX_NAMES[sel], 0, 100, () => p[FX_KEYS[sel]], v => { p[FX_KEYS[sel]] = v; }, { adjIndex: sel });
    if (this.wide) this.panelEl.appendChild(el('div', 'ptitle small', 'Opciones de ' + FX_NAMES[sel]));
    const r2 = this.row();
    let r3 = null;
    this.protectChip(r2, sel);
    const opt = (names, key) => names.forEach((n, i) => this.chip(r2, n, p[key] === i, false, () => { p[key] = i; this.committed(); this.buildPanel(); }));
    if (sel === 0) {
      const k = p.glowSize < 35 ? 0 : (p.glowSize < 70 ? 1 : 2);
      [['Glow chico', 20], ['Glow medio', 50], ['Glow grande', 85]].forEach(([n, v], i) => this.chip(r2, n, k === i, false, () => { p.glowSize = v; this.committed(); this.buildPanel(); }));
    } else if (sel === 2) {
      opt(STAR_NAMES, 'starPoints');
      r3 = this.row();
      this.slider(r3, 'Largo de los rayos', 0, 100, () => p.starLength, v => { p.starLength = v; }, { def: 50 });
    } else if (sel === 3) {
      opt(FLARE_NAMES, 'flareColor');
      this.chip(r2, this.fxPick === 1 ? (this.wide ? '✓ Haz clic en la foto' : '✓ Toca la foto') : '◎ Colocar', this.fxPick === 1, true, () => {
        if (this.fxPick !== 1 && p.flare === 0) { p.flare = 60; this.committed(); }
        this.setFxPick(this.fxPick === 1 ? 0 : 1); this.buildPanel();
      });
    } else if (sel === 4) {
      MOTION_NAMES.forEach((n, i) => this.chip(r2, n, p.motionType === i, false, () => { p.motionType = i; if (i === 1 && this.fxPick === 2) this.setFxPick(0); this.committed(); this.buildPanel(); }));
      r3 = this.row();
      if (p.motionType === 1) this.slider(r3, 'Ángulo', -90, 90, () => p.motionAngle, v => { p.motionAngle = v; });
      else this.chip(r3, this.fxPick === 2 ? (this.wide ? '✓ Haz clic en la foto' : '✓ Toca la foto') : '◎ Centro', this.fxPick === 2, true, () => { this.setFxPick(this.fxPick === 2 ? 0 : 2); this.buildPanel(); });
    } else if (sel === 6) opt(LEAK_NAMES, 'leakStyle');
    else if (sel === 7) opt(HAZE_NAMES, 'hazeColor');
    this.iconChip(r3 || r2, 'reset', false, false, () => {
      Object.assign(p, { glow: 0, glowSize: 50, halation: 0, stars: 0, starLength: 50, starPoints: 1, flare: 0, flareX: 0.5, flareY: 0.3, flareColor: 0,
        motion: 0, motionType: 0, motionAngle: 0, motionCx: 0.5, motionCy: 0.5, motionSubject: 0, fxProtect: 0, rgbSplit: 0, leak: 0, leakStyle: 0, haze: 0, hazeColor: 0 });
      this.setFxPick(0); this.committed(); this.buildPanel();
    }, 'Quitar FX');
  }

  // Capas (como Android 2.8): la base y hasta 4 fotos encima; Ajustes por foto; en el lienzo 9:16 también se acomoda la base -------------

  dxApply(st) {
    const s = this.session; if (!s || !st) return;
    s.p = parse(st.params); s.dxOrder = st.order; s.dxCount = st.count;
    if (st.srcs) s.dxSrcs = st.srcs;
    if (st.dims) s.dims = st.dims;
  }

  async refreshDx() { const s = this.session; if (!s) return; this.dxApply(await call('dxInfo', { params: s.text() })); }

  /** ¿Hay sujeto en la foto que se ajusta y en la base? */
  async refreshSubjects() {
    const s = this.session; if (!s) return;
    s.hasSubject = await call('hasSubject', { params: s.text() });
    s.baseHasSubject = await call('hasSubject', { params: s.text(), ofBase: true });
  }

  /** Cambio de capa o de Ajustes por foto: los ajustes de arriba pasan a ser los de la foto elegida. */
  async layerChanged(st) {
    this.dxApply(st); this.view.dxTool = DX_MOVE;
    await this.refreshSubjects();
    this.view.maskCanvas = null; this.refreshMask();
    this.committed(); this.buildPanel();
  }

  thumb(src, label, on, fn, cls) {
    const b = el('button', 'dxThumb' + (on ? ' on' : '') + (cls ? ' ' + cls : '')); b.type = 'button';
    const c = document.createElement('canvas'); c.width = 64; c.height = 64; b.appendChild(c); b.appendChild(el('span', null, label));
    if (fn) b.addEventListener('click', fn); else b.disabled = true;
    const draw = bmp => { const x = c.getContext('2d'), k = Math.max(64 / bmp.width, 64 / bmp.height); x.drawImage(bmp, (64 - bmp.width * k) / 2, (64 - bmp.height * k) / 2, bmp.width * k, bmp.height * k); };
    this.thumbs = this.thumbs || new Map();
    const have = this.thumbs.get(src);
    if (have) draw(have); else call('dxThumb', { src }).then(bmp => { if (bmp) { this.thumbs.set(src, bmp); draw(bmp); } }).catch(() => { });
    return b;
  }

  buildDouble() {
    const s = this.session, p = s.p, v = this.view;
    const canvas = s.canvas(), hasDx = s.hasDx();
    // Ajustes por foto: encendido, los botones ajustan solo la foto elegida; apagado, ajustan todas
    const sw = this.row();
    this.chip(sw, p.perPhoto ? '● Ajustes por foto: encendido' : '○ Ajustes por foto: apagado', !!p.perPhoto, true, async () => {
      const on = !p.perPhoto;
      await this.layerChanged(await call('setPerPhoto', { params: s.text(), on }));
      this.toast(on ? 'Los ajustes van solo a la foto elegida' : 'Los ajustes van a todas las fotos');
    });
    // capas: la base y las fotos encima, de abajo hacia arriba; la elegida es la que se edita
    const baseSel = !p.layerSel || !hasDx;
    const lr = this.row('layers');
    lr.appendChild(this.thumb(0, 'Base', baseSel && (canvas || !!p.perPhoto), async () => {
      await this.layerChanged(await call('selectLayer', { params: s.text(), idx: -2 }));
    }, 'base'));
    const order = hasDx ? (s.dxOrder || [-1]) : [], srcs = s.dxSrcs || [];
    order.forEach((idx, i) => {
      const src = idx < 0 ? srcs[0] : srcs[idx + 1];
      lr.appendChild(this.thumb(src, 'Foto ' + (i + 2), idx < 0 && !baseSel, async () => {
        await this.layerChanged(await call('selectLayer', { params: s.text(), idx }));
      }));
    });
    if (s.dxCount < MAX_DX) { const a = el('button', 'dxThumb add', '+\nFoto'); a.type = 'button'; a.addEventListener('click', () => this.pickDx(true)); lr.appendChild(a); }
    if (!baseSel) {
      if (order.length > 1) {
        this.chip(lr, '↓', false, false, async () => { const st = await call('moveDx', { params: s.text(), dir: -1 }); if (st.params !== s.text()) { this.dxApply(st); this.committed(); this.buildPanel(); } });
        this.chip(lr, '↑', false, false, async () => { const st = await call('moveDx', { params: s.text(), dir: 1 }); if (st.params !== s.text()) { this.dxApply(st); this.committed(); this.buildPanel(); } });
      }
      this.chip(lr, '✕', false, false, async () => { await this.layerChanged(await call('removeDx', { params: s.text() })); });
    }
    if (p.perPhoto) this.panelEl.appendChild(el('div', 'who', 'Ajustando: ' + (baseSel ? 'Base' : 'Foto ' + s.layerNum()) + ' · Looks, Luz, Color, Efectos, Sujeto y FX'));
    if (baseSel) {
      if (canvas) {
        const r = this.row();
        const fit = fill => async () => { this.dxApply(await call('fitBase', { params: s.text(), fill })); this.committed(); this.buildPanel(); };
        this.chip(r, 'Llenar', false, false, fit(true));
        this.chip(r, 'Ajustar', false, false, fit(false));
        this.chip(r, 'Girar 90°', false, false, () => { const q = s.p; let a = Math.round(q.cvAngle / 90) * 90 + 90; if (a >= 360) a -= 360; q.cvAngle = a; this.committed(); this.view.draw(); });
        this.note(this.wide ? 'Arrastra la base para moverla; las esquinas cambian su tamaño. El fondo es negro.'
          : 'Arrastra la base para moverla; las esquinas o dos dedos cambian su tamaño y giro. El fondo es negro.');
      } else {
        this.note(hasDx ? 'La base sigue el recorte. Elige una foto de arriba para acomodarla.'
          : 'Toca + Foto para agregar fotos encima (doble exposición). En 9:16 vertical también acomodas la base.');
      }
      return;
    }
    const a = this.adj('Opacidad', 0, 100, () => p.dxOpacity, val => { p.dxOpacity = val; });
    this.adjIdx[6] = 0;
    this.slider(this.row(), 'Opacidad', 0, 100, () => p.dxOpacity, val => { p.dxOpacity = val; }, { adjIndex: a, def: 70 });
    const r2 = this.row();
    this.chip(r2, 'Mover', v.dxTool === DX_MOVE, true, () => { v.dxTool = DX_MOVE; this.buildPanel(); });
    this.iconChip(r2, 'brushAdd', v.dxTool === DX_RESTORE, false, () => { v.dxTool = DX_RESTORE; this.buildPanel(); }, 'Recuperar');
    this.iconChip(r2, 'brushSub', v.dxTool === DX_ERASE, false, () => { v.dxTool = DX_ERASE; this.buildPanel(); }, 'Borrar');
    this.iconChip(r2, 'person', !!p.dxInside, false, () => {
      p.dxInside = p.dxInside ? 0 : 1;
      if (p.dxInside && !s.baseHasSubject) this.detect(null, true); else this.committed();
      this.buildPanel();
    }, 'Dentro del sujeto');
    const r3 = this.row();
    if (v.dxTool !== DX_MOVE) this.slider(r3, 'Pincel', 8, 120, () => v.brushRadius, val => { v.brushRadius = val; }, { half: true, render: false, def: 36 });
    if (this.wide && v.dxTool === DX_MOVE) {
      this.slider(r3, 'Tamaño', 5, 400, () => Math.round(p.dxScale * 100), val => { p.dxScale = val / 100; }, { half: true, def: 100 });
      this.slider(r3, 'Giro', -180, 180, () => Math.round(p.dxAngle), val => { p.dxAngle = val; }, { half: true });
    }
    this.chip(this.wide ? this.row() : r3, 'Cambiar', false, false, () => this.pickDx(false));
    for (let row = 0; row < 2; row++) {
      const fr = this.rowFit();
      for (let i = row * 4; i < row * 4 + 4; i++) this.chip(fr, BLEND_NAMES[i], p.dxBlend === i, true, () => { p.dxBlend = i; this.committed(); this.buildPanel(); });
    }
    if (this.wide) this.note(v.dxTool === DX_MOVE ? 'Arrastra la foto elegida para moverla; las esquinas (o los deslizadores) cambian su tamaño y giro.' : 'Pinta sobre la foto para borrar o recuperar partes de la foto elegida.');
  }

  /** Vuelve a armar Capas. */
  async buildPanelDx() { if (this.tab === 6) this.buildPanel(); }

  pickDx(add) {
    if (add && this.session && this.session.dxCount >= MAX_DX) { this.toast('Ya tienes 4 fotos encima de la base'); return; }
    this.dxAdding = add; $('#editFile').click();
  }

  async dxChosen(file, add = this.dxAdding) {
    const s = this.session;
    this.busyNote('Abriendo la foto…');
    try {
      await this.layerChanged(await call('setDx', { blob: file, add: !!add, params: s.text() }));
    } catch (e) { this.toast('No pude abrir esa foto.'); }
    this.busyNote(null);
  }

  // ---------------------------------------------------------------- guardar

  async save() {
    const s = this.session; if (!s || this.saving) return;
    this.saving = true;
    const d = $('#saveDlg');
    $('#saveTitle').textContent = 'Guardando copia'; $('#saveStatus').textContent = 'Preparando…';
    $('#saveBar').style.width = '0%'; $('#saveDone').hidden = true; $('#saveBarBox').hidden = false; $('#saveClose').hidden = true;
    d.hidden = false;
    try {
      const r = await call('exportJpg', { params: s.text() }, [], (pct, what) => { $('#saveBar').style.width = pct + '%'; $('#saveStatus').textContent = what + '…'; });
      const blob = await withExif(s.file, r.blob);
      const name = s.name.replace(/\.[^.]+$/, '').replace(/[\\/:*?"<>|]/g, '_') + '_rockr.jpg';
      LastEdit.save(s.p);
      if (this.resultUrl) URL.revokeObjectURL(this.resultUrl);
      this.resultUrl = URL.createObjectURL(blob); this.resultBlob = blob; this.resultName = name;
      $('#saveTitle').textContent = 'Copia lista';
      $('#saveStatus').textContent = `${name} · ${r.w} × ${r.h} px` + (r.reduced ? ' · reducida a 16 MP por el límite del navegador' : '');
      $('#saveImg').src = this.resultUrl;
      const dl = $('#saveDownload'); dl.href = this.resultUrl; dl.download = name;
      const file = new File([blob], name, { type: 'image/jpeg' });
      const canShare = navigator.canShare && navigator.canShare({ files: [file] });
      $('#saveShare').hidden = !canShare; this.shareFile = file;
      $('#saveBarBox').hidden = true; $('#saveDone').hidden = false; $('#saveClose').hidden = false;
      $('#saveHint').hidden = !/iPhone|iPad|iPod/.test(navigator.userAgent);
      this.dirty = false;
      $('#lastEditTop').hidden = false;
    } catch (e) {
      $('#saveTitle').textContent = 'No se pudo guardar';
      $('#saveStatus').textContent = (e.message || 'Algo falló al guardar.') + ' Cierra otras pestañas e inténtalo de nuevo.';
      $('#saveClose').hidden = false;
    }
    this.saving = false;
  }
}

export const app = new App();
$('#saveShare').addEventListener('click', async () => { try { await navigator.share({ files: [app.shareFile], title: app.resultName }); } catch (e) { } });
$('#saveClose').addEventListener('click', () => { $('#saveDlg').hidden = true; });
$('#closeSaveX').addEventListener('click', () => { $('#saveDlg').hidden = true; });
document.querySelectorAll('.igLink').forEach(a => a.href = 'https://www.instagram.com/rockrphoto/');
if ('serviceWorker' in navigator && location.protocol === 'https:') navigator.serviceWorker.register('./sw.js').catch(() => { });
