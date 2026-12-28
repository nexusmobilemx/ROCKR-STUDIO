package com.rockrphoto.rockrstudio.core;

/**
 * Detección del sujeto sin internet y sin librerías: toma los bordes de la foto como fondo
 * y el centro como sujeto, aprende los colores de cada uno, los afina varias vueltas y se
 * queda con la figura principal. Funciona mejor cuando el músico se separa del fondo por luz
 * o color; el pincel corrige el resto.
 */
public final class Segmenter {
    private Segmenter() {}

    private static final int BINS = 512;

    public static Mask detect(int[] px, int w, int h, int outW, int outH) {
        float sc = 160f / Math.max(w, h);
        int sw = Math.max(8, Math.round(w * sc)), sh = Math.max(8, Math.round(h * sc));
        int[] s = Aux.downscale(px, w, h, sw, sh);
        int n = sw * sh;
        int[] bin = new int[n];
        for (int i = 0; i < n; i++) bin[i] = binOf(s[i]);

        float[] prior = new float[n];
        boolean[] bgSeed = new boolean[n], fgSeed = new boolean[n];
        for (int y = 0; y < sh; y++) {
            float ny = (y + 0.5f) / sh;
            for (int x = 0; x < sw; x++) {
                float nx = (x + 0.5f) / sw;
                int i = y * sw + x;
                float dx = (nx - 0.5f) / 0.30f, dy = (ny - 0.55f) / 0.42f;
                prior[i] = (float) Math.exp(-(dx * dx + dy * dy) / 2);
                boolean border = ny < 0.07f || nx < 0.07f || nx > 0.93f
                    || (ny > 0.93f && (nx < 0.22f || nx > 0.78f));
                bgSeed[i] = border;
                float ex = (nx - 0.5f) / 0.20f, ey = (ny - 0.55f) / 0.30f;
                fgSeed[i] = ex * ex + ey * ey < 1f;
            }
        }

        float[] score = new float[n];
        float[] hf = new float[BINS], hb = new float[BINS];
        for (int i = 0; i < n; i++) score[i] = fgSeed[i] ? 0.75f : (bgSeed[i] ? 0.1f : 0.4f);

        for (int it = 0; it < 4; it++) {
            java.util.Arrays.fill(hf, 0.5f);
            java.util.Arrays.fill(hb, 0.5f);
            for (int i = 0; i < n; i++) {
                float f = bgSeed[i] ? 0f : score[i];
                float b = fgSeed[i] && it == 0 ? 0f : 1f - score[i];
                if (bgSeed[i]) b = 2f;
                if (fgSeed[i]) f += it == 0 ? 1f : 0.3f;
                hf[bin[i]] += f * f;
                hb[bin[i]] += b * b;
            }
            smoothHist(hf); smoothHist(hb);
            float tf = 0, tb = 0;
            for (int k = 0; k < BINS; k++) { tf += hf[k]; tb += hb[k]; }
            for (int i = 0; i < n; i++) {
                float pf = hf[bin[i]] / tf, pb = hb[bin[i]] / tb;
                float sc0 = pf / (pf + pb);
                float l = logit(sc0) + 2.2f * (prior[i] - 0.45f);
                score[i] = 1f / (1f + (float) Math.exp(-l));
            }
            blur(score, sw, sh, 1);
        }

        boolean[] fg = new boolean[n];
        for (int i = 0; i < n; i++) fg[i] = score[i] > 0.5f;
        keepMainShapes(fg, prior, sw, sh);
        fillHoles(fg, sw, sh);

        float[] small = new float[n];
        for (int i = 0; i < n; i++) small[i] = fg[i] ? 1f : 0f;
        blur(small, sw, sh, 1);

        // A tamaño de la vista previa, el borde se acomoda a los colores
        Mask out = new Mask(outW, outH);
        float tf = 0, tb = 0;
        for (int k = 0; k < BINS; k++) { tf += hf[k]; tb += hb[k]; }
        for (int y = 0; y < outH; y++) {
            float ny = (y + 0.5f) / outH;
            int sy = Math.min(h - 1, (int) (ny * h));
            for (int x = 0; x < outW; x++) {
                float nx = (x + 0.5f) / outW;
                float m = sampleF(small, sw, sh, nx, ny);
                if (m > 0.04f && m < 0.96f) {
                    int c = px[sy * w + Math.min(w - 1, (int) (nx * w))];
                    int b = binOf(c);
                    float pf = hf[b] / tf, pb = hb[b] / tb;
                    float cs = pf / (pf + pb);
                    m = Engine.clamp01(m + (cs - 0.5f) * 0.9f * (1 - Math.abs(2 * m - 1)));
                    m = Engine.smooth(0.3f, 0.7f, m);
                }
                out.a[y * outW + x] = (byte) Math.round(m * 255);
            }
        }
        featherMask(out, Math.max(1, Math.round(Math.max(outW, outH) * 0.002f)));
        return out;
    }

    private static int binOf(int c) {
        return (((c >> 16) & 255) >> 5) << 6 | (((c >> 8) & 255) >> 5) << 3 | ((c & 255) >> 5);
    }

