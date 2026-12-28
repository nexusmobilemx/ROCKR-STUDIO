package com.rockrphoto.rockrstudio.core;

/** Máscara en escala de grises (0..255) que se lee con coordenadas normalizadas. */
public final class Mask {
    public final int w, h;
    public final byte[] a;

    public Mask(int w, int h) { this(w, h, new byte[w * h]); }

    public Mask(int w, int h, byte[] a) { this.w = w; this.h = h; this.a = a; }

    public static Mask filled(int w, int h, int value) {
        Mask m = new Mask(w, h);
        java.util.Arrays.fill(m.a, (byte) value);
        return m;
    }

    public Mask copy() { return new Mask(w, h, a.clone()); }

    /** Valor 0..1 con interpolación bilineal. */
    public float sample(float nx, float ny) {
        float x = nx * w - 0.5f, y = ny * h - 0.5f;
        int x0 = (int) Math.floor(x), y0 = (int) Math.floor(y);
        float fx = x - x0, fy = y - y0;
        int x1 = x0 + 1, y1 = y0 + 1;
        x0 = clampI(x0, w); x1 = clampI(x1, w); y0 = clampI(y0, h); y1 = clampI(y1, h);
        float v00 = a[y0 * w + x0] & 255, v10 = a[y0 * w + x1] & 255;
        float v01 = a[y1 * w + x0] & 255, v11 = a[y1 * w + x1] & 255;
        float top = v00 + (v10 - v00) * fx, bot = v01 + (v11 - v01) * fx;
        return (top + (bot - top) * fy) / 255f;
    }

    private static int clampI(int v, int n) { return v < 0 ? 0 : (v >= n ? n - 1 : v); }

    /**
     * Pincel redondo suave. cx, cy en píxeles de la máscara; add = true pinta sujeto (255),
     * false borra (0). hardness 0..1.
     */
    public void dab(float cx, float cy, float radius, boolean add, float strength) { dab(cx, cy, radius, add, strength, null, 1f); }

    /**
     * Igual, con opacidad por trazo: base es la máscara al empezar el trazo y op (0..1) cuánto puede cambiar
     * en ese trazo (pasar varias veces por el mismo lugar no lo llena más que op).
     */
    public void dab(float cx, float cy, float radius, boolean add, float strength, byte[] base, float op) {
        int x0 = Math.max(0, (int) (cx - radius - 1)), x1 = Math.min(w - 1, (int) (cx + radius + 1));
        int y0 = Math.max(0, (int) (cy - radius - 1)), y1 = Math.min(h - 1, (int) (cy + radius + 1));
        float inner = radius * 0.45f;
        for (int y = y0; y <= y1; y++) {
            for (int x = x0; x <= x1; x++) {
                float dx = x + 0.5f - cx, dy = y + 0.5f - cy;
                float d = (float) Math.sqrt(dx * dx + dy * dy);
                if (d > radius) continue;
                float t = d <= inner ? 1f : 1f - Engine.smooth(inner, radius, d);
                t *= strength;
                int i = y * w + x;
                int cur = a[i] & 255;
                int target = add ? 255 : 0;
                int nv = Math.round(cur + (target - cur) * t);
                if (base != null && op < 1f) {
                    int b0 = base[i] & 255;
                    int lim = Math.round(b0 + (target - b0) * op);
                    nv = add ? Math.min(nv, Math.max(lim, cur)) : Math.max(nv, Math.min(lim, cur));
                }
                a[i] = (byte) nv;
            }
        }
    }

    public void invert() {
        for (int i = 0; i < a.length; i++) a[i] = (byte) (255 - (a[i] & 255));
    }

    public boolean isEmpty() {
        for (byte b : a) if (b != 0) return false;
        return true;
    }

    /** Copia con el borde difuminado: tres pasadas de caja (≈ gaussiana) de radio r en píxeles de la máscara. */
    public Mask feathered(int r) {
        if (r < 1) return this;
        int n = w * h;
        int[] v = new int[n];
        for (int i = 0; i < n; i++) v[i] = a[i] & 255;
        int[] t = new int[n];
        for (int k = 0; k < 3; k++) { boxH(v, t, r); boxV(t, v, r); }
        byte[] o = new byte[n];
        for (int i = 0; i < n; i++) o[i] = (byte) v[i];
        return new Mask(w, h, o);
    }

    private void boxH(int[] src, int[] dst, int r) {
        int d = 2 * r + 1;
        for (int y = 0; y < h; y++) {
            int row = y * w, sum = 0;
            for (int x = -r; x <= r; x++) sum += src[row + clampI(x, w)];
            for (int x = 0; x < w; x++) {
                dst[row + x] = (sum + d / 2) / d;
                sum += src[row + clampI(x + r + 1, w)] - src[row + clampI(x - r, w)];
            }
        }
    }

