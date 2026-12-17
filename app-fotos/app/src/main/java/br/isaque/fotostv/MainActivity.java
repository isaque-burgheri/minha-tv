package br.isaque.fotostv;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.IOException;
import java.io.InputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.security.SecureRandom;
import java.util.Collections;
import java.util.List;

/** One screen: a big QR code. The server runs only while this screen is visible. */
public class MainActivity extends Activity implements PhotoServer.Listener {
    private static final long IDLE_MS = 10 * 60_000L;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable idle = this::goHome;
    private Store store;
    private PhotoServer server;
    private QrView qr;
    private TextView title, steps, address;
    private Button button, gallery;
    private boolean opening;
    private ImageView preview;
    private boolean changed;
    private int received;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        store = new Store(this);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFF10151C);
        preview = new ImageView(this);
        preview.setScaleType(ImageView.ScaleType.CENTER_CROP);
        preview.setAlpha(0.35f);
        root.addView(preview, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(56), dp(32), dp(56), dp(32));
        qr = new QrView(this);
        row.addView(qr, new LinearLayout.LayoutParams(dp(340), dp(340)));

        LinearLayout words = new LinearLayout(this);
        words.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams wide = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        wide.setMarginStart(dp(48));
        title = label(words, 34, 0xFFFFFFFF);
        steps = label(words, 24, 0xFFE3E8EF);
        steps.setLineSpacing(dp(8), 1);
        button = new Button(this);
        style(button);
        button.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        button.setOnClickListener(v -> {
            if (changed) goHome();
            else open(GoogleActivity.class);
        });
        LinearLayout.LayoutParams wrap = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        wrap.bottomMargin = dp(16);
        words.addView(button, wrap);
        gallery = new Button(this);
        style(gallery);
        gallery.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        gallery.setText("Ver ou apagar as fotos da TV");
        gallery.setOnClickListener(v -> open(GalleryActivity.class));
        words.addView(gallery, new LinearLayout.LayoutParams(wrap));
        address = label(words, 14, 0xFF9AA5B4);
        row.addView(words, wide);
        root.addView(row, new FrameLayout.LayoutParams(-1, -1));
        setContentView(root);
    }

    private TextView label(LinearLayout parent, int sp, int color) {
        TextView text = new TextView(this);
        text.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        text.setTextColor(color);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.bottomMargin = dp(20);
        parent.addView(text, p);
        return text;
    }

    @Override
    protected void onStart() {
        super.onStart();
        received = 0;
        preview.setImageDrawable(null);
        onRequest();
        button.setVisibility(store.allowed() ? View.VISIBLE : View.GONE);
        gallery.setVisibility(button.getVisibility());
        opening = false;
        changed |= Store.dirty;
        button.setText(changed ? "Ver na tela inicial" : "Ou abrir o Google Fotos aqui na TV");
        button.requestFocus();
        if (!store.allowed()) {
            problem("Falta liberar o app", "É uma vez só, feito pelo computador.\nPeça ajuda a quem instalou.");
            return;
        }
        String ip = localAddress();
        if (ip == null) {
            problem("A TV está sem rede", "Ligue o Wi-Fi ou o cabo da TV e abra este app de novo.");
            return;
        }
        String token = token();
        try (InputStream page = getAssets().open("page.html")) {
            server = new PhotoServer(token, PhotoServer.all(page), store, this);
        } catch (IOException e) {
            problem("Não deu para começar", "Feche este app e abra de novo.");
            return;
        }
        String url = "http://" + ip + ":" + server.port() + "/" + token + "/";
        qr.setVisibility(View.VISIBLE);
        qr.setText(url);
        title.setText("Coloque suas fotos na TV");
        steps.setText("1.  Aponte a câmera para o código\n"
                + "2.  Toque no link que aparecer\n3.  Toque em Escolher fotos");
        address.setText("O celular precisa estar no mesmo Wi-Fi da TV.\n" + url);
    }

    private void problem(String what, String how) {
        qr.setVisibility(View.GONE);
        title.setText(what);
        steps.setText(how);
        address.setText("");
    }

    @Override
    protected void onStop() {
        super.onStop();
        handler.removeCallbacks(idle);
        if (server != null) server.close();
        server = null;
    }

    /** The Home button was pressed: the new photos have to show there too. */
    @Override
    protected void onUserLeaveHint() {
        super.onUserLeaveHint();
        if (changed && !opening) goHome();
    }

    private void open(Class<? extends Activity> screen) {
        opening = true;
        startActivity(new Intent(this, screen));
    }

    @Override
    public void onBackPressed() {
        goHome();
    }

    /** Home reads its wallpapers when it is created, so after a change it is started afresh. */
    private void goHome() {
        if (changed) {
            changed = false;
            freshHome(this);
        }
        finish();
    }

    static void freshHome(Activity from) {
        Store.dirty = false;
        try {
            from.startActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                    .setClassName("com.gathin.tvhome", "com.gathin.tvhome.MainActivity")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
        } catch (ActivityNotFoundException | SecurityException ignored) {
            // closing is enough: the system goes back to its own Home
        }
    }

    /**
     * The same while this app stays in front. Leaving with the remote's Home button is too late: Android refuses an
     * app's activity starts right after that press (app switches are off), and Home kept the old photo. So Home is
     * cleared right after the change, under this screen, and is built anew when it is next seen.
     */
    static void refreshHome(Activity from) {
        Intent home = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                .setClassName("com.gathin.tvhome", "com.gathin.tvhome.MainActivity")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK
                        | Intent.FLAG_ACTIVITY_NO_ANIMATION | Intent.FLAG_ACTIVITY_NO_USER_ACTION);
        Intent back = new Intent(from, from.getClass())
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP
                        | Intent.FLAG_ACTIVITY_NO_ANIMATION | Intent.FLAG_ACTIVITY_NO_USER_ACTION);
        try {
            from.startActivities(new Intent[]{home, back});
            Store.dirty = false;
        } catch (ActivityNotFoundException | SecurityException ignored) {
            // stays dirty: tried again on the way out
        }
    }

    /** Ten minutes without a request and the screen, with its server, closes by itself. */
    @Override
    public void onRequest() {
        handler.removeCallbacks(idle);
        handler.postDelayed(idle, IDLE_MS);
    }

    @Override
    public void onChanged(boolean added) {
        Bitmap newest = null;
        List<String> names = store.names();
        if (added && !names.isEmpty()) {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inSampleSize = 2;
            try (InputStream in = store.open(names.get(0))) {
                newest = BitmapFactory.decodeStream(in, null, o);
            } catch (IOException ignored) {
                // only the preview is missing
            }
        }
        Bitmap shown = newest;
        handler.post(() -> {
            changed = true;
            Store.dirty = true;
            // Only in front: the server is closed as soon as this screen is hidden.
            if (server != null) refreshHome(this);
            button.setText("Ver na tela inicial");
            if (!added) return;
            received++;
            preview.setImageBitmap(shown);
            title.setText(received == 1 ? "Chegou 1 foto!" : "Chegaram " + received + " fotos!");
            steps.setText("A última já é o wallpaper. Aperte OK no controle para ver.");
        });
    }

    /** Yellow when selected: the stock grey-on-grey is hard to see from the sofa. */
    static void style(Button b) {
        b.setAllCaps(false);
        b.setBackgroundColor(0xFF2F3B4A);
        b.setTextColor(0xFFFFFFFF);
        int pad = Math.round(16 * b.getResources().getDisplayMetrics().density);
        b.setPadding(pad, 0, pad, 0);
        b.setOnFocusChangeListener((v, on) -> {
            b.setBackgroundColor(on ? 0xFFFFC93C : 0xFF2F3B4A);
            b.setTextColor(on ? 0xFF000000 : 0xFFFFFFFF);
        });
    }

    private static String token() {
        String letters = "abcdefghjkmnpqrstuvwxyz23456789";
        SecureRandom random = new SecureRandom();
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < 12; i++) s.append(letters.charAt(random.nextInt(letters.length())));
        return s.toString();
    }

    /** The TV's address at home: cable or Wi-Fi, never a VPN. */
    private static String localAddress() {
        try {
            for (NetworkInterface n : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!n.isUp() || !(n.getName().startsWith("eth") || n.getName().startsWith("wlan"))) continue;
                for (InetAddress a : Collections.list(n.getInetAddresses())) {
                    if (a instanceof Inet4Address && a.isSiteLocalAddress()) return a.getHostAddress();
                }
            }
        } catch (IOException ignored) {
            // no network
        }
        return null;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
