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
    private static int[] dxLayer, dxLayerDraft;     // segunda foto ya colocada (alfa = dónde cubre)
    private static int dxSerial;                    // cambia cuando cambia la segunda foto o su colocación
    private static Aux aux; private static String auxKey = "";
    private static SegNet net;
    private static Engine.Prep exportQ; private static Mask exportSubj;

    private static final class State {
        final String p; final Mask s; final Mask d; final int dxSer;
        State(String p, Mask s, Mask d, int dxSer) { this.p = p; this.s = s; this.d = d; this.dxSer = dxSer; }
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
        subject = null; dxMask = null; dxLayer = null; dxLayerDraft = null; dxSerial++;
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
        State s = new State(ParamsText.text(params), subject, dxMask, dxSerial);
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
        setParams(s.p); subject = s.s; dxMask = s.d;
        auxKey = "";
    }

    // ------------------------------------------------------------------ segunda foto

    /** La página dibuja la segunda foto colocada sobre un lienzo del tamaño de la vista previa (y de la rápida). */
    @JSExport
    public static void setDxLayers(@JSByRef int[] full, @JSByRef int[] draft) {
        dxLayer = full == null || full.length == 0 ? null : full.clone();
        dxLayerDraft = draft == null || draft.length == 0 ? null : draft.clone();
        auxKey = "";
    }

    @JSExport
    public static void removeDx() { dxLayer = null; dxLayerDraft = null; dxMask = null; params.dxOn = false; auxKey = ""; }

    // ------------------------------------------------------------------ máscaras

    /** 0 = sujeto, 1 = borrador de la segunda foto. Copia la máscara antes de pintar (para deshacer). */
    @JSExport
    public static void beginStroke(int which) {
        if (which == 0) subject = subject == null ? new Mask(pw, ph) : subject.copy();
        else dxMask = dxMask == null ? Mask.filled(pw, ph, 255) : dxMask.copy();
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
        int[] dx = p.dxOn ? (draft ? dxLayerDraft : dxLayer) : null;
        float blur = Math.max(p.subject.blur, p.background.blur);
        String ak = dxSerial + ":" + p.dxCx + ":" + p.dxCy + ":" + p.dxScale + ":" + p.dxAngle
            + "|" + (dx != null) + "|" + (blur > 0) + "|" + System.identityHashCode(dxMask)
            + "|" + System.identityHashCode(subj) + "|" + p.dxBlend + "|" + p.dxOpacity + "|" + p.dxInside
            + "|fx" + (p.glow > 0 ? p.glowSize : -1) + ":" + (p.halation > 0) + ":" + (p.stars > 0) + ":" + (p.motion > 0)
            + "|" + w;
        Aux a = aux;
        if (!ak.equals(auxKey) || a == null) {
            int[] comp = Pipeline.composite(q, src, dx, w, h, dxMask, subj);
            a = Aux.build(comp, w, h, true, blur > 0 ? 1 : 0);
            if (p.usesFx()) Fx.buildMaps(a, comp, w, h, p);
            aux = a; auxKey = draft ? "" : ak;
        }
        return Pipeline.stage1(q, src, dx, w, h, dxMask, subj, a);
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
    }

    /** Una franja de la etapa 1: raw tiene rowsIn filas (con m0/m1 filas de margen) desde la fila from. */
    @JSExport
    @JSByRef
    public static int[] exportBand(@JSByRef int[] raw, @JSByRef int[] dx, int W, int rowsIn, int m0, int m1, int from, int H) {
        int[] out = new int[(rowsIn - m0 - m1) * W];
        int[] d = dx == null || dx.length == 0 ? null : dx;
        Pipeline.band(exportQ, raw, d, W, rowsIn, m0, m1, from, W, H, dxMask, exportSubj, aux, out);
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
