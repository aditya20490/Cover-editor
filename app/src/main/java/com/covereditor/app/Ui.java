package com.covereditor.app;

import android.content.Context;
import android.text.Editable;
import android.text.TextWatcher;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.content.res.ColorStateList;
import android.text.InputType;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

/** Small building blocks so the screens stay short and look alike. */
final class Ui {
    static final int ACCENT = 0xffffffff, CARD = 0xff232325, DIM = 0xff9a9a9a;
    static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT;
    static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;

    interface IntValue { void set(int v); }

    static int dp(Context c, float v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }

    static LinearLayout row(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    static LinearLayout column(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    static LinearLayout.LayoutParams weight(float w) {
        return new LinearLayout.LayoutParams(0, WRAP, w);
    }

    static TextView label(Context c, String text, int sp, int color) {
        TextView t = new TextView(c);
        t.setText(text);
        t.setTextSize(sp);
        t.setTextColor(color);
        return t;
    }

    private static Drawable round(Context c, int color) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(c, 20));
        return new RippleDrawable(ColorStateList.valueOf(0x40ffffff), g, null);
    }

    static TextView button(Context c, String text, boolean on, View.OnClickListener click) {
        TextView t = label(c, text, 13, Color.WHITE);
        t.setGravity(Gravity.CENTER);
        t.setMinHeight(dp(c, 40));
        t.setMinWidth(dp(c, 48));
        t.setPadding(dp(c, 12), dp(c, 6), dp(c, 12), dp(c, 6));
        Drawable back = round(c, CARD);
        if (on) ((GradientDrawable) ((RippleDrawable) back).getDrawable(0)).setStroke(dp(c, 2), ACCENT);
        t.setBackground(back);
        t.setOnClickListener(click);
        return t;
    }

    /** The light pill for the one confirming action. */
    static TextView primary(Context c, String text, View.OnClickListener click) {
        TextView t = button(c, text, false, click);
        t.setTextColor(Color.BLACK);
        t.setBackground(round(c, 0xffd0d0d0));
        return t;
    }

