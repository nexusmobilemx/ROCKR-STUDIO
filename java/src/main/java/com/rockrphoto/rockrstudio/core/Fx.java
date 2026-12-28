package com.rockrphoto.rockrstudio.core;

import java.util.ArrayList;

/**
 * Efectos de concierto: resplandor, halación, destellos estrella, destello anamórfico,
 * movimiento, aberración RGB, fugas de luz y neblina.
 *
 * Los que dependen de la foto (resplandor, halación, estrellas, movimiento) usan mapas
 * pequeños calculados una vez desde la vista previa (en {@link Aux}); se dibujan con
 * coordenadas normalizadas, así la foto guardada se ve igual que la vista previa.
 * Los que dependen del cuadro (destello, fugas, neblina, RGB) van después del recorte.
 */
public final class Fx {
    private Fx() {}

    public static final String[] MOTION_NAMES = {"Zoom", "Dirección", "Giro"};
    public static final String[] STAR_NAMES = {"4 puntas", "6 puntas", "8 puntas"};
    public static final String[] FLARE_NAMES = {"Azul", "Cálido"};
    public static final String[] LEAK_NAMES = {"Cálida", "Roja", "Ámbar", "Magenta"};
    public static final String[] HAZE_NAMES = {"Humo blanco", "Azul", "Magenta", "Ámbar"};

    private static final float[][] HAZE_COLORS = {{0.86f, 0.88f, 0.90f}, {0.35f, 0.55f, 0.98f}, {0.92f, 0.32f, 0.82f}, {1f, 0.66f, 0.30f}};

    // blob: x, y (en el cuadro 0..1), radio (lado largo), r, g, b
    private static final float[][][] LEAKS = {
        {{-0.08f, 0.30f, 0.55f, 1f, 0.45f, 0.10f}, {-0.04f, 0.92f, 0.35f, 1f, 0.18f, 0.08f}, {1.06f, 0.05f, 0.25f, 1f, 0.70f, 0.30f}},
        {{0.50f, -0.10f, 0.45f, 1f, 0.12f, 0.06f}, {1.05f, 0.40f, 0.35f, 1f, 0.35f, 0.10f}},
        {{1.08f, 0.55f, 0.55f, 1f, 0.62f, 0.15f}, {0.90f, 1.08f, 0.30f, 1f, 0.40f, 0.10f}},
        {{-0.06f, 0.15f, 0.45f, 1f, 0.20f, 0.65f}, {1.06f, 0.85f, 0.45f, 0.55f, 0.20f, 1f}},
    };

    // ---------------------------------------------------------------------------------
    // Mapas (desde la vista previa ya mezclada)

    /** Qué tan "luz" es cada punto: la luminancia o el canal más fuerte (la luz roja o azul también cuenta). */
    static float[] lightLevels(int[] px) {
        float[] o = new float[px.length];
        for (int i = 0; i < px.length; i++) {
            int c = px[i];
            float r = ((c >> 16) & 255) / 255f, g = ((c >> 8) & 255) / 255f, b = (c & 255) / 255f;
            o[i] = Math.max(Engine.lum(r, g, b), 0.8f * Math.max(r, Math.max(g, b)));
        }
        return o;
    }

    /** Percentil q (0..1) de valores 0..1, con histograma de 1024 casillas. */
    static float pct(float[] v, float q) {
        int[] hist = new int[1024];
        for (float x : v) hist[Math.max(0, Math.min(1023, (int) (x * 1023)))]++;
        long need = (long) Math.ceil(q * v.length), acc = 0;
        for (int i = 0; i < 1024; i++) { acc += hist[i]; if (acc >= need) return i / 1023f; }
        return 1f;
    }

    /** Calcula en {@code a} los mapas que piden los parámetros. px = foto mezclada w×h. */
    public static void buildMaps(Aux a, int[] px, int w, int h, Params p) {
        buildMaps(a, px, w, h, p, Math.max(w, h), 18, 720);
    }

    /**
     * refLong = la medida que cuenta como "lado largo" (en el carrusel, el alto del slide),
     * maxStars = cuántas luces como máximo, motionLong = resolución del mapa de movimiento.
     */
    public static void buildMaps(Aux a, int[] px, int w, int h, Params p, float refLong, int maxStars, int motionLong) {
        buildMaps(a, px, w, h, p, refLong, maxStars, motionLong, 512);
    }

