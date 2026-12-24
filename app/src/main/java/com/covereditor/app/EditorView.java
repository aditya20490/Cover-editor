package com.covereditor.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.View;

import java.util.ArrayDeque;
import java.util.ArrayList;

/** The canvas on screen: zoom, selection handles, dragging, crop box, drawing and eyedropper. */
final class EditorView extends View {

    static final int MOVE = 0, CROP = 1, DRAW = 2, PICK = 3, SPLIT = 4, TARGET = 5;

    interface Listener {
        void onSelection();
        void onChanged();
        void onPicked(int color);
        void onPickDone();
        /** A tap in TARGET mode, in canvas pixels; reach is how far a fingertip may be off. */
        void onTarget(float x, float y, float reach);
    }

    Doc doc;
    Listener listener;
    int mode = MOVE;
    int selected = -1;
    boolean unsaved;            // changed since the last export

    // brush
    int brushColor = 0xffff3b30;
    float brushSize = 12;
    int brushAlpha = 100;
    boolean erasing;
    int brushSoft;              // 0..100

    // crop box in canvas pixels
    final RectF crop = new RectF();
    float cropRatio;

    // split grid
    int splitCols = 2, splitRows = 2;

    // last tapped spot in TARGET mode, in canvas pixels
    private float markX, markY;
    private boolean marked;

    private final ArrayDeque<Doc> undo = new ArrayDeque<>();
    private final ArrayDeque<Doc> redo = new ArrayDeque<>();

    private float scale = 1, tx, ty;
    private Bitmap buffer;
    private boolean dirty = true, needFit = true, comparing;
    private final float dp;
    private final Paint ui = new Paint(Paint.ANTI_ALIAS_FLAG);

    // gesture state
    private static final int NONE = 0, DRAG = 1, SIZE = 2, TURN = 3, PAN = 4, PINCH_VIEW = 5,
            PINCH_LAYER = 6, STROKE = 7, CROP_MOVE = 8, CROP_SIZE = 9, SAMPLE = 10;
    private int gesture = NONE;
    private float downX, downY, lastX, lastY, startDist, startAngle;
    private boolean moved;
    private Doc before;
    private Doc.Layer start;
    private Doc.Stroke stroke;
    private float anchorX, anchorY;
    private final RectF cropStart = new RectF();
    private int corner;

    EditorView(Context c) {
        super(c);
        dp = c.getResources().getDisplayMetrics().density;
    }

    // ---------------------------------------------------------------- project

    void setDoc(Doc d) {
        doc = d;
        selected = -1;
        mode = MOVE;
        marked = false;
        unsaved = false;
        undo.clear();
        redo.clear();
        needFit = true;
        refresh();
    }

    void compare(boolean on) {
        comparing = on;
        refresh();
    }

    void refresh() {
        dirty = true;
        invalidate();
    }

    Doc.Layer selection() { return doc == null ? null : doc.byId(selected); }

    /** Every tap now points at a star; dragging still pans and two fingers still zoom. */
    void aim() {
        mode = TARGET;
        marked = false;
        refresh();
    }

    void select(int id) {
        selected = id;
        refresh();
        if (listener != null) listener.onSelection();
    }

    private void push(Doc snapshot) {
        undo.push(snapshot);
        if (undo.size() > 60) undo.removeLast();
        redo.clear();
        unsaved = true;
    }

    /** Call before changing the project so the change can be undone. */
    void checkpoint() {
        if (doc != null) push(doc.copy());
        if (listener != null) listener.onChanged();
    }

    boolean canUndo() { return !undo.isEmpty(); }
    boolean canRedo() { return !redo.isEmpty(); }

    void undo() { step(undo, redo); }
    void redo() { step(redo, undo); }

    private void step(ArrayDeque<Doc> from, ArrayDeque<Doc> to) {
        if (from.isEmpty()) return;
        Doc next = from.pop();
        to.push(doc.copy());
        unsaved = true;
        boolean resized = next.w != doc.w || next.h != doc.h;
        doc = next;
        if (doc.byId(selected) == null) selected = -1;
        if (resized) {
            needFit = true;
        }
        if (mode == CROP) resetCrop();
        marked = false;
        refresh();
        if (listener != null) listener.onSelection();
    }

