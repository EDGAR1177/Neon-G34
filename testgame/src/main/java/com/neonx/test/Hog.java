package com.neonx.test;

import android.content.Intent;
import android.graphics.Bitmap;
import android.service.notification.NotificationListenerService;

import java.util.ArrayList;
import java.util.List;

/** Ocupa memoria de verdade, para o teste de memoria apertada. */
public class Hog extends NotificationListenerService {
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
        fill(intent.getIntExtra("mb", 0));
        return START_NOT_STICKY;
    }

}
