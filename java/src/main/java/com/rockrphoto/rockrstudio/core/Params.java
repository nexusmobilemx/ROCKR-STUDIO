package com.rockrphoto.rockrstudio.core;

/**
 * Todos los valores de una edición. Los controles van de -100 a 100 (o de 0 a 100)
 * como en la pantalla; el motor los convierte. Se copia completo para deshacer.
 */
public final class Params {
    // Look
    public int look = 0;            // 0 = Original, 1..6 = Looks.ALL
    public float lookAmount = 80;   // 0..100
    public float orangeHue = 0;     // -100 rojizo .. 100 amarillento (solo Naranja oscuro)
    public float orangeWidth = 0;   // -100 estrecho .. 100 amplio

    // Luz
    public float exposure, contrast, highlights, shadows, whites, blacks;
    // Color
    public float temperature, tint, vibrance, saturation;
    // Efectos
    public float clarity, sharpen, noise, vignette, matte;
    public float grainAmount, grainSize = 30, grainRough = 40;
    public int texture = 0;          // 0 ninguna, 1 polvo, 2 rayones, 3 papel
    public float textureAmount = 50;
    public int bars = 0;             // 0 no, 1 = 2.39:1, 2 = 1.85:1
    // Viñeta con centro y forma (vignette arriba: negativo = oscura, positivo = clara)
    public float vigCx = 0.5f, vigCy = 0.5f; // centro en el cuadro final (0..1)
    public float vigSize = 50;               // Rango 0..100
    public float vigRatio = 1f;              // elipse: alto/ancho relativo al cuadro
    public float vigFeather = 50;            // Suavidad 0..100
    public int vigShape = 1;                 // 0 círculo, 1 elipse
    public float vigAngle = 0;               // giro de la forma, grados (-90..90)
    // Enfoque (paso alto)
    public float hpAmount = 0;               // 0..100
    public float hpRadius = 3;               // 1..10
    public boolean hpStrong = false;         // modo Fuerte (si no, Suave)
    public boolean hpSubject = false;        // solo al sujeto
    public float subFeather = 0;             // suavizar el borde de la máscara del sujeto, 0..100
    public float subEdge = 0;                // mover el borde: negativo hacia adentro, positivo hacia afuera, -100..100

    // Recorte (en la imagen ya orientada)
    public int rot90 = 0;            // vueltas de 90° a la derecha
    public float straighten = 0;     // grados, -45..45
    public int aspect = 0;           // índice en Geometry.ASPECT_RATIOS
    public boolean aspectLandscape = false;
    public float cropL = 0, cropT = 0, cropR = 1, cropB = 1;

    // Sujeto y fondo
    public final Local subject = new Local();
    public final Local background = new Local();

    // Doble exposición
    public boolean dxOn = false;
    public int dxBlend = 1;          // índice en Blend.NAMES (1 = Trama)
    public float dxOpacity = 70;
    public boolean dxInside = false;
    public float dxCx = 0.5f, dxCy = 0.5f;   // centro, normalizado a la foto base
    public float dxScale = 1f;               // ancho de la segunda foto / ancho de la base
    public float dxAngle = 0;                // grados
    /** Orden de la capa de doble exposición que se está editando (las capas se mezclan de menor a mayor). */
    public int dxZ = 0;
    /** Las otras capas de doble exposición (hasta 3 más). La que se edita siempre es la de los campos dx*. */
    public final java.util.ArrayList<Dx> dxMore = new java.util.ArrayList<>();

    public static final class Dx {
        public boolean on = true;
        public int blend = 1;
        public float opacity = 70;
        public boolean inside;
        public float cx = 0.5f, cy = 0.5f, scale = 1f, angle;
        public int z;
        /** Ajustes propios de esta foto (Capas con "Ajustes por foto"); null = sin ajustes. */
        public Params adj;
        public Dx copy() {
            Dx d = new Dx();
            d.on = on; d.blend = blend; d.opacity = opacity; d.inside = inside;
            d.cx = cx; d.cy = cy; d.scale = scale; d.angle = angle; d.z = z;
            d.adj = adj == null ? null : adj.copy();
            return d;
        }
    }

    /** La capa que se edita, como Dx. */
    public Dx primaryDx() {
        Dx d = new Dx();
        d.on = dxOn; d.blend = dxBlend; d.opacity = dxOpacity; d.inside = dxInside;
        d.cx = dxCx; d.cy = dxCy; d.scale = dxScale; d.angle = dxAngle; d.z = dxZ;
        d.adj = adjDx;
        return d;
    }

    /** Pone d como la capa que se edita. */
    public void setPrimaryDx(Dx d) {
        dxOn = d.on; dxBlend = d.blend; dxOpacity = d.opacity; dxInside = d.inside;
        dxCx = d.cx; dxCy = d.cy; dxScale = d.scale; dxAngle = d.angle; dxZ = d.z;
        adjDx = d.adj;
    }