    // ---------------------------------------------------------------- view

    void fit() {
        if (doc == null || getWidth() == 0) return;
        float pad = 36 * dp;
        scale = Math.max(0.001f, Math.min((getWidth() - pad) / doc.w, (getHeight() - pad) / doc.h));
        tx = (getWidth() - doc.w * scale) / 2;
        ty = (getHeight() - doc.h * scale) / 2;
        needFit = false;
        refresh();
    }

    /** One picture pixel = one screen pixel. */
    void actualPixels() { zoomAt(1 / scale, getWidth() / 2f, getHeight() / 2f); }

    int zoomPercent() { return Math.round(scale * 100); }

    private void zoomAt(float factor, float px, float py) {
        float next = Math.max(0.01f, Math.min(64, scale * factor));
        float f = next / scale;
        tx = px - (px - tx) * f;
        ty = py - (py - ty) * f;
        scale = next;
        refresh();
        if (listener != null) listener.onChanged();
    }

    private Matrix viewMatrix() {
        Matrix m = new Matrix();
        m.setScale(scale, scale);
        m.postTranslate(tx, ty);
        return m;
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        if (w > 0 && h > 0) {
            buffer = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            if (ow == 0 || oh == 0) needFit = true;
            else {
                tx += (w - ow) / 2f;
                ty += (h - oh) / 2f;
            }
            dirty = true;
        }
    }

    @Override
    protected void onDraw(Canvas c) {
        c.drawColor(0xff000000);
        if (doc == null || buffer == null) return;
        if (needFit) {
            fit();
            if (listener != null) post(listener::onChanged);
        }

        RectF page = new RectF(tx, ty, tx + doc.w * scale, ty + doc.h * scale);
        checker(c, page);

        if (dirty) {
            buffer.eraseColor(0);
            Canvas b = new Canvas(buffer);
            b.clipRect(page);
            Doc shown = doc;
            if (comparing) {                    // "before": the same project without adjustments
                shown = doc.copy();
                shown.look = new Doc.Layer(Doc.IMAGE);
                for (Doc.Layer l : shown.layers) {
                    if (l.type != Doc.IMAGE) continue;
                    l.brightness = l.contrast = l.saturation = l.warmth = l.filter = 0;
                }
            }
            shown.render(b, viewMatrix());
            dirty = false;
        }
        c.drawBitmap(buffer, 0, 0, null);

        if (mode == CROP) drawCrop(c);
        else if (mode == SPLIT) drawSplit(c);
        else if (mode == MOVE) drawSelection(c);
        else if (mode == TARGET && marked) drawMark(c);
    }

    private void drawMark(Canvas c) {
        float x = tx + markX * scale, y = ty + markY * scale;
        ui.setStyle(Paint.Style.STROKE);
        ui.setStrokeWidth(3 * dp);
        ui.setColor(0xaa000000);
        c.drawCircle(x, y, 14 * dp, ui);
        ui.setStrokeWidth(1.2f * dp);
        ui.setColor(0xffffffff);
        c.drawCircle(x, y, 14 * dp, ui);
    }

    private void checker(Canvas c, RectF page) {
        float s = 10 * dp;
        RectF vis = new RectF(page);
        if (!vis.intersect(0, 0, getWidth(), getHeight())) return;
        c.save();
        c.clipRect(vis);
        ui.setStyle(Paint.Style.FILL);
        ui.setColor(0xff141414);
        c.drawRect(vis, ui);
        ui.setColor(0xff222222);
        for (int i = (int) (vis.left / s); i * s < vis.right; i++) {
            for (int j = (int) (vis.top / s); j * s < vis.bottom; j++) {
                if (((i + j) & 1) == 0) c.drawRect(i * s, j * s, (i + 1) * s, (j + 1) * s, ui);
            }
        }
        c.restore();
    }