    /** haloRes = resolución del mapa de halación respecto a refLong (512 en el editor). */
    public static void buildMaps(Aux a, int[] px, int w, int h, Params p, float refLong, int maxStars, int motionLong, int haloRes) {
        float longSide = refLong;
        a.ux = w / longSide; a.uy = h / longSide;
        if (p.glow > 0) {
            int gw = Math.max(1, Math.round(w * 256f / longSide)), gh = Math.max(1, Math.round(h * 256f / longSide));
            int[] small = Aux.downscale(px, w, h, gw, gh);
            float[] g = new float[gw * gh * 3];
            float[] lb = lightLevels(small);
            // desde dónde brilla: se ajusta a la foto (en fotos sin luces blancas, la luz de color también brilla)
            float t0 = Math.min(0.30f, pct(lb, 0.93f)), t1 = Math.max(t0 + 0.35f, Math.min(0.95f, pct(lb, 0.999f)));
            for (int i = 0; i < gw * gh; i++) {
                int c = small[i];
                float r = ((c >> 16) & 255) / 255f, gg = ((c >> 8) & 255) / 255f, b = (c & 255) / 255f;
                float k = Engine.smooth(t0, t1, lb[i]);
                k = k * (0.6f + 0.4f * k);
                g[3 * i] = r * k; g[3 * i + 1] = gg * k; g[3 * i + 2] = b * k;
            }
            int rad = Math.round(3 + p.glowSize / 100f * 22);
            for (int pass = 0; pass < 3; pass++) boxBlur3(g, gw, gh, rad);
            a.glow = g; a.gw = gw; a.gh = gh; a.glowSize = p.glowSize;
        }
        if (p.halation > 0) {
            int hw = Math.max(1, Math.round(w * (float) haloRes / longSide)), hh = Math.max(1, Math.round(h * (float) haloRes / longSide));
            if (hw > w || hh > h) { hw = w; hh = h; }
            int[] small = Aux.downscale(px, w, h, hw, hh);
            float[] hi = new float[hw * hh];
            float[] lb = lightLevels(small);
            float t0 = Math.min(0.55f, pct(lb, 0.95f)), t1 = Math.max(t0 + 0.30f, Math.min(0.95f, pct(lb, 0.999f)));
            for (int i = 0; i < hi.length; i++) hi[i] = Engine.smooth(t0, t1, lb[i]);
            float[] narrow = hi.clone(), wide = hi.clone();
            Aux.boxBlurF(narrow, hw, hh, Math.max(1, Math.round(1.5f * haloRes / 512f)));
            int hr = Math.max(1, Math.round(7f * haloRes / 512f));
            for (int pass = 0; pass < 3; pass++) Aux.boxBlurF(wide, hw, hh, hr);
            float[] ring = new float[hi.length];
            for (int i = 0; i < ring.length; i++) ring[i] = Math.max(0, wide[i] * 2.2f - narrow[i] * 0.8f);
            a.halo = ring; a.hw = hw; a.hh = hh;
        }
        if (p.stars > 0) findStars(a, px, w, h, longSide, maxStars);
        if (p.motion > 0) {
            int mw = Math.max(1, Math.round(w * (float) motionLong / longSide)), mh = Math.max(1, Math.round(h * (float) motionLong / longSide));
            if (mw > w || mh > h) { mw = w; mh = h; }
            int[] small = (mw == w && mh == h) ? px.clone() : Aux.downscale(px, w, h, mw, mh);
            Aux.boxBlurRGB(small, mw, mh, 1);
            float[] sq = new float[mw * mh * 3];
            for (int i = 0; i < mw * mh; i++) {
                int c = small[i];
                float r = ((c >> 16) & 255) / 255f, g = ((c >> 8) & 255) / 255f, b = (c & 255) / 255f;
                sq[3 * i] = r * r; sq[3 * i + 1] = g * g; sq[3 * i + 2] = b * b;
            }
            a.mo = small; a.moSq = sq; a.mw = mw; a.mh = mh;
        }
    }

