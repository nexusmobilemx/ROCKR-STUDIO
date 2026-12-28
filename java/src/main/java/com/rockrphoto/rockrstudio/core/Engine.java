package com.rockrphoto.rockrstudio.core;

/**
 * Motor de edición en Java puro (sin Android), para poder probarlo en la computadora.
 * Trabaja con píxeles ARGB en arreglos int. El mismo código procesa la vista previa
 * y la foto completa al guardar, así lo que ves es lo que se guarda.
 *
 * Orden: mezcla de doble exposición → reducción de ruido y nitidez → desenfoque de fondo
 * → luz, color, look y ajustes de sujeto/fondo → (recorte) → viñeta, grano, textura y barras.
 */
public final class Engine {
    private Engine() {}

    private static final float[] TO_LIN = new float[256];
    private static final int FROM_N = 4096;          // cubre 0..4 en lineal
    private static final float[] FROM_LIN = new float[FROM_N + 1];

    static {
        for (int i = 0; i < 256; i++) TO_LIN[i] = (float) Math.pow(i / 255.0, 2.2);
        // Índice en raíz cuadrada: mucha más precisión cerca del negro
        for (int i = 0; i <= FROM_N; i++) {
            double t = i / (double) FROM_N;
            FROM_LIN[i] = (float) Math.pow(4.0 * t * t, 1 / 2.2);
        }
    }

    private static float fromLin(float v) {
        if (v <= 0) return 0;
        float f = (float) Math.sqrt(v * 0.25f) * FROM_N;
        int i = (int) f;
        if (i >= FROM_N) return FROM_LIN[FROM_N];
        float t = f - i;
        return FROM_LIN[i] + (FROM_LIN[i + 1] - FROM_LIN[i]) * t;
    }

    /** Valores ya combinados (manual + look) y tablas listas para usar por píxel. */
    /** Lo que necesita la mezcla de una capa de doble exposición. opacity01: 0..1. */
    public static Prep forDx(int blend, float opacity01, boolean inside) {
        Prep q = new Prep();
        q.dxBlend = blend; q.dxOpacity = clamp01(opacity01); q.dxInside = inside;
        return q;
    }

    public static final class Prep {
        final float[] curve = new float[1025];
        float temp, tint, sat, vib, clarity, sharpen, noise, vignette, grain, grainN, rough;
        int texture; float textureAmt; int bars;
        float vigCx = 0.5f, vigCy = 0.5f, vigSize = 50, vigRatio = 1f, vigFeather = 50, vigAngle = 0; int vigShape = 1;
        public float hp, hpRadius = 3; public boolean hpStrong, hpSubj;
        float shHue, shSat, hiHue, hiSat; final float[] shTint = new float[3], hiTint = new float[3];
        float bw, bwR, bwG, bwB;
        boolean selective; float selHue, selWidth, selDesat, selBoost;
        float expMul, yMul;
        // Locales
        boolean local; Params.Local subj, bg;
        // Doble exposición
        int dxBlend; float dxOpacity; boolean dxInside;
        boolean neighborhood;   // ruido o nitidez activos
        // Efectos de concierto (0..1)
        float glow, halation, stars, starLen, flare, flareX, flareY, motion, motionAngle, motionCx, motionCy;
        float rgbSplit, leak, haze;
        int flareColor, motionType, leakStyle, hazeColor;
        boolean motionSubject;
        public int fxProtect;
        /** Sujeto para los FX del cuadro final (en coordenadas del cuadro, vía la transformación inversa). */
        public Mask fSubj; public double[] fInv; public float fPw, fPh;

        public float frameSubj(float fx, float fy) {
            if (fSubj == null || fInv == null) return 0f;
            float sx = (float) (fInv[0] * fx + fInv[1] * fy + fInv[2]), sy = (float) (fInv[3] * fx + fInv[4] * fy + fInv[5]);
            return fSubj.sample(sx / fPw, sy / fPh);
        }
        float[] starCos = new float[0], starSin = new float[0];

