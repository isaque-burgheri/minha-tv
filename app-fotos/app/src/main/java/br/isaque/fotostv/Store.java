package br.isaque.fotostv;

import android.Manifest;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.BitmapFactory;
import android.net.Uri;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * The photos this app put in the launcher's wallpapers folder. The launcher's provider cannot list files, so the
 * names are kept here, newest first. Only files in this list are ever read or deleted.
 *
 * One photo can be pinned. The launcher shows whatever is in its folder, so the others then wait in this app's own
 * files until they are unpinned. A new photo is pinned at once: the last one added is the wallpaper.
 */
final class Store {
    static final int[] LIMITS = {10, 20, 50};
    private static final int DEFAULT_LIMIT = 20;
    private static final long MIN_FREE = 200L * 1024 * 1024;
    private static final String BASE = "content://com.gathin.tvhome.theme/wallpapers/";

    /** Something changed that Home has not been restarted for yet. */
    static volatile boolean dirty;

    private final Context context;
    private final SharedPreferences prefs;

    Store(Context context) {
        this.context = context.getApplicationContext();
        prefs = this.context.getSharedPreferences("fotos", Context.MODE_PRIVATE);
    }

    boolean allowed() {
        return context.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS)
                == PackageManager.PERMISSION_GRANTED;
    }

    synchronized List<String> names() {
        String saved = prefs.getString("names", "");
        return saved.isEmpty() ? new ArrayList<>() : new ArrayList<>(Arrays.asList(saved.split("\n")));
    }

    synchronized int limit() {
        return prefs.getInt("limit", DEFAULT_LIMIT);
    }

    synchronized void setLimit(int limit) {
        for (int option : LIMITS) {
            if (option == limit) {
                prefs.edit().putInt("limit", limit).commit();
                trim(names());
                return;
            }
        }
        throw new IllegalArgumentException("Limite inválido.");
    }

    synchronized void add(byte[] jpeg) throws IOException {
        if (!allowed()) throw new IOException("A TV ainda não foi liberada para receber fotos.");
        if (context.getFilesDir().getUsableSpace() < MIN_FREE) throw new IOException("A TV está sem espaço.");
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length, o);
        if (!"image/jpeg".equals(o.outMimeType) || o.outWidth <= 0 || o.outWidth > 1920 || o.outHeight > 1080) {
            throw new IOException("Essa foto não pôde ser lida.");
        }
        List<String> names = names();
        // Counts down, so the launcher's filename order shows the newest photo first.
        long key = 9_999_999_999_999L - System.currentTimeMillis();
        while (names.contains(name(key))) key--;
        String name = name(key);
        // Listed before it is written: a failed write can then still be cleaned up.
        names.add(0, name);
        save(names);
        try (OutputStream out = context.getContentResolver().openOutputStream(uri(name), "w")) {
            if (out == null) throw new IOException("no launcher");
            out.write(jpeg);
        } catch (IOException | RuntimeException e) {
            delete(name);
            throw new IOException("A TV não conseguiu guardar a foto.", e);
        }
        pin(name);
        trim(names);
    }

    /** The photo's file, or null for a name this app did not write. */
    synchronized InputStream open(String name) throws IOException {
        if (!names().contains(name)) return null;
        File waiting = waiting(name);
        if (waiting.isFile()) return new FileInputStream(waiting);
        try {
            return context.getContentResolver().openInputStream(uri(name));
        } catch (RuntimeException e) {
            throw new IOException(e);
        }
    }

    synchronized void delete(String name) {
        List<String> names = names();
        if (!names.remove(name)) return;
        remove(name);
        save(names);
        if (name.equals(pinned())) {
            try {
                unpin();
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
        }
    }

    synchronized String pinned() {
        return prefs.getString("pinned", "");
    }

    /** Leaves this photo alone in the launcher's folder. */
    synchronized void pin(String name) throws IOException {
        if (!names().contains(name)) return;
        show(name);
        prefs.edit().putString("pinned", name).commit();
        for (String other : names()) {
            if (other.equals(name) || waiting(other).isFile()) continue;
            // Written under another name first: a half copy never takes the photo's place.
            File part = new File(context.getFilesDir(), "copia");
            try (InputStream in = open(other); OutputStream out = new FileOutputStream(part)) {
                if (in == null) continue;
                out.write(PhotoServer.all(in));
            }
            if (!part.renameTo(waiting(other))) throw new IOException("rename");
            context.getContentResolver().delete(uri(other), null, null);
        }
    }

    /** Moves a waiting photo back to the launcher's folder. */
    private void show(String name) throws IOException {
        File waiting = waiting(name);
        if (!waiting.isFile()) return;
        try (InputStream in = new FileInputStream(waiting);
             OutputStream out = context.getContentResolver().openOutputStream(uri(name), "w")) {
            if (out == null) throw new IOException("no launcher");
            out.write(PhotoServer.all(in));
        }
        waiting.delete();
    }

    synchronized void unpin() throws IOException {
        if (pinned().isEmpty()) return;
        for (String name : names()) show(name);
        prefs.edit().remove("pinned").commit();
    }

    private File waiting(String name) {
        return new File(context.getFilesDir(), name);
    }

    private void trim(List<String> names) {
        int limit = limit();
        while (names.size() > limit) {
            // The pinned photo is the one in use: the oldest of the others goes instead.
            int last = names.size() - 1;
            remove(names.remove(names.get(last).equals(pinned()) ? last - 1 : last));
        }
        save(names);
    }

    private void remove(String name) {
        waiting(name).delete();
        try {
            context.getContentResolver().delete(uri(name), null, null);
        } catch (RuntimeException ignored) {
            // already gone, or the launcher is not there
        }
    }

    private void save(List<String> names) {
        prefs.edit().putString("names", String.join("\n", names)).commit();
    }

    private static String name(long key) {
        return "foto-" + key + ".jpg";
    }

    private static Uri uri(String name) {
        return Uri.parse(BASE + name);
    }
}
