package com.covereditor.app;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * Finds and removes the Gemini star. The star is white laid over the picture:
 *     seen = original * (1 - a) + 255 * a,   so   original = (seen - 255 * a) / (1 - a)
 *
 * Stage 1 looks only at the places Gemini is known to put the star, all measured from the bottom
 * and right edges. Stage 2 runs only when stage 1 finds nothing (resized or cropped pictures) and
 * searches the bottom-right area for the star at any size. findAt() runs the same search around a
 * tapped spot. The strength of the star is measured from the picture, because newer Gemini stars are
 * fainter than old ones. Plain Java.
 */
final class Watermark {

    /** How much of the bottom-right corner is searched, per side. */
    static final int REGION = 640;

    /** {star size, margin to the right and bottom edges} */
    private static final int[][] LAYOUTS = {
            {96, 64}, {48, 32}, {48, 96}, {96, 192}, {36, 96}, {24, 48},
            {48, 89}, {48, 73}, {46, 32}};

    private static final int MIN_STAR = 20, MAX_STAR = 200, MAX_MARGIN = 400;

    /** The two strengths Gemini uses: 128 and 77 out of 255. */
    private static final float STRONG = 128f / 255f, FAINT = 77f / 255f;

    /*
     * One quarter of the outline as a cubic curve, in units of a 96 px box, as distances from the
     * centre: from the tip of one arm to the middle of the side. Fitted to real marks.
     */
    private static final double HALF = 48, TIP = 1.5, C = 7.83, D = 24.15;

    /** A found star. The box is in the pixel block that was searched. */
    static final class Hit {
        int left, top, side;        // box that the alpha mask covers
        int size;                   // star size in pixels
        float strength;             // opacity of the star's centre
        float[] alpha;              // side x side
        boolean alphaSoft;          // soft-edged shape
        float fit, worst, match;    // confidence, 0..1

        float score() { return match + 0.5f * fit; }
    }

    private static final Map<Long, float[]> masks = new HashMap<>();
    private static final Map<Long, float[]> outlines = new HashMap<>();

    // ---------------------------------------------------------------- the two stages

    /**
     * px is the bottom-right block of the upright picture, w x h; longSide is the longer side of the
     * whole picture. Returns null if there is no star.
     */
    static Hit find(int[] px, int w, int h, int longSide) {
        float[] lum = lights(px);
        Hit best = known(lum, w, h, longSide);
        if (best == null) best = search(lum, w, h);
        forget();
        return best;
    }

    /** Stage 1 alone: quick, for looking at the other corners (turned so they are bottom-right). */
    static Hit findKnown(int[] px, int w, int h, int longSide) {
        Hit best = known(lights(px), w, h, longSide);
        forget();
        return best;
    }

    private static float[] lights(int[] px) {
        float[] lum = new float[px.length];
        for (int i = 0; i < lum.length; i++) lum[i] = light(px[i]);
        return lum;
    }

    /** Drops the shapes of every size tried; they are not worth keeping in memory. */
    private static void forget() {
        masks.clear();
        outlines.clear();
    }

    private static Hit known(float[] lum, int w, int h, int longSide) {
        Hit best = null;
        for (int[] layout : layouts(longSide)) {
            int n = layout[0], margin = layout[1];
            int x = w - margin - n, y = h - margin - n;
            Hit hit = accept(lum, w, h, verify(lum, w, h, x, y, n, false), true);
            if (n == 96 && margin == 192) {     // this place also has a soft-edged star
                Hit soft = accept(lum, w, h, verify(lum, w, h, x, y, n, true), true);
                if (soft != null && (hit == null || leftOver(lum, w, h, soft) < leftOver(lum, w, h, hit))) {
                    hit = soft;
                }
            }
            if (hit != null && (best == null || hit.score() > best.score())) best = hit;
        }
        return best;
    }