    /** Las luces más brillantes y concentradas de la foto, para ponerles estrella. */
    static void findStars(Aux a, int[] px, int w, int h, float longSide, int maxStars) {
        int sw = Math.max(1, Math.round(w * 320f / longSide)), sh = Math.max(1, Math.round(h * 320f / longSide));
        int[] small = Aux.downscale(px, w, h, sw, sh);
        float[] L = new float[sw * sh];
        for (int i = 0; i < L.length; i++) {
            int c = small[i];
            L[i] = Engine.lum(((c >> 16) & 255) / 255f, ((c >> 8) & 255) / 255f, (c & 255) / 255f);
        }
        ArrayList<float[]> cand = new ArrayList<>();   // x, y, score, r, g, b
        for (int y = 2; y < sh - 2; y++) {
            for (int x = 2; x < sw - 2; x++) {
                float v = L[y * sw + x];
                if (v < 0.86f) continue;
                boolean max = true;
                for (int dy = -3; dy <= 3 && max; dy++) for (int dx = -3; dx <= 3; dx++) {
                    int xx = x + dx, yy = y + dy;
                    if ((dx == 0 && dy == 0) || xx < 0 || yy < 0 || xx >= sw || yy >= sh) continue;
                    float o = L[yy * sw + xx];
                    if (o > v || (o == v && (dy < 0 || (dy == 0 && dx < 0)))) { max = false; break; }
                }
                if (!max) continue;
                float score = 0, wx = 0, wy = 0, ws = 0, cr = 0, cg = 0, cb = 0;
                int bright = 0, total = 0;
                for (int dy = -3; dy <= 3; dy++) for (int dx = -3; dx <= 3; dx++) {
                    int xx = x + dx, yy = y + dy;
                    if (xx < 0 || yy < 0 || xx >= sw || yy >= sh) continue;
                    float o = L[yy * sw + xx];
                    total++;
                    if (o > 0.78f) {
                        float k = o - 0.78f;
                        score += k; wx += (xx + 0.5f) * k; wy += (yy + 0.5f) * k; ws += k; bright++;
                        int c = small[yy * sw + xx];
                        cr += ((c >> 16) & 255) * k; cg += ((c >> 8) & 255) * k; cb += (c & 255) * k;
                    }
                }
                // una luz puntual: brillante en el centro y no un área grande (cielo, pantalla)
                if (bright > total * 0.75f) continue;
                cand.add(new float[]{wx / ws, wy / ws, score, cr / ws / 255f, cg / ws / 255f, cb / ws / 255f});
            }
        }
        java.util.Collections.sort(cand, new java.util.Comparator<float[]>() {
            @Override public int compare(float[] o1, float[] o2) { return Float.compare(o2[2], o1[2]); }
        });
        ArrayList<float[]> keep = new ArrayList<>();
        float minD = 0.05f * 320f;
        if (sw > w || sh > h) minD *= Math.min(w / (float) sw, h / (float) sh);
        for (float[] c : cand) {
            boolean ok = true;
            for (float[] k : keep) if (Math.hypot(c[0] - k[0], c[1] - k[1]) < minD) { ok = false; break; }
            if (ok) keep.add(c);
            if (keep.size() >= maxStars) break;
        }
        int n = keep.size();
        a.starX = new float[n]; a.starY = new float[n]; a.starI = new float[n]; a.starC = new float[n * 3];
        float top = n > 0 ? keep.get(0)[2] : 1;
        for (int i = 0; i < n; i++) {
            float[] c = keep.get(i);
            a.starX[i] = c[0] / sw; a.starY[i] = c[1] / sh;
            a.starI[i] = 0.35f + 0.65f * Engine.clamp01(c[2] / top);
            float mx = Math.max(c[3], Math.max(c[4], c[5]));
            if (mx <= 0) mx = 1;
            for (int k = 0; k < 3; k++) a.starC[3 * i + k] = 0.55f + 0.45f * (c[3 + k] / mx);
        }
        a.starsFound = true;
    }

    private static void boxBlur3(float[] a, int w, int h, int r) {
        float[] ch = new float[w * h];
        for (int k = 0; k < 3; k++) {
            for (int i = 0; i < ch.length; i++) ch[i] = a[3 * i + k];
            Aux.boxBlurF(ch, w, h, r);
            for (int i = 0; i < ch.length; i++) a[3 * i + k] = ch[i];
        }
    }

    // ---------------------------------------------------------------------------------
    // Por píxel, en la foto (antes del recorte)

