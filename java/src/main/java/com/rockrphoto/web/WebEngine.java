package com.rockrphoto.web;

import com.rockrphoto.rockrstudio.core.AiSeg;
import com.rockrphoto.rockrstudio.core.Aux;
import com.rockrphoto.rockrstudio.core.Engine;
import com.rockrphoto.rockrstudio.core.Fx;
import com.rockrphoto.rockrstudio.core.Geometry;
import com.rockrphoto.rockrstudio.core.Mask;
import com.rockrphoto.rockrstudio.core.Params;
import com.rockrphoto.rockrstudio.core.Pipeline;
import com.rockrphoto.rockrstudio.core.SegNet;
import com.rockrphoto.rockrstudio.core.Segmenter;
import com.rockrphoto.rockrstudio.core.Sharp;

import org.teavm.jso.JSByRef;
import org.teavm.jso.JSExport;

import java.io.ByteArrayInputStream;
import java.util.ArrayList;

/**
 * Puente entre la página web y el motor de Rockr Studio (el mismo código Java de la app de Android).
 * Corre dentro de un Web Worker. Guarda el estado de la foto abierta, como Session en Android:
 * vista previa, versión rápida, máscaras, segunda foto, mapas y deshacer.
 * Los píxeles van y vienen como ARGB en Int32Array.
 */
public final class WebEngine {
    private WebEngine() {}

    public static void main(String[] args) { }

    // ------------------------------------------------------------------ estado (como Session 2.8)

    static final int CW = 1080, CH = 1920;          // lienzo 9:16 en la vista previa (el guardado usa el doble)
    static final int CANVAS_BG = 0xFF000000;
    static final int REEL_ASPECT = 6;
    static final int MAX_DX = 4;

    private static int pw, ph, dw, dh;
    private static int[] base, baseDraft;
    private static Params params = new Params();
    private static Mask subject;                    // sujeto de la base

    /** Una foto encima (vista previa del tamaño de la base, y su mitad para la vista rápida). */
    private static final class Photo {
        final int[] px; final int w, h; int[] half; int hw, hh;
        Photo(int[] px, int w, int h) { this.px = px; this.w = w; this.h = h; }
        int[] half() {
            if (half == null) { hw = Math.max(1, w / 2); hh = Math.max(1, h / 2); half = Aux.downscale(px, w, h, hw, hh); }
            return half;
        }
    }
    private static final java.util.HashMap<Integer, Photo> photos = new java.util.HashMap<>();

    // la capa que se edita: foto dxSrc, borrador dxMask y sujeto propio dxSubject; las otras en more (alineadas con params.dxMore)
    private static int dxSrc = -1;
    private static Mask dxMask, dxSubject;
    private static final class Src {
        final int id; final Mask mask, subj;
        Src(int id, Mask mask, Mask subj) { this.id = id; this.mask = mask; this.subj = subj; }
    }
    private static final ArrayList<Src> more = new ArrayList<>();

    private static Aux aux; private static String auxKey = "";
    private static SegNet net;
    private static Engine.Prep exportQ; private static Mask exportSubj; private static Aux exportAux; private static Params exportP;

    private static final class State {
        final Params p; final Mask s, d, ds; final int src; final ArrayList<Src> more;
        State(Params p, Mask s, Mask d, Mask ds, int src, ArrayList<Src> more) {
            this.p = p; this.s = s; this.d = d; this.ds = ds; this.src = src; this.more = new ArrayList<>(more);
        }
    }
    private static final ArrayList<State> undo = new ArrayList<>();
    private static int undoPos = -1;

    // ------------------------------------------------------------------ foto y valores

    /** Abre una foto: px es la vista previa ya orientada. */
    @JSExport
    public static void open(@JSByRef int[] px, int w, int h) {
        pw = w; ph = h; base = px.clone();
        dw = Math.max(1, w / 2); dh = Math.max(1, h / 2);
        baseDraft = Aux.downscale(base, pw, ph, dw, dh);
        params = new Params();
        params.aspectLandscape = pw > ph;
        subject = null; dxMask = null; dxSubject = null; dxSrc = -1; more.clear(); photos.clear();
        cacheClear();
        aux = null; auxKey = "";
        undo.clear(); undoPos = -1;
        pushUndo();
    }

    /** Una foto para las capas, a tamaño de vista previa (el trabajador la lee). */
    @JSExport
    public static void addPhoto(int id, @JSByRef int[] px, int w, int h) { photos.put(id, new Photo(px.clone(), w, h)); }

    @JSExport public static int draftW() { return dw; }
    @JSExport public static int draftH() { return dh; }

    @JSExport
    public static void setParams(String s) { Params p = new Params(); ParamsText.apply(p, s); params = p; }

    @JSExport
    public static String getParams() { return ParamsText.text(params); }

    @JSExport
    public static String defaults() { return ParamsText.text(new Params()); }

    // ------------------------------------------------------------------ deshacer

    @JSExport
    public static void pushUndo() {
        State s = new State(params.copy(), subject, dxMask, dxSubject, dxSrc, more);
        while (undo.size() > undoPos + 1) undo.remove(undo.size() - 1);
        undo.add(s);
        if (undo.size() > 40) undo.remove(0);
        undoPos = undo.size() - 1;
    }

    @JSExport public static boolean canUndo() { return undoPos > 0; }
    @JSExport public static boolean canRedo() { return undoPos < undo.size() - 1; }

    @JSExport
    public static String undo() { if (canUndo()) restore(undo.get(--undoPos)); return getParams(); }

    @JSExport
    public static String redo() { if (canRedo()) restore(undo.get(++undoPos)); return getParams(); }

    private static void restore(State s) {
        params = s.p.copy(); subject = s.s; dxMask = s.d; dxSubject = s.ds; dxSrc = s.src;
        more.clear(); more.addAll(s.more);
        auxKey = "";
    }

    // ------------------------------------------------------------------ lienzo 9:16 y capas

    static boolean isCanvas(Params p) { return p.aspect == REEL_ASPECT && !p.aspectLandscape; }
    private static boolean canvasMode() { return isCanvas(params); }
    private static boolean hasDx() { return params.dxOn && dxSrc >= 0 && photos.containsKey(dxSrc); }