        float rgbK() { return rgbSplit * 0.012f; }
        boolean fxLight() { return glow > 0 || halation > 0 || stars > 0; }
    }

    public static Prep prepare(Params p) {
        Prep q = new Prep();
        Looks.Look L = Looks.ALL[Math.max(0, Math.min(Looks.ALL.length - 1, p.look))];
        float a = p.look == 0 ? 0 : p.lookAmount / 100f;

        float exposure = p.exposure + L.exposure * a;
        float contrast = p.contrast + L.contrast * a;
        float highlights = p.highlights + L.highlights * a;
        float shadows = p.shadows + L.shadows * a;
        float whites = p.whites + L.whites * a;
        float blacks = p.blacks + L.blacks * a;
        float matte = p.matte + L.matte * a;
        buildCurve(q.curve, contrast / 100f, highlights / 100f, shadows / 100f, whites / 100f,
            blacks / 100f, clamp01(matte / 100f));

        q.expMul = (float) Math.pow(2, clamp(exposure, -100, 100) / 50.0); // ±2 EV
        q.yMul = (float) Math.pow(q.expMul, 1 / 2.2);
        q.temp = clamp(p.temperature + L.temperature * a, -100, 100) / 100f;
        q.tint = clamp(p.tint + L.tint * a, -100, 100) / 100f;
        q.sat = clamp(p.saturation + L.saturation * a, -100, 100) / 100f;
        q.vib = clamp(p.vibrance + L.vibrance * a, -100, 100) / 100f;
        q.clarity = clamp(p.clarity + L.clarity * a, -100, 100) / 100f;
        q.sharpen = clamp01(p.sharpen / 100f);
        q.noise = clamp01(p.noise / 100f);
        q.vignette = clamp(p.vignette + L.vignette * a, -100, 100) / 100f;
        q.vigCx = p.vigCx; q.vigCy = p.vigCy; q.vigSize = p.vigSize; q.vigRatio = p.vigRatio;
        q.vigFeather = p.vigFeather; q.vigShape = p.vigShape; q.vigAngle = p.vigAngle;
        q.hp = clamp01(p.hpAmount / 100f); q.hpRadius = Math.max(1, Math.min(10, p.hpRadius));
        q.hpStrong = p.hpStrong; q.hpSubj = p.hpSubject;
        q.grain = clamp01((p.grainAmount + L.grain * a) / 100f);
        q.grainN = 2400f + (500f - 2400f) * clamp01(p.grainSize / 100f);
        q.rough = clamp01(p.grainRough / 100f);
        q.texture = p.texture; q.textureAmt = clamp01(p.textureAmount / 100f);
        q.bars = p.bars;

        q.shHue = L.shadowHue; q.shSat = L.shadowSat * a;
        q.hiHue = L.highlightHue; q.hiSat = L.highlightSat * a;
        hueTint(q.shHue, q.shTint);
        hueTint(q.hiHue, q.hiTint);
        q.bw = L.bw * a; q.bwR = L.bwR; q.bwG = L.bwG; q.bwB = L.bwB;
        q.selective = L.selective && a > 0;
        q.selHue = L.selHue + p.orangeHue / 100f * 14f;
        q.selWidth = L.selWidth * (1f + p.orangeWidth / 100f * 0.6f);
        q.selDesat = L.selDesat * a; q.selBoost = L.selBoost * a;

        q.local = p.usesLocal();
        q.subj = p.subject; q.bg = p.background;
        q.dxBlend = p.dxBlend; q.dxOpacity = clamp01(p.dxOpacity / 100f); q.dxInside = p.dxInside;
        q.neighborhood = q.sharpen > 0 || q.noise > 0;

        q.glow = clamp01(p.glow / 100f); q.halation = clamp01(p.halation / 100f);
        q.stars = clamp01(p.stars / 100f);
        q.starLen = 0.025f + 0.16f * clamp01(p.starLength / 100f);
        int pts = p.starPoints <= 0 ? 4 : (p.starPoints == 1 ? 6 : 8);
        int lines = pts / 2;
        q.starCos = new float[lines]; q.starSin = new float[lines];
        double start = pts == 4 ? Math.PI / 4 : (pts == 6 ? Math.PI / 2 : 0);
        for (int i = 0; i < lines; i++) {
            double an = start + Math.PI * i / lines;
            q.starCos[i] = (float) Math.cos(an); q.starSin[i] = (float) Math.sin(an);
        }
        q.flare = clamp01(p.flare / 100f); q.flareX = p.flareX; q.flareY = p.flareY; q.flareColor = p.flareColor;
        q.motion = clamp01(p.motion / 100f); q.motionType = p.motionType; q.motionAngle = p.motionAngle;
        q.motionCx = p.motionCx; q.motionCy = p.motionCy; q.motionSubject = p.motionSubject; q.fxProtect = p.fxProtect;
        q.rgbSplit = clamp01(p.rgbSplit / 100f);
        q.leak = clamp01(p.leak / 100f); q.leakStyle = p.leakStyle;
        q.haze = clamp01(p.haze / 100f); q.hazeColor = p.hazeColor;
        return q;
    }

