package com.darker.foldglue;

import android.content.*;
import android.hardware.display.*;
import android.media.*;
import android.os.*;
import android.view.*;
import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;

/** Отдельный процесс app_process (uid shell): виртуальный экран, кодер, сервер, ввод. */
public class FoldService {
    static int W = 1440, H = 1600; // ноутбук: 3200x720, A получает половину 1600x720
    static boolean FULL; // ноутбук: A получает весь экран целиком
    static boolean STACKED; // телефоны горизонтально, один над другим
    static final int PORT = 7345, FIND_PORT = 7346, SIDE_PORT = 7347, MAGIC = 0x464F4C44;
    private final java.util.concurrent.atomic.AtomicInteger peers = new java.util.concurrent.atomic.AtomicInteger();
    private final Context context;
    private final Half[] halves = {new Half(), new Half(), new Half()};
    private VirtualDisplay display;
    private long downTime;
    // [0] из сети, [1] с самого телефона
    private final int[] fails = new int[2];
    private final long[] lockedUntil = new long[2];

    /** 5 неверных кодов подряд: приём кодов закрыт на 5 минут. */
    synchronized boolean allowed(int got, int pin, boolean local) {
        int k = local ? 1 : 0;
        long now = SystemClock.elapsedRealtime();
        if (now < lockedUntil[k]) return false;
        if (got == pin) { fails[k] = 0; return true; }
        if (++fails[k] >= 5) { fails[k] = 0; lockedUntil[k] = now + 300_000; }
        return false;
    }
    private boolean started;

    public FoldService(Context base) {
        context = new ContextWrapper(base) {
            @Override public String getPackageName() { return "com.android.shell"; }
            @Override public String getOpPackageName() { return "com.android.shell"; }
            @Override public Context getApplicationContext() { return this; }
            @Override public AttributionSource getAttributionSource() {
                return new AttributionSource.Builder(2000).setPackageName("com.android.shell").build();
            }
        };
    }

    /** О состоянии сообщаем приложению строками в stdout. */
    /** 0 книжка, 1 стопка, 2 ноутбук горизонтально, 3 ноутбук вертикально. */
    static void setMode(int mode) {
        STACKED = mode == 1;
        FULL = mode >= 2;
        W = mode == 2 ? 3200 : mode == 1 ? 1600 : 1440;
        H = mode == 2 ? 720 : mode == 1 ? 1440 : 1600;
    }

    public static void main(String[] args) {
        try {
            Looper.prepareMainLooper();
            Class<?> type = Class.forName("android.app.ActivityThread");
            var ctor = type.getDeclaredConstructor();
            ctor.setAccessible(true);
            Object thread = ctor.newInstance();
            var current = type.getDeclaredField("sCurrentActivityThread");
            current.setAccessible(true);
            current.set(null, thread);
            Context system = (Context) type.getMethod("getSystemContext").invoke(thread);
            setMode(args[6].equals("1") ? 2 : 0);
            new FoldService(system).start(Integer.parseInt(args[0]), Integer.parseInt(args[1]), Integer.parseInt(args[2]),
                    Integer.parseInt(args[3]), Integer.parseInt(args[4]), args[5].equals("1"));
            System.out.println("READY");
            Looper.loop();
        } catch (Throwable e) {
            e.printStackTrace(System.out);
            System.exit(1);
        }
    }

    private boolean withSound;
    private int fps, percent, mbps, dpi;
    private Splitter splitter;
    private final Set<Socket> viewers = ConcurrentHashMap.newKeySet();

    private void build() throws Exception {
        // меньше качество = меньше пикселей в потоке, размер интерфейса не меняется
        int w = (STACKED ? W : W / 2) * percent / 100 / 16 * 16, h = (STACKED ? H / 2 : H) * percent / 100 / 16 * 16;
        for (int i = 0; i < 2; i++) {
            halves[i] = new Half();
            halves[i].create(w, h, fps, mbps * 1_000_000);
        }
        // третий поток для телефона C: весь экран в половинном размере
        int cw = (FULL ? W / 2 : W) * percent / 200 / 16 * 16, ch = H * percent / 200 / 16 * 16;
        Half third = halves[2] = new Half();
        third.create(cw, ch, fps, mbps * 500_000);
        splitter = new Splitter(halves[0].surface, halves[1].surface, w, h, fps, FULL ? 1 : 2,
                third.surface, cw, ch, () -> third.config == null || !third.clients.isEmpty());
        for (Half each : halves) new Thread(each::pump).start();
    }

