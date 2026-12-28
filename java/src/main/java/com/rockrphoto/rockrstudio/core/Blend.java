package com.rockrphoto.rockrstudio.core;

/** Métodos de fusión para la doble exposición (valores 0..1 por canal). */
public final class Blend {
    private Blend() {}

    public static final String[] NAMES = {
        "Normal", "Trama", "Multiplicar", "Superponer", "Luz suave", "Aclarar", "Oscurecer", "Diferencia"
    };

    public static float apply(int mode, float a, float b) {
        switch (mode) {
            case 1: return 1 - (1 - a) * (1 - b);                       // Trama (screen)
            case 2: return a * b;                                        // Multiplicar
            case 3: return a < 0.5f ? 2 * a * b : 1 - 2 * (1 - a) * (1 - b); // Superponer
            case 4: return (1 - 2 * b) * a * a + 2 * b * a;              // Luz suave
            case 5: return Math.max(a, b);                               // Aclarar
            case 6: return Math.min(a, b);                               // Oscurecer
            case 7: return Math.abs(a - b);                              // Diferencia
            default: return b;                                           // Normal
        }
    }
}
