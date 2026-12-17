package br.isaque.fotostv;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** The photos on the TV as thumbnails. OK on one: keep only it on Home, or take it off the TV. */
public class GalleryActivity extends Activity {
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    /** At most 50 pictures of 320x180 in 16-bit colour: under 6 MB. */
    private final Map<String, Bitmap> thumbs = new HashMap<>();
    private final Adapter adapter = new Adapter();
    private List<String> names = new ArrayList<>();
    private String pinned = "";
    private boolean resumed;
    private Store store;
    private TextView title;
    private Button limit, rotate;
    private GridView grid;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        store = new Store(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF10151C);
        root.setPadding(dp(40), dp(24), dp(40), 0);

        LinearLayout top = new LinearLayout(this);
        top.setGravity(android.view.Gravity.CENTER_VERTICAL);
        title = new TextView(this);
        title.setTextColor(0xFFFFFFFF);
        title.setTextSize(22);
        top.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        rotate = button(top, () -> change(() -> store.unpin()));
        rotate.setText("Voltar a trocar as fotos");
        limit = button(top, this::chooseLimit);
        root.addView(top, new LinearLayout.LayoutParams(-1, dp(56)));

        grid = new GridView(this);
        grid.setNumColumns(4);
        grid.setHorizontalSpacing(dp(10));
        grid.setVerticalSpacing(dp(10));
        grid.setPadding(0, dp(8), 0, dp(24));
        grid.setClipToPadding(false);
        grid.setDrawSelectorOnTop(true);
        GradientDrawable ring = new GradientDrawable();
        ring.setStroke(dp(4), 0xFFFFC93C);
        ring.setCornerRadius(dp(4));
        StateListDrawable selector = new StateListDrawable();
        selector.addState(new int[]{android.R.attr.state_focused}, ring);
        selector.addState(new int[0], new ColorDrawable(0));
        grid.setSelector(selector);
        grid.setAdapter(adapter);
        grid.setOnItemClickListener((parent, view, position, id) -> ask(names.get(position)));
        root.addView(grid, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(root);
        show();
        if (names.isEmpty()) limit.requestFocus();
        else grid.requestFocus();
    }

