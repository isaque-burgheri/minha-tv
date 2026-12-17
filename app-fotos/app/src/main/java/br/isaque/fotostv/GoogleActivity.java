package br.isaque.fotostv;

import android.app.Activity;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Log;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.WebResourceRequest;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * photos.google.com for the remote: arrows jump from photo to photo and OK puts the selected one on the TV (assets/nav.js).
 * The sign-in pages, and anything else on request, get a cursor instead: OK clicks, holding OK takes the photo. The page says honestly that it is a WebView; if Google refuses the sign-in there, it stays refused.
 */
public class GoogleActivity extends Activity {
    private static final String START = "https://photos.google.com/login";
    private static final String HOME = "https://photos.google.com/";
    private static final String HINT_CURSOR = "Setas: mover    OK: clicar    Segure OK: pôr a foto na TV    Voltar: sair do cursor";
    private static final String HINT_TILES = "Setas: escolher    OK: pôr na TV    Esquerda ou Voltar: menu";
    private static final String HINT_MENU = "OK: abrir    Direita: ir para as fotos    Voltar: sair";
    /** What Google's own icon column and top bar take up, in its pixels: the menu goes over one, the other is cut off. */
    private static final int RAIL = 94, HEADER = 64;
    private static final int W = 1280, H = 720;
    /** The picture under the cursor (an img or a CSS background), else the largest one in view. */
    private static final String FIND = "(function(fx,fy){"
            + "var ok=function(u){return /^https:/.test(u||'')?u:''};"
            + "var of=function(e){if(e.tagName==='IMG')return ok(e.currentSrc||e.src);"
            + "var m=/url\\([\"']?(https:[^\"')]+)/.exec(getComputedStyle(e).backgroundImage);return m?m[1]:''};"
            + "var l=document.elementsFromPoint(fx*innerWidth,fy*innerHeight);"
            + "for(var i=0;i<l.length;i++){var r=l[i].getBoundingClientRect();if(r.width<60||r.height<60)continue;"
            + "var u=of(l[i]);if(u)return [u]}"
            + "var best='',area=innerWidth*innerHeight*0.12;"
            + "document.querySelectorAll('img').forEach(function(e){var r=e.getBoundingClientRect();"
            + "var w=Math.min(r.right,innerWidth)-Math.max(r.left,0),h=Math.min(r.bottom,innerHeight)-Math.max(r.top,0);"
            + "if(w>0&&h>0&&w*h>area&&ok(e.currentSrc||e.src)){area=w*h;best=e.currentSrc||e.src}});"
            + "return [best]})(%f,%f)";

