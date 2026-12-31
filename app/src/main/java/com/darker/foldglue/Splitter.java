package com.darker.foldglue;

import android.graphics.SurfaceTexture;
import android.opengl.*;
import android.os.*;
import android.view.Surface;
import java.nio.*;
import java.util.concurrent.*;

/** Виртуальный экран -> OpenGL -> два кодера, каждому своя половина. */
class Splitter {
    private final float[] matrix = new float[16];
    private final EGLSurface[] targets = new EGLSurface[3];
    // внешний экран (телефон C): весь кадр, рисуем только когда нужен
    private Surface extra;
    private int extraWidth, extraHeight;
    private java.util.function.BooleanSupplier extraWanted;
    private EGLDisplay egl;
    private EGLContext context;
    private int matrixHandle;
    private boolean hasFrame;
    private long drawn;
    private SurfaceTexture texture;
    Surface input;
    private final int width, height, interval;
    private Handler loop;

    private final int span;

    Splitter(Surface left, Surface right, int width, int height, int fps, int span,
            Surface extra, int extraWidth, int extraHeight, java.util.function.BooleanSupplier extraWanted) throws Exception {
        this.extra = extra;
        this.extraWidth = extraWidth;
        this.extraHeight = extraHeight;
        this.extraWanted = extraWanted;
        this.span = span;
        this.width = width;
        this.height = height;
        interval = 1000 / fps;
        HandlerThread thread = new HandlerThread("gl");
        thread.start();
        Handler handler = new Handler(thread.getLooper());
        loop = handler;
        var task = new FutureTask<Void>(() -> { init(left, right, handler); return null; });
        handler.post(task);
        task.get(5, TimeUnit.SECONDS);
    }

    private void init(Surface left, Surface right, Handler handler) {
        egl = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
        int[] version = new int[2], count = new int[1];
        EGL14.eglInitialize(egl, version, 0, version, 1);
        EGLConfig[] configs = new EGLConfig[1];
        EGL14.eglChooseConfig(egl, new int[]{EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, 0x3142, 1, EGL14.EGL_NONE}, 0, configs, 0, 1, count, 0);
        context = EGL14.eglCreateContext(egl, configs[0], EGL14.EGL_NO_CONTEXT,
                new int[]{EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE}, 0);
        Surface[] out = {left, right, extra};
        for (int i = 0; i < 3; i++)
            targets[i] = EGL14.eglCreateWindowSurface(egl, configs[0], out[i], new int[]{EGL14.EGL_NONE}, 0);
        if (!EGL14.eglMakeCurrent(egl, targets[0], targets[0], context)) throw new IllegalStateException("EGL " + EGL14.eglGetError());

        int program = GLES20.glCreateProgram();
        attach(program, GLES20.GL_VERTEX_SHADER, "attribute vec4 p; uniform mat4 m; varying vec2 t;"
                + "void main(){ gl_Position = p; t = (m * vec4(p.xy * 0.5 + 0.5, 0.0, 1.0)).xy; }");
        attach(program, GLES20.GL_FRAGMENT_SHADER, "#extension GL_OES_EGL_image_external : require\n"
                + "precision mediump float; uniform samplerExternalOES s; varying vec2 t;"
                + "void main(){ gl_FragColor = texture2D(s, t); }");
        GLES20.glLinkProgram(program);
        GLES20.glUseProgram(program);
        matrixHandle = GLES20.glGetUniformLocation(program, "m");
        FloatBuffer quad = ByteBuffer.allocateDirect(32).order(ByteOrder.nativeOrder()).asFloatBuffer();
        quad.put(new float[]{-1, -1, 1, -1, -1, 1, 1, 1}).position(0);
        int position = GLES20.glGetAttribLocation(program, "p");
        GLES20.glEnableVertexAttribArray(position);
        GLES20.glVertexAttribPointer(position, 2, GLES20.GL_FLOAT, false, 0, quad);

        int[] id = new int[1];
        GLES20.glGenTextures(1, id, 0);
        int external = GLES11Ext.GL_TEXTURE_EXTERNAL_OES;
        GLES20.glBindTexture(external, id[0]);
        GLES20.glTexParameteri(external, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(external, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
        texture = new SurfaceTexture(id[0]);
        texture.setDefaultBufferSize(FoldService.W / 2 * span, FoldService.H);
        Runnable later = this::draw;
        texture.setOnFrameAvailableListener(t -> {
            t.updateTexImage();
            t.getTransformMatrix(matrix);
            hasFrame = true;
            // ограничение FPS: лишний кадр не теряем, а рисуем чуть позже
            handler.removeCallbacks(later);
            long wait = interval - 2 - (SystemClock.uptimeMillis() - drawn);
            if (wait <= 0) draw(); else handler.postDelayed(later, wait);
        }, handler);
        input = new Surface(texture);
        // неподвижный экран: повторяем кадр, чтобы новый клиент не видел пустоту
        handler.post(new Runnable() {
            @Override public void run() {
                if (hasFrame && SystemClock.uptimeMillis() - drawn > 400) draw();
                handler.postDelayed(this, 500);
            }
        });
    }

    void close() throws Exception {
        var task = new FutureTask<Void>(() -> {
            texture.release();
            input.release();
            EGL14.eglMakeCurrent(egl, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT);
            for (EGLSurface target : targets) EGL14.eglDestroySurface(egl, target);
            EGL14.eglDestroyContext(egl, context);
            loop.getLooper().quit();
        }, null);
        loop.post(task);
        task.get(3, TimeUnit.SECONDS);
    }

    private static void attach(int program, int type, String source) {
        int shader = GLES20.glCreateShader(type);
        GLES20.glShaderSource(shader, source);
        GLES20.glCompileShader(shader);
        GLES20.glAttachShader(program, shader);
    }

    private void draw() {
        drawn = SystemClock.uptimeMillis();
        for (int i = 0; i < 3; i++) {
            if (i == 2 && !extraWanted.getAsBoolean()) continue;
            EGL14.eglMakeCurrent(egl, targets[i], targets[i], context);
            // полный кадр, сдвинутый так, что в окно попадает только своя половина
            if (i == 2) GLES20.glViewport(0, 0, extraWidth, extraHeight);
            else if (FoldService.STACKED) GLES20.glViewport(0, (i - 1) * height, width, 2 * height); // A сверху
            else GLES20.glViewport(-i * width, 0, span * width, height);
            GLES20.glUniformMatrix4fv(matrixHandle, 1, false, matrix, 0);
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
            EGLExt.eglPresentationTimeANDROID(egl, targets[i], System.nanoTime());
            EGL14.eglSwapBuffers(egl, targets[i]);
        }
    }
}