    private Button button(LinearLayout parent, Runnable action) {
        Button b = new Button(this);
        MainActivity.style(b);
        b.setTextSize(15);
        b.setOnClickListener(v -> action.run());
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, -2);
        p.setMarginStart(dp(12));
        parent.addView(b, p);
        return b;
    }

    private void show() {
        names = store.names();
        pinned = store.pinned();
        thumbs.keySet().retainAll(names);
        int max = store.limit();
        title.setText(names.isEmpty() ? "Nenhuma foto na TV ainda"
                : names.size() + " de " + max + " fotos. " + (pinned.isEmpty()
                ? "Aperte OK em uma para escolher." : "Wallpaper definido."));
        limit.setText("Guardar até " + max);
        rotate.setVisibility(pinned.isEmpty() ? View.GONE : View.VISIBLE);
        adapter.notifyDataSetChanged();
    }

    private interface Change {
        void run() throws IOException;
    }

    private void change(Change change) {
        worker.execute(() -> {
            String problem = null;
            try {
                change.run();
            } catch (IOException | RuntimeException e) {
                problem = "Não deu certo. Tente de novo.";
            }
            String text = problem;
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                Store.dirty = true;
                show();
                if (resumed) MainActivity.refreshHome(this);
                if (text != null) title.setText(text);
                if (names.isEmpty()) limit.requestFocus();
                else grid.requestFocus();
            });
        });
    }

    private void ask(String name) {
        boolean only = name.equals(pinned);
        String[] choices = {only ? "Voltar a trocar as fotos" : "Definir Wallpaper", "Tirar da TV", "Cancelar"};
        new AlertDialog.Builder(this).setTitle("O que fazer com esta foto?").setItems(choices, (d, which) -> {
            if (which == 0 && only) change(() -> store.unpin());
            else if (which == 0) change(() -> store.pin(name));
            else if (which == 1) confirm("Tirar esta foto da TV?", "Ela continua no celular e no Google Fotos.",
                    () -> change(() -> store.delete(name)));
        }).show();
    }

    private void chooseLimit() {
        String[] choices = new String[Store.LIMITS.length];
        for (int i = 0; i < choices.length; i++) choices[i] = "Até " + Store.LIMITS[i] + " fotos";
        new AlertDialog.Builder(this).setTitle("Quando encher, a mais antiga sai").setItems(choices, (d, which) -> {
            int max = Store.LIMITS[which], extra = names.size() - max;
            Runnable set = () -> change(() -> store.setLimit(max));
            if (extra > 0) confirm("Isso tira da TV as " + extra + " mais antigas", "Elas continuam no celular e no Google Fotos.", set);
            else set.run();
        }).show();
    }

    private void confirm(String question, String detail, Runnable yes) {
        new AlertDialog.Builder(this).setTitle(question + " " + detail).setItems(new String[]{"Cancelar", "Tirar da TV"},
                (d, which) -> {
                    if (which == 1) yes.run();
                }).show();
    }

    /** The remote's Home button: Home has to be started afresh to see the change. Back is handled by the screen below. */
    @Override
    protected void onUserLeaveHint() {
        super.onUserLeaveHint();
        if (Store.dirty) {
            MainActivity.freshHome(this);
            finish();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        if (Store.dirty) MainActivity.refreshHome(this);
    }

    @Override
    protected void onPause() {
        super.onPause();
        resumed = false;
    }

    @Override
    protected void onDestroy() {
        worker.shutdown();
        super.onDestroy();
    }

    private void load(String name) {
        worker.execute(() -> {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inSampleSize = 4;
            o.inPreferredConfig = Bitmap.Config.RGB_565;
            Bitmap thumb = null;
            try (InputStream in = store.open(name)) {
                if (in != null) thumb = BitmapFactory.decodeStream(in, null, o);
            } catch (IOException gone) {
                // an empty tile: it can still be taken off the list
            }
            Bitmap done = thumb;
            runOnUiThread(() -> {
                if (done == null || isDestroyed()) return;
                thumbs.put(name, done);
                adapter.notifyDataSetChanged();
            });
        });
    }

    private final class Adapter extends BaseAdapter {
        private final java.util.Set<String> asked = new java.util.HashSet<>();

        @Override public int getCount() { return names.size(); }
        @Override public Object getItem(int position) { return names.get(position); }
        @Override public long getItemId(int position) { return position; }

        @Override
        public View getView(int position, View old, ViewGroup parent) {
            FrameLayout tile = (FrameLayout) old;
            if (tile == null) {
                tile = new FrameLayout(GalleryActivity.this);
                int width = (getResources().getDisplayMetrics().widthPixels - dp(80 + 30)) / 4;
                tile.setLayoutParams(new GridView.LayoutParams(-1, width * 9 / 16));
                tile.setBackgroundColor(0xFF232C38);
                ImageView image = new ImageView(GalleryActivity.this);
                image.setScaleType(ImageView.ScaleType.CENTER_CROP);
                tile.addView(image, new FrameLayout.LayoutParams(-1, -1));
                TextView mark = new TextView(GalleryActivity.this);
                mark.setText("Wallpaper atual");
                mark.setTextSize(13);
                mark.setTextColor(0xFF000000);
                mark.setBackgroundColor(0xFFFFC93C);
                mark.setPadding(dp(8), dp(2), dp(8), dp(2));
                tile.addView(mark, new FrameLayout.LayoutParams(-2, -2));
            }
            String name = names.get(position);
            ((ImageView) tile.getChildAt(0)).setImageBitmap(thumbs.get(name));
            tile.getChildAt(0).setAlpha(pinned.isEmpty() || name.equals(pinned) ? 1f : .45f);
            tile.getChildAt(1).setVisibility(name.equals(pinned) ? View.VISIBLE : View.GONE);
            if (!thumbs.containsKey(name) && asked.add(name)) load(name);
            return tile;
        }
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