    /**
     * The fixed layouts, plus where the small new star lands on pictures up to 2048 px: its margin
     * is 192 px shrunk by the same amount as the picture was shrunk from the 2K original.
     */
    private static List<int[]> layouts(int longSide) {
        ArrayList<int[]> out = new ArrayList<>(Arrays.asList(LAYOUTS));
        if (longSide <= 2048) {
            for (int source : new int[]{2752, 2816, 2848}) {
                out.add(new int[]{36, Math.round(192f * longSide / source)});
            }
        }
        return out;
    }

    /** Star sizes are grouped, so that noise at one size cannot crowd out the star at another. */
    private static final int[] BANDS = {28, 40, 56, 80, 112, 160, MAX_STAR + 1};

    /** Stage 2: every size and place in the corner, roughly first, then to the exact pixel. */
    private static Hit search(float[] lum, int w, int h) {
        ArrayList<Integer> sizes = new ArrayList<>();
        for (int n = MIN_STAR; n <= Math.min(MAX_STAR, Math.min(w, h)); n += Math.max(1, Math.round(n * 0.06f))) {
            sizes.add(n);
        }
        // one size per processor core at a time; the order of the results does not change
        List<Places> scanned = sizes.parallelStream().map(n -> scan(lum, w, h, n)).collect(Collectors.toList());

        ArrayList<int[]> tries = tries(scanned);
        List<Hit> hits = tries.parallelStream()
                .map(c -> accept(lum, w, h, climb(lum, w, h, c, c[3] == 1), false))
                .filter(Objects::nonNull)
                .collect(Collectors.toList());

        Hit best = null;
        for (Hit hit : hits) if (best == null || better(lum, w, h, hit, best)) best = hit;
        return best;
    }

    /** The best places of all sizes, grouped by size: {x, y, size, soft}. */
    private static ArrayList<int[]> tries(List<Places> scanned) {
        Places[] bands = new Places[BANDS.length];
        for (int i = 0; i < bands.length; i++) bands[i] = new Places();
        for (Places one : scanned) {
            for (int i = 0; i < one.places.size(); i++) {
                int[] c = one.places.get(i);
                int band = 0;
                while (c[2] >= BANDS[band]) band++;
                bands[band].keep(c, one.scores.get(i));
            }
        }
        ArrayList<int[]> tries = new ArrayList<>();
        for (Places band : bands) {
            for (int[] c : band.places) {
                tries.add(new int[]{c[0], c[1], c[2], 0});
                if (c[2] >= 48) tries.add(new int[]{c[0], c[1], c[2], 1});
            }
        }
        return tries;
    }

    /** The promising places for one star size. */
    private static Places scan(float[] lum, int w, int h, int n) {
        Places found = new Places();
        float[] pts = outline(n, false);
        int step = n < 40 ? 1 : n < 80 ? 2 : 3;
        for (int y = h - n; y >= Math.max(0, h - n - MAX_MARGIN); y -= step) {
            for (int x = w - n; x >= Math.max(0, w - n - MAX_MARGIN); x -= step) {
                if (!promising(lum, w, h, x, y, pts)) continue;
                float s = quickScore(lum, w, h, x, y, pts, null);
                if (s > 0.4f) found.keep(new int[]{x, y, n}, s);
            }
        }
        return found;
    }

    /** Moves and resizes one pixel at a time for as long as the match improves. */
    private static Hit climb(float[] lum, int w, int h, int[] c, boolean soft) {
        int cx = c[0] * 2 + c[2], cy = c[1] * 2 + c[2], n = c[2];     // twice the centre
        Hit top = verify(lum, w, h, c[0], c[1], n, soft);
        for (int step = 2; step >= 1; step--) {
            boolean moved = true;
            for (int turns = 0; moved && turns < 6; turns++) {
                moved = false;
                int fromX = cx, fromY = cy, fromN = n;
                for (int dn = -step; dn <= step; dn += step) {
                    for (int dy = -step; dy <= step; dy += step) {
                        for (int dx = -step; dx <= step; dx += step) {
                            int m = fromN + dn;
                            Hit hit = verify(lum, w, h, (fromX + 2 * dx - m) >> 1, (fromY + 2 * dy - m) >> 1, m, soft);
                            if (hit != null && (top == null || hit.score() > top.score())) {
                                top = hit;
                                cx = fromX + 2 * dx;
                                cy = fromY + 2 * dy;
                                n = m;
                                moved = true;
                            }
                        }
                    }
                }
            }
        }
        return top;
    }

