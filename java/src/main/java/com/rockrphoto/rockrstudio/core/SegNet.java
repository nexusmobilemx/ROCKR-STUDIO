package com.rockrphoto.rockrstudio.core;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;

/**
 * Red de segmentación de personas corrida en Java puro (sin librerías nativas), para que funcione igual
 * en cualquier teléfono. Lee el modelo ya convertido (selfie.rseg: formas, pesos en float16 y la lista de
 * operaciones) y ejecuta: convolución, convolución por canal, ReLU, hard-swish, sigmoide, suma, producto,
 * promedio, cambio de tamaño bilineal y la convolución transpuesta final.
 */
public final class SegNet implements AiSeg.Model, AiSeg.TapModel {
    private static final int CONV = 1, DW = 2, RELU = 3, HSWISH = 4, LOGISTIC = 5, ADD = 6, MUL = 7, AVGPOOL = 8, RESIZE = 9, TCONV = 10, CONCAT = 11, MEAN = 12;

    private final int[][] shapes;
    private final float[][] consts;
    private final int[][] intConsts;
    private final int[] opCode;
    private final int[][] opIn, opOut, opPar;
    private final int input, output, size;
    public final int channels;
    private final int[] lastUse;

    public SegNet(InputStream raw) throws IOException {
        DataInputStream in = new DataInputStream(new java.io.BufferedInputStream(raw, 1 << 16));
        byte[] magic = new byte[4];
        in.readFully(magic);
        if (magic[0] != 'R' || magic[1] != 'S' || magic[2] != 'E' || magic[3] != 'G') throw new IOException("modelo no válido");
        int nt = le(in);
        shapes = new int[nt][];
        for (int t = 0; t < nt; t++) {
            int r = le(in);
            shapes[t] = new int[r];
            for (int k = 0; k < r; k++) shapes[t][k] = le(in);
        }
        consts = new float[nt][];
        intConsts = new int[nt][];
        int nc = le(in);
        for (int c = 0; c < nc; c++) {
            int id = le(in), kind = le(in), n = le(in);
            if (kind == 1) {
                int[] v = new int[n];
                for (int k = 0; k < n; k++) v[k] = le(in);
                intConsts[id] = v;
            } else {
                float[] v = new float[n];
                for (int k = 0; k < n; k++) {
                    int b0 = in.readUnsignedByte(), b1 = in.readUnsignedByte();
                    v[k] = half((b1 << 8) | b0);
                }
                consts[id] = v;
            }
        }
        int no = le(in);
        opCode = new int[no]; opIn = new int[no][]; opOut = new int[no][]; opPar = new int[no][];
        for (int o = 0; o < no; o++) {
            opCode[o] = le(in);
            opIn[o] = readArr(in); opOut[o] = readArr(in); opPar[o] = readArr(in);
        }
        input = le(in); output = le(in);
        size = shapes[input][1];
        channels = shapes[input][3];
        lastUse = new int[nt];
        java.util.Arrays.fill(lastUse, -1);
        for (int o = 0; o < no; o++) for (int t : opIn[o]) if (t >= 0) lastUse[t] = o;
        lastUse[output] = Integer.MAX_VALUE;
    }

    private static int[] readArr(DataInputStream in) throws IOException {
        int n = le(in);
        int[] a = new int[n];
        for (int k = 0; k < n; k++) a[k] = le(in);
        return a;
    }

    private static int le(DataInputStream in) throws IOException {
        int b0 = in.readUnsignedByte(), b1 = in.readUnsignedByte(), b2 = in.readUnsignedByte(), b3 = in.readUnsignedByte();
        return b0 | (b1 << 8) | (b2 << 16) | (b3 << 24);
    }

    private static float[] HALF;

    private static float half(int h) {
        if (HALF == null) {
            float[] t = new float[65536];
            for (int i = 0; i < 65536; i++) t[i] = halfSlow(i);
            HALF = t;
        }
        return HALF[h];
    }

    private static float halfSlow(int h) {
        int s = (h >> 15) & 1, e = (h >> 10) & 31, m = h & 1023;
        float v;
        if (e == 0) v = m * (float) Math.pow(2, -24);
        else if (e == 31) v = m == 0 ? Float.POSITIVE_INFINITY : Float.NaN;
        else v = (float) ((1 + m / 1024.0) * Math.pow(2, e - 15));
        return s == 1 ? -v : v;
    }

    @Override public int size() { return size; }

