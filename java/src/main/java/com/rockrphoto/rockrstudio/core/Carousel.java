package com.rockrphoto.rockrstudio.core;

import java.util.ArrayList;

/**
 * Un carrusel: un lienzo continuo de N slides de 1080 × 1440 (3:4) con fotos como capas.
 * Todas las medidas están en píxeles del lienzo final. Java puro para poder probarlo.
 */
public final class Carousel {
    public static final int SW = 1080, SH = 1440;     // slide 3:4 para Instagram
    public static final int MIN_SLIDES = 1, MAX_SLIDES = 20, MAX_SPAN = 3;
    /** Modos de fusión, en el mismo orden que el editor. */
    public static final String[] BLEND_NAMES = {"Normal", "Trama", "Multiplicar", "Superponer", "Luz suave", "Aclarar", "Oscurecer", "Diferencia"};

    public int slides = 4;
    public int background = 0xFF000000;
    public int look = 0;
    public float lookAmount = 80;
    public final ArrayList<Layer> layers = new ArrayList<>();   // de atrás hacia adelante
    /** Efectos de concierto para todo el lienzo (solo se usan sus campos de FX). */
    public final Params fx = new Params();
    /** Ajustes generales de luz y color, encima de los de cada foto. */
    public final float[] adj = new float[Adjust.N];

    public static final class Layer {
        public String source;          // uri de la foto
        public int pw, ph;             // tamaño de la foto ya orientada (px)
        public int orientation;        // grados para orientarla
        public float c0x, c0y, c1x, c1y;   // recorte, en px de la foto
        public float scale = 1;        // px del lienzo por px de la foto
        public float x, y;             // centro del marco en el lienzo
        public float angle;            // grados
        /** Zona: slides que puede ocupar. zoneSpan 0 = libre (sin límite), 1..3 = slides. */
        public int zoneStart, zoneSpan;
        /** Fusión con lo de abajo (índice de BLEND_NAMES) y opacidad 0..1. */
        public int blend;
        public float opacity = 1;
        /** Pincel borrar/restaurar en coordenadas de la foto (255 = se ve). null = sin pincel. */
        public byte[] mask;
        public int maskW, maskH;
        public int maskVersion;        // cambia con cada trazo (para refrescar la vista)
        /** Ajustes de luz y color de esta foto (Adjust.NAMES). null = sin ajustes. */
        public float[] adj;
        /** Candado: la foto no se mueve ni se edita hasta quitarlo. */
        public boolean locked;

        public float frameW() { return (c1x - c0x) * scale; }
        public float frameH() { return (c1y - c0y) * scale; }

        public Layer copy() {
            Layer l = new Layer();
            l.source = source; l.pw = pw; l.ph = ph; l.orientation = orientation;
            l.c0x = c0x; l.c0y = c0y; l.c1x = c1x; l.c1y = c1y;
            l.scale = scale; l.x = x; l.y = y; l.angle = angle;
            l.zoneStart = zoneStart; l.zoneSpan = zoneSpan;
            l.blend = blend; l.opacity = opacity; l.locked = locked;
            if (mask != null) { l.mask = mask.clone(); l.maskW = maskW; l.maskH = maskH; l.maskVersion = maskVersion; }
            if (adj != null) l.adj = adj.clone();
            return l;
        }

        /** Rectángulo de la zona en el lienzo {izq, arriba, der, abajo}, o null si es libre. */
        public float[] zone() {
            if (zoneSpan <= 0) return null;
            return new float[]{zoneStart * SW, 0, (zoneStart + zoneSpan) * SW, SH};
        }

        /** Lo que se ve de la capa: su marco recortado a la zona {izq, arriba, der, abajo}. */
        public float[] visibleBounds() {
            float[] b = bounds();
            float[] z = zone();
            if (z == null) return b;
            return new float[]{Math.max(b[0], z[0]), Math.max(b[1], z[1]), Math.min(b[2], z[2]), Math.min(b[3], z[3])};
        }

