package com.g34.optimizer;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;

/** Servico leve: so reage a mudancas de estado termico, sem consultas em ciclo. */
public class MonitorService extends Service {
    static volatile boolean running;
    private static final String CHANNEL = "monitor";
    private PowerManager.OnThermalStatusChangedListener listener;

    @Override
    public void onCreate() {
        super.onCreate();
        getSystemService(NotificationManager.class).createNotificationChannel(
                new NotificationChannel(CHANNEL, "Monitor", NotificationManager.IMPORTANCE_LOW));
        PowerManager power = getSystemService(PowerManager.class);
        Notification first = notification(power.getCurrentThermalStatus());
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(1, first, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(1, first);
        }
        listener = status -> getSystemService(NotificationManager.class).notify(1, notification(status));
        power.addThermalStatusListener(listener);
        running = true;
    }

    private Notification notification(int status) {
        return new Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_menu_info_details)
                .setContentTitle("Neon G34 ativo")
                .setContentText("Estado termico: " + thermalName(status))
                .setOngoing(true)
                .build();
    }

    static String thermalName(int status) {
        String[] names = {"normal", "leve", "moderado", "severo", "critico", "emergencia", "desligamento"};
        return status >= 0 && status < names.length ? names[status] : "desconhecido";
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        running = false;
        if (listener != null) {
            getSystemService(PowerManager.class).removeThermalStatusListener(listener);
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