    // Lienzo 9:16 (recorte 9:16 vertical): la base se acomoda libre sobre un fondo negro
    public float cvCx = 0.5f, cvCy = 0.5f;   // centro de la base en el lienzo (0..1)
    public float cvScale = -1;               // ancho de la base / ancho del lienzo (-1 = aún sin acomodar)
    public float cvAngle = 0;                // grados

    // Capas: "Ajustes por foto"
    public boolean perPhoto = false;
    public int layerSel = 0;                 // 0 la base, 1 la capa de doble exposición que se edita
    /** Ajustes guardados de cada destino. El destino activo vive en los campos de arriba (looks, luz, color...). */
    public Params adjGlobal, adjBase, adjDx;

    public static final int T_GLOBAL = 0, T_BASE = 1, T_DX = 2;

    /** A quién le llegan ahora los botones de ajuste. */
    public int target() { return perPhoto ? (layerSel == 1 && dxOn ? T_DX : T_BASE) : T_GLOBAL; }

    public Params slot(int t) { return t == T_GLOBAL ? adjGlobal : (t == T_BASE ? adjBase : adjDx); }

    public void setSlot(int t, Params v) {
        if (t == T_GLOBAL) adjGlobal = v; else if (t == T_BASE) adjBase = v; else adjDx = v;
    }

    /** Guarda los ajustes de arriba en el lugar del destino activo. */
    public void flushTarget() {
        Params s = new Params();
        s.copyAdjFrom(this);
        setSlot(target(), s.isNeutralAdj() ? null : s);
    }

    /** Pone arriba los ajustes guardados del destino activo. */
    public void loadTarget() {
        Params s = slot(target());
        copyAdjFrom(s != null ? s : NEUTRAL);
    }

    /** Los ajustes de un destino (los de arriba si es el activo; null = sin ajustes). */
    public Params adjFor(int t) {
        if (t == target()) return isNeutralAdj() ? null : this;
        Params s = slot(t);
        return s == null || s.isNeutralAdj() ? null : s;
    }

    private static final Params NEUTRAL = new Params();
    private static final java.util.HashSet<String> NOT_ADJ = new java.util.HashSet<>(java.util.Arrays.asList(
        "rot90", "straighten", "aspect", "aspectLandscape", "cropL", "cropT", "cropR", "cropB",
        "dxOn", "dxBlend", "dxOpacity", "dxInside", "dxCx", "dxCy", "dxScale", "dxAngle", "dxZ", "dxMore",
        "cvCx", "cvCy", "cvScale", "cvAngle", "perPhoto", "layerSel", "adjGlobal", "adjBase", "adjDx",
        "T_GLOBAL", "T_BASE", "T_DX", "NEUTRAL", "NOT_ADJ", "ADJ_FIELDS", "subject", "background"));
    /** Copia solo los ajustes (looks, luz, color, efectos, sujeto, FX), no el recorte ni las capas. */
    public void copyAdjFrom(Params o) {
        ParamsAdj.copy(this, o);   // web: sin reflexión
        subject.copyFrom(o.subject); background.copyFrom(o.background);
    }

    /** Firma de los ajustes (para cachés). */
    public String adjKey() {
        StringBuilder b = new StringBuilder();
        ParamsAdj.key(this, b);   // web: sin reflexión
        Local[] ls = {subject, background};
        for (Local l : ls) b.append(l.exposure).append(',').append(l.contrast).append(',').append(l.saturation).append(',')
            .append(l.temperature).append(',').append(l.blur).append(';');
        return b.toString();
    }

    private static String neutralKey;

    public boolean isNeutralAdj() {
        if (neutralKey == null) neutralKey = new Params().adjKey();
        return adjKey().equals(neutralKey);
    }

    // FX de concierto
    public float glow, glowSize = 50;        // resplandor de las luces
    public float halation;                   // halo rojizo de película
    public float stars, starLength = 50;     // destellos estrella
    public int starPoints = 1;               // 0 = 4 puntas, 1 = 6, 2 = 8
    public float flare;                      // destello anamórfico
    public float flareX = 0.5f, flareY = 0.3f;   // en el cuadro final (0..1)
    public int flareColor = 0;               // 0 azul, 1 cálido
    public float motion;                     // movimiento
    public int motionType = 0;               // 0 zoom, 1 dirección, 2 giro
    public float motionAngle = 0;            // grados (dirección)
    public float motionCx = 0.5f, motionCy = 0.5f;   // centro, en la foto (0..1)
    public boolean motionSubject = false;    // el músico queda nítido
    /** FX que no tocan al sujeto (bits: 0 glow, 1 halación, 2 destellos, 3 destello, 5 RGB, 6 fugas, 7 neblina; movimiento = motionSubject). */
    public int fxProtect = 0;
    public float rgbSplit;                   // aberración RGB
    public float leak;                       // fugas de luz
    public int leakStyle = 0;
    public float haze;                       // neblina
    public int hazeColor = 0;

