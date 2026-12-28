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

    // ------------------------------------------------------------------ estado

    private static int pw, ph, dw, dh;
    private static int[] base, baseDraft;
    private static Params params = new Params();
    private static Mask subject, dxMask;
    /** Doble exposición, como Session 2.7: la capa que se edita (campos dx* de Params) es dxSrc con dxMask;
     *  las otras van en more, alineadas con params.dxMore. src = número de la foto en el trabajador. */
    private static int dxSrc = -1;
    private static final class Src { final int id; final Mask mask; Src(int id, Mask mask) { this.id = id; this.mask = mask; } }
    private static final ArrayList<Src> more = new ArrayList<>();
    static final int MAX_DX = 4;
    /** Píxeles de cada foto ya colocada sobre la vista previa y la rápida, con la clave de su colocación. */
    private static final java.util.HashMap<Integer, int[][]> dxPx = new java.util.HashMap<>();
    private static final java.util.HashMap<Integer, String> dxPxKey = new java.util.HashMap<>();
    private static int dxSerial;
    private static Aux aux; private static String auxKey = "";
    private static SegNet net;
    private static Engine.Prep exportQ; private static Mask exportSubj;

    private static final class State {
        final String p; final Mask s; final Mask d; final int src; final ArrayList<Src> more;
        State(String p, Mask s, Mask d, int src, ArrayList<Src> more) { this.p = p; this.s = s; this.d = d; this.src = src; this.more = new ArrayList<>(more); }
    }
    private static final ArrayList<State> undo = new ArrayList<>();
    private static int undoPos = -1;

    // ------------------------------------------------------------------ foto y valores

    /** Abre una foto: px es la vista previa (lado largo ≈ 1440-2560) ya orientada. */
    @JSExport
    public static void open(@JSByRef int[] px, int w, int h) {
        pw = w; ph = h; base = px.clone();
        dw = Math.max(1, w / 2); dh = Math.max(1, h / 2);
        baseDraft = Aux.downscale(base, pw, ph, dw, dh);
        params = new Params();
        params.aspectLandscape = pw > ph;
        subject = null; dxMask = null; dxSrc = -1; more.clear(); dxPx.clear(); dxPxKey.clear(); dxSerial++;
        aux = null; auxKey = "";
        undo.clear(); undoPos = -1;
        pushUndo();
    }

    @JSExport public static int draftW() { return dw; }
    @JSExport public static int draftH() { return dh; }

    @JSExport
    public static void setParams(String s) { Params p = new Params(); ParamsText.apply(p, s); params = p; }

    @JSExport
    public static String getParams() { return ParamsText.text(params); }

    /** Valores por defecto de una edición nueva (para restablecer desde la página). */
    @JSExport
    public static String defaults() { return ParamsText.text(new Params()); }

    // ------------------------------------------------------------------ deshacer

    @JSExport
    public static void pushUndo() {
        State s = new State(ParamsText.text(params), subject, dxMask, dxSrc, more);
        while (undo.size() > undoPos + 1) undo.remove(undo.size() - 1);
        undo.add(s);
        if (undo.size() > 40) undo.remove(0);
        undoPos = undo.size() - 1;
    }

    @JSExport public static boolean canUndo() { return undoPos > 0; }
    @JSExport public static boolean canRedo() { return undoPos < undo.size() - 1; }

    /** Regresa los valores como texto (la página los vuelve a leer). */
    @JSExport
    public static String undo() { if (canUndo()) restore(undo.get(--undoPos)); return getParams(); }

    @JSExport
    public static String redo() { if (canRedo()) restore(undo.get(++undoPos)); return getParams(); }

    /** Número de la segunda foto que corresponde al estado actual (la página la vuelve a colocar si cambió). */
    @JSExport public static int dxSerial() { return dxSerial; }

    private static void restore(State s) {
        setParams(s.p); subject = s.s; dxMask = s.d; dxSrc = s.src;
        more.clear(); more.addAll(s.more);
        auxKey = "";
    }

    // ------------------------------------------------------------------ doble exposición (varias fotos)

    /** El trabajador dibuja la foto src ya colocada sobre la vista previa (full) y la rápida (draft). */
    @JSExport
    public static void setDxPixels(int src, String key, @JSByRef int[] full, @JSByRef int[] draft) {
        dxPx.put(src, new int[][]{full.clone(), draft.clone()});
        dxPxKey.put(src, key);
        auxKey = "";
    }

    @JSExport
    public static String dxPixelsKey(int src) { String k = dxPxKey.get(src); return k == null ? "" : k; }

    /** Fotos de las capas: [la que se edita (-1 si no hay), las otras en el orden de params.dxMore]. */
    @JSExport
    @JSByRef
    public static int[] dxSrcList() {
        int[] o = new int[1 + more.size()];
        o[0] = params.dxOn ? dxSrc : -1;
        for (int k = 0; k < more.size(); k++) o[k + 1] = more.get(k).id;
        return o;
    }

    /** Cuántas capas hay encima de la base. */
    @JSExport
    public static int dxCount() { return (params.dxOn && dxSrc >= 0 ? 1 : 0) + more.size(); }

    private static int maxDxZ() {
        int z = params.dxOn && dxSrc >= 0 ? params.dxZ : -1;
        for (Params.Dx d : params.dxMore) z = Math.max(z, d.z);
        return z;
    }

    /** Cambia la foto de la capa que se edita (se acomoda llenando la base). bw×bh = tamaño de la foto. */
    @JSExport
    public static void setDx(int src, int bw, int bh) {
        boolean had = params.dxOn && dxSrc >= 0;
        dxSrc = src; dxMask = null;
        params.dxOn = true;
        float s = Math.max(pw / (float) bw, ph / (float) bh);
        params.dxScale = s * bw / pw;
        params.dxCx = 0.5f; params.dxCy = 0.5f; params.dxAngle = 0;
        if (!had) params.dxZ = maxDxZ() + 1;
        auxKey = "";
    }

    /** Agrega una capa encima de todas; la nueva es la que se edita. */
    @JSExport
    public static void addDx(int src, int bw, int bh) {
        if (params.dxOn && dxSrc >= 0) {
            params.dxMore.add(params.primaryDx());
            more.add(new Src(dxSrc, dxMask));
            dxSrc = -1; dxMask = null; params.dxOn = false;
        }
        params.dxBlend = 1; params.dxOpacity = 70; params.dxInside = false;
        params.dxZ = maxDxZ() + 1;
        setDx(src, bw, bh);
    }

    /** La capa k de las otras pasa a ser la que se edita. */
    @JSExport
    public static void selectDx(int k) {
        if (k < 0 || k >= more.size()) return;
        Params.Dx other = params.dxMore.get(k);
        Src os = more.get(k);
        params.dxMore.set(k, params.primaryDx());
        more.set(k, new Src(dxSrc, dxMask));
        params.setPrimaryDx(other);
        dxSrc = os.id; dxMask = os.mask;
        auxKey = "";
    }

    /** Quita la capa que se edita; la de más arriba que quede pasa a editarse. */
    @JSExport
    public static void removeDx() {
        dxSrc = -1; dxMask = null; params.dxOn = false;
        if (!more.isEmpty()) {
            int best = 0;
            for (int k = 1; k < params.dxMore.size(); k++) if (params.dxMore.get(k).z > params.dxMore.get(best).z) best = k;
            Params.Dx d = params.dxMore.remove(best);
            Src sr = more.remove(best);
            params.setPrimaryDx(d);
            dxSrc = sr.id; dxMask = sr.mask;
        }
        auxKey = "";
    }

    /** Sube (1) o baja (-1) la capa que se edita un lugar. */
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

    /** Capas de abajo hacia arriba: -1 = la que se edita, k = params.dxMore[k]. */
    @JSExport
    @JSByRef
    public static int[] dxOrder() {
        ArrayList<int[]> l = new ArrayList<>();
        if (params.dxOn && dxSrc >= 0) l.add(new int[]{-1, params.dxZ});
        for (int k = 0; k < params.dxMore.size() && k < more.size(); k++) l.add(new int[]{k, params.dxMore.get(k).z});
        sortZ(l);
        int[] o = new int[l.size()];
        for (int i = 0; i < o.length; i++) o[i] = l.get(i)[0];
        return o;
    }

    private static void sortZ(ArrayList<int[]> l) {
        for (int i = 1; i < l.size(); i++) for (int j = i; j > 0 && l.get(j - 1)[1] > l.get(j)[1]; j--) { int[] t = l.get(j); l.set(j, l.get(j - 1)); l.set(j - 1, t); }
    }

    private static final class Layer {
        final Params.Dx d; final int src; final Mask mask;
        Layer(Params.Dx d, int src, Mask mask) { this.d = d; this.src = src; this.mask = mask; }
    }

    /** Las capas encendidas, de abajo hacia arriba (como Session.dxLayers). */
    private static ArrayList<Layer> layers(Params p) {
        ArrayList<Layer> l = new ArrayList<>();
        if (p.dxOn && dxSrc >= 0) l.add(new Layer(p.primaryDx(), dxSrc, dxMask));
        for (int k = 0; k < p.dxMore.size() && k < more.size(); k++) {
            Params.Dx d = p.dxMore.get(k);
            if (d.on) l.add(new Layer(d, more.get(k).id, more.get(k).mask));
        }
        for (int i = 1; i < l.size(); i++) for (int j = i; j > 0 && l.get(j - 1).d.z > l.get(j).d.z; j--) { Layer t = l.get(j); l.set(j, l.get(j - 1)); l.set(j - 1, t); }
        return l;
    }

    // ------------------------------------------------------------------ máscaras

    /** 0 = sujeto, 1 = borrador de la segunda foto. Copia la máscara antes de pintar (para deshacer). */
    @JSExport
    public static void beginStroke(int which) {
        if (which == 0) subject = subject == null ? new Mask(pw, ph) : subject.copy();
        else dxMask = dxMask == null ? Mask.filled(pw, ph, 255) : dxMask.copy();
        if (which != 0 && dxMask == null) return;
        strokeBase = (which == 0 ? subject : dxMask).a.clone();
        auxKey = "";
    }

    private static byte[] strokeBase;

    /** Un toque del pincel en píxeles de la vista previa. op = opacidad del trazo (0..1). */
    @JSExport
    public static void dab(int which, float cx, float cy, float radius, boolean add, float op) {
        Mask m = which == 0 ? subject : dxMask;
        if (m == null) return;
        m.dab(cx, cy, radius, add, 0.9f, strokeBase, op);
        auxKey = "";
    }

    @JSExport
    public static boolean hasSubject() { return subject != null && !subject.isEmpty(); }

    @JSExport
    public static void invertSubject() {
        subject = subject == null ? new Mask(pw, ph) : subject.copy();
        subject.invert(); auxKey = "";
    }

    @JSExport
    public static void clearSubject() { subject = null; auxKey = ""; }

    @JSExport
    public static void clearDxMask() { dxMask = null; auxKey = ""; }

    /** Detección por colores (la de antes). */
    @JSExport
    public static boolean detectColor() {
        Mask m = Segmenter.detect(base, pw, ph, pw, ph);
        if (m == null || m.isEmpty()) return false;
        subject = m; auxKey = ""; return true;
    }

    /** Carga la IA de tocar (archivo magic.rseg). */
    @JSExport
    public static String loadNet(@JSByRef byte[] data) {
        try { net = new SegNet(new ByteArrayInputStream(data)); return ""; }
        catch (Throwable t) { net = null; return String.valueOf(t.getMessage()); }
    }

    @JSExport public static boolean netReady() { return net != null; }

    /** La IA recorta al sujeto que está donde se tocó (tx, ty en 0..1 sobre la foto sin recortar). */
    @JSExport
    public static boolean detectTap(float tx, float ty) {
        if (net == null) return false;
        Mask m = AiSeg.detectTap(base, pw, ph, net, tx, ty);
        if (m == null || m.isEmpty()) return false;
        subject = m; auxKey = ""; return true;
    }

    /** La máscara para dibujarla encima (0..255). which 0 = sujeto como se usa (con Suavizar y Borde), 2 = sujeto exacto, 1 = borrador. */
    @JSExport
    @JSByRef
    public static byte[] maskBytes(int which) {
        Mask m = which == 1 ? dxMask : (which == 2 ? subject : effSubject(subject, params));
        return m == null ? new byte[0] : m.a;
    }

    private static Mask featherSrc, featherOut; private static int featherR = -1, featherD;

    static Mask effSubject(Mask subj, Params p) {
        if (subj == null) return null;
        int r = p.subFeather > 0 ? subj.featherRadius(p.subFeather) : 0;
        if (r < 2) r = 0;
        int d = subj.edgeShift(p.subEdge);
        if (r == 0 && d == 0) return subj;
        if (subj == featherSrc && r == featherR && d == featherD && featherOut != null) return featherOut;
        Mask out = subj.shifted(d);
        if (r > 0) out = out.featheredOut(r);
        featherSrc = subj; featherR = r; featherD = d; featherOut = out;
        return out;
    }

    // ------------------------------------------------------------------ vista previa

    /** Etapa 1 (todo menos recorte y efectos de cuadro) sobre la vista previa o la rápida. */
    @JSExport
    @JSByRef
    public static int[] stage1(boolean draft) {
        Params p = params;
        Mask subj = effSubject(subject, p);
        int w = draft ? dw : pw, h = draft ? dh : ph;
        int[] src = draft ? baseDraft : base;
        Engine.Prep q = Engine.prepare(p);
        // doble exposición: todas las capas se mezclan primero sobre la base (Session 2.7)
        StringBuilder sig = new StringBuilder();
        int[] comp = src;
        for (Layer e : layers(p)) {
            int[][] px = dxPx.get(e.src);
            if (px == null) continue;
            Params.Dx d = e.d;
            comp = Pipeline.composite(Engine.forDx(d.blend, d.opacity / 100f, d.inside), comp, px[draft ? 1 : 0], w, h, e.mask, subj);
            sig.append(e.src).append(':').append(dxPxKey.get(e.src)).append(':').append(d.blend).append(':').append(d.opacity)
                .append(':').append(d.inside).append(':').append(System.identityHashCode(e.mask)).append(';');
        }
        float blur = Math.max(p.subject.blur, p.background.blur);
        String ak = sig + "|" + (blur > 0) + "|" + System.identityHashCode(subj)
            + "|fx" + (p.glow > 0 ? p.glowSize : -1) + ":" + (p.halation > 0) + ":" + (p.stars > 0) + ":" + (p.motion > 0)
            + "|" + w;
        Aux a = aux;
        if (!ak.equals(auxKey) || a == null) {
            a = Aux.build(comp, w, h, true, blur > 0 ? 1 : 0);
            if (p.usesFx()) Fx.buildMaps(a, comp, w, h, p);
            aux = a; auxKey = draft ? "" : ak;
        }
        return Pipeline.stage1(q, comp, null, w, h, null, subj, a);
    }

    /** ¿Hace falta el paso de cuadro (aberración, enfoque, viñeta, grano, textura, barras, destello, fugas, neblina)? */
    @JSExport
    public static boolean needsFrame() {
        Engine.Prep q = Engine.prepare(params);
        return Engine.hasFrameEffects(q) || params.rgbSplit > 0 || Sharp.active(q);
    }

    /** Efectos del cuadro final ya recortado (fw×fh) que salió de una foto de srcW×srcH. */
    @JSExport
    @JSByRef
    public static int[] frame(@JSByRef int[] px, int fw, int fh, int srcW, int srcH) {
        Params p = params;
        Engine.Prep q = Engine.prepare(p);
        Mask subj = effSubject(subject, p);
        if (subj != null && ((p.fxProtect & (8 | 32 | 64 | 128)) != 0 || (p.hpSubject && p.hpAmount > 0))) {
            q.fSubj = subj; q.fInv = Geometry.invert(Geometry.frameTransform(srcW, srcH, p)); q.fPw = srcW; q.fPh = srcH;
        }
        int[] out = px;
        if (p.rgbSplit > 0) {
            int[] o2 = new int[out.length];
            Fx.rgbSplit(q, out, 0, fh, fw, fh, o2, 0, fh);
            out = o2;
        }
        if (Sharp.active(q)) {
            int[] o3 = new int[out.length];
            Sharp.apply(q, out, 0, fh, fw, fh, o3, 0, fh);
            out = o3;
        }
        if (out == px) out = px.clone();
        Pipeline.frame(q, out, fw, fh);
        return out;
    }

    // ------------------------------------------------------------------ guardar a tamaño completo

    @JSExport
    public static void exportBegin(int W, int H) {
        Params p = params;
        exportQ = Engine.prepare(p);
        exportSubj = effSubject(subject, p);
        if (exportSubj != null && ((p.fxProtect & (8 | 32 | 64 | 128)) != 0 || (p.hpSubject && p.hpAmount > 0))) {
            exportQ.fSubj = exportSubj; exportQ.fInv = Geometry.invert(Geometry.frameTransform(W, H, p)); exportQ.fPw = W; exportQ.fPh = H;
        }
        if (aux == null || !auxKey.endsWith("|" + pw)) stage1(false);   // los mapas se sacan de la vista previa, como en Android
        exportLayers = layers(p);
    }

    private static ArrayList<Layer> exportLayers = new ArrayList<>();

    @JSExport public static int exportLayerCount() { return exportLayers.size(); }
    @JSExport public static int exportLayerSrc(int i) { return exportLayers.get(i).src; }

    /** Colocación de la capa i: {cx, cy, escala, giro}. */
    @JSExport
    @JSByRef
    public static float[] exportLayerGeom(int i) {
        Params.Dx d = exportLayers.get(i).d;
        return new float[]{d.cx, d.cy, d.scale, d.angle};
    }

    /** Mezcla la capa i sobre una franja de la foto completa (filas y0..y0+rows de H). */
    @JSExport
    @JSByRef
    public static int[] exportComposite(int i, @JSByRef int[] basePx, @JSByRef int[] dxBand, int W, int rows, int y0, int H) {
        Layer e = exportLayers.get(i);
        return Engine.compositeBand(Engine.forDx(e.d.blend, e.d.opacity / 100f, e.d.inside), basePx, dxBand, W, rows, y0, W, H, e.mask, exportSubj);
    }

    /** Una franja de la etapa 1: raw tiene rowsIn filas (con m0/m1 filas de margen) desde la fila from. */
    @JSExport
    @JSByRef
    public static int[] exportBand(@JSByRef int[] raw, int W, int rowsIn, int m0, int m1, int from, int H) {
        int[] out = new int[(rowsIn - m0 - m1) * W];
        Pipeline.band(exportQ, raw, null, W, rowsIn, m0, m1, from, W, H, null, exportSubj, aux, out);
        return out;
    }

    @JSExport public static int rgbMargin(int fw, int fh) { return params.rgbSplit > 0 ? Fx.rgbMargin(exportQ, fw, fh) : 0; }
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
