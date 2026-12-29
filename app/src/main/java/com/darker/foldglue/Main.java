package com.darker.foldglue;

import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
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

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        menu();
    }

    private void menu() {
        Style st = new Style(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(48, 120, 48, 48);
        pin = getPreferences(0).getInt("code", 10_000_000 + new java.security.SecureRandom().nextInt(90_000_000));
        getPreferences(0).edit().putInt("code", pin).apply();

        TextView title = new TextView(this);
        title.setText("FoldGlue");
        title.setTextSize(32);
        TextView info = new TextView(this);
        info.setText("Код этого телефона (для B): " + pin);
        EditText ip = new EditText(this);
        ip.setId(1);
        ip.setHint("Для B: IP телефона A");
        EditText code = new EditText(this);
        code.setId(2);
        code.setHint("Для B: код с телефона A");
        code.setInputType(2);
        Button a = new Button(this);
        a.setText("Я телефон A (левый)");
        a.setOnClickListener(v -> startServer());
        Button bb = new Button(this);
        bb.setText("Я телефон B (правый)");
        bb.setOnClickListener(v -> {
            try { pin = Integer.parseInt(code.getText().toString()); }
            catch (NumberFormatException e) { toast("Введи код"); return; }
            view(ip.getText().toString().trim(), true);
        });
        Switch dark = new Switch(this);
        dark.setText("Тёмная тема");
        dark.setChecked(st.dark);
        dark.setOnCheckedChangeListener((v, on) -> { Style.prefs(this).edit().putBoolean("dark", on).apply(); menu(); });
        TextView label = new TextView(this);
        label.setText("Дизайн");
        for (View v : new View[]{title, info, a, ip, code, bb, dark, label}) add(box, v, st);
        for (int i = 0; i < Style.NAMES.length; i++) {
            final int n = i;
            RadioButton r = new RadioButton(this);
            r.setText(Style.NAMES[i]);
            r.setChecked(st.kind == i);
            r.setOnClickListener(v -> { Style.prefs(this).edit().putInt("kind", n).apply(); menu(); });
            add(box, r, st);
        }
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(st.bg);
        scroll.addView(box);
        setContentView(scroll);
        getWindow().setStatusBarColor(st.bg);
        getWindow().setNavigationBarColor(st.bg);
        int light = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
        getWindow().getInsetsController().setSystemBarsAppearance(st.dark ? 0 : light, light);
    }

    private void add(LinearLayout box, View v, Style st) {
        st.apply(v);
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
                .daemon(false).processNameSuffix("fold").version(2);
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

        LinearLayout buttons = new LinearLayout(this);
        String[] names = {"◀", "●", "✕"};
        for (int i = 0; i < 3; i++) {
            final int cmd = i;
            Button btn = new Button(this);
            btn.setText(names[i]);
            new Style(this).apply(btn);
            btn.setAlpha(0.5f);
            btn.setOnClickListener(v -> write(new byte[]{1, (byte) cmd}));
            buttons.addView(btn, new LinearLayout.LayoutParams(130, 110));
        }
        root.addView(buttons, new FrameLayout.LayoutParams(-2, -2,
                Gravity.BOTTOM | (right ? Gravity.RIGHT : Gravity.LEFT)));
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