    /** Four corners then the tilt handle, in screen pixels. */
    private float[] handles(Doc.Layer l) {
        float w = l.w / 2, h = l.h / 2, stem = 34 * dp / scale;
        float[] p = {-w, -h, w, -h, w, h, -w, h, 0, -h - stem, 0, -h};
        Matrix m = new Matrix();
        m.setRotate(l.rot);
        m.postTranslate(l.cx, l.cy);
        m.postConcat(viewMatrix());
        m.mapPoints(p);
        return p;
    }

    private void drawSelection(Canvas c) {
        Doc.Layer l = selection();
        if (l == null || !l.movable()) return;
        float[] p = handles(l);
        ui.setStyle(Paint.Style.STROKE);
        ui.setStrokeWidth(1.5f * dp);
        ui.setColor(0xffffffff);
        for (int i = 0; i < 4; i++) {
            int a = i * 2, b = (i + 1) % 4 * 2;
            c.drawLine(p[a], p[a + 1], p[b], p[b + 1], ui);
        }
        c.drawLine(p[10], p[11], p[8], p[9], ui);
        ui.setStyle(Paint.Style.FILL);
        ui.setColor(0xffffffff);
        for (int i = 0; i < 5; i++) c.drawCircle(p[i * 2], p[i * 2 + 1], 3 * dp, ui);
    }

    private void drawSplit(Canvas c) {
        float right = tx + doc.w * scale, bottom = ty + doc.h * scale;
        ui.setStyle(Paint.Style.STROKE);
        for (int pass = 0; pass < 2; pass++) {          // dark edge under a white line
            ui.setStrokeWidth((pass == 0 ? 3 : 1.2f) * dp);
            ui.setColor(pass == 0 ? 0xaa000000 : 0xffffffff);
            for (int i = 1; i < splitCols; i++) {
                float x = tx + (int) ((long) doc.w * i / splitCols) * scale;
                c.drawLine(x, ty, x, bottom, ui);
            }
            for (int i = 1; i < splitRows; i++) {
                float y = ty + (int) ((long) doc.h * i / splitRows) * scale;
                c.drawLine(tx, y, right, y, ui);
            }
        }
    }

    private RectF cropOnScreen() {
        return new RectF(tx + crop.left * scale, ty + crop.top * scale,
                tx + crop.right * scale, ty + crop.bottom * scale);
    }

    private void drawCrop(Canvas c) {
        RectF r = cropOnScreen();
        ui.setStyle(Paint.Style.FILL);
        ui.setColor(0x99000000);
        c.drawRect(0, 0, getWidth(), r.top, ui);
        c.drawRect(0, r.bottom, getWidth(), getHeight(), ui);
        c.drawRect(0, r.top, r.left, r.bottom, ui);
        c.drawRect(r.right, r.top, getWidth(), r.bottom, ui);
        ui.setStyle(Paint.Style.STROKE);
        ui.setStrokeWidth(dp);
        ui.setColor(0x80ffffff);
        for (int i = 1; i < 3; i++) {
            float x = r.left + r.width() * i / 3, y = r.top + r.height() * i / 3;
            c.drawLine(x, r.top, x, r.bottom, ui);
            c.drawLine(r.left, y, r.right, y, ui);
        }
        ui.setColor(0xffffffff);
        ui.setStrokeWidth(2 * dp);
        ui.setPathEffect(new DashPathEffect(new float[]{8 * dp, 4 * dp}, 0));
        c.drawRect(r, ui);
        ui.setPathEffect(null);
        ui.setStyle(Paint.Style.FILL);
        for (int i = 0; i < 4; i++) {
            c.drawCircle(i == 1 || i == 2 ? r.right : r.left, i >= 2 ? r.bottom : r.top, 10 * dp, ui);
        }
    }

    void resetCrop() {
        float w = doc.w, h = doc.h;
        if (cropRatio > 0) {
            if (w / h > cropRatio) w = Math.round(h * cropRatio);
            else h = Math.round(w / cropRatio);
        }
        float x = Math.round((doc.w - w) / 2), y = Math.round((doc.h - h) / 2);
        crop.set(x, y, x + w, y + h);
        refresh();
        if (listener != null) listener.onChanged();
    }

