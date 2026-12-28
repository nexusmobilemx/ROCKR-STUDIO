package com.rockrphoto.rockrstudio.core;

import java.util.ArrayList;

/** Procesa imágenes completas (vista previa) repartiendo las filas entre los núcleos. */
public final class Pipeline {
    private Pipeline() {}

    public interface Rows { void run(int y0, int y1); }

    /** En la web no hay hilos: todo corre en uno (el Web Worker). */
    public static void parallel(int rows, final Rows job) { job.run(0, rows); }

    /** Mezcla con la doble exposición (para calcular los mapas auxiliares). */
    public static int[] composite(final Engine.Prep q, final int[] base, final int[] dx, final int w, final int h,
                                  final Mask dxMask, final Mask subj) {
        if (dx == null) return base;
        final int[] out = new int[w * h];
        parallel(h, new Rows() {
            @Override public void run(int y0, int y1) {
                for (int y = y0; y < y1; y++) {
                    float ny = (y + 0.5f) / h;
                    for (int x = 0; x < w; x++) {
                        int i = y * w + x;
                        out[i] = Engine.blendDx(q, base[i], dx[i], (x + 0.5f) / w, ny, dxMask, subj);
                    }
                }
            }
        });
        return out;
    }

    /** Etapa 1 completa sobre una imagen entera (vista previa). */
    public static int[] stage1(final Engine.Prep q, final int[] base, final int[] dx, final int w, final int h,
                               final Mask dxMask, final Mask subj, final Aux aux) {
        final int[] out = new int[w * h];
        parallel(h, new Rows() {
            @Override public void run(int y0, int y1) {
                int m0 = y0 > 0 ? 1 : 0, m1 = y1 < h ? 1 : 0;
                int from = y0 - m0, rows = (y1 - y0) + m0 + m1;
                int[] b = new int[rows * w];
                System.arraycopy(base, from * w, b, 0, rows * w);
                int[] d = null;
                if (dx != null) { d = new int[rows * w]; System.arraycopy(dx, from * w, d, 0, rows * w); }
                Engine.processBand(q, b, d, w, rows, m0, m1, from, w, h, dxMask, subj, aux, out, y0 * w);
            }
        });
        return out;
    }

    /** Una franja de la foto completa (al guardar), repartida entre los núcleos. */
    public static void band(final Engine.Prep q, int[] base, int[] dx, final int w, final int rowsIn, final int m0,
                            final int m1, final int y0, final int imgW, final int imgH, Mask dxMask, final Mask subj,
                            final Aux aux, final int[] out) {
        final int[] comp = Engine.compositeBand(q, base, dx, w, rowsIn, y0, imgW, imgH, dxMask, subj);
        final int rows = rowsIn - m0 - m1;
        parallel(rows, new Rows() {
            @Override public void run(int a, int b) {
                Engine.colorRows(q, comp, w, rowsIn, m0 + a, m0 + b, m0, y0, imgW, imgH, subj, aux, out, 0);
            }
        });
    }

    /** Viñeta, grano, textura y barras sobre un cuadro ya recortado (en su lugar). */
    public static void frame(final Engine.Prep q, final int[] px, final int fw, final int fh) {
        frameRows(q, px, fw, fh, 0, fh);
    }

    /** Efectos de cuadro sobre filas [yStart, yStart+rows) guardadas en px desde 0. */
    public static void frameRows(final Engine.Prep q, final int[] px, final int fw, final int fh, final int yStart, int rows) {
        if (!Engine.hasFrameEffects(q)) return;
        parallel(rows, new Rows() {
            @Override public void run(int a, int b) {
                Engine.frameBand(q, px, a * fw, fw, fh, yStart + a, b - a);
            }
        });
    }

    /** Remuestreo bilineal con una transformación afín (destino ← origen). Solo para pruebas. */
    public static int[] resample(int[] src, int w, int h, double[] m, int ow, int oh) {
        double[] inv = Geometry.invert(m);
        int[] out = new int[ow * oh];
        for (int y = 0; y < oh; y++) {
            for (int x = 0; x < ow; x++) {
                double sx = inv[0] * (x + 0.5) + inv[1] * (y + 0.5) + inv[2] - 0.5;
                double sy = inv[3] * (x + 0.5) + inv[4] * (y + 0.5) + inv[5] - 0.5;
                int x0 = (int) Math.floor(sx), y0 = (int) Math.floor(sy);
                float fx = (float) (sx - x0), fy = (float) (sy - y0);
                int c00 = px(src, w, h, x0, y0), c10 = px(src, w, h, x0 + 1, y0);
                int c01 = px(src, w, h, x0, y0 + 1), c11 = px(src, w, h, x0 + 1, y0 + 1);
                out[y * ow + x] = Engine.lerpColor(Engine.lerpColor(c00, c10, fx), Engine.lerpColor(c01, c11, fx), fy);
            }
        }
        return out;
    }

    private static int px(int[] s, int w, int h, int x, int y) {
        x = x < 0 ? 0 : (x >= w ? w - 1 : x);
        y = y < 0 ? 0 : (y >= h ? h - 1 : y);
        return s[y * w + x];
    }
}
