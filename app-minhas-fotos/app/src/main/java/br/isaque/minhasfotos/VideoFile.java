package br.isaque.minhasfotos;

import android.media.MediaDataSource;
import android.net.Uri;
import android.util.Log;
import android.webkit.CookieManager;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;

/**
 * A video on its way from Google into a file of the cache, readable from the first byte on. Android's own network
 * player takes about eight seconds to begin; read through this it begins with the first frames. One fetched ahead stops
 * after its beginning until it is played. The file goes with close().
 */
final class VideoFile extends MediaDataSource {
    /** Google's sizes of a video: 1080p, 720p, 360p, then the original file. */
    static final String[] SIZES = {"=m37", "=m22", "=m18", "=dv"};
    private static final int BEGINNING = 3 << 20, SMALL = 60 << 20, ORIGINAL = 3;

    final String photo;
    private final String agent;
    private final File file;
    private RandomAccessFile disk;
    private HttpURLConnection connection;
    private Runnable ready;
    /** What each of SIZES answered: 0 nothing yet, -1 not to be had. */
    private final long[] lengths = new long[SIZES.length];
    private final HttpURLConnection[] connections = new HttpURLConnection[SIZES.length];
    private final int bad;
    private int size;
    private long length = -1, got, waiting, second;
    private boolean playing, closed, failed, chosen;

    /** bad: one bit for each of SIZES that did not play here. */
    VideoFile(File folder, String photo, String agent, int bad) {
        this.photo = photo;
        this.agent = agent;
        this.bad = bad;
        folder.mkdirs();
        file = new File(folder, System.nanoTime() + ".mp4");
        new Thread(this::run, "video").start();
    }

    /** From here on all of it is fetched; ready runs (on the fetching thread or at once) when it can be read or has failed. */
    void play(Runnable ready) {
        synchronized (this) {
            playing = true;
            notifyAll();
            if (length < 0 && !failed) {
                this.ready = ready;
                return;
            }
        }
        ready.run();
    }

    synchronized boolean failed() {
        return failed;
    }

    synchronized int size() {
        return size;
    }

    synchronized int bad() {
        return bad | 1 << size;
    }

    /** The player has been waiting for the network for a moment. */
    synchronized boolean late() {
        return waiting != 0 && System.currentTimeMillis() - waiting > 600;
    }

    private void run() {
        try {
            disk = new RandomAccessFile(file, "rw");
            begin();
            synchronized (this) {
                if (closed) return;
            }
            for (int tries = 0; ; tries++) {
                try {
                    copy();
                    return;
                } catch (IOException e) {
                    synchronized (this) {
                        if (closed) return;
                    }
                    if (tries == 4) throw e;
                    Log.d("MinhasFotos", "video goes on after " + e.getClass().getSimpleName());
                    drop();
                    open(size, got);
                }
            }
        } catch (IOException | RuntimeException e) {
            Log.d("MinhasFotos", "video: " + e.getMessage());
            synchronized (this) {
                failed = true;
                notifyAll();
            }
            tell();
        } finally {
            drop();
        }
    }

    private void tell() {
        Runnable then;
        synchronized (this) {
            then = ready;
            ready = null;
        }
        if (then != null) then.run();
    }

    /**
     * Asks for several sizes at once and takes the first that comes. The converted ones begin to play while they arrive,
     * but Google can take ten seconds to have one ready; the original answers within two, and often has to arrive whole.
     */
    private void begin() throws IOException {
        long asked = System.currentTimeMillis();
        for (int n : new int[]{0, 1, ORIGINAL}) ask(n);
        int best;
        synchronized (this) {
            while ((best = best(System.currentTimeMillis() - asked)) == NONE) {
                if (closed) return;
                pause(100);
            }
        }
        if (best == LAST) {
            ask(2);
            synchronized (this) {
                while (lengths[2] == 0 && !closed) pause(500);
                if (closed) return;
                if (lengths[2] < 0) throw new IOException("no file");
            }
            best = 2;
        }
        List<HttpURLConnection> others = new ArrayList<>();
        synchronized (this) {
            size = best;
            chosen = true;
            length = lengths[best];
            connection = connections[best];
            for (int n = 0; n < connections.length; n++) {
                if (n != best && connections[n] != null) others.add(connections[n]);
                connections[n] = null;
            }
        }
        for (HttpURLConnection c : others) c.disconnect();
        Log.d("MinhasFotos", "video " + SIZES[best] + " " + (length >> 10) + " KB answers after " + (System.currentTimeMillis() - asked) + " ms");
        tell();
    }

    private static final int NONE = -1, LAST = -2;

