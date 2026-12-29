package com.darker.foldglue;

import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.graphics.drawable.Drawable;
import android.media.*;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.net.*;
import java.util.concurrent.*;
import rikka.shizuku.Shizuku;

public class Main extends Activity {
    private final ExecutorService sender = Executors.newSingleThreadExecutor();
    private volatile DataOutputStream out;
    private volatile Socket socket;
    private volatile boolean alive;
    private boolean right;
    private String host;
    private int pin;

    private FrameLayout host_;
    private boolean onStart = true;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        pin = getPreferences(0).getInt("code", 10_000_000 + new java.security.SecureRandom().nextInt(90_000_000));
        getPreferences(0).edit().putInt("code", pin).apply();
        host_ = new FrameLayout(this);
        setContentView(host_);
        startPage(0);
    }

    @Override public void onBackPressed() {
        if (alive) recreate();
        else if (!onStart) startPage(-1);
        else super.onBackPressed();
    }

    /** dir: 1 вперёд, -1 назад, 0 появление. */
    private void show(LinearLayout page, Style st, int dir) {
        ScrollView scroll = new ScrollView(st.c);
        scroll.setBackgroundColor(st.background());
        scroll.addView(page);
        View old = host_.getChildAt(host_.getChildCount() - 1);
        host_.addView(scroll);
        float w = getResources().getDisplayMetrics().widthPixels;
        scroll.setAlpha(0);
        scroll.setTranslationX(dir * w);
        scroll.animate().alpha(1).translationX(0).setDuration(350)
                .setInterpolator(new android.view.animation.DecelerateInterpolator(2));
        if (old != null) old.animate().alpha(0).translationX(-dir * w / 3).setDuration(300)
                .withEndAction(() -> host_.removeView(old));
        for (int i = 0; i < page.getChildCount(); i++) {
            View v = page.getChildAt(i);
            v.setAlpha(0);
            v.setTranslationY(60);
            v.animate().alpha(1).translationY(0).setStartDelay(80 + i * 45L).setDuration(300);
        }
        getWindow().setStatusBarColor(st.background());
        getWindow().setNavigationBarColor(st.background());
        int light = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
        getWindow().getDecorView().getWindowInsetsController().setSystemBarsAppearance(st.dark ? 0 : light, light);
    }

    private LinearLayout page(Style st, String title) {
        LinearLayout box = new LinearLayout(st.c);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(48, 120, 48, 48);
        TextView t = new TextView(st.c);
        t.setText(title);
        t.setTextSize(32);
        add(box, t);
        return box;
    }

    private Button big(Style st, String text, int icon, Runnable action) {
        Button btn = st.button();
        btn.setText(text);
        Drawable d = getDrawable(icon).mutate();
        d.setTint(btn.getCurrentTextColor());
        d.setBounds(0, 0, 72, 72);
        btn.setCompoundDrawables(d, null, null, null);
        btn.setCompoundDrawablePadding(24);
        btn.setMinHeight(160);
        btn.setOnClickListener(v -> v.animate().scaleX(0.94f).scaleY(0.94f).setDuration(80).withEndAction(() -> {
            v.animate().scaleX(1).scaleY(1).setDuration(120);
            action.run();
        }));
        return btn;
    }

    private void startPage(int dir) {
        onStart = true;
        Style st = new Style(this);
        LinearLayout box = page(st, "FoldGlue");
        add(box, big(st, "Телефон A (левый)", R.drawable.ic_left, () -> pageA()));
        add(box, big(st, "Телефон B (правый)", R.drawable.ic_right, () -> pageB()));
        add(box, big(st, "Дизайн", R.drawable.ic_settings, () -> settings(1)));
        show(box, st, dir);
    }

    private void pageA() {
        if (!onStart) return;
        onStart = false;
        Style st = new Style(this);
        LinearLayout box = page(st, "Телефон A");
        TextView info = new TextView(st.c);
        info.setText("Код для B: " + pin);
        info.setTextSize(20);
        add(box, info);
        add(box, big(st, "Запустить", R.drawable.ic_left, this::startServer));
        show(box, st, 1);
    }

    private void pageB() {
        if (!onStart) return;
        onStart = false;
        Style st = new Style(this);
        LinearLayout box = page(st, "Телефон B");
        EditText ip = new EditText(st.c);
        ip.setHint("IP телефона A");
        ip.setText(getPreferences(0).getString("ip", ""));
        EditText code = new EditText(st.c);
        code.setHint("Код с телефона A");
        code.setInputType(2);
        add(box, ip);
        add(box, code);
        add(box, big(st, "Подключиться", R.drawable.ic_right, () -> {
            try { pin = Integer.parseInt(code.getText().toString()); }
            catch (NumberFormatException e) { toast("Введи код"); return; }
            String address = ip.getText().toString().trim();
            getPreferences(0).edit().putString("ip", address).apply();
            view(address, true);
        }));
        show(box, st, 1);
    }

    private void settings(int dir) {
        onStart = false;
        Style st = new Style(this);
        LinearLayout box = page(st, "Дизайн");
        CompoundButton dark = st.toggle();
        dark.setText("Тёмная тема");
        dark.setChecked(st.dark);
        dark.setOnCheckedChangeListener((v, on) -> { Style.prefs(this).edit().putBoolean("dark", on).apply(); settings(0); });
        add(box, dark);
        for (int i = 0; i < Style.NAMES.length; i++) {
            final int n = i;
            RadioButton r = st.radio();
            r.setText(Style.NAMES[i]);
            r.setChecked(st.kind == i);
            r.setOnClickListener(v -> { Style.prefs(this).edit().putInt("kind", n).apply(); settings(0); });
            add(box, r);
        }
        show(box, st, dir);
    }

    private void add(LinearLayout box, View v) {
        var lp = new LinearLayout.LayoutParams(-1, -2);
        lp.setMargins(0, 12, 0, 12);
        box.addView(v, lp);
    }

    private void startServer() {
        if (!Shizuku.pingBinder()) { toast("Запусти Shizuku"); return; }
        if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
            Shizuku.requestPermission(1);
            toast("Разреши доступ и нажми ещё раз");
            return;
        }
        var args = new Shizuku.UserServiceArgs(new ComponentName(this, FoldService.class))
                .daemon(false).processNameSuffix("fold").version(3);
        Shizuku.bindUserService(args, new ServiceConnection() {
            @Override public void onServiceConnected(ComponentName n, IBinder binder) {
                try {
                    IFold.Stub.asInterface(binder).start(pin);
                    view("127.0.0.1", false);
                } catch (Exception e) { toast(e.toString()); }
            }
            @Override public void onServiceDisconnected(ComponentName n) { toast("Сервис отвалился"); }
        });
    }

    private void view(String address, boolean isRight) {
        host = address;
        right = isRight;
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().setDecorFitsSystemWindows(false);
        var bars = getWindow().getInsetsController();
        bars.hide(WindowInsets.Type.systemBars());
        bars.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);

        FrameLayout root = new FrameLayout(this);
        SurfaceView screen = new SurfaceView(this);
        var size = getWindowManager().getMaximumWindowMetrics().getBounds();
        root.addView(screen, new FrameLayout.LayoutParams(size.width() * 2, size.height()));
        if (right) screen.setTranslationX(-size.width());
        screen.setOnTouchListener((v, e) -> { send(e, v.getWidth(), v.getHeight()); return true; });

        Style st = new Style(this);
        LinearLayout buttons = new LinearLayout(st.c);
        int[] icons = {R.drawable.ic_hide, R.drawable.ic_back, R.drawable.ic_home, R.drawable.ic_recent,
                R.drawable.ic_close, R.drawable.ic_vol_down, R.drawable.ic_vol_up, R.drawable.ic_exit};
        int side = Math.min((int) (48 * getResources().getDisplayMetrics().density), size.width() / icons.length);
        for (int i = 0; i < icons.length; i++) {
            final int n = i;
            ImageButton btn = new ImageButton(st.c);
            btn.setImageResource(icons[i]);
            var color = st.c.obtainStyledAttributes(new int[]{android.R.attr.textColorPrimary});
            btn.setImageTintList(color.getColorStateList(0));
            color.recycle();
            btn.setScaleType(ImageView.ScaleType.FIT_CENTER);
            btn.setPadding(side / 5, side / 5, side / 5, side / 5);
            btn.setAlpha(0.7f);
            btn.setOnClickListener(v -> {
                v.animate().scaleX(0.8f).scaleY(0.8f).setDuration(70)
                        .withEndAction(() -> v.animate().scaleX(1).scaleY(1).setDuration(110));
                if (n == 0) fold(buttons);
                else if (n == 7) recreate();
                else write(new byte[]{1, (byte) (n - 1)});
            });
            buttons.addView(btn, new LinearLayout.LayoutParams(side, side));
        }
        root.addView(buttons, new FrameLayout.LayoutParams(-2, -2,
                Gravity.BOTTOM | (right ? Gravity.RIGHT : Gravity.LEFT)));
        buttons.setTranslationY(side);
        buttons.animate().translationY(0).setStartDelay(300).setDuration(350);
        setContentView(root);

        screen.getHolder().addCallback(new SurfaceHolder.Callback() {
            @Override public void surfaceCreated(SurfaceHolder h) {
                alive = true;
                new Thread(() -> receive(h.getSurface())).start();
            }
            @Override public void surfaceChanged(SurfaceHolder h, int f, int w, int ht) { }
            @Override public void surfaceDestroyed(SurfaceHolder h) {
                alive = false;
                try { if (socket != null) socket.close(); } catch (IOException ignored) { }
            }
        });
    }

    /** Свернуть панель до одной кнопки и развернуть обратно. */
    private void fold(LinearLayout panel) {
        boolean hide = panel.getChildAt(1).getVisibility() == View.VISIBLE;
        android.transition.TransitionManager.beginDelayedTransition((ViewGroup) panel.getParent());
        for (int i = 1; i < panel.getChildCount(); i++) panel.getChildAt(i).setVisibility(hide ? View.GONE : View.VISIBLE);
        panel.getChildAt(0).animate().rotation(hide ? 180 : 0);
    }

    private void receive(Surface surface) {
        while (alive && surface.isValid()) {
            MediaCodec decoder = null;
            boolean accepted = false;
            try (Socket s = new Socket(host, FoldService.PORT)) {
                socket = s;
                s.setTcpNoDelay(true);
                DataOutputStream o = new DataOutputStream(s.getOutputStream());
                o.writeInt(pin);
                out = o;
                DataInputStream in = new DataInputStream(s.getInputStream());
                MediaFormat f = MediaFormat.createVideoFormat("video/avc", FoldService.W, FoldService.H);
                f.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 2_000_000);
                f.setInteger(MediaFormat.KEY_LOW_LATENCY, 1);
                decoder = MediaCodec.createDecoderByType("video/avc");
                decoder.configure(f, surface, null, 0);
                decoder.start();
                final MediaCodec d = decoder;
                new Thread(() -> {
                    var info = new MediaCodec.BufferInfo();
                    try {
                        while (true) {
                            int i = d.dequeueOutputBuffer(info, 10_000);
                            if (i >= 0) d.releaseOutputBuffer(i, true);
                        }
                    } catch (IllegalStateException stopped) { }
                }).start();
                int flags = MediaCodec.BUFFER_FLAG_CODEC_CONFIG;
                while (alive) {
                    byte[] data = new byte[in.readInt()];
                    in.readFully(data);
                    accepted = true;
                    int i = d.dequeueInputBuffer(-1);
                    d.getInputBuffer(i).put(data);
                    d.queueInputBuffer(i, 0, data.length, System.nanoTime() / 1000, flags);
                    flags = 0;
                }
            } catch (EOFException e) {
                if (right && !accepted) {
                    alive = false;
                    runOnUiThread(() -> { toast("A не принял код (после 5 ошибок ждать 5 минут)"); recreate(); });
                }
                SystemClock.sleep(1000);
            } catch (Exception e) {
                SystemClock.sleep(1000);
            } finally {
                out = null;
                if (decoder != null) decoder.release();
            }
        }
    }

    private void send(MotionEvent e, int w, int h) {
        var bytes = new ByteArrayOutputStream();
        var d = new DataOutputStream(bytes);
        try {
            d.write(new byte[]{0, (byte) e.getActionMasked(), (byte) e.getActionIndex(), (byte) e.getPointerCount()});
            for (int i = 0; i < e.getPointerCount(); i++) {
                d.writeInt(e.getPointerId(i));
                d.writeFloat(e.getX(i) * FoldService.W / w);
                d.writeFloat(e.getY(i) * FoldService.H / h);
            }
        } catch (IOException impossible) { }
        write(bytes.toByteArray());
    }

    private void write(byte[] data) {
        sender.execute(() -> {
            try { if (out != null) out.write(data); } catch (IOException ignored) { }
        });
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }
}
