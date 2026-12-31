package com.darker.foldglue;

import android.graphics.*;
import android.media.*;
import android.hardware.display.VirtualDisplay;
import java.io.*;
import java.net.*;
import java.util.*;

/** Внешний экран в браузере (iPhone): MJPEG-картинка и касания по HTTP. */
class Web {
    static final int PORT = 7348;
    private final FoldService host;
    private volatile int generation;
    private final int pin;

    Web(FoldService host, int pin) throws IOException {
        this.pin = pin;
        this.host = host;
        ServerSocket server = new ServerSocket(PORT);
        new Thread(() -> {
            while (true) {
                try { Socket s = server.accept(); new Thread(() -> handle(s)).start(); }
                catch (IOException e) { return; }
            }
        }).start();
    }

    private void handle(Socket s) {
        try (s) {
            s.setSoTimeout(5000);
            String line = new BufferedReader(new InputStreamReader(s.getInputStream())).readLine();
            if (line == null) return;
            String url = line.split(" ")[1];
            Map<String, Integer> q = new HashMap<>();
            for (String pair : url.substring(url.indexOf('?') + 1).split("&")) {
                String[] kv = pair.split("=");
                if (kv.length == 2 && kv[1].matches("\\d{1,8}")) q.put(kv[0], Integer.parseInt(kv[1]));
            }
            OutputStream out = s.getOutputStream();
            if (!host.allowed(q.getOrDefault("c", -1), pin, false)) { reply(out, "403 Forbidden", "неверный код"); return; }
            if (url.startsWith("/stream")) stream(out, q.getOrDefault("w", 720), q.getOrDefault("h", 1280));
            else if (url.startsWith("/t?")) { host.webTouch(q.get("a"), q.get("x"), q.get("y")); reply(out, "200 OK", ""); }
            else if (url.startsWith("/k?")) { host.webCommand(q.get("n")); reply(out, "200 OK", ""); }
            else reply(out, "200 OK", PAGE);
        } catch (Exception e) { System.out.println("web: " + e); }
    }

    private static void reply(OutputStream out, String status, String body) throws IOException {
        byte[] data = body.getBytes("UTF-8");
        out.write(("HTTP/1.1 " + status + "\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: " + data.length
                + "\r\nConnection: close\r\n\r\n").getBytes());
        out.write(data);
    }

    private void stream(OutputStream out, int width, int height) throws Exception {
        width = Math.max(320, Math.min(1080, width)) / 16 * 16;
        height = Math.max(320, Math.min(2400, height)) / 16 * 16;
        int mine = ++generation;
        ImageReader reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 3);
        VirtualDisplay display = host.coverDisplay(width, height, width * 160 / 390, reader.getSurface());
        try {
            out.write("HTTP/1.1 200 OK\r\nContent-Type: multipart/x-mixed-replace; boundary=f\r\nCache-Control: no-store\r\n\r\n".getBytes());
            byte[] last = null;
            long sent = 0;
            while (mine == generation) {
                try (Image image = reader.acquireLatestImage()) {
                    if (image != null) {
                        Image.Plane plane = image.getPlanes()[0];
                        Bitmap full = Bitmap.createBitmap(plane.getRowStride() / plane.getPixelStride(), height, Bitmap.Config.ARGB_8888);
                        full.copyPixelsFromBuffer(plane.getBuffer());
                        var jpeg = new ByteArrayOutputStream();
                        Bitmap.createBitmap(full, 0, 0, width, height).compress(Bitmap.CompressFormat.JPEG, 60, jpeg);
                        last = jpeg.toByteArray();
                        sent = 0;
                    }
                }
                if (last != null && System.currentTimeMillis() - sent > 1000) {
                    out.write(("--f\r\nContent-Type: image/jpeg\r\nContent-Length: " + last.length + "\r\n\r\n").getBytes());
                    out.write(last);
                    out.write("\r\n".getBytes());
                    out.flush();
                    sent = System.currentTimeMillis();
                }
                Thread.sleep(40); // не больше 25 кадров в секунду
            }
        } finally {
            if (mine == generation) host.coverGone();
            display.release();
            reader.close();
        }
    }

    private static final String PAGE = "<!doctype html><meta name=viewport content='width=device-width,initial-scale=1,user-scalable=no'>"
            + "<style>body{margin:0;background:#000;overflow:hidden}img{display:block;width:100vw;height:calc(100dvh - 48px);touch-action:none;-webkit-user-select:none;-webkit-touch-callout:none}"
            + "button{width:25vw;height:48px;border:0;background:#222;color:#fff;font-size:15px}</style><img id=v draggable=false>"
            + "<div><button onclick=k(0)>Назад</button><button onclick=k(1)>Домой</button><button onclick=k(6)>Сюда</button><button onclick=k(7)>Туда</button></div>"
            + "<script>let c=new URLSearchParams(location.search).get('c'),v=document.getElementById('v'),"
            + "W=Math.min(720,innerWidth*2)>>4<<4,H=Math.round(W*(innerHeight-48)/innerWidth)>>4<<4,q=Promise.resolve(),m=0;"
            + "v.src='/stream?c='+c+'&w='+W+'&h='+H;function k(n){fetch('/k?c='+c+'&n='+n)}"
            + "function t(a,e){e.preventDefault();if(a==2&&Date.now()-m<40)return;m=Date.now();let p=e.changedTouches[0],r=v.getBoundingClientRect(),"
            + "u='/t?c='+c+'&a='+a+'&x='+Math.max(0,Math.round((p.clientX-r.left)*W/r.width))+'&y='+Math.max(0,Math.round((p.clientY-r.top)*H/r.height));"
            + "q=q.then(()=>fetch(u)).catch(()=>{})}"
            + "[['touchstart',0],['touchmove',2],['touchend',1],['touchcancel',1]].forEach(([n,a])=>v.addEventListener(n,e=>t(a,e),{passive:false}))</script>";
}
