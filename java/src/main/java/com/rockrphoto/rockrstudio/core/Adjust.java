package com.rockrphoto.rockrstudio.core;

/** Ajustes básicos de luz y color del carrusel (por foto y para todo el carrusel). Valores -100..100. */
public final class Adjust {
    private Adjust() {}

    public static final int N = 10;
    public static final int LIGHT = 6;   // los primeros 6 son de luz; el resto, de color
    public static final String[] NAMES = {"Exposición", "Contraste", "Altas luces", "Sombras", "Blancos", "Negros",
        "Temperatura", "Tinte", "Vibrancia", "Saturación"};

    public static boolean any(float[] a) {
        if (a == null) return false;
        for (float v : a) if (Math.abs(v) > 0.01f) return true;
        return false;
    }

    public static void toParams(float[] a, Params p) {
        if (a == null) return;
        p.exposure = a[0]; p.contrast = a[1]; p.highlights = a[2]; p.shadows = a[3]; p.whites = a[4]; p.blacks = a[5];
        p.temperature = a[6]; p.tint = a[7]; p.vibrance = a[8]; p.saturation = a[9];
    }

    /** Texto corto que identifica los valores (para la memoria de vistas previas). */
    public static String key(float[] a) {
        StringBuilder b = new StringBuilder();
        for (float v : a) b.append(Math.round(v * 10)).append(',');
        return b.toString();
    }

    public static boolean same(float[] a, float[] b) {
        boolean ea = !any(a), eb = !any(b);
        if (ea || eb) return ea == eb;
        for (int i = 0; i < N; i++) if (Math.abs(a[i] - b[i]) > 0.01f) return false;
        return true;
    }
}