        /** Crea el pincel (todo visible) si no existe. Lado largo de 512. */
        public void ensureMask() {
            if (mask != null) return;
            float k = 512f / Math.max(pw, ph);
            maskW = Math.max(8, Math.round(pw * k)); maskH = Math.max(8, Math.round(ph * k));
            mask = new byte[maskW * maskH];
            java.util.Arrays.fill(mask, (byte) 255);
        }

        /** Pinta en el pincel con un punto del lienzo. radiusCanvas en px del lienzo. */
        public void brush(float px, float py, float radiusCanvas, boolean restore) {
            ensureMask();
            float[] p = toLocal(px, py);
            float fx = p[0] / scale + (c0x + c1x) / 2, fy = p[1] / scale + (c0y + c1y) / 2;   // px de la foto
            float mx = fx * maskW / pw, my = fy * maskH / ph;
            float r = radiusCanvas / scale * maskW / pw;
            new Mask(maskW, maskH, mask).dab(mx, my, Math.max(1, r), restore, 0.6f);
            maskVersion++;
        }

        public boolean hasMaskEdits() {
            if (mask == null) return false;
            for (byte b : mask) if (b != (byte) 255) return true;
            return false;
        }

        /** Las 4 esquinas del marco en el lienzo: x0,y0,x1,y1,... (sup-izq, sup-der, inf-der, inf-izq). */
        public float[] corners() {
            float hw = frameW() / 2, hh = frameH() / 2;
            double a = Math.toRadians(angle);
            float cos = (float) Math.cos(a), sin = (float) Math.sin(a);
            float[] lx = {-hw, hw, hw, -hw}, ly = {-hh, -hh, hh, hh};
            float[] out = new float[8];
            for (int i = 0; i < 4; i++) {
                out[2 * i] = x + lx[i] * cos - ly[i] * sin;
                out[2 * i + 1] = y + lx[i] * sin + ly[i] * cos;
            }
            return out;
        }

        /** Rectángulo que encierra el marco (girado): {izq, arriba, der, abajo}. */
        public float[] bounds() {
            float[] c = corners();
            float l = c[0], t = c[1], r = c[0], b = c[1];
            for (int i = 1; i < 4; i++) {
                l = Math.min(l, c[2 * i]); r = Math.max(r, c[2 * i]);
                t = Math.min(t, c[2 * i + 1]); b = Math.max(b, c[2 * i + 1]);
            }
            return new float[]{l, t, r, b};
        }

        /** ¿El punto (en el lienzo) cae en lo que se ve de la capa (marco y zona)? */
        public boolean contains(float px, float py) {
            float[] z = zone();
            if (z != null && (px < z[0] || px > z[2] || py < z[1] || py > z[3])) return false;
            float[] p = toLocal(px, py);
            return Math.abs(p[0]) <= frameW() / 2 && Math.abs(p[1]) <= frameH() / 2;
        }

        /** Del lienzo a coordenadas del marco (centro = 0, sin giro). */
        public float[] toLocal(float px, float py) {
            double a = Math.toRadians(-angle);
            float dx = px - x, dy = py - y;
            float cos = (float) Math.cos(a), sin = (float) Math.sin(a);
            return new float[]{dx * cos - dy * sin, dx * sin + dy * cos};
        }

