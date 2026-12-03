package com.esphub;

import android.Manifest;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static android.view.ViewGroup.LayoutParams.MATCH_PARENT;
import static android.view.ViewGroup.LayoutParams.WRAP_CONTENT;

public class MainActivity extends Activity implements Downloader.Listener {

    private Store store;
    private Downloader dl;

    private TextView title;
    private ImageView headerBtn, mapBtn, helpBtn, backBtn;
    private View headerLine;
    private FrameLayout content;
    private boolean inSettings;
    private SettingsScreen settings;

    // layar Download
    private LinearLayout cardsBox;
    private EditText search;
    private TextView summary, allBtn, noMatch;
    private View empty, bottomBar, bottomLine, noMatchBox;
    private ScrollView scroll;
    private final Map<Long, Card> cards = new HashMap<>();
    private final Set<Long> collapsed = new HashSet<>();

    private Runnable afterPermission;

    static final int THEME_SYSTEM = 0, THEME_LIGHT = 1, THEME_DARK = 2;

    static int themeMode(Context c) {
        return c.getSharedPreferences("ui", MODE_PRIVATE).getInt("theme", THEME_SYSTEM);
    }

    /** Ganti tema lalu muat ulang layar (tetap di layar yang sama). */
    void setThemeMode(int mode) {
        if (mode == themeMode(this)) return;
        getSharedPreferences("ui", MODE_PRIVATE).edit().putInt("theme", mode).apply();
        recreate();
    }

    /** Konfigurasi untuk memaksa terang/gelap (resource values-night/ ikut terpilih), null = ikut sistem. */
    static Configuration themeOverride(Context base) {
        int mode = themeMode(base);
        if (mode == THEME_SYSTEM) return null;
        Configuration c = new Configuration();
        c.uiMode = (base.getResources().getConfiguration().uiMode & ~Configuration.UI_MODE_NIGHT_MASK)
                | (mode == THEME_DARK ? Configuration.UI_MODE_NIGHT_YES : Configuration.UI_MODE_NIGHT_NO);
        return c;
    }

    /** Ikon status bar gelap di tema terang, terang di tema gelap. */
    static void applyBars(Activity a) {
        if (a.getResources().getBoolean(R.bool.lightBars)) {
            a.getWindow().getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        }
    }

    @Override
    protected void attachBaseContext(Context base) {
        super.attachBaseContext(base);
        Configuration c = themeOverride(base);
        if (c != null) applyOverrideConfiguration(c);
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putBoolean("settings", inSettings);
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        store = Store.get(this);
        dl = Downloader.get(this);
        settings = new SettingsScreen(this);

        LinearLayout root = Ui.col(this);
        root.setFitsSystemWindows(true);

        // Header = navigasi: Peta, Panduan, Pengaturan. Halaman yang sedang dibuka ditandai aksen.
        LinearLayout header = Ui.row(this);
        header.setPadding(Ui.dp(this, Ui.S1), Ui.dp(this, Ui.S2), Ui.dp(this, Ui.S1), Ui.dp(this, Ui.S2));
        backBtn = Ui.iconButton(this, R.drawable.ic_back, "Kembali ke Download", v -> showDownloads());
        header.addView(backBtn);
        title = Ui.title(this, "", 22);
        title.setPadding(Ui.dp(this, Ui.S3), 0, 0, 0);
        header.addView(title, Ui.weight(1));
        mapBtn = Ui.iconButton(this, R.drawable.ic_map, "Peta",
                v -> startActivity(new Intent(this, MapActivity.class)));
        header.addView(mapBtn);
        helpBtn = Ui.iconButton(this, R.drawable.ic_help, "Panduan", v -> openGuide());
        header.addView(helpBtn);
        headerBtn = Ui.iconButton(this, R.drawable.ic_settings, "Pengaturan",
                v -> { if (inSettings) showDownloads(); else showSettings(); });
        header.addView(headerBtn);
        root.addView(header);
        // Garis di bawah header muncul hanya saat isi digulir ke bawahnya.
        headerLine = Ui.divider(this);
        headerLine.setAlpha(0f);
        root.addView(headerLine);

        content = new FrameLayout(this);
        root.addView(content, new LinearLayout.LayoutParams(MATCH_PARENT, 0, 1));
        setContentView(root);
        applyBars(this);

        if (b != null && b.getBoolean("settings")) showSettings();
        else showDownloads();
    }

