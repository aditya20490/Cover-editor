package com.covereditor.app;

import android.graphics.Bitmap;
import android.graphics.Matrix;
import android.graphics.RectF;

import java.io.IOException;

/** Star removal beyond the bottom-right corner: the other three corners, and wherever you tap. */
final class StarTool {

    static final class Result {
        final Doc.Img img;
        final String where;

        Result(Doc.Img img, String where) {
            this.img = img;
            this.where = where;
        }
    }

    /**
     * Bottom-right first, exactly as before. Only if that finds nothing, the other three corners, for
     * pictures that were turned or mirrored: the known star positions first, then any size.
     * Null if there is no star in any corner.
     */
    static Result auto(Doc.Img img) throws IOException {
        Doc.Img clean = Store.removeWatermark(img);
        if (clean != null) return new Result(clean, "bottom-right");

        int w = img.width(), h = img.height();
        int rw = Math.min(w, Watermark.REGION), rh = Math.min(h, Watermark.REGION);
        String[] names = {"bottom-left", "top-right", "top-left"};
        for (boolean anySize : new boolean[]{false, true}) {
            Area best = null;
            Watermark.Hit found = null;
            String where = null;
            for (int i = 0; i < names.length; i++) {
                boolean left = i != 1, top = i != 0;
                // mirrored while reading, so that this corner lies at the bottom right
                Area area = new Area(img, left ? 0 : w - rw, top ? 0 : h - rh, rw, rh, left, top);
                Watermark.Hit hit = anySize
                        ? Watermark.find(area.px, rw, rh, Math.max(w, h))
                        : Watermark.findKnown(area.px, rw, rh, Math.max(w, h));
                if (hit != null && (found == null || hit.score() > found.score())) {
                    best = area;
                    found = hit;
                    where = names[i];
                }
            }
            if (found != null) {
                clean = best.without(found);
                return clean == null ? null : new Result(clean, where);
            }
        }
        return null;
    }

    /** Removes the star at (x, y) of the upright picture. Null if there is none there. */
    static Doc.Img at(Doc.Img img, int x, int y, int reach) throws IOException {
        int w = img.width(), h = img.height();
        if (x < 0 || y < 0 || x >= w || y >= h) return null;
        reach = Math.max(12, Math.min(90, reach));
        int half = Watermark.tapWindow(reach);
        int left = Math.max(0, x - half), top = Math.max(0, y - half);
        int rw = Math.min(w, x + half) - left, rh = Math.min(h, y + half) - top;
        Area area = new Area(img, left, top, rw, rh, false, false);
        Watermark.Hit hit = Watermark.findAt(area.px, rw, rh, x - left, y - top, reach);
        return hit == null ? null : area.without(hit);
    }

    /** A rectangle of the upright picture, possibly mirrored, that remembers where it came from. */
    private static final class Area {
        final int[] px;
        private final Doc.Img img;
        private final int width, left, top, sw, sh;
        private final int[] stored, from;

        Area(Doc.Img img, int x, int y, int w, int h, boolean mirrorX, boolean mirrorY) {
            this.img = img;
            width = w;

            // the same rectangle where its pixels are stored (EXIF rotation)
            Matrix toStored = new Matrix();
            img.upright().invert(toStored);
            RectF box = new RectF(x, y, x + w, y + h);
            toStored.mapRect(box);
            left = Math.round(box.left);
            top = Math.round(box.top);
            sw = Math.round(box.width());
            sh = Math.round(box.height());
            stored = new int[sw * sh];
            img.bmp.getPixels(stored, 0, sw, left, top, sw, sh);

            float[] v = new float[9];
            toStored.getValues(v);
            px = new int[w * h];
            from = new int[w * h];
            for (int j = 0; j < h; j++) {
                for (int i = 0; i < w; i++) {
                    float ux = x + (mirrorX ? w - 1 - i : i) + 0.5f, uy = y + (mirrorY ? h - 1 - j : j) + 0.5f;
                    int sx = (int) Math.floor(v[0] * ux + v[1] * uy + v[2]) - left;
                    int sy = (int) Math.floor(v[3] * ux + v[4] * uy + v[5]) - top;
                    from[j * w + i] = sy * sw + sx;
                    px[j * w + i] = stored[sy * sw + sx];
                }
            }
        }

        /** A copy of the whole picture with this star taken out, or null if no pixel changes. */
        Doc.Img without(Watermark.Hit hit) throws IOException {
            Watermark.remove(px, width, hit);

            // the smallest rectangle that holds every changed pixel: nothing else is written back
            int x0 = sw, y0 = sh, x1 = -1, y1 = -1;
            for (int i = 0; i < px.length; i++) {
                int at = from[i];
                if (px[i] == stored[at]) continue;
                stored[at] = px[i];
                x0 = Math.min(x0, at % sw);
                x1 = Math.max(x1, at % sw);
                y0 = Math.min(y0, at / sw);
                y1 = Math.max(y1, at / sw);
            }
            if (x1 < 0) return null;

            Bitmap.Config config = img.bmp.getConfig() == null ? Bitmap.Config.ARGB_8888 : img.bmp.getConfig();
            Bitmap out = img.bmp.copy(config, true);
            if (out == null) throw new IOException("Not enough memory for a picture this large");
            out.setPixels(stored, y0 * sw + x0, sw, left + x0, top + y0, x1 - x0 + 1, y1 - y0 + 1);
            Doc.Img clean = new Doc.Img(out, img.orientation);
            clean.mime = img.mime;          // no source file: this can no longer be saved as the original
            return clean;
        }
    }
}