        /** Mueve un borde del marco sin que la foto se mueva. side: 0 izq, 1 arriba, 2 der, 3 abajo. */
        public void cropEdge(int side, float deltaLocal) {
            float d = deltaLocal / scale;      // en px de la foto
            float min = 24 / scale;            // marco mínimo de 24 px en el lienzo
            float shift;                       // cuánto se mueve el centro (local, en px del lienzo)
            switch (side) {
                case 0: { float n = clamp(c0x + d, 0, c1x - min); shift = (n - c0x) * scale / 2; c0x = n; moveLocal(shift, 0); break; }
                case 2: { float n = clamp(c1x + d, c0x + min, pw); shift = (n - c1x) * scale / 2; c1x = n; moveLocal(shift, 0); break; }
                case 1: { float n = clamp(c0y + d, 0, c1y - min); shift = (n - c0y) * scale / 2; c0y = n; moveLocal(0, shift); break; }
                default: { float n = clamp(c1y + d, c0y + min, ph); shift = (n - c1y) * scale / 2; c1y = n; moveLocal(0, shift); break; }
            }
        }

        /** Desplaza la foto dentro del marco (el marco queda fijo). Delta en el lienzo. */
        public void panContent(float dxCanvas, float dyCanvas) {
            double a = Math.toRadians(-angle);
            float cos = (float) Math.cos(a), sin = (float) Math.sin(a);
            float lx = dxCanvas * cos - dyCanvas * sin, ly = dxCanvas * sin + dyCanvas * cos;
            float sx = -lx / scale, sy = -ly / scale;
            float w = c1x - c0x, h = c1y - c0y;
            float n0x = clamp(c0x + sx, 0, pw - w), n0y = clamp(c0y + sy, 0, ph - h);
            c0x = n0x; c1x = n0x + w; c0y = n0y; c1y = n0y + h;
        }

        private void moveLocal(float lx, float ly) {
            double a = Math.toRadians(angle);
            float cos = (float) Math.cos(a), sin = (float) Math.sin(a);
            x += lx * cos - ly * sin;
            y += lx * sin + ly * cos;
        }
    }

    public int canvasW() { return slides * SW; }

    public Carousel copy() {
        Carousel c = new Carousel();
        c.slides = slides; c.background = background; c.look = look; c.lookAmount = lookAmount;
        c.fx.copyFxFrom(fx);
        System.arraycopy(adj, 0, c.adj, 0, Adjust.N);
        for (Layer l : layers) c.layers.add(l.copy());
        return c;
    }

    public static Layer newLayer(String source, int pw, int ph, int orientation) {
        Layer l = new Layer();
        l.source = source; l.pw = pw; l.ph = ph; l.orientation = orientation;
        l.c0x = 0; l.c0y = 0; l.c1x = pw; l.c1y = ph;
        return l;
    }

    /** Llena un slide completo: recorta la foto a 3:4 (centrada) y la ajusta a los bordes. */
    public static void fillSlide(Layer l, int slide) {
        fillRect(l, slide * SW, 0, SW, SH);
        l.zoneStart = slide; l.zoneSpan = 1;
    }

    // ---------------------------------------------------------------------------------
    // Zonas

    /** Pone la zona donde está el centro de la capa (la zona se mueve con la foto). */
    public void followZone(Layer l) {
        if (l.zoneSpan <= 0) return;
        l.zoneSpan = Math.min(l.zoneSpan, slides);
        int start = Math.round(l.x / SW - l.zoneSpan / 2f);
        l.zoneStart = Math.max(0, Math.min(slides - l.zoneSpan, start));
    }

    /** ¿La capa cubre toda su zona (o, si es libre, el slide donde está)? */
    public boolean fillsZone(Layer l) {
        float[] z = l.zone();
        if (z == null) { int s = slideAt(l.x); z = new float[]{s * SW, 0, (s + 1) * SW, SH}; }
        float[] b = l.bounds();
        return l.angle % 360 == 0 && b[0] <= z[0] + 2 && b[1] <= z[1] + 2 && b[2] >= z[2] - 2 && b[3] >= z[3] - 2;
    }

    /** Cambia cuántos slides ocupa la capa (0 = libre). Si llenaba su zona, llena la nueva. */
    public void setSpan(Layer l, int span) {
        boolean filled = fillsZone(l);
        if (span <= 0) { l.zoneSpan = 0; return; }
        l.zoneSpan = Math.min(Math.min(span, MAX_SPAN), slides);
        followZone(l);
        if (filled) fillZone(l);
    }

