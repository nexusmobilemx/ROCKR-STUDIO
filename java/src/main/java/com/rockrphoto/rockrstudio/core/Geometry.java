package com.rockrphoto.rockrstudio.core;

/**
 * Recorte, enderezar y giros. Todo se calcula como una transformación afín
 * {a, b, c, d, e, f}: x' = a·x + b·y + c ; y' = d·x + e·y + f.
 */
public final class Geometry {
    private Geometry() {}

    /** Nombres en vertical y en horizontal. */
    public static final String[] ASPECT_NAMES = {"Libre", "Original", "1:1", "4:5", "3:4", "2:3", "9:16", "Cine 1:2.39"};
    public static final String[] ASPECT_NAMES_H = {"Libre", "Original", "1:1", "5:4", "4:3", "3:2", "16:9", "Cine 2.39:1"};
    /** Ancho/alto en vertical. 0 = libre, -1 = proporción original. En horizontal se invierte. */
    public static final float[] ASPECT_RATIOS = {0f, -1f, 1f, 0.8f, 0.75f, 2f / 3f, 9f / 16f, 1f / 2.39f};

    public static String aspectName(int i, boolean landscape) {
        return (landscape ? ASPECT_NAMES_H : ASPECT_NAMES)[i];
    }

    public static int[] rotatedSize(int w, int h, int rot90) {
        return (rot90 & 1) == 0 ? new int[]{w, h} : new int[]{h, w};
    }

    /** Escala para que la foto girada cubra todo el lienzo (sin esquinas vacías). */
    public static double coverScale(int cw, int ch, double deg) {
        double a = Math.toRadians(Math.abs(deg));
        double cos = Math.cos(a), sin = Math.sin(a);
        return Math.max((cw * cos + ch * sin) / cw, (cw * sin + ch * cos) / ch);
    }

    /** Foto orientada (w×h) → lienzo girado y enderezado (W'×H'), sin recortar. */
    public static double[] canvasTransform(int w, int h, Params p) {
        int[] c = rotatedSize(w, h, p.rot90);
        double s = coverScale(c[0], c[1], p.straighten);
        double ang = Math.toRadians(p.straighten + 90.0 * (p.rot90 & 3));
        double cos = Math.cos(ang) * s, sin = Math.sin(ang) * s;
        // T(cw/2,ch/2) · S·R · T(-w/2,-h/2)
        double a = cos, b = -sin, d = sin, e = cos;
        double cx = -w / 2.0, cy = -h / 2.0;
        double tc = a * cx + b * cy + c[0] / 2.0;
        double tf = d * cx + e * cy + c[1] / 2.0;
        return new double[]{a, b, tc, d, e, tf};
    }

    /** Tamaño del cuadro final en píxeles para una foto de w×h. */
    public static int[] frameSize(int w, int h, Params p) {
        int[] c = rotatedSize(w, h, p.rot90);
        int fw = Math.max(1, (int) Math.round((p.cropR - p.cropL) * c[0]));
        int fh = Math.max(1, (int) Math.round((p.cropB - p.cropT) * c[1]));
        return new int[]{fw, fh};
    }

    /** Foto orientada → cuadro final recortado. */
    public static double[] frameTransform(int w, int h, Params p) {
        int[] c = rotatedSize(w, h, p.rot90);
        double[] m = canvasTransform(w, h, p);
        m[2] -= p.cropL * c[0];
        m[5] -= p.cropT * c[1];
        return m;
    }

    public static boolean isIdentity(Params p) {
        return p.rot90 == 0 && p.straighten == 0 && p.cropL == 0 && p.cropT == 0 && p.cropR == 1 && p.cropB == 1;
    }

    /** Ratio pedido para el lienzo W'×H' (0 si es libre). */
    public static float ratioFor(int aspect, boolean landscape, int cw, int ch) {
        float r = ASPECT_RATIOS[Math.max(0, Math.min(ASPECT_RATIOS.length - 1, aspect))];
        if (r < 0) return cw / (float) ch;
        if (r > 0 && landscape) return 1f / r;
        return r;
    }

    /** Pone en p el recorte centrado más grande con esa proporción. */
    public static void fitCrop(Params p, int w, int h) {
        int[] c = rotatedSize(w, h, p.rot90);
        float r = ratioFor(p.aspect, p.aspectLandscape, c[0], c[1]);
        if (r <= 0) { p.cropL = 0; p.cropT = 0; p.cropR = 1; p.cropB = 1; return; }
        float canvasR = c[0] / (float) c[1];
        float nw, nh;
        if (r > canvasR) { nw = 1f; nh = canvasR / r; } else { nh = 1f; nw = r / canvasR; }
        p.cropL = (1 - nw) / 2f; p.cropR = p.cropL + nw;
        p.cropT = (1 - nh) / 2f; p.cropB = p.cropT + nh;
    }

    public static double[] invert(double[] m) {
        double det = m[0] * m[4] - m[1] * m[3];
        double ia = m[4] / det, ib = -m[1] / det, id = -m[3] / det, ie = m[0] / det;
        double ic = -(ia * m[2] + ib * m[5]);
        double iff = -(id * m[2] + ie * m[5]);
        return new double[]{ia, ib, ic, id, ie, iff};
    }

    public static double[] apply(double[] m, double x, double y) {
        return new double[]{m[0] * x + m[1] * y + m[2], m[3] * x + m[4] * y + m[5]};
    }
}
