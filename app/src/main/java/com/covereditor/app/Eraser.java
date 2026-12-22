package com.covereditor.app;

import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtSession;

/**
 * AI erase with the LaMa inpainting model, fully on the phone.
 * Only the marked pixels are replaced. They are returned as small patches placed over the picture.
 */
final class Eraser {

    static final class Patch {
        Bitmap bmp;
        int x, y;
    }

    private static final int N = 512;           // the model's fixed input size
    private static final int CORE = 384;        // part of each window that is kept when tiling
    private static final int THIN = 160;        // marks up to this thick are filled at full resolution
    private static final int GROW = 3;          // the mark is widened a little to catch soft edges

    private final OrtEnvironment env = OrtEnvironment.getEnvironment();
    private OrtSession session;

    static List<Patch> run(Context c, Doc doc, List<Doc.Stroke> marks) throws IOException, OrtException {
        Eraser e = new Eraser();
        File model = modelFile(c);
        try (OrtSession.SessionOptions o = new OrtSession.SessionOptions()) {
            o.setIntraOpNumThreads(Math.max(1, Math.min(4, Runtime.getRuntime().availableProcessors())));
            o.setMemoryPatternOptimization(false);
            o.setCPUArenaAllocator(false);
            try (OrtSession s = e.env.createSession(model.getPath(), o)) {
                e.session = s;
                ArrayList<Patch> out = new ArrayList<>();
                for (ArrayList<Doc.Stroke> group : groups(marks)) {
                    Patch p = e.fill(doc, group);
                    if (p != null) out.add(p);
                }
                return out;
            }
        }
    }

    /** The model travels inside the app and is unpacked once. */
    private static File modelFile(Context c) throws IOException {
        File dir = new File(c.getFilesDir(), "models");
        dir.mkdirs();
        File out = new File(dir, "lama.onnx");
        long size;
        try (AssetFileDescriptor fd = c.getAssets().openFd("models/lama.onnx")) {
            size = fd.getLength();
        }
        if (out.length() == size) return out;
        File part = new File(dir, "lama.part");
        try (InputStream in = c.getAssets().open("models/lama.onnx");
             OutputStream os = new FileOutputStream(part)) {
            byte[] buf = new byte[1 << 20];
            int n;
            while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
        }
        if (!part.renameTo(out)) throw new IOException("Not enough free storage for the AI model");
        return out;
    }

    private static Rect bounds(Doc.Stroke s) {
        float l = Float.MAX_VALUE, t = Float.MAX_VALUE, r = -Float.MAX_VALUE, b = -Float.MAX_VALUE;
        for (float[] p : s.pts) {
            l = Math.min(l, p[0]);
            t = Math.min(t, p[1]);
            r = Math.max(r, p[0]);
            b = Math.max(b, p[1]);
        }
        float k = s.size / 2 + GROW + 1;
        return new Rect((int) Math.floor(l - k), (int) Math.floor(t - k),
                (int) Math.ceil(r + k), (int) Math.ceil(b + k));
    }

    private static boolean near(Rect a, Rect b) {
        int gap = 64;
        return a.left - gap < b.right && b.left - gap < a.right
                && a.top - gap < b.bottom && b.top - gap < a.bottom;
    }

    /** Marks that are close together are solved together; separate ones get their own sharp pass. */
    private static List<ArrayList<Doc.Stroke>> groups(List<Doc.Stroke> marks) {
        ArrayList<ArrayList<Doc.Stroke>> groups = new ArrayList<>();
        ArrayList<Rect> boxes = new ArrayList<>();
        for (Doc.Stroke s : marks) {
            ArrayList<Doc.Stroke> g = new ArrayList<>();
            g.add(s);
            Rect box = bounds(s);
            for (int i = 0; i < groups.size(); i++) {
                Rect o = boxes.get(i);
                if (near(box, o)) {
                    g.addAll(groups.remove(i));
                    boxes.remove(i);
                    box = new Rect(Math.min(box.left, o.left), Math.min(box.top, o.top),
                            Math.max(box.right, o.right), Math.max(box.bottom, o.bottom));
                    i = -1;             // the box grew, check all again
                }
            }
            groups.add(g);
            boxes.add(box);
        }
        return groups;
    }