    /** Sets the crop box to an exact size in pixels, keeping it where it is as far as possible. */
    void setCropSize(int w, int h) {
        w = Math.max(1, Math.min(doc.w, w));
        h = Math.max(1, Math.min(doc.h, h));
        int x = Math.round((crop.left + crop.right - w) / 2);
        int y = Math.round((crop.top + crop.bottom - h) / 2);
        x = Math.max(0, Math.min(doc.w - w, x));
        y = Math.max(0, Math.min(doc.h - h, y));
        cropRatio = 0;
        crop.set(x, y, x + w, y + h);
        refresh();
        if (listener != null) listener.onChanged();
    }

    void applyCrop() {
        Rect r = new Rect(Math.round(crop.left), Math.round(crop.top),
                Math.round(crop.right), Math.round(crop.bottom));
        if (r.width() < 1 || r.height() < 1) return;
        checkpoint();
        doc.crop(r.left, r.top, r.width(), r.height());
        mode = MOVE;
        needFit = true;
        refresh();
    }

    /** Call after rotating or otherwise resizing the canvas. */
    void canvasResized() {
        needFit = true;
        refresh();
    }

    // ---------------------------------------------------------------- touch

    private float docX(float x) { return (x - tx) / scale; }
    private float docY(float y) { return (y - ty) / scale; }

