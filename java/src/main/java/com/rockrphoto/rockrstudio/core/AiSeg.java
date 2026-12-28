package com.rockrphoto.rockrstudio.core;

/**
 * Selección del sujeto con un modelo de IA (red de segmentación de personas).
 * El modelo corre aparte (en Android con TensorFlow Lite); aquí va todo lo demás:
 * preparar la entrada, una segunda pasada con zoom cuando el músico sale chico,
 * y afinar la orilla con la foto (filtro guiado) para que el pelo y la ropa queden limpios.
 */
public final class AiSeg {
    private AiSeg() {}

    /** Un modelo que recibe una imagen n×n RGB (0..1, intercalada) y regresa n×n probabilidades 0..1. */
    public interface Model {
        int size();
        float[] run(float[] rgb);
    }

    /** Lado largo de trabajo: cuida la memoria; la máscara se amplía al final. */
    static final int WORK = 1024;

    /** Regresa la máscara w×h, o null si el modelo no encontró a nadie. */
    public static Mask detect(int[] px, int w, int h, Model model) {
        if (Math.max(w, h) <= WORK) return detectAt(px, w, h, model);
        float sc = WORK / (float) Math.max(w, h);
        int sw = Math.max(16, Math.round(w * sc)), sh = Math.max(16, Math.round(h * sc));
        Mask small = detectAt(Aux.downscale(px, w, h, sw, sh), sw, sh, model);
        if (small == null) return null;
        Mask m = new Mask(w, h);
        for (int y = 0; y < h; y++) {
            float ny = (y + 0.5f) / h;
            for (int x = 0; x < w; x++) m.a[y * w + x] = (byte) Math.round(small.sample((x + 0.5f) / w, ny) * 255);
        }
        return m;
    }

    private static Mask detectAt(int[] px, int w, int h, Model model) {
        float[] p = pass(px, w, h, 0, 0, w, h, model);
        int x0 = w, y0 = h, x1 = -1, y1 = -1, count = 0;
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            if (p[y * w + x] > 0.5f) {
                count++;
                if (x < x0) x0 = x; if (x > x1) x1 = x;
                if (y < y0) y0 = y; if (y > y1) y1 = y;
            }
        }
        if (count < w * h * 0.002f) return null;

        // Músico chico en la foto: otra pasada sobre un recorte alrededor de él, con más detalle.
        int bw = x1 - x0 + 1, bh = y1 - y0 + 1;
        if (bw < w * 0.6f && bh < h * 0.6f) {
            int padX = (int) (bw * 0.2f) + 8, padY = (int) (bh * 0.2f) + 8;
            int cx0 = Math.max(0, x0 - padX), cy0 = Math.max(0, y0 - padY);
            int cx1 = Math.min(w, x1 + 1 + padX), cy1 = Math.min(h, y1 + 1 + padY);
            int cw = cx1 - cx0, ch = cy1 - cy0;
            if (cw >= 16 && ch >= 16) {
                float[] q = pass(px, w, h, cx0, cy0, cx1, cy1, model);
                int fade = Math.max(2, Math.min(cw, ch) / 12);
                for (int y = 0; y < ch; y++) for (int x = 0; x < cw; x++) {
                    int edge = Math.min(Math.min(x, cw - 1 - x), Math.min(y, ch - 1 - y));
                    float t = Math.min(1f, edge / (float) fade);
                    int i = (cy0 + y) * w + cx0 + x;
                    p[i] = p[i] + (q[y * cw + x] - p[i]) * t;
                }
            }
        }

