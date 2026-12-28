package com.rockrphoto.rockrstudio.core;

/** Ruido determinista: el mismo punto da el mismo valor en la vista previa y al guardar. */
public final class Noise {
    private Noise() {}

    /** Valor entre -1 y 1 para una celda entera. */
    public static float hash(int x, int y, int seed) {
        int h = x * 374761393 + y * 668265263 + seed * 1442695041;
        h = (h ^ (h >>> 13)) * 1274126177;
        h ^= h >>> 16;
        return (h & 0xFFFFFF) / (float) 0x7FFFFF - 1f;
    }

    /** Valor entre 0 y 1 para una celda entera. */
    public static float hash01(int x, int y, int seed) {
        return (hash(x, y, seed) + 1f) * 0.5f;
    }

    /** Ruido de valores suavizado (interpolación cúbica), entre -1 y 1. */
    public static float value(float x, float y, int seed) {
        int ix = fastFloor(x), iy = fastFloor(y);
        float fx = x - ix, fy = y - iy;
        float sx = fx * fx * (3 - 2 * fx), sy = fy * fy * (3 - 2 * fy);
        float a = hash(ix, iy, seed), b = hash(ix + 1, iy, seed);
        float c = hash(ix, iy + 1, seed), d = hash(ix + 1, iy + 1, seed);
        float top = a + (b - a) * sx, bot = c + (d - c) * sx;
        return top + (bot - top) * sy;
    }

    static int fastFloor(float v) {
        int i = (int) v;
        return v < i ? i - 1 : i;
    }
}
