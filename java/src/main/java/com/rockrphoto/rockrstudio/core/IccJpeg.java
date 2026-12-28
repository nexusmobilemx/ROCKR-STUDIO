package com.rockrphoto.rockrstudio.core;

import java.io.ByteArrayOutputStream;

/** Incrusta un perfil de color (segmento APP2 ICC_PROFILE) en un JPG ya comprimido. */
public final class IccJpeg {
    private IccJpeg() {}

    private static final byte[] SIG = {'I', 'C', 'C', '_', 'P', 'R', 'O', 'F', 'I', 'L', 'E', 0};

    public static byte[] embed(byte[] jpeg, byte[] icc) {
        if (jpeg.length < 4 || (jpeg[0] & 0xFF) != 0xFF || (jpeg[1] & 0xFF) != 0xD8) return jpeg;
        if (findIcc(jpeg) >= 0) return jpeg;                   // ya trae perfil
        if (icc.length > 65519) return jpeg;                    // cabe en un solo segmento
        // Va después de APP0 (JFIF) y APP1 (EXIF), antes de lo demás
        int p = 2;
        while (p + 4 <= jpeg.length && (jpeg[p] & 0xFF) == 0xFF) {
            int m = jpeg[p + 1] & 0xFF;
            if (m != 0xE0 && m != 0xE1) break;
            int len = ((jpeg[p + 2] & 0xFF) << 8) | (jpeg[p + 3] & 0xFF);
            p += 2 + len;
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream(jpeg.length + icc.length + 32);
        out.write(jpeg, 0, p);
        int segLen = 2 + SIG.length + 2 + icc.length;
        out.write(0xFF); out.write(0xE2);
        out.write(segLen >> 8); out.write(segLen & 0xFF);
        out.write(SIG, 0, SIG.length);
        out.write(1); out.write(1);                             // parte 1 de 1
        out.write(icc, 0, icc.length);
        out.write(jpeg, p, jpeg.length - p);
        return out.toByteArray();
    }

    /** Posición del segmento ICC, o -1. */
    public static int findIcc(byte[] jpeg) {
        int p = 2;
        while (p + 4 <= jpeg.length && (jpeg[p] & 0xFF) == 0xFF) {
            int m = jpeg[p + 1] & 0xFF;
            if (m == 0xDA || m == 0xD9) return -1;
            int len = ((jpeg[p + 2] & 0xFF) << 8) | (jpeg[p + 3] & 0xFF);
            if (m == 0xE2 && p + 4 + SIG.length <= jpeg.length) {
                boolean ok = true;
                for (int i = 0; i < SIG.length; i++) if (jpeg[p + 4 + i] != SIG[i]) { ok = false; break; }
                if (ok) return p;
            }
            p += 2 + len;
        }
        return -1;
    }
}