    /** Is a the better of two accepted finds? At the same place the one that removes cleaner wins. */
    private static boolean better(float[] lum, int w, int h, Hit a, Hit b) {
        boolean same = Math.abs(a.left + a.side / 2 - b.left - b.side / 2) <= b.size / 4
                && Math.abs(a.top + a.side / 2 - b.top - b.side / 2) <= b.size / 4;
        if (same && a.alphaSoft != b.alphaSoft) return leftOver(lum, w, h, a) < leftOver(lum, w, h, b);
        return a.score() > b.score();
    }

    /** The most promising places, one per neighbourhood. */
    private static final class Places {
        final ArrayList<int[]> places = new ArrayList<>();  // {x, y, size}
        final ArrayList<Float> scores = new ArrayList<>();

        void keep(int[] c, float s) {
            int near = Math.max(4, c[2] / 6), worst = 0;
            for (int i = 0; i < places.size(); i++) {
                int[] o = places.get(i);
                if (Math.abs(o[0] + o[2] / 2 - c[0] - c[2] / 2) <= near
                        && Math.abs(o[1] + o[2] / 2 - c[1] - c[2] / 2) <= near) {
                    if (s > scores.get(i)) {
                        places.set(i, c);
                        scores.set(i, s);
                    }
                    return;
                }
                if (scores.get(i) < scores.get(worst)) worst = i;
            }
            if (places.size() < 14) {
                places.add(c);
                scores.add(s);
            } else if (s > scores.get(worst)) {
                places.set(worst, c);
                scores.set(worst, s);
            }
        }
    }

    // ---------------------------------------------------------------- tap to target

    /** How far from the tapped point, in each direction, findAt() needs to see. */
    static int tapWindow(int reach) { return Math.max(reach, 100) + 112; }

    /**
     * The same search, only for stars under or right next to a tapped point (tapX, tapY); reach is
     * how many pixels a fingertip may be off. Because the user points at the spot, a fainter match
     * is enough than in the blind search. Returns null if there is no star there.
     */
    static Hit findAt(int[] px, int w, int h, int tapX, int tapY, int reach) {
        float[] lum = lights(px);
        ArrayList<Integer> sizes = new ArrayList<>();
        for (int n = MIN_STAR; n <= Math.min(MAX_STAR, Math.min(w, h)); n += Math.max(1, Math.round(n * 0.06f))) {
            sizes.add(n);
        }
        List<Places> scanned = sizes.parallelStream()
                .map(n -> scanAt(lum, w, h, n, tapX, tapY, reach))
                .collect(Collectors.toList());

        ArrayList<int[]> tries = tries(scanned);
        List<Hit> hits = tries.parallelStream()
                .map(c -> acceptAt(lum, w, h, climb(lum, w, h, c, c[3] == 1), tapX, tapY, reach))
                .filter(Objects::nonNull)
                .collect(Collectors.toList());

        Hit best = null;
        for (Hit hit : hits) if (best == null || better(lum, w, h, hit, best)) best = hit;
        forget();
        return best;
    }

    private static Places scanAt(float[] lum, int w, int h, int n, int tapX, int tapY, int reach) {
        Places found = new Places();
        float[] pts = outline(n, false);
        int step = n < 80 ? 1 : 2;      // the area is small, so it can be looked at closely
        int off = Math.max(reach, Math.round(n * 0.45f));       // of the star's centre from the tap
        int x0 = Math.max(0, tapX - n / 2 - off), x1 = Math.min(w - n, tapX - n / 2 + off);
        int y0 = Math.max(0, tapY - n / 2 - off), y1 = Math.min(h - n, tapY - n / 2 + off);
        for (int y = y0; y <= y1; y += step) {
            for (int x = x0; x <= x1; x += step) {
                float s = quickScore(lum, w, h, x, y, pts, null);
                if (s > 0.25f) found.keep(new int[]{x, y, n}, s);
            }
        }
        return found;
    }