    /** Movimiento: mezcla el píxel con el promedio a lo largo del trazo. m = cuánto es sujeto. */
    static int motion(Engine.Prep q, Aux a, int c, float nx, float ny, float m) {
        if (a == null || a.moSq == null || q.motion <= 0) return c;
        int mw = a.mw, mh = a.mh;
        float px = nx * mw, py = ny * mh;
        float cx = q.motionCx * mw, cy = q.motionCy * mh;
        float sx, sy, ex, ey, len;          // trazo (zoom y dirección) en px del mapa
        int type = q.motionType;
        float ang0 = 0, span = 0, rr = 0;
        if (type == 0) {
            float s = q.motion * 0.22f;
            sx = px; sy = py; ex = cx + (px - cx) * (1 - s); ey = cy + (py - cy) * (1 - s);
            len = (float) Math.hypot(ex - sx, ey - sy);
        } else if (type == 1) {
            float l = q.motion * 0.10f * Math.max(mw, mh);
            double ar = Math.toRadians(q.motionAngle);
            float dx = (float) Math.cos(ar) * l / 2, dy = (float) Math.sin(ar) * l / 2;
            sx = px - dx; sy = py - dy; ex = px + dx; ey = py + dy;
            len = l;
        } else {
            span = q.motion * 0.25f;
            rr = (float) Math.hypot(px - cx, py - cy);
            ang0 = (float) Math.atan2(py - cy, px - cx);
            sx = sy = ex = ey = 0;
            len = rr * span;
        }
        float w = Engine.smooth(0.8f, 3f, len);
        if (q.motionSubject) w *= 1 - m;
        if (w <= 0.002f) return c;
        int n = Math.max(2, Math.min(18, (int) Math.ceil(len / 2.5f)));
        float[] sq = a.moSq;
        float r2 = 0, g2 = 0, b2 = 0;
        float x = sx, y = sy, stepX = (ex - sx) / (n - 1), stepY = (ey - sy) / (n - 1);
        float rc = 1, rs = 0, dc = 1, ds = 0, vx = 0, vy = 0;
        if (type == 2) {          // giro: rotación incremental, sin seno ni coseno por muestra
            double a0 = ang0 - 0.5f * span, da = span / (n - 1);
            rc = (float) Math.cos(a0); rs = (float) Math.sin(a0);
            dc = (float) Math.cos(da); ds = (float) Math.sin(da);
        }
        for (int i = 0; i < n; i++) {
            if (type == 2) {
                x = cx + rc * rr; y = cy + rs * rr;
                float nc = rc * dc - rs * ds; rs = rs * dc + rc * ds; rc = nc;
            }
            // bilineal sobre el mapa de luz al cuadrado
            float fx = x - 0.5f, fy = y - 0.5f;
            int x0 = (int) Math.floor(fx), y0 = (int) Math.floor(fy);
            float tx = fx - x0, ty = fy - y0;
            int ax = x0 < 0 ? 0 : (x0 >= mw ? mw - 1 : x0), bx = x0 + 1 < 0 ? 0 : (x0 + 1 >= mw ? mw - 1 : x0 + 1);
            int ay = y0 < 0 ? 0 : (y0 >= mh ? mh - 1 : y0), by = y0 + 1 < 0 ? 0 : (y0 + 1 >= mh ? mh - 1 : y0 + 1);
            int i00 = 3 * (ay * mw + ax), i10 = 3 * (ay * mw + bx), i01 = 3 * (by * mw + ax), i11 = 3 * (by * mw + bx);
            float w00 = (1 - tx) * (1 - ty), w10 = tx * (1 - ty), w01 = (1 - tx) * ty, w11 = tx * ty;
            r2 += sq[i00] * w00 + sq[i10] * w10 + sq[i01] * w01 + sq[i11] * w11;
            g2 += sq[i00 + 1] * w00 + sq[i10 + 1] * w10 + sq[i01 + 1] * w01 + sq[i11 + 1] * w11;
            b2 += sq[i00 + 2] * w00 + sq[i10 + 2] * w10 + sq[i01 + 2] * w01 + sq[i11 + 2] * w11;
            if (type != 2) { x += stepX; y += stepY; }
        }
        float br = (float) Math.sqrt(r2 / n), bg = (float) Math.sqrt(g2 / n), bb = (float) Math.sqrt(b2 / n);
        float cr = ((c >> 16) & 255) / 255f, cg = ((c >> 8) & 255) / 255f, cb = (c & 255) / 255f;
        return Engine.pack(cr + (br - cr) * w, cg + (bg - cg) * w, cb + (bb - cb) * w);
    }

