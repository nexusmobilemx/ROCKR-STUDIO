package com.rockrphoto.rockrstudio.core;

/**
 * Enfoque (paso alto, como en Photoshop): la foto menos una copia desenfocada deja solo las orillas;
 * esas orillas se suman a la luz (no al color) para dar nitidez sin halos de color.
 * Va sobre el cuadro final, antes del grano. Trabaja por franjas con filas de margen.
 */
public final class Sharp {
    private Sharp() {}

    public static boolean active(Engine.Prep q) { return q.hp > 0; }

    /** Radio del desenfoque en píxeles de este cuadro (el control 1..10 se escala con el tamaño de la foto). */
    static int radiusPx(Engine.Prep q, int fw, int fh) {
        float r = q.hpRadius * Math.max(fw, fh) / 2400f;
        return Math.max(1, Math.round(r));
    }

    /** Filas extra que necesita arriba y abajo de cada franja. */
    public static int margin(Engine.Prep q, int fw, int fh) { return 3 * radiusPx(q, fw, fh) + 1; }

    /**
     * src: srcRows filas del cuadro desde la fila s0. Escribe en dst las filas [y0, y0+rows).
     */
    public static void apply(Engine.Prep q, int[] src, int s0, int srcRows, int fw, int fh, int[] dst, int y0, int rows) {
        int n = fw * srcRows;
        float[] lum = new float[n];
        for (int i = 0; i < n; i++) {
            int c = src[i];
            lum[i] = (0.299f * ((c >> 16) & 255) + 0.587f * ((c >> 8) & 255) + 0.114f * (c & 255)) / 255f;
        }
        int r = radiusPx(q, fw, fh);
        float[] blur = lum.clone();
        float[] tmp = new float[n];
        for (int k = 0; k < 3; k++) {            // tres cajas ≈ gaussiano
            boxH(blur, tmp, fw, srcRows, r);
            boxV(tmp, blur, fw, srcRows, r);
        }
        float amt = q.hp * (q.hpStrong ? 3.2f : 1.6f);
        float thr = 1.5f / 255f;                 // no levanta el ruido fino
        for (int yy = 0; yy < rows; yy++) {
            int y = y0 + yy;
            int sr = y - s0;
            int so = sr * fw, dout = yy * fw;
            for (int x = 0; x < fw; x++) {
                int i = so + x;
                int c = src[i];
                float L = lum[i];
                float h = L - blur[i];
                float ah = Math.abs(h);
                if (ah <= thr) { dst[dout + x] = c; continue; }
                h = (h > 0 ? ah - thr : thr - ah);
                // más en medios tonos, poco en sombras profundas (ahí vive el ruido) y en luces quemadas
                float w = Engine.smooth(0.02f, 0.18f, L) * (q.hpStrong ? (1f - Math.abs(2 * L - 1) * 0.5f) : 1f);
                if (q.hpSubj) w *= q.frameSubj(x + 0.5f, y + 0.5f);
                float dl = h * amt * w * 255f;
                if (dl == 0) { dst[dout + x] = c; continue; }
                int rr = clamp(((c >> 16) & 255) + dl), gg = clamp(((c >> 8) & 255) + dl), bb = clamp((c & 255) + dl);
                dst[dout + x] = (c & 0xFF000000) | (rr << 16) | (gg << 8) | bb;
            }
        }
    }

    private static int clamp(float v) { int i = Math.round(v); return i < 0 ? 0 : (i > 255 ? 255 : i); }

    private static void boxH(float[] a, float[] o, int w, int h, int r) {
        for (int y = 0; y < h; y++) {
            int b = y * w; float s = 0; int cnt = 0;
            for (int x = 0; x <= Math.min(r, w - 1); x++) { s += a[b + x]; cnt++; }
            for (int x = 0; x < w; x++) {
                o[b + x] = s / cnt;
                int add = x + r + 1, rem = x - r;
                if (add < w) { s += a[b + add]; cnt++; }
                if (rem >= 0) { s -= a[b + rem]; cnt--; }
            }
        }
    }

    private static void boxV(float[] a, float[] o, int w, int h, int r) {
        for (int x = 0; x < w; x++) {
            float s = 0; int cnt = 0;
            for (int y = 0; y <= Math.min(r, h - 1); y++) { s += a[y * w + x]; cnt++; }
            for (int y = 0; y < h; y++) {
                o[y * w + x] = s / cnt;
                int add = y + r + 1, rem = y - r;
                if (add < h) { s += a[add * w + x]; cnt++; }
                if (rem >= 0) { s -= a[rem * w + x]; cnt--; }
            }
        }
    }
}