    /** A button that repeats while held down. first runs once per press, before the first step. */
    static TextView repeat(Context c, String text, final Runnable first, final Runnable step) {
        final TextView t = button(c, text, false, null);
        t.setTextSize(18);
        final Runnable loop = new Runnable() {
            @Override
            public void run() {
                step.run();
                t.postDelayed(this, 60);
            }
        };
        t.setOnTouchListener((v, e) -> {
            int a = e.getActionMasked();
            if (a == MotionEvent.ACTION_DOWN) {
                v.getParent().requestDisallowInterceptTouchEvent(true);
                v.setPressed(true);
                first.run();
                step.run();
                t.postDelayed(loop, 350);
            } else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
                v.setPressed(false);
                t.removeCallbacks(loop);
            }
            return true;
        });
        return t;
    }

    /** Buttons side by side, sharing the width. */
    static LinearLayout bar(Context c, View... views) {
        LinearLayout r = row(c);
        for (View v : views) {
            LinearLayout.LayoutParams p = weight(1);
            p.setMargins(dp(c, 3), dp(c, 3), dp(c, 3), dp(c, 3));
            r.addView(v, p);
        }
        return r;
    }

    /** Buttons in a sideways-scrolling strip. */
    static HorizontalScrollView strip(Context c, View... views) {
        LinearLayout r = row(c);
        for (View v : views) {
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(WRAP, WRAP);
            p.setMargins(dp(c, 3), dp(c, 3), dp(c, 3), dp(c, 3));
            r.addView(v, p);
        }
        HorizontalScrollView s = new HorizontalScrollView(c);
        s.setHorizontalScrollBarEnabled(false);
        s.addView(r);
        return s;
    }

    static LinearLayout slider(Context c, String name, final int min, int max, int value,
                               final Runnable first, final IntValue change) {
        LinearLayout r = row(c);
        r.setPadding(dp(c, 6), dp(c, 2), dp(c, 6), dp(c, 2));
        r.addView(label(c, name, 12, DIM), new LinearLayout.LayoutParams(dp(c, 80), WRAP));
        SeekBar bar = new SeekBar(c);
        bar.setMax(max - min);
        bar.setProgress(Math.max(0, Math.min(max - min, value - min)));
        r.addView(bar, new LinearLayout.LayoutParams(0, dp(c, 36), 1));
        final TextView num = label(c, String.valueOf(value), 12, Color.WHITE);
        num.setGravity(Gravity.END);
        r.addView(num, new LinearLayout.LayoutParams(dp(c, 44), WRAP));
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar s, int progress, boolean fromUser) {
                if (!fromUser) return;
                num.setText(String.valueOf(progress + min));
                change.set(progress + min);
            }

            @Override
            public void onStartTrackingTouch(SeekBar s) {
                if (first != null) first.run();
            }

            @Override
            public void onStopTrackingTouch(SeekBar s) { }
        });
        return r;
    }

    private static final int[] SWATCHES = {0xffffffff, 0xff000000, 0xffff3b30, 0xffff9500, 0xffffcc00,
            0xff34c759, 0xff00c7be, 0xff2f6bff, 0xffaf52de, 0xffff2d92, 0xff8e8e93, 0xff8b5a2b};

    /** Adds the colour controls to a panel. Returns a setter for the eyedropper. */
    static IntValue colorPanel(final Context c, LinearLayout box, TextView drop, TextView done,
                               int first, int current, final IntValue change) {
        final float[] hsv = new float[3];
        final boolean[] filling = {false};
        final View preview = new View(c);
        final EditText hex = new EditText(c);
        hex.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        hex.setGravity(Gravity.CENTER);
        hex.setSingleLine(true);
        hex.setTextColor(Color.WHITE);
        final SeekBar[] bars = new SeekBar[3];

        final IntValue show = col -> {
            filling[0] = true;
            Color.colorToHSV(col, hsv);
            bars[0].setProgress(Math.round(hsv[0]));
            bars[1].setProgress(Math.round(hsv[1] * 100));
            bars[2].setProgress(Math.round(hsv[2] * 100));
            preview.setBackgroundColor(col);
            hex.setText(String.format("#%06X", col & 0xffffff));
            filling[0] = false;
        };

        LinearLayout head = row(c);
        head.addView(preview, new LinearLayout.LayoutParams(dp(c, 36), dp(c, 36)));
        head.addView(hex, weight(1));
        head.addView(drop);
        head.addView(done);
        box.addView(head);

        LinearLayout dots = row(c);
        for (int i = 0; i <= SWATCHES.length; i++) {
            final int col = i == 0 ? first : SWATCHES[i - 1];
            View v = new View(c);
            GradientDrawable g = new GradientDrawable();
            g.setShape(GradientDrawable.OVAL);
            g.setColor(col);
            g.setStroke(dp(c, i == 0 ? 3 : 1), i == 0 ? ACCENT : 0xff555555);
            v.setBackground(g);
            v.setOnClickListener(x -> {
                show.set(col);
                change.set(col);
            });
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dp(c, 32), dp(c, 32));
            p.setMargins(dp(c, 4), dp(c, 6), dp(c, 4), dp(c, 6));
            dots.addView(v, p);
        }
        HorizontalScrollView s = new HorizontalScrollView(c);
        s.addView(dots);
        box.addView(s);

        String[] names = {"Hue", "Strength", "Light"};
        int[] max = {360, 100, 100};
        for (int i = 0; i < 3; i++) {
            final int k = i;
            LinearLayout line = slider(c, names[i], 0, max[i], 0, null, v -> {
                if (filling[0]) return;
                hsv[k] = k == 0 ? v : v / 100f;
                int col = Color.HSVToColor(hsv);
                filling[0] = true;
                preview.setBackgroundColor(col);
                hex.setText(String.format("#%06X", col & 0xffffff));
                filling[0] = false;
                change.set(col);
            });
            bars[i] = (SeekBar) line.getChildAt(1);
            line.removeViewAt(2);
            box.addView(line);
        }
        show.set(current);

        hex.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence t, int a, int b, int n) { }
            @Override public void onTextChanged(CharSequence t, int a, int b, int n) { }

            @Override
            public void afterTextChanged(Editable e) {
                String t = e.toString().replace("#", "").trim();
                if (filling[0] || !t.matches("[0-9a-fA-F]{6}")) return;
                int col = 0xff000000 | Integer.parseInt(t, 16);
                filling[0] = true;
                Color.colorToHSV(col, hsv);
                bars[0].setProgress(Math.round(hsv[0]));
                bars[1].setProgress(Math.round(hsv[1] * 100));
                bars[2].setProgress(Math.round(hsv[2] * 100));
                preview.setBackgroundColor(col);
                filling[0] = false;
                change.set(col);
            }
        });
        return col -> {
            show.set(col);
            change.set(col);
        };
    }

    /** Line icons drawn in code on a 24 x 24 grid. */
    static final class Icon extends Drawable {
        private final String name;
        private final int size;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

        Icon(Context c, String name, int color) {
            this.name = name;
            this.size = dp(c, 24);
            p.setColor(color);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(1.8f);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeJoin(Paint.Join.ROUND);
            setBounds(0, 0, size, size);
        }

        private static void line(Canvas c, Paint p, float... v) {
            Path path = new Path();
            path.moveTo(v[0], v[1]);
            for (int i = 2; i + 1 < v.length; i += 2) path.lineTo(v[i], v[i + 1]);
            c.drawPath(path, p);
        }

        @Override
        public void draw(Canvas c) {
            c.save();
            c.translate(getBounds().left, getBounds().top);
            c.scale(getBounds().width() / 24f, getBounds().height() / 24f);
            switch (name) {
                case "photo":
                    c.drawRoundRect(3, 4, 21, 20, 2, 2, p);
                    line(c, p, 4, 18, 9, 12, 13, 16, 16, 13, 20, 18);
                    c.drawCircle(15.5f, 8.5f, 1.5f, p);
                    break;
                case "text":
                    line(c, p, 5, 7, 5, 5, 19, 5, 19, 7);
                    line(c, p, 12, 5, 12, 19);
                    line(c, p, 9, 19, 15, 19);
                    break;
                case "adjust":
                    for (int i = 0; i < 3; i++) {
                        float y = 6 + i * 6, x = i == 1 ? 8 : 15;
                        line(c, p, 3, y, 21, y);
                        c.drawCircle(x, y, 2.2f, p);
                    }
                    break;
                case "crop":
                    line(c, p, 6, 2, 6, 18, 22, 18);
                    line(c, p, 2, 6, 18, 6, 18, 22);
                    break;
                case "draw":
                    line(c, p, 4, 20, 5, 15, 16, 4, 20, 8, 9, 19, 4, 20);
                    break;
                case "eye":
                case "eyeoff":
                    c.drawOval(2, 6, 22, 18, p);
                    c.drawCircle(12, 12, 3, p);
                    if (name.equals("eyeoff")) line(c, p, 4, 20, 20, 4);
                    break;
                case "pick":
                    line(c, p, 3, 21, 5, 19, 5, 16, 13, 8, 16, 11, 8, 19, 5, 19);
                    line(c, p, 11, 6, 18, 13);
                    c.drawCircle(17.5f, 6.5f, 2.8f, p);
                    break;
                case "layers":
                    line(c, p, 12, 3, 21, 8, 12, 13, 3, 8, 12, 3);
                    line(c, p, 3, 13, 12, 18, 21, 13);
                    break;
                case "erase":
                    line(c, p, 8, 20, 3, 15, 14, 4, 21, 11, 12, 20, 8, 20);
                    line(c, p, 8, 10, 15, 17);
                    line(c, p, 12, 20, 21, 20);
                    break;
                case "split":
                    c.drawRoundRect(3, 3, 21, 21, 2, 2, p);
                    line(c, p, 12, 3, 12, 21);
                    line(c, p, 3, 12, 21, 12);
                    break;
                case "canvas":
                    c.drawRoundRect(4, 9, 15, 20, 1, 1, p);
                    line(c, p, 9, 4, 17, 4, 20, 7, 20, 14);
                    line(c, p, 17, 12, 20, 15, 23, 12);
                    break;
                case "undo":
                    line(c, p, 9, 5, 4, 10, 9, 15);
                    line(c, p, 4, 10, 15, 10, 19, 12, 20, 16, 19, 19);
                    break;
                case "redo":
                    line(c, p, 15, 5, 20, 10, 15, 15);
                    line(c, p, 20, 10, 9, 10, 5, 12, 4, 16, 5, 19);
                    break;
                case "brightness":
                    c.drawCircle(12, 12, 4, p);
                    for (int i = 0; i < 8; i++) {
                        line(c, p, 12, 3, 12, 5);
                        c.rotate(45, 12, 12);
                    }
                    break;
                case "contrast":
                    c.drawCircle(12, 12, 9, p);
                    for (int x = 13; x <= 19; x += 2) line(c, p, x, 6, x, 18);
                    break;
                case "saturation":
                    line(c, p, 7, 11, 12, 3, 17, 11);
                    c.drawArc(6, 8, 18, 20, -20, 220, false, p);
                    break;
                case "warmth":
                    c.drawRoundRect(10, 3, 14, 16, 2, 2, p);
                    c.drawCircle(12, 17.5f, 3.5f, p);
                    break;
                case "opacity":
                    c.drawCircle(9, 12, 6, p);
                    c.drawCircle(15, 12, 6, p);
                    break;
                case "filters":
                    c.drawCircle(12, 8, 5, p);
                    c.drawCircle(8, 15, 5, p);
                    c.drawCircle(16, 15, 5, p);
                    break;
                case "compare":
                    c.drawRect(3, 5, 10, 19, p);
                    c.drawRect(14, 5, 21, 19, p);
                    line(c, p, 12, 2, 12, 22);
                    break;
                case "new":
                    line(c, p, 12, 5, 12, 19);
                    line(c, p, 5, 12, 19, 12);
                    break;
                default:
                    break;
            }
            c.restore();
        }

        @Override public void setAlpha(int alpha) { p.setAlpha(alpha); }
        @Override public void setColorFilter(ColorFilter f) { p.setColorFilter(f); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
        @Override public int getIntrinsicWidth() { return size; }
        @Override public int getIntrinsicHeight() { return size; }
    }
}
