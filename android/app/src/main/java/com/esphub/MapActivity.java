package com.esphub;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static android.view.ViewGroup.LayoutParams.MATCH_PARENT;
import static android.view.ViewGroup.LayoutParams.WRAP_CONTENT;

/**
 * Layar Peta: peta yang diimpor (GeoJSON / KML / KMZ / GeoPDF, disimpan di HP, tanpa internet),
 * lokasi sensor GPS dari ESP yang tersambung (GET /gps), lokasi HP, dan titik yang ditambahkan
 * pengguna, yang bisa disimpan sebagai peta baru.
 */
public class MapActivity extends Activity {

    private static final int PICK = 7, REQ_LOC = 8, REQ_NOTIF = 9;
    private static final long POLL_MS = 2000, POLL_SLOW_MS = 10000, PHONE_STALE_MS = 15000;
    private static final int TAB_MAP = 0, TAB_LAYERS = 1, TAB_PINS = 2;
    private static final String[] TAB_TITLES = {"Peta", "Daftar peta", "Titik"};

    private Downloader dl;
    private MapView map;
    private TextView title, sub, sensorStatus, phoneStatus, editHint, addPinBtn, saveBtn, impBtn, pinDlBtn, layersLabel, pinsLabel;
    private FrameLayout content;
    private View mapPanel;
    private final View[] pages = new View[3];
    private final ImageView[] navIcons = new ImageView[3];
    private final TextView[] navLabels = new TextView[3];
    private LinearLayout layerList, pinList;
    private int tab = TAB_MAP;
    /** Lapisan PDF yang sedang dimuat dan perlu dipaskan ke layar setelah siap (Lihat di peta). */
    private String fitWhenLoaded;
    private Runnable afterNotifAsk;

    /** Titik hanya boleh ditambah bila akurasi GPS HP sebaik ini (meter) atau lebih baik. */
    static final float MAX_ACCURACY_M = 5f;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private boolean resumed, polling, busy;

    /** Semua lapisan (tampil + disembunyikan), urutan bawah -> atas. */
    private final List<GeoFile.Layer> layers = new ArrayList<>();
    private final Set<String> hidden = new HashSet<>();
    private final List<MapView.Pin> pins = new ArrayList<>();

    // lokasi HP
    private LocationManager lm;
    private boolean locAsked, listening;
    private Location phoneFix;
    private long phoneFixAt;

    @Override
    protected void attachBaseContext(Context base) {
        super.attachBaseContext(base);
        Configuration c = MainActivity.themeOverride(base);
        if (c != null) applyOverrideConfiguration(c);
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        dl = Downloader.get(this);
        lm = getSystemService(LocationManager.class);

        LinearLayout root = Ui.col(this);
        root.setFitsSystemWindows(true);

        LinearLayout header = Ui.row(this);
        header.setPadding(Ui.dp(this, Ui.S1), Ui.dp(this, Ui.S1), Ui.dp(this, Ui.S4), Ui.dp(this, Ui.S1));
        header.addView(Ui.iconButton(this, R.drawable.ic_back, "Kembali", v -> finish()));
        LinearLayout names = Ui.col(this);
        title = Ui.title(this, "Peta", 18);
        names.addView(title);
        sub = Ui.oneLine(Ui.text(this, "", 12, R.color.sub, false), TextUtils.TruncateAt.END);
        names.addView(sub);
        header.addView(names, Ui.weight(1));
        root.addView(header);
        root.addView(Ui.divider(this));

        content = new FrameLayout(this);  // halaman tab + tempat pesan konfirmasi
        pages[TAB_MAP] = buildMapPage();
        pages[TAB_LAYERS] = buildLayersPage();
        pages[TAB_PINS] = buildPinsPage();
        for (View p : pages) content.addView(p, new FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT));
        root.addView(content, new LinearLayout.LayoutParams(MATCH_PARENT, 0, 1));
        root.addView(Ui.divider(this));
        root.addView(buildNav());

        setContentView(root);
        MainActivity.applyBars(this);

