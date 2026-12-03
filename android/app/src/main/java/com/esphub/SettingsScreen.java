package com.esphub;

import android.animation.ObjectAnimator;
import android.app.AlertDialog;
import android.content.res.ColorStateList;
import android.graphics.drawable.ColorDrawable;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.View;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static android.view.ViewGroup.LayoutParams.MATCH_PARENT;
import static android.view.ViewGroup.LayoutParams.WRAP_CONTENT;

/** Layar Pengaturan: daftar ESP, tambah/ubah/hapus, dan kirim SSID/password baru ke ESP. */
final class SettingsScreen {

    static final String FACTORY_PASS = "12345678";

    private final MainActivity a;
    private LinearLayout listBox;
    private TextView listLabel;
    private EditText search;

    SettingsScreen(MainActivity a) { this.a = a; }

    View build() {
        LinearLayout screen = Ui.col(a);

        LinearLayout actions = Ui.row(a);
        TextView add = Ui.button(a, "Tambah ESP", true, R.drawable.ic_add);
        add.setOnClickListener(v -> edit(null));
        actions.addView(add, Ui.weight(1));
        actions.addView(Ui.gap(a, Ui.S2));
        TextView bulk = Ui.button(a, "Tambah banyak", false, R.drawable.ic_add);
        bulk.setOnClickListener(v -> bulkAdd());
        actions.addView(bulk, Ui.weight(1));
        screen.addView(actions, Ui.margins(a, Ui.S4, Ui.S1, Ui.S4, Ui.S3));

        search = Ui.search(a, "Cari ESP atau SSID", () -> refresh(0));
        screen.addView(search, Ui.margins(a, Ui.S4, 0, Ui.S4, Ui.S2));

        ScrollView scroll = new ScrollView(a);
        scroll.setOnScrollChangeListener((v, x, y, ox, oy) -> a.scrolled(y));
        LinearLayout inner = Ui.col(a);
        inner.setPadding(Ui.dp(a, Ui.S4), 0, Ui.dp(a, Ui.S4), Ui.dp(a, Ui.S5));
        listLabel = section("");
        inner.addView(listLabel);
        listBox = Ui.col(a);
        listBox.setBackground(Ui.round(a, R.color.card, 14));
        inner.addView(listBox);

        inner.addView(section("Bantuan"));
        TextView help = Ui.text(a,
                "ESP baru: SSID awal \"ESP32-xxxxxx\" (lihat daftar WiFi di HP), password awal "
                        + FACTORY_PASS + ".\nTambah ESP, centang \"Kirim juga ke ESP\", isi login awal, lalu Simpan.\n"
                        + "Lupa password ESP? Tahan tombol BOOT saat ESP dinyalakan (±3 detik) untuk reset ke awal.",
                13, R.color.sub, false);
        help.setLineSpacing(0, 1.15f);
        inner.addView(help);
        TextView guide = Ui.button(a, "Buka panduan bergambar", false, R.drawable.ic_help);
        guide.setOnClickListener(v -> a.openGuide());
        inner.addView(guide, Ui.margins(a, 0, Ui.S3, 0, 0));

        // Tampilan jarang diubah, jadi diletakkan paling bawah.
        inner.addView(section("Tampilan"));
        inner.addView(Ui.segmented(a, new String[]{"Ikuti sistem", "Terang", "Gelap"},
                MainActivity.themeMode(a), a::setThemeMode), Ui.lp(MATCH_PARENT, WRAP_CONTENT));
        scroll.addView(inner);
        screen.addView(scroll, new LinearLayout.LayoutParams(MATCH_PARENT, 0, 1));

        refresh(0);
        return screen;
    }

    /** Judul bagian: kecil, tebal, abu-abu, dengan jarak lebih besar di atas daripada di bawah (mengelompokkan isinya). */
    private TextView section(String s) {
        TextView t = Ui.text(a, s, 13, R.color.sub, true);
        t.setPadding(Ui.dp(a, Ui.S1), Ui.dp(a, Ui.S5), 0, Ui.dp(a, Ui.S2));
        return t;
    }

