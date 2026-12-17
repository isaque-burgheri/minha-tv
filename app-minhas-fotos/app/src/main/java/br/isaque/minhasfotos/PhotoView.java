package br.isaque.minhasfotos;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.SurfaceTexture;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.SystemClock;
import android.util.Log;
import android.view.Gravity;
import android.view.Surface;
import android.view.TextureView;
import android.webkit.CookieManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * One photo over the whole screen, drawn by the app: Google's own viewer is a heavy page that takes over a second to
 * close and keeps its buttons on the picture. The neighbours are fetched ahead, so an arrow shows the next one at once;
 * when it is not there yet a small copy stands in for it. A video plays here too, straight from the file Google has
 * for it: its page would first load a whole YouTube player.
 */
final class PhotoView extends FrameLayout {
    private static final int KEEP = 5;
    /** Not 0: a view that is not drawn takes no frames either. */
    private static final float HIDDEN = .01f;
    private static final String FULL = "=w1920-h1080-no", SMALL = "=w480-h270-no";

    private final String agent;
    private final ExecutorService worker = Executors.newFixedThreadPool(3);
    private final ExecutorService small = Executors.newSingleThreadExecutor();
    /** The last few pictures, by address; the least recently used goes first. Touched on the main thread only. */
    private final Map<String, Bitmap> cache = new LinkedHashMap<String, Bitmap>(8, .75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Bitmap> eldest) {
            return size() > KEEP;
        }
    };
    private final Set<String> loading = new HashSet<>();
    /** What is still worth fetching: a quick run through the photos leaves the skipped ones out. */
    private volatile Set<String> wanted = new HashSet<>();
    private ImageView front, back;
    private final TextView note;
    private String shown = "";
    private int direction;
    private boolean drawn;
    /** Under the pictures: the video's own picture covers it until the first frame is there. */
    private final TextureView screen;
    private Surface surface;
    private MediaPlayer player;
    /** The video playing, or the next one, of which the beginning is fetched ahead. */
    private VideoFile file;
    /** Goes up with every video started or stopped, so that a late answer for an old one is dropped. */
    private int film;
    private long asked;
    private boolean filming, moving, late;
    private Runnable failed;

    PhotoView(Context context, String agent) {
        super(context);
        this.agent = agent;
        setBackgroundColor(0xFF000000);
        setVisibility(GONE);
        File[] left = new File(context.getCacheDir(), "videos").listFiles();
        if (left != null) for (File old : left) old.delete();
        screen = new TextureView(context);
        screen.setAlpha(HIDDEN);
        screen.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            @Override
            public void onSurfaceTextureAvailable(SurfaceTexture texture, int w, int h) {
                surface = new Surface(texture);
                if (player != null) player.setSurface(surface);
            }

            @Override
            public void onSurfaceTextureSizeChanged(SurfaceTexture texture, int w, int h) {
            }

            @Override
            public boolean onSurfaceTextureDestroyed(SurfaceTexture texture) {
                if (player != null) player.setSurface(null);
                surface = null;
                return true;
            }

            @Override
            public void onSurfaceTextureUpdated(SurfaceTexture texture) {
            }
        });
        addView(screen, new LayoutParams(-1, -1, Gravity.CENTER));
        back = layer();
        front = layer();
        note = new TextView(context);
        note.setTextColor(0xFFFFFFFF);
        note.setTextSize(16);
        note.setBackgroundColor(0xB3000000);
        int pad = Math.round(12 * getResources().getDisplayMetrics().density);
        note.setPadding(pad, pad / 2, pad, pad / 2);
        LayoutParams p = new LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        p.bottomMargin = 2 * pad;
        addView(note, p);
    }

    private ImageView layer() {
        ImageView image = new ImageView(getContext());
        image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        addView(image, new LayoutParams(-1, -1));
        return image;
    }

    boolean open() {
        return getVisibility() == VISIBLE;
    }

    /** direction: -1 or 1 for the side it comes from, 0 when it opens. */
    void show(String address, List<String> neighbours, int direction, String text) {
        stopVideo();
        shown = address;
        this.direction = direction;
        drawn = false;
        setVisibility(VISIBLE);
        note(text, true);
        Set<String> all = new HashSet<>(neighbours);
        all.add(address);
        wanted = all;
        Bitmap ready = cache.get(address);
        if (ready != null) {
            Log.d("MinhasFotos", "ready");
            draw(ready);
        } else {
            load(address);
            small.execute(() -> {
                if (!address.equals(shown)) return;
                Bitmap stand = fetch(address, SMALL);
                post(() -> {
                    if (stand != null && address.equals(shown) && !drawn) draw(stand);
                });
            });
        }
        for (String next : neighbours) load(next);
    }

    void note(String text, boolean brief) {
        note.animate().cancel();
        note.setText(text);
        note.setAlpha(text.isEmpty() ? 0 : 1);
        if (brief && !text.isEmpty()) note.animate().alpha(0).setStartDelay(2500).setDuration(400).start();
    }

    void close() {
        stopVideo();
        ahead("");
        shown = "";
        wanted = new HashSet<>();
        setVisibility(GONE);
        front.setImageDrawable(null);
        back.setImageDrawable(null);
        cache.clear();
    }

    void destroy() {
        close();
        worker.shutdownNow();
        small.shutdownNow();
    }

    /** Plays the video shown now; failed runs when none of its files plays here. */
    void play(Runnable failed) {
        stopVideo();
        this.failed = failed;
        filming = true;
        setKeepScreenOn(true);
        asked = SystemClock.uptimeMillis();
        if (file == null || !file.photo.equals(shown)) file = fetched(shown, 0);
        play(file, film);
        watch(film);
    }

    private void play(VideoFile from, int turn) {
        from.play(() -> post(() -> {
            if (turn != film) return;
            if (from.failed()) {
                giveUp();
                return;
            }
            player = new MediaPlayer();
            player.setOnPreparedListener(p -> p.start());
            player.setOnVideoSizeChangedListener((p, w, h) -> fit(w, h));
            player.setOnInfoListener((p, what, extra) -> {
                if (what == MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START && turn == film) {
                    Log.d("MinhasFotos", "video " + VideoFile.SIZES[from.size()] + " " + p.getVideoWidth() + "x" + p.getVideoHeight()
                            + " plays after " + (SystemClock.uptimeMillis() - asked) + " ms");
                    moving = true;
                    screen.setAlpha(1f);
                    front.animate().cancel();
                    front.setTranslationX(0);
                    front.setAlpha(0f);
                    back.setAlpha(0f);
                    note("", true);
                }
                return true;
            });
            player.setOnCompletionListener(p -> {
                Log.d("MinhasFotos", "video ended");
                if (turn == film) note("OK: ver de novo", false);
            });
            player.setOnErrorListener((p, what, extra) -> {
                Log.d("MinhasFotos", "video error " + what + " " + extra);
                if (turn == film) next(from, turn);
                return true;
            });
            try {
                if (surface != null) player.setSurface(surface);
                player.setDataSource(from);
                player.prepareAsync();
            } catch (RuntimeException e) {
                next(from, turn);
            }
        }));
    }

    /** The file of the next size, after one that does not play here. */
    private void next(VideoFile bad, int turn) {
        release();
        bad.close();
        file = fetched(shown, bad.bad());   // with none left it fails, and that gives up
        play(file, turn);
    }

    private void giveUp() {
        Runnable then = failed;
        stopVideo();
        if (then != null) then.run();
    }

    private VideoFile fetched(String address, int bad) {
        return new VideoFile(new File(getContext().getCacheDir(), "videos"), address, agent, bad);
    }

    /** Says so when the network keeps the video waiting. */
    private void watch(int turn) {
        if (turn != film) return;
        boolean now = moving ? file.late() : SystemClock.uptimeMillis() - asked > 700;
        if (now != late) {
            late = now;
            note(now ? "Carregando o vídeo…" : "", false);
            if (now && moving) Log.d("MinhasFotos", "video waits for the network");
        }
        postDelayed(() -> watch(turn), 300);
    }

    private void fit(int w, int h) {
        if (w <= 0 || h <= 0 || getWidth() == 0) return;
        float scale = Math.min((float) getWidth() / w, (float) getHeight() / h);
        LayoutParams p = (LayoutParams) screen.getLayoutParams();
        p.width = Math.round(w * scale);
        p.height = Math.round(h * scale);
        screen.setLayoutParams(p);
    }

    boolean filming() {
        return filming;
    }

    /** OK on a video: pause or go on, from the beginning once it ended. */
    void toggle() {
        if (player == null || !moving) return;
        if (player.isPlaying()) {
            player.pause();
            note("Pausado    OK: continuar", false);
        } else {
            player.start();
            note("", true);
        }
    }

    /** Back to the video's picture. */
    void stopVideo() {
        film++;
        failed = null;
        if (!filming) return;
        filming = moving = late = false;
        setKeepScreenOn(false);
        release();
        if (file != null) file.close();
        file = null;
        screen.setAlpha(HIDDEN);
        front.setAlpha(1f);
        note("OK: ver o vídeo", false);
    }

    private void release() {
        if (player == null) return;
        MediaPlayer old = player;
        player = null;
        if (file != null) file.close();   // lets go of a player that waits for data
        old.release();
    }

    /** Fetches the beginning of the video shown, or of the next one while a photo is looked at. */
    void ahead(String address) {
        if (filming || file != null && file.photo.equals(address)) return;
        if (file != null) file.close();
        file = address.isEmpty() ? null : fetched(address, 0);
    }

    private void load(String address) {
        if (cache.containsKey(address) || !loading.add(address)) return;
        worker.execute(() -> {
            boolean skipped = !wanted.contains(address);
            Bitmap picture = skipped ? null : fetch(address, FULL);
            post(() -> {
                loading.remove(address);
                if (picture == null) {
                    if (skipped && wanted.contains(address)) load(address);   // asked for again meanwhile
                    else if (address.equals(shown) && !drawn) note("Não consegui carregar esta foto", false);
                    return;
                }
                if (!open() || !wanted.contains(address)) return;
                cache.put(address, picture);
                if (address.equals(shown)) {
                    Log.d("MinhasFotos", "full " + picture.getWidth() + "x" + picture.getHeight());
                    draw(picture);
                }
            });
        });
    }

    /** The first picture of a photo slides in; the sharp one then takes the small one's place without moving. */
    private void draw(Bitmap picture) {
        if (drawn) {
            front.setImageBitmap(picture);
            return;
        }
        drawn = true;
        ImageView old = front;
        front = back;
        back = old;
        front.animate().cancel();
        old.animate().cancel();
        front.setImageBitmap(picture);
        if (direction == 0) {
            old.setImageDrawable(null);
            front.setTranslationX(0);
            front.setAlpha(0f);   // a float: with an int ImageView fades its picture instead, out of 255
            front.animate().alpha(1).setDuration(160).start();
            return;
        }
        front.setAlpha(1f);
        front.setTranslationX(direction * getWidth());
        front.animate().translationX(0).setDuration(220).start();
        old.setAlpha(1f);
        old.setTranslationX(0);
        old.animate().translationX(-direction * getWidth()).setDuration(220).start();
    }

    private Bitmap fetch(String address, String size) {
        try {
            return download(sized(address, size));
        } catch (IOException | RuntimeException | OutOfMemoryError e) {
            Log.w("MinhasFotos", "picture: " + e.getClass().getSimpleName());
            return null;
        }
    }

    /** Google's picture addresses end in "=w400-h300-no"; ask for the size needed. */
    static String sized(String address, String size) {
        int query = address.indexOf('?');
        String path = query < 0 ? address : address.substring(0, query);
        int at = path.lastIndexOf('=');
        if (at < path.lastIndexOf('/')) return address;
        return path.substring(0, at) + size + (query < 0 ? "" : address.substring(query));
    }

    /** With the page's own cookies, each sent only to the Google address it belongs to. */
    private Bitmap download(String address) throws IOException {
        for (int hop = 0; hop < 5; hop++) {
            if (!MainActivity.google(Uri.parse(address))) throw new IOException("left Google");
            HttpURLConnection c = (HttpURLConnection) new URL(address).openConnection();
            boolean done = false;
            try {
                c.setInstanceFollowRedirects(false);
                c.setConnectTimeout(10_000);
                c.setReadTimeout(15_000);
                c.setRequestProperty("User-Agent", agent);
                c.setRequestProperty("Referer", "https://photos.google.com/");
                String cookies = CookieManager.getInstance().getCookie(address);
                if (cookies != null) c.setRequestProperty("Cookie", cookies);
                int code = c.getResponseCode();
                String next = c.getHeaderField("Location");
                if (code >= 300 && code < 400 && next != null) {
                    address = new URL(new URL(address), next).toString();
                    continue;
                }
                if (code != 200) throw new IOException("HTTP " + code);
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inPreferredConfig = Bitmap.Config.HARDWARE;
                try (InputStream in = c.getInputStream()) {
                    Bitmap photo = BitmapFactory.decodeStream(in, null, o);
                    if (photo == null) throw new IOException("not a picture");
                    done = true;
                    return photo;
                }
            } finally {
                if (!done) c.disconnect();   // a good one keeps its connection for the next photo
            }
        }
        throw new IOException("too many redirects");
    }
}