    /** Al entrar al lienzo, la base llena el 9:16 si aún no se había acomodado. */
    @JSExport
    public static void ensureCanvasFit() {
        if (params.cvScale > 0) return;
        float s = Math.max(CW / (float) pw, CH / (float) ph);
        params.cvScale = s * pw / CW;
        params.cvCx = 0.5f; params.cvCy = 0.5f; params.cvAngle = 0;
    }

    /** Coloca la base: llenar el lienzo o ajustarla completa adentro. */
    @JSExport
    public static void fitBase(boolean fill) {
        boolean sideways = Math.abs(Math.round(params.cvAngle / 90f)) % 2 == 1;
        float bw = sideways ? ph : pw, bh = sideways ? pw : ph;
        float s = fill ? Math.max(CW / bw, CH / bh) : Math.min(CW / bw, CH / bh);
        params.cvScale = s * pw / CW;
        params.cvCx = 0.5f; params.cvCy = 0.5f;
    }

    @JSExport
    public static void setPerPhoto(boolean on) { params.flushTarget(); params.perPhoto = on; params.loadTarget(); auxKey = ""; }

    /** -2 la base, -1 la capa que se edita, k otra capa. */
    @JSExport
    public static void selectLayer(int idx) {
        params.flushTarget();
        if (idx == -2 || !hasDx()) params.layerSel = 0;
        else {
            if (idx >= 0) selectDxRaw(idx);
            params.layerSel = 1;
        }
        params.loadTarget();
        auxKey = "";
    }

    /** ¿Los botones (y Sujeto) trabajan sobre la capa? */
    @JSExport
    public static boolean onDxLayer() { return params.target() == Params.T_DX && hasDx(); }

    private static Mask curSubject() { return onDxLayer() ? dxSubject : subject; }
    private static void setCurSubject(Mask m) { if (onDxLayer()) dxSubject = m; else subject = m; }

    /** Tamaño de la foto dueña de la máscara del sujeto que se edita. */
    @JSExport
    @JSByRef
    public static int[] ownerDims() { if (onDxLayer()) { Photo f = photos.get(dxSrc); return new int[]{f.w, f.h}; } return new int[]{pw, ph}; }

    private static int[] ownerPixels() { return onDxLayer() ? photos.get(dxSrc).px : base; }

    /** El espacio donde se mezcla todo: el lienzo o la foto base. */
    @JSExport
    @JSByRef
    public static int[] spaceSize() { return canvasMode() ? new int[]{CW, CH} : new int[]{pw, ph}; }

    /** Matriz (a, b, c, d, e, f en orden del lienzo HTML) de la foto dueña (ow×oh) al espacio de mezcla. */
    @JSExport
    @JSByRef
    public static float[] ownerToSpace() { int[] od = ownerDims(); return ownerToSpace(od[0], od[1]); }

    private static float[] ownerToSpace(int ow, int oh) {
        int[] sp = spaceSize();
        if (onDxLayer()) return dxMatrix(params.primaryDx(), ow, oh, sp[0], sp[1]);
        if (canvasMode()) return baseMatrix(params, ow, oh, sp[0], sp[1]);
        return new float[]{sp[0] / (float) ow, 0, 0, sp[1] / (float) oh, 0, 0};
    }

    /** Matriz de la foto elegida (base en el lienzo o la capa) para dibujar su recuadro: {bw, bh, a..f}. */
    @JSExport
    @JSByRef
    public static float[] movableBox() {
        int[] sp = spaceSize();
        float[] m; int bw, bh;
        if (canvasMode() && (params.layerSel == 0 || !hasDx())) { bw = pw; bh = ph; m = baseMatrix(params, bw, bh, sp[0], sp[1]); }
        else if (hasDx()) { Photo f = photos.get(dxSrc); bw = f.w; bh = f.h; m = dxMatrix(params.primaryDx(), bw, bh, sp[0], sp[1]); }
        else return new float[0];
        return new float[]{bw, bh, m[0], m[1], m[2], m[3], m[4], m[5]};
    }

    /** Matriz HTML [a, b, c, d, e, f]: foto bw×bh con centro, escala (ancho/espacio), giro → espacio w×h. */
    static float[] place(float cx, float cy, float scale, float angle, int bw, int bh, int w, int h) {
        float s = scale * w / bw;
        double a = Math.toRadians(angle);
        float c = (float) Math.cos(a) * s, sn = (float) Math.sin(a) * s;
        return new float[]{c, sn, -sn, c, cx * w - (c * bw / 2f - sn * bh / 2f), cy * h - (sn * bw / 2f + c * bh / 2f)};
    }

    static float[] dxMatrix(Params.Dx d, int bw, int bh, int w, int h) { return place(d.cx, d.cy, d.scale, d.angle, bw, bh, w, h); }

    static float[] baseMatrix(Params p, int bw, int bh, int w, int h) {
        return place(p.cvCx, p.cvCy, p.cvScale > 0 ? p.cvScale : 1f, p.cvAngle, bw, bh, w, h);
    }

    static float[] invert(float[] m) {
        float det = m[0] * m[3] - m[1] * m[2];
        return new float[]{m[3] / det, -m[1] / det, -m[2] / det, m[0] / det, (m[2] * m[5] - m[3] * m[4]) / det, (m[1] * m[4] - m[0] * m[5]) / det};
    }

    /** Dibuja src (sw×sh) con la matriz m sobre dst (w×h), con filtro bilineal (como Canvas.drawBitmap con FILTER). */
    static void draw(int[] src, int sw, int sh, float[] m, int[] dst, int w, int h) {
        float[] v = invert(m);
        for (int y = 0; y < h; y++) {
            float py = y + 0.5f;
            for (int x = 0; x < w; x++) {
                float px = x + 0.5f;
                float sx = v[0] * px + v[2] * py + v[4] - 0.5f, sy = v[1] * px + v[3] * py + v[5] - 0.5f;
                if (sx <= -1 || sy <= -1 || sx >= sw || sy >= sh) continue;
                int x0 = (int) Math.floor(sx), y0 = (int) Math.floor(sy);
                float fx = sx - x0, fy = sy - y0;
                float a = 0, r = 0, g = 0, b = 0;
                for (int k = 0; k < 4; k++) {
                    int xx = x0 + (k & 1), yy = y0 + (k >> 1);
                    if (xx < 0 || yy < 0 || xx >= sw || yy >= sh) continue;
                    float wgt = ((k & 1) == 1 ? fx : 1 - fx) * ((k >> 1) == 1 ? fy : 1 - fy);
                    int c = src[yy * sw + xx];
                    float ca = ((c >>> 24) / 255f) * wgt;
                    a += ca; r += ((c >> 16) & 255) * ca; g += ((c >> 8) & 255) * ca; b += (c & 255) * ca;
                }
                if (a <= 0.0001f) continue;
                int i = y * w + x, d = dst[i];
                float da = (d >>> 24) / 255f, oa = a + da * (1 - a);
                if (oa <= 0) continue;
                float rr = (r + ((d >> 16) & 255) * da * (1 - a)) / oa, gg = (g + ((d >> 8) & 255) * da * (1 - a)) / oa, bb = (b + (d & 255) * da * (1 - a)) / oa;
                dst[i] = (Math.round(oa * 255) << 24) | (clamp255(rr) << 16) | (clamp255(gg) << 8) | clamp255(bb);
            }
        }
    }