    private static float logit(float p) {
        p = Math.max(0.001f, Math.min(0.999f, p));
        return (float) Math.log(p / (1 - p));
    }

    private static void smoothHist(float[] h) {
        float[] t = h.clone();
        for (int r = 0; r < 8; r++) for (int g = 0; g < 8; g++) for (int b = 0; b < 8; b++) {
            float s = 0, wsum = 0;
            for (int dr = -1; dr <= 1; dr++) for (int dg = -1; dg <= 1; dg++) for (int db = -1; db <= 1; db++) {
                int rr = r + dr, gg = g + dg, bb = b + db;
                if (rr < 0 || gg < 0 || bb < 0 || rr > 7 || gg > 7 || bb > 7) continue;
                float wgt = (dr == 0 && dg == 0 && db == 0) ? 4f : 1f;
                s += t[rr << 6 | gg << 3 | bb] * wgt; wsum += wgt;
            }
            h[r << 6 | g << 3 | b] = s / wsum;
        }
    }

    static void blur(float[] a, int w, int h, int r) {
        Aux.boxBlurF(a, w, h, r);
    }

    private static float sampleF(float[] a, int w, int h, float nx, float ny) {
        float x = nx * w - 0.5f, y = ny * h - 0.5f;
        int x0 = (int) Math.floor(x), y0 = (int) Math.floor(y);
        float fx = x - x0, fy = y - y0;
        int ax = cl(x0, w), bx = cl(x0 + 1, w), ay = cl(y0, h), by = cl(y0 + 1, h);
        float t = a[ay * w + ax] + (a[ay * w + bx] - a[ay * w + ax]) * fx;
        float b = a[by * w + ax] + (a[by * w + bx] - a[by * w + ax]) * fx;
        return t + (b - t) * fy;
    }

    private static int cl(int v, int n) { return v < 0 ? 0 : (v >= n ? n - 1 : v); }

    /** Se queda con la figura más importante (grande y cerca del centro) y las que se le parecen en tamaño. */
    private static void keepMainShapes(boolean[] fg, float[] prior, int w, int h) {
        int n = w * h;
        int[] label = new int[n];
        java.util.ArrayList<float[]> stats = new java.util.ArrayList<>(); // {area, peso}
        int[] stack = new int[n];
        int next = 0;
        for (int i = 0; i < n; i++) {
            if (!fg[i] || label[i] != 0) continue;
            next++;
            int sp = 0; stack[sp++] = i; label[i] = next;
            float area = 0, weight = 0;
            while (sp > 0) {
                int p = stack[--sp];
                area++; weight += prior[p];
                int x = p % w, y = p / w;
                if (x > 0 && fg[p - 1] && label[p - 1] == 0) { label[p - 1] = next; stack[sp++] = p - 1; }
                if (x < w - 1 && fg[p + 1] && label[p + 1] == 0) { label[p + 1] = next; stack[sp++] = p + 1; }
                if (y > 0 && fg[p - w] && label[p - w] == 0) { label[p - w] = next; stack[sp++] = p - w; }
                if (y < h - 1 && fg[p + w] && label[p + w] == 0) { label[p + w] = next; stack[sp++] = p + w; }
            }
            stats.add(new float[]{area, weight});
        }
        if (stats.isEmpty()) return;
        float best = 0;
        for (float[] s : stats) best = Math.max(best, s[1]);
        for (int i = 0; i < n; i++) {
            if (label[i] == 0) continue;
            float[] s = stats.get(label[i] - 1);
            if (s[1] < best * 0.25f) fg[i] = false;
        }
    }

    /** Rellena huecos cerrados dentro de la figura. */
    private static void fillHoles(boolean[] fg, int w, int h) {
        int n = w * h;
        boolean[] outside = new boolean[n];
        int[] stack = new int[n];
        int sp = 0;
        for (int i = 0; i < n; i++) {
            int x = i % w, y = i / w;
            boolean edge = x == 0 || y == 0 || x == w - 1 || y == h - 1;
            if (edge && !fg[i]) { outside[i] = true; stack[sp++] = i; }
        }
        while (sp > 0) {
            int p = stack[--sp];
            int x = p % w, y = p / w;
            if (x > 0) sp = visit(p - 1, fg, outside, stack, sp);
            if (x < w - 1) sp = visit(p + 1, fg, outside, stack, sp);
            if (y > 0) sp = visit(p - w, fg, outside, stack, sp);
            if (y < h - 1) sp = visit(p + w, fg, outside, stack, sp);
        }
        for (int i = 0; i < n; i++) if (!fg[i] && !outside[i]) fg[i] = true;
    }

    private static int visit(int q, boolean[] fg, boolean[] outside, int[] stack, int sp) {
        if (!fg[q] && !outside[q]) { outside[q] = true; stack[sp++] = q; }
        return sp;
    }

    private static void featherMask(Mask m, int r) {
        float[] f = new float[m.a.length];
        for (int i = 0; i < f.length; i++) f[i] = (m.a[i] & 255) / 255f;
        Aux.boxBlurF(f, m.w, m.h, r);
        for (int i = 0; i < f.length; i++) m.a[i] = (byte) Math.round(f[i] * 255);
    }
}