    private void boxV(int[] src, int[] dst, int r) {
        int d = 2 * r + 1;
        for (int x = 0; x < w; x++) {
            int sum = 0;
            for (int y = -r; y <= r; y++) sum += src[clampI(y, h) * w + x];
            for (int y = 0; y < h; y++) {
                dst[y * w + x] = (sum + d / 2) / d;
                sum += src[clampI(y + r + 1, h) * w + x] - src[clampI(y - r, h) * w + x];
            }
        }
    }

    /** Ancho del desvanecido para el deslizador Suavizar (0..100): hasta 4 % del lado largo. */
    public int featherRadius(float amount) {
        return Math.round(Math.max(0f, Math.min(100f, amount)) / 100f * 0.04f * Math.max(w, h));
    }

    /**
     * Desvanecido solo hacia afuera: el sujeto queda completo y el borde se apaga en el fondo a lo largo de r píxeles.
     * Se agranda la máscara r/2, se difumina (≈ ±r/2) y se toma el mayor con la original.
     */
    public Mask featheredOut(int r) {
        if (r < 2) return this;
        int n = w * h;
        int[] v = new int[n];
        for (int i = 0; i < n; i++) v[i] = a[i] & 255;
        int[] t = new int[n];
        int grow = r / 2;
        maxH(v, t, grow); maxV(t, v, grow);
        int b = Math.max(1, r / 4);
        for (int k = 0; k < 3; k++) { boxH(v, t, b); boxV(t, v, b); }
        byte[] o = new byte[n];
        for (int i = 0; i < n; i++) o[i] = (byte) Math.max(v[i], a[i] & 255);
        return new Mask(w, h, o);
    }

    /** Cuántos píxeles mueve el borde el deslizador Borde (-100..100): hasta 3 % del lado largo. */
    public int edgeShift(float amount) {
        return Math.round(Math.max(-100f, Math.min(100f, amount)) / 100f * 0.03f * Math.max(w, h));
    }

    /** Copia con el borde movido d píxeles: positivo hacia afuera (agranda), negativo hacia adentro (achica). */
    public Mask shifted(int d) {
        if (d == 0) return this;
        int n = w * h;
        int[] v = new int[n], t = new int[n];
        boolean grow = d > 0;
        int r = Math.abs(d);
        for (int i = 0; i < n; i++) v[i] = grow ? (a[i] & 255) : 255 - (a[i] & 255);
        maxH(v, t, r); maxV(t, v, r);
        byte[] o = new byte[n];
        for (int i = 0; i < n; i++) o[i] = (byte) (grow ? v[i] : 255 - v[i]);
        return new Mask(w, h, o);
    }

    /** Máximo en ventana deslizante (van Herk / Gil-Werman) por renglón. */
    private void maxH(int[] src, int[] dst, int r) {
        if (r < 1) { System.arraycopy(src, 0, dst, 0, src.length); return; }
        int win = 2 * r + 1;
        int[] g = new int[w + 2 * r], hh = new int[w + 2 * r], line = new int[w + 2 * r];
        for (int y = 0; y < h; y++) {
            int row = y * w;
            for (int i = 0; i < line.length; i++) line[i] = src[row + clampI(i - r, w)];
            slidingMax(line, g, hh, win);
            for (int x = 0; x < w; x++) dst[row + x] = Math.max(hh[x], g[x + win - 1]);
        }
    }

    private void maxV(int[] src, int[] dst, int r) {
        if (r < 1) { System.arraycopy(src, 0, dst, 0, src.length); return; }
        int win = 2 * r + 1;
        int[] g = new int[h + 2 * r], hh = new int[h + 2 * r], line = new int[h + 2 * r];
        for (int x = 0; x < w; x++) {
            for (int i = 0; i < line.length; i++) line[i] = src[clampI(i - r, h) * w + x];
            slidingMax(line, g, hh, win);
            for (int y = 0; y < h; y++) dst[y * w + x] = Math.max(hh[y], g[y + win - 1]);
        }
    }

    /** g = máximo desde el inicio del bloque, hh = máximo hasta el fin del bloque (bloques de tamaño win). */
    private static void slidingMax(int[] line, int[] g, int[] hh, int win) {
        int n = line.length;
        for (int i = 0; i < n; i++) g[i] = (i % win == 0) ? line[i] : Math.max(g[i - 1], line[i]);
        for (int i = n - 1; i >= 0; i--) hh[i] = (i == n - 1 || (i + 1) % win == 0) ? line[i] : Math.max(hh[i + 1], line[i]);
    }
}
