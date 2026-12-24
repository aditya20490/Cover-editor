package com.covereditor.app;

import android.graphics.Bitmap;
import android.graphics.BlurMaskFilter;
import android.graphics.Canvas;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.ColorSpace;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;

import java.io.File;
import java.util.ArrayList;

/** The project: canvas size, layers, and the one drawing routine used by both screen and export. */
final class Doc {

    /** A decoded picture. Its pixels are never modified; removing a watermark makes a new Img. */
    static final class Img {
        final Bitmap bmp;
        final int orientation;      // EXIF orientation 1..8
        File source;                // untouched copy of the imported file
        String mime = "image/png";
        private final ArrayList<Bitmap> mips = new ArrayList<>();

        Img(Bitmap bmp, int orientation) {
            this.bmp = bmp;
            this.orientation = orientation;
        }

        int width() { return orientation >= 5 ? bmp.getHeight() : bmp.getWidth(); }
        int height() { return orientation >= 5 ? bmp.getWidth() : bmp.getHeight(); }

        /** Maps the stored pixels to the upright picture. */
        Matrix upright() {
            float w = bmp.getWidth(), h = bmp.getHeight();
            float[] v;
            switch (orientation) {
                case 2: v = new float[]{-1, 0, w, 0, 1, 0, 0, 0, 1}; break;
                case 3: v = new float[]{-1, 0, w, 0, -1, h, 0, 0, 1}; break;
                case 4: v = new float[]{1, 0, 0, 0, -1, h, 0, 0, 1}; break;
                case 5: v = new float[]{0, 1, 0, 1, 0, 0, 0, 0, 1}; break;
                case 6: v = new float[]{0, -1, h, 1, 0, 0, 0, 0, 1}; break;
                case 7: v = new float[]{0, -1, h, -1, 0, w, 0, 0, 1}; break;
                case 8: v = new float[]{0, 1, 0, -1, 0, w, 0, 0, 1}; break;
                default: v = new float[]{1, 0, 0, 0, 1, 0, 0, 0, 1};
            }
            Matrix m = new Matrix();
            m.setValues(v);
            return m;
        }

        /** Half-size steps, used only when a picture is drawn much smaller, to avoid jagged edges. */
        synchronized Bitmap level(float scale) {
            Bitmap cur = bmp;
            int i = 0;
            while (scale < 0.5f && cur.getWidth() > 1 && cur.getHeight() > 1) {
                if (i == mips.size()) {
                    mips.add(Bitmap.createScaledBitmap(cur,
                            Math.max(1, cur.getWidth() / 2), Math.max(1, cur.getHeight() / 2), true));
                }
                cur = mips.get(i++);
                scale *= 2;
            }
            return cur;
        }
    }

    static final class Stroke {
        final ArrayList<float[]> pts = new ArrayList<>();
        int color;
        float size;
        boolean erase;
        float soft;                 // 0 = hard edge, 1 = softest

        Stroke copy() {
            Stroke s = new Stroke();
            for (float[] p : pts) s.pts.add(new float[]{p[0], p[1]});
            s.color = color;
            s.size = size;
            s.erase = erase;
            s.soft = soft;
            return s;
        }
    }

    static final int IMAGE = 0, TEXT = 1, DOODLE = 2;
    private static int nextId = 1;

    static final class Layer {
        int id = nextId++;
        int type;
        boolean base;
        float cx, cy, w, h, rot;
        boolean flipX, flipY;
        float alpha = 1;
        boolean hidden;

        // picture
        Img img;
        int brightness, contrast, saturation, warmth;   // -100..100, 0 = untouched
        int filter;                                     // 0 = none

        // text
        String text = "Your text";
        String font = "Montserrat";
        float size = 100;
        int color = 0xffffffff;
        int outlineColor = 0xff000000;
        float outline;              // fraction of the text size
        boolean shadow, bold, italic;
        int align = 1;              // 0 left, 1 centre, 2 right
        float spacing;              // em
        float lineHeight = 1.2f;
        float sx = 1, sy = 1;       // stretch

        // doodle
        ArrayList<Stroke> strokes = new ArrayList<>();

        Layer(int type) { this.type = type; }