    /** Gambar ulang daftar. highlight = ESP yang baru disimpan: barisnya berkedip aksen pudar sebagai konfirmasi. */
    private void refresh(long highlight) {
        listBox.removeAllViews();
        String q = search.getText().toString().trim().toLowerCase(Locale.ROOT);
        List<Store.Esp> all = a.store().all();
        listLabel.setText("ESP terdaftar (" + all.size() + ")");
        int shown = 0;
        for (Store.Esp e : all) {
            if (!q.isEmpty() && !e.id.toLowerCase(Locale.ROOT).contains(q)
                    && !e.ssid.toLowerCase(Locale.ROOT).contains(q)) continue;
            if (shown++ > 0) {
                View line = new View(a);
                line.setBackgroundColor(Ui.color(a, R.color.line));
                listBox.addView(line, Ui.margins(a, Ui.S4, 0, Ui.S4, 0));
                line.getLayoutParams().height = 1;
            }
            LinearLayout row = Ui.row(a);
            row.setPadding(Ui.dp(a, Ui.S4), Ui.dp(a, Ui.S3), Ui.dp(a, Ui.S3), Ui.dp(a, Ui.S3));
            row.setBackground(Ui.pressable(a, false));
            row.setMinimumHeight(Ui.dp(a, 56));
            LinearLayout names = Ui.col(a);
            names.addView(Ui.oneLine(Ui.title(a, e.id, 16), TextUtils.TruncateAt.END));
            names.addView(Ui.oneLine(Ui.text(a, "SSID " + e.ssid + (e.pass.isEmpty() ? " · tanpa password" : ""),
                    13, R.color.sub, false), TextUtils.TruncateAt.END));
            row.addView(names, Ui.weight(1));
            ImageView chevron = new ImageView(a);
            chevron.setImageResource(R.drawable.ic_back);
            chevron.setRotation(180);
            chevron.setImageTintList(ColorStateList.valueOf(Ui.color(a, R.color.sub)));
            row.addView(chevron, Ui.lp(Ui.dp(a, 20), Ui.dp(a, 20)));
            row.setOnClickListener(v -> edit(e));
            row.setContentDescription("Ubah " + e.id);
            listBox.addView(row, Ui.lp(MATCH_PARENT, WRAP_CONTENT));
            if (e.key == highlight && Ui.motion()) {
                ColorDrawable flash = new ColorDrawable(Ui.color(a, R.color.accentTint));
                row.setForeground(flash);
                ObjectAnimator f = ObjectAnimator.ofInt(flash, "alpha", 255, 0);
                f.setStartDelay(250);
                f.setDuration(1100);
                f.start();
            }
        }
        if (shown == 0) {
            TextView t = Ui.text(a, all.isEmpty() ? "Belum ada ESP. Ketuk Tambah ESP di atas."
                    : "Tidak ada ESP yang cocok dengan \"" + search.getText().toString().trim() + "\".", 14, R.color.sub, false);
            t.setPadding(Ui.dp(a, Ui.S4), Ui.dp(a, Ui.S4), Ui.dp(a, Ui.S4), Ui.dp(a, Ui.S4));
            listBox.addView(t);
        }
    }

    // ---------------------------------------------------------------- tambah / ubah satu ESP

    /** Dipanggil dari layar Download yang masih kosong. */
    void addNew() { edit(null); }

    private Ui.Field field(LinearLayout into, String label, EditText e) {
        Ui.Field f = new Ui.Field(a, label, e);
        into.addView(f.root);
        return f;
    }