    /**
     * Para el carrusel: solo el look y su intensidad, píxel por píxel, sin viñeta, grano,
     * claridad ni nitidez. Así cada slide empata exacto con el de al lado.
     */
    public static Prep prepareLook(int look, float amount) { return prepareLook(look, amount, null); }

    /** Look del carrusel y, si fx no es null, sus efectos de concierto (para todo el lienzo). */
    public static Prep prepareLook(int look, float amount, Params fx) { return prepareCarousel(look, amount, null, fx); }

    /** Solo los ajustes de luz y color de UNA foto del carrusel (sin look ni efectos). */
    public static Prep prepareAdj(float[] adj) { return prepareCarousel(0, 0, adj, null); }

    /** Look + ajustes generales de luz y color del carrusel y, si fx no es null, sus efectos. */
    public static Prep prepareCarousel(int look, float amount, float[] adj, Params fx) {
        Params p = new Params();
        p.look = look; p.lookAmount = amount;
        Adjust.toParams(adj, p);
        if (fx != null) p.copyFxFrom(fx);
        Prep q = prepare(p);
        q.vignette = 0; q.grain = 0; q.texture = 0; q.bars = 0; q.clarity = 0;
        q.sharpen = 0; q.noise = 0; q.neighborhood = false; q.local = false; q.hp = 0;
        q.motionSubject = false; q.fxProtect = 0;
        if (fx == null) { q.glow = 0; q.halation = 0; q.stars = 0; q.flare = 0; q.motion = 0; q.rgbSplit = 0; q.leak = 0; q.haze = 0; }
        return q;
    }

    /** Curva de tonos sobre la luminancia (0..1), 1025 puntos. */
    static void buildCurve(float[] out, float c, float hl, float sh, float wh, float bl, float matte) {
        float bp = -bl * 0.10f, wp = 1f - wh * 0.10f;
        int n = out.length - 1;
        for (int i = 0; i <= n; i++) {
            float y = i / (float) n;
            float y1 = (y - bp) / (wp - bp);
            y1 = clamp01(y1);
            float wS = y1 * (1 - y1) * (1 - y1) / 0.148f;
            float wH = y1 * y1 * (1 - y1) / 0.148f;
            float y2 = y1 + sh * 0.22f * wS + hl * 0.22f * wH;
            y2 = clamp01(y2);
            float y3;
            if (c >= 0) {
                float s = y2 * y2 * (3 - 2 * y2);
                y3 = y2 + (s - y2) * c * 0.9f;
            } else {
                y3 = 0.5f + (y2 - 0.5f) * (1 + c * 0.45f);
            }
            y3 = clamp01(y3);
            float y4 = matte * 0.14f + y3 * (1 - matte * 0.19f);
            out[i] = clamp01(y4);
        }
    }

