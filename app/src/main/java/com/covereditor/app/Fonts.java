package com.covereditor.app;

import android.content.Context;
import android.graphics.Typeface;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Phone fonts, fonts packed into the app, and fonts the user imported. */
final class Fonts {
    private static Context app;
    private static final Map<String, Typeface> cache = new HashMap<>();
    private static final String[] SYSTEM = {"Sans-serif", "Serif", "Monospace", "Cursive"};

    static void init(Context c) { app = c.getApplicationContext(); }

    static File userDir() {
        File d = new File(app.getFilesDir(), "fonts");
        d.mkdirs();
        return d;
    }

    static List<String> names() {
        ArrayList<String> out = new ArrayList<>();
        File[] mine = userDir().listFiles();
        if (mine != null) for (File f : mine) out.add(strip(f.getName()));
        try {
            String[] packed = app.getAssets().list("fonts");
            if (packed != null) for (String s : packed) out.add(strip(s));
        } catch (IOException ignored) {
            // no packed fonts
        }
        Collections.sort(out);
        Collections.addAll(out, SYSTEM);
        return out;
    }

    private static String strip(String s) {
        int dot = s.lastIndexOf('.');
        return dot > 0 ? s.substring(0, dot) : s;
    }

    private static synchronized Typeface load(String name) {
        Typeface t = cache.get(name);
        if (t != null) return t;
        if (name.equals("Sans-serif")) t = Typeface.SANS_SERIF;
        else if (name.equals("Serif")) t = Typeface.SERIF;
        else if (name.equals("Monospace")) t = Typeface.MONOSPACE;
        else if (name.equals("Cursive")) t = Typeface.create("cursive", Typeface.NORMAL);
        else {
            try {
                File[] mine = userDir().listFiles();
                if (mine != null) {
                    for (File f : mine) if (strip(f.getName()).equals(name)) t = Typeface.createFromFile(f);
                }
                if (t == null) t = Typeface.createFromAsset(app.getAssets(), "fonts/" + name + ".ttf");
            } catch (RuntimeException e) {
                t = Typeface.SANS_SERIF;
            }
        }
        cache.put(name, t);
        return t;
    }

    static Typeface get(String name, boolean bold, boolean italic) {
        int style = (bold ? Typeface.BOLD : 0) | (italic ? Typeface.ITALIC : 0);
        return Typeface.create(load(name), style);
    }
}