    /** Llena la zona de orilla a orilla (si es libre, el slide donde está). */
    public void fillZone(Layer l) {
        if (l.zoneSpan <= 0) { int s = slideAt(l.x); fillRect(l, s * SW, 0, SW, SH); return; }
        followZone(l);
        int start = l.zoneStart, span = l.zoneSpan;
        fillRect(l, start * SW, 0, span * SW, SH);
        l.zoneStart = start; l.zoneSpan = span;
    }

    /** Encaja la foto completa dentro de su zona (si es libre, del slide donde está). */
    public void fitInZone(Layer l) {
        if (l.zoneSpan <= 0) { int keep = l.zoneSpan; fitInSlide(l); l.zoneSpan = keep; return; }
        followZone(l);
        float zw = l.zoneSpan * SW;
        l.c0x = 0; l.c0y = 0; l.c1x = l.pw; l.c1y = l.ph;
        l.scale = Math.min(zw / l.pw, SH / (float) l.ph);
        l.x = l.zoneStart * SW + zw / 2f; l.y = SH / 2f; l.angle = 0;
    }

    /** Llena un rectángulo del lienzo recortando la foto lo necesario. */
    public static void fillRect(Layer l, float rx, float ry, float rw, float rh) {
        float target = rw / rh, photo = l.pw / (float) l.ph;
        float cw, ch;
        if (photo > target) { ch = l.ph; cw = ch * target; } else { cw = l.pw; ch = cw / target; }
        // conserva el centro del recorte actual si cabe
        float cx = (l.c0x + l.c1x) / 2, cy = (l.c0y + l.c1y) / 2;
        cx = clamp(cx, cw / 2, l.pw - cw / 2); cy = clamp(cy, ch / 2, l.ph - ch / 2);
        l.c0x = cx - cw / 2; l.c1x = cx + cw / 2; l.c0y = cy - ch / 2; l.c1y = cy + ch / 2;
        l.scale = rw / cw;
        l.x = rx + rw / 2; l.y = ry + rh / 2; l.angle = 0;
    }

    /** Encaja la foto completa (sin recorte) dentro del slide donde está su centro. */
    public void fitInSlide(Layer l) {
        int s = slideAt(l.x);
        l.c0x = 0; l.c0y = 0; l.c1x = l.pw; l.c1y = l.ph;
        l.scale = Math.min(SW / (float) l.pw, SH / (float) l.ph);
        l.x = s * SW + SW / 2f; l.y = SH / 2f; l.angle = 0;
        l.zoneStart = s; l.zoneSpan = 1;
    }

    public int slideAt(float canvasX) {
        return Math.max(0, Math.min(slides - 1, (int) Math.floor(canvasX / SW)));
    }

    /** Acomodo inicial. mode 0 = una por slide, 1 = panorama (la primera cubre todo), 2 = en blanco. */
    public void initialLayout(int mode) {
        if (mode == 1 && !layers.isEmpty()) {
            fillRect(layers.get(0), 0, 0, canvasW(), SH);
            layers.get(0).zoneSpan = slides <= MAX_SPAN ? slides : 0;
            layers.get(0).zoneStart = 0;
            for (int i = 1; i < layers.size(); i++) {
                Layer l = layers.get(i);
                fitInSlide(l);
                l.scale *= 0.6f;
                l.x = (i % slides) * SW + SW / 2f;
                l.zoneStart = i % slides;
            }
        } else if (mode == 0) {
            for (int i = 0; i < layers.size(); i++) fillSlide(layers.get(i), Math.min(i, slides - 1));
        } else {
            for (int i = 0; i < layers.size(); i++) {
                Layer l = layers.get(i);
                fitInSlide(l);
                l.scale *= 0.7f;
                l.x = (i % slides) * SW + SW / 2f;
                l.y = SH / 2f + (i / slides) * 60;
                l.zoneStart = i % slides;
            }
        }
    }