    private static void hueTint(float hue, float[] t) {
        float[] rgb = hsvToRgb(hue, 1f, 1f);
        float l = lum(rgb[0], rgb[1], rgb[2]);
        t[0] = rgb[0] - l; t[1] = rgb[1] - l; t[2] = rgb[2] - l;
    }

    // ---------------------------------------------------------------------------------
    // Etapa 1: doble exposición, ruido, nitidez, desenfoque de fondo, color

    /**
     * Procesa filas de una franja. {@code base} y {@code dx} tienen {@code rowsIn} filas
     * de ancho {@code w}; las filas a producir son [m0, rowsIn - m1). La fila 0 de la franja
     * es la fila {@code y0} de la imagen de tamaño imgW × imgH.
     *
     * @param dx    segunda foto ya colocada en estas coordenadas (alfa = dónde cubre), o null
     * @param dxMask borrador de la segunda foto (null = nada borrado)
     * @param subj  máscara de sujeto (null = sin máscara)
     * @param aux   mapas pequeños para claridad y desenfoque (puede ser null)
     */
    public static void processBand(Prep q, int[] base, int[] dx, int w, int rowsIn, int m0, int m1,
                                   int y0, int imgW, int imgH, Mask dxMask, Mask subj, Aux aux,
                                   int[] out, int outOffset) {
        int[] comp = compositeBand(q, base, dx, w, rowsIn, y0, imgW, imgH, dxMask, subj);
        colorRows(q, comp, w, rowsIn, m0, rowsIn - m1, m0, y0, imgW, imgH, subj, aux, out, outOffset);
    }

    /** Mezcla la segunda foto en una franja (o devuelve la base si no hay). */
    public static int[] compositeBand(Prep q, int[] base, int[] dx, int w, int rowsIn, int y0, int imgW, int imgH,
                                      Mask dxMask, Mask subj) {
        if (dx == null) return base;
        int[] comp = new int[w * rowsIn];
        for (int r = 0; r < rowsIn; r++) {
            float ny = (y0 + r + 0.5f) / imgH;
            int off = r * w;
            for (int x = 0; x < w; x++) {
                float nx = (x + 0.5f) / imgW;
                comp[off + x] = blendDx(q, base[off + x], dx[off + x], nx, ny, dxMask, subj);
            }
        }
        return comp;
    }

    /**
     * Procesa las filas [r0, r1) de una franja ya mezclada. La fila {@code firstOut} de la
     * franja se escribe en {@code out[outOffset]}.
     */
    public static void colorRows(Prep q, int[] comp, int w, int rowsIn, int r0, int r1, int firstOut,
                                 int y0, int imgW, int imgH, Mask subj, Aux aux, int[] out, int outOffset) {
        float longSide = Math.max(imgW, imgH);
        boolean light = q.fxLight() && aux != null;
        boolean motion = q.motion > 0 && aux != null && aux.moSq != null;
        for (int r = r0; r < r1; r++) {
            int iy = y0 + r;
            float ny = (iy + 0.5f) / imgH;
            float uy = (iy + 0.5f) / longSide;
            int off = r * w;
            int o = outOffset + (r - firstOut) * w;
            for (int x = 0; x < w; x++) {
                float nx = (x + 0.5f) / imgW;
                int c = comp[off + x];
                if (q.neighborhood) c = neighborhood(q, comp, w, rowsIn, x, r);
                float m = subj != null && (q.local || (motion && q.motionSubject) || (light && (q.fxProtect & 7) != 0)) ? subj.sample(nx, ny) : 0f;
                if (motion) c = Fx.motion(q, aux, c, nx, ny, m);
                if (q.local && aux != null && aux.blur != null) {
                    float b = (q.bg.blur + (q.subj.blur - q.bg.blur) * m) / 100f;
                    if (b > 0.001f) c = lerpColor(c, aux.sampleBlur(nx, ny), clamp01(b));
                }
                float yb = aux != null && aux.luma != null && q.clarity != 0 ? aux.sampleLuma(nx, ny) : -1f;
                int res = color(q, c, yb, q.local ? m : 0f);
                if (light) res = Fx.light(q, aux, res, nx, ny, (x + 0.5f) / longSide, uy, 1f / longSide, m);
                out[o + x] = res;
            }
        }
    }