    /** Resplandor, halación y estrellas sobre el color ya editado. ux, uy en unidades del lado largo. */
    static int light(Engine.Prep q, Aux a, int c, float nx, float ny, float ux, float uy, float pxU) { return light(q, a, c, nx, ny, ux, uy, pxU, 0f); }

    /** m = cuánto es sujeto este punto; los FX marcados en fxProtect no lo tocan. */
    static int light(Engine.Prep q, Aux a, int c, float nx, float ny, float ux, float uy, float pxU, float m) {
        if (a == null) return c;
        float kG = (q.fxProtect & 1) != 0 ? 1 - m : 1, kH = (q.fxProtect & 2) != 0 ? 1 - m : 1, kS = (q.fxProtect & 4) != 0 ? 1 - m : 1;
        float r = ((c >> 16) & 255) / 255f, g = ((c >> 8) & 255) / 255f, b = (c & 255) / 255f;
        float ar = 0, ag = 0, ab = 0;      // luz que se suma
        if (q.glow > 0 && a.glow != null) {
            float[] s = sample3(a.glow, a.gw, a.gh, nx, ny);
            float k = q.glow * 3.4f * kG;
            ar += s[0] * k; ag += s[1] * k; ab += s[2] * k;
        }
        if (q.halation > 0 && a.halo != null) {
            float v = sampleF(a.halo, a.hw, a.hh, nx, ny) * q.halation * 2.6f * kH;
            ar += v; ag += v * 0.30f; ab += v * 0.08f;
        }
        if (q.stars > 0 && a.starX != null) {
            for (int i = 0; i < a.starX.length; i++) {
                float dx = ux - a.starX[i] * a.ux, dy = uy - a.starY[i] * a.uy;
                float L = q.starLen * a.starI[i];
                if (dx > L || dx < -L || dy > L || dy < -L) continue;
                float d2 = dx * dx + dy * dy;
                if (d2 > L * L) continue;
                float cr2 = Math.max(0.00004f + 0.0001f * a.starI[i], pxU * pxU * 4);
                float core = (float) Math.exp(-d2 / cr2);
                float rays = 0;
                for (int j = 0; j < q.starCos.length; j++) {
                    float along = dx * q.starCos[j] + dy * q.starSin[j];
                    float perp = -dx * q.starSin[j] + dy * q.starCos[j];
                    float t = 1 - Math.abs(along) / L;
                    if (t <= 0) continue;
                    float wd = Math.max(0.0012f * t + 0.00025f, pxU * (0.55f + 0.5f * t));
                    float e = perp / wd;
                    if (e > 3 || e < -3) continue;
                    rays += t * t * (float) Math.exp(-e * e);
                }
                float v = (rays * 0.95f + core * 0.9f) * a.starI[i] * q.stars * kS;
                ar += v * a.starC[3 * i]; ag += v * a.starC[3 * i + 1]; ab += v * a.starC[3 * i + 2];
            }
        }
        if (ar == 0 && ag == 0 && ab == 0) return c;
        // trama (screen): suma luz sin quemar de golpe
        r = 1 - (1 - r) * (1 - Engine.clamp01(ar));
        g = 1 - (1 - g) * (1 - Engine.clamp01(ag));
        b = 1 - (1 - b) * (1 - Engine.clamp01(ab));
        return Engine.pack(r, g, b);
    }

    // ---------------------------------------------------------------------------------
    // En el cuadro final

    /** Destello anamórfico, fugas de luz y neblina. Valores 0..1, en su lugar. ux, uy en lado largo. */
    static void frame(Engine.Prep q, float[] rgb, float nx, float ny, float ux, float uy, float fwU, float fhU) { frame(q, rgb, nx, ny, ux, uy, fwU, fhU, 0f); }