    private static Hit acceptAt(float[] lum, int w, int h, Hit hit, int tapX, int tapY, int reach) {
        if (hit == null) return null;
        double away = Math.hypot(hit.left + hit.side / 2.0 - tapX, hit.top + hit.side / 2.0 - tapY);
        if (away > Math.max(reach, hit.size * 0.55)) return null;
        if (hit.size < 36) {
            if (hit.match < 0.9f || hit.fit < 0.42f || hit.worst < 0.15f) return null;
        } else if (hit.match < 0.62f || hit.fit < 0.36f || (hit.match < 0.7f && hit.worst < 0.08f)) {
            return null;
        }
        hit.strength = strength(patch(lum, w, h, hit));
        if (hit.strength < 0.19f || hit.strength > 0.65f) return null;
        hit.alpha = mask(hit.size, hit.alphaSoft);
        return hit;
    }

    // ---------------------------------------------------------------- tests

    /*
     * The outline is tested with pairs of points, one just inside the star and one just outside.
     * Across a real star every pair shows about the same step in brightness.
     * pts: {inX, inY, outX, outY} repeated, in pixels from the box corner.
     */

    /** Cheap rejection: is it brighter inside than outside almost everywhere? */
    private static boolean promising(float[] lum, int w, int h, int x, int y, float[] pts) {
        int bad = 0, seen = 0;
        for (int i = 0; i < pts.length; i += 12) {
            float out = at(lum, w, h, x + pts[i + 2], y + pts[i + 3]);
            if (out > 243) continue;                        // white: the star cannot show here
            seen++;
            if (at(lum, w, h, x + pts[i], y + pts[i + 1]) - out < 0.09f * (255 - out) && ++bad > 4) return false;
        }
        return seen >= 6;
    }

    /**
     * Share of pairs that agree with the typical step (0..1). worst gets the lowest share of any of
     * the four sides of the star, so that one straight edge in a photo cannot pass for a star.
     */
    private static float quickScore(float[] lum, int w, int h, int x, int y, float[] pts, float[] worst) {
        int total = pts.length / 4;
        float[] k = new float[total];
        int[] side = new int[total];
        int count = 0;
        for (int i = 0; i < total; i++) {
            float out = at(lum, w, h, x + pts[i * 4 + 2], y + pts[i * 4 + 3]);
            if (out > 243) continue;
            side[count] = i % 4;
            k[count++] = (at(lum, w, h, x + pts[i * 4], y + pts[i * 4 + 1]) - out) / (255 - out);
        }
        if (count < 16) return 0;
        float[] sorted = Arrays.copyOf(k, count);
        Arrays.sort(sorted);
        float mid = sorted[count / 2];
        if (mid < 0.12f || mid > 0.72f) return 0;
        int[] near = new int[4], all = new int[4];
        for (int i = 0; i < count; i++) {
            all[side[i]]++;
            if (Math.abs(k[i] - mid) < Math.max(0.06f, 0.3f * mid)) near[side[i]]++;
        }
        float low = 1;
        for (int q = 0; q < 4; q++) if (all[q] > 0) low = Math.min(low, (float) near[q] / all[q]);
        if (worst != null) worst[0] = low;
        return (float) (near[0] + near[1] + near[2] + near[3]) / count;
    }

    /** The picture around a candidate, with the star's shape laid out on the same grid. */
    private static final class Patch {
        float[] lum, shape;
        int m;              // side of the square
        float room;         // 255 minus the brightness around the star: the most a white mark can add
    }

    private static Patch patch(float[] lum, int w, int h, Hit hit) {
        float[] shape = mask(hit.size, hit.alphaSoft);
        Patch p = new Patch();
        int around = 2, m = p.m = hit.side + 2 * around;
        p.lum = new float[m * m];
        p.shape = new float[m * m];
        double sum = 0;
        int outside = 0;
        for (int j = 0; j < m; j++) {
            for (int i = 0; i < m; i++) {
                int sx = Math.max(0, Math.min(w - 1, hit.left - around + i));
                int sy = Math.max(0, Math.min(h - 1, hit.top - around + j));
                p.lum[j * m + i] = lum[sy * w + sx];
                int mi = i - around, mj = j - around;
                if (mi >= 0 && mj >= 0 && mi < hit.side && mj < hit.side) p.shape[j * m + i] = shape[mj * hit.side + mi];
                if (p.shape[j * m + i] == 0) {
                    sum += p.lum[j * m + i];
                    outside++;
                }
            }
        }
        p.room = (float) Math.max(12, 255 - sum / Math.max(1, outside));
        return p;
    }