    @Override
    protected void onResume() {
        super.onResume();
        dl.setListener(this);
        if (!inSettings) refreshAll();
        onBusy(dl.isBusy());
    }

    @Override
    protected void onDestroy() {
        dl.clearListener(this);  // saat recreate(), activity baru mungkin sudah terdaftar
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (inSettings) showDownloads();
        else super.onBackPressed();
    }

    // ---------------------------------------------------------------- layar

    private void showSettings() {
        inSettings = true;
        title.setText("Pengaturan");
        title.setPadding(0, 0, 0, 0);
        backBtn.setVisibility(View.VISIBLE);
        Ui.setActive(headerBtn, true);
        headerBtn.setContentDescription("Pengaturan (sedang dibuka). Ketuk untuk kembali");
        swap(settings.build());
    }

    /** Ganti isi layar dengan fade singkat, supaya perpindahan halaman terasa. */
    private void swap(View next) {
        content.removeAllViews();
        content.addView(next);
        scrolled(0);
        if (Ui.motion()) {
            next.setAlpha(0f);
            next.animate().alpha(1f).setDuration(160).start();
        }
    }

    /** Dipanggil saat isi layar digulir. */
    void scrolled(int y) {
        float want = y > 0 ? 1f : 0f;
        if (headerLine.getAlpha() != want) headerLine.animate().alpha(want).setDuration(120).start();
    }

    /** Pesan di bawah layar, di atas bilah bawah bila ada. */
    void snack(int icon, int colorRes, String msg, String action, Runnable onAction) {
        int off = !inSettings && bottomBar != null && bottomBar.getVisibility() == View.VISIBLE ? bottomBar.getHeight() + 1 : 0;
        Ui.snack(content, off, icon, colorRes, msg, action, onAction);
    }

