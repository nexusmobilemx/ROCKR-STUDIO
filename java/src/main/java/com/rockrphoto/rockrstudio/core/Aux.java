package com.rockrphoto.rockrstudio.core;

/**
 * Mapas pequeños que se calculan una vez desde la vista previa y se usan igual al guardar:
 * luminancia desenfocada (para claridad) y foto desenfocada (para el fondo).
 */
public final class Aux {
    public float[] luma; public int lw, lh;
    public int[] blur; public int bw, bh;
    // Efectos de concierto (ver Fx)
    public float ux = 1, uy = 1;                 // ancho y alto / lado largo
    public float[] glow; public int gw, gh; public float glowSize;
    public float[] halo; public int hw, hh;
    public float[] starX, starY, starI, starC; public boolean starsFound;
    public int[] mo; public float[] moSq; public int mw, mh;

    /** @param px imagen ya mezclada con la doble exposición, w×h */
    public static Aux build(int[] px, int w, int h, boolean needLuma, float blurAmount) {
        Aux a = new Aux();
        if (needLuma) {
            int lw = Math.max(1, Math.round(w * 96f / Math.max(w, h)));
            int lh = Math.max(1, Math.round(h * 96f / Math.max(w, h)));
            int[] small = downscale(px, w, h, lw, lh);
            float[] l = new float[lw * lh];
            for (int i = 0; i < l.length; i++) {
                int c = small[i];
                l[i] = (0.299f * ((c >> 16) & 255) + 0.587f * ((c >> 8) & 255) + 0.114f * (c & 255)) / 255f;
            }
            boxBlurF(l, lw, lh, 2); boxBlurF(l, lw, lh, 2);
            a.luma = l; a.lw = lw; a.lh = lh;
        }
        if (blurAmount > 0) {
            int bw = Math.max(1, Math.round(w * 480f / Math.max(w, h)));
            int bh = Math.max(1, Math.round(h * 480f / Math.max(w, h)));
            int[] small = downscale(px, w, h, bw, bh);
            int r = Math.max(1, Math.round(480 * 0.022f));
            for (int k = 0; k < 3; k++) boxBlurRGB(small, bw, bh, r);
            a.blur = small; a.bw = bw; a.bh = bh;
        }
        return a;
    }

    public float sampleLuma(float nx, float ny) {
        float x = nx * lw - 0.5f, y = ny * lh - 0.5f;
        int x0 = (int) Math.floor(x), y0 = (int) Math.floor(y);
        float fx = x - x0, fy = y - y0;
        int ax = cl(x0, lw), bx = cl(x0 + 1, lw), ay = cl(y0, lh), by = cl(y0 + 1, lh);
        float t = luma[ay * lw + ax] + (luma[ay * lw + bx] - luma[ay * lw + ax]) * fx;
        float b = luma[by * lw + ax] + (luma[by * lw + bx] - luma[by * lw + ax]) * fx;
        return t + (b - t) * fy;
    }

    public int sampleBlur(float nx, float ny) {
        float x = nx * bw - 0.5f, y = ny * bh - 0.5f;
        int x0 = (int) Math.floor(x), y0 = (int) Math.floor(y);
        float fx = x - x0, fy = y - y0;
        int ax = cl(x0, bw), bx = cl(x0 + 1, bw), ay = cl(y0, bh), by = cl(y0 + 1, bh);
        int c00 = blur[ay * bw + ax], c10 = blur[ay * bw + bx], c01 = blur[by * bw + ax], c11 = blur[by * bw + bx];
        int out = 0xFF000000;
        for (int sh = 0; sh <= 16; sh += 8) {
            float v00 = (c00 >> sh) & 255, v10 = (c10 >> sh) & 255, v01 = (c01 >> sh) & 255, v11 = (c11 >> sh) & 255;
            float t = v00 + (v10 - v00) * fx, b = v01 + (v11 - v01) * fx;
            out |= Math.round(t + (b - t) * fy) << sh;
        }
        return out;
    }

    private static int cl(int v, int n) { return v < 0 ? 0 : (v >= n ? n - 1 : v); }

    /** Reducción por promedio de área. */
    public static int[] downscale(int[] px, int w, int h, int nw, int nh) {
        int[] out = new int[nw * nh];
        for (int y = 0; y < nh; y++) {
            int sy0 = y * h / nh, sy1 = Math.max(sy0 + 1, (y + 1) * h / nh);
            for (int x = 0; x < nw; x++) {
                int sx0 = x * w / nw, sx1 = Math.max(sx0 + 1, (x + 1) * w / nw);
                long r = 0, g = 0, b = 0; int n = 0;
                for (int yy = sy0; yy < sy1; yy++) {
                    int o = yy * w;
                    for (int xx = sx0; xx < sx1; xx++) {
                        int c = px[o + xx];
                        r += (c >> 16) & 255; g += (c >> 8) & 255; b += c & 255; n++;
                    }
                }
                out[y * nw + x] = 0xFF000000 | (int) (r / n) << 16 | (int) (g / n) << 8 | (int) (b / n);
            }
        }
        return out;
    }

    static void boxBlurF(float[] a, int w, int h, int r) {
        float[] t = new float[a.length];
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            float s = 0; int n = 0;
            for (int k = -r; k <= r; k++) { int xx = x + k; if (xx < 0 || xx >= w) continue; s += a[y * w + xx]; n++; }
            t[y * w + x] = s / n;
        }
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            float s = 0; int n = 0;
            for (int k = -r; k <= r; k++) { int yy = y + k; if (yy < 0 || yy >= h) continue; s += t[yy * w + x]; n++; }
            a[y * w + x] = s / n;
        }
    }

    static void boxBlurRGB(int[] a, int w, int h, int r) {
        int[] t = new int[a.length];
        pass(a, t, w, h, r, true);
        pass(t, a, w, h, r, false);
    }

    private static void pass(int[] src, int[] dst, int w, int h, int r, boolean horiz) {
        int len = horiz ? w : h, lines = horiz ? h : w;
        for (int line = 0; line < lines; line++) {
            long sr = 0, sg = 0, sb = 0;
            int n = 0;
            for (int k = -r; k <= r; k++) {
                int i = Math.max(0, Math.min(len - 1, k));
                int c = src[horiz ? line * w + i : i * w + line];
                sr += (c >> 16) & 255; sg += (c >> 8) & 255; sb += c & 255; n++;
            }
            for (int i = 0; i < len; i++) {
                dst[horiz ? line * w + i : i * w + line] = 0xFF000000 | (int) (sr / n) << 16 | (int) (sg / n) << 8 | (int) (sb / n);
                int out = Math.max(0, Math.min(len - 1, i - r));
                int in = Math.max(0, Math.min(len - 1, i + r + 1));
                int co = src[horiz ? line * w + out : out * w + line];
                int ci = src[horiz ? line * w + in : in * w + line];
                sr += ((ci >> 16) & 255) - ((co >> 16) & 255);
                sg += ((ci >> 8) & 255) - ((co >> 8) & 255);
                sb += (ci & 255) - (co & 255);
            }
        }
    }
}