    static int blendDx(Prep q, int a, int b, float nx, float ny, Mask dxMask, Mask subj) {
        int ba = b >>> 24;
        if (ba == 0) return a;
        float alpha = ba / 255f * q.dxOpacity;
        if (dxMask != null) alpha *= dxMask.sample(nx, ny);
        if (q.dxInside) alpha *= subj != null ? subj.sample(nx, ny) : 0f;
        if (alpha <= 0.001f) return a;
        float ar = ((a >> 16) & 255) / 255f, ag = ((a >> 8) & 255) / 255f, ab = (a & 255) / 255f;
        float br = ((b >> 16) & 255) / 255f, bg = ((b >> 8) & 255) / 255f, bb = (b & 255) / 255f;
        float rr = Blend.apply(q.dxBlend, ar, br);
        float rg = Blend.apply(q.dxBlend, ag, bg);
        float rb = Blend.apply(q.dxBlend, ab, bb);
        return pack(ar + (rr - ar) * alpha, ag + (rg - ag) * alpha, ab + (rb - ab) * alpha);
    }

    /** Reducción de ruido (bilateral 3×3) y nitidez (máscara de enfoque 3×3). */
    static int neighborhood(Prep q, int[] px, int w, int h, int x, int y) {
        int c = px[y * w + x];
        float cr = ((c >> 16) & 255), cg = ((c >> 8) & 255), cb = (c & 255);
        float cy = 0.299f * cr + 0.587f * cg + 0.114f * cb;
        float gr = 0, gg = 0, gb = 0, gw = 0;      // gaussiano
        float br = 0, bgc = 0, bb = 0, bw = 0;     // bilateral
        for (int dy = -1; dy <= 1; dy++) {
            int yy = Math.max(0, Math.min(h - 1, y + dy));
            for (int dx = -1; dx <= 1; dx++) {
                int xx = Math.max(0, Math.min(w - 1, x + dx));
                int p = px[yy * w + xx];
                float pr = ((p >> 16) & 255), pg = ((p >> 8) & 255), pb = (p & 255);
                float k = (dx == 0 ? 2 : 1) * (dy == 0 ? 2 : 1);
                gr += pr * k; gg += pg * k; gb += pb * k; gw += k;
                if (q.noise > 0) {
                    float py = 0.299f * pr + 0.587f * pg + 0.114f * pb;
                    float d = (py - cy) / 22f;
                    float kb = k / (1 + d * d);
                    br += pr * kb; bgc += pg * kb; bb += pb * kb; bw += kb;
                }
            }
        }
        gr /= gw; gg /= gw; gb /= gw;
        float rr = cr, rg = cg, rb = cb;
        if (q.noise > 0) {
            float t = q.noise * 0.9f;
            rr += (br / bw - rr) * t; rg += (bgc / bw - rg) * t; rb += (bb / bw - rb) * t;
        }
        if (q.sharpen > 0) {
            float s = q.sharpen * 1.4f;
            rr += (cr - gr) * s; rg += (cg - gg) * s; rb += (cb - gb) * s;
        }
        return pack(rr / 255f, rg / 255f, rb / 255f);
    }

