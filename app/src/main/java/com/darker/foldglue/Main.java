package com.darker.foldglue;

import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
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
    private boolean test, testUnlocked;
    private int taps;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR);
        // заставка растворяется, слегка увеличиваясь
        getSplashScreen().setOnExitAnimationListener(splash -> splash.animate().alpha(0).scaleX(1.15f).scaleY(1.15f)
                .setStartDelay(150).setDuration(300).withEndAction(splash::remove));
        pin = getPreferences(0).getInt("code", 10_000_000 + new java.security.SecureRandom().nextInt(90_000_000));
        getPreferences(0).edit().putInt("code", pin).apply();
        host_ = new FrameLayout(this);
        setContentView(host_);
        startPage(0);
        if (getIntent().getBooleanExtra("unfold", false)) {
            getIntent().removeExtra("unfold");
            pageA();
            startServer();
        } else if (!triedAuto) autoConnect();
        triedAuto = true;
    }

    // один раз за запуск, чтобы кнопка «Выход» не подключала снова
    private static boolean triedAuto;

    /** B помнит прошлое подключение: ищет A в сети, а если тот молчит, идёт по старому адресу. */
    private void autoConnect() {
        int code = getPreferences(0).getInt("lastCode", 0);
        String saved = getPreferences(0).getString("ip", "");
        if (code == 0) return;
        toast(L.t("Ищу прошлый телефон A…"));
        new Thread(() -> {
            String address = saved;
            try (DatagramSocket u = new DatagramSocket()) {
                u.setBroadcast(true);
                u.setSoTimeout(1500);
                byte[] ask = "FOLD?".getBytes();
                u.send(new DatagramPacket(ask, ask.length, InetAddress.getByName("255.255.255.255"), FoldService.FIND_PORT));
                var reply = new DatagramPacket(new byte[128], 128);
                u.receive(reply);
                address = reply.getAddress().getHostAddress();
            } catch (IOException silent) { }
            String target = address;
            runOnUiThread(() -> {
                if (!onStart || alive || isFinishing()) return;
                pin = code;
                join(target);
            });
        }).start();
    }

    @Override public void onBackPressed() {
        if (alive) write(new byte[]{1, 0});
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
        test = false;
        taps = 0;
        Style st = new Style(this);
        LinearLayout box = page(st, "FoldGlue");
        TextView version = new TextView(st.c);
        try { version.setText("v" + getPackageManager().getPackageInfo(getPackageName(), 0).versionName); }
        catch (PackageManager.NameNotFoundException ignored) { }
        add(box, version);
        add(box, big(st, L.t("Телефон A (левый)"), R.drawable.ic_left, () -> pageA()));
        add(box, big(st, L.t("Телефон B (правый)"), R.drawable.ic_right, () -> pageB()));
        add(box, big(st, L.t("Настройки"), R.drawable.ic_settings, () -> options(1)));
        // один тап открывает дизайн, три быстрых открывают тест-режим
        Runnable open = () -> { taps = 0; if (onStart) settings(1); };
        add(box, big(st, L.t("Дизайн"), R.drawable.ic_settings, () -> {
            box.removeCallbacks(open);
            if (++taps >= 3 && !testUnlocked) {
                taps = 0;
                testUnlocked = true;
                add(box, testButton(st));
            } else box.postDelayed(open, 400);
        }));
        if (testUnlocked) add(box, testButton(st));
        show(box, st, dir);
    }

    private Button testButton(Style st) {
        return big(st, L.t("Тест (один телефон)"), R.drawable.ic_swap, () -> { test = true; startServer(); });
    }

    private void ask(String question, Intent target) {
        Style st = new Style(this);
        var dialog = st.kind < 3 ? new com.google.android.material.dialog.MaterialAlertDialogBuilder(st.c).setMessage(question)
                .setPositiveButton(L.t("Открыть"), (d, w) -> open(target)).setNegativeButton(L.t("Отмена"), null).create()
                : new AlertDialog.Builder(st.c).setMessage(question)
                .setPositiveButton(L.t("Открыть"), (d, w) -> open(target)).setNegativeButton(L.t("Отмена"), null).create();
        dialog.show();
    }

    private void open(Intent target) {
        try { startActivity(target); }
        catch (ActivityNotFoundException e) { toast(L.t("Нечем открыть")); }
    }

    /** Достаёт из системного лога строки о сервисе (logcat от имени shell). */
    /** Окно с ошибкой, текст можно скопировать. */
    private void report(String error) {
        String text = error + "\n\nAndroid " + Build.VERSION.RELEASE
                + (Shizuku.pingBinder() ? "\nShizuku API " + Shizuku.getVersion() + ", uid " + Shizuku.getUid() : L.t("\nShizuku не запущен"));
        new AlertDialog.Builder(this).setTitle(L.t("Не запустилось")).setMessage(text)
                .setPositiveButton(L.t("Копировать"), (d, w) -> getSystemService(ClipboardManager.class)
                        .setPrimaryClip(ClipData.newPlainText("FoldGlue", text)))
                .setNegativeButton(L.t("Закрыть"), null).show();
    }

    private void pageA() {
        if (!onStart) return;
        onStart = false;
        Style st = new Style(this);
        LinearLayout box = page(st, L.t("Телефон A"));
        getPreferences(0).edit().remove("lastCode").apply(); // теперь это A, а не B
        pin = getPreferences(0).getInt("code", pin);
        TextView info = new TextView(st.c);
        info.setText(L.t("Код для B: ") + pin);
        info.setTextSize(20);
        add(box, info);
        CompoundButton laptop = st.toggle();
        laptop.setText(L.t("Режим ноутбука (A горизонтально)"));
        laptop.setChecked(opt("laptop", 0) == 1);
        laptop.setOnCheckedChangeListener((v, on) -> getPreferences(0).edit().putInt("laptop", on ? 1 : 0).apply());
        add(box, laptop);
        add(box, big(st, L.t("Запустить"), R.drawable.ic_left, this::startServer));
        show(box, st, 1);
    }

    private int opt(String key, int fallback) { return getPreferences(0).getInt(key, fallback); }

    private void slider(LinearLayout box, Style st, String name, String key, int min, int max, int step, int fallback, String unit) {
        TextView label = new TextView(st.c);
        SeekBar bar = new SeekBar(st.c);
        bar.setMax((max - min) / step);
        bar.setProgress((opt(key, fallback) - min) / step);
        label.setText(name + ": " + opt(key, fallback) + unit);
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar b, int progress, boolean user) {
                int value = min + progress * step;
                label.setText(name + ": " + value + unit);
                if (user) getPreferences(0).edit().putInt(key, value).apply();
            }
            @Override public void onStartTrackingTouch(SeekBar b) { }
            @Override public void onStopTrackingTouch(SeekBar b) { }
        });
        add(box, label);
        add(box, bar);
    }

    private void toggle(LinearLayout box, Style st, String name, String key) {
        CompoundButton t = st.toggle();
        t.setText(name);
        t.setChecked(opt(key, 1) == 1);
        t.setOnCheckedChangeListener((v, on) -> getPreferences(0).edit().putInt(key, on ? 1 : 0).apply());
        add(box, t);
    }

    private void head(LinearLayout box, Style st, String text) {
        TextView t = new TextView(st.c);
        t.setText(text);
        t.setTextSize(20);
        add(box, t);
    }

    private void options(int dir) {
        onStart = false;
        Style st = new Style(this);
        LinearLayout box = page(st, L.t("Настройки"));
        head(box, st, L.t("Экран (на телефоне A, со следующего запуска)"));
        slider(box, st, "FPS", "fps", 15, 60, 5, 60, "");
        slider(box, st, L.t("Качество картинки"), "scale", 50, 100, 5, 100, "%");
        slider(box, st, L.t("Битрейт на половину"), "mbps", 2, 12, 1, 6, " Мбит/с");
        slider(box, st, L.t("Плотность (меньше = мельче)"), "dpi", 200, 360, 10, 280, " dpi");
        toggle(box, st, L.t("Передавать звук на B"), "sound");
        toggle(box, st, L.t("Складывание по датчикам (на A и B)"), "fold");
        head(box, st, L.t("Панель кнопок (на этом телефоне)"));
        slider(box, st, L.t("Прятать через"), "hide", 0, 15, 1, 4, L.t(" с (0 = никогда)"));
        slider(box, st, L.t("Видимость"), "alpha", 20, 100, 10, 70, "%");
        head(box, st, L.t("На телефоне B"));
        toggle(box, st, L.t("Громкость и яркость как на A"), "sync");
        add(box, big(st, L.t("Сбросить всё"), R.drawable.ic_close, () -> {
            var e = getPreferences(0).edit();
            for (String key : new String[]{"fps", "scale", "mbps", "dpi", "sound", "hide", "alpha", "sync", "fold", "stacked"}) e.remove(key);
            e.apply();
            options(0);
        }));
        show(box, st, dir);
    }

    private void pageB() {
        if (!onStart) return;
        onStart = false;
        Style st = new Style(this);
        LinearLayout box = page(st, L.t("Телефон B"));
        EditText ip = new EditText(st.c);
        ip.setHint(L.t("IP телефона A"));
        ip.setText(getPreferences(0).getString("ip", ""));
        EditText code = new EditText(st.c);
        code.setHint(L.t("Код с телефона A"));
        code.setInputType(2);
        add(box, ip);
        add(box, code);
        LinearLayout found = new LinearLayout(st.c);
        found.setOrientation(LinearLayout.VERTICAL);
        add(box, big(st, L.t("Искать телефон A"), R.drawable.ic_recent, () -> search(st, found, ip)));
        add(box, found);
        search(st, found, ip);
        add(box, big(st, L.t("Подключиться"), R.drawable.ic_right, () -> {
            try { pin = Integer.parseInt(code.getText().toString()); }
            catch (NumberFormatException e) { toast(L.t("Введи код")); return; }
            String address = ip.getText().toString().trim();
            getPreferences(0).edit().putString("ip", address).apply();
            external = false;
            join(address);
        }));
        add(box, big(st, L.t("Телефон C (внешний экран)"), R.drawable.ic_swap, () -> {
            try { pin = Integer.parseInt(code.getText().toString()); }
            catch (NumberFormatException e) { toast(L.t("Введи код")); return; }
            external = true;
            join(ip.getText().toString().trim());
        }));
        add(box, big(st, L.t("Клавиатура (режим ноутбука)"), R.drawable.ic_settings, () -> {
            try { pin = Integer.parseInt(code.getText().toString()); }
            catch (NumberFormatException e) { toast(L.t("Введи код")); return; }
            keyboard(ip.getText().toString().trim());
        }));
        show(box, st, 1);
    }

    private void settings(int dir) {
        onStart = false;
        Style st = new Style(this);
        LinearLayout box = page(st, L.t("Дизайн"));
        CompoundButton dark = st.toggle();
        dark.setText(L.t("Тёмная тема"));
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
        if (!Shizuku.pingBinder()) {
            Intent app = getPackageManager().getLaunchIntentForPackage("moe.shizuku.privileged.api");
            if (app != null) ask(L.t("Shizuku не запущен. Открыть его?"), app);
            else ask(L.t("Shizuku не скачан. Открыть страницу загрузки?"),
                    new Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://shizuku.rikka.app/download/")));
            return;
        }
        if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
            Shizuku.requestPermission(1);
            toast(L.t("Разреши доступ и нажми ещё раз"));
            return;
        }
        var args = new Shizuku.UserServiceArgs(new ComponentName(this, FoldService.class))
                .daemon(false).processNameSuffix("fold").version(5);
        launch();
    }

    private static java.lang.Process server;
    private volatile boolean ready, peer;

    /** Свой сервер через app_process: UserService от Shizuku на части прошивок падает. */
    private void launch() {
        toast(L.t("Запускаю сервер…"));
        ready = peer = false;
        var output = new java.util.ArrayDeque<String>();
        java.lang.Process p;
        try {
            if (server != null) server.destroy();
            var m = Shizuku.class.getDeclaredMethod("newProcess", String[].class, String[].class, String.class);
            m.setAccessible(true);
            String script = "pkill -x foldglue_srv; sleep 0.3; CLASSPATH='" + getPackageCodePath()
                    + "' exec app_process /system/bin --nice-name=foldglue_srv com.darker.foldglue.FoldService " + pin + " " + opt("fps", 60) + " " + opt("scale", 100) + " " + opt("mbps", 6) + " " + opt("dpi", 280)
                    + " " + opt("sound", 1) + " " + (test ? 0 : opt("laptop", 0)) + " " + 0 + " 2>&1";
            p = (java.lang.Process) m.invoke(null, new String[]{"sh", "-c", script}, null, null);
        } catch (Exception e) { report(e.toString()); return; }
        server = p;
        new Thread(() -> {
            try (var in = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                for (String line; (line = in.readLine()) != null; ) {
                    if (line.startsWith("CAL ")) {
                        int beep = line.charAt(4) - '0';
                        String text = line.substring(6);
                        runOnUiThread(() -> calibration(beep, L.any(text)));
                    } else if (line.startsWith("FOLD ")) {
                        boolean shut = line.endsWith("1");
                        runOnUiThread(() -> folded(shut));
                    } else if (line.equals("PEER")) peer = true;
                    else if (line.equals("READY")) {
                        ready = true;
                        runOnUiThread(() -> { if (test) join("127.0.0.1"); else waitForB(); });
                    } else synchronized (output) {
                        output.add(line);
                        if (output.size() > 40) output.poll();
                    }
                }
            } catch (Exception ignored) { }
            if (!ready && server == p) runOnUiThread(() -> {
                synchronized (output) { String code = "?";
                    try { code = String.valueOf(p.waitFor()); } catch (InterruptedException ignored) { }
                    report(L.t("Сервер завершился, код ") + code + ".\n" + String.join("\n", output)); }
            });
        }).start();
        host_.postDelayed(() -> {
            if (ready || server != p || isFinishing()) return;
            synchronized (output) { report(L.t("Сервер не ответил за 10 секунд.\n") + String.join("\n", output)); }
            server = null;
            p.destroy();
        }, 10_000);
    }

    private void search(Style st, LinearLayout found, EditText ip) {
        found.removeAllViews();
        new Thread(() -> {
            var seen = new java.util.HashSet<String>();
            try (DatagramSocket u = new DatagramSocket()) {
                u.setBroadcast(true);
                u.setSoTimeout(700);
                var targets = new java.util.ArrayList<InetAddress>();
                targets.add(InetAddress.getByName("255.255.255.255"));
                for (var n : java.util.Collections.list(NetworkInterface.getNetworkInterfaces()))
                    for (var a : n.getInterfaceAddresses()) if (a.getBroadcast() != null) targets.add(a.getBroadcast());
                byte[] ask = "FOLD?".getBytes();
                for (int round = 0; round < 3; round++) {
                    for (var t : targets) {
                        try { u.send(new DatagramPacket(ask, ask.length, t, FoldService.FIND_PORT)); }
                        catch (IOException ignored) { }
                    }
                    try {
                        while (true) {
                            var p = new DatagramPacket(new byte[128], 128);
                            u.receive(p);
                            String text = new String(p.getData(), 0, p.getLength());
                            String address = p.getAddress().getHostAddress();
                            if (text.startsWith("FOLD!") && seen.add(address)) runOnUiThread(() ->
                                    add(found, big(st, text.substring(5) + "  " + address, R.drawable.ic_left,
                                            () -> ip.setText(address))));
                        }
                    } catch (SocketTimeoutException next) { }
                }
            } catch (IOException ignored) { }
            if (seen.isEmpty()) runOnUiThread(() -> { if (found.isAttachedToWindow()) toast(L.t("Телефон A не найден. Он запущен и в той же сети?")); });
        }).start();
    }

    private static class Rejected extends IOException { }

    /** Рукопожатие: обе стороны называют метку, A проверяет код. */
    private Socket handshake(String address) throws IOException {
        return handshake(address, FoldService.PORT);
    }

    private volatile Socket sideSocket;

    /** Только на B: играет звук A и повторяет его яркость и громкость. */
    private void follow() {
        var audio = getSystemService(AudioManager.class);
        int min = AudioTrack.getMinBufferSize(Sound.RATE, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT);
        while (alive) {
            AudioTrack track = null;
            try (Socket s = handshake(host, FoldService.SIDE_PORT)) {
                sideSocket = s;
                track = new AudioTrack.Builder()
                        .setAudioFormat(new AudioFormat.Builder().setSampleRate(Sound.RATE)
                                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                                .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build())
                        .setBufferSizeInBytes(Math.max(min, 7680))
                        .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY).build();
                track.play();
                var in = new DataInputStream(s.getInputStream());
                float volume = -1;
                while (alive) {
                    if (in.readInt() == 0) {
                        byte[] pcm = new byte[in.readInt()];
                        in.readFully(pcm);
                        track.write(pcm, 0, pcm.length);
                    } else {
                        float light = in.readFloat(), now = in.readFloat();
                        boolean shut = in.readFloat() > 0;
                        runOnUiThread(() -> folded(shut));
                        if (opt("sync", 1) == 0) continue;
                        if (now != volume) {
                            volume = now;
                            audio.setStreamVolume(AudioManager.STREAM_MUSIC,
                                    Math.round(now * audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)), 0);
                        }
                        if (light >= 0 && blackout == null) runOnUiThread(() -> {
                            var attrs = getWindow().getAttributes();
                            attrs.screenBrightness = Math.min(1, light);
                            getWindow().setAttributes(attrs);
                        });
                    }
                }
            } catch (Exception e) {
                if (alive) SystemClock.sleep(1000);
            } finally {
                if (track != null) track.release();
            }
        }
    }

    private Socket handshake(String address, int port) throws IOException {
        Socket s = new Socket();
        try {
            s.connect(new InetSocketAddress(address, port), 4000);
            s.setSoTimeout(6000);
            s.setTcpNoDelay(true);
            var o = new DataOutputStream(s.getOutputStream());
            o.writeInt(FoldService.MAGIC);
            o.writeInt(pin);
            var in = new DataInputStream(s.getInputStream());
            if (in.readInt() != FoldService.MAGIC) throw new IOException(L.t("чужой сервер"));
            if (!in.readBoolean()) throw new Rejected();
            s.setSoTimeout(0);
            return s;
        } catch (IOException e) {
            s.close();
            throw e;
        }
    }

    private boolean joining;

    private void join(String address) {
        if (joining) return;
        joining = true;
        toast(L.t("Стучусь к A…"));
        new Thread(() -> {
            try {
                Socket s = handshake(address);
                runOnUiThread(() -> {
                    joining = false;
                    if (!address.equals("127.0.0.1") && !external)
                        getPreferences(0).edit().putInt("lastCode", pin).putString("ip", address).apply();
                    view(address, !address.equals("127.0.0.1"), s);
                });
            } catch (IOException e) {
                runOnUiThread(() -> {
                    joining = false;
                    pin = getPreferences(0).getInt("code", pin); // вернуть свой код после попытки B
                    toast(e instanceof Rejected ? L.t("A не принял код (после 5 ошибок ждать 5 минут)")
                            : L.t("Не достучался до ") + address);
                });
            }
        }).start();
    }

    private TextView prompt;
    private Runnable rotate;
    private View blackout;

    /** «Выключенный» экран: чёрный на минимальной яркости, поворот заморожен. Долгий тап будит. */
    private void folded(boolean off) {
        if (!alive || off == (blackout != null)) return;
        var attrs = getWindow().getAttributes();
        if (off) {
            blackout = new View(this);
            blackout.setBackgroundColor(0xFF000000);
            blackout.setOnLongClickListener(v -> { folded(false); return true; });
            addContentView(blackout, new FrameLayout.LayoutParams(-1, -1));
            setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LOCKED);
        } else {
            ((ViewGroup) blackout.getParent()).removeView(blackout);
            blackout = null;
            getWindow().getDecorView().postDelayed(() -> {
                if (blackout == null && (primary || external))
                    setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR);
            }, 1500);
        }
        attrs.screenBrightness = off ? 0 : -1;
        getWindow().setAttributes(attrs);
    }

    /** Крупная подсказка калибровки. Сигналы: один = сложи или итог, двойной = разложи. */
    private void calibration(int beep, String text) {
        if (prompt == null || !prompt.isAttachedToWindow()) {
            prompt = new TextView(this);
            prompt.setTextSize(34);
            prompt.setTextColor(0xFFFFFFFF);
            prompt.setBackgroundColor(0xDD000000);
            prompt.setGravity(Gravity.CENTER);
            addContentView(prompt, new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER));
        }
        prompt.setText(text);
        if (text.startsWith(L.t("Готово")) || text.startsWith(L.t("Не вышло"))) {
            TextView done = prompt;
            done.postDelayed(() -> ((ViewGroup) done.getParent()).removeView(done), 6000);
        }
        if (beep == 0) return;
        var tone = new android.media.ToneGenerator(AudioManager.STREAM_MUSIC, 100);
        tone.startTone(beep == 2 ? android.media.ToneGenerator.TONE_PROP_BEEP2 : android.media.ToneGenerator.TONE_PROP_BEEP, 300);
        host_.postDelayed(tone::release, 600);
    }

    private String localAddress() {
        try {
            for (var n : java.util.Collections.list(NetworkInterface.getNetworkInterfaces()))
                for (var a : java.util.Collections.list(n.getInetAddresses()))
                    if (a instanceof Inet4Address && a.isSiteLocalAddress() && !n.getName().startsWith("tun"))
                        return a.getHostAddress();
        } catch (SocketException ignored) { }
        return L.t("IP-телефона-A");
    }

    private void waitForB() {
        onStart = false;
        Style st = new Style(this);
        LinearLayout box = page(st, L.t("Жду телефон B"));
        TextView info = new TextView(st.c);
        info.setText(L.t("Код для B: ") + pin);
        info.setTextSize(24);
        add(box, info);
        TextView web = new TextView(st.c);
        web.setText(L.t("iPhone как обложка (Safari, та же сеть):\nhttp://") + localAddress() + ":" + Web.PORT + "/?c=" + pin);
        web.setTextIsSelectable(true);
        add(box, web);
        add(box, new ProgressBar(st.c));
        add(box, big(st, L.t("Показать без B"), R.drawable.ic_left, () -> join("127.0.0.1")));
        show(box, st, 1);
        box.postDelayed(new Runnable() {
            @Override public void run() {
                if (!box.isAttachedToWindow() || alive) return;
                if (peer) join("127.0.0.1");
                box.postDelayed(this, 500);
            }
        }, 500);
    }

    private View placeholder;
    private TextView diag;
    private volatile String problem = "";

    private void status(String text) {
        String all = text + (problem.isEmpty() ? "" : L.t("\nОшибка: ") + problem);
        runOnUiThread(() -> { if (diag != null) diag.setText(all); });
    }
    private Socket first;

    private View makePlaceholder(Style st, int width) {
        float d = getResources().getDisplayMetrics().density;
        FrameLayout back = new FrameLayout(st.c);
        // градиент рисуется по размеру экрана, растягивать нечего
        back.setBackground(new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{0xFF1A237E, 0xFF4527A0, 0xFF00695C}));
        back.setClickable(true);
        LinearLayout card = new LinearLayout(st.c);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER);
        int pad = (int) (24 * d);
        card.setPadding(pad, pad, pad, pad);
        GradientDrawable frame = new GradientDrawable();
        frame.setColor(0x33000000);
        frame.setStroke((int) (2 * d), 0xCCFFFFFF);
        frame.setCornerRadius(20 * d);
        card.setBackground(frame);
        ImageView picture = new ImageView(st.c);
        picture.setImageResource(right ? R.drawable.ic_right : R.drawable.ic_left);
        card.addView(picture, new LinearLayout.LayoutParams((int) (72 * d), (int) (72 * d)));
        TextView text = new TextView(st.c);
        text.setText(L.t("Твой девайс нашелся но еще не передал кадр!"));
        text.setTextColor(0xFFFFFFFF);
        text.setTextSize(18);
        text.setGravity(Gravity.CENTER);
        card.addView(text);
        diag = new TextView(st.c);
        diag.setTextColor(0xCCFFFFFF);
        diag.setTextSize(12);
        diag.setGravity(Gravity.CENTER);
        card.addView(diag);
        back.addView(card, new FrameLayout.LayoutParams(width * 4 / 5, -2, Gravity.CENTER));
        picture.animate().alpha(0.4f).setDuration(900).withEndAction(new Runnable() {
            boolean dim;
            @Override public void run() {
                if (!picture.isAttachedToWindow()) return;
                picture.animate().alpha(dim ? 0.4f : 1f).setDuration(900).withEndAction(this);
                dim = !dim;
            }
        });
        return back;
    }

    private void waiting(boolean show) {
        runOnUiThread(() -> {
            View v = placeholder;
            if (v == null) return;
            v.animate().cancel();
            if (show) { v.setVisibility(View.VISIBLE); v.setAlpha(1); }
            else v.animate().alpha(0).setDuration(300).withEndAction(() -> v.setVisibility(View.GONE));
        });
    }

    private void view(String address, boolean isRight, Socket ready) {
        if (alive) return;
        primary = address.equals("127.0.0.1");
        if (primary) setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR);
        host = address;
        right = isRight;
        first = ready;
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().setDecorFitsSystemWindows(false);
        var attrs = getWindow().getAttributes();
        attrs.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        getWindow().setAttributes(attrs);
        var bars = getWindow().getInsetsController();
        bars.hide(WindowInsets.Type.systemBars());
        bars.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);

        if (primary) getWindow().addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE);
        FrameLayout root = new FrameLayout(this);
        SurfaceView screen = new SurfaceView(this);
        screenView = screen;
        if (external) setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR);
        root.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> v.post(this::fit));
        var size = getWindowManager().getMaximumWindowMetrics().getBounds();
        root.addView(screen, new FrameLayout.LayoutParams(-1, -1));
        screen.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) ->
                v.setSystemGestureExclusionRects(java.util.List.of(new android.graphics.Rect(0, 0, r - l, b - t))));
        screen.setOnTouchListener((v, e) -> { send(e, v.getWidth(), v.getHeight()); return true; });
        placeholder = makePlaceholder(new Style(this), size.width());
        root.addView(placeholder, new FrameLayout.LayoutParams(-1, -1));

        Style st = new Style(this);
        LinearLayout buttons = new LinearLayout(st.c);
        int[] icons = {R.drawable.ic_hide, R.drawable.ic_back, R.drawable.ic_home, R.drawable.ic_recent,
                R.drawable.ic_close, R.drawable.ic_vol_down, R.drawable.ic_vol_up, R.drawable.ic_exit};
        int side = Math.min((int) (48 * getResources().getDisplayMetrics().density), size.width() / (icons.length + 3));
        for (int i = 0; i < icons.length; i++) {
            final int n = i;
            ImageButton btn = new ImageButton(st.c);
            btn.setImageResource(icons[i]);
            var color = st.c.obtainStyledAttributes(new int[]{android.R.attr.textColorPrimary});
            btn.setImageTintList(color.getColorStateList(0));
            color.recycle();
            btn.setScaleType(ImageView.ScaleType.FIT_CENTER);
            btn.setPadding(side / 5, side / 5, side / 5, side / 5);
            btn.setAlpha(opt("alpha", 70) / 100f);
            btn.setOnClickListener(v -> {
                v.animate().scaleX(0.8f).scaleY(0.8f).setDuration(70)
                        .withEndAction(() -> v.animate().scaleX(1).scaleY(1).setDuration(110));
                autoHide(buttons);
                if (n == 0) fold(buttons);
                else if (n == 7) recreate();
                else write(new byte[]{1, (byte) (n - 1)});
            });
            buttons.addView(btn, new LinearLayout.LayoutParams(side, side));
        }
        if (test) {
            ImageButton swap = new ImageButton(st.c);
            swap.setImageResource(R.drawable.ic_swap);
            var color = st.c.obtainStyledAttributes(new int[]{android.R.attr.textColorPrimary});
            swap.setImageTintList(color.getColorStateList(0));
            color.recycle();
            swap.setScaleType(ImageView.ScaleType.FIT_CENTER);
            swap.setPadding(side / 5, side / 5, side / 5, side / 5);
            swap.setOnClickListener(v -> {
                right = !right;
                // другая половина идёт отдельным потоком, поэтому переподключаемся
                try { if (socket != null) socket.close(); } catch (IOException ignored) { }
            });
            buttons.addView(swap, new LinearLayout.LayoutParams(side, side));
        }
        if (external) { // сложить: приложение на C; разложить: обратно на большой экран
            for (int cmd : new int[]{6, 7}) {
                Button move = st.button();
                move.setText(cmd == 6 ? L.t("Сюда") : L.t("Туда"));
                move.setOnClickListener(v -> write(new byte[]{1, (byte) cmd}));
                buttons.addView(move, new LinearLayout.LayoutParams(-2, side));
            }
        }
        if (primary && !test) {
            Button tune = st.button();
            tune.setText(L.t("Калибр."));
            tune.setOnClickListener(v -> write(new byte[]{1, 8}));
            buttons.addView(tune, new LinearLayout.LayoutParams(-2, side));
        }
        autoHide(buttons);
        root.addView(buttons, new FrameLayout.LayoutParams(-2, -2,
                Gravity.BOTTOM | (right ? Gravity.RIGHT : Gravity.LEFT)));
        buttons.setTranslationY(side);
        buttons.animate().translationY(0).setStartDelay(300).setDuration(350);
        setContentView(root);
        if (!external && !test && opt("fold", 1) == 1) hinge = new Hinge(this, this::write);
        screen.getHolder().addCallback(new SurfaceHolder.Callback() {
            @Override public void surfaceCreated(SurfaceHolder h) {
                alive = true;
                new Thread(() -> receive(h.getSurface())).start();
                if (right && !test && !external) new Thread(() -> follow()).start();
            }
            @Override public void surfaceChanged(SurfaceHolder h, int f, int w, int ht) { }
            @Override public void surfaceDestroyed(SurfaceHolder h) {
                alive = false;
                try { if (socket != null) socket.close(); } catch (IOException ignored) { }
                try { if (sideSocket != null) sideSocket.close(); } catch (IOException ignored) { }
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

    private Runnable hider;

    private void autoHide(LinearLayout panel) {
        if (hider != null) getWindow().getDecorView().removeCallbacks(hider);
        int seconds = opt("hide", 4);
        if (seconds == 0) return;
        hider = () -> {
            if (panel.isAttachedToWindow() && panel.getChildAt(1).getVisibility() == View.VISIBLE) fold(panel);
        };
        getWindow().getDecorView().postDelayed(hider, seconds * 1000L);
    }

    private void keyboard(String address) {
        new Thread(() -> {
            try {
                Socket s = handshake(address);
                var o = new DataOutputStream(s.getOutputStream());
                o.writeInt(2);
                runOnUiThread(() -> showKeyboard(s, o));
            } catch (IOException e) {
                runOnUiThread(() -> toast(e instanceof Rejected ? L.t("A не принял код") : L.t("Не достучался до ") + address));
            }
        }).start();
    }

    private void showKeyboard(Socket s, DataOutputStream o) {
        socket = s;
        out = o;
        alive = true;
        FoldService.STACKED = false;
        FoldService.W = 3200;
        FoldService.H = 720;
        right = false;
        setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        Style st = new Style(this);
        LinearLayout root = new LinearLayout(st.c);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(st.background());
        root.setFitsSystemWindows(true);
        TextView pad = new TextView(st.c);
        pad.setText(L.t("Тачпад: повторяет экран A"));
        pad.setGravity(Gravity.CENTER);
        GradientDrawable frame = new GradientDrawable();
        frame.setStroke(3, 0x88888888);
        frame.setCornerRadius(24);
        pad.setBackground(frame);
        pad.setOnTouchListener((v, e) -> { send(e, v.getWidth(), v.getHeight()); return true; });
        root.addView(pad, new LinearLayout.LayoutParams(-1, 0, 2));
        Button exit = st.button();
        exit.setText(L.t("Отключиться"));
        exit.setOnClickListener(v -> {
            try { s.close(); } catch (IOException ignored) { }
            recreate();
        });
        root.addView(exit, new LinearLayout.LayoutParams(-1, -2));
        root.addView(new Keyboard(st, new Keyboard.Out() {
            @Override public void text(String text) {
                var bytes = new ByteArrayOutputStream();
                try {
                    var d = new DataOutputStream(bytes);
                    d.writeByte(2);
                    d.writeUTF(text);
                } catch (IOException impossible) { }
                write(bytes.toByteArray());
            }
            @Override public void key(int code) {
                write(java.nio.ByteBuffer.allocate(5).put((byte) 3).putInt(code).array());
            }
        }), new LinearLayout.LayoutParams(-1, 0, 3));
        setContentView(root);
    }

    private boolean external; // телефон C
    private int deskW = 1440, deskH = 1600;
    private boolean primary; // это телефон A: его поворот задаёт раскладку

    private int wantedMode(int current) {
        boolean wide = getResources().getConfiguration().orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE;
        boolean laptop = current >= 2;
        return laptop ? (wide ? 2 : 3) : (wide ? 1 : 0);
    }

    private int mode;

    @Override public void onConfigurationChanged(android.content.res.Configuration config) {
        super.onConfigurationChanged(config);
        // C повернули: переподключаемся с новым размером
        if (alive && external) try { if (socket != null) socket.close(); } catch (IOException ignored) { }
        // при складывании телефоны крутятся: ждём, пока улягутся
        var decor = getWindow().getDecorView();
        if (rotate != null) decor.removeCallbacks(rotate);
        rotate = () -> {
            if (alive && primary && blackout == null && wantedMode(mode) != mode)
                write(new byte[]{1, (byte) (10 + wantedMode(mode))});
        };
        decor.postDelayed(rotate, 1500);
    }

    private SurfaceView screenView;
    private Hinge hinge;

    @Override protected void onDestroy() {
        if (hinge != null) hinge.stop();
        super.onDestroy();
    }

    /** C: вписываем весь стол без искажений. */
    private void fit() {
        if (!external || screenView == null) return;
        View parent = (View) screenView.getParent();
        float scale = Math.min(parent.getWidth() / (float) deskW, parent.getHeight() / (float) deskH);
        var lp = new FrameLayout.LayoutParams((int) (deskW * scale), (int) (deskH * scale), Gravity.CENTER);
        if (screenView.getLayoutParams().width != lp.width || screenView.getLayoutParams().height != lp.height)
            screenView.setLayoutParams(lp);
    }

    private void receive(Surface surface) {
        while (alive && surface.isValid()) {
            MediaCodec decoder = null;
            Socket ready = first;
            first = null;
            status(L.t("Подключаюсь к ") + host);
            try (Socket s = ready != null ? ready : handshake(host)) {
                status(L.t("Связь есть, жду настройки видео"));
                socket = s;
                var hello = new DataOutputStream(s.getOutputStream());
                hello.writeInt(external ? 4 : right ? 1 : 0);
                if (external) { // родной размер этого экрана
                    var bounds = getWindowManager().getMaximumWindowMetrics().getBounds();
                    deskW = bounds.width() / 16 * 16;
                    deskH = bounds.height() / 16 * 16;
                    hello.writeInt(deskW);
                    hello.writeInt(deskH);
                    hello.writeInt(getResources().getDisplayMetrics().densityDpi);
                }
                out = hello;
                DataInputStream in = new DataInputStream(s.getInputStream());
                mode = in.readInt();
                FoldService.STACKED = mode == 1;
                FoldService.W = mode == 2 ? 3200 : mode == 1 ? 1600 : 1440;
                FoldService.H = mode == 2 ? 720 : mode == 1 ? 1440 : 1600;
                if (external) { } // C крутится сам по себе
                else if (!primary) runOnUiThread(() -> setRequestedOrientation(mode == 0 || mode == 3
                        ? android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
                        : android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE));
                else if (wantedMode(mode) != mode) write(new byte[]{1, (byte) (10 + wantedMode(mode))});
                int vw = FoldService.STACKED ? FoldService.W : FoldService.W / 2;
                int vh = FoldService.STACKED ? FoldService.H / 2 : FoldService.H;
                if (external) {
                    vw = deskW;
                    vh = deskH;
                    runOnUiThread(this::fit);
                }
                MediaFormat f = MediaFormat.createVideoFormat("video/avc", vw, vh);
                f.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 2_000_000);
                f.setInteger(MediaFormat.KEY_LOW_LATENCY, 1);
                f.setInteger(MediaFormat.KEY_PRIORITY, 0);
                decoder = MediaCodec.createDecoderByType("video/avc");
                // слабые декодеры не берут 1440x1600, тогда программный
                if (!decoder.getCodecInfo().getCapabilitiesForType("video/avc").getVideoCapabilities()
                        .isSizeSupported(vw, vh)) {
                    decoder.release();
                    decoder = MediaCodec.createByCodecName("c2.android.avc.decoder");
                }
                final String codec = decoder.getName();
                decoder.configure(f, surface, null, 0);
                decoder.start();
                final MediaCodec d = decoder;
                new Thread(() -> {
                    var info = new MediaCodec.BufferInfo();
                    boolean shown = false;
                    try {
                        while (true) {
                            int i = d.dequeueOutputBuffer(info, 10_000);
                            if (i < 0) continue;
                            d.releaseOutputBuffer(i, true);
                            if (!shown) { shown = true; waiting(false); }
                        }
                    } catch (IllegalStateException e) {
                        if (alive) { problem = L.t("декодер: ") + e.getMessage(); status(codec); waiting(true); }
                    }
                }).start();
                int flags = MediaCodec.BUFFER_FLAG_CODEC_CONFIG;
                int packets = 0;
                while (alive) {
                    int length = in.readInt();
                    if (length < 0) { // это телефон C: гаснет, пока раскладушка раскрыта
                        runOnUiThread(() -> folded(length == -1));
                        continue;
                    }
                    byte[] data = new byte[length];
                    in.readFully(data);
                    if (packets++ % 15 == 0) status(codec + L.t("\nпакетов получено: ") + packets);
                    int i = d.dequeueInputBuffer(-1);
                    d.getInputBuffer(i).put(data);
                    d.queueInputBuffer(i, 0, data.length, System.nanoTime() / 1000, flags);
                    flags = 0;
                }
            } catch (Rejected e) {
                alive = false;
                runOnUiThread(() -> { toast(L.t("A не принял код")); recreate(); });
            } catch (Exception e) {
                problem = e.getClass().getSimpleName() + ": " + e.getMessage();
                status(L.t("Переподключаюсь"));
                if (alive) { waiting(true); SystemClock.sleep(1000); }
            } finally {
                out = null;
                if (decoder != null) decoder.release();
            }
        }
    }

    /** Отправляет и промежуточные точки, которые Android копит между событиями. */
    private void send(MotionEvent e, int w, int h) {
        var bytes = new ByteArrayOutputStream();
        var d = new DataOutputStream(bytes);
        try {
            int history = e.getActionMasked() == MotionEvent.ACTION_MOVE ? e.getHistorySize() : 0;
            for (int k = 0; k <= history; k++) {
                d.write(new byte[]{0, (byte) e.getActionMasked(), (byte) e.getActionIndex(), (byte) e.getPointerCount()});
                for (int i = 0; i < e.getPointerCount(); i++) {
                    float x = k < history ? e.getHistoricalX(i, k) : e.getX(i);
                    float y = k < history ? e.getHistoricalY(i, k) : e.getY(i);
                    d.writeInt(e.getPointerId(i));
                    d.writeFloat(external ? x * deskW / w : FoldService.STACKED ? x * FoldService.W / w : ((right ? 1 : 0) + x / w) * FoldService.W / 2);
                    d.writeFloat(external ? y * deskH / h : FoldService.STACKED ? ((right ? 1 : 0) + y / h) * FoldService.H / 2 : y * FoldService.H / h);
                }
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