    /** Compares one place and size with the star's shape. Null when it cannot be a star at all. */
    static Hit verify(float[] lum, int w, int h, int x, int y, int n, boolean soft) {
        int pad = soft ? Math.max(3, Math.round(n / 24f)) : 0;
        if (n < 12 || x - pad < 0 || y - pad < 0 || x + n + pad > w || y + n + pad > h) return null;

        Hit hit = new Hit();
        hit.left = x - pad;
        hit.top = y - pad;
        hit.side = n + 2 * pad;
        hit.size = n;
        hit.alphaSoft = soft;
        float[] worst = new float[1];
        hit.fit = quickScore(lum, w, h, x, y, outline(n, soft), worst);
        hit.worst = worst[0];
        if (hit.fit < 0.2f) return null;

        // how well the picture's edges line up with the star's edges; strong edges that belong
        // to the photo itself are clipped so that they cannot drown the star
        Patch p = patch(lum, w, h, hit);
        int m = p.m;
        double dot = 0, na = 0, nl = 0;
        for (int j = 0; j < m - 1; j++) {
            for (int i = 0; i < m - 1; i++) {
                int at = j * m + i;
                for (int next = at + 1; next <= at + m; next += m - 1) {        // right and below
                    float d = p.shape[next] - p.shape[at];
                    if (d == 0) continue;
                    float limit = 0.25f * p.room * Math.abs(d) + 4;
                    float g = Math.max(-limit, Math.min(limit, p.lum[next] - p.lum[at]));
                    dot += g * d;
                    na += d * d;
                    nl += g * g;
                }
            }
        }
        if (dot <= 0 || nl <= 0) return null;
        hit.match = (float) (dot / Math.sqrt(na * nl));
        return hit;
    }

    /** Applies the confidence limits and measures the strength. Returns null if the hit fails. */
    private static Hit accept(float[] lum, int w, int h, Hit hit, boolean knownPlace) {
        if (hit == null) return null;
        boolean small = hit.size < 36;
        if (knownPlace) {
            // a known place needs less proof; busy backgrounds make the sides disagree
            boolean clear = hit.match >= (small ? 0.7f : 0.5f) && hit.fit >= 0.35f;
            boolean busy = !small && hit.match >= 0.55f && hit.fit >= 0.2f;
            if (!clear && !busy) return null;
        } else {
            // searching everywhere needs much more proof, small shapes most of all
            boolean sure = hit.match >= (small ? 0.88f : 0.8f) && hit.fit >= 0.5f && hit.worst >= 0.2f;
            boolean busy = !small && hit.match >= 0.88f && hit.fit >= 0.4f && hit.worst >= 0.15f;
            if (!sure && !busy) return null;
        }
        hit.strength = strength(patch(lum, w, h, hit));
        float min = knownPlace ? 0.17f : 0.21f, max = knownPlace ? 0.68f : 0.6f;
        if (hit.strength < min || hit.strength > max) return null;
        hit.alpha = mask(hit.size, hit.alphaSoft);
        return hit;
    }

    /** The opacity at which, after removal, nothing of the star's outline is left. */
    private static float strength(Patch p) {
        int m = p.m;
        float lo = 0, hi = 0.8f;
        float[] o = new float[p.lum.length];
        for (int step = 0; step < 14; step++) {
            float k = (lo + hi) / 2;
            for (int i = 0; i < o.length; i++) o[i] = (p.lum[i] - 255 * k * p.shape[i]) / (1 - k * p.shape[i]);
            double left = 0;
            for (int j = 0; j < m - 1; j++) {
                for (int i = 0; i < m - 1; i++) {
                    int at = j * m + i;
                    for (int next = at + 1; next <= at + m; next += m - 1) {
                        float d = p.shape[next] - p.shape[at];
                        if (d == 0) continue;
                        float limit = 0.12f * p.room * Math.abs(d) + 4;
                        left += Math.max(-limit, Math.min(limit, o[next] - o[at])) * d;
                    }
                }
            }
            if (left > 0) lo = k;
            else hi = k;
        }
        return (lo + hi) / 2;
    }