    private boolean close(float x, float y, float px, float py) {
        return Math.hypot(x - px, y - py) < 26 * dp;
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (doc == null) return false;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                down(e.getX(), e.getY());
                break;
            case MotionEvent.ACTION_POINTER_DOWN:
                if (e.getPointerCount() == 2) pinchStart(e);
                break;
            case MotionEvent.ACTION_MOVE:
                if (gesture == PINCH_VIEW || gesture == PINCH_LAYER) {
                    if (e.getPointerCount() >= 2) pinch(e);
                } else {
                    move(e);
                }
                break;
            case MotionEvent.ACTION_POINTER_UP:
                gesture = NONE;
                break;
            case MotionEvent.ACTION_UP:
                up(e.getX(), e.getY());
                break;
            case MotionEvent.ACTION_CANCEL:
                gesture = NONE;
                break;
            default:
                break;
        }
        return true;
    }

    private void down(float x, float y) {
        downX = lastX = x;
        downY = lastY = y;
        moved = false;
        before = null;
        gesture = PAN;

        if (mode == PICK) {
            gesture = SAMPLE;
            sample(x, y);
        } else if (mode == DRAW) {
            before = doc.copy();
            Doc.Layer top = doc.layers.isEmpty() ? null : doc.layers.get(doc.layers.size() - 1);
            if (top == null || top.type != Doc.DOODLE || top.hidden) {
                top = new Doc.Layer(Doc.DOODLE);
                top.cx = doc.w / 2f;
                top.cy = doc.h / 2f;
                top.w = doc.w;
                top.h = doc.h;
                doc.layers.add(top);
            }
            stroke = new Doc.Stroke();
            stroke.color = (brushColor & 0xffffff) | (Math.round(brushAlpha * 2.55f) << 24);
            stroke.size = brushSize;
            stroke.erase = erasing;
            stroke.soft = brushSoft / 100f;
            stroke.pts.add(new float[]{docX(x), docY(y)});
            top.strokes.add(stroke);
            gesture = STROKE;
            refresh();
        } else if (mode == SPLIT || mode == TARGET) {
            gesture = PAN;
        } else if (mode == CROP) {
            RectF r = cropOnScreen();
            cropStart.set(crop);
            corner = -1;
            for (int i = 0; i < 4; i++) {
                if (close(x, y, i == 1 || i == 2 ? r.right : r.left, i >= 2 ? r.bottom : r.top)) corner = i;
            }
            if (corner >= 0) gesture = CROP_SIZE;
            else if (r.contains(x, y)) gesture = CROP_MOVE;
        } else {
            Doc.Layer l = selection();
            if (l != null && l.movable()) {
                float[] p = handles(l);
                if (close(x, y, p[8], p[9])) {
                    begin(l, TURN);
                    return;
                }
                for (int i = 0; i < 4; i++) {
                    if (close(x, y, p[i * 2], p[i * 2 + 1])) {
                        begin(l, SIZE);
                        int o = (i + 2) % 4;
                        anchorX = docX(p[o * 2]);
                        anchorY = docY(p[o * 2 + 1]);
                        startDist = (float) Math.hypot(docX(x) - anchorX, docY(y) - anchorY);
                        return;
                    }
                }
            }
            // keep dragging the selected layer even when another one lies above it
            Doc.Layer hit = l != null && l.movable() && l.contains(docX(x), docY(y)) ? l : null;
            for (int i = doc.layers.size() - 1; hit == null && i >= 0; i--) {
                Doc.Layer t = doc.layers.get(i);
                if (t.movable() && t.contains(docX(x), docY(y))) hit = t;
            }
            if (hit != null) {
                if (hit.id != selected) select(hit.id);
                begin(hit, DRAG);
            }
        }
    }

    private void begin(Doc.Layer l, int g) {
        gesture = g;
        before = doc.copy();
        start = l.copy();
    }

    private void commit() {
        if (before != null) {
            push(before);
            before = null;
        }
    }

    private void move(MotionEvent e) {
        float x = e.getX(), y = e.getY();
        float slop = (mode == TARGET ? 10 : 3) * dp;       // a tap may wobble a little
        if (!moved && Math.hypot(x - downX, y - downY) < slop && gesture != STROKE && gesture != SAMPLE) return;
        moved = true;
        float dx = (x - downX) / scale, dy = (y - downY) / scale;
        Doc.Layer l = selection();

        switch (gesture) {
            case SAMPLE:
                sample(x, y);
                return;
            case STROKE:
                for (int i = 0; i < e.getHistorySize(); i++) {
                    stroke.pts.add(new float[]{docX(e.getHistoricalX(i)), docY(e.getHistoricalY(i))});
                }
                stroke.pts.add(new float[]{docX(x), docY(y)});
                break;
            case DRAG:
                if (l == null) return;
                commit();
                l.cx = snap(start.cx + dx, l.w, doc.w);
                l.cy = snap(start.cy + dy, l.h, doc.h);
                break;
            case SIZE: {
                if (l == null || startDist < 1) return;
                commit();
                float f = (float) Math.hypot(docX(x) - anchorX, docY(y) - anchorY) / startDist;
                scaleLayer(l, start, f);
                f = l.type == Doc.TEXT ? l.size / start.size : l.w / start.w;
                l.cx = anchorX + (start.cx - anchorX) * f;
                l.cy = anchorY + (start.cy - anchorY) * f;
                break;
            }
            case TURN: {
                if (l == null) return;
                commit();
                float a = (float) Math.toDegrees(Math.atan2(docY(y) - l.cy, docX(x) - l.cx)) + 90;
                a = Doc.normal(a);
                for (int k = -180; k <= 180; k += 45) if (Math.abs(a - k) < 4) a = k;
                l.rot = Doc.normal(a);
                break;
            }
            case PAN:
                tx += x - lastX;
                ty += y - lastY;
                break;
            case CROP_MOVE: {
                float nx = Math.max(0, Math.min(doc.w - cropStart.width(), Math.round(cropStart.left + dx)));
                float ny = Math.max(0, Math.min(doc.h - cropStart.height(), Math.round(cropStart.top + dy)));
                crop.set(nx, ny, nx + cropStart.width(), ny + cropStart.height());
                break;
            }
            case CROP_SIZE:
                resizeCrop(docX(x), docY(y));
                break;
            default:
                return;
        }
        lastX = x;
        lastY = y;
        refresh();
        if (listener != null) listener.onChanged();
    }

    private void resizeCrop(float x, float y) {
        boolean left = corner == 0 || corner == 3, top = corner < 2;
        float ax = left ? cropStart.right : cropStart.left;
        float ay = top ? cropStart.bottom : cropStart.top;
        float maxW = left ? ax : doc.w - ax, maxH = top ? ay : doc.h - ay;
        float w = Math.max(1, Math.min(maxW, Math.abs(x - ax)));
        float h = Math.max(1, Math.min(maxH, Math.abs(y - ay)));
        if (cropRatio > 0) {
            if (w / h > cropRatio) w = h * cropRatio;
            else h = w / cropRatio;
        }
        w = Math.max(1, Math.round(w));
        h = Math.max(1, Math.round(h));
        crop.set(left ? ax - w : ax, top ? ay - h : ay, left ? ax : ax + w, top ? ay : ay + h);
    }

    /** Whole-pixel positions, with a gentle magnet at the canvas centre. */
    private float snap(float centre, float size, float page) {
        if (Math.abs(centre - page / 2) * scale < 6 * dp) centre = page / 2;
        return Math.round(centre - size / 2) + size / 2;
    }

    static void scaleLayer(Doc.Layer l, Doc.Layer from, float f) {
        if (l.type == Doc.TEXT) {
            l.size = Math.max(4, Math.min(20000, from.size * f));
            Doc.measure(l);
        } else {
            l.w = Math.max(1, Math.round(from.w * f));
            l.h = Math.max(1, Math.round(l.w * from.h / from.w));
        }
    }

    private void pinchStart(MotionEvent e) {
        if (gesture == STROKE && before != null) {      // second finger: it was a zoom, not a line
            doc = before;
            before = null;
            refresh();
        }
        float mx = (e.getX(0) + e.getX(1)) / 2, my = (e.getY(0) + e.getY(1)) / 2;
        startDist = (float) Math.hypot(e.getX(1) - e.getX(0), e.getY(1) - e.getY(0));
        startAngle = angle(e);
        lastX = mx;
        lastY = my;
        moved = true;
        Doc.Layer l = selection();
        if (mode == MOVE && l != null && l.movable() && l.contains(docX(mx), docY(my))) {
            begin(l, PINCH_LAYER);
        } else {
            gesture = PINCH_VIEW;
        }
    }

    private static float angle(MotionEvent e) {
        return (float) Math.toDegrees(Math.atan2(e.getY(1) - e.getY(0), e.getX(1) - e.getX(0)));
    }

    private void pinch(MotionEvent e) {
        float dist = (float) Math.hypot(e.getX(1) - e.getX(0), e.getY(1) - e.getY(0));
        float mx = (e.getX(0) + e.getX(1)) / 2, my = (e.getY(0) + e.getY(1)) / 2;
        if (startDist < 1) return;
        if (gesture == PINCH_VIEW) {
            tx += mx - lastX;
            ty += my - lastY;
            zoomAt(dist / startDist, mx, my);
            startDist = dist;
        } else {
            Doc.Layer l = selection();
            if (l == null) return;
            commit();
            scaleLayer(l, start, dist / startDist);
            float turn = Doc.normal(angle(e) - startAngle);
            l.rot = Doc.normal(start.rot + (Math.abs(turn) < 3 ? 0 : turn));
            refresh();
            if (listener != null) listener.onChanged();
        }
        lastX = mx;
        lastY = my;
    }

    private void up(float x, float y) {
        if (gesture == STROKE) commit();
        else if (gesture == PAN && !moved && mode == MOVE && selected != -1) select(-1);
        else if (gesture == PAN && !moved && mode == TARGET && listener != null) {
            markX = docX(downX);
            markY = docY(downY);
            marked = true;
            invalidate();
            listener.onTarget(markX, markY, 24 * dp / scale);
        }
        else if (gesture == SAMPLE && listener != null) listener.onPickDone();
        gesture = NONE;
        before = null;
        if (listener != null) listener.onChanged();
    }

    private void sample(float x, float y) {
        float px = (float) Math.floor(docX(x)), py = (float) Math.floor(docY(y));
        if (px < 0 || py < 0 || px >= doc.w || py >= doc.h) return;
        Bitmap one = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888);
        Matrix m = new Matrix();
        m.setTranslate(-px, -py);
        doc.render(new Canvas(one), m);
        int c = one.getPixel(0, 0);
        one.recycle();
        if ((c >>> 24) != 0 && listener != null) listener.onPicked(c | 0xff000000);
    }
}