    private static int clamp255(float v) { int i = Math.round(v); return i < 0 ? 0 : (i > 255 ? 255 : i); }

    /** Una máscara de una foto llevada al espacio de mezcla con su matriz. */
    static Mask maskTo(Mask m, float[] toSpace, int w, int h) {
        float[] v = invert(toSpace);
        Mask out = new Mask(w, h);
        for (int y = 0; y < h; y++) {
            float sy = y + 0.5f;
            for (int x = 0; x < w; x++) {
                float sx = x + 0.5f;
                float ox = v[0] * sx + v[2] * sy + v[4], oy = v[1] * sx + v[3] * sy + v[5];
                if (ox < 0 || oy < 0 || ox >= m.w || oy >= m.h) continue;
                out.a[y * w + x] = (byte) Math.round(m.sample(ox / m.w, oy / m.h) * 255);
            }
        }
        return out;
    }

    // ------------------------------------------------------------------ capas de doble exposición

    /** Cambia la foto de la capa que se edita (se acomoda llenando el espacio de mezcla). */
    private static void setDx(int src) {
        boolean had = hasDx();
        Photo f = photos.get(src);
        dxSrc = src; dxMask = null; dxSubject = null;
        params.dxOn = true;
        int[] sp = spaceSize();
        float s = Math.max(sp[0] / (float) f.w, sp[1] / (float) f.h);
        params.dxScale = s * f.w / sp[0];
        params.dxCx = 0.5f; params.dxCy = 0.5f; params.dxAngle = 0;
        if (!had) params.dxZ = maxDxZ() + 1;
        auxKey = "";
    }

    @JSExport
    public static int dxCount() { return (hasDx() ? 1 : 0) + more.size(); }

    private static int maxDxZ() {
        int z = hasDx() ? params.dxZ : -1;
        for (Params.Dx d : params.dxMore) z = Math.max(z, d.z);
        return z;
    }

    /** Agrega una capa encima de todas; la nueva es la que se edita. */
    @JSExport
    public static void addDx(int src) {
        params.flushTarget();
        if (hasDx()) {
            params.dxMore.add(params.primaryDx());
            more.add(new Src(dxSrc, dxMask, dxSubject));
            dxSrc = -1; dxMask = null; dxSubject = null; params.dxOn = false;
        }
        params.dxBlend = 1; params.dxOpacity = 70; params.dxInside = false; params.adjDx = null;
        params.dxZ = maxDxZ() + 1;
        setDx(src);
        params.layerSel = 1;
        params.loadTarget();
    }

    /** La primera capa (o Cambiar): queda elegida. */
    @JSExport
    public static void setDxSelected(int src) {
        params.flushTarget();
        setDx(src);
        params.layerSel = 1;
        params.loadTarget();
    }

    private static void selectDxRaw(int k) {
        if (k < 0 || k >= more.size()) return;
        Params.Dx other = params.dxMore.get(k);
        Src os = more.get(k);
        params.dxMore.set(k, params.primaryDx());
        more.set(k, new Src(dxSrc, dxMask, dxSubject));
        params.setPrimaryDx(other);
        dxSrc = os.id; dxMask = os.mask; dxSubject = os.subj;
    }

    @JSExport
    public static void removeDx() {
        params.flushTarget();
        dxSrc = -1; dxMask = null; dxSubject = null; params.dxOn = false; params.adjDx = null;
        if (!more.isEmpty()) {
            int best = 0;
            for (int k = 1; k < params.dxMore.size(); k++) if (params.dxMore.get(k).z > params.dxMore.get(best).z) best = k;
            Params.Dx d = params.dxMore.remove(best);
            Src sr = more.remove(best);
            params.setPrimaryDx(d);
            dxSrc = sr.id; dxMask = sr.mask; dxSubject = sr.subj;
        } else {
            params.layerSel = 0;
        }
        params.loadTarget();
        auxKey = "";
    }

    @JSExport
    public static boolean moveDx(int dir) {
        int me = params.dxZ, swap = -1, sz = 0;
        for (int k = 0; k < params.dxMore.size(); k++) {
            int z = params.dxMore.get(k).z;
            if (dir > 0 ? z > me : z < me) {
                if (swap < 0 || (dir > 0 ? z < sz : z > sz)) { swap = k; sz = z; }
            }
        }
        if (swap < 0) return false;
        params.dxMore.get(swap).z = me;
        params.dxZ = sz;
        auxKey = "";
        return true;
    }

    @JSExport
    @JSByRef
    public static int[] dxOrder() {
        ArrayList<int[]> l = new ArrayList<>();
        if (hasDx()) l.add(new int[]{-1, params.dxZ});
        for (int k = 0; k < params.dxMore.size() && k < more.size(); k++) l.add(new int[]{k, params.dxMore.get(k).z});
        for (int i = 1; i < l.size(); i++) for (int j = i; j > 0 && l.get(j - 1)[1] > l.get(j)[1]; j--) { int[] t = l.get(j); l.set(j, l.get(j - 1)); l.set(j - 1, t); }
        int[] o = new int[l.size()];
        for (int i = 0; i < o.length; i++) o[i] = l.get(i)[0];
        return o;
    }