        Set<String> h = prefs().getStringSet("hidden", null);
        if (h != null) hidden.addAll(h);
        emptyTrash();
        loadPins();
        map.setPins(pins);
        renderPins();
        restoreLastFix();
        showTab(b != null ? b.getInt("tab", TAB_MAP) : TAB_MAP, false);
        loadLayers();
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putInt("tab", tab);
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        dl.setHold(true);  // jangan putus otomatis selama peta dibuka
        if (!polling) { polling = true; main.post(poll); }
        startPhone();
    }

    @Override
    protected void onPause() {
        resumed = false;
        dl.setHold(false);
        stopPhone();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        main.removeCallbacksAndMessages(null);
        io.shutdownNow();
        super.onDestroy();
    }

    /** Kembali dari tab Lapisan/Titik ke tab Peta dulu, baru keluar. */
    @Override
    public void onBackPressed() {
        if (tab != TAB_MAP) showTab(TAB_MAP, true);
        else super.onBackPressed();
    }

    // ------------------------------------------------------------------ susunan layar

    /** Tab Peta: peta penuh, tombol mengambang (lokasi, semua), panel status + Tambah titik di bawah. */
    private View buildMapPage() {
        LinearLayout col = Ui.col(this);
        FrameLayout box = new FrameLayout(this);
        map = new MapView(this);
        map.setOnTap(this::onMapTap);
        box.addView(map);
        LinearLayout fabs = Ui.col(this);
        fabs.addView(fab(R.drawable.ic_my_location, "Ke lokasi sensor atau HP", v -> goToLocation()));
        fabs.addView(fab(R.drawable.ic_fit, "Tampilkan semua", v -> map.fitAll()), Ui.margins(this, 0, Ui.S2, 0, 0));
        FrameLayout.LayoutParams fp = new FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.TOP | Gravity.END);
        int m = Ui.dp(this, Ui.S3);
        fp.setMargins(m, m, m, m);
        box.addView(fabs, fp);
        col.addView(box, new LinearLayout.LayoutParams(MATCH_PARENT, 0, 1));

        col.addView(Ui.divider(this));
        LinearLayout panel = Ui.col(this);
        panel.setBackgroundColor(Ui.color(this, R.color.card));
        panel.setPadding(Ui.dp(this, Ui.S4), Ui.dp(this, Ui.S3), Ui.dp(this, Ui.S4), Ui.dp(this, Ui.S4));
        sensorStatus = Ui.text(this, "", 13, R.color.sub, false);
        phoneStatus = Ui.text(this, "", 13, R.color.sub, false);
        panel.addView(sensorStatus);
        panel.addView(phoneStatus);
        editHint = Ui.text(this, "", 13, R.color.text, false);
        panel.addView(editHint, Ui.margins(this, 0, Ui.S2, 0, 0));
        addPinBtn = Ui.button(this, "Tambah titik di posisi saya", true, R.drawable.ic_pin);
        addPinBtn.setOnClickListener(v -> addPinHere());
        panel.addView(addPinBtn, Ui.margins(this, 0, Ui.S3, 0, 0));
        mapPanel = panel;
        col.addView(panel, Ui.lp(MATCH_PARENT, WRAP_CONTENT));
        return col;
    }

    /** Tombol bulat kecil di atas peta. Bayangan tipis karena memang mengambang di atas peta. */
    private ImageView fab(int icon, String desc, View.OnClickListener l) {
        ImageView v = Ui.iconButton(this, icon, desc, l);
        GradientDrawable g = Ui.round(this, R.color.card, 12);
        g.setStroke(Ui.dp(this, 1), Ui.color(this, R.color.line));
        v.setBackground(new RippleDrawable(ColorStateList.valueOf(Ui.color(this, R.color.press)), g, null));
        v.setElevation(Ui.dp(this, 2));
        int p = Ui.dp(this, 10);
        v.setPadding(p, p, p, p);
        v.setLayoutParams(Ui.lp(Ui.dp(this, 44), Ui.dp(this, 44)));
        return v;
    }

    private ScrollView scrollPage(LinearLayout body) {
        ScrollView s = new ScrollView(this);
        s.setFillViewport(true);
        body.setPadding(Ui.dp(this, Ui.S4), Ui.dp(this, Ui.S4), Ui.dp(this, Ui.S4), Ui.dp(this, Ui.S5));
        s.addView(body);
        return s;
    }

    private TextView section() {
        TextView t = Ui.text(this, "", 13, R.color.sub, true);
        t.setPadding(Ui.dp(this, Ui.S1), Ui.dp(this, Ui.S5), 0, Ui.dp(this, Ui.S2));
        return t;
    }

    private View buildLayersPage() {
        LinearLayout body = Ui.col(this);
        impBtn = Ui.button(this, "Impor peta", true, R.drawable.ic_add);
        impBtn.setOnClickListener(v -> pickFile());
        body.addView(impBtn, Ui.lp(MATCH_PARENT, WRAP_CONTENT));
        body.addView(Ui.text(this, "GeoJSON, KML, KMZ, atau GeoPDF. Peta disimpan di HP, jadi tetap tampil tanpa internet.",
                13, R.color.sub, false), Ui.margins(this, Ui.S1, Ui.S2, Ui.S1, 0));
        layersLabel = section();
        body.addView(layersLabel);
        layerList = Ui.col(this);
        body.addView(layerList);
        return scrollPage(body);
    }

    private View buildPinsPage() {
        LinearLayout body = Ui.col(this);
        LinearLayout acts = Ui.row(this);
        pinDlBtn = Ui.button(this, "Unduh titik", true, R.drawable.ic_download);
        pinDlBtn.setOnClickListener(v -> askDownloadPins());
        acts.addView(pinDlBtn, Ui.weight(1));
        acts.addView(Ui.gap(this, Ui.S2));
        saveBtn = Ui.button(this, "Simpan jadi peta", false, R.drawable.ic_map);
        saveBtn.setOnClickListener(v -> askSave());
        acts.addView(saveBtn, Ui.weight(1));
        body.addView(acts);
        body.addView(Ui.text(this, "Unduh titik: data GeoJSON atau CSV. Simpan jadi peta: peta yang tampil + titik menjadi satu file peta baru.",
                13, R.color.sub, false), Ui.margins(this, Ui.S1, Ui.S2, Ui.S1, 0));
        pinsLabel = section();
        body.addView(pinsLabel);
        pinList = Ui.col(this);
        body.addView(pinList);
        return scrollPage(body);
    }

    /** Bilah navigasi bawah: Peta / Lapisan / Titik. Tab aktif: ikon beraksen di atas latar aksen pudar + label tebal. */
    private View buildNav() {
        LinearLayout nav = Ui.row(this);
        nav.setBackgroundColor(Ui.color(this, R.color.card));
        nav.setPadding(0, Ui.dp(this, Ui.S2), 0, Ui.dp(this, Ui.S2));
        int[] icons = {R.drawable.ic_map, R.drawable.ic_layers, R.drawable.ic_pin};
        String[] names = {"Peta", "Daftar peta", "Titik"};
        for (int i = 0; i < 3; i++) {
            final int idx = i;
            LinearLayout item = Ui.col(this);
            item.setGravity(Gravity.CENTER_HORIZONTAL);
            item.setMinimumHeight(Ui.dp(this, 56));
            item.setBackground(Ui.pressable(this, true));
            item.setContentDescription(names[i]);
            ImageView ic = new ImageView(this);
            ic.setImageResource(icons[i]);
            int ph = Ui.dp(this, 16), pv = Ui.dp(this, 4);
            ic.setPadding(ph, pv, ph, pv);
            item.addView(ic, Ui.lp(Ui.dp(this, 56), Ui.dp(this, 32)));
            TextView lab = Ui.text(this, names[i], 12, R.color.sub, false);
            lab.setGravity(Gravity.CENTER);
            item.addView(lab, Ui.margins(this, 0, Ui.S1, 0, 0));
            item.setOnClickListener(v -> {
                if (idx == tab) return;
                v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                showTab(idx, true);
            });
            Ui.pressFeel(item, 0.94f);
            navIcons[i] = ic;
            navLabels[i] = lab;
            nav.addView(item, Ui.weight(1));
        }
        return nav;
    }

    private void showTab(int t, boolean animate) {
        int prev = tab;
        tab = t;
        for (int i = 0; i < 3; i++) {
            boolean on = i == t;
            navIcons[i].setImageTintList(ColorStateList.valueOf(Ui.color(this, on ? R.color.accent : R.color.text)));
            navIcons[i].setBackground(on ? Ui.round(this, R.color.accentTint, 16) : null);
            navLabels[i].setTextColor(Ui.color(this, on ? R.color.accent : R.color.sub));
            navLabels[i].setTypeface(null, on ? android.graphics.Typeface.BOLD : android.graphics.Typeface.NORMAL);
            ((View) navIcons[i].getParent()).setSelected(on);
            pages[i].setVisibility(on ? View.VISIBLE : View.GONE);
        }
        title.setText(TAB_TITLES[t]);
        updateSub();
        if (!animate || prev == t) return;
        Ui.pop(navIcons[t]);
        View p = pages[t];
        if (Ui.motion()) {
            p.setAlpha(0f);
            p.animate().alpha(1f).setDuration(160).start();
        }
        if (t == TAB_LAYERS) revealRows(layerList);
        else if (t == TAB_PINS) revealRows(pinList);
    }

    /** Baris daftar muncul berurutan saat tab dibuka. */
    private void revealRows(LinearLayout list) {
        for (int i = 0; i < list.getChildCount(); i++) {
            View r = list.getChildAt(i);
            Ui.hideForReveal(r);
            Ui.reveal(r, Math.min(i, 6) * 40L);
        }
    }

    /** Kartu daftar dengan efek tekan. */
    private LinearLayout card() {
        LinearLayout c = Ui.col(this);
        c.setBackground(Ui.round(this, R.color.card, 14));
        c.setForeground(Ui.pressable(this, false));
        c.setClipToOutline(true);
        return c;
    }

    /** Tombol teks kecil di kartu (Lihat di peta, Unduh, Hapus), ikon setinggi baris teks. */
    private TextView action(String s, int icon, int colorRes, View.OnClickListener l) {
        TextView t = Ui.text(this, s, 14, colorRes, true);
        ColorStateList cs = new ColorStateList(new int[][]{{-android.R.attr.state_enabled}, {}},
                new int[]{Ui.color(this, R.color.disabledText), Ui.color(this, colorRes)});
        t.setTextColor(cs);
        t.setCompoundDrawableTintList(cs);
        t.setLetterSpacing(-0.01f);
        t.setSingleLine(true);
        t.setGravity(Gravity.CENTER_VERTICAL);
        t.setMinHeight(Ui.dp(this, 40));
        t.setPadding(Ui.dp(this, Ui.S3), 0, Ui.dp(this, Ui.S3), 0);
        t.setBackground(Ui.pressable(this, false));
        Ui.setIcon(t, icon);
        Ui.pressFeel(t, 0.96f);
        t.setOnClickListener(l);
        return t;
    }

    private View emptyCard(String msg, String actionText, View.OnClickListener l) {
        LinearLayout c = Ui.col(this);
        c.setBackground(Ui.round(this, R.color.card, 14));
        c.setPadding(Ui.dp(this, Ui.S4), Ui.dp(this, Ui.S4), Ui.dp(this, Ui.S4), Ui.dp(this, Ui.S3));
        c.addView(Ui.text(this, msg, 14, R.color.sub, false));
        if (actionText != null) {
            TextView a = action(actionText, 0, R.color.accent, l);
            a.setPadding(0, 0, Ui.dp(this, Ui.S3), 0);
            c.addView(a, Ui.margins(this, 0, Ui.S1, 0, 0));
        }
        return c;
    }

    // ------------------------------------------------------------------ lapisan peta

    private File mapsDir() {
        File d = new File(getFilesDir(), "maps");
        if (!d.isDirectory() && !d.mkdirs()) toast("Folder peta tidak bisa dibuat");
        return d;
    }

    /** Peta yang dihapus ditaruh di sini dulu supaya bisa diurungkan; dibersihkan saat layar Peta dibuka lagi. */
    private File trashDir() {
        File d = new File(getCacheDir(), "peta-terhapus");
        if (!d.isDirectory()) d.mkdirs();
        return d;
    }

    private void emptyTrash() {
        File[] old = trashDir().listFiles();
        if (old != null) for (File f : old) if (!f.delete()) f.deleteOnExit();
    }

    /** Baca semua peta yang pernah diimpor. PDF yang disembunyikan tidak digambar (hemat memori). */
    private void loadLayers() {
        sub.setText("Memuat peta…");
        Ui.loading(impBtn, true);
        io.execute(() -> {
            List<GeoFile.Layer> out = new ArrayList<>();
            List<String> bad = new ArrayList<>();
            File[] files = mapsDir().listFiles();
            if (files != null) {
                Arrays.sort(files);
                for (File f : files) {
                    try {
                        GeoFile.Layer l = hidden.contains(f.getName()) && isPdfFile(f) ? stub(f) : readFile(f);
                        out.add(l);
                    } catch (IOException | RuntimeException e) {
                        bad.add(displayName(f));
                    }
                }
            }
            main.post(() -> {
                if (isFinishing()) return;
                Ui.loading(impBtn, false);
                layers.clear();
                layers.addAll(out);
                applyLayers();
                map.fitAll();
                if (!bad.isEmpty()) snack(R.drawable.ic_error, R.color.err, "Tidak bisa dibaca: " + TextUtils.join(", ", bad));
            });
        });
    }

    private GeoFile.Layer readFile(File f) throws IOException {
        try (InputStream in = new FileInputStream(f)) {
            GeoFile.Layer l = readLayer(f, displayName(f), GeoFile.readLimited(in));
            l.file = f.getName();
            return l;
        }
    }

    private static boolean isPdfFile(File f) {
        byte[] head = new byte[1024];
        try (InputStream in = new FileInputStream(f)) {
            int n = in.read(head);
            return n > 4 && GeoPdf.isPdf(Arrays.copyOf(head, n));
        } catch (IOException e) {
            return false;
        }
    }

    /** Lapisan PDF tersembunyi: hanya nama, gambar dimuat saat ditampilkan lagi. */
    private static GeoFile.Layer stub(File f) {
        GeoFile.Layer l = new GeoFile.Layer();
        l.name = displayName(f);
        l.file = f.getName();
        l.isPdf = true;
        return l;
    }

    /** GeoPDF dikenali dari isinya, selain itu GeoJSON/KML/KMZ. */
    private static GeoFile.Layer readLayer(File f, String name, byte[] bytes) throws IOException {
        return GeoPdf.isPdf(bytes) ? GeoPdf.read(name, f, bytes) : GeoFile.read(name, bytes);
    }

    /** Nama file tersimpan = "<waktu>_<nama asli>". */
    private static String displayName(File f) {
        String n = f.getName();
        int u = n.indexOf('_');
        return u > 0 ? n.substring(u + 1) : n;
    }

    private GeoFile.Layer findLayer(String file) {
        for (GeoFile.Layer l : layers) if (l.file.equals(file)) return l;
        return null;
    }

    private List<GeoFile.Layer> visibleLayers() {
        List<GeoFile.Layer> v = new ArrayList<>();
        for (GeoFile.Layer l : layers) if (!hidden.contains(l.file) && !l.isEmpty()) v.add(l);
        return v;
    }

    private void applyLayers() {
        map.setLayers(visibleLayers());
        updateSub();
        renderLayers();
    }

    private void saveHidden() {
        prefs().edit().putStringSet("hidden", new HashSet<>(hidden)).apply();
    }

    private void updateSub() {
        if (sub == null) return;
        if (tab == TAB_PINS) {
            sub.setText(pins.isEmpty() ? "Belum ada titik" : pins.size() + " titik, tersimpan di HP");
            return;
        }
        int shown = 0;
        for (GeoFile.Layer l : layers) if (!hidden.contains(l.file)) shown++;
        if (layers.isEmpty()) { sub.setText("Belum ada peta diimpor"); return; }
        if (tab == TAB_LAYERS) { sub.setText(layers.size() + " peta, " + shown + " tampil"); return; }
        List<GeoFile.Layer> v = visibleLayers();
        if (layers.size() == 1 && v.size() == 1) { sub.setText(v.get(0).name + " · " + v.get(0).summary()); return; }
        sub.setText(shown == layers.size() ? layers.size() + " peta" : shown + " dari " + layers.size() + " peta tampil");
    }

    /** Daftar di tab Lapisan: yang paling atas di peta tampil paling atas. */
    private void renderLayers() {
        if (layerList == null) return;
        layerList.removeAllViews();
        layersLabel.setText("Peta diimpor (" + layers.size() + ")");
        if (layers.isEmpty()) {
            layerList.addView(emptyCard("Belum ada peta. Ketuk Impor peta lalu pilih file dari HP.", null, null));
            return;
        }
        for (int i = layers.size() - 1; i >= 0; i--) {
            layerList.addView(layerRow(layers.get(i)), Ui.margins(this, 0, 0, 0, Ui.S3));
        }
    }

    private View layerRow(GeoFile.Layer l) {
        String file = l.file;
        boolean shown = !hidden.contains(file);
        LinearLayout card = card();
        card.setPadding(Ui.dp(this, Ui.S4), Ui.dp(this, Ui.S3), Ui.dp(this, Ui.S2), Ui.dp(this, Ui.S1));

        LinearLayout top = Ui.row(this);
        ImageView ic = new ImageView(this);
        ic.setImageResource(l.isPdf ? R.drawable.ic_map : R.drawable.ic_layers);
        top.addView(ic, Ui.lp(Ui.dp(this, 24), Ui.dp(this, 24)));
        top.addView(Ui.gap(this, Ui.S3));
        LinearLayout names = Ui.col(this);
        TextView name = Ui.oneLine(Ui.text(this, l.name, 16, R.color.text, true), TextUtils.TruncateAt.MIDDLE);
        name.setLetterSpacing(-0.01f);
        TextView info = Ui.oneLine(Ui.text(this, "", 13, R.color.sub, false), TextUtils.TruncateAt.END);
        names.addView(name);
        names.addView(info);
        top.addView(names, Ui.weight(1));
        Switch sw = new Switch(this);
        sw.setContentDescription("Tampilkan " + l.name + " di peta");
        top.addView(sw);
        card.addView(top);

        Runnable paint = () -> {
            boolean on = !hidden.contains(file);
            GeoFile.Layer cur = findLayer(file);
            ic.setImageTintList(ColorStateList.valueOf(Ui.color(this, on ? R.color.accent : R.color.sub)));
            name.setTextColor(Ui.color(this, on ? R.color.text : R.color.sub));
            String s = cur == null ? "" : cur.isPdf && cur.image == null ? "peta PDF" : cur.summary();
            info.setText(on ? s : s + " · disembunyikan");
        };
        paint.run();
        sw.setChecked(shown);
        sw.setOnCheckedChangeListener((b, on) -> {
            setShown(file, on);
            paint.run();
        });

        LinearLayout acts = Ui.row(this);
        acts.setPadding(Ui.dp(this, 36) - Ui.dp(this, Ui.S3), 0, 0, 0);  // sejajar dengan nama, di bawah ikon
        acts.addView(action("Lihat di peta", R.drawable.ic_fit, R.color.accent, v -> {
            if (!sw.isChecked()) sw.setChecked(true);
            showOnMap(file);
        }));
        TextView down = action("Unduh", R.drawable.ic_download, R.color.accent, null);
        down.setOnClickListener(v -> withNotifPermission(() -> downloadLayer(file, down)));
        acts.addView(down);
        acts.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
        acts.addView(action("Hapus", R.drawable.ic_delete, R.color.err, v -> removeLayer(file)));
        card.addView(acts, Ui.margins(this, 0, Ui.S1, 0, 0));

        card.setOnClickListener(v -> sw.toggle());
        return card;
    }

    private void setShown(String file, boolean on) {
        GeoFile.Layer l = findLayer(file);
        if (l == null) return;
        if (on) {
            if (!hidden.remove(file)) return;
            if (l.isPdf && l.image == null) loadPdf(l);
        } else {
            if (!hidden.add(file)) return;
        }
        saveHidden();
        map.setLayers(visibleLayers());
        updateSub();
        releaseHiddenImages();
    }

    private void loadPdf(GeoFile.Layer stub) {
        io.execute(() -> {
            try {
                GeoFile.Layer full = readFile(new File(mapsDir(), stub.file));
                main.post(() -> {
                    int at = layers.indexOf(stub);
                    if (at < 0) return;
                    layers.set(at, full);
                    map.setLayers(visibleLayers());
                    updateSub();
                    if (stub.file.equals(fitWhenLoaded)) { fitWhenLoaded = null; map.fitLayer(full); }
                });
            } catch (IOException | RuntimeException e) {
                main.post(() -> snack(R.drawable.ic_error, R.color.err, "Gagal memuat " + stub.name + ": " + e.getMessage()));
            }
        });
    }

    /** Gambar PDF yang disembunyikan dilepas dari memori (dimuat lagi saat ditampilkan). */
    private void releaseHiddenImages() {
        for (int i = 0; i < layers.size(); i++) {
            GeoFile.Layer l = layers.get(i);
            if (l.image != null && hidden.contains(l.file)) {
                Bitmap b = l.image;
                GeoFile.Layer s = stub(new File(mapsDir(), l.file));
                s.name = l.name;
                layers.set(i, s);
                b.recycle();
            }
        }
    }

    private void showOnMap(String file) {
        showTab(TAB_MAP, true);
        GeoFile.Layer l = findLayer(file);
        if (l != null && l.isEmpty()) fitWhenLoaded = file;  // PDF masih dimuat
        else map.post(() -> map.fitLayer(findLayer(file)));
    }

    /** Salinan file peta asli ke Download/ESP32Hub/Peta/, untuk dikirim atau dibuka di aplikasi lain. */
    private void downloadLayer(String file, TextView btn) {
        GeoFile.Layer l = findLayer(file);
        if (l == null) return;
        String name = l.name;
        Ui.loading(btn, true);
        io.execute(() -> {
            MapExport.Saved saved = null;
            String err = null;
            try (InputStream in = new FileInputStream(new File(mapsDir(), file))) {
                byte[] data = GeoFile.readLimited(in);
                saved = MapExport.save(this, name, mimeOf(name, data), data);
            } catch (IOException | RuntimeException e) {
                err = e.getMessage() != null ? e.getMessage() : e.toString();
            }
            MapExport.Saved fs = saved;
            String fe = err;
            main.post(() -> {
                if (isFinishing()) return;
                Ui.loading(btn, false);
                if (fs != null) downloaded("Peta " + name + " tersimpan", fs);
                else snack(R.drawable.ic_error, R.color.err, "Gagal mengunduh " + name + ": " + fe);
            });
        });
    }

    private static String mimeOf(String name, byte[] data) {
        String n = name.toLowerCase(Locale.ROOT);
        if (GeoPdf.isPdf(data)) return "application/pdf";
        if (n.endsWith(".kml")) return "application/vnd.google-earth.kml+xml";
        if (n.endsWith(".kmz")) return "application/vnd.google-earth.kmz";
        if (n.endsWith(".json") || n.endsWith(".geojson")) return "application/geo+json";
        return "application/octet-stream";
    }

    /** Hapus tanpa dialog: file dipindah ke tempat sampah dulu, jadi bisa diurungkan dari pesan di bawah. */
    private void removeLayer(String file) {
        GeoFile.Layer l = findLayer(file);
        if (l == null) return;
        File f = new File(mapsDir(), file);
        File t = new File(trashDir(), file);
        if (f.exists() && !f.renameTo(t)) {
            snack(R.drawable.ic_error, R.color.err, "Gagal menghapus " + l.name);
            return;
        }
        int at = layers.indexOf(l);
        boolean wasHidden = hidden.remove(file);
        layers.remove(l);
        saveHidden();
        applyLayers();
        Ui.snack(content, snackOffset(), R.drawable.ic_check, R.color.sub, l.name + " dihapus", "Urungkan", () -> {
            if (!t.renameTo(f)) { snack(R.drawable.ic_error, R.color.err, "Tidak bisa dikembalikan"); return; }
            io.execute(() -> {
                try {
                    GeoFile.Layer back = wasHidden && isPdfFile(f) ? stub(f) : readFile(f);
                    main.post(() -> {
                        if (isFinishing()) return;
                        layers.add(Math.min(at, layers.size()), back);
                        if (wasHidden) { hidden.add(file); saveHidden(); }
                        applyLayers();
                        Ui.haptic(content, true);
                    });
                } catch (IOException | RuntimeException e) {
                    main.post(() -> snack(R.drawable.ic_error, R.color.err, "Tidak bisa dikembalikan: " + e.getMessage()));
                }
            });
        });
    }

    private void pickFile() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("*/*");  // HP sering tidak mengenal tipe MIME KML/GeoJSON, jadi semua file ditampilkan
        try {
            startActivityForResult(i, PICK);
        } catch (android.content.ActivityNotFoundException e) {
            snack(R.drawable.ic_error, R.color.err, "Tidak ada aplikasi pemilih file di HP ini");
        }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != PICK || res != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        String name = queryName(uri);
        sub.setText("Membaca " + name + "…");
        Ui.loading(impBtn, true);
        io.execute(() -> {
            String err = null;
            GeoFile.Layer layer = null;
            try (InputStream in = getContentResolver().openInputStream(uri)) {
                if (in == null) throw new IOException("File tidak bisa dibuka");
                layer = storeAndRead(name, GeoFile.readLimited(in));
            } catch (IOException | RuntimeException e) {
                err = e.getMessage() != null ? e.getMessage() : e.toString();
            }
            GeoFile.Layer l = layer;
            String fe = err;
            main.post(() -> {
                if (isFinishing()) return;
                Ui.loading(impBtn, false);
                if (l == null) {
                    updateSub();
                    Ui.haptic(impBtn, false);
                    new AlertDialog.Builder(this)
                            .setTitle("Gagal mengimpor " + name)
                            .setMessage(fe + "\n\nYang didukung: GeoJSON (.geojson/.json), KML, KMZ, dan GeoPDF (PDF berkoordinat).")
                            .setPositiveButton("OK", null)
                            .show();
                    return;
                }
                layers.add(l);
                applyLayers();
                map.fitAll();
                flash(layerList.getChildAt(0));  // baris baru ada di paling atas
                boolean partial = l.skipped > 0 || !l.note.isEmpty();
                Ui.snack(content, snackOffset(), partial ? R.drawable.ic_warn : R.drawable.ic_check, partial ? R.color.warn : R.color.ok,
                        "Diimpor: " + l.summary() + (l.skipped > 0 ? " (" + l.skipped + " elemen dilewati)" : "")
                        + (l.note.isEmpty() ? "" : "\nCatatan: " + l.note),
                        "Lihat", () -> showOnMap(l.file));
            });
        });
    }

    /** Baris yang baru ditambah berkedip aksen pudar sebagai konfirmasi. */
    private void flash(View row) {
        if (row == null || !Ui.motion()) return;
        android.graphics.drawable.ColorDrawable fg = new android.graphics.drawable.ColorDrawable(Ui.color(this, R.color.accentTint));
        View target = row;
        android.graphics.drawable.Drawable old = target.getForeground();
        target.setForeground(fg);
        android.animation.ValueAnimator a = android.animation.ValueAnimator.ofInt(255, 0);
        a.setDuration(900);
        a.setStartDelay(200);
        a.addUpdateListener(x -> fg.setAlpha((Integer) x.getAnimatedValue()));
        a.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator an) { target.setForeground(old); }
        });
        a.start();
    }

    /** Simpan salinan di aplikasi lalu baca (PDF hanya bisa digambar dari file). Dipanggil di thread io. */
    private GeoFile.Layer storeAndRead(String name, byte[] bytes) throws IOException {
        File out = new File(mapsDir(), System.currentTimeMillis() + "_" + Downloader.safeName(name));
        try (FileOutputStream fo = new FileOutputStream(out)) { fo.write(bytes); }
        try {
            GeoFile.Layer l = readLayer(out, name, bytes);
            l.file = out.getName();
            return l;
        } catch (IOException | RuntimeException e) {
            if (!out.delete()) out.deleteOnExit();
            throw e;
        }
    }

    private String queryName(Uri uri) {
        try (Cursor c = getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                String n = c.getString(0);
                if (n != null && !n.isEmpty()) return n;
            }
        } catch (RuntimeException ignored) {
        }
        String p = uri.getLastPathSegment();
        return p != null ? p : "peta";
    }

    // ------------------------------------------------------------------ titik buatan pengguna

    /** Petunjuk akurasi GPS HP saat ini; tombol Tambah titik tampak nonaktif bila akurasi belum cukup. */
    private void updateEditHint() {
        if (editHint == null) return;
        String why = accuracyProblem();
        String t = why == null
                ? String.format(Locale.US, "GPS HP siap (±%.1f m). Titik oranye di peta bisa diketuk untuk diubah.", phoneFix.getAccuracy())
                : why;
        editHint.setText(t);
        editHint.setTextColor(Ui.color(this, why == null ? R.color.ok : R.color.warn));
        // Tampak nonaktif, tapi tetap bisa diketuk untuk menjelaskan kenapa titik belum bisa ditambah.
        if (addPinBtn != null) addPinBtn.setActivated(why != null);
    }

    /** null bila GPS HP siap untuk menambah titik, kalau tidak alasannya (dipakai juga sebagai peringatan). */
    private String accuracyProblem() {
        if (!hasLocationPermission()) return "Izin lokasi HP belum diberikan, titik belum bisa ditambah.";
        if (lm != null && !lm.isLocationEnabled()) return "Lokasi/GPS HP mati. Nyalakan dulu untuk menambah titik.";
        if (phoneFix == null) return "Menunggu sinyal GPS HP…";
        if (System.currentTimeMillis() - phoneFixAt >= PHONE_STALE_MS) return "Sinyal GPS HP hilang. Tunggu sampai lokasi HP diperbarui.";
        if (!phoneFix.hasAccuracy()) return "Akurasi GPS HP tidak diketahui. Tunggu sinyal yang lebih baik.";
        float acc = phoneFix.getAccuracy();
        if (acc > MAX_ACCURACY_M) {
            return String.format(Locale.US, "Akurasi GPS ±%.1f m (harus ≤ %.0f m). Tunggu di tempat terbuka, jauhkan dari pohon/atap.",
                    acc, MAX_ACCURACY_M);
        }
        return null;
    }

    private void onMapTap(double lon, double lat, float x, float y) {
        // titik hanya ditambah lewat tombol (posisi GPS HP), bukan dengan mengetuk peta
        int idx = map.pinAt(x, y);
        if (idx >= 0) editPin(pins.get(idx));
    }

    /** Satu tekan: titik di posisi GPS HP dengan nama otomatis, hanya bila akurasi ≤ 5 m. */
    private void addPinHere() {
        String why = accuracyProblem();
        if (why != null) {
            Ui.haptic(addPinBtn, false);
            Ui.shake(editHint);
            new AlertDialog.Builder(this)
                    .setTitle("Titik tidak ditambahkan")
                    .setMessage(why)
                    .setPositiveButton("OK", null)
                    .show();
            return;
        }
        Location fix = phoneFix;
        int seq = prefs().getInt("pinSeq", 0) + 1;
        prefs().edit().putInt("pinSeq", seq).apply();
        MapView.Pin p = new MapView.Pin();
        p.lon = fix.getLongitude();
        p.lat = fix.getLatitude();
        p.acc = fix.getAccuracy();
        p.name = "Titik " + seq;
        p.time = System.currentTimeMillis();
        pins.add(p);
        pinsChanged();
        Ui.pop(navIcons[TAB_PINS]);
        Ui.snack(content, snackOffset(), R.drawable.ic_check, R.color.ok,
                String.format(Locale.US, "%s ditambahkan (±%.1f m)", p.name, p.acc), "Ganti nama", () -> editPin(p));
    }

    private void editPin(MapView.Pin p) {
        EditText in = Ui.textInput(this, "Nama titik", p.name);
        LinearLayout body = Ui.dialogBody(this);
        body.addView(Ui.label(this, coord(p.lat, p.lon) + (p.acc > 0 ? String.format(Locale.US, " · ±%.1f m", p.acc) : "")
                + " · dibuat " + new SimpleDateFormat("d MMM HH:mm", Locale.getDefault()).format(new Date(p.time))));
        body.addView(in);
        new AlertDialog.Builder(this)
                .setTitle("Ubah titik")
                .setView(body)
                .setPositiveButton("Simpan", (d, w) -> {
                    String n = in.getText().toString().trim();
                    if (n.equals(p.name)) return;
                    p.name = n;
                    pinsChanged();
                    snack(R.drawable.ic_check, R.color.ok, "Nama titik disimpan");
                })
                .setNeutralButton("Hapus titik", (d, w) -> removePin(p))
                .setNegativeButton("Batal", null)
                .show();
    }

    private void removePin(MapView.Pin p) {
        int at = pins.indexOf(p);
        if (at < 0) return;
        pins.remove(at);
        pinsChanged();
        Ui.snack(content, snackOffset(), R.drawable.ic_check, R.color.sub,
                (p.name.isEmpty() ? "Titik" : p.name) + " dihapus", "Urungkan", () -> {
                    pins.add(Math.min(at, pins.size()), p);
                    pinsChanged();
                    Ui.haptic(content, true);
                });
    }

    private void pinsChanged() {
        map.setPins(pins);
        savePins();
        updateEditHint();
        renderPins();
        updateSub();
    }

    /** Daftar di tab Titik: yang terbaru di atas. Ketuk untuk melihatnya di peta. */
    private void renderPins() {
        if (pinList == null) return;
        pinList.removeAllViews();
        pinsLabel.setText("Titik ditambahkan (" + pins.size() + ")");
        navLabels[TAB_PINS].setText(pins.isEmpty() ? "Titik" : "Titik (" + pins.size() + ")");
        pinDlBtn.setEnabled(!pins.isEmpty());
        saveBtn.setEnabled(!pins.isEmpty());
        if (pins.isEmpty()) {
            pinList.addView(emptyCard("Belum ada titik. Di tab Peta, tekan Tambah titik saat akurasi GPS HP ≤ "
                    + (int) MAX_ACCURACY_M + " m.", "Ke tab Peta", v -> showTab(TAB_MAP, true)));
            return;
        }
        SimpleDateFormat when = new SimpleDateFormat("d MMM yyyy, HH:mm", Locale.getDefault());
        for (int i = pins.size() - 1; i >= 0; i--) {
            MapView.Pin p = pins.get(i);
            LinearLayout card = card();
            card.setOrientation(LinearLayout.HORIZONTAL);
            card.setGravity(Gravity.CENTER_VERTICAL);
            card.setPadding(Ui.dp(this, Ui.S4), Ui.dp(this, Ui.S3), Ui.dp(this, Ui.S1), Ui.dp(this, Ui.S3));
            ImageView ic = new ImageView(this);
            ic.setImageResource(R.drawable.ic_pin);
            ic.setImageTintList(ColorStateList.valueOf(Ui.color(this, R.color.warn)));  // sama dengan warna titik di peta
            card.addView(ic, Ui.lp(Ui.dp(this, 24), Ui.dp(this, 24)));
            card.addView(Ui.gap(this, Ui.S3));
            LinearLayout txt = Ui.col(this);
            TextView n = Ui.oneLine(Ui.text(this, p.name.isEmpty() ? "Titik tanpa nama" : p.name, 16, R.color.text, true),
                    TextUtils.TruncateAt.END);
            n.setLetterSpacing(-0.01f);
            txt.addView(n);
            txt.addView(Ui.text(this, coord(p.lat, p.lon), 13, R.color.sub, false));
            txt.addView(Ui.text(this, (p.acc > 0 ? String.format(Locale.US, "±%.1f m · ", p.acc) : "")
                    + when.format(new Date(p.time)), 13, R.color.sub, false));
            card.addView(txt, Ui.weight(1));
            card.addView(Ui.iconButton(this, R.drawable.ic_edit, "Ubah atau hapus " + p.name, v -> editPin(p)));
            card.setOnClickListener(v -> {
                showTab(TAB_MAP, true);
                map.post(() -> map.centerOn(p.lon, p.lat));
            });
            Ui.pressFeel(card, 0.98f);
            pinList.addView(card, Ui.margins(this, 0, 0, 0, Ui.S3));
        }
    }

    private void loadPins() {
        pins.clear();
        try {
            JSONArray a = new JSONArray(prefs().getString("pins", "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                MapView.Pin p = new MapView.Pin();
                p.lon = o.getDouble("lon");
                p.lat = o.getDouble("lat");
                p.name = o.optString("name");
                p.time = o.optLong("t");
                p.acc = (float) o.optDouble("acc", 0);
                pins.add(p);
            }
        } catch (JSONException ignored) {
        }
    }

    private void savePins() {
        JSONArray a = new JSONArray();
        try {
            for (MapView.Pin p : pins) {
                a.put(new JSONObject().put("lon", p.lon).put("lat", p.lat).put("name", p.name).put("t", p.time).put("acc", p.acc));
            }
        } catch (JSONException ignored) {
        }
        prefs().edit().putString("pins", a.toString()).apply();
    }

    /** Unduh data titik saja: GeoJSON untuk aplikasi peta, CSV untuk Excel / Google Sheets. */
    private void askDownloadPins() {
        if (pins.isEmpty() || busy) return;
        LinearLayout body = Ui.col(this);
        int p = Ui.dp(this, Ui.S5);
        body.setPadding(p, p, p, Ui.dp(this, Ui.S4));
        body.addView(Ui.title(this, "Unduh " + pins.size() + " titik", 20));
        body.addView(Ui.text(this, "Pilih format file. Disimpan di Download/ESP32Hub/Peta/.", 14, R.color.sub, false),
                Ui.margins(this, 0, Ui.S1, 0, Ui.S4));

        boolean[] csv = {prefs().getBoolean("ptsCsv", false)};
        View[] opts = new View[2];
        Runnable paint = () -> {
            paintOption(opts[0], !csv[0]);
            paintOption(opts[1], csv[0]);
        };
        opts[0] = option(R.drawable.ic_map, "GeoJSON", ".geojson",
                "Untuk QGIS, Google Earth, geojson.io. Bisa diimpor lagi ke aplikasi ini.", v -> {
                    if (!csv[0]) return;
                    csv[0] = false;
                    v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                    paint.run();
                });
        opts[1] = option(R.drawable.ic_table, "CSV", ".csv",
                "Untuk Excel atau Google Sheets. Kolom: nama, lat, lon, akurasi, waktu.", v -> {
                    if (csv[0]) return;
                    csv[0] = true;
                    v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                    paint.run();
                });
        body.addView(opts[0]);
        body.addView(opts[1], Ui.margins(this, 0, Ui.S2, 0, 0));
        paint.run();

        LinearLayout btns = Ui.row(this);
        TextView cancel = Ui.button(this, "Batal", false);
        TextView go = Ui.button(this, "Unduh", true, R.drawable.ic_download);
        btns.addView(cancel, Ui.weight(1));
        btns.addView(Ui.gap(this, Ui.S2));
        btns.addView(go, Ui.weight(1));
        body.addView(btns, Ui.margins(this, 0, Ui.S5, 0, 0));

        AlertDialog d = new AlertDialog.Builder(this).setView(body).create();
        cancel.setOnClickListener(v -> d.dismiss());
        go.setOnClickListener(v -> {
            prefs().edit().putBoolean("ptsCsv", csv[0]).apply();
            d.dismiss();
            withNotifPermission(() -> downloadPins(csv[0]));
        });
        d.show();
    }

    /** Pilihan format: kartu yang bisa diketuk, yang terpilih bergaris aksen tebal dengan tanda centang. */
    private View option(int icon, String name, String ext, String desc, View.OnClickListener l) {
        LinearLayout r = Ui.row(this);
        r.setPadding(Ui.dp(this, Ui.S4), Ui.dp(this, Ui.S3), Ui.dp(this, Ui.S3), Ui.dp(this, Ui.S3));
        r.setMinimumHeight(Ui.dp(this, 64));
        ImageView ic = new ImageView(this);
        ic.setImageResource(icon);
        r.addView(ic, Ui.lp(Ui.dp(this, 24), Ui.dp(this, 24)));
        r.addView(Ui.gap(this, Ui.S3));
        LinearLayout t = Ui.col(this);
        LinearLayout head = Ui.row(this);
        TextView n = Ui.text(this, name, 16, R.color.text, true);
        n.setLetterSpacing(-0.01f);
        head.addView(n);
        TextView e = Ui.text(this, ext, 12, R.color.sub, false);
        head.addView(e, Ui.margins(this, Ui.S2, 0, 0, 0));
        ((LinearLayout.LayoutParams) e.getLayoutParams()).width = WRAP_CONTENT;
        t.addView(head);
        t.addView(Ui.text(this, desc, 13, R.color.sub, false), Ui.margins(this, 0, 2, 0, 0));
        r.addView(t, Ui.weight(1));
        r.addView(Ui.gap(this, Ui.S2));
        ImageView mark = new ImageView(this);
        int mp = Ui.dp(this, 3);
        mark.setPadding(mp, mp, mp, mp);
        r.addView(mark, Ui.lp(Ui.dp(this, 22), Ui.dp(this, 22)));
        r.setTag(new Object[]{ic, mark, name});
        r.setOnClickListener(l);
        r.setFocusable(true);
        Ui.pressFeel(r, 0.98f);
        return r;
    }

    private void paintOption(View opt, boolean on) {
        Object[] parts = (Object[]) opt.getTag();
        ImageView ic = (ImageView) parts[0], mark = (ImageView) parts[1];
        int accent = Ui.color(this, R.color.accent);
        GradientDrawable bg = Ui.round(this, on ? R.color.accentTint : R.color.card, 12);
        bg.setStroke(Ui.dp(this, on ? 2 : 1), on ? accent : Ui.color(this, R.color.line));
        opt.setBackground(new RippleDrawable(ColorStateList.valueOf(Ui.color(this, R.color.press)), bg, null));
        opt.setSelected(on);
        ic.setImageTintList(ColorStateList.valueOf(on ? accent : Ui.color(this, R.color.sub)));
        // radio: lingkaran kosong, atau lingkaran aksen penuh dengan centang
        GradientDrawable dot = new GradientDrawable();
        dot.setShape(GradientDrawable.OVAL);
        if (on) {
            dot.setColor(accent);
            mark.setImageResource(R.drawable.ic_check);
            mark.setImageTintList(ColorStateList.valueOf(Ui.color(this, R.color.onAccent)));
        } else {
            dot.setStroke(Ui.dp(this, 2), Ui.color(this, R.color.line));
            mark.setImageDrawable(null);
        }
        mark.setBackground(dot);
        if (on) Ui.pop(mark);
        opt.setContentDescription(parts[2] + (on ? ", dipilih" : ", tidak dipilih"));
    }

    private void downloadPins(boolean csv) {
        busy = true;
        List<MapView.Pin> snapshot = new ArrayList<>(pins);
        String base = "Titik " + new SimpleDateFormat("yyyy-MM-dd HHmm", Locale.US).format(new Date());
        Ui.loading(pinDlBtn, true);
        io.execute(() -> {
            MapExport.Saved saved = null;
            String err = null;
            try {
                if (csv) {
                    StringBuilder s = new StringBuilder("nama,lat,lon,akurasi_m,waktu\n");
                    for (MapView.Pin p : snapshot) {
                        s.append('"').append(p.name.replace("\"", "\"\"")).append('"')
                                .append(String.format(Locale.US, ",%.7f,%.7f,%.1f,", p.lat, p.lon, p.acc))
                                .append(MapExport.iso(p.time)).append('\n');
                    }
                    saved = MapExport.save(this, base + ".csv", "text/csv",
                            s.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
                } else {
                    MapExport.Result r = MapExport.geoJson(new ArrayList<>(), snapshot);
                    saved = MapExport.save(this, base + ".geojson", r.mime, r.data);
                }
            } catch (IOException | RuntimeException e) {
                err = e.getMessage() != null ? e.getMessage() : e.toString();
            }
            MapExport.Saved fs = saved;
            String fe = err;
            main.post(() -> {
                busy = false;
                if (isFinishing()) return;
                Ui.loading(pinDlBtn, false);
                if (fs != null) downloaded(snapshot.size() + " titik tersimpan sebagai " + (csv ? "CSV" : "GeoJSON"), fs);
                else {
                    Ui.haptic(pinDlBtn, false);
                    snack(R.drawable.ic_error, R.color.err, "Gagal mengunduh titik: " + fe);
                }
            });
        });
    }

    /** Unduhan selesai: notifikasi di bilah notifikasi + pop-up dengan tombol Buka file dan Bagikan. */
    private void downloaded(String what, MapExport.Saved f) {
        Notify.downloaded(this, what, f);
        LinearLayout body = Ui.col(this);
        int p = Ui.dp(this, Ui.S5);
        body.setPadding(p, p, p, Ui.dp(this, Ui.S4));
        body.setGravity(Gravity.CENTER_HORIZONTAL);

        ImageView ok = new ImageView(this);
        ok.setImageResource(R.drawable.ic_check);
        ok.setImageTintList(ColorStateList.valueOf(Ui.color(this, R.color.ok)));
        GradientDrawable circle = new GradientDrawable();
        circle.setShape(GradientDrawable.OVAL);
        circle.setColor(Ui.alpha(Ui.color(this, R.color.ok), 0x24));
        ok.setBackground(circle);
        int ip = Ui.dp(this, 12);
        ok.setPadding(ip, ip, ip, ip);
        body.addView(ok, Ui.lp(Ui.dp(this, 56), Ui.dp(this, 56)));

        TextView title = Ui.title(this, "Unduhan selesai", 20);
        title.setGravity(Gravity.CENTER);
        body.addView(title, Ui.margins(this, 0, Ui.S3, 0, 0));
        TextView sub = Ui.text(this, what + ".", 14, R.color.sub, false);
        sub.setGravity(Gravity.CENTER);
        body.addView(sub, Ui.margins(this, 0, Ui.S1, 0, 0));

        TextView path = Ui.text(this, "Download/ESP32Hub/Peta/" + f.name, 13, R.color.text, false);
        path.setBackground(Ui.round(this, R.color.bg, 10));
        path.setPadding(Ui.dp(this, Ui.S3), Ui.dp(this, Ui.S2), Ui.dp(this, Ui.S3), Ui.dp(this, Ui.S2));
        path.setTextIsSelectable(true);
        Ui.setIcon(path, R.drawable.ic_download);
        path.setCompoundDrawableTintList(ColorStateList.valueOf(Ui.color(this, R.color.sub)));
        body.addView(path, Ui.margins(this, 0, Ui.S4, 0, 0));

        TextView open = Ui.button(this, "Buka file", true, R.drawable.ic_open);
        body.addView(open, Ui.margins(this, 0, Ui.S5, 0, 0));
        LinearLayout row = Ui.row(this);
        TextView share = Ui.button(this, "Bagikan", false, R.drawable.ic_share);
        TextView close = Ui.button(this, "Tutup", false);
        row.addView(share, Ui.weight(1));
        row.addView(Ui.gap(this, Ui.S2));
        row.addView(close, Ui.weight(1));
        body.addView(row, Ui.margins(this, 0, Ui.S2, 0, 0));

        AlertDialog d = new AlertDialog.Builder(this).setView(body).create();
        open.setOnClickListener(v -> { d.dismiss(); openFile(f); });
        share.setOnClickListener(v -> { d.dismiss(); shareFile(f); });
        close.setOnClickListener(v -> d.dismiss());
        d.show();
        Ui.haptic(ok, true);
        if (Ui.motion()) {
            ok.setScaleX(0.4f);
            ok.setScaleY(0.4f);
            ok.animate().scaleX(1f).scaleY(1f).setDuration(320)
                    .setInterpolator(new android.view.animation.OvershootInterpolator(2.5f)).start();
        }
    }

    private void openFile(MapExport.Saved f) {
        Intent view = new Intent(Intent.ACTION_VIEW).setDataAndType(f.uri, f.mime)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        boolean csv = "text/csv".equals(f.mime);
        if (csv) {
            try {
                startActivity(new Intent(view).setPackage(MainActivity.SHEETS));  // sama seperti CSV dari ESP
                return;
            } catch (android.content.ActivityNotFoundException ignored) {
            }
        }
        if (getPackageManager().queryIntentActivities(view, 0).isEmpty()) {
            // daripada layar kosong "No apps can perform this action" dari Android
            snack(R.drawable.ic_warn, R.color.warn, csv
                    ? "Belum ada aplikasi untuk membuka CSV. Pasang Google Sheets, atau pakai Bagikan."
                    : "Belum ada aplikasi peta untuk membuka file ini. Pakai Bagikan untuk mengirimnya ke aplikasi lain.");
            return;
        }
        try {
            startActivity(Intent.createChooser(view, "Buka " + f.name + " dengan"));
        } catch (android.content.ActivityNotFoundException e) {
            snack(R.drawable.ic_warn, R.color.warn, "Tidak ada aplikasi di HP ini untuk membuka file " + f.name);
        }
    }

    private void shareFile(MapExport.Saved f) {
        Intent send = new Intent(Intent.ACTION_SEND).setType(f.mime)
                .putExtra(Intent.EXTRA_STREAM, f.uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivity(Intent.createChooser(send, "Bagikan " + f.name));
        } catch (android.content.ActivityNotFoundException e) {
            snack(R.drawable.ic_warn, R.color.warn, "Tidak ada aplikasi untuk berbagi file");
        }
    }

    /** Android 13+: minta izin notifikasi sekali, tepat sebelum unduhan pertama. Ditolak pun unduhan tetap jalan. */
    private void withNotifPermission(Runnable r) {
        if (android.os.Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                && !prefs().getBoolean("notifAsked", false)) {
            prefs().edit().putBoolean("notifAsked", true).apply();
            afterNotifAsk = r;
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIF);
            return;
        }
        r.run();
    }

    private void askSave() {
        if (busy) return;
        if (pins.isEmpty()) return;
        List<GeoFile.Layer> visible = visibleLayers();
        boolean hasPdf = false;
        for (GeoFile.Layer l : visible) if (l.image != null) hasPdf = true;
        String def = "Peta baru " + new SimpleDateFormat("yyyy-MM-dd HHmm", Locale.US).format(new Date());
        EditText in = Ui.textInput(this, "Nama peta", def);
        in.selectAll();
        LinearLayout body = Ui.dialogBody(this);
        body.addView(Ui.label(this, (visible.isEmpty() ? "Isi: " + pins.size() + " titik saja (tidak ada peta yang tampil)."
                : "Isi: " + visible.size() + " peta yang tampil + " + pins.size() + " titik.")
                + "\nFormat: " + (hasPdf ? "GeoPDF (.pdf), titik digambar di atas peta PDF." : "GeoJSON (.geojson).")
                + "\nDisimpan di aplikasi dan di Download/ESP32Hub/Peta/."));
        body.addView(in);
        CheckBox pts = new CheckBox(this);
        pts.setText("Simpan juga titik saja sebagai GeoJSON (nama, lat, lon, waktu)");
        pts.setTextColor(Ui.color(this, R.color.text));
        pts.setChecked(prefs().getBoolean("ptsJson", true));
        body.addView(pts, Ui.margins(this, 0, 8, 0, 0));
        new AlertDialog.Builder(this)
                .setTitle("Simpan sebagai peta baru")
                .setView(body)
                .setPositiveButton("Simpan", (d, w) -> {
                    prefs().edit().putBoolean("ptsJson", pts.isChecked()).apply();
                    save(in.getText().toString().trim().isEmpty() ? def : in.getText().toString().trim(), visible, pts.isChecked());
                })
                .setNegativeButton("Batal", null)
                .show();
    }

    private void save(String name, List<GeoFile.Layer> visible, boolean pointsJson) {
        busy = true;
        List<MapView.Pin> snapshot = new ArrayList<>(pins);
        sub.setText("Menyimpan " + name + "…");
        Ui.loading(saveBtn, true);
        io.execute(() -> {
            String err = null, saved = null, savedPts = null;
            GeoFile.Layer layer = null;
            int outside = 0;
            try {
                MapExport.Result r = MapExport.export(visible, snapshot);
                outside = r.outside;
                String file = Downloader.safeName(name) + r.ext;
                layer = storeAndRead(file, r.data);   // dibaca ulang: sekaligus memastikan file baru valid
                try {
                    saved = MapExport.saveToDownloads(this, file, r.mime, r.data);
                } catch (IOException | RuntimeException e) {
                    saved = null;
                    err = "Tersimpan di aplikasi, tapi gagal menyalin ke Download: " + e.getMessage();
                }
                if (pointsJson) {
                    // titik saja, supaya koordinatnya bisa dipakai lagi (QGIS, Excel, aplikasi lain) walau peta dasarnya PDF
                    try {
                        MapExport.Result p = MapExport.geoJson(new ArrayList<>(), snapshot);
                        savedPts = MapExport.saveToDownloads(this, Downloader.safeName(name) + " - titik.geojson", p.mime, p.data);
                    } catch (IOException | RuntimeException e) {
                        err = (err == null ? "" : err + "\n") + "GeoJSON titik gagal disimpan: " + e.getMessage();
                    }
                }
            } catch (IOException | RuntimeException | OutOfMemoryError e) {
                err = "Gagal menyimpan: " + (e.getMessage() != null ? e.getMessage() : e.toString());
            }
            GeoFile.Layer l = layer;
            String fe = err, fs = saved, fp = savedPts;
            int fo = outside;
            main.post(() -> {
                busy = false;
                if (isFinishing()) return;
                Ui.loading(saveBtn, false);
                if (l == null) {
                    updateSub();
                    new AlertDialog.Builder(this).setTitle("Peta tidak tersimpan").setMessage(fe).setPositiveButton("OK", null).show();
                    return;
                }
                // peta baru sudah berisi lapisan yang tampil + titik: sembunyikan yang lama agar tidak dobel
                for (GeoFile.Layer v : visible) hidden.add(v.file);
                saveHidden();
                layers.add(l);
                pins.removeAll(snapshot);
                pinsChanged();
                applyLayers();
                releaseHiddenImages();
                StringBuilder msg = new StringBuilder();
                msg.append("Peta baru \"").append(l.name).append("\" sudah ditambahkan ke Daftar peta.");
                if (fs != null) msg.append("\n\nSalinan: Download/ESP32Hub/Peta/").append(fs);
                if (fp != null) msg.append("\n\nData titik (GeoJSON): Download/ESP32Hub/Peta/").append(fp);
                if (fe != null) msg.append("\n\n").append(fe);
                if (!visible.isEmpty()) msg.append("\n\nPeta lama disembunyikan (bisa ditampilkan lagi di Daftar peta).");
                if (fo > 0) msg.append("\n\n").append(fo).append(" titik di luar area peta PDF tidak ikut tergambar.");
                new AlertDialog.Builder(this).setTitle("Peta tersimpan").setMessage(msg)
                        .setPositiveButton("Lihat Daftar peta", (d, w) -> showTab(TAB_LAYERS, true))
                        .setNegativeButton("OK", null).show();
            });
        });
    }

    // ------------------------------------------------------------------ lokasi HP

    private final LocationListener phoneListener = new LocationListener() {
        @Override public void onLocationChanged(Location loc) { onPhoneLocation(loc); }
        // wajib di Android 10 (belum ada implementasi bawaan)
        @Override public void onStatusChanged(String provider, int status, Bundle extras) { }
        @Override public void onProviderEnabled(String provider) { updatePhoneStatus(); }
        @Override public void onProviderDisabled(String provider) { updatePhoneStatus(); }
    };

    private boolean hasLocationPermission() {
        return checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
                || checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    private void startPhone() {
        if (listening) return;
        if (!hasLocationPermission()) {
            if (!locAsked) {
                locAsked = true;
                requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION,
                        Manifest.permission.ACCESS_COARSE_LOCATION}, REQ_LOC);
            }
            updatePhoneStatus();
            return;
        }
        try {
            for (String p : new String[]{LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER}) {
                if (!lm.getAllProviders().contains(p)) continue;
                Location last = lm.getLastKnownLocation(p);
                if (last != null && (phoneFix == null || last.getTime() > phoneFix.getTime())) {
                    phoneFix = last;
                    map.setPhone(last.getLongitude(), last.getLatitude(), last.hasAccuracy() ? last.getAccuracy() : 0, false);
                }
                lm.requestLocationUpdates(p, 2000, 0, phoneListener, Looper.getMainLooper());
                listening = true;
            }
        } catch (SecurityException | IllegalArgumentException e) {
            listening = false;
        }
        updatePhoneStatus();
    }

    private void stopPhone() {
        if (!listening) return;
        try { lm.removeUpdates(phoneListener); } catch (RuntimeException ignored) { }
        listening = false;
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        if (code == REQ_NOTIF) {
            Runnable r = afterNotifAsk;
            afterNotifAsk = null;
            if (r != null) r.run();
            return;
        }
        if (code != REQ_LOC) return;
        if (hasLocationPermission() && resumed) startPhone();
        else updatePhoneStatus();
    }

    private void onPhoneLocation(Location loc) {
        long now = System.currentTimeMillis();
        boolean fresh = phoneFix != null && now - phoneFixAt < 10000;
        // fix jaringan yang lebih kasar tidak menimpa fix GPS yang masih baru
        if (fresh && LocationManager.NETWORK_PROVIDER.equals(loc.getProvider())
                && LocationManager.GPS_PROVIDER.equals(phoneFix.getProvider())
                && loc.getAccuracy() > phoneFix.getAccuracy()) return;
        phoneFix = loc;
        phoneFixAt = now;
        map.setPhone(loc.getLongitude(), loc.getLatitude(), loc.hasAccuracy() ? loc.getAccuracy() : 0, true);
        updatePhoneStatus();
    }

    private void updatePhoneStatus() {
        updateEditHint();  // tombol Tambah titik ikut akurasi terbaru
        if (!hasLocationPermission()) {
            phoneStatus.setText("HP: izin lokasi belum diberikan (Pengaturan → Aplikasi → ESP32 Hub → Izin → Lokasi)");
            return;
        }
        if (lm != null && !lm.isLocationEnabled()) {
            phoneStatus.setText("HP: lokasi HP mati. Nyalakan Lokasi/GPS di pengaturan HP.");
            phoneStatus.setOnClickListener(v -> {
                try { startActivity(new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)); } catch (RuntimeException ignored) { }
            });
            return;
        }
        phoneStatus.setOnClickListener(null);
        if (phoneFix == null) {
            phoneStatus.setText("HP: mencari sinyal GPS… (di tempat terbuka lebih cepat)");
            return;
        }
        boolean live = System.currentTimeMillis() - phoneFixAt < PHONE_STALE_MS;
        String acc = phoneFix.hasAccuracy() ? String.format(Locale.US, " · ±%.0f m", phoneFix.getAccuracy()) : "";
        phoneStatus.setText("HP: " + coord(phoneFix.getLatitude(), phoneFix.getLongitude()) + acc
                + (live ? "" : " · terakhir " + ago(System.currentTimeMillis() - phoneFix.getTime())));
    }

    /** Tombol Lokasi: sensor bila sedang menerima posisi, kalau tidak lokasi HP. */
    private void goToLocation() {
        double[] g = map.gps();
        double[] p = map.phone();
        if (g != null && map.gpsLive()) map.centerOn(g[0], g[1]);
        else if (p != null) map.centerOn(p[0], p[1]);
        else if (g != null) map.centerOn(g[0], g[1]);
        else snack(R.drawable.ic_warn, R.color.warn, "Belum ada lokasi sensor maupun HP");
    }

    // ------------------------------------------------------------------ GPS dari ESP

    private SharedPreferences prefs() { return getSharedPreferences("map", MODE_PRIVATE); }

    private void restoreLastFix() {
        SharedPreferences p = prefs();
        if (p.contains("lat")) {
            double lat = Double.longBitsToDouble(p.getLong("lat", 0)), lon = Double.longBitsToDouble(p.getLong("lon", 0));
            map.setGps(lon, lat, false);
        }
        sensorStatus.setText(lastText());
    }

    private String lastText() {
        SharedPreferences p = prefs();
        if (!p.contains("lat")) return "Sensor: tidak tersambung (sambungkan ESP lewat Buka di layar Download)";
        double lat = Double.longBitsToDouble(p.getLong("lat", 0)), lon = Double.longBitsToDouble(p.getLong("lon", 0));
        return "Sensor: tidak tersambung · terakhir " + p.getString("esp", "ESP") + " " + coord(lat, lon)
                + " · " + ago(System.currentTimeMillis() - p.getLong("at", 0));
    }

    private final Runnable poll = new Runnable() {
        @Override public void run() {
            if (!resumed || isFinishing()) { polling = false; return; }
            if (phoneFix != null) {
                map.setPhoneLive(System.currentTimeMillis() - phoneFixAt < PHONE_STALE_MS);
                updatePhoneStatus();
            }
            EspLink link = dl.currentLink();
            if (link == null) {
                map.setGpsLive(false);
                sensorStatus.setText(lastText());
                main.postDelayed(this, POLL_MS);
                return;
            }
            Store.Esp esp = Store.get(MapActivity.this).find(dl.connectedKey());
            String espId = esp != null ? esp.id : "ESP";
            try {
                io.execute(() -> {
                    long next = POLL_MS;
                    String text = null, err = null;
                    int code = 0;
                    try {
                        HttpURLConnection h = link.http("/gps");
                        h.setConnectTimeout(3000);
                        h.setReadTimeout(3000);
                        try {
                            code = h.getResponseCode();
                            if (code == 200) text = EspLink.readAll(h.getInputStream());
                        } finally {
                            h.disconnect();
                        }
                    } catch (IOException e) {
                        err = e.getMessage();
                    }
                    if (code == 404) next = POLL_SLOW_MS;
                    String ft = text, fe = err;
                    int fc = code;
                    long fn = next;
                    main.post(() -> {
                        onGps(espId, fc, ft, fe);
                        if (resumed && !isFinishing()) main.postDelayed(poll, fn);
                        else polling = false;
                    });
                });
            } catch (java.util.concurrent.RejectedExecutionException e) {
                polling = false;
            }
        }
    };

    private void onGps(String espId, int code, String text, String err) {
        if (code == 404) {
            map.setGpsLive(false);
            sensorStatus.setText("Sensor: " + espId + " tersambung, tapi firmware-nya belum punya /gps (upload firmware EspHub terbaru)");
            return;
        }
        if (text == null) {
            map.setGpsLive(false);
            sensorStatus.setText("Sensor: " + espId + " GPS tidak terbaca" + (err != null ? " (" + err + ")" : code != 0 ? " (ESP menjawab " + code + ")" : ""));
            return;
        }
        try {
            JSONObject o = new JSONObject(text);
            int sats = o.optInt("sats", -1);
            boolean fix = o.optBoolean("fix", o.has("lat"));
            if (!fix || !o.has("lat") || !o.has("lon")) {
                map.setGpsLive(false);
                sensorStatus.setText("Sensor: " + espId + " menunggu sinyal GPS" + (sats >= 0 ? " (" + sats + " satelit)" : ""));
                return;
            }
            double lat = o.getDouble("lat"), lon = o.getDouble("lon");
            if (Double.isNaN(lat) || Double.isNaN(lon) || Math.abs(lat) > 90 || Math.abs(lon) > 180) {
                sensorStatus.setText("Sensor: " + espId + " koordinat GPS tidak valid");
                return;
            }
            map.setGps(lon, lat, true);
            prefs().edit()
                    .putLong("lat", Double.doubleToRawLongBits(lat))
                    .putLong("lon", Double.doubleToRawLongBits(lon))
                    .putLong("at", System.currentTimeMillis())
                    .putString("esp", espId)
                    .apply();
            StringBuilder s = new StringBuilder("Sensor: ").append(espId).append(" ").append(coord(lat, lon));
            if (sats >= 0) s.append(" · ").append(sats).append(" satelit");
            if (o.has("hdop")) s.append(String.format(Locale.US, " · HDOP %.1f", o.optDouble("hdop")));
            sensorStatus.setText(s);
        } catch (JSONException e) {
            map.setGpsLive(false);
            sensorStatus.setText("Sensor: " + espId + " jawaban /gps bukan JSON yang dikenal");
        }
    }

    static String coord(double lat, double lon) {
        return String.format(Locale.US, "%.6f, %.6f", lat, lon);
    }

    private static String ago(long ms) {
        long s = Math.max(0, ms / 1000);
        if (s < 60) return s + " dtk lalu";
        if (s < 3600) return s / 60 + " mnt lalu";
        if (s < 86400) return s / 3600 + " jam lalu";
        return s / 86400 + " hari lalu";
    }


    private void snack(int icon, int colorRes, String s) {
        Ui.snack(content, snackOffset(), icon, colorRes, s, null, null);
    }

    /** Di tab Peta pesan muncul di atas panel bawah, supaya tombol Tambah titik tetap terlihat. */
    private int snackOffset() {
        return tab == TAB_MAP && mapPanel != null ? mapPanel.getHeight() : 0;
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_LONG).show();
    }
}