    @Override public float[] run(float[] rgb) {
        float[][] t = new float[shapes.length][];
        t[input] = rgb;
        for (int o = 0; o < opCode.length; o++) {
            int[] in = opIn[o], out = opOut[o], p = opPar[o];
            int y = out[0];
            switch (opCode[o]) {
                case CONV: t[y] = conv(get(t, in[0]), shapes[in[0]], consts[in[1]], shapes[in[1]], in.length > 2 && in[2] >= 0 ? consts[in[2]] : null, shapes[y], p); break;
                case DW: t[y] = dw(get(t, in[0]), shapes[in[0]], consts[in[1]], shapes[in[1]], in.length > 2 && in[2] >= 0 ? consts[in[2]] : null, shapes[y], p); break;
                case RELU: { float[] a = get(t, in[0]); float[] r = new float[a.length]; for (int i = 0; i < a.length; i++) r[i] = a[i] > 0 ? a[i] : 0; t[y] = r; break; }
                case HSWISH: { float[] a = get(t, in[0]); float[] r = new float[a.length]; for (int i = 0; i < a.length; i++) { float v = a[i]; float k = v + 3; k = k < 0 ? 0 : (k > 6 ? 6 : k); r[i] = v * k / 6f; } t[y] = r; break; }
                case LOGISTIC: { float[] a = get(t, in[0]); float[] r = new float[a.length]; for (int i = 0; i < a.length; i++) r[i] = (float) (1 / (1 + Math.exp(-a[i]))); t[y] = r; break; }
                case ADD: case MUL: t[y] = binary(opCode[o] == ADD, get(t, in[0]), shapes[in[0]], get(t, in[1]), shapes[in[1]], shapes[y], p[0]); break;
                case AVGPOOL: t[y] = avgpool(get(t, in[0]), shapes[in[0]], shapes[y], p); break;
                case RESIZE: t[y] = resize(get(t, in[0]), shapes[in[0]], shapes[y], p[0] != 0, p[1] != 0); break;
                case TCONV: t[y] = tconv(get(t, in[0]), shapes[in[0]], consts[in[1]], shapes[in[1]], consts[in[2]], shapes[y], p); break;
                case CONCAT: t[y] = concat(get(t, in[0]), shapes[in[0]], get(t, in[1]), shapes[in[1]], shapes[y], p[1]); break;
                case MEAN: t[y] = mean(get(t, in[0]), shapes[in[0]], shapes[y]); break;
                default: throw new IllegalStateException("operación desconocida " + opCode[o]);
            }
            for (int ti : in) if (ti >= 0 && lastUse[ti] == o && consts[ti] == null) t[ti] = null;
        }
        return t[output];
    }

    private float[] get(float[][] t, int id) { return t[id] != null ? t[id] : consts[id]; }

    private static float act(float v, int a) {
        switch (a) {
            case 1: return v > 0 ? v : 0;
            case 2: return v < -1 ? -1 : (v > 1 ? 1 : v);
            case 3: return v < 0 ? 0 : (v > 6 ? 6 : v);
            default: return v;
        }
    }

    private static int padBefore(int in, int out, int k, int s, int d, int padding) {
        if (padding != 0) return 0;   // VALID
        int total = Math.max((out - 1) * s + (k - 1) * d + 1 - in, 0);
        return total / 2;
    }

    /** Convolución normal. Pesos [O, KH, KW, I]. padding: 0 = SAME, 1 = VALID (como TFLite). */
    private static float[] conv(final float[] x, int[] xs, final float[] w, int[] ws, final float[] b, int[] ys, int[] p) {
        final int H = xs[1], W = xs[2], C = xs[3];
        final int O = ws[0], KH = ws[1], KW = ws[2];
        final int OH = ys[1], OW = ys[2];
        final int sw = p[1], sh = p[2], a = p[3];
        final int dw = Math.max(1, p[4]), dh = Math.max(1, p[5]);
        final int pt = padBefore(H, OH, KH, sh, dh, p[0]), pl = padBefore(W, OW, KW, sw, dw, p[0]);
        final float[] y = new float[OH * OW * O];
        Pipeline.parallel(OH, new Pipeline.Rows() {
            @Override public void run(int r0, int r1) {
                float[] acc = new float[O];
                for (int oy = r0; oy < r1; oy++) {
                    for (int ox = 0; ox < OW; ox++) {
                        if (b != null) System.arraycopy(b, 0, acc, 0, O); else java.util.Arrays.fill(acc, 0);
                        for (int ky = 0; ky < KH; ky++) {
                            int iy = oy * sh - pt + ky * dh;
                            if (iy < 0 || iy >= H) continue;
                            for (int kx = 0; kx < KW; kx++) {
                                int ix = ox * sw - pl + kx * dw;
                                if (ix < 0 || ix >= W) continue;
                                int xo = (iy * W + ix) * C;
                                int wo = (ky * KW + kx) * C;
                                for (int o = 0; o < O; o++) {
                                    int wb = o * KH * KW * C + wo;
                                    float s = 0;
                                    for (int c = 0; c < C; c++) s += x[xo + c] * w[wb + c];
                                    acc[o] += s;
                                }
                            }
                        }
                        int yo = (oy * OW + ox) * O;
                        for (int o = 0; o < O; o++) y[yo + o] = act(acc[o], a);
                    }
                }
            }
        });
        return y;
    }