    static void frame(Engine.Prep q, float[] rgb, float nx, float ny, float ux, float uy, float fwU, float fhU, float m) {
        float r = rgb[0], g = rgb[1], b = rgb[2];
        float kF = (q.fxProtect & 8) != 0 ? 1 - m : 1, kL = (q.fxProtect & 64) != 0 ? 1 - m : 1, kZ = (q.fxProtect & 128) != 0 ? 1 - m : 1;
        if (q.haze > 0) {
            float[] hc = HAZE_COLORS[Math.max(0, Math.min(HAZE_COLORS.length - 1, q.hazeColor))];
            float n = 0.5f + 0.5f * Noise.value(ux * 3.2f, uy * 3.2f, 71) * 0.7f + 0.15f * Noise.value(ux * 9f, uy * 9f, 72);
            float y = Engine.lum(r, g, b);
            float f = q.haze * kZ * 0.62f * Engine.clamp01(n) * (1 - 0.55f * y) * (0.75f + 0.5f * ny);
            f = Engine.clamp01(f);
            r += (hc[0] - r) * f; g += (hc[1] - g) * f; b += (hc[2] - b) * f;
        }
        float ar = 0, ag = 0, ab = 0;
        if (q.leak > 0) {
            float[][] blobs = LEAKS[Math.max(0, Math.min(LEAKS.length - 1, q.leakStyle))];
            float wob = 0.85f + 0.3f * Noise.value(ux * 2.5f, uy * 2.5f, 91);
            for (float[] bl : blobs) {
                float dx = (nx - bl[0]) * fwU, dy = (ny - bl[1]) * fhU;
                float e = (dx * dx + dy * dy) / (bl[2] * bl[2]);
                if (e > 9) continue;
                float v = (float) Math.exp(-e) * wob * q.leak * kL;
                ar += v * bl[3]; ag += v * bl[4]; ab += v * bl[5];
            }
        }
        if (q.flare > 0) {
            float fx = q.flareX * fwU, fy = q.flareY * fhU;
            float dx = ux - fx, dy = uy - fy;
            float ax = Math.abs(dx), ady = Math.abs(dy);
            float streak = 0, core = 0;
            if (ady < 0.02f) streak += (float) (Math.exp(-(dy * dy) / (0.0045f * 0.0045f)) * Math.exp(-ax / 0.38f) * 0.95f);
            if (ady < 0.07f && ax < 0.9f) streak += (float) (Math.exp(-(dy * dy) / (0.018f * 0.018f)) * Math.exp(-ax / 0.14f) * 0.35f);
            float d2c = dx * dx + dy * dy;
            if (d2c < 0.0196f) core = (float) Math.exp(-d2c / (0.035f * 0.035f)) * 0.9f;
            // reflejos en la línea que pasa por el centro del cuadro
            float cx = fwU / 2, cy = fhU / 2, ghosts = 0;
            float[] ks = {0.55f, 1.15f, 1.7f};
            float[] rs = {0.030f, 0.055f, 0.022f};
            for (int i = 0; i < 3; i++) {
                float gx = fx + (cx - fx) * ks[i], gy = fy + (cy - fy) * ks[i];
                float ex2 = ux - gx, ey2 = uy - gy;
                if (Math.abs(ex2) > rs[i] * 3 + 0.03f || Math.abs(ey2) > rs[i] * 3 + 0.03f) continue;
                float d = (float) Math.sqrt(ex2 * ex2 + ey2 * ey2);
                float ring = (float) Math.exp(-((d - rs[i]) * (d - rs[i])) / (0.006f * 0.006f)) * 0.5f
                    + (float) Math.exp(-(d * d) / (rs[i] * rs[i])) * 0.35f;
                ghosts += ring * 0.28f;
            }
            float v = (streak + core) * q.flare * kF;
            float gv = ghosts * q.flare * kF;
            if (q.flareColor == 0) {
                ar += v * 0.45f + gv * 0.4f; ag += v * 0.68f + gv * 0.8f; ab += v * 1.0f + gv * 1.0f;
            } else {
                ar += v * 1.0f + gv * 1.0f; ag += v * 0.62f + gv * 0.7f; ab += v * 0.28f + gv * 0.4f;
            }
            // el centro del destello siempre blanco
            float wc = core * q.flare * 0.6f;
            ar += wc; ag += wc; ab += wc;
        }
        if (ar != 0 || ag != 0 || ab != 0) {
            r = 1 - (1 - Engine.clamp01(r)) * (1 - Engine.clamp01(ar));
            g = 1 - (1 - Engine.clamp01(g)) * (1 - Engine.clamp01(ag));
            b = 1 - (1 - Engine.clamp01(b)) * (1 - Engine.clamp01(ab));
        }
        rgb[0] = r; rgb[1] = g; rgb[2] = b;
    }

    /** Margen de filas que necesita la aberración RGB para un cuadro de alto fh. */
    public static int rgbMargin(Engine.Prep q, int fw, int fh) {
        if (q.rgbSplit <= 0) return 0;
        return (int) Math.ceil(q.rgbK() * Math.max(fw, fh) / 2f) + 3;
    }

