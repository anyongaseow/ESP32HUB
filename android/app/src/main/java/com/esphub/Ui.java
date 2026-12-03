package com.esphub;

import android.animation.AnimatorSet;
import android.animation.ObjectAnimator;
import android.animation.StateListAnimator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.TypedArray;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Animatable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Build;
import android.os.SystemClock;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

/** Pembuat view kecil-kecilan, supaya tidak perlu library UI (APK tetap kecil). */
final class Ui {

    private Ui() { }

    /** Skala spasi (dp). Semua jarak di aplikasi diambil dari sini supaya ritmenya sama di tiap layar. */
    static final int S1 = 4, S2 = 8, S3 = 12, S4 = 16, S5 = 24;

    static int dp(Context c, float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, c.getResources().getDisplayMetrics()));
    }

    static int color(Context c, int res) {
        return c.getColor(res);
    }

    static int alpha(int color, int a) {
        return (color & 0x00FFFFFF) | (a << 24);
    }

    static GradientDrawable round(Context c, int colorRes, float radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color(c, colorRes));
        g.setCornerRadius(dp(c, radiusDp));
        return g;
    }

    private static GradientDrawable shape(Context c, int fill, int stroke, float strokeDp, float radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        if (strokeDp > 0) g.setStroke(dp(c, strokeDp), stroke);
        g.setCornerRadius(dp(c, radiusDp));
        return g;
    }

    static LinearLayout col(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    static LinearLayout row(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    static TextView text(Context c, String s, float sp, int colorRes, boolean bold) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color(c, colorRes));
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    /** Judul: tebal dan sedikit dirapatkan, karena huruf besar terlihat renggang. */
    static TextView title(Context c, String s, float sp) {
        TextView t = text(c, s, sp, R.color.text, true);
        t.setLetterSpacing(-0.02f);
        return t;
    }

    static TextView oneLine(TextView t, TextUtils.TruncateAt where) {
        t.setSingleLine(true);
        t.setEllipsize(where);
        return t;
    }

    // ------------------------------------------------------------------ tombol

    /** Tombol: primary = isi warna aksen, selain itu = garis tipis. Tinggi 44dp supaya mudah diketuk di lapangan. */
    static TextView button(Context c, String s, boolean primary) {
        return button(c, s, primary, 0);
    }

    /**
     * Tombol dengan state lengkap: default, hover (mouse/stylus), fokus (keyboard), ditekan (lebih gelap + sedikit mengecil),
     * nonaktif (abu-abu). Ikon opsional seukuran tinggi baris teks.
     */
    static TextView button(Context c, String s, boolean primary, int iconRes) {
        TextView b = text(c, s, 14, R.color.text, true);
        b.setLetterSpacing(-0.01f);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(c, S4), dp(c, 10), dp(c, S4), dp(c, 10));
        b.setMinHeight(dp(c, 44));
        b.setSingleLine(true);
        b.setEllipsize(TextUtils.TruncateAt.END);

        int fg = color(c, primary ? R.color.onAccent : R.color.accent);
        ColorStateList text = new ColorStateList(
                new int[][]{{-android.R.attr.state_enabled}, {android.R.attr.state_activated}, {}},
                new int[]{color(c, R.color.disabledText), color(c, R.color.disabledText), fg});
        b.setTextColor(text);
        b.setCompoundDrawableTintList(text);

        int accent = color(c, R.color.accent), line = color(c, R.color.line), card = color(c, R.color.card);
        StateListDrawable st = new StateListDrawable();
        GradientDrawable off = shape(c, color(c, R.color.disabledBg), 0, 0, 10);
        st.addState(new int[]{-android.R.attr.state_enabled}, off);
        // "activated" = terlihat nonaktif tapi tetap bisa diketuk untuk menjelaskan alasannya (dipakai di Peta).
        st.addState(new int[]{android.R.attr.state_activated}, off);
        if (primary) {
            st.addState(new int[]{android.R.attr.state_pressed}, shape(c, color(c, R.color.accentPressed), 0, 0, 10));
            st.addState(new int[]{android.R.attr.state_focused}, shape(c, color(c, R.color.accentHover), color(c, R.color.text), 2, 10));
            st.addState(new int[]{android.R.attr.state_hovered}, shape(c, color(c, R.color.accentHover), 0, 0, 10));
            st.addState(new int[]{}, shape(c, accent, 0, 0, 10));
        } else {
            int tint = color(c, R.color.accentTint);
            st.addState(new int[]{android.R.attr.state_pressed}, shape(c, alpha(accent, 0x33), accent, 1, 10));
            st.addState(new int[]{android.R.attr.state_focused}, shape(c, tint, accent, 2, 10));
            st.addState(new int[]{android.R.attr.state_hovered}, shape(c, tint, accent, 1, 10));
            st.addState(new int[]{}, shape(c, card, line, 1, 10));
        }
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(color(c, R.color.press)), st, null));
        if (iconRes != 0) setIcon(b, iconRes);
        pressFeel(b, 0.96f);
        b.setClickable(true);
        b.setFocusable(true);
        return b;
    }

    /** Ikon di kiri teks, tingginya = tinggi baris teks, supaya sejajar dengan huruf. */
    static void setIcon(TextView b, int iconRes) {
        Drawable old = b.getCompoundDrawablesRelative()[0];
        if (old instanceof Spin) ((Spin) old).stop();
        b.setTag(R.id.tag_icon, iconRes);
        if (iconRes == 0) {
            b.setCompoundDrawablesRelative(null, null, null, null);
            return;
        }
        Drawable d = b.getContext().getDrawable(iconRes).mutate();
        int h = Math.round(b.getPaint().getFontSpacing());
        d.setBounds(0, 0, h, h);
        b.setCompoundDrawablesRelative(d, null, null, null);
        b.setCompoundDrawablePadding(dp(b.getContext(), 6));
    }

    /** Tombol sedang memuat: ikon diganti spinner, tombol tidak bisa diketuk, warnanya tetap (bukan abu-abu nonaktif). */
    static void loading(TextView b, boolean on) {
        Drawable cur = b.getCompoundDrawablesRelative()[0];
        boolean spinning = cur instanceof Spin;
        if (on == spinning) return;
        if (on) {
            int h = Math.round(b.getPaint().getFontSpacing());
            Spin s = new Spin(b.getCurrentTextColor(), dp(b.getContext(), 2));
            s.setBounds(0, 0, h, h);
            b.setCompoundDrawablesRelative(s, null, null, null);
            b.setCompoundDrawablePadding(dp(b.getContext(), 6));
            s.start();
            b.setClickable(false);
        } else {
            Object icon = b.getTag(R.id.tag_icon);
            setIcon(b, icon instanceof Integer ? (Integer) icon : 0);
            b.setClickable(true);
        }
    }

    /** Spinner kecil yang digambar sendiri, supaya bisa duduk di dalam tombol atau teks. */
    static final class Spin extends Drawable implements Animatable, Runnable {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private float angle;
        private boolean running;

        Spin(int color, float stroke) {
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeWidth(stroke);
            p.setColor(color);
        }

        @Override public void draw(Canvas c) {
            float in = p.getStrokeWidth();
            r.set(getBounds());
            r.inset(in, in);
            c.drawArc(r, angle, 270, false, p);
        }

        @Override public void run() {
            angle = (angle + 10) % 360;
            invalidateSelf();
            if (running) scheduleSelf(this, SystemClock.uptimeMillis() + 16);
        }

        @Override public void start() {
            if (running) return;
            running = true;
            scheduleSelf(this, SystemClock.uptimeMillis() + 16);
        }

        @Override public void stop() {
            running = false;
            unscheduleSelf(this);
        }

        @Override public boolean isRunning() { return running; }
        @Override public void setAlpha(int a) { p.setAlpha(a); }
        @Override public void setColorFilter(ColorFilter f) { p.setColorFilter(f); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    /** Saat ditekan, view sedikit mengecil lalu memantul kembali: tanda sentuhan diterima. */
    static void pressFeel(View v, float scale) {
        StateListAnimator a = new StateListAnimator();
        AnimatorSet down = new AnimatorSet();
        down.playTogether(ObjectAnimator.ofFloat(v, View.SCALE_X, scale), ObjectAnimator.ofFloat(v, View.SCALE_Y, scale));
        down.setDuration(motion() ? 90 : 0);
        AnimatorSet up = new AnimatorSet();
        up.playTogether(ObjectAnimator.ofFloat(v, View.SCALE_X, 1f), ObjectAnimator.ofFloat(v, View.SCALE_Y, 1f));
        up.setDuration(motion() ? 180 : 0);
        up.setInterpolator(new OvershootInterpolator(2.5f));
        a.addState(new int[]{android.R.attr.state_pressed, android.R.attr.state_enabled}, down);
        a.addState(new int[]{}, up);
        v.setStateListAnimator(a);
    }

    /** Latar ripple dari tema untuk baris yang bisa diketuk (pengganti selector Holo lama). */
    static Drawable pressable(Context c, boolean borderless) {
        TypedArray a = c.obtainStyledAttributes(new int[]{borderless
                ? android.R.attr.selectableItemBackgroundBorderless
                : android.R.attr.selectableItemBackground});
        Drawable d = a.getDrawable(0);
        a.recycle();
        return d;
    }

    /** Tombol ikon 48x48dp di header. Tekan lama menampilkan namanya (tooltip). */
    static ImageView iconButton(Context c, int res, String desc, View.OnClickListener l) {
        ImageView v = new ImageView(c);
        int p = dp(c, S3);
        v.setPadding(p, p, p, p);
        v.setImageResource(res);
        v.setContentDescription(desc);
        v.setTooltipText(desc);
        v.setImageTintList(ColorStateList.valueOf(color(c, R.color.text)));
        v.setBackground(pressable(c, true));
        v.setOnClickListener(l);
        v.setLayoutParams(lp(dp(c, 48), dp(c, 48)));
        pressFeel(v, 0.9f);
        return v;
    }

    /** Tandai tombol ikon sebagai halaman yang sedang dibuka: ikon beraksen di atas latar aksen pudar. */
    static void setActive(ImageView v, boolean on) {
        Context c = v.getContext();
        v.setImageTintList(ColorStateList.valueOf(color(c, on ? R.color.accent : R.color.text)));
        if (on) {
            GradientDrawable g = round(c, R.color.accentTint, 12);
            v.setBackground(new RippleDrawable(ColorStateList.valueOf(color(c, R.color.press)), g, null));
        } else {
            v.setBackground(pressable(c, true));
        }
        v.setSelected(on);
    }

    /** Label status berlatar warna status yang dipudarkan. Berubah teks = sedikit "meletup" agar perubahan terlihat. */
    static void chip(TextView t, int colorRes) {
        int col = color(t.getContext(), colorRes);
        t.setBackground(shape(t.getContext(), alpha(col, 0x24), 0, 0, 6));
        t.setTextColor(col);
    }

    static void pop(View v) {
        if (!motion()) return;
        v.setScaleX(0.8f);
        v.setScaleY(0.8f);
        v.animate().scaleX(1f).scaleY(1f).setDuration(260).setInterpolator(new OvershootInterpolator(3f)).start();
    }

    /** Getar kiri-kanan singkat: "ada yang salah di sini". */
    static void shake(View v) {
        if (!motion()) return;
        float d = dp(v.getContext(), 6);
        ObjectAnimator a = ObjectAnimator.ofFloat(v, View.TRANSLATION_X, 0, -d, d, -d * 0.6f, d * 0.6f, 0);
        a.setDuration(320);
        a.start();
    }

    /** Getaran HP: konfirmasi atau penolakan. */
    static void haptic(View v, boolean ok) {
        int k;
        if (Build.VERSION.SDK_INT >= 30) k = ok ? HapticFeedbackConstants.CONFIRM : HapticFeedbackConstants.REJECT;
        else k = ok ? HapticFeedbackConstants.VIRTUAL_KEY : HapticFeedbackConstants.LONG_PRESS;
        v.performHapticFeedback(k);
    }

    /** Animasi dimatikan pengguna (Opsi developer / aksesibilitas)? Maka semua gerakan dilewati. */
    static boolean motion() {
        return ValueAnimator.areAnimatorsEnabled();
    }

    /** Kartu muncul dari bawah saat masuk layar. */
    static void reveal(View v, long delay) {
        if (!motion()) { v.setAlpha(1f); v.setTranslationY(0); return; }
        v.animate().alpha(1f).translationY(0).setStartDelay(delay).setDuration(240)
                .setInterpolator(new DecelerateInterpolator(1.6f)).start();
    }

    static void hideForReveal(View v) {
        if (!motion()) return;
        v.setAlpha(0f);
        v.setTranslationY(dp(v.getContext(), S4));
    }

    // ------------------------------------------------------------------ snackbar

    /** Pesan singkat di bawah layar (berhasil, gagal, atau bisa diurungkan). Hilang sendiri setelah beberapa detik. */
    static void snack(FrameLayout host, int bottomPx, int iconRes, int colorRes, String msg, String action, Runnable onAction) {
        Context c = host.getContext();
        View old = host.findViewWithTag("snack");
        if (old != null) host.removeView(old);

        LinearLayout bar = row(c);
        bar.setTag("snack");
        GradientDrawable bg = shape(c, color(c, R.color.card), color(c, R.color.line), 1, 12);
        bar.setBackground(bg);
        bar.setElevation(dp(c, 6));  // satu-satunya elemen yang mengambang di atas isi
        bar.setPadding(dp(c, S4), dp(c, S2), dp(c, S2), dp(c, S2));
        bar.setMinimumHeight(dp(c, 52));

        ImageView icon = new ImageView(c);
        icon.setImageResource(iconRes);
        icon.setImageTintList(ColorStateList.valueOf(color(c, colorRes)));
        int ih = dp(c, 20);
        bar.addView(icon, lp(ih, ih));
        bar.addView(gap(c, S3));
        TextView t = text(c, msg, 14, R.color.text, false);
        t.setPadding(0, dp(c, S2), 0, dp(c, S2));
        bar.addView(t, weight(1));
        if (action != null) {
            TextView a = text(c, action, 14, R.color.accent, true);
            a.setLetterSpacing(-0.01f);
            a.setGravity(Gravity.CENTER);
            a.setMinHeight(dp(c, 40));
            a.setPadding(dp(c, S3), 0, dp(c, S3), 0);
            a.setBackground(pressable(c, false));
            a.setOnClickListener(v -> {
                dismiss(host, bar);
                if (onAction != null) onAction.run();
            });
            bar.addView(a);
        }

        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
        int m = dp(c, S4);
        p.setMargins(m, 0, m, bottomPx + dp(c, S3));
        host.addView(bar, p);

        haptic(host, colorRes != R.color.err);
        if (motion()) {
            bar.setAlpha(0f);
            bar.setTranslationY(dp(c, S5));
            bar.animate().alpha(1f).translationY(0).setDuration(220).setInterpolator(new DecelerateInterpolator()).start();
            pop(icon);
        }
        bar.postDelayed(() -> dismiss(host, bar), action != null ? 5000 : 3200);
    }

    private static void dismiss(FrameLayout host, View bar) {
        if (bar.getParent() != host) return;
        if (!motion()) { host.removeView(bar); return; }
        bar.animate().alpha(0f).translationY(dp(host.getContext(), S3)).setDuration(160)
                .withEndAction(() -> host.removeView(bar)).start();
    }

    // ------------------------------------------------------------------ input

    /**
     * Kolom isian lengkap: label di atas (beraksen saat fokus), kotak dengan garis tebal saat fokus,
     * garis merah + pesan saat salah, garis kuning + pesan untuk peringatan yang boleh diabaikan.
     */
    static final class Field {
        final LinearLayout root;
        final TextView label, msg;
        final EditText edit;
        private int state;  // 0 normal, 1 peringatan, 2 salah

        Field(Context c, String labelText, EditText e) {
            edit = e;
            root = col(c);
            label = Ui.text(c, labelText, 13, R.color.sub, true);
            label.setPadding(0, dp(c, S3), 0, dp(c, S1 + 2));
            root.addView(label);
            e.setMinHeight(dp(c, 48));
            e.setPadding(dp(c, S3), dp(c, 10), dp(c, S3), dp(c, 10));
            root.addView(e, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            msg = Ui.text(c, "", 12, R.color.err, false);
            msg.setPadding(0, dp(c, S1 + 2), 0, 0);
            msg.setCompoundDrawablePadding(dp(c, 6));
            msg.setVisibility(View.GONE);
            root.addView(msg);
            e.setOnFocusChangeListener((v, f) -> paint());
            e.addTextChangedListener(new TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s, int a, int b, int x) { }
                @Override public void onTextChanged(CharSequence s, int a, int b, int x) { }
                @Override public void afterTextChanged(Editable s) { if (state == 2) ok(); }  // mengetik = mencoba memperbaiki
            });
            paint();
        }

        String text() { return edit.getText().toString(); }

        void ok() { state = 0; paint(); }

        /** Salah: tidak bisa disimpan. Kolom bergetar supaya mata langsung ke sana. */
        void error(String m) {
            boolean was = state == 2;
            state = 2;
            show(m, R.color.err, R.drawable.ic_error);
            paint();
            if (!was) shake(root);
        }

        /** Peringatan: boleh disimpan, tapi pengguna sebaiknya tahu. */
        void warn(String m) {
            if (state == 2) return;
            state = 1;
            show(m, R.color.warn, R.drawable.ic_warn);
            paint();
        }

        boolean bad() { return state == 2; }

        private void show(String m, int colorRes, int icon) {
            Context c = root.getContext();
            msg.setText(m);
            msg.setTextColor(color(c, colorRes));
            Drawable d = c.getDrawable(icon).mutate();
            int h = Math.round(msg.getPaint().getFontSpacing());
            d.setBounds(0, 0, h, h);
            d.setTint(color(c, colorRes));
            msg.setCompoundDrawablesRelative(d, null, null, null);
            if (msg.getVisibility() != View.VISIBLE) {
                msg.setVisibility(View.VISIBLE);
                if (motion()) { msg.setAlpha(0f); msg.animate().alpha(1f).setDuration(160).start(); }
            }
        }

        private void paint() {
            Context c = root.getContext();
            boolean focus = edit.hasFocus();
            int stroke = state == 2 ? R.color.err : state == 1 ? R.color.warn : focus ? R.color.accent : R.color.line;
            edit.setBackground(shape(c, color(c, R.color.card), color(c, stroke), focus || state != 0 ? 2 : 1, 10));
            label.setTextColor(color(c, state == 2 ? R.color.err : focus ? R.color.accent : R.color.sub));
            if (state == 0) msg.setVisibility(View.GONE);
        }
    }

    /** Kolom cari dengan ikon kaca pembesar dan garis aksen saat fokus. */
    static EditText search(Context c, String hint, Runnable onChange) {
        EditText e = textInput(c, hint, "");
        Drawable d = c.getDrawable(R.drawable.ic_search).mutate();
        int h = Math.round(e.getPaint().getFontSpacing());
        d.setBounds(0, 0, h, h);
        d.setTint(color(c, R.color.sub));
        e.setCompoundDrawablesRelative(d, null, null, null);
        e.setCompoundDrawablePadding(dp(c, 10));
        e.setMinHeight(dp(c, 48));
        e.setPadding(dp(c, S3 + 2), dp(c, 10), dp(c, S3 + 2), dp(c, 10));
        Runnable paint = () -> e.setBackground(shape(c, color(c, R.color.card),
                color(c, e.hasFocus() ? R.color.accent : R.color.card), e.hasFocus() ? 2 : 1, 12));
        paint.run();
        e.setOnFocusChangeListener((v, f) -> paint.run());
        e.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int x) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int x) { }
            @Override public void afterTextChanged(Editable s) { onChange.run(); }
        });
        return e;
    }

    /** Garis pemisah 1px. */
    static View divider(Context c) {
        View v = new View(c);
        v.setBackgroundColor(color(c, R.color.line));
        v.setLayoutParams(lp(ViewGroup.LayoutParams.MATCH_PARENT, 1));
        return v;
    }

    /** Pilihan bersebelahan (mis. Sistem / Terang / Gelap): yang aktif terisi aksen. */
    static LinearLayout segmented(Context c, String[] names, int current, java.util.function.IntConsumer pick) {
        LinearLayout box = row(c);
        GradientDrawable bg = round(c, R.color.card, 10);
        bg.setStroke(dp(c, 1), color(c, R.color.line));
        box.setBackground(bg);
        int pad = dp(c, 3);
        box.setPadding(pad, pad, pad, pad);
        for (int i = 0; i < names.length; i++) {
            final int idx = i;
            boolean on = i == current;
            TextView t = text(c, names[i], 14, on ? R.color.onAccent : R.color.text, on);
            t.setLetterSpacing(-0.01f);
            t.setGravity(Gravity.CENTER);
            t.setMinHeight(dp(c, 40));
            if (on) t.setBackground(round(c, R.color.accent, 8));
            else t.setBackground(pressable(c, false));
            t.setOnClickListener(v -> {
                if (idx == current) return;
                haptic(v, true);
                pick.accept(idx);
            });
            box.addView(t, weight(1));
        }
        return box;
    }

    static ProgressBar bar(Context c) {
        ProgressBar p = new ProgressBar(c, null, android.R.attr.progressBarStyleHorizontal);
        p.setMax(1000);
        p.setProgressTintList(ColorStateList.valueOf(color(c, R.color.accent)));
        p.setProgressBackgroundTintList(ColorStateList.valueOf(color(c, R.color.line)));
        p.setIndeterminateTintList(ColorStateList.valueOf(color(c, R.color.accent)));
        return p;
    }

    static EditText input(Context c, String hint, String value, int inputType) {
        EditText e = new EditText(c);
        e.setHint(hint);
        e.setText(value);
        e.setSingleLine(true);
        e.setInputType(inputType);
        e.setTypeface(Typeface.DEFAULT);  // input password default-nya monospace
        e.setTextColor(color(c, R.color.text));
        e.setHintTextColor(color(c, R.color.sub));
        e.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        return e;
    }

    static EditText textInput(Context c, String hint, String value) {
        return input(c, hint, value, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
    }

    static TextView label(Context c, String s) {
        TextView t = text(c, s, 13, R.color.sub, true);
        t.setPadding(0, dp(c, S3), 0, dp(c, S1));
        return t;
    }

    static LinearLayout.LayoutParams lp(int w, int h) {
        return new LinearLayout.LayoutParams(w, h);
    }

    static LinearLayout.LayoutParams weight(float w) {
        return new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, w);
    }

    static LinearLayout.LayoutParams margins(Context c, int l, int t, int r, int b) {
        LinearLayout.LayoutParams p = lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.setMargins(dp(c, l), dp(c, t), dp(c, r), dp(c, b));
        return p;
    }

    static View gap(Context c, int dpW) {
        View v = new View(c);
        v.setLayoutParams(lp(dp(c, dpW), 1));
        return v;
    }

    static String size(long b) {
        if (b < 0) return "?";
        if (b < 1024) return b + " B";
        if (b < 1024 * 1024) return String.format(java.util.Locale.US, "%.1f KB", b / 1024.0);
        return String.format(java.util.Locale.US, "%.2f MB", b / 1048576.0);
    }

    /** Padding dialog yang rapi. */
    static LinearLayout dialogBody(Context c) {
        LinearLayout l = col(c);
        l.setPadding(dp(c, S5), dp(c, S1), dp(c, S5), dp(c, S2));
        return l;
    }

}