    /** A повернули: новый размер экрана, новые кодеры; зрители переподключаются сами. */
    private synchronized void relayout(int mode) throws Exception {
        if (STACKED == (mode == 1) && FULL == (mode >= 2) && H == (mode == 2 ? 720 : mode == 1 ? 1440 : 1600)) return;
        splitter.close();
        for (Half each : halves) each.done = true;
        setMode(mode);
        build();
        display.setSurface(splitter.input);
        display.resize(FULL ? W / 2 : W, H, dpi);
        for (Socket viewer : viewers) viewer.close();
    }

    public synchronized void start(int pin, int fps, int percent, int mbps, int dpi, boolean sound) throws Exception {
        withSound = sound;
        if (started) return;
            this.fps = fps;
            this.percent = percent;
            this.mbps = mbps;
            this.dpi = dpi;
            build();
            var ctor = DisplayManager.class.getDeclaredConstructor(Context.class);
            ctor.setAccessible(true);
            // public, own content, touch, decorations (там и стартует лаунчер), trusted,
            // своя группа, всегда разблокирован, свой фокус
            int flags = 1 | 8 | 64 | 256 | 512 | 1024 | 2048 | 4096 | 1 << 14;
            display = ctor.newInstance(context).createVirtualDisplay("fold", FULL ? W / 2 : W, H, dpi, splitter.input, flags);
            ServerSocket server = new ServerSocket(PORT);
            new Thread(() -> {
                while (true) {
                    try { Socket s = server.accept(); new Thread(() -> serve(s, pin)).start(); }
                    catch (IOException e) { return; }
                }
            }).start();
            new Thread(this::answerSearch).start();
            new Web(this, pin);
            loadCalibration();
            ServerSocket side = new ServerSocket(SIDE_PORT);
            new Thread(() -> {
                while (true) {
                    try { Socket s = side.accept(); new Thread(() -> side(s, pin)).start(); }
                    catch (IOException e) { return; }
                }
            }).start();
            started = true;

    }

    /** Отвечает телефону B на поиск по локальной сети. */
    private void answerSearch() {
        try (DatagramSocket u = new DatagramSocket(FIND_PORT)) {
            byte[] buf = new byte[64];
            while (true) {
                DatagramPacket in = new DatagramPacket(buf, buf.length);
                u.receive(in);
                if (!new String(buf, 0, in.getLength()).equals("FOLD?")) continue;
                byte[] reply = ("FOLD!" + Build.MODEL).getBytes();
                u.send(new DatagramPacket(reply, reply.length, in.getSocketAddress()));
            }
        } catch (IOException ignored) { }
    }

    /** Кодер и зрители одной половины. */
    private static class Half {
        final List<BlockingQueue<byte[]>> clients = new CopyOnWriteArrayList<>();
        // кто отстал: пропускаем им кадры до ближайшего ключевого
        final Set<BlockingQueue<byte[]>> stale = ConcurrentHashMap.newKeySet();
        volatile byte[] config;
        volatile boolean done;
        MediaCodec encoder;
        Surface surface;

        void create(int width, int height, int fps, int bitrate) throws IOException {
            MediaFormat f = MediaFormat.createVideoFormat("video/avc", width, height);
            f.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
            f.setInteger(MediaFormat.KEY_BIT_RATE, bitrate);
            f.setInteger(MediaFormat.KEY_FRAME_RATE, fps);
            f.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2);
            f.setInteger(MediaFormat.KEY_PRIORITY, 0);
            encoder = MediaCodec.createEncoderByType("video/avc");
            encoder.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            surface = encoder.createInputSurface();
            encoder.start();
        }