    /** Convolución por canal. Pesos [1, KH, KW, C*mult]. */
    private static float[] dw(final float[] x, int[] xs, final float[] w, int[] ws, final float[] b, int[] ys, int[] p) {
        final int H = xs[1], W = xs[2], C = xs[3];
        final int KH = ws[1], KW = ws[2], OC = ws[3];
        final int OH = ys[1], OW = ys[2];
        final int sw = p[1], sh = p[2], a = p[3];
        final int dw = Math.max(1, p[4]), dh = Math.max(1, p[5]);
        final int mult = Math.max(1, p[6]);
        final int pt = padBefore(H, OH, KH, sh, dh, p[0]), pl = padBefore(W, OW, KW, sw, dw, p[0]);
        final float[] y = new float[OH * OW * OC];
        Pipeline.parallel(OH, new Pipeline.Rows() {
            @Override public void run(int r0, int r1) {
                for (int oy = r0; oy < r1; oy++) {
                    for (int ox = 0; ox < OW; ox++) {
                        int yo = (oy * OW + ox) * OC;
                        for (int oc = 0; oc < OC; oc++) y[yo + oc] = b != null ? b[oc] : 0;
                        for (int ky = 0; ky < KH; ky++) {
                            int iy = oy * sh - pt + ky * dh;
                            if (iy < 0 || iy >= H) continue;
                            for (int kx = 0; kx < KW; kx++) {
                                int ix = ox * sw - pl + kx * dw;
                                if (ix < 0 || ix >= W) continue;
                                int xo = (iy * W + ix) * C, wo = (ky * KW + kx) * OC;
                                for (int oc = 0; oc < OC; oc++) y[yo + oc] += x[xo + oc / mult] * w[wo + oc];
                            }
                        }
                        for (int oc = 0; oc < OC; oc++) y[yo + oc] = act(y[yo + oc], a);
                    }
                }
            }
        });
        return y;
    }

    /** Suma o producto con difusión NHWC (por ejemplo [1,H,W,C] × [1,1,1,C]). */
    private static float[] binary(boolean add, float[] a, int[] as, float[] b, int[] bs, int[] ys, int act) {
        int[] Y = pad4(ys), A = pad4(as), B = pad4(bs);
        float[] y = new float[Y[0] * Y[1] * Y[2] * Y[3]];
        int i = 0;
        for (int n = 0; n < Y[0]; n++) for (int h = 0; h < Y[1]; h++) for (int w = 0; w < Y[2]; w++) {
            int ai = (((A[0] == 1 ? 0 : n) * A[1] + (A[1] == 1 ? 0 : h)) * A[2] + (A[2] == 1 ? 0 : w)) * A[3];
            int bi = (((B[0] == 1 ? 0 : n) * B[1] + (B[1] == 1 ? 0 : h)) * B[2] + (B[2] == 1 ? 0 : w)) * B[3];
            for (int c = 0; c < Y[3]; c++) {
                float va = a[ai + (A[3] == 1 ? 0 : c)], vb = b[bi + (B[3] == 1 ? 0 : c)];
                y[i++] = act(add ? va + vb : va * vb, act);
            }
        }
        return y;
    }

    private static int[] pad4(int[] s) {
        int[] r = {1, 1, 1, 1};
        for (int k = 0; k < s.length; k++) r[4 - s.length + k] = s[k];
        return r;
    }

    private static float[] avgpool(float[] x, int[] xs, int[] ys, int[] p) {
        int H = xs[1], W = xs[2], C = xs[3], OH = ys[1], OW = ys[2];
        int sw = p[1], sh = p[2], fw = p[3], fh = p[4], a = p[5];
        int pt = padBefore(H, OH, fh, sh, 1, p[0]), pl = padBefore(W, OW, fw, sw, 1, p[0]);
        float[] y = new float[OH * OW * C];
        for (int oy = 0; oy < OH; oy++) for (int ox = 0; ox < OW; ox++) {
            int yo = (oy * OW + ox) * C;
            int n = 0;
            for (int ky = 0; ky < fh; ky++) {
                int iy = oy * sh - pt + ky; if (iy < 0 || iy >= H) continue;
                for (int kx = 0; kx < fw; kx++) {
                    int ix = ox * sw - pl + kx; if (ix < 0 || ix >= W) continue;
                    int xo = (iy * W + ix) * C;
                    for (int c = 0; c < C; c++) y[yo + c] += x[xo + c];
                    n++;
                }
            }
            for (int c = 0; c < C; c++) y[yo + c] = act(y[yo + c] / Math.max(1, n), a);
        }
        return y;
    }