        Layer copy() {
            Layer l = new Layer(type);
            l.id = id; l.base = base; l.cx = cx; l.cy = cy; l.w = w; l.h = h; l.rot = rot;
            l.flipX = flipX; l.flipY = flipY; l.alpha = alpha; l.img = img; l.hidden = hidden;
            l.brightness = brightness; l.contrast = contrast; l.saturation = saturation;
            l.warmth = warmth; l.filter = filter;
            l.text = text; l.font = font; l.size = size; l.color = color;
            l.outlineColor = outlineColor; l.outline = outline; l.shadow = shadow;
            l.bold = bold; l.italic = italic; l.align = align; l.spacing = spacing;
            l.lineHeight = lineHeight; l.sx = sx; l.sy = sy;
            l.strokes = new ArrayList<>(strokes);
            return l;
        }

        Layer duplicate() {
            Layer l = copy();
            l.id = nextId++;
            l.base = false;
            return l;
        }

        /** Can be picked up and moved on the canvas. */
        boolean movable() {
            return !hidden && !base && type != DOODLE;
        }

        boolean adjusted() {
            return brightness != 0 || contrast != 0 || saturation != 0 || warmth != 0 || filter != 0;
        }

        boolean contains(float x, float y) {
            double a = Math.toRadians(-rot);
            float dx = x - cx, dy = y - cy;
            double rx = dx * Math.cos(a) - dy * Math.sin(a);
            double ry = dx * Math.sin(a) + dy * Math.cos(a);
            return Math.abs(rx) <= w / 2 && Math.abs(ry) <= h / 2;
        }
    }

    int w, h;
    int background;                 // 0 = transparent
    ColorSpace colorSpace = ColorSpace.get(ColorSpace.Named.SRGB);
    ArrayList<Layer> layers = new ArrayList<>();

    Layer look = new Layer(IMAGE);  // Adjust settings for the whole picture

    Doc(int w, int h) {
        this.w = w;
        this.h = h;
    }

    Doc copy() {
        Doc d = new Doc(w, h);
        d.background = background;
        d.colorSpace = colorSpace;
        d.look = look.copy();
        for (Layer l : layers) d.layers.add(l.copy());
        return d;
    }

    Layer byId(int id) {
        for (Layer l : layers) if (l.id == id) return l;
        if (look.id == id) return look;
        return null;
    }

    /** True when the project is exactly the one imported file, so its original bytes can be saved. */
    boolean untouched() {
        if (layers.size() != 1 || look.adjusted() || layers.get(0).hidden) return false;
        Layer l = layers.get(0);
        return l.type == IMAGE && l.base && l.img.source != null && l.img.source.exists()
                && w == l.img.width() && h == l.img.height()
                && l.w == w && l.h == h && l.cx == w / 2f && l.cy == h / 2f
                && l.rot == 0 && !l.flipX && !l.flipY && l.alpha == 1 && !l.adjusted();
    }

    /** New canvas = the old area (x, y, nw, nh). Nothing is resampled. */
    void crop(int x, int y, int nw, int nh) {
        for (Layer l : layers) {
            l.cx -= x;
            l.cy -= y;
            mapStrokes(l, new float[]{1, 0, -x, 0, 1, -y, 0, 0, 1});
        }
        w = nw;
        h = nh;
    }

    void rotate90() {
        for (Layer l : layers) {
            float ox = l.cx;
            l.cx = h - l.cy;
            l.cy = ox;
            l.rot = normal(l.rot + 90);
            mapStrokes(l, new float[]{0, -1, h, 1, 0, 0, 0, 0, 1});
        }
        int t = w;
        w = h;
        h = t;
    }

    void flipHorizontal() {
        for (Layer l : layers) {
            l.cx = w - l.cx;
            l.rot = normal(-l.rot);
            l.flipX = !l.flipX;
            mapStrokes(l, new float[]{-1, 0, w, 0, 1, 0, 0, 0, 1});
        }
    }

    private static void mapStrokes(Layer l, float[] values) {
        if (l.type != DOODLE) return;
        Matrix m = new Matrix();
        m.setValues(values);
        ArrayList<Stroke> out = new ArrayList<>();
        for (Stroke s : l.strokes) {
            Stroke c = s.copy();
            for (float[] p : c.pts) m.mapPoints(p);
            out.add(c);
        }
        l.strokes = out;
    }

    static float normal(float deg) {
        deg = ((deg + 180) % 360 + 360) % 360 - 180;
        return Math.round(deg * 10) / 10f;
    }

    // ---------------------------------------------------------------- text

