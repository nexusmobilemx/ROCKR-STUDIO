package com.rockrphoto.rockrstudio.core;

/**
 * Los seis looks cinemáticos. Cada uno suma valores a los ajustes manuales
 * (multiplicados por la intensidad) y puede traer virado de color, blanco y negro
 * o color selectivo.
 */
public final class Looks {
    private Looks() {}

    public static final class Look {
        public final String name;
        // Sumas a los controles (misma escala que la pantalla)
        float exposure, contrast, highlights, shadows, whites, blacks;
        float temperature, tint, vibrance, saturation, clarity, matte, vignette, grain;
        // Virado: tono en grados y fuerza 0..1
        float shadowHue, shadowSat, highlightHue, highlightSat;
        // Blanco y negro 0..1 con mezcla de canales
        float bw, bwR = 0.30f, bwG = 0.59f, bwB = 0.11f;
        // Color selectivo: conserva un tono y apaga el resto
        boolean selective; float selHue, selWidth, selDesat, selBoost;

        Look(String name) { this.name = name; }
    }

    public static final Look[] ALL = new Look[7];

    static {
        ALL[0] = new Look("Original");

        Look t = new Look("Teal & orange");
        t.contrast = 18; t.highlights = -20; t.shadows = 10; t.blacks = -8;
        t.vibrance = 18; t.saturation = -6; t.clarity = 10; t.vignette = -15;
        t.shadowHue = 188; t.shadowSat = 0.55f; t.highlightHue = 30; t.highlightSat = 0.42f;
        ALL[1] = t;

        Look bw = new Look("B/N de concierto");
        bw.contrast = 45; bw.blacks = -30; bw.whites = 15; bw.highlights = -10; bw.clarity = 30;
        bw.vignette = -25; bw.grain = 35;
        bw.bw = 1f; bw.bwR = 0.42f; bw.bwG = 0.46f; bw.bwB = 0.12f;
        ALL[2] = bw;

        Look f = new Look("Película cálida");
        f.contrast = -6; f.highlights = -25; f.shadows = 15; f.matte = 30;
        f.temperature = 18; f.tint = 4; f.saturation = -12; f.vibrance = 6; f.grain = 30; f.vignette = -12;
        f.shadowHue = 30; f.shadowSat = 0.18f; f.highlightHue = 45; f.highlightSat = 0.25f;
        ALL[3] = f;

        Look n = new Look("Neón nocturno");
        n.contrast = 25; n.blacks = -20; n.shadows = -5; n.vibrance = 45; n.saturation = 12;
        n.tint = 14; n.temperature = -10; n.clarity = 12; n.vignette = -20;
        n.shadowHue = 245; n.shadowSat = 0.40f; n.highlightHue = 310; n.highlightSat = 0.30f;
        ALL[4] = n;

        Look c = new Look("Frío desaturado");
        c.contrast = 12; c.highlights = -15; c.blacks = -10; c.saturation = -45; c.vibrance = -10;
        c.temperature = -25; c.matte = 12; c.clarity = 8; c.vignette = -18;
        c.shadowHue = 205; c.shadowSat = 0.25f;
        ALL[5] = c;

        Look o = new Look("Naranja oscuro");
        o.contrast = 30; o.blacks = -40; o.shadows = -15; o.highlights = -10; o.clarity = 15;
        o.vignette = -25; o.vibrance = 10;
        o.selective = true; o.selHue = 28; o.selWidth = 26; o.selDesat = 0.92f; o.selBoost = 0.25f;
        ALL[6] = o;
    }
}
