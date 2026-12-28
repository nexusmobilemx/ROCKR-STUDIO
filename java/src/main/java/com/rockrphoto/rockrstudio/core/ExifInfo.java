package com.rockrphoto.rockrstudio.core;

/**
 * Lee del inicio de un JPG la orientación y dónde está la miniatura que guarda la cámara.
 * Así la cuadrícula carga rápido sin leer la foto completa desde la SD.
 */
public final class ExifInfo {
    public int orientation = 1;   // 1 normal, 3 = 180°, 6 = 90°, 8 = 270°
    public int thumbOffset = -1;  // posición absoluta en el archivo
    public int thumbLength = 0;

    public boolean hasThumb() { return thumbOffset > 0 && thumbLength > 0; }

    /** Grados para girar la imagen a la posición correcta. */
    public int rotationDegrees() {
        switch (orientation) {
            case 3: case 4: return 180;
            case 5: case 6: return 90;
            case 7: case 8: return 270;
            default: return 0;
        }
    }

    /** @param data los primeros bytes del archivo (con 128 KB basta casi siempre) */
    public static ExifInfo parse(byte[] data, int len) {
        ExifInfo info = new ExifInfo();
        try {
            if (len < 4 || (data[0] & 0xFF) != 0xFF || (data[1] & 0xFF) != 0xD8) return info;
            int p = 2;
            while (p + 4 <= len) {
                if ((data[p] & 0xFF) != 0xFF) return info;
                int marker = data[p + 1] & 0xFF;
                if (marker == 0xD8 || (marker >= 0xD0 && marker <= 0xD7) || marker == 0x01) { p += 2; continue; }
                if (marker == 0xFF) { p++; continue; }
                if (marker == 0xDA || marker == 0xD9) return info; // empieza la imagen
                int segLen = ((data[p + 2] & 0xFF) << 8) | (data[p + 3] & 0xFF);
                int segStart = p + 4;
                if (marker == 0xE1 && segStart + 6 <= len
                        && data[segStart] == 'E' && data[segStart + 1] == 'x' && data[segStart + 2] == 'i'
                        && data[segStart + 3] == 'f' && data[segStart + 4] == 0 && data[segStart + 5] == 0) {
                    parseTiff(data, len, segStart + 6, info);
                    return info;
                }
                p = segStart + segLen - 2;
            }
        } catch (RuntimeException ignored) {
            // Datos raros: devolvemos lo que haya.
        }
        return info;
    }

    private static void parseTiff(byte[] d, int len, int base, ExifInfo info) {
        if (base + 8 > len) return;
        boolean le;
        if (d[base] == 'I' && d[base + 1] == 'I') le = true;
        else if (d[base] == 'M' && d[base + 1] == 'M') le = false;
        else return;
        if (u16(d, base + 2, le) != 42) return;
        long ifd0 = u32(d, base + 4, le);
        long next = readIfd(d, len, base, (int) ifd0, le, info, true);
        if (next > 0) readIfd(d, len, base, (int) next, le, info, false);
    }

    /** Devuelve el desplazamiento del siguiente IFD (0 si no hay). */
    private static long readIfd(byte[] d, int len, int base, int off, boolean le, ExifInfo info, boolean first) {
        int p = base + off;
        if (off <= 0 || p + 2 > len) return 0;
        int count = u16(d, p, le);
        p += 2;
        int thumbOff = -1, thumbLen = 0;
        for (int i = 0; i < count; i++, p += 12) {
            if (p + 12 > len) return 0;
            int tag = u16(d, p, le);
            int type = u16(d, p + 2, le);
            if (first && tag == 0x0112) {
                int v = type == 3 ? u16(d, p + 8, le) : (int) u32(d, p + 8, le);
                if (v >= 1 && v <= 8) info.orientation = v;
            } else if (!first && tag == 0x0201) {
                thumbOff = (int) u32(d, p + 8, le);
            } else if (!first && tag == 0x0202) {
                thumbLen = (int) u32(d, p + 8, le);
            }
        }
        if (!first && thumbOff > 0 && thumbLen > 0) {
            info.thumbOffset = base + thumbOff;
            info.thumbLength = thumbLen;
        }
        if (p + 4 > len) return 0;
        return u32(d, p, le);
    }

    private static int u16(byte[] d, int p, boolean le) {
        int a = d[p] & 0xFF, b = d[p + 1] & 0xFF;
        return le ? (b << 8 | a) : (a << 8 | b);
    }

    private static long u32(byte[] d, int p, boolean le) {
        long a = d[p] & 0xFF, b = d[p + 1] & 0xFF, c = d[p + 2] & 0xFF, e = d[p + 3] & 0xFF;
        return le ? (e << 24 | c << 16 | b << 8 | a) : (a << 24 | b << 16 | c << 8 | e);
    }
}