        void keyFrame() {
            Bundle sync = new Bundle();
            sync.putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0);
            encoder.setParameters(sync);
        }

        void pump() {
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            while (!done) {
                int i = encoder.dequeueOutputBuffer(info, 100_000);
                if (i < 0) continue;
                byte[] data = new byte[info.size];
                var buf = encoder.getOutputBuffer(i);
                buf.position(info.offset);
                buf.get(data);
                encoder.releaseOutputBuffer(i, false);
                if ((info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) { config = data; continue; }
                boolean key = (info.flags & MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0;
                for (var q : clients) {
                    if (key) stale.remove(q);
                    else if (stale.contains(q)) continue;
                    if (!q.offer(data)) { q.clear(); stale.add(q); keyFrame(); }
                }
            }
            encoder.stop();
            encoder.release();
            surface.release();
        }
    }

    // куда идут касания и кнопки этого подключения (по умолчанию главный стол)
    private final ThreadLocal<Integer> target = new ThreadLocal<>();

    private int displayId() {
        return target.get() != null ? target.get() : display.getDisplay().getDisplayId();
    }

    /** Внешний экран C: свой дисплей в родном разрешении, как обложка у раскладушки. */
    private void cover(Socket s, DataInputStream in, DataOutputStream out) throws Exception {
        int width = in.readInt() / 16 * 16, height = in.readInt() / 16 * 16, density = in.readInt();
        s.setSoTimeout(0);
        Half half = new Half();
        half.create(width, height, fps, mbps * 1_000_000);
        var ctor = DisplayManager.class.getDeclaredConstructor(Context.class);
        ctor.setAccessible(true);
        // без DESTROY_CONTENT: при отключении C приложения не закрываются
        int flags = 1 | 8 | 64 | 512 | 1024 | 2048 | 4096 | 1 << 14;
        VirtualDisplay own = ctor.newInstance(context).createVirtualDisplay("cover", width, height, density, half.surface, flags);
        BlockingQueue<byte[]> q = new LinkedBlockingQueue<>(6);
        half.clients.add(q);
        new Thread(half::pump).start();
        try {
            coverId = own.getDisplay().getDisplayId();
            target.set(coverId);
            for (int i = 0; half.config == null && i < 60; i++) SystemClock.sleep(50);
            byte[] config = half.config;
            if (config == null) return;
            out.writeInt(0);
            out.writeInt(config.length);
            out.write(config);
            new Thread(() -> {
                try {
                    int told = 0;
                    while (!half.done) {
                        int state = !sensed ? 0 : folded ? -2 : -1; // отрицательная длина = состояние шарнира
                        if (state != told) { told = state; out.writeInt(state); }
                        byte[] d = q.poll(200, TimeUnit.MILLISECONDS);
                        if (d == null) continue;
                        out.writeInt(d.length);
                        out.write(d);
                    }
                } catch (Exception ignored) { }
            }).start();
            half.keyFrame();
            while (true) input(in, -2);
        } finally {
            coverId = -1;
            half.done = true;
            own.release();
        }
    }

    /** Номер верхнего приложения на дисплее или null. */
    private String topTask(int id) throws Exception {
        for (String task : run("am", "stack", "list").split("RootTask id="))
            if (task.matches("(?s)\\d+ [^\\n]*displayId=" + id + "\\b.*") && !task.contains("mActivityType=home"))
                return task.substring(0, task.indexOf(' '));
        return null;
    }

    private void serve(Socket s, int pin) {
        BlockingQueue<byte[]> q = new LinkedBlockingQueue<>(6);
        Thread writer = null;
        boolean remote = false;
        Half half = null;
        try (s) {
            s.setTcpNoDelay(true);
            s.setSendBufferSize(64 * 1024); // большой буфер = большая задержка
            DataInputStream in = new DataInputStream(s.getInputStream());
            DataOutputStream out = new DataOutputStream(s.getOutputStream());
            s.setSoTimeout(5000);
            if (in.readInt() != MAGIC) return;
            boolean ok = allowed(in.readInt(), pin, s.getInetAddress().isLoopbackAddress());
            out.writeInt(MAGIC);
            out.writeBoolean(ok);
            if (!ok) return;
            int which = in.readInt();
            if (which == 4) { cover(s, in, out); return; }
            s.setSoTimeout(0);
            if (which == 2) { // только клавиатура и тачпад, без видео
                remote = true;
                peers.incrementAndGet();
                System.out.println("PEER");
                while (true) input(in, -1);
            }
            half = halves[which == 3 ? 2 : which == 1 ? 1 : 0];
            out.writeInt(STACKED ? 1 : !FULL ? 0 : H == 720 ? 2 : 3);
            viewers.add(s);
            for (int i = 0; half.config == null && i < 60; i++) SystemClock.sleep(50);
            byte[] config = half.config;
            if (config == null) return;
            out.writeInt(config.length);
            out.write(config);
            half.clients.add(q);
            remote = half != halves[2] && !s.getInetAddress().isLoopbackAddress();
            if (remote && peers.incrementAndGet() > 0) System.out.println("PEER");
            writer = new Thread(() -> {
                try {
                    while (true) {
                        byte[] d = q.take();
                        if (d.length == 0) break; // клиент не успевает: переподключится
                        out.writeInt(d.length);
                        out.write(d);
                    }
                    s.close();
                } catch (Exception ignored) { }
            });
            writer.start();
            half.keyFrame();
            while (true) {
                input(in, half == halves[2] ? -2 : half == halves[1] ? 1 : 0);
            }
        } catch (Exception ignored) {
        } finally {
            viewers.remove(s);
            if (half != null) { half.clients.remove(q); half.stale.remove(q); }
            if (remote) peers.decrementAndGet();
            if (writer != null) writer.interrupt();
        }
    }

    /** Побочный канал для B: тип 0 = звук, тип 1 = яркость и громкость A. */
    private void side(Socket s, int pin) {
        Sound sound = null;
        float[] brightness = {-1};
        try (s) {
            s.setSoTimeout(5000);
            var in = new DataInputStream(s.getInputStream());
            var out = new DataOutputStream(s.getOutputStream());
            if (in.readInt() != MAGIC) return;
            boolean ok = allowed(in.readInt(), pin, s.getInetAddress().isLoopbackAddress());
            out.writeInt(MAGIC);
            out.writeBoolean(ok);
            if (!ok) return;
            s.setSendBufferSize(32 * 1024);
            try { if (withSound) sound = new Sound(context); }
            catch (Exception e) { e.printStackTrace(System.out); }
            new Thread(() -> {
                while (!s.isClosed()) {
                    try { brightness[0] = Float.parseFloat(run("settings", "get", "system", "screen_brightness_float").trim()); }
                    catch (Exception ignored) { }
                    SystemClock.sleep(3000);
                }
            }).start();
            AudioManager audio = context.getSystemService(AudioManager.class);
            byte[] pcm = new byte[3840]; // 20 мс
            for (int n = 0; ; n++) {
                if (sound != null) {
                    int got = sound.record.read(pcm, 0, pcm.length);
                    if (got > 0) { out.writeInt(0); out.writeInt(got); out.write(pcm, 0, got); }
                } else SystemClock.sleep(20);
                if (n % 25 == 0) {
                    out.writeInt(1);
                    out.writeFloat(brightness[0]);
                    out.writeFloat(audio.getStreamVolume(AudioManager.STREAM_MUSIC)
                            / (float) audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC));
                    out.writeFloat(folded ? 1 : 0);
                }
            }
        } catch (Exception ignored) {
        } finally {
            if (sound != null) sound.close();
        }
    }

    // жест через шов: отпускание у стыка ждёт, не продолжится ли палец на соседнем телефоне
    private static final int EDGE = 90, REACH = 200, WAIT_MS = 350;
    private final float[] startX = new float[2];
    private Handler main;
    private Runnable release;
    private int releasedHalf, releasedId, carriedHalf = -1, carriedId;
    private float releasedY;

    private void touch(DataInputStream in, int half) throws Exception {
        int action = in.readByte(), index = in.readByte(), n = in.readByte();
        var props = new MotionEvent.PointerProperties[n];
        var coords = new MotionEvent.PointerCoords[n];
        for (int i = 0; i < n; i++) {
            props[i] = new MotionEvent.PointerProperties();
            props[i].id = in.readInt();
            props[i].toolType = MotionEvent.TOOL_TYPE_FINGER;
            coords[i] = new MotionEvent.PointerCoords();
            coords[i].x = in.readFloat();
            coords[i].y = in.readFloat();
            coords[i].pressure = 1;
            coords[i].size = 1;
        }
        bridge(half, action, index, props, coords);
    }

    private synchronized void bridge(int half, int action, int index, MotionEvent.PointerProperties[] props,
            MotionEvent.PointerCoords[] coords) throws Exception {
        if (half < 0) { // тачпад B шлёт в координатах 1600x720, экран мог повернуться
            if (half == -1) for (var c : coords) {
                c.x *= (FULL ? W / 2 : W) / 1600f;
                c.y *= H / 720f;
            }
            if (action == MotionEvent.ACTION_DOWN) downTime = SystemClock.uptimeMillis();
            inject(action, index, SystemClock.uptimeMillis(), props, coords);
            return;
        }
        if (main == null) main = new Handler(Looper.getMainLooper());
        long now = SystemClock.uptimeMillis();
        float x = coords[0].x, y = coords[0].y;
        boolean single = props.length == 1, atSeam = !FULL && Math.abs(STACKED ? y - H / 2 : x - W / 2) < EDGE;
        float along = STACKED ? y : x, across = STACKED ? x : y;
        if (action == MotionEvent.ACTION_DOWN) {
            startX[half] = along;
            if (release != null) {
                main.removeCallbacks(release);
                if (single && half != releasedHalf && atSeam && Math.abs(across - releasedY) < REACH) {
                    release = null; // тот же палец перешёл на соседний экран
                    carriedHalf = half;
                    carriedId = releasedId;
                    props[0].id = carriedId;
                    inject(MotionEvent.ACTION_MOVE, 0, now, props, coords);
                    return;
                }
                release.run();
            }
            downTime = now;
            carriedHalf = -1;
        }
        if (half == carriedHalf && single) props[0].id = carriedId;
        // задерживаем только свайп в сторону шва, обычные тапы идут сразу
        if (action == MotionEvent.ACTION_UP && single && atSeam && Math.abs(along - startX[half]) > 60) {
            releasedHalf = half;
            releasedId = props[0].id;
            releasedY = across;
            release = new Runnable() {
                @Override public void run() {
                    synchronized (FoldService.this) {
                        if (release != this) return;
                        release = null;
                        try { inject(MotionEvent.ACTION_UP, 0, now, props, coords); }
                        catch (Exception e) { e.printStackTrace(System.out); }
                    }
                }
            };
            main.postDelayed(release, WAIT_MS);
            return;
        }
        inject(action, index, now, props, coords);
    }

    private void inject(int action, int index, long now, MotionEvent.PointerProperties[] props,
            MotionEvent.PointerCoords[] coords) throws Exception {
        int n = props.length;
        MotionEvent e = MotionEvent.obtain(downTime, now, action | index << 8, n, props, coords,
                0, 0, 1, 1, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0);
        MotionEvent.class.getMethod("setDisplayId", int.class).invoke(e, displayId());
        Class<?> c = Class.forName("android.hardware.input.InputManagerGlobal");
        c.getMethod("injectInputEvent", InputEvent.class, int.class)
                .invoke(c.getMethod("getInstance").invoke(null), e, 0);
    }

    /** 0 касание, 1 команда, 2 текст, 3 клавиша. */
    private void input(DataInputStream in, int half) throws Exception {
        int type = in.readByte();
        if (type == 0) touch(in, half);
        else if (type == 1) command(in.readByte());
        else if (type == 3) key(in.readInt());
        else if (type == 4) {
            boolean near = in.readByte() == 1;
            float z = in.readFloat();
            if (half >= 0) hinge(half, near, z);
        }
        else {
            String text = in.readUTF();
            KeyEvent[] events = KeyCharacterMap.load(KeyCharacterMap.VIRTUAL_KEYBOARD).getEvents(text.toCharArray());
            if (events != null) for (KeyEvent e : events) send(new KeyEvent(e));
            else { // кириллицу клавишами не набрать: через буфер обмена и «вставить»
                context.getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("fold", text));
                key(KeyEvent.KEYCODE_PASTE);
            }
        }
    }

    private final float[] facing = new float[2];
    private boolean covered, pending;
    private volatile boolean folded, sensed; // sensed: B уже прислал свои датчики
    private long since;
    private volatile int coverId = -1;

    /** Сложено: датчик B перекрыт или экраны смотрят в разные стороны. Держится 0,6 с. */
    private synchronized void hinge(int half, boolean near, float z) throws Exception {
        facing[half] = z;
        if (half == 1) covered = near;
        boolean now = (useNear && covered) || (useTilt && opposite(tilt));
        long time = SystemClock.uptimeMillis();
        if (now != pending) { pending = now; since = time; }
        if (half == 1) sensed = true;
        if (now == folded || time - since < 600 || calibrating || !sensed) return;
        folded = now;
        System.out.println("FOLD " + (folded ? 1 : 0));
        if (coverId < 0) return;
        int main = display.getDisplay().getDisplayId();
        String task = topTask(folded ? main : coverId);
        if (task != null) run("am", "display", "move-stack", task, String.valueOf(folded ? coverId : main));
    }

    private boolean useNear = true, useTilt = true, calibrating;
    private float tilt = 5;
    private static final File CALIBRATION = new File("/data/local/tmp/foldglue_cal");

    private boolean opposite(float limit) {
        return facing[0] * facing[1] < 0 && Math.abs(facing[0]) > limit && Math.abs(facing[1]) > limit;
    }

    /** Пять раз «сложи / разложи» по сигналу: узнаём, каким датчикам верить. */
    private void calibrate() {
        if (calibrating) return;
        calibrating = true;
        new Thread(() -> {
            int near = 0, turned = 0;
            float weakest = 9;
            countdown(0, "Калибровка: 5 раз. Приготовься", 5);
            for (int i = 1; i <= 5; i++) {
                countdown(0, "Приготовься складывать (" + i + " из 5)", 3);
                // засчитываем складывание в любой момент окна, а не только в конце
                boolean sawNear = false;
                float best = 0;
                for (int tick = 0; tick < 70; tick++) {
                    if (tick % 10 == 0) System.out.println("CAL " + (tick == 0 ? 1 : 0) + " СЛОЖИ СЕЙЧАС (" + i + " из 5): " + (7 - tick / 10));
                    synchronized (this) {
                        sawNear |= covered;
                        if (opposite(2)) best = Math.max(best, Math.min(Math.abs(facing[0]), Math.abs(facing[1])));
                    }
                    SystemClock.sleep(100);
                }
                if (sawNear) near++;
                if (best > 0) { turned++; weakest = Math.min(weakest, best); }
                System.out.println("CAL 2 РАЗЛОЖИ");
                SystemClock.sleep(1000);
                countdown(0, "Разложи и подожди", 4);
            }
            synchronized (this) {
                if (near < 4 && turned < 4) System.out.println("CAL 1 Не вышло: датчики не видят складывание");
                else {
                    useNear = near >= 4;
                    useTilt = turned >= 4;
                    if (useTilt) tilt = Math.max(2, weakest * 0.7f);
                    try (var w = new PrintWriter(CALIBRATION)) { w.print(useNear + " " + useTilt + " " + tilt); }
                    catch (IOException e) { e.printStackTrace(System.out); }
                    System.out.println("CAL 1 Готово: приближение " + near + "/5, наклон " + turned + "/5");
                }
                calibrating = false;
            }
        }).start();
    }

    private void countdown(int beep, String text, int seconds) {
        for (int left = seconds; left > 0; left--) {
            System.out.println("CAL " + (left == seconds ? beep : 0) + " " + text + ": " + left);
            SystemClock.sleep(1000);
        }
    }

    private void loadCalibration() {
        try (var r = new Scanner(CALIBRATION)) {
            useNear = Boolean.parseBoolean(r.next());
            useTilt = Boolean.parseBoolean(r.next());
            tilt = Float.parseFloat(r.next());
        } catch (Exception none) { }
    }

    VirtualDisplay coverDisplay(int width, int height, int density, Surface surface) throws Exception {
        var ctor = DisplayManager.class.getDeclaredConstructor(Context.class);
        ctor.setAccessible(true);
        VirtualDisplay own = ctor.newInstance(context).createVirtualDisplay("web", width, height, density, surface,
                1 | 8 | 64 | 512 | 1024 | 2048 | 4096 | 1 << 14);
        coverId = own.getDisplay().getDisplayId();
        return own;
    }

    void coverGone() {
        coverId = -1;
    }

    void webTouch(int action, int x, int y) throws Exception {
        if (coverId < 0) return;
        target.set(coverId);
        var props = new MotionEvent.PointerProperties[]{new MotionEvent.PointerProperties()};
        var coords = new MotionEvent.PointerCoords[]{new MotionEvent.PointerCoords()};
        props[0].id = 0; // по умолчанию -1, такое касание система отвергает
        props[0].toolType = MotionEvent.TOOL_TYPE_FINGER;
        coords[0].x = x;
        coords[0].y = y;
        coords[0].pressure = 1;
        coords[0].size = 1;
        long now = SystemClock.uptimeMillis();
        if (action == MotionEvent.ACTION_DOWN) downTime = now;
        inject(action, 0, now, props, coords);
    }

    void webCommand(int cmd) throws Exception {
        if (coverId < 0 || cmd > 7) return;
        target.set(coverId);
        command(cmd);
    }

    private void key(int code) throws Exception {
        long now = SystemClock.uptimeMillis();
        for (int action : new int[]{KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP})
            send(new KeyEvent(now, now, action, code, 0, 0, KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_KEYBOARD));
    }

    private void send(KeyEvent e) throws Exception {
        KeyEvent.class.getMethod("setDisplayId", int.class).invoke(e, displayId());
        Class<?> c = Class.forName("android.hardware.input.InputManagerGlobal");
        c.getMethod("injectInputEvent", InputEvent.class, int.class)
                .invoke(c.getMethod("getInstance").invoke(null), e, 0);
    }

    /** 3 = закрыть верхнее приложение, остальное клавиши. */
    private void command(int cmd) throws Exception {
        if (cmd >= 10) { relayout(cmd - 10); return; }
        if (cmd == 8) { calibrate(); return; }
        String id = String.valueOf(displayId());
        if (cmd == 6 || cmd == 7) {
            int main = display.getDisplay().getDisplayId();
            String task = topTask(cmd == 6 ? main : displayId());
            if (task != null) run("am", "display", "move-stack", task, String.valueOf(cmd == 6 ? displayId() : main));
            return;
        }
        if (cmd != 3) { // 0 назад, 1 домой, 2 недавние, 4 тише, 5 громче
            String[] keys = {"4", "3", "187", "", "25", "24"};
            run("input", "-d", id, "keyevent", keys[cmd]);
            return;
        }
        for (String task : run("am", "stack", "list").split("RootTask id=")) {
            if (task.matches("(?s)\\d+ [^\\n]*displayId=" + id + "\\b.*") && !task.contains("mActivityType=home")) {
                run("am", "stack", "remove", task.substring(0, task.indexOf(' ')));
                return;
            }
        }
    }

    private static String run(String... cmd) throws Exception {
        java.lang.Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
        String out = new String(p.getInputStream().readAllBytes());
        p.waitFor();
        return out;
    }
}