    void showDownloads() {
        inSettings = false;
        title.setText("Download");
        title.setPadding(Ui.dp(this, Ui.S3), 0, 0, 0);
        backBtn.setVisibility(View.GONE);
        Ui.setActive(headerBtn, false);
        headerBtn.setContentDescription("Pengaturan");

        LinearLayout screen = Ui.col(this);

        search = Ui.search(this, "Cari ESP atau SSID", this::applyFilter);
        screen.addView(search, Ui.margins(this, Ui.S4, Ui.S1, Ui.S4, Ui.S3));

        scroll = new ScrollView(this);
        cardsBox = Ui.col(this);
        cardsBox.setPadding(Ui.dp(this, Ui.S4), 0, Ui.dp(this, Ui.S4), Ui.dp(this, Ui.S4));
        cardsBox.setClipToPadding(false);
        scroll.addView(cardsBox);
        scroll.setOnScrollChangeListener((v, x, y, ox, oy) -> { scrolled(y); revealVisible(); });
        screen.addView(scroll, new LinearLayout.LayoutParams(MATCH_PARENT, 0, 1));

        // Layar kosong: jelaskan langkah pertama dan beri tombolnya langsung.
        LinearLayout emptyBox = Ui.col(this);
        emptyBox.setGravity(Gravity.CENTER_HORIZONTAL);
        emptyBox.setPadding(Ui.dp(this, Ui.S5), Ui.dp(this, 48), Ui.dp(this, Ui.S5), 0);
        TextView emptyTitle = Ui.title(this, "Belum ada ESP", 18);
        emptyTitle.setGravity(Gravity.CENTER);
        emptyBox.addView(emptyTitle);
        TextView emptyText = Ui.text(this, "Daftarkan SSID dan password WiFi tiap ESP, lalu file CSV-nya bisa diunduh dari sini.",
                14, R.color.sub, false);
        emptyText.setGravity(Gravity.CENTER);
        emptyText.setPadding(0, Ui.dp(this, Ui.S2), 0, Ui.dp(this, Ui.S5));
        emptyBox.addView(emptyText);
        TextView emptyAdd = Ui.button(this, "Tambah ESP", true, R.drawable.ic_add);
        emptyAdd.setOnClickListener(v -> { showSettings(); settings.addNew(); });
        emptyBox.addView(emptyAdd);
        TextView emptyGuide = Ui.button(this, "Lihat panduan", false, R.drawable.ic_help);
        emptyGuide.setOnClickListener(v -> openGuide());
        emptyBox.addView(emptyGuide, Ui.margins(this, 0, Ui.S2, 0, 0));
        empty = emptyBox;
        cardsBox.addView(emptyBox);

        // Pencarian tanpa hasil: sebut kata yang dicari dan beri jalan keluarnya.
        LinearLayout nm = Ui.col(this);
        nm.setGravity(Gravity.CENTER_HORIZONTAL);
        nm.setPadding(Ui.dp(this, Ui.S5), Ui.dp(this, 40), Ui.dp(this, Ui.S5), 0);
        noMatch = Ui.text(this, "", 15, R.color.sub, false);
        noMatch.setGravity(Gravity.CENTER);
        nm.addView(noMatch);
        TextView clear = Ui.button(this, "Hapus pencarian", false, R.drawable.ic_close);
        clear.setOnClickListener(v -> search.setText(""));
        nm.addView(clear, Ui.margins(this, 0, Ui.S4, 0, 0));
        noMatchBox = nm;
        cardsBox.addView(nm);

        bottomLine = Ui.divider(this);
        screen.addView(bottomLine);
        LinearLayout bottom = Ui.row(this);
        bottomBar = bottom;
        bottom.setPadding(Ui.dp(this, Ui.S4), Ui.dp(this, Ui.S3), Ui.dp(this, Ui.S4), Ui.dp(this, Ui.S3));
        bottom.setBackgroundColor(Ui.color(this, R.color.card));
        summary = Ui.text(this, "", 13, R.color.sub, false);
        summary.setCompoundDrawablePadding(Ui.dp(this, Ui.S2));
        bottom.addView(summary, Ui.weight(1));
        bottom.addView(Ui.gap(this, Ui.S3));
        allBtn = Ui.button(this, "Unduh semua", true, R.drawable.ic_download);
        allBtn.setOnClickListener(v -> {
            if (dl.isBusy()) dl.stopAll();
            else downloadAllVisible();
        });
        bottom.addView(allBtn);
        screen.addView(bottom, Ui.lp(MATCH_PARENT, WRAP_CONTENT));

        swap(screen);

        cards.clear();
        for (Store.Esp e : store.all()) {
            Card c = new Card(e);
            cards.put(e.key, c);
            cardsBox.addView(c.root, Ui.margins(this, 0, 0, 0, Ui.S3));
            c.bind(e, dl.job(e.key));
            Ui.hideForReveal(c.root);
        }
        applyFilter();
        onBusy(dl.isBusy());
    }

    /** Kartu yang masuk layar (saat dibuka atau digulir) muncul satu per satu dari bawah. */
    private void revealVisible() {
        if (scroll == null) return;
        int bottom = scroll.getScrollY() + scroll.getHeight();
        long delay = 0;
        for (Store.Esp e : store.all()) {
            Card c = cards.get(e.key);
            if (c == null || c.root.getVisibility() != View.VISIBLE || c.revealed) continue;
            if (c.root.getTop() > bottom) break;
            c.revealed = true;
            Ui.reveal(c.root, delay);
            delay = Math.min(delay + 50, 250);
        }
    }

    private void refreshAll() {
        for (Store.Esp e : store.all()) {
            Card c = cards.get(e.key);
            if (c != null) c.bind(e, dl.job(e.key));
        }
        updateSummary();
    }