    /** Favourites are a saved search: the link in Google's own menu whose (base64) words end in filter 7 = 1. */
    private static final String FAVORITES = "(function(){var l=document.querySelectorAll('a[href*=\"/search/\"]');"
            + "for(var i=0;i<l.length;i++)try{var t=l[i].href.split('/search/')[1];"
            + "if(t.indexOf('/')<0&&atob(decodeURIComponent(t).replace(/-/g,'+').replace(/_/g,'/'))"
            + ".indexOf('\\x12\\x06\\x0a\\x04\\x3a\\x02\\x08\\x01')>0)return [l[i].href]}catch(e){}return ['']})()";

    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private Store store;
    private FrameLayout root;
    private WebView web;
    private View cursor;
    private LinearLayout bar;
    private String nav = "";
    private TextView hint;
    private float x, y;
    private boolean held, changed, saving, wantsCursor, opening, resumed;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        store = new Store(this);
        try (InputStream in = getAssets().open("nav.js")) {
            nav = new String(PhotoServer.all(in), java.nio.charset.StandardCharsets.UTF_8);
        } catch (IOException e) {
            wantsCursor = true;
        }
        root = new FrameLayout(this);
        web = new WebView(this);
        web.getSettings().setJavaScriptEnabled(true);
        web.getSettings().setDomStorageEnabled(true);
        web.getSettings().setUseWideViewPort(true);
        web.getSettings().setLoadWithOverviewMode(true);
        web.getSettings().setAllowFileAccess(false);
        web.getSettings().setAllowContentAccess(false);
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true);
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                return !google(request.getUrl());   // links that leave Google do nothing
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                mode();
            }

            @Override
            public void doUpdateVisitedHistory(WebView view, String url, boolean reload) {
                mode();
            }
        });
        FrameLayout.LayoutParams page = new FrameLayout.LayoutParams(-1, -1);
        page.bottomMargin = dp(32);
        root.addView(web, page);

        hint = new TextView(this);
        hint.setTextColor(0xFFFFFFFF);
        hint.setTextSize(15);
        hint.setGravity(Gravity.CENTER);
        hint.setBackgroundColor(0xFF1F8A70);
        root.addView(hint, new FrameLayout.LayoutParams(-1, dp(32), Gravity.BOTTOM));

        bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.VERTICAL);
        bar.setGravity(Gravity.CENTER);
        bar.setBackgroundColor(0xFF10151C);
        item("Fotos", () -> open(HOME));
        item("Álbuns", () -> open(HOME + "albums"));
        item("Favoritos", () -> web.evaluateJavascript(FAVORITES, result -> {
            String found = address(result);
            open(found.startsWith(HOME) ? found : HOME + "search/CglGYXZvcml0YXMiCBIGCgQ6AggBKICC66eoNA==");
        }));
        item("Na TV", () -> {
            opening = true;
            startActivity(new android.content.Intent(this, GalleryActivity.class));
        });
        item("Usar cursor", () -> {
            wantsCursor = true;
            mode();
        });
        item("Tela inicial", () -> {
            changed = true;
            leave();
        });
        FrameLayout.LayoutParams side = new FrameLayout.LayoutParams(dp(RAIL), -1);
        side.bottomMargin = dp(32);
        root.addView(bar, side);

        cursor = new Cursor(this);
        root.addView(cursor, new FrameLayout.LayoutParams(dp(28), dp(28)));
        setContentView(root);
        root.post(() -> {
            x = web.getWidth() / 2f;
            y = web.getHeight() / 2f;
            place();
        });
        mode();
        web.requestFocus();
        // Signed in already: straight to the photos (the login address goes back to the last page seen).
        String cookies = CookieManager.getInstance().getCookie(HOME);
        web.loadUrl(cookies != null && cookies.contains("SID=") ? HOME : START);
    }

    private void item(String name, Runnable action) {
        Button b = new Button(this);
        b.setText(name);
        b.setAllCaps(false);
        b.setTextSize(14);
        b.setPadding(0, 0, 0, 0);
        b.setOnFocusChangeListener((v, on) -> {
            b.setBackgroundColor(on ? 0xFFFFC93C : 0xFF232C38);
            b.setTextColor(on ? 0xFF000000 : 0xFFFFFFFF);
            if (on && !saving) hint.setText(HINT_MENU);
        });
        b.setBackgroundColor(0xFF232C38);
        b.setTextColor(0xFFFFFFFF);
        b.setOnClickListener(v -> {
            web.requestFocus();
            action.run();
        });
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dp(RAIL - 12), dp(56));
        p.topMargin = p.bottomMargin = dp(6);
        bar.addView(b, p);
    }

    private void open(String url) {
        wantsCursor = false;
        web.loadUrl(url);
        mode();
    }

    /** Photo by photo inside Google Photos; the cursor everywhere else (the sign-in). */
    private boolean tiles() {
        String url = web.getUrl();
        return !wantsCursor && url != null && url.startsWith(HOME) && !url.startsWith(START);
    }

    private boolean album() {
        String url = web.getUrl();
        return url != null && (url.contains("/album/") || url.contains("/share/"));
    }

    private void mode() {
        boolean tiles = tiles();
        // Under the menu lies Google's icon column; an album has none, so there the page starts beside the menu.
        boolean inside = tiles && album();
        FrameLayout.LayoutParams page = (FrameLayout.LayoutParams) web.getLayoutParams();
        int left = inside ? dp(RAIL) : 0, top = tiles && !inside ? -dp(HEADER) : 0;
        if (page.leftMargin != left || page.topMargin != top) {
            page.leftMargin = left;
            page.topMargin = top;
            web.setLayoutParams(page);
        }
        bar.setVisibility(tiles ? View.VISIBLE : View.GONE);
        cursor.setVisibility(tiles ? View.GONE : View.VISIBLE);
        if (!saving) hint.setText(tiles ? HINT_TILES : HINT_CURSOR);
        if (tiles) web.evaluateJavascript(nav + ";__tv.hide(false)", null);
        else web.evaluateJavascript("window.__tv&&__tv.hide(true)", null);
    }

    private void jump(int dx, int dy) {
        web.evaluateJavascript(nav + ";__tv.go(" + dx + "," + dy + ")+' '+__tv.count()", result -> {
            Log.d("FotosTV", "go " + dx + "," + dy + " -> " + result);
            if (result == null || saving) return;
            if (result.startsWith("\"menu")) bar.getChildAt(0).requestFocus();
            else if (result.startsWith("\"none")) hint.setText("Carregando… Se não aparecer, aperte Voltar.");
            else hint.setText(result.startsWith("\"link") ? "OK: abrir" : HINT_TILES);
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        opening = false;
        resumed = true;
        if (Store.dirty) MainActivity.refreshHome(this);
    }

    @Override
    protected void onPause() {
        super.onPause();
        resumed = false;
        CookieManager.getInstance().flush();
    }

    @Override
    protected void onDestroy() {
        worker.shutdown();
        root.removeView(web);
        web.destroy();
        super.onDestroy();
    }

    /** While the on-screen keyboard is open it takes the arrows first, so typing works as usual. */
    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        boolean down = event.getAction() == KeyEvent.ACTION_DOWN;
        if (bar.hasFocus()) {
            int at = bar.indexOfChild(bar.getFocusedChild());
            switch (event.getKeyCode()) {
                case KeyEvent.KEYCODE_DPAD_UP:
                    if (down && at > 0) bar.getChildAt(at - 1).requestFocus();
                    return true;
                case KeyEvent.KEYCODE_DPAD_DOWN:
                    if (down && at < bar.getChildCount() - 1) bar.getChildAt(at + 1).requestFocus();
                    return true;
                case KeyEvent.KEYCODE_DPAD_RIGHT:
                    if (down) {
                        web.requestFocus();
                        mode();
                    }
                    return true;
                case KeyEvent.KEYCODE_DPAD_LEFT:
                    return true;
                default:
                    return super.dispatchKeyEvent(event);
            }
        }
        if (tiles()) {
            switch (event.getKeyCode()) {
                case KeyEvent.KEYCODE_DPAD_LEFT: if (down) jump(-1, 0); return true;
                case KeyEvent.KEYCODE_DPAD_RIGHT: if (down) jump(1, 0); return true;
                case KeyEvent.KEYCODE_DPAD_UP: if (down) jump(0, -1); return true;
                case KeyEvent.KEYCODE_DPAD_DOWN: if (down) jump(0, 1); return true;
                case KeyEvent.KEYCODE_DPAD_CENTER:
                    if (!down && !held && !saving) {
                        web.evaluateJavascript(nav + ";[__tv.ok()]", result -> {
                            if (!address(result).isEmpty()) take(address(result));
                        });
                    }
                    if (!down) held = false;
                    return true;
                default:
                    return super.dispatchKeyEvent(event);
            }
        }
        switch (event.getKeyCode()) {
            case KeyEvent.KEYCODE_DPAD_LEFT: if (down) move(-1, 0, event); return true;
            case KeyEvent.KEYCODE_DPAD_RIGHT: if (down) move(1, 0, event); return true;
            case KeyEvent.KEYCODE_DPAD_UP: if (down) move(0, -1, event); return true;
            case KeyEvent.KEYCODE_DPAD_DOWN: if (down) move(0, 1, event); return true;
            case KeyEvent.KEYCODE_DPAD_CENTER:
                if (down && event.getRepeatCount() == 0) held = false;
                if (down && event.isLongPress()) {
                    held = true;
                    use();
                }
                if (!down && !held && !event.isCanceled()) click();
                return true;
            default:
                return super.dispatchKeyEvent(event);
        }
    }

    private void move(int dx, int dy, KeyEvent event) {
        int step = dp(event.getRepeatCount() == 0 ? 10 : Math.min(36, 12 + event.getRepeatCount() * 2));
        float nx = x + dx * step, ny = y + dy * step;
        if (ny < 0 || ny > web.getHeight()) scroll(dy);
        x = Math.max(0, Math.min(web.getWidth() - 1, nx));
        y = Math.max(0, Math.min(web.getHeight() - 1, ny));
        place();
    }

    /** A wheel turn under the cursor: Google Photos scrolls a panel of its own, not the page. */
    private void scroll(int direction) {
        MotionEvent.PointerProperties p = new MotionEvent.PointerProperties();
        p.toolType = MotionEvent.TOOL_TYPE_MOUSE;
        MotionEvent.PointerCoords c = new MotionEvent.PointerCoords();
        c.x = x;
        c.y = y;
        c.setAxisValue(MotionEvent.AXIS_VSCROLL, -direction);
        long now = SystemClock.uptimeMillis();
        MotionEvent wheel = MotionEvent.obtain(now, now, MotionEvent.ACTION_SCROLL, 1,
                new MotionEvent.PointerProperties[]{p}, new MotionEvent.PointerCoords[]{c},
                0, 0, 1, 1, 0, 0, android.view.InputDevice.SOURCE_MOUSE, 0);
        web.dispatchGenericMotionEvent(wheel);
        wheel.recycle();
    }

    private void place() {
        cursor.setX(x - cursor.getWidth() / 2f);
        cursor.setY(y - cursor.getHeight() / 2f);
    }

    private void click() {
        web.requestFocus();
        long now = SystemClock.uptimeMillis();
        MotionEvent down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, x, y, 0);
        MotionEvent up = MotionEvent.obtain(now, now + 60, MotionEvent.ACTION_UP, x, y, 0);
        web.dispatchTouchEvent(down);
        web.dispatchTouchEvent(up);
        down.recycle();
        up.recycle();
    }

    private void use() {
        if (saving) return;
        String script = String.format(Locale.ROOT, FIND, x / web.getWidth(), y / web.getHeight());
        web.evaluateJavascript(script, result -> {
            if (address(result).isEmpty()) hint.setText("Coloque o cursor em cima de uma foto e segure OK.");
            else take(address(result));
        });
    }

    /** The one address in a script's answer, "" when there is none or it is not Google's. */
    private static String address(String result) {
        try {
            String address = new JSONArray(result).optString(0);
            return google(Uri.parse(address)) ? address : "";
        } catch (org.json.JSONException | NullPointerException nothing) {
            return "";
        }
    }

    private void take(String from) {
        saving = true;
        hint.setText("Colocando a foto na TV…");
        String agent = web.getSettings().getUserAgentString();
        worker.execute(() -> {
            String outcome;
            boolean ok = false;
            try {
                store.add(compose(download(sized(from), agent)));
                ok = true;
                outcome = "Pronto! Esta foto já é o wallpaper. Aperte Home para ver, ou escolha outra.";
            } catch (IOException | RuntimeException | OutOfMemoryError e) {
                Log.w("FotosTV", "save failed: " + e.getMessage());
                outcome = "Essa foto não deu certo. Tente outra.";
            }
            boolean added = ok;
            String text = outcome;
            runOnUiThread(() -> {
                saving = false;
                hint.setText(text);
                if (!added) return;
                Store.dirty = true;
                if (resumed) MainActivity.refreshHome(this);
            });
        });
    }

    /** Google's picture addresses end in "=w400-h300-no"; ask for one that fills the screen. */
    static String sized(String address) {
        int query = address.indexOf('?');
        String path = query < 0 ? address : address.substring(0, query);
        int size = path.lastIndexOf('=');
        if (size < path.lastIndexOf('/')) return address;
        return path.substring(0, size) + "=w1920-h1920-no" + (query < 0 ? "" : address.substring(query));
    }

    private static boolean google(Uri uri) {
        String host = uri.getHost();
        if (host == null || !"https".equals(uri.getScheme())) return false;
        host = "." + host.toLowerCase(Locale.ROOT);
        return host.endsWith(".google.com") || host.endsWith(".google.com.br")
                || host.endsWith(".googleusercontent.com") || host.endsWith(".youtube.com");
    }

    /** With the page's own cookies, each sent only to the Google address it belongs to. */
    private static Bitmap download(String address, String agent) throws IOException {
        for (int hop = 0; hop < 5; hop++) {
            if (!google(Uri.parse(address))) throw new IOException("left Google");
            HttpURLConnection c = (HttpURLConnection) new URL(address).openConnection();
            try {
                c.setInstanceFollowRedirects(false);
                c.setConnectTimeout(15_000);
                c.setReadTimeout(20_000);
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
                try (InputStream in = c.getInputStream()) {
                    Bitmap photo = BitmapFactory.decodeStream(in);
                    if (photo == null) throw new IOException("not a picture");
                    return photo;
                }
            } finally {
                c.disconnect();
            }
        }
        throw new IOException("too many redirects");
    }

    /** The same look as the phone page (assets/page.html): fills the screen, an upright photo whole on the right. */
    private static byte[] compose(Bitmap photo) throws IOException {
        Bitmap out = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(out);
        Paint smooth = new Paint(Paint.FILTER_BITMAP_FLAG);
        if (photo.getWidth() >= 1.2f * photo.getHeight()) {
            cover(canvas, photo, W, H, smooth);
        } else {
            Bitmap tiny = Bitmap.createBitmap(32, 18, Bitmap.Config.ARGB_8888);
            cover(new Canvas(tiny), photo, 32, 18, smooth);
            canvas.drawBitmap(tiny, null, new Rect(0, 0, W, H), smooth);
            canvas.drawColor(0x73000000);
            float w = (float) H * photo.getWidth() / photo.getHeight();
            canvas.drawBitmap(photo, null, new RectF(W - w - 40, 0, W - 40, H), smooth);
        }
        canvas.drawColor(0x2E000000);
        Paint shade = new Paint();
        shade.setShader(new LinearGradient(0, 0, W * .6f, 0, 0x73000000, 0, Shader.TileMode.CLAMP));
        canvas.drawRect(0, 0, W, H, shade);
        ByteArrayOutputStream jpeg = new ByteArrayOutputStream();
        if (!out.compress(Bitmap.CompressFormat.JPEG, 85, jpeg)) throw new IOException("compress");
        return jpeg.toByteArray();
    }

    private static void cover(Canvas canvas, Bitmap photo, int w, int h, Paint paint) {
        float s = Math.max((float) w / photo.getWidth(), (float) h / photo.getHeight());
        float a = photo.getWidth() * s, b = photo.getHeight() * s;
        float left = (w - a) / 2, top = (h - b) * .35f;
        canvas.drawBitmap(photo, null, new RectF(left, top, left + a, top + b), paint);
    }

    @Override
    public void onBackPressed() {
        if (bar.hasFocus()) {
            leave();   // not back through the sign-in pages
        } else if (wantsCursor) {
            wantsCursor = false;
            mode();
        } else if (tiles() && !album()) {
            bar.getChildAt(0).requestFocus();
        } else if (web.canGoBack()) {
            web.goBack();
        } else {
            leave();
        }
    }

    @Override
    protected void onUserLeaveHint() {
        super.onUserLeaveHint();
        if (Store.dirty && !opening) leave();
    }

    private void leave() {
        if (changed || Store.dirty) {
            changed = false;
            MainActivity.freshHome(this);
        }
        finish();
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private static final class Cursor extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        Cursor(Context context) {
            super(context);
            setLayoutParams(new ViewGroup.LayoutParams(0, 0));
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float r = getWidth() / 2f;
            paint.setColor(0xFF000000);
            canvas.drawCircle(r, r, r * .7f, paint);
            paint.setColor(0xFFFFC93C);
            canvas.drawCircle(r, r, r * .5f, paint);
        }
    }
}
