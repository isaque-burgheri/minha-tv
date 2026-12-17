package br.isaque.minhasfotos;

import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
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
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * photos.google.com for the remote: arrows jump from photo to photo (assets/nav.js), OK opens one over the whole screen,
 * left and right go through them there and Back returns to the grid. The app draws the photos itself (PhotoView), in the
 * order of the grid that stays loaded below; so it does the videos, and opens Google's own page only for one it cannot play. The sign-in
 * pages get a cursor instead. The page says honestly that it is a WebView; if Google refuses the sign-in there, it stays refused.
 */
public class MainActivity extends Activity {
    private static final String START = "https://photos.google.com/login";
    private static final String HOME = "https://photos.google.com/";
    private static final String HINT_CURSOR = "Setas: mover    OK: clicar    Voltar: sair do cursor";
    private static final String HINT_TILES = "Setas: escolher    OK: abrir    Esquerda ou Voltar: menu";
    private static final String HINT_MENU = "OK: abrir    Direita: ir para as fotos    Voltar: sair";
    /** What Google's own icon column and top bar take up, in its pixels: the menu goes over one, the other is cut off. */
    private static final int RAIL = 94, HEADER = 64;
    /** Favourites are a saved search: the link in Google's own menu whose (base64) words end in filter 7 = 1. */
    private static final String FAVORITES = "(function(){var l=document.querySelectorAll('a[href*=\"/search/\"]');"
            + "for(var i=0;i<l.length;i++)try{var t=l[i].href.split('/search/')[1];"
            + "if(t.indexOf('/')<0&&atob(decodeURIComponent(t).replace(/-/g,'+').replace(/_/g,'/'))"
            + ".indexOf('\\x12\\x06\\x0a\\x04\\x3a\\x02\\x08\\x01')>0)return [l[i].href]}catch(e){}return ['']})()";