    private void applyFilter() {
        String q = search.getText().toString().trim().toLowerCase(Locale.ROOT);
        int shown = 0;
        for (Store.Esp e : store.all()) {
            Card c = cards.get(e.key);
            if (c == null) continue;
            boolean match = q.isEmpty() || e.id.toLowerCase(Locale.ROOT).contains(q)
                    || e.ssid.toLowerCase(Locale.ROOT).contains(q);
            c.root.setVisibility(match ? View.VISIBLE : View.GONE);
            if (match) shown++;
        }
        boolean none = cards.isEmpty();
        empty.setVisibility(none ? View.VISIBLE : View.GONE);
        noMatchBox.setVisibility(!none && shown == 0 ? View.VISIBLE : View.GONE);
        noMatch.setText("Tidak ada ESP yang cocok dengan \"" + search.getText().toString().trim() + "\".");
        scroll.post(this::revealVisible);
        // Tanpa ESP, kolom cari dan bilah bawah tidak berguna.
        search.setVisibility(none ? View.GONE : View.VISIBLE);
        bottomBar.setVisibility(none ? View.GONE : View.VISIBLE);
        bottomLine.setVisibility(none ? View.GONE : View.VISIBLE);
        allBtn.setTag(shown);
        updateSummary();
    }

    private List<Long> visibleKeys() {
        List<Long> out = new ArrayList<>();
        for (Store.Esp e : store.all()) {
            Card c = cards.get(e.key);
            if (c != null && c.root.getVisibility() == View.VISIBLE) out.add(e.key);
        }
        return out;
    }

    private void downloadAllVisible() {
        List<Long> keys = visibleKeys();
        if (keys.isEmpty()) { toast("Tidak ada ESP untuk diunduh"); return; }
        withPermission(() -> { for (Long k : keys) dl.fullDownload(k); });
    }

    private void updateSummary() {
        if (summary == null || inSettings) return;
        int total = cards.size();
        long ck = dl.connectedKey();
        Store.Esp connected = ck != 0 ? store.find(ck) : null;
        if (dl.isBusy()) {
            int left = dl.pendingFull();
            summary.setText(left > 0 ? "Mengunduh, " + left + " ESP lagi antri" : "Sedang bekerja");
            spin(summary, true);
            allBtn.setText("Batalkan");
            icon(allBtn, R.drawable.ic_close);
            allBtn.setEnabled(true);
        } else {
            Object shown = allBtn.getTag();
            int n = shown instanceof Integer ? (Integer) shown : total;
            summary.setText(connected != null ? "Tersambung ke " + connected.id : total + " ESP terdaftar");
            spin(summary, false);
            allBtn.setText(n == total ? "Unduh semua" : "Unduh " + n + " ESP");
            icon(allBtn, R.drawable.ic_download);
            allBtn.setEnabled(n > 0);
        }
    }

    /** Spinner kecil di depan teks: tanda ada proses yang berjalan. */
    private void spin(TextView t, boolean on) {
        Ui.Spin cur = t.getCompoundDrawablesRelative()[0] instanceof Ui.Spin ? (Ui.Spin) t.getCompoundDrawablesRelative()[0] : null;
        if (on == (cur != null)) return;
        if (on) {
            Ui.Spin s = new Ui.Spin(Ui.color(this, R.color.accent), Ui.dp(this, 2));
            int h = Math.round(t.getPaint().getFontSpacing());
            s.setBounds(0, 0, h, h);
            t.setCompoundDrawablesRelative(s, null, null, null);
            s.start();
        } else {
            cur.stop();
            t.setCompoundDrawablesRelative(null, null, null, null);
        }
    }

    /** Ganti ikon tombol hanya bila berbeda (bind dipanggil sering). */
    private static void icon(TextView b, int res) {
        Object cur = b.getTag(R.id.tag_icon);
        if (cur instanceof Integer && (Integer) cur == res && !(b.getCompoundDrawablesRelative()[0] instanceof Ui.Spin)) return;
        Ui.loading(b, false);
        Ui.setIcon(b, res);
    }

    // ---------------------------------------------------------------- Downloader.Listener