    /**
     * Aberración RGB: el rojo se abre y el azul se cierra desde el centro del cuadro.
     * src tiene srcRows filas desde la fila srcY0 del cuadro; escribe dstRows filas desde dstY0.
     */
    public static void rgbSplit(Engine.Prep q, int[] src, int srcY0, int srcRows, int fw, int fh,
                                int[] dst, int dstY0, int dstRows) {
        float k = q.rgbK();
        float cx = fw / 2f, cy = fh / 2f;
        for (int r = 0; r < dstRows; r++) {
            int y = dstY0 + r;
            float py = y + 0.5f - cy;
            int o = r * fw;
            for (int x = 0; x < fw; x++) {
                float px = x + 0.5f - cx;
                int c = src[(y - srcY0) * fw + x];
                int red = sampleRows(src, fw, srcY0, srcRows, fh, cx + px * (1 + k) - 0.5f, cy + py * (1 + k) - 0.5f);
                int blue = sampleRows(src, fw, srcY0, srcRows, fh, cx + px * (1 - k) - 0.5f, cy + py * (1 - k) - 0.5f);
                int sc = (c & 0xFF00FF00) | (red & 0x00FF0000) | (blue & 0x000000FF);
                if ((q.fxProtect & 32) != 0 && q.fSubj != null) {
                    float m = q.frameSubj(x + 0.5f, y + 0.5f);
                    if (m > 0.001f) sc = Engine.lerpColor(sc, c, m);
                }
                dst[o + x] = sc;
            }
        }
    }

    private static int sampleRows(int[] s, int w, int y0, int rows, int fh, float x, float y) {
        int x0 = (int) Math.floor(x), yy0 = (int) Math.floor(y);
        float fx = x - x0, fy = y - yy0;
        int c00 = rowPx(s, w, y0, rows, fh, x0, yy0), c10 = rowPx(s, w, y0, rows, fh, x0 + 1, yy0);
        int c01 = rowPx(s, w, y0, rows, fh, x0, yy0 + 1), c11 = rowPx(s, w, y0, rows, fh, x0 + 1, yy0 + 1);
        return Engine.lerpColor(Engine.lerpColor(c00, c10, fx), Engine.lerpColor(c01, c11, fx), fy);
    }

    private static int rowPx(int[] s, int w, int y0, int rows, int fh, int x, int y) {
        x = x < 0 ? 0 : (x >= w ? w - 1 : x);
        y = y < 0 ? 0 : (y >= fh ? fh - 1 : y);
        int r = y - y0;
        r = r < 0 ? 0 : (r >= rows ? rows - 1 : r);
        return s[r * w + x];
    }

    // ---------------------------------------------------------------------------------
    // Carrusel: todo el lienzo es un solo cuadro, para que los efectos empaten en los cortes

    /**
     * Look y efectos sobre una región del lienzo del carrusel (en su lugar).
     * px: w×h píxeles; el píxel (0,0) cae en el punto (canvasX0, 0) del lienzo y cada píxel
     * mide {@code scale} px del lienzo. canvasW × unit es el lienzo completo (unit = alto del slide).
     */
    public static void canvasPass(final Engine.Prep q, final Aux a, final int[] px, final int w, int h, final float canvasX0,
                                  final float scale, final float canvasW, final float unit) {
        Pipeline.parallel(h, new Pipeline.Rows() {
            @Override public void run(int y0, int y1) { canvasRows(q, a, px, w, y0, y1, canvasX0, scale, canvasW, unit); }
        });
    }

    static void canvasRows(Engine.Prep q, Aux a, int[] px, int w, int yStart, int yEnd, float canvasX0, float scale,
                           float canvasW, float unit) {
        final boolean motion = q.motion > 0 && a != null && a.moSq != null;
        final boolean light = q.fxLight() && a != null;
        final boolean frame = q.flare > 0 || q.leak > 0 || q.haze > 0;
        final float fwU = canvasW / unit;
        final float pxU = scale / unit;
        float[] t = new float[3];
        for (int y = yStart; y < yEnd; y++) {
            float cy = (y + 0.5f) * scale;
            float ny = cy / unit, uy = cy / unit;
            for (int x = 0; x < w; x++) {
                float cx = canvasX0 + (x + 0.5f) * scale;
                float nx = cx / canvasW, ux = cx / unit;
                int i = y * w + x;
                int c = px[i];
                if (motion) c = motion(q, a, c, nx, ny, 0);
                c = Engine.color(q, c, -1f, 0f);
                if (light) c = light(q, a, c, nx, ny, ux, uy, pxU);
                if (frame) {
                    t[0] = ((c >> 16) & 255) / 255f; t[1] = ((c >> 8) & 255) / 255f; t[2] = (c & 255) / 255f;
                    frame(q, t, nx, ny, ux, uy, fwU, 1f);
                    c = Engine.pack(t[0], t[1], t[2]);
                }
                px[i] = c;
            }
        }
    }