    private Patch fill(Doc doc, List<Doc.Stroke> group) throws OrtException {
        Rect box = null;
        for (Doc.Stroke s : group) {
            Rect b = bounds(s);
            if (box == null) box = b;
            else box = new Rect(Math.min(box.left, b.left), Math.min(box.top, b.top),
                    Math.max(box.right, b.right), Math.max(box.bottom, b.bottom));
        }
        box = new Rect(Math.max(0, box.left), Math.max(0, box.top),
                Math.min(doc.w, box.right), Math.min(doc.h, box.bottom));
        if (box.width() <= 0 || box.height() <= 0) return null;

        // the area of the picture the model may look at
        int pad = Math.max(N, Math.max(box.width(), box.height()));
        Rect area = new Rect(Math.max(0, box.left - pad), Math.max(0, box.top - pad),
                Math.min(doc.w, box.right + pad), Math.min(doc.h, box.bottom + pad));
        int w = area.width(), h = area.height();
        int[] px = new int[w * h];
        Bitmap view = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Matrix m = new Matrix();
        m.setTranslate(-area.left, -area.top);
        doc.render(new Canvas(view), m);
        view.getPixels(px, 0, w, 0, 0, w, h);
        view.recycle();

        boolean[] mask = mask(group, area);
        boolean[] marked = mask.clone();
        Rect in = new Rect(box.left - area.left, box.top - area.top,
                box.right - area.left, box.bottom - area.top);

        if (thickness(mask, w, in) <= THIN) tiles(px, mask, w, h, in);
        else whole(px, mask, w, h, in);

        int bw = in.width(), bh = in.height();
        int[] out = new int[bw * bh];
        for (int y = 0; y < bh; y++) {
            for (int x = 0; x < bw; x++) {
                int i = (y + in.top) * w + x + in.left;
                if (marked[i]) out[y * bw + x] = px[i];
            }
        }
        Patch p = new Patch();
        p.bmp = Bitmap.createBitmap(out, bw, bh, Bitmap.Config.ARGB_8888);
        p.x = box.left;
        p.y = box.top;
        return p;
    }

    private static boolean[] mask(List<Doc.Stroke> group, Rect area) {
        int w = area.width(), h = area.height();
        Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        c.translate(-area.left, -area.top);
        Paint p = new Paint();
        p.setColor(0xffffffff);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeJoin(Paint.Join.ROUND);
        for (Doc.Stroke s : group) {
            float[] a = s.pts.get(0);
            if (s.pts.size() == 1) {
                p.setStyle(Paint.Style.FILL);
                c.drawCircle(a[0], a[1], s.size / 2 + GROW, p);
                continue;
            }
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(s.size + 2 * GROW);
            Path path = new Path();
            path.moveTo(a[0], a[1]);
            for (int i = 1; i < s.pts.size(); i++) path.lineTo(s.pts.get(i)[0], s.pts.get(i)[1]);
            c.drawPath(path, p);
        }
        int[] row = new int[w];
        boolean[] mask = new boolean[w * h];
        for (int y = 0; y < h; y++) {
            b.getPixels(row, 0, w, 0, y, w, 1);
            for (int x = 0; x < w; x++) mask[y * w + x] = (row[x] >>> 24) != 0;
        }
        b.recycle();
        return mask;
    }

    /** Widest part of the mark, found with a two-pass distance measure. */
    private static int thickness(boolean[] mask, int w, Rect r) {
        int bw = r.width(), bh = r.height(), far = bw + bh;
        int[] d = new int[bw * bh];
        for (int y = 0; y < bh; y++) {
            for (int x = 0; x < bw; x++) {
                int i = y * bw + x;
                if (!mask[(y + r.top) * w + x + r.left]) continue;
                int up = y > 0 ? d[i - bw] : far;
                int left = x > 0 ? d[i - 1] : far;
                d[i] = Math.min(up, left) + 1;
            }
        }
        int max = 0;
        for (int y = bh - 1; y >= 0; y--) {
            for (int x = bw - 1; x >= 0; x--) {
                int i = y * bw + x;
                if (d[i] == 0) continue;
                int down = y < bh - 1 ? d[i + bw] : far;
                int right = x < bw - 1 ? d[i + 1] : far;
                d[i] = Math.min(d[i], Math.min(down, right) + 1);
                max = Math.max(max, d[i]);
            }
        }
        return max * 2;
    }

    /** Thin marks, such as writing: window by window at the picture's own resolution. */
    private void tiles(int[] px, boolean[] mask, int w, int h, Rect box) throws OrtException {
        for (int cy = box.top; cy < box.bottom; cy += CORE) {
            for (int cx = box.left; cx < box.right; cx += CORE) {
                int right = Math.min(cx + CORE, box.right), bottom = Math.min(cy + CORE, box.bottom);
                if (!any(mask, w, cx, cy, right, bottom)) continue;
                int ox = Math.max(0, Math.min(w - N, cx - (N - CORE) / 2));
                int oy = Math.max(0, Math.min(h - N, cy - (N - CORE) / 2));
                int[] img = new int[N * N];
                boolean[] hole = new boolean[N * N];
                for (int y = 0; y < N; y++) {
                    int sy = Math.min(h - 1, oy + y);
                    for (int x = 0; x < N; x++) {
                        int sx = Math.min(w - 1, ox + x);
                        img[y * N + x] = px[sy * w + sx];
                        hole[y * N + x] = mask[sy * w + sx];
                    }
                }
                int[] res = model(img, hole);
                for (int y = cy; y < bottom; y++) {
                    for (int x = cx; x < right; x++) {
                        int i = y * w + x;
                        if (!mask[i]) continue;
                        px[i] = (px[i] & 0xff000000) | res[(y - oy) * N + (x - ox)];
                        mask[i] = false;        // now serves as surroundings for the next window
                    }
                }
            }
        }
    }