        return refine(px, w, h, p);
    }

    /** Orilla afinada con la luz de la foto (filtro guiado) y paso a máscara. */
    static Mask refine(int[] px, int w, int h, float[] p) {
        // Orilla afinada con la luz de la foto.
        float[] lum = new float[w * h];
        for (int i = 0; i < lum.length; i++) {
            int c = px[i];
            lum[i] = (0.299f * ((c >> 16) & 255) + 0.587f * ((c >> 8) & 255) + 0.114f * (c & 255)) / 255f;
        }
        int r = Math.max(2, Math.max(w, h) / 180);
        float[] g = guided(lum, p, w, h, r, 2e-3f);
        Mask m = new Mask(w, h);
        for (int i = 0; i < g.length; i++) {
            float t = (g[i] - 0.3f) / 0.4f;
            t = t < 0 ? 0 : (t > 1 ? 1 : t);
            t = t * t * (3 - 2 * t);
            m.a[i] = (byte) Math.round(t * 255);
        }
        return m;
    }


    // ------------------------------------------------------------ IA de tocar (selecciona lo que tocas)

    /** Modelo de tocar: recibe n×n×4 (RGB + mapa del toque) y regresa n×n probabilidades. */
    public interface TapModel {
        int size();
        float[] run(float[] rgbt);
    }

    /** Sujeto a partir de un toque (tx, ty en 0..1 sobre la foto). null si no encontró nada ahí. */
    public static Mask detectTap(int[] px, int w, int h, TapModel model, float tx, float ty) {
        if (Math.max(w, h) > WORK) {
            float sc = WORK / (float) Math.max(w, h);
            int sw = Math.max(16, Math.round(w * sc)), sh = Math.max(16, Math.round(h * sc));
            Mask small = detectTapAt(Aux.downscale(px, w, h, sw, sh), sw, sh, model, tx, ty);
            if (small == null) return null;
            Mask m = new Mask(w, h);
            for (int y = 0; y < h; y++) {
                float ny = (y + 0.5f) / h;
                for (int x = 0; x < w; x++) m.a[y * w + x] = (byte) Math.round(small.sample((x + 0.5f) / w, ny) * 255);
            }
            return m;
        }
        return detectTapAt(px, w, h, model, tx, ty);
    }

    private static Mask detectTapAt(int[] px, int w, int h, TapModel model, float tx, float ty) {
        float[] p = tapPass(px, w, h, 0, 0, w, h, model, tx * w, ty * h);
        int x0 = w, y0 = h, x1 = -1, y1 = -1, count = 0;
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            if (p[y * w + x] > 0.5f) {
                count++;
                if (x < x0) x0 = x; if (x > x1) x1 = x;
                if (y < y0) y0 = y; if (y > y1) y1 = y;
            }
        }
        if (count < w * h * 0.0005f) return null;
        // segunda pasada de cerca: recorte cuadrado alrededor de lo encontrado
        float side = Math.max(x1 - x0, y1 - y0) * 1.6f + 16;
        if (side < Math.max(w, h) * 0.9f) {
            float cx = (x0 + x1) / 2f, cy = (y0 + y1) / 2f;
            int cx0 = Math.max(0, Math.round(cx - side / 2)), cy0 = Math.max(0, Math.round(cy - side / 2));
            int cx1 = Math.min(w, Math.round(cx + side / 2)), cy1 = Math.min(h, Math.round(cy + side / 2));
            int cw = cx1 - cx0, ch = cy1 - cy0;
            if (cw >= 16 && ch >= 16) {
                float[] q = tapPass(px, w, h, cx0, cy0, cx1, cy1, model, tx * w, ty * h);
                int fade = Math.max(2, Math.min(cw, ch) / 16);
                for (int y = 0; y < ch; y++) for (int x = 0; x < cw; x++) {
                    int edge = Math.min(Math.min(cx0 == 0 ? fade : x, cx1 == w ? fade : cw - 1 - x),
                                        Math.min(cy0 == 0 ? fade : y, cy1 == h ? fade : ch - 1 - y));
                    float t = Math.min(1f, edge / (float) fade);
                    int i = (cy0 + y) * w + cx0 + x;
                    p[i] = p[i] + (q[y * cw + x] - p[i]) * t;
                }
                // fuera del recorte no se queda nada suelto
                for (int y = 0; y < h; y++) for (int x = 0; x < w; x++)
                    if (x < cx0 || x >= cx1 || y < cy0 || y >= cy1) p[y * w + x] = 0;
            }
        }
        return refine(px, w, h, p);
    }

    /** Corre el modelo de tocar sobre un rectángulo. tapX, tapY en píxeles de la foto. */
    static float[] tapPass(int[] px, int w, int h, int rx0, int ry0, int rx1, int ry1, TapModel model, float tapX, float tapY) {
        final int n = model.size();
        int rw = rx1 - rx0, rh = ry1 - ry0;
        float[] in = new float[n * n * 4];
        float mx = (tapX - rx0) / rw * n, my = (tapY - ry0) / rh * n;
        float inv2s2 = 1f / (2 * 6f * 6f);
        for (int y = 0; y < n; y++) {
            int sy0 = ry0 + y * rh / n, sy1 = Math.max(sy0 + 1, ry0 + (y + 1) * rh / n);
            for (int x = 0; x < n; x++) {
                int sx0 = rx0 + x * rw / n, sx1 = Math.max(sx0 + 1, rx0 + (x + 1) * rw / n);
                long sr = 0, sg = 0, sb = 0; int cnt = 0;
                for (int yy = sy0; yy < sy1; yy++) {
                    int o = yy * w;
                    for (int xx = sx0; xx < sx1; xx++) {
                        int c = px[o + xx];
                        sr += (c >> 16) & 255; sg += (c >> 8) & 255; sb += c & 255; cnt++;
                    }
                }
                int k = (y * n + x) * 4;
                in[k] = sr / (255f * cnt); in[k + 1] = sg / (255f * cnt); in[k + 2] = sb / (255f * cnt);
                float dx = x - mx, dy = y - my;
                in[k + 3] = (float) Math.exp(-(dx * dx + dy * dy) * inv2s2);
            }
        }
        float[] o = model.run(in);
        return upsample(o, n, rw, rh);
    }

    static float[] upsample(float[] o, int n, int rw, int rh) {
        float[] out = new float[rw * rh];
        for (int y = 0; y < rh; y++) {
            float fy = (y + 0.5f) * n / rh - 0.5f;
            int y0 = (int) Math.floor(fy); float ty = fy - y0;
            int ya = clamp(y0, n), yb = clamp(y0 + 1, n);
            for (int x = 0; x < rw; x++) {
                float fx = (x + 0.5f) * n / rw - 0.5f;
                int x0 = (int) Math.floor(fx); float tx = fx - x0;
                int xa = clamp(x0, n), xb = clamp(x0 + 1, n);
                float top = o[ya * n + xa] + (o[ya * n + xb] - o[ya * n + xa]) * tx;
                float bot = o[yb * n + xa] + (o[yb * n + xb] - o[yb * n + xa]) * tx;
                float v = top + (bot - top) * ty;
                out[y * rw + x] = v < 0 ? 0 : (v > 1 ? 1 : v);
            }
        }
        return out;
    }

    /** Corre el modelo sobre el rectángulo dado y regresa sus probabilidades al tamaño del rectángulo. */
    static float[] pass(int[] px, int w, int h, int rx0, int ry0, int rx1, int ry1, Model model) {
        int n = model.size();
        int rw = rx1 - rx0, rh = ry1 - ry0;
        float[] in = new float[n * n * 3];
        for (int y = 0; y < n; y++) {
            int sy0 = ry0 + y * rh / n, sy1 = Math.max(sy0 + 1, ry0 + (y + 1) * rh / n);
            for (int x = 0; x < n; x++) {
                int sx0 = rx0 + x * rw / n, sx1 = Math.max(sx0 + 1, rx0 + (x + 1) * rw / n);
                long sr = 0, sg = 0, sb = 0; int cnt = 0;
                for (int yy = sy0; yy < sy1; yy++) {
                    int o = yy * w;
                    for (int xx = sx0; xx < sx1; xx++) {
                        int c = px[o + xx];
                        sr += (c >> 16) & 255; sg += (c >> 8) & 255; sb += c & 255; cnt++;
                    }
                }
                int k = (y * n + x) * 3;
                in[k] = sr / (255f * cnt); in[k + 1] = sg / (255f * cnt); in[k + 2] = sb / (255f * cnt);
            }
        }
        float[] o = model.run(in);
        float[] out = new float[rw * rh];
        for (int y = 0; y < rh; y++) {
            float fy = (y + 0.5f) * n / rh - 0.5f;
            int y0 = (int) Math.floor(fy); float ty = fy - y0;
            int ya = clamp(y0, n), yb = clamp(y0 + 1, n);
            for (int x = 0; x < rw; x++) {
                float fx = (x + 0.5f) * n / rw - 0.5f;
                int x0 = (int) Math.floor(fx); float tx = fx - x0;
                int xa = clamp(x0, n), xb = clamp(x0 + 1, n);
                float top = o[ya * n + xa] + (o[ya * n + xb] - o[ya * n + xa]) * tx;
                float bot = o[yb * n + xa] + (o[yb * n + xb] - o[yb * n + xa]) * tx;
                float v = top + (bot - top) * ty;
                out[y * rw + x] = v < 0 ? 0 : (v > 1 ? 1 : v);
            }
        }
        return out;
    }

    private static int clamp(int v, int n) { return v < 0 ? 0 : (v >= n ? n - 1 : v); }

    /** Filtro guiado (He et al.) con promedios de caja en tiempo constante. */
    static float[] guided(float[] I, float[] p, int w, int h, int r, float eps) {
        int n = w * h;
        float[] mI = boxMean(I, w, h, r), mp = boxMean(p, w, h, r);
        float[] Ip = new float[n], II = new float[n];
        for (int i = 0; i < n; i++) { Ip[i] = I[i] * p[i]; II[i] = I[i] * I[i]; }
        float[] mIp = boxMean(Ip, w, h, r), mII = boxMean(II, w, h, r);
        float[] a = Ip, b = II;
        for (int i = 0; i < n; i++) {
            float cov = mIp[i] - mI[i] * mp[i], var = mII[i] - mI[i] * mI[i];
            float ai = cov / (var + eps);
            a[i] = ai; b[i] = mp[i] - ai * mI[i];
        }
        float[] ma = boxMean(a, w, h, r), mb = boxMean(b, w, h, r);
        float[] q = new float[n];
        for (int i = 0; i < n; i++) {
            float v = ma[i] * I[i] + mb[i];
            q[i] = v < 0 ? 0 : (v > 1 ? 1 : v);
        }
        return q;
    }

    static float[] boxMean(float[] src, int w, int h, int r) {
        float[] t = new float[w * h], out = new float[w * h];
        for (int y = 0; y < h; y++) {
            int o = y * w; double s = 0; int cnt = 0;
            for (int x = 0; x <= Math.min(r, w - 1); x++) { s += src[o + x]; cnt++; }
            for (int x = 0; x < w; x++) {
                t[o + x] = (float) (s / cnt);
                int add = x + r + 1, rem = x - r;
                if (add < w) { s += src[o + add]; cnt++; }
                if (rem >= 0) { s -= src[o + rem]; cnt--; }
            }
        }
        for (int x = 0; x < w; x++) {
            double s = 0; int cnt = 0;
            for (int y = 0; y <= Math.min(r, h - 1); y++) { s += t[y * w + x]; cnt++; }
            for (int y = 0; y < h; y++) {
                out[y * w + x] = (float) (s / cnt);
                int add = y + r + 1, rem = y - r;
                if (add < h) { s += t[add * w + x]; cnt++; }
                if (rem >= 0) { s -= t[rem * w + x]; cnt--; }
            }
        }
        return out;
    }
}