    /** Luz, color, look y ajustes de sujeto/fondo para un píxel. m = cuánto es sujeto (0..1). */
    public static int color(Prep q, int argb, float yBlur, float m) {
        float r = TO_LIN[(argb >> 16) & 255], g = TO_LIN[(argb >> 8) & 255], b = TO_LIN[argb & 255];

        float mul = q.expMul, temp = q.temp;
        float lCon = 0, lSat = 0;
        if (q.local) {
            float le = q.bg.exposure + (q.subj.exposure - q.bg.exposure) * m;
            if (le != 0) mul *= (float) Math.pow(2, le / 50.0);
            temp += (q.bg.temperature + (q.subj.temperature - q.bg.temperature) * m) / 100f;
            lCon = (q.bg.contrast + (q.subj.contrast - q.bg.contrast) * m) / 100f;
            lSat = (q.bg.saturation + (q.subj.saturation - q.bg.saturation) * m) / 100f;
        }
        float wr = mul * (1 + 0.25f * temp + 0.06f * q.tint);
        float wg = mul * (1 - 0.18f * q.tint);
        float wb = mul * (1 - 0.25f * temp + 0.06f * q.tint);
        r = fromLin(r * wr); g = fromLin(g * wg); b = fromLin(b * wb);

        // Claridad: contraste local con la luminancia desenfocada
        float y = lum(r, g, b);
        if (yBlur >= 0 && q.clarity != 0) {
            float d = (y - yBlur * q.yMul) * q.clarity * 1.3f;
            float wmid = 1 - (2 * y - 1) * (2 * y - 1);
            d *= Math.max(0, wmid);
            r += d; g += d; b += d;
            y = lum(r, g, b);
        }

        // Curva de tonos sobre la luminancia, conservando el tono del color
        float yc = clamp01(y);
        float f = yc * 1024f; int i = (int) f; if (i >= 1024) i = 1023;
        float y2 = q.curve[i] + (q.curve[i + 1] - q.curve[i]) * (f - i);
        if (lCon != 0) y2 = clamp01(0.5f + (y2 - 0.5f) * (1 + lCon * 0.5f));
        float k = y > 0.0005f ? y2 / y : 2.5f;
        float gk = k <= 1 ? k : (float) Math.sqrt(Math.min(k, 2.5f));
        r = y2 + (r - y) * gk; g = y2 + (g - y) * gk; b = y2 + (b - y) * gk;
        y = y2;

        // Saturación y vibrancia
        float s = 1 + q.sat + lSat;
        if (q.vib != 0) {
            float mx = Math.max(r, Math.max(g, b)), mn = Math.min(r, Math.min(g, b));
            float chroma = clamp01(mx - mn);
            s *= q.vib > 0 ? 1 + q.vib * (1 - chroma) * (1 - chroma) * 0.9f : 1 + q.vib * 0.7f;
        }
        if (s != 1) {
            s = Math.max(0, s);
            r = y + (r - y) * s; g = y + (g - y) * s; b = y + (b - y) * s;
        }

        // Virado de sombras y luces
        if (q.shSat > 0 || q.hiSat > 0) {
            float ws = (1 - y) * (1 - y) * q.shSat * 0.30f;
            float wh = y * y * q.hiSat * 0.30f;
            r += q.shTint[0] * ws + q.hiTint[0] * wh;
            g += q.shTint[1] * ws + q.hiTint[1] * wh;
            b += q.shTint[2] * ws + q.hiTint[2] * wh;
        }

        // Color selectivo (Naranja oscuro)
        if (q.selective) {
            float mx = Math.max(r, Math.max(g, b)), mn = Math.min(r, Math.min(g, b));
            float ch = mx - mn;
            float keep = 0;
            if (ch > 0.01f && mx > 0) {
                float h = hue(r, g, b, mx, mn);
                float dist = Math.abs(h - q.selHue);
                if (dist > 180) dist = 360 - dist;
                keep = 1 - smooth(q.selWidth * 0.55f, q.selWidth, dist);
                keep *= smooth(0.05f, 0.22f, ch / mx);
            }
            float yy = lum(r, g, b);
            float t = (1 - q.selDesat * (1 - keep)) * (1 + q.selBoost * keep);
            r = yy + (r - yy) * t; g = yy + (g - yy) * t; b = yy + (b - yy) * t;
        }

        // Blanco y negro
        if (q.bw > 0) {
            float gray = r * q.bwR + g * q.bwG + b * q.bwB;
            r += (gray - r) * q.bw; g += (gray - g) * q.bw; b += (gray - b) * q.bw;
        }
        return pack(r, g, b);
    }