    /** How much of the outline would still show after removing this hit. Lower is better. */
    private static float leftOver(float[] lum, int w, int h, Hit hit) {
        float[] out = lum.clone();
        float k = snap(hit.strength);
        for (int y = 0; y < hit.side; y++) {
            for (int x = 0; x < hit.side; x++) {
                int i = (hit.top + y) * w + hit.left + x;
                float a = hit.alpha[y * hit.side + x] * k;
                out[i] = (out[i] - 255 * a) / (1 - a);
            }
        }
        int pad = (hit.side - hit.size) / 2;
        float total = 0;
        for (boolean wide : new boolean[]{false, true}) {       // right at the edge, and a little away
            float[] pts = outline(hit.size, wide);
            float[] step = new float[pts.length / 4];
            for (int i = 0; i < step.length; i++) {
                int x = hit.left + pad, y = hit.top + pad;
                float o = at(out, w, h, x + pts[i * 4 + 2], y + pts[i * 4 + 3]);
                step[i] = Math.abs(at(out, w, h, x + pts[i * 4], y + pts[i * 4 + 1]) - o) / Math.max(12, 255 - o);
            }
            Arrays.sort(step);
            total += step[step.length / 2];
        }
        return total;
    }

    /** Uses Gemini's exact value when the measured one is very close to it. */
    private static float snap(float k) {
        if (Math.abs(k - STRONG) < 0.035f) return STRONG;
        return Math.abs(k - FAINT) < 0.03f ? FAINT : k;
    }

    // ---------------------------------------------------------------- removal

    /** Recovers the pixels under the star, in place. px is the block that find() searched. */
    static void remove(int[] px, int w, Hit hit) {
        float k = snap(hit.strength);
        for (int y = 0; y < hit.side; y++) {
            for (int x = 0; x < hit.side; x++) {
                float a = Math.min(0.85f, hit.alpha[y * hit.side + x] * k);
                if (a < 0.005f) continue;
                int i = (hit.top + y) * w + hit.left + x;
                int c = px[i];
                int out = c & 0xff000000;
                for (int shift = 16; shift >= 0; shift -= 8) {
                    float v = (((c >> shift) & 255) - 255 * a) / (1 - a);
                    out |= Math.max(0, Math.min(255, Math.round(v))) << shift;
                }
                px[i] = out;
            }
        }
    }

    // ---------------------------------------------------------------- the star's shape

    private static double curve(double t, double p0, double p1, double p2, double p3) {
        double m = 1 - t;
        return m * m * m * p0 + 3 * m * m * t * p1 + 3 * m * t * t * p2 + t * t * t * p3;
    }

    private static synchronized float[] outline(int n, boolean soft) {
        long key = n * 2L + (soft ? 1 : 0);
        float[] cached = outlines.get(key);
        if (cached != null) return cached;
        double step = soft ? Math.max(2.5, n / 30.0) : Math.max(1.5, n / 40.0);
        double unit = n / (2 * HALF);
        ArrayList<float[]> out = new ArrayList<>();
        double[] ts = {0.09, 0.16, 0.23, 0.30, 0.38, 0.46};
        for (double t : ts) {
            double far = curve(t, HALF, D, C, TIP), close = curve(t, TIP, C, D, HALF);
            double e = 1e-4;
            double dFar = curve(t + e, HALF, D, C, TIP) - far, dClose = curve(t + e, TIP, C, D, HALF) - close;
            double len = Math.hypot(dFar, dClose);
            double nf = dClose / len, nc = -dFar / len;      // points out of the star
            for (int octant = 0; octant < 8; octant++) {
                double[] p = turn(far * unit - nf * step, close * unit - nc * step, octant);
                double[] q = turn(far * unit + nf * step, close * unit + nc * step, octant);
                float half = n / 2f - 0.5f;
                out.add(new float[]{(float) (half + p[0]), (float) (half + p[1]),
                        (float) (half + q[0]), (float) (half + q[1])});
            }
        }
        float[] flat = new float[out.size() * 4];
        for (int i = 0; i < out.size(); i++) System.arraycopy(out.get(i), 0, flat, i * 4, 4);
        outlines.put(key, flat);
        return flat;
    }

