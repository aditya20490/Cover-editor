package com.covereditor.app;

import android.Manifest;
import android.app.Activity;
import android.app.Dialog;
import android.content.ContentUris;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.ImageDecoder;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.os.Build;
import android.provider.MediaStore;
import android.util.LruCache;
import android.util.Size;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AbsListView;
import android.widget.BaseAdapter;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** The in-app photo grid: newest first, with albums. */
final class Gallery extends Dialog {
    interface Picked { void done(ArrayList<Uri> uris); }
    static final int REQUEST = 40;

    private static final class Photo {
        long id;
        String album;
        Uri uri() {
            return ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id);
        }
    }

    private final Activity a;
    private final boolean multiple;
    private final ArrayList<Photo> all = new ArrayList<>(), shown = new ArrayList<>();
    private final LinkedHashSet<Uri> chosen = new LinkedHashSet<>();
    private final ExecutorService pool = Executors.newFixedThreadPool(3);
    private final LruCache<Long, Bitmap> cache =
            new LruCache<Long, Bitmap>((int) (Runtime.getRuntime().maxMemory() / 8)) {
                @Override protected int sizeOf(Long k, Bitmap b) { return b.getAllocationByteCount(); }
            };
    private final TextView album, access, files, add, message;
    private final BaseAdapter adapter;
    private final int cell;
    private String only;    // the album being shown, null for all

    Gallery(Activity a, boolean multiple, Picked picked, Runnable browse) {
        super(a, android.R.style.Theme_DeviceDefault_NoActionBar);
        this.a = a;
        this.multiple = multiple;
        cell = a.getResources().getDisplayMetrics().widthPixels / 3;

        LinearLayout root = new LinearLayout(getContext());
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.BLACK);
        root.setFitsSystemWindows(true);
        LinearLayout head = Ui.row(getContext());
        TextView close = button(head, "✕");
        album = button(head, "All photos ▾");
        album.setLayoutParams(Ui.weight(1));
        access = button(head, "Allow access");
        files = button(head, "Files");
        add = button(head, "Add");
        root.addView(head);

        message = new TextView(getContext());
        message.setGravity(Gravity.CENTER);
        message.setTextColor(Color.LTGRAY);
        int pad = Ui.dp(a, 16);
        message.setPadding(pad, pad, pad, pad);
        root.addView(message);

        GridView grid = new GridView(getContext());
        grid.setNumColumns(3);
        adapter = new BaseAdapter() {
            @Override public int getCount() { return shown.size(); }
            @Override public Object getItem(int i) { return shown.get(i); }
            @Override public long getItemId(int i) { return shown.get(i).id; }
            @Override public View getView(int i, View old, ViewGroup parent) { return cell(shown.get(i), old); }
        };
        grid.setAdapter(adapter);
        root.addView(grid, new LinearLayout.LayoutParams(-1, 0, 1));

        grid.setOnItemClickListener((g, v, i, id) -> {
            Uri u = shown.get(i).uri();
            if (!multiple) {
                chosen.add(u);
                dismiss();
                picked.done(new ArrayList<>(chosen));
                return;
            }
            if (!chosen.remove(u)) chosen.add(u);
            add.setText("Add " + chosen.size());
            add.setVisibility(chosen.isEmpty() ? View.GONE : View.VISIBLE);
            adapter.notifyDataSetChanged();
        });
        close.setOnClickListener(v -> dismiss());
        add.setOnClickListener(v -> {
            dismiss();
            picked.done(new ArrayList<>(chosen));
        });
        add.setVisibility(View.GONE);
        files.setOnClickListener(v -> {
            dismiss();
            browse.run();
        });
        access.setOnClickListener(v -> a.requestPermissions(permissions(), REQUEST));
        album.setOnClickListener(v -> albums());
        setOnDismissListener(d -> pool.shutdownNow());

        setContentView(root);
        getWindow().setBackgroundDrawable(new ColorDrawable(Color.BLACK));
        getWindow().setLayout(-1, -1);
        if (!granted(fullPermission()) && !partial()) a.requestPermissions(permissions(), REQUEST);
        load();
    }

    private TextView button(LinearLayout row, String text) {
        TextView t = Ui.button(getContext(), text, false, null);
        row.addView(t);
        return t;
    }

    private static String fullPermission() {
        return Build.VERSION.SDK_INT >= 33 ? Manifest.permission.READ_MEDIA_IMAGES
                : Manifest.permission.READ_EXTERNAL_STORAGE;
    }

    private static String[] permissions() {
        if (Build.VERSION.SDK_INT >= 34) return new String[]{fullPermission(),
                Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED};
        return new String[]{fullPermission()};
    }

    private boolean granted(String p) {
        return a.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED;
    }

    /** Android 14: only some photos were allowed. */
    private boolean partial() {
        return Build.VERSION.SDK_INT >= 34 && !granted(fullPermission())
                && granted(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED);
    }

    void load() {
        boolean full = granted(fullPermission()), some = partial();
        access.setVisibility(full ? View.GONE : View.VISIBLE);
        access.setText(some ? "Allow more" : "Allow access");
        files.setVisibility(full || some ? View.GONE : View.VISIBLE);
        if (!full && !some) {
            say("Allow photo access to see your pictures. If nothing happens, turn it on in your phone's Settings.");
            return;
        }
        say("Loading…");
        pool.execute(() -> {
            ArrayList<Photo> found = new ArrayList<>();
            String[] columns = {MediaStore.Images.Media._ID, MediaStore.Images.Media.BUCKET_DISPLAY_NAME};
            try (Cursor c = a.getContentResolver().query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                    columns, null, null, MediaStore.Images.Media.DATE_ADDED + " DESC")) {
                while (c != null && c.moveToNext()) {
                    Photo p = new Photo();
                    p.id = c.getLong(0);
                    p.album = c.getString(1) == null ? "Other" : c.getString(1);
                    found.add(p);
                }
            } catch (Exception e) {
                a.runOnUiThread(() -> say("Couldn't read your photos: " + e.getMessage()));
                return;
            }
            a.runOnUiThread(() -> {
                all.clear();
                all.addAll(found);
                show(only);
            });
        });
    }

    private void say(String text) {
        message.setText(text);
        message.setVisibility(text.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private void show(String name) {
        only = name;
        album.setText((name == null ? "All photos" : name) + " ▾");
        shown.clear();
        for (Photo p : all) if (name == null || name.equals(p.album)) shown.add(p);
        say(shown.isEmpty() ? "No photos found" : "");
        adapter.notifyDataSetChanged();
    }

    private void albums() {
        LinkedHashSet<String> names = new LinkedHashSet<>();
        for (Photo p : all) names.add(p.album);
        PopupMenu menu = new PopupMenu(getContext(), album);
        menu.getMenu().add(0, 0, 0, "All photos");
        for (String n : names) menu.getMenu().add(0, 1, 0, n);
        menu.setOnMenuItemClickListener(item -> {
            show(item.getItemId() == 0 ? null : item.getTitle().toString());
            return true;
        });
        menu.show();
    }

    private View cell(Photo p, View old) {
        ImageView v = old != null ? (ImageView) old : new ImageView(getContext());
        v.setLayoutParams(new AbsListView.LayoutParams(-1, cell));
        v.setScaleType(ImageView.ScaleType.CENTER_CROP);
        boolean on = chosen.contains(p.uri());
        int pad = Ui.dp(a, on ? 5 : 1);
        v.setPadding(pad, pad, pad, pad);
        v.setBackgroundColor(on ? Ui.ACCENT : Color.BLACK);
        v.setTag(p.id);
        Bitmap ready = cache.get(p.id);
        v.setImageBitmap(ready);
        if (ready == null) pool.execute(() -> {
            if (!Long.valueOf(p.id).equals(v.getTag())) return;     // scrolled away
            Bitmap b = thumbnail(p.uri());
            if (b == null) return;
            cache.put(p.id, b);
            a.runOnUiThread(() -> {
                if (Long.valueOf(p.id).equals(v.getTag())) v.setImageBitmap(b);
            });
        });
        return v;
    }

    private Bitmap thumbnail(Uri u) {
        try {
            return a.getContentResolver().loadThumbnail(u, new Size(cell, cell), null);
        } catch (Exception first) {
            // the phone has no thumbnail ready, so decode a small copy here
            try {
                return ImageDecoder.decodeBitmap(ImageDecoder.createSource(a.getContentResolver(), u),
                        (d, info, s) -> d.setTargetSampleSize(Math.max(1,
                                Math.min(info.getSize().getWidth(), info.getSize().getHeight()) / cell)));
            } catch (Exception e) {
                return null;
            }
        }
    }
}