    // ---------------------------------------------------------------------------------
    // Etapa 2 (ya recortada): viñeta, grano, textura y barras de cine

    /**
     * Semiejes de la viñeta en coordenadas del cuadro (0..1 en ancho y en alto). Elipse: sigue la forma del cuadro
     * (ratio = alto relativo). Círculo: redondo de verdad, medido sobre el lado corto.
     */
    public static float[] vigAxes(float size, float ratio, int shape, float fw, float fh) {
        float a = 0.15f + 0.6f * clamp01(size / 100f);
        if (shape == 0) { float r = a * Math.min(fw, fh); return new float[]{r / fw, r / fh}; }
        return new float[]{a, a * ratio};
    }

    public static boolean hasFrameEffects(Prep q) {
        return q.vignette != 0 || q.grain > 0 || (q.texture > 0 && q.textureAmt > 0) || q.bars > 0
            || q.flare > 0 || q.leak > 0 || q.haze > 0;
    }

    /** Aplica a filas [y0, y0+rows) de un cuadro W×H. px tiene rows*W valores desde offset. */
    public static void frameBand(Prep q, int[] px, int offset, int fw, int fh, int y0, int rows) {
        float longSide = Math.max(fw, fh);
        float[] va = vigAxes(q.vigSize, q.vigRatio, q.vigShape, fw, fh);
        float vax = Math.max(1e-3f, va[0]), vay = Math.max(1e-3f, va[1]);
        float vw = 0.15f + 0.85f * clamp01(q.vigFeather / 100f);
        float vig0 = 1 - 0.4f * vw, vig1 = 1 + vw;
        // giro de la forma: se mide en píxeles para que la elipse no se deforme
        double va0 = Math.toRadians(q.vigAngle);
        float vcos = (float) Math.cos(va0), vsin = (float) Math.sin(va0);
        float vpx = vax * fw, vpy = vay * fh;
        int barH = 0;
        if (q.bars > 0) {
            float ar = q.bars == 1 ? 2.39f : 1.85f;
            float fa = fw / (float) fh;
            if (fa < ar) barH = Math.round((fh - fw / ar) / 2f);
        }
        for (int r = 0; r < rows; r++) {
            int y = y0 + r;
            int o = offset + r * fw;
            if (y < barH || y >= fh - barH) {
                for (int x = 0; x < fw; x++) px[o + x] = 0xFF000000;
                continue;
            }
            float ny = (y + 0.5f) / fh;
            float vy = (ny - 0.5f) * 2f;
            float uy = (y + 0.5f) / longSide;
            for (int x = 0; x < fw; x++) {
                int c = px[o + x];
                float cr = ((c >> 16) & 255) / 255f, cg = ((c >> 8) & 255) / 255f, cb = (c & 255) / 255f;
                float nx = (x + 0.5f) / fw;
                if (q.vignette != 0) {
                    float dxp = (nx - q.vigCx) * fw, dyp = (ny - q.vigCy) * fh;
                    float ex = (dxp * vcos + dyp * vsin) / vpx, ey = (-dxp * vsin + dyp * vcos) / vpy;
                    float d = (float) Math.sqrt(ex * ex + ey * ey);
                    float t = smooth(vig0, vig1, d);
                    if (q.vignette < 0) {
                        float k = 1 + q.vignette * t;
                        cr *= k; cg *= k; cb *= k;
                    } else {
                        float k = q.vignette * 0.8f * t;
                        cr += (1 - cr) * k; cg += (1 - cg) * k; cb += (1 - cb) * k;
                    }
                }
                float ux = (x + 0.5f) / longSide;
                if (q.flare > 0 || q.leak > 0 || q.haze > 0) {
                    float[] t = TEX.get();
                    t[0] = cr; t[1] = cg; t[2] = cb;
                    float fm = (q.fxProtect & (8 | 64 | 128)) != 0 ? q.frameSubj(x + 0.5f, y + 0.5f) : 0f;
                    Fx.frame(q, t, nx, ny, ux, uy, fw / longSide, fh / longSide, fm);
                    cr = t[0]; cg = t[1]; cb = t[2];
                }
                if (q.texture > 0 && q.textureAmt > 0) {
                    float[] t = TEX.get();
                    t[0] = cr; t[1] = cg; t[2] = cb;
                    Texture.apply(q.texture, q.textureAmt, ux, uy, t);
                    cr = t[0]; cg = t[1]; cb = t[2];
                }
                if (q.grain > 0) {
                    float u = ux * q.grainN, v = uy * q.grainN;
                    float n = Noise.value(u, v, 11) * (1 - q.rough * 0.5f)
                        + Noise.value(u * 2.1f, v * 2.1f, 23) * q.rough * 0.6f;
                    float yy = lum(cr, cg, cb);
                    float w = 0.35f + 2.6f * clamp01(yy) * (1 - clamp01(yy));
                    float d = n * q.grain * 0.16f * w;
                    cr += d; cg += d; cb += d;
                }
                px[o + x] = pack(cr, cg, cb);
            }
        }
    }