    @Override
    public void onJob(long key) {
        if (inSettings) return;
        Card c = cards.get(key);
        Store.Esp e = store.find(key);
        if (c != null && e != null) c.bind(e, dl.job(key));
        updateSummary();
    }

    @Override
    public void onBusy(boolean busy) {
        if (busy || dl.connectedKey() != 0) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        updateSummary();
    }

    // ---------------------------------------------------------------- izin

    /** Minta izin WiFi bila perlu, lalu jalankan aksi (tetap dicoba walau izin ditolak). */
    void withPermission(Runnable action) {
        String perm = Build.VERSION.SDK_INT >= 33
                ? Manifest.permission.NEARBY_WIFI_DEVICES
                : Manifest.permission.ACCESS_FINE_LOCATION;
        if (checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED) {
            action.run();
            return;
        }
        afterPermission = action;
        String[] req = Build.VERSION.SDK_INT >= 33
                ? new String[]{perm}
                : new String[]{perm, Manifest.permission.ACCESS_COARSE_LOCATION};
        requestPermissions(req, 1);
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        boolean ok = results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED;
        if (!ok) toast("Tanpa izin ini, Android mungkin menolak sambungan ke ESP");
        Runnable r = afterPermission;
        afterPermission = null;
        if (r != null) r.run();
    }

    static final String SHEETS = "com.google.android.apps.docs.editors.sheets";

