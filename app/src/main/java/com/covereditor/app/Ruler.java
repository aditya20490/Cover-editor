package com.covereditor.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.MotionEvent;
import android.view.View;

/** One tick-mark slider: the marks slide under a fixed pointer, with the number above. */
final class Ruler extends View {
    private final int min, max;
    private final Runnable first;
    private final Ui.IntValue change;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float dp;
    private float value, lastX;
    private int shown;
    private boolean started;

    Ruler(Context c, int min, int max, int value, Runnable first, Ui.IntValue change) {
        super(c);
        this.min = min;
        this.max = max;
        this.value = shown = value;
        this.first = first;
        this.change = change;
        dp = c.getResources().getDisplayMetrics().density;
    }

    @Override
    protected void onMeasure(int w, int h) {
        setMeasuredDimension(MeasureSpec.getSize(w), Math.round(60 * dp));
    }

    @Override
    protected void onDraw(Canvas c) {
        float mid = getWidth() / 2f, gap = 6 * dp, half = mid * 0.8f;
        p.setTextAlign(Paint.Align.CENTER);
        p.setTextSize(15 * dp);
        p.setColor(0xffffffff);
        c.drawText(String.valueOf(shown), mid, 18 * dp, p);
        p.setStrokeWidth(dp);
        for (int i = min; i <= max; i += 2) {
            float off = (i - value) / 2 * gap;
            if (Math.abs(off) > half) continue;
            int alpha = Math.round(220 * (1 - Math.abs(off) / half)) + 20;
            p.setColor((alpha << 24) | (i % 20 == 0 ? 0xffffff : 0x999999));
            c.drawLine(mid + off, 32 * dp, mid + off, 46 * dp, p);
        }
        p.setColor(0xffffffff);
        p.setStrokeWidth(3 * dp);
        c.drawLine(mid, 26 * dp, mid, 52 * dp, p);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
            getParent().requestDisallowInterceptTouchEvent(true);
            started = false;
        } else if (e.getActionMasked() == MotionEvent.ACTION_MOVE) {
            value = Math.max(min, Math.min(max, value - (e.getX() - lastX) / (3 * dp)));
            int next = Math.round(value);
            if (next != shown) {
                if (!started) first.run();
                started = true;
                shown = next;
                change.set(next);
            }
            invalidate();
        }
        lastX = e.getX();
        return true;
    }
}