    /** Capa de más arriba que contiene el punto, o -1. */
    public int hit(float px, float py) {
        for (int i = layers.size() - 1; i >= 0; i--) if (layers.get(i).contains(px, py)) return i;
        return -1;
    }

    public void bringForward(int i) {
        if (i < layers.size() - 1) { Layer l = layers.remove(i); layers.add(i + 1, l); }
    }

    public void sendBackward(int i) {
        if (i > 0) { Layer l = layers.remove(i); layers.add(i - 1, l); }
    }

    /** Agrega un slide al final. */
    public boolean addSlide() {
        if (slides >= MAX_SLIDES) return false;
        slides++;
        return true;
    }

    /** Quita un slide: las capas que tienen el centro ahí se quitan y lo de la derecha se recorre. */
    public boolean removeSlide(int s) {
        if (slides <= MIN_SLIDES) return false;
        for (int i = layers.size() - 1; i >= 0; i--) {
            Layer l = layers.get(i);
            int at = (int) Math.floor(l.x / SW);
            if (at == s) { layers.remove(i); continue; }
            if (l.x >= (s + 1) * SW) l.x -= SW;
            if (l.zoneSpan > 0) {
                if (l.zoneStart > s) l.zoneStart--;
                else if (s < l.zoneStart + l.zoneSpan) l.zoneSpan = Math.max(1, l.zoneSpan - 1);
            }
        }
        slides--;
        for (Layer l : layers) if (l.zoneSpan > 0) {
            l.zoneSpan = Math.min(l.zoneSpan, slides);
            l.zoneStart = Math.max(0, Math.min(slides - l.zoneSpan, l.zoneStart));
        }
        return true;
    }

    /** Intercambia dos slides moviendo las capas que tienen el centro en cada uno. */
    public void swapSlides(int a, int b) {
        if (a == b || a < 0 || b < 0 || a >= slides || b >= slides) return;
        for (Layer l : layers) {
            int at = (int) Math.floor(l.x / SW);
            int shift = at == a ? b - a : (at == b ? a - b : 0);
            if (shift == 0) continue;
            l.x += shift * SW;
            if (l.zoneSpan > 0) l.zoneStart = Math.max(0, Math.min(slides - l.zoneSpan, l.zoneStart + shift));
        }
    }

    // ---------------------------------------------------------------------------------
    // Imán

    /** Resultado del imán: cuánto mover y qué guías mostrar (NaN = ninguna). */
    public static final class Snap {
        public float dx, dy, guideX = Float.NaN, guideY = Float.NaN;
    }

    /**
     * Calcula el ajuste para que el borde o el centro de la capa se pegue a los cortes,
     * centros de slide y bordes del lienzo. thr = distancia máxima en px del lienzo.
     */
    public Snap snap(Layer l, float thr) {
        Snap s = new Snap();
        float[] b = l.bounds();
        float cx = (b[0] + b[2]) / 2, cy = (b[1] + b[3]) / 2;
        float best = thr;
        for (int k = 0; k <= slides * 2; k++) {
            float line = k * SW / 2f;          // cortes y centros de slide
            float[] cand = {b[0], b[2], cx};
            for (float c : cand) {
                float d = line - c;
                if (Math.abs(d) < best) { best = Math.abs(d); s.dx = d; s.guideX = line; }
            }
        }
        best = thr;
        float[] ys = {0, SH / 2f, SH};
        for (float line : ys) {
            float[] cand = {b[1], b[3], cy};
            for (float c : cand) {
                float d = line - c;
                if (Math.abs(d) < best) { best = Math.abs(d); s.dy = d; s.guideY = line; }
            }
        }
        return s;
    }

    static float clamp(float v, float lo, float hi) { return v < lo ? lo : (v > hi ? hi : v); }
}