    private static boolean any(boolean[] mask, int w, int l, int t, int r, int b) {
        for (int y = t; y < b; y++) {
            for (int x = l; x < r; x++) if (mask[y * w + x]) return true;
        }
        return false;
    }

    /** Large solid marks: the model needs to see all around them, so the window is scaled down. */
    private void whole(int[] px, boolean[] mask, int w, int h, Rect box) throws OrtException {
        int side = Math.max(N, Math.max(box.width(), box.height()) * 2);
        int sw = Math.min(side, w), sh = Math.min(side, h);
        int ox = Math.max(0, Math.min(w - sw, (box.left + box.right - sw) / 2));
        int oy = Math.max(0, Math.min(h - sh, (box.top + box.bottom - sh) / 2));
        float fx = (float) sw / N, fy = (float) sh / N;

        int[] img = new int[N * N];
        boolean[] hole = new boolean[N * N];
        for (int y = 0; y < N; y++) {
            int y0 = oy + (int) (y * fy), y1 = Math.min(oy + sh, Math.max(y0 + 1, oy + (int) Math.ceil((y + 1) * fy)));
            for (int x = 0; x < N; x++) {
                int x0 = ox + (int) (x * fx), x1 = Math.min(ox + sw, Math.max(x0 + 1, ox + (int) Math.ceil((x + 1) * fx)));
                long r = 0, g = 0, b = 0, n = 0;
                for (int yy = y0; yy < y1; yy++) {
                    for (int xx = x0; xx < x1; xx++) {
                        if (mask[yy * w + xx]) {
                            hole[y * N + x] = true;
                        } else {
                            int c = px[yy * w + xx];
                            r += (c >> 16) & 255;
                            g += (c >> 8) & 255;
                            b += c & 255;
                            n++;
                        }
                    }
                }
                if (n > 0) img[y * N + x] = (int) (r / n) << 16 | (int) (g / n) << 8 | (int) (b / n);
            }
        }
        int[] res = model(img, hole);

        for (int y = box.top; y < box.bottom; y++) {
            float v = Math.max(0, Math.min(N - 1, (y - oy + 0.5f) / fy - 0.5f));
            int v0 = (int) v, v1 = Math.min(N - 1, v0 + 1);
            for (int x = box.left; x < box.right; x++) {
                int i = y * w + x;
                if (!mask[i]) continue;
                float u = Math.max(0, Math.min(N - 1, (x - ox + 0.5f) / fx - 0.5f));
                int u0 = (int) u, u1 = Math.min(N - 1, u0 + 1);
                int a = res[v0 * N + u0], b = res[v0 * N + u1], c = res[v1 * N + u0], d = res[v1 * N + u1];
                int out = px[i] & 0xff000000;
                for (int shift = 16; shift >= 0; shift -= 8) {
                    float top = ((a >> shift) & 255) + (u - u0) * (((b >> shift) & 255) - ((a >> shift) & 255));
                    float low = ((c >> shift) & 255) + (u - u0) * (((d >> shift) & 255) - ((c >> shift) & 255));
                    out |= Math.round(top + (v - v0) * (low - top)) << shift;
                }
                px[i] = out;
            }
        }
    }

    private static FloatBuffer floats(int n) {
        return ByteBuffer.allocateDirect(n * 4).order(ByteOrder.nativeOrder()).asFloatBuffer();
    }

    /** One 512 x 512 pass. Input colours are 0..1, the model answers in 0..255. */
    private int[] model(int[] img, boolean[] hole) throws OrtException {
        FloatBuffer image = floats(3 * N * N), mask = floats(N * N);
        for (int i = 0; i < N * N; i++) {
            image.put(i, ((img[i] >> 16) & 255) / 255f);
            image.put(N * N + i, ((img[i] >> 8) & 255) / 255f);
            image.put(2 * N * N + i, (img[i] & 255) / 255f);
            mask.put(i, hole[i] ? 1f : 0f);
        }
        try (OnnxTensor a = OnnxTensor.createTensor(env, image, new long[]{1, 3, N, N});
             OnnxTensor b = OnnxTensor.createTensor(env, mask, new long[]{1, 1, N, N})) {
            Map<String, OnnxTensor> inputs = new HashMap<>();
            inputs.put("image", a);
            inputs.put("mask", b);
            try (OrtSession.Result result = session.run(inputs)) {
                FloatBuffer o = ((OnnxTensor) result.get(0)).getFloatBuffer();
                int[] out = new int[N * N];
                for (int i = 0; i < N * N; i++) {
                    out[i] = channel(o.get(i)) << 16 | channel(o.get(N * N + i)) << 8
                            | channel(o.get(2 * N * N + i));
                }
                return out;
            }
        }
    }

    private static int channel(float v) {
        return Math.max(0, Math.min(255, Math.round(v)));
    }
}