    private static void onText(EditText e, Runnable r) {
        e.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int x, int y, int z) { }
            @Override public void onTextChanged(CharSequence s, int x, int y, int z) { }
            @Override public void afterTextChanged(Editable s) { r.run(); }
        });
    }

    private boolean idTaken(String id, long key) {
        for (Store.Esp o : a.store().all()) if (o.key != key && o.id.equalsIgnoreCase(id)) return true;
        return false;
    }

    private void edit(Store.Esp src) {
        boolean isNew = src == null;
        Store.Esp e = isNew ? new Store.Esp() : src.copy();
        if (isNew) e.id = "ESP " + nextNumber();

        LinearLayout body = Ui.dialogBody(a);
        Ui.Field id = field(body, "ID (nama tampilan, juga nama folder unduhan)", Ui.textInput(a, "mis. ESP 1", e.id));
        Ui.Field ssid = field(body, "SSID WiFi ESP", Ui.textInput(a, "mis. ESP32-1", e.ssid));
        Ui.Field pass = field(body, "Password WiFi ESP", Ui.input(a, "8–63 karakter", e.pass, MainActivity.PASSWORD));
        CheckBox show = new CheckBox(a);
        show.setText("Tampilkan password");
        show.setTextColor(Ui.color(a, R.color.sub));
        show.setMinHeight(Ui.dp(a, 44));
        body.addView(show);

        CheckBox push = new CheckBox(a);
        push.setText("Kirim juga ke ESP (HP harus dekat ESP)");
        push.setTextColor(Ui.color(a, R.color.text));
        push.setMinHeight(Ui.dp(a, 44));
        body.addView(push);

        LinearLayout cur = Ui.col(a);
        Ui.Field curSsid = field(cur, "SSID ESP saat ini (sebelum diubah)",
                Ui.textInput(a, "mis. ESP32-A1B2C3", isNew ? "" : e.ssid));
        Ui.Field curPass = field(cur, "Password ESP saat ini",
                Ui.input(a, "password saat ini", isNew ? FACTORY_PASS : e.pass, MainActivity.PASSWORD));
        cur.setVisibility(View.GONE);
        body.addView(cur);

        // Peringatan langsung saat mengetik: boleh disimpan, tapi sebaiknya diketahui.
        Runnable passHint = () -> {
            if (pass.bad()) return;
            if (pass.text().isEmpty()) pass.warn("Tanpa password, siapa pun di dekat ESP bisa masuk ke WiFi-nya.");
            else pass.ok();
        };
        onText(pass.edit, passHint);
        passHint.run();

        show.setOnCheckedChangeListener((b, on) -> {
            int t = on ? InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD : MainActivity.PASSWORD;
            for (EditText f : new EditText[]{pass.edit, curPass.edit}) {
                f.setInputType(t);
                f.setTypeface(android.graphics.Typeface.DEFAULT);
                f.setSelection(f.length());
            }
        });
        push.setOnCheckedChangeListener((b, on) -> cur.setVisibility(on ? View.VISIBLE : View.GONE));

        AlertDialog.Builder builder = new AlertDialog.Builder(a)
                .setTitle(isNew ? "Tambah ESP" : "Ubah ESP")
                .setView(scroll(body))
                .setPositiveButton("Simpan", null)
                .setNegativeButton("Batal", null);
        if (!isNew) builder.setNeutralButton("Hapus", null);
        AlertDialog d = builder.show();

        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            Store.Esp n = e.copy();
            n.id = id.text().trim();
            n.ssid = ssid.text().trim();
            n.pass = pass.text();
            // Semua kesalahan ditandai sekaligus di kolomnya; kursor pindah ke kolom salah yang pertama.
            Ui.Field first = null;
            if (n.id.isEmpty()) { id.error("ID wajib diisi"); first = id; }
            else if (idTaken(n.id, n.key)) { id.error("ID \"" + n.id + "\" sudah dipakai ESP lain"); first = id; }
            int sb = n.ssid.getBytes(StandardCharsets.UTF_8).length;
            if (sb < 1 || sb > 32) { ssid.error("SSID harus 1–32 karakter"); if (first == null) first = ssid; }
            if (!n.pass.isEmpty() && (n.pass.length() < 8 || n.pass.length() > 63)) {
                pass.error("Password harus 8–63 karakter (sekarang " + n.pass.length() + ")");
                if (first == null) first = pass;
            } else if (push.isChecked() && n.pass.length() < 8) {
                // banyak firmware (mis. Aspol) diam-diam menolak password < 8 karakter
                pass.error("Untuk dikirim ke ESP, password minimal 8 karakter");
                if (first == null) first = pass;
            }
            if (push.isChecked() && curSsid.text().trim().isEmpty()) {
                curSsid.error("Isi SSID ESP saat ini");
                if (first == null) first = curSsid;
            }
            if (first != null) {
                Ui.haptic(v, false);
                first.edit.requestFocus();
                return;
            }
            if (push.isChecked()) {
                sendToEsp(n, curSsid.text().trim(), curPass.text(), d);
            } else {
                a.store().put(n);
                d.dismiss();
                refresh(n.key);
                a.snack(R.drawable.ic_check, R.color.ok, n.id + (isNew ? " ditambahkan" : " disimpan"), null, null);
            }
        });
        if (!isNew) {
            // Hapus langsung, tanpa dialog konfirmasi: kesalahan bisa diurungkan dari pesan di bawah layar.
            d.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> {
                Store.Esp gone = src.copy();
                a.store().remove(gone.key);
                d.dismiss();
                refresh(0);
                a.snack(R.drawable.ic_check, R.color.sub, gone.id + " dihapus dari daftar", "Urungkan", () -> {
                    a.store().restore(gone);
                    refresh(gone.key);
                });
            });
        }
    }

    /** Sambung ke ESP dengan login lama, kirim ID/SSID/password baru, lalu simpan di HP. */
    private void sendToEsp(Store.Esp n, String oldSsid, String oldPass, AlertDialog editDialog) {
        if (a.downloader().isBusy()) {
            a.snack(R.drawable.ic_warn, R.color.warn, "Tunggu unduhan selesai dulu, lalu Simpan lagi", null, null);
            return;
        }
        if (a.downloader().connectedKey() != 0) a.downloader().stopAll();  // lepas ESP yang masih tersambung
        AtomicBoolean cancel = new AtomicBoolean();
        LinearLayout body = Ui.dialogBody(a);
        LinearLayout r = Ui.row(a);
        r.setPadding(0, Ui.dp(a, 12), 0, Ui.dp(a, 8));
        r.addView(new ProgressBar(a), Ui.lp(Ui.dp(a, 36), Ui.dp(a, 36)));
        r.addView(Ui.gap(a, 14));
        r.addView(Ui.text(a, "Menyambung ke \"" + oldSsid + "\"…\nBila Android bertanya, pilih Hubungkan.", 14, R.color.text, false), Ui.weight(1));
        body.addView(r);
        AlertDialog prog = new AlertDialog.Builder(a)
                .setTitle("Mengirim ke ESP")
                .setView(body)
                .setCancelable(false)
                .setNegativeButton("Batal", (x, y) -> cancel.set(true))
                .show();

        a.withPermission(() -> new Thread(() -> {
            String err = null;
            try (EspLink link = EspLink.open(a, oldSsid, oldPass, cancel)) {
                // "pass" untuk firmware EspHub, "password" untuk firmware lain (mis. Aspol)
                link.postForm("/config", "id", n.id, "ssid", n.ssid, "pass", n.pass, "password", n.pass);
            } catch (IOException ex) {
                err = ex.getMessage();
            }
            String fe = err;
            a.runOnUiThread(() -> {
                if (prog.isShowing()) prog.dismiss();
                if (cancel.get()) return;
                if (fe == null) {
                    a.store().put(n);
                    editDialog.dismiss();
                    refresh(n.key);
                    a.snack(R.drawable.ic_check, R.color.ok, "Terkirim. " + n.id + " restart dengan WiFi baru.", null, null);
                } else {
                    new AlertDialog.Builder(a).setTitle("Gagal mengirim").setMessage(fe)
                            .setPositiveButton("OK", null).show();
                }
            });
        }).start());
    }

    // ---------------------------------------------------------------- tambah banyak sekaligus

    private void bulkAdd() {
        int start = nextNumber();
        LinearLayout body = Ui.dialogBody(a);
        Ui.Field idPrefix = field(body, "Awalan ID", Ui.textInput(a, "ESP ", "ESP "));
        Ui.Field ssidPrefix = field(body, "Awalan SSID", Ui.textInput(a, "ESP32-", "ESP32-"));
        LinearLayout nums = Ui.row(a);
        nums.setGravity(android.view.Gravity.TOP);
        LinearLayout c1 = Ui.col(a), c2 = Ui.col(a);
        Ui.Field from = field(c1, "Mulai nomor", Ui.input(a, "1", String.valueOf(start), MainActivity.NUMBER));
        Ui.Field count = field(c2, "Jumlah", Ui.input(a, "10", "10", MainActivity.NUMBER));
        nums.addView(c1, Ui.weight(1));
        nums.addView(Ui.gap(a, Ui.S3));
        nums.addView(c2, Ui.weight(1));
        body.addView(nums);
        Ui.Field pass = field(body, "Password (sama untuk semua)", Ui.input(a, "8–63 karakter", "", MainActivity.PASSWORD));
        TextView preview = Ui.text(a, "", 13, R.color.sub, false);
        preview.setPadding(0, Ui.dp(a, Ui.S3), 0, 0);
        body.addView(preview);

        Runnable update = () -> {
            int f = parse(from.edit, 1), c = parse(count.edit, 0);
            preview.setText(c <= 0 ? "" : "Contoh: " + idPrefix.text() + f + " → SSID " + ssidPrefix.text() + f
                    + (c > 1 ? "\n… sampai " + idPrefix.text() + (f + c - 1) : ""));
            // Peringatan: ID yang sudah ada akan dilewati, bukan ditimpa.
            int dup = 0;
            for (int i = f; c > 0 && c <= 1000 && i < f + c; i++) if (idTaken((idPrefix.text() + i).trim(), -1)) dup++;
            if (!count.bad()) {
                if (dup > 0) count.warn(dup + " ID sudah ada dan akan dilewati");
                else count.ok();
            }
            if (!pass.bad()) {
                if (pass.text().isEmpty()) pass.warn("Tanpa password, siapa pun bisa masuk ke WiFi ESP.");
                else pass.ok();
            }
        };
        for (Ui.Field x : new Ui.Field[]{idPrefix, ssidPrefix, from, count, pass}) onText(x.edit, update);
        update.run();

        AlertDialog d = new AlertDialog.Builder(a)
                .setTitle("Tambah banyak ESP")
                .setView(scroll(body))
                .setPositiveButton("Tambah", null)
                .setNegativeButton("Batal", null)
                .show();
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            int f = parse(from.edit, -1), c = parse(count.edit, 0);
            String p = pass.text();
            Ui.Field first = null;
            if (f < 0) { from.error("Isi angka, mis. 1"); first = from; }
            if (c < 1 || c > 1000) { count.error("Jumlah 1–1000"); if (first == null) first = count; }
            if (!p.isEmpty() && (p.length() < 8 || p.length() > 63)) {
                pass.error("Password harus 8–63 karakter (sekarang " + p.length() + ")");
                if (first == null) first = pass;
            }
            if (first != null) {
                Ui.haptic(v, false);
                first.edit.requestFocus();
                return;
            }
            Set<String> used = new HashSet<>();
            for (Store.Esp o : a.store().all()) used.add(o.id.toLowerCase(Locale.ROOT));
            List<Store.Esp> items = new ArrayList<>();
            int skipped = 0;
            for (int i = f; i < f + c; i++) {
                Store.Esp e = new Store.Esp();
                e.id = (idPrefix.text() + i).trim();
                e.ssid = (ssidPrefix.text() + i).trim();
                e.pass = p;
                if (!used.add(e.id.toLowerCase(Locale.ROOT)) || e.ssid.getBytes(StandardCharsets.UTF_8).length > 32) {
                    skipped++;
                    continue;
                }
                items.add(e);
            }
            a.store().putAll(items);
            d.dismiss();
            refresh(0);
            a.snack(R.drawable.ic_check, items.isEmpty() ? R.color.warn : R.color.ok, items.size() + " ESP ditambahkan"
                    + (skipped > 0 ? ", " + skipped + " dilewati (ID sudah ada)" : ""), null, null);
        });
    }

    // ---------------------------------------------------------------- bantuan

    /** Nomor berikutnya = angka terbesar di akhir ID + 1. */
    private int nextNumber() {
        int max = 0;
        Pattern p = Pattern.compile("(\\d+)\\s*$");
        for (Store.Esp e : a.store().all()) {
            Matcher m = p.matcher(e.id);
            if (m.find()) {
                try { max = Math.max(max, Integer.parseInt(m.group(1))); } catch (NumberFormatException ignored) { }
            }
        }
        return max + 1;
    }

    private static int parse(EditText e, int def) {
        try { return Integer.parseInt(e.getText().toString().trim()); } catch (NumberFormatException x) { return def; }
    }

    private ScrollView scroll(View v) {
        ScrollView s = new ScrollView(a);
        s.addView(v);
        return s;
    }
}