    /** Fotos de las capas: [la que se edita (-1 si no hay), las otras en el orden de params.dxMore]. */
    @JSExport
    @JSByRef
    public static int[] dxSrcList() {
        int[] o = new int[1 + more.size()];
        o[0] = hasDx() ? dxSrc : -1;
        for (int k = 0; k < more.size(); k++) o[k + 1] = more.get(k).id;
        return o;
    }

    private static final class Layer {
        final Params.Dx d; final int src; final Mask mask, subj;
        Layer(Params.Dx d, int src, Mask mask, Mask subj) { this.d = d; this.src = src; this.mask = mask; this.subj = subj; }
    }

    /** Las capas encendidas, de abajo hacia arriba, cada una con sus ajustes en d.adj (Session.dxLayers). */
    private static ArrayList<Layer> layers(Params p) {
        ArrayList<Layer> l = new ArrayList<>();
        if (p.dxOn && dxSrc >= 0 && photos.containsKey(dxSrc)) {
            Params.Dx d = p.primaryDx();
            Params a = p.adjFor(Params.T_DX);
            d.adj = a == null ? null : (a == p ? adjOnly(p) : a);
            l.add(new Layer(d, dxSrc, dxMask, dxSubject));
        }
        for (int k = 0; k < p.dxMore.size() && k < more.size(); k++) {
            Params.Dx d = p.dxMore.get(k); Src s = more.get(k);
            if (d.on && photos.containsKey(s.id)) {
                if (d.adj != null && d.adj.isNeutralAdj()) { d = d.copy(); d.adj = null; }
                l.add(new Layer(d, s.id, s.mask, s.subj));
            }
        }
        for (int i = 1; i < l.size(); i++) for (int j = i; j > 0 && l.get(j - 1).d.z > l.get(j).d.z; j--) { Layer t = l.get(j); l.set(j, l.get(j - 1)); l.set(j - 1, t); }
        return l;
    }

    static Params adjOnly(Params p) { Params a = new Params(); a.copyAdjFrom(p); return a; }

    // caché de capas ya calculadas (con tope de memoria)
    private static final java.util.LinkedHashMap<String, Object> cache = new java.util.LinkedHashMap<>();
    private static long cacheBytes;
    private static final long CACHE_MAX = 120L << 20;

    private static void cacheClear() { cache.clear(); cacheBytes = 0; }

    private static long sizeOf(Object v) {
        if (v instanceof int[]) return ((int[]) v).length * 4L;
        if (v instanceof Mask) return ((Mask) v).a.length;
        return 64;
    }

    private static Object cacheGet(String k) {
        Object v = cache.remove(k);
        if (v != null) cache.put(k, v);   // la más reciente al final
        return v;
    }

    private static void cachePut(String k, Object v) {
        Object old = cache.put(k, v);
        if (old != null) cacheBytes -= sizeOf(old);
        cacheBytes += sizeOf(v);
        java.util.Iterator<java.util.Map.Entry<String, Object>> it = cache.entrySet().iterator();
        while (cacheBytes > CACHE_MAX && it.hasNext()) {
            java.util.Map.Entry<String, Object> e = it.next();
            if (e.getKey().equals(k)) continue;
            cacheBytes -= sizeOf(e.getValue());
            it.remove();
        }
    }

    private static int idOf(Object o) { return System.identityHashCode(o); }

    /** La foto de una capa ya con sus ajustes; en borrador, a la mitad. Devuelve {px} y su tamaño en wh. */
    private static int[] layerBitmap(Layer e, boolean draft, int[] wh) {
        Photo f = photos.get(e.src);
        int[] src = draft ? f.half() : f.px;
        int w = draft ? f.hw : f.w, h = draft ? f.hh : f.h;
        wh[0] = w; wh[1] = h;
        Params a = e.d.adj;
        if (a == null) return src;
        Mask subj = effSubject(e.subj, a.subFeather, a.subEdge);
        String key = "adj:" + e.src + ":" + draft + ":" + idOf(subj) + ":" + a.adjKey();
        int[] out = (int[]) cacheGet(key);
        if (out != null) return out;
        out = processLayer(src, w, h, a, subj);
        cachePut(key, out);
        return out;
    }

    private static int[] layerPixels(Layer e, int w, int h, boolean draft) {
        Params.Dx d = e.d;
        int[] wh = new int[2];
        int[] b = layerBitmap(e, draft, wh);
        String key = "px:" + idOf(b) + ":" + d.cx + ":" + d.cy + ":" + d.scale + ":" + d.angle + ":" + w;
        int[] px = (int[]) cacheGet(key);
        if (px != null) return px;
        px = new int[w * h];
        draw(b, wh[0], wh[1], dxMatrix(d, wh[0], wh[1], w, h), px, w, h);
        cachePut(key, px);
        return px;
    }

    private static int[] compositeDx(ArrayList<Layer> ls, int[] src, int w, int h, Mask subj, StringBuilder sig, boolean draft) {
        int[] cur = src;
        for (Layer e : ls) {
            Params.Dx d = e.d;
            Engine.Prep dq = Engine.forDx(d.blend, d.opacity / 100f, d.inside);
            cur = Pipeline.composite(dq, cur, layerPixels(e, w, h, draft), w, h, e.mask, subj);
            sig.append(e.src).append(':').append(d.cx).append(':').append(d.cy).append(':').append(d.scale).append(':').append(d.angle)
                .append(':').append(d.blend).append(':').append(d.opacity).append(':').append(d.inside).append(':').append(idOf(e.mask))
                .append(':').append(d.adj == null ? "" : String.valueOf(d.adj.adjKey().hashCode())).append(';');
        }
        return cur;
    }

    /** Una foto suelta con sus propios ajustes (sin recorte): etapa 1 y efectos de cuadro. */
    static int[] processLayer(int[] px, int w, int h, Params adj, Mask subj) {
        Params a = adjOnly(adj);
        Engine.Prep q = Engine.prepare(a);
        if (subj != null && ((a.fxProtect & (8 | 32 | 64 | 128)) != 0 || (a.hpSubject && a.hpAmount > 0))) {
            q.fSubj = subj; q.fInv = Geometry.invert(Geometry.frameTransform(w, h, a)); q.fPw = w; q.fPh = h;
        }
        Aux ax = layerAux(px, w, h, a);
        int[] out = Pipeline.stage1(q, px, null, w, h, null, subj, ax);
        return frameFx(q, a, out, w, h);
    }