    /** Píxeles de desplazamiento del rojo y el azul en el carrusel (horizontal, igual en todo el lienzo). */
    public static float rgbShiftPx(Engine.Prep q, float scale, float unit) {
        return q.rgbSplit <= 0 ? 0 : q.rgbK() * 0.5f * unit / scale;
    }

    /** Aberración RGB en el carrusel: rojo a la derecha, azul a la izquierda. Devuelve un arreglo nuevo. */
    public static int[] rgbShift(int[] px, int w, int h, float shift) {
        if (shift <= 0) return px;
        int[] out = new int[px.length];
        for (int y = 0; y < h; y++) {
            int o = y * w;
            for (int x = 0; x < w; x++) {
                int c = px[o + x];
                int red = rowSample(px, o, w, x - shift), blue = rowSample(px, o, w, x + shift);
                out[o + x] = (c & 0xFF00FF00) | (red & 0x00FF0000) | (blue & 0x000000FF);
            }
        }
        return out;
    }

    private static int rowSample(int[] px, int o, int w, float x) {
        int x0 = (int) Math.floor(x);
        float f = x - x0;
        int a = px[o + Math.max(0, Math.min(w - 1, x0))], b = px[o + Math.max(0, Math.min(w - 1, x0 + 1))];
        return Engine.lerpColor(a, b, f);
    }

    // ---------------------------------------------------------------------------------

    static int sample(int[] img, int w, int h, float x, float y) {
        int x0 = (int) Math.floor(x), y0 = (int) Math.floor(y);
        float fx = x - x0, fy = y - y0;
        int ax = cl(x0, w), bx = cl(x0 + 1, w), ay = cl(y0, h), by = cl(y0 + 1, h);
        return Engine.lerpColor(Engine.lerpColor(img[ay * w + ax], img[ay * w + bx], fx),
            Engine.lerpColor(img[by * w + ax], img[by * w + bx], fx), fy);
    }

    private static float sampleF(float[] m, int w, int h, float nx, float ny) {
        float x = nx * w - 0.5f, y = ny * h - 0.5f;
        int x0 = (int) Math.floor(x), y0 = (int) Math.floor(y);
        float fx = x - x0, fy = y - y0;
        int ax = cl(x0, w), bx = cl(x0 + 1, w), ay = cl(y0, h), by = cl(y0 + 1, h);
        float t = m[ay * w + ax] + (m[ay * w + bx] - m[ay * w + ax]) * fx;
        float b = m[by * w + ax] + (m[by * w + bx] - m[by * w + ax]) * fx;
        return t + (b - t) * fy;
    }

    private static final ThreadLocal<float[]> S3 = new ThreadLocal<float[]>() {
        @Override protected float[] initialValue() { return new float[3]; }
    };

    private static float[] sample3(float[] m, int w, int h, float nx, float ny) {
        float x = nx * w - 0.5f, y = ny * h - 0.5f;
        int x0 = (int) Math.floor(x), y0 = (int) Math.floor(y);
        float fx = x - x0, fy = y - y0;
        int ax = cl(x0, w), bx = cl(x0 + 1, w), ay = cl(y0, h), by = cl(y0 + 1, h);
        float[] out = S3.get();
        for (int k = 0; k < 3; k++) {
            float a00 = m[3 * (ay * w + ax) + k], a10 = m[3 * (ay * w + bx) + k];
            float a01 = m[3 * (by * w + ax) + k], a11 = m[3 * (by * w + bx) + k];
            float t = a00 + (a10 - a00) * fx, b = a01 + (a11 - a01) * fx;
            out[k] = t + (b - t) * fy;
        }
        return out;
    }

    private static int cl(int v, int n) { return v < 0 ? 0 : (v >= n ? n - 1 : v); }
}
