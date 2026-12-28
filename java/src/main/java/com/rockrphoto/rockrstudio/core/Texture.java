package com.rockrphoto.rockrstudio.core;

/**
 * Texturas encima de la foto: polvo, rayones de película y papel. Se generan con
 * coordenadas relativas al lado largo, así se ven igual en cualquier tamaño.
 */
public final class Texture {
    private Texture() {}

    public static final String[] NAMES = {"Ninguna", "Polvo", "Rayones", "Papel"};

    /** c = color 0..1 (se modifica). u, v = posición / lado largo. */
    static void apply(int kind, float amt, float u, float v, float[] c) {
        switch (kind) {
            case 1: dust(amt, u, v, c); break;
            case 2: scratches(amt, u, v, c); break;
            case 3: paper(amt, u, v, c); break;
            default: break;
        }
    }

    private static void dust(float amt, float u, float v, float[] c) {
        final float cells = 70f;
        float x = u * cells, y = v * cells;
        int ix = Noise.fastFloor(x), iy = Noise.fastFloor(y);
        float best = 0; boolean dark = false;
        for (int dy = -1; dy <= 1; dy++) {
            for (int dx = -1; dx <= 1; dx++) {
                int cx = ix + dx, cy = iy + dy;
                if (Noise.hash01(cx, cy, 101) < 0.955f) continue;
                float px = cx + Noise.hash01(cx, cy, 102), py = cy + Noise.hash01(cx, cy, 103);
                float rad = 0.025f + 0.07f * Noise.hash01(cx, cy, 104);
                // algunas son pelusas alargadas
                float stretch = Noise.hash01(cx, cy, 105) > 0.8f ? 4f : 1f;
                float ddx = (x - px), ddy = (y - py) / stretch;
                float d = (float) Math.sqrt(ddx * ddx + ddy * ddy);
                float a = 1 - Engine.smooth(rad * 0.5f, rad, d);
                if (a > best) { best = a; dark = Noise.hash01(cx, cy, 106) > 0.72f; }
            }
        }
        if (best <= 0) return;
        float t = best * amt * 0.85f;
        float target = dark ? 0.05f : 0.95f;
        for (int i = 0; i < 3; i++) c[i] += (target - c[i]) * t;
    }

    private static void scratches(float amt, float u, float v, float[] c) {
        final float cols = 36f;
        float x = u * cols;
        int ix = Noise.fastFloor(x);
        float best = 0;
        for (int dx = -1; dx <= 1; dx++) {
            int cx = ix + dx;
            if (Noise.hash01(cx, 0, 201) < 0.70f) continue;
            float xs = cx + Noise.hash01(cx, 0, 202);
            // se tuerce un poco a lo largo
            xs += Noise.value(v * 3f, cx * 7.3f, 203) * 0.15f;
            float wdt = 0.006f + 0.012f * Noise.hash01(cx, 0, 204);
            float a = 1 - Engine.smooth(wdt * 0.4f, wdt, Math.abs(x - xs));
            float seg = Engine.smooth(-0.1f, 0.3f, Noise.value(v * 6f, cx * 3.1f, 205));
            a *= seg * (0.5f + 0.5f * Noise.hash01(cx, 1, 206));
            if (a > best) best = a;
        }
        // grano fino de la emulsión
        float speck = Noise.hash01((int) (u * 900), (int) (v * 900), 207) > 0.9993f ? 0.8f : 0f;
        float t = Math.max(best, speck) * amt * 0.75f;
        if (t <= 0) return;
        for (int i = 0; i < 3; i++) c[i] += (0.92f - c[i]) * t;
    }

    private static void paper(float amt, float u, float v, float[] c) {
        float f = 0.5f * Noise.value(u * 6f, v * 6f, 301)
            + 0.3f * Noise.value(u * 24f, v * 24f, 302)
            + 0.2f * Noise.value(u * 90f, v * 90f, 303);
        float fiber = Noise.value(u * 320f, v * 45f, 304) * 0.5f;
        float k = 1 + (f + fiber * 0.4f) * amt * 0.22f;
        float warm = amt * 0.10f;
        c[0] = (c[0] * k) * (1 - warm) + warm * 0.98f;
        c[1] = (c[1] * k) * (1 - warm) + warm * 0.94f;
        c[2] = (c[2] * k) * (1 - warm) + warm * 0.86f;
    }
}