    static Aux layerAux(int[] px, int w, int h, Params a) {
        float blur = Math.max(a.subject.blur, a.background.blur);
        Aux ax = Aux.build(px, w, h, true, blur > 0 ? 1 : 0);
        if (a.usesFx()) Fx.buildMaps(ax, px, w, h, a);
        return ax;
    }

    static int[] frameFx(Engine.Prep q, Params p, int[] px, int fw, int fh) {
        if (!(Engine.hasFrameEffects(q) || p.rgbSplit > 0 || Sharp.active(q))) return px;
        if (p.rgbSplit > 0) { int[] o2 = new int[px.length]; Fx.rgbSplit(q, px, 0, fh, fw, fh, o2, 0, fh); px = o2; }
        if (Sharp.active(q)) { int[] o3 = new int[px.length]; Sharp.apply(q, px, 0, fh, fw, fh, o3, 0, fh); px = o3; }
        else px = px.clone();
        Pipeline.frame(q, px, fw, fh);
        return px;
    }

    private static Mask subjectOnCanvas(Mask eff, Params p) {
        if (eff == null) return null;
        int w = CW / 2, h = CH / 2;
        String key = "cvs:" + idOf(eff) + ":" + p.cvCx + ":" + p.cvCy + ":" + p.cvScale + ":" + p.cvAngle;
        Mask m = (Mask) cacheGet(key);
        if (m != null) return m;
        m = maskTo(eff, baseMatrix(p, eff.w, eff.h, w, h), w, h);
        cachePut(key, m);
        return m;
    }

    private static int[] baseAdjusted(int[] src, int w, int h, Params a, Mask subj) {
        if (a == null) return src;
        Mask es = effSubject(subj, a.subFeather, a.subEdge);
        String key = "base:" + w + ":" + idOf(es) + ":" + a.adjKey();
        int[] r = (int[]) cacheGet(key);
        if (r != null) return r;
        r = processLayer(src, w, h, a, es);
        cachePut(key, r);
        return r;
    }

    static int[] baseOnCanvas(int[] bpx, int bw, int bh, Params p, int w, int h) {
        int[] out = new int[w * h];
        java.util.Arrays.fill(out, CANVAS_BG);
        draw(bpx, bw, bh, baseMatrix(p, bw, bh, w, h), out, w, h);
        return out;
    }

    /** Los ajustes para todo, con el recorte de p (sin recorte en el lienzo). */
    static Params globalParams(Params p) {
        Params g = p.copy();
        if (p.target() != Params.T_GLOBAL) {
            Params a = p.adjFor(Params.T_GLOBAL);
            g.copyAdjFrom(a != null ? a : new Params());
        }
        if (isCanvas(p)) { g.rot90 = 0; g.straighten = 0; g.cropL = 0; g.cropT = 0; g.cropR = 1; g.cropB = 1; }
        return g;
    }

    static Params baseAdj(Params p) {
        Params a = p.adjFor(Params.T_BASE);
        return a == null ? null : (a == p ? adjOnly(p) : a);
    }

    // ------------------------------------------------------------------ máscaras

    private static byte[] strokeBase;
    private static Mask strokeMask;

    /** 0 = sujeto de la foto que se ajusta, 1 = borrador de la capa (en el espacio de mezcla). Copia antes de pintar. */
    @JSExport
    public static void beginStroke(int which) {
        if (which == 0) {
            Mask cur = curSubject();
            int[] od = ownerDims();
            Mask m = cur == null ? new Mask(od[0], od[1]) : cur.copy();
            setCurSubject(m);
            strokeMask = m;
        } else {
            int mw = canvasMode() ? CW / 2 : pw, mh = canvasMode() ? CH / 2 : ph;
            dxMask = dxMask == null ? Mask.filled(mw, mh, 255) : dxMask.copy();
            strokeMask = dxMask;
        }
        strokeBase = strokeMask.a.clone();
        auxKey = "";
    }

    /** Un toque del pincel en píxeles de la máscara. op = opacidad del trazo (0..1). */
    @JSExport
    public static void dab(int which, float cx, float cy, float radius, boolean add, float op) {
        Mask m = which == 0 ? curSubject() : dxMask;
        if (m == null) return;
        m.dab(cx, cy, radius, add, 0.9f, op < 1f ? strokeBase : null, op);
        auxKey = "";
    }

    /** Tamaño del borrador de la capa (espacio de mezcla a su resolución). */
    @JSExport
    @JSByRef
    public static int[] dxMaskDims() { return canvasMode() ? new int[]{CW / 2, CH / 2} : new int[]{pw, ph}; }

    /** ¿Hay sujeto en la foto que se ajusta? (base = true: el de la base) */
    @JSExport
    public static boolean hasSubject(boolean ofBase) { Mask m = ofBase ? subject : curSubject(); return m != null && !m.isEmpty(); }

    @JSExport
    public static void invertSubject() {
        Mask cur = curSubject(); int[] od = ownerDims();
        Mask m = cur == null ? new Mask(od[0], od[1]) : cur.copy();
        m.invert(); setCurSubject(m); auxKey = "";
    }

    @JSExport
    public static void clearSubject() { setCurSubject(null); auxKey = ""; }

    @JSExport
    public static void clearAll() { subject = null; dxSubject = null; auxKey = ""; }

    @JSExport
    public static String loadNet(@JSByRef byte[] data) {
        try { net = new SegNet(new ByteArrayInputStream(data)); return ""; }
        catch (Throwable t) { net = null; return String.valueOf(t.getMessage()); }
    }

    @JSExport public static boolean netReady() { return net != null; }

    /** La IA recorta al sujeto donde se tocó (tx, ty en 0..1 de la foto dueña; forBase = el de la base). */
    @JSExport
    public static boolean detectTap(float tx, float ty, boolean forBase) {
        if (net == null) return false;
        boolean onDx = onDxLayer() && !forBase;
        int[] px = onDx ? ownerPixels() : base;
        int[] od = onDx ? ownerDims() : new int[]{pw, ph};
        Mask m = AiSeg.detectTap(px, od[0], od[1], net, tx, ty);
        if (m == null || m.isEmpty()) return false;
        if (onDx) dxSubject = m; else subject = m;
        auxKey = "";
        return true;
    }

