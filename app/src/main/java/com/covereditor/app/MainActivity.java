package com.covereditor.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.ProgressDialog;
import android.content.ClipData;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.Matrix;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowInsets;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

public class MainActivity extends Activity implements EditorView.Listener {

    private static final int PICK_BASE = 1, PICK_OVERLAY = 2, PICK_FONT = 3;

    private EditorView editor;
    private LinearLayout home, workspace, panel, tools;
    private ScrollView panelScroll;
    private TextView status, undoButton, redoButton, resetButton;
    private String adjust = "brightness";   // the value the ruler changes
    private int cardScroll;
    private Ui.IntValue paint, showColour;     // paint is set while the colour panel is open
    private int paintFirst, paintNow, modeBefore;
    private boolean paintUndo, paintSaved;
    private String tool = "";           // open tool panel
    private String tab = "Move";        // tab for the selected layer
    private float stepPx = 5, stepDeg = 0.5f, stepStretch = 1;
    private String starNote = "";       // what the Remove ✦ panel says
    private EditText cropW, cropH;
    private boolean typingCrop, fillingCrop;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        Fonts.init(this);
        Store.clearImports(this);
        Store.removeOldModel(this);
        buildScreen();
        showHome(true);
    }

    // ================================================================ screens

    private int dp(float v) { return Ui.dp(this, v); }

    private void buildScreen() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        root.setOnApplyWindowInsetsListener((v, in) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                Insets i = in.getInsets(WindowInsets.Type.systemBars()
                        | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
                v.setPadding(i.left, i.top, i.right, i.bottom);
                return WindowInsets.CONSUMED;
            }
            v.setPadding(in.getSystemWindowInsetLeft(), in.getSystemWindowInsetTop(),
                    in.getSystemWindowInsetRight(), in.getSystemWindowInsetBottom());
            return in.consumeSystemWindowInsets();
        });

        // start screen
        home = Ui.column(this);
        home.setGravity(Gravity.CENTER);
        home.setPadding(dp(32), dp(32), dp(32), dp(32));
        TextView title = Ui.label(this, "Cover Editor", 28, Color.WHITE);
        title.setGravity(Gravity.CENTER);
        home.addView(title);
        TextView sub = Ui.label(this, "Full resolution. Lossless export.", 13, Ui.DIM);
        sub.setGravity(Gravity.CENTER);
        sub.setPadding(0, dp(6), 0, dp(32));
        home.addView(sub);
        home.addView(Ui.primary(this, "Open photo", v -> pick(PICK_BASE)),
                new LinearLayout.LayoutParams(Ui.MATCH, dp(52)));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(Ui.MATCH, dp(52));
        p.topMargin = dp(12);
        home.addView(Ui.button(this, "Blank canvas", false, v -> blankDialog()), p);

        // editor screen
        workspace = Ui.column(this);
        LinearLayout top = Ui.row(this);
        top.setPadding(dp(8), dp(6), dp(8), dp(6));
        TextView close = Ui.button(this, "✕", false, v -> leave());
        top.addView(close, new LinearLayout.LayoutParams(dp(44), dp(40)));
        status = Ui.label(this, "", 11, Ui.DIM);
        status.setGravity(Gravity.CENTER);
        top.addView(status, Ui.weight(1));
        top.addView(Ui.primary(this, "Export", v -> exportDialog()));
        workspace.addView(top);

        editor = new EditorView(this);
        editor.listener = this;
        workspace.addView(editor, new LinearLayout.LayoutParams(Ui.MATCH, 0, 1));

        LinearLayout info = Ui.row(this);
        info.setPadding(dp(6), 0, dp(6), 0);
        undoButton = icon("undo", v -> editor.undo());
        redoButton = icon("redo", v -> editor.redo());
        info.addView(undoButton);
        info.addView(redoButton);
        info.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
        resetButton = Ui.button(this, "Reset", false, null);
        info.addView(resetButton);
        info.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
        TextView compare = icon("compare", null);
        compare.setOnTouchListener((v, e) -> {
            int act = e.getActionMasked();
            if (act == MotionEvent.ACTION_DOWN) editor.compare(true);
            else if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) editor.compare(false);
            return true;
        });
        info.addView(compare);
        info.addView(small("Fit", v -> {
            editor.fit();
            onChanged();
        }));
        info.addView(small("100%", v -> editor.actualPixels()));
        workspace.addView(info);

        panel = Ui.column(this);
        panel.setPadding(dp(6), 0, dp(6), 0);
        panelScroll = new ScrollView(this) {
            @Override
            protected void onMeasure(int w, int h) {
                super.onMeasure(w, View.MeasureSpec.makeMeasureSpec(Ui.dp(getContext(), 250),
                        View.MeasureSpec.AT_MOST));
            }
        };
        panelScroll.addView(panel);
        workspace.addView(panelScroll, new LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP));

        tools = Ui.row(this);
        tools.setPadding(0, dp(4), 0, dp(6));
        HorizontalScrollView toolScroll = new HorizontalScrollView(this);
        toolScroll.setHorizontalScrollBarEnabled(false);
        toolScroll.addView(tools);
        workspace.addView(toolScroll);

        root.addView(home);
        root.addView(workspace);
        setContentView(root);
    }

    private TextView icon(String name, View.OnClickListener click) {
        TextView t = Ui.button(this, "", false, click);
        t.setBackgroundColor(Color.BLACK);
        t.setCompoundDrawables(null, new Ui.Icon(this, name, Color.WHITE), null, null);
        return t;
    }

    private TextView small(String text, View.OnClickListener click) {
        TextView t = Ui.label(this, text, 12, Color.WHITE);
        t.setPadding(dp(10), dp(8), dp(10), dp(8));
        t.setOnClickListener(click);
        return t;
    }

    private void showHome(boolean yes) {
        home.setVisibility(yes ? View.VISIBLE : View.GONE);
        workspace.setVisibility(yes ? View.GONE : View.VISIBLE);
    }

    private void buildTools() {
        tools.removeAllViews();
        String[][] list = {{"photo", "Photo"}, {"text", "Text"}, {"erase", "Remove ✦"}, {"adjust", "Adjust"}, {"crop", "Crop"}, {"split", "Split"},
                {"draw", "Draw"}, {"layers", "Layers"}, {"canvas", "Canvas"}};
        for (String[] item : list) {
            final String id = item[0];
            boolean on = id.equals(tool);
            TextView t = Ui.label(this, item[1], 10, on ? Ui.ACCENT : Ui.DIM);
            t.setGravity(Gravity.CENTER);
            t.setPadding(0, dp(6), 0, dp(4));
            t.setCompoundDrawablePadding(dp(3));
            t.setCompoundDrawables(null, new Ui.Icon(this, id, on ? Ui.ACCENT : Ui.DIM), null, null);
            t.setOnClickListener(v -> openTool(id));
            tools.addView(t, new LinearLayout.LayoutParams(dp(58), Ui.WRAP));
        }
    }

    private void openTool(String id) {
        dropColour();
        if (id.equals("photo")) {
            closeTool();
            pick(PICK_OVERLAY);
            return;
        }
        if (id.equals("text")) {
            addText();
            return;
        }
        if (id.equals("erase")) {
            if (tool.equals("erase")) closeTool();
            else removeWatermark();
            return;
        }
        if (id.equals(tool)) {
            closeTool();
            return;
        }
        tool = id;
        editor.mode = EditorView.MOVE;
        if (id.equals("crop")) {
            editor.select(-1);
            tool = id;
            editor.mode = EditorView.CROP;
            editor.cropRatio = 0;
            editor.resetCrop();
            editor.canvasResized();
        } else if (id.equals("split")) {
            editor.select(-1);
            tool = id;
            editor.mode = EditorView.SPLIT;
        } else if (id.equals("draw")) {
            editor.select(-1);
            tool = id;
            editor.mode = EditorView.DRAW;
            editor.erasing = false;
        }
        editor.refresh();
        buildPanel();
    }

    private void closeTool() {
        dropColour();
        tool = "";
        editor.mode = EditorView.MOVE;
        editor.refresh();
        buildPanel();
    }

    // ================================================================ panels

    private void buildPanel() {
        cropW = cropH = null;
        panel.removeAllViews();
        resetButton.setVisibility(View.INVISIBLE);
        buildTools();
        if (editor.doc == null) return;
        if (paint != null) {
            colourPanel();
            onChanged();
            return;
        }
        switch (tool) {
            case "crop": cropPanel(); break;
            case "split": splitPanel(); break;
            case "draw": drawPanel(); break;
            case "layers": layersPanel(); break;
            case "canvas": canvasPanel(); break;
            case "erase": starPanel(); break;
            case "adjust": adjustPanel(editor.doc.look); break;
            default:
                Doc.Layer l = editor.selection();
                if (l != null && l.movable()) layerPanel(l);
                break;
        }
        onChanged();
    }

    private void add(View v) { panel.addView(v); }

    private Doc.Layer adjustTarget() {
        Doc.Layer l = editor.selection();
        if (l != null && l.type == Doc.IMAGE) return l;
        for (Doc.Layer t : editor.doc.layers) if (t.type == Doc.IMAGE) return t;
        return null;
    }

    private TextView act(String text, boolean on, Runnable run) {
        return Ui.button(this, text, on, v -> run.run());
    }

    private TextView primary(String text, Runnable run) {
        return Ui.primary(this, text, v -> run.run());
    }

    /** Change the selected layer as one undoable step. */
    private void change(Doc.Layer layer, Runnable run) {
        editor.checkpoint();
        run.run();
        if (layer.type == Doc.TEXT) Doc.measure(layer);
        editor.refresh();
        buildPanel();
    }

    /** Live change while a slider or held button is active (checkpoint already taken). */
    private void live(int id, LayerEdit edit) {
        Doc.Layer l = editor.doc.byId(id);
        if (l == null) return;
        edit.apply(l);
        if (l.type == Doc.TEXT) Doc.measure(l);
        editor.refresh();
        onChanged();
    }

    private interface LayerEdit { void apply(Doc.Layer l); }

    private TextView hold(String text, int id, LayerEdit edit) {
        return Ui.repeat(this, text, () -> editor.checkpoint(), () -> live(id, edit));
    }

    private View slide(String name, int min, int max, int value, int id, IntLayerEdit edit) {
        return Ui.slider(this, name, min, max, value, () -> editor.checkpoint(),
                v -> live(id, l -> edit.apply(l, v)));
    }

    private interface IntLayerEdit { void apply(Doc.Layer l, int v); }

    private void layerPanel(Doc.Layer l) {
        String[] tabs = l.type == Doc.TEXT
                ? new String[]{"Text", "Font", "Style", "Spacing", "Stretch", "Move", "More"}
                : new String[]{"Move", "Adjust", "More"};
        boolean known = false;
        for (String s : tabs) known |= s.equals(tab);
        if (!known) tab = tabs[0];
        View[] head = new View[tabs.length];
        for (int i = 0; i < tabs.length; i++) {
            final String name = tabs[i];
            head[i] = act(name, name.equals(tab), () -> {
                tab = name;
                buildPanel();
            });
        }
        add(Ui.strip(this, head));
        switch (tab) {
            case "Text": textTab(l); break;
            case "Font": fontTab(l); break;
            case "Style": styleTab(l); break;
            case "Spacing": spacingTab(l); break;
            case "Stretch": stretchTab(l); break;
            case "Adjust": adjustPanel(l); break;
            case "More": moreTab(l); break;
            default: moveTab(l); break;
        }
    }

    private View steps(String name, float[] values, float current, String unit, StepSet set) {
        View[] v = new View[values.length + 1];
        v[0] = Ui.label(this, name, 11, Ui.DIM);
        for (int i = 0; i < values.length; i++) {
            final float x = values[i];
            String s = x == Math.round(x) ? String.valueOf(Math.round(x)) : String.valueOf(x);
            v[i + 1] = act(s + unit, x == current, () -> {
                set.set(x);
                buildPanel();
            });
        }
        return Ui.strip(this, v);
    }

    private interface StepSet { void set(float v); }

    private void moveTab(Doc.Layer l) {
        int id = l.id;
        add(Ui.bar(this,
                hold("◀", id, t -> t.cx -= stepPx), hold("▲", id, t -> t.cy -= stepPx),
                hold("▼", id, t -> t.cy += stepPx), hold("▶", id, t -> t.cx += stepPx)));
        add(Ui.bar(this,
                hold("−", id, t -> grow(t, -stepPx)), hold("+", id, t -> grow(t, stepPx)),
                hold("↺", id, t -> t.rot = Doc.normal(t.rot - stepDeg)),
                hold("↻", id, t -> t.rot = Doc.normal(t.rot + stepDeg))));
        add(steps("Move / size", new float[]{1, 2, 5, 10, 25, 100}, stepPx, "px", v -> stepPx = v));
        add(steps("Tilt", new float[]{0.1f, 0.5f, 1, 5, 15}, stepDeg, "°", v -> stepDeg = v));
    }

    private void grow(Doc.Layer l, float d) {
        float f = Math.max(1, l.w + d) / l.w;
        EditorView.scaleLayer(l, l.copy(), f);
    }

    private void textTab(Doc.Layer l) {
        final int id = l.id;
        EditText textBox = new EditText(this);
        textBox.setText(l.text);
        textBox.setTextColor(Color.WHITE);
        textBox.setHint("Type your text");
        textBox.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        textBox.setMaxLines(3);
        final boolean[] saved = {false};
        textBox.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }

            @Override
            public void afterTextChanged(Editable s) {
                if (!saved[0]) {
                    editor.checkpoint();
                    saved[0] = true;
                }
                live(id, t -> t.text = s.toString());
            }
        });
        add(textBox);
        add(Ui.bar(this,
                act("Bold", l.bold, () -> change(l, () -> l.bold = !l.bold)),
                act("Italic", l.italic, () -> change(l, () -> l.italic = !l.italic)),
                act("Left", l.align == 0, () -> change(l, () -> l.align = 0)),
                act("Centre", l.align == 1, () -> change(l, () -> l.align = 1)),
                act("Right", l.align == 2, () -> change(l, () -> l.align = 2))));
    }

    private void fontTab(Doc.Layer l) {
        add(Ui.bar(this,
                hold("− size", l.id, t -> t.size = Math.max(4, t.size - Math.max(1, t.size * 0.02f))),
                hold("+ size", l.id, t -> t.size += Math.max(1, t.size * 0.02f)),
                act("Import font", false, () -> pick(PICK_FONT))));
        List<String> names = Fonts.names();
        ScrollView scroll = new ScrollView(this);
        LinearLayout list = Ui.column(this);
        int selectedIndex = 0;
        for (int i = 0; i < names.size(); i++) {
            final String name = names.get(i);
            boolean on = name.equals(l.font);
            if (on) selectedIndex = i;
            TextView t = Ui.label(this, name + "   Abc नमस्ते", 18, on ? Ui.ACCENT : Ui.DIM);
            t.setTypeface(Fonts.get(name, false, false));
            t.setPadding(dp(12), dp(9), dp(12), dp(9));
            t.setOnClickListener(v -> {
                editor.checkpoint();
                live(l.id, x -> x.font = name);
                for (int k = 0; k < list.getChildCount(); k++) {
                    ((TextView) list.getChildAt(k)).setTextColor(Ui.DIM);
                }
                t.setTextColor(Ui.ACCENT);
            });
            list.addView(t);
        }
        scroll.addView(list);
        scroll.setOnTouchListener((v, e) -> {
            v.getParent().requestDisallowInterceptTouchEvent(true);
            return false;
        });
        panel.addView(scroll, new LinearLayout.LayoutParams(Ui.MATCH, dp(150)));
        final int index = selectedIndex;
        scroll.post(() -> {
            View v = list.getChildAt(index);
            if (v != null) scroll.scrollTo(0, Math.max(0, v.getTop() - dp(50)));
        });
    }

    /** Opens the colour panel. apply only sets the value; the one undo step is taken here. */
    private void color(int current, boolean undoable, Ui.IntValue apply) {
        paint = apply;
        paintNow = current;
        paintFirst = current | 0xff000000;
        paintUndo = undoable;
        paintSaved = false;
        modeBefore = editor.mode;
        buildPanel();
    }

    private void colourPanel() {
        boolean picking = editor.mode == EditorView.PICK;
        TextView drop = act("Pick", picking, () -> {
            editor.mode = picking ? modeBefore : EditorView.PICK;
            editor.refresh();
            buildPanel();
        });
        drop.setCompoundDrawables(new Ui.Icon(this, "pick", Color.WHITE), null, null, null);
        showColour = Ui.colorPanel(this, panel, drop, primary("Done", () -> {
            dropColour();
            editor.refresh();
            buildPanel();
        }), paintFirst, paintNow | 0xff000000, c -> {
            if (paint == null || c == paintNow) return;
            if (paintUndo && !paintSaved) {
                editor.checkpoint();
                paintSaved = true;
            }
            paintNow = c;
            paint.set(c);
            editor.refresh();
        });
    }

    private void dropColour() {
        if (paint == null) return;
        paint = null;
        if (editor.mode == EditorView.PICK) editor.mode = modeBefore;
    }

    /** Changes a text layer, found again by id because undo replaces the layer objects. */
    private void textColour(int current, int id, IntLayerEdit edit) {
        color(current, true, c -> {
            Doc.Layer t = editor.doc.byId(id);
            if (t == null) return;
            edit.apply(t, c);
            Doc.measure(t);
        });
    }

    private void styleTab(Doc.Layer l) {
        add(Ui.bar(this,
                act("Text colour", false, () -> textColour(l.color, l.id, (t, c) -> t.color = c)),
                act("Outline colour", false, () -> textColour(l.outlineColor, l.id, (t, c) -> {
                    t.outlineColor = c;
                    if (t.outline == 0) t.outline = 0.04f;
                })),
                act("Shadow", l.shadow, () -> change(l, () -> l.shadow = !l.shadow))));
        add(slide("Outline", 0, 100, Math.round(l.outline * 500), l.id, (t, v) -> t.outline = v / 500f));
        add(slide("Opacity", 0, 100, Math.round(l.alpha * 100), l.id, (t, v) -> t.alpha = v / 100f));
    }

    private void spacingTab(Doc.Layer l) {
        add(slide("Letters", -20, 200, Math.round(l.spacing * 100), l.id, (t, v) -> t.spacing = v / 100f));
        add(slide("Lines", 50, 300, Math.round(l.lineHeight * 100), l.id, (t, v) -> t.lineHeight = v / 100f));
        add(Ui.bar(this, act("Reset spacing", false, () -> change(l, () -> {
            l.spacing = 0;
            l.lineHeight = 1.2f;
        }))));
    }

    private void stretchTab(Doc.Layer l) {
        add(Ui.bar(this,
                hold("− width", l.id, t -> t.sx = Math.max(0.05f, t.sx / (1 + stepStretch / 100))),
                hold("+ width", l.id, t -> t.sx = Math.min(20, t.sx * (1 + stepStretch / 100)))));
        add(Ui.bar(this,
                hold("− height", l.id, t -> t.sy = Math.max(0.05f, t.sy / (1 + stepStretch / 100))),
                hold("+ height", l.id, t -> t.sy = Math.min(20, t.sy * (1 + stepStretch / 100)))));
        add(steps("Step", new float[]{0.5f, 1, 2, 5}, stepStretch, "%", v -> stepStretch = v));
        add(Ui.bar(this, act("Reset stretch", false, () -> change(l, () -> l.sx = l.sy = 1))));
    }

    private void moreTab(Doc.Layer l) {
        Doc d = editor.doc;
        add(Ui.bar(this,
                act("Bring forward", false, () -> reorder(l, 1)),
                act("Send back", false, () -> reorder(l, -1))));
        add(Ui.bar(this,
                act("Centre", false, () -> change(l, () -> {
                    l.cx = d.w / 2f;
                    l.cy = d.h / 2f;
                })),
                act("Fit canvas", false, () -> change(l, () ->
                        EditorView.scaleLayer(l, l.copy(), Math.min(d.w / l.w, d.h / l.h)))),
                act("Reset tilt", false, () -> change(l, () -> l.rot = 0))));
        add(Ui.bar(this,
                act("Flip ↔", false, () -> change(l, () -> l.flipX = !l.flipX)),
                act("Flip ↕", false, () -> change(l, () -> l.flipY = !l.flipY)),
                l.type == Doc.IMAGE
                        ? act("Original size", false, () -> change(l, () -> {
                            l.w = l.img.width();
                            l.h = l.img.height();
                        }))
                        : act("Reset stretch", false, () -> change(l, () -> l.sx = l.sy = 1))));
        add(Ui.bar(this,
                act("Duplicate", false, () -> {
                    editor.checkpoint();
                    Doc.Layer n = l.duplicate();
                    n.cx += Math.round(d.w * 0.03f);
                    n.cy += Math.round(d.h * 0.03f);
                    d.layers.add(n);
                    editor.select(n.id);
                }),
                act("Delete", false, () -> delete(l))));
    }

    private void reorder(Doc.Layer l, int dir) {
        ArrayList<Doc.Layer> list = editor.doc.layers;
        int i = list.indexOf(l), j = i + dir;
        if (j < 0 || j >= list.size() || list.get(j).base || l.base) return;
        editor.checkpoint();
        list.set(i, list.get(j));
        list.set(j, l);
        editor.refresh();
        buildPanel();
    }

    private void delete(Doc.Layer l) {
        editor.checkpoint();
        editor.doc.layers.remove(l);
        editor.select(-1);
    }

    private void adjustPanel(Doc.Layer l) {
        if (l == null) {
            add(Ui.label(this, "Add a photo first.", 13, Ui.DIM));
            return;
        }
        final int id = l.id;
        String[] keys = {"brightness", "contrast", "saturation", "warmth", "filters"};
        String[] names = {"Brightness", "Contrast", "Saturation", "Warmth", "Filters"};
        int[] values = {l.brightness, l.contrast, l.saturation, l.warmth, l.filter};
        View[] cards = new View[keys.length];
        TextView chosen = null;
        String chosenName = "";
        int at = 0;
        final HorizontalScrollView[] strip = new HorizontalScrollView[1];
        for (int i = 0; i < keys.length; i++) {
            final String key = keys[i];
            boolean on = key.equals(adjust);
            boolean changed = values[i] != 0;
            TextView card = act(names[i] + (changed ? " •" : ""), on, () -> {
                adjust = key;
                cardScroll = strip[0].getScrollX();
                buildPanel();
            });
            card.setTextSize(11);
            card.setMinWidth(dp(82));
            card.setMinHeight(dp(62));
            card.setCompoundDrawables(null, new Ui.Icon(this, key, Color.WHITE), null, null);
            cards[i] = card;
            if (on) {
                chosen = card;
                chosenName = names[i];
                at = i;
            }
        }
        if (adjust.equals("filters")) {
            String[] filters = {"Normal", "B&W", "Sepia", "Invert", "Fade"};
            View[] f = new View[filters.length];
            for (int i = 0; i < filters.length; i++) {
                final int k = i;
                f[i] = act(filters[i], l.filter == i, () -> change(l, () -> l.filter = k));
            }
            add(Ui.strip(this, f));
        } else {
            final int which = at;
            final TextView card = chosen;
            final String name = chosenName;
            add(new Ruler(this, -100, 100, values[which], () -> editor.checkpoint(), v -> {
                card.setText(name + (v != 0 ? " •" : ""));
                live(id, t -> {
                    if (which == 0) t.brightness = v;
                    else if (which == 1) t.contrast = v;
                    else if (which == 2) t.saturation = v;
                    else t.warmth = v;
                });
            }));
        }
        strip[0] = Ui.strip(this, cards);
        add(strip[0]);
        strip[0].post(() -> strip[0].scrollTo(cardScroll, 0));
        resetButton.setVisibility(View.VISIBLE);
        resetButton.setOnClickListener(v -> change(l, () -> {
            l.brightness = l.contrast = l.saturation = l.warmth = l.filter = 0;
        }));
    }

    private void cropPanel() {
        String[] names = {"Free", "1:1", "4:5", "3:4", "4:3", "16:9", "9:16", "Original"};
        float[] ratios = {0, 1, 0.8f, 0.75f, 4f / 3, 16f / 9, 9f / 16, (float) editor.doc.w / editor.doc.h};
        View[] v = new View[names.length];
        for (int i = 0; i < names.length; i++) {
            final float r = ratios[i];
            v[i] = act(names[i], editor.cropRatio == r, () -> {
                editor.cropRatio = r;
                editor.resetCrop();
                buildPanel();
            });
        }
        add(Ui.strip(this, v));

        cropW = pixelBox(Math.round(editor.crop.width()));
        cropH = pixelBox(Math.round(editor.crop.height()));
        LinearLayout sizes = Ui.row(this);
        sizes.addView(Ui.label(this, "Width", 12, Ui.DIM));
        sizes.addView(cropW, Ui.weight(1));
        sizes.addView(Ui.label(this, "  Height", 12, Ui.DIM));
        sizes.addView(cropH, Ui.weight(1));
        sizes.addView(Ui.label(this, "px", 12, Ui.DIM));
        add(sizes);

        add(Ui.bar(this,
                act("Cancel", false, this::closeTool),
                primary("Apply", () -> {
                    editor.applyCrop();
                    closeTool();
                })));
    }

    private EditText pixelBox(int value) {
        EditText box = new EditText(this);
        box.setInputType(InputType.TYPE_CLASS_NUMBER);
        box.setSingleLine(true);
        box.setTextSize(15);
        box.setTextColor(Color.WHITE);
        box.setGravity(Gravity.CENTER);
        box.setSelectAllOnFocus(true);
        box.setText(String.valueOf(value));
        box.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }

            @Override
            public void afterTextChanged(Editable s) {
                if (!fillingCrop) typedCrop();
            }
        });
        return box;
    }

    private static int number(EditText box, int otherwise) {
        try {
            int n = Integer.parseInt(box.getText().toString().trim());
            return n > 0 ? n : otherwise;
        } catch (NumberFormatException e) {
            return otherwise;       // empty or too long while typing
        }
    }

    /** The crop box follows the numbers as they are typed. Sizes above the picture stop at its edge. */
    private void typedCrop() {
        if (cropW == null || cropH == null) return;
        typingCrop = true;
        editor.setCropSize(number(cropW, Math.round(editor.crop.width())),
                number(cropH, Math.round(editor.crop.height())));
        typingCrop = false;
    }

    private void showCropSize() {
        if (cropW == null || cropH == null || typingCrop) return;
        fillingCrop = true;
        cropW.setText(String.valueOf(Math.round(editor.crop.width())));
        cropH.setText(String.valueOf(Math.round(editor.crop.height())));
        fillingCrop = false;
    }

    private void splitPanel() {
        final int parts = editor.splitCols * editor.splitRows;
        View[] counts = new View[5];
        counts[0] = Ui.label(this, "Parts", 11, Ui.DIM);
        int[][] first = {{2, 1}, {2, 2}, {4, 2}, {4, 4}};
        for (int i = 0; i < first.length; i++) {
            final int[] g = first[i];
            counts[i + 1] = act(String.valueOf(g[0] * g[1]), parts == g[0] * g[1], () -> setGrid(g[0], g[1]));
        }
        add(Ui.strip(this, counts));

        ArrayList<View> layouts = new ArrayList<>();
        layouts.add(Ui.label(this, "Across × down", 11, Ui.DIM));
        for (int cols = parts; cols >= 1; cols /= 2) {
            final int c = cols, r = parts / cols;
            layouts.add(act(c + " × " + r, editor.splitCols == c, () -> setGrid(c, r)));
        }
        add(Ui.strip(this, layouts.toArray(new View[0])));

        Doc d = editor.doc;
        boolean fits = d.w >= editor.splitCols && d.h >= editor.splitRows;
        String each = "Each part: " + range(d.w, editor.splitCols) + " × " + range(d.h, editor.splitRows) + " px";
        TextView info = Ui.label(this, fits ? each : "The picture is too small for this", 12, Ui.DIM);
        info.setGravity(Gravity.CENTER);
        add(info);

        add(Ui.bar(this,
                act("Close", false, this::closeTool),
                primary("Save all " + parts + " parts", () -> {
                    if (fits) saveParts();
                })));
    }

    private static String range(int length, int n) {
        return length % n == 0 ? String.valueOf(length / n) : (length / n) + "–" + (length / n + 1);
    }

    private void setGrid(int cols, int rows) {
        editor.splitCols = cols;
        editor.splitRows = rows;
        editor.refresh();
        buildPanel();
    }

    private void saveParts() {
        final Doc copy = editor.doc.copy();
        final int cols = editor.splitCols, rows = editor.splitRows;
        busy("Saving " + cols * rows + " parts at full resolution…", () -> {
            String folder = Store.split(this, copy, cols, rows);
            return () -> {
                editor.unsaved = false;
                toast("Saved " + cols * rows + " PNGs to Pictures/CoverEditor/" + folder);
            };
        });
    }

    /**
     * One tap: takes the Gemini star off the corners of the selected photo, or of the first one.
     * The panel then stays open, so that any other star can be tapped.
     */
    private void removeWatermark() {
        Doc.Layer target = adjustTarget();
        if (target == null) {
            toast("Add a photo first");
            return;
        }
        final int id = target.id;
        final Doc.Img before = target.img;
        tool = "erase";
        starNote = "Tap right on a star to remove it.";
        editor.aim();
        buildPanel();
        busy("Removing the watermark…", () -> {
            StarTool.Result r = StarTool.auto(before);
            return () -> {
                if (r == null) {
                    starNote = "No star found in the corners.\nTap right on the star. Pinch to zoom in first if it is small.";
                } else if (replacePhoto(id, before, r.img)) {
                    starNote = "Star removed from the " + r.where + " corner. Undo brings it back.\n"
                            + "Another star? Tap right on it.";
                }
                buildPanel();
            };
        });
    }

    @Override
    public void onTarget(float x, float y, float reach) {
        if (!tool.equals("erase")) return;
        Doc.Layer target = null;                        // the top photo under the finger
        for (int i = editor.doc.layers.size() - 1; target == null && i >= 0; i--) {
            Doc.Layer l = editor.doc.layers.get(i);
            if (!l.hidden && l.type == Doc.IMAGE && l.contains(x, y)) target = l;
        }
        if (target == null) {
            starNote = "That is outside the photo. Tap right on the star.";
            buildPanel();
            return;
        }
        final int id = target.id;
        final Doc.Img before = target.img;

        // from the canvas back to the photo's own pixels: the reverse of how Doc draws it
        Matrix m = new Matrix();
        m.setTranslate(-before.width() / 2f, -before.height() / 2f);
        m.postScale((target.flipX ? -1 : 1) * target.w / before.width(),
                (target.flipY ? -1 : 1) * target.h / before.height());
        m.postRotate(target.rot);
        m.postTranslate(target.cx, target.cy);
        Matrix back = new Matrix();
        if (!m.invert(back)) return;
        float[] p = {x, y};
        back.mapPoints(p);
        final int px = (int) p[0], py = (int) p[1];
        final int slack = Math.round(reach * before.width() / target.w);

        busy("Looking for a star there…", () -> {
            Doc.Img clean = StarTool.at(before, px, py, slack);
            return () -> {
                if (clean == null) {
                    starNote = "No star found there. Nothing changed.\nZoom in and tap the middle of the star.";
                } else if (replacePhoto(id, before, clean)) {
                    starNote = "Star removed. Undo brings it back.\nAnother star? Tap right on it.";
                }
                buildPanel();
            };
        });
    }

    /** Swaps in the cleaned picture as one undoable step, if the layer is still the same. */
    private boolean replacePhoto(int id, Doc.Img before, Doc.Img clean) {
        Doc.Layer l = editor.doc == null ? null : editor.doc.byId(id);
        if (l == null || l.img != before) return false;
        editor.checkpoint();
        l.img = clean;
        editor.refresh();
        return true;
    }

    private void starPanel() {
        TextView note = Ui.label(this, starNote, 13, Color.WHITE);
        note.setGravity(Gravity.CENTER);
        note.setPadding(dp(8), dp(8), dp(8), dp(8));
        add(note);
        add(Ui.bar(this, primary("Done", this::closeTool)));
    }

    private int brushMax() { return Math.max(100, Math.max(editor.doc.w, editor.doc.h) / 8); }

    private void drawPanel() {
        add(Ui.bar(this,
                act("Colour", false, () -> color(editor.brushColor, false, c -> {
                    editor.brushColor = c;
                    editor.erasing = false;
                })),
                act("Brush", !editor.erasing, () -> {
                    editor.erasing = false;
                    buildPanel();
                }),
                act("Eraser", editor.erasing, () -> {
                    editor.erasing = true;
                    buildPanel();
                }),
                primary("Done", this::closeTool)));
        add(Ui.slider(this, "Size", 1, brushMax(), Math.round(editor.brushSize), null,
                v -> editor.brushSize = v));
        add(Ui.slider(this, "Opacity", 1, 100, editor.brushAlpha, null, v -> editor.brushAlpha = v));
        add(Ui.slider(this, "Softness", 0, 100, editor.brushSoft, null, v -> editor.brushSoft = v));
    }

    private void layersPanel() {
        ArrayList<Doc.Layer> list = editor.doc.layers;
        Doc.Layer picked = editor.selection();
        if (picked != null) add(slide("Opacity", 0, 100, Math.round(picked.alpha * 100), picked.id,
                (t, v) -> t.alpha = v / 100f));
        for (int i = list.size() - 1; i >= 0; i--) {
            Doc.Layer l = list.get(i);
            String name = l.base ? "Base photo" : l.type == Doc.IMAGE ? "Photo " + l.img.width() + "×" + l.img.height()
                    : l.type == Doc.TEXT ? "Text: " + l.text.replace('\n', ' ')
                    : "Doodle";
            if (name.length() > 18) name = name.substring(0, 18) + "…";
            TextView open = act(name, l.id == editor.selected, () -> {
                if (l.id != editor.selected) {          // first tap selects, second tap edits
                    editor.select(l.id);
                } else if (l.movable()) {
                    tool = "";
                    buildPanel();
                }
            });
            LinearLayout r = Ui.row(this);
            ImageView small = new ImageView(this);
            small.setImageBitmap(thumb(l));
            small.setBackgroundColor(0xff222222);
            small.setAlpha(l.hidden ? 0.3f : 1f);
            r.addView(small, new LinearLayout.LayoutParams(dp(40), dp(40)));
            r.addView(open, Ui.weight(1));
            TextView eye = act("", false, () -> change(l, () -> l.hidden = !l.hidden));
            eye.setCompoundDrawables(null, new Ui.Icon(this, l.hidden ? "eyeoff" : "eye", Color.WHITE), null, null);
            r.addView(eye);
            if (!l.base) {
                r.addView(act("▲", false, () -> reorder(l, 1)));
                r.addView(act("▼", false, () -> reorder(l, -1)));
                r.addView(act("✕", false, () -> delete(l)));
            }
            r.setPadding(0, dp(2), 0, dp(2));
            add(r);
        }
        if (list.isEmpty()) add(Ui.label(this, "No layers yet.", 13, Ui.DIM));
    }

    /** One layer on its own, drawn small by the same code as the export. */
    private Bitmap thumb(Doc.Layer l) {
        int size = dp(40);
        Doc d = editor.doc, one = new Doc(d.w, d.h);
        Doc.Layer only = l.copy();
        only.hidden = false;
        only.alpha = 1;
        one.layers.add(only);
        float k = (float) size / Math.max(d.w, d.h);
        Matrix m = new Matrix();
        m.setScale(k, k);
        m.postTranslate((size - d.w * k) / 2, (size - d.h * k) / 2);
        Bitmap b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        one.render(new Canvas(b), m);
        return b;
    }

    private void canvasPanel() {
        add(Ui.bar(this,
                act("Rotate 90°", false, () -> {
                    editor.checkpoint();
                    editor.doc.rotate90();
                    editor.canvasResized();
                    onChanged();
                }),
                act("Mirror", false, () -> {
                    editor.checkpoint();
                    editor.doc.flipHorizontal();
                    editor.refresh();
                })));
        add(Ui.bar(this,
                act("Background colour", false,
                        () -> color(editor.doc.background, true, c -> editor.doc.background = c)),
                act("Transparent", editor.doc.background == 0, () -> {
                    editor.checkpoint();
                    editor.doc.background = 0;
                    editor.refresh();
                    buildPanel();
                })));
    }

    // ================================================================ actions

    @Override
    public void onSelection() {
        dropColour();
        if (tool.equals("crop") || tool.equals("draw")) {
            if (editor.mode == EditorView.MOVE) tool = "";
        } else {
            Doc.Layer l = editor.selection();
            if (l != null && l.movable() && (tool.equals("canvas")
                    || tool.equals("adjust"))) tool = "";
        }
        buildPanel();
    }

    @Override
    public void onChanged() {
        if (editor == null || editor.doc == null) return;
        undoButton.setAlpha(editor.canUndo() ? 1 : 0.3f);
        redoButton.setAlpha(editor.canRedo() ? 1 : 0.3f);
        String s = editor.doc.w + "×" + editor.doc.h + "px   view " + editor.zoomPercent() + "%";
        Doc.Layer l = editor.selection();
        if (editor.mode == EditorView.CROP) {
            s = "Crop " + Math.round(editor.crop.width()) + "×" + Math.round(editor.crop.height()) + "px";
        } else if (l != null && l.movable()) {
            s = Math.round(l.w) + "×" + Math.round(l.h) + "px   at " + Math.round(l.cx - l.w / 2) + ", "
                    + Math.round(l.cy - l.h / 2) + "   " + l.rot + "°";
        }
        status.setText(s);
        if (editor.mode == EditorView.CROP) showCropSize();
    }

    @Override
    public void onPicked(int color) {
        if (paint != null) showColour.set(color);
    }

    @Override
    public void onPickDone() {
        editor.mode = modeBefore;
        editor.refresh();
        buildPanel();
    }

    private void addText() {
        Doc d = editor.doc;
        editor.checkpoint();
        Doc.Layer l = new Doc.Layer(Doc.TEXT);
        l.size = Math.max(16, Math.min(d.w, d.h) / 10f);
        l.cx = d.w / 2f;
        l.cy = d.h / 2f;
        Doc.measure(l);
        l.color = readable(d, l);
        d.layers.add(l);
        tool = "";
        tab = "Text";
        editor.mode = EditorView.MOVE;
        editor.select(l.id);
    }

    /** Black on a light spot, white on a dark one. */
    private static int readable(Doc d, Doc.Layer l) {
        Bitmap b = Bitmap.createBitmap(16, 4, Bitmap.Config.ARGB_8888);
        Matrix m = new Matrix();
        m.setTranslate(l.w / 2 - l.cx, l.h / 2 - l.cy);
        m.postScale(16 / l.w, 4 / l.h);
        d.render(new Canvas(b), m);
        float sum = 0;
        for (int x = 0; x < 16; x++) {
            for (int y = 0; y < 4; y++) {
                int c = b.getPixel(x, y);
                sum += (0.299f * Color.red(c) + 0.587f * Color.green(c) + 0.114f * Color.blue(c))
                        * Color.alpha(c) / 255f;
            }
        }
        b.recycle();
        return sum / 64 > 140 ? 0xff000000 : 0xffffffff;
    }

    private Gallery gallery;

    private void pick(int request) {
        if (request == PICK_FONT) {
            browse(request);
            return;
        }
        if (gallery != null && gallery.isShowing()) return;
        gallery = new Gallery(this, request == PICK_OVERLAY, uris -> {
            ClipData clip = ClipData.newRawUri("", uris.get(0));
            for (int n = 1; n < uris.size(); n++) clip.addItem(new ClipData.Item(uris.get(n)));
            Intent data = new Intent();
            data.setClipData(clip);
            onActivityResult(request, RESULT_OK, data);
        }, () -> browse(request));
        gallery.show();
    }

    @Override
    public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        if (request == Gallery.REQUEST && gallery != null && gallery.isShowing()) gallery.load();
    }

    private void browse(int request) {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType(request == PICK_FONT ? "*/*" : "image/*");
        if (request == PICK_OVERLAY) i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        startActivityForResult(i, request);
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        if (result != RESULT_OK || data == null) return;
        ArrayList<Uri> uris = new ArrayList<>();
        ClipData clip = data.getClipData();
        if (clip != null) for (int i = 0; i < clip.getItemCount(); i++) uris.add(clip.getItemAt(i).getUri());
        else if (data.getData() != null) uris.add(data.getData());
        if (uris.isEmpty()) return;

        if (request == PICK_FONT) {
            try {
                String name = Store.importFont(this, uris.get(0));
                Doc.Layer l = editor.selection();
                if (l != null && l.type == Doc.TEXT) change(l, () -> l.font = name);
            } catch (Exception e) {
                toast(e.getMessage());
            }
            return;
        }

        busy("Opening at full resolution…", () -> {
            ArrayList<Doc.Img> images = new ArrayList<>();
            for (Uri u : uris) images.add(Store.load(this, u));
            return () -> {
                if (request == PICK_BASE) openBase(images.get(0));
                else for (Doc.Img img : images) addPhoto(img);
            };
        });
    }

    private void openBase(Doc.Img img) {
        Doc d = new Doc(img.width(), img.height());
        if (img.bmp.getColorSpace() != null) d.colorSpace = img.bmp.getColorSpace();
        Doc.Layer l = imageLayer(d, img);
        l.base = true;
        d.layers.add(l);
        start(d);
    }

    private static Doc.Layer imageLayer(Doc d, Doc.Img img) {
        Doc.Layer l = new Doc.Layer(Doc.IMAGE);
        l.img = img;
        l.w = img.width();
        l.h = img.height();
        l.cx = Math.round((d.w - l.w) / 2) + l.w / 2;
        l.cy = Math.round((d.h - l.h) / 2) + l.h / 2;
        return l;
    }

    private void addPhoto(Doc.Img img) {
        editor.checkpoint();
        Doc.Layer l = imageLayer(editor.doc, img);
        editor.doc.layers.add(l);
        tool = "";
        tab = "Move";
        editor.mode = EditorView.MOVE;
        editor.select(l.id);
    }

    private void start(Doc d) {
        tool = "";
        paint = null;
        editor.setDoc(d);
        showHome(false);
        buildPanel();
    }

    private void blankDialog() {
        String[] names = {"Square 3000 × 3000", "Square 1080 × 1080", "Wide 1920 × 1080",
                "Tall 1080 × 1920", "YouTube 1280 × 720", "Custom size"};
        int[][] sizes = {{3000, 3000}, {1080, 1080}, {1920, 1080}, {1080, 1920}, {1280, 720}};
        new AlertDialog.Builder(this).setTitle("Blank canvas").setItems(names, (dialog, i) -> {
            if (i < sizes.length) newBlank(sizes[i][0], sizes[i][1]);
            else customDialog();
        }).show();
    }

    private void customDialog() {
        LinearLayout box = Ui.row(this);
        box.setPadding(dp(20), dp(8), dp(20), 0);
        EditText w = new EditText(this), h = new EditText(this);
        w.setHint("Width");
        h.setHint("Height");
        w.setInputType(InputType.TYPE_CLASS_NUMBER);
        h.setInputType(InputType.TYPE_CLASS_NUMBER);
        box.addView(w, Ui.weight(1));
        box.addView(h, Ui.weight(1));
        new AlertDialog.Builder(this).setTitle("Size in pixels").setView(box)
                .setPositiveButton("Create", (d, i) -> {
                    try {
                        int a = Integer.parseInt(w.getText().toString());
                        int b = Integer.parseInt(h.getText().toString());
                        if (a < 1 || b < 1 || a > 12000 || b > 12000) toast("Use 1 to 12000 pixels");
                        else newBlank(a, b);
                    } catch (NumberFormatException e) {
                        toast("Type both numbers");
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void newBlank(int w, int h) {
        Doc d = new Doc(w, h);
        d.background = Color.WHITE;
        start(d);
    }

    private void exportDialog() {
        Doc d = editor.doc;
        ArrayList<String> options = new ArrayList<>();
        options.add("Save PNG (lossless), " + d.w + "×" + d.h);
        options.add("Save PNG and share");
        if (d.untouched()) options.add("Save the original file, byte for byte");
        new AlertDialog.Builder(this).setTitle("Export")
                .setItems(options.toArray(new String[0]), (dialog, i) -> export(i == 2, i == 1))
                .show();
    }

    private void export(boolean original, boolean share) {
        final Doc copy = editor.doc.copy();
        busy("Saving at full resolution…", () -> {
            Store.Saved s = Store.export(this, copy, original);
            return () -> {
                editor.unsaved = false;
                toast("Saved to Pictures/CoverEditor/" + s.name + "  ("
                        + String.format("%.1f", s.bytes / 1048576f) + " MB)");
                if (share) {
                    Intent send = new Intent(Intent.ACTION_SEND);
                    send.setType(s.mime);
                    send.putExtra(Intent.EXTRA_STREAM, s.uri);
                    send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    startActivity(Intent.createChooser(send, "Share (some apps compress; send as a file)"));
                }
            };
        });
    }

    private interface Job { Runnable run() throws Exception; }

    /** Heavy work off the screen thread; the returned step runs back on it. */
    private void busy(String message, Job job) {
        ProgressDialog wait = ProgressDialog.show(this, null, message, true, false);
        new Thread(() -> {
            Runnable next;
            try {
                next = job.run();
            } catch (OutOfMemoryError e) {
                next = () -> toast("Not enough memory for a picture this large");
            } catch (Exception e) {
                next = () -> toast("Failed: " + e.getMessage());
            }
            final Runnable done = next;
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                wait.dismiss();
                done.run();
            });
        }).start();
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }

    private void leave() {
        Runnable go = () -> {
            editor.setDoc(null);
            showHome(true);
        };
        if (!editor.unsaved) go.run();
        else new AlertDialog.Builder(this)
                .setTitle("Leave without saving?")
                .setMessage("Your changes since the last export will be lost.")
                .setPositiveButton("Leave", (d, i) -> go.run())
                .setNegativeButton("Stay", null)
                .show();
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        if (editor.doc == null) super.onBackPressed();
        else if (paint != null) {
            dropColour();
            editor.refresh();
            buildPanel();
        } else if (!tool.isEmpty()) closeTool();
        else if (editor.selected != -1) editor.select(-1);
        else leave();
    }
}
