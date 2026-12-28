package com.neonx.test;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.graphics.Bitmap;
import android.os.IBinder;

import java.util.ArrayList;
import java.util.List;

/** Ocupa memoria de verdade, para o teste de memoria apertada. */
public class Hog extends Service {
    private static final List<Bitmap> HELD = new ArrayList<>();

    /** Cada bitmap ocupa 10 MB fora do limite do heap Java. */
    static void fill(int mb) {
        for (int i = 0; i < mb / 10; i++) {
            Bitmap b = Bitmap.createBitmap(1280, 2048, Bitmap.Config.ARGB_8888);
            b.eraseColor(0xFF000000 | i);
            HELD.add(b);
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        getSystemService(NotificationManager.class).createNotificationChannel(
                new NotificationChannel("t", "teste", NotificationManager.IMPORTANCE_LOW));
        startForeground(1, new Notification.Builder(this, "t")
                .setSmallIcon(android.R.drawable.ic_menu_info_details).setContentTitle("teste").build());
        fill(intent.getIntExtra("mb", 0));
        return START_NOT_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
