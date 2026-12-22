package com.covereditor.app;

/**
 * Removes the Gemini star by reverse alpha blending. The star is white laid over the picture:
 *     seen = original * (1 - a) + 255 * a,   so   original = (seen - 255 * a) / (1 - a)
 * The alpha mask "a" is drawn in code. Plain Java, no Android classes.
 */
final class Watermark {

    /** Opacity of the solid centre, measured from a real mark on black: 128 of 255. */
    private static final float PEAK = 128f / 255f;

    /*
     * One quarter of the outline as a cubic curve, in units of the large (96 px) box:
     * from the top tip (TIP, 48) to the right tip (48, TIP). Fitted to a real mark.
     */
    private static final double HALF = 48, TIP = 1.5, C = 7.83, D = 24.15;

    /** Side of the mark's box for a picture of this size. */
    static int size(int width, int height) {
        return width > 1024 && height > 1024 ? 96 : 48;
    }

    /** Distance from the box to the right and bottom edges. */
    static int margin(int width, int height) {
        return width > 1024 && height > 1024 ? 64 : 32;
    }

    /** The alpha mask, n x n, smoothed by testing 8 x 8 points inside every pixel. */
    static float[] mask(int n) {
        final int s = 8;
        int half = n * s / 2;

        // limit[k]: how far the star reaches sideways at distance k from its centre line
        double[] limit = new double[half];
        double diagonal = (TIP + 3 * C + 3 * D + HALF) / 8;
        for (int k = 0; k < half; k++) {
            double v = (k + 0.5) / s * (2 * HALF / n);
            if (v <= diagonal) {
                limit[k] = HALF;
                continue;
            }
            double lo = 0, hi = 0.5;
            for (int i = 0; i < 30; i++) {
                double t = (lo + hi) / 2;
                if (curve(t, HALF, D, C, TIP) > v) lo = t;
                else hi = t;
            }
            limit[k] = curve(lo, TIP, C, D, HALF);
        }

        float[] a = new float[n * n];
        for (int y = 0; y < n * s; y++) {
            int ky = y < half ? half - 1 - y : y - half;
            for (int x = 0; x < n * s; x++) {
                int kx = x < half ? half - 1 - x : x - half;
                int far = Math.max(kx, ky), close = Math.min(kx, ky);
                if ((close + 0.5) / s * (2 * HALF / n) <= limit[far]) a[(y / s) * n + x / s]++;
            }
        }
        for (int i = 0; i < a.length; i++) a[i] *= PEAK / (s * s);
        return a;
    }

    private static double curve(double t, double p0, double p1, double p2, double p3) {
        double m = 1 - t;
        return m * m * m * p0 + 3 * m * m * t * p1 + 3 * m * t * t * p2 + t * t * t * p3;
    }

    private static float light(int c) {
        return 0.299f * ((c >> 16) & 255) + 0.587f * ((c >> 8) & 255) + 0.114f * (c & 255);
    }

    /**
     * True when the box really holds the star: the brightness steps along its outline must be
     * about what a white mark would make there. Stops a clean picture getting a dark star.
     */
    static boolean present(int[] px, float[] a, int n) {
        double dot = 0, norm = 0, around = 0;
        int outside = 0;
        for (int y = 0; y < n; y++) {
            for (int x = 0; x < n; x++) {
                int i = y * n + x;
                float l = light(px[i]);
                if (a[i] == 0) {
                    around += l;
                    outside++;
                }
                if (x < n - 1) {
                    float d = a[i + 1] - a[i];
                    dot += (light(px[i + 1]) - l) * d;
                    norm += d * d;
                }
                if (y < n - 1) {
                    float d = a[i + n] - a[i];
                    dot += (light(px[i + n]) - l) * d;
                    norm += d * d;
                }
            }
        }
        double expected = 255 - around / outside;
        if (expected < 3) return false;         // white on white: nothing to see
        double found = dot / norm / expected;
        return found > 0.6 && found < 1.5;
    }

    /** Recovers the pixels under the star, in place. */
    static void remove(int[] px, float[] a) {
        for (int i = 0; i < px.length; i++) {
            if (a[i] < 0.005f) continue;
            int c = px[i];
            int out = c & 0xff000000;
            for (int shift = 16; shift >= 0; shift -= 8) {
                float v = (((c >> shift) & 255) - 255 * a[i]) / (1 - a[i]);
                out |= Math.max(0, Math.min(255, Math.round(v))) << shift;
            }
            px[i] = out;
        }
    }
}