    private static float[] resize(float[] x, int[] xs, int[] ys, boolean align, boolean half) {
        int H = xs[1], W = xs[2], C = xs[3], OH = ys[1], OW = ys[2];
        float sy = align && OH > 1 ? (H - 1f) / (OH - 1) : H / (float) OH;
        float sx = align && OW > 1 ? (W - 1f) / (OW - 1) : W / (float) OW;
        float[] y = new float[OH * OW * C];
        for (int oy = 0; oy < OH; oy++) {
            float fy = half ? (oy + 0.5f) * sy - 0.5f : oy * sy;
            if (fy < 0) fy = 0;
            int y0 = Math.min((int) Math.floor(fy), H - 1), y1 = Math.min(y0 + 1, H - 1);
            float ty = fy - y0;
            for (int ox = 0; ox < OW; ox++) {
                float fx = half ? (ox + 0.5f) * sx - 0.5f : ox * sx;
                if (fx < 0) fx = 0;
                int x0 = Math.min((int) Math.floor(fx), W - 1), x1 = Math.min(x0 + 1, W - 1);
                float tx = fx - x0;
                int a = (y0 * W + x0) * C, b = (y0 * W + x1) * C, c2 = (y1 * W + x0) * C, d = (y1 * W + x1) * C;
                int yo = (oy * OW + ox) * C;
                for (int c = 0; c < C; c++) {
                    float top = x[a + c] + (x[b + c] - x[a + c]) * tx;
                    float bot = x[c2 + c] + (x[d + c] - x[c2 + c]) * tx;
                    y[yo + c] = top + (bot - top) * ty;
                }
            }
        }
        return y;
    }

    /** Une dos tensores por canales (último eje). */
    private static float[] concat(float[] a, int[] as, float[] b, int[] bs, int[] ys, int act) {
        int ca = as[as.length - 1], cb = bs[bs.length - 1], n = a.length / ca;
        float[] y = new float[n * (ca + cb)];
        for (int i = 0; i < n; i++) {
            System.arraycopy(a, i * ca, y, i * (ca + cb), ca);
            System.arraycopy(b, i * cb, y, i * (ca + cb) + ca, cb);
        }
        if (act != 0) for (int i = 0; i < y.length; i++) y[i] = act(y[i], act);
        return y;
    }

    /** Promedio de todo el alto y ancho por canal (salida [1,1,1,C]). */
    private static float[] mean(float[] x, int[] xs, int[] ys) {
        int C = xs[3], n = xs[1] * xs[2];
        float[] y = new float[C];
        for (int i = 0; i < n; i++) for (int c = 0; c < C; c++) y[c] += x[i * C + c];
        for (int c = 0; c < C; c++) y[c] /= n;
        return y;
    }

    /** Convolución transpuesta con sesgo (operación de MediaPipe). Pesos [O, KH, KW, I]; params: padding, paso x, paso y. */
    private static float[] tconv(float[] x, int[] xs, float[] w, int[] ws, float[] b, int[] ys, int[] p) {
        int H = xs[1], W = xs[2], C = xs[3];
        int O = ws[0], KH = ws[1], KW = ws[2];
        int OH = ys[1], OW = ys[2];
        int sw = p.length > 1 ? p[1] : 2, sh = p.length > 2 ? p[2] : 2;
        int pt = 0, pl = 0;
        if (p.length > 0 && p[0] == 1) {   // SAME
            pt = Math.max(0, (H - 1) * sh + KH - OH) / 2;
            pl = Math.max(0, (W - 1) * sw + KW - OW) / 2;
        }
        float[] y = new float[OH * OW * O];
        for (int i = 0; i < OH * OW; i++) for (int o = 0; o < O; o++) y[i * O + o] = b != null ? b[o] : 0;
        for (int iy = 0; iy < H; iy++) for (int ix = 0; ix < W; ix++) {
            int xo = (iy * W + ix) * C;
            for (int ky = 0; ky < KH; ky++) {
                int oy = iy * sh + ky - pt; if (oy < 0 || oy >= OH) continue;
                for (int kx = 0; kx < KW; kx++) {
                    int ox = ix * sw + kx - pl; if (ox < 0 || ox >= OW) continue;
                    int yo = (oy * OW + ox) * O;
                    for (int o = 0; o < O; o++) {
                        int wo = ((o * KH + ky) * KW + kx) * C;
                        float s = 0;
                        for (int c = 0; c < C; c++) s += x[xo + c] * w[wo + c];
                        y[yo + o] += s;
                    }
                }
            }
        }
        return y;
    }
}