    private static double[] turn(double u, double v, int octant) {
        if ((octant & 4) != 0) {
            double s = u;
            u = v;
            v = s;
        }
        return new double[]{(octant & 1) != 0 ? -u : u, (octant & 2) != 0 ? -v : v};
    }

    /**
     * The shape as opacity 0..1 (1 = centre), smoothed by testing 8 x 8 points inside every pixel.
     * Soft: the blurred edge and slightly brighter rim of the 96 px star at the 192 px margin.
     */
    private static synchronized float[] mask(int n, boolean soft) {
        long key = n * 2L + (soft ? 1 : 0);
        float[] cached = masks.get(key);
        if (cached != null) return cached;

        final int s = 8;
        double half = n * s / 2.0;
        double diagonal = (TIP + 3 * C + 3 * D + HALF) / 8;
        double[] limit = new double[(n * s + 1) / 2];
        for (int k = 0; k < limit.length; k++) {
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
            int ky = (int) Math.abs(y + 0.5 - half);
            for (int x = 0; x < n * s; x++) {
                int kx = (int) Math.abs(x + 0.5 - half);
                int far = Math.max(kx, ky), close = Math.min(kx, ky);
                if ((close + 0.5) / s * (2 * HALF / n) <= limit[far]) a[(y / s) * n + x / s]++;
            }
        }
        for (int i = 0; i < a.length; i++) a[i] /= s * s;

        if (soft) {
            int pad = Math.max(3, Math.round(n / 24f)), side = n + 2 * pad;
            float[] big = new float[side * side];
            for (int y = 0; y < n; y++) System.arraycopy(a, y * n, big, (y + pad) * side + pad, n);
            float[] near = blur(big, side, 1.15 * n / 96), far = blur(big, side, 2.6 * n / 96);
            for (int i = 0; i < big.length; i++) big[i] = Math.max(0, near[i] + 0.45f * (near[i] - far[i]));
            a = big;
        }
        masks.put(key, a);
        return a;
    }

    private static float[] blur(float[] in, int side, double sigma) {
        int r = (int) Math.ceil(3 * sigma);
        float[] g = new float[2 * r + 1];
        float sum = 0;
        for (int i = -r; i <= r; i++) sum += g[i + r] = (float) Math.exp(-i * i / (2 * sigma * sigma));
        float[] mid = new float[in.length], out = new float[in.length];
        for (int pass = 0; pass < 2; pass++) {
            float[] from = pass == 0 ? in : mid, to = pass == 0 ? mid : out;
            for (int y = 0; y < side; y++) {
                for (int x = 0; x < side; x++) {
                    float v = 0;
                    for (int i = -r; i <= r; i++) {
                        int p = Math.max(0, Math.min(side - 1, (pass == 0 ? x : y) + i));
                        v += g[i + r] * from[pass == 0 ? y * side + p : p * side + x];
                    }
                    to[y * side + x] = v / sum;
                }
            }
        }
        return out;
    }

    // ---------------------------------------------------------------- pixels

    private static float light(int c) {
        return 0.299f * ((c >> 16) & 255) + 0.587f * ((c >> 8) & 255) + 0.114f * (c & 255);
    }

    private static float at(float[] lum, int w, int h, float x, float y) {
        int ix = Math.round(x), iy = Math.round(y);
        ix = ix < 0 ? 0 : ix >= w ? w - 1 : ix;
        iy = iy < 0 ? 0 : iy >= h ? h - 1 : iy;
        return lum[iy * w + ix];
    }
}