    /** La máscara para dibujarla encima (0..255). which 0 = sujeto como se usa, 2 = sujeto exacto, 1 = borrador. */
    @JSExport
    @JSByRef
    public static byte[] maskBytes(int which) {
        Mask cur = curSubject();
        Mask m = which == 1 ? dxMask : (which == 2 ? cur : effSubject(cur, params.subFeather, params.subEdge));
        return m == null ? new byte[0] : m.a;
    }

    private static Mask featherSrc, featherOut; private static int featherR = -1, featherD;

    static Mask effSubject(Mask subj, float amount, float edge) {
        if (subj == null) return null;
        int r = amount > 0 ? subj.featherRadius(amount) : 0;
        if (r < 2) r = 0;
        int d = subj.edgeShift(edge);
        if (r == 0 && d == 0) return subj;
        String key = "eff:" + idOf(subj) + ":" + r + ":" + d;
        Mask c = (Mask) cacheGet(key);
        if (c != null) return c;
        Mask out = subj.shifted(d);
        if (r > 0) out = out.featheredOut(r);
        cachePut(key, out);
        return out;
    }

    // ------------------------------------------------------------------ vista previa (Session.renderOnce)

    private static int lastW, lastH;
    private static Params lastG;
    private static Mask lastSubj;
    private static int[] origPx;

    /** Todo menos recorte y efectos de cuadro: la foto (o el lienzo) con base, capas y ajustes. */
    @JSExport
    @JSByRef
    public static int[] render(boolean draft, boolean wantOrig) {
        Params p0 = params;
        if (isCanvas(p0)) ensureCanvasFit();
        final boolean canvas = isCanvas(p0);
        final Params p = globalParams(p0);
        final Params bAdj = baseAdj(p0);
        final int bw = draft ? dw : pw, bh = draft ? dh : ph;
        final int[] bsrc = draft ? baseDraft : base;
        final int w = canvas ? (draft ? CW / 2 : CW) : bw, h = canvas ? (draft ? CH / 2 : CH) : bh;
        Mask subjBaseEff = effSubject(subject, p.subFeather, p.subEdge);
        Mask subj = canvas ? subjectOnCanvas(subjBaseEff, p0) : subjBaseEff;
        Engine.Prep q = Engine.prepare(p);
        if (subj != null && ((p.fxProtect & (8 | 32 | 64 | 128)) != 0 || (p.hpSubject && p.hpAmount > 0))) {
            q.fSubj = subj; q.fInv = Geometry.invert(Geometry.frameTransform(w, h, p)); q.fPw = w; q.fPh = h;
        }
        int[] bpx = baseAdjusted(bsrc, bw, bh, bAdj, subject);
        StringBuilder sig = new StringBuilder();
        sig.append(idOf(bpx)).append('|');
        int[] start = bpx;
        if (canvas) {
            String ck = "cvbase:" + idOf(bpx) + ":" + p0.cvCx + ":" + p0.cvCy + ":" + p0.cvScale + ":" + p0.cvAngle + ":" + w;
            int[] cv = (int[]) cacheGet(ck);
            if (cv == null) { cv = baseOnCanvas(bpx, bw, bh, p0, w, h); cachePut(ck, cv); }
            start = cv;
            sig.append(ck).append('|');
        }
        ArrayList<Layer> ls = layers(p0);
        final int[] comp = compositeDx(ls, start, w, h, subj, sig, draft);
        float blur = Math.max(p.subject.blur, p.background.blur);
        String ak = sig + "|" + w + "|" + (blur > 0) + "|" + idOf(subj)
            + "|fx" + (p.glow > 0 ? p.glowSize : -1) + ":" + (p.halation > 0) + ":" + (p.stars > 0) + ":" + (p.motion > 0);
        Aux a = aux;
        if (!ak.equals(auxKey) || a == null) {
            a = Aux.build(comp, w, h, true, blur > 0 ? 1 : 0);
            if (p.usesFx()) Fx.buildMaps(a, comp, w, h, p);
            aux = a; auxKey = draft ? "" : ak;
        }
        lastW = w; lastH = h; lastG = p; lastSubj = subj;
        origPx = null;
        if (canvas && wantOrig) {
            ArrayList<Layer> raw = new ArrayList<>();
            for (Layer e : ls) { Params.Dx d = e.d.copy(); d.adj = null; raw.add(new Layer(d, e.src, e.mask, e.subj)); }
            origPx = compositeDx(raw, baseOnCanvas(bsrc, bw, bh, p0, w, h), w, h, subj, new StringBuilder(), draft);
        }
        return Pipeline.stage1(q, comp, null, w, h, null, subj, a);
    }

    /** La original del lienzo (fotos acomodadas sin ajustes) de la última vista previa, o vacío. */
    @JSExport
    @JSByRef
    public static int[] origPixels() { return origPx == null ? new int[0] : origPx; }

    /** Valores con que se recorta la última vista previa (en el lienzo, sin recorte). */
    @JSExport
    public static String renderParams() { return lastG == null ? getParams() : ParamsText.text(lastG); }

    @JSExport public static boolean isCanvasNow() { return canvasMode(); }

    @JSExport
    public static boolean needsFrame() {
        Params p = globalParams(params);
        Engine.Prep q = Engine.prepare(p);
        return Engine.hasFrameEffects(q) || p.rgbSplit > 0 || Sharp.active(q);
    }

    /** Efectos del cuadro final (fw×fh) que salió de un espacio de srcW×srcH. */
    @JSExport
    @JSByRef
    public static int[] frame(@JSByRef int[] px, int fw, int fh, int srcW, int srcH) {
        Params p = lastG != null ? lastG : globalParams(params);
        Engine.Prep q = Engine.prepare(p);
        Mask subj = lastSubj;
        if (subj != null && ((p.fxProtect & (8 | 32 | 64 | 128)) != 0 || (p.hpSubject && p.hpAmount > 0))) {
            q.fSubj = subj; q.fInv = Geometry.invert(Geometry.frameTransform(srcW, srcH, p)); q.fPw = srcW; q.fPh = srcH;
        }
        return frameFx(q, p, px, fw, fh);
    }

    // ------------------------------------------------------------------ guardar a tamaño completo (Exporter 2.8)