    private static final ThreadLocal<float[]> TEX = new ThreadLocal<float[]>() {
        @Override protected float[] initialValue() { return new float[3]; }
    };

    // ---------------------------------------------------------------------------------
    // Utilidades

    static float lum(float r, float g, float b) { return 0.299f * r + 0.587f * g + 0.114f * b; }

    static float clamp01(float v) { return v < 0 ? 0 : (v > 1 ? 1 : v); }

    static float clamp(float v, float lo, float hi) { return v < lo ? lo : (v > hi ? hi : v); }

    static float smooth(float e0, float e1, float x) {
        float t = clamp01((x - e0) / (e1 - e0));
        return t * t * (3 - 2 * t);
    }

    public static int pack(float r, float g, float b) {
        int ir = (int) (clamp01(r) * 255f + 0.5f), ig = (int) (clamp01(g) * 255f + 0.5f), ib = (int) (clamp01(b) * 255f + 0.5f);
        return 0xFF000000 | (ir << 16) | (ig << 8) | ib;
    }

    static int lerpColor(int a, int b, float t) {
        int ar = (a >> 16) & 255, ag = (a >> 8) & 255, ab = a & 255;
        int br = (b >> 16) & 255, bg = (b >> 8) & 255, bb = b & 255;
        return 0xFF000000 | (Math.round(ar + (br - ar) * t) << 16) | (Math.round(ag + (bg - ag) * t) << 8)
            | Math.round(ab + (bb - ab) * t);
    }

    static float hue(float r, float g, float b, float mx, float mn) {
        float d = mx - mn, h;
        if (mx == r) h = 60 * (((g - b) / d) % 6);
        else if (mx == g) h = 60 * ((b - r) / d + 2);
        else h = 60 * ((r - g) / d + 4);
        return h < 0 ? h + 360 : h;
    }

    static float[] hsvToRgb(float h, float s, float v) {
        float c = v * s, x = c * (1 - Math.abs((h / 60f) % 2 - 1)), m = v - c;
        float r, g, b;
        if (h < 60) { r = c; g = x; b = 0; }
        else if (h < 120) { r = x; g = c; b = 0; }
        else if (h < 180) { r = 0; g = c; b = x; }
        else if (h < 240) { r = 0; g = x; b = c; }
        else if (h < 300) { r = x; g = 0; b = c; }
        else { r = c; g = 0; b = x; }
        return new float[]{r + m, g + m, b + m};
    }
}