    static Paint textPaint(Layer l) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG | Paint.LINEAR_TEXT_FLAG);
        p.setTypeface(Fonts.get(l.font, l.bold, l.italic));
        p.setTextSize(l.size);
        p.setLetterSpacing(l.spacing);
        return p;
    }

    /** Text layers get their box from the text itself. */
    static void measure(Layer l) {
        Paint p = textPaint(l);
        float max = 0;
        String[] lines = l.text.split("\n", -1);
        for (String s : lines) max = Math.max(max, p.measureText(s));
        float pad = l.size * (0.15f + l.outline);
        l.w = Math.max(4, max + 2 * pad) * l.sx;
        l.h = Math.max(4, l.size * l.lineHeight * lines.length) * l.sy;
    }

    // ---------------------------------------------------------------- drawing

    /** view maps canvas pixels to the target. Export passes an identity matrix. */
    void render(Canvas c, Matrix view) {
        if (!look.adjusted()) {
            draw(c, view);
            return;
        }
        // all layers are drawn into one group, so the adjustment covers them together
        Paint p = new Paint();
        p.setColorFilter(new ColorMatrixColorFilter(colors(look)));
        c.saveLayer(null, p);
        draw(c, view);
        c.restore();
        if (look.brightness > 0) {
            p.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.SCREEN));
            p.setAlpha(Math.round(look.brightness * 2.55f));
            c.saveLayer(null, p);
            draw(c, view);
            c.restore();
        }
    }

    private void draw(Canvas c, Matrix view) {
        if (background != 0) {
            Paint bg = new Paint();
            bg.setColor(background);
            c.save();
            c.concat(view);
            c.drawRect(0, 0, w, h, bg);
            c.restore();
        }
        for (Layer l : layers) {
            if (l.hidden) continue;
            if (l.type == IMAGE) drawImage(c, view, l);
            else if (l.type == TEXT) drawText(c, view, l);
            else drawDoodle(c, view, l);
        }
    }

    private static boolean pixelExact(Matrix m) {
        float[] v = new float[9];
        m.getValues(v);
        boolean straight = near(Math.abs(v[0]), 1) && near(v[1], 0) && near(v[3], 0) && near(Math.abs(v[4]), 1);
        boolean turned = near(v[0], 0) && near(Math.abs(v[1]), 1) && near(Math.abs(v[3]), 1) && near(v[4], 0);
        return straight || turned;
    }

    private static boolean near(float a, float b) { return Math.abs(a - b) < 0.00001f; }

    private void drawImage(Canvas c, Matrix view, Layer l) {
        Img img = l.img;
        float ow = img.width(), oh = img.height();
        Matrix m = img.upright();
        m.postTranslate(-ow / 2, -oh / 2);
        m.postScale((l.flipX ? -1 : 1) * l.w / ow, (l.flipY ? -1 : 1) * l.h / oh);
        m.postRotate(l.rot);
        m.postTranslate(l.cx, l.cy);

        // At original size and a right angle, snap to whole pixels so every pixel is copied exactly.
        if (pixelExact(m)) {
            float[] v = new float[9];
            m.getValues(v);
            v[0] = Math.round(v[0]); v[1] = Math.round(v[1]); v[3] = Math.round(v[3]); v[4] = Math.round(v[4]);
            v[2] = Math.round(v[2]); v[5] = Math.round(v[5]);
            m.setValues(v);
        }
        m.postConcat(view);

        float scale = view.mapRadius(1) * Math.min(l.w / ow, l.h / oh);
        Bitmap b = img.level(scale);
        if (b != img.bmp) {
            m.preScale((float) img.bmp.getWidth() / b.getWidth(), (float) img.bmp.getHeight() / b.getHeight());
        }

        Paint p = new Paint();
        boolean exact = pixelExact(m);
        boolean pixelZoom = view.mapRadius(1) >= 4;     // show real pixels when zoomed far in
        p.setFilterBitmap(!exact && !pixelZoom);
        p.setAntiAlias(!exact);
        if (l.adjusted()) p.setColorFilter(new ColorMatrixColorFilter(colors(l)));
         // brighter: screen the picture over itself. Black and white stay put, the middle tones lift.
        boolean lift = l.brightness > 0;
        if (lift && l.alpha < 1) c.saveLayerAlpha(null, Math.round(l.alpha * 255));
        else p.setAlpha(Math.round(l.alpha * 255));
        c.drawBitmap(b, m, p);
        if (lift) {
            p.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.SCREEN));
            p.setAlpha(Math.round((l.alpha < 1 ? 1 : l.alpha) * l.brightness * 2.55f));
            c.drawBitmap(b, m, p);
            if (l.alpha < 1) c.restore();
        }
    }

    static ColorMatrix colors(Layer l) {
        ColorMatrix out = new ColorMatrix();
        if (l.filter == 1) {                    // black and white
            out.setSaturation(0);
        } else if (l.filter == 2) {             // sepia
            out.set(new float[]{.393f, .769f, .189f, 0, 0, .349f, .686f, .168f, 0, 0,
                    .272f, .534f, .131f, 0, 0, 0, 0, 0, 1, 0});
        } else if (l.filter == 3) {             // invert
            out.set(new float[]{-1, 0, 0, 0, 255, 0, -1, 0, 0, 255, 0, 0, -1, 0, 255, 0, 0, 0, 1, 0});
        } else if (l.filter == 4) {             // fade
            out.set(new float[]{.85f, 0, 0, 0, 30, 0, .85f, 0, 0, 30, 0, 0, .85f, 0, 34, 0, 0, 0, 1, 0});
        }
        ColorMatrix sat = new ColorMatrix();
        sat.setSaturation(1 + l.saturation / 100f);
        out.postConcat(sat);
        float k = 1 + l.contrast / 200f;   // gentle: 0.5x to 1.5x, never flat grey
        float t = 127.5f * (1 - k);
        float dim = 1 + Math.min(0, l.brightness) / 200f;     // darker: a gain, so black stays black
        float warm = l.warmth * 0.0015f;
        out.postConcat(new ColorMatrix(new float[]{k * dim * (1 + warm), 0, 0, 0, t, 0, k * dim, 0, 0, t,
                0, 0, k * dim * (1 - warm), 0, t, 0, 0, 0, 1, 0}));
        return out;
    }

    private void drawText(Canvas c, Matrix view, Layer l) {
        measure(l);
        c.save();
        c.concat(view);
        c.translate(l.cx, l.cy);
        c.rotate(l.rot);
        c.scale((l.flipX ? -1 : 1) * l.sx, (l.flipY ? -1 : 1) * l.sy);
        float nw = l.w / l.sx, nh = l.h / l.sy;
        if (l.alpha < 1) {
            float m = l.size;
            c.saveLayerAlpha(-nw / 2 - m, -nh / 2 - m, nw / 2 + m, nh / 2 + m, Math.round(l.alpha * 255));
        }

        Paint fill = textPaint(l);
        fill.setColor(l.color);
        Paint line = textPaint(l);
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeJoin(Paint.Join.ROUND);
        line.setStrokeWidth(l.outline * l.size * 2);
        line.setColor(l.outlineColor);
        if (l.shadow) {
            Paint first = l.outline > 0 ? line : fill;
            first.setShadowLayer(l.size * 0.08f, l.size * 0.04f, l.size * 0.04f, 0xb0000000);
        }

        String[] lines = l.text.split("\n", -1);
        float pad = l.size * (0.15f + l.outline);
        float step = l.size * l.lineHeight;
        for (int i = 0; i < lines.length; i++) {
            float width = fill.measureText(lines[i]);
            float x = l.align == 0 ? -nw / 2 + pad : l.align == 2 ? nw / 2 - pad - width : -width / 2;
            float y = -nh / 2 + step * (i + 0.5f) - (fill.ascent() + fill.descent()) / 2;
            if (l.outline > 0) c.drawText(lines[i], x, y, line);
            c.drawText(lines[i], x, y, fill);
        }
        if (l.alpha < 1) c.restore();
        c.restore();
    }

    private void drawDoodle(Canvas c, Matrix view, Layer l) {
        c.save();
        c.concat(view);
        // the eraser must only remove doodle paint, so the strokes get their own layer
        c.saveLayerAlpha(0, 0, w, h, Math.round(l.alpha * 255));
        for (Stroke s : l.strokes) {
            if (s.pts.isEmpty()) continue;
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setColor(s.color);
            if (s.erase) {
                p.setColor(0xff000000);
                p.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_OUT));
            }
            float width = s.size * (1 - s.soft / 2);        // the feather fills the rest
            if (s.soft > 0) p.setMaskFilter(new BlurMaskFilter(
                    Math.max(0.1f, s.size * s.soft / 4), BlurMaskFilter.Blur.NORMAL));
            float[] a = s.pts.get(0);
            if (s.pts.size() == 1) {
                c.drawCircle(a[0], a[1], width / 2, p);
                continue;
            }
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(width);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeJoin(Paint.Join.ROUND);
            Path path = new Path();
            path.moveTo(a[0], a[1]);
            for (int i = 1; i < s.pts.size(); i++) path.lineTo(s.pts.get(i)[0], s.pts.get(i)[1]);
            c.drawPath(path, p);
        }
        c.restore();
        c.restore();
    }
}