    private FrameLayout root;
    private WebView web;
    private View cursor;
    private LinearLayout bar;
    private String nav = "";
    private TextView hint;
    private float x, y;
    private boolean held, wantsCursor, busy, isVideo;
    private int queued, stepping, starting, resume, resting;
    private boolean watching;
    private PhotoView photo;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        try (InputStream in = getAssets().open("nav.js")) {
            nav = all(in);
        } catch (IOException e) {
            wantsCursor = true;
        }
        root = new FrameLayout(this);
        web = new WebView(this);
        web.getSettings().setJavaScriptEnabled(true);
        web.getSettings().setDomStorageEnabled(true);
        web.getSettings().setUseWideViewPort(true);
        web.getSettings().setLoadWithOverviewMode(true);
        web.getSettings().setMediaPlaybackRequiresUserGesture(false);
        web.setBackgroundColor(0xFF000000);
        web.getSettings().setAllowFileAccess(false);
        web.getSettings().setAllowContentAccess(false);
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true);
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                // Links that leave Google do nothing. Frames are the page's own: its videos play in one from YouTube.
                return request.isForMainFrame() && !google(request.getUrl());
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
        hint.setBackgroundColor(0xFF3B2A7A);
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
        item("Usar cursor", () -> {
            wantsCursor = true;
            mode();
        });
        item("Sair", this::finish);
        FrameLayout.LayoutParams side = new FrameLayout.LayoutParams(dp(RAIL), -1);
        side.bottomMargin = dp(32);
        root.addView(bar, side);

        cursor = new Cursor(this);
        root.addView(cursor, new FrameLayout.LayoutParams(dp(28), dp(28)));
        photo = new PhotoView(this, web.getSettings().getUserAgentString());
        root.addView(photo, new FrameLayout.LayoutParams(-1, -1));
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
            if (on) hint.setText(HINT_MENU);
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

    /** One photo or video open. */
    private boolean viewing() {
        String url = web.getUrl();
        return tiles() && Uri.parse(url).getPath() != null && Uri.parse(url).getPath().contains("/photo/");
    }

    private boolean album() {
        String url = web.getUrl();
        return url != null && (url.contains("/album/") || url.contains("/share/"));
    }

    private void mode() {
        boolean viewing = viewing(), tiles = tiles() && !viewing;
        if (viewing && !watching) web.postDelayed(() -> start(0, ++starting), 300);
        watching = viewing;
        if (tiles && resume != 0) {
            int d = resume;
            resume = 0;
            step(d);
        }
        // Under the menu lies Google's icon column; an album has none, so there the page starts beside the menu.
        boolean inside = tiles && album();
        FrameLayout.LayoutParams page = (FrameLayout.LayoutParams) web.getLayoutParams();
        int left = inside ? dp(RAIL) : 0, top = tiles && !inside ? -dp(HEADER) : 0;
        int bottom = viewing ? 0 : dp(32);
        if (page.leftMargin != left || page.topMargin != top || page.bottomMargin != bottom) {
            page.bottomMargin = bottom;
            page.leftMargin = left;
            page.topMargin = top;
            web.setLayoutParams(page);
        }
        if (viewing && bar.hasFocus()) web.requestFocus();
        hint.setVisibility(viewing ? View.GONE : View.VISIBLE);
        bar.setVisibility(tiles ? View.VISIBLE : View.GONE);
        cursor.setVisibility(tiles || viewing ? View.GONE : View.VISIBLE);
        hint.setText(tiles ? HINT_TILES : HINT_CURSOR);
        if (tiles) web.evaluateJavascript(nav + ";__tv.hide(false)", null);
        else web.evaluateJavascript((viewing ? nav + ";" : "window.__tv&&") + "__tv.hide(true)", null);
    }

    private void jump(int dx, int dy) {
        int now = ++resting;
        web.evaluateJavascript(nav + ";__tv.go(" + dx + "," + dy + ")+' '+__tv.count()", result -> {
            Log.d("MinhasFotos", "go " + dx + "," + dy + " -> " + result);
            if (result == null) return;
            if (result.startsWith("\"menu")) bar.getChildAt(0).requestFocus();
            else if (result.startsWith("\"none")) hint.setText("Carregando… Se não aparecer, aperte Voltar.");
            else hint.setText(result.startsWith("\"link") ? "OK: abrir" : HINT_TILES);
            // Resting on a video: have its beginning ready for OK.
            web.postDelayed(() -> {
                if (now == resting && !photo.open() && tiles()) web.evaluateJavascript(nav + ";[__tv.film()]", found -> {
                    String film = address(found);
                    if (now == resting && !photo.open() && !film.isEmpty()) photo.ahead(film);
                });
            }, 350);
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        web.onResume();
    }

    @Override
    protected void onPause() {
        super.onPause();
        photo.stopVideo();
        photo.ahead("");   // a video stops with the screen
        web.onPause();
        CookieManager.getInstance().flush();
    }

    @Override
    protected void onDestroy() {
        photo.destroy();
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
        if (photo.open()) return view(event, down) || super.dispatchKeyEvent(event);
        if (viewing()) return watch(event, down) || super.dispatchKeyEvent(event);
        if (tiles()) {
            switch (event.getKeyCode()) {
                case KeyEvent.KEYCODE_DPAD_LEFT: if (down) jump(-1, 0); return true;
                case KeyEvent.KEYCODE_DPAD_RIGHT: if (down) jump(1, 0); return true;
                case KeyEvent.KEYCODE_DPAD_UP: if (down) jump(0, -1); return true;
                case KeyEvent.KEYCODE_DPAD_DOWN: if (down) jump(0, 1); return true;
                case KeyEvent.KEYCODE_DPAD_CENTER:
                    if (down && event.getRepeatCount() == 0) held = true;
                    if (!down && held) {
                        held = false;
                        web.evaluateJavascript(nav + ";__tv.kind()", kind -> {
                            if ("\"photo\"".equals(kind)) step(0);
                            else web.evaluateJavascript(nav + ";__tv.ok()", null);
                        });
                    }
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
                if (down && event.getRepeatCount() == 0) held = true;
                if (!down && held && !event.isCanceled()) click();
                if (!down) held = false;
                return true;
            default:
                return super.dispatchKeyEvent(event);
        }
    }

    /** The remote while the app shows a photo. A held arrow goes on as fast as the photos come. */
    private boolean view(KeyEvent event, boolean down) {
        switch (event.getKeyCode()) {
            case KeyEvent.KEYCODE_DPAD_LEFT: if (down && calm(event)) step(-1); return true;
            case KeyEvent.KEYCODE_DPAD_RIGHT: if (down && calm(event)) step(1); return true;
            case KeyEvent.KEYCODE_DPAD_CENTER:
                if (down && event.getRepeatCount() == 0) held = true;
                if (!down && held && isVideo) {
                    if (photo.filming()) photo.toggle();
                    else photo.play(this::onGoogle);
                }
                if (!down) held = false;
                return true;
            case KeyEvent.KEYCODE_BACK:
                if (!down && !event.isCanceled()) {
                    photo.close();
                    stepping++;
                    busy = false;
                    queued = 0;
                }
                return true;
            case KeyEvent.KEYCODE_DPAD_UP:
            case KeyEvent.KEYCODE_DPAD_DOWN:
                return true;
            default:
                return false;
        }
    }

    private static boolean calm(KeyEvent event) {
        return event.getRepeatCount() % 5 == 0;
    }

    /** To the photo d places on in the grid below, 0 for the selected one. */
    private void step(int d) {
        if (d == 0) queued = 0;
        else if (busy) {
            queued = d;   // one press ahead is remembered, not a whole row of them
            return;
        }
        busy = true;
        step(d, 0, ++stepping);
    }

    private void step(int d, int tries, int turn) {
        web.evaluateJavascript(nav + ";__tv.step(" + d + ")", result -> {
            if (turn != stepping || isDestroyed()) return;   // closed meanwhile
            String state = "", address = "", coming = "";
            List<String> ahead = new ArrayList<>();
            try {
                JSONArray r = new JSONArray(result);
                state = r.optString(0);
                address = r.optString(1);
                isVideo = r.optBoolean(2);
                coming = google(Uri.parse(r.optString(4))) ? r.optString(4) : "";
                JSONArray more = r.optJSONArray(3);
                for (int i = 0; more != null && i < more.length(); i++) {
                    if (google(Uri.parse(more.getString(i)))) ahead.add(more.getString(i));
                }
            } catch (org.json.JSONException | NullPointerException nothing) {
                // handled as the end
            }
            if ((state.equals("wait") || state.equals("lost")) && tries < 20) {   // the grid below is still loading
                web.postDelayed(() -> step(d, tries + 1, turn), 150);
                return;
            }
            busy = false;
            Log.d("MinhasFotos", "step " + d + " -> " + state + " tries " + tries + " ahead " + ahead.size() + " video " + isVideo);
            if (state.equals("ok") && google(Uri.parse(address))) {
                photo.show(address, ahead, d, isVideo ? "" : d == 0 ? "Esquerda e direita: trocar    Voltar: fechar" : "");
                String film = isVideo ? address : coming;
                web.postDelayed(() -> {
                    if (turn == stepping && photo.open()) photo.ahead(film);
                }, isVideo ? 0 : 300);
                // Plays by itself, unless it is only passed by on the way to another photo.
                if (isVideo) web.postDelayed(() -> {
                    if (turn == stepping && photo.open() && !photo.filming()) photo.play(this::onGoogle);
                }, d == 0 ? 0 : 500);
            } else if (photo.open()) {
                photo.note(d < 0 ? "Esta é a primeira" : "Não há mais fotos", true);
            }
            int next = queued;
            queued = 0;
            if (next != 0 && photo.open()) step(next);
        });
    }

    /** A video the app cannot play itself: on Google's page, slower but with Google's own player. */
    private void onGoogle() {
        Log.d("MinhasFotos", "video on Google's page");
        photo.close();
        web.evaluateJavascript(nav + ";__tv.ok()", null);
    }

    /** A video is on Google's own page. An arrow goes back to the grid below and on from there in the app's viewer. */
    private boolean watch(KeyEvent event, boolean down) {
        switch (event.getKeyCode()) {
            case KeyEvent.KEYCODE_DPAD_LEFT:
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                if (down && event.getRepeatCount() == 0 && resume == 0) {
                    resume = event.getKeyCode() == KeyEvent.KEYCODE_DPAD_LEFT ? -1 : 1;
                    back();
                }
                return true;
            case KeyEvent.KEYCODE_DPAD_UP:
            case KeyEvent.KEYCODE_DPAD_DOWN:
                return true;
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:
                if (down && event.getRepeatCount() == 0) web.evaluateJavascript(nav + ";__tv.play()", null);
                return true;
            default:
                return false;
        }
    }

    /** The page's own way back: WebView does not count the pages it opened by script, so canGoBack() says no. */
    private void back() {
        String from = web.getUrl();
        web.evaluateJavascript("history.back()", null);
        web.postDelayed(() -> {
            if (isDestroyed() || from == null || !from.equals(web.getUrl())) return;
            Log.d("MinhasFotos", "no way back");
            resume = 0;
            open(album() && !viewing() ? HOME + "albums" : HOME);
        }, 2000);
    }

    /** Plays the video just opened as soon as the page has it. */
    private void start(int tries, int turn) {
        if (turn != starting || isDestroyed() || !viewing() || tries > 30) return;
        web.evaluateJavascript(nav + ";__tv.start()", result -> {
            if ("\"playing\"".equals(result)) Log.d("MinhasFotos", "video playing, tries " + tries);
            else web.postDelayed(() -> start(tries + 1, turn), 400);
        });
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

    /** The one address in a script's answer, "" when there is none or it is not Google's. */
    private static String address(String result) {
        try {
            String address = new JSONArray(result).optString(0);
            return google(Uri.parse(address)) ? address : "";
        } catch (org.json.JSONException | NullPointerException nothing) {
            return "";
        }
    }

    static boolean google(Uri uri) {
        String host = uri.getHost();
        if (host == null || !"https".equals(uri.getScheme())) return false;
        host = "." + host.toLowerCase(Locale.ROOT);
        return host.endsWith(".google.com") || host.endsWith(".google.com.br")
                || host.endsWith(".googleusercontent.com") || host.endsWith(".youtube.com");
    }

    @Override
    public void onBackPressed() {
        if (bar.hasFocus()) {
            finish();   // not back through the sign-in pages
        } else if (wantsCursor) {
            wantsCursor = false;
            mode();
        } else if (viewing()) {
            back();
        } else if (tiles() && album()) {
            back();
        } else if (tiles()) {
            bar.getChildAt(0).requestFocus();
        } else if (web.canGoBack()) {
            web.goBack();
        } else {
            finish();
        }
    }

    private static String all(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] part = new byte[8192];
        for (int n; (n = in.read(part)) > 0; ) out.write(part, 0, n);
        return out.toString("UTF-8");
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
