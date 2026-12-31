package com.darker.foldglue;

import android.content.Context;
import android.hardware.*;
import android.os.SystemClock;
import java.nio.ByteBuffer;
import java.util.function.Consumer;

/** «Шарнир»: шлёт на A, куда смотрит экран и перекрыт ли датчик приближения. */
class Hinge implements SensorEventListener {
    private final SensorManager manager;
    private final Consumer<byte[]> send;
    private boolean near;
    private float z;
    private long sent;

    Hinge(Context c, Consumer<byte[]> send) {
        this.send = send;
        manager = c.getSystemService(SensorManager.class);
        // гравитация уже учитывает гироскоп; где его нет, берём акселерометр
        Sensor tilt = manager.getDefaultSensor(Sensor.TYPE_GRAVITY);
        if (tilt == null) tilt = manager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
        if (tilt != null) manager.registerListener(this, tilt, SensorManager.SENSOR_DELAY_UI);
        Sensor proximity = manager.getDefaultSensor(Sensor.TYPE_PROXIMITY);
        if (proximity != null) manager.registerListener(this, proximity, SensorManager.SENSOR_DELAY_UI);
    }

    @Override public void onSensorChanged(SensorEvent e) {
        boolean changed = false;
        if (e.sensor.getType() == Sensor.TYPE_PROXIMITY) {
            boolean now = e.values[0] < Math.min(5, e.sensor.getMaximumRange());
            changed = now != near;
            near = now;
        } else z = e.values[2];
        long time = SystemClock.uptimeMillis();
        if (!changed && time - sent < 250) return;
        sent = time;
        send.accept(ByteBuffer.allocate(6).put((byte) 4).put((byte) (near ? 1 : 0)).putFloat(z).array());
    }

    @Override public void onAccuracyChanged(Sensor sensor, int accuracy) { }

    void stop() { manager.unregisterListener(this); }
}