    /** Buka CSV di Google Sheets; bila tidak terpasang, pengguna memilih aplikasi lain. */
    void openCsv(Downloader.FileState f) {
        Intent view = new Intent(Intent.ACTION_VIEW)
                .setDataAndType(f.saved, "text/csv")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivity(new Intent(view).setPackage(SHEETS));
        } catch (ActivityNotFoundException e) {
            try {
                startActivity(Intent.createChooser(view, "Buka " + Downloader.shortName(f.path) + " dengan"));
            } catch (ActivityNotFoundException e2) {
                toast("Tidak ada aplikasi untuk membuka CSV. Pasang Google Sheets dari Play Store.");
            }
        }
    }

    void openGuide() {
        startActivity(new Intent(this, GuideActivity.class));
    }

    void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }

    // ---------------------------------------------------------------- kartu per ESP

    private final class Card {
        final long key;
        final LinearLayout root, filesBox;
        final TextView name, ssid, chip, msg, btn, allFilesBtn, webBtn, mapOpenBtn;
        final LinearLayout actions;
        final List<FileRow> rows = new ArrayList<>();
        boolean revealed;
        int lastSt = -1;

        Card(Store.Esp e) {
            key = e.key;
            root = Ui.col(MainActivity.this);
            root.setBackground(Ui.round(MainActivity.this, R.color.card, 14));
            int p = Ui.dp(MainActivity.this, Ui.S4);
            root.setPadding(p, p, p, p);

            LinearLayout top = Ui.row(MainActivity.this);
            LinearLayout names = Ui.col(MainActivity.this);
            name = Ui.oneLine(Ui.title(MainActivity.this, "", 17), TextUtils.TruncateAt.END);
            ssid = Ui.oneLine(Ui.text(MainActivity.this, "", 13, R.color.sub, false), TextUtils.TruncateAt.END);
            names.addView(name);
            names.addView(ssid);
            top.addView(names, Ui.weight(1));
            chip = Ui.text(MainActivity.this, "", 12, R.color.sub, true);
            chip.setPadding(Ui.dp(MainActivity.this, 8), Ui.dp(MainActivity.this, 3),
                    Ui.dp(MainActivity.this, 8), Ui.dp(MainActivity.this, 3));
            top.addView(chip);
            top.addView(Ui.gap(MainActivity.this, Ui.S2));
            btn = Ui.button(MainActivity.this, "Buka", false, R.drawable.ic_wifi);
            btn.setOnClickListener(v -> {
                if (dl.connectedKey() == key) dl.stopAll();
                else withPermission(() -> dl.open(key));
            });
            top.addView(btn);
            root.addView(top);
            names.setBackground(Ui.pressable(MainActivity.this, false));
            names.setOnClickListener(v -> {
                if (!collapsed.remove(key)) collapsed.add(key);
                Store.Esp cur = store.find(key);
                if (cur != null) bind(cur, dl.job(key));
            });

            msg = Ui.text(MainActivity.this, "", 12, R.color.sub, false);
            msg.setPadding(0, Ui.dp(MainActivity.this, Ui.S2), 0, 0);
            root.addView(msg);

            filesBox = Ui.col(MainActivity.this);
            root.addView(filesBox, Ui.margins(MainActivity.this, 0, Ui.S2, 0, 0));

            // "Unduh semua (N)" punya baris sendiri: di sepertiga lebar, teksnya terpotong jadi dua baris.
            allFilesBtn = Ui.button(MainActivity.this, "", true, R.drawable.ic_download);
            allFilesBtn.setOnClickListener(v -> withPermission(() -> dl.downloadAllFiles(key)));
            root.addView(allFilesBtn, Ui.margins(MainActivity.this, 0, Ui.S3, 0, 0));

            actions = Ui.row(MainActivity.this);
            webBtn = Ui.button(MainActivity.this, "Buka web", false, R.drawable.ic_globe);
            webBtn.setOnClickListener(v -> startActivity(new Intent(MainActivity.this, BrowserActivity.class)));
            actions.addView(webBtn, Ui.weight(1));
            actions.addView(Ui.gap(MainActivity.this, Ui.S2));
            mapOpenBtn = Ui.button(MainActivity.this, "Peta GPS", false, R.drawable.ic_map);
            mapOpenBtn.setOnClickListener(v -> startActivity(new Intent(MainActivity.this, MapActivity.class)));
            actions.addView(mapOpenBtn, Ui.weight(1));
            root.addView(actions, Ui.margins(MainActivity.this, 0, Ui.S2, 0, 0));
        }

        void bind(Store.Esp e, Downloader.Job j) {
            name.setText(e.id);
            List<Downloader.FileState> files = j.files;
            boolean show = !collapsed.contains(key);
            String fileCount = files.isEmpty() ? "" : "  ·  " + files.size() + " file" + (show ? "  ▾" : "  ▸");
            ssid.setText(e.ssid + fileCount);

            long sum = 0, done = 0;
            int notDone = 0;
            for (Downloader.FileState f : files) {
                if (f.size > 0) sum += f.size;
                done += f.done;
                if (f.st == Downloader.F_WAIT || f.st == Downloader.F_ERR) notDone++;
            }
            int pct = sum > 0 ? (int) Math.min(100, done * 100 / sum) : 0;

            boolean connected = dl.connectedKey() == key;
            switch (j.st) {
                case Downloader.QUEUED: chip("Antri", R.color.warn); break;
                case Downloader.CONNECTING: chip("Menyambung", R.color.accent); break;
                case Downloader.LISTING: chip("Membaca", R.color.accent); break;
                case Downloader.READY: chip("Tersambung", R.color.ok); break;
                case Downloader.DOWNLOADING: chip(dl.pendingFull() > 0 || !connected ? pct + "%" : "Mengunduh", R.color.accent); break;
                case Downloader.DONE: chip("Selesai", R.color.ok); break;
                case Downloader.ERROR: chip("Gagal", R.color.err); break;
                case Downloader.CANCELLED: chip("Batal", R.color.sub); break;
                default: chip("", R.color.sub);
            }
            msg.setText(j.msg);
            msg.setVisibility(j.msg.isEmpty() ? View.GONE : View.VISIBLE);
            msg.setTextColor(Ui.color(MainActivity.this, j.st == Downloader.ERROR ? R.color.err : R.color.sub));

            boolean waiting = !connected && j.active();  // sedang antri / menyambung
            btn.setText(connected ? "Putus" : "Buka");
            if (waiting) Ui.loading(btn, true);
            else icon(btn, connected ? R.drawable.ic_close : R.drawable.ic_wifi);
            feedback(e, j);

            filesBox.setVisibility(show && !files.isEmpty() ? View.VISIBLE : View.GONE);
            boolean canAll = show && notDone > 0 && j.st != Downloader.DOWNLOADING;
            allFilesBtn.setText("Unduh semua (" + notDone + ")");
            allFilesBtn.setVisibility(canAll ? View.VISIBLE : View.GONE);
            webBtn.setVisibility(connected ? View.VISIBLE : View.GONE);
            mapOpenBtn.setVisibility(connected ? View.VISIBLE : View.GONE);
            actions.setVisibility(connected ? View.VISIBLE : View.GONE);
            // Garis tepi hijau menandai ESP yang sedang tersambung (hanya satu pada satu waktu).
            GradientDrawable cardBg = Ui.round(MainActivity.this, R.color.card, 14);
            if (connected) cardBg.setStroke(Ui.dp(MainActivity.this, 2), Ui.color(MainActivity.this, R.color.ok));
            root.setBackground(cardBg);
            if (!show) return;
            if (rows.size() != files.size()) {
                filesBox.removeAllViews();
                rows.clear();
                for (int i = 0; i < files.size(); i++) {
                    FileRow r = new FileRow(key);
                    rows.add(r);
                    if (i > 0) filesBox.addView(Ui.divider(MainActivity.this));
                    filesBox.addView(r.root, Ui.lp(MATCH_PARENT, WRAP_CONTENT));
                }
            }
            for (int i = 0; i < files.size(); i++) rows.get(i).bind(files.get(i));
        }

        /** Konfirmasi saat status berubah: getar + pesan bila selesai, getar tolak bila gagal. */
        private void feedback(Store.Esp e, Downloader.Job j) {
            int prev = lastSt;
            lastSt = j.st;
            if (prev == -1 || prev == j.st) return;
            if (j.st == Downloader.DONE) {
                int ok = 0;
                for (Downloader.FileState f : j.files) if (f.st == Downloader.F_OK) ok++;
                snack(R.drawable.ic_check, R.color.ok, ok + " file dari " + e.id + " tersimpan di Download/ESP32Hub", null, null);
            } else if (j.st == Downloader.ERROR) {
                Ui.haptic(root, false);
                Ui.shake(chip);
            } else if (j.st == Downloader.READY && (prev == Downloader.CONNECTING || prev == Downloader.LISTING)) {
                Ui.haptic(root, true);
            }
        }

        private void chip(String s, int colorRes) {
            boolean changed = !s.contentEquals(chip.getText());
            chip.setText(s);
            Ui.chip(chip, colorRes);
            chip.setVisibility(s.isEmpty() ? View.GONE : View.VISIBLE);
            if (changed && !s.isEmpty() && !s.endsWith("%")) Ui.pop(chip);
        }
    }

    /** Satu baris file: ketuk untuk mengunduh. */
    private final class FileRow {
        final long key;
        final LinearLayout root = Ui.col(MainActivity.this);
        final TextView name = Ui.oneLine(Ui.text(MainActivity.this, "", 14, R.color.text, false), TextUtils.TruncateAt.MIDDLE);
        final TextView info = Ui.text(MainActivity.this, "", 12, R.color.sub, false);
        final TextView action = Ui.text(MainActivity.this, "", 14, R.color.accent, true);
        final ProgressBar bar = Ui.bar(MainActivity.this);
        Downloader.FileState file;
        int lastSt = -1;

        FileRow(long key) {
            this.key = key;
            root.setPadding(Ui.dp(MainActivity.this, Ui.S1), Ui.dp(MainActivity.this, Ui.S3),
                    Ui.dp(MainActivity.this, Ui.S1), Ui.dp(MainActivity.this, Ui.S3));
            root.setMinimumHeight(Ui.dp(MainActivity.this, 56));
            root.setBackground(Ui.pressable(MainActivity.this, false));
            Ui.pressFeel(root, 0.98f);
            action.setLetterSpacing(-0.01f);
            action.setCompoundDrawablePadding(Ui.dp(MainActivity.this, Ui.S1));
            LinearLayout line = Ui.row(MainActivity.this);
            LinearLayout texts = Ui.col(MainActivity.this);
            texts.addView(name);
            texts.addView(info);
            line.addView(texts, Ui.weight(1));
            action.setPadding(Ui.dp(MainActivity.this, Ui.S3), 0, 0, 0);
            line.addView(action);
            root.addView(line);
            root.addView(bar, Ui.margins(MainActivity.this, 0, Ui.S2, 0, 0));
            bar.getLayoutParams().height = Ui.dp(MainActivity.this, 6);
            // Ketuk: file sudah ada -> buka (Google Sheets), belum -> unduh. Tekan lama: unduh ulang.
            root.setOnClickListener(v -> {
                Downloader.FileState f = file;
                if (f == null) return;
                if (f.st == Downloader.F_OK && f.saved != null) openCsv(f);
                else withPermission(() -> dl.downloadFile(key, f));
            });
            root.setOnLongClickListener(v -> {
                Downloader.FileState f = file;
                if (f == null || f.st == Downloader.F_QUEUED || f.st == Downloader.F_RUN) return false;
                Ui.haptic(v, true);
                snack(R.drawable.ic_download, R.color.accent, "Mengunduh ulang " + Downloader.shortName(f.path), null, null);
                withPermission(() -> dl.downloadFile(key, f));
                return true;
            });
        }

        void bind(Downloader.FileState f) {
            file = f;
            int prev = lastSt;
            lastSt = f.st;
            name.setText(Downloader.shortName(f.path));
            int permille = f.size > 0 ? (int) Math.min(1000, f.done * 1000 / f.size) : (f.st == Downloader.F_OK ? 1000 : 0);
            bar.setProgress(permille);
            bar.setVisibility(f.st == Downloader.F_RUN ? View.VISIBLE : View.GONE);
            bar.setIndeterminate(f.st == Downloader.F_RUN && f.size <= 0);
            boolean busy = f.st == Downloader.F_QUEUED || f.st == Downloader.F_RUN;
            root.setClickable(!busy);
            switch (f.st) {
                case Downloader.F_QUEUED:
                    info.setText(Ui.size(f.size));
                    action("Antri", R.color.warn, 0);
                    break;
                case Downloader.F_RUN:
                    if (f.size > 0) {
                        info.setText(Ui.size(f.done) + " / " + Ui.size(f.size));
                        action(permille / 10 + "%", R.color.accent, 0);
                    } else {  // ESP tidak mengirim Content-Length
                        info.setText(Ui.size(f.done) + " diterima");
                        action("…", R.color.accent, 0);
                    }
                    break;
                case Downloader.F_OK:
                    info.setText(Ui.size(f.done) + " · " + (f.savedName != null ? f.savedName : "tersimpan"));
                    action("Buka", R.color.ok, R.drawable.ic_check);
                    // Baru selesai diunduh: tanda centang meletup dan HP bergetar pelan.
                    if (prev == Downloader.F_RUN) { Ui.pop(action); Ui.haptic(action, true); }
                    break;
                case Downloader.F_ERR:
                    info.setText(Ui.size(f.size) + " · gagal");
                    action("Ulangi", R.color.err, R.drawable.ic_error);
                    break;
                default:
                    info.setText(Ui.size(f.size));
                    action("Unduh", R.color.accent, R.drawable.ic_download);
            }
        }

        private void action(String s, int colorRes, int iconRes) {
            action.setText(s);
            int col = Ui.color(MainActivity.this, colorRes);
            action.setTextColor(col);
            Object cur = action.getTag(R.id.tag_icon);
            if (!(cur instanceof Integer) || (Integer) cur != iconRes) Ui.setIcon(action, iconRes);
            action.setCompoundDrawableTintList(android.content.res.ColorStateList.valueOf(col));
        }
    }

    // dipakai SettingsScreen
    Store store() { return store; }
    Downloader downloader() { return dl; }

    static final int PASSWORD = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD;
    static final int NUMBER = InputType.TYPE_CLASS_NUMBER;
}
