package com.covereditor.app;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.ColorSpace;
import android.graphics.Matrix;
import android.graphics.RectF;
import android.media.ExifInterface;
import android.net.Uri;
import android.os.Environment;
import android.provider.MediaStore;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.Locale;

/** Reading and writing files. Imported pictures are never resized; exports are never lossy. */
final class Store {

    static final class Saved {
        Uri uri;
        String name, mime;
        long bytes;
    }

    static File importDir(Context c) {
        File d = new File(c.getCacheDir(), "imports");
        d.mkdirs();
        return d;
    }

    static void clearImports(Context c) {
        File[] old = importDir(c).listFiles();
        if (old != null) for (File f : old) f.delete();
    }

    private static void pipe(InputStream in, OutputStream out) throws IOException {
        byte[] buf = new byte[1 << 16];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
    }

    static Doc.Img load(Context c, Uri uri) throws IOException {
        File copy = File.createTempFile("img", ".bin", importDir(c));
        try (InputStream in = c.getContentResolver().openInputStream(uri);
             OutputStream out = new java.io.FileOutputStream(copy)) {
            if (in == null) throw new IOException("Cannot open the file");
            pipe(in, out);
        }
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inScaled = false;
        o.inPreferredConfig = Bitmap.Config.ARGB_8888;
        Bitmap b = BitmapFactory.decodeFile(copy.getPath(), o);
        if (b == null) throw new IOException("This file is not a picture the phone can read");

        int orientation = 1;
        try {
            orientation = new ExifInterface(copy.getPath()).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1);
        } catch (IOException ignored) {
            // no EXIF data
        }
        if (orientation < 1 || orientation > 8) orientation = 1;
        Doc.Img img = new Doc.Img(b, orientation);
        img.source = copy;
        img.mime = o.outMimeType == null ? "image/png" : o.outMimeType;
        return img;
    }

    /** Deletes the large AI model that older versions unpacked onto the phone. */
    static void removeOldModel(Context c) {
        File dir = new File(c.getFilesDir(), "models");
        File[] old = dir.listFiles();
        if (old != null) for (File f : old) f.delete();
        dir.delete();
    }

    /** A copy of the picture without the Gemini star, or null if the corner does not hold one. */
    static Doc.Img removeWatermark(Doc.Img img) throws IOException {
        int w = img.width(), h = img.height();
        int n = Watermark.size(w, h), margin = Watermark.margin(w, h);
        if (w < n + margin || h < n + margin) return null;

        // the box in the upright picture, moved to where those pixels are stored (EXIF rotation)
        Matrix toStored = new Matrix();
        img.upright().invert(toStored);
        RectF box = new RectF(w - margin - n, h - margin - n, w - margin, h - margin);
        toStored.mapRect(box);
        int left = Math.round(box.left), top = Math.round(box.top);

        // the star looks the same turned or mirrored, so the mask needs no rotating
        int[] px = new int[n * n];
        img.bmp.getPixels(px, 0, n, left, top, n, n);
        float[] mask = Watermark.mask(n);
        if (!Watermark.present(px, mask, n)) return null;
        Watermark.remove(px, mask);

        Bitmap.Config config = img.bmp.getConfig() == null ? Bitmap.Config.ARGB_8888 : img.bmp.getConfig();
        Bitmap out = img.bmp.copy(config, true);
        if (out == null) throw new IOException("Not enough memory for a picture this large");
        out.setPixels(px, 0, n, left, top, n, n);
        Doc.Img clean = new Doc.Img(out, img.orientation);
        clean.mime = img.mime;          // no source file: this can no longer be saved as the original
        return clean;
    }

    static String importFont(Context c, Uri uri) throws IOException {
        String name = "font.ttf";
        try (Cursor q = c.getContentResolver().query(uri, null, null, null, null)) {
            if (q != null && q.moveToFirst()) {
                int i = q.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (i >= 0) name = q.getString(i);
            }
        }
        String low = name.toLowerCase(Locale.US);
        if (!low.endsWith(".ttf") && !low.endsWith(".otf")) throw new IOException("Choose a .ttf or .otf file");
        File f = new File(Fonts.userDir(), name.replace('/', '_'));
        try (InputStream in = c.getContentResolver().openInputStream(uri);
             OutputStream out = new java.io.FileOutputStream(f)) {
            if (in == null) throw new IOException("Cannot open the file");
            pipe(in, out);
        }
        return f.getName().substring(0, f.getName().lastIndexOf('.'));
    }

    static Bitmap flatten(Doc d) {
        Bitmap out;
        try {
            out = Bitmap.createBitmap(d.w, d.h, Bitmap.Config.ARGB_8888, true, d.colorSpace);
        } catch (IllegalArgumentException e) {
            out = Bitmap.createBitmap(d.w, d.h, Bitmap.Config.ARGB_8888, true,
                    ColorSpace.get(ColorSpace.Named.SRGB));
        }
        d.render(new Canvas(out), new Matrix());
        return out;
    }

    private static String stamp() {
        return new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date());
    }

    /** Creates one file in the gallery. Writes either the bitmap as PNG or the original file's bytes. */
    private static Saved write(Context c, String folder, String name, String mime,
                               Bitmap picture, File original) throws IOException {
        Saved s = new Saved();
        s.name = name;
        s.mime = mime;

        ContentResolver r = c.getContentResolver();
        ContentValues v = new ContentValues();
        v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
        v.put(MediaStore.MediaColumns.MIME_TYPE, mime);
        v.put(MediaStore.MediaColumns.RELATIVE_PATH, folder);
        v.put(MediaStore.MediaColumns.IS_PENDING, 1);
        s.uri = r.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v);
        if (s.uri == null) throw new IOException("The phone refused to create the file");

        boolean ok = false;
        try (OutputStream out = r.openOutputStream(s.uri)) {
            if (out == null) throw new IOException("Cannot write the file");
            if (original != null) {
                try (InputStream in = new FileInputStream(original)) {
                    pipe(in, out);
                }
            } else if (!picture.compress(Bitmap.CompressFormat.PNG, 100, out)) {
                throw new IOException("Could not write the PNG");
            }
            ok = true;
        } finally {
            if (!ok) r.delete(s.uri, null, null);
        }

        ContentValues done = new ContentValues();
        done.put(MediaStore.MediaColumns.IS_PENDING, 0);
        r.update(s.uri, done, null, null);
        try (Cursor q = r.query(s.uri, new String[]{MediaStore.MediaColumns.SIZE}, null, null, null)) {
            if (q != null && q.moveToFirst()) s.bytes = q.getLong(0);
        }
        return s;
    }

    /** Saves to Pictures/CoverEditor. original = copy the imported file byte for byte. */
    static Saved export(Context c, Doc d, boolean original) throws IOException {
        String mime = original ? d.layers.get(0).img.mime : "image/png";
        String ext = mime.equals("image/jpeg") ? "jpg" : mime.substring(mime.indexOf('/') + 1);
        Bitmap flat = original ? null : flatten(d);
        try {
            return write(c, Environment.DIRECTORY_PICTURES + "/CoverEditor", "cover_" + stamp() + "." + ext,
                    mime, flat, original ? d.layers.get(0).img.source : null);
        } finally {
            if (flat != null) flat.recycle();
        }
    }

    /**
     * Cuts the picture into cols x rows PNG files, numbered left to right, top to bottom.
     * Every pixel lands in exactly one part. Returns the folder name.
     */
    static String split(Context c, Doc d, int cols, int rows) throws IOException {
        String folder = "split_" + stamp();
        String path = Environment.DIRECTORY_PICTURES + "/CoverEditor/" + folder;
        ArrayList<Uri> made = new ArrayList<>();
        Bitmap flat = flatten(d);
        boolean ok = false;
        try {
            for (int row = 0; row < rows; row++) {
                int top = (int) ((long) d.h * row / rows), bottom = (int) ((long) d.h * (row + 1) / rows);
                for (int col = 0; col < cols; col++) {
                    int left = (int) ((long) d.w * col / cols), right = (int) ((long) d.w * (col + 1) / cols);
                    Bitmap part = Bitmap.createBitmap(flat, left, top, right - left, bottom - top);
                    String name = String.format(Locale.US, "part_%02d.png", row * cols + col + 1);
                    made.add(write(c, path, name, "image/png", part, null).uri);
                    part.recycle();
                }
            }
            ok = true;
        } finally {
            flat.recycle();
            if (!ok) for (Uri u : made) c.getContentResolver().delete(u, null, null);
        }
        return folder;
    }
}