    /** Which size to take now; NONE: wait on; LAST: only the smallest is left to try. */
    private int best(long passed) {
        if (lengths[0] > 0) return 0;
        if (lengths[1] > 0) {
            // 720p is here: a moment more for 1080p.
            if (second == 0) second = passed;
            return lengths[0] < 0 || passed - second > 500 ? 1 : NONE;
        }
        boolean converted = lengths[0] == 0 || lengths[1] == 0;   // still to come
        long original = lengths[ORIGINAL];
        if (original > 0 && (original <= SMALL || !converted || passed > 3000 && original < 200 << 20)) return ORIGINAL;
        return converted || original == 0 ? NONE : LAST;
    }

    private void ask(int n) {
        if ((bad & 1 << n) != 0) {
            lengths[n] = -1;
            return;
        }
        new Thread(() -> {
            long found = -1;
            try {
                found = open(n, 0);
            } catch (IOException | RuntimeException e) {
                Log.d("MinhasFotos", "video " + SIZES[n] + " " + e.getMessage());
            }
            synchronized (this) {
                lengths[n] = found;
                notifyAll();
            }
        }, "video" + SIZES[n]).start();
    }

    private void copy() throws IOException {
        InputStream in = connection.getInputStream();
        byte[] part = new byte[65536];
        while (true) {
            synchronized (this) {
                // The original may have its index at the end: then only all of it is a beginning.
                while (!playing && !closed && got >= (size == ORIGINAL ? SMALL : BEGINNING)) pause(0);
                if (closed) return;
            }
            int n = in.read(part);
            synchronized (this) {
                if (closed) return;
                if (n < 0) {
                    if (got < length) throw new IOException("cut off");
                    return;
                }
                disk.seek(got);
                disk.write(part, 0, n);
                got += n;
                notifyAll();
            }
        }
    }

    private void pause(long most) throws IOException {
        try {
            wait(most);
        } catch (InterruptedException e) {
            throw new IOException("interrupted");
        }
    }

    /** Follows Google's redirects with the page's cookies, which never go beyond Google's addresses. Returns the whole length. */
    private long open(int n, long at) throws IOException {
        String address = PhotoView.sized(photo, SIZES[n]);
        for (int hop = 0; hop < 5; hop++) {
            Uri uri = Uri.parse(address);
            String host = uri.getHost();
            boolean store = "https".equals(uri.getScheme()) && host != null && host.endsWith(".googlevideo.com");
            if (!store && !MainActivity.google(uri)) throw new IOException("left Google");
            HttpURLConnection c = (HttpURLConnection) new URL(address).openConnection();
            synchronized (this) {
                if (closed || chosen && at == 0) throw new IOException("not needed");
                if (at > 0) connection = c;
                else connections[n] = c;
            }
            c.setInstanceFollowRedirects(false);
            c.setConnectTimeout(10_000);
            c.setReadTimeout(20_000);
            c.setRequestProperty("User-Agent", agent);   // the store answers only to the one that asked for the address
            String cookies = store ? null : CookieManager.getInstance().getCookie(address);
            if (cookies != null) c.setRequestProperty("Cookie", cookies);
            if (at > 0) c.setRequestProperty("Range", "bytes=" + at + "-");
            int code = c.getResponseCode();
            String next = c.getHeaderField("Location");
            if (code >= 300 && code < 400 && next != null) {
                c.disconnect();
                address = new URL(new URL(address), next).toString();
                continue;
            }
            String type = c.getContentType();
            long left = c.getContentLengthLong();
            if (code != (at > 0 ? 206 : 200) || type == null || !type.startsWith("video/") || left <= 0) {
                throw new IOException("HTTP " + code + " " + left);
            }
            return at + left;
        }
        throw new IOException("too many redirects");
    }

    private void drop() {
        List<HttpURLConnection> all = new ArrayList<>();
        synchronized (this) {
            if (connection != null) all.add(connection);
            connection = null;
            for (int n = 0; n < connections.length; n++) {
                if (connections[n] != null) all.add(connections[n]);
                connections[n] = null;
            }
        }
        for (HttpURLConnection c : all) c.disconnect();
    }

    @Override
    public synchronized int readAt(long position, byte[] buffer, int offset, int count) throws IOException {
        if (count == 0) return 0;
        while (got <= position && !closed && !failed && position < length) {
            if (waiting == 0) waiting = System.currentTimeMillis();
            pause(0);
        }
        waiting = 0;
        if (closed || position >= length) return -1;
        if (got <= position) throw new IOException("the video did not arrive");
        disk.seek(position);
        return disk.read(buffer, offset, (int) Math.min(count, got - position));
    }

    @Override
    public synchronized long getSize() {
        return length;
    }

    @Override
    public void close() {
        synchronized (this) {
            if (closed) return;
            closed = true;
            ready = null;
            notifyAll();
        }
        // Cutting a connection can touch the network: not on the main thread.
        new Thread(() -> {
            drop();
            synchronized (this) {
                try {
                    if (disk != null) disk.close();
                } catch (IOException ignored) {
                    // deleted next
                }
                file.delete();
            }
        }).start();
    }
}