    private static Params exportP0;
    private static ArrayList<Layer> exportLayers = new ArrayList<>();

    @JSExport
    public static void exportBegin() {
        exportP0 = params.copy();
        render(false, false);   // mapas al día (se sacan de la vista previa, como en Android)
        exportLayers = layers(exportP0);
    }

    @JSExport public static boolean exportHasBaseAdj() { return baseAdj(exportP0) != null; }
    @JSExport public static int exportLayerCount() { return exportLayers.size(); }
    @JSExport public static int exportLayerSrc(int i) { return exportLayers.get(i).src; }
    @JSExport public static boolean exportLayerHasAdj(int i) { return exportLayers.get(i).d.adj != null; }

    /** Colocación de la capa i: {cx, cy, escala, giro}. */
    @JSExport
    @JSByRef
    public static float[] exportLayerGeom(int i) {
        Params.Dx d = exportLayers.get(i).d;
        return new float[]{d.cx, d.cy, d.scale, d.angle};
    }

    /**
     * Prepara el paso de "ajustes" para una imagen de W×H: kind 0 = todo (espacio de mezcla), 1 = la base con sus
     * ajustes, 2 = la capa i con los suyos. Devuelve los valores (texto) con que se recorta: solo el 0 recorta.
     */
    @JSExport
    public static String exportPrep(int kind, int i, int W, int H) {
        Params p0 = exportP0;
        if (kind == 0) {
            Params p = globalParams(p0);
            exportP = p;
            exportQ = Engine.prepare(p);
            Mask baseEff = effSubject(subject, p.subFeather, p.subEdge);
            exportSubj = isCanvas(p0) ? (baseEff == null ? null : maskTo(baseEff, baseMatrix(p0, baseEff.w, baseEff.h, CW / 2, CH / 2), CW / 2, CH / 2)) : baseEff;
            exportAux = aux;
        } else {
            Params a; Mask subj; int[] px; int w, h;
            if (kind == 1) { a = baseAdj(p0); subj = effSubject(subject, a.subFeather, a.subEdge); px = base; w = pw; h = ph; }
            else {
                Layer e = exportLayers.get(i); a = e.d.adj; subj = effSubject(e.subj, a.subFeather, a.subEdge);
                Photo f = photos.get(e.src); px = f.px; w = f.w; h = f.h;
            }
            Params p = adjOnly(a);
            exportP = p;
            exportQ = Engine.prepare(p);
            exportSubj = subj;
            exportAux = layerAux(px, w, h, p);
        }
        if (exportSubj != null && ((exportP.fxProtect & (8 | 32 | 64 | 128)) != 0 || (exportP.hpSubject && exportP.hpAmount > 0))) {
            exportQ.fSubj = exportSubj; exportQ.fInv = Geometry.invert(Geometry.frameTransform(W, H, exportP)); exportQ.fPw = W; exportQ.fPh = H;
        }
        return ParamsText.text(exportP);
    }

    /** Mezcla la capa i sobre una franja del espacio completo (filas y0..y0+rows de H). */
    @JSExport
    @JSByRef
    public static int[] exportComposite(int i, @JSByRef int[] basePx, @JSByRef int[] dxBand, int W, int rows, int y0, int H) {
        Layer e = exportLayers.get(i);
        Params p = globalParams(exportP0);
        Mask baseEff = effSubject(subject, p.subFeather, p.subEdge);
        Mask subjE = isCanvas(exportP0) ? (baseEff == null ? null : subjectOnCanvas(baseEff, exportP0)) : baseEff;
        return Engine.compositeBand(Engine.forDx(e.d.blend, e.d.opacity / 100f, e.d.inside), basePx, dxBand, W, rows, y0, W, H, e.mask, subjE);
    }

    /** Una franja de la etapa 1: raw tiene rowsIn filas (con m0/m1 filas de margen) desde la fila from. */
    @JSExport
    @JSByRef
    public static int[] exportBand(@JSByRef int[] raw, int W, int rowsIn, int m0, int m1, int from, int H) {
        int[] out = new int[(rowsIn - m0 - m1) * W];
        Pipeline.band(exportQ, raw, null, W, rowsIn, m0, m1, from, W, H, null, exportSubj, exportAux, out);
        return out;
    }

    @JSExport public static int rgbMargin(int fw, int fh) { return exportP.rgbSplit > 0 ? Fx.rgbMargin(exportQ, fw, fh) : 0; }
    @JSExport public static int sharpMargin(int fw, int fh) { return Sharp.active(exportQ) ? Sharp.margin(exportQ, fw, fh) : 0; }

    @JSExport
    @JSByRef
    public static int[] exportRgb(@JSByRef int[] src, int s0, int srcRows, int fw, int fh, int y0, int rows) {
        int[] dst = new int[rows * fw];
        Fx.rgbSplit(exportQ, src, s0, srcRows, fw, fh, dst, y0, rows);
        return dst;
    }

    @JSExport
    @JSByRef
    public static int[] exportSharp(@JSByRef int[] src, int s0, int srcRows, int fw, int fh, int y0, int rows) {
        int[] dst = new int[rows * fw];
        Sharp.apply(exportQ, src, s0, srcRows, fw, fh, dst, y0, rows);
        return dst;
    }

    @JSExport public static boolean exportHasFrame() { return Engine.hasFrameEffects(exportQ); }

    @JSExport
    @JSByRef
    public static int[] exportFrame(@JSByRef int[] band, int fw, int fh, int y0, int rows) {
        int[] b = band.clone();
        Pipeline.frameRows(exportQ, b, fw, fh, y0, rows);
        return b;
    }

    // ------------------------------------------------------------------ ayudas