    public boolean usesFx() {
        return glow > 0 || halation > 0 || stars > 0 || flare > 0 || motion > 0 || rgbSplit > 0 || leak > 0 || haze > 0;
    }

    public void resetFx() {
        glow = 0; glowSize = 50; halation = 0; stars = 0; starLength = 50; starPoints = 1;
        flare = 0; flareX = 0.5f; flareY = 0.3f; flareColor = 0;
        motion = 0; motionType = 0; motionAngle = 0; motionCx = 0.5f; motionCy = 0.5f; motionSubject = false; fxProtect = 0;
        rgbSplit = 0; leak = 0; leakStyle = 0; haze = 0; hazeColor = 0;
    }

    public void copyFxFrom(Params o) {
        glow = o.glow; glowSize = o.glowSize; halation = o.halation; stars = o.stars; starLength = o.starLength;
        starPoints = o.starPoints; flare = o.flare; flareX = o.flareX; flareY = o.flareY; flareColor = o.flareColor;
        motion = o.motion; motionType = o.motionType; motionAngle = o.motionAngle; motionCx = o.motionCx;
        motionCy = o.motionCy; motionSubject = o.motionSubject; fxProtect = o.fxProtect; rgbSplit = o.rgbSplit; leak = o.leak;
        leakStyle = o.leakStyle; haze = o.haze; hazeColor = o.hazeColor;
    }

    public static final class Local {
        public float exposure, contrast, saturation, temperature, blur;

        public boolean isZero() {
            return exposure == 0 && contrast == 0 && saturation == 0 && temperature == 0 && blur == 0;
        }

        public void copyFrom(Local o) {
            exposure = o.exposure; contrast = o.contrast; saturation = o.saturation;
            temperature = o.temperature; blur = o.blur;
        }
    }

    public Params copy() {
        Params p = new Params();
        p.look = look; p.lookAmount = lookAmount; p.orangeHue = orangeHue; p.orangeWidth = orangeWidth;
        p.exposure = exposure; p.contrast = contrast; p.highlights = highlights; p.shadows = shadows;
        p.whites = whites; p.blacks = blacks;
        p.temperature = temperature; p.tint = tint; p.vibrance = vibrance; p.saturation = saturation;
        p.clarity = clarity; p.sharpen = sharpen; p.noise = noise; p.vignette = vignette; p.matte = matte;
        p.grainAmount = grainAmount; p.grainSize = grainSize; p.grainRough = grainRough;
        p.texture = texture; p.textureAmount = textureAmount; p.bars = bars;
        p.vigCx = vigCx; p.vigCy = vigCy; p.vigSize = vigSize; p.vigRatio = vigRatio; p.vigFeather = vigFeather; p.vigShape = vigShape; p.vigAngle = vigAngle;
        p.hpAmount = hpAmount; p.hpRadius = hpRadius; p.hpStrong = hpStrong; p.hpSubject = hpSubject;
        p.subFeather = subFeather; p.subEdge = subEdge;
        p.rot90 = rot90; p.straighten = straighten; p.aspect = aspect; p.aspectLandscape = aspectLandscape;
        p.cropL = cropL; p.cropT = cropT; p.cropR = cropR; p.cropB = cropB;
        p.subject.copyFrom(subject); p.background.copyFrom(background);
        p.dxOn = dxOn; p.dxBlend = dxBlend; p.dxOpacity = dxOpacity; p.dxInside = dxInside;
        p.dxCx = dxCx; p.dxCy = dxCy; p.dxScale = dxScale; p.dxAngle = dxAngle; p.dxZ = dxZ;
        for (Dx d : dxMore) p.dxMore.add(d.copy());
        p.copyFxFrom(this);
        p.cvCx = cvCx; p.cvCy = cvCy; p.cvScale = cvScale; p.cvAngle = cvAngle;
        p.perPhoto = perPhoto; p.layerSel = layerSel;
        p.adjGlobal = adjGlobal == null ? null : adjGlobal.copy();
        p.adjBase = adjBase == null ? null : adjBase.copy();
        p.adjDx = adjDx == null ? null : adjDx.copy();
        return p;
    }

    /** ¿Algún ajuste de sujeto o fondo? Si no, no hace falta la máscara. */
    public boolean usesLocal() {
        return !subject.isZero() || !background.isZero();
    }

    public void resetVignetteShape() { vigCx = 0.5f; vigCy = 0.5f; vigSize = 50; vigRatio = 1f; vigFeather = 50; vigShape = 1; vigAngle = 0; }

    public void resetSharpen() { hpAmount = 0; hpRadius = 3; hpStrong = false; hpSubject = false; }

    public boolean geometryEquals(Params o) {
        return rot90 == o.rot90 && straighten == o.straighten && cropL == o.cropL && cropT == o.cropT
            && cropR == o.cropR && cropB == o.cropB;
    }
}