    /** Luz automática (pensada para conciertos). Devuelve los valores nuevos. */
    @JSExport
    public static String autoLight() {
        Params p = params;
        double sw = 0, sum = 0;
        int[] hist = new int[256];
        int step = Math.max(1, (pw * ph) / 60000);
        for (int i = 0; i < base.length; i += step) {
            int x = i % pw, y = i / pw;
            int c = base[i];
            int l = (int) (0.299f * ((c >> 16) & 255) + 0.587f * ((c >> 8) & 255) + 0.114f * (c & 255));
            hist[l]++;
            double dx = (x / (double) pw - 0.5) / 0.28, dy = (y / (double) ph - 0.5) / 0.35;
            double wgt = Math.exp(-(dx * dx + dy * dy) / 2);
            sum += wgt * l / 255.0; sw += wgt;
        }
        double mean = sw > 0 ? sum / sw : 0.4;
        double ev = Math.log(Math.pow(0.42 / Math.max(0.03, mean), 2.2)) / Math.log(2);
        ev = Math.max(-1.0, Math.min(1.2, ev));
        int total = 0; for (int v : hist) total += v;
        int p1 = 0, p99 = 255, acc = 0;
        for (int i = 0; i < 256; i++) { acc += hist[i]; if (acc >= total * 0.01) { p1 = i; break; } }
        acc = 0;
        for (int i = 255; i >= 0; i--) { acc += hist[i]; if (acc >= total * 0.005) { p99 = i; break; } }
        p.exposure = Math.round(ev * 50);
        p.blacks = p1 > 12 ? -Math.min(50, Math.round((p1 - 6) / 255f * 600)) : 0;
        p.whites = p99 < 240 ? Math.min(40, Math.round((245 - p99) / 255f * 400)) : 0;
        p.shadows = mean < 0.25 ? 18 : 8;
        p.highlights = -15;
        p.contrast = 10;
        p.vibrance = Math.max(p.vibrance, 10);
        return getParams();
    }

    /** {fw, fh, a, b, c, d, e, f}: tamaño del cuadro y transformación foto → cuadro, para unos valores dados. */
    @JSExport
    @JSByRef
    public static double[] frameGeom(String ps, int w, int h) {
        Params p = new Params(); ParamsText.apply(p, ps);
        int[] fs = Geometry.frameSize(w, h, p);
        double[] m = Geometry.frameTransform(w, h, p);
        return new double[]{fs[0], fs[1], m[0], m[1], m[2], m[3], m[4], m[5]};
    }

    /** {cw, ch, a..f}: lienzo girado y enderezado sin recortar (para la pantalla de Recorte). */
    @JSExport
    @JSByRef
    public static double[] canvasGeom(String ps, int w, int h) {
        Params p = new Params(); ParamsText.apply(p, ps);
        int[] c = Geometry.rotatedSize(w, h, p.rot90);
        double[] m = Geometry.canvasTransform(w, h, p);
        return new double[]{c[0], c[1], m[0], m[1], m[2], m[3], m[4], m[5]};
    }

    /** Recorte ajustado a la proporción elegida (devuelve los valores nuevos). */
    @JSExport
    public static String fitCrop(String ps, int w, int h) {
        Params p = new Params(); ParamsText.apply(p, ps);
        Geometry.fitCrop(p, w, h);
        return ParamsText.text(p);
    }

    /** Proporción ancho/alto del recorte (0 = libre). */
    @JSExport
    public static float ratioFor(int aspect, boolean landscape, int cw, int ch) {
        return Geometry.ratioFor(aspect, landscape, cw, ch);
    }

    @JSExport
    public static boolean isIdentity(String ps) { Params p = new Params(); ParamsText.apply(p, ps); return Geometry.isIdentity(p); }

    // ------------------------------------------------------------------ carrusel (como CarouselActivity)

    private static Aux carAux;

    private static float[] adjOf(String csv) {
        if (csv == null || csv.isEmpty()) return null;
        float[] a = new float[com.rockrphoto.rockrstudio.core.Adjust.N];
        int k = 0, st = 0;
        for (int i = 0; i <= csv.length() && k < a.length; i++) {
            if (i == csv.length() || csv.charAt(i) == ',') { a[k++] = num(csv, st, i); st = i + 1; }
        }
        return a;
    }

    /** Número decimal simple (sin Float.parseFloat, que agranda mucho el JavaScript). */
    private static float num(String s, int a, int b) {
        float sign = 1, v = 0, div = 0;
        for (int i = a; i < b; i++) {
            char c = s.charAt(i);
            if (c == '-') sign = -1;
            else if (c == '.') div = 1;
            else if (c >= '0' && c <= '9') { v = v * 10 + (c - '0'); if (div > 0) div *= 10; }
        }
        return sign * (div > 0 ? v / div : v);
    }

    private static Params fxOf(String ps) {
        if (ps == null || ps.isEmpty()) return null;
        Params p = new Params(); ParamsText.apply(p, ps); return p;
    }

    private static Engine.Prep carPrep(int look, float amount, String adj, String fx) {
        return Engine.prepareCarousel(look, amount, adjOf(adj), fxOf(fx));
    }

    /** Ajustes de una foto (look 0) o look + ajustes generales sobre unos píxeles. */
    @JSExport
    public static int[] carGrade(@JSByRef int[] px, int w, int h, int look, float amount, String adj, String fx) {
        return Pipeline.stage1(carPrep(look, amount, adj, fx), px, null, w, h, null, null, null);
    }

    /** El color de fondo con el look y los ajustes generales. */
    @JSExport
    public static int carColor(int look, float amount, String adj, int argb) {
        return Engine.color(carPrep(look, amount, adj, null), argb, -1f, 0f);
    }

    /** Mapas de los FX a partir del lienzo completo aplanado. */
    @JSExport
    public static void carMaps(@JSByRef int[] px, int w, int h, String fx, int slides) {
        Aux a = new Aux();
        Fx.buildMaps(a, px, w, h, fxOf(fx), h, 18 + 4 * slides, Math.round(h * 0.6f), 320);
        carAux = a;
    }

    @JSExport
    public static float carShift(int look, float amount, String adj, String fx, float scale) {
        return Fx.rgbShiftPx(carPrep(look, amount, adj, fx), scale, com.rockrphoto.rockrstudio.core.Carousel.SH);
    }

    /** Look, ajustes generales y FX sobre una región del lienzo (px de x0, scale px del lienzo por píxel). */
    @JSExport
    public static int[] carFx(@JSByRef int[] px, int w, int h, int look, float amount, String adj, String fx,
                              float x0, float scale, float canvasW) {
        Engine.Prep q = carPrep(look, amount, adj, fx);
        float sh = com.rockrphoto.rockrstudio.core.Carousel.SH;
        Fx.canvasPass(q, carAux, px, w, h, x0, scale, canvasW, sh);
        return Fx.rgbShift(px, w, h, Fx.rgbShiftPx(q, scale, sh));
    }
}
